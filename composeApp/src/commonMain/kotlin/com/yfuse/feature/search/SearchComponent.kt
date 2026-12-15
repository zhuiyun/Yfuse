package com.yfuse.feature.search

import androidx.compose.foundation.lazy.LazyListState
import com.arkivanov.decompose.ComponentContext
import com.arkivanov.decompose.DelicateDecomposeApi
import com.arkivanov.decompose.router.stack.ChildStack
import com.arkivanov.decompose.router.stack.StackNavigation
import com.arkivanov.decompose.router.stack.childStack
import com.arkivanov.decompose.router.stack.pop
import com.arkivanov.decompose.router.stack.popTo
import com.arkivanov.decompose.router.stack.pushToFront
import com.arkivanov.decompose.value.MutableValue
import com.arkivanov.decompose.value.Value
import com.arkivanov.essenty.lifecycle.doOnDestroy
import com.arkivanov.mvikotlin.core.store.StoreFactory
import com.yfuse.app.AppDependencies
import com.yfuse.app.openFrom
import com.yfuse.core.data.EmbyRepository
import com.yfuse.core.data.SearchHistory
import com.yfuse.core.data.ServerRegistry
import com.yfuse.core.data.TmdbRepository
import com.yfuse.core.model.TmdbItem
import com.yfuse.core.navigation.SingleFlightNavigationGuard
import com.yfuse.core.util.componentScope
import com.yfuse.feature.detail.DetailComponent
import com.yfuse.feature.home.TmdbInfoComponent
import com.yfuse.feature.library.LiftFlagWriter
import com.yfuse.feature.person.PersonComponent
import com.yfuse.feature.person.PersonPageRequest
import com.yfuse.feature.player.PlayerComponent
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable

