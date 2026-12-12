package com.yfuse.feature.player

/** Sample 72 cell centres. Store only a scalar, never frame pixels. */
internal inline fun previewPeakLuma(
    width: Int,
    height: Int,
    pixel: (Int, Int) -> Int,
): Int {
    require(width > 0 && height > 0)
    var peak = 0
    for (row in 0 until 6) {
        for (col in 0 until 12) {
            val color = pixel((2 * col + 1) * width / 24, (2 * row + 1) * height / 12)
            val r = (color ushr 16) and 255
            val g = (color ushr 8) and 255
            val b = color and 255
            peak = maxOf(peak, (54 * r + 183 * g + 19 * b) shr 8)
        }
    }
    return peak
}
