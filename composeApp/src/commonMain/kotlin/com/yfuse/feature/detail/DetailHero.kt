package com.yfuse.feature.detail

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.AppIcons
import com.yfuse.core.designsystem.AppShapes
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.BackdropState
import com.yfuse.core.designsystem.Dimens
import com.yfuse.core.designsystem.FallbackImage
import com.yfuse.core.designsystem.HeroInk
import com.yfuse.core.designsystem.HeroPageFade
import com.yfuse.core.designsystem.HeroTextShadow
import com.yfuse.core.designsystem.InlineLoadingContent
import com.yfuse.core.designsystem.LiftMenu
import com.yfuse.core.designsystem.LightPalette
import com.yfuse.core.designsystem.LocalAccentColors
import com.yfuse.core.designsystem.LocalAccessibilityOptions
import com.yfuse.core.designsystem.LocalBadgePack
import com.yfuse.core.designsystem.LocalMediaSpecBadgesVisible
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.MediaSharedElementKey
import com.yfuse.core.designsystem.Motion
import com.yfuse.core.designsystem.PlayerSurfaceColors
import com.yfuse.core.designsystem.PressFeedback
import com.yfuse.core.designsystem.RatingBadges
import com.yfuse.core.designsystem.ResolvedMediaSpecBadgeIcon
import com.yfuse.core.designsystem.backdropBlur
import com.yfuse.core.designsystem.calmMotion
import com.yfuse.core.designsystem.cssLinearGradient
import com.yfuse.core.designsystem.fadeIntoPage
import com.yfuse.core.designsystem.glassMaterialFor
import com.yfuse.core.designsystem.heroPanelBrush
import com.yfuse.core.designsystem.heroTopScrim
import com.yfuse.core.designsystem.isSharedMediaArtworkActive
import com.yfuse.core.designsystem.liftExpansionTarget
import com.yfuse.core.designsystem.liftable
import com.yfuse.core.designsystem.liquidGlass
import com.yfuse.core.designsystem.oneTakeArrival
import com.yfuse.core.designsystem.playerArtworkSource
import com.yfuse.core.designsystem.pressable
import com.yfuse.core.designsystem.rememberLiftExpansion
import com.yfuse.core.designsystem.rememberOneTakeArrival
import com.yfuse.core.designsystem.rememberTouchTargetFocus
import com.yfuse.core.designsystem.scaledRefraction
import com.yfuse.core.designsystem.sharedMediaArtwork
import com.yfuse.core.designsystem.solidGlass
import com.yfuse.core.designsystem.touchTarget
import com.yfuse.core.designsystem.waitingPulse
import com.yfuse.core.model.BadgeMatchInput
import com.yfuse.core.model.BadgePackMatcher
import com.yfuse.core.model.ImportedBadgePack
import com.yfuse.core.model.MediaDetail
import com.yfuse.core.model.MediaSpecBadge
import com.yfuse.core.model.MediaVersion
import com.yfuse.core.model.ResolvedSpecBadge
import com.yfuse.core.model.SourceInfo
import com.yfuse.core.model.displayRatings
import com.yfuse.core.model.toBadgeMatchInput
import com.yfuse.feature.extras.HeroTrailer
import com.yfuse.core.designsystem.ThemeIcon as Icon
import com.yfuse.core.designsystem.ThemeText as Text

@Composable
internal fun rememberHeroScroll(
    listState: LazyListState,
    heroHeightPx: Float,
    /**
     * How far past the top the list is being dragged, negative-going.
     *
     * `firstVisibleItemScrollOffset` bottoms out at 0 and knows nothing about over-scroll, so
     * on its own it can never describe a pull downward — which is why the hero had no
     * rubber band to ignore in the first place. The over-drag comes from the nested-scroll
     * connection instead; see [rememberOverscrollPull].
     */
    pull: State<Float>,
): State<Float> =
    remember(listState, heroHeightPx, pull) {
        derivedStateOf {
            when {
                listState.firstVisibleItemIndex > 0 -> heroHeightPx
                pull.value > 0f -> -pull.value
                else -> listState.firstVisibleItemScrollOffset.toFloat()
            }
        }
    }

