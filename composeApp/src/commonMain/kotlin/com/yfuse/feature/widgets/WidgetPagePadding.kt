package com.yfuse.feature.widgets

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Align the page header and every section, with at most 1200dp of readable content. */
internal fun widgetHomeHorizontalPadding(width: Dp): Dp =
    maxOf(
        when {
            width < 600.dp -> 16.dp
            width < 840.dp -> 24.dp
            else -> 32.dp
        },
        (width - 1200.dp) / 2,
    )
