package com.yfuse.feature.library

import androidx.compose.runtime.Immutable
import com.arkivanov.mvikotlin.core.store.Reducer
import com.arkivanov.mvikotlin.core.store.Store
import com.arkivanov.mvikotlin.core.store.StoreFactory
import com.arkivanov.mvikotlin.extensions.coroutines.CoroutineExecutor
import com.arkivanov.mvikotlin.extensions.coroutines.coroutineBootstrapper
import com.yfuse.app.ProductSession
import com.yfuse.core.data.EmbyRepository
import com.yfuse.core.data.FAVORITES_COLLECTION_ID
import com.yfuse.core.data.LibraryCache
import com.yfuse.core.data.ServerRegistry
import com.yfuse.core.data.libraryFeaturedSlides
import com.yfuse.core.designsystem.UndoWindow
import com.yfuse.core.logging.AppLog
import com.yfuse.core.model.CarouselBatch
import com.yfuse.core.model.HomeContent
import com.yfuse.core.model.MediaItem
import com.yfuse.core.model.SavedServer
import com.yfuse.core.model.deduplicateFavoriteItems
import com.yfuse.core.model.deduplicatePlaybackHistory
import com.yfuse.core.model.selectCarouselBatch
import com.yfuse.core.network.toUserMessage
import com.yfuse.core.sync.UnqueuedFavoriteFailure
import com.yfuse.core.sync.playback.PlaybackSyncManager
import com.yfuse.core.util.LatestWins
import com.yfuse.core.util.currentIsoDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.core.context.GlobalContext
import kotlin.concurrent.Volatile
import kotlin.coroutines.CoroutineContext
import kotlin.time.TimeSource

/**
 * Whether the app left the foreground at any point at or after [sinceEpochMs].
 *
 * A backgrounded process can be frozen outright - no code runs at all until it thaws - so a
 * library load that "took" 92 s can really be a few real seconds plus a long frozen gap that
 * only ends once the app returns to the foreground. Sampling the foreground flag once, at
 * either end of the measured interval, misses exactly that case: both ends can read as
 * foreground while everything in between was not. A transition timestamp does not. Mirrors
 * `appLeftForegroundSince` in HttpClientFactory.android.kt, which needs its own copy because
 * that one runs from androidMain.
 */
internal fun libraryLoadLeftForegroundSince(
    sinceEpochMs: Long,
    currentlyForeground: Boolean,
    lastTransitionEpochMs: Long,
): Boolean = !currentlyForeground || lastTransitionEpochMs >= sinceEpochMs

/**
 * Re-times [ProductSession.foreground] transitions in epoch milliseconds so a measured library
 * load can ask [libraryLoadLeftForegroundSince]. `drop(1)` skips the replay of the flow's
 * current value on subscription - that is not a transition, and counting it as one would flag
 * the very first load timed after the app starts regardless of when it actually ran.
 */
private object LibraryForegroundTimeline {
    @Volatile private var currentlyForeground = true

    @Volatile private var lastTransitionEpochMs = 0L
    private var started = false

    @Synchronized
    private fun ensureStarted() {
        if (started) return
        started = true
        // No session yet (e.g. a very early load during startup) leaves the timeline at its
        // default - foreground, no known transition - which never flags a sample as backgrounded.
        runCatching {
            val session = GlobalContext.get().get<ProductSession>()
            currentlyForeground = session.foreground.value
            session.scope.launch {
                session.foreground.drop(1).collect { value ->
                    currentlyForeground = value
                    lastTransitionEpochMs = System.currentTimeMillis()
                }
            }
        }
    }

    fun leftForegroundSince(sinceEpochMs: Long): Boolean {
        ensureStarted()
        return libraryLoadLeftForegroundSince(sinceEpochMs, currentlyForeground, lastTransitionEpochMs)
    }
}

enum class LibraryContentSource {
    None,
    Cached,
    Live,
}

