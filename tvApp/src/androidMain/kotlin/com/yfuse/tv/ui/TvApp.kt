package com.yfuse.tv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.arkivanov.decompose.extensions.compose.subscribeAsState
import com.arkivanov.decompose.router.stack.ChildStack
import com.yfuse.app.BindBackgroundServices
import com.yfuse.app.RootComponent
import com.yfuse.app.effectiveGlassStyle
import com.yfuse.app.rememberAppAccessibilityOptions
import com.yfuse.app.routeGlass
import com.yfuse.core.data.ThemePreferences
import com.yfuse.core.designsystem.AppIcons
import com.yfuse.core.designsystem.GlassMaterialPreset
import com.yfuse.core.designsystem.GlassStyle
import com.yfuse.core.designsystem.LocalAccessibilityOptions
import com.yfuse.core.designsystem.LocalDialogBackdrop
import com.yfuse.core.designsystem.LocalGlassMaterialPreset
import com.yfuse.core.designsystem.LocalPosterCaptionsVisible
import com.yfuse.core.designsystem.Motion
import com.yfuse.core.designsystem.MotionAction
import com.yfuse.core.designsystem.MotionPulse
import com.yfuse.core.designsystem.ParticleLight
import com.yfuse.core.designsystem.YfuseTheme
import com.yfuse.core.designsystem.calmMotion
import com.yfuse.core.network.LocalNetworkAccessNotice
import com.yfuse.feature.home.HomeTabComponent
import com.yfuse.feature.library.LibraryComponent
import com.yfuse.feature.library.UnifiedLibraryScreen
import com.yfuse.feature.personal.PersonalDiscoveryGuard
import com.yfuse.feature.player.PlaybackReportingWarning
import com.yfuse.feature.player.PlayerScreen
import com.yfuse.feature.profile.ProfileTabComponent
import com.yfuse.feature.search.SearchComponent
import com.yfuse.tv.focus.requestFocusWhenAttached
import com.yfuse.tv.remote.TvPhoneRemote
import kotlinx.coroutines.launch

private data class TvDestination(
    val tab: RootComponent.Tab,
    val label: String,
    val icon: ImageVector,
)

private val tvDestinations =
    listOf(
        TvDestination(RootComponent.Tab.Home, "首页", AppIcons.TabHome),
        TvDestination(RootComponent.Tab.Browse, "媒体库", AppIcons.TabLibrary),
        TvDestination(RootComponent.Tab.Search, "搜索", AppIcons.SearchTab),
        TvDestination(RootComponent.Tab.Servers, "服务器", AppIcons.TabServers),
        TvDestination(RootComponent.Tab.Profile, "我的与设置", AppIcons.TabProfile),
    )

/** Public Android-TV entry point used by TvMainActivity. */
@Composable
fun TvApp(component: RootComponent) {
    TvTheme(component.themePreferences, hasPageBackdrop = true) {
        TvRoot(component) {
            com.yfuse.app.BindProductServices(component)
            val savedServers by component.dependencies.serverRegistry.data
                .collectAsState()
            val permissionScope = rememberCoroutineScope()
            LocalNetworkAccessNotice(hasServers = savedServers.servers.isNotEmpty()) {
                permissionScope.launch { component.dependencies.serverHealthMonitor.refreshAll() }
            }
            PlaybackReportingWarning(component.dependencies.playbackReportingCoordinator)
        }
    }
}

/**
 * The television's one theme, for the shell and for whatever this app lays over another page —
 * 手机遥控's question over the player (see TvPhoneRemoteOverlay).
 */
