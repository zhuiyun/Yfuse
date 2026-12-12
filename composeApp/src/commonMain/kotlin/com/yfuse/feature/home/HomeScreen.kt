package com.yfuse.feature.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.arkivanov.mvikotlin.extensions.coroutines.states
import com.yfuse.app.floatingNavigationContentInset
import com.yfuse.core.data.EmbyRepository
import com.yfuse.core.data.HomeShelfLayout
import com.yfuse.core.data.ServerRegistry
import com.yfuse.core.data.SmartPlaylist
import com.yfuse.core.data.SmartShelfQuery
import com.yfuse.core.designsystem.ActionToast
import com.yfuse.core.designsystem.AppIcons
import com.yfuse.core.designsystem.AppShapes
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.ArrivalMotion
import com.yfuse.core.designsystem.BackdropState
import com.yfuse.core.designsystem.Brand
import com.yfuse.core.designsystem.CaptionedPoster
import com.yfuse.core.designsystem.CarouselArtworkPageTheme
import com.yfuse.core.designsystem.CloudPlayerLogo
import com.yfuse.core.designsystem.ContextualTip
import com.yfuse.core.designsystem.Dimens
import com.yfuse.core.designsystem.ErrorState
import com.yfuse.core.designsystem.FallbackImage
import com.yfuse.core.designsystem.GlassLift
import com.yfuse.core.designsystem.GlassSurfaceRole
import com.yfuse.core.designsystem.HapticSignal
import com.yfuse.core.designsystem.HeroActionDock
import com.yfuse.core.designsystem.HeroInk
import com.yfuse.core.designsystem.HeroTextShadow
import com.yfuse.core.designsystem.ItemAction
import com.yfuse.core.designsystem.LiftMenu
import com.yfuse.core.designsystem.LivingPosterArtwork
import com.yfuse.core.designsystem.LivingPosterArtworkPlane
import com.yfuse.core.designsystem.LivingPosterHeroCarousel
import com.yfuse.core.designsystem.LocalAccentColors
import com.yfuse.core.designsystem.LocalAccessibilityOptions
import com.yfuse.core.designsystem.LocalHaptics
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.LocalRouteVisible
import com.yfuse.core.designsystem.MediaSharedElementKey
import com.yfuse.core.designsystem.MediaSizing
import com.yfuse.core.designsystem.Motion
import com.yfuse.core.designsystem.OrbProgress
import com.yfuse.core.designsystem.OrbProgressDefaults
import com.yfuse.core.designsystem.OverlayPage
import com.yfuse.core.designsystem.PlayerSurfaceColors
import com.yfuse.core.designsystem.Poster
import com.yfuse.core.designsystem.PosterCaption
import com.yfuse.core.designsystem.PrimaryGradient
import com.yfuse.core.designsystem.PublishLivingPosterPageColor
import com.yfuse.core.designsystem.RatingBadges
import com.yfuse.core.designsystem.RefreshIndicator
import com.yfuse.core.designsystem.RefreshThresholdHaptics
import com.yfuse.core.designsystem.ScrollToTopOnReselect
import com.yfuse.core.designsystem.SkeletonArrivalScope
import com.yfuse.core.designsystem.SkeletonRail
import com.yfuse.core.designsystem.StatusBarIconStyle
import com.yfuse.core.designsystem.Tips
import com.yfuse.core.designsystem.ToastAction
import com.yfuse.core.designsystem.ZoomBackAnchor
import com.yfuse.core.designsystem.arrivalSweep
import com.yfuse.core.designsystem.backdropSource
import com.yfuse.core.designsystem.carouselArtworkMotion
import com.yfuse.core.designsystem.carouselCaptionEntry
import com.yfuse.core.designsystem.glassControlSurface
import com.yfuse.core.designsystem.heroDurationLabel
import com.yfuse.core.designsystem.heroMediaTypeLabel
import com.yfuse.core.designsystem.homeArtworkParallax
import com.yfuse.core.designsystem.horizontalSafeDrawingPadding
import com.yfuse.core.designsystem.liftable
import com.yfuse.core.designsystem.liftedCardOpen
import com.yfuse.core.designsystem.liquidGlass
import com.yfuse.core.designsystem.liveStatus
import com.yfuse.core.designsystem.livingPosterArtwork
import com.yfuse.core.designsystem.livingPosterCaptionPadding
import com.yfuse.core.designsystem.livingPosterHeroHeight
import com.yfuse.core.designsystem.motionItem
import com.yfuse.core.designsystem.motionItems
import com.yfuse.core.designsystem.motionItemsIndexed
import com.yfuse.core.designsystem.playerArtworkOnClick
import com.yfuse.core.designsystem.playerArtworkSource
import com.yfuse.core.designsystem.pressable
import com.yfuse.core.designsystem.pressableTarget
import com.yfuse.core.designsystem.refreshAction
import com.yfuse.core.designsystem.rememberArtworkAccentTarget
import com.yfuse.core.designsystem.rememberBackdropState
import com.yfuse.core.designsystem.rememberCarouselCaptionProgress
import com.yfuse.core.designsystem.rememberRefreshReveal
import com.yfuse.core.designsystem.rememberRetainedArtworkPageColor
import com.yfuse.core.designsystem.rememberScrolledPastHero
import com.yfuse.core.designsystem.shadow
import com.yfuse.core.designsystem.skeletonSweep
import com.yfuse.core.designsystem.touchTarget
import com.yfuse.core.designsystem.zoomBackAnchor
import com.yfuse.core.model.CalendarEntry
import com.yfuse.core.model.LibraryStatus
import com.yfuse.core.model.MediaItem
import com.yfuse.core.model.MediaRating
import com.yfuse.core.model.RatingSource
import com.yfuse.core.model.TmdbItem
import com.yfuse.core.model.TmdbRow
import com.yfuse.core.model.showsReleaseDate
import com.yfuse.core.network.EmbyImages
import com.yfuse.core.network.HeroArtworkRequest
import com.yfuse.core.network.TmdbImages
import com.yfuse.core.util.currentHourOfDay
import com.yfuse.core.util.rememberPosterCardSharer
import com.yfuse.feature.library.libraryHomeCopy
import com.yfuse.feature.library.libraryHomeSharedKey
import com.yfuse.feature.search.SearchRequests
import kotlinx.coroutines.flow.MutableStateFlow
import org.koin.core.context.GlobalContext
import com.yfuse.core.designsystem.ThemeIcon as Icon
import com.yfuse.core.designsystem.ThemeText as Text

/**
 * The hero artwork changes every few seconds, while the status-bar ink stays white.
 *
 * [heroReelScrim] keeps the whole header readable without flattening the artwork, but its
 * deliberately light top wash is not a contrast guarantee for the smaller system glyphs.
 * This short, stronger cap is confined to the status/header area so even a white poster has
 * a stable dark surface behind the clock and indicators.
 */
private val HomeStatusBarScrim =
    Brush.verticalGradient(
        0f to PlayerSurfaceColors.Scrim.copy(alpha = 0.78f),
        0.46f to PlayerSurfaceColors.Scrim.copy(alpha = 0.46f),
        1f to Color.Transparent,
    )

private val HomeStatusBarScrimHeight = 128.dp

/** Successive placeholder shelves breathe a little after one another, top to bottom. */
private const val SKELETON_SHELF_PHASE_MS = 300

/** Posters a TMDB shelf shows before its 全部 takes over. */
private const val HOME_SHELF_POSTERS = 12

