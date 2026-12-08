package com.yfuse.core.designsystem

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Lightweight width policy that stays usable from common code and pure unit tests. */
enum class WindowWidthTier {
    Compact,
    Medium,
    Expanded,
}

object WindowWidthBreakpoints {
    val medium = 600.dp
    val foldableExpanded = 700.dp
    val expanded = 840.dp
}

/** Compact below 600dp, Medium from 600dp through 839.999dp, Expanded from 840dp. */
fun windowWidthTier(width: Dp): WindowWidthTier =
    when {
        width < WindowWidthBreakpoints.medium -> WindowWidthTier.Compact
        width < WindowWidthBreakpoints.expanded -> WindowWidthTier.Medium
        else -> WindowWidthTier.Expanded
    }

/** A short landscape phone still needs the full width for its content. */
fun useNavigationRail(
    width: Dp,
    height: Dp,
): Boolean = width >= WindowWidthBreakpoints.expanded && height >= 480.dp

/**
 * Whether the window has enough width and height for two-pane list/detail and settings
 * layouts: expanded tablets in any orientation, plus unfolded book-style foldables
 * (700dp+ wide with at least 520dp height, excluding short landscape phones).
 */
fun useDualPaneLayout(
    width: Dp,
    height: Dp,
): Boolean =
    useNavigationRail(width, height) ||
        (width >= WindowWidthBreakpoints.foldableExpanded && height >= 520.dp)

/**
 * The width one card of a horizontal rail takes at [width], from the compact size it was
 * designed at.
 *
 * A rail sized only for a phone leaves a tablet or an unfolded foldable with a strip of cards in
 * the middle of a wide page and the rest of the width empty, which reads as a layout that was
 * never asked about the window it is in. Each rail names its own compact width and how much it
 * may grow, so the rail fills more of a wider window instead of adding margin around itself.
 *
 * The growth is capped: a rail is a peek at more content, and a card wider than [max] would stop
 * showing that there is more to the side.
 */
fun railCardWidth(
    width: Dp,
    compact: Dp,
    max: Dp = compact,
    grow: Float = 0.34f,
): Dp {
    if (max <= compact) return compact
    val extra = (width - WindowWidthBreakpoints.medium).coerceAtLeast(0.dp)
    return (compact + extra * grow).coerceIn(compact, max)
}