@Composable
internal fun TvTheme(
    preferences: ThemePreferences,
    hasPageBackdrop: Boolean = false,
    preset: GlassMaterialPreset = GlassMaterialPreset.Frosted,
    content: @Composable () -> Unit,
) {
    // The phone's builder: the person's switches plus the system's 「移除动画」, which the
    // television never heard — its reel kept turning and its focus kept scaling with animations
    // off for the whole device.
    val accessibility = rememberAppAccessibilityOptions(preferences)
    val loadingAnimation by preferences.loadingAnimation.collectAsState()
    // 动效主题 is the phone's setting as much as the television's: 静息 asked for calm motion and
    // the TV kept running 经典 whatever was chosen.
    val motionTheme by preferences.motionTheme.collectAsState()
    val posterNames by preferences.posterNames.collectAsState()

    // Always dark. The shell paints [TvBackground] whatever the phone's 界面模式 says, and that
    // shared preference used to hand the four shared dialogs and the unified library light
    // tokens — a grey or white panel over a dark room. A television has one theme.
    YfuseTheme(
        dark = true,
        accessibility = accessibility,
        // No 玻璃质感 or 玻璃材质 on a television (see TvAppearanceSettingsPage): the few shared
        // panels keep the design's own glass, so a choice made before those rows went cannot linger
        // unseen and out of reach. 减少透明度 still makes them solid.
        glassStyle = effectiveGlassStyle(GlassStyle.Liquid, accessibility.reduceTransparency),
        // A set-top GPU pays for no decoration it does not have to: the phone's default 轻柔
        // particles lit on every focus of a shared control, and there is no setting for them here.
        particleLight = ParticleLight.Off,
        loadingAnimation = loadingAnimation,
        motionTheme = motionTheme,
    ) {
        // The activity owns a Compose page. The separate remote overlay over playback
        // has no such backdrop and uses the shared opaque material.
        com.yfuse.core.designsystem.SkeletonPulseProvider {
            CompositionLocalProvider(
                LocalGlassMaterialPreset provides preset,
                LocalDialogBackdrop provides if (hasPageBackdrop) LocalDialogBackdrop.current else null,
                LocalPosterCaptionsVisible provides posterNames,
                content = content,
            )
        }
    }
}

