package com.yfuse.feature.home

import androidx.compose.runtime.Immutable
import com.arkivanov.mvikotlin.core.store.Reducer
import com.arkivanov.mvikotlin.core.store.Store
import com.arkivanov.mvikotlin.core.store.StoreFactory
import com.arkivanov.mvikotlin.extensions.coroutines.CoroutineExecutor
import com.arkivanov.mvikotlin.extensions.coroutines.coroutineBootstrapper
import com.yfuse.core.data.EmbyRepository
import com.yfuse.core.data.FAVORITES_COLLECTION_ID
import com.yfuse.core.data.ServerRegistry
import com.yfuse.core.data.TmdbHomeCache
import com.yfuse.core.data.TmdbHomeRefresh
import com.yfuse.core.data.TmdbRecommendationException
import com.yfuse.core.data.TmdbRecommendationFailure
import com.yfuse.core.data.TmdbRepository
import com.yfuse.core.data.WATCH_LATER_COLLECTION_ID
import com.yfuse.core.designsystem.UndoWindow
import com.yfuse.core.logging.AppLog
import com.yfuse.core.model.CarouselBatch
import com.yfuse.core.model.HomeContent
import com.yfuse.core.model.MediaItem
import com.yfuse.core.model.SavedServer
import com.yfuse.core.model.TmdbHome
import com.yfuse.core.model.TmdbItem
import com.yfuse.core.model.TmdbRow
import com.yfuse.core.model.TmdbRowTitles
import com.yfuse.core.model.carouselKey
import com.yfuse.core.model.deduplicatePlaybackHistory
import com.yfuse.core.model.featuredSlidesForDay
import com.yfuse.core.model.selectCarouselBatch
import com.yfuse.core.network.knownUnavailableEndpointReason
import com.yfuse.core.network.toUserMessage
import com.yfuse.core.personal.toPersonalMediaRef
import com.yfuse.core.sync.ServerSyncManager
import com.yfuse.core.sync.UnqueuedFavoriteFailure
import com.yfuse.core.sync.playback.PlaybackSyncManager
import com.yfuse.core.sync.setFavorite
import com.yfuse.core.sync.setPlayed
import com.yfuse.core.sync.watchKey
import com.yfuse.core.sync.watchMatchKeys
import com.yfuse.core.util.LatestWins
import com.yfuse.core.util.currentIsoDate
import com.yfuse.feature.library.flagChangeMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * Immutable: every property down to the models is a `val`, the lists are read-only and the
 * store only replaces the state through copy(). Without the promise Compose could not prove
 * the `List` fields unchanged and treated the whole state as unstable.
 */
@Immutable
data class HomeState(
    val loading: Boolean = true,
    /**
     * A refresh the user asked for by pulling the page down.
     *
     * Separate from [loading] because the two want different chrome: the first load has
     * nothing on screen and shows skeletons, while a pull already has the page under it
     * and only needs the indicator it dragged into view.
     */
    val refreshing: Boolean = false,
    val libraryLoading: Boolean = false,
    val libraryRefreshing: Boolean = false,
    val libraryError: String? = null,
    val content: TmdbHome = TmdbHome(),
    /**
     * Recomputed on every load: the app can outlive midnight, and 今日精选 that is still
     * yesterday's after the date has turned is the bug this field exists to prevent.
     */
    val today: String = currentIsoDate(),
    val featuredCarousel: CarouselBatch<TmdbItem>? = null,
    /**
     * The server [resume] was loaded from, kept beside it rather than read from the
     * registry at draw time. The row is addressed by item id against one server's base
     * URL and token: holding the two apart let 媒体库's 切换服务器 move the URLs to the new
     * server while these items still belonged to the old one, and every card went blank.
     */
    val server: SavedServer? = null,
    /** 继续观看 — aggregated from every signed-in server. */
    val resume: List<HomeResumeEntry> = emptyList(),
    val nextUp: List<HomeResumeEntry> = emptyList(),
    /** Server-owned shelves loaded alongside continue-watching, never confused with TMDB rows. */
    val libraryContent: List<HomeLibraryContent> = emptyList(),
    val resolving: Boolean = false,
    val error: String? = null,
    /** A recommendation refresh was incomplete or failed; server library state is independent. */
    val recommendationNotice: String? = null,
    val actionMessage: String? = null,
    /**
     * Set while [actionMessage] offers 撤销 for cards taken off 继续观看, or marked watched — one from
     * its 浮起菜单, several from 全部's 编辑: what the 撤销 names, the card's [HomeResumeEntry.key] or
     * every card's for several.
     */
    val resumeUndoKey: String? = null,
) {
    /** Today's first slide and the complete daily mix use the same selection rule. */
    val featuredToday: TmdbItem? get() = featuredSlides.firstOrNull()

    /**
     * Computed once per state instance: the slide mix runs a multi-step pipeline over the whole
     * catalog, and a `get()` would repeat it on every read (the hero reads it on every
     * recomposition). State copies are cheap and only happen on real changes.
     */
    val featuredSlides: List<TmdbItem> by lazy { featuredCarousel?.items ?: content.featuredSlidesForDay(today) }

    val recentAdded: List<HomeResumeEntry>
        get() =
            libraryContent
                .flatMap { source ->
                    source.content.rows
                        .filterNot { it.libraryId in PERSONAL_COLLECTION_IDS }
                        .flatMap { row -> row.items.map { HomeResumeEntry(it, source.server) } }
                }.distinctBy { it.server.id to it.item.id }
                .take(16)

    val favorites: List<HomeResumeEntry>
        get() =
            libraryContent
                .flatMap { source ->
                    source.content.rows
                        .filter { it.libraryId == FAVORITES_COLLECTION_ID }
                        .flatMap { row -> row.items.map { HomeResumeEntry(it, source.server) } }
                }.distinctBy { it.server.id to it.item.id }
                .take(16)

    /**
     * How many favourites the servers hold in all. Each server only lends its newest few to the
     * home page, and [favorites] keeps the first sixteen of those, so 全部 says what it leaves out.
     */
    val favoritesTotal: Int
        get() =
            libraryContent.sumOf { source ->
                source.content.rows
                    .firstOrNull { it.libraryId == FAVORITES_COLLECTION_ID }
                    ?.totalCount ?: 0
            }
}

data class HomeResumeEntry(
    val item: MediaItem,
    val server: SavedServer,
) {
    /** One title on one server, whatever its progress says at the moment. */
    val key: String get() = "${server.id}:${item.id}"
}