/** Immutable for the same reasons as [com.yfuse.feature.home.HomeState]. */
@Immutable
data class LibraryState(
    val servers: List<SavedServer> = emptyList(),
    val currentServer: SavedServer? = null,
    val loading: Boolean = false,
    /** A pull-to-refresh over content already on screen; skeletons stay out of it. */
    val refreshing: Boolean = false,
    val content: HomeContent = HomeContent(),
    val contentSource: LibraryContentSource = LibraryContentSource.None,
    /** Timestamp of the live response that produced [content]; null for pre-v2 cache entries. */
    val updatedAtEpochMs: Long? = null,
    val error: String? = null,
    /** The page's one-line notice, see [ActionToast][com.yfuse.core.designsystem.ActionToast]. */
    val actionMessage: String? = null,
    /** Set while [actionMessage] offers 撤销 for a 播放记录 change: the id of the title it puts back. */
    val historyUndoKey: String? = null,
    val featuredCarousel: CarouselBatch<MediaItem>? = null,
) {
    val featuredSlides: List<MediaItem> by lazy { featuredCarousel?.items ?: content.libraryFeaturedSlides() }
}

sealed interface LibraryIntent {
    data class SelectServer(
        val id: String,
    ) : LibraryIntent

    data class ToggleFavorite(
        val itemId: String,
        val title: String,
        val favorite: Boolean,
    ) : LibraryIntent

    data object Resume : LibraryIntent

    data object Retry : LibraryIntent

    data object Refresh : LibraryIntent

    data object CheckFeaturedDate : LibraryIntent

    /**
     * 浮起菜单 on 播放记录: 标记为已看 when [watched], else 从播放记录移除. The card leaves at once and
     * the toast offers 撤销; nothing is written until the toast has gone (see [UndoWindow]), so taking
     * it back leaves the place the title was stopped at untouched.
     */
    data class HideFromHistory(
        val item: MediaItem,
        val watched: Boolean,
    ) : LibraryIntent

    /** The toast's 撤销, for the 播放记录 card with this id. */
    data class UndoHistoryChange(
        val itemId: String,
    ) : LibraryIntent

    /** The toast has gone — timed out, swiped, the app left: what it held back is written now. */
    data object DismissMessage : LibraryIntent
}

private sealed interface Action {
    data class Data(
        val servers: List<SavedServer>,
        val default: SavedServer?,
    ) : Action

    data object LocalProgressChanged : Action
}

private sealed interface Msg {
    data object ProfileChanged : Msg

    data class Data(
        val servers: List<SavedServer>,
        val current: SavedServer?,
    ) : Msg

    data class Loading(
        val refresh: Boolean,
    ) : Msg

    data class Cached(
        val content: HomeContent,
        val updatedAtEpochMs: Long?,
        val carousel: CarouselBatch<MediaItem>?,
    ) : Msg

    data class Loaded(
        val content: HomeContent,
        val updatedAtEpochMs: Long,
        val carousel: CarouselBatch<MediaItem>?,
    ) : Msg

    data class Progress(
        val content: HomeContent,
    ) : Msg

    data class FavoriteChanged(
        val itemId: String,
        val favorite: Boolean,
    ) : Msg

    data class Failed(
        val message: String,
        val carousel: CarouselBatch<MediaItem>?,
    ) : Msg

    data class Featured(
        val carousel: CarouselBatch<MediaItem>?,
    ) : Msg

    data class ActionMessage(
        val value: String?,
    ) : Msg

    data class HistoryHidden(
        val item: MediaItem,
        val message: String,
    ) : Msg

    data class HistoryRestored(
        val item: MediaItem,
        val index: Int,
    ) : Msg
}

/** A 播放记录 card taken off the page and waiting out its 撤销: where it was, to put it back there. */
private class HistoryChange(
    val item: MediaItem,
    val index: Int,
    val server: SavedServer,
    val watched: Boolean,
)

/**
 * [item] back where it was in 播放记录 after a 撤销, or last when the row has since grown shorter. A
 * reload in between may already have brought it back, and it is not listed twice.
 */
internal fun List<MediaItem>.restoringHistory(
    item: MediaItem,
    index: Int,
): List<MediaItem> {
    val rest = filterNot { it.id == item.id }
    val at = index.coerceIn(0, rest.size)
    return rest.take(at) + item + rest.drop(at)
}

