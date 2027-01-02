package com.yfuse.feature.library

import com.arkivanov.decompose.ComponentContext
import com.arkivanov.decompose.DelicateDecomposeApi
import com.arkivanov.decompose.router.stack.ChildStack
import com.arkivanov.decompose.router.stack.StackNavigation
import com.arkivanov.decompose.router.stack.childStack
import com.arkivanov.decompose.router.stack.pop
import com.arkivanov.decompose.router.stack.popTo
import com.arkivanov.decompose.router.stack.pushToFront
import com.arkivanov.decompose.value.Value
import com.arkivanov.mvikotlin.core.store.StoreFactory
import com.yfuse.app.AppDependencies
import com.yfuse.app.openFrom
import com.yfuse.core.data.EmbyRepository
import com.yfuse.core.data.ServerRegistry
import com.yfuse.core.data.TmdbRepository
import com.yfuse.core.model.MediaItem
import com.yfuse.core.model.SavedServer
import com.yfuse.core.model.TmdbItem
import com.yfuse.core.sync.playback.PlaybackSyncManager
import com.yfuse.core.sync.watchKey
import com.yfuse.core.sync.watchMatchKeys
import com.yfuse.feature.calendar.CalendarComponent
import com.yfuse.feature.calendar.calendarPlaybackAction
import com.yfuse.feature.detail.DetailComponent
import com.yfuse.feature.history.PlaybackHistoryComponent
import com.yfuse.feature.home.HomeComponent
import com.yfuse.feature.player.PlayerComponent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.Serializable

/**
 * Navigator for the media library tab: Home (content) -> Grid (see-all) -> Detail.
 */
