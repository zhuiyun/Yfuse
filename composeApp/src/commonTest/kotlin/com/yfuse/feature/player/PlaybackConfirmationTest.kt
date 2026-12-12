package com.yfuse.feature.player

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PlaybackConfirmationTest {
    @Test fun lateRemoteAckAndLocalTimeoutCannotConfirmPreferences() =
        runTest {
            var current = true
            assertFalse(
                confirmTrackChange("en", {
                    delay(250)
                    current = false
                    true
                }, { error("local") }, { "en" }, { current }),
            )
            assertFalse(confirmTrackChange("en", null, {}, { "zh" }, { true }))
            var selected = "zh"
            launch {
                delay(150)
                selected = "en"
            }
            assertTrue(confirmTrackChange("en", null, { assertEquals("en", it) }, { selected }, { true }))
        }

    @Test fun slowOutputOnlyGetsTheLatestValueAndOneRetry() =
        runTest {
            val changes = Channel<Int>(Channel.CONFLATED)
            val sent = mutableListOf<Int>()
            changes.trySend(1)
            launch {
                delay(20)
                repeat(99) { changes.trySend(it + 2) }
                changes.close()
            }
            deliverVolumeChanges(changes, { true }) {
                sent += it
                delay(100)
                sent.size == 3
            }
            assertEquals(listOf(1, 100, 100), sent)
        }

    @Test fun receiverReplacementStopsRetries() =
        runTest {
            val changes = Channel<Int>(Channel.CONFLATED)
            changes.trySend(27)
            changes.close()
            var owner = true
            var sends = 0
            deliverVolumeChanges(changes, { owner }) {
                owner = false
                sends++
                false
            }
            assertEquals(1, sends)
        }

    @Test fun abandonedAndRejectedChoicesNeverWriteToAnEngine() =
        runTest {
            assertFalse(confirmTrackChange("a", null, { error("write") }, { "a" }, { false }))
            assertFalse(confirmTrackChange("b", { false }, { error("write") }, { "b" }, { true }))
        }
}
