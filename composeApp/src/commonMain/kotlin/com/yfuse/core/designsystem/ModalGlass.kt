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

/** Every panel and its ink use the same fallback on blur-only platforms. */
@Composable
internal fun panelGlassMaterial(dark: Boolean = LocalPalette.current.isDark): GlassMaterial {
    // A menu must keep the same optics when opened from different routes.
    val options = LocalAccessibilityOptions.current
    val reduced = LocalMotionBudget.current.reduced || options.glassEconomy
    return remember(dark, reduced, options.glassRefraction, options.glassDensity) {
        val base = GlassMaterialPreset.Frosted.material(dark)
        base.copy(
            blur =
                if (reduced) {
                    14f
                } else if (dark) {
                    32f
                } else {
                    28f
                },
            refraction = if (reduced || !options.glassRefraction) 0f else 2.4f,
            saturation =
                if (reduced) {
                    1f
                } else if (dark) {
                    1.15f
                } else {
                    1.22f
                },
            rim = if (dark) 0.31f else 0.58f,
            opacity =
                if (dark) {
                    0.72f + (options.glassDensity - 1) * 0.035f
                } else {
                    0.59f +
                        (options.glassDensity - 1) * 0.06f
                },
        )
    }
}

@Composable
fun Modifier.mutedGlassPanel(
    shape: Shape = LocalGlassMaterialPreset.current.panelShape,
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
    val material = materialOverride ?: panelGlassMaterial(dark)
    val resolved = if (backdrop == null || !supportsGlassRefraction) material.forUnfilteredBackdrop() else material
    return paintGlassPanel(shape, backdrop, resolved, dark, opaque)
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
    val material = panelGlassMaterial(dark).copy(scrim = 0f)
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
    CompositionLocalProvider(LocalMutedGlass provides true, LocalGlassAppearance provides dark) {
        SurfaceContentTheme(colors) {
            Column(surface.then(inside), content = content)
        }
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
        material.contentPalette(background, opaque)
    }

internal fun GlassMaterial.rimBrush(dark: Boolean): Brush {
    val optics = this
    val rimStart = (optics.rim * if (dark) 0.86f else 1.0f).coerceIn(0f, 0.92f)
    val rimSide = (optics.rim * (0.14f + optics.prism * 0.40f)).coerceIn(0f, 0.45f)
    val rimEnd = (optics.rim * (0.56f + optics.prism * 0.34f)).coerceIn(0f, 0.72f)
    // The brightest edge faces the app's one light ([GlassLight]): Compose's default linear
    // gradient already runs from the top-left corner to the bottom-right one, which is that
    // direction, so this needs no explicit start/end.
    return Brush.linearGradient(
        0f to lerp(Color.White, Color(0xFFBCF9EB), optics.prism).copy(alpha = rimStart),
        0.31f to Color.White.copy(alpha = rimSide),
        0.81f to lerp(Color.White, Color(0xFFDBA9FF), optics.prism).copy(alpha = rimSide),
        1f to lerp(Color.White, Color(0xFFFFD9BC), optics.prism).copy(alpha = rimEnd),
    )
}

@Composable
private fun Modifier.paintGlassPanel(
    shape: Shape,
    backdrop: BackdropState?,
    material: GlassMaterial,
    dark: Boolean,
    opaque: Boolean,
): Modifier {
    val body = material.panelBody(dark, opaque)
    val optics = material
    val rim = remember(material, dark) { material.rimBrush(dark) }
    val face =
        remember(body, opaque, dark) {
            val lift =
                if (opaque) {
                    0f
                } else if (dark) {
                    0.055f
                } else {
                    0.09f
                }
            Brush.linearGradient(
                0f to Color.White.copy(alpha = lift).compositeOver(body),
                0.34f to body,
                0.76f to body.copy(alpha = (body.alpha + 0.025f).coerceAtMost(1f)),
                1f to Color.White.copy(alpha = lift * 0.42f).compositeOver(body),
            )
        }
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
                                backdropLimit = optics.backdropLimit,
                                grain = optics.preset.grain / (1f - body.alpha).coerceAtLeast(0.3f),
                            )
                        } else {
                            null
                        },
                )
            } else {
                Modifier
            },
        ).clip(shape)
        .background(face)
        .glassMaterialFinish(optics, dark, opaque)
        .floatingLight(shape, active = !opaque && !LocalMotionBudget.current.reduced, strength = 0.14f)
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