/**
 * Distance the user is currently dragging the list past its top, in pixels.
 *
 * Taken from the scroll the list itself could not consume, damped so the artwork trails the
 * finger rather than matching it — the resistance is what says "this is as far as it goes"
 * without stopping the gesture dead. Released, it returns on the settle spring so the
 * artwork comes home with the same weight it went out with.
 */
@Composable
internal fun rememberOverscrollPull(reduceMotion: Boolean): Pair<State<Float>, NestedScrollConnection> {
    val raw = remember { mutableFloatStateOf(0f) }
    val resistanceDistancePx = with(LocalDensity.current) { OVERSCROLL_RESISTANCE_DISTANCE.toPx() }
    val connection =
        remember(reduceMotion, resistanceDistancePx) {
            object : NestedScrollConnection {
                override fun onPostScroll(
                    consumed: Offset,
                    available: Offset,
                    source: NestedScrollSource,
                ): Offset {
                    if (reduceMotion) return Offset.Zero
                    if (source != NestedScrollSource.UserInput) return Offset.Zero
                    if (available.y <= 0f) return Offset.Zero
                    raw.floatValue +=
                        resistedOverscrollDelta(
                            currentPullPx = raw.floatValue,
                            inputDeltaPx = available.y,
                            resistanceDistancePx = resistanceDistancePx,
                        )
                    // Not consumed: the list's own overscroll effect should still play, and
                    // claiming it here would fight the pull-to-refresh above it.
                    return Offset.Zero
                }

                override suspend fun onPreFling(available: Velocity): Velocity {
                    if (raw.floatValue != 0f) {
                        Animatable(raw.floatValue).animateTo(
                            targetValue = 0f,
                            animationSpec = Motion.overscroll(),
                            initialVelocity = available.y * OVERSCROLL_VELOCITY_TRANSFER,
                        ) {
                            raw.floatValue = value
                        }
                    }
                    return Velocity.Zero
                }
            }
        }
    return remember(raw, connection) { raw to connection }
}

/**
 * Converts finger travel into rubber-band travel. Resistance rises continuously with distance,
 * so a long pull never meets a hard cap and a short pull remains responsive.
 */
internal fun resistedOverscrollDelta(
    currentPullPx: Float,
    inputDeltaPx: Float,
    resistanceDistancePx: Float,
): Float {
    if (inputDeltaPx <= 0f || resistanceDistancePx <= 0f) return 0f
    val distance = currentPullPx.coerceAtLeast(0f) / resistanceDistancePx
    return inputDeltaPx * OVERSCROLL_BASE_RESPONSE / ((1f + distance) * (1f + distance))
}

private val OVERSCROLL_RESISTANCE_DISTANCE = 320.dp
private const val OVERSCROLL_BASE_RESPONSE = 0.56f
private const val OVERSCROLL_VELOCITY_TRANSFER = 0.28f

/** 0 while the artwork owns the top edge, 1 once the glass bar has taken over. */
@Composable
internal fun rememberTopBarProgress(
    listState: LazyListState,
    heroHeightPx: Float,
    density: Density,
    takeoverInset: Dp = 188.dp,
): State<Float> =
    remember(listState, heroHeightPx, density, takeoverInset) {
        val start = (heroHeightPx - with(density) { takeoverInset.toPx() }).coerceAtLeast(1f)
        val span = with(density) { TopBarHeight.toPx() }
        derivedStateOf {
            if (listState.firstVisibleItemIndex > 0) {
                1f
            } else {
                ((listState.firstVisibleItemScrollOffset - start) / span).coerceIn(0f, 1f)
            }
        }
    }

// ---------------------------------------------------------------- chrome

