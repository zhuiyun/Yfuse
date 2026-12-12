package com.yfuse.feature.player

internal data class PreviewPlacement(
    val left: Int,
    val tip: Float,
)

internal fun previewPlacement(
    track: Int,
    card: Int,
    fraction: Float,
    inset: Int,
): PreviewPlacement {
    val available = track.coerceAtLeast(0)
    val width = card.coerceIn(0, available)
    val margin = inset.coerceIn(0, (available - width) / 2)
    val centre = available * (fraction.takeIf { it.isFinite() } ?: 0f).coerceIn(0f, 1f)
    val left = (centre - width / 2f).toInt().coerceIn(margin, available - width - margin)
    return PreviewPlacement(left, centre - left)
}
