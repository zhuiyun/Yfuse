package com.yfuse.feature.calendar

import com.arkivanov.mvikotlin.core.store.Reducer
import com.arkivanov.mvikotlin.core.store.Store
import com.arkivanov.mvikotlin.core.store.StoreFactory
import com.arkivanov.mvikotlin.extensions.coroutines.CoroutineExecutor
import com.arkivanov.mvikotlin.extensions.coroutines.coroutineBootstrapper
import com.yfuse.core.data.AiringCalendarRepository
import com.yfuse.core.data.SeriesCalendarSelection
import com.yfuse.core.logging.AppLog
import com.yfuse.core.model.CalendarDay
import com.yfuse.core.model.CalendarEntry
import com.yfuse.core.model.ShowOrigin
import com.yfuse.core.network.toUserMessage
import com.yfuse.core.util.currentIsoDate
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal const val CALENDAR_LOAD_TIMEOUT_MS = 45_000L

internal class CalendarLoadTimeoutException : Exception("日历加载超时，请检查网络后重试")

/**
 * Bounds the whole fan-out, not just each individual TMDB or Emby request.
 *
 * A cold calendar load can issue several waves of requests. Per-request HTTP timeouts do not
 * prevent those waves from keeping the screen in its initial loading state for minutes.
 */
internal suspend fun loadCalendarWithDeadline(
    timeoutMillis: Long = CALENDAR_LOAD_TIMEOUT_MS,
    loader: suspend () -> Result<List<CalendarDay>>,
): Result<List<CalendarDay>> =
    withTimeoutOrNull(timeoutMillis) { loader() }
        ?: Result.failure(CalendarLoadTimeoutException())

enum class CalendarSection(
    val label: String,
) {
    Schedule("追剧日历"),
    Tracking("追剧管理"),
    Settings("日历设置"),
}

/** The repository applies chart membership before publishing any rows, including offline previews. */
enum class CalendarFilter(
    val label: String,
    private val origin: ShowOrigin,
) {
    Domestic("国产剧", ShowOrigin.Domestic),
    Foreign("热门外剧", ShowOrigin.Foreign),
    ;

    fun accepts(entry: CalendarEntry): Boolean = !entry.episode.isMovie && entry.episode.origin == origin
}

data class CalendarState(
    val loading: Boolean = true,
    val days: List<CalendarDay> = emptyList(),
    /** Last fully resolved server result, retained while a refresh is in flight. */
    val confirmedDays: List<CalendarDay> = emptyList(),
    val section: CalendarSection = CalendarSection.Schedule,
    val filter: CalendarFilter = CalendarFilter.Domestic,
    val refreshing: Boolean = false,
    val foreignChartRefreshFailed: Boolean = false,
    val refreshNotice: String? = null,
    val today: String = currentIsoDate(),
    val error: String? = null,
) {
    /** The days the current filter leaves, with days it empties dropped entirely. */
    val visibleDays: List<CalendarDay> by lazy {
        days.mapNotNull { day ->
            day.entries
                .filter(filter::accepts)
                .takeIf { it.isNotEmpty() }
                ?.let { day.copy(entries = it) }
        }
    }

    val todayIndex: Int
        get() =
            visibleDays.indexOfFirst { it.date >= today }.takeIf { it >= 0 }
                ?: (visibleDays.size - 1).coerceAtLeast(0)

    val filteredToNothing: Boolean get() = days.isNotEmpty() && visibleDays.isEmpty()
}

/** A verified/cached schedule is useful immediately; library-state enrichment may finish later. */
internal fun CalendarState.withCalendarPreview(preview: List<CalendarDay>): CalendarState =
    copy(
        loading = false,
        days = mergeCalendarPreview(if (confirmedDays.isEmpty()) days else confirmedDays, preview),
        error = null,
        today = currentIsoDate(),
    )

/** A later schedule preview may add titles, but it must never downgrade resolved inventory. */
internal fun mergeCalendarPreview(
    current: List<CalendarDay>,
    incoming: List<CalendarDay>,
): List<CalendarDay> {
    if (current.isEmpty()) return incoming
    if (incoming.isEmpty()) return current
    val resolvedByMediaKey =
        current
            .flatMap(CalendarDay::entries)
            .filterNot(CalendarEntry::availabilityStale)
            .associateBy { it.episode.mediaKey }
    return (incoming + current)
        .flatMap(CalendarDay::entries)
        .distinctBy { it.episode.mediaKey }
        .map { candidate ->
            if (candidate.availabilityStale) {
                resolvedByMediaKey[candidate.episode.mediaKey]?.copy(
                    episode = candidate.episode,
                    followed = candidate.followed,
                ) ?: candidate
            } else {
                candidate
            }
        }.groupBy { it.episode.airDate }
        .toSortedMap()
        .map { (date, entries) -> CalendarDay(date, entries) }
}

/** A background enrichment timeout must not turn an already visible schedule into an error. */
internal fun CalendarState.withCalendarLoadFailure(message: String): CalendarState {
    val retained = confirmedDays.ifEmpty { days }
    return copy(
        loading = false,
        days = retained,
        refreshing = false,
        refreshNotice = message.takeIf { retained.isNotEmpty() },
        error = message.takeIf { retained.isEmpty() },
    )
}

sealed interface CalendarIntent {
    /** User-requested refresh: bypasses both schedule and library identity caches. */
    data object Refresh : CalendarIntent

    /** Lifecycle/data invalidation refresh: reuses valid caches and only reloads stale data. */
    data object Reload : CalendarIntent

    /** Applies a single-series refresh without reopening global discovery and every server. */
    data class ApplySeriesRefresh(
        val tmdbId: Int,
        val days: List<CalendarDay>,
    ) : CalendarIntent