/**
 * [entry] back where it was on 继续观看 after a 撤销, or last when the shelf has since grown
 * shorter. A reload in between may already have brought it back, and it is not listed twice.
 */
internal fun List<HomeResumeEntry>.restoring(
    entry: HomeResumeEntry,
    index: Int,
): List<HomeResumeEntry> {
    val rest = filterNot { it.key == entry.key }
    val at = index.coerceIn(0, rest.size)
    return rest.take(at) + entry + rest.drop(at)
}

/**
 * Several cards back after one 撤销, each an entry and where it was on the shelf before any of them
 * left. They go back from the first place to the last, so each place counts the ones already back.
 */
internal fun List<HomeResumeEntry>.restoringAll(cards: List<Pair<HomeResumeEntry, Int>>): List<HomeResumeEntry> =
    cards.sortedBy { it.second }.fold(this) { shelf, (entry, index) -> shelf.restoring(entry, index) }

/**
 * What the toast says for cards taken off 继续观看, or marked watched: the card's title, or the first
 * card's and how many. Several are named too: a toast re-posts only on a new message, so two batches
 * in a row that read alike would leave the second without its 撤销. The next batch cannot lead with a
 * card this one still holds.
 */
internal fun heldCardsMessage(
    titles: List<String>,
    watched: Boolean,
): String {
    val first = titles.firstOrNull().orEmpty()
    val several = titles.size > 1
    return when {
        watched && several -> "已将「$first」等 ${titles.size} 项标记为已看"
        watched -> "已标记为已看「$first」"
        several -> "已从继续观看移除「$first」等 ${titles.size} 项"
        else -> "已从继续观看移除「$first」"
    }
}

private fun MediaItem.tmdbProviderId() =
    providerIds.entries
        .firstOrNull { it.key.equals("tmdb", true) }
        ?.value
        ?.toIntOrNull()

private fun TmdbItem.acceptsProviderHit(candidate: MediaItem): Boolean {
    val expected = if (mediaType == "tv") "Series" else "Movie"
    return candidate.type == expected && candidate.tmdbProviderId()?.let { it == id } != false
}

/** Keep playback, opening and favourite writes on the same media type when falling back by name. */
internal fun TmdbItem.matchRecommendation(candidates: List<MediaItem>): MediaItem? {
    val releaseYear = year?.toIntOrNull()
    val matches =
        candidates.filter { candidate ->
            acceptsProviderHit(candidate) &&
                candidate.title.equals(title, ignoreCase = true) &&
                (releaseYear == null || candidate.year == releaseYear)
        }
    return matches.firstOrNull { it.tmdbProviderId() == id } ?: matches.singleOrNull()
}

data class HomeLibraryContent(
    val content: HomeContent,
    val server: SavedServer,
)

sealed interface HomeIntent {
    data object Retry : HomeIntent

    /** The same reload as [Retry], reported as a pull rather than as a first load. */
    data object Refresh : HomeIntent

    /** Check on visibility/resume and while the home page remains open overnight. */
    data object RefreshRecommendationsIfStale : HomeIntent

    /** Returning from detail may have changed watched state without changing recommendations. */
    data object RefreshLibrary : HomeIntent

    /** The one-shot 提示 has been on screen long enough — see [ActionToast]. */
    data object DismissMessage : HomeIntent

    /** Tapping a TMDB pick: play it if the library has it, else show its info. */
    data class Open(
        val item: TmdbItem,
    ) : HomeIntent

    /** Hero primary action: play a matched library title immediately. */
    data class Play(
        val item: TmdbItem,
    ) : HomeIntent

    data class Favorite(
        val item: TmdbItem,
    ) : HomeIntent

    /** Tapping a 继续观看 card goes straight to the library item. */
    data class OpenResume(
        val entry: HomeResumeEntry,
    ) : HomeIntent

    /**
     * 浮起菜单 on a library card: play it from where it was left, or from the start. A series
     * starts at its next episode either way — the player resolves that, not this store.
     */
    data class PlayEntry(
        val entry: HomeResumeEntry,
        val fromStart: Boolean = false,
    ) : HomeIntent

    /** 浮起菜单: 收藏 or 取消收藏 a library title without opening it. */
    data class SetEntryFavorite(
        val entry: HomeResumeEntry,
        val favorite: Boolean,
    ) : HomeIntent

    /**
     * 浮起菜单: 标记为已看 or 未看. The shelves reload afterwards: a watched title leaves 继续观看.
     *
     * [undoable] where the page shows a toast: 标记为已看 then takes the card off at once and waits out
     * its 撤销 before anything is written, so taking it back leaves the resume point where it was
     * rather than trying to rebuild it. The television shows no toast, and writes at once.
     */
    data class SetEntryPlayed(
        val entry: HomeResumeEntry,
        val played: Boolean,
        val undoable: Boolean = false,
    ) : HomeIntent

    /** 浮起菜单: 稍后看, the same server list 详情 adds to. */
    data class AddEntryToWatchLater(
        val entry: HomeResumeEntry,
    ) : HomeIntent

    /**
     * 浮起菜单: 从继续观看移除. The card goes at once and the toast offers 撤销; the title only
     * starts over once that toast has gone (see [com.yfuse.core.designsystem.UndoWindow]).
     */
    data class RemoveFromResume(
        val entry: HomeResumeEntry,
    ) : HomeIntent

    /** 全部's 编辑: [entries] off 继续观看 together, as [RemoveFromResume] takes one — one toast, one 撤销. */
    data class RemoveEntriesFromResume(
        val entries: List<HomeResumeEntry>,
    ) : HomeIntent

    /**
     * 全部's 编辑: [entries] marked watched together, held for their 撤销 as an undoable
     * [SetEntryPlayed] is — one toast, and one 撤销 for all of them.
     */
    data class MarkEntriesWatched(
        val entries: List<HomeResumeEntry>,
    ) : HomeIntent

    /** The toast's 撤销 for a removal or a watched mark: [key] is the [HomeState.resumeUndoKey] it offered. */
    data class UndoResumeChange(
        val key: String,
    ) : HomeIntent

    /** 标记已看 / 标记未看 from a library card's long press. */
    data class SetPlayed(
        val entry: HomeResumeEntry,
        val value: Boolean,
    ) : HomeIntent
}

sealed interface HomeLabel {
    data class OpenEmbyItem(
        val serverId: String,
        val itemId: String,
    ) : HomeLabel

