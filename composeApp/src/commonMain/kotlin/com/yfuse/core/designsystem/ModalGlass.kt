package com.yfuse.core.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
    val material = (materialOverride ?: LocalGlassMaterials.current.forTheme(dark)).normalized(dark)
    // One definition of the fill, shared with the ink decision in [GlassMaterial.resolvedInk], so
    // the text colour is always chosen against the surface that is actually painted.
    val body = material.panelBody(dark, opaque)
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
    val rimStart = (material.rim * if (dark) 0.86f else 1.0f).coerceIn(0f, 0.92f)
    val rimSide = (material.rim * (0.14f + material.prism * 0.40f)).coerceIn(0f, 0.45f)
    val rimEnd = (material.rim * (0.56f + material.prism * 0.34f)).coerceIn(0f, 0.72f)
    // Directional top/bottom specular rim with softened lateral flanks (`optics.md` §4).
    val rim =
        Brush.verticalGradient(
            0f to lerp(Color.White, Color(0xFFBCF9EB), material.prism).copy(alpha = rimStart),
            0.22f to Color.White.copy(alpha = rimSide),
            0.78f to lerp(Color.White, Color(0xFFDBA9FF), material.prism).copy(alpha = rimSide),
            1f to lerp(Color.White, Color(0xFFFFD9BC), material.prism).copy(alpha = rimEnd),
        )
    val modalRefractionStrength = if (material.refraction > 0f) maxOf(material.refraction, 16f) else 16f
    return this
        .then(
            if (!opaque && backdrop != null) {
                Modifier.backdropBlur(
                    backdrop,
                    shape,
                    radius = material.blur.dp,
                    saturation = material.saturation,
                    refraction =
                        BackdropRefraction(
                            edgeX = 0.14f,
                            edgeY = 0.18f,
                            strength = modalRefractionStrength.dp,
                            fluted = material.fluted,
                            fluteWidth = material.fluteWidth.dp,
                        ),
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
            // Upper-bevel inner diffuse glow + delicate lower bounce (`optics.md` §3–§4).
            Brush.verticalGradient(
                0f to
                    Color.White.copy(
                        alpha =
                            if (opaque) {
                                0f
                            } else if (dark) {
                                0.12f
                            } else {
                                0.24f
                            },
                    ),
                0.24f to
                    Color.White.copy(
                        alpha =
                            if (opaque) {
                                0f
                            } else if (dark) {
                                0.03f
                            } else {
                                0.06f
                            },
                    ),
                0.76f to Color.Transparent,
                1f to
                    Color.White.copy(
                        alpha =
                            if (opaque) {
                                0f
                            } else if (dark) {
                                0.05f
                            } else {
                                0.09f
                            },
                    ),
            ),
        ).glassMaterialFinish(material, dark, opaque)
        .then(
            if (LocalAccessibilityOptions.current.increaseContrast) {
                Modifier.border(1.dp, contentColorForSurface(body), shape)
            } else {
                Modifier.border(maxOf(material.rimWidth, 0.9f).dp, rim, shape)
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
