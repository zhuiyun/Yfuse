package com.yfuse.core.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.ThemeIcon as Icon
import com.yfuse.core.designsystem.ThemeText as Text

/*
 * The artwork-over-page hero shared by 影视详情页 and the TMDB info page.
 *
 * Both pages are the same layout — full-bleed backdrop, a wash blending it into the
 * page, and an information sheet lifted over its lower edge — and both were written out
 * by hand. They drifted: the detail page's wash was corrected to the design's four
 * stops while the TMDB page kept the old three, so the same screen swallowed most of its
 * artwork in one place and not the other. These helpers are the one copy.
 */

/** `rgba(18,22,32,…)` — the ink the wash darkens towards under the status bar. */
val HeroInk = Color(0xFF121620)

/**
 * Legibility for hero copy that no longer sits on a scrim.
 *
 * A carousel that ends in the page's own colour cannot also be darkened at the bottom: the
 * two meet as a band of grey, with the picture ghosting through it, and no curve makes that
 * look deliberate. The dark band is gone — so the white title, which used to lean on it,
 * carries its own shadow instead. It costs nothing where the artwork is already dark and
 * saves the one case that used to be unreadable: a bright sky behind a white headline.
 */
val HeroTextShadow: Shadow =
    Shadow(
        color = Color(0xFF05070D).copy(alpha = 0.58f),
        offset = Offset(0f, 1.5f),
        blurRadius = 12f,
    )

private val HeroToolSelectedFill = HeroInk.copy(alpha = 0.78f)

/**
 * Artwork-safe action row shared by the 首页 and 媒体库 reels.
 *
 * The solid primary action stays legible across different artwork. Secondary actions use a
 * quieter surface with the same touch height.
 */
@Composable
fun HeroActionDock(
    onPlay: (() -> Unit)?,
    onFavorite: () -> Unit,
    modifier: Modifier = Modifier,
    favorite: Boolean? = null,
    /**
     * The visible verb and the accessibility label, one string: 「播放」 for a title that has
     * never been started, 「继续播放」 only when the caller knows there is progress to resume.
     */
    playActionLabel: String = "播放",
    favoriteActionLabel: String = if (favorite == true) "取消收藏" else "加入收藏",
    backdrop: BackdropState? = null,
) {
    val artworkAccent = LocalArtworkAccent.current
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onPlay != null) {
            val palette = LocalPalette.current
            val opaqueGlass = LocalAccessibilityOptions.current.opaqueGlass
            val playFill =
                remember(artworkAccent, palette.background, palette.isDark) {
                    artworkPlayButtonColor(
                        artworkAccent ?: Brand.Primary, // design-system: brand-identity
                        palette.background,
                        palette.isDark,
                    )
                }
            val harmonizedPlayFill =
                remember(playFill) { lerp(HeroInk, playFill, 0.78f) }
            val renderedPlayFill =
                if (opaqueGlass) harmonizedPlayFill else harmonizedPlayFill.copy(alpha = 0.74f)
            val playBorder =
                remember(playFill) { lerp(Color.White, playFill, 0.36f).copy(alpha = 0.30f) }
            val playInk = contentColorForSurface(renderedPlayFill.compositeOver(HeroInk))
            Row(
                Modifier
                    .heightIn(min = 48.dp)
                    .playerHandoffKey(corner = 24.dp, tint = harmonizedPlayFill, ink = playInk)
                    .pressable(
                        focusShape = AppShapes.pill,
                        lightEffect = LightEffect.Converge,
                        onClickLabel = playActionLabel,
                        onClick = onPlay,
                    ).shadow(GlassLift.control, AppShapes.pill)
                    .then(
                        if (!opaqueGlass && backdrop != null) {
                            val radius = glassMaterialFor().scaledBlur(18.dp)
                            Modifier.backdropBlur(backdrop, AppShapes.pill, radius = radius)
                        } else {
                            Modifier
                        },
                    ).liquidGlass(
                        shape = AppShapes.pill,
                        fill = renderedPlayFill,
                        border = playBorder,
                        over = HeroInk,
                        sheen = 0.72f,
                    ).floatingLight(
                        AppShapes.pill,
                        tint = artworkAccent ?: playFill,
                    ).padding(horizontal = 18.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    AppIcons.Play,
                    contentDescription = null,
                    tint = playInk,
                    modifier = Modifier.size(17.dp),
                )
                Text(playActionLabel, style = AppTypography.body.strong, color = playInk)
            }
        }
        HeroFavoriteButton(
            icon = if (favorite == true) AppIcons.HeartFilled else AppIcons.Heart,
            description = favoriteActionLabel,
            onClick = onFavorite,
            active = favorite,
            artworkAccent = artworkAccent,
            backdrop = backdrop,
        )
    }
}