    data class OpenTmdbItem(
        val item: TmdbItem,
        val embyItemId: String?,
    ) : HomeLabel

    data class PlayEmbyItem(
        val serverId: String,
        val itemId: String,
        val isSeries: Boolean = false,
        /** Where to start; 0 plays from the beginning. Ignored for a series unless [fromStart] is true. */
        val startPositionTicks: Long = 0L,
        val fromStart: Boolean = false,
    ) : HomeLabel
}

private sealed interface Action {
    /** TMDB recommendations, which belong to no server and are fetched once. */
    data object Load : Action

    /** The signed-in server, and every change to it while this store is alive. */
    data class Servers(
        val default: SavedServer?,
        val servers: List<SavedServer>,
    ) : Action

    /** Local or cloud-pulled playback progress changed while this page is alive. */
    data object LocalProgressChanged : Action
}

private sealed interface Msg {
    data object ProfileChanged : Msg

    data class RecommendationDay(
        val date: String,
        val carousel: CarouselBatch<TmdbItem>?,
    ) : Msg

    data class Loading(
        val refresh: Boolean,
    ) : Msg

    data class Cached(
        val content: TmdbHome,
        val date: String,
        val carousel: CarouselBatch<TmdbItem>?,
    ) : Msg

    data class Loaded(
        val content: TmdbHome,
        val date: String,
        val carousel: CarouselBatch<TmdbItem>?,
        val notice: String? = null,
    ) : Msg

    data class ResumeLoaded(
        val items: List<HomeResumeEntry>,
    ) : Msg

    data class NextUpLoaded(
        val items: List<HomeResumeEntry>,
    ) : Msg

    data class LibraryLoaded(
        val content: List<HomeLibraryContent>,
        val error: String? = null,
    ) : Msg

    data class LibraryLoading(
        val refresh: Boolean,
    ) : Msg

    data class Server(
        val value: SavedServer?,
    ) : Msg

    data class Failed(
        val message: String,
        val date: String,
        val carousel: CarouselBatch<TmdbItem>?,
    ) : Msg

    data class Resolving(
        val value: Boolean,
    ) : Msg

    data class ActionMessage(
        val value: String?,
    ) : Msg

    /**
     * Taken off 继续观看 — and off 下一集 too when marked watched ([watched]) — and waiting out their
     * 撤销, with nothing written yet. [undoKey] is what that 撤销 names.
     */
    data class CardsHeld(
        val entries: List<HomeResumeEntry>,
        val watched: Boolean,
        val undoKey: String,
    ) : Msg

    /** 撤销: the cards back on the shelves they left, each where it was. */
    data class CardsRestored(
        val cards: List<HeldCard>,
    ) : Msg

    data class PlayedChanged(
        val serverId: String,
        val itemId: String,
        val value: Boolean,
    ) : Msg
}

/** One card of a held change: where it goes back on 继续观看 and on 下一集, -1 where it was not there. */
private class HeldCard(
    val entry: HomeResumeEntry,
    val resumeIndex: Int,
    val nextUpIndex: Int,
)

/**
 * Cards' change waiting out its 撤销: taken off 继续观看, or marked watched ([watched]) — one card from
 * its 浮起菜单, several from 全部's 编辑. They have left their shelves and nothing has been written
 * yet; one 撤销 puts every one of them back.
 */
private class HeldCardChange(
    val cards: List<HeldCard>,
    val watched: Boolean,
) {
    /** What the toast's 撤销 names: one card's own key, every card's for several. */
    val key: String = cards.joinToString("\n") { it.entry.key }
}

private const val RECOMMENDATIONS_UNAVAILABLE_MESSAGE =
    "影视推荐服务暂时不可用，请稍后重试"
private val RECOMMENDATION_ROW_ORDER =
    listOf(TmdbRowTitles.POPULAR, TmdbRowTitles.LATEST, TmdbRowTitles.NOW_PLAYING, TmdbRowTitles.UPCOMING)
private const val MAX_MERGED_FEATURED = 21

/** 我的收藏 and 稍后观看 rows: identified by their fixed collection ids, never by their titles. */
private val PERSONAL_COLLECTION_IDS = setOf(FAVORITES_COLLECTION_ID, WATCH_LATER_COLLECTION_ID)
private const val MAX_MERGED_ROW_ITEMS = 80

internal data class HomeRecommendationUpdate(
    val content: TmdbHome,
    val usedPreviousContent: Boolean,
)

/** Only failed feeds retain old entries. A successfully refreshed empty shelf clears its old items. */
internal fun mergeRecommendationRefresh(
    previous: TmdbHome,
    refresh: TmdbHomeRefresh,
): HomeRecommendationUpdate {
    if (refresh.incompleteRows.isEmpty()) return HomeRecommendationUpdate(refresh.content, false)
    var usedPrevious = false

    fun mergeItems(
        fresh: List<TmdbItem>,
        old: List<TmdbItem>,
        limit: Int,
    ): List<TmdbItem> {
        val freshIds = fresh.mapTo(mutableSetOf()) { it.mediaType to it.id }
        val merged = (fresh + old).distinctBy { it.mediaType to it.id }.take(limit)
        if (merged.any { (it.mediaType to it.id) !in freshIds }) usedPrevious = true
        return merged
    }

    val newRows = refresh.content.rows.associateBy { it.shelfKey }
    val oldRows = previous.rows.associateBy { it.shelfKey }
    val titles =
        (
            RECOMMENDATION_ROW_ORDER.map(TmdbRowTitles::key) + refresh.content.rows.map { it.shelfKey } +
                previous.rows.map { it.shelfKey }
        ).distinct()
    val rows =
        titles.mapNotNull { title ->
            if (title in refresh.incompleteRows.map(TmdbRowTitles::key)) {
                val items =
                    mergeItems(newRows[title]?.items.orEmpty(), oldRows[title]?.items.orEmpty(), MAX_MERGED_ROW_ITEMS)
                items.takeIf { it.isNotEmpty() }?.let { TmdbRow(TmdbRowTitles.label(title), it, title) }
            } else {
                newRows[title]
            }
        }
    val featured =
        if (TmdbRowTitles.POPULAR in refresh.incompleteRows) {
            mergeItems(refresh.content.featured, previous.featured, MAX_MERGED_FEATURED)
        } else {
            refresh.content.featured
        }
    return HomeRecommendationUpdate(TmdbHome(featured, rows), usedPrevious)
}

