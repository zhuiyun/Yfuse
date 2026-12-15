package com.yfuse.core.designsystem

import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage

/**
 * Semantic shape roles. Small geometry uses [micro]/[track]; content surfaces stay on the
 * 10/16/26dp ladder through [thumb], [card]/[control]/[chip], and [sheet].
 */
object AppShapes {
    val micro = ContinuousRoundedCornerShape(4.dp)
    val track = ContinuousRoundedCornerShape(3.dp)
    val thumb = ContinuousRoundedCornerShape(Dimens.small)
    val card = ContinuousRoundedCornerShape(Dimens.medium)
    val control = ContinuousRoundedCornerShape(Dimens.medium)
    val chip = ContinuousRoundedCornerShape(Dimens.medium)
    val sheet = ContinuousRoundedCornerShape(Dimens.large)
    val pill: Shape = CircleShape

    /**
     * Material's shape table requires [androidx.compose.foundation.shape.CornerBasedShape].
     * Its standard contours therefore mirror the exact semantic radii above, while custom
     * Yfuse surfaces keep using the continuous-corner originals directly.
     */
    val material =
        Shapes(
            extraSmall = RoundedCornerShape(micro.radius),
            small = RoundedCornerShape(thumb.radius),
            medium = RoundedCornerShape(control.radius),
            large = RoundedCornerShape(card.radius),
            extraLarge = RoundedCornerShape(sheet.radius),
        )
}

/**
 * Compatibility aliases for existing liquid-glass call sites. Every member except [appIcon]
 * is a plain alias of an [AppShapes] role and is deprecated: a component should name its
 * semantic role rather than its visual implementation. The feature call sites are replaced
 * mechanically in the next wave.
 */
object GlassShapes {
    @Deprecated("Use AppShapes.thumb", ReplaceWith("AppShapes.thumb"))
    val thumb: Shape = AppShapes.thumb

    @Deprecated("Use AppShapes.card", ReplaceWith("AppShapes.card"))
    val poster: Shape = AppShapes.card

    @Deprecated("Use AppShapes.chip", ReplaceWith("AppShapes.chip"))
    val chip: Shape = AppShapes.chip

    @Deprecated("Use AppShapes.card", ReplaceWith("AppShapes.card"))
    val card: Shape = AppShapes.card

    @Deprecated("Use AppShapes.control", ReplaceWith("AppShapes.control"))
    val menu: Shape = AppShapes.control

    @Deprecated("Use AppShapes.sheet", ReplaceWith("AppShapes.sheet"))
    val sheet: Shape = AppShapes.sheet

    @Deprecated("Use AppShapes.sheet", ReplaceWith("AppShapes.sheet"))
    val hero: Shape = AppShapes.sheet

    @Deprecated("Use AppShapes.sheet", ReplaceWith("AppShapes.sheet"))
    val tabBar: Shape = AppShapes.sheet

    /** The app mark and other square art that has to read as an icon. */
    val appIcon: Shape = ContinuousIconShape()

    @Deprecated("Use AppShapes.pill", ReplaceWith("AppShapes.pill"))
    val circle: Shape = AppShapes.pill
}

/** Resolves a translucent semantic fill to the opaque colour it has over [background]. */
internal fun opaqueComposite(
    fill: Color,
    background: Color,
): Color = fill.compositeOver(background).copy(alpha = 1f)

/** Opaque semantic counterparts used when the user requests reduced transparency. */
private fun reducedTransparencyFill(
    fill: Color,
    palette: Palette,
    over: Color = palette.background,
): Color =
    when (fill) {
        palette.card -> palette.reducedFill.card
        palette.card2 -> palette.reducedFill.card2
        palette.card3 -> palette.reducedFill.card3
        palette.sheet -> palette.reducedFill.sheet
        palette.glass -> palette.reducedFill.glass
        palette.glassStrong -> palette.reducedFill.glassStrong
        else -> {
            // White translucent controls carry white glyphs over artwork. A solid white plate
            // would erase them, so use a dark opaque control surface in both themes.
            val translucentWhite =
                fill.alpha < 0.55f &&
                    fill.red > 0.90f &&
                    fill.green > 0.90f &&
                    fill.blue > 0.90f
            if (translucentWhite) {
                palette.reducedFill.control
            } else {
                opaqueComposite(fill, opaqueComposite(over, palette.background))
            }
        }
    }