/** Search tab navigation: query/results -> detail -> player, and 演员页 with its TMDB titles. */
@OptIn(DelicateDecomposeApi::class)
class SearchComponent(
    componentContext: ComponentContext,
    private val storeFactory: StoreFactory,
    private val repo: EmbyRepository,
    private val registry: ServerRegistry,
    private val history: SearchHistory,
    private val dependencies: AppDependencies,
    private val onOpenServerSettings: () -> Unit,
    private val tmdb: TmdbRepository,
    /** An 演员页 opened for another tab has closed; the root takes the viewer back there. */
    private val onPersonPageLeft: () -> Unit = {},
) : ComponentContext by componentContext {
    // Every route goes on with pushToFront, as in the library tab: Decompose rejects a stack
    // holding two equal configurations, which A → related B → A or a second tap during the push
    // would otherwise build.
    private val navigation = StackNavigation<Config>()
    private val playerNavigation = SingleFlightNavigationGuard<Config.Player>()
    private val _focusRequest = MutableValue(0)
    val focusRequest: Value<Int> = _focusRequest
    private var consumedFocusRequest = 0

    val stack: Value<ChildStack<Config, Child>> =
        childStack(
            source = navigation,
            serializer = Config.serializer(),
            initialConfiguration = Config.Home,
            // The Compose shell owns system back so only the visible tab can pop.
            handleBackButton = false,
            childFactory = ::child,
        )

    @Serializable
    sealed interface Config {
        @Serializable data object Home : Config

        @Serializable data class Detail(
            val serverId: String,
            val itemId: String,
        ) : Config

        @Serializable
        data class Player(
            val serverId: String,
            val itemId: String,
            val startPositionTicks: Long,
            /** Names one file when the item has several; null takes the server's first. */
            val mediaSourceId: String? = null,
        ) : Config

        /**
         * 演员页. [fromOtherTab] marks one opened for a detail page in another tab: leaving it takes
         * the viewer back there rather than to this tab's own pages underneath.
         */
        @Serializable data class Person(
            val request: PersonPageRequest,
            val fromOtherTab: Boolean = false,
        ) : Config

        /** A title of 演员页's TMDB 其他作品, on the same TMDB page 首页 opens. */
        @Serializable data class Info(
            val item: TmdbItem,
        ) : Config
    }

    sealed interface Child {
        class Home(
            val component: SearchHomeComponent,
        ) : Child

        class Detail(
            val component: DetailComponent,
        ) : Child

        class Player(
            val component: PlayerComponent,
        ) : Child

        class Person(
            val component: PersonComponent,
        ) : Child

        class Info(
            val component: TmdbInfoComponent,
        ) : Child
    }

    fun requestFocus() {
        _focusRequest.value += 1
    }

    /**
     * UI composition can come and go when tabs switch; the request and its consumed counter
     * live together here so rebuilding SearchScreen cannot replay an old keyboard request.
     */
    internal fun consumeFocusRequest(request: Int): Boolean {
        if (request <= consumedFocusRequest) return false
        consumedFocusRequest = request
        return true
    }

    fun navigateBack() {
        val leaving = stack.value.active.configuration
        (leaving as? Config.Player)?.let(playerNavigation::complete)
        navigation.pop()
        if (leaving is Config.Person && leaving.fromOtherTab) onPersonPageLeft()
    }

    /**
     * 演员页 on top of whatever this tab shows. Pushed over the search the viewer left, not in place
     * of it: their results are still there the next time they come to this tab.
     */
    fun openPerson(
        request: PersonPageRequest,
        fromOtherTab: Boolean,
    ) {
        navigation.pushToFront(Config.Person(request, fromOtherTab))
    }

    /**
     * Back to this tab's own root in one step — what tapping the current tab means.
     *
     * Popping one level at a time would land the user somewhere in the middle of the
     * stack they were trying to leave.
     */
    fun popToRoot() {
        (stack.value.active.configuration as? Config.Player)?.let(playerNavigation::complete)
        navigation.popTo(index = 0)
    }

    /** Empties this tab's root page for another profile, leaving whatever detail or player was on top. */
    fun clearForProfileSwitch() {
        popToRoot()
        (
            stack.value.items
                .firstOrNull()
                ?.instance as? Child.Home
        )?.component?.let { component ->
            component.flags.clear()
            val store = component.store
            store.accept(SearchIntent.Clear)
            // ✕ leaves what 筛选 holds; the next profile does not inherit the last one's servers,
            // libraries and watch state.
            store.accept(SearchIntent.ClearFilters)
        }
    }

    fun search(query: String) {
        popToRoot()
        val home =
            stack.value.items
                .firstOrNull()
                ?.instance as? Child.Home ?: return
        home.component.store.accept(SearchIntent.QueryChanged(query))
        home.component.store.accept(SearchIntent.Submit)
    }

    fun openPlaylist(rule: com.yfuse.core.data.SmartPlaylist) {
        popToRoot()
        (stack.value.active.instance as? Child.Home)?.component?.store?.accept(SearchIntent.ApplyPlaylist(rule))
    }

    private fun openPlayer(config: Config.Player) {
        val active = stack.value.active.configuration as? Config.Player
        if (!playerNavigation.tryBegin(config, active)) return
        try {
            navigation.pushToFront(config)
        } catch (failure: Throwable) {
            if (failure is CancellationException) throw failure
            playerNavigation.complete(config)
            throw failure
        }
    }

    private fun child(
        config: Config,
        context: ComponentContext,
    ): Child =
        when (config) {
            Config.Home ->
                Child.Home(
                    SearchHomeComponent(
                        componentContext = context,
                        storeFactory = storeFactory,
                        repo = repo,
                        registry = registry,
                        history = history,
                        dependencies = dependencies,
                        onOpenServerSettings = onOpenServerSettings,
                        onOpenItem = { serverId, itemId ->
                            navigation.openFrom(config, Config.Detail(serverId, itemId))
                        },
                        onPlayItem = { serverId, itemId, ticks ->
                            openPlayer(Config.Player(serverId, itemId, ticks))
                        },
                    ),
                )
            is Config.Detail ->
                Child.Detail(
                    DetailComponent(
                        componentContext = context,
                        storeFactory = storeFactory,
                        repo = repo,
                        registry = registry,
                        itemId = config.itemId,
                        serverId = config.serverId,
                        dependencies = dependencies,
                        onBack = { navigation.pop() },
                        onOpenRelated = { serverId, itemId ->
                            navigation.openFrom(config, Config.Detail(serverId, itemId))
                        },
                        onPlay = { serverId, itemId, ticks, mediaSourceId ->
                            openPlayer(Config.Player(serverId, itemId, ticks, mediaSourceId))
                        },
                    ),
                )
            is Config.Player -> {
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
                        onBack = {
                            playerNavigation.complete(config)
                            navigation.pop()
                        },
                    ),
                )
            }
            is Config.Person ->
                Child.Person(
                    PersonComponent(
                        componentContext = context,
                        repo = repo,
                        tmdb = tmdb,
                        registry = registry,
                        request = config.request,
                        // Through navigateBack, so an 演员页 opened for another tab goes back there.
                        onBack = ::navigateBack,
                        onOpenItem = { serverId, itemId ->
                            navigation.openFrom(config, Config.Detail(serverId, itemId))
                        },
                        onOpenTmdbItem = { item -> navigation.openFrom(config, Config.Info(item)) },
                    ),
                )
            is Config.Info ->
                Child.Info(
                    TmdbInfoComponent(
                        componentContext = context,
                        tmdb = tmdb,
                        emby = repo,
                        registry = registry,
                        item = config.item,
                        embyItemId = null,
                        followStore = dependencies.calendarFollowStore,
                        onBack = { navigation.pop() },
                        onPlayTarget = { serverId, itemId, ticks ->
                            openPlayer(Config.Player(serverId, itemId, ticks))
                        },
                    ),
                )
        }
}

