package com.yfuse.feature.player

/** A step stays eligible while its preview is visible. Its owner cancels on timeout or a new jump. */
internal suspend fun <T : Any> readScrubFrame(
    localFile: Boolean,
    stepPreview: Boolean,
    targetChanged: suspend (Long) -> Boolean,
    focused: Boolean = false,
    decode: suspend () -> T?,
): T? {
    var frame = decode()
    var delayMs = 180L
    val maxDelayMs = 720L
    while (frame == null && !localFile && (stepPreview || delayMs <= maxDelayMs)) {
        if (targetChanged(delayMs)) return null
        frame = decode()
        delayMs = if (stepPreview) (delayMs * 2).coerceAtMost(maxDelayMs) else delayMs * 2
    }
    // A stationary primary preview can miss while a cache block is being committed.
    // Give it one last read. Neighbour cells, local files and superseded targets never poll here.
    if (focused && frame == null && !stepPreview && !localFile && !targetChanged(maxDelayMs)) {
        return decode()
    }
    return frame
}
