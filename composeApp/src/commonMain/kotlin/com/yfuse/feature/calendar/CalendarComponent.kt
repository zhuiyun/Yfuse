package com.yfuse.feature.calendar

import com.arkivanov.decompose.ComponentContext
import com.arkivanov.essenty.lifecycle.Lifecycle
import com.arkivanov.essenty.lifecycle.doOnDestroy
import com.arkivanov.essenty.lifecycle.doOnResume
import com.arkivanov.mvikotlin.core.store.StoreFactory
import com.yfuse.core.data.AiringCalendarRepository
import com.yfuse.core.data.CalendarFollowStore
import com.yfuse.core.data.CalendarReminderMode
import com.yfuse.core.data.EmbyRepository
import com.yfuse.core.data.FollowedSeries
import com.yfuse.core.data.OfficialScheduleChange
import com.yfuse.core.data.ServerRegistry
import com.yfuse.core.model.CalendarDay
import com.yfuse.core.model.CalendarEntry
import com.yfuse.core.network.EmbyImages
import com.yfuse.core.util.componentScope
import com.yfuse.core.util.currentEpochMillis
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

internal fun calendarPlaybackAction(
    lifecycle: Lifecycle,
    repo: EmbyRepository,
    registry: ServerRegistry,
    onOpenItem: (String?, String) -> Unit,
    onOpenPlayer: (String, String, Long) -> Unit,
): (String?, String) -> Unit {
    val scope = componentScope(lifecycle)
    return play@{ serverId, itemId ->
        val server =
            (if (serverId == null) registry.defaultServer else registry.serverById(serverId))
                ?: return@play
        scope.launch {
            val detail = repo.playbackItemDetail(server, itemId).getOrNull()
            if (detail == null) {
                onOpenItem(server.id, itemId)
            } else {
                onOpenPlayer(server.id, itemId, detail.resumePositionTicks ?: 0L)
            }
        }
    }
}

