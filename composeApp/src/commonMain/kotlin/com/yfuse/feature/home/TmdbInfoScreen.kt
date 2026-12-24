package com.yfuse.feature.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yfuse.core.designsystem.AnimatedColorContent
import com.yfuse.core.designsystem.AppIcons
import com.yfuse.core.designsystem.AppShapes
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.ArtworkPageTheme
import com.yfuse.core.designsystem.Brand
import com.yfuse.core.designsystem.Dimens
import com.yfuse.core.designsystem.ErrorState
import com.yfuse.core.designsystem.FallbackImage
import com.yfuse.core.designsystem.GlassActionPill
import com.yfuse.core.designsystem.GlassLift
import com.yfuse.core.designsystem.HeroInk
import com.yfuse.core.designsystem.HeroPageFade
import com.yfuse.core.designsystem.InlineLoadingContent
import com.yfuse.core.designsystem.LocalAccentColors
import com.yfuse.core.designsystem.LocalAccessibilityOptions
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.Motion
import com.yfuse.core.designsystem.OrbProgress
import com.yfuse.core.designsystem.PlayerSurfaceColors
import com.yfuse.core.designsystem.Poster
import com.yfuse.core.designsystem.RatingBadges
import com.yfuse.core.designsystem.Shadows
import com.yfuse.core.designsystem.StatusBarIconStyle
import com.yfuse.core.designsystem.artworkPlayButtonColor
import com.yfuse.core.designsystem.contentColorForSurface
import com.yfuse.core.designsystem.fadeIntoPage
import com.yfuse.core.designsystem.glassSelection
import com.yfuse.core.designsystem.heroScrollCollapse
import com.yfuse.core.designsystem.heroTopScrim
import com.yfuse.core.designsystem.liftOverHero
import com.yfuse.core.designsystem.liquidGlass
import com.yfuse.core.designsystem.motionItem
import com.yfuse.core.designsystem.motionItems
import com.yfuse.core.designsystem.motionItemsIndexed
import com.yfuse.core.designsystem.pressable
import com.yfuse.core.designsystem.pressableTarget
import com.yfuse.core.designsystem.rememberAnimatedColorState
import com.yfuse.core.designsystem.rememberArtworkAccentTarget
import com.yfuse.core.designsystem.rememberArtworkPageColor
import com.yfuse.core.designsystem.rememberGlassSelectionStyle
import com.yfuse.core.designsystem.rememberRetainedArtworkPageColor
import com.yfuse.core.designsystem.rememberScrolledPastHero
import com.yfuse.core.designsystem.shadow
import com.yfuse.core.designsystem.solidGlass
import com.yfuse.core.designsystem.themeBackground
import com.yfuse.core.designsystem.waitingPulse
import com.yfuse.core.model.MediaRating
import com.yfuse.core.model.RatingSource
import com.yfuse.core.model.ServerSource
import com.yfuse.core.network.TmdbImages
import com.yfuse.feature.detail.detailTitleColor
import com.yfuse.feature.widgets.WidgetSourceSection
import com.yfuse.core.designsystem.ThemeIcon as Icon
import com.yfuse.core.designsystem.ThemeText as Text

