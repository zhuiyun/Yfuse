package com.yfuse.core.designsystem

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.dp

@Composable
fun floatingLightEnabled(): Boolean {
    val options = LocalAccessibilityOptions.current
    return options.glassLight &&
        !options.glassEconomy &&
        !options.opaqueGlass &&
        LocalRouteVisible.current &&
        !LocalMotionBudget.current.reduced
}

// The caller owns the position and clock. No frame loop, blur pass or input layer.
fun DrawScope.lightPool(
    tint: Color,
    at: Offset,
    radius: Float,
    strength: Float,
    aspect: Float = 1f,
) {
    if (strength <= 0f || radius <= 0f || aspect <= 0f) return
    val brush =
        Brush.radialGradient(
            0f to tint,
            0.42f to tint.copy(alpha = tint.alpha * 0.45f),
            1f to tint.copy(alpha = 0f),
            center = at,
            radius = radius,
        )
    scale(1f, aspect, at) {
        drawCircle(brush, radius, at, alpha = strength.coerceIn(0f, 1f))
    }
}

@Composable
fun Modifier.floatingLight(
    shape: Shape,
    active: Boolean = true,
    tint: Color = LocalArtworkAccent.current ?: LocalAccentColors.current.accent,
    strength: Float = 0.32f,
): Modifier {
    if (!floatingLightEnabled()) return this
    val still = LocalAccessibilityOptions.current.reduceMotion || LocalMotionBudget.current.reduced
    val level =
        animateFloatAsState(
            if (active) 1f else 0f,
            Motion.settle(still),
            label = "floatingLight",
        )
    val peak = strength * if (LocalPalette.current.isDark) 1f else 0.55f
    return drawWithCache {
        val outline = shape.createOutline(size, layoutDirection, this)
        val radius = minOf(size.width * 0.60f, size.height * 1.3f, 140.dp.toPx()).coerceAtLeast(1f)
        val source = Offset(size.width * 0.55f, size.height * 1.04f)
        val brush =
            Brush.radialGradient(
                0f to tint,
                0.45f to tint.copy(alpha = tint.alpha * 0.38f),
                1f to tint.copy(alpha = 0f),
                center = source,
                radius = radius,
            )
        onDrawBehind {
            val alpha = level.value.coerceIn(0f, 1f) * peak
            if (alpha > 0f) drawOutline(outline, brush, alpha = alpha)
        }
    }
}