/**
 * The tone set a fill shades with. Keyed by what the fill composites to, not by the theme:
 * a white pill over dark artwork on the light theme is pale glass and shades like it.
 */
private fun tonesFor(pale: Boolean): Palette = if (pale) LightPalette else DarkPalette

private fun reducedTransparencyBorder(
    border: Color?,
    palette: Palette,
): Color? =
    when {
        border == null -> null
        border == palette.border || border == palette.tabbarBorder -> palette.reducedFill.border
        else -> border
    }

/** Requested interaction edges must survive every glass material. */
internal fun resolveGlassMaterialBorder(
    requested: Color?,
    palette: Palette,
): Color? =
    requested?.let {
        // Neutral white catches the edge, while saturated selection/error outlines retain their meaning.
        if (minOf(it.red, it.green, it.blue) > 0.88f) {
            it.copy(alpha = minOf(it.alpha, if (palette.isDark) 0.24f else 0.32f))
        } else {
            it
        }
    }

internal data class FrostedMaterialTones(
    val top: Color,
    val body: Color,
    val bottom: Color,
)

/**
 * Diffused colour field shared by every 毛玻璃 surface.
 *
 * The old material was one flat, raised-alpha colour. It hid the page but never looked like
 * light had travelled through it, so cards read as cloudy plastic. The new material keeps the
 * semantic source colour, mixes in a cool mist, and gives the pane a very small density ramp.
 * Actual backdrop blur is added where the surface owns a [BackdropState]; these tones are the
 * coherent fallback for ordinary content cards and pre-Android-12 devices.
 */
internal fun resolveFrostedMaterialTones(
    fill: Color,
    palette: Palette,
    density: Float = 1f,
): FrostedMaterialTones {
    if (fill.alpha <= 0.001f) {
        return FrostedMaterialTones(
            top = Color.Transparent,
            body = Color.Transparent,
            bottom = Color.Transparent,
        )
    }
    val resolvedDensity = density.coerceIn(0.75f, 1.25f)
    val composited = fill.compositeOver(palette.background)
    val pale = composited.luminance() >= 0.48f
    val source = fill.copy(alpha = 1f)
    val mist = tonesFor(pale).mist
    val depth = tonesFor(pale).depth
    val mistAmount = (if (pale) 0.16f else 0.12f) * resolvedDensity
    val bodyAlpha =
        (fill.alpha * (0.68f + 0.32f * resolvedDensity))
            .coerceIn(0.18f, if (pale) 0.78f else 0.82f)
    val body =
        lerp(source, mist, mistAmount).copy(alpha = bodyAlpha)
    val top =
        lerp(body.copy(alpha = 1f), Color.White, (if (pale) 0.045f else 0.03f) * resolvedDensity).copy(
            alpha = (body.alpha + 0.025f * resolvedDensity).coerceAtMost(0.84f),
        )
    val bottom =
        lerp(body.copy(alpha = 1f), depth, (if (pale) 0.045f else 0.06f) * resolvedDensity).copy(
            alpha = (body.alpha + 0.01f * resolvedDensity).coerceAtMost(0.83f),
        )
    return FrostedMaterialTones(top = top, body = body, bottom = bottom)
}

private fun frostedMaterialBorder(
    border: Color?,
    palette: Palette,
): Color? =
    border?.copy(
        alpha = minOf(border.alpha, if (palette.isDark) 0.16f else 0.38f),
    )

private fun frostedSurfaceBrush(
    fill: Color,
    palette: Palette,
    density: Float,
): Brush {
    val tones = resolveFrostedMaterialTones(fill, palette, density)
    return cssLinearGradient(
        GlassLight.DIRECTION,
        0f to tones.top,
        0.46f to tones.body,
        1f to tones.bottom,
    )
}

/**
 * How much a glass plate asserts itself: the strength of the liquid sheen and, under
 * 毛玻璃, how dense the pane is. Three plates that used to be three functions are one
 * [Modifier.glass] with this as its knob.
 */
enum class GlassWeight(
    internal val liquidSheen: Float,
    internal val frostDensity: Float,
) {
    /** Dense forms and settings: a restrained sheen, a lighter pane. */
    Quiet(liquidSheen = 0.62f, frostDensity = 0.88f),

    /** The ordinary content card. */
    Standard(liquidSheen = 0.82f, frostDensity = 1f),

    /** Interactive controls and dense detail cards: full sheen, the densest pane. */
    Strong(liquidSheen = 1f, frostDensity = 1.10f),
}