/** Kept as a separate API so previews and TV shell tests can host the root without rebuilding theme. */
@Composable
fun TvRoot(
    component: RootComponent,
    overlays: @Composable () -> Unit = {},
) {
    BindBackgroundServices(component)
    val selectedTab by component.activeTab.subscribeAsState()
    // The phone-only Watching root has no TV rail item. Restored/shared navigation requests
    // enter the existing TV library, keeping focus requesters attached to a visible rail item.
    val activeTab =
        if (selectedTab in
            listOf(RootComponent.Tab.Watching, RootComponent.Tab.CustomHome)
        ) {
            RootComponent.Tab.Browse
        } else {
            selectedTab
        }
    LaunchedEffect(selectedTab) {
        if (selectedTab != activeTab) component.selectTab(activeTab)
    }
    val homeStack by component.home.stack.subscribeAsState()
    val libraryStack by component.browse.stack.subscribeAsState()
    val searchStack by component.search.stack.subscribeAsState()
    val profileStack by component.profile.stack.subscribeAsState()
    val focusMemory = remember { TvUiFocusMemory() }
    val navRequesters = remember { RootComponent.Tab.entries.associateWith { FocusRequester() } }
    val contentRequesters = remember { RootComponent.Tab.entries.associateWith { FocusRequester() } }

    // A pushed page keeps its saveable state — its list's scroll position above all — for as long
    // as it is in its tab's stack, so detail A → related B → back finds A where the viewer left it.
    // The bare `when` this replaces rebuilt A from the top, carrying B's scroll position into it.
    val pageStates = rememberSaveableStateHolder()
    val stackedPageKeys =
        buildSet {
            homeStack.items.forEach { add(tvPageKey(RootComponent.Tab.Home, it.key)) }
            libraryStack.items.forEach { add(tvPageKey(RootComponent.Tab.Browse, it.key)) }
            searchStack.items.forEach { add(tvPageKey(RootComponent.Tab.Search, it.key)) }
        }
    val stackedDetails =
        buildSet {
            homeStack.items.forEach {
                (it.instance as? HomeTabComponent.Child.Detail)?.let { add(tvDetailRoute(it.component.itemId)) }
            }
            libraryStack.items.forEach {
                (it.instance as? LibraryComponent.Child.Detail)?.let { add(tvDetailRoute(it.component.itemId)) }
            }
            searchStack.items.forEach {
                (it.instance as? SearchComponent.Child.Detail)?.let { add(tvDetailRoute(it.component.itemId)) }
            }
        }
    val knownDetails = remember { mutableSetOf<String>() }
    LaunchedEffect(stackedDetails) {
        (knownDetails - stackedDetails).forEach(focusMemory::forgetDetail)
        knownDetails.clear()
        knownDetails.addAll(stackedDetails)
    }
    val knownPageKeys = remember { mutableSetOf<String>() }
    LaunchedEffect(stackedPageKeys) {
        // Popped pages forget, so opening the same title again starts at its top.
        (knownPageKeys - stackedPageKeys).forEach(pageStates::removeState)
        knownPageKeys.clear()
        knownPageKeys.addAll(stackedPageKeys)
    }

    val atRoot =
        when (activeTab) {
            RootComponent.Tab.Home -> homeStack.active.instance is HomeTabComponent.Child.Home
            RootComponent.Tab.Browse, RootComponent.Tab.Watching, RootComponent.Tab.CustomHome ->
                libraryStack.active.instance is LibraryComponent.Child.Home
            RootComponent.Tab.Servers -> true
            RootComponent.Tab.Search -> searchStack.active.instance is SearchComponent.Child.Home
            RootComponent.Tab.Profile -> profileStack.active.instance is ProfileTabComponent.Child.Home
        }

    // Whether focus is on the rail — kept by the rail itself, and false while it is not there.
    var railFocused by remember { mutableStateOf(false) }

    // Back walks the hierarchy: out of a sub-screen; from a tab's page to its entry on the rail;
    // from the rail to Home; and only from the rail on Home out of the app — the television
    // quality checklist's expectation, and Google TV's. It used to leave from anywhere on Home's
    // page, so a viewer halfway down a shelf who pressed Back to get their bearings lost the app.
    // With nothing left to walk the handler stands down, and the system's own back — with its
    // predictive back-to-home preview — takes the app away.
    BackHandler(enabled = !atRoot || !railFocused || activeTab != RootComponent.Tab.Home) {
        when {
            !atRoot ->
                when (activeTab) {
                    RootComponent.Tab.Home -> component.home.navigateBack()
                    RootComponent.Tab.Browse, RootComponent.Tab.Watching, RootComponent.Tab.CustomHome ->
                        component.browse
                            .navigateBack()
                    RootComponent.Tab.Search -> component.search.navigateBack()
                    RootComponent.Tab.Profile -> component.profile.navigateBack()
                    RootComponent.Tab.Servers -> Unit
                }
            !railFocused -> runCatching { navRequesters.getValue(activeTab).requestFocus() }
            else -> {
                component.selectTab(RootComponent.Tab.Home)
                // Onto 首页 as well, so the Back that leaves starts where it says it will.
                runCatching { navRequesters.getValue(RootComponent.Tab.Home).requestFocus() }
            }
        }
    }

    LaunchedEffect(Unit) {
        val firstConnection =
            activeTab == RootComponent.Tab.Servers &&
                component.servers.store.state.servers
                    .isEmpty()
        if (firstConnection) {
            contentRequesters.getValue(activeTab).requestFocusWhenAttached()
        } else {
            navRequesters.getValue(activeTab).requestFocusWhenAttached()
        }
        component.dependencies.playbackReportingCoordinator.flushPending()
    }

    val page =
        if (atRoot) {
            TvPage.Root
        } else {
            when (activeTab) {
                RootComponent.Tab.Home -> TvPage.pushed(activeTab, homeStack)
                RootComponent.Tab.Browse, RootComponent.Tab.Watching, RootComponent.Tab.CustomHome ->
                    TvPage.pushed(
                        activeTab,
                        libraryStack,
                    )
                RootComponent.Tab.Search -> TvPage.pushed(activeTab, searchStack)
                RootComponent.Tab.Profile -> TvPage.pushed(activeTab, profileStack)
                RootComponent.Tab.Servers -> TvPage.Root
            }
        }
    val currentPage by rememberUpdatedState(page)
    val reduceMotion = LocalAccessibilityOptions.current.reduceMotion
    val travel = if (calmMotion()) 0 else with(LocalDensity.current) { TvPageMotion.travel.roundToPx() }
    // 焦点视差 asks which way focus came. Every D-pad press passes through the root on its way to
    // focus, before focus moves, so the root writes it down for the card it lands on.
    val focusTravel = remember { TvFocusTravel() }
    MotionPulse(MotionAction.Focus, focusTravel.inputEpoch.longValue)

    // 焦点固定位: focus holds its place on the screen and rows and pages slide under it — see
    // TvFocusPivot. Provided here, so every page, list and dialog of the shell agrees on it.
    ProvideTvFocusPivot(reduceMotion) {
        TvCinemaSpotlightHost(
            Modifier
                .fillMaxSize()
                .background(
                    remember {
                        Brush.linearGradient(listOf(TvSurface, TvBackground, TvBackground))
                    },
                ).recordTvFocusTravel(focusTravel),
        ) {
            // Each page renders from the target it was handed, never from the live stacks: the page
            // that is leaving has to keep drawing itself, not the one that replaced it.
            CompositionLocalProvider(LocalTvFocusTravel provides focusTravel) {
                AnimatedContent(
                    targetState = page,
                    transitionSpec = {
                        // Deeper arrives from the right, and back arrives from the left.
                        val direction = if (targetState.depth >= initialState.depth) 1 else -1
                        TvPageMotion.transform(reduceMotion, travel * direction) using
                            Motion.sizeTransform(reduceMotion)
                    },
                    label = "tv-route",
                ) { shown ->
                    // The page on its way out keeps focus until the new one takes it; a second press of
                    // 确定 in that moment must not open the same title again from the page that is leaving.
                    Box(Modifier.fillMaxSize().onPreviewKeyEvent { currentPage != shown }) {
                        TvRoutePage(
                            shown = shown,
                            component = component,
                            activeTab = activeTab,
                            focusMemory = focusMemory,
                            navRequesters = navRequesters,
                            contentRequesters = contentRequesters,
                            pageStates = pageStates,
                            onRailFocus = { railFocused = it },
                        )
                    }
                }
            }
            val preset = (page as? TvPage.Pushed)?.preset ?: activeTab.rootGlass()
            CompositionLocalProvider(LocalGlassMaterialPreset provides preset) {
                overlays()
                TvPhoneRemote.current?.let { remote ->
                    // 手机遥控中 · 断开 while a phone is in, and the question about one that has just
                    // connected, over whichever page shows.
                    TvPhoneRemoteIndicator(
                        remote = remote,
                        focusMemory = focusMemory,
                        modifier =
                            Modifier
                                .align(Alignment.TopEnd)
                                .padding(top = TvSafeVertical, end = TvSafeHorizontal),
                    )
                    TvPhoneRemotePromptHost(remote, focusMemory)
                }
            }
        }
    }
}