class SearchHomeComponent(
    componentContext: ComponentContext,
    storeFactory: StoreFactory,
    repo: EmbyRepository,
    private val registry: ServerRegistry,
    history: SearchHistory,
    dependencies: AppDependencies,
    val onOpenServerSettings: () -> Unit,
    val onOpenItem: (serverId: String, itemId: String) -> Unit,
    /** 浮起菜单's 播放: straight to the player from where the title was left, or from [startTicks]. */
    val onPlayItem: (serverId: String, itemId: String, startTicks: Long) -> Unit = { _, _, _ -> },
) : ComponentContext by componentContext {
    private val scope = componentScope(lifecycle)
    private val personal by lazy {
        org.koin.core.context.GlobalContext
            .get()
            .get<com.yfuse.core.personal.PersonalLibraryRepository>()
    }
    val access get() = personal.policy

    fun recoverSearch() {
        when (store.state.recovery(access.value.canManageServers)) {
            SearchRecovery.AddServer -> onOpenServerSettings()
            SearchRecovery.ExitPlaylist -> store.accept(SearchIntent.ExitPlaylist)
            SearchRecovery.ClearFilters -> store.accept(SearchIntent.ClearFilters)
            SearchRecovery.Retry -> store.accept(SearchIntent.Retry)
        }
    }

    /** Shares the same fresh-link and sidecar preparation path as the file browser. */
    val fileSources: com.yfuse.feature.filesource.FileSourcesController by lazy {
        val koin =
            org.koin.core.context.GlobalContext
                .get()
        com.yfuse.feature.filesource.FileSourcesController(
            registry = koin.get(),
            client = koin.get(),
            progressStore = koin.get(),
            libraryStore = koin.get(),
            scanner = koin.get(),
            scope = scope,
        )
    }

    /** Search remains composed logically while detail covers it; retain its real viewport. */
    internal val listState = LazyListState()

    /**
     * 标记已看 and 收藏 from a result's 浮起菜单. Results are a snapshot; this remembers what was
     * changed since the search ran.
     */
    val flags =
        LiftFlagWriter(
            scope = componentScope(lifecycle),
            writer = dependencies.serverSyncManager,
            serverById = registry::serverById,
            playbackSync =
                org.koin.core.context.GlobalContext
                    .get()
                    .get<com.yfuse.core.sync.playback.PlaybackSyncManager>(),
        )

    fun serverBaseUrl(serverId: String): String = registry.serverById(serverId)?.baseUrl.orEmpty()

    /** Emby image endpoints need the session token when the server requires auth. */
    fun serverAccessToken(serverId: String): String = registry.serverById(serverId)?.accessToken.orEmpty()

    val store =
        SearchStoreFactory(
            storeFactory = storeFactory,
            repo = repo,
            registry = registry,
            history = history,
            playbackPreferences = dependencies.playbackPreferences,
            healthMonitor = dependencies.serverHealthMonitor,
        ).create()

    init {
        lifecycle.doOnDestroy(store::dispose)
    }
}