internal fun recommendationFailureMessage(failure: TmdbRecommendationFailure?): String =
    when (failure) {
        TmdbRecommendationFailure.AUTHORIZATION ->
            "影视推荐服务认证失败，请更新应用或联系维护者"
        TmdbRecommendationFailure.ACCESS_DENIED ->
            "影视推荐服务拒绝访问，请检查网络、代理或授权配置后重试"
        TmdbRecommendationFailure.RATE_LIMITED -> "影视推荐请求过于频繁，请稍后重试"
        TmdbRecommendationFailure.TIMEOUT -> "影视推荐请求超时，请检查网络后重试"
        TmdbRecommendationFailure.NETWORK -> "无法连接影视推荐服务，请检查网络或代理后重试"
        TmdbRecommendationFailure.INVALID_RESPONSE -> "影视推荐服务返回的数据异常，请稍后重试或更新应用"
        TmdbRecommendationFailure.EMPTY -> "影视推荐服务暂未返回可用内容，请稍后重试"
        TmdbRecommendationFailure.SERVICE, null -> RECOMMENDATIONS_UNAVAILABLE_MESSAGE
    }

private fun partialRecommendationNotice(
    failure: TmdbRecommendationFailure?,
    usedPreviousContent: Boolean,
): String =
    buildString {
        append("部分推荐未更新")
        failure?.let { append("：${recommendationFailureMessage(it)}") }
        if (usedPreviousContent) append("；未更新的内容保留上次结果")
    }

/**
 * A synchronous Settings write cannot be interrupted once it starts. Serializing writes
 * guarantees that a newer successful refresh always lands after an older canceled one.
 */
internal class RecommendationCacheWriter(
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val persist: suspend (TmdbHome) -> Unit,
) {
    private val mutex = Mutex()

    suspend fun write(content: TmdbHome) =
        withContext(dispatcher) {
            mutex.withLock { persist(content) }
        }
}

private data class HomeServerConnection(
    val serverId: String,
    val baseUrl: String,
    val userId: String,
    val accessToken: String,
)

private fun SavedServer.homeConnection(): HomeServerConnection =
    HomeServerConnection(
        serverId = id,
        baseUrl = baseUrl,
        userId = userId,
        accessToken = accessToken,
    )