private fun HomeContent.withUniquePersonalRows(): HomeContent =
    copy(
        resume = deduplicatePlaybackHistory(resume),
        rows =
            rows.map { row ->
                if (row.libraryId ==
                    FAVORITES_COLLECTION_ID
                ) {
                    row.copy(items = deduplicateFavoriteItems(row.items))
                } else {
                    row
                }
            },
    )

/** Writes 已看 for one title: this device's progress record first, then the server through the sync queue. */
typealias LibraryPlayedWriter =
    suspend (server: SavedServer, item: MediaItem, value: Boolean) -> Result<Unit>

/** Connection fields that change which authenticated library request is being served. */
private data class LibraryConnection(
    val serverId: String,
    val baseUrl: String,
    val userId: String,
    val accessToken: String,
)

private fun SavedServer.libraryConnection(): LibraryConnection =
    LibraryConnection(
        serverId = id,
        baseUrl = baseUrl,
        userId = userId,
        accessToken = accessToken,
    )

/** Writes one favorite flag; the sync manager queues it durably before it reaches the server. */
typealias LibraryFavoriteWriter =
    suspend (server: SavedServer, itemId: String, title: String, value: Boolean) -> Result<Unit>

class LibraryStoreFactory(
    private val storeFactory: StoreFactory,
    private val repo: EmbyRepository,
    private val registry: ServerRegistry,
    private val cache: LibraryCache,
    private val nowEpochMs: () -> Long = { System.currentTimeMillis() },
    private val mainContext: CoroutineContext = Dispatchers.Main,
    /**
     * Supplied by the component from the sync manager. Tests that never toggle a favorite may
     * leave the default, which accepts and forgets; production wiring always passes the real one.
     */
    private val favoriteWriter: LibraryFavoriteWriter = { _, _, _, _ -> Result.success(Unit) },
    private val workContext: CoroutineContext = Dispatchers.Default,
    /**
     * True if the app was ever out of the foreground at or after the given epoch ms. A frozen
     * background process can make a load "take" 90+ seconds that were mostly a frozen gap, not a
     * stall - `load_completed` tags those instead of reporting them as slow. Default reads the
     * app's own lifecycle signal ([com.yfuse.app.ProductSession.foreground]); tests substitute a
     * deterministic fake.
     */
    private val appBackgroundedSince: (Long) -> Boolean = { since ->
        LibraryForegroundTimeline.leftForegroundSince(since)
    },
    /**
     * Starts a title over on this device, which is what takes it off 播放记录 — the row is built
     * from local progress, as 首页's 继续观看 is. Null where there is no local store: the request is
     * then dropped, as 首页's is.
     */
    private val forgetHistory: ((serverId: String, itemId: String) -> Unit)? = null,
    /** 标记为已看 from 播放记录; tests that never mark a title may leave the default. */
    private val playedWriter: LibraryPlayedWriter = { _, _, _ -> Result.success(Unit) },
    /** Local playback sync manager for instant continue-watching progress re-projection. */
    private val playbackSync: PlaybackSyncManager? = null,
    private val currentDate: () -> String = ::currentIsoDate,
    private val profileNamespace: kotlinx.coroutines.flow.StateFlow<String>? = null,
) {
    fun create(): Store<LibraryIntent, LibraryState, Nothing> =
        storeFactory.create(
            name = "LibraryStore",
            initialState = LibraryState(),
            bootstrapper =
                coroutineBootstrapper<Action>(mainContext) {
                    registry.data
                        .onEach { dispatch(Action.Data(it.servers, it.defaultServer)) }
                        .launchIn(this)
                    profileNamespace
                        ?.onEach {
                            // A profile change can leave the visible servers entirely unchanged.
                            val data = registry.data.value
                            dispatch(Action.Data(data.servers, data.defaultServer))
                        }?.launchIn(this)
                    playbackSync
                        ?.changes
                        ?.drop(1)
                        ?.onEach { dispatch(Action.LocalProgressChanged) }
                        ?.launchIn(this)
                },
            executorFactory = ::ExecutorImpl,
            reducer = ReducerImpl,
        )

    private inner class ExecutorImpl :
        CoroutineExecutor<LibraryIntent, Action, LibraryState, Msg, Nothing>(mainContext) {
        private var loadedConnection: LibraryConnection? = null
        private val libraryLoad = LatestWins(scope)
        private val historyChanges = UndoWindow(::commitHistoryChange)
        private val favoriteRequests = mutableMapOf<Pair<String, String>, Any>()
        private var owner = profileNamespace?.value
        private var ownerCache = cache.scopedTo(owner)

        override fun executeAction(action: Action) {
            when (action) {
                is Action.Data -> {
                    if (owner != profileNamespace?.value) {
                        cancelLoad()
                        historyChanges.undo { true }
                        favoriteRequests.clear()
                        loadedConnection = null
                        owner = profileNamespace?.value
                        ownerCache = cache.scopedTo(owner)
                        dispatch(Msg.ProfileChanged)
                    }
                    dispatch(Msg.Data(action.servers, action.default))
                    val server = action.default
                    if (server == null) {
                        loadedConnection = null
                        cancelLoad()
                    } else if (server.libraryConnection() != loadedConnection) {
                        loadedConnection = server.libraryConnection()
                        load(server)
                    }
                }
                Action.LocalProgressChanged -> {
                    if (owner != profileNamespace?.value) return
                    val sync = playbackSync ?: return
                    val server = state().currentServer ?: return
                    val content = state().content
                    if (content.resume.isEmpty()) return
                    val projected =
                        content.resume.mapNotNull { item ->
                            sync.projectResumeItem(server.id, item)
                        }
                    if (projected != content.resume) {
                        dispatch(Msg.Progress(content.copy(resume = projected).withoutHeldHistory()))
                    }
                }
            }
        }

        override fun executeIntent(intent: LibraryIntent) {
            when (intent) {
                is LibraryIntent.SelectServer -> registry.setDefault(intent.id)
                is LibraryIntent.ToggleFavorite -> toggleFavorite(intent)
                LibraryIntent.Resume -> {
                    val current = state()
                    if (!current.loading && !current.refreshing && !current.content.isEmpty) {
                        current.currentServer?.let { load(it, silent = true) }
                    }
                }
                LibraryIntent.Retry, LibraryIntent.Refresh ->
                    state().currentServer?.let {
                        loadedConnection = it.libraryConnection()
                        load(it, refresh = true, rotateFeatured = intent == LibraryIntent.Refresh)
                    }
                LibraryIntent.CheckFeaturedDate -> {
                    val state = state()
                    val server = state.currentServer ?: return
                    val date = currentDate()
                    if (libraryLoad.isActive || state.content.isEmpty || state.featuredCarousel?.date == date) return
                    dispatch(Msg.Featured(selectCarousel(server, state.content, date)))
                }
                is LibraryIntent.HideFromHistory -> hideFromHistory(intent.item, intent.watched)
                is LibraryIntent.UndoHistoryChange ->
                    historyChanges
                        .undo { it.item.id == intent.itemId }
                        ?.let { dispatch(Msg.HistoryRestored(it.item, it.index)) }
                LibraryIntent.DismissMessage -> {
                    dispatch(Msg.ActionMessage(null))
                    historyChanges.settle()
                }
            }
        }

        private fun hideFromHistory(
            item: MediaItem,
            watched: Boolean,
        ) {
            val server = state().currentServer ?: return
            val index = state().content.resume.indexOfFirst { it.id == item.id }
            if (index < 0) return
            // Something new sends the change still waiting on its toast on its way, as on 首页.
            historyChanges.hold(HistoryChange(item, index, server, watched))
            dispatch(
                Msg.HistoryHidden(
                    item = item,
                    message = if (watched) "已标记为已看「${item.title}」" else "已从播放记录移除「${item.title}」",
                ),
            )
        }

        private fun commitHistoryChange(change: HistoryChange) {
            if (owner != profileNamespace?.value) return
            if (!change.watched) {
                forgetHistory?.invoke(change.server.id, change.item.id)
                return
            }
            // Commit the device-local mark before any suspension or disposal of the page.
            playbackSync?.markItemWatched(change.server.id, change.item, true)
            scope.launch {
                playedWriter(change.server, change.item, true).onFailure { error ->
                    AppLog.warning(
                        category = "feature.library",
                        event = "history_played_deferred",
                        message = "Watched mark from play history queued for a later sync",
                        throwable = error,
                        attributes = mapOf("serverId" to change.server.id),
                    )
                    // The sync queue keeps the write, so the change stands; say that it is waiting.
                    dispatch(Msg.ActionMessage(flagChangeMessage(favorite = null, played = true, queued = true)))
                }
            }
        }

        /** A 播放记录 card waiting out its 撤销 stays off the page through any reload meanwhile. */
        private fun HomeContent.withoutHeldHistory(): HomeContent {
            val held = historyChanges.current?.item?.id ?: return this
            return copy(resume = resume.filterNot { it.id == held })
        }

        private fun toggleFavorite(intent: LibraryIntent.ToggleFavorite) {
            val server = state().currentServer ?: return
            val key = server.id to intent.itemId
            val request = Any()
            favoriteRequests[key] = request
            dispatch(Msg.FavoriteChanged(intent.itemId, intent.favorite))
            scope.launch {
                val result = favoriteWriter(server, intent.itemId, intent.title, intent.favorite)
                if (favoriteRequests[key] !== request) return@launch
                favoriteRequests.remove(key)
                if (state().currentServer != server) return@launch
                result
                    .onFailure { error ->
                        if (error is UnqueuedFavoriteFailure) {
                            dispatch(Msg.FavoriteChanged(intent.itemId, !intent.favorite))
                            dispatch(Msg.ActionMessage("收藏修改失败，请重试"))
                            return@onFailure
                        }
                        dispatch(
                            Msg.ActionMessage(
                                flagChangeMessage(favorite = intent.favorite, played = null, queued = true),
                            ),
                        )
                        // The write stays queued in the sync manager, so the optimistic
                        // state is still the one that will reach the server; say so.
                        AppLog.warning(
                            category = "feature.library",
                            event = "favorite_deferred",
                            message = "Favorite change queued for a later sync",
                            throwable = error,
                            attributes = mapOf("serverId" to server.id),
                        )
                    }
            }
        }

        private fun load(
            server: SavedServer,
            refresh: Boolean = false,
            rotateFeatured: Boolean = false,
            silent: Boolean = false,
        ) {
            val request = libraryLoad.next()
            val requestCache = ownerCache
            val connection = server.libraryConnection()
            if (!silent) dispatch(Msg.Loading(refresh = refresh && !state().content.isEmpty))
            libraryLoad.launch(request) {
                var previousCarousel = state().featuredCarousel
                if (state().content.isEmpty) {
                    val (snapshot, savedCarousel) =
                        withContext(workContext) {
                            val snapshot =
                                runCatching { requestCache.readSnapshot(server.id, server.userId) }
                                    .onFailure {
                                        AppLog.warning(
                                            "feature.library",
                                            "cache_read_failed",
                                            "Library cache is unavailable; continuing online",
                                            throwable = it,
                                        )
                                    }.getOrNull()
                            snapshot to requestCache.readCarousel(server)
                        }
                    if (!ownsLoad(request, connection)) return@launch
                    previousCarousel = savedCarousel ?: previousCarousel
                    val date = currentDate()
                    val todayCarousel = previousCarousel?.takeIf { it.date == date && it.items.isNotEmpty() }
                    val cachedContent = snapshot?.content ?: todayCarousel?.let { HomeContent(featured = it.items) }
                    if (cachedContent != null) {
                        val projected =
                            if (playbackSync == null) {
                                cachedContent
                            } else {
                                cachedContent.copy(
                                    resume =
                                        cachedContent.resume.mapNotNull {
                                            playbackSync.projectResumeItem(
                                                server.id,
                                                it,
                                            )
                                        },
                                )
                            }
                        val content = projected.withoutHeldHistory()
                        val carousel = todayCarousel ?: selectCarousel(server, content, date, previousCarousel)
                        dispatch(Msg.Cached(content, snapshot?.updatedAtEpochMs, carousel))
                        previousCarousel = carousel
                    }
                }
                val initialContent = state().content
                val started = TimeSource.Monotonic.markNow()
                val startedAtEpochMs = nowEpochMs()
                var firstProgress = true
                val logAttributes = mapOf("serverId" to server.id, "generation" to request.generation.toString())
                AppLog.info("feature.library", "load_started", "Media library load started", logAttributes)
                try {
                    withContext(workContext) {
                        repo.homeContent(server, initialContent = initialContent) { content ->
                            withContext(mainContext) {
                                if (ownsLoad(request, connection)) {
                                    if (!silent) dispatch(Msg.Progress(content.withoutHeldHistory()))
                                    if (firstProgress) {
                                        firstProgress = false
                                        AppLog.info(
                                            "feature.library",
                                            "directory_ready",
                                            "Media library directory is ready for browsing",
                                            logAttributes +
                                                (
                                                    "durationMs" to
                                                        started.elapsedNow().inWholeMilliseconds.toString()
                                                ),
                                        )
                                    }
                                }
                            }
                        }
                    }.onSuccess { content ->
                        if (!ownsLoad(request, connection)) return@onSuccess
                        val updatedAtEpochMs = nowEpochMs().coerceAtLeast(0L)
                        withContext(workContext) {
                            runCatching { requestCache.write(server.id, content, updatedAtEpochMs, server.userId) }
                                .onFailure {
                                    AppLog.warning(
                                        "feature.library",
                                        "cache_write_failed",
                                        "Loaded library could not be cached",
                                        throwable = it,
                                    )
                                }
                        }
                        if (!ownsLoad(request, connection)) return@onSuccess
                        val visibleContent = content.withoutHeldHistory()
                        val carousel =
                            selectCarousel(server, visibleContent, currentDate(), previousCarousel, rotateFeatured)
                        dispatch(Msg.Loaded(visibleContent, updatedAtEpochMs, carousel))
                        AppLog.info(
                            "feature.library",
                            "load_completed",
                            "Media library load completed",
                            logAttributes +
                                ("durationMs" to started.elapsedNow().inWholeMilliseconds.toString()) +
                                // A backgrounded, frozen process can hold this load open for
                                // minutes without it being a stall (see load of 92 s in the
                                // 1.0.83 diagnostics); readers should not average it in with
                                // one that actually ran that long in the foreground.
                                ("appBackgrounded" to appBackgroundedSince(startedAtEpochMs).toString()),
                        )
                    }.onFailure { error ->
                        if (!ownsLoad(request, connection)) return@onFailure
                        AppLog.warning(
                            category = "feature.library",
                            event = "load_failed",
                            message = "Media library home failed to load",
                            throwable = error,
                            attributes = mapOf("serverId" to server.id),
                        )
                        if (silent) return@onFailure
                        val date = currentDate()
                        val currentCarousel = state().featuredCarousel ?: previousCarousel
                        val carousel =
                            if (rotateFeatured || currentCarousel?.date != date) {
                                selectCarousel(server, state().content, date, currentCarousel, rotateFeatured)
                            } else {
                                currentCarousel
                            }
                        dispatch(Msg.Failed(error.toUserMessage("加载失败"), carousel))
                    }
                } catch (cancelled: CancellationException) {
                    AppLog.info("feature.library", "load_cancelled", "Media library load cancelled", logAttributes)
                    throw cancelled
                }
            }
        }

        private fun selectCarousel(
            server: SavedServer,
            content: HomeContent,
            date: String,
            previous: CarouselBatch<MediaItem>? = state().featuredCarousel,
            rotate: Boolean = false,
        ): CarouselBatch<MediaItem>? {
            val selected = previous.selectCarouselBatch(date, rotate, MediaItem::id, content::libraryFeaturedSlides)
            if (selected != null && selected != previous) ownerCache.writeCarousel(server, selected)
            return selected
        }

        private fun ownsLoad(
            request: LatestWins.Ticket,
            connection: LibraryConnection,
        ): Boolean =
            request.isCurrent &&
                owner == profileNamespace?.value &&
                loadedConnection == connection &&
                state().currentServer?.libraryConnection() == connection

        private fun cancelLoad() {
            libraryLoad.cancel()
        }
    }

    private object ReducerImpl : Reducer<LibraryState, Msg> {
        override fun LibraryState.reduce(msg: Msg): LibraryState =
            when (msg) {
                Msg.ProfileChanged -> LibraryState()
                is Msg.Data -> {
                    val serverChanged =
                        msg.current?.id != currentServer?.id || msg.current?.userId != currentServer?.userId
                    val resetTransientState = msg.current == null || serverChanged
                    copy(
                        servers = msg.servers,
                        currentServer = msg.current,
                        loading = if (resetTransientState) false else loading,
                        refreshing = if (resetTransientState) false else refreshing,
                        content = if (resetTransientState) HomeContent() else content,
                        contentSource =
                            if (resetTransientState) {
                                LibraryContentSource.None
                            } else {
                                contentSource
                            },
                        updatedAtEpochMs = if (resetTransientState) null else updatedAtEpochMs,
                        error = if (resetTransientState) null else error,
                        featuredCarousel = if (resetTransientState) null else featuredCarousel,
                    )
                }
                is Msg.Loading ->
                    copy(loading = !msg.refresh, refreshing = msg.refresh, error = null)
                is Msg.Cached ->
                    copy(
                        content = msg.content.withUniquePersonalRows(),
                        contentSource = LibraryContentSource.Cached,
                        updatedAtEpochMs = msg.updatedAtEpochMs,
                        error = null,
                        featuredCarousel = msg.carousel,
                    )
                is Msg.Loaded ->
                    copy(
                        loading = false,
                        refreshing = false,
                        content = msg.content.withUniquePersonalRows(),
                        contentSource = LibraryContentSource.Live,
                        updatedAtEpochMs = msg.updatedAtEpochMs,
                        error = null,
                        featuredCarousel = msg.carousel,
                    )
                is Msg.Featured -> copy(featuredCarousel = msg.carousel)
                is Msg.Progress ->
                    copy(content = msg.content.withUniquePersonalRows())
                is Msg.FavoriteChanged ->
                    copy(
                        featuredCarousel =
                            featuredCarousel?.let { batch ->
                                batch.copy(
                                    items =
                                        batch.items.map {
                                            if (it.id == msg.itemId) it.copy(isFavorite = msg.favorite) else it
                                        },
                                )
                            },
                        content =
                            content.copy(
                                featured =
                                    content.featured.map {
                                        if (it.id == msg.itemId) it.copy(isFavorite = msg.favorite) else it
                                    },
                                resume =
                                    content.resume.map {
                                        if (it.id == msg.itemId) it.copy(isFavorite = msg.favorite) else it
                                    },
                                rows =
                                    content.rows.map { row ->
                                        row.copy(
                                            items =
                                                row.items.map {
                                                    if (it.id == msg.itemId) {
                                                        it.copy(isFavorite = msg.favorite)
                                                    } else {
                                                        it
                                                    }
                                                },
                                        )
                                    },
                            ),
                    )
                is Msg.Failed ->
                    copy(
                        loading = false,
                        refreshing = false,
                        contentSource =
                            if (content.isEmpty) {
                                LibraryContentSource.None
                            } else {
                                LibraryContentSource.Cached
                            },
                        error = msg.message,
                        featuredCarousel = msg.carousel,
                    )
                is Msg.ActionMessage -> copy(actionMessage = msg.value, historyUndoKey = null)
                is Msg.HistoryHidden ->
                    copy(
                        content = content.copy(resume = content.resume.filterNot { it.id == msg.item.id }),
                        actionMessage = msg.message,
                        historyUndoKey = msg.item.id,
                    )
                is Msg.HistoryRestored ->
                    copy(
                        content = content.copy(resume = content.resume.restoringHistory(msg.item, msg.index)),
                        actionMessage = null,
                        historyUndoKey = null,
                    )
            }
    }
}