private fun liquidSurfaceBrush(
    fill: Color,
    palette: Palette,
    weight: GlassWeight,
): Brush {
    val pale = fill.compositeOver(palette.background).luminance() >= 0.48f
    val depth = tonesFor(pale).liquidDepth
    val top =
        lerp(fill, Color.White, 0.035f * weight.liquidSheen).copy(
            alpha = (fill.alpha + 0.015f * weight.liquidSheen).coerceAtMost(0.94f),
        )
    val bottom =
        lerp(fill, depth, (if (pale) 0.07f else 0.10f) * weight.liquidSheen).copy(
            alpha = (fill.alpha * 0.96f).coerceIn(0f, 1f),
        )
    return cssLinearGradient(
        GlassLight.DIRECTION,
        0f to top,
        0.34f to fill,
        0.76f to fill.copy(alpha = (fill.alpha * 0.98f).coerceIn(0f, 1f)),
        1f to bottom,
    )
}

/**
 * The liquid-glass plate — one translucent fill plus a diagonal sheen, which is all a card,
 * a form row or a chip needs. [weight] decides how much the plate asserts itself; the three
 * older names below are this with the weight fixed. A translucent diagonal sheen,
 * single-colour edge and ambient tint preserve depth without a platform-specific blur.
 */
@Composable
fun Modifier.glass(
    shape: Shape = AppShapes.card,
    fill: Color = LocalPalette.current.card,
    border: Color? = null,
    weight: GlassWeight = GlassWeight.Standard,
): Modifier {
    val palette = LocalPalette.current
    val accessibility = LocalAccessibilityOptions.current
    if (LocalMutedGlass.current) return mutedGlassControl(shape, fill, border)
    val frosted = frostedGlass()
    val resolvedBorder =
        if (accessibility.increaseContrast && border != null) {
            readableSurfaceInk(border, fill.compositeOver(palette.background), 3f)
        } else {
            glassPlateBorder(border, palette, accessibility.opaqueGlass, frosted)
        }
    val animatedFill = rememberThemeConsumerColor(fill)
    val animatedBorder = rememberThemeConsumerColor(resolvedBorder ?: Color.Transparent)
    return clip(shape).drawWithCache {
        val outline = shape.createOutline(size, layoutDirection, this)
        val stroke = Stroke((if (accessibility.increaseContrast) 1.dp else Dimens.hairline).toPx() * 2f)
        // The cache observes paint state, so steady surfaces reuse their brush between draws.
        val surface =
            glassPlateSurface(animatedFill.value, palette, accessibility.opaqueGlass, frosted, weight)
        onDrawBehind {
            drawOutline(outline, brush = surface)
            if (resolvedBorder != null) drawOutline(outline, animatedBorder.value, style = stroke)
        }
    }
}

/** [glass]'s edge, resolved for the material in use; null when the plate has none. */
internal fun glassPlateBorder(
    border: Color?,
    palette: Palette,
    reduceTransparency: Boolean,
    frosted: Boolean,
): Color? {
    val materialBorder = resolveGlassMaterialBorder(border, palette)
    return when {
        reduceTransparency -> reducedTransparencyBorder(border, palette)
        frosted -> frostedMaterialBorder(materialBorder, palette)
        else -> materialBorder
    }
}

/**
 * [glass]'s body for [fill] under the material in use — for surfaces that paint their own outline,
 * such as the dock while a key grows out of it.
 */
internal fun glassPlateSurface(
    fill: Color,
    palette: Palette,
    reduceTransparency: Boolean,
    frosted: Boolean,
    weight: GlassWeight = GlassWeight.Standard,
): Brush =
    when {
        reduceTransparency -> {
            val opaque = reducedTransparencyFill(fill, palette)
            Brush.linearGradient(listOf(opaque, opaque))
        }
        frosted -> frostedSurfaceBrush(fill, palette, weight.frostDensity)
        else -> liquidSurfaceBrush(fill, palette, weight)
    }

/** [glass] at [GlassWeight.Quiet] — dense forms and settings. */
@Composable
fun Modifier.flatGlass(
    shape: Shape = AppShapes.card,
    fill: Color = LocalPalette.current.card,
    border: Color? = null,
): Modifier = glass(shape, fill, border, GlassWeight.Quiet)

/** [glass] at [GlassWeight.Strong] — interactive controls and dense detail-page cards. */
@Composable
fun Modifier.solidGlass(
    shape: Shape = AppShapes.card,
    fill: Color = LocalPalette.current.card,
    border: Color? = null,
): Modifier = glass(shape, fill, border, GlassWeight.Strong)