class CalendarComponent(
    componentContext: ComponentContext,
    storeFactory: StoreFactory,
    private val repository: AiringCalendarRepository,
    val followStore: CalendarFollowStore,
    private val registry: ServerRegistry,
    val onBack: () -> Unit,
    /** Opens an episode the library already has. Absent for everything else. */
    val onOpenItem: (serverId: String?, itemId: String) -> Unit,
    val onPlayItem: (serverId: String?, itemId: String) -> Unit = onOpenItem,
) : ComponentContext by componentContext {
    private val scope = componentScope(lifecycle)
    val store = CalendarStoreFactory(storeFactory, repository, followStore).create()
    val metadataPreferences get() = repository.metadataSources?.preferences

    suspend fun featuredBackdrop(entry: CalendarEntry): String? =
        repository.metadataSources?.backdrop(entry.episode.showTmdbId, entry.episode.isMovie)

    fun diagnosticReport(days: List<CalendarDay>): String = repository.diagnosticReport(days)

    fun unfollow(tmdbId: Int) {
        followStore.unfollow(tmdbId)
    }

    /** Restores an unfollowed series exactly as it was, reminder settings included — the
     *  undo side of [unfollow]. */
    fun follow(series: FollowedSeries) {
        followStore.follow(series)
    }

    fun toggleFollow(entry: CalendarEntry) {
        val candidate = entry.toFollowedSeries() ?: return
        val current = followStore.followed.value.firstOrNull { it.tmdbId == entry.episode.showTmdbId }
        if (current == null) {
            followStore.follow(candidate)
        } else {
            followStore.unfollow(current.tmdbId)
        }
    }

    fun unfollowAll() {
        followStore.unfollowAll()
    }

    fun setReminder(
        tmdbId: Int,
        mode: CalendarReminderMode,
        beforeMinutes: Int,
    ) {
        followStore.setReminder(tmdbId, mode, beforeMinutes)
    }

    /** Switches every show's mode; each keeps the lead time it was given in its own sheet. */
    fun setReminderForAll(mode: CalendarReminderMode) {
        followStore.setReminderForAll(mode)
    }

    suspend fun refreshSeries(series: FollowedSeries): Result<List<CalendarDay>> =
        repository.refreshTrackedSeries(series)

    suspend fun seriesCalendar(
        entry: CalendarEntry,
        forceRefresh: Boolean = false,
        onPreview: (List<CalendarDay>) -> Unit = {},
    ): Result<List<CalendarDay>> {
        if (entry.episode.isMovie) {
            return loadCalendarWithDeadline {
                repository.movieCalendar(entry.episode, forceRefresh = forceRefresh, onPreview = onPreview)
            }
        }
        val current = followStore.followed.value.firstOrNull { it.tmdbId == entry.episode.showTmdbId }
        val series =
            entry.toFollowedSeries(current)
                ?: return Result.success(listOf(CalendarDay(entry.episode.airDate, listOf(entry))))
        return loadCalendarWithDeadline {
            repository.seriesCalendar(
                series,
                forceRefresh = forceRefresh,
                onPreview = onPreview,
            )
        }
    }

    suspend fun enrichResourceDetails(days: List<CalendarDay>): Result<List<CalendarDay>> =
        repository.enrichResourceDetails(days)

    fun exportCalendar(days: List<CalendarDay>): String = buildCalendarIcs(days)

    fun scheduleChanges(): List<OfficialScheduleChange> = repository.scheduleChanges()

    /** Authenticated series artwork fallback for auto-tracked Emby titles. */
    fun trackingPosterUrls(series: FollowedSeries): List<String> {
        val serverId = series.serverId ?: return emptyList()
        val itemId = series.seriesItemId ?: return emptyList()
        val server = registry.serverById(serverId) ?: return emptyList()
        return listOfNotNull(
            EmbyImages.primary(
                baseUrl = server.baseUrl,
                itemId = itemId,
                tag = null,
                maxHeight = 300,
                accessToken = server.accessToken,
            ),
        )
    }

    suspend fun resolvedTrackingPosterUrls(series: FollowedSeries): List<String> = repository.trackingPosterUrls(series)

    fun acknowledgeScheduleChanges() {
        repository.acknowledgeScheduleChanges()
    }

    init {
        var lastResumeRefreshEpochMs = 0L
        lifecycle.doOnResume {
            val now = currentEpochMillis()
            if (lastResumeRefreshEpochMs == 0L) {
                lastResumeRefreshEpochMs = now
            } else if (now - lastResumeRefreshEpochMs >= RESUME_REFRESH_INTERVAL_MS) {
                lastResumeRefreshEpochMs = now
                store.accept(CalendarIntent.Reload)
            }
        }
        // Reminder-only edits do not change rows or library status. Observe only the fields
        // that affect which titles are tracked so changing "提前 30 分钟" cannot fan out into
        // a full TMDB + Emby refresh.
        scope.launch {
            followStore.followed
                .map { followed ->
                    followed.map {
                        listOf(
                            it.tmdbId.toString(),
                            it.title,
                            it.year?.toString().orEmpty(),
                            it.serverId.orEmpty(),
                            it.seriesItemId.orEmpty(),
                        )
                    }
                }.distinctUntilChanged()
                .drop(1)
                .collect {
                    store.accept(CalendarIntent.Reload)
                }
        }
        scope.launch {
            registry.data
                .map { data -> data.servers.map { it.id } }
                .distinctUntilChanged()
                .drop(1)
                .collect {
                    store.accept(CalendarIntent.Reload)
                }
        }
        lifecycle.doOnDestroy(store::dispose)
    }

    private companion object {
        const val RESUME_REFRESH_INTERVAL_MS = 2 * 60_000L
    }
}

internal fun CalendarEntry.toFollowedSeries(existing: FollowedSeries? = null): FollowedSeries? {
    if (!episode.canFollow) return null
    return FollowedSeries(
        tmdbId = episode.showTmdbId,
        title = episode.showTitle,
        year = existing?.year,
        posterPath = episode.posterPath ?: existing?.posterPath,
        serverId = serverId ?: sources.firstOrNull()?.serverId ?: existing?.serverId,
        seriesItemId = seriesItemId ?: sources.firstNotNullOfOrNull { it.seriesItemId } ?: existing?.seriesItemId,
        reminderMode = existing?.reminderMode ?: CalendarReminderMode.Off,
        remindBeforeMinutes = existing?.remindBeforeMinutes ?: 30,
    )
}
