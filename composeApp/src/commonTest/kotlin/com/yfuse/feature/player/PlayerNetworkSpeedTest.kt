package com.yfuse.feature.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PlayerNetworkSpeedTest {
    @Test
    fun measures_received_bytes_over_the_actual_interval_including_idle_seconds() {
        assertEquals(1_250_000L, playerReceiveBytesPerSecond(500, 2_500_500, 2_000))
        assertEquals(0L, playerReceiveBytesPerSecond(500, 500, 1_000))
    }

    @Test
    fun unsupported_reset_and_invalid_intervals_have_no_speed() {
        assertNull(playerReceiveBytesPerSecond(-1, 100, 1_000))
        assertNull(playerReceiveBytesPerSecond(100, -1, 1_000))
        assertNull(playerReceiveBytesPerSecond(100, 50, 1_000))
        assertNull(playerReceiveBytesPerSecond(100, 200, 0))
    }

    @Test
    fun displays_decimal_bytes_per_second_and_distinguishes_unavailable_from_idle() {
        assertEquals("—", playerNetworkSpeedLabel(null))
        assertEquals("0 B/s", playerNetworkSpeedLabel(0))
        assertEquals("999 B/s", playerNetworkSpeedLabel(999))
        assertEquals("1 KB/s", playerNetworkSpeedLabel(1_000))
        assertEquals("999 KB/s", playerNetworkSpeedLabel(999_999))
        assertEquals("1.0 MB/s", playerNetworkSpeedLabel(1_000_000))
        assertEquals("2.4 MB/s", playerNetworkSpeedLabel(2_480_000))
    }
}
