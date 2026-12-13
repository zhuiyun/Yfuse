package com.yfuse.core.designsystem

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified

internal data class GlassOpening(
    val bounds: Rect,
    val radius: Float,
)

/** A large sheet widens just ahead of its vertical expansion. Dragging back traces the same path. */
internal fun glassOpening(
    panel: Size,
    source: Size,
    progress: Float,
    restingRadius: Float,
): GlassOpening {
    val t = progress.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
    val width = source.width.coerceIn(0f, panel.width)
    val height = source.height.coerceIn(0f, panel.height)
    val bow = t * (1f - t)
    val x = (panel.width - width) * (1f - t - 0.42f * bow).coerceAtLeast(0f) / 2f
    val y = (panel.height - height) * (1f - t + 0.18f * bow) / 2f
    val bounds = Rect(x, y, panel.width - x, panel.height - y)
    val sourceRadius = minOf(width, height) * 0.5f
    val radius = sourceRadius + (restingRadius - sourceRadius) * t
    return GlassOpening(bounds, radius.coerceIn(0f, minOf(bounds.width, bounds.height).coerceAtLeast(0f) / 2f))
}

/** A slight glint lives on the moving boundary only, never on the text. */
internal fun openingEdgeLight(progress: Float): Float {
    val t = progress.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: return 0f
    return 4f * t * (1f - t)
}

internal fun lensHighlightCenter(
    rect: Rect,
    edge: Float,
): Offset {
    val direction = edge.takeIf { it.isFinite() }?.coerceIn(-1f, 1f) ?: 0f
    return Offset(rect.center.x + rect.width * 0.24f * direction, rect.top + rect.height * 0.04f)
}

/** Minimum touch targets can extend outside the visible material. Keep the light inside its edge. */
internal fun glassContact(
    size: Size,
    point: Offset,
): Offset {
    if (!point.isSpecified || !point.x.isFinite() || !point.y.isFinite()) {
        return Offset(size.width * 0.5f, size.height * 0.35f)
    }
    return Offset(
        point.x.coerceIn(size.width * 0.08f, size.width * 0.92f),
        point.y.coerceIn(size.height * 0.12f, size.height * 0.88f),
    )
}