/**
 * 首页 — the prototype's `isHome` screen:
 * `padding:52px 18px 100px; gap:22px`, greeting, search entry, hero, 继续观看, 为你推荐.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(component: HomeComponent) {
    // The carousel reports the settled artwork colour for its own background and the accent.
    val navigationState by component.store.states.collectAsState(component.store.state)
    val retainedPageColor =
        rememberRetainedArtworkPageColor("home:${navigationState.server?.id.orEmpty()}", cinemaDark = true)
    var heroAccent by remember { mutableStateOf<Color?>(null) }
    CarouselArtworkPageTheme(
        background = retainedPageColor.value.takeIf { navigationState.featuredSlides.isNotEmpty() },
        artworkAccent = heroAccent,
    ) { pageColor ->
        HomeContent(
            component = component,
            heroPageColor = pageColor,
            onHeroAccent = { heroAccent = it },
            onHeroPageColor = retainedPageColor::update,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HomeContent(
    component: HomeComponent,
    heroPageColor: State<Color>,
    onHeroAccent: (Color) -> Unit,
    onHeroPageColor: (Color) -> Unit,
) {
    val state by component.store.states.collectAsState(component.store.state)
    val calendarState by component.calendar.collectAsState()
    val listState = component.listState
    // Same measurement as 媒体库's hero, off the same height token: the two roots open on the
    // same picture, so the point where the status bar flips its icons has to be the same one.
    // The shelf opened out into a grid, or null. Held here rather than in the store: it is
    // which page is on screen, not anything about the data.
    val routeVisible = LocalRouteVisible.current
    HomeRecommendationRefreshEffect(component)
    LaunchedEffect(component, routeVisible) {
        if (routeVisible && component.recommendationsEnabled && state.content.isEmpty && !state.loading) {
            component.store.accept(HomeIntent.Retry)
        }
    }

    val shelves = component.shelves
    val shelfLayout by remember(shelves) { shelves?.layout ?: MutableStateFlow(HomeShelfLayout()) }.collectAsState()
    var editingShelves by remember { mutableStateOf(false) }
    // Remembered: a static local that changed identity each pass would recompose the whole page.
    val editShelves = remember { { editingShelves = true } }
    CompositionLocalProvider(
        LocalHomeShelfEdit provides editShelves.takeIf { shelves != null },
        LocalShelfPosterCopy provides component.openedShelfPoster,
    ) {
        HomeContentBody(
            state = state,
            calendarState = calendarState,
            listState = listState,
            heroPageColor = heroPageColor,
            onHeroAccent = onHeroAccent,
            onHeroPageColor = onHeroPageColor,
            onIntent = component.store::accept,
            onRefreshCalendar = { component.refreshCalendar(forceRefresh = true) },
            onOpenProfile = component.onOpenProfile,
            onOpenCalendar = component.onOpenCalendar,
            onOpenCalendarEntry = component::openCalendarEntry,
            shelfLayout = shelfLayout,
            onEditShelves = editShelves.takeIf { shelves != null },
            editingShelves = editingShelves && shelves != null,
            discoveryOnly = true,
            onBack = component.onOpenLibrary,
        )
    }
    if (editingShelves && shelves != null) {
        val ids = discoveryShelfLayoutIds(state)
        HomeShelfEditorSheet(
            options = shelfLayout.arranged(ids).map { HomeShelfOption(it, homeShelfTitle(it)) },
            hidden = shelfLayout.hidden,
            onMove = { id, to -> shelves.update(shelfLayout.moved(ids, id, to)) },
            onToggle = { id, visible -> shelves.update(shelfLayout.withVisible(id, visible)) },
            onReset = {
                shelves.update(
                    shelfLayout.copy(
                        order = shelfLayout.order.filterNot { it in ids },
                        hidden =
                            shelfLayout.hidden - ids.toSet(),
                    ),
                )
            },
            onDismiss = { editingShelves = false },
        )
    }
}

/** Shared production rendering; benchmark builds supply bounded local data through the same UI. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HomeContentBody(
    state: HomeState,
    calendarState: HomeCalendarState,
    listState: LazyListState,
    heroPageColor: State<Color>,
    onHeroAccent: (Color) -> Unit,
    onHeroPageColor: (Color) -> Unit,
    onIntent: (HomeIntent) -> Unit,
    onRefreshCalendar: () -> Unit,
    onOpenProfile: () -> Unit,
    onOpenCalendar: () -> Unit,
    onOpenCalendarEntry: (CalendarEntry) -> Unit,
    /** The order and visibility 编辑首页 gave the shelves. */
    shelfLayout: HomeShelfLayout = HomeShelfLayout(),
    /** Opens 编辑首页; null where the page cannot be edited. */
    onEditShelves: (() -> Unit)? = null,
    /**
     * 编辑首页 is open over the page. The reel holds still under it as under any menu: each turn
     * re-tinted the accent, and with it every switch in the sheet.
     */
    editingShelves: Boolean = false,
    discoveryOnly: Boolean = false,
    onBack: (() -> Unit)? = null,
) {
    val calendarItems = remember(calendarState.days, state) { homeCalendarPreviews(calendarState.days, state) }
    val visibleShelfIds = if (discoveryOnly) discoveryShelfLayoutIds(state) else homeShelfLayoutIds(state)
    val showSmartPlaylists =
        com.yfuse.feature.search
            .hasPinnedSmartPlaylists()
    val smartShelves =
        com.yfuse.feature.search
            .pinnedLibraryShelves()
    val palette = LocalPalette.current
    val themeAccent = LocalAccentColors.current.accent
    val sharer = rememberPosterCardSharer()
    var expandedRow by remember { mutableStateOf<TmdbRow?>(null) }
    // Each shelf is where its 查看全部 page is pulled back into, keyed by the shelf's id; the page
    // keeps its shelf while it leaves, so the anchor is held apart from the page's own state.
    val shelfAnchors = remember { mutableMapOf<String, ZoomBackAnchor>() }
    var expandedSource by remember { mutableStateOf<ZoomBackAnchor?>(null) }

    fun shelfAnchor(id: String): ZoomBackAnchor = shelfAnchors.getOrPut(id) { ZoomBackAnchor() }
    // A library shelf opened out by its 全部. Held by kind, and its entries read live, so a card
    // marked watched from inside the page leaves it as it leaves the shelf.
    var expandedShelf by remember { mutableStateOf<HomeLibraryShelf?>(null) }
    var expandedShelfSource by remember { mutableStateOf<ZoomBackAnchor?>(null) }
    // Whether that page is in 编辑's 多选: its own 编辑, or the shelf's, which opens it that way.
    var editingShelf by remember { mutableStateOf(false) }

    fun openShelf(
        shelf: HomeLibraryShelf,
        id: String,
        editing: Boolean = false,
    ) {
        editingShelf = editing
        expandedShelfSource = shelfAnchor(id)
        expandedShelf = shelf
    }
    val upNext = remember(state.nextUp, state.resume) { homeNextUpShelf(state.nextUp, state.resume) }

    fun shelfEntries(shelf: HomeLibraryShelf): List<HomeResumeEntry> =
        when (shelf) {
            HomeLibraryShelf.ContinueWatching -> state.resume
            HomeLibraryShelf.NextUp -> upNext
            HomeLibraryShelf.Favorites -> state.favorites
        }
    val openEntry: (HomeResumeEntry) -> Unit = { entry ->
        // Detail is pushed over the home page; coming back lands on the feed, as it does from a
        // TMDB shelf's 全部.
        expandedShelf = null
        onIntent(HomeIntent.OpenResume(entry))
    }
    // A 继续观看 or 下一集 card picks up where it was left on a tap, as every player app's does;
    // its page is one lift away — 查看详情, or letting go on the lifted card.
    val playEntry: (HomeResumeEntry) -> Unit = { entry ->
        expandedShelf = null
        onIntent(HomeIntent.PlayEntry(entry))
    }
    val openShelfEmptied = expandedShelf?.let { shelfEntries(it).isEmpty() } == true
    LaunchedEffect(openShelfEmptied) {
        // The last card marked watched: the shelf has left the home page, and its page goes too.
        if (openShelfEmptied) expandedShelf = null
    }
    val heroSlides = state.featuredSlides
    // With no picks to show — TMDB out of reach, most often — the reel was still 480dp of empty
    // gradient, and the card saying why sat under it with 继续观看 below the fold. It folds to
    // its header once a load has come back empty, and stays folded through the next retry or
    // pull instead of opening back up only to fold again if that one fails too. The first load
    // keeps the full-height placeholder, so arriving picks do not push the page down.
    var heroFoldedBefore by remember { mutableStateOf(false) }
    val heroFolded = heroSlides.isEmpty() && (!state.loading || heroFoldedBefore)
    SideEffect { heroFoldedBefore = heroFolded }

    val pullState = rememberPullToRefreshState()
    RefreshThresholdHaptics(pullState, refreshing = state.refreshing)
    // 首页's calendar and account entries live inside a hero that scrolls away, so
    // this tab is the one where tapping the tab again matters most.
    ScrollToTopOnReselect(listState)

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .drawBehind {
                if (!heroFolded) drawRect(heroPageColor.value)
            }.horizontalSafeDrawingPadding(),
    ) {
        val heroHeight =
            livingPosterHeroHeight(
                maxHeight,
                wideLayout = maxWidth >= 600.dp,
                hasIndicator = heroSlides.size > 1 || (state.loading && state.content.isEmpty),
            )
        // Clears the floating dock as it is actually laid out: the fixed 122dp left the last shelf
        // under the glass with three-button navigation or large text.
        val bottomContentInset = floatingNavigationContentInset()
        val showSidePreview = maxWidth >= 600.dp || maxWidth > maxHeight
        val scrolledPastHero by rememberScrolledPastHero(listState, heroHeight)
        val heroVisible = !scrolledPastHero
        val rowPageOpen = expandedRow != null || expandedShelf != null
        // A folded header has no artwork under the status bar, so the icons follow the page; so do
        // they under a 查看全部 page, which covers the reel with the page ground. They are set here
        // rather than by that page: nothing puts the reel's white back when a page leaves, so the
        // one call has to know both.
        StatusBarIconStyle(darkIcons = (heroFolded || !heroVisible || rowPageOpen) && !palette.isDark)
        // Reading `listState.isScrollInProgress` directly in the item's content recomposed the
        // hero every time a scroll started or stopped (LibraryHomeScreen's carouselVisible
        // already takes this shape); derivedStateOf collapses that to one flip per visibility
        // change instead of one recomposition per scroll-state tick.
        val heroCarouselVisible by remember(listState) {
            derivedStateOf { !scrolledPastHero && !listState.isScrollInProgress }
        }
        // 首页 and 媒体库 open on the same full-bleed reel, and they used to disagree about how
        // tall it is: this one sized itself from the window and from whether 继续观看 had
        // anything in it, so the same carousel was one height on the library tab and a
        // different one — changing under the user as their resume list filled up — on the
        // home tab. Both read the shared token now.
        // One page-wide clock for the shelves replaced by a refresh, so every shelf's posters
        // rise under a single sweep of light rather than each shelf flashing on its own. Only a
        // refresh that changed what the shelves hold plays it: one that failed or brought back
        // the same picks is not dressed up as new arrivals, and its notice below says why.
        val shelfRevision = remember(state.content.rows) { homeShelfRevision(state.content.rows) }
        val refreshArrival = rememberRefreshReveal(state.refreshing, revision = shelfRevision)
        val refreshPage = {
            onIntent(HomeIntent.Refresh)
            if (!discoveryOnly) onRefreshCalendar()
        }
        PullToRefreshBox(
            isRefreshing = state.refreshing,
            onRefresh = refreshPage,
            state = pullState,
            indicator = { RefreshIndicator(pullState, state.refreshing, Modifier.align(Alignment.TopCenter)) },
            // Still composed under a 查看全部 page, where a screen reader or keyboard/D-pad would walk on through it.
            modifier =
                Modifier.fillMaxSize().then(
                    if (rowPageOpen) {
                        Modifier
                            .clearAndSetSemantics {}
                            .focusProperties { canFocus = false }
                    } else {
                        Modifier
                    },
                ),
        ) {
            SkeletonArrivalScope(state.loading && state.content.isEmpty) {
                LazyColumn(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            // Page-level light for a refresh landing; it draws only while its clock
                            // runs. The skeleton's band crosses the loading shelves alone: across the
                            // whole list it also swept whatever had already arrived.
                            .arrivalSweep(refreshArrival)
                            .testTag("home-feed"),
                    state = listState,
                    contentPadding = PaddingValues(bottom = bottomContentInset),
                    verticalArrangement = Arrangement.spacedBy(Dimens.sectionGap),
                ) {
                    // Navigation in the hero header must remain available even when the remote
                    // recommendation feed is loading or unavailable.
                    motionItem(key = "home-hero", arrival = false) {
                        if (heroFolded) {
                            HeroHeader(
                                userName = state.server?.userName,
                                refreshing = state.refreshing,
                                onRefresh = refreshPage,
                                onOpenProfile = onOpenProfile,
                                onOpenCalendar = onOpenCalendar,
                                onArtwork = false,
                                onBack = onBack,
                            )
                        } else {
                            Box {
                                val topHeroSlides = remember(heroSlides) { heroSlides.take(8) }
                                HomeHeroCarousel(
                                    items = topHeroSlides,
                                    listState = listState,
                                    userName = state.server?.userName,
                                    height = heroHeight,
                                    showSidePreview = showSidePreview,
                                    visible = heroCarouselVisible,
                                    held = rowPageOpen || editingShelves,
                                    refreshing = state.refreshing,
                                    onRefresh = refreshPage,
                                    onOpenProfile = onOpenProfile,
                                    onOpenCalendar = onOpenCalendar,
                                    onPlay = { onIntent(HomeIntent.Play(it)) },
                                    onDetails = { onIntent(HomeIntent.Open(it)) },
                                    onFavorite = { onIntent(HomeIntent.Favorite(it)) },
                                    onAccent = onHeroAccent,
                                    onPageColor = onHeroPageColor,
                                    pageColor = heroPageColor,
                                    canResolvePlayback = state.server != null,
                                    onBack = onBack,
                                )
                            }
                        }
                    }

                    if (showSmartPlaylists && !discoveryOnly) {
                        motionItem(key = "smart-playlists") {
                            com.yfuse.feature.search
                                .SmartPlaylistShelf()
                        }
                    }
                    // A pinned 智能片单 that is one library under a genre — 短剧 · 甜宠 — is a shelf of
                    // posters, as the library's own rows are, rather than a name to tap.
                    smartShelves.takeUnless { discoveryOnly }.orEmpty().forEach { (rule, query) ->
                        motionItem(key = "smart-shelf:${rule.name}") {
                            SmartPlaylistLibraryShelf(
                                rule = rule,
                                query = query,
                                onClick = openEntry,
                                liftMenu = { entry ->
                                    entry.homeLiftMenu(
                                        onIntent,
                                        onShare = { sharer.sharePosterCard(entry.shareCard()) },
                                    )
                                },
                            )
                        }
                    }
                    // Offline, the calendar fails for the same reason the recommendations did.
                    // One card says so, and its 重试 retries both; a second card below it only
                    // repeated the first.
                    val recommendationsFailed = state.error != null && state.content.isEmpty
                    if (state.loading && state.content.isEmpty) {
                        // Two shelves' worth of placeholders rather than one spinner: the page
                        // this becomes is a stack of rails, and a skeleton that is the wrong
                        // shape moves the content once it arrives.
                        motionItem(key = "recommendations-loading") {
                            // One band across both, rather than one per shelf flashing together.
                            Column(
                                Modifier.skeletonSweep(),
                                verticalArrangement = Arrangement.spacedBy(Dimens.sectionGap),
                            ) {
                                repeat(2) { shelf ->
                                    SkeletonRail(
                                        modifier = Modifier.padding(horizontal = Dimens.pageHorizontal),
                                        phaseMs = shelf * SKELETON_SHELF_PHASE_MS,
                                    )
                                }
                            }
                        }
                    } else if (recommendationsFailed) {
                        motionItem(key = "recommendations-error") {
                            ErrorState(
                                message = state.error!!,
                                onRetry = {
                                    onIntent(HomeIntent.Retry)
                                    if (calendarState.error != null) onRefreshCalendar()
                                },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }

                    state.recommendationNotice?.let { notice ->
                        motionItem(key = "recommendations-cache-notice") {
                            Row(
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = Dimens.pageHorizontal)
                                        .clip(AppShapes.chip)
                                        .background(palette.card2)
                                        .border(Dimens.hairline, palette.border, AppShapes.chip)
                                        .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Text(
                                    text = notice,
                                    style = AppTypography.body.medium,
                                    color = palette.sub,
                                    // How a pull that failed, or only partly landed, is told: the
                                    // shelves no longer rise for it, so it has to be heard too.
                                    modifier = Modifier.weight(1f).liveStatus(),
                                )
                                Text(
                                    text = "重新刷新",
                                    style = AppTypography.body.strong,
                                    color = themeAccent,
                                    modifier =
                                        Modifier
                                            .pressable(
                                                onClickLabel = "重新刷新首页",
                                                onClick = { onIntent(HomeIntent.Retry) },
                                            ).touchTarget(),
                                )
                            }
                        }
                    }

                    // In the order 编辑首页 left them, without the ones it hid.
                    visibleShelfIds.let(shelfLayout::visible).forEach { shelf ->
                        when (shelf) {
                            HOME_SHELF_CONTINUE -> {
                                if (state.resume.isNotEmpty()) {
                                    motionItem(key = "continue-watching") {
                                        Box(Modifier.zoomBackAnchor(shelfAnchor(shelf))) {
                                            ContinueWatching(
                                                items = state.resume,
                                                onSeeAll = { openShelf(HomeLibraryShelf.ContinueWatching, shelf) },
                                                onEdit = {
                                                    openShelf(
                                                        HomeLibraryShelf.ContinueWatching,
                                                        shelf,
                                                        editing = true,
                                                    )
                                                },
                                                onPlay = playEntry,
                                                onOpen = openEntry,
                                                liftMenu = { entry, openDetails ->
                                                    entry.homeLiftMenu(
                                                        onIntent,
                                                        inResume = true,
                                                        playsOnTap = true,
                                                        onOpenDetails = openDetails,
                                                        undoWatched = true,
                                                        onShare = { sharer.sharePosterCard(entry.shareCard()) },
                                                    )
                                                },
                                            )
                                        }
                                    }
                                }
                            }

                            HOME_SHELF_NEXT_UP -> {
                                if (upNext.isNotEmpty()) {
                                    motionItem(key = "next-up") {
                                        Box(Modifier.zoomBackAnchor(shelfAnchor(shelf))) {
                                            ContinueWatching(
                                                title = HomeLibraryShelf.NextUp.title,
                                                items = upNext,
                                                onSeeAll = { openShelf(HomeLibraryShelf.NextUp, shelf) },
                                                onPlay = playEntry,
                                                onOpen = openEntry,
                                                liftMenu = { entry, openDetails ->
                                                    entry.homeLiftMenu(
                                                        onIntent,
                                                        playsOnTap = true,
                                                        onOpenDetails = openDetails,
                                                        undoWatched = true,
                                                        onShare = { sharer.sharePosterCard(entry.shareCard()) },
                                                    )
                                                },
                                            )
                                        }
                                    }
                                }
                            }

                            HOME_SHELF_FAVORITES -> {
                                if (state.favorites.isNotEmpty()) {
                                    motionItem(key = "favorites") {
                                        Box(Modifier.zoomBackAnchor(shelfAnchor(shelf))) {
                                            LibraryMediaShelf(
                                                title = "我的收藏",
                                                items = state.favorites,
                                                onSeeAll = { openShelf(HomeLibraryShelf.Favorites, shelf) },
                                                onClick = openEntry,
                                                liftMenu = { entry ->
                                                    entry.homeLiftMenu(
                                                        onIntent,
                                                        undoWatched = true,
                                                        onShare = { sharer.sharePosterCard(entry.shareCard()) },
                                                    )
                                                },
                                            )
                                        }
                                    }
                                }
                            }

                            HOME_SHELF_CALENDAR -> {
                                when {
                                    calendarItems.isNotEmpty() -> {
                                        motionItem(key = "airing-calendar-preview") {
                                            HomeCalendarShelf(
                                                items = calendarItems,
                                                onSeeAll = onOpenCalendar,
                                                onClick = { onOpenCalendarEntry(it.entry) },
                                                liftMenu = { preview ->
                                                    preview.homeLiftMenu(
                                                        onOpen = { onOpenCalendarEntry(preview.entry) },
                                                        onOpenCalendar = onOpenCalendar,
                                                    )
                                                },
                                            )
                                        }
                                    }

                                    calendarState.loading -> {
                                        motionItem(key = "airing-calendar-loading") {
                                            SkeletonRail(
                                                modifier =
                                                    Modifier
                                                        .skeletonSweep()
                                                        .padding(horizontal = Dimens.pageHorizontal),
                                                count = 3,
                                            )
                                        }
                                    }

                                    calendarState.error != null && !recommendationsFailed -> {
                                        motionItem(key = "airing-calendar-error") {
                                            ErrorState(
                                                message = calendarState.error!!,
                                                onRetry = onRefreshCalendar,
                                                modifier = Modifier.fillMaxWidth(),
                                            )
                                        }
                                    }
                                }
                            }

                            else -> {
                                state.content.rows
                                    .firstOrNull { homeShelfId(it) == shelf }
                                    ?.takeIf { it.items.isNotEmpty() }
                                    ?.let { row ->
                                        motionItem(key = "tmdb-${row.title}") {
                                            Box(Modifier.zoomBackAnchor(shelfAnchor(shelf))) {
                                                Recommended(
                                                    title = row.title,
                                                    items = row.items,
                                                    arrival = refreshArrival,
                                                    showReleaseDate = row.showsReleaseDate,
                                                    // Opens this shelf, not the 库 tab. These come from TMDB and
                                                    // most are not in the library at all, so the old destination
                                                    // showed none of what the chip had just offered.
                                                    onSeeAll = {
                                                        expandedSource = shelfAnchor(shelf)
                                                        expandedRow = row
                                                    },
                                                    onClick = { onIntent(HomeIntent.Open(it)) },
                                                    liftMenu = { pick ->
                                                        pick.homeLiftMenu(
                                                            onShare = { sharer.sharePosterCard(pick.shareCard()) },
                                                            onIntent = onIntent,
                                                        )
                                                    },
                                                )
                                            }
                                        }
                                    }
                            }
                        }
                    }

                    if (onEditShelves != null) {
                        motionItem(key = "home-edit-shelves") {
                            EditShelvesFooter(onClick = onEditShelves)
                        }
                    }
                }
            }
        }

        // Once there are posters to hold. Retires on its own the first time one is lifted. It is
        // about this page's posters, so it waits while a 查看全部 page or 编辑首页 covers them,
        // and stays under a page opening over it.
        ContextualTip(
            id = Tips.LIFT,
            text = "按住海报可以浮起菜单，滑到选项松手即可",
            active =
                (state.resume.isNotEmpty() || state.content.rows.any { it.items.isNotEmpty() }) &&
                    !rowPageOpen &&
                    !editingShelves,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = bottomContentInset + 8.dp),
        )

        // Pushed and popped like a route rather than cut in and out; the reel above holds still
        // while it is up (see HomeHeroCarousel's `held`).
        OverlayPage(value = expandedRow, onBack = { expandedRow = null }, source = expandedSource) { row ->
            TmdbRowPage(
                title = row.title,
                items = row.items,
                showReleaseDate = row.showsReleaseDate,
                onOpen = {
                    onIntent(HomeIntent.Open(it))
                    expandedRow = null
                },
                // Anything that leaves for another page closes this one on the way, as a tap does.
                liftMenu = { item ->
                    item.homeLiftMenu(onShare = { sharer.sharePosterCard(item.shareCard()) }) { intent ->
                        onIntent(intent)
                        if (intent !is HomeIntent.Favorite) expandedRow = null
                    }
                },
                onDismiss = { expandedRow = null },
            )
        }

        OverlayPage(value = expandedShelf, onBack = { expandedShelf = null }, source = expandedShelfSource) { shelf ->
            val entries = shelfEntries(shelf)
            LibraryRowPage(
                title = shelf.title,
                caption =
                    libraryRowPageCaption(
                        source = if (shelf == HomeLibraryShelf.Favorites) "媒体库" else homeShelfSource(entries),
                        shown = entries.size,
                        total = if (shelf == HomeLibraryShelf.Favorites) state.favoritesTotal else entries.size,
                    ),
                entries = entries,
                // The whole shelf does what its cards do on the home page.
                onOpen = if (shelf.playsOnTap) playEntry else openEntry,
                liftMenu = { entry ->
                    entry.homeLiftMenu(
                        onIntent = { intent ->
                            onIntent(intent)
                            if (intent is HomeIntent.PlayEntry || intent is HomeIntent.OpenResume) expandedShelf = null
                        },
                        inResume = shelf == HomeLibraryShelf.ContinueWatching,
                        playsOnTap = shelf.playsOnTap,
                        undoWatched = true,
                        onShare = { sharer.sharePosterCard(entry.shareCard()) },
                    )
                },
                onDismiss = { expandedShelf = null },
                editing = editingShelf,
                onEditingChange = { editingShelf = it },
                // 编辑 on 继续观看 (I-21): what the lift does to one card, done to every ticked one.
                selectionActions =
                    { selection: List<HomeResumeEntry> ->
                        resumeSelectionActions(selection) { intent ->
                            onIntent(intent)
                            // The cards have gone, and the toast offering them back takes the bar's place.
                            editingShelf = false
                        }
                    }.takeIf { shelf == HomeLibraryShelf.ContinueWatching },
            )
        }

        // After the 查看全部 pages, which paint the whole screen: what a lift action inside one
        // does — the lookup behind a TMDB 收藏, a 移除 and its 撤销 — shows over the page, not
        // under it, where a 移除 committed unseen once its toast ran out.
        androidx.compose.animation.AnimatedVisibility(
            visible = state.resolving,
            modifier = Modifier.align(Alignment.Center),
            enter =
                androidx.compose.animation.fadeIn(
                    androidx.compose.animation.core.tween(
                        if (LocalAccessibilityOptions.current.reduceMotion) 0 else Motion.QUICK,
                        easing = Motion.Curve,
                    ),
                ),
            exit =
                androidx.compose.animation.fadeOut(
                    androidx.compose.animation.core.tween(
                        if (LocalAccessibilityOptions.current.reduceMotion) 0 else Motion.QUICK,
                        easing = Motion.Curve,
                    ),
                ),
        ) {
            OrbProgress(size = OrbProgressDefaults.Page)
        }

        com.yfuse.core.designsystem.GlassProgressiveBlur(
            edge = com.yfuse.core.designsystem.GlassEdge.Bottom,
            backdrop = null,
            modifier = Modifier.align(Alignment.BottomCenter),
            size = bottomContentInset,
            scrimColor = LocalPalette.current.background,
        )

        // Floats over the page rather than sitting in it: as a list item this pushed the
        // whole feed down and then let it snap back, and it never cleared itself. Drawn over the
        // 全部 pages too, whose 移除 and 标记为已看 it holds for 撤销 as it does the shelves'.
        ActionToast(
            message = state.actionMessage,
            onDismiss = { onIntent(HomeIntent.DismissMessage) },
            action =
                state.resumeUndoKey?.let { key ->
                    ToastAction("撤销") { onIntent(HomeIntent.UndoResumeChange(key)) }
                },
        )
    }
}