/**
 * 液态玻璃 — the material for interactive controls.
 *
 * [glass] and [solidGlass] are *plates*: one translucent fill plus a diagonal sheen, which
 * is all a card needs. A button has to read as a body with thickness, and on the detail
 * page's content surface — flat white under the light theme — a white plate has no edge at
 * all, leaving the drop shadow to do the entire job. Three things are added here, drawn in
 * one pass so they stay in order:
 *
 * - a vertical body ramp that lightens towards the top and shades towards a depth tint at
 *   the bottom, which is the one depth cue that survives white glass on a white page;
 * - a 145° specular sweep, with a faint bounce on the far corner;
 * - a calm, single-colour [border] around the control.
 *
 * The edge is a solid stroke on the outline, drawn inside the clip so its outer half is cut
 * away and the remaining inner half lands exactly on [Dimens.hairline]. Borders stay flat
 * across the app even when the body and its reflected sheen use gradients.
 *
 * [sheen] scales the specular only, for controls small enough that a full-strength highlight
 * reads as a blown-out patch rather than a reflection.
 *
 * [over] is what lies behind the control, and defaults to the page. A translucent fill is
 * only half the colour that ends up on screen, so this is what decides whether the glass is
 * shaded as a pale body or a dense one; controls that float over artwork rather than over
 * the page have to say so.
 */
@Composable
fun Modifier.liquidGlass(
    shape: Shape = AppShapes.chip,
    fill: Color = LocalPalette.current.glassStrong,
    border: Color? = null,
    over: Color = if (LocalPalette.current.isDark) LocalPalette.current.background else Color.White,
    sheen: Float = 1f,
): Modifier {
    val animatedFill = rememberThemeConsumerColor(fill)
    val animatedBorder = rememberThemeConsumerColor(border ?: Color.Transparent)
    val animatedOver = rememberThemeConsumerColor(over)
    return liquidGlass(
        shape,
        { animatedFill.value },
        { if (border != null) animatedBorder.value else null },
        { animatedOver.value },
        sheen,
    )
}

/**
 * Which glass the app draws. Defaults to the product direction; the user's choice is provided
 * by [YfuseTheme].
 */
val LocalGlassStyle = staticCompositionLocalOf { GlassStyle.Liquid }

/**
 * True when the user has asked for 毛玻璃.
 *
 * Every glass variant consults this, not just [Modifier.liquidGlass]. The preference first
 * shipped reaching only that one, which is 18 of the app's 187 glass surfaces — the other 169
 * go through [Modifier.glass] at one weight or another, so switching materials changed
 * almost nothing on screen and read as a setting that did not work.
 *
 * What it removes is the specular: the diagonal white sheen and, on liquid glass, the body
 * ramp. What stays is the translucency, the fill and the luminous edge — so 毛玻璃 is a
 * softer material rather than an opaque one, which is what 减弱透明度 is for.
 */
@Composable
@ReadOnlyComposable
fun frostedGlass(): Boolean = LocalGlassStyle.current == GlassStyle.Frosted

/** 液态玻璃 lift — the shadow that separates a glass control from the page beneath it. */
object GlassLift {
    /** 主按钮 — wide keys that sit on the page itself. */
    val key =
        CssShadow(
            0.dp,
            10.dp,
            26.dp,
            0.dp,
            Color(0xFF1C243A).copy(alpha = 0.20f),
            darkColor = Color.Black.copy(alpha = 0.38f),
        )

    /** 圆形/胶囊小按钮 — enough to detach from a white surface, not enough to read as a card. */
    val control =
        CssShadow(
            0.dp,
            4.dp,
            12.dp,
            0.dp,
            Color(0xFF1C243A).copy(alpha = 0.10f),
            darkColor = Color.Black.copy(alpha = 0.28f),
        )

    /** 瘦身顶栏胶囊 — restrained light-mode lift with no heavy drop shadow bloat. */
    val toolbar =
        CssShadow(
            0.dp,
            2.dp,
            8.dp,
            0.dp,
            Color(0xFF1C243A).copy(alpha = 0.08f),
            darkColor = Color.Black.copy(alpha = 0.18f),
        )
}

/** Third registered selection tier: bright 2.5dp ice-blue outline for dense media-detail grids. */
val EmphasisSelectionBorderWidth = 2.5.dp

