package com.yfuse.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.arkivanov.mvikotlin.extensions.coroutines.states
import com.yfuse.app.floatingNavigationContentInset
import com.yfuse.core.data.FAVORITES_COLLECTION_ID
import com.yfuse.core.data.ServerHealthStatus
import com.yfuse.core.data.WATCH_LATER_COLLECTION_ID
import com.yfuse.core.designsystem.ActionToast
import com.yfuse.core.designsystem.AppIcons
import com.yfuse.core.designsystem.AppShapes
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.Brand
import com.yfuse.core.designsystem.CaptionedPoster
import com.yfuse.core.designsystem.CarouselArtworkPageTheme
import com.yfuse.core.designsystem.Dimens
import com.yfuse.core.designsystem.ErrorState
import com.yfuse.core.designsystem.FallbackImage
import com.yfuse.core.designsystem.GlassLift
import com.yfuse.core.designsystem.GlassSurfaceRole
import com.yfuse.core.designsystem.HeroTextShadow
import com.yfuse.core.designsystem.LaunchWaveState
import com.yfuse.core.designsystem.LiftAnchor
import com.yfuse.core.designsystem.LiftMenu
import com.yfuse.core.designsystem.LivingPosterArtwork
import com.yfuse.core.designsystem.LivingPosterArtworkPlane
import com.yfuse.core.designsystem.LivingPosterHeroCarousel
import com.yfuse.core.designsystem.LocalAccentColors
import com.yfuse.core.designsystem.LocalAccessibilityOptions
import com.yfuse.core.designsystem.LocalLaunchWave
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.LocalRouteVisible
import com.yfuse.core.designsystem.LocalSkeletonArrival
import com.yfuse.core.designsystem.MediaSharedElementKey
import com.yfuse.core.designsystem.MediaSizing
import com.yfuse.core.designsystem.Motion
import com.yfuse.core.designsystem.MotionSwap
import com.yfuse.core.designsystem.PageHint
import com.yfuse.core.designsystem.PlayerSurfaceColors
import com.yfuse.core.designsystem.Poster
import com.yfuse.core.designsystem.PublishLivingPosterPageColor
import com.yfuse.core.designsystem.RefreshIndicator
import com.yfuse.core.designsystem.RefreshThresholdHaptics
import com.yfuse.core.designsystem.ScrollToTopOnReselect
import com.yfuse.core.designsystem.SectionHeader
import com.yfuse.core.designsystem.SettingRow
import com.yfuse.core.designsystem.SkeletonArrivalScope
import com.yfuse.core.designsystem.SkeletonBlock
import com.yfuse.core.designsystem.SkeletonRail
import com.yfuse.core.designsystem.StatusBarIconStyle
import com.yfuse.core.designsystem.ToastAction
import com.yfuse.core.designsystem.arrivalSweep
import com.yfuse.core.designsystem.backdropSource
import com.yfuse.core.designsystem.carouselArtworkMotion
import com.yfuse.core.designsystem.fadeIntoPage
import com.yfuse.core.designsystem.glassControlSurface
import com.yfuse.core.designsystem.heroDurationLabel
import com.yfuse.core.designsystem.heroMediaTypeLabel
import com.yfuse.core.designsystem.heroScrollCollapse
import com.yfuse.core.designsystem.horizontalSafeDrawingPadding
import com.yfuse.core.designsystem.launchWaveImage
import com.yfuse.core.designsystem.launchWaveInterrupt
import com.yfuse.core.designsystem.launchWaveItem
import com.yfuse.core.designsystem.liftAnchor
import com.yfuse.core.designsystem.liftable
import com.yfuse.core.designsystem.liftedCardOpen
import com.yfuse.core.designsystem.livingPosterArtwork
import com.yfuse.core.designsystem.livingPosterCaptionPadding
import com.yfuse.core.designsystem.mediaLazyItemKey
import com.yfuse.core.designsystem.motionItem
import com.yfuse.core.designsystem.motionItems
import com.yfuse.core.designsystem.motionItemsIndexed
import com.yfuse.core.designsystem.playerArtworkSource
import com.yfuse.core.designsystem.pressable
import com.yfuse.core.designsystem.pressableTarget
import com.yfuse.core.designsystem.refreshAction
import com.yfuse.core.designsystem.rememberArtworkAccentTarget
import com.yfuse.core.designsystem.rememberBackdropState
import com.yfuse.core.designsystem.rememberLaunchWave
import com.yfuse.core.designsystem.rememberLivingPosterHeroState
import com.yfuse.core.designsystem.rememberRefreshReveal
import com.yfuse.core.designsystem.rememberRetainedArtworkPageColor
import com.yfuse.core.designsystem.rememberScrolledPastHero
import com.yfuse.core.designsystem.scrim
import com.yfuse.core.designsystem.shadow
import com.yfuse.core.designsystem.sharedMediaArtwork
import com.yfuse.core.designsystem.sharedMediaOnClick
import com.yfuse.core.designsystem.skeletonSweep
import com.yfuse.core.designsystem.touchTarget
import com.yfuse.core.model.HomeContent
import com.yfuse.core.model.HomeRow
import com.yfuse.core.model.MediaContainer
import com.yfuse.core.model.MediaContainerKind
import com.yfuse.core.model.MediaItem
import com.yfuse.core.model.displayRatings
import com.yfuse.core.network.EmbyImages
import com.yfuse.core.network.HeroArtworkRequest
import com.yfuse.core.util.rememberPosterCardSharer
import com.yfuse.feature.history.PlaybackHistoryGridTile
import com.yfuse.feature.history.PlaybackHistoryRow
import com.yfuse.feature.history.playbackHistoryLoadWindow
import com.yfuse.feature.history.rememberHistoryArtwork
import com.yfuse.feature.history.rememberPlaybackHistoryRows
import com.yfuse.feature.servers.AddServerAction
import kotlinx.coroutines.flow.distinctUntilChanged
import com.yfuse.core.designsystem.ThemeIcon as Icon
import com.yfuse.core.designsystem.ThemeText as Text

/** How far the content column is pulled up over the lower edge of the hero. */
private val HeroLift = 52.dp

internal data class LibraryHeroPresentation(
    val playActionLabel: String,
)

internal val libraryHeroPresentation =
    LibraryHeroPresentation(
        playActionLabel = "播放影片",
    )

internal fun libraryHeroHeight(viewportHeight: Dp) =
    viewportHeight * (0.60f + 0.08f * ((500f - viewportHeight.value) / 140f).coerceIn(0f, 1f))

/** Poster rail column width, shared by the real rails and the loading skeleton. */
private val PosterWidth = MediaSizing.posterRailWidth

@Composable
fun LibraryFeaturedRefreshEffect(
    component: LibraryHomeComponent,
    enabled: Boolean = true,
) {
    com.yfuse.feature.home.CarouselDateCheckEffect(component.lifecycle, enabled) {
        component.store.accept(LibraryIntent.CheckFeaturedDate)
    }
}