@Composable
private fun TvRoutePage(
    shown: TvPage,
    component: RootComponent,
    activeTab: RootComponent.Tab,
    focusMemory: TvUiFocusMemory,
    navRequesters: Map<RootComponent.Tab, FocusRequester>,
    contentRequesters: Map<RootComponent.Tab, FocusRequester>,
    pageStates: SaveableStateHolder,
    onRailFocus: (Boolean) -> Unit,
) {
    when (shown) {
        TvPage.Root ->
            Row(Modifier.fillMaxSize()) {
                TvNavigationRail(
                    selected = activeTab,
                    navRequesters = navRequesters,
                    contentRequesters = contentRequesters,
                    focusMemory = focusMemory,
                    onSelected = component::selectTab,
                    onRailFocus = onRailFocus,
                )
                Box(
                    Modifier
                        .fillMaxSize()
                        .padding(end = TvSafeHorizontal),
                ) {
                    TvRootTabContent(
                        component = component,
                        activeTab = activeTab,
                        focusMemory = focusMemory,
                        navRequesters = navRequesters,
                        contentRequesters = contentRequesters,
                    )
                }
            }
        is TvPage.Pushed ->
            pageStates.SaveableStateProvider(shown.stateKey) {
                CompositionLocalProvider(LocalGlassMaterialPreset provides shown.preset) {
                    TvPushedPage(component = component, child = shown.child, focusMemory = focusMemory)
                }
            }
    }
}