@Composable
fun emphasisSelectionHighlight(accent: Color = LocalAccentColors.current.accent): Color =
    lerp(Color(0xFFE2F1FF), accent.copy(alpha = 1f), 0.06f)

@Composable
fun Modifier.emphasisSelectionOutline(
    selected: Boolean,
    accent: Color = LocalAccentColors.current.accent,
    shape: Shape = AppShapes.card,
): Modifier = if (selected) border(EmphasisSelectionBorderWidth, emphasisSelectionHighlight(accent), shape) else this

/**
 * [glass], for surfaces whose fill is a gradient (hero cards, artwork tiles).
 *
 * The two accessibility materials reach this one too: 减弱透明度 replaces the gradient with
 * the opaque card plate outright, and 毛玻璃 lays its mist over the gradient so a hero tile
 * frosts along with every plain card around it.
 */
@Composable
fun Modifier.glass(
    shape: Shape,
    fill: Brush,
    border: Color? = null,
): Modifier {
    val palette = LocalPalette.current
    if (LocalMutedGlass.current) return mutedGlassControl(shape, palette.card2, border)
    val accessibility = LocalAccessibilityOptions.current
    val frosted = frostedGlass()
    val materialBorder = resolveGlassMaterialBorder(border, palette)
    val resolvedBorder =
        when {
            accessibility.increaseContrast && materialBorder != null ->
                readableSurfaceInk(materialBorder, palette.reducedFill.card, 3f)
            accessibility.opaqueGlass -> reducedTransparencyBorder(materialBorder, palette)
            frosted -> frostedMaterialBorder(materialBorder, palette)
            else -> materialBorder
        }
    return clip(shape).drawWithCache {
        val outline = shape.createOutline(size, layoutDirection, this)
        val stroke = Stroke((if (accessibility.increaseContrast) 1.dp else Dimens.hairline).toPx() * 2f)
        val frostedOverlay =
            if (frosted && !accessibility.opaqueGlass) {
                resolveFrostedMaterialTones(palette.card, palette).body
            } else {
                null
            }
        onDrawBehind {
            if (accessibility.opaqueGlass) {
                drawOutline(outline, palette.reducedFill.card)
            } else {
                drawOutline(outline, brush = fill)
                if (frostedOverlay != null) drawOutline(outline, frostedOverlay)
            }
            if (resolvedBorder != null) drawOutline(outline, resolvedBorder, style = stroke)
        }
    }
}

/** A size-relative colour field with one reflection below the main reading area. */
@Composable
internal fun Modifier.glassPageGround(): Modifier {
    val palette = LocalPalette.current
    val options = LocalAccessibilityOptions.current
    val dark = palette.isDark
    if (options.opaqueGlass || options.increaseContrast) return background(palette.background)
    val reflection = !frostedGlass() && !LocalMotionBudget.current.reduced
    return drawWithCache {
        val base =
            cssLinearGradient(
                GlassLight.DIRECTION,
                0f to if (dark) Color(0xFF172430) else Color(0xFFFAFCFD),
                0.50f to palette.background,
                1f to if (dark) Color(0xFF101C25) else Color(0xFFE4EDF3),
            )
        val lowerLight =
            cssRadialGradient(
                centerX = GlassLight.ORIGIN_X,
                centerY = GlassLight.ORIGIN_Y,
                endStop = 0.62f,
                inner = if (dark) Color(0xFF78ADB8).copy(alpha = 0.09f) else Color(0xFFBEDCD6).copy(alpha = 0.32f),
            )
        onDrawBehind {
            drawRect(base)
            drawRect(lowerLight)
        }
    }.then(if (reflection) Modifier.glassStrata(dark) else Modifier)
}

/** The default ground is painted directly at the size of the window. */
@Composable
fun AppBackdrop(
    modifier: Modifier = Modifier,
    imageUri: String? = null,
    dim: Float = DEFAULT_BACKGROUND_DIM,
    content: @Composable BoxScope.() -> Unit,
) {
    val options = LocalAccessibilityOptions.current
    if (imageUri == null || options.opaqueGlass || options.increaseContrast) {
        Box(modifier.fillMaxSize().glassPageGround(), content = content)
        return
    }
    // A wallpaper explicitly selected in Appearance has its own dimming control.
    Box(modifier.fillMaxSize().background(LocalPalette.current.background)) {
        AsyncImage(
            model = imageUri,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = dim.coerceIn(MIN_BACKGROUND_DIM, 1f) }.glassPageGround())
        content()
    }
}

