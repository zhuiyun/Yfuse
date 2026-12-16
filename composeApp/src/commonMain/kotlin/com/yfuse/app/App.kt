package com.yfuse.app

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import com.arkivanov.decompose.extensions.compose.subscribeAsState
import com.arkivanov.mvikotlin.extensions.coroutines.states
import com.yfuse.app.RootComponent.Tab
import com.yfuse.backend.BackendAccess
import com.yfuse.core.account.AccountState
import com.yfuse.core.account.canUseWatchTogether
import com.yfuse.core.data.BadgePackRepository
import com.yfuse.core.data.ThemePreferences
import com.yfuse.core.data.WatchTogetherPreferences
import com.yfuse.core.designsystem.ActionToast
import com.yfuse.core.designsystem.AppBackdrop
import com.yfuse.core.designsystem.AppIcons
import com.yfuse.core.designsystem.CALM_DURATION_SCALE
import com.yfuse.core.designsystem.ConfirmDialog
import com.yfuse.core.designsystem.Dimens
import com.yfuse.core.designsystem.GlassMaterialPreset
import com.yfuse.core.designsystem.GlassStyle
import com.yfuse.core.designsystem.LiftMenuHost
import com.yfuse.core.designsystem.LiftMenuState
import com.yfuse.core.designsystem.LocalAccessibilityOptions
import com.yfuse.core.designsystem.LocalBadgePack
import com.yfuse.core.designsystem.LocalBuiltInBadgeStyle
import com.yfuse.core.designsystem.LocalGlassMaterialPreset
import com.yfuse.core.designsystem.LocalLiftMenu
import com.yfuse.core.designsystem.LocalMediaSpecBadgesVisible
import com.yfuse.core.designsystem.LocalOverlayVisibility
import com.yfuse.core.designsystem.LocalPosterBadgeConfig
import com.yfuse.core.designsystem.LocalPosterCaptionsVisible
import com.yfuse.core.designsystem.LocalPulseSweepEnabled
import com.yfuse.core.designsystem.LocalRouteVisible
import com.yfuse.core.designsystem.LocalTabIdentity
import com.yfuse.core.designsystem.LocalTabReselected
import com.yfuse.core.designsystem.LocalTips
import com.yfuse.core.designsystem.LocalToastBottomInset
import com.yfuse.core.designsystem.Motion
import com.yfuse.core.designsystem.OfficialNavDisplay
import com.yfuse.core.designsystem.OfficialNavMotion
import com.yfuse.core.designsystem.PosterBadgeConfig
import com.yfuse.core.designsystem.SkeletonPulseProvider
import com.yfuse.core.designsystem.YfuseTheme
import com.yfuse.core.designsystem.calmMotion
import com.yfuse.core.designsystem.playerHandoffStage
import com.yfuse.core.designsystem.rememberBackdropState
import com.yfuse.core.designsystem.resolveDark
import com.yfuse.core.designsystem.shellBackdropSource
import com.yfuse.core.designsystem.useDualPaneLayout
import com.yfuse.core.network.LocalNetworkAccessNotice
import com.yfuse.feature.home.HomeTabComponent
import com.yfuse.feature.home.HomeTabScreen
import com.yfuse.feature.library.LibraryComponent
import com.yfuse.feature.library.LibraryScreen
import com.yfuse.feature.player.ActivePlayback
import com.yfuse.feature.player.PlaybackReportingWarning
import com.yfuse.feature.profile.ProfileTabComponent
import com.yfuse.feature.profile.ProfileTabScreen
import com.yfuse.feature.search.SearchComponent
import com.yfuse.feature.search.SearchScreen
import com.yfuse.feature.servers.ServersTabComponent
import com.yfuse.feature.servers.ServersTabScreen
import com.yfuse.feature.watch.InviteResolution
import com.yfuse.feature.watch.WatchInviteSheet
import com.yfuse.feature.watch.WatchRoomInfoDialog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.koin.core.context.GlobalContext
import kotlin.math.roundToInt

internal data class NavigationGlassVisuals(
    val shell: Color,
    val selection: Color,
)

/**
 * The navigation furniture's plate and pill for the two fallback materials — 毛玻璃 and
 * 减弱透明度. The liquid style draws a lens instead: see `Modifier.navigationGlass` and
 * `drawLensIsland`.
 */
internal fun navigationGlassVisuals(
    palette: com.yfuse.core.designsystem.Palette,
    accent: com.yfuse.core.designsystem.AccentColors,
): NavigationGlassVisuals =
    NavigationGlassVisuals(
        shell = palette.glassStrong,
        selection = accent.container.copy(alpha = if (palette.isDark) 0.44f else 0.58f),
    )

/**
 * The persistent destinations, with an optional custom home. Discovery opens from the watching tab;
 * [SearchButton] remains a separate control beside the capsule.
 */
internal fun navigationTabs(customHomeVisible: Boolean = true) =
    listOf(
        TabItem(Tab.Browse, "媒体库", AppIcons.TabLibrary),
        TabItem(Tab.CustomHome, "首页", AppIcons.TabHome),
        TabItem(Tab.Watching, "观看", AppIcons.TabWatching),
        TabItem(Tab.Servers, "服务器", AppIcons.TabServers),
        TabItem(Tab.Profile, "我的", AppIcons.TabProfile),
    ).filter { customHomeVisible || it.tab != Tab.CustomHome }

internal val LocalNavigationTabs = androidx.compose.runtime.compositionLocalOf { navigationTabs() }

