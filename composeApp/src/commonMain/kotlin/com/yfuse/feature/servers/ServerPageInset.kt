package com.yfuse.feature.servers

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** The header and results share one edge, including when a large font switches cards to rows. */
internal fun serverPageInset(
    width: Dp,
    rows: Boolean,
    minimum: Dp,
): Dp {
    val readableWidth = if (rows) 760.dp else 1180.dp
    val gutter =
        if (width >= 840.dp) {
            32.dp
        } else if (width >= 600.dp) {
            24.dp
        } else {
            minimum
        }
    return maxOf(minimum, gutter, (width - readableWidth) / 2)
}

internal const val SERVER_LARGE_TEXT_SCALE = 1.3f