@Composable
private fun HeroFavoriteButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    onClick: () -> Unit,
    active: Boolean? = null,
    artworkAccent: Color? = null,
    backdrop: BackdropState? = null,
) {
    val shape = AppShapes.pill
    val selectedFill =
        artworkAccent?.let { lerp(HeroInk, it, 0.42f).copy(alpha = 0.80f) }
            ?: HeroToolSelectedFill
    val borderColor =
        artworkAccent?.let { lerp(Color.White, it, 0.28f).copy(alpha = if (active == true) 0.42f else 0.26f) }
            ?: Color.White.copy(alpha = 0.22f)
    Row(
        Modifier
            .heightIn(min = 48.dp)
            .lightOnChange(active, LightEffect.Converge, emitWhen = active == true)
            .pressable(
                haptic = HapticSignal.Confirm.takeIf { active != null },
                role = if (active == null) Role.Button else Role.Checkbox,
                focusShape = shape,
                onClickLabel = description,
                onClick = onClick,
            ).then(
                if (active == null) {
                    Modifier
                } else {
                    Modifier.semantics { toggleableState = ToggleableState(active) }
                },
            ).shadow(GlassLift.control, shape)
            .then(
                if (active == true) {
                    Modifier.liquidGlass(shape, selectedFill, borderColor, over = HeroInk, sheen = 0.85f)
                } else {
                    Modifier.glassControlSurface(GlassSurfaceRole.Clear, shape, backdrop, darkSurface = true)
                },
            ).padding(horizontal = 14.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (active == null) {
            Icon(icon, null, tint = Color.White.copy(alpha = 0.90f), modifier = Modifier.size(17.dp))
        } else {
            BurstIcon(
                icon = icon,
                active = active,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.92f),
                burstColor = Color.White,
                iconSize = 17.dp,
            )
        }
        Text(
            text = if (active == true) "已收藏" else "收藏",
            style = AppTypography.body.medium,
            color = Color.White.copy(alpha = 0.94f),
            maxLines = 1,
        )
    }
}

/**
 * Scrim for a hero whose lower edge dissolves into the page — dark at the top, where the
 * status bar and the floating header need it, and nothing at all below the midpoint.
 */
fun heroTopScrim(
    topInk: Float = 0.84f,
    midInk: Float = 0.34f,
): Brush =
    scrim(
        0f to Color.Transparent,
        0.46f to Color.Transparent,
        0.58f to HeroInk.copy(alpha = midInk * 0.22f),
        0.70f to HeroInk.copy(alpha = midInk * 0.62f),
        0.82f to HeroInk.copy(alpha = midInk),
        0.92f to HeroInk.copy(alpha = (midInk + topInk) * 0.56f),
        1f to HeroInk.copy(alpha = topInk),
    )

/**
 * Page colour under the artwork — the poster's own colour, washed into the page.
 *
 * The light theme used to be flat white, which made the one screen that is *about* a
 * single piece of artwork the one screen that took no colour from it: the hero faded into
 * a slab that could have belonged to any title. Both themes now carry the harmonized
 * artwork accent (see [harmonizeArtworkAccent], which has already pulled it into a
 * restrained luminance band before it reaches here).
 *
 * The guards are the point. 次文字 and 提示文字 were measured against a page of a
 * particular brightness, and a wash is allowed to colour that page, not to darken it out
 * from under its own text — so a light surface is lifted back towards white until it is
 * as bright as the standard page, and a dark one is pushed back towards the dark page
 * until it is as deep.
 */