@Composable
fun App(
    root: RootComponent,
    overlay: @Composable () -> Unit = {},
) {
    BindBackgroundServices(root)
    val customHomeVisible by root.themePreferences.customHomeVisible.collectAsState()
    val pulseSweep by root.themePreferences.pulseSweep.collectAsState()
    val navCollapseOnScroll by root.themePreferences.navCollapseOnScroll.collectAsState()
    val backgroundImage by root.themePreferences.backgroundImage.collectAsState()
    val backgroundDim by root.themePreferences.backgroundDim.collectAsState()

    AppTheme(root.themePreferences) {
        val accessibility = LocalAccessibilityOptions.current
        val motionOff = accessibility.reduceMotion
        val savedServers by root.dependencies.serverRegistry.data
            .collectAsState()
        val active by root.activeTab.subscribeAsState()
        LaunchedEffect(customHomeVisible, active) {
            if (!customHomeVisible && active == Tab.CustomHome) root.selectTab(Tab.Browse)
        }
        val homeStack by root.home.stack.subscribeAsState()
        val widgetStack by root.widgetHome.stack.subscribeAsState()
        val browseStack by root.browse.stack.subscribeAsState()
        val watchingStack by root.watching.stack.subscribeAsState()
        val searchStack by root.search.stack.subscribeAsState()
        val profileStack by root.profile.stack.subscribeAsState()
        // Floating controls and global dialogs follow the visible destination. Each
        // retained tab and each pane also gets its own scope while routes overlap.
        val tabGlass: (Tab) -> GlassMaterialPreset = { tab ->
            when (tab) {
                Tab.Home -> homeStack.active.configuration.routeGlass()
                Tab.CustomHome -> widgetStack.active.configuration.routeGlass()
                Tab.Browse -> browseStack.active.configuration.routeGlass()
                Tab.Watching -> watchingStack.active.configuration.routeGlass()
                Tab.Search -> searchStack.active.configuration.routeGlass()
                Tab.Servers, Tab.Profile -> GlassMaterialPreset.Frosted
            }
        }
        // `ActivePlayback.state` ticks with every playback position update while a mini
        // player/PiP is open; every read here only ever needs `active`, so collecting the
        // whole object recomposed this entire shell on every tick. A remembered derived
        // flow keeps that narrow, the same way [ActivityStatusCapsule] derives its own
        // cast/room summaries from their source flows.
        val miniPlaybackActiveFlow = remember { ActivePlayback.state.map { it.active }.distinctUntilChanged() }
        val miniPlaybackActive by miniPlaybackActiveFlow.collectAsState(ActivePlayback.state.value.active)
        val reportingCoordinator = root.dependencies.playbackReportingCoordinator
        LaunchedEffect(reportingCoordinator) {
            reportingCoordinator.flushPending()
        }
        // Watch-together lives above the tabs: an invite can arrive from a chat app at any
        // moment, and an active room has to stay visible after the player is dismissed —
        // the client is a singleton, so without this the user could be in a room with no
        // indication anywhere in the app.
        val watchTogether = root.dependencies.watchTogether
        val inviteResolver = root.dependencies.inviteResolver
        val watchState by watchTogether.state.collectAsState()
        val pendingInvite by root.pendingInvite.collectAsState()
        val accountState by root.dependencies.account.state
            .collectAsState()
        val watchAvailable = accountState.canUseWatchTogether()
        // Only the live invitation may resume after signing in. Never persist a link, auto-join
        // a room or surface an abandoned login on a subsequent visit.
        var awaitingInviteLogin by remember(pendingInvite) { mutableStateOf(false) }
        LaunchedEffect(awaitingInviteLogin, active, watchAvailable, pendingInvite) {
            if (!awaitingInviteLogin) return@LaunchedEffect
            when {
                watchAvailable -> awaitingInviteLogin = false
                active != Tab.Profile -> root.dismissInvite()
                else -> {
                    kotlinx.coroutines.delay(10L * 60_000L)
                    if (awaitingInviteLogin && root.pendingInvite.value == pendingInvite) root.dismissInvite()
                }
            }
        }

        var inviteResolution by remember {
            mutableStateOf<InviteResolution>(InviteResolution.Resolving)
        }
        LaunchedEffect(pendingInvite, watchAvailable) {
            val invite = pendingInvite ?: return@LaunchedEffect
            if (!watchAvailable) return@LaunchedEffect
            inviteResolution = InviteResolution.Resolving
            if (invite.unsupportedEndpoint == null) {
                inviteResolution = inviteResolver.resolve(invite)
            }
        }

        // Following a room that was joined by code alone (「我的」→ 加入一起看).
        //
        // That entry has no media context, so it enters the room with an empty mediaKey and
        // there is nothing to open — joining looked completely inert from the guest's side
        // while the host's player correctly showed two people in the room. An invite link
        // avoids this only because its sheet resolves the title *before* joining; a typed
        // code has to take the room's own timeline as the answer instead, which is what this
        // does the moment the server hands one over.
        // Keyed by room *and* media, not room alone: the host changing what the room is
        // watching has to be followed too, and a lookup that came back empty must be free
        // to succeed on the next title rather than writing the room off for good.
        var followed by remember { mutableStateOf<Pair<String, String>?>(null) }
        LaunchedEffect(watchState.roomCode, watchState.mediaKey, watchState.isHost, watchState.controlMode) {
            val roomCode = watchState.roomCode
            if (roomCode == null) {
                // Left the room; a later re-join of the same code has to be followed again.
                followed = null
                return@LaunchedEffect
            }
            // A host already knows what it is playing, and a player that is already up
            // reconciles from the timeline on its own.
            if ((watchState.isHost && watchState.controlMode == com.yfuse.core.sync.WatchControlMode.HostOnly) ||
                miniPlaybackActive
            ) {
                return@LaunchedEffect
            }
            val mediaKey = watchState.mediaKey?.takeIf { it.isNotBlank() } ?: return@LaunchedEffect
            if (followed == roomCode to mediaKey) return@LaunchedEffect
            // Resolving and opening is the same work as entering a room by hand, and lives
            // with it — this effect owns only the decision to do it unasked, which is what
            // the guard above is. 「我的」→ 一起看 → 进入房间 is the way back once this has
            // fired and the user has since left the player.
            if (root.followWatchRoom()) followed = roomCode to mediaKey
        }

        // The bar belongs to the three roots; any pushed page (detail, grid, add
        // server, player) owns the whole screen.
        val serverBrowser by root.servers.fileSources.browser
            .collectAsState()
        val atRoot =
            when (active) {
                Tab.Home -> homeStack.active.instance is HomeTabComponent.Child.Home
                Tab.Browse -> browseStack.active.instance is LibraryComponent.Child.Home
                Tab.Watching -> watchingStack.items.size == 1
                Tab.CustomHome -> widgetStack.items.size == 1
                Tab.Servers -> serverBrowser == null
                Tab.Search -> searchStack.active.instance is SearchComponent.Child.Home
                Tab.Profile -> profileStack.active.instance is ProfileTabComponent.Child.Home
            }
        // The bar belongs to the roots and nothing else: it used to also ride along on the
        // library's grid. Under a scroll it no longer slides away either — with 滚动时收起导航栏
        // on it collapses to the one key below, so "is the bar there?" never depends on where the
        // user has scrolled to; with it off, it simply stays up.
        val showBottomBar = atRoot && active != Tab.Home

        // Reading gets the screen; navigating gets it back. Not saveable on purpose: a collapsed
        // bar is a transient consequence of where the finger just went, and restoring one after
        // process death would leave the user looking at an app with no visible navigation and no
        // idea why.
        // Read by the dock alone, so a collapse recomposes the dock and not the shell around it.
        val navCollapsed = remember { mutableStateOf(false) }
        val navCollapseGuard = remember { NavigationCollapseGuard() }
        // Arriving anywhere new is a fresh page, and a fresh page shows its bar; so does turning
        // the collapse off while the bar is collapsed.
        LaunchedEffect(active, navCollapseOnScroll) {
            navCollapsed.value = false
            navCollapseGuard.reset()
        }
        val navScroll = rememberNavCollapseConnection(navCollapsed, navCollapseGuard)

        // An overlay owned by one of the tab screens composes below this shell's floating
        // furniture, so the bar has to be told to get out of its way. The visibility is the
        // theme's own: the dialog backdrop capture listens to the same object, and a second one
        // provided here would leave that capture waiting on a counter no dialog ever reaches.
        val overlays = LocalOverlayVisibility.current

        var roomInfoOpen by remember { mutableStateOf(false) }

        // Each tab keeps its own saved state — above all, where it was scrolled to.
        //
        // Only the active tab is composed, so switching away used to discard the outgoing
        // tab's state outright: `rememberLazyListState` is saveable, but nothing was holding
        // its saved value once the branch left the tree, and every switch landed the user
        // back at the top of the page they had already scrolled through.
        val tabStates = rememberSaveableStateHolder()
        // What the floating bottom furniture blurs. The page is captured here and the bar
        // is a sibling drawn after it, which is the arrangement that keeps the bar out of
        // its own backdrop — see [backdropSource].
        val backdrop = rememberBackdropState()
        // Whether anything is sampling [backdrop]: the dock, composed exactly while it is visible or
        // still animating out, and a lifted poster's blur. A pushed page, which owns the whole screen
        // and may capture a backdrop of its own, is otherwise not also recorded here.
        // Written from the dock's effect and read only inside the capture's draw.
        val dockOnScreen = remember { mutableStateOf(false) }
        // How tall the activity capsule stands over the dock, and zero while it is away: a toast on
        // a root page rests above it. Written from the capsule's layout, read by [ToastFloor] alone.
        val activityCapsuleHeight = remember { mutableStateOf(0.dp) }
        // 浮起菜单: every content poster lifts into this one host, drawn over the dock below.
        val liftMenu = remember { LiftMenuState() }
        val tips = rememberAppTips()
        val removals = remember(root) { PendingRemovals() }
        CompositionLocalProvider(
            LocalGlassMaterialPreset provides tabGlass(active),
            LocalRemovals provides removals,
            LocalPulseSweepEnabled provides pulseSweep,
            LocalTabReselected provides root.tabReselected,
            LocalLiftMenu provides liftMenu,
            LocalTips provides tips,
        ) {
            BindProductServices(root)
            val permissionScope = rememberCoroutineScope()
            LocalNetworkAccessNotice(hasServers = savedServers.servers.isNotEmpty()) {
                permissionScope.launch { root.dependencies.serverHealthMonitor.refreshAll() }
            }
            PlaybackReportingWarning(reportingCoordinator)
            SkeletonPulseProvider {
                AppBackdrop(
                    // A wallpaper is decoration, and 减弱透明度 is the switch for people who
                    // need the page to be a flat readable surface. It wins.
                    imageUri = backgroundImage.takeUnless { accessibility.opaqueGlass },
                    dim = backgroundDim,
                ) {
                    // The page's half of the player transitions draws over, and transforms, this whole
                    // shell — dock and capsules included — while a launch is under way; idle it adds nothing.
                    BoxWithConstraints(Modifier.fillMaxSize().playerHandoffStage()) {
                        val wide = useDualPaneLayout(maxWidth, maxHeight)
                        val dockMaxWidth = if (maxWidth >= 600.dp) 560.dp else 520.dp
                        val onSelectTab: (Tab) -> Unit = { tab ->
                            if (tab == active) {
                                root.reselectTab(tab, atRoot)
                            } else {
                                root.selectTab(tab)
                            }
                        }
                        // On a root page, unless the tab has opened a page over its root — 我的's
                        // settings pages, 首页's 查看全部 — which the dock steps aside for.
                        val dockShown = (showBottomBar || (wide && active != Tab.Home)) && overlays?.coversShell != true
                        // Let the selected tab paint before the destination's first composition. Rapid taps
                        // replace the pending destination, and a route change cancels it.
                        var requestedTab by remember(active, dockShown) { mutableStateOf<Tab?>(null) }
                        LaunchedEffect(requestedTab, active, dockShown) {
                            val destination = requestedTab ?: return@LaunchedEffect
                            withFrameNanos { }
                            if (dockShown && requestedTab == destination) {
                                requestedTab = null
                                onSelectTab(destination)
                            }
                        }
                        Box(
                            Modifier
                                .fillMaxSize()
                                // Only a dock that is up collapses under a scroll, and only while the
                                // setting asks for it. Pushed pages own the whole screen and have no
                                // root navigation to collapse or expand; nor does a page opened over a
                                // root, and scrolling one used to collapse the dock it had hidden.
                                .then(
                                    if (dockShown && navCollapseOnScroll) {
                                        Modifier.nestedScroll(navScroll)
                                    } else {
                                        Modifier
                                    },
                                ).shellBackdropSource(
                                    state = backdrop,
                                    activeKey = Triple(active, atRoot, savedServers.servers.size),
                                    windowSize = maxWidth to maxHeight,
                                    scrollActive = dockShown,
                                    record = { dockOnScreen.value || liftMenu.isOpen },
                                ),
                        ) {
                            val previousRootTab = remember { arrayOf(active) }
                            val rootMotion = remember(active) { rootTabMotion(previousRootTab[0], active) }
                            val rootTabDirection =
                                remember(active) { active.ordinal.compareTo(previousRootTab[0].ordinal) }
                            SideEffect { previousRootTab[0] = active }
                            // Top-level tabs are a real Navigation 3 back stack, while each tab's
                            // nested host continues to own its child routes. This host opts into
                            // equal-level root motion; nested stacks own their push/pop gestures.
                            CompositionLocalProvider(
                                LocalWideWindow provides wide,
                                LocalFloatingDockVisible provides dockShown,
                            ) {
                                ToastFloor(dockShown, activityCapsuleHeight) {
                                    OfficialNavDisplay(
                                        backStack = topLevelBackStack(active, root.startTab, root.discoveryReturnTab),
                                        // A child route can be pushed before its Compose handler is
                                        // ready. Re-read the model before returning between tabs.
                                        onBack = { root.navigateBackFromModel() },
                                        contentKey = { "tab:${it.name}" },
                                        modifier =
                                            Modifier.fillMaxSize().then(
                                                if (wide && dockShown) {
                                                    Modifier.padding(bottom = floatingNavigationContentInset())
                                                } else {
                                                    Modifier
                                                },
                                            ),
                                        // Artwork feeds paint their dynamic backdrop edge-to-edge behind
                                        // horizontal cutouts on both phones and wide screens.
                                        insetEntryHorizontally = { it != Tab.Home && it != Tab.Browse },
                                        entryGlass = tabGlass,
                                        motion = rootMotion,
                                        tabDirection = rootTabDirection,
                                        popMotion = rootPopMotion(active, root.startTab, rootMotion),
                                    ) { tab ->
                                        CompositionLocalProvider(
                                            LocalTabIdentity provides tab.name,
                                            LocalDockSpaceReserved provides (wide && dockShown),
                                        ) {
                                            tabStates.SaveableStateProvider(tab.name) {
                                                when (tab) {
                                                    Tab.Home ->
                                                        com.yfuse.feature.personal.PersonalDiscoveryGuard(
                                                            onOpenLibrary = root::returnFromDiscovery,
                                                        ) { HomeTabScreen(root.home) }
                                                    Tab.CustomHome ->
                                                        HomeTabScreen(root.widgetHome) {
                                                            com.yfuse.feature.widgets
                                                                .CustomHomeScreen(
                                                                    root.themePreferences,
                                                                    onOpenTmdb = root::openWidgetTitle,
                                                                )
                                                        }
                                                    Tab.Browse -> LibraryScreen(root.browse)
                                                    Tab.Watching -> LibraryScreen(root.watching)
                                                    Tab.Servers -> ServersTabScreen(root.servers)
                                                    Tab.Search ->
                                                        androidx.compose.foundation.layout.Column {
                                                            val backToInvite by root.searchInvite.collectAsState()
                                                            if (backToInvite != null) {
                                                                androidx.compose.foundation.layout.Row {
                                                                    androidx.compose.material3.TextButton(
                                                                        onClick = { root.finishInviteSearch(true) },
                                                                    ) {
                                                                        androidx.compose.material3.Text("返回共看邀请")
                                                                    }
                                                                    androidx.compose.material3.TextButton(
                                                                        onClick = { root.finishInviteSearch(false) },
                                                                    ) {
                                                                        androidx.compose.material3.Text("取消邀请")
                                                                    }
                                                                }
                                                            }
                                                            SearchScreen(root.search)
                                                        }
                                                    Tab.Profile -> ProfileTabScreen(root.profile)
                                                }
                                            }
                                        }
                                    }
                                    ServerNoticeToast(root.servers)
                                    RemovalHost(removals, root.dependencies)
                                }
                            }
                        }

                        // The dock leaves with the page rather than in one frame. Pushing a detail
                        // route animates the content over Motion.PUSH while the bar was simply
                        // dropped out of composition, so the one piece of furniture that stays
                        // still across the whole app was also the only thing that ever blinked.
                        // Whether the dock is *wanted* still follows [showBottomBar] alone, so
                        // nothing that reasons about the bar's presence is waiting on an animation.
                        //
                        // The dock leaves when a route is pushed and comes back when one is popped,
                        // so those are its durations — they used to be the other way round, which
                        // made the bar linger after the page it belonged to had already gone.
                        // Under 静息 those pages fade over a few dp, so the dock, and the status
                        // capsule riding these same transitions, does too, at 静息's shorter length.
                        val calmDock = !motionOff && calmMotion()
                        val dockEnter =
                            when {
                                motionOff -> 0
                                calmDock -> (Motion.POP * CALM_DURATION_SCALE).roundToInt()
                                else -> Motion.POP
                            }
                        val dockExit =
                            when {
                                motionOff -> 0
                                calmDock -> (Motion.QUICK * CALM_DURATION_SCALE).roundToInt()
                                else -> Motion.QUICK
                            }
                        val calmDockTravelPx = with(LocalDensity.current) { CalmDockTravel.roundToPx() }
                        // Half its own height, not all of it: the bar is furniture settling back
                        // into place, and a full-height slide reads as a separate object flying in
                        // from off-screen.
                        val dockTravel: (Int) -> Int = { height ->
                            if (calmDock) minOf(height / 2, calmDockTravelPx) else height / 2
                        }
                        val dockExitTravel: (Int) -> Int = { height ->
                            if (calmDock) minOf(height, calmDockTravelPx) else height
                        }
                        val dockEnterTransition =
                            fadeIn(tween(dockEnter, easing = Motion.Curve)) +
                                slideInVertically(
                                    animationSpec = tween(dockEnter, easing = Motion.Curve),
                                    initialOffsetY = dockTravel,
                                )
                        val dockExitTransition =
                            fadeOut(tween(dockExit, easing = Motion.Curve)) +
                                slideOutVertically(
                                    animationSpec = tween(dockExit, easing = Motion.Curve),
                                    targetOffsetY = dockExitTravel,
                                )
                        var quickDockAction by remember { mutableStateOf<DockQuickAction?>(null) }
                        LaunchedEffect(active, dockShown) {
                            if (!dockShown) quickDockAction = null
                        }
                        if (quickDockAction != null) {
                            Box(
                                Modifier
                                    .fillMaxSize()
                                    .pointerInput(Unit) {
                                        detectTapGestures { quickDockAction = null }
                                    },
                            )
                        }
                        AnimatedVisibility(
                            visible = dockShown,
                            // The one piece of furniture that stays still across the whole app
                            // does not ride the cold-start library wave either.
                            modifier =
                                Modifier
                                    .align(Alignment.BottomCenter)
                                    .navigationBarsPadding(),
                            enter = dockEnterTransition,
                            exit = dockExitTransition,
                            label = "bottomNavigationDock",
                        ) {
                            DisposableEffect(dockOnScreen) {
                                dockOnScreen.value = true
                                onDispose { dockOnScreen.value = false }
                            }
                            // A dock that comes back — from a pushed page, or from a page opened over the
                            // root — arrives open, with 搜索 budding off it, however collapsed it left.
                            // Reset once it has gone, so the next one is composed open and plays its
                            // entrance; and when it is called back halfway out, which opens it in place.
                            // Never while it stays up: collapsing then is the scroll's to decide.
                            DisposableEffect(navCollapsed, navCollapseGuard) {
                                onDispose {
                                    navCollapsed.value = false
                                    navCollapseGuard.reset()
                                }
                            }
                            LaunchedEffect(dockShown) {
                                if (dockShown) {
                                    navCollapsed.value = false
                                    navCollapseGuard.reset()
                                }
                            }
                            // Still composed while it slides away, but no longer the bar: a tap on the
                            // current tab in those 280ms popped the page that had just been pushed.
                            val dockWanted by rememberUpdatedState(dockShown)
                            val serversState by root.servers.store.states
                                .collectAsState(root.servers.store.state)
                            val serverHealth by root.servers.health.health
                                .collectAsState()
                            val lastWatched by root.servers.activity.lastWatched
                                .collectAsState()
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                DockQuickActionPopover(
                                    action = quickDockAction,
                                    servers = serversState.servers,
                                    activeServerId = serversState.defaultServerId,
                                    health = serverHealth,
                                    lastWatched = lastWatched,
                                    onSelectServer = { id ->
                                        if (dockWanted) {
                                            root.servers.openCheckedServer(
                                                id,
                                                onOffline = {
                                                    root.servers.store.accept(
                                                        com.yfuse.feature.servers.ServersIntent.ShowNotice(
                                                            "暂时无法连接，正在重新检测",
                                                        ),
                                                    )
                                                },
                                                onSignIn = { onSelectTab(Tab.Servers) },
                                                onReady = { onSelectTab(Tab.Browse) },
                                            )
                                        }
                                    },
                                    onOpenServers = { if (dockWanted) onSelectTab(Tab.Servers) },
                                    onOpenHistory = { if (dockWanted) onSelectTab(Tab.Watching) },
                                    onOpenSearch = { if (dockWanted) onSelectTab(Tab.Search) },
                                    onDismiss = { quickDockAction = null },
                                    backdrop = backdrop,
                                )
                                CompositionLocalProvider(
                                    LocalNavigationTabs provides navigationTabs(customHomeVisible),
                                ) {
                                    BottomNavigationDock(
                                        active = requestedTab ?: active,
                                        collapsed = navCollapsed.value,
                                        onSelect = {
                                            quickDockAction = null
                                            if (dockWanted) requestedTab = it
                                        },
                                        onExpand = {
                                            if (dockWanted) {
                                                // A tap during a fling is explicit navigation intent. Keep the
                                                // expanded dock pinned until that fling finishes or the user
                                                // starts a new direct scroll gesture.
                                                navCollapseGuard.onManualExpand()
                                                navCollapsed.value = false
                                            }
                                        },
                                        onSearch = {
                                            quickDockAction = null
                                            if (dockWanted) requestedTab = Tab.Search
                                        },
                                        backdrop = backdrop,
                                        cueKey = pendingInvite?.roomCode,
                                        activeSessionHalo =
                                            miniPlaybackActive || watchState.connected || pendingInvite != null,
                                        onLongPressTab = { tab ->
                                            quickDockAction =
                                                when (tab) {
                                                    Tab.Servers ->
                                                        if (quickDockAction ==
                                                            DockQuickAction.Servers
                                                        ) {
                                                            null
                                                        } else {
                                                            DockQuickAction.Servers
                                                        }
                                                    Tab.Watching ->
                                                        if (quickDockAction ==
                                                            DockQuickAction.History
                                                        ) {
                                                            null
                                                        } else {
                                                            DockQuickAction.History
                                                        }
                                                    Tab.Search -> {
                                                        root.openSearch()
                                                        null
                                                    }
                                                    else -> null
                                                }
                                        },
                                    )
                                }
                            }
                        }
                        // One slot above the tab bar, and the two things that can occupy it
                        // never coexist: while a player is alive the mini player carries the
                        // room note itself, and the room bar is for exactly the case where it
                        // isn't — the player closed, the room still up.
                        val bottomStackSlot =
                            Modifier
                                .align(Alignment.BottomCenter)
                                .navigationBarsPadding()
                                .widthIn(max = dockMaxWidth)
                                .padding(horizontal = Dimens.tabBarInset)
                                // The dock's own height — it grows with the font scale — plus
                                // its margin below and a step of air above it.
                                .padding(bottom = activityCapsuleOffset(dockHeight()))
                        // Video backgrounding is represented by Android PiP. The old long,
                        // music-like mini controller duplicated transport controls and only
                        // appeared at tab roots, so it is intentionally not rendered here.
                        //
                        // The bar rides the dock's own enter and exit. It sits on top of the dock
                        // and used to be dropped straight out of composition while the dock below
                        // it slid away, so the pair came apart every time a route was pushed.
                        ActivityStatusCapsule(
                            root = root,
                            onRoomInfo = { roomInfoOpen = true },
                            modifier = bottomStackSlot,
                            visible = dockShown && !miniPlaybackActive,
                            enter = dockEnterTransition,
                            exit = dockExitTransition,
                            backdrop = backdrop,
                            onHeightChanged = { activityCapsuleHeight.value = it },
                        )

                        // Above the page, the dock and the capsule, so a lifted poster dims all of
                        // them; below the dialog windows, which a menu row may open.
                        LiftMenuHost(liftMenu, backdrop = backdrop)

                        // A room survives the process: the client keeps the capabilities the
                        // server granted, so a restart can offer to go back instead of making
                        // the guest hunt for the invite again. Declining forgets the room.
                        // The shell's own dialogs are windows above everything, the launch splash
                        // included; they wait for the app to be on screen before asking anything.
                        val launchSettled = LocalRouteVisible.current
                        LaunchedEffect(pendingInvite) {
                            if (!BackendAccess.Default.enabled && pendingInvite != null) root.dismissInvite()
                        }
                        val resumableRoom by watchTogether.resumableRoom.collectAsState()
                        val rejoinOffer =
                            resumableRoom?.takeIf {
                                launchSettled &&
                                    watchAvailable &&
                                    watchState.roomCode == null &&
                                    !watchState.connecting &&
                                    !watchState.reconnecting
                            }
                        var rejoinDeclinedFor by remember { mutableStateOf<String?>(null) }
                        if (rejoinOffer != null && rejoinDeclinedFor != rejoinOffer.roomCode) {
                            ConfirmDialog(
                                title = "回到上次的一起看房间？",
                                message = "房间 ${rejoinOffer.roomCode} 还在，你上次离开时没有退出。",
                                confirmLabel = "回到房间",
                                dismissLabel = "不用了",
                                onConfirm = {
                                    watchTogether.rejoinPersistedRoom(WatchTogetherPreferences.DEFAULT_ENDPOINT)
                                },
                                onDismiss = {
                                    rejoinDeclinedFor = rejoinOffer.roomCode
                                    watchTogether.discardPersistedRoom()
                                },
                            )
                        }

                        if (roomInfoOpen) {
                            WatchRoomInfoDialog(
                                state = watchState,
                                resolver = inviteResolver,
                                onEnter = root::enterWatchRoom,
                                onDismiss = { roomInfoOpen = false },
                            )
                        }

                        pendingInvite?.takeIf { launchSettled && BackendAccess.Default.enabled }?.let { invite ->
                            if (invite.unsupportedEndpoint != null || watchAvailable) {
                                WatchInviteSheet(
                                    roomCode = invite.roomCode,
                                    resolution = inviteResolution,
                                    unsupportedEndpoint = invite.unsupportedEndpoint,
                                    onJoin = {
                                        // Join, and let the room say what it is playing.
                                        //
                                        // This used to resolve `invite.mediaKey` and navigate to that.
                                        // A link is written when the room is created, which for a show
                                        // is before the host has started an episode — so its key names
                                        // the *show*, and resolving it landed the guest on the series,
                                        // which auto-plays whatever episode *they* were up to. Two
                                        // people, two different episodes, every time.
                                        //
                                        // The room's own timeline names the episode, and the shell
                                        // already follows it (see the effect above), so joining is the
                                        // whole of the work. The invite's key keeps its other job:
                                        // naming the title in the sheet before any of this happens.
                                        watchTogether.joinRoomFromInvite(
                                            endpoint = WatchTogetherPreferences.DEFAULT_ENDPOINT,
                                            roomCode = invite.roomCode,
                                            mediaKey = invite.mediaKey.orEmpty(),
                                        )
                                        root.dismissInvite()
                                    },
                                    onSearchByName = {
                                        root.openSearchForInvite(
                                            (inviteResolution as? InviteResolution.Missing)?.title.orEmpty(),
                                        )
                                    },
                                    onDismiss = root::dismissInvite,
                                )
                            } else if (!awaitingInviteLogin && accountState !is AccountState.Restoring) {
                                ConfirmDialog(
                                    title = "登录后使用一起看",
                                    message = "登录后将返回邀请，由你确认加入。离开“我的”或等待超过 10 分钟会取消本次邀请。",
                                    confirmLabel = "去登录",
                                    onConfirm = {
                                        awaitingInviteLogin = true
                                        root.selectTab(Tab.Profile)
                                        root.profile.openAccount()
                                    },
                                    onDismiss = root::dismissInvite,
                                )
                            }
                        }
                    }
                }
            }
            overlay()
        }
    }
}

