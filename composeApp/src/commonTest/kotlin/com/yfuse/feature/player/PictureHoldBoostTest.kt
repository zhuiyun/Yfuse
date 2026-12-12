package com.yfuse.feature.player

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PictureHoldBoostTest {
    @Test
    fun the_whole_picture_respects_the_same_speed_switch() {
        for (width in listOf(360, 900)) {
            for (fraction in listOf(0f, 0.1f, 0.39f, 0.4f, 0.5f, 0.9f, 1f)) {
                assertTrue(pictureHoldBoostEnabled(width * fraction, width, true))
                assertFalse(pictureHoldBoostEnabled(width * fraction, width, false))
            }
        }
    }

    @Test
    fun invalid_or_outside_positions_do_not_start_a_hold() {
        for (x in listOf(Float.NaN, Float.POSITIVE_INFINITY, -1f, 901f)) {
            assertFalse(pictureHoldBoostEnabled(x, 900, true))
        }
        assertFalse(pictureHoldBoostEnabled(0f, 0, true))
    }
}