/**
 * Backdrop under [heroScrim]. It lags the list on scroll and grows on over-drag; the
 * back affordance lives in [DetailTopBar] so it survives past the artwork.
 */
@Composable
internal fun Hero(
    urls: List<String?>,
    title: String,
    height: Dp,
    surfaceColor: State<Color>,
    animationKey: String,
    sharedKey: MediaSharedElementKey?,
    scroll: State<Float>,
    onResolvedUrl: (String) -> Unit,
    standInUrls: List<String> = emptyList(),
    continuous: Boolean = false,
    trailerUrls: List<String> = emptyList(),
) {
    val still = LocalAccessibilityOptions.current.reduceMotion || calmMotion()
    val sharedEntrance = isSharedMediaArtworkActive(sharedKey)
    val expansion = rememberLiftExpansion(sharedKey)
    var entered by rememberSaveable(animationKey) {
        mutableStateOf(
            sharedEntrance || still || expansion != null || continuous,
        )
    }
    LaunchedEffect(animationKey) { entered = true }
    val entrance =
        animateFloatAsState(
            targetValue = if (entered) 1f else 0f,
            animationSpec =
                tween(
                    durationMillis = if (still) 0 else Motion.EXPAND,
                    easing = Motion.Curve,
                ),
            label = "heroEntrance",
        )
    val heldByCard = expansion != null && !expansion.landed && !expansion.gaveUp
    Box(
        Modifier
            .fillMaxWidth()
            .height(height)
            // Paint the frame-synchronized animated page surface behind the artwork dissolve so
            // hero and page never diverge during a 500ms dynamic color transition.
            .drawBehind { drawRect(surfaceColor.value) }
            .graphicsLayer {
                val over = (-scroll.value).coerceAtLeast(0f)
                if (over > 0f) {
                    val grow = 1f + over / size.height
                    scaleX = grow
                    scaleY = grow
                    transformOrigin = TransformOrigin(0.5f, 0f)
                } else if (!still) {
                    translationY = scroll.value * 0.35f
                }
            },
    ) {
        Box(Modifier.fillMaxSize().clipToBounds().liftExpansionTarget(expansion)) {
            val imageModifier =
                Modifier
                    .sharedMediaArtwork(sharedKey)
                    .playerArtworkSource(sharedKey, urls)
                    .fillMaxSize()
                    .fadeIntoPage()
                    .graphicsLayer {
                        val scale = 1f + (Motion.DETAIL_HERO_SCALE_FROM - 1f) * (1f - entrance.value)
                        scaleX = scale
                        scaleY = scale
                    }
            if (continuous) {
                CinemaHeroImage(urls, standInUrls, title, imageModifier) { url ->
                    expansion?.heroReady = true
                    onResolvedUrl(url)
                }
            } else {
                FallbackImage(
                    urls = urls,
                    fitNarrow = true,
                    contentDescription = title,
                    progressive = true,
                    alphaOnly = true,
                    revealDurationMillis = if (heldByCard) 0 else Motion.POSTER_FADE,
                    onResolvedUrl = { url ->
                        expansion?.heroReady = true
                        onResolvedUrl(url)
                    },
                    modifier = imageModifier,
                )
            }
            HeroTrailer(trailerUrls, Modifier.fillMaxSize().fadeIntoPage())
            Box(
                Modifier
                    .fillMaxSize()
                    .background(heroTopScrim()),
            )
            // Frame-synchronized smootherstep color bridge matching the animated page ground.
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(HeroPageFade)
                    .drawBehind {
                        drawRect(heroPanelBrush(surfaceColor.value, this, height = HeroPageFade))
                    },
            )
        }
    }
}

/**
 * Collapsing top bar. The back chip is always present — the artwork scrolls away but
 * the affordance does not — and the glass plate, title and play shortcut fade in as
 * the page takes over the top edge (§4.2 顶栏材质切换).
 */
