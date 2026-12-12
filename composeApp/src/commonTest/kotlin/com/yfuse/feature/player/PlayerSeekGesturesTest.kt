package com.yfuse.feature.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PlayerSeekGesturesTest {
    @Test
    fun burstWindowHasAnExclusiveDeadline() {
        for (elapsed in listOf(899L, 900L, 901L)) {
            var clock = 10000L
            val taps = DoubleTapSeekBurst { clock }
            taps.add(1, 10000L, 1)
            clock += elapsed
            assertEquals(elapsed < 900L, taps.continues(1))
            taps.add(1, 10000L, 1)
            assertEquals(if (elapsed < 900L) 20000L else 10000L, taps.totalMs)
        }
    }

    private var now = 0L
    private val burst = DoubleTapSeekBurst(nowMs = { now })

    @Test
    fun swipe_is_reversible_even_after_hitting_the_timeline_boundary() {
        assertEquals(120_000L, pictureSwipeTarget(100_000L, 900f, 900, 120_000L))
        assertEquals(100_000L, pictureSwipeTarget(100_000L, 0f, 900, 120_000L))
        assertEquals(48_269L, pictureSwipeTarget(100_000L, -450f, 900, 120_000L))
        assertEquals(0L, pictureSwipeTarget(10_000L, -900f, 900, 120_000L))
        assertEquals(10_000L, pictureSwipeTarget(10_000L, 0f, 900, 120_000L))
    }

    @Test
    fun swipe_handles_unknown_duration_and_invalid_geometry_without_jumping() {
        assertEquals(5_000L, pictureSwipeTarget(5_000L, Float.NaN, 900, 20_000L))
        assertEquals(5_000L, pictureSwipeTarget(5_000L, 900f, 0, 20_000L))
        assertEquals(5_000L, pictureSwipeTarget(5_000L, 900f, 900, 0L))
        assertEquals(Long.MAX_VALUE, pictureSwipeTarget(Long.MAX_VALUE - 1L, 900f, 900, Long.MAX_VALUE))
    }

    @Test
    fun aDoubleTapStartsABurstOfOneStep() {
        assertEquals(10_000L, burst.add(direction = 1, stepMs = 10_000L, taps = 2))
        assertEquals(10_000L, burst.totalMs)
    }

    @Test
    fun everyFurtherTapOnTheSameSideAddsAStep() {
        burst.add(direction = 1, stepMs = 10_000L, taps = 2)
        now += 500L
        assertTrue(burst.continues(1))
        assertEquals(10_000L, burst.add(direction = 1, stepMs = 10_000L, taps = 1))
        now += 500L
        // A second double tap inside the run is two of its taps.
        assertEquals(20_000L, burst.add(direction = 1, stepMs = 10_000L, taps = 2))
        assertEquals(40_000L, burst.totalMs)
    }

    @Test
    fun theOtherSideTheMiddleOrAPauseStartOver() {
        burst.add(direction = 1, stepMs = 10_000L, taps = 2)
        assertFalse(burst.continues(-1))
        assertFalse(burst.continues(0))
        now += DOUBLE_TAP_BURST_WINDOW_MS
        assertFalse(burst.continues(1))
        assertEquals(10_000L, burst.add(direction = -1, stepMs = 10_000L, taps = 2))
        assertEquals(10_000L, burst.totalMs)
    }

    @Test
    fun nothingContinuesBeforeTheFirstBurst() {
        assertFalse(burst.continues(1))
        assertFalse(burst.continues(-1))
    }

    @Test
    fun shortSwipesKeepTheOldPrecisionAndLongSwipesCoverMinutes() {
        val start = 1_000_000L
        val duration = 7_200_000L

        fun delta(px: Float) = pictureSwipeTarget(start, px, 1_000, duration) - start

        assertEquals(0L, delta(5f))
        assertEquals(3_600L, delta(40f))
        assertEquals(4_500L, delta(50f))
        assertEquals(45_104L, delta(250f))
        assertEquals(159_432L, delta(500f))
        assertEquals(600_000L, delta(1_000f))
        assertEquals(-600_000L, delta(-1_500f))
    }

    @Test
    fun distanceIsMonotoneSymmetricAndIndependentOfPixelDensity() {
        val start = 900_000L
        for (duration in listOf(1_800_000L, 7_200_000L, Long.MAX_VALUE)) {
            var previous = 0L
            for (x in 0..1_000) {
                val forward = pictureSwipeTarget(start, x.toFloat(), 1_000, duration) - start
                assertTrue(forward >= previous)
                assertEquals(forward, start - pictureSwipeTarget(start, -x.toFloat(), 1_000, duration))
                assertEquals(forward, pictureSwipeTarget(start, 3f * x, 3_000, duration) - start)
                previous = forward
            }
        }
    }

    @Test
    fun shortClipsStayProportionalAndDoNotJumpToTheEndOnSmallDrags() {
        assertEquals(7_500L, pictureSwipeTarget(0L, 250f, 1_000, 30_000L))
        assertEquals(15_000L, pictureSwipeTarget(0L, 500f, 1_000, 30_000L))
        assertEquals(30_000L, pictureSwipeTarget(0L, 1_000f, 1_000, 30_000L))
        assertEquals(23_830L, pictureSwipeTarget(0L, 250f, 1_000, 120_000L))
        assertEquals(0L, pictureSwipeTarget(300L, -500f, 1_000, 30_000L))
    }

    @Test
    fun thirdsSplitThePicture() {
        assertEquals(-1, pictureThird(10f, 900))
        assertEquals(0, pictureThird(450f, 900))
        assertEquals(1, pictureThird(890f, 900))
    }
}