/**
 * The library-backed shelves whose 全部 opens a [LibraryRowPage]; titles and badges as on the shelf.
 * [playsOnTap] for the two whose cards resume on a tap rather than open the title.
 */
private enum class HomeLibraryShelf(
    val title: String,
    val playsOnTap: Boolean,
) {
    ContinueWatching("继续观看", playsOnTap = true),
    NextUp("下一集", playsOnTap = true),
    Favorites("我的收藏", playsOnTap = false),
}

internal fun homeShelfSource(entries: List<HomeResumeEntry>): String {
    val first = entries.firstOrNull()?.server ?: return "媒体库"
    return if (entries.all { it.server.id == first.id }) first.kind.name else "多个服务器"
}

/**
 * "媒体库 · 12 项", or, when the home page holds only part of a shelf, how much it leaves out:
 * every server lends the home page its newest few favourites, not all of them.
 */
internal fun libraryRowPageCaption(
    source: String,
    shown: Int,
    total: Int,
): String = if (total > shown) "$source · 显示 $shown 项，共 $total 项" else "$source · $shown 项"

/**
 * 下一集 as its shelf shows it: one card per show, and none for a show 继续观看 already holds.
 *
 * The local next-up list names a half-watched episode as its own next one, so without this every
 * show in 继续观看 appeared twice, a shelf apart. [HomeState.nextUp] itself stays as loaded; the TV
 * home lays it out on its own terms.
 */
