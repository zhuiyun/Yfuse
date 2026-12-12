package com.yfuse.feature.player

import kotlin.math.abs
import kotlin.math.roundToLong
import kotlin.time.TimeSource

/** How long after its latest step a run of taps on one side still adds up. */
internal const val DOUBLE_TAP_BURST_WINDOW_MS = 900L

/** Which third of the picture [x] is in: -1 the rewinding side, 1 the forward side, 0 the middle. */
internal fun pictureThird(
    x: Float,
    width: Int,
): Int =
    when {
        x < width / 3f -> -1
        x > width * 2f / 3f -> 1
        else -> 0
    }

/**
 * 双击快进快退, several in a row.
 *
 * A double tap on a side starts a burst of one step. While the burst lasts —
 * [DOUBLE_TAP_BURST_WINDOW_MS] after its latest step — every further tap on the same side adds a step
 * of its own: a single tap, or another double tap, which counts as the two taps it is. Before, only
 * whole double taps added up, so the third tap of a run did nothing and the fourth seeked once.
 */
internal class DoubleTapSeekBurst(
    private val nowMs: () -> Long = monotonicMillis(),
) {
    /** -1 rewinding, 1 fast-forwarding; 0 before the first burst. */
    var direction: Int = 0
        private set

    /** How far the burst has moved in all, for the HUD. */
    var totalMs: Long = 0L
        private set

    private var lastStepAtMs: Long? = null

    fun reset() {
        direction = 0
        totalMs = 0L
        lastStepAtMs = null
    }

    /** Whether a tap going [direction] now would add to the running burst. */
    fun continues(direction: Int): Boolean {
        val last = lastStepAtMs ?: return false
        return direction != 0 && this.direction == direction && nowMs() - last < DOUBLE_TAP_BURST_WINDOW_MS
    }

    /** Records [taps] taps going [direction], each worth [stepMs], and returns how far to move for them. */
    fun add(
        direction: Int,
        stepMs: Long,
        taps: Int,
        availableMs: Long = Long.MAX_VALUE,
    ): Long {
        val continuing = continues(direction)
        val moved = minOf(availableMs, if (continuing) stepMs * taps else stepMs)
        totalMs = if (continuing) totalMs + moved else moved
        this.direction = direction
        lastStepAtMs = nowMs()
        return moved
    }
}

private fun monotonicMillis(): () -> Long {
    val origin = TimeSource.Monotonic.markNow()
    return { origin.elapsedNow().inWholeMilliseconds }
}

// Keep small adjustments at the old scale. Beyond 5% of the picture, add a
// quadratic distance term. A full sweep spans at most ten minutes or one item.
private const val SWIPE_FINE_SPAN_MS = 90_000L
private const val SWIPE_FULL_SPAN_MS = 600_000L
private const val SWIPE_FINE_FRACTION = 0.05
private const val SWIPE_CANCEL_FRACTION = 0.005

/**
 * Measure from the original position, even after reaching a timeline boundary.
 * A return to the starting area cancels without seeking the advancing player.
 */
internal fun pictureSwipeTarget(
    originMs: Long,
    travelPx: Float,
    widthPx: Int,
    durationMs: Long,
): Long {
    if (durationMs <= 0L) return originMs.coerceAtLeast(0L)
    val origin = originMs.coerceIn(0L, durationMs)
    if (widthPx <= 0 || !travelPx.isFinite()) return origin
    val distance = (abs(travelPx.toDouble()) / widthPx).coerceAtMost(1.0)
    if (distance <= SWIPE_CANCEL_FRACTION) return origin
    val fine = minOf(durationMs, SWIPE_FINE_SPAN_MS)
    val extra = minOf(durationMs, SWIPE_FULL_SPAN_MS) - fine
    val ramp = (distance - SWIPE_FINE_FRACTION).coerceAtLeast(0.0) / (1.0 - SWIPE_FINE_FRACTION)
    val delta = (distance * fine + ramp * ramp * extra).roundToLong()
    return if (travelPx < 0f) origin - minOf(origin, delta) else origin + minOf(durationMs - origin, delta)
}
