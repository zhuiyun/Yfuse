package com.yfuse.feature.player

/**
 * The current item's repeat count after a playback-output generation change: 0 when
 * [previousItemIndex] does not match [currentItemIndex] - a genuine new item, whether the tap's
 * first one or the next one autoplaying into the same engine - or one more than
 * [previousRepeatCount] when it does, meaning the same item reported another generation.
 * outputEvidenceGeneration bumping on a rebuffer recovery, without the item changing, is the
 * chief reason for the latter; only the former is a real startup worth a fresh
 * `playback_startup_stage` (see the `stage` function in ObservePlaybackStartup).
 */
internal fun nextOutputRepeatCount(
    previousItemIndex: Int?,
    currentItemIndex: Int,
    previousRepeatCount: Int,
): Int = if (previousItemIndex == currentItemIndex) previousRepeatCount + 1 else 0
