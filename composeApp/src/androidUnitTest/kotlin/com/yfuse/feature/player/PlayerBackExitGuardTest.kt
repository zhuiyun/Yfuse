package com.yfuse.feature.player

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PlayerBackExitGuardTest {
    @Test fun firstBackArmsAndSecondWithinWindowConfirmsExit() {
        val guard = PlayerBackExitGuard(confirmWindowMs = 2_000L)
        assertFalse(guard.isArmed(1_000L))
        assertFalse(guard.onBackPressed(1_000L))
        assertTrue(guard.isArmed(2_500L))
        assertTrue(guard.onBackPressed(2_500L))
        assertFalse(guard.isArmed(2_500L))
    }

    @Test fun secondBackAfterWindowExpiresReArmsInsteadOfExiting() {
        val guard = PlayerBackExitGuard(confirmWindowMs = 2_000L)
        assertFalse(guard.onBackPressed(1_000L))
        assertFalse(guard.isArmed(3_001L))
        assertFalse(guard.onBackPressed(3_001L))
        assertTrue(guard.isArmed(4_000L))
        assertTrue(guard.onBackPressed(5_001L))
    }

    @Test fun resetClearsArmedState() {
        val guard = PlayerBackExitGuard(confirmWindowMs = 2_000L)
        assertFalse(guard.onBackPressed(1_000L))
        assertTrue(guard.isArmed(1_500L))
        guard.reset()
        assertFalse(guard.isArmed(1_500L))
        assertFalse(guard.onBackPressed(1_500L))
    }
}