@Composable
internal fun DetailTopBar(
    title: String,
    backdrop: BackdropState,
    progress: State<Float>,
    surfaceColor: Color,
    accent: Color,
    showPlay: Boolean,
    showMore: Boolean,
    solid: Boolean,
    /** 播放 is resolving what it will open; the shortcut waits the way the dock's key does. */
    resolving: Boolean,
    onBack: () -> Unit,
    onPlay: () -> Unit,
    onMore: () -> Unit,
    modifier: Modifier = Modifier,
    /** What holding 更多 lifts for the finger to slide through; null keeps it a plain button. */
    moreMenu: (() -> LiftMenu)? = null,
    /** 投屏 beside 更多, while there is something to cast to; null where this page cannot cast. */
    cast: DetailCast? = null,
) {
    val palette = LocalPalette.current
    val opaqueChrome = LocalAccessibilityOptions.current.opaqueGlass
    val harmonizedPlayBody =
        remember(surfaceColor, accent, palette.isDark) {
            lerp(surfaceColor, primaryActionColor(accent), if (palette.isDark) 0.80f else 0.86f)
        }
    val playBody = if (opaqueChrome) harmonizedPlayBody else harmonizedPlayBody.copy(alpha = 0.84f)
    val playBorder =
        remember(accent, palette.isDark) {
            lerp(Color.White, accent, 0.38f).copy(alpha = if (palette.isDark) 0.24f else 0.32f)
        }
    val playInk = primaryActionContentColor(playBody.compositeOver(surfaceColor))
    val still = LocalAccessibilityOptions.current.reduceMotion || calmMotion()
    // 0.94 was very nearly opaque, and it had to be: with nothing blurred behind it, any
    // less and the poster underneath read straight through the title. Now that §8.1's blur
    // is actually under the plate, the fill can go back to being a fill — this bar was the
    // last chrome in the app still compensating for a missing material with alpha.
    val plateBrush =
        remember(surfaceColor, opaqueChrome) {
            Brush.verticalGradient(
                0f to surfaceColor.copy(alpha = if (opaqueChrome) 1f else 0.82f),
                0.72f to surfaceColor.copy(alpha = if (opaqueChrome) 1f else 0.62f),
                1f to surfaceColor.copy(alpha = 0.0f),
            )
        }
    Box(modifier.fillMaxWidth()) {
        Box(
            Modifier
                .matchParentSize()
                .graphicsLayer { alpha = progress.value }
                // The layer above carries the fade; this only says "not on screen yet", so the
                // page is not blurred under a bar that is still fully transparent.
                .backdropBlur(backdrop, RectangleShape, radius = 20.dp, alpha = { if (progress.value > 0f) 1f else 0f })
                .background(plateBrush),
        )
        Row(
            Modifier
                .statusBarsPadding()
                .fillMaxWidth()
                .height(TopBarHeight)
                .padding(horizontal = Dimens.pageHorizontal),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            DetailTopBarIcon(
                icon = AppIcons.ChevronLeft,
                description = "返回",
                backdrop = backdrop,
                progress = progress,
                surfaceColor = surfaceColor,
                onClick = onBack,
            )
            Text(
                title,
                style = AppTypography.section.strong,
                color = palette.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier =
                    Modifier
                        .weight(1f)
                        .graphicsLayer {
                            val p = progress.value
                            alpha = p
                            if (!still) translationY = (1f - p) * 8.dp.toPx()
                        },
            )
            if (showPlay) {
                val playFocus = rememberTouchTargetFocus(AppShapes.chip)
                Row(
                    Modifier
                        .graphicsLayer {
                            val p = progress.value
                            alpha = p
                            val s = if (still) 1f else 0.92f + 0.08f * p
                            scaleX = s
                            scaleY = s
                            if (!still) translationY = (1f - p) * 6.dp.toPx()
                        }.pressable(
                            focusShape = playFocus,
                            enabled = solid && !resolving,
                            pressedScale = PressFeedback.PRIMARY,
                            lightFeedback = false,
                            onClick = onPlay,
                        ).touchTarget(focus = playFocus)
                        .liquidGlass(
                            shape = AppShapes.chip,
                            fill = playBody,
                            border = playBorder,
                            // It only ever appears once the bar's own plate is opaque.
                            over = surfaceColor,
                            sheen = 0.62f,
                        ).padding(horizontal = 12.dp, vertical = 7.dp),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    InlineLoadingContent(loading = resolving, slotSize = 10.dp, color = playInk) {
                        Icon(AppIcons.Play, null, tint = playInk, modifier = Modifier.size(10.dp))
                    }
                    Text("播放", style = AppTypography.body.strong, color = playInk)
                }
            }
            // 服务器收藏 used to sit here; it is one of the keys under 播放 now, beside 稍后看, 已看
            // and 下载, and the bar keeps only what the whole page needs.
            if (cast != null) {
                // Up over the artwork like 更多, as the Cast guidelines want on any page that can
                // cast: it plays what 播放 would, on the television, without the phone's player.
                // Lit while a cast is live, waiting while one from here is on its way.
                AnimatedVisibility(
                    visible = cast.available,
                    enter = castKeyEnter(still),
                    exit = castKeyExit(still),
                    label = "detailCastKey",
                ) {
                    DetailTopBarIcon(
                        icon = AppIcons.Cast,
                        description = "投屏",
                        backdrop = backdrop,
                        progress = progress,
                        surfaceColor = surfaceColor,
                        onClick = cast::open,
                        stateLabel = cast.stateLabel,
                        lit = accent.takeIf { cast.casting },
                        busy = cast.busy,
                    )
                }
            }
            if (showMore) {
                // Unlike the title and the play shortcut this does not fade in with scroll: once the
                // keys under 播放 have scrolled away it is the route to 下载 / 标记已看 / 一起看, so it
                // has to be reachable from the top of the page as well as the bottom.
                DetailTopBarIcon(
                    icon = AppIcons.More,
                    description = "更多操作",
                    backdrop = backdrop,
                    progress = progress,
                    surfaceColor = surfaceColor,
                    onClick = onMore,
                    liftMenu = moreMenu,
                )
            }
        }
    }
}