internal fun homeNextUpShelf(
    nextUp: List<HomeResumeEntry>,
    resume: List<HomeResumeEntry>,
): List<HomeResumeEntry> {
    val shelf = mutableListOf<HomeResumeEntry>()
    nextUp.forEach { candidate ->
        val shown = resume.any { it.isSameShowAs(candidate) } || shelf.any { it.isSameShowAs(candidate) }
        if (!shown) shelf += candidate
    }
    return shelf
}

/**
 * On one server a show is its series id. Across servers only the name can say: ids mean nothing
 * there, and an episode's provider ids name the episode rather than the show.
 */
private fun HomeResumeEntry.isSameShowAs(other: HomeResumeEntry): Boolean =
    if (server.id == other.server.id) {
        item.homeShowId() == other.item.homeShowId()
    } else {
        val title = item.title.homeCalendarIdentityTitle()
        item.isEpisodic() &&
            other.item.isEpisodic() &&
            title.isNotEmpty() &&
            title == other.item.title.homeCalendarIdentityTitle()
    }

/** An episode's show is its series, which is also whose poster it carries. */
private fun MediaItem.homeShowId(): String =
    if (type.equals("Episode", ignoreCase = true)) posterItemId.ifBlank { id } else id

private fun MediaItem.isEpisodic(): Boolean =
    type.equals("Episode", ignoreCase = true) || type.equals("Series", ignoreCase = true)