/** 媒体库 — a viewport-aware hero carousel above the library rows. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryHomeScreen(component: LibraryHomeComponent) {
    val history = rememberPlaybackHistoryRows(component.history)
    val recent = remember(history) { recentLibraryHistory(history) }
    val sharer = rememberPosterCardSharer()
    val state by component.store.states.collectAsState(component.store.state)
    val access by component.access.collectAsState()
    val serverHealth = component.serverHealth.collectAsState()
    val currentServerId = state.currentServer?.id
    LaunchedEffect(currentServerId, state.content.counts, state.updatedAtEpochMs, state.contentSource) {
        val counts = state.content.counts ?: return@LaunchedEffect
        val updated = state.updatedAtEpochMs ?: return@LaunchedEffect
        val id = currentServerId ?: return@LaunchedEffect
        if (updated > (component.serverStats.statsFor(id)?.updatedAtEpochMs ?: 0L)) {
            component.serverStats.record(id, counts, updated)
        }
    }
    // Derived, so a probe of some other server does not recompose the page.
    val sessionRefused by remember(currentServerId) {
        derivedStateOf {
            currentServerId != null &&
                serverHealth.value[currentServerId]?.status == ServerHealthStatus.AuthRequired
        }
    }
    // A refused session fails every request the page makes: what it needs is a new sign-in, not
    // another try. A child profile cannot sign in again, so retrying is all it is offered.
    val signInServer = state.currentServer?.takeIf { sessionRefused && access.canManageServers }
    val recover = {
        if (signInServer != null) {
            component.onReauthenticate(signInServer)
        } else {
            component.store.accept(LibraryIntent.Retry)
        }
    }
    val libraryCarousel by component.themePreferences.libraryCarousel.collectAsState()
    LibraryFeaturedRefreshEffect(component, enabled = libraryCarousel)
    val store = component.store
    val baseUrl = state.currentServer?.baseUrl.orEmpty()
    // Image endpoints answer 401 without it on a server that requires authentication, so
    // the token travels with the base URL to every artwork on this page — not just to
    // 播放记录, which was the only row that had it.
    val accessToken = state.currentServer?.accessToken.orEmpty()

    val slides = state.featuredSlides
    // Kept by the page, not the list item the reel sits in: the current slide picks this page's
    // accent and colour, and the reel keeps its place while it is scrolled out of the list.
    val slideIds = slides.map(MediaItem::id)
    val hero = key(currentServerId, slideIds) { rememberLivingPosterHeroState(slideIds) }
    val slideIndex = hero.currentIndex(slides.size)
    val slide = slides.getOrNull(slideIndex)
    var resolvedSlideUrl by remember(currentServerId, slide?.id) { mutableStateOf<String?>(null) }
    val retainedPageColor =
        rememberRetainedArtworkPageColor("library:${state.currentServer?.id.orEmpty()}", cinemaDark = true)
    val slideSurfaces = remember(currentServerId) { androidx.compose.runtime.mutableStateMapOf<String, Color>() }
    val artworkVisible = libraryCarousel && slide != null
    val livePageBackground by remember(hero, slides, retainedPageColor, artworkVisible) {
        derivedStateOf {
            if (!artworkVisible) return@derivedStateOf null
            val fallback = retainedPageColor.value
            val count = slides.size
            if (count <= 1) return@derivedStateOf fallback
            val offset = hero.pagerState.currentPageOffsetFraction
            if (kotlin.math.abs(offset) <= 0.005f) return@derivedStateOf fallback
            val curIdx = ((hero.pagerState.currentPage % count) + count) % count
            val step = if (offset > 0f) 1 else -1
            val nextIdx = (((curIdx + step) % count) + count) % count
            val from = slideSurfaces[slides[curIdx].id] ?: fallback ?: return@derivedStateOf null
            val to = slideSurfaces[slides[nextIdx].id] ?: return@derivedStateOf from
            androidx.compose.ui.graphics
                .lerp(from, to, kotlin.math.abs(offset).coerceIn(0f, 1f))
        }
    }
    val showSmartPlaylists =
        com.yfuse.feature.search
            .hasPinnedSmartPlaylists()
    val accent =
        rememberArtworkAccentTarget(
            url = resolvedSlideUrl,
            fallback = Brand.Primary, // design-system: brand-identity
            darkTheme = LocalPalette.current.isDark,
            identity = slide?.id,
        )

    val pullState = rememberPullToRefreshState()
    RefreshThresholdHaptics(pullState, refreshing = state.refreshing)
    // The sweep says new content arrived; a refresh that failed (the banner says so) or brought
    // back the same library has nothing new to sweep over.
    val contentRevision = remember(state.content) { libraryRefreshRevision(state.content) }
    val refreshArrival = rememberRefreshReveal(state.refreshing, revision = contentRevision)

    var serverMenuOpen by remember { mutableStateOf(false) }
    var serverMenuAnchor by remember { mutableStateOf<Rect?>(null) }
    val listState = component.listState
    // Opens a title from one of its copies on this page, and remembers which one: that copy alone
    // then carries the detail page's key — see [libraryHomeSharedKey].
    val openCopy: (place: String, item: MediaItem) -> Unit = { place, item ->
        component.openedCopy = libraryHomeCopy(currentServerId, place, item.id)
        component.onOpenItem(item.id)
    }
    val density = LocalDensity.current
    val routeVisible = LocalRouteVisible.current
    // 「水火潮涌」: armed by a cold start that opens on 库, played once when content is first on screen.
    val launchWave = rememberLaunchWave(contentVisible = routeVisible && !state.content.isEmpty)
    val freshnessNowEpochMs by rememberLibraryFreshnessTime(
        active = state.contentSource == LibraryContentSource.Cached && !state.content.isEmpty && routeVisible,
        updatedAtEpochMs = state.updatedAtEpochMs,
    )
    val carouselVisible by remember(listState) {
        derivedStateOf { listState.firstVisibleItemIndex == 0 && !listState.isScrollInProgress }
    }
    ScrollToTopOnReselect(listState)

    val bottomContentInset = floatingNavigationContentInset()
    CarouselArtworkPageTheme(
        background = livePageBackground,
        artworkAccent = accent,
    ) { pageColor ->
        val palette = LocalPalette.current
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .drawBehind {
                    if (artworkVisible) drawRect(pageColor.value)
                }.horizontalSafeDrawingPadding(),
        ) {
            // The reel is switched on, but the first load has not brought anything to show in it.
            val heroPending = libraryCarousel && state.loading && state.content.isEmpty
            val hasIndicator = slides.size > 1
            val heroHeight = libraryHeroHeight(maxHeight)
            val lightPageReached by rememberScrolledPastHero(listState, heroHeight)
            val showSidePreview = maxWidth >= 600.dp || maxWidth > maxHeight
            val artwork = livingPosterArtwork(maxWidth, heroHeight, showSidePreview)
            val heightPx = with(density) { heroHeight.toPx() }
            val request = HeroArtworkRequest.forFrame(heightPx * artwork.aspectRatio, heightPx)
            val slideUrls =
                remember(slide, baseUrl, accessToken, request) {
                    slide?.let { request.urls(baseUrl, it, accessToken) }.orEmpty()
                }
            StatusBarIconStyle(darkIcons = (!artworkVisible || lightPageReached) && !palette.isDark)
            when {
                state.currentServer == null || (state.error != null && state.content.isEmpty) ->
                    LazyColumn(
                        Modifier.fillMaxSize().statusBarsPadding(),
                        contentPadding = PaddingValues(top = Dimens.sectionGap, bottom = bottomContentInset),
                    ) {
                        if (recent.isNotEmpty()) {
                            item { RecentHistoryShelf(component, recent) }
                        }
                        item {
                            Box(
                                Modifier.fillParentMaxWidth().padding(vertical = 64.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                when {
                                    state.currentServer == null && access.canManageServers ->
                                        PageHint(
                                            "还没有可用的服务器，添加一台就能在这里浏览媒体库",
                                            actionContent = { AddServerAction(component.onAddServer) },
                                        )
                                    state.currentServer == null ->
                                        PageHint(
                                            "当前资料没有可用服务器，请由家长关联",
                                            actionLabel = "重试",
                                            onAction = { store.accept(LibraryIntent.Retry) },
                                        )
                                    else ->
                                        ErrorState(
                                            message = state.error.orEmpty(),
                                            onRetry = recover,
                                            retryLabel = if (signInServer != null) "重新登录" else "重试",
                                        )
                                }
                            }
                        }
                    }

                else ->
                    PullToRefreshBox(
                        isRefreshing = state.refreshing,
                        onRefresh = {
                            component.history.refreshHistory()
                            store.accept(LibraryIntent.Refresh)
                        },
                        state = pullState,
                        indicator = {
                            RefreshIndicator(
                                pullState,
                                state.refreshing,
                                Modifier.align(Alignment.TopCenter),
                            )
                        },
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        LibraryArrivalScope(state.loading && state.content.isEmpty, launchWave) {
                            LazyColumn(
                                // One page-wide sweep over the loading shelves, while any is loading.
                                modifier =
                                    Modifier
                                        .fillMaxSize()
                                        .skeletonSweep(enabled = state.loading && state.content.isEmpty)
                                        .arrivalSweep(refreshArrival)
                                        .launchWaveInterrupt(launchWave),
                                state = listState,
                                contentPadding = PaddingValues(bottom = bottomContentInset),
                            ) {
                                if (!libraryCarousel || slide == null) {
                                    waveItem(key = "library-header", topSpacing = 0.dp) {
                                        // While the first load runs with the reel switched on, the
                                        // header holds the reel's height: the rows under it start
                                        // where they will stay, instead of being pushed down a whole
                                        // hero when the reel lands on top of them.
                                        Box(
                                            Modifier
                                                .fillMaxWidth()
                                                .then(if (heroPending) Modifier.height(heroHeight) else Modifier),
                                        ) {
                                            if (heroPending) {
                                                SkeletonBlock(
                                                    Modifier.matchParentSize().fadeIntoPage(artwork.fadeHeight),
                                                    shape = RectangleShape,
                                                )
                                            }
                                            Column(
                                                Modifier.fillMaxWidth().statusBarsPadding().padding(
                                                    horizontal = Dimens.pageHorizontal,
                                                    vertical = 12.dp,
                                                ),
                                            ) {
                                                SettingRow(
                                                    title = "媒体库",
                                                    value = state.currentServer?.serverName.orEmpty(),
                                                    icon = AppIcons.Server,
                                                    onClick = { serverMenuOpen = true },
                                                    // Without the reel this row is the page's title:
                                                    // 下拉刷新 lives here for someone who cannot pull.
                                                    modifier =
                                                        Modifier
                                                            .onGloballyPositioned {
                                                                serverMenuAnchor =
                                                                    it.boundsInWindow()
                                                            }.refreshAction(enabled = !state.refreshing) {
                                                                store.accept(LibraryIntent.Retry)
                                                            },
                                                )
                                            }
                                        }
                                    }
                                }
                                if (libraryCarousel && slide != null) {
                                    motionItem {
                                        LivingPosterHeroCarousel(
                                            state = hero,
                                            pageCount = slides.size,
                                            showSidePreview = showSidePreview,
                                            held = !routeVisible || !carouselVisible || serverMenuOpen,
                                            ambientUrls = slideUrls,
                                            artwork = artwork,
                                            pageColor = pageColor,
                                            modifier =
                                                Modifier
                                                    .fillMaxWidth()
                                                    .height(heroHeight)
                                                    .heroScrollCollapse(listState, heroHeight),
                                            beyondViewportPageCount = 1,
                                        ) { page ->
                                            val animatedItem = slides.getOrNull(page.index) ?: slide
                                            val animatedUrls =
                                                remember(animatedItem, baseUrl, accessToken, request) {
                                                    request.urls(baseUrl, animatedItem, accessToken)
                                                }
                                            // The settled slide is the reel's copy of its title. The
                                            // pages beside it are copies of their own — of the same
                                            // title, even, when the reel holds only two.
                                            val heroPlace =
                                                if (page.settled) {
                                                    LIBRARY_HERO_PLACE
                                                } else {
                                                    "$LIBRARY_HERO_PLACE:${page.page}"
                                                }
                                            HeroCarousel(
                                                item = animatedItem,
                                                urls = animatedUrls,
                                                blurHash =
                                                    if (request.portrait || animatedUrls.firstOrNull() == null) {
                                                        animatedItem.posterBlurHash
                                                    } else {
                                                        animatedItem.backdropBlurHash
                                                    },
                                                logoUrl =
                                                    EmbyImages.logo(
                                                        baseUrl,
                                                        animatedItem.id,
                                                        accessToken = accessToken,
                                                    ),
                                                accent = accent,
                                                sharedKey =
                                                    libraryHomeSharedKey(
                                                        serverId = currentServerId,
                                                        place = heroPlace,
                                                        itemId = animatedItem.id,
                                                        openedCopy = component.openedCopy,
                                                    ),
                                                detailKey = MediaSharedElementKey(currentServerId, animatedItem.id),
                                                serverName = state.currentServer?.serverName.orEmpty(),
                                                current = page.current,
                                                settled = page.settled,
                                                pageOffset = page.offset,
                                                artwork = artwork,
                                                pageColor = pageColor,
                                                onPageColor = retainedPageColor::update,
                                                onSampledColor = { raw ->
                                                    slideSurfaces[animatedItem.id] =
                                                        com.yfuse.core.designsystem
                                                            .cinemaArtworkPageSurface(raw)
                                                },
                                                onResolvedUrl = { url -> if (page.current) resolvedSlideUrl = url },
                                                framed = showSidePreview,
                                                hasIndicator = hasIndicator,
                                                // The first stop TalkBack makes on this page, so 下拉刷新 lives
                                                // here for someone who cannot pull.
                                                modifier =
                                                    page.modifier.refreshAction(enabled = !state.refreshing) {
                                                        store.accept(LibraryIntent.Retry)
                                                    },
                                                onClick = { openCopy(heroPlace, animatedItem) },
                                                onPlay = { component.onResumeItem(animatedItem, false) },
                                                onToggleFavorite = {
                                                    store.accept(
                                                        LibraryIntent.ToggleFavorite(
                                                            itemId = animatedItem.id,
                                                            title = animatedItem.title,
                                                            favorite = !animatedItem.isFavorite,
                                                        ),
                                                    )
                                                },
                                                onToggleServerMenu = {
                                                    serverMenuOpen = !serverMenuOpen
                                                },
                                                onServerAnchorChanged = { bounds ->
                                                    if (page.current) serverMenuAnchor = bounds
                                                },
                                            )
                                        }
                                    }
                                }

                                if (recent.isNotEmpty()) {
                                    waveItem(
                                        key = "library-recent-history",
                                        topSpacing = if (artworkVisible) 8.dp else Dimens.sectionGap,
                                    ) {
                                        RecentHistoryShelf(component, recent)
                                    }
                                }
                                val historyLiftMenu: (MediaItem) -> LiftMenu = { item ->
                                    libraryHistoryLiftMenu(
                                        item = item,
                                        backdropUrl = EmbyImages.backdrop(baseUrl, item, accessToken = accessToken),
                                        onOpen = { component.onOpenItem(item.id) },
                                        onPlayFromStart = { component.onResumeItem(item, true) },
                                        onMarkWatched = {
                                            store.accept(LibraryIntent.HideFromHistory(item, watched = true))
                                        },
                                        onRemove = {
                                            store.accept(LibraryIntent.HideFromHistory(item, watched = false))
                                        },
                                        onFavorite = { favorite ->
                                            store.accept(LibraryIntent.ToggleFavorite(item.id, item.title, favorite))
                                        },
                                        onShare = {
                                            sharer.sharePosterCard(
                                                item.posterShareCard(
                                                    EmbyImages.poster(baseUrl, item, accessToken = accessToken),
                                                ),
                                            )
                                        },
                                    )
                                }
                                if (state.content.resume.isNotEmpty()) {
                                    waveItem(
                                        key = "library-resume",
                                        topSpacing = if (artworkVisible) 8.dp else Dimens.sectionGap,
                                    ) {
                                        PlaybackHistory(
                                            baseUrl = baseUrl,
                                            accessToken = accessToken,
                                            serverId = state.currentServer?.id,
                                            items = state.content.resume,
                                            openedCopy = component.openedCopy,
                                            onOpen = openCopy,
                                            liftMenu = historyLiftMenu,
                                        )
                                    }
                                }

                                if (state.contentSource == LibraryContentSource.Cached && !state.content.isEmpty) {
                                    waveItem(key = "library-freshness") {
                                        LibraryFreshnessBanner(
                                            updatedAtEpochMs = state.updatedAtEpochMs,
                                            nowEpochMs = freshnessNowEpochMs,
                                            error = state.error,
                                            loading = state.loading,
                                            signIn = signInServer != null,
                                            onRetry = recover,
                                        )
                                    }
                                }
                                if (state.content.rows.isNotEmpty() || state.currentServer != null) {
                                    if (showSmartPlaylists) {
                                        waveItem(key = "smart-playlists") {
                                            com.yfuse.feature.search
                                                .SmartPlaylistShelf()
                                        }
                                    }
                                    waveItem(key = "library-categories") {
                                        LibraryCategoryCards(
                                            baseUrl = baseUrl,
                                            accessToken = accessToken,
                                            rows = state.content.rows,
                                            playlists = state.content.playlists,
                                            onOpen = { component.onSeeAll(it.libraryId, it.title) },
                                            onRetry = { store.accept(LibraryIntent.Retry) },
                                            onOpenPlaylists = {
                                                state.currentServer?.id?.let { serverId ->
                                                    component.onSeeAll(
                                                        LibraryContainerDirectoryRoute(
                                                            serverId,
                                                            MediaContainerKind.Playlist,
                                                        ).encode(),
                                                        "播放列表",
                                                    )
                                                }
                                            },
                                        )
                                    }
                                }
                                // Where the shelves will land: under the category cards, not above
                                // them, so the page does not reshuffle on arrival.
                                if (state.loading && state.content.isEmpty) {
                                    motionItem(key = "library-loading") {
                                        Box(Modifier.padding(top = Dimens.sectionGap)) { SkeletonRow() }
                                    }
                                }
                                // The same 浮起菜单 as 首页's shelves: play, and the favourite this
                                // store can write.
                                val itemLiftMenu: (MediaItem) -> LiftMenu = { item ->
                                    libraryHomeLiftMenu(
                                        item = item,
                                        backdropUrl = EmbyImages.backdrop(baseUrl, item, accessToken = accessToken),
                                        onOpen = { component.onOpenItem(item.id) },
                                        onPlay = { component.onPlayItem(item.id) },
                                        onFavorite = { favorite ->
                                            store.accept(LibraryIntent.ToggleFavorite(item.id, item.title, favorite))
                                        },
                                        onShare = {
                                            sharer.sharePosterCard(
                                                item.posterShareCard(
                                                    EmbyImages.poster(baseUrl, item, accessToken = accessToken),
                                                ),
                                            )
                                        },
                                    )
                                }
                                state.content.rows.libraryShelfRows().forEach { row ->
                                    waveItem(
                                        key = "library-shelf:${row.libraryId}:${row.title}",
                                        contentType = "library-shelf",
                                    ) {
                                        CategorySection(
                                            baseUrl = baseUrl,
                                            accessToken = accessToken,
                                            serverId = state.currentServer?.id,
                                            row = row,
                                            onSeeAll = { component.onSeeAll(row.libraryId, row.title) },
                                            openedCopy = component.openedCopy,
                                            onOpen = openCopy,
                                            liftMenu = itemLiftMenu,
                                        )
                                    }
                                }
                                state.content.counts?.let { counts ->
                                    waveItem(key = "library-counts") {
                                        LibraryCountFooter(counts.movieCount, counts.seriesCount)
                                    }
                                }
                            }
                        }
                    }
            }

            // Once the hero has scrolled away, content must stop at the safe edge instead of
            // continuing underneath the clock and status icons. A page-coloured guard keeps
            // the full-bleed artwork at launch, then becomes the clipped top edge for shelves.
            androidx.compose.animation.AnimatedVisibility(
                visible = !artworkVisible || lightPageReached,
                modifier = Modifier.align(Alignment.TopCenter),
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
                com.yfuse.core.designsystem.GlassProgressiveBlur(
                    edge = com.yfuse.core.designsystem.GlassEdge.Top,
                    backdrop = null,
                    size = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 22.dp,
                    scrimColor = pageColor.value,
                )
            }

            com.yfuse.core.designsystem.GlassProgressiveBlur(
                edge = com.yfuse.core.designsystem.GlassEdge.Bottom,
                backdrop = null,
                modifier = Modifier.align(Alignment.BottomCenter),
                size = bottomContentInset,
                scrimColor = pageColor.value,
            )

            // 播放记录's 标记为已看 and 移除 wait here for their 撤销; the card is already off the row.
            ActionToast(
                message = state.actionMessage,
                onDismiss = { store.accept(LibraryIntent.DismissMessage) },
                action =
                    state.historyUndoKey?.let { key ->
                        ToastAction("撤销") { store.accept(LibraryIntent.UndoHistoryChange(key)) }
                    },
            )

            if (serverMenuOpen) {
                val totals by component.serverStats.stats.collectAsState()
                ServerSheet(
                    stats = totals,
                    servers = state.servers,
                    currentId = state.currentServer?.id,
                    onSelect = {
                        store.accept(LibraryIntent.SelectServer(it))
                        serverMenuOpen = false
                    },
                    onOpenUnified = {
                        serverMenuOpen = false
                        component.onOpenUnified()
                    },
                    onDismiss = { serverMenuOpen = false },
                    anchorBounds = serverMenuAnchor,
                )
            }
        }
    }
}

/** Non-blocking disclosure for content that is not currently verified live. */
@Composable
private fun LibraryFreshnessBanner(
    updatedAtEpochMs: Long?,
    nowEpochMs: Long,
    error: String?,
    loading: Boolean,
    /** The server refused its session, and [onRetry] signs in again instead of reloading. */
    signIn: Boolean,
    onRetry: () -> Unit,
) {
    val palette = LocalPalette.current
    val accent = LocalAccentColors.current
    val detail =
        buildList {
            when {
                error != null -> add(error)
                loading -> add("正在获取最新内容")
            }
            add("上次更新：${formatLibraryUpdatedAt(updatedAtEpochMs, nowEpochMs)}")
        }.joinToString(" · ")
    Column(
        Modifier
            .padding(horizontal = Dimens.pageHorizontal)
            .clip(AppShapes.card)
            .background(palette.card2)
            .border(Dimens.hairline, palette.border, AppShapes.card)
            .padding(start = 14.dp, end = 8.dp, top = 12.dp, bottom = 8.dp),
    ) {
        MotionSwap((error == null) to detail, Modifier.fillMaxWidth()) { (cached, message) ->
            Column(Modifier.fillMaxWidth()) {
                Text(if (cached) "缓存内容" else "离线内容", style = AppTypography.body.strong, color = palette.text)
                Text(
                    message,
                    style = AppTypography.caption.regular,
                    color = palette.sub,
                    modifier = Modifier.padding(top = 3.dp),
                )
            }
        }
        if (error != null && !loading) {
            Text(
                text = if (signIn) "重新登录" else "重试",
                style = AppTypography.body.strong,
                color = accent.accent,
                textAlign = TextAlign.Center,
                modifier =
                    Modifier
                        .align(Alignment.End)
                        .pressable(
                            role = Role.Button,
                            onClickLabel = if (signIn) "重新登录服务器" else "重新加载媒体库",
                            onClick = onRetry,
                        ).touchTarget()
                        .padding(horizontal = 10.dp),
            )
        }
    }
}