fun heroSurface(
    accent: Color,
    isDark: Boolean,
): Color =
    if (isDark) {
        accent
            .copy(alpha = 0.34f)
            .compositeOver(Color(0xFF0B111C))
            .darkenedTo(DARK_HERO_SURFACE_LUMINANCE, Color(0xFF0B111C))
            .chromaBoosted(DARK_HERO_SURFACE_CHROMA)
    } else {
        accent
            .copy(alpha = 0.34f)
            .compositeOver(Color.White)
            .lightenedTo(LIGHT_HERO_SURFACE_LUMINANCE, Color.White)
            .chromaBoosted(LIGHT_HERO_SURFACE_CHROMA)
    }

/** As bright as [LightPalette]'s own `background`, where its greys were measured. */
private const val LIGHT_HERO_SURFACE_LUMINANCE = 0.87f

/** No lighter than the tint the dark detail page already carried. */
private const val DARK_HERO_SURFACE_LUMINANCE = 0.032f

/**
 * How much of the artwork's colour survives the brightness guards.
 *
 * Lifting a colour towards white is also draining it: guard first, then push the chroma
 * back out from the grey of the same brightness, and the page reads as *this poster's*
 * colour rather than as a hint of one. Chroma is symmetric about the channel mean, so it
 * moves the hue back into view without moving the brightness the guards just fixed.
 */
private const val LIGHT_HERO_SURFACE_CHROMA = 2.6f
private const val DARK_HERO_SURFACE_CHROMA = 2.2f

private fun Color.lightenedTo(
    minimum: Float,
    towards: Color,
): Color {
    var result = this
    repeat(10) {
        if (result.luminance() >= minimum) return result
        result = lerp(result, towards, 0.14f)
    }
    return result
}

private fun Color.darkenedTo(
    maximum: Float,
    towards: Color,
): Color {
    var result = this
    repeat(10) {
        if (result.luminance() <= maximum) return result
        result = lerp(result, towards, 0.14f)
    }
    return result
}

private fun Color.chromaBoosted(factor: Float): Color {
    val mean = (red + green + blue) / 3f
    return Color(
        red = (mean + (red - mean) * factor).coerceIn(0f, 1f),
        green = (mean + (green - mean) * factor).coerceIn(0f, 1f),
        blue = (mean + (blue - mean) * factor).coerceIn(0f, 1f),
        alpha = alpha,
    )
}

/**
 * The page's ground, washed toward the artwork the hero is currently showing.
 *
 * A hero used to dissolve into `palette.background` — a fixed grey — so the colour stopped
 * dead at the bottom of the carousel and everything below it belonged to a different picture.
 * Tinting the whole page instead makes the artwork the room the content sits in, and because
 * the accent handed in is already animated, the room changes with the slide.
 *
 * The light theme previously kept only 11% of the artwork colour. That left an almost-white
 * page under a dark or saturated poster, so even a mathematically continuous dissolve looked
 * like a white fog bank. The stronger, still contrast-safe mix makes the page visibly belong
 * to the poster while retaining the palette background as the majority colour.
 */
@Composable
@ReadOnlyComposable
fun pageTint(accent: Color): Color {
    val palette = LocalPalette.current
    return lerp(palette.background, accent, if (palette.isDark) 0.24f else 0.30f)
}

/**
 * `0deg {page} 3%, {page}55% 22%, rgba(18,22,32,.12) 62%, rgba(18,22,32,.42)`
 * (「影视详情页 优化」).
 *
 * The 22% stop is the one that matters. Running the page colour straight into the dark
 * stop — which is what the three-stop version did — keeps the wash above 50% opaque all
 * the way to mid-hero, so the artwork is only ever visible in its top third. Reaching
 * 55% by 22% confines the blend to the strip the information sheet actually sits over.
 */
fun heroScrim(
    surface: Color,
    bottomSurface: Color = surface,
): Brush =
    scrim(
        0.03f to bottomSurface,
        0.22f to surface.copy(alpha = 0.55f),
        0.62f to HeroInk.copy(alpha = 0.12f),
        1f to HeroInk.copy(alpha = 0.42f),
    )

/**
 * Readability wash for 首页 and 媒体库's reels.
 *
 * This brush deliberately contains no page-coloured stops. Painting an opaque light colour
 * over a photograph creates the pale fog band the reel used to show even when the final pixel
 * happened to equal the page. The artwork layer now owns the transition through
 * [Modifier.fadeIntoPage]; this scrim only stabilizes contrast near the status bar and is
 * completely transparent throughout the lower half.
 */