    data class SelectSection(
        val section: CalendarSection,
    ) : CalendarIntent

    data class SelectFilter(
        val filter: CalendarFilter,
    ) : CalendarIntent
}

private sealed interface Action {
    data object Load : Action
}

private sealed interface Msg {
    data class Loading(
        val selection: SeriesCalendarSelection,
    ) : Msg

    data class Loaded(
        val days: List<CalendarDay>,
        val foreignChartRefreshFailed: Boolean,
    ) : Msg

    data class PreviewLoaded(
        val days: List<CalendarDay>,
    ) : Msg

    data class Failed(
        val message: String,
    ) : Msg

    data class FilterChanged(
        val filter: CalendarFilter,
    ) : Msg

    data class SectionChanged(
        val section: CalendarSection,
    ) : Msg

    data class SeriesRefreshed(
        val tmdbId: Int,
        val days: List<CalendarDay>,
    ) : Msg
}

class CalendarStoreFactory(
    private val storeFactory: StoreFactory,
    private val repository: AiringCalendarRepository,
) {
    fun create(): Store<CalendarIntent, CalendarState, Nothing> =
        storeFactory.create(
            name = "CalendarStore",
            initialState = CalendarState(),
            bootstrapper = coroutineBootstrapper<Action> { dispatch(Action.Load) },
            executorFactory = ::ExecutorImpl,
            reducer = ReducerImpl,
        )

    private inner class ExecutorImpl :
        CoroutineExecutor<CalendarIntent, Action, CalendarState, Msg, Nothing>() {
        private var loadJob: Job? = null
        private var loadingForceRefresh = false

        override fun executeAction(action: Action) {
            when (action) {
                Action.Load -> load(forceRefresh = false)
            }
        }

        override fun executeIntent(intent: CalendarIntent) {
            when (intent) {
                CalendarIntent.Refresh -> load(forceRefresh = true)
                CalendarIntent.Reload -> load(forceRefresh = false)
                // Merged into whatever is on screen; a full load still in flight keeps
                // running and lands over it, since both read the same publication.
                is CalendarIntent.ApplySeriesRefresh ->
                    dispatch(Msg.SeriesRefreshed(intent.tmdbId, repository.selection().selectDays(intent.days)))
                is CalendarIntent.SelectSection -> dispatch(Msg.SectionChanged(intent.section))
                is CalendarIntent.SelectFilter -> dispatch(Msg.FilterChanged(intent.filter))
            }
        }

        private fun load(forceRefresh: Boolean) {
            // Do not let an in-flight auto-follow reconciliation reload cancel an active Refresh
            // or restart an already running Reload.
            if (!forceRefresh && loadJob?.isActive == true) return
            loadJob?.cancel()
            loadingForceRefresh = forceRefresh
            dispatch(Msg.Loading(repository.selection()))
            loadJob =
                scope.launch {
                    try {
                        loadCalendarWithDeadline {
                            repository.calendar(
                                forceRefresh = forceRefresh,
                                onPreview = { preview -> dispatch(Msg.PreviewLoaded(preview)) },
                            )
                        }.onSuccess { dispatch(Msg.Loaded(it, repository.foreignChartRefreshFailed)) }
                            .onFailure {
                                AppLog.warning(
                                    category = "feature.calendar",
                                    event = "load_failed",
                                    message = "Airing calendar failed to load",
                                    throwable = it,
                                )
                                dispatch(Msg.Failed(it.toUserMessage("日历加载失败")))
                            }
                    } finally {
                        loadingForceRefresh = false
                    }
                }
        }
    }

    private object ReducerImpl : Reducer<CalendarState, Msg> {
        override fun CalendarState.reduce(msg: Msg): CalendarState =
            when (msg) {
                is Msg.Loading ->
                    copy(
                        loading = true,
                        refreshing = true,
                        days = msg.selection.selectDays(days),
                        confirmedDays = msg.selection.selectDays(confirmedDays),
                        error = null,
                        refreshNotice = null,
                    )
                is Msg.PreviewLoaded -> withCalendarPreview(msg.days)
                is Msg.Loaded ->
                    copy(
                        loading = false,
                        refreshing = false,
                        refreshNotice = null,
                        days = msg.days,
                        foreignChartRefreshFailed = msg.foreignChartRefreshFailed,
                        confirmedDays = msg.days,
                        error = null,
                        // Recomputed on every load: the app can outlive midnight, and a stale
                        // "today" would mark the wrong row and misjudge what has aired.
                        today = currentIsoDate(),
                    )
                is Msg.Failed -> withCalendarLoadFailure(msg.message)
                is Msg.FilterChanged -> copy(filter = msg.filter)
                is Msg.SectionChanged -> copy(section = msg.section)
                is Msg.SeriesRefreshed -> {
                    val merged = mergeTrackedSeriesCalendar(days, msg.days, msg.tmdbId)
                    // `loading` is left alone: it belongs to the full load, which is either
                    // already finished or still running and will clear it itself.
                    copy(
                        days = merged,
                        confirmedDays = mergeTrackedSeriesCalendar(confirmedDays, msg.days, msg.tmdbId),
                        error = null,
                    )
                }
            }
    }
}

internal fun mergeTrackedSeriesCalendar(
    current: List<CalendarDay>,
    refreshed: List<CalendarDay>,
    tmdbId: Int,
): List<CalendarDay> =
    (
        current
            .flatMap(CalendarDay::entries)
            .filterNot { !it.episode.isMovie && it.episode.showTmdbId == tmdbId } +
            refreshed
                .flatMap(CalendarDay::entries)
                .filter { !it.episode.isMovie && it.episode.showTmdbId == tmdbId }
    ).groupBy { it.episode.airDate }
        .toSortedMap()
        .map { (date, entries) -> CalendarDay(date, entries) }
