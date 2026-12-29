package com.yfuse.feature.library

import kotlin.math.max

/** The fewest posters a row may have. */
internal const val GRID_MIN_COLUMNS = 2

/** The densest a phone's grid goes; from here small posters omit the rating badge. */
internal const val GRID_DENSE_COLUMNS = 5

/** A 2:3 poster is half as tall again as it is wide. */
internal const val GRID_POSTER_ASPECT = 1.5f

/** 2 to 5 columns on a phone; a wider window may go as dense as its adaptive layout already was. */
internal fun gridColumnRange(adaptiveColumns: Int): IntRange =
    GRID_MIN_COLUMNS..max(GRID_DENSE_COLUMNS, adaptiveColumns)

/** How many columns `GridCells.Adaptive(minTile)` lays [available] pixels out in, [spacing] apart. */
internal fun adaptiveGridColumns(
    available: Float,
    minTile: Float,
    spacing: Float,
): Int = if (minTile <= 0f) 1 else ((available + spacing) / (minTile + spacing)).toInt().coerceAtLeast(1)

/**
 * Clamps a remembered column count to what the current pane width can comfortably render without
 * mutating the user's saved preference (e.g., a tablet's 7-column choice inside a narrow split pane).
 */
internal fun clampedGridColumns(
    savedColumns: Int?,
    availableWidthPx: Float,
    minTilePx: Float,
    minReadableTilePx: Float,
    spacingPx: Float,
): Int? {
    val saved = savedColumns ?: return null
    if (availableWidthPx <= 0f || minTilePx <= 0f) return saved
    val adaptive = adaptiveGridColumns(availableWidthPx, minTilePx, spacingPx)
    val readableCap =
        if (minReadableTilePx > 0f) {
            adaptiveGridColumns(availableWidthPx, minReadableTilePx, spacingPx)
        } else {
            gridColumnRange(adaptive).last
        }
    val maxForPane = max(GRID_MIN_COLUMNS, minOf(gridColumnRange(adaptive).last, readableCap))
    return saved.coerceIn(GRID_MIN_COLUMNS, maxForPane)
}

/** At five across the rating badge would cover too much of the artwork. */
internal fun gridShowsRating(columns: Int): Boolean = columns < GRID_DENSE_COLUMNS
