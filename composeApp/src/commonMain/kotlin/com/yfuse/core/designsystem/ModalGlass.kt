package com.yfuse.core.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp

internal val LocalDialogBackdrop = staticCompositionLocalOf<BackdropState?> { null }
internal val LocalMutedGlass = staticCompositionLocalOf { false }

/**
 * Dialogs occupy another window, so only the page (never the dialog itself) is captured.
 *
 * Only panels that really sample the page hold a capture request. Multiple dialogs share
 * that recording, and the final dismissal drops the old frame before another route opens.
 */
@Composable
internal fun DialogBackdropHost(content: @Composable () -> Unit) {
    val backdrop = rememberBackdropState()
    val motionHost = remember { DialogMotionHost() }
    CompositionLocalProvider(LocalDialogBackdrop provides backdrop, LocalDialogMotionHost provides motionHost) {
        Box(
            Modifier
                .fillMaxSize()
                .trackDialogOrigin(motionHost)
                .backdropSource(backdrop, record = { backdrop.frames.hasModalReaders }),
        ) { content() }
    }
}

/** Low-reflection liquid glass; refraction and diffusion affect the page, never the text. */
@Composable
fun Modifier.mutedGlassPanel(
    shape: Shape = AppShapes.sheet,
    samplePage: Boolean = true,
    dark: Boolean = LocalPalette.current.isDark,
    materialOverride: GlassMaterial? = null,
    translucentOverVideo: Boolean = false,
): Modifier {
    // In-window player panels must never sample a root layer that contains themselves.
    val backdrop = LocalDialogBackdrop.current.takeIf { samplePage }
    // Video already sits under the UI in the compositor. A dark tint can let it through
    // without capturing the root layer (which would include the popup itself).
    val opaque =
        LocalAccessibilityOptions.current.opaqueGlass ||
            (backdrop?.active != true && !(translucentOverVideo && !samplePage))
    if (!opaque && backdrop != null) {
        DisposableEffect(backdrop) {
            backdrop.frames.openModal()
            onDispose { backdrop.frames.closeModal() }
        }
    }
    val material = materialOverride ?: glassMaterialsFor(dark)
    return paintGlassPanel(shape, backdrop, material, dark, opaque)
}

/** The caller supplies a page layer recorded below the menu in the same window. */
@Composable
internal fun PageGlassMenu(
    shape: Shape,
    backdrop: BackdropState?,
    modifier: Modifier,
    inside: Modifier,
    progress: () -> Float,
    anchorInRoot: Rect? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val page = LocalPalette.current
    val dark = LocalGlassAppearance.current ?: page.isDark
    val material = glassMaterialsFor(dark)
    val opaque = LocalAccessibilityOptions.current.opaqueGlass || backdrop?.active != true
    val colors = rememberPopupPalette(material, page, dark, opaque)
    val source =
        anchorInRoot?.takeUnless {
            it.isEmpty ||
                LocalAccessibilityOptions.current.reduceMotion ||
                calmMotion() ||
                LocalMotionBudget.current.reduced
        }
    val reveal =
        Modifier.dialogMotion(
            controlBounds = source,
            controlInRoot = true,
            morphControlSize = source != null,
            progress = progress,
        )
    val surface = modifier.then(reveal).paintGlassPanel(shape, backdrop, material, dark, opaque)
    SurfaceContentTheme(colors) {
        Column(surface.then(inside), content = content)
    }
}

/** Palette for an overlay that floats over the page without the dialog window's dim layer. */
@Composable
internal fun rememberPopupPalette(
    material: GlassMaterial,
    page: Palette,
    dark: Boolean,
    opaque: Boolean,
): Palette =
    remember(material, page, dark, opaque) {
        val theme = if (dark) DarkPalette else LightPalette
        val background = theme.copy(background = page.background)
        if (opaque) material.contentPalette(background, true) else material.copy(scrim = 0f).contentPalette(background)
    }

