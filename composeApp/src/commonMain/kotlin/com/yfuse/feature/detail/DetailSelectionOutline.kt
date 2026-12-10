package com.yfuse.feature.detail

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.AppShapes
import com.yfuse.core.designsystem.LocalAccentColors
import com.yfuse.core.designsystem.LocalAccessibilityOptions
import com.yfuse.core.designsystem.Motion
import com.yfuse.core.designsystem.emphasisSelectionHighlight

internal val DetailSelectionBorderWidth = 1.dp
internal val DetailCardSelectionBorderWidth = 1.dp

@Composable
internal fun detailSelectionHighlight(accent: Color = LocalAccentColors.current.accent): Color =
    emphasisSelectionHighlight(accent)

@Composable
internal fun Modifier.detailSelectionOutline(
    selected: Boolean,
    accent: Color = LocalAccentColors.current.accent,
    shape: Shape = AppShapes.card,
    width: Dp = DetailSelectionBorderWidth,
): Modifier = if (selected) border(width, detailSelectionHighlight(accent), shape) else this

/** Only a changed value fades. First composition and recycled cards are already at rest. */
@Composable
internal fun Modifier.detailValueReveal(value: String): Modifier {
    val stationary = LocalAccessibilityOptions.current.reduceMotion
    val last = remember { arrayOf(value) }
    val opacity = remember { Animatable(1f) }
    LaunchedEffect(value, stationary) {
        val changed = last[0] != value
        last[0] = value
        if (changed && !stationary) {
            opacity.snapTo(0.55f)
            opacity.animateTo(1f, Motion.tween(Motion.QUICK))
        } else {
            opacity.snapTo(1f)
        }
    }
    return graphicsLayer { alpha = opacity.value }
}