/**
 * 首屏大图 — 390px, edge to edge, starting behind the status bar (§2 首页).
 *
 * The greeting row floats on the artwork rather than sitting above it. Search remains the
 * shell's always-available destination instead of being repeated inside this header.
 */
@Composable
private fun HomeHeroCarousel(
    listState: LazyListState,
    items: List<TmdbItem>,
    userName: String?,
    height: androidx.compose.ui.unit.Dp,
    showSidePreview: Boolean,
    visible: Boolean,
    /** Something is open over the reel — 查看全部, a shelf's 全部, 编辑首页 — so it must not turn under it. */
    held: Boolean,
    refreshing: Boolean,
    onRefresh: () -> Unit,
    onOpenProfile: () -> Unit,
    onOpenCalendar: () -> Unit,
    onPlay: (TmdbItem) -> Unit,
    onDetails: (TmdbItem) -> Unit,
    onFavorite: (TmdbItem) -> Unit,
    onAccent: (Color) -> Unit,
    onPageColor: (Color) -> Unit,
    pageColor: State<Color>,
    canResolvePlayback: Boolean,
    onBack: (() -> Unit)? = null,
) {
    val hero = rememberHomeRecommendationHeroState(items)
    val ambientItem = items.getOrNull(hero.currentIndex(items.size))

    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .height(height),
    ) {
        val artwork = livingPosterArtwork(maxWidth, maxHeight, showSidePreview)
        val density = LocalDensity.current
        var headerHeight by remember(maxWidth, maxHeight, density.fontScale) { mutableStateOf(96.dp) }
        val captionSpace = maxHeight - headerHeight - if (items.size > 1) 36.dp else 16.dp
        val compactCaption = captionSpace < 248.dp * density.fontScale
        val minimalCaption = captionSpace < 165.dp * density.fontScale
        val heightPx = with(LocalDensity.current) { maxHeight.toPx() }
        val request = HeroArtworkRequest.forFrame(heightPx * artwork.aspectRatio, heightPx)
        val ambientUrls = remember(ambientItem, request) { request.urls(ambientItem) }
        LivingPosterHeroCarousel(
            state = hero,
            pageCount = items.size,
            showSidePreview = showSidePreview,
            // A 浮起菜单 holds it too, from inside the reel.
            held = held || !visible,
            ambientUrls = ambientUrls,
            artwork = artwork,
            pageColor = pageColor,
            modifier = Modifier.fillMaxSize(),
            lit = visible,
            empty = {
                HeroSlide(
                    listState = listState,
                    item = null,
                    hasIndicator = false,
                    onPlay = {},
                    onDetails = {},
                    onFavorite = {},
                    artwork = artwork,
                    modifier =
                        Modifier
                            .fillMaxSize(),
                )
            },
            overlay = {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(HomeStatusBarScrimHeight)
                        .align(Alignment.TopCenter)
                        .background(HomeStatusBarScrim),
                )

                HeroHeader(
                    userName = userName,
                    refreshing = refreshing,
                    onRefresh = onRefresh,
                    onOpenProfile = onOpenProfile,
                    onOpenCalendar = onOpenCalendar,
                    modifier =
                        Modifier.align(Alignment.TopStart).onSizeChanged {
                            headerHeight = with(density) { it.height.toDp() }
                        },
                    onBack = onBack,
                )
            },
        ) { page ->
            val item = items[page.index]
            HeroSlide(
                listState = listState,
                item = item,
                artworkUrls = remember(item, request) { request.urls(item) },
                hasIndicator = items.size > 1,
                onPlay = { onPlay(item) },
                onDetails = { onDetails(item) },
                onFavorite = { onFavorite(item) },
                canResolvePlayback = canResolvePlayback,
                current = page.current,
                settled = page.settled,
                pageOffset = page.offset,
                onAccent = onAccent,
                onPageColor = onPageColor,
                pageColor = pageColor,
                artwork = artwork,
                framed = showSidePreview,
                compactCaption = compactCaption,
                minimalCaption = minimalCaption,
                modifier = page.modifier,
            )
        }
    }
}

@Composable
private fun HeroSlide(
    listState: LazyListState,
    item: TmdbItem?,
    artworkUrls: List<String?> = emptyList(),
    hasIndicator: Boolean,
    onPlay: () -> Unit,
    onDetails: () -> Unit,
    onFavorite: () -> Unit,
    canResolvePlayback: Boolean = false,
    current: Boolean = false,
    settled: Boolean = false,
    pageOffset: () -> Float = { 0f },
    onAccent: (Color) -> Unit = {},
    onPageColor: (Color) -> Unit = {},
    pageColor: State<Color>? = null,
    artwork: LivingPosterArtwork,
    framed: Boolean = false,
    compactCaption: Boolean = false,
    minimalCaption: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val palette = LocalPalette.current
    val artworkBackdrop = if (current && item != null) rememberBackdropState() else null
    val playerArtworkKey = item?.let { MediaSharedElementKey(null, "tmdb:${it.id}") }
    var resolvedArtworkUrl by remember(item?.id, artworkUrls) { mutableStateOf<String?>(null) }
    val artworkAccent =
        rememberArtworkAccentTarget(
            url = resolvedArtworkUrl.takeIf { settled },
            fallback = Brand.Primary, // design-system: brand-identity
            darkTheme = palette.isDark,
            identity = item?.id,
        )
    PublishLivingPosterPageColor(resolvedArtworkUrl, artwork, current, onPageColor)
    LaunchedEffect(settled, artworkAccent) {
        if (settled) onAccent(artworkAccent)
    }
    Box(
        modifier
            .fillMaxSize()
            .then(
                if (item == null) {
                    Modifier
                } else {
                    // Keep the artwork's detail target still during a pager drag.
                    Modifier.pressable(
                        pressedScale = 1f,
                        onClickLabel = "查看${item.title}",
                        onClick = onDetails,
                    )
                },
            ),
    ) {
        Box(Modifier.matchParentSize().then(artworkBackdrop?.let { Modifier.backdropSource(it) } ?: Modifier)) {
            LivingPosterArtworkPlane(artwork, framed, pageColor) {
                if (item != null) {
                    FallbackImage(
                        urls = artworkUrls,
                        contentDescription = item.title,
                        fitNarrow = true,
                        onResolvedUrl = { resolvedArtworkUrl = it },
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .homeArtworkParallax {
                                    if (listState.firstVisibleItemIndex ==
                                        0
                                    ) {
                                        listState.firstVisibleItemScrollOffset
                                    } else {
                                        0
                                    }
                                }.playerArtworkSource(playerArtworkKey, artworkUrls)
                                .carouselArtworkMotion(pageOffset, LocalAccessibilityOptions.current.reduceMotion),
                    )
                }
            }
        }
        if (item != null) {
            HeroCaption(
                item = item,
                compact = compactCaption,
                minimal = minimalCaption,
                selected = settled,
                backdrop = artworkBackdrop,
                onPlay = if (canResolvePlayback) playerArtworkOnClick(playerArtworkKey, onPlay) else null,
                onFavorite = onFavorite,
                modifier = Modifier.align(Alignment.BottomStart).livingPosterCaptionPadding(hasIndicator),
            )
        }
    }
}

/**
 * Header row over the hero — `gap:10px`; left cluster `gap:9px` with the 30px mark,
 * `下午好` at `400 11px Manrope`, `继续你的旅程` at `800 17px`; calendar + avatar.
 * Text is white here because it sits on the darkened artwork, not the page.
 */
