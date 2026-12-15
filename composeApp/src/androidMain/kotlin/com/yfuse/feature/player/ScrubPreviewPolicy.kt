package com.yfuse.feature.player

import com.yfuse.core2.api.YBufferedRange

internal const val SCRUB_FRAME_INTERVAL_MS = 1_000L

/** A missing queue timestamp permits a read-only probe for the finger, never a speculative download. */
internal fun scrubTargetMs(
    positionMs: Long,
    range: YBufferedRange?,
    allowCacheProbe: Boolean,
): Long? {
    if (positionMs < 0L) return null
    val sampled = positionMs / SCRUB_FRAME_INTERVAL_MS * SCRUB_FRAME_INTERVAL_MS
    if (range != null && positionMs in range.startMs until range.endMs) return maxOf(sampled, range.startMs)
    return sampled.takeIf { allowCacheProbe }
}

/** Adjacent frames are temporary. Never cross a hole, reuse a distant frame or mark it as exact. */
internal fun <T : Any> nearbyScrubSample(
    positionMs: Long,
    sampleMs: Long,
    range: YBufferedRange?,
    lookup: (Long) -> T?,
): T? {
    if (range == null || positionMs !in range.startMs until range.endMs) return null
    val lower = positionMs / SCRUB_FRAME_INTERVAL_MS * SCRUB_FRAME_INTERVAL_MS
    val upper = lower + SCRUB_FRAME_INTERVAL_MS
    val neighbour = if (sampleMs == lower) upper else lower
    if (neighbour in range.startMs until range.endMs &&
        kotlin.math.abs(neighbour - positionMs) <= SCRUB_FRAME_INTERVAL_MS
    ) {
        lookup(neighbour)?.let { return it }
    }
    val previous = lower - SCRUB_FRAME_INTERVAL_MS
    return if (lower == positionMs && previous >= range.startMs) lookup(previous) else null
}

internal fun scrubCacheLimit(heapBytes: Long): Int = (heapBytes / 24 / (320 * 180 * 4)).coerceIn(24, 120).toInt()

/** Choose only timestamps in the current contiguous queue. Leave headroom for normal playback. */
internal fun nextWarmScrubTarget(
    positionMs: Long,
    range: YBufferedRange?,
    alreadyCached: (Long) -> Boolean,
): Long? {
    if (range == null || positionMs !in range.startMs until range.endMs || range.endMs - positionMs < 8_000L) {
        return null
    }
    val first = (positionMs / SCRUB_FRAME_INTERVAL_MS + 1) * SCRUB_FRAME_INTERVAL_MS
    val end = minOf(range.endMs - 1_000L, first + 58_000L)
    return (first..end step SCRUB_FRAME_INTERVAL_MS).firstOrNull { !alreadyCached(it) }
}

/** A brief adjacent sample bridges decoder latency, but cannot cross cache holes or media sessions. */
internal fun <T : Any> heldScrubSample(
    positionMs: Long,
    sample: Pair<Long, T>?,
    range: YBufferedRange?,
    localFile: Boolean,
): Pair<Long, T>? {
    val value = sample ?: return null
    if (kotlin.math.abs(positionMs - value.first) > 2_000L) return null
    if (!localFile &&
        (
            range == null ||
                positionMs !in range.startMs until range.endMs ||
                value.first !in range.startMs until range.endMs
        )
    ) {
        return null
    }
    return value
}