/** Quiet end-of-page summary backed by Emby's full-library counts, not preview rows. */
@Composable
private fun LibraryCountFooter(
    movieCount: Int,
    seriesCount: Int,
) {
    MotionSwap(movieCount to seriesCount, Modifier.fillMaxWidth()) { (movies, series) ->
        Text(
            text = "电影 $movies 部 · 剧集 $series 部",
            style = AppTypography.caption.medium,
            color = LocalPalette.current.sub2,
            textAlign = TextAlign.Center,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Dimens.pageHorizontal, vertical = 20.dp),
        )
    }
}

/**
 * Viewport-aware hero — scrim `0deg rgba(10,14,26,.88) 0%, .55 42%, .05 62%, transparent`;
 * 正在流行 chip at `left/top 20/52`; server switcher at `right/top 20/52`;
 * Copy and actions clear the indicator's touch targets when the reel has multiple pages.
 */
@Composable
private fun HeroCarousel(
    item: MediaItem,
    urls: List<String?>,
    blurHash: String?,
    logoUrl: String? = null,
    accent: Color,
    /** This slide's own key; the detail page's only while it is the copy last opened. */
    sharedKey: MediaSharedElementKey,
    /** The detail page's key, which a tap hands on before [onClick] makes this the opened copy. */
    detailKey: MediaSharedElementKey,
    serverName: String,
    current: Boolean,
    settled: Boolean,
    pageOffset: () -> Float,
    artwork: LivingPosterArtwork,
    pageColor: androidx.compose.runtime.State<Color>,
    onPageColor: (Color) -> Unit,
    onSampledColor: ((Color) -> Unit)? = null,
    onResolvedUrl: (String) -> Unit,
    framed: Boolean,
    hasIndicator: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    onPlay: () -> Unit,
    onToggleFavorite: () -> Unit,
    onToggleServerMenu: () -> Unit,
    onServerAnchorChanged: (Rect) -> Unit = {},
) {
    val artworkShape = if (framed) AppShapes.sheet else androidx.compose.ui.graphics.RectangleShape
    val artworkBackdrop = if (current) rememberBackdropState() else null
    val openDetail = sharedMediaOnClick(detailKey, sourceShape = artworkShape, onClick = onClick)
    var resolvedArtworkUrl by remember(item.id, urls) { mutableStateOf<String?>(null) }
    val baseRatings = remember(item.id, item.ratings, item.communityRating, item.criticRating) { item.displayRatings() }
    val slideRatings =
        com.yfuse.feature.ratings.rememberPlatformRatings(
            sharedKey,
            item.type,
            item.providerIds,
            baseRatings,
            active = current,
        )
    val reserveRatingSlot = slideRatings.isNotEmpty() || item.providerIds.isNotEmpty()
    LaunchedEffect(current, resolvedArtworkUrl) {
        if (current) resolvedArtworkUrl?.let(onResolvedUrl)
    }
    PublishLivingPosterPageColor(resolvedArtworkUrl, artwork, current, onPageColor, onSampledColor)
    Box(
        modifier
            .fillMaxSize()
            .pressable(onClick = openDetail),
    ) {
        Box(Modifier.matchParentSize().then(artworkBackdrop?.let { Modifier.backdropSource(it) } ?: Modifier)) {
            LivingPosterArtworkPlane(artwork, framed, pageColor) {
                FallbackImage(
                    urls = urls,
                    contentDescription = item.title,
                    onResolvedUrl = { resolvedArtworkUrl = it },
                    fitNarrow = true,
                    blurHash = blurHash,
                    modifier =
                        Modifier
                            .sharedMediaArtwork(sharedKey, sourceShape = artworkShape, sourceUrls = urls)
                            .playerArtworkSource(sharedKey, urls)
                            .fillMaxSize()
                            .carouselArtworkMotion(pageOffset, LocalAccessibilityOptions.current.reduceMotion)
                            .launchWaveImage(hero = true),
                )
            }
        }
        Row(
            Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier
                    .onGloballyPositioned { onServerAnchorChanged(it.boundsInWindow()) }
                    .pressableTarget(AppShapes.pill, onClickLabel = "切换媒体服务器", onClick = onToggleServerMenu)
                    .shadow(GlassLift.control, AppShapes.pill)
                    .glassControlSurface(
                        GlassSurfaceRole.Clear,
                        AppShapes.pill,
                        artworkBackdrop,
                        darkSurface = true,
                    ).padding(horizontal = 13.dp, vertical = 7.dp),
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    AppIcons.Server,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(15.dp),
                )
                Text(
                    serverName.ifBlank { "媒体库" },
                    style = AppTypography.body.strong,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Icon(
                    AppIcons.ChevronDown,
                    null,
                    tint = Color.White.copy(alpha = 0.72f),
                    modifier = Modifier.size(10.dp),
                )
            }

            Box(
                Modifier
                    .pressableTarget(
                        CircleShape,
                        onClickLabel = if (item.isFavorite) "取消收藏" else "收藏",
                        onClick = onToggleFavorite,
                    ).size(38.dp)
                    .shadow(GlassLift.control, CircleShape)
                    .glassControlSurface(
                        GlassSurfaceRole.Clear,
                        CircleShape,
                        artworkBackdrop,
                        darkSurface = true,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    if (item.isFavorite) AppIcons.StarFilled else AppIcons.Star,
                    contentDescription = null,
                    tint =
                        if (item.isFavorite) {
                            LocalPalette.current.error
                        } else {
                            Color.White.copy(
                                alpha = 0.90f,
                            )
                        },
                    modifier = Modifier.size(18.dp),
                )
            }
        }

        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .livingPosterCaptionPadding(hasIndicator)
                .padding(
                    start = 24.dp,
                    end = 24.dp,
                    top = 20.dp,
                ).launchWaveItem(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            com.yfuse.core.designsystem.CinemaClearLogoOrTitle(
                logoUrl = logoUrl,
                title = item.title,
            )
            val facts =
                listOfNotNull(
                    item.year?.toString(),
                    heroMediaTypeLabel(item.type),
                    heroDurationLabel(item.runtimeMinutes),
                )
            if (facts.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = facts.joinToString(" · "),
                    style = AppTypography.caption.medium.copy(shadow = HeroTextShadow),
                    color = Color.White.copy(alpha = 0.86f),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            item.overview?.takeIf { it.isNotBlank() }?.let { overview ->
                Spacer(Modifier.height(8.dp))
                Text(
                    text = overview,
                    style = AppTypography.synopsisPreview,
                    color = Color.White,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
            }
            val series = item.type == "Series" || item.type == "Season"
            val seconds = (item.resumePositionTicks ?: 0L) / 10_000_000L
            val playLabel =
                when {
                    series -> "选集"
                    seconds > 0 -> "继续播放 · ${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
                    else -> libraryHeroPresentation.playActionLabel
                }
            Row(
                modifier =
                    Modifier
                        .padding(top = 6.dp)
                        .pressableTarget(
                            AppShapes.pill,
                            onClickLabel = playLabel,
                            onClick = if (series) openDetail else onPlay,
                        ).then(
                            if (series) {
                                Modifier.border(1.dp, Color.White.copy(alpha = 0.78f), AppShapes.pill)
                            } else {
                                Modifier.glassControlSurface(
                                    GlassSurfaceRole.Clear,
                                    AppShapes.pill,
                                    artworkBackdrop,
                                    darkSurface = true,
                                )
                            },
                        ).padding(horizontal = 18.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(AppIcons.Play, null, tint = Color.White, modifier = Modifier.size(16.dp))
                Text(
                    playLabel,
                    color = Color.White,
                    style = AppTypography.body.strong.copy(shadow = HeroTextShadow),
                    maxLines = 1,
                )
            }
            if (reserveRatingSlot) {
                Spacer(Modifier.height(10.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (slideRatings.isNotEmpty()) {
                        com.yfuse.core.designsystem.RatingBadges(
                            ratings = slideRatings,
                            onArtwork = true,
                            centered = true,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Category cards — 148×88, using the library's own artwork cropped to fill
 * under the `0deg rgba(0,0,0,.35) → transparent 60%` scrim. Tapping one opens that
 * library's grid — or, when that category failed to load, retries instead of opening a
 * grid that would just come up empty.
 */
@Composable
internal fun LibraryCategoryCards(
    baseUrl: String,
    accessToken: String,
    rows: List<HomeRow>,
    playlists: List<MediaContainer>,
    onOpen: (HomeRow) -> Unit,
    onOpenPlaylists: () -> Unit,
    onRetry: () -> Unit,
) {
    val listState = rememberLazyListState()
    val hasLibraries = rows.isNotEmpty()
    LaunchedEffect(baseUrl, hasLibraries) {
        // The playlist placeholder can be composed before libraries arrive. Do not
        // retain that trailing key as the first visible item after prepending them.
        // Later content/count refreshes retain the user's chosen scroll position.
        if (hasLibraries) listState.scrollToItem(0)
    }
    LazyRow(
        state = listState,
        contentPadding = PaddingValues(horizontal = Dimens.pageHorizontal),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        motionItems(rows.distinctBy { it.libraryId }, key = { it.libraryId }) { row ->
            val cover = row.items.firstOrNull()
            val personalIcon =
                when (row.libraryId) {
                    FAVORITES_COLLECTION_ID -> AppIcons.Heart
                    WATCH_LATER_COLLECTION_ID -> AppIcons.Bookmark
                    else -> null
                }
            val coverBackdrop =
                cover?.let { EmbyImages.backdrop(baseUrl, it, maxWidth = 480, accessToken = accessToken) }
            val coverUrl = coverBackdrop ?: cover?.let { EmbyImages.poster(baseUrl, it, accessToken = accessToken) }
            LibraryCategoryCard(
                title = row.title,
                countLabel = if (row.loadFailed) "加载失败，点击重试" else "${row.totalCount} 部",
                coverUrl = coverUrl,
                coverBlurHash = if (coverBackdrop != null) cover?.backdropBlurHash else cover?.posterBlurHash,
                fallbackIcon = personalIcon,
                onClick = { if (row.loadFailed) onRetry() else onOpen(row) },
            )
        }

        motionItem(key = "library-playlists") {
            val playlist = playlists.distinctBy { it.id }.firstOrNull()
            LibraryCategoryCard(
                title = "播放列表",
                countLabel = null,
                coverUrl =
                    playlist?.let {
                        EmbyImages.primary(
                            baseUrl = baseUrl,
                            itemId = it.id,
                            tag = it.posterTag,
                            maxHeight = 360,
                            accessToken = accessToken,
                        )
                    },
                fallbackIcon = AppIcons.TabLibrary,
                onClick = onOpenPlaylists,
            )
        }
    }
}

@Composable
private fun LibraryCategoryCard(
    title: String,
    countLabel: String?,
    coverUrl: String?,
    fallbackIcon: androidx.compose.ui.graphics.vector.ImageVector?,
    onClick: () -> Unit,
    coverBlurHash: String? = null,
) {
    val palette = LocalPalette.current
    Box(
        Modifier
            .width(162.dp)
            .height(96.dp)
            .pressable(onClick = onClick)
            .clip(AppShapes.thumb)
            .background(
                if (coverUrl == null && fallbackIcon != null) {
                    // A guaranteed-dark plate in both themes, for the white glyph below —
                    // `palette.card2` alone would wash out under 浅色 mode.
                    palette.reducedFill.control
                } else {
                    palette.card2
                },
            ),
    ) {
        if (coverUrl != null) {
            FallbackImage(
                urls = listOf(coverUrl),
                // The title below already names the card as visible text; repeating it here
                // made a screen reader announce it twice.
                contentDescription = null,
                modifier = Modifier.fillMaxSize().launchWaveImage(),
                blurHash = coverBlurHash,
            )
        } else if (fallbackIcon != null) {
            Icon(
                imageVector = fallbackIcon,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.48f),
                modifier = Modifier.align(Alignment.Center).size(27.dp),
            )
        }
        Box(
            Modifier.fillMaxSize().background(
                // Deepened from 0.35 — the title below was reading as barely-there on light
                // covers at this card's small caption size.
                scrim(
                    0f to Color.Black.copy(alpha = 0.55f),
                    0.6f to Color.Transparent,
                ),
            ),
        )
        Text(
            title,
            style = AppTypography.body.strong,
            color = Color.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier =
                Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 12.dp, bottom = 10.dp, end = 12.dp),
        )
        if (countLabel != null) {
            Text(
                countLabel,
                style = AppTypography.caption.strong,
                color = Color.White.copy(alpha = 0.85f),
                modifier = Modifier.align(Alignment.TopEnd).padding(end = 12.dp, top = 10.dp),
            )
        }
    }
}

/** Personal shortcuts and playlists live in the category rail, not in repeated shelves. */
internal fun List<HomeRow>.libraryShelfRows(): List<HomeRow> =
    asSequence()
        .filter { it.libraryId != FAVORITES_COLLECTION_ID }
        .filter { it.libraryId != WATCH_LATER_COLLECTION_ID }
        .filter { it.items.isNotEmpty() || it.loadFailed }
        .distinctBy { it.libraryId }
        .toList()

/**
 * Which titles the hero, 播放记录 and each shelf hold, in order: what a pull-to-refresh can
 * visibly change on this page. Equal before and after a refresh that failed or found nothing new.
 */
internal fun libraryRefreshRevision(content: HomeContent): List<List<String>> =
    buildList {
        add(content.featured.map { it.id })
        add(content.resume.map { it.id })
        content.rows.forEach { row -> add(listOf(row.libraryId) + row.items.map { it.id }) }
    }

/** Where on this page a copy of a title sits: the reel, 播放记录 or a shelf; see [libraryHomeCopy]. */
private const val LIBRARY_HERO_PLACE = "hero"
private const val LIBRARY_HISTORY_PLACE = "history"
private const val LIBRARY_SHELF_PLACE = "shelf"

/** One copy of a title on this page: the title, and the [place] it sits in. */
internal fun libraryHomeCopy(
    serverId: String?,
    place: String,
    itemId: String,
): String = "${serverId.orEmpty()}|$place|$itemId"

/**
 * The place of the title at [index] in a [rail] of [itemIds]: the rail itself, so the copy last
 * opened is still found when the rail is reordered under the detail page — a title just played
 * moves to the front of 播放记录. Only a title repeated within the rail adds its index.
 */
internal fun libraryRailPlace(
    rail: String,
    itemIds: List<String>,
    index: Int,
): String {
    val id = itemIds[index]
    val repeated = (0 until index).any { itemIds[it] == id }
    return if (repeated) "$rail:$index" else rail
}

/**
 * The shared-element key of the copy of a title at [place] on this page.
 *
 * The same title is often in the reel, in 播放记录 and in a shelf at once, and a key has to be unique
 * on a page: under one key every copy morphed towards the detail page, and 跟手返回, finding more than
 * one poster to go back into, went into none and faded. So each copy is keyed by its place — except
 * the copy last opened, [openedCopy], which carries the detail page's own key: the one its hero
 * morphs from, and the one its pull-down looks for on the way back. A tap makes its copy that one
 * before the page is pushed.
 */
internal fun libraryHomeSharedKey(
    serverId: String?,
    place: String,
    itemId: String,
    openedCopy: String?,
): MediaSharedElementKey {
    val detail = MediaSharedElementKey(serverId, itemId)
    return if (openedCopy == libraryHomeCopy(serverId, place, itemId)) {
        detail
    } else {
        detail.copy(kind = "${detail.kind}@$place")
    }
}

/**
 * 播放记录 replaces the former category shortcut rail. The 190×114 landscape
 * artwork gives viewing history more visual weight and keeps progress readable.
 */
@Composable
private fun PlaybackHistory(
    baseUrl: String,
    accessToken: String,
    serverId: String?,
    items: List<MediaItem>,
    /** The copy of a title last opened from this page; see [libraryHomeSharedKey]. */
    openedCopy: String?,
    /** Letting go on the lifted card: the title's page, opened from the copy at that place. */
    onOpen: (place: String, item: MediaItem) -> Unit,
    liftMenu: (MediaItem) -> LiftMenu,
) {
    val ids = remember(items) { items.map { it.id } }
    Column {
        // SectionHeader has no side inset of its own; this lines it up with the rail's padding below.
        SectionHeader("服务器续播", Modifier.padding(horizontal = Dimens.pageHorizontal))
        LazyRow(
            contentPadding = PaddingValues(horizontal = Dimens.pageHorizontal),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            motionItemsIndexed(
                items = items,
                key = { index, item ->
                    mediaLazyItemKey("library-history:${serverId.orEmpty()}", index, item.id)
                },
            ) { index, item ->
                val place = libraryRailPlace(LIBRARY_HISTORY_PLACE, ids, index)
                PlaybackHistoryCard(
                    baseUrl = baseUrl,
                    accessToken = accessToken,
                    item = item,
                    sharedKey = libraryHomeSharedKey(serverId, place, item.id, openedCopy),
                    detailKey = MediaSharedElementKey(serverId, item.id),
                    onOpen = { onOpen(place, item) },
                    liftMenu = { liftMenu(item) },
                )
            }
        }
    }
}

/**
 * One 播放记录 card. Both a tap and the lifted card open its detail page; the page's play
 * action retains the server's resume position. Explicit playback stays in the lifted menu.
 */
@Composable
private fun PlaybackHistoryCard(
    baseUrl: String,
    accessToken: String,
    item: MediaItem,
    /** This card's own key; the detail page's only while it is the copy last opened. */
    sharedKey: MediaSharedElementKey,
    /** The detail page's key, noted for 跟手返回 before [onOpen] makes this the opened copy. */
    detailKey: MediaSharedElementKey,
    onOpen: () -> Unit,
    liftMenu: () -> LiftMenu,
) {
    val accent = LocalAccentColors.current.accent
    val backdropUrl = EmbyImages.backdrop(baseUrl, item, maxWidth = 640, accessToken = accessToken)
    val posterUrl = EmbyImages.poster(baseUrl, item, accessToken = accessToken)
    val primaryUrl = EmbyImages.primary(baseUrl, item.id, tag = null, maxHeight = 450, accessToken = accessToken)
    val artworkUrls =
        remember(backdropUrl, posterUrl, primaryUrl) {
            listOfNotNull(backdropUrl, posterUrl, primaryUrl).filter(String::isNotBlank).distinct()
        }
    val open = liftedCardOpen(detailKey, onOpen)
    val artwork = remember { LiftAnchor() }
    val progressFraction = item.playedPercentage?.let { (it / 100.0).toFloat().coerceIn(0f, 1f) }
    val progressMeta =
        remember(item.subtitle, item.runtimeMinutes, item.playedPercentage, item.year) {
            val remainingMinutes =
                item.runtimeMinutes?.takeIf { it > 0 }?.let { total ->
                    val pct = item.playedPercentage?.coerceIn(0.0, 100.0) ?: return@let null
                    ((total * (100.0 - pct)) / 100.0).toInt().coerceAtLeast(1)
                }
            val episodePart = item.subtitle?.trim()?.takeIf { it.isNotEmpty() && it != item.year?.toString() }
            val progressPart =
                when {
                    remainingMinutes != null -> "剩余 $remainingMinutes 分钟"
                    progressFraction != null && progressFraction > 0f -> "已看 ${(progressFraction * 100).toInt()}%"
                    else -> item.year?.toString()
                }
            listOfNotNull(episodePart, progressPart).joinToString(" · ").takeIf { it.isNotEmpty() }
        }

    Box(
        Modifier
            .width(MediaSizing.landscapeCardWidth)
            .height(MediaSizing.landscapeCardHeight)
            .liftable(menu = { liftMenu().withArtwork(artworkUrls) }, anchor = artwork, onOpen = open)
            .pressable(onClickLabel = "查看 ${item.title} 详情", onClick = open)
            .clip(AppShapes.thumb)
            .border(1.dp, Color.White.copy(alpha = 0.14f), AppShapes.thumb)
            .liftAnchor(artwork),
    ) {
        Poster(
            url = backdropUrl,
            fallbackUrl = posterUrl,
            fallbackUrls = listOfNotNull(primaryUrl),
            rating = item.communityRating,
            progress = null,
            played = item.played,
            unplayedCount = item.unplayedCount,
            blurHash = if (backdropUrl != null) item.backdropBlurHash else item.posterBlurHash,
            contentDescription = item.title,
            sharedTransitionKey = sharedKey,
            modifier = Modifier.fillMaxSize(),
        )
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(74.dp)
                .background(
                    androidx.compose.ui.graphics.Brush.verticalGradient(
                        0f to Color.Transparent,
                        0.42f to PlayerSurfaceColors.Scrim.copy(alpha = 0.67f),
                        1f to PlayerSurfaceColors.Scrim.copy(alpha = 0.92f),
                    ),
                ),
        )
        Column(
            Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .padding(horizontal = 11.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                text = item.title,
                style = AppTypography.body.strong,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (progressMeta != null) {
                Text(
                    text = progressMeta,
                    style = AppTypography.caption.regular,
                    color = Color.White.copy(alpha = 0.78f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (progressFraction != null && progressFraction > 0f) {
                Spacer(Modifier.height(2.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.22f)),
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth(progressFraction.coerceIn(0.04f, 1f))
                            .height(3.dp)
                            .clip(CircleShape)
                            .background(accent),
                    )
                }
            }
        }
    }
}

/**
 * Category block — a 15sp header with `全部`, over a 104×150 poster rail with
 * title/year below each artwork.
 */
@Composable
private fun CategorySection(
    baseUrl: String,
    accessToken: String,
    serverId: String?,
    row: HomeRow,
    onSeeAll: () -> Unit,
    /** The copy of a title last opened from this page; see [libraryHomeSharedKey]. */
    openedCopy: String?,
    onOpen: (place: String, item: MediaItem) -> Unit,
    liftMenu: (MediaItem) -> LiftMenu,
) {
    val ids = remember(row.items) { row.items.map { it.id } }
    Column {
        SectionHeader(
            row.title,
            Modifier.padding(horizontal = Dimens.pageHorizontal),
            titleModifier = Modifier.libraryHeading(serverId, row.libraryId),
            actionLabel = "全部",
            onAction = onSeeAll,
        )
        if (row.loadFailed) {
            Text(
                text = "暂时无法加载，点击“全部”查看或下拉重试",
                style = AppTypography.caption.regular,
                color = LocalPalette.current.sub,
                modifier = Modifier.padding(horizontal = Dimens.pageHorizontal),
            )
        }
        LazyRow(
            contentPadding = PaddingValues(horizontal = Dimens.pageHorizontal),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            motionItemsIndexed(
                items = row.items,
                key = { index, item ->
                    mediaLazyItemKey(
                        "library-category:${serverId.orEmpty()}:${row.libraryId}",
                        index,
                        item.id,
                    )
                },
            ) { index, item ->
                val place = libraryRailPlace("$LIBRARY_SHELF_PLACE:${row.libraryId}", ids, index)
                CaptionedPoster(
                    url = EmbyImages.poster(baseUrl, item, accessToken = accessToken),
                    blurHash = item.posterBlurHash,
                    title = item.title,
                    rating = item.communityRating,
                    year = item.year?.toString(),
                    progress = item.playedPercentage?.let { (it / 100.0).toFloat() },
                    played = item.played,
                    unplayedCount = item.unplayedCount,
                    // A shared-element key has to be unique within a screen; scope it to this rail
                    // and give the tapped copy the detail key ([libraryHomeSharedKey]).
                    onClick = sharedMediaOnClick(MediaSharedElementKey(serverId, item.id)) { onOpen(place, item) },
                    liftMenu = { liftMenu(item) },
                    sharedTransitionKey = libraryHomeSharedKey(serverId, place, item.id, openedCopy),
                    modifier = Modifier.width(PosterWidth),
                )
            }
        }
    }
}

/**
 * Loading skeleton: a title bar then three poster-and-caption placeholders, sized to the
 * rail it becomes ([PosterWidth]) so the content does not jump a few dp sideways once
 * the real rows arrive.
 */
@Composable
private fun SkeletonRow() {
    SkeletonRail(
        modifier = Modifier.padding(horizontal = Dimens.pageHorizontal),
        posterWidth = PosterWidth,
    )
}

/** Shared poster tile with title/year below, reused by the library grid. */
@Composable
internal fun PosterCard(
    baseUrl: String,
    accessToken: String,
    serverId: String?,
    item: MediaItem,
    showProgress: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    /** The poster's 浮起菜单; see [com.yfuse.core.designsystem.liftable]. */
    liftMenu: (() -> LiftMenu)? = null,
) {
    CaptionedPoster(
        url = EmbyImages.poster(baseUrl, item, accessToken = accessToken),
        blurHash = item.posterBlurHash,
        liftMenu = liftMenu,
        title = item.title,
        rating = item.communityRating,
        year = item.year?.toString(),
        progress = if (showProgress) item.playedPercentage?.let { (it / 100.0).toFloat() } else null,
        played = item.played,
        unplayedCount = item.unplayedCount,
        onClick = onClick,
        sharedTransitionKey = MediaSharedElementKey(serverId, item.id),
        modifier = modifier.fillMaxWidth(),
    )
}

/**
 * The skeleton arrival, with the cold-start wave layered in. While the wave runs it replaces the
 * row-by-row skeleton lift for this one appearance; both at once would move every row twice.
 */
@Composable
private fun LibraryArrivalScope(
    loading: Boolean,
    wave: LaunchWaveState,
    content: @Composable () -> Unit,
) {
    SkeletonArrivalScope(loading) {
        val skeletonArrival = LocalSkeletonArrival.current.takeUnless { wave.animating }
        CompositionLocalProvider(
            // Only while it runs. Once it has settled, every row and picture on the page kept a
            // position callback and a layer of its own that no longer did anything.
            LocalLaunchWave provides wave.takeIf { it.animating },
            LocalSkeletonArrival provides skeletonArrival,
            content = content,
        )
    }
}

/**
 * A page section that rises, sinks and settles as one row when the cold-start wave reaches it.
 * The hero is not one of these: a full-bleed picture that moved would open a gap under the status
 * bar, so it sways inside its own frame instead (see [HeroCarousel]).
 */
private fun LazyListScope.waveItem(
    key: Any?,
    contentType: Any? = null,
    topSpacing: Dp = Dimens.sectionGap,
    content: @Composable LazyItemScope.() -> Unit,
) {
    motionItem(key = key, contentType = contentType) {
        val itemScope = this
        Box(Modifier.padding(top = topSpacing).launchWaveItem()) { itemScope.content() }
    }
}

internal fun recentLibraryHistory(rows: List<PlaybackHistoryRow>): List<PlaybackHistoryRow> = rows.take(12)

@Composable
private fun RecentHistoryShelf(
    component: LibraryHomeComponent,
    rows: List<PlaybackHistoryRow>,
) {
    val history = component.history
    val visible = LocalRouteVisible.current
    val state = history.listState
    DisposableEffect(history) {
        onDispose { history.updateVisibleRows(emptyList()) }
    }
    LaunchedEffect(history, rows, visible) {
        if (visible) {
            snapshotFlow { state.layoutInfo.visibleItemsInfo.mapNotNull { it.key as? String } }
                .distinctUntilChanged()
                .collect { history.updateVisibleRows(playbackHistoryLoadWindow(rows, it)) }
        } else {
            history.updateVisibleRows(emptyList())
        }
    }
    Column {
        SectionHeader("观看记录", Modifier.padding(horizontal = Dimens.pageHorizontal), "全部", component.onOpenHistory)
        LazyRow(
            state = state,
            contentPadding = PaddingValues(horizontal = Dimens.pageHorizontal),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            motionItems(rows, key = { it.entry.identity }) { row ->
                PlaybackHistoryGridTile(
                    row = rememberHistoryArtwork(history, row),
                    posterState = history.posterState(row),
                    sharedKey = null,
                    onContinue =
                        if (history.canContinue(row)) {
                            { if (!history.continuePlayback(row)) component.onOpenHistory() }
                        } else {
                            null
                        },
                    onOpen = { if (!history.open(row)) component.onOpenHistory() },
                    modifier = Modifier.width(212.dp),
                    wide = true,
                )
            }
        }
    }
}
