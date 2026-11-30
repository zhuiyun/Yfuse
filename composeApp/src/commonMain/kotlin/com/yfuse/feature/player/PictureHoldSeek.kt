package com.yfuse.feature.player

internal enum class PictureHoldAction { Rewind, SpeedBoost, None }

internal fun pictureHoldAction(
    x: Float,
    width: Int,
): PictureHoldAction =
    when {
        width <= 0 || !x.isFinite() || x < 0f || x > width -> PictureHoldAction.None
        x < width * 0.4f -> PictureHoldAction.Rewind
        else -> PictureHoldAction.SpeedBoost
    }

internal const val PICTURE_REWIND_STEP_MS = 1_000L
internal const val PICTURE_REWIND_INTERVAL_MS = 200L
