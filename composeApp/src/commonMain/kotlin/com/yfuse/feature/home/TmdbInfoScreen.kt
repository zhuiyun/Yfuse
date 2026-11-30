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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import com.yfuse.core.designsystem.GlassLift
import com.yfuse.core.designsystem.HeroInk
import com.yfuse.core.designsystem.HeroPageFade
import com.yfuse.core.designsystem.InlineLoadingContent
import com.yfuse.core.designsystem.LocalAccentColors
import com.yfuse.core.designsystem.LocalAccessibilityOptions
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.Motion
import com.yfuse.core.designsystem.OrbProgress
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
import com.yfuse.feature.widgets.WidgetRetryButton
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
            Box(Modifier.fillMaxSize().then(pageBackground))

            LazyColumn(
                Modifier.fillMaxSize().then(pageBackground),
                state = listState,
                contentPadding = PaddingValues(bottom = Dimens.contentBottom),
            ) {
                motionItem {
                    // The 影视详情页 and 媒体库 heroes both recede as the page scrolls over them;
                    // this one stayed rigid until it was clipped away at the top of the list.
                    Box(Modifier.fillMaxWidth().height(heroHeight).heroScrollCollapse(listState, heroHeight)) {
                        FallbackImage(
                            urls = heroUrls,
                            contentDescription = item.title,
                            onResolvedUrl = { resolvedHeroUrl = it },
                            modifier = Modifier.fillMaxSize().fadeIntoPage(),
                        )
                        Box(Modifier.fillMaxSize().background(heroTopScrim()))
                        Icon(
                            AppIcons.ChevronLeft,
                            contentDescription = "返回",
                            tint = Color.White,
                            modifier =
                                Modifier
                                    .align(Alignment.TopStart)
                                    .statusBarsPadding()
                                    .padding(start = 18.dp, top = 12.dp)
                                    .pressableTarget(CircleShape, onClickLabel = "返回上一页", onClick = component.onBack)
                                    .size(38.dp)
                                    .shadow(GlassLift.control, CircleShape)
                                    .liquidGlass(
                                        shape = CircleShape,
                                        fill = Color(0xFF11151F).copy(alpha = 0.30f),
                                        border = Color.White.copy(alpha = 0.34f),
                                        over = HeroInk,
                                        sheen = 0.82f,
                                    ).padding(10.dp),
                        )
                    }
                }

                motionItem {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .liftOverHero(46.dp)
                            .padding(
                                start = Dimens.pageHorizontal,
                                top = 0.dp,
                                end = Dimens.pageHorizontal,
                                bottom = 12.dp,
                            ),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .shadow(Shadows.sheet, AppShapes.card)
                                .clip(AppShapes.card)
                                .background(palette.card2)
                                .border(Dimens.hairline, palette.border, AppShapes.card)
                                .padding(infoInset),
                        ) {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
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
                                            .width(78.dp)
                                            .height(110.dp)
                                            .shadow(Shadows.detailPoster, infoPosterShape)
                                            .border(2.dp, palette.border, infoPosterShape),
                                )
                                Column(Modifier.weight(1f)) {
                                    RatingBadges(listOfNotNull(item.rating?.let { MediaRating(RatingSource.Tmdb, it) }))
                                    Text(
                                        item.title,
                                        style = AppTypography.section.strong,
                                        color = palette.text,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Spacer(Modifier.height(5.dp))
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
                            com.yfuse.feature.library.LibraryAction(
                                if (favorite) "已加入 Yfuse 收藏 · 移除" else "加入 Yfuse 收藏",
                            ) {
                                personal.setFavorite(personalMedia, !favorite)
                            }
                            val wanted = personalState.watchLater.any { it.media.identity == personalMedia.identity }
                            com.yfuse.feature.library.LibraryAction(
                                if (wanted) "已加入 Yfuse 想看 · 移除" else "加入 Yfuse 想看",
                            ) {
                                personal.setWatchLater(personalMedia, !wanted)
                            }
                            personalState.error?.let { Text(it, style = AppTypography.caption.regular) }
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
                                    ).padding(horizontal = 14.dp, vertical = 12.dp),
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
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("剧情简介", style = AppTypography.section.strong, color = palette.text)
                                Text(
                                    item.overview,
                                    style = AppTypography.body.reading,
                                    color = palette.body,
                                )
                            }
                        }

                        if (detail.genres.isNotEmpty()) {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text("演职人员", style = AppTypography.section.strong, color = palette.text)
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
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
                                            Spacer(Modifier.height(6.dp))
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
        horizontalArrangement = Arrangement.spacedBy(10.dp),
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
                    ).padding(horizontal = 10.dp, vertical = 7.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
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
                    Spacer(Modifier.width(16.dp))
                }
            }
        }
    }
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
    val inset = 7.dp
    val buttonShape = AppShapes.card.inset(inset)
    Box(
        Modifier
            .fillMaxWidth()
            .solidGlass(
                shape = AppShapes.card,
                fill = palette.card2,
                border = palette.border,
            ).padding(inset),
    ) {
        if (playable) {
            val ink = contentColorForSurface(accent)
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .pressable(enabled = !resolving, focusShape = buttonShape, onClick = onPlay)
                    .clip(buttonShape)
                    .background(accent)
                    .waitingPulse(active = resolving, shape = buttonShape, color = ink)
                    .border(1.dp, ink.copy(alpha = 0.24f), buttonShape)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                InlineLoadingContent(loading = resolving, slotSize = 15.dp, color = ink) {
                    Icon(AppIcons.Play, null, tint = ink, modifier = Modifier.size(14.dp))
                }
                Spacer(Modifier.width(8.dp))
                Text("立即播放", style = AppTypography.body.strong, color = ink)
            }
        } else {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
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
                if (sourcesError != null) WidgetRetryButton(onRetrySources, busy = sourcesLoading)
            }
        }
    }
}