/** What fills the window: the tabs with their rail, or one page pushed onto a tab's stack. */
private sealed interface TvPage {
    /** How deep the page sits in its tab's stack; the tabs themselves are 0. */
    val depth: Int

    data object Root : TvPage {
        override val depth: Int = 0
    }

    /** [stateKey] names the page in the saved-state holder: unique within the stacks, and a String. */
    data class Pushed(
        val stateKey: String,
        val child: Any,
        override val depth: Int,
        val preset: GlassMaterialPreset,
    ) : TvPage

    companion object {
        fun pushed(
            tab: RootComponent.Tab,
            stack: ChildStack<*, Any>,
        ): TvPage {
            val preset =
                when (val config = stack.active.configuration) {
                    is HomeTabComponent.Config -> config.routeGlass()
                    is LibraryComponent.Config -> config.routeGlass()
                    is SearchComponent.Config -> config.routeGlass()
                    else -> GlassMaterialPreset.Frosted
                }
            return Pushed(tvPageKey(tab, stack.active.key), stack.active.instance, stack.backStack.size, preset)
        }
    }
}

private fun RootComponent.Tab.rootGlass(): GlassMaterialPreset =
    when (this) {
        RootComponent.Tab.Browse, RootComponent.Tab.Watching, RootComponent.Tab.CustomHome ->
            LibraryComponent.Config.Home.routeGlass()
        else -> GlassMaterialPreset.Frosted
    }

/** A pushed page's key in the saved-state holder. */
private fun tvPageKey(
    tab: RootComponent.Tab,
    childKey: String,
): String = "${tab.name}:$childKey"

@Composable
private fun TvNavigationRail(
    selected: RootComponent.Tab,
    navRequesters: Map<RootComponent.Tab, FocusRequester>,
    contentRequesters: Map<RootComponent.Tab, FocusRequester>,
    focusMemory: TvUiFocusMemory,
    onSelected: (RootComponent.Tab) -> Unit,
    /** Whether focus is on the rail, for Back — see TvRoot; false again once the rail is gone. */
    onRailFocus: (Boolean) -> Unit,
) {
    val latestOnRailFocus by rememberUpdatedState(onRailFocus)
    DisposableEffect(Unit) {
        onDispose { latestOnRailFocus(false) }
    }
    Column(
        Modifier
            .width(TvRailWidth)
            .fillMaxHeight()
            .onFocusChanged { latestOnRailFocus(it.hasFocus) }
            .padding(start = TvSafeHorizontal, top = TvSafeVertical, bottom = TvSafeVertical),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = "Yfuse",
            color = TvOnSurface,
            fontSize = TvType.section,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(start = 14.dp, bottom = 34.dp),
        )
        tvDestinations.forEach { destination ->
            val isSelected = destination.tab == selected
            TvFocusableSurface(
                stableId = "navigation:${destination.tab.name}",
                focusScope = "navigation",
                focusMemory = focusMemory,
                onClick = { onSelected(destination.tab) },
                selected = isSelected,
                selectable = true,
                focusRequester = navRequesters.getValue(destination.tab),
                scaleWhenFocused = TvFocusMotion.NAVIGATION_SCALE,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .onPreviewKeyEvent { event ->
                            if (
                                event.type == KeyEventType.KeyDown &&
                                event.key == Key.DirectionRight
                            ) {
                                if (!isSelected) {
                                    // Right into a tab that is not open opens it; the page's
                                    // entry restore brings focus in once it is there. The key
                                    // used to be consumed with nothing to move to.
                                    onSelected(destination.tab)
                                } else if (!focusMemory.requestLastForRoute(destination.tab.tvFocusRoute())) {
                                    runCatching { contentRequesters.getValue(destination.tab).requestFocus() }
                                }
                                true
                            } else {
                                false
                            }
                        },
            ) {
                // The white plate and black ink come in on the surface's focus clock; the open tab
                // is marked by the surface's own selected plate and edge, as everywhere else.
                val focus = LocalTvFocusAmount.current
                Row(
                    Modifier
                        .fillMaxWidth()
                        .drawBehind { drawRect(Color.White.copy(alpha = 0.96f * focus.value.coerceIn(0f, 1f))) }
                        .padding(horizontal = 14.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TvFocusIcon(
                        icon = destination.icon,
                        rest = if (isSelected) TvAccent else TvOnSurfaceMuted,
                        focused = Color.Black,
                        modifier = Modifier.size(24.dp),
                    )
                    Spacer(Modifier.width(13.dp))
                    TvFocusText(
                        text = destination.label,
                        rest = if (isSelected) TvOnSurface else TvOnSurfaceMuted,
                        focused = Color.Black,
                        fontSize = TvType.caption,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        shrinkToFit = true,
                    )
                }
            }
            Spacer(Modifier.size(8.dp))
        }
    }
}

