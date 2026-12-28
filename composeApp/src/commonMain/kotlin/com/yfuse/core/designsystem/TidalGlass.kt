package com.yfuse.core.designsystem

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.dp

internal fun glassRim(
    dark: Boolean,
    sheen: Float,
): Brush =
    Brush.linearGradient(
        0f to Color.White.copy(alpha = (if (dark) 0.25f else 0.60f) * sheen),
        0.32f to Color.Transparent,
        0.72f to Color.Transparent,
        1f to Color(0xFF41675D).copy(alpha = 0.18f * sheen),
    )

/** A single, softly lit edge along the lower part of the ground. */
internal fun Modifier.glassStrata(dark: Boolean): Modifier =
    drawWithCache {
        val w = size.width
        val h = size.height
        val edge =
            Path().apply {
                moveTo(-0.04f * w, 0.89f * h)
                cubicTo(0.22f * w, 0.76f * h, 0.64f * w, 0.82f * h, 1.04f * w, 0.64f * h)
            }
        val reflection =
            Brush.horizontalGradient(
                0f to Color.Transparent,
                0.27f to Color.White.copy(alpha = if (dark) 0.09f else 0.60f),
                0.68f to Color.White.copy(alpha = if (dark) 0.045f else 0.22f),
                1f to Color.Transparent,
            )
        val stroke = Stroke(0.75.dp.toPx())
        onDrawBehind { drawPath(edge, reflection, style = stroke) }
    }

/** Only the reflection moves. The poster, its texture and the text stay fixed. */
@androidx.compose.runtime.Composable
internal fun Modifier.glassRibbon(enabled: Boolean = true): Modifier {
    val options = LocalAccessibilityOptions.current
    if (!enabled ||
        !options.glassFlow ||
        options.glassEconomy ||
        options.opaqueGlass ||
        !decorationAllowed()
    ) {
        return this
    }
    val phase = rememberDecorativePhase(periodMillis = 11000, label = "glassRibbon")
    val accent = LocalAccentColors.current.accent
    return drawWithCache {
        val w = size.width
        val h = size.height
        val band =
            Path().apply {
                moveTo(-w, h * 0.72f)
                cubicTo(0f, h * 0.92f, w, h * 0.25f, 2f * w, h * 0.74f)
                cubicTo(w, h * 0.36f, 0f, h * 1.04f, -w, h * 0.72f)
                close()
            }
        val light =
            Brush.verticalGradient(
                0f to Color.Transparent,
                0.52f to accent.copy(alpha = 0.12f),
                0.66f to Color.White.copy(alpha = 0.075f),
                1f to Color.Transparent,
            )
        onDrawBehind {
            val shift = kotlin.math.sin(phase.value * 6.2831855f) * w * 0.46f
            clipRect {
                translate(left = shift) { drawPath(band, light) }
            }
        }
    }
}