/** Full TMDB detail page; Emby availability only controls the play action. */
@Composable
fun TmdbInfoScreen(component: TmdbInfoComponent) {
    val infoInset = 10.dp
    val infoPosterShape = AppShapes.card.inset(infoInset)
    val state by component.state.collectAsState()
    val following by component.following.collectAsState()
    val detail = state.detail
    val item = detail.item
    val inheritedPalette = LocalPalette.current
    // image.tmdb.org is the primary CDN and media.themoviedb.org the official mirror for
    // when it is unreachable; colour sampling follows whichever candidate is actually shown.
    val heroUrls =
        listOf(
            TmdbImages.backdrop(item.backdropPath),
            TmdbImages.media(item.backdropPath, "w1280"),
            TmdbImages.poster(item.posterPath, "w780"),
            TmdbImages.media(item.posterPath, "w780"),
            TmdbImages.backdrop(component.widgetSourceContext?.media?.backdrop),
            TmdbImages.poster(component.widgetSourceContext?.media?.poster, "w780"),
        )
    val heroUrl = heroUrls.firstOrNull { it != null }
    var resolvedHeroUrl by remember(item.id) { mutableStateOf<String?>(null) }
    val accent =
        rememberArtworkAccentTarget(
            url = resolvedHeroUrl ?: heroUrl,
            fallback = Brand.Primary, // design-system: brand-identity
            darkTheme = inheritedPalette.isDark,
            identity = item.id,
        )

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val heroHeight = maxHeight * 0.34f
        val artworkAspectRatio = maxWidth.value / heroHeight.value.coerceAtLeast(1f)
        val artworkFadeFraction =
            (HeroPageFade.value / heroHeight.value.coerceAtLeast(1f)).coerceIn(0.02f, 1f)
        val sampledPageColor =
            rememberArtworkPageColor(
                url = resolvedHeroUrl,
                targetAspectRatio = artworkAspectRatio,
                fadeFraction = artworkFadeFraction,
            )
        val retainedPageColor = rememberRetainedArtworkPageColor("tmdb-detail:${item.id}")
        LaunchedEffect(sampledPageColor) {
            sampledPageColor?.let(retainedPageColor::update)
        }
        // RetainedArtworkPageColor already applies the appearance-aware safety envelope.
        // Do not protect it a second time or different posters collapse towards the same grey.
        val pageColor = retainedPageColor.value

        ArtworkPageTheme(
            background = pageColor,
            artworkAccent = accent,
        ) {
            val palette = LocalPalette.current
            val themeAccentState = rememberAnimatedColorState(LocalAccentColors.current.accent)
            val listState = rememberLazyListState()
            val lightPageReached by rememberScrolledPastHero(listState, heroHeight)
            StatusBarIconStyle(darkIcons = lightPageReached && !palette.isDark)
            // Covering the shared app backdrop is only worth a colour this particular poster
            // earned. The flat palette background is the same ground the backdrop already
            // draws, so leaving it unpainted lets the ambient field — and the wallpaper under
            // it — through instead of hiding both behind an opaque slab. [themeBackground]
            // reads its colour in the draw phase, so an appearance change crossfades the page
            // over Motion.THEME_CROSSFADE rather than switching it between two frames, and
            // nothing recomposes for the fade.
            val pageBackground = if (pageColor != null) Modifier.themeBackground(pageColor) else Modifier

            LazyColumn(
                Modifier.fillMaxSize().then(pageBackground),
                state = listState,
                contentPadding = PaddingValues(bottom = Dimens.contentBottom),
            ) {
                motionItem {
                    Box(Modifier.fillMaxWidth().height(heroHeight).heroScrollCollapse(listState, heroHeight)) {
                        FallbackImage(
                            urls = heroUrls,
                            contentDescription = item.title,
                            onResolvedUrl = { resolvedHeroUrl = it },
                            modifier = Modifier.fillMaxSize().fadeIntoPage(),
                        )
                        Box(Modifier.fillMaxSize().background(heroTopScrim()))
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(140.dp)
                                .align(Alignment.BottomCenter)
                                .background(
                                    androidx.compose.ui.graphics.Brush.verticalGradient(
                                        listOf(
                                            Color.Transparent,
                                            (pageColor ?: palette.background).copy(alpha = 0.72f),
                                            pageColor ?: palette.background,
                                        ),
                                    ),
                                ),
                        )
                    }
                }

                motionItem {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .liftOverHero(64.dp)
                            .padding(
                                start = Dimens.pageHorizontal,
                                top = 0.dp,
                                end = Dimens.pageHorizontal,
                                bottom = 12.dp,
                            ),
                        verticalArrangement = Arrangement.spacedBy(Dimens.space.lg),
                    ) {
                        // Open cinema header over the hero gradient instead of a heavy opaque box.
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(Dimens.space.lg),
                            verticalAlignment = Alignment.Bottom,
                        ) {
                            Poster(
                                url = TmdbImages.poster(item.posterPath),
                                shape = infoPosterShape,
                                rating = item.rating,
                                fallbackUrls =
                                    listOfNotNull(
                                        TmdbImages.media(item.posterPath),
                                        TmdbImages.backdrop(item.backdropPath, "w780"),
                                        TmdbImages.media(item.backdropPath, "w780"),
                                        TmdbImages.poster(component.widgetSourceContext?.media?.poster),
                                        TmdbImages.backdrop(component.widgetSourceContext?.media?.backdrop, "w780"),
                                    ),
                                modifier =
                                    Modifier
                                        .width(84.dp)
                                        .height(120.dp)
                                        .shadow(Shadows.detailPoster, infoPosterShape)
                                        .border(Dimens.hairline, Color.White.copy(alpha = 0.24f), infoPosterShape),
                            )
                            Column(
                                Modifier.weight(1f).padding(bottom = 2.dp),
                                verticalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                RatingBadges(listOfNotNull(item.rating?.let { MediaRating(RatingSource.Tmdb, it) }))
                                Text(
                                    item.title,
                                    style = AppTypography.section.strong,
                                    color = detailTitleColor(accent, palette.background),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    listOfNotNull(
                                        detail.genres.firstOrNull(),
                                        item.year,
                                        detail.runtimeMinutes?.let { "$it 分钟" },
                                        detail.numberOfSeasons?.let { "$it 季" },
                                    ).joinToString(" · "),
                                    style = AppTypography.caption.regular,
                                    color = palette.sub,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }

                        if (item.canLookupLibrarySources()) {
                            val playColor =
                                remember(accent, palette) {
                                    artworkPlayButtonColor(
                                        accent,
                                        palette.card2.compositeOver(palette.background),
                                        palette.isDark,
                                    )
                                }
                            AnimatedColorContent(rememberAnimatedColorState(playColor)) { fill ->
                                TmdbPlayDock(
                                    playable = state.playable,
                                    resolving = state.resolvingPlay,
                                    sourcesLoading = state.sourcesLoading,
                                    sourcesError = state.sourcesError,
                                    accent = fill,
                                    onPlay = component::play,
                                    onRetrySources = component::retrySources,
                                )
                            }
                        }

                        if (item.id > 0) {
                            val personal =
                                remember {
                                    org.koin.core.context.GlobalContext
                                        .get()
                                        .get<com.yfuse.core.personal.PersonalLibraryRepository>()
                                }
                            val personalState by personal.state.collectAsState()
                            val personalMedia =
                                remember(item) {
                                    com.yfuse.core.personal.PersonalMediaRef(
                                        mediaKey = "tmdb:${item.id}",
                                        title = item.title,
                                        mediaType = if (item.mediaType == "tv") "Series" else "Movie",
                                        tmdbId = item.id,
                                        year = item.year?.toIntOrNull(),
                                        posterPath = item.posterPath,
                                    )
                                }
                            val favorite = personalState.favorites.any { it.media.identity == personalMedia.identity }
                            val wanted = personalState.watchLater.any { it.media.identity == personalMedia.identity }
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(Dimens.space.md),
                            ) {
                                TmdbPersonalActionPill(
                                    label = if (favorite) "已收藏" else "收藏",
                                    icon = if (favorite) AppIcons.StarFilled else AppIcons.Star,
                                    active = favorite,
                                    onClick = { personal.setFavorite(personalMedia, !favorite) },
                                    modifier = Modifier.weight(1f),
                                )
                                TmdbPersonalActionPill(
                                    label = if (wanted) "已在想看" else "想看",
                                    icon = if (wanted) AppIcons.Check else AppIcons.WatchCalendar,
                                    active = wanted,
                                    onClick = { personal.setWatchLater(personalMedia, !wanted) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            personalState.error?.let {
                                Text(it, style = AppTypography.caption.regular, color = palette.error)
                            }
                        }
                        component.widgetSourceContext?.let { WidgetSourceSection(it) }

                        if (item.id > 0 && item.mediaType == "tv") {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .pressableTarget(
                                        AppShapes.card,
                                        onClickLabel = if (following) "取消追剧" else "加入追剧",
                                        onClick = component::toggleFollow,
                                    ).solidGlass(
                                        shape = AppShapes.card,
                                        fill = palette.card2,
                                        border = palette.border,
                                    ).padding(horizontal = Dimens.space.lg, vertical = 12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        if (following) "已加入追剧" else "加入追剧",
                                        style = AppTypography.body.strong,
                                        color = palette.text,
                                    )
                                    Text(
                                        if (following) {
                                            "会出现在追剧中心，可继续设置提醒"
                                        } else {
                                            "无需先加入媒体库，也能跟踪播出排期"
                                        },
                                        style = AppTypography.caption.regular,
                                        color = palette.sub2,
                                    )
                                }
                                AnimatedColorContent(themeAccentState) { themeAccent ->
                                    Icon(
                                        if (following) AppIcons.Check else AppIcons.Add,
                                        contentDescription = null,
                                        tint = themeAccent,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        }

                        if (state.sources.any {
                                it.reachable && it.source != null && it.itemId != null
                            }
                        ) {
                            AnimatedColorContent(themeAccentState) { themeAccent ->
                                TmdbSourceStrip(
                                    sources = state.sources,
                                    accent = themeAccent,
                                    onSelect = component::playSource,
                                )
                            }
                        }

                        state.error?.let { error ->
                            Text(
                                error,
                                style = AppTypography.body.strong,
                                color = palette.error,
                                textAlign = TextAlign.Center,
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .pressable(onClickLabel = "关闭错误提示", onClick = component::dismissError)
                                        .solidGlass(AppShapes.card)
                                        .padding(12.dp),
                            )
                        }

                        if (!detail.tagline.isNullOrBlank()) {
                            Text(
                                "“${detail.tagline}”",
                                style = AppTypography.body.medium.copy(lineHeight = 20.sp),
                                fontStyle = FontStyle.Italic,
                                color = palette.sub,
                            )
                        }

                        if (!item.overview.isNullOrBlank()) {
                            Column(verticalArrangement = Arrangement.spacedBy(Dimens.space.sm)) {
                                Text("剧情简介", style = AppTypography.section.strong, color = palette.text)
                                Text(
                                    item.overview,
                                    style = AppTypography.body.reading,
                                    color = palette.text,
                                )
                            }
                        }

                        if (detail.genres.isNotEmpty()) {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(Dimens.space.sm)) {
                                motionItems(detail.genres, key = { it }) { genre ->
                                    Text(
                                        genre,
                                        style = AppTypography.body.strong,
                                        color = palette.sub,
                                        modifier =
                                            Modifier
                                                .solidGlass(AppShapes.thumb)
                                                .padding(horizontal = 11.dp, vertical = 7.dp),
                                    )
                                }
                            }
                        }

                        if (detail.cast.isNotEmpty()) {
                            Column(verticalArrangement = Arrangement.spacedBy(Dimens.space.md)) {
                                Text("演职人员", style = AppTypography.section.strong, color = palette.text)
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(Dimens.space.lg)) {
                                    motionItemsIndexed(detail.cast, key = {
                                            index,
                                            person,
                                        ->
                                        "cast-${person.id}-$index"
                                    }) { _, person ->
                                        Column(
                                            Modifier.width(70.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                        ) {
                                            FallbackImage(
                                                urls =
                                                    listOf(
                                                        TmdbImages.poster(person.profilePath, "w185"),
                                                        TmdbImages.media(person.profilePath, "w185"),
                                                    ),
                                                contentDescription = person.name,
                                                modifier =
                                                    Modifier
                                                        .size(58.dp)
                                                        .clip(CircleShape)
                                                        .background(palette.card)
                                                        .border(
                                                            1.dp,
                                                            palette.border,
                                                            CircleShape,
                                                        ),
                                            )
                                            Spacer(Modifier.height(Dimens.space.sm))
                                            Text(
                                                person.name,
                                                style = AppTypography.body.strong,
                                                color = palette.text,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            person.role?.let {
                                                Text(
                                                    it,
                                                    style = AppTypography.caption.regular,
                                                    color = palette.sub2,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // Cast and genres arrive before the rest of the TMDB payload, so this
                        // row appears below content that is already on screen. It fades and
                        // expands into place instead of being inserted between two frames.
                        val loadingReveal =
                            if (LocalAccessibilityOptions.current.reduceMotion) 0 else Motion.STANDARD
                        AnimatedVisibility(
                            visible = state.loading,
                            enter =
                                fadeIn(tween(loadingReveal, easing = Motion.Curve)) +
                                    expandVertically(tween(loadingReveal, easing = Motion.Curve)),
                            exit =
                                fadeOut(tween(loadingReveal, easing = Motion.Curve)) +
                                    shrinkVertically(tween(loadingReveal, easing = Motion.Curve)),
                        ) {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.Center,
                            ) {
                                AnimatedColorContent(themeAccentState) { themeAccent ->
                                    OrbProgress(size = 18.dp, color = themeAccent)
                                }
                            }
                        }

                        state.detailError?.let { detailError ->
                            ErrorState(
                                message = detailError,
                                onRetry = component::retryDetail,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }

            // Pinned top bar: floating glass back key over hero, transitioning to a blurred bar with title on scroll.
            if (lightPageReached) {
                com.yfuse.core.designsystem.GlassProgressiveBlur(
                    edge = com.yfuse.core.designsystem.GlassEdge.Top,
                    backdrop = null,
                    modifier = Modifier.align(Alignment.TopCenter),
                    size =
                        androidx.compose.foundation.layout.WindowInsets.statusBars
                            .asPaddingValues()
                            .calculateTopPadding() +
                            58.dp,
                    scrimColor = pageColor ?: palette.background,
                )
            }
            Row(
                Modifier
                    .align(Alignment.TopStart)
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 18.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(Dimens.space.md),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    AppIcons.ChevronLeft,
                    contentDescription = "返回",
                    tint = if (lightPageReached) palette.text else Color.White,
                    modifier =
                        Modifier
                            .pressableTarget(CircleShape, onClickLabel = "返回上一页", onClick = component.onBack)
                            .size(38.dp)
                            .shadow(GlassLift.control, CircleShape)
                            .liquidGlass(
                                shape = CircleShape,
                                fill =
                                    if (lightPageReached) {
                                        palette.card2
                                    } else {
                                        PlayerSurfaceColors.HeroFill.copy(
                                            alpha = 0.34f,
                                        )
                                    },
                                border = if (lightPageReached) palette.border else Color.White.copy(alpha = 0.34f),
                                over = if (lightPageReached) palette.background else HeroInk,
                                sheen = 0.62f,
                            ).padding(10.dp),
                )
                AnimatedVisibility(
                    visible = lightPageReached,
                    enter = fadeIn(tween(Motion.STANDARD, easing = Motion.Curve)),
                    exit = fadeOut(tween(Motion.STANDARD, easing = Motion.Curve)),
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        item.title,
                        style = AppTypography.section.strong,
                        color = palette.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun TmdbSourceStrip(
    sources: List<ServerSource>,
    accent: Color,
    onSelect: (serverId: String, itemId: String) -> Unit,
) {
    val palette = LocalPalette.current
    val selection = rememberGlassSelectionStyle(accent)
    val availableSources =
        remember(sources) {
            sources.filter { it.reachable && it.source != null && it.itemId != null }
        }
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(Dimens.space.md),
    ) {
        motionItemsIndexed(
            availableSources,
            key = { index, entry -> "tmdb-source-${entry.serverId}-${entry.itemId}-$index" },
        ) { _, entry ->
            Row(
                Modifier
                    .width(168.dp)
                    .heightIn(min = 52.dp)
                    .pressable(focusShape = AppShapes.thumb) {
                        entry.itemId?.let { onSelect(entry.serverId, it) }
                    }.then(
                        if (entry.isCurrent) {
                            Modifier.glassSelection(AppShapes.thumb, selection)
                        } else {
                            Modifier.solidGlass(AppShapes.thumb, palette.card2, palette.border)
                        },
                    ).padding(horizontal = Dimens.space.md, vertical = 7.dp),
                horizontalArrangement = Arrangement.spacedBy(Dimens.space.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        entry.serverName,
                        style = AppTypography.body.strong,
                        color = if (entry.isCurrent) selection.contentColor else palette.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        listOfNotNull(entry.source?.bitrate, entry.source?.size)
                            .joinToString(" · ")
                            .ifBlank { "资源信息读取中" },
                        style = AppTypography.caption.medium,
                        color = palette.sub2,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (entry.isCurrent) {
                    Icon(
                        AppIcons.Check,
                        contentDescription = "当前片源",
                        tint = selection.contentColor,
                        modifier = Modifier.size(16.dp),
                    )
                } else {
                    Spacer(Modifier.width(Dimens.space.lg))
                }
            }
        }
    }
}

@Composable
private fun TmdbPersonalActionPill(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    GlassActionPill(
        label = label,
        icon = icon,
        prominent = active,
        onClick = onClick,
        modifier = modifier,
    )
}

@Composable
private fun TmdbPlayDock(
    playable: Boolean,
    resolving: Boolean,
    sourcesLoading: Boolean,
    sourcesError: String?,
    accent: Color,
    onPlay: () -> Unit,
    onRetrySources: () -> Unit,
) {
    val palette = LocalPalette.current
    if (playable) {
        val blendedFill =
            androidx.compose.ui.graphics
                .lerp(
                    accent,
                    if (palette.isDark) Color(0xFF141822) else Color.White,
                    if (palette.isDark) 0.16f else 0.12f,
                ).copy(alpha = if (palette.isDark) 0.88f else 0.92f)
        val ink = contentColorForSurface(blendedFill.compositeOver(palette.background))
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .pressable(enabled = !resolving, focusShape = CircleShape, onClickLabel = "立即播放", onClick = onPlay)
                .shadow(GlassLift.control, CircleShape)
                .liquidGlass(
                    shape = CircleShape,
                    fill = blendedFill,
                    border = ink.copy(alpha = if (palette.isDark) 0.28f else 0.32f),
                    over = palette.background,
                    sheen = 0.56f,
                ).waitingPulse(active = resolving, shape = CircleShape, color = ink)
                .padding(start = Dimens.space.md, end = 20.dp, top = 7.dp, bottom = 7.dp),
            horizontalArrangement = Arrangement.spacedBy(Dimens.space.md, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(ink.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                InlineLoadingContent(loading = resolving, slotSize = 15.dp, color = ink) {
                    Icon(AppIcons.Play, null, tint = ink, modifier = Modifier.size(14.dp))
                }
            }
            Text("立即播放", style = AppTypography.body.strong, color = ink)
        }
    } else {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 50.dp)
                .solidGlass(
                    shape = CircleShape,
                    fill = palette.card2,
                    border = palette.border,
                ).padding(horizontal = Dimens.space.lg, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Dimens.space.md),
        ) {
            if (sourcesLoading) OrbProgress(Modifier.size(18.dp), color = LocalAccentColors.current.accent)
            Text(
                when {
                    sourcesLoading -> "正在查找媒体库资源…"
                    sourcesError != null -> "部分服务器暂未响应，可重新查找资源。"
                    else -> "暂未匹配到媒体库资源"
                },
                Modifier.weight(1f),
                style = AppTypography.body.medium,
                color = palette.sub2,
            )
            if (!sourcesLoading) {
                Text(
                    "重新查找",
                    style = AppTypography.body.strong,
                    color = LocalAccentColors.current.accent,
                    modifier =
                        Modifier
                            .pressable(
                                focusShape = CircleShape,
                                onClickLabel = "在片库中重新查找",
                                onClick = onRetrySources,
                            ).padding(horizontal = 8.dp, vertical = 12.dp),
                )
            }
        }
    }
}