/**
 * The theme a window of the app draws in, built from the person's 外观 and 辅助 settings.
 *
 * [App] draws in it, and so does whatever is composed beside the app in its window — the update
 * prompt at launch, which outside it came up as a light panel in dark mode and took no notice of
 * 减少动画 or 大号文字. One per window: inside one, another is only its content, since a second
 * would scale 大号文字 twice and keep an overlay count that the window's dialog backdrop never hears.
 */
@Composable
internal fun AppTheme(
    preferences: ThemePreferences,
    content: @Composable () -> Unit,
) {
    if (LocalInAppTheme.current) {
        content()
        return
    }
    val mode by preferences.mode.collectAsState()
    val posterNames by preferences.posterNames.collectAsState()
    val mediaSpecBadges by preferences.mediaSpecBadges.collectAsState()
    val posterRatingBadge by preferences.posterRatingBadge.collectAsState()
    val posterWatchedBadge by preferences.posterWatchedBadge.collectAsState()
    val builtInBadgeStyle by preferences.builtInBadgeStyle.collectAsState()
    val posterBadgeConfig =
        remember(posterRatingBadge, posterWatchedBadge) {
            PosterBadgeConfig(showRating = posterRatingBadge, showWatched = posterWatchedBadge)
        }
    val badgePackRepository =
        remember { runCatching { GlobalContext.get().getOrNull<BadgePackRepository>() }.getOrNull() }
    val activeBadgePack by remember(badgePackRepository) {
        badgePackRepository?.activePack ?: MutableStateFlow(null)
    }.collectAsState()
    // 「移除动画」 on the device is the same request as our own 减弱动态效果, so the two are one
    // effective value from here down; the user's own switch still travels separately, for the
    // few places where motion is a gesture rather than a duration — see
    // [AccessibilityOptions.reduceMotionByUser]. Built in one place for every window.
    val accessibility = rememberAppAccessibilityOptions(preferences)
    val particleLight by preferences.particleLight.collectAsState()
    val loadingAnimation by preferences.loadingAnimation.collectAsState()
    val motionTheme by preferences.motionTheme.collectAsState()
    val dark = mode.resolveDark(isSystemInDarkTheme())

    YfuseTheme(
        dark = dark,
        accessibility = accessibility,
        glassStyle = effectiveGlassStyle(GlassStyle.Liquid, accessibility.reduceTransparency),
        loadingAnimation = loadingAnimation,
        particleLight = particleLight,
        motionTheme = motionTheme,
    ) {
        CompositionLocalProvider(
            LocalInAppTheme provides true,
            LocalPosterCaptionsVisible provides posterNames,
            LocalPosterBadgeConfig provides posterBadgeConfig,
            LocalMediaSpecBadgesVisible provides mediaSpecBadges,
            LocalBadgePack provides activeBadgePack,
            LocalBuiltInBadgeStyle provides builtInBadgeStyle,
            content = content,
        )
    }
}