fun heroReelScrim(): Brush =
    scrim(
        0f to Color.Transparent,
        0.54f to Color.Transparent,
        0.68f to HeroInk.copy(alpha = 0.10f),
        1f to HeroInk.copy(alpha = 0.42f),
    )

/** Feather above the measured caption without moving its text or its actions. */
fun Modifier.heroCaptionScrim(): Modifier =
    drawWithCache {
        if (size.height == 0f) return@drawWithCache onDrawBehind {}
        val lead = minOf(88.dp.toPx(), size.height * 0.65f)
        val height = size.height + lead
        val solidStart = (lead + size.height * 0.10f) / height
        val solidEnd = (lead + size.height * 0.72f) / height
        val peakAlpha = 0.62f
        val brush =
            Brush.verticalGradient(
                0f to Color.Transparent,
                solidStart * 0.22f to Color.Black.copy(alpha = peakAlpha * 0.05f),
                solidStart * 0.48f to Color.Black.copy(alpha = peakAlpha * 0.24f),
                solidStart * 0.74f to Color.Black.copy(alpha = peakAlpha * 0.64f),
                solidStart to Color.Black.copy(alpha = peakAlpha),
                solidEnd to Color.Black.copy(alpha = peakAlpha * 0.88f),
                solidEnd + (1f - solidEnd) * 0.42f to Color.Black.copy(alpha = peakAlpha * 0.44f),
                solidEnd + (1f - solidEnd) * 0.76f to Color.Black.copy(alpha = peakAlpha * 0.12f),
                1f to Color.Transparent,
                startY = -lead,
                endY = size.height,
            )
        val origin = Offset(0f, -lead)
        val area = Size(size.width, height)
        onDrawBehind { drawRect(brush, topLeft = origin, size = area) }
    }

/**
 * Centered cinema ClearLogo when the server provides one, falling back cleanly to a centered
 * display title so items without a logo never flash blank or clip.
 *
 * Uses a fixed vertical slot anchored to [Alignment.BottomCenter] so asynchronous ClearLogo
 * decoding never changes layout height or pushes hero copy / detail sheets upward.
 */
@Composable
fun CinemaClearLogoOrTitle(
    logoUrl: String?,
    title: String,
    color: Color = Color.White,
    titleBrush: Brush? = null,
    shadow: Shadow? = HeroTextShadow,
    slotHeight: Dp = 72.dp,
    modifier: Modifier = Modifier,
) {
    var logoReady by androidx.compose.runtime.remember(logoUrl) { androidx.compose.runtime.mutableStateOf(false) }
    var logoFailed by androidx.compose.runtime.remember(logoUrl) { androidx.compose.runtime.mutableStateOf(false) }
    val showLogo = logoUrl != null && !logoFailed && logoReady
    val logoAlpha by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (showLogo) 1f else 0f,
        animationSpec = Motion.tween(if (LocalAccessibilityOptions.current.reduceMotion) 0 else Motion.POSTER_FADE),
        label = "clearLogoAlpha",
    )
    Box(
        modifier
            .fillMaxWidth()
            .heightIn(min = slotHeight, max = slotHeight),
        contentAlignment = Alignment.BottomCenter,
    ) {
        if (logoAlpha < 0.99f) {
            Text(
                text = title,
                style =
                    if (titleBrush != null) {
                        AppTypography.display.strong.copy(brush = titleBrush, shadow = shadow)
                    } else {
                        AppTypography.display.strong.copy(shadow = shadow)
                    },
                color = if (titleBrush != null) Color.Unspecified else color,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.graphicsLayer { alpha = 1f - logoAlpha },
            )
        }
        if (logoUrl != null && !logoFailed) {
            coil3.compose.AsyncImage(
                model = logoUrl,
                contentDescription = title,
                contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                alignment = Alignment.BottomCenter,
                onSuccess = { logoReady = true },
                onError = { logoFailed = true },
                modifier =
                    Modifier
                        .fillMaxWidth(0.72f)
                        .heightIn(max = slotHeight)
                        .graphicsLayer { alpha = logoAlpha },
            )
        }
    }
}

