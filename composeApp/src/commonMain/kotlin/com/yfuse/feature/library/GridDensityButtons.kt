package com.yfuse.feature.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.glass
import com.yfuse.core.designsystem.pressable
import com.yfuse.core.designsystem.touchTarget
import com.yfuse.core.designsystem.ThemeText as Text

/** The grid options' − / +: the same thing the pinch does, one column at a time. */
@Composable
internal fun GridDensityButtons(
    shown: Int,
    range: IntRange,
    onStep: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        GridDensityButton(glyph = "−", label = "缩小海报", enabled = shown < range.last) { onStep(1) }
        GridDensityButton(glyph = "+", label = "放大海报", enabled = shown > range.first) { onStep(-1) }
    }
}

@Composable
private fun GridDensityButton(
    glyph: String,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val palette = LocalPalette.current
    Box(
        Modifier
            .pressable(
                enabled = enabled,
                focusShape = DensityKeyFocusShape,
                onClickLabel = label,
                onClick = onClick,
            ).touchTarget()
            .size(DensityKeySize)
            .glass(CircleShape)
            .graphicsLayer { alpha = if (enabled) 1f else DISABLED_ALPHA },
        contentAlignment = Alignment.Center,
    ) {
        Text(glyph, style = AppTypography.body.strong, color = palette.text, maxLines = 1)
    }
}

private const val DISABLED_ALPHA = 0.4f

/** The − / + key's visible circle; its touch slot around it is the full 48dp. */
private val DensityKeySize = 30.dp

/**
 * The key's circle, centred in its 48dp slot: the press tint and the focus ring outline what is
 * seen, not the slot around it.
 */
private object DensityKeyFocusShape : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline {
        val diameter = minOf(with(density) { DensityKeySize.toPx() }, size.width, size.height)
        val left = (size.width - diameter) / 2f
        val top = (size.height - diameter) / 2f
        return Outline.Rounded(
            RoundRect(left, top, left + diameter, top + diameter, CornerRadius(diameter / 2f)),
        )
    }
}