/** Whether an [AppTheme] already holds this part of the window. */
private val LocalInAppTheme = staticCompositionLocalOf { false }

/**
 * The tab the session started on, then the one showing when that is another: back from any other
 * tab returns to the start, and on the start itself back is the system's and leaves the app.
 */
internal fun topLevelBackStack(
    active: Tab,
    start: Tab,
    discoveryOrigin: Tab = Tab.Browse,
): List<Tab> =
    when {
        active == Tab.Home -> listOf(discoveryOrigin.takeUnless { it == Tab.Home } ?: Tab.Browse, Tab.Home)
        active == start -> listOf(start)
        else -> listOf(start, active)
    }

/**
 * 服务器's notices — a save, an edit the registry refused — shown by the shell rather than by
 * that tab, so they stay up whichever tab the app is on by the time they arrive. Its own scope,
 * so a notice recomposes the toast and not the navigation host beside it.
 */
@Composable
private fun BoxScope.ServerNoticeToast(servers: ServersTabComponent) {
    val notice by servers.notice.collectAsState()
    ActionToast(message = notice, onDismiss = servers::dismissNotice)
}

/**
 * Where toasts rest while the dock is up — see [floatingNavigationToastInset]; everywhere else a
 * toast only needs to clear the system bar. The capsule's height is read here, so its coming, going
 * or growing recomposes the toasts and not the navigation host they are provided to.
 */