fun heroPanelBrush(
    surface: Color,
    density: Density,
    height: Dp = 170.dp,
    start: Dp = 0.dp,
    maxAlpha: Float = 1f,
): Brush {
    val capped = maxAlpha.coerceIn(0f, 1f)
    val stops =
        Array(13) { index ->
            val t = index / 12f
            val alpha = smootherStep(t) * capped
            t to surface.copy(alpha = alpha)
        }
    return Brush.verticalGradient(
        colorStops = stops,
        startY = with(density) { start.toPx() },
        endY = with(density) { (start + height).toPx() },
    )
}

/**
 * How much of a hero's lower edge is spent dissolving into the page.
 *
 * A generous 156dp smootherstep band prevents any visible cutoff between bright or dark
 * artwork and the sampled page surface.
 */
val HeroPageFade: Dp = 156.dp

/** Gap from the bottom of the action row to the next control or the edge of the reel. */
val HeroCaptionClearance: Dp = 8.dp

fun Modifier.fadeIntoPage(height: Dp = HeroPageFade): Modifier =
    this
        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            val fade = height.toPx().coerceAtMost(size.height)
            if (fade <= 0f) return@drawWithContent
            val top = size.height - fade
            drawRect(
                brush =
                    Brush.verticalGradient(
                        colorStops = heroPageFadeMaskStops(),
                        startY = top,
                        endY = size.height,
                    ),
                topLeft = Offset(0f, top),
                size = Size(size.width, fade),
                blendMode = BlendMode.DstOut,
            )
        }

internal fun heroPageFadeMaskStops(): Array<Pair<Float, Color>> =
    Array(17) { index ->
        val t = index / 16f
        val alpha = smootherStep(t)
        t to if (index == 0) Color.Transparent else Color.Black.copy(alpha = alpha)
    }

/** Quintic Hermite smootherstep: C2-continuous with zero slope at 0 and 1 (eliminates Mach bands). */
private fun smootherStep(t: Float): Float {
    val x = t.coerceIn(0f, 1f)
    return x * x * x * (x * (x * 6f - 15f) + 10f)
}

/**
 * Pulls content up over the lower edge of the hero by [lift].
 *
 * `offset` cannot do this job inside a lazy list: it moves the drawing but leaves the
 * measured height behind, so the lift reappears as dead page hanging off the end of the
 * list. This shrinks the slot instead.
 *
 * The lifted content is drawn in a layer of its own, sized to the content. Without one it
 * is recorded into the lazy item's layer, which is only as tall as the slot — and a lift as
 * large as the content leaves a 0px slot. Android draws text through `Layout.draw`, which
 * asks the recording canvas for its clip and draws no line at all when that clip is empty.
 * That is how the detail page lost its 片名, 年份, 评分 and 类型 once 1.0.85 moved 收藏 and
 * 稍后看 off the play key and its sheet's slot shrank from 36dp to nothing, while 播放, whose
 * rounded clip already gave it a layer, stayed.
 */
fun Modifier.liftOverHero(lift: Dp): Modifier =
    layout { measurable, constraints ->
        val liftPx = lift.roundToPx()
        val placeable = measurable.measure(constraints)
        layout(placeable.width, (placeable.height - liftPx).coerceAtLeast(0)) {
            placeable.placeWithLayer(0, -liftPx)
        }
    }

/**
 * True once the page — rather than the artwork — owns the top edge, which is what
 * decides whether the status bar needs dark icons.
 *
 * [heroHeight] must be the hero's real height. Passing a literal that happens to match
 * is how the media library ended up flipping its status bar at the wrong scroll offset
 * after its hero was resized.
 */
@Composable
fun rememberScrolledPastHero(
    listState: LazyListState,
    heroHeight: Dp,
    switchInset: Dp = 56.dp,
): State<Boolean> {
    val density = LocalDensity.current
    return remember(listState, heroHeight, switchInset, density) {
        val switchOffset = with(density) { (heroHeight - switchInset).roundToPx() }
        derivedStateOf {
            listState.firstVisibleItemIndex > 0 ||
                listState.firstVisibleItemScrollOffset >= switchOffset
        }
    }
}
