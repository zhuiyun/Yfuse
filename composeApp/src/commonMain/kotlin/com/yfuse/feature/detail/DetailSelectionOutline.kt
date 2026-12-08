package com.yfuse.feature.detail

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import com.yfuse.core.designsystem.AppShapes
import com.yfuse.core.designsystem.EmphasisSelectionBorderWidth
import com.yfuse.core.designsystem.LocalAccentColors
import com.yfuse.core.designsystem.emphasisSelectionHighlight
import com.yfuse.core.designsystem.emphasisSelectionOutline

/** Delegates to the design-system third selection tier ([emphasisSelectionOutline]). */
internal val DetailSelectionBorderWidth = EmphasisSelectionBorderWidth

@Composable
internal fun detailSelectionHighlight(accent: Color = LocalAccentColors.current.accent): Color =
    emphasisSelectionHighlight(accent)

@Composable
internal fun Modifier.detailSelectionOutline(
    selected: Boolean,
    accent: Color = LocalAccentColors.current.accent,
    shape: Shape = AppShapes.card,
): Modifier = emphasisSelectionOutline(selected = selected, accent = accent, shape = shape)
