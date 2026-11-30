package com.yfuse.app

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AppForegroundActivityTrackerTest {
    @Test
    fun `foreground stays true while PlayerActivity covers MainActivity`() {
        val tracker = AppForegroundActivityTracker()
        val mainActivity = Any()
        val playerActivity = Any()

        assertFalse(tracker.foreground)
        assertTrue(tracker.onActivityStarted(mainActivity))
        assertTrue(tracker.onActivityStarted(playerActivity))
        assertTrue(tracker.onActivityStopped(mainActivity, changingConfigurations = false))
        assertTrue(tracker.foreground)

        // Configuration change on the sole foreground activity does not mark the app backgrounded,
        // even when the old activity is destroyed before the recreated activity starts.
        assertTrue(tracker.onActivityStopped(playerActivity, changingConfigurations = true))
        assertTrue(tracker.onActivityDestroyed(playerActivity, changingConfigurations = true))
        assertTrue(tracker.foreground)
        val recreatedPlayer = Any()
        assertTrue(tracker.onActivityStarted(recreatedPlayer))

        // Destroying the last activity without a configuration change transitions to background.
        assertFalse(tracker.onActivityDestroyed(recreatedPlayer, changingConfigurations = false))
        assertFalse(tracker.foreground)

        assertTrue(tracker.onActivityStarted(recreatedPlayer))
        assertTrue(tracker.foreground)

        // Only stopping the last started activity without recreating transitions to background.
        assertFalse(tracker.onActivityStopped(recreatedPlayer, changingConfigurations = false))
        assertFalse(tracker.foreground)

        assertTrue(tracker.onActivityStarted(recreatedPlayer))
        assertTrue(tracker.foreground)
    }
}