private fun RootComponent.Tab.tvFocusRoute(): String =
    when (this) {
        RootComponent.Tab.Home -> "home"
        RootComponent.Tab.Browse, RootComponent.Tab.Watching, RootComponent.Tab.CustomHome -> "library"
        RootComponent.Tab.Servers -> "servers"
        RootComponent.Tab.Search -> "search"
        RootComponent.Tab.Profile -> "settings"
    }

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun TvRootTabContent(
    component: RootComponent,
    activeTab: RootComponent.Tab,
    focusMemory: TvUiFocusMemory,
    navRequesters: Map<RootComponent.Tab, FocusRequester>,
    contentRequesters: Map<RootComponent.Tab, FocusRequester>,
) {
    val reduceMotion = LocalAccessibilityOptions.current.reduceMotion
    val currentTab by rememberUpdatedState(activeTab)
    // Tabs are one level: a crossfade, no travel. Each tab draws from the tab it was handed, so
    // the one leaving keeps its own requesters while it fades.
    AnimatedContent(
        targetState = activeTab,
        transitionSpec = {
            TvPageMotion.transform(reduceMotion, travelPx = 0) using Motion.sizeTransform(reduceMotion)
        },
        label = "tv-tab",
    ) { tab ->
        val navigationRequester = navRequesters.getValue(tab)
        // Left out of the page lands on its own tab in the rail, from wherever it leaves. Pages used
        // to guess which cards sat in their first column — search assumed six columns on a grid
        // that fits four — and every card they missed fell to whichever rail item was nearest.
        Box(
            Modifier
                .fillMaxSize()
                // As for pages: the tab fading out keeps focus until the new one takes it, and a
                // quick 确定 in that moment must not open a card on the tab that is leaving.
                .onPreviewKeyEvent { currentTab != tab }
                .focusProperties {
                    exit = { direction ->
                        if (direction == FocusDirection.Left) navigationRequester else FocusRequester.Default
                    }
                }.focusGroup(),
        ) {
            CompositionLocalProvider(LocalGlassMaterialPreset provides tab.rootGlass()) {
                TvRootTabPage(
                    component = component,
                    activeTab = tab,
                    focusMemory = focusMemory,
                    navigationRequester = navigationRequester,
                    contentRequester = contentRequesters.getValue(tab),
                )
            }
        }
    }
}

/**
 * One tab's root page. It is looked up anywhere in the stack rather than as the active child: the
 * tabs keep drawing while they fade out under a page just pushed on top of them.
 */