@Composable
private fun Modifier.paintGlassPanel(
    shape: Shape,
    backdrop: BackdropState?,
    material: GlassMaterial,
    dark: Boolean,
    opaque: Boolean,
): Modifier {
    // One definition of the fill, shared with the ink decision in [GlassMaterial.resolvedInk], so
    // the text colour is always chosen against the surface that is actually painted.
    val body = material.panelBody(dark, opaque)
    val detailed =
        !opaque &&
            !LocalMotionBudget.current.reduced &&
            !frostedGlass() &&
            !LocalAccessibilityOptions.current.increaseContrast &&
            !calmMotion()
    val optics =
        if (detailed) {
            material.copy(
                blur = (material.blur * 1.12f).coerceAtMost(26f),
                refraction = (material.refraction * 1.32f).coerceAtMost(8f),
                rim = (material.rim + 0.065f).coerceAtMost(1f),
                prism = maxOf(0.12f, material.prism),
            )
        } else {
            material
        }
    // Low-haze, low-opacity recipes (e.g. Lens / Clear / Prism) let high-contrast artwork pass
    // straight through behind modal copy. A gentle theme-matched readability wash stabilizes text
    // legibility over busy posters without muddying the refractive rim.
    val lowHazeWashAlpha =
        if (!opaque && material.blur < 12f && material.opacity < 0.35f) {
            val blurFactor = ((12f - material.blur) / 12f).coerceIn(0f, 1f)
            val opacityFactor = ((0.35f - material.opacity) / 0.35f).coerceIn(0f, 1f)
            (0.22f * blurFactor * opacityFactor).coerceIn(0.06f, 0.22f)
        } else {
            0f
        }
    val lowHazeWashColor =
        (if (dark) DarkPalette.background else LightPalette.background).copy(alpha = lowHazeWashAlpha)
    val rimStart = (optics.rim * if (dark) 0.86f else 1.0f).coerceIn(0f, 0.92f)
    val rimSide = (optics.rim * (0.14f + optics.prism * 0.40f)).coerceIn(0f, 0.45f)
    val rimEnd = (optics.rim * (0.56f + optics.prism * 0.34f)).coerceIn(0f, 0.72f)
    // The brightest edge faces the app's one light ([GlassLight]): Compose's default linear
    // gradient already runs from the top-left corner to the bottom-right one, which is that
    // direction, so this needs no explicit start/end.
    val rim =
        Brush.linearGradient(
            0f to lerp(Color.White, Color(0xFFBCF9EB), optics.prism).copy(alpha = rimStart),
            0.31f to Color.White.copy(alpha = rimSide),
            0.81f to lerp(Color.White, Color(0xFFDBA9FF), optics.prism).copy(alpha = rimSide),
            1f to lerp(Color.White, Color(0xFFFFD9BC), optics.prism).copy(alpha = rimEnd),
        )
    val bevelAlpha = if (opaque) 0f else 1f
    return this
        .then(
            if (!opaque && backdrop != null) {
                Modifier.backdropBlur(
                    backdrop,
                    shape,
                    radius = optics.blur.dp,
                    saturation = optics.saturation,
                    refraction =
                        if (optics.refraction > 0f || optics.fluted > 0f) {
                            BackdropRefraction(
                                edgeX = 0.10f,
                                edgeY = 0.13f,
                                strength = optics.refraction.dp,
                                fluted = optics.fluted,
                                fluteWidth = optics.fluteWidth.dp,
                            )
                        } else {
                            null
                        },
                )
            } else {
                Modifier
            },
        ).clip(shape)
        .background(
            Brush.verticalGradient(
                0f to body,
                0.55f to body.copy(alpha = (body.alpha + 0.02f).coerceAtMost(1f)),
                1f to body.copy(alpha = (body.alpha + 0.05f).coerceAtMost(1f)),
            ),
        ).then(
            if (lowHazeWashAlpha > 0f) {
                Modifier.background(lowHazeWashColor)
            } else {
                Modifier
            },
        ).background(
            Brush.linearGradient(
                0f to Color.White.copy(alpha = bevelAlpha * if (dark) 0.065f else 0.14f),
                0.32f to Color.Transparent,
                0.82f to Color.Transparent,
                1f to Color.White.copy(alpha = bevelAlpha * if (dark) 0.025f else 0.05f),
            ),
        ).glassMaterialFinish(optics, dark, opaque)
        // The body and bevel gradients above are smooth by construction, which is exactly the
        // case 8-bit OLED banding shows up in — a wide dark panel under a slow vertical ramp.
        // The grain dithers the ramp below the quantisation step; it costs one AGSL pass and
        // switches itself off under 减弱透明度 / a reduced motion budget.
        .cinemaDitherGrain()
        .then(
            if (LocalAccessibilityOptions.current.increaseContrast) {
                Modifier.border(1.dp, contentColorForSurface(body), shape)
            } else {
                Modifier.border(material.rimWidth.dp, rim, shape)
            },
        )
}

/** Nested controls inherit the modal's quiet material, including callers with white fills. */
@Composable
internal fun Modifier.mutedGlassControl(
    shape: Shape,
    fill: Color,
    border: Color?,
): Modifier {
    val palette = LocalPalette.current
    val options = LocalAccessibilityOptions.current
    val body = modalControlFill(fill, palette, options.opaqueGlass)
    val edge =
        if (options.increaseContrast) {
            border?.let { readableSurfaceInk(it, body.compositeOver(palette.background), minimum = 3f) }
        } else {
            modalControlBorder(border, palette)
        }
    return clip(shape)
        .background(body)
        .then(
            if (edge != null) {
                Modifier.border(if (options.increaseContrast) 1.dp else 0.5.dp, edge, shape)
            } else {
                Modifier
            },
        )
}