@Composable
private fun HeroHeader(
    userName: String?,
    refreshing: Boolean,
    onRefresh: () -> Unit,
    onOpenProfile: () -> Unit,
    onOpenCalendar: () -> Unit,
    modifier: Modifier = Modifier,
    /** False when there is no artwork under it: white on the bare page is unreadable in light. */
    onArtwork: Boolean = true,
    onBack: (() -> Unit)? = null,
) {
    val palette = LocalPalette.current
    val shadow = HeroTextShadow.takeIf { onArtwork }
    val ink = if (onArtwork) Color.White else palette.text
    Row(
        modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(top = Dimens.contentTop, start = Dimens.pageHorizontal, end = Dimens.pageHorizontal),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) {
            Box(Modifier.size(48.dp).pressable(onClickLabel = "返回媒体库", onClick = onBack), Alignment.Center) {
                Icon(AppIcons.ChevronLeft, "返回媒体库", tint = ink, modifier = Modifier.size(22.dp))
            }
        }
        Row(
            Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AppMark(Modifier.size(30.dp))
            Column {
                Text(
                    if (onBack != null) "精选 · 榜单 · 专题" else homeGreeting(currentHourOfDay()),
                    style = AppTypography.caption.regular.copy(shadow = shadow),
                    color = if (onArtwork) Color.White.copy(alpha = 0.82f) else palette.sub2,
                )
                Text(
                    if (onBack != null) "发现" else "继续你的旅程",
                    style = AppTypography.section.strong.copy(shadow = shadow),
                    color = ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    // The page's title: where TalkBack lands first, and so where 下拉刷新 lives
                    // for someone who cannot pull.
                    modifier = Modifier.refreshAction(enabled = !refreshing, onRefresh = onRefresh),
                )
            }
        }
        if (onBack == null) {
            Box(
                Modifier
                    .pressableTarget(CircleShape, onClick = onOpenCalendar)
                    .size(36.dp)
                    .shadow(GlassLift.control, CircleShape)
                    .glassControlSurface(
                        role = if (onArtwork) GlassSurfaceRole.Clear else GlassSurfaceRole.Regular,
                        shape = CircleShape,
                        darkSurface = onArtwork || palette.isDark,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    AppIcons.WatchCalendar,
                    "追剧日历",
                    tint = ink,
                    modifier = Modifier.size(17.dp),
                )
            }
            Box(
                Modifier
                    .pressableTarget(CircleShape, onClickLabel = "打开个人中心", onClick = onOpenProfile)
                    .semantics {
                        contentDescription = userName
                            ?.takeIf(String::isNotBlank)
                            ?.let { "个人中心，$it" }
                            ?: "个人中心"
                    }.size(38.dp)
                    .clip(CircleShape)
                    .background(PrimaryGradient)
                    .border(Dimens.hairline, Color.White.copy(alpha = 0.28f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    homeUserInitial(userName),
                    style = AppTypography.body.strong,
                    color = Color.White,
                )
            }
        }
    }
}