@OptIn(DelicateDecomposeApi::class)
class LibraryComponent(
    componentContext: ComponentContext,
    private val storeFactory: StoreFactory,
    val repo: EmbyRepository,
    val registry: ServerRegistry,
    private val dependencies: AppDependencies,
    /** The way out of an empty 库: to 服务器, with its add form open. */
    private val showDownloads: (String) -> Unit = {},
    private val onAddServer: () -> Unit = {},
    /** The way out of a server that refused its session: to 服务器, on that server's sign-in form. */
    private val onReauthenticate: (SavedServer) -> Unit = {},
    private val tmdb: TmdbRepository =
        org.koin.core.context.GlobalContext
            .get()
            .get(),
    private val onOpenDiscovery: () -> Unit = {},
    private val onOpenDiscoveryTitle: (TmdbItem, String?) -> Unit = { _, _ -> },
    initialConfiguration: Config = Config.Home,
    private val onExit: () -> Unit = {},
    private val onOpenWidgetTitle: ((com.yfuse.core.widget.WidgetSourceContext) -> Unit)? = null,
) : ComponentContext by componentContext {
    val historyIsRoot: Boolean = initialConfiguration == Config.History
    private val navigation = StackNavigation<Config>()
    private val playerRouteLaunchGate = PlayerRouteLaunchGate()

    val stack: Value<ChildStack<Config, Child>> =
        childStack(
            source = navigation,
            serializer = Config.serializer(),
            initialConfiguration = initialConfiguration,
            // A new state key deliberately drops a duplicate Player stack persisted by older
            // builds. Such a stack is invalid in Decompose and otherwise crashes during restore
            // before the launch gate below can run.
            key = LIBRARY_STACK_STATE_KEY,
            // The Compose shell owns system back so only the visible tab can pop.
            handleBackButton = false,
            childFactory = ::child,
        )

    @Serializable
    sealed interface Config {
        @Serializable data object Home : Config

        @Serializable data object Unified : Config

        @Serializable data object History : Config

        @Serializable data object Calendar : Config

        @Serializable data object WatchingCenter : Config

        @Serializable data class Grid(
            val libraryId: String,
            val title: String,
        ) : Config

        @Serializable
        data class Detail(
            val serverId: String?,
            val itemId: String,
            /** Skips the detail page's play button — see [DetailComponent]'s `autoPlay`. */
            val autoPlay: Boolean = false,
            val fromHistory: Boolean = false,
        ) : Config

        @Serializable
        data class Player(
            val serverId: String?,
            val itemId: String,
            val startPositionTicks: Long,
            /** Names one file when the item has several; null takes the server's first. */
            val mediaSourceId: String? = null,
            val isSeriesLaunch: Boolean = false,
            val fromStart: Boolean = false,
        ) : Config
    }

    sealed interface Child {
        data object Unified : Child

        class History(
            val component: PlaybackHistoryComponent,
        ) : Child

        class Calendar(
            val component: CalendarComponent,
        ) : Child

        class WatchingCenter(
            val component: HomeComponent,
            val onBack: () -> Unit,
            val onOpenHistory: () -> Unit,
            val onOpenDiscovery: () -> Unit,
        ) : Child

        class Home(
            val component: LibraryHomeComponent,
        ) : Child

        class Grid(
            val component: LibraryGridComponent,
        ) : Child

        class Detail(
            val component: DetailComponent,
        ) : Child

        class Player(
            val component: PlayerComponent,
        ) : Child
    }

    fun navigateBack() {
        playerRouteLaunchGate.release()
        navigation.pop { popped -> if (!popped) onExit() }
    }

    fun openWatchingCenter() {
        navigation.pushToFront(Config.WatchingCenter)
    }

    fun openDiscovery() = onOpenDiscovery()

    fun openCalendar() {
        navigation.openFrom(Config.History, Config.Calendar)
    }

    private fun openHistory() {
        if (historyIsRoot) popToRoot() else navigation.openFrom(Config.WatchingCenter, Config.History)
    }

    /**
     * Back to this tab's own root in one step — what tapping the current tab means.
     *
     * Popping one level at a time would land the user somewhere in the middle of the
     * stack they were trying to leave.
     */
    fun popToRoot() {
        playerRouteLaunchGate.release()
        navigation.popTo(index = 0)
    }

    /**
     * Opens a specific item's detail page from outside this tab — used when a watch-together
     * invite has been resolved to an item on one of the user's own servers, so accepting the
     * invite lands on the film rather than on whatever tab happened to be open.
     */
    fun openDetail(
        serverId: String?,
        itemId: String,
        autoPlay: Boolean = false,
    ) {
        navigation.pushToFront(Config.Detail(serverId, itemId, autoPlay))
    }

    internal fun selectUnifiedItem(
        serverId: String?,
        itemId: String,
    ) = navigation.openFrom(Config.Unified, Config.Detail(serverId, itemId))

    /**
     * The Player route is only a short-lived launcher for PlayerActivity. Auto-play completion and
     * a human tap can emit the same request before the first navigation transform is committed;
     * Decompose then sees two equal Config.Player values and rejects the whole stack. Claiming the
     * launch before navigation makes that operation idempotent across both producers.
     */
    private fun openPlayer(config: Config.Player) {
        if (!playerRouteLaunchGate.tryAcquire()) return
        try {
            navigation.pushToFront(config)
        } catch (failure: Throwable) {
            if (failure is CancellationException) throw failure
            playerRouteLaunchGate.release()
            throw failure
        }
    }

    /**
     * 播放记录's tap: straight into the player from where the title was left — or from its start,
     * for 从头播放 — as 首页's 继续观看 does, instead of through 详情. A series has no place of its own
     * to resume, so it still goes through 详情's autoplay, which picks its episode.
     */
    private fun resumeHistoryItem(
        item: MediaItem,
        fromStart: Boolean,
    ) {
        val serverId = registry.defaultServer?.id
        if (item.type == "Series") {
            if (fromStart) {
                openPlayer(
                    Config.Player(
                        serverId = serverId,
                        itemId = item.id,
                        startPositionTicks = 0L,
                        isSeriesLaunch = true,
                        fromStart = true,
                    ),
                )
            } else {
                navigation.pushToFront(Config.Detail(serverId = serverId, itemId = item.id, autoPlay = true))
            }
            return
        }
        if (fromStart && serverId != null) {
            runCatching {
                org.koin.core.context.GlobalContext
                    .get()
                    .get<PlaybackSyncManager>()
            }.getOrNull()?.markRestarted(
                mediaKey = item.providerIds.watchKey(item.id),
                aliases =
                    watchMatchKeys(
                        ownProviderIds = item.providerIds,
                        fallbackId = item.id,
                    ),
                serverId = serverId,
                serverItemId = item.id,
            )
        }
        openPlayer(
            Config.Player(
                serverId = serverId,
                itemId = item.id,
                startPositionTicks = if (fromStart) 0L else item.resumePositionTicks ?: 0L,
                fromStart = fromStart,
            ),
        )
    }

    private fun historyComponent(
        context: ComponentContext,
        config: Config,
    ) = PlaybackHistoryComponent(
        tmdb = tmdb,
        downloads = dependencies.offlineMediaManager,
        showDownloads = showDownloads,
        reconnect = { server -> if (server == null) onAddServer() else onReauthenticate(server) },
        componentContext = context,
        registry = registry,
        repo = repo,
        onBack = ::navigateBack,
        onOpenItem = {
                serverId,
                itemId,
            ->
            navigation.openFrom(config, Config.Detail(serverId, itemId, fromHistory = true))
        },
        onContinue = { serverId, itemId, ticks -> openPlayer(Config.Player(serverId, itemId, ticks)) },
        onOpenMetadata = { onOpenDiscoveryTitle(it, null) },
        onOpenWidget = onOpenWidgetTitle,
    )

    private fun child(
        config: Config,
        context: ComponentContext,
    ): Child =
        when (config) {
            Config.Unified -> Child.Unified
            Config.History ->
                Child.History(
                    historyComponent(context, config),
                )
            Config.Calendar -> {
                val openItem: (String?, String) -> Unit = { serverId, itemId ->
                    navigation.openFrom(config, Config.Detail(serverId ?: registry.defaultServer?.id, itemId))
                }
                Child.Calendar(
                    CalendarComponent(
                        componentContext = context,
                        storeFactory = storeFactory,
                        repository = dependencies.calendarRepository,
                        followStore = dependencies.calendarFollowStore,
                        registry = registry,
                        onBack = ::navigateBack,
                        onOpenItem = openItem,
                        onPlayItem =
                            calendarPlaybackAction(
                                context.lifecycle,
                                repo,
                                registry,
                                openItem,
                            ) { serverId, itemId, ticks ->
                                openPlayer(Config.Player(serverId, itemId, ticks))
                            },
                    ),
                )
            }
            Config.WatchingCenter ->
                Child.WatchingCenter(
                    component =
                        HomeComponent(
                            componentContext = context,
                            storeFactory = storeFactory,
                            tmdb = tmdb,
                            emby = repo,
                            registry = registry,
                            cache = dependencies.tmdbHomeCache,
                            syncManager = dependencies.serverSyncManager,
                            calendarRepository = dependencies.calendarRepository,
                            recommendationsEnabled = false,
                            onOpenEmbyItem = {
                                    serverId,
                                    itemId,
                                ->
                                navigation.openFrom(config, Config.Detail(serverId, itemId))
                            },
                            onPlayEmbyItem = { serverId, itemId, isSeries, ticks, fromStart ->
                                openPlayer(
                                    Config.Player(
                                        serverId = serverId,
                                        itemId = itemId,
                                        startPositionTicks = ticks,
                                        isSeriesLaunch = isSeries,
                                        fromStart = fromStart,
                                    ),
                                )
                            },
                            onOpenTmdbItem = onOpenDiscoveryTitle,
                            onOpenSearch = {},
                            onOpenLibrary = ::popToRoot,
                            onOpenProfile = onExit,
                            onOpenCalendar = { navigation.openFrom(config, Config.Calendar) },
                        ),
                    onBack = ::navigateBack,
                    onOpenHistory = ::openHistory,
                    onOpenDiscovery = onOpenDiscovery,
                )
            Config.Home ->
                Child.Home(
                    LibraryHomeComponent(
                        history = historyComponent(context, config),
                        serverStats = dependencies.serverStats,
                        onOpenHistory = { navigation.openFrom(config, Config.History) },
                        componentContext = context,
                        storeFactory = storeFactory,
                        repo = repo,
                        registry = registry,
                        onAddServer = onAddServer,
                        onReauthenticate = onReauthenticate,
                        serverHealth = dependencies.serverHealthMonitor.health,
                        onOpenUnified = { navigation.openFrom(config, Config.Unified) },
                        onSeeAll = { libraryId, title ->
                            navigation.openFrom(config, Config.Grid(libraryId, title))
                        },
                        onOpenItem = {
                            navigation.openFrom(config, Config.Detail(registry.defaultServer?.id, it))
                        },
                        onPlayItem = {
                            navigation.openFrom(
                                config,
                                Config.Detail(
                                    serverId = registry.defaultServer?.id,
                                    itemId = it,
                                    autoPlay = true,
                                ),
                            )
                        },
                        onOpenHistoryItem = { id ->
                            navigation.openFrom(
                                config,
                                Config.Detail(registry.defaultServer?.id, id, fromHistory = true),
                            )
                        },
                        onResumeItem = ::resumeHistoryItem,
                    ),
                )
            is Config.Grid -> {
                // Container routes pin their originating server. A default-server switch while
                // this grid is visible must not send a tapped item to another account.
                val gridServerId =
                    (
                        LibraryContainerRoute.decode(config.libraryId)?.serverId
                            ?: LibraryContainerDirectoryRoute.decode(config.libraryId)?.serverId
                    )
                        ?: registry.defaultServer?.id
                Child.Grid(
                    LibraryGridComponent(
                        componentContext = context,
                        storeFactory = storeFactory,
                        repo = repo,
                        registry = registry,
                        libraryId = config.libraryId,
                        title = config.title,
                        onOpenItem = {
                            navigation.openFrom(config, Config.Detail(gridServerId, it))
                        },
                        onPlayItem = {
                            navigation.openFrom(config, Config.Detail(gridServerId, it, autoPlay = true))
                        },
                        onOpenContainer = { container ->
                            navigation.openFrom(
                                config,
                                Config.Grid(
                                    LibraryContainerRoute.from(container).encode(),
                                    container.title,
                                ),
                            )
                        },
                        onBack = { navigation.pop() },
                    ),
                )
            }
            is Config.Detail ->
                Child.Detail(
                    DetailComponent(
                        componentContext = context,
                        storeFactory = storeFactory,
                        repo = repo,
                        registry = registry,
                        itemId = config.itemId,
                        serverId = config.serverId,
                        autoPlay = config.autoPlay,
                        fromHistory = config.fromHistory,
                        dependencies = dependencies,
                        onBack = { navigation.pop() },
                        onOpenRelated = { serverId, itemId ->
                            navigation.openFrom(config, Config.Detail(serverId, itemId))
                        },
                        onPlay = { serverId, itemId, ticks, mediaSourceId ->
                            openPlayer(
                                Config.Player(
                                    serverId = serverId,
                                    itemId = itemId,
                                    startPositionTicks = ticks,
                                    mediaSourceId = mediaSourceId,
                                ),
                            )
                        },
                    ),
                )
            is Config.Player -> {
                // Covers state restoration and any future entry point that constructs a Player
                // configuration without going through openPlayer.
                playerRouteLaunchGate.hold()
                Child.Player(
                    PlayerComponent(
                        componentContext = context,
                        storeFactory = storeFactory,
                        repo = repo,
                        registry = registry,
                        itemId = config.itemId,
                        startPositionTicks = config.startPositionTicks,
                        serverId = config.serverId,
                        mediaSourceId = config.mediaSourceId,
                        dependencies = dependencies,
                        isSeriesLaunch = config.isSeriesLaunch,
                        fromStart = config.fromStart,
                        onBack = ::navigateBack,
                    ),
                )
            }
        }
}

/** Thread-safe one-shot gate for the transient Player navigation transaction. */
internal class PlayerRouteLaunchGate {
    private val held = MutableStateFlow(false)

    fun tryAcquire(): Boolean = held.compareAndSet(false, true)

    fun hold() {
        held.value = true
    }

    fun release() {
        held.value = false
    }
}

private const val LIBRARY_STACK_STATE_KEY = "library-stack-v2"