@Composable
private fun TvRootTabPage(
    component: RootComponent,
    activeTab: RootComponent.Tab,
    focusMemory: TvUiFocusMemory,
    navigationRequester: FocusRequester,
    contentRequester: FocusRequester,
) {
    when (activeTab) {
        RootComponent.Tab.Home -> {
            val stack by component.home.stack.subscribeAsState()
            val child = stack.items.firstNotNullOfOrNull { it.instance as? HomeTabComponent.Child.Home }
            child?.let {
                Box(
                    Modifier
                        .fillMaxSize()
                        .focusRequester(contentRequester)
                        .focusProperties {
                            left = navigationRequester
                        }.focusGroup(),
                ) {
                    PersonalDiscoveryGuard(onOpenLibrary = { component.selectTab(RootComponent.Tab.Browse) }) {
                        TvHomeScreen(
                            component = it.component,
                            focusMemory = focusMemory,
                            navigationRequester = navigationRequester,
                            contentRequester = contentRequester,
                        )
                    }
                }
            }
        }
        RootComponent.Tab.Browse, RootComponent.Tab.Watching, RootComponent.Tab.CustomHome -> {
            val stack by component.browse.stack.subscribeAsState()
            val child = stack.items.firstNotNullOfOrNull { it.instance as? LibraryComponent.Child.Home }
            child?.let {
                TvLibraryHomeScreen(
                    component = it.component,
                    focusMemory = focusMemory,
                    navigationRequester = navigationRequester,
                    contentRequester = contentRequester,
                )
            }
        }
        RootComponent.Tab.Servers ->
            TvServersScreen(
                component = component.servers,
                focusMemory = focusMemory,
                navigationRequester = navigationRequester,
                contentRequester = contentRequester,
            )
        RootComponent.Tab.Search -> {
            val stack by component.search.stack.subscribeAsState()
            val child = stack.items.firstNotNullOfOrNull { it.instance as? SearchComponent.Child.Home }
            child?.let {
                TvSearchHomeScreen(
                    component = it.component,
                    focusMemory = focusMemory,
                    navigationRequester = navigationRequester,
                    contentRequester = contentRequester,
                )
            }
        }
        RootComponent.Tab.Profile -> {
            val stack by component.profile.stack.subscribeAsState()
            val child = stack.items.firstNotNullOfOrNull { it.instance as? ProfileTabComponent.Child.Home }
            child?.let {
                TvSettingsScreen(
                    component = it.component,
                    focusMemory = focusMemory,
                    navigationRequester = navigationRequester,
                    contentRequester = contentRequester,
                )
            }
        }
    }
}

/** A page pushed onto a tab's stack, drawn from the child it was handed — see [TvPage]. */
@Composable
private fun TvPushedPage(
    component: RootComponent,
    child: Any,
    focusMemory: TvUiFocusMemory,
) {
    when (child) {
        is HomeTabComponent.Child.Detail -> TvDetailScreen(child.component, focusMemory)
        is HomeTabComponent.Child.Player -> PlayerScreen(child.component)
        is HomeTabComponent.Child.Info -> TvTmdbInfoScreen(child.component, focusMemory)
        is HomeTabComponent.Child.Calendar -> TvCalendarScreen(child.component, focusMemory)
        is LibraryComponent.Child.Grid -> TvLibraryGridScreen(child.component, focusMemory)
        LibraryComponent.Child.Unified -> TvUnifiedLibraryScreen(component.browse, focusMemory)
        is LibraryComponent.Child.Detail -> TvDetailScreen(child.component, focusMemory)
        is LibraryComponent.Child.Player -> PlayerScreen(child.component)
        is SearchComponent.Child.Detail -> TvDetailScreen(child.component, focusMemory)
        is SearchComponent.Child.Player -> PlayerScreen(child.component)
        // 演员页 and the TMDB page of one of its 其他作品; see RootComponent.openPersonPage.
        is SearchComponent.Child.Person -> TvPersonScreen(child.component, focusMemory)
        is SearchComponent.Child.Info -> TvTmdbInfoScreen(child.component, focusMemory)
    }
}

@Composable
private fun TvUnifiedLibraryScreen(
    component: LibraryComponent,
    focusMemory: TvUiFocusMemory,
) {
    val firstRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { firstRequester.requestFocusWhenAttached() }
    Column(Modifier.fillMaxSize().padding(horizontal = TvSafeHorizontal, vertical = TvSafeVertical)) {
        TvSettingRow(
            title = "返回媒体库",
            value = "全部服务器",
            stableId = "library:unified:back",
            focusMemory = focusMemory,
            onClick = component::navigateBack,
            icon = AppIcons.ChevronLeft,
            focusScope = "library:unified",
            focusRequester = firstRequester,
        )
        Box(Modifier.weight(1f).focusGroup()) {
            UnifiedLibraryScreen(
                repository = component.repo,
                registry = component.registry,
                onBack = component::navigateBack,
                onOpenItem = { serverId, itemId -> component.openDetail(serverId, itemId) },
            )
        }
    }
}