@Composable
private fun ToastFloor(
    dockShown: Boolean,
    capsuleHeight: State<Dp>,
    content: @Composable () -> Unit,
) {
    val floor = if (dockShown) floatingNavigationToastInset(capsule = capsuleHeight.value) else null
    CompositionLocalProvider(LocalToastBottomInset provides floor, content = content)
}

/** How far the page has to scroll in one direction before the bar answers it. */
private val NavCollapseThreshold = 42.dp

/** Prevents leftover fling deltas from undoing an explicit tap on the collapsed dock. */
internal class NavigationCollapseGuard {
    private var suppressAnimatedCollapse = false

    fun onManualExpand() {
        suppressAnimatedCollapse = true
    }

    fun acceptsScroll(userInput: Boolean): Boolean {
        if (userInput) {
            suppressAnimatedCollapse = false
            return true
        }
        return !suppressAnimatedCollapse
    }

    fun onFlingFinished() {
        suppressAnimatedCollapse = false
    }

    fun reset() {
        suppressAnimatedCollapse = false
    }
}

/**
 * Collapses the bar while the user is reading down a page and brings it back on the way up.
 *
 * Only the scroll the page actually made counts. The finger's own travel used to, so a swipe up a
 * page too short to scroll — 服务器 with a server or two, an empty 库, 搜索 before anything is typed
 * — collapsed the bar over a page that had not moved, and only a tap or a pull brought it back.
 *
 * Accumulated rather than per-event: a single fling delivers dozens of small deltas, and
 * reacting to each one would flip the bar back and forth inside one gesture. The accumulator
 * resets on every direction change, so the threshold is "42dp of travel *this way*", not
 * 42dp of net movement since the page loaded.
 *
 * Reaching the top always restores the bar regardless of travel: at rest at the top of a page
 * there is no reading in progress to protect, and it is the one position where a user who has
 * lost the bar will reliably look for it.
 */
