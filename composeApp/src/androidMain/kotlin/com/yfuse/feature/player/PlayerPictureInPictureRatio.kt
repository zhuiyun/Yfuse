package com.yfuse.feature.player

internal fun pictureInPictureAspectRatioDimensions(
    width: Int,
    height: Int,
): Pair<Int, Int> {
    if (width <= 0 || height <= 0) return 16 to 9
    val ratio = width.toDouble() / height.toDouble()
    return when {
        ratio < MIN_PICTURE_IN_PICTURE_ASPECT_RATIO -> 100 to 239
        ratio > MAX_PICTURE_IN_PICTURE_ASPECT_RATIO -> 239 to 100
        else -> {
            var left = width
            var right = height
            while (right != 0) {
                val remainder = left % right
                left = right
                right = remainder
            }
            width / left to height / left
        }
    }
}

private const val MIN_PICTURE_IN_PICTURE_ASPECT_RATIO = 1.0 / 2.39
private const val MAX_PICTURE_IN_PICTURE_ASPECT_RATIO = 2.39