/**
 * Both glyph tint and glass colour follow scroll solely in the draw phase. The bar holds no switch
 * since 服务器收藏 moved under 播放: every key here opens something or goes somewhere.
 */
@Composable
private fun DetailTopBarIcon(
    icon: ImageVector,
    description: String,
    backdrop: BackdropState,
    progress: State<Float>,
    surfaceColor: Color,
    onClick: () -> Unit,
    liftMenu: (() -> LiftMenu)? = null,
    /** Read after [description]: what the key's action is doing now. */
    stateLabel: String? = null,
    /**
     * A body of this colour, the play shortcut's, with its ink: something the key started is live
     * (a cast). Over the artwork and over the plate alike, so it does not follow scroll.
     */
    lit: Color? = null,
    /** The waiting pulse: what the key started is on its way. */
    busy: Boolean = false,
) {
    val palette = LocalPalette.current
    val painter = rememberVectorPainter(icon)
    val litBody = lit?.let(::primaryActionColor)
    val litInk = lit?.let(::primaryActionContentColor)
    val heroFill = PlayerSurfaceColors.HeroFill.copy(alpha = 0.28f)
    val heroEdge = Color.White.copy(alpha = 0.34f)
    val material =
        com.yfuse.core.designsystem
            .glassMaterialFor()
    val keyRefraction =
        remember(material) {
            material.scaledRefraction(edgeX = 0.24f, edgeY = 0.24f, baseStrength = 12.dp)
        }
    Canvas(
        Modifier
            .liftable(menu = liftMenu, onOpen = onClick)
            .pressable(focusShape = TopBarKeyFocusShape, onClick = onClick)
            .touchTarget()
            .size(TopBarKeySize)
            // Refract the hero poster while floating over artwork, then hand off cleanly to the
            // collapsed top bar without double-glass stacking.
            .backdropBlur(
                state = backdrop,
                shape = CircleShape,
                radius = 14.dp,
                refraction = keyRefraction,
                alpha = { (1f - progress.value * 2.5f).coerceIn(0f, 1f) },
            ).liquidGlass(
                shape = CircleShape,
                fill = { litBody ?: lerp(heroFill, Color.Transparent, progress.value) },
                border = { if (litBody == null) lerp(heroEdge, Color.Transparent, progress.value) else null },
                over = { lerp(HeroInk, surfaceColor, progress.value) },
                sheen = 0.72f,
            ).waitingPulse(active = busy, shape = CircleShape, color = litInk ?: Color.White)
            .padding(11.dp)
            .semantics {
                contentDescription = description
                if (stateLabel != null) stateDescription = stateLabel
            },
    ) {
        with(painter) {
            val ink = litInk ?: lerp(Color.White, palette.text, progress.value)
            draw(size, colorFilter = ColorFilter.tint(ink))
        }
    }
}

