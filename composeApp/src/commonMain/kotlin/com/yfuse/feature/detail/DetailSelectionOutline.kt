package com.yfuse.feature.detail

import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.AppShapes
import com.yfuse.core.designsystem.EmphasisSelectionBorderWidth
import com.yfuse.core.designsystem.LocalAccentColors
import com.yfuse.core.designsystem.emphasisSelectionHighlight

internal val DetailSelectionBorderWidth = EmphasisSelectionBorderWidth
internal val DetailCardSelectionBorderWidth = 1.5.dp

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