class HomeStoreFactory(
    private val storeFactory: StoreFactory,
    private val tmdb: TmdbRepository,
    private val emby: EmbyRepository,
    private val registry: ServerRegistry,
    private val cache: TmdbHomeCache,
    private val syncManager: ServerSyncManager? = null,
    private val cacheDispatcher: CoroutineDispatcher = Dispatchers.Default,
    /**
     * Starts a title over on this device, which is what takes it off 继续观看 — the shelf is
     * built from local progress. Null where there is no local store, and the row is not offered.
     */
    private val forgetResume: ((serverId: String, itemId: String) -> Unit)? = null,
    /** The device-local progress 继续观看 and 下一集 are built from; see [HomeIntent.SetPlayed]. */
    private val playbackSync: PlaybackSyncManager? = null,
    /** Library hub and discovery have independent loading and failure boundaries. */
    private val recommendationsEnabled: Boolean = true,
    private val libraryEnabled: Boolean = true,
    private val initialRecommendationsLoad: Boolean = true,
    private val currentDate: () -> String = ::currentIsoDate,
) {
    fun create(): Store<HomeIntent, HomeState, HomeLabel> =
        storeFactory.create(
            name = "HomeStore",
            initialState =
                HomeState(
                    loading = recommendationsEnabled && initialRecommendationsLoad,
                    today = currentDate(),
                ),
            bootstrapper =
                coroutineBootstrapper<Action> {
                    if (recommendationsEnabled && initialRecommendationsLoad) dispatch(Action.Load)
                    // 继续观看 belongs to one server, and which server that is changes under
                    // this store's feet: 媒体库's 切换服务器 writes straight to the registry.
                    // Read once at startup, this row outlived the server it came from.
                    if (libraryEnabled) {
                        registry.data
                            .map { it.defaultServer to it.servers }
                            .distinctUntilChanged()
                            .onEach { (default, servers) -> dispatch(Action.Servers(default, servers)) }
                            .launchIn(this)
                        playbackSync
                            ?.changes
                            ?.drop(1)
                            ?.onEach { dispatch(Action.LocalProgressChanged) }
                            ?.launchIn(this)
                    }
                },
            executorFactory = ::ExecutorImpl,
            reducer = ReducerImpl(),
        )

    private inner class ExecutorImpl : CoroutineExecutor<HomeIntent, Action, HomeState, Msg, HomeLabel>() {
        private val recommendations = LatestWins(scope)
        private val recommendationCacheWriter =
            RecommendationCacheWriter(
                dispatcher = cacheDispatcher,
                persist = { cache.write(it) },
            )
        private val resumeLoad = LatestWins(scope)
        private val nextUpLoad = LatestWins(scope)
        private var resumeConnection: List<HomeServerConnection> = emptyList()
        private var lastLibraryRevisit: kotlin.time.TimeMark? = null
        private val cardChanges = UndoWindow(::commitCardChange)
        private var owner = playbackSync?.playbackScopeToken

        /** Shared by both home rows so startup cannot fan out once per server twice. */
        private val homeRequestPermits = Semaphore(3)

        override fun executeAction(action: Action) {
            if (libraryEnabled && owner != playbackSync?.playbackScopeToken) {
                owner = playbackSync?.playbackScopeToken
                cardChanges.undo { true }
                resumeLoad.cancel()
                nextUpLoad.cancel()
                lastLibraryRevisit = null
                dispatch(Msg.ProfileChanged)
                val data = registry.data.value
                dispatch(Msg.Server(data.defaultServer))
                loadResume(data.servers, force = true)
                loadNextUp(data.servers)
                if (action != Action.Load) return
            }
            when (action) {
                Action.Load -> loadRecommendations()
                is Action.Servers -> {
                    dispatch(Msg.Server(action.default))
                    loadResume(action.servers)
                    loadNextUp(action.servers)
                }
                Action.LocalProgressChanged -> reprojectLocalResume()
            }
        }

        override fun executeIntent(intent: HomeIntent) {
            when (intent) {
                HomeIntent.Retry -> {
                    if (recommendationsEnabled) loadRecommendations()
                    if (libraryEnabled) {
                        loadResume(registry.data.value.servers, force = true)
                        loadNextUp(registry.data.value.servers)
                    }
                }
                HomeIntent.Refresh -> {
                    if (recommendationsEnabled) loadRecommendations(refresh = true)
                    if (libraryEnabled) {
                        loadResume(registry.data.value.servers, force = true, refresh = true)
                        loadNextUp(registry.data.value.servers)
                    }
                }
                HomeIntent.RefreshRecommendationsIfStale -> {
                    if (!recommendationsEnabled || state().content.isEmpty || recommendations.isActive) return
                    val date = currentDate()
                    if (state().today == date) return
                    // Rotate cached titles immediately, even offline. One automatic attempt per
                    // day avoids a request storm on failure; manual refresh remains available.
                    dispatch(Msg.RecommendationDay(date, selectCarousel(state().content, date)))
                    loadRecommendations()
                }
                HomeIntent.RefreshLibrary -> {
                    if (!libraryEnabled) return
                    reprojectLocalResume()
                    if (resumeLoad.isActive || nextUpLoad.isActive) return
                    if (lastLibraryRevisit?.elapsedNow()?.inWholeMilliseconds?.let { it < 15_000L } == true) return
                    lastLibraryRevisit =
                        kotlin.time.TimeSource.Monotonic
                            .markNow()
                    loadResume(registry.data.value.servers, force = true)
                    loadNextUp(registry.data.value.servers)
                }
                HomeIntent.DismissMessage -> {
                    dispatch(Msg.ActionMessage(null))
                    cardChanges.settle()
                }
                is HomeIntent.Open -> resolve(intent.item, play = false)
                is HomeIntent.Play -> resolve(intent.item, play = true)
                is HomeIntent.Favorite -> favorite(intent.item)
                is HomeIntent.OpenResume ->
                    publish(
                        HomeLabel.OpenEmbyItem(intent.entry.server.id, intent.entry.item.id),
                    )
                is HomeIntent.SetPlayed -> setPlayed(listOf(intent.entry), intent.value)
                is HomeIntent.PlayEntry -> {
                    val item = intent.entry.item
                    if (intent.fromStart && item.type != "Series") {
                        playbackSync?.markRestarted(
                            mediaKey = item.providerIds.watchKey(item.id),
                            aliases =
                                watchMatchKeys(
                                    ownProviderIds = item.providerIds,
                                    fallbackId = item.id,
                                ),
                            serverId = intent.entry.server.id,
                            serverItemId = item.id,
                        )
                    }
                    publish(
                        HomeLabel.PlayEmbyItem(
                            serverId = intent.entry.server.id,
                            itemId = item.id,
                            isSeries = item.type == "Series",
                            startPositionTicks = if (intent.fromStart) 0L else item.resumePositionTicks ?: 0L,
                            fromStart = intent.fromStart,
                        ),
                    )
                }
                is HomeIntent.SetEntryFavorite -> writeEntryFlag(intent.entry, favorite = intent.favorite)
                is HomeIntent.SetEntryPlayed ->
                    if (intent.played && intent.undoable) {
                        holdWatched(listOf(intent.entry))
                    } else {
                        setPlayed(listOf(intent.entry), intent.played)
                    }
                is HomeIntent.MarkEntriesWatched -> holdWatched(intent.entries)
                is HomeIntent.AddEntryToWatchLater -> addToWatchLater(intent.entry)
                is HomeIntent.RemoveFromResume -> removeFromResume(listOf(intent.entry))
                is HomeIntent.RemoveEntriesFromResume -> removeFromResume(intent.entries)
                is HomeIntent.UndoResumeChange ->
                    cardChanges
                        .undo { it.key == intent.key }
                        ?.let { dispatch(Msg.CardsRestored(it.cards)) }
            }
        }

        private fun reprojectLocalResume() {
            val sync = playbackSync ?: return
            val current = state().resume
            if (current.isEmpty()) return
            val projected =
                current.mapNotNull { entry ->
                    sync.projectResumeItem(entry.server.id, entry.item)?.let { updated ->
                        if (updated == entry.item) entry else entry.copy(item = updated)
                    }
                }
            if (projected != current) {
                dispatch(Msg.ResumeLoaded(projected))
            }
        }

        private fun removeFromResume(entries: List<HomeResumeEntry>) {
            if (forgetResume == null) return
            val resume = state().resume
            // A card a reload has already taken off the shelf has no place to be put back in.
            val cards =
                entries.distinctBy { it.key }.mapNotNull { entry ->
                    val index = resume.indexOfFirst { it.key == entry.key }
                    if (index < 0) null else HeldCard(entry, resumeIndex = index, nextUpIndex = -1)
                }
            hold(cards, watched = false)
        }

        /**
         * 标记为已看 from a lift or from 全部's 编辑, 先做，给 5 秒撤销. It used to be written on the spot,
         * and a watched mark resets the place the title was stopped at, which no 撤销 could then give
         * back: now the cards leave their shelves at once and the write waits for the toast to go.
         */
        private fun holdWatched(entries: List<HomeResumeEntry>) {
            val state = state()
            val cards =
                entries.distinctBy { it.key }.map { entry ->
                    HeldCard(
                        entry,
                        resumeIndex = state.resume.indexOfFirst { it.key == entry.key },
                        nextUpIndex = state.nextUp.indexOfFirst { it.key == entry.key },
                    )
                }
            hold(cards, watched = true)
        }

        /** [cards] off their shelves under one toast and one 撤销; whatever that displaces is written now. */
        private fun hold(
            cards: List<HeldCard>,
            watched: Boolean,
        ) {
            if (cards.isEmpty()) return
            val change = HeldCardChange(cards, watched)
            cardChanges.hold(change)
            dispatch(Msg.CardsHeld(cards.map { it.entry }, watched, change.key))
        }

        private fun commitCardChange(change: HeldCardChange) {
            if (owner != playbackSync?.playbackScopeToken) return
            val entries = change.cards.map { it.entry }
            if (change.watched) {
                // The toast already said so; only a write that has to wait is reported again.
                setPlayed(entries, true, announce = false)
            } else {
                entries.forEach { forgetResume?.invoke(it.server.id, it.item.id) }
            }
        }

        /** The keys of cards waiting out their 撤销, which a reload meanwhile must not put back. */
        private fun heldKeys(watchedOnly: Boolean = false): Set<String> =
            cardChanges.current
                ?.takeIf { it.watched || !watchedOnly }
                ?.cards
                ?.mapTo(HashSet()) { it.entry.key }
                .orEmpty()

        private fun addToWatchLater(entry: HomeResumeEntry) {
            val mirror = syncManager?.watchLaterEdit(entry.item.toPersonalMediaRef(entry.server.id), true)
            scope.launch {
                emby
                    .addToWatchLater(entry.server, entry.item.id)
                    .onSuccess {
                        mirror?.invoke()
                        dispatch(Msg.ActionMessage("已加入稍后观看"))
                    }.onFailure {
                        AppLog.warning(
                            category = "feature.home",
                            event = "watch_later_failed",
                            message = "Home lift-menu watch-later write failed",
                            throwable = it,
                            attributes = mapOf("serverId" to entry.server.id),
                        )
                        dispatch(Msg.ActionMessage(it.toUserMessage("加入稍后观看失败")))
                    }
            }
        }

        /**
         * One flag on one library title, from a 浮起菜单. Reported in the page's own toast, and the
         * library shelves are read again so the poster shows the change: a title marked watched
         * leaves 继续观看, one un-favourited leaves 我的收藏.
         */
        private fun writeEntryFlag(
            entry: HomeResumeEntry,
            favorite: Boolean? = null,
            played: Boolean? = null,
        ) {
            val server = entry.server
            val item = entry.item
            scope.launch {
                val result =
                    when {
                        favorite != null ->
                            syncManager?.setFavorite(server, item.toPersonalMediaRef(server.id), favorite)
                                ?: emby.setFavorite(server, item.id, favorite)
                        played != null ->
                            syncManager?.setPlayed(server, item.toPersonalMediaRef(server.id), played)
                                ?: emby.setPlayed(server, item.id, played)
                        else -> return@launch
                    }
                result
                    .onSuccess {
                        dispatch(Msg.ActionMessage(flagChangeMessage(favorite = favorite, played = played)))
                        loadResume(registry.data.value.servers, force = true)
                    }.onFailure {
                        AppLog.warning(
                            category = "feature.home",
                            event = "entry_flag_failed",
                            message = "Home lift-menu flag write failed",
                            throwable = it,
                            attributes = mapOf("serverId" to server.id),
                        )
                        // Through the sync manager the write stays queued and the change stands.
                        val message =
                            if (syncManager != null && it !is UnqueuedFavoriteFailure) {
                                flagChangeMessage(favorite = favorite, played = played, queued = true)
                            } else {
                                it.toUserMessage("操作失败")
                            }
                        dispatch(Msg.ActionMessage(message))
                    }
            }
        }

        /**
         * 继续观看 and 下一集 are built from this device's own progress records, not from the
         * server's, so the decision is written there first — the record and keys the detail
         * page's 标记已看 writes — and then queued for the server. With only the server write the
         * card stayed where it was, whatever the server answered.
         */
        private fun setPlayed(
            entries: List<HomeResumeEntry>,
            value: Boolean,
            /** False once the toast of a held change has already said it; failures are still told. */
            announce: Boolean = true,
        ) {
            val marked = entries.mapNotNull { entry -> registry.serverById(entry.server.id)?.let { entry to it } }
            if (marked.size < entries.size) dispatch(Msg.ActionMessage("原服务器已不可用，未能标记"))
            if (marked.isEmpty()) return
            val local = playbackSync
            marked.forEach { (entry, server) ->
                val item = entry.item
                local?.markItemWatched(server.id, item, value)
                dispatch(Msg.PlayedChanged(server.id, item.id, value))
            }
            if (local != null) {
                // The show's next episode is due in 下一集 now, and only the record just written
                // can say so. Without that record a reload would only put the card back.
                loadResume(registry.data.value.servers, force = true)
                loadNextUp(registry.data.value.servers)
            }
            scope.launch {
                // Several titles are written side by side, and answered in one toast.
                val failure =
                    marked
                        .map { (entry, server) ->
                            async {
                                syncManager?.setPlayed(server, entry.item.toPersonalMediaRef(server.id), value)
                                    ?: emby.setPlayed(server, entry.item.id, value)
                            }
                        }.awaitAll()
                        .firstNotNullOfOrNull { it.exceptionOrNull() }
                if (failure == null && !announce) return@launch
                dispatch(
                    Msg.ActionMessage(
                        when {
                            failure == null -> if (value) "已标记为看过" else "已标记为未看"
                            // The sync manager keeps a failed write queued; a bare repository
                            // write is simply lost.
                            syncManager != null -> "服务器暂不可用，已看状态已排队同步"
                            else -> failure.toUserMessage("标记失败")
                        },
                    ),
                )
            }
        }

        private fun loadRecommendations(refresh: Boolean = false) {
            val request = recommendations.next()
            dispatch(Msg.Loading(refresh))
            val shouldReadCache = state().content.isEmpty
            recommendations.launch(request) {
                var previousCarousel = state().featuredCarousel
                if (shouldReadCache) {
                    val (cached, savedCarousel) =
                        withContext(cacheDispatcher) { cache.readCached() to cache.readCarousel() }
                    if (!request.isCurrent) return@launch
                    previousCarousel = savedCarousel ?: previousCarousel
                    val date = currentDate()
                    val todayCarousel = previousCarousel?.takeIf { it.date == date && it.items.isNotEmpty() }
                    val cachedContent = cached?.content ?: todayCarousel?.let { TmdbHome(featured = it.items) }
                    if (cachedContent != null) {
                        val carousel = todayCarousel ?: selectCarousel(cachedContent, date, previousCarousel)
                        // Fetched today already: that is the page, not a stand-in
                        // for it. The sixteen feed requests wait for a pull or a
                        // new day; a stale entry still shows first and refreshes.
                        if (!refresh && cached?.isFresh(date) == true) {
                            dispatch(Msg.Loaded(cachedContent, date, carousel))
                            return@launch
                        }
                        dispatch(Msg.Cached(cachedContent, date, carousel))
                        previousCarousel = carousel
                    }
                }

                val result = tmdb.refreshHome()
                if (!request.isCurrent) return@launch
                val refreshResult = result.getOrNull()
                if (refreshResult != null) {
                    val update = mergeRecommendationRefresh(state().content, refreshResult)
                    val complete = refreshResult.incompleteRows.isEmpty()
                    // A partial page must not make yesterday's full cache look fresh today.
                    if (complete) recommendationCacheWriter.write(update.content)
                    if (request.isCurrent) {
                        val date = currentDate()
                        dispatch(
                            Msg.Loaded(
                                content = update.content,
                                date = date,
                                carousel = selectCarousel(update.content, date, previousCarousel, rotate = refresh),
                                notice =
                                    if (complete) {
                                        null
                                    } else {
                                        partialRecommendationNotice(
                                            refreshResult.failure,
                                            update.usedPreviousContent,
                                        )
                                    },
                            ),
                        )
                    }
                } else {
                    val error = result.exceptionOrNull()
                    if (error is CancellationException) throw error
                    AppLog.warning(
                        category = "feature.home",
                        event = "recommendations_load_failed",
                        message = "Home recommendations failed to load",
                        throwable = error,
                    )
                    val date = currentDate()
                    val carousel =
                        if (refresh || state().today != date) {
                            selectCarousel(state().content, date, previousCarousel, rotate = refresh)
                        } else {
                            previousCarousel
                        }
                    dispatch(
                        Msg.Failed(
                            message = recommendationFailureMessage((error as? TmdbRecommendationException)?.failure),
                            date = date,
                            carousel = carousel,
                        ),
                    )
                }
            }
        }

        private fun selectCarousel(
            content: TmdbHome,
            date: String,
            previous: CarouselBatch<TmdbItem>? = state().featuredCarousel,
            rotate: Boolean = false,
        ): CarouselBatch<TmdbItem>? {
            val selected =
                previous.selectCarouselBatch(date, rotate, TmdbItem::carouselKey) { keep, recent ->
                    content.featuredSlidesForDay(date, recent, keep)
                }
            if (selected != null && selected != previous) cache.writeCarousel(selected)
            return selected
        }

        /** Loads every server independently so one slow or offline endpoint cannot blank the row. */
        private fun loadResume(
            servers: List<SavedServer>,
            force: Boolean = false,
            refresh: Boolean = false,
        ) {
            val availableServers = servers.filter { it.aggregateEnabled && it.knownUnavailableEndpointReason() == null }
            val connection = availableServers.map(SavedServer::homeConnection)
            if (!force && connection == resumeConnection) return
            resumeConnection = connection
            val request = resumeLoad.next()
            dispatch(Msg.LibraryLoading(refresh))
            if (availableServers.isEmpty()) {
                dispatch(Msg.ResumeLoaded(emptyList()))
                dispatch(Msg.LibraryLoaded(emptyList()))
                return
            }
            resumeLoad.launch(request) {
                val snapshots =
                    coroutineScope {
                        availableServers
                            .map { server ->
                                async {
                                    homeRequestPermits
                                        .withPermit { emby.homeContent(server) }
                                        .onFailure { error ->
                                            AppLog.warning(
                                                category = "feature.home",
                                                event = "resume_load_failed",
                                                message = "One server's continue-watching row failed to load",
                                                throwable = error,
                                                attributes = mapOf("serverId" to server.id),
                                            )
                                        }.getOrNull()
                                        ?.let { HomeLibraryContent(it, server) }
                                }
                            }.awaitAll()
                            .filterNotNull()
                    }
                if (ownsResumeLoad(request, connection)) {
                    // A card waiting out its 撤销 has not been written yet, so the server's
                    // list still has it; it stays off the shelf until the toast decides.
                    val held = heldKeys()
                    dispatch(
                        Msg.ResumeLoaded(
                            snapshots.flatMap { snapshot ->
                                snapshot.content.resume
                                    .map { HomeResumeEntry(it, snapshot.server) }
                                    .filterNot { it.key in held }
                            },
                        ),
                    )
                    dispatch(
                        Msg.LibraryLoaded(
                            snapshots,
                            error = if (snapshots.isEmpty()) "暂时无法连接来源服务器，请检查连接后重试" else null,
                        ),
                    )
                }
            }
        }

        private fun loadNextUp(servers: List<SavedServer>) {
            val request = nextUpLoad.next()
            val available = servers.filter { it.aggregateEnabled && it.knownUnavailableEndpointReason() == null }
            if (available.isEmpty()) {
                dispatch(Msg.NextUpLoaded(emptyList()))
                return
            }
            nextUpLoad.launch(request) {
                val entries =
                    coroutineScope {
                        available
                            .map { server ->
                                async {
                                    homeRequestPermits
                                        .withPermit { emby.nextUpEpisodes(server, 8) }
                                        .getOrDefault(emptyList())
                                        .map { HomeResumeEntry(it, server) }
                                }
                            }.awaitAll()
                            .flatten()
                    }
                // A newer load may have started while this one was in flight; its
                // answer wins, exactly as loadResume already guarantees for its row.
                if (request.isCurrent && owner == playbackSync?.playbackScopeToken) {
                    // An episode marked watched and waiting out its 撤销 is not due yet either.
                    val held = heldKeys(watchedOnly = true)
                    dispatch(
                        Msg.NextUpLoaded(
                            entries.distinctBy { it.server.id to it.item.id }.filterNot { it.key in held },
                        ),
                    )
                }
            }
        }

        private fun ownsResumeLoad(
            request: LatestWins.Ticket,
            connection: List<HomeServerConnection>,
        ): Boolean =
            request.isCurrent &&
                owner == playbackSync?.playbackScopeToken &&
                resumeConnection == connection &&
                registry.data.value.servers
                    .filter { it.aggregateEnabled && it.knownUnavailableEndpointReason() == null }
                    .map(SavedServer::homeConnection) == connection

        private fun resolve(
            item: TmdbItem,
            play: Boolean,
        ) {
            if (state().resolving) return
            val server = registry.defaultServer
            if (server == null) {
                publish(HomeLabel.OpenTmdbItem(item, null))
                return
            }
            dispatch(Msg.Resolving(true))
            scope.launch {
                val exactProviderMatch =
                    emby
                        .findByTmdbId(server, item.id, item.mediaType)
                        .getOrNull()
                        ?.takeIf(item::acceptsProviderHit)
                val titleCandidates =
                    if (exactProviderMatch == null) {
                        emby.search(server, item.title).getOrDefault(emptyList())
                    } else {
                        emptyList()
                    }
                val match = exactProviderMatch ?: item.matchRecommendation(titleCandidates)
                dispatch(Msg.Resolving(false))
                if (match != null) {
                    publish(
                        if (play) {
                            HomeLabel.PlayEmbyItem(server.id, match.id, isSeries = match.type == "Series")
                        } else {
                            HomeLabel.OpenEmbyItem(server.id, match.id)
                        },
                    )
                } else {
                    publish(HomeLabel.OpenTmdbItem(item, null))
                }
            }
        }

        private fun favorite(item: TmdbItem) {
            if (state().resolving) return
            val server =
                registry.defaultServer ?: run {
                    dispatch(Msg.ActionMessage("请先登录 Emby 服务器"))
                    return
                }
            dispatch(Msg.Resolving(true))
            scope.launch {
                val exact = emby.findByTmdbId(server, item.id, item.mediaType)
                val providerMatch = exact.getOrNull()?.takeIf(item::acceptsProviderHit)
                val candidates = if (providerMatch == null) emby.search(server, item.title) else null
                val match = providerMatch ?: item.matchRecommendation(candidates?.getOrNull().orEmpty())
                val lookupFailure = candidates?.exceptionOrNull() ?: exact.exceptionOrNull()
                if (match == null && lookupFailure != null) {
                    dispatch(Msg.Resolving(false))
                    dispatch(Msg.ActionMessage(lookupFailure.toUserMessage("查询媒体库失败，请重试")))
                    return@launch
                }
                if (match == null) {
                    dispatch(Msg.ActionMessage("媒体库中没有此资源，无法收藏"))
                } else {
                    val result =
                        syncManager?.setFavorite(
                            server = server,
                            media = match.toPersonalMediaRef(server.id),
                            value = true,
                        ) ?: emby.setFavorite(server, match.id, true)
                    result
                        .onSuccess { dispatch(Msg.ActionMessage("已加入收藏")) }
                        .onFailure {
                            AppLog.warning(
                                category = "feature.home",
                                event = "favorite_failed",
                                message = "Home favorite action failed",
                                throwable = it,
                                attributes = mapOf("serverId" to server.id),
                            )
                            val message =
                                if (syncManager != null && it !is UnqueuedFavoriteFailure) {
                                    flagChangeMessage(favorite = true, played = null, queued = true)
                                } else {
                                    it.toUserMessage("收藏失败，请重试")
                                }
                            dispatch(Msg.ActionMessage(message))
                        }
                }
                dispatch(Msg.Resolving(false))
            }
        }
    }

    private inner class ReducerImpl : Reducer<HomeState, Msg> {
        override fun HomeState.reduce(msg: Msg): HomeState =
            when (msg) {
                Msg.ProfileChanged ->
                    copy(
                        resume = emptyList(),
                        nextUp = emptyList(),
                        libraryContent = emptyList(),
                        libraryError = null,
                        resumeUndoKey = null,
                        actionMessage = null,
                    )
                is Msg.RecommendationDay -> copy(today = msg.date, featuredCarousel = msg.carousel)
                is Msg.Loading ->
                    copy(
                        loading = true,
                        refreshing = msg.refresh,
                        error = null,
                        recommendationNotice = null,
                    )
                is Msg.Cached ->
                    copy(
                        content = msg.content,
                        today = msg.date,
                        featuredCarousel = msg.carousel,
                    )
                is Msg.Loaded ->
                    copy(
                        loading = false,
                        refreshing = false,
                        content = msg.content,
                        today = msg.date,
                        error = null,
                        recommendationNotice = msg.notice,
                        featuredCarousel = msg.carousel,
                    )
                is Msg.ResumeLoaded ->
                    copy(resume = deduplicatePlaybackHistory(msg.items, { it.item }, { it.server.id }))
                is Msg.NextUpLoaded -> copy(nextUp = msg.items)
                is Msg.LibraryLoading ->
                    copy(
                        libraryLoading = true,
                        libraryRefreshing = msg.refresh,
                        libraryError = null,
                    )
                is Msg.LibraryLoaded ->
                    copy(
                        libraryContent = msg.content,
                        libraryLoading = false,
                        libraryRefreshing = false,
                        libraryError = msg.error,
                    )
                // Resume entries carry their own server, so changing the default only changes
                // recommendation resolution and the server opened from the library tab.
                is Msg.Server -> copy(server = msg.value)
                is Msg.Failed ->
                    copy(
                        loading = false,
                        refreshing = false,
                        error = msg.message.takeIf { content.isEmpty },
                        recommendationNotice = "${msg.message}；当前展示缓存中的推荐".takeUnless { content.isEmpty },
                        today = msg.date,
                        featuredCarousel = msg.carousel,
                    )
                is Msg.Resolving -> copy(resolving = msg.value)
                is Msg.ActionMessage -> copy(actionMessage = msg.value, resumeUndoKey = null)
                is Msg.CardsHeld -> {
                    val keys = msg.entries.mapTo(HashSet()) { it.key }
                    copy(
                        resume = resume.filterNot { it.key in keys },
                        nextUp = if (msg.watched) nextUp.filterNot { it.key in keys } else nextUp,
                        actionMessage = heldCardsMessage(msg.entries.map { it.item.title }, msg.watched),
                        resumeUndoKey = msg.undoKey,
                    )
                }
                is Msg.CardsRestored -> {
                    val onResume = msg.cards.filter { it.resumeIndex >= 0 }.map { it.entry to it.resumeIndex }
                    val onNextUp = msg.cards.filter { it.nextUpIndex >= 0 }.map { it.entry to it.nextUpIndex }
                    copy(
                        resume = resume.restoringAll(onResume),
                        nextUp = nextUp.restoringAll(onNextUp),
                        actionMessage = null,
                        resumeUndoKey = null,
                    )
                }
                is Msg.PlayedChanged -> {
                    val marked: (HomeResumeEntry) -> Boolean = {
                        it.server.id == msg.serverId && it.item.id == msg.itemId
                    }
                    copy(
                        // Watched, or reset to its start, the title is no longer part-way through.
                        resume = resume.filterNot(marked),
                        nextUp = if (msg.value) nextUp.filterNot(marked) else nextUp,
                        libraryContent =
                            libraryContent.map { source ->
                                if (source.server.id != msg.serverId) {
                                    source
                                } else {
                                    source.copy(content = source.content.withPlayed(msg.itemId, msg.value))
                                }
                            },
                    )
                }
            }
    }
}

/** The long press's next offer reads this flag, so it flips with the write rather than a reload later. */
private fun HomeContent.withPlayed(
    itemId: String,
    played: Boolean,
): HomeContent =
    copy(
        rows =
            rows.map { row ->
                row.copy(
                    items =
                        row.items.map { item ->
                            if (item.id == itemId) {
                                item.copy(played = played, resumePositionTicks = null, playedPercentage = null)
                            } else {
                                item
                            }
                        },
                )
            },
    )