private val TopBarKeySize = 38.dp

/**
 * The top bar key's visible circle, centred in its 48dp target: the focus ring and the press tint
 * outline what is seen, where they drew the control rectangle around the whole target.
 */
private object TopBarKeyFocusShape : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline {
        val diameter = minOf(with(density) { TopBarKeySize.toPx() }, size.width, size.height)
        val left = (size.width - diameter) / 2f
        val top = (size.height - diameter) / 2f
        return Outline.Rounded(
            RoundRect(left, top, left + diameter, top + diameter, CornerRadius(diameter / 2f)),
        )
    }
}

// ---------------------------------------------------------------- information sheet

/**
 * 片名 — centred on the artwork's lower edge, with no plate under it.
 *
 * What this replaces: a poster thumbnail and a glass card lifted 16dp over the backdrop.
 * Between them they covered the lower quarter of artwork that is only 40% of the screen
 * tall, to restate a poster the user had just tapped and a title the top bar already
 * carries. Dropping the plate gave the backdrop its height back; riding on the artwork
 * rather than under it means the block costs the picture nothing at all — the artwork now
 * continues beneath 播放 and ends after the primary action.
 *
 * Which is also why the inks here are fixed rather than from the palette: this copy is on
 * a photograph in both themes. The caller keeps the artwork clean behind it — see the
 * `start` on [heroPanelBrush] — so nothing here ever sits half on artwork and half on
 * page, where no single ink would work.
 */