/**
 * Enough of the page's ground over a wallpaper to keep body copy on a surface it was
 * designed for, while the picture still reads as a picture.
 */
const val MIN_BACKGROUND_DIM: Float = 0f
const val DEFAULT_BACKGROUND_DIM: Float = 0.72f

/** `rgba(0,0,0,.06)` divider used inside stacked form cards. */
@Composable
@ReadOnlyComposable
fun formDivider(): Color =
    if (LocalPalette.current.isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.06f)

/** Elevation presets transcribed from the prototype's `box-shadow` declarations. */
object Shadows {
    /** 首页搜索入口 `0 6px 18px rgba(90,120,180,.12)` */
    val searchBar =
        CssShadow(
            0.dp,
            6.dp,
            18.dp,
            0.dp,
            Color(0xFF5A78B4).copy(alpha = 0.12f),
            darkColor = Color.Black.copy(alpha = 0.28f),
        )

    /** 搜索页输入框 `0 6px 18px rgba(90,120,180,.15)` */
    val searchBarFocused =
        CssShadow(
            0.dp,
            6.dp,
            18.dp,
            0.dp,
            Color(0xFF5A78B4).copy(alpha = 0.15f),
            darkColor = Color.Black.copy(alpha = 0.34f),
        )

    /** 无黑幕锚定浮层 — soft diffuse shadow over bright un-dimmed pages. */
    val popover =
        CssShadow(
            0.dp,
            10.dp,
            26.dp,
            0.dp,
            Color(0xFF1C243A).copy(alpha = 0.13f),
            darkColor = Color.Black.copy(alpha = 0.36f),
        )

    /** Hero `0 10px 30px rgba(30,40,70,.18)` */
    val hero =
        CssShadow(
            0.dp,
            10.dp,
            30.dp,
            0.dp,
            Color(0xFF1E2846).copy(alpha = 0.18f),
            darkColor = Color.Black.copy(alpha = 0.36f),
        )

    /** Tab bar `0 12px 30px rgba(60,90,150,.18)` */
    val tabBar =
        CssShadow(
            0.dp,
            12.dp,
            30.dp,
            0.dp,
            Color(0xFF3C5A96).copy(alpha = 0.18f),
            darkColor = Color.Black.copy(alpha = 0.36f),
        )

    /** 用户卡 `0 8px 24px rgba(90,120,180,.12)` */
    val profileCard =
        CssShadow(
            0.dp,
            8.dp,
            24.dp,
            0.dp,
            Color(0xFF5A78B4).copy(alpha = 0.12f),
            darkColor = Color.Black.copy(alpha = 0.30f),
        )

    /**
     * 通用卡片投影 `0 6px 16px rgba(0,0,0,.22)` — the lift a poster tile or an elevated card
     * gets over artwork. Kept neutral (not accent-tinted) so callers can `copy(color = …)`
     * when a surface wants its own hue.
     */
    val card = CssShadow(0.dp, 6.dp, 16.dp, 0.dp, Color.Black.copy(alpha = 0.22f))

    /** Emphasis-button lift tinted from the active semantic accent. */
    fun primaryButton(accent: Color): CssShadow = CssShadow(0.dp, 10.dp, 24.dp, 0.dp, accent.copy(alpha = 0.30f))

    /** 详情海报 `0 10px 24px rgba(0,0,0,.25)` */
    val detailPoster = CssShadow(0.dp, 10.dp, 24.dp, 0.dp, Color.Black.copy(alpha = 0.25f))

    /** 弹层 `0 20px 44px -10px rgba(30,40,70,.3)` */
    val sheet =
        CssShadow(
            0.dp,
            20.dp,
            44.dp,
            (-10).dp,
            Color(0xFF1E2846).copy(alpha = 0.30f),
            darkColor = Color.Black.copy(alpha = 0.48f),
        )

    /** 下拉菜单 `0 16px 36px -8px rgba(30,40,70,.3)` */
    val menu =
        CssShadow(
            0.dp,
            16.dp,
            36.dp,
            (-8).dp,
            Color(0xFF1E2846).copy(alpha = 0.30f),
            darkColor = Color.Black.copy(alpha = 0.46f),
        )

    /** 播放器底部面板 `0 20px 40px rgba(0,0,0,.35)` */
    val playerPanel = CssShadow(0.dp, 20.dp, 40.dp, 0.dp, Color.Black.copy(alpha = 0.35f))

