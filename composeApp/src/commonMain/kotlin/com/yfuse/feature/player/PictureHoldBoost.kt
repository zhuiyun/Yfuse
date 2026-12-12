package com.yfuse.feature.player

/** A picture hold never seeks. The same switch covers the left, centre and right regions. */
internal fun pictureHoldBoostEnabled(
    x: Float,
    width: Int,
    enabled: Boolean,
): Boolean = enabled && width > 0 && x.isFinite() && x >= 0f && x <= width