@Composable
internal fun TitleBlock(
    detail: MediaDetail,
    overviewInk: Color,
    title: String,
    version: MediaVersion?,
    modifier: Modifier = Modifier,
    logoUrl: String? = null,
    onReadOverview: () -> Unit,
    source: SourceInfo?,
) {
    // 一镜到底: opened by a lifted card, the words rise into place one row after another once the
    // card has handed the artwork over (LiftExpansion.kt). Opened any other way they are there.
    val palette = LocalPalette.current
    val darkArtwork = palette.isDark || palette.background.luminance() < 0.55f
    val primaryInk = if (darkArtwork) ArtworkInk else LightPalette.text
    val subInk = if (darkArtwork) ArtworkInkSub else LightArtworkInkSub
    val faintInk = if (darkArtwork) ArtworkInkFaint else LightArtworkInkFaint
    val captionShadow = if (darkArtwork) HeroTextShadow else HeroLightTextShadow
    val accent = LocalAccentColors.current.accent
    val titleBrush =
        remember(accent, darkArtwork) {
            if (darkArtwork) {
                val brightAccent =
                    androidx.compose.ui.graphics
                        .lerp(accent, Color.White, 0.32f)
                val warmGold = Color(0xFFFFD88A)
                val softCyan =
                    androidx.compose.ui.graphics
                        .lerp(accent, Color(0xFF9BE7FF), 0.35f)
                Brush.horizontalGradient(listOf(warmGold, brightAccent, softCyan))
            } else {
                val deepAccent =
                    androidx.compose.ui.graphics
                        .lerp(accent, Color.Black, 0.18f)
                val richGold = Color(0xFFC27803)
                Brush.horizontalGradient(listOf(richGold, deepAccent))
            }
        }
    val arrival = rememberOneTakeArrival(detail.id)
    var row = 0
    Column(
        modifier.fillMaxWidth().padding(horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        com.yfuse.core.designsystem.CinemaClearLogoOrTitle(
            logoUrl = logoUrl,
            title = title,
            color = primaryInk,
            titleBrush = titleBrush,
            shadow = captionShadow,
            modifier = Modifier.oneTakeArrival(arrival, row++),
        )
        val platformRatings = remember(detail) { detail.displayRatings() }
        if (platformRatings.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            RatingBadges(
                ratings = platformRatings,
                onArtwork = darkArtwork,
                centered = true,
                modifier = Modifier.oneTakeArrival(arrival, row++),
            )
        }
        val metaParts =
            buildList {
                detail.runtimeMinutes?.let(::runtimeLabel)?.let(::add)
                detail.year?.toString()?.let(::add)
                detail.genres
                    .take(3)
                    .joinToString(" · ")
                    .takeIf { it.isNotBlank() }
                    ?.let(::add)
            }
        if (metaParts.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text(
                metaParts.joinToString("  "),
                style = AppTypography.caption.medium.copy(shadow = captionShadow),
                color = subInk,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.oneTakeArrival(arrival, row++),
            )
        }
        val badgesVisible = LocalMediaSpecBadgesVisible.current
        val pack = LocalBadgePack.current
        val heroBadges =
            remember(version, source, pack, badgesVisible) {
                if (badgesVisible) {
                    (version?.toBadgeMatchInput() ?: source?.toBadgeMatchInput())
                        ?.let { resolveDetailHeroBadges(pack, it) }
                        .orEmpty()
                } else {
                    emptyList()
                }
            }
        if (badgesVisible && (detail.officialRating != null || heroBadges.isNotEmpty())) {
            Spacer(Modifier.height(6.dp))
            androidx.compose.foundation.layout.FlowRow(
                modifier = Modifier.oneTakeArrival(arrival, row),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
            ) {
                detail.officialRating?.let { CertificationBadge(it, subInk) }
                heroBadges.forEach { ResolvedMediaSpecBadgeIcon(it, primaryInk) }
            }
        }
        detail.overview?.takeIf { it.isNotBlank() }?.let { overview ->
            Spacer(Modifier.height(8.dp))
            HeroOverview(overview, overviewInk, onReadOverview)
        }
    }
}

/** `1小时13分钟` — hours only when there are any, because "0小时13分钟" reads as a bug. */
internal fun runtimeLabel(minutes: Int): String {
    val hours = minutes / 60
    val rest = minutes % 60
    return when {
        hours <= 0 -> "${rest}分钟"
        rest == 0 -> "${hours}小时"
        else -> "${hours}小时${rest}分钟"
    }
}

/**
 * The primary play key belongs entirely to the poster. The old resolver always mixed in the
 * fixed product blue, so yellow, red and green artwork all converged on the same blue button.
 *
 * Keep the sampled hue intact and choose the ink by measured contrast. This lets bright posters
 * use a bright key with dark content and dark posters use a dark key with white content, without
 * repainting the artwork or depending on the app/system theme.
 */
internal fun actionKeyBrush(accent: Color): Brush {
    val body = primaryActionColor(accent)
    val edge = if (primaryActionContentColor(body) == Color.White) Color.Black else Color.White
    return cssLinearGradient(135f, 0f to lerp(body, edge, 0.08f), 1f to body)
}

internal fun primaryActionColor(accent: Color): Color = accent.copy(alpha = 1f)

internal fun detailArtworkFallbackColor(identity: Any?): Color {
    val seed =
        identity
            ?.toString()
            .orEmpty()
            .fold(2_166_136_261u) { hash, character ->
                (hash xor character.code.toUInt()) * 16_777_619u
            }

    fun channel(shift: Int): Float = 0.24f + (((seed shr shift) and 0xffu).toFloat() / 255f) * 0.52f

    return Color(
        red = channel(16),
        green = channel(8),
        blue = channel(0),
        alpha = 1f,
    )
}

internal fun primaryActionContentColor(accent: Color): Color {
    val bodyLuminance = primaryActionColor(accent).luminance()
    val whiteContrast = (1.0f + 0.05f) / (bodyLuminance + 0.05f)
    val blackContrast = (bodyLuminance + 0.05f) / 0.05f
    return if (whiteContrast >= blackContrast) Color.White else Color.Black
}

/**
 * Adaptive inks for detail hero text sitting directly over artwork without a dark caption band.
 * Soft contrast-matched text shadows keep copy legible across bright skies and dark scenes alike.
 */
private val ArtworkInk = Color.White
private val ArtworkInkSub = Color.White.copy(alpha = 0.92f)
private val ArtworkInkFaint = Color.White.copy(alpha = 0.84f)
private val LightArtworkInkSub = Color(0xFF28303E)
private val LightArtworkInkFaint = Color(0xFF3A4454)
private val HeroLightTextShadow =
    androidx.compose.ui.graphics.Shadow(
        color = Color.White.copy(alpha = 0.72f),
        offset = Offset(0f, 1f),
        blurRadius = 12f,
    )

/** Headline technical badges surfaced in the Hero title block; Dolby Vision and Atmos take priority. */
private val HeroCoreSpecBadges =
    setOf(
        MediaSpecBadge.UHD_4K,
        MediaSpecBadge.HD_1080P,
        MediaSpecBadge.HD_720P,
        MediaSpecBadge.HDR10_PLUS,
        MediaSpecBadge.HDR10,
        MediaSpecBadge.HLG,
        MediaSpecBadge.HEVC_H265,
        MediaSpecBadge.AV1,
        MediaSpecBadge.DOLBY_TRUEHD,
        MediaSpecBadge.DTS_X,
        MediaSpecBadge.DTS_HD,
        MediaSpecBadge.FLAC,
    )

private const val HERO_CORE_SPEC_BADGE_LIMIT = 4

internal fun resolveDetailHeroBadges(
    pack: ImportedBadgePack?,
    input: BadgeMatchInput,
): List<ResolvedSpecBadge> {
    val resolved = BadgePackMatcher.resolve(pack, input)
    val (dolbyMarks, otherBadges) =
        resolved.partition {
            it is ResolvedSpecBadge.BuiltIn &&
                (it.badge == MediaSpecBadge.DOLBY_VISION || it.badge == MediaSpecBadge.DOLBY_ATMOS)
        }
    return dolbyMarks +
        otherBadges
            .filter { it !is ResolvedSpecBadge.BuiltIn || it.badge in HeroCoreSpecBadges }
            .take(HERO_CORE_SPEC_BADGE_LIMIT)
}

/** 分级 is a classification, not a score — it gets a neutral outline, not a brand colour. */
@Composable
private fun CertificationBadge(
    label: String,
    ink: Color = ArtworkInkSub,
) {
    Text(
        label,
        style = AppTypography.caption.strong,
        color = ink,
        modifier =
            Modifier
                .solidGlass(
                    shape = AppShapes.micro,
                    fill = Color.Transparent,
                    border = ink.copy(alpha = 0.42f),
                ).padding(horizontal = 7.dp, vertical = 2.dp),
    )
}