    /** 播放器设置面板 `0 20px 50px -12px rgba(30,40,70,.3)` */
    val playerSheet =
        CssShadow(
            0.dp,
            20.dp,
            50.dp,
            (-12).dp,
            Color(0xFF1E2846).copy(alpha = 0.30f),
            darkColor = Color.Black.copy(alpha = 0.50f),
        )

    /** 下一集提示 `0 16px 36px rgba(0,0,0,.4)` */
    val nextUp = CssShadow(0.dp, 16.dp, 36.dp, 0.dp, Color.Black.copy(alpha = 0.40f))

    /** 迷你播放器 `0 14px 30px rgba(0,0,0,.3)` */
    val miniPlayer = CssShadow(0.dp, 14.dp, 30.dp, 0.dp, Color.Black.copy(alpha = 0.30f))
}

/** The active theme accent carried into an emphasis-button lift. */
@Composable
@ReadOnlyComposable
fun semanticPrimaryButtonShadow(): CssShadow = Shadows.primaryButton(LocalAccentColors.current.accent)

/** A single `box-shadow` declaration, with an optional dark-theme tint so dark surfaces never halo. */
data class CssShadow(
    val offsetX: androidx.compose.ui.unit.Dp,
    val offsetY: androidx.compose.ui.unit.Dp,
    val blur: androidx.compose.ui.unit.Dp,
    val spread: androidx.compose.ui.unit.Dp,
    val color: Color,
    val darkColor: Color? = null,
) {
    fun resolvedColor(dark: Boolean): Color = if (dark) darkColor ?: color else color

    fun forTheme(dark: Boolean): CssShadow =
        if (dark && darkColor != null) copy(color = darkColor, darkColor = null) else this
}

@Composable
fun Modifier.shadow(
    shadow: CssShadow,
    shape: Shape,
): Modifier =
    cssShadow(
        shadow.offsetX,
        shadow.offsetY,
        shadow.blur,
        shadow.spread,
        shadow.resolvedColor(LocalPalette.current.isDark),
        shape,
    )

/**
 * Shared optical paint math for [Modifier.liquidGlass]:
 * - Clear/Regular vertical depth ramp with crisp top specular catch
 * - Soft inner diffuse glow just under the upper bevel
 * Borders stay flat single-color strokes rather than gradients.
 */
private fun liquidGlassBrushes(
    fill: Color,
    over: Color,
    sheen: Float,
): Pair<Brush, Brush> {
    val pale = fill.compositeOver(over).luminance() > 0.42f
    val depth = tonesFor(pale).controlDepth
    val body =
        cssLinearGradient(
            GlassLight.DIRECTION,
            0f to
                lerp(fill, Color.White, if (pale) 0.04f else 0.025f)
                    .copy(alpha = (fill.alpha + 0.015f).coerceAtMost(1f)),
            0.46f to fill,
            1f to
                lerp(fill, depth, if (pale) 0.04f else 0.06f)
                    .copy(alpha = (fill.alpha * 0.96f).coerceIn(0f, 1f)),
        )
    // Soft inner diffuse glow concentrated along the lit bevel + faint bounce from the far side.
    val gloss =
        cssLinearGradient(
            GlassLight.DIRECTION,
            0f to Color.White.copy(alpha = (if (pale) 0.06f else 0.04f) * sheen),
            0.26f to Color.White.copy(alpha = (if (pale) 0.012f else 0.008f) * sheen),
            0.78f to Color.Transparent,
            1f to Color.White.copy(alpha = (if (pale) 0.025f else 0.018f) * sheen),
        )
    return body to gloss
}

/**
 * Exact concentric corner radius for a child inset inside a [ContinuousRoundedCornerShape]
 * (`liquid-glass-compose` optical rule: `R - inset / 1.528`).
 */
fun concentricGlassRadius(
    outerRadius: androidx.compose.ui.unit.Dp,
    inset: androidx.compose.ui.unit.Dp,
): androidx.compose.ui.unit.Dp = (outerRadius.value - inset.value / 1.528f).coerceAtLeast(4f).dp

/**
 * Liquid Glass Engineering elastic press + touch glow modifier (`liquid-glass` §3 Motion).
 *
 * Unlike flat downscale presses, interactive glass expands slightly (`1.035x`) and catches a soft
 * internal specular glow under the finger, springing back cleanly on release. Respects reduced
 * motion and calm-motion preferences.
 */