@Composable
private fun HeroCaption(
    item: TmdbItem,
    compact: Boolean,
    minimal: Boolean,
    backdrop: BackdropState?,
    selected: Boolean,
    onPlay: (() -> Unit)?,
    onFavorite: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val captionProgress = rememberCarouselCaptionProgress(selected)
    Column(
        modifier
            .fillMaxWidth()
            .padding(
                start = Dimens.pageHorizontal,
                end = Dimens.pageHorizontal,
                top = 24.dp,
            ),
    ) {
        if (!compact) {
            Text(
                "TMDB · 今日精选",
                style = AppTypography.caption.medium,
                color = Color.White,
                modifier =
                    Modifier
                        .carouselCaptionEntry(captionProgress, stage = 0)
                        .liquidGlass(
                            shape = AppShapes.pill,
                            fill = Color(0xFF141826).copy(alpha = 0.36f),
                            border = Color.White.copy(alpha = 0.28f),
                            over = HeroInk,
                            sheen = 0.72f,
                        ).padding(horizontal = 10.dp, vertical = 3.dp),
            )
            Spacer(Modifier.height(10.dp))
        }
        Text(
            item.title,
            modifier = Modifier.carouselCaptionEntry(captionProgress, stage = 0),
            style =
                (if (minimal) AppTypography.body.strong else AppTypography.display.strong).copy(
                    shadow = HeroTextShadow,
                ),
            color = Color.White,
            maxLines = if (compact) 1 else 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(6.dp))
        if (!minimal) {
            // Rating stays visually distinct; the decision facts follow the reference order:
            // year · type · duration. Runtime is detail-backed and disappears only when TMDB
            // did not provide one.
            Row(
                modifier = Modifier.carouselCaptionEntry(captionProgress, stage = 1),
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                item.rating
                    ?.takeIf { it > 0.0 }
                    ?.let { rating ->
                        RatingBadges(
                            ratings = listOf(MediaRating(RatingSource.Tmdb, rating)),
                            onArtwork = true,
                        )
                    }
                val facts =
                    listOfNotNull(
                        item.year,
                        heroMediaTypeLabel(item.mediaType),
                        heroDurationLabel(item.runtimeMinutes),
                    )
                if (facts.isNotEmpty()) {
                    Text(
                        facts.joinToString(" · "),
                        style = AppTypography.caption.regular.copy(shadow = HeroTextShadow),
                        color = Color.White.copy(alpha = 0.88f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }
            }
        }
        if (!compact) {
            item.overview
                ?.trim()
                ?.takeIf(String::isNotEmpty)
                ?.let { overview ->
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = overview,
                        modifier = Modifier.carouselCaptionEntry(captionProgress, stage = 1),
                        style = AppTypography.caption.regular.copy(shadow = HeroTextShadow),
                        color = Color.White.copy(alpha = 0.80f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
        }
        Spacer(Modifier.height(14.dp))
        HeroActionDock(
            modifier = Modifier.carouselCaptionEntry(captionProgress, stage = 2),
            backdrop = backdrop,
            onPlay = onPlay,
            onFavorite = onFavorite,
        )
    }
}

/** The prototype's literal 下午好 read wrong at breakfast; the greeting follows the clock. */
internal fun homeGreeting(hourOfDay: Int): String =
    when (hourOfDay.coerceIn(0, 23)) {
        in 5..10 -> "早上好"
        in 11..13 -> "中午好"
        in 14..17 -> "下午好"
        in 18..22 -> "晚上好"
        else -> "夜深了"
    }

internal fun homeUserInitial(userName: String?): String =
    userName
        ?.trim()
        ?.firstOrNull(Char::isLetterOrDigit)
        ?.uppercaseChar()
        ?.toString()
        ?: "访"

@Composable
private fun HomeSourceBadge(source: String) {
    val accent = LocalAccentColors.current
    Text(
        source,
        style = AppTypography.caption.strong,
        color = accent.accent,
        modifier =
            Modifier
                .clip(AppShapes.chip)
                .background(accent.container)
                .border(Dimens.hairline, accent.border, AppShapes.chip)
                .padding(horizontal = 7.dp, vertical = 2.dp),
    )
}

/** 继续观看 — Forward-style still, exact resume position and progress at first glance. */
@Composable
internal fun ContinueWatching(
    items: List<HomeResumeEntry>,
    onSeeAll: () -> Unit,
    /** A tap: play from where it was left. */
    onPlay: (HomeResumeEntry) -> Unit,
    /** Letting go on the lifted card: the title's page. */
    onOpen: (HomeResumeEntry) -> Unit,
    liftMenu: (HomeResumeEntry, () -> Unit) -> LiftMenu,
    /** 下一集 is the same rail of stills; only its title, and what each card announces, differ. */
    title: String = "继续观看",
    /** The header's 编辑: 全部, already selecting; null for a shelf 编辑 has nothing for. */
    onEdit: (() -> Unit)? = null,
) {
    Column {
        HomeShelfHeader(title = title, source = homeShelfSource(items), onSeeAll = onSeeAll, onEdit = onEdit)
        LazyRow(
            contentPadding = PaddingValues(horizontal = Dimens.pageHorizontal),
            horizontalArrangement = Arrangement.spacedBy(11.dp),
        ) {
            motionItems(items, key = { "${it.server.id}:${it.item.id}" }) { entry ->
                ContinueWatchingCard(
                    entry = entry,
                    shelfTitle = title,
                    onPlay = { onPlay(entry) },
                    onOpen = { onOpen(entry) },
                    liftMenu = { open -> liftMenu(entry, open) },
                )
            }
        }
    }
}

@Composable
private fun ContinueWatchingCard(
    entry: HomeResumeEntry,
    shelfTitle: String,
    onPlay: () -> Unit,
    onOpen: () -> Unit,
    liftMenu: (() -> Unit) -> LiftMenu,
) {
    val palette = LocalPalette.current
    val item = entry.item
    val backdropUrl =
        EmbyImages.backdrop(
            entry.server.baseUrl,
            item,
            maxWidth = 480,
            accessToken = entry.server.accessToken,
        )
    val posterUrl =
        EmbyImages.poster(
            entry.server.baseUrl,
            item,
            accessToken = entry.server.accessToken,
        )
    // The still is where the player comes out of on a tap — the handoff 详情's play key starts, which
    // this shelf used to leave to a plain window fade — and where a page opened from its lift is
    // pulled back into. The tap therefore sits on the card rather than in [Poster], whose own click
    // would start the morph into 详情.
    val artworkKey = remember(entry.server.id, item.id) { MediaSharedElementKey(entry.server.id, item.id) }
    val selection = LocalShelfPosterCopy.current
    val place = "home:resume:$shelfTitle"
    val sourceKey = selection?.let { libraryHomeSharedKey(entry.server.id, place, item.id, it.value) } ?: artworkKey
    val resume = playerArtworkOnClick(sourceKey, onPlay)
    val open =
        liftedCardOpen(artworkKey) {
            selection?.value = libraryHomeCopy(entry.server.id, place, item.id)
            onOpen()
        }
    val artworkUrls = remember(backdropUrl, posterUrl) { listOfNotNull(backdropUrl, posterUrl).distinct() }
    val resumable = (item.resumePositionTicks ?: 0L) > 0L
    Column(modifier = Modifier.width(MediaSizing.landscapeCardWidth)) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(MediaSizing.landscapeCardHeight)
                // Outside the press, so the lift can take the stream over from the click; see [liftable].
                .liftable(menu = { liftMenu(open).withArtwork(artworkUrls) }, onOpen = open)
                .pressable(
                    tilt = true,
                    focusShape = AppShapes.card,
                    onClickLabel = if (resumable) "继续播放" else "播放",
                    onClick = resume,
                ),
        ) {
            Poster(
                url = backdropUrl,
                // An episode without a backdrop shows its own still before the series poster.
                fallbackUrl = EmbyImages.still(entry.server.baseUrl, item, accessToken = entry.server.accessToken),
                fallbackUrls = listOfNotNull(posterUrl),
                fitNarrow = true,
                rating = item.communityRating,
                progress = item.playedPercentage?.let { (it / 100.0).toFloat() },
                played = item.played,
                unplayedCount = item.unplayedCount,
                blurHash = if (backdropUrl != null) item.backdropBlurHash else item.posterBlurHash,
                contentDescription = "$shelfTitle ${item.title}${item.subtitle?.let { "，$it" }.orEmpty()}",
                sharedTransitionKey = sourceKey,
                modifier = Modifier.fillMaxSize(),
            ) {
                resumePositionLabel(item.resumePositionTicks)?.let { position ->
                    Text(
                        text = "看到 $position",
                        style = AppTypography.caption.strong.copy(shadow = HeroTextShadow),
                        color = Color.White,
                        modifier =
                            Modifier
                                .align(Alignment.BottomStart)
                                .padding(start = 9.dp, bottom = 12.dp)
                                .clip(AppShapes.pill)
                                .background(PlayerSurfaceColors.DeckBody.copy(alpha = 0.62f))
                                .border(0.5.dp, Color.White.copy(alpha = 0.22f), AppShapes.pill)
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
            }
        }
        PosterCaption {
            Spacer(Modifier.height(7.dp))
            Text(
                text = item.title,
                style = AppTypography.body.strong,
                color = palette.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text =
                    listOfNotNull(
                        item.subtitle,
                        compactLastPlayedDate(item.lastPlayedDate),
                        entry.server.serverName.takeIf(String::isNotBlank),
                    ).joinToString(" · ").ifBlank { entry.server.kind.name },
                style = AppTypography.caption.regular,
                color = palette.sub2,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

internal fun resumePositionLabel(positionTicks: Long?): String? {
    val totalSeconds = positionTicks?.takeIf { it > 0L }?.div(10_000_000L) ?: return null
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        "$hours:${minutes.toString().padStart(2, '0')}:${seconds.toString().padStart(2, '0')}"
    } else {
        "$minutes:${seconds.toString().padStart(2, '0')}"
    }
}

internal fun compactLastPlayedDate(value: String?): String? {
    val date = value?.takeIf { it.length >= 10 }?.substring(0, 10) ?: return null
    return date.substring(5).replace('-', '/')
}

/** A pinned 智能片单 that is one library listing, as posters; its 全部 opens the rule in 搜索. */
@Composable
internal fun SmartPlaylistLibraryShelf(
    rule: SmartPlaylist,
    query: SmartShelfQuery,
    onClick: (HomeResumeEntry) -> Unit,
    liftMenu: (HomeResumeEntry) -> LiftMenu,
) {
    val repository = remember { GlobalContext.get().get<EmbyRepository>() }
    val registry = remember { GlobalContext.get().get<ServerRegistry>() }
    val requests = remember { GlobalContext.get().get<SearchRequests>() }
    val entries by produceState(emptyList<HomeResumeEntry>(), query) {
        val server = registry.serverById(query.serverId) ?: return@produceState
        value =
            repository
                .libraryItems(
                    server = server,
                    libraryId = query.libraryId,
                    sort = query.sort,
                    genre = query.genre,
                    limit = SMART_SHELF_LIMIT,
                    unplayedOnly = query.unplayedOnly,
                ).getOrNull()
                ?.items
                .orEmpty()
                .map { HomeResumeEntry(it, server) }
    }
    if (entries.isEmpty()) return
    LibraryMediaShelf(
        title = rule.name,
        place = "home:playlist:${rule.name}",
        items = entries,
        onSeeAll = { requests.openPlaylist(rule) },
        onClick = onClick,
        liftMenu = liftMenu,
    )
}

private const val SMART_SHELF_LIMIT = 12

/**
 * Shared by every home shelf that carries a source badge next to its title (继续观看, 追剧日历,
 * 媒体库, 为你推荐) — they had drifted into four inline copies of the same row, one of which
 * (this one) baked its chevron into the "全部 ›" string instead of drawing it.
 */
@Composable
internal fun HomeShelfHeader(
    title: String,
    source: String,
    onSeeAll: () -> Unit,
    onSeeAllLabel: String? = null,
    /** 编辑 beside 全部, for a shelf whose cards can be taken off it several at a time. */
    onEdit: (() -> Unit)? = null,
) {
    val palette = LocalPalette.current
    val editShelves = LocalHomeShelfEdit.current
    val haptics = LocalHaptics.current
    Row(
        Modifier.fillMaxWidth().padding(horizontal = Dimens.pageHorizontal).padding(bottom = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            // Holding a shelf's name is how its order is changed, as on a home screen.
            modifier =
                if (editShelves == null) {
                    Modifier
                } else {
                    Modifier
                        .pointerInput(editShelves) {
                            detectTapGestures(
                                onLongPress = {
                                    haptics.play(HapticSignal.LongPress)
                                    editShelves()
                                },
                            )
                        }.semantics {
                            onLongClick(label = "编辑首页") {
                                editShelves()
                                true
                            }
                        }
                },
            horizontalArrangement = Arrangement.spacedBy(7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, style = AppTypography.section.strong, color = palette.text)
            HomeSourceBadge(source)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            // Taking cards off 继续观看 was one held card at a time, with nothing on screen to say
            // it could be done at all. The word is 全部's size and ink, so the shelf reads the same.
            if (onEdit != null) {
                Text(
                    "编辑",
                    style = AppTypography.caption.medium,
                    color = palette.sub2,
                    modifier =
                        Modifier
                            .pressable(onClickLabel = "编辑$title", onClick = onEdit)
                            .touchTarget()
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                )
            }
            Row(
                Modifier
                    .pressable(onClickLabel = onSeeAllLabel, onClick = onSeeAll)
                    .touchTarget()
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("全部", style = AppTypography.caption.medium, color = palette.sub2)
                Icon(
                    AppIcons.ChevronRight,
                    contentDescription = null,
                    tint = palette.hint,
                    modifier = Modifier.size(11.dp),
                )
            }
        }
    }
}

internal const val HOME_SHELF_CONTINUE = "continue"
internal const val HOME_SHELF_NEXT_UP = "next-up"
internal const val HOME_SHELF_FAVORITES = "favorites"
internal const val HOME_SHELF_CALENDAR = "calendar"
private const val HOME_SHELF_TMDB_PREFIX = "tmdb:"

internal fun homeShelfId(row: TmdbRow): String = HOME_SHELF_TMDB_PREFIX + row.title

/** Every shelf 首页 can show, in its own order, whether or not it has anything today. */
internal fun homeShelfLayoutIds(state: HomeState): List<String> =
    listOf(HOME_SHELF_CONTINUE, HOME_SHELF_NEXT_UP, HOME_SHELF_FAVORITES, HOME_SHELF_CALENDAR) +
        state.content.rows.map(::homeShelfId)

internal fun discoveryShelfLayoutIds(state: HomeState): List<String> = state.content.rows.map(::homeShelfId)

/** What 编辑首页 calls a shelf. */
internal fun homeShelfTitle(id: String): String =
    when (id) {
        HOME_SHELF_CONTINUE -> "继续观看"
        HOME_SHELF_NEXT_UP -> "下一集"
        HOME_SHELF_FAVORITES -> "我的收藏"
        HOME_SHELF_CALENDAR -> "追剧日历"
        else -> id.removePrefix(HOME_SHELF_TMDB_PREFIX)
    }

/** The page's last line: the way into 编辑首页 for anyone who has not found the long press. */
@Composable
private fun EditShelvesFooter(onClick: () -> Unit) {
    Box(Modifier.fillMaxWidth().padding(top = 8.dp), contentAlignment = Alignment.Center) {
        Text(
            "调整推荐栏目",
            style = AppTypography.caption.strong,
            color = LocalPalette.current.sub2,
            modifier =
                Modifier
                    .pressable(onClickLabel = "调整首页货架的顺序和显示", onClick = onClick)
                    .touchTarget()
                    .padding(horizontal = 14.dp, vertical = 8.dp),
        )
    }
}

internal data class HomeCalendarPreview(
    val entry: CalendarEntry,
    val episodeLabel: String,
    val priorityLabel: String,
)

/** 浮起菜单 on a 追剧日历 card: the show, or the calendar it was picked from. */
internal fun HomeCalendarPreview.homeLiftMenu(
    onOpen: () -> Unit,
    onOpenCalendar: () -> Unit,
): LiftMenu =
    LiftMenu(
        title = entry.episode.showTitle,
        meta = "$priorityLabel · $episodeLabel",
        onOpen = onOpen,
        sections =
            listOf(
                listOf(
                    ItemAction(label = "查看详情", icon = AppIcons.Info, leavesPage = true, onSelect = onOpen),
                    ItemAction(
                        label = "打开追剧日历",
                        icon = AppIcons.WatchCalendar,
                        leavesPage = true,
                        onSelect = onOpenCalendar,
                    ),
                ),
            ),
    )

/** User-owned calendar rows, ordered ahead of discovery: watching, favourites, then next-up. */
internal fun homeCalendarPreviews(
    days: List<com.yfuse.core.model.CalendarDay>,
    home: HomeState,
): List<HomeCalendarPreview> {
    fun tmdbIds(entries: List<HomeResumeEntry>): Set<Pair<Boolean, Int>> =
        entries
            .mapNotNull { entry ->
                entry.item.providerIds.entries
                    .firstOrNull { it.key.equals("tmdb", ignoreCase = true) }
                    ?.value
                    ?.toIntOrNull()
                    ?.let { id -> (entry.item.type == "Movie") to id }
            }.toSet()

    fun titles(entries: List<HomeResumeEntry>): Set<Pair<Boolean, String>> =
        entries
            .mapNotNull { entry ->
                entry.item.title.homeCalendarIdentityTitle().takeIf(String::isNotBlank)?.let {
                    (entry.item.type == "Movie") to it
                }
            }.toSet()

    val favoriteIds = tmdbIds(home.favorites)
    val nextIds = tmdbIds(home.nextUp)
    val resumeIds = tmdbIds(home.resume)
    val favoriteTitles = titles(home.favorites)
    val nextTitles = titles(home.nextUp)
    val resumeTitles = titles(home.resume)

    fun matches(
        entry: CalendarEntry,
        ids: Set<Pair<Boolean, Int>>,
        normalizedTitles: Set<Pair<Boolean, String>>,
    ): Boolean =
        entry.episode.showTmdbId
            .takeIf { it > 0 }
            ?.let { (entry.episode.isMovie to it) in ids } == true ||
            (entry.episode.isMovie to entry.episode.showTitle.homeCalendarIdentityTitle()) in normalizedTitles

    return days
        .flatMap { it.entries }
        .groupBy { it.episode.titleKey }
        .mapNotNull { (_, showEntries) ->
            val ranked =
                showEntries.sortedWith(
                    compareBy<CalendarEntry> { entry ->
                        when {
                            entry.status == LibraryStatus.InProgress || matches(entry, resumeIds, resumeTitles) -> 0
                            matches(entry, favoriteIds, favoriteTitles) -> 1
                            matches(entry, nextIds, nextTitles) -> 2
                            entry.status == LibraryStatus.Available -> 3
                            entry.status == LibraryStatus.Missing -> 4
                            entry.status == LibraryStatus.Unaired -> 5
                            else -> 6
                        }
                    }.thenBy { entry ->
                        kotlin.math.abs(
                            com.yfuse.core.util
                                .daysBetweenIso(home.today, entry.episode.airDate),
                        )
                    },
                )
            val representative = ranked.firstOrNull() ?: return@mapNotNull null
            val sameDrop =
                showEntries
                    .filter { it.episode.airDate == representative.episode.airDate }
                    .sortedBy { it.episode.episodeNumber }
            val numbers = sameDrop.map { it.episode.episodeNumber }
            val episodeLabel =
                when {
                    representative.episode.isMovie -> "电影上映"
                    numbers.size <= 1 -> representative.episode.episodeLabel
                    numbers.zipWithNext().all { (a, b) -> b == a + 1 } -> "第 ${numbers.first()}～${numbers.last()} 集"
                    else -> numbers.joinToString("、", prefix = "第 ", postfix = " 集")
                }
            val reason =
                when {
                    representative.status == LibraryStatus.InProgress ||
                        matches(representative, resumeIds, resumeTitles) -> "正在观看"
                    matches(representative, favoriteIds, favoriteTitles) -> "我的收藏"
                    matches(representative, nextIds, nextTitles) -> "下一集"
                    representative.status == LibraryStatus.Available -> "可播放"
                    representative.status == LibraryStatus.Missing -> "等待入库"
                    representative.status == LibraryStatus.Unaired -> "即将更新"
                    else -> "正在追"
                }
            HomeCalendarPreview(representative, episodeLabel, reason)
        }.sortedWith(
            compareBy<HomeCalendarPreview> {
                when (it.priorityLabel) {
                    "正在观看" -> 0
                    "我的收藏" -> 1
                    "下一集" -> 2
                    "可播放" -> 3
                    "等待入库" -> 4
                    else -> 5
                }
            }.thenBy { it.entry.episode.airDate },
        ).take(12)
}

private fun String.homeCalendarIdentityTitle(): String = lowercase().filter(Char::isLetterOrDigit)

/** Same card geometry and spacing as 热门; only the data/status line comes from the calendar. */
@Composable
internal fun HomeCalendarShelf(
    items: List<HomeCalendarPreview>,
    onSeeAll: () -> Unit,
    onClick: (HomeCalendarPreview) -> Unit,
    liftMenu: (HomeCalendarPreview) -> LiftMenu,
) {
    Column {
        HomeShelfHeader(title = "追剧日历", source = "日历", onSeeAll = onSeeAll, onSeeAllLabel = "打开追剧中心")
        LazyRow(
            contentPadding = PaddingValues(horizontal = Dimens.pageHorizontal),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            motionItems(
                items,
                key = { preview -> "calendar:${preview.entry.episode.titleKey}" },
            ) { preview ->
                val entry = preview.entry
                CaptionedPoster(
                    url = TmdbImages.poster(entry.episode.posterPath),
                    fallbackUrls =
                        listOfNotNull(
                            TmdbImages.media(entry.episode.posterPath),
                            TmdbImages.poster(entry.episode.posterPath, "original"),
                        ) + entry.posterUrls,
                    title = entry.episode.showTitle,
                    year = "${preview.priorityLabel} · ${preview.episodeLabel}",
                    onClick = { onClick(preview) },
                    liftMenu = { liftMenu(preview) },
                    modifier = Modifier.width(MediaSizing.posterRailWidth),
                    posterModifier = Modifier.fillMaxWidth().aspectRatio(2f / 3f),
                )
            }
        }
    }
}

/**
 * Which posters each TMDB shelf shows, in order: all a pull-to-refresh can visibly change there.
 * Equal before and after a refresh that failed or brought back the same picks.
 */
internal fun homeShelfRevision(rows: List<TmdbRow>): List<List<String>> =
    rows.map { row ->
        listOf(row.title) + row.items.take(HOME_SHELF_POSTERS).map { "${it.mediaType}:${it.id}" }
    }

/** 为你推荐 — horizontal 2:3 rail; the next card remains visible as a scroll cue. */
@Composable
private fun Recommended(
    title: String,
    items: List<TmdbItem>,
    /** The page's refresh clock: after a refresh the new posters rise in from the left. */
    arrival: ArrivalMotion,
    showReleaseDate: Boolean,
    onSeeAll: () -> Unit,
    onClick: (TmdbItem) -> Unit,
    liftMenu: (TmdbItem) -> LiftMenu,
) {
    Column {
        HomeShelfHeader(title = title, source = "TMDB", onSeeAll = onSeeAll)
        LazyRow(
            contentPadding = PaddingValues(horizontal = Dimens.pageHorizontal),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            motionItemsIndexed(
                items.take(HOME_SHELF_POSTERS),
                key = { _, it -> "${it.mediaType}:${it.id}" },
            ) { index, item ->
                CaptionedPoster(
                    url = TmdbImages.poster(item.posterPath),
                    fallbackUrls =
                        listOfNotNull(
                            TmdbImages.media(item.posterPath),
                            TmdbImages.poster(item.posterPath, "original"),
                            TmdbImages.media(item.posterPath, "original"),
                            TmdbImages.backdrop(item.backdropPath, "w780"),
                            TmdbImages.media(item.backdropPath, "w780"),
                            TmdbImages.backdrop(item.backdropPath, "original"),
                            TmdbImages.media(item.backdropPath, "original"),
                        ),
                    title = item.title,
                    rating = item.rating,
                    year =
                        "TMDB · " +
                            if (showReleaseDate) {
                                item.releaseDate?.let { "上映 $it" } ?: "上映日期待定"
                            } else {
                                item.year ?: "年份未知"
                            },
                    // The same title can appear in 热门 and 正在上映 at once.
                    // A shared-element key must be unique within a screen, so
                    // shelf posters use the route fade instead of competing for
                    // one shared element (which made the duplicate turn blank).
                    onClick = { onClick(item) },
                    liftMenu = { liftMenu(item) },
                    modifier = Modifier.width(MediaSizing.posterRailWidth).then(arrival.item(index)),
                    posterModifier = Modifier.fillMaxWidth().aspectRatio(2f / 3f),
                )
            }
        }
    }
}

/**
 * The app mark, sized to the prototype's 30px header slot.
 *
 * The mark is now the shape alone on transparency, so there is nothing to mask: the
 * rounded clip that used to be here existed because the artwork was a square white tile,
 * and clipping a transparent ribbon only risks shaving its corners off.
 */
@Composable
private fun AppMark(modifier: Modifier = Modifier) {
    CloudPlayerLogo(modifier)
}