@Composable
private fun rememberNavCollapseConnection(
    collapsed: MutableState<Boolean>,
    guard: NavigationCollapseGuard,
): NestedScrollConnection {
    val threshold = with(LocalDensity.current) { NavCollapseThreshold.toPx() }
    return remember(threshold, collapsed, guard) { NavigationCollapseConnection(threshold, collapsed, guard) }
}

/** See [rememberNavCollapseConnection]; [threshold] is in pixels. */
internal class NavigationCollapseConnection(
    private val threshold: Float,
    private val collapsed: MutableState<Boolean>,
    private val guard: NavigationCollapseGuard,
) : NestedScrollConnection {
    private var travel = 0f

    override fun onPostScroll(
        consumed: Offset,
        available: Offset,
        source: NestedScrollSource,
    ): Offset {
        val accepted = guard.acceptsScroll(source == NestedScrollSource.UserInput)
        // Unconsumed downward scroll means the list is already at its top.
        if (available.y > 0f && collapsed.value) {
            travel = 0f
            collapsed.value = false
            return Offset.Zero
        }
        if (!accepted) {
            travel = 0f
            return Offset.Zero
        }
        val delta = consumed.y
        if (delta == 0f) return Offset.Zero
        if (delta > 0f != travel > 0f) travel = 0f
        travel += delta
        val isCollapsed = collapsed.value
        when {
            // The page moved on towards its end: the user is reading forward.
            travel <= -threshold && !isCollapsed -> {
                travel = 0f
                collapsed.value = true
            }
            travel >= threshold && isCollapsed -> {
                travel = 0f
                collapsed.value = false
            }
        }
        return Offset.Zero
    }

    override suspend fun onPostFling(
        consumed: Velocity,
        available: Velocity,
    ): Velocity {
        travel = 0f
        guard.onFlingFinished()
        return Velocity.Zero
    }
}

internal fun rootTabMotion(
    previous: Tab,
    current: Tab,
): OfficialNavMotion =
    when {
        previous != Tab.Search && current == Tab.Search -> OfficialNavMotion.SearchEnter
        previous == Tab.Search && current != Tab.Search -> OfficialNavMotion.SearchExit
        else -> OfficialNavMotion.RootTab
    }

/**
 * How going back looks from [active], which [arrival] brought up.
 *
 * A back gesture previews its pop before anything has changed, so while a tab other than the start
 * is up, going back is that tab giving way to the start, whatever brought it up — 媒体库 reached
 * from 搜索 used to go back with 搜索 closing. Once back has landed on the start, the pop being
 * drawn is the move that just made it.
 */
internal fun rootPopMotion(
    active: Tab,
    start: Tab,
    arrival: OfficialNavMotion,
): OfficialNavMotion = if (active != start) rootTabMotion(active, start) else arrival