@Composable
fun Modifier.liquidGlassInteractive(
    shape: Shape,
    interactionSource: androidx.compose.foundation.interaction.InteractionSource,
    enabled: Boolean = true,
    pressScale: Float = 1.035f,
): Modifier {
    val contact = remember(interactionSource) { mutableStateOf(Offset.Unspecified) }
    val pressed by interactionSource.collectVisiblePressAsState(contact)
    val options = LocalAccessibilityOptions.current
    val reduceMotion = options.reduceMotion || calmMotion() || LocalMotionBudget.current.reduced
    val useContact = !reduceMotion && !options.opaqueGlass && !options.increaseContrast
    val transition =
        androidx.compose.animation.core.updateTransition(
            targetState = enabled && pressed,
            label = "liquidGlassInteractive",
        )
    val glowAlpha =
        transition.animateFloat(
            transitionSpec = { Motion.pressSpec(targetState, reduceMotion) },
            label = "liquidGlassGlow",
        ) { active -> if (active) 1f else 0f }
    val scale =
        transition.animateFloat(
            transitionSpec = { Motion.pressSpec(targetState, reduceMotion) },
            label = "liquidGlassElasticScale",
        ) { active -> if (active && !reduceMotion) pressScale else 1f }
    return this
        .graphicsLayer {
            val s = scale.value
            scaleX = s
            scaleY = s
        }.drawWithCache {
            val outline = shape.createOutline(size, layoutDirection, this)
            val glow =
                Brush.radialGradient(
                    0f to Color.White.copy(alpha = 0.28f),
                    0.65f to Color.White.copy(alpha = 0.08f),
                    1f to Color.Transparent,
                    center = glassContact(size, if (useContact) contact.value else Offset.Unspecified),
                    radius = (maxOf(size.width, size.height) * 0.72f).coerceAtLeast(1f),
                )
            onDrawBehind {
                val a = glowAlpha.value
                if (a > 0.005f) {
                    drawOutline(outline, brush = glow, alpha = a.coerceIn(0f, 1f) * if (useContact) 1f else 0.55f)
                }
            }
        }
}

/** Animated material inputs are read during drawing, not by the enclosing screen composition. */
@Composable
fun Modifier.liquidGlass(
    shape: Shape,
    fill: () -> Color,
    border: () -> Color?,
    over: () -> Color,
    sheen: Float = 1f,
): Modifier {
    val palette = LocalPalette.current
    val options = LocalAccessibilityOptions.current
    val muted = LocalMutedGlass.current
    val frosted = frostedGlass()
    return clip(shape).drawWithCache {
        val outline = shape.createOutline(size, layoutDirection, this)
        val stroke = Stroke((if (options.increaseContrast) 1.dp else Dimens.hairline).toPx() * 2f)
        val body = fill()
        val edge = if (options.opaqueGlass) border() else resolveGlassMaterialBorder(border(), palette)
        // Reading colours here rebuilds the paint on a theme transition. Scrolling beneath
        // an unchanged control can redraw the sampled backdrop and reuse these brushes.
        when {
            muted || options.opaqueGlass -> {
                val paint =
                    if (muted) {
                        modalControlFill(body, palette, options.opaqueGlass)
                    } else {
                        reducedTransparencyFill(body, palette, over())
                    }
                val rim =
                    when {
                        options.increaseContrast ->
                            edge?.let {
                                readableSurfaceInk(
                                    it,
                                    paint.compositeOver(over()),
                                    3f,
                                )
                            }
                        muted -> modalControlBorder(edge, palette)
                        else -> reducedTransparencyBorder(edge, palette)
                    }
                onDrawBehind {
                    drawOutline(outline, paint)
                    if (rim != null) drawOutline(outline, rim, style = stroke)
                }
            }
            frosted -> {
                val brush = frostedSurfaceBrush(body, palette, GlassWeight.Strong.frostDensity)
                val rim = frostedMaterialBorder(edge, palette)
                onDrawBehind {
                    drawOutline(outline, brush)
                    if (rim != null) drawOutline(outline, rim, style = stroke)
                }
            }
            else -> {
                val (ramp, gloss) = liquidGlassBrushes(body, over(), sheen)
                onDrawBehind {
                    drawOutline(outline, ramp)
                    drawOutline(outline, gloss)
                    if (edge != null) drawOutline(outline, edge, style = stroke)
                }
            }
        }
    }
}
