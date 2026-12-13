package com.yfuse.core2.android

import com.yfuse.core2.api.YPlayer
import java.lang.reflect.Proxy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AndroidRouterCommandTest {
    @Test
    fun oldPlaybackCommandsCannotConsumeANewerIntentWithTheSameValue() {
        val intent = PendingRouterCommand<AndroidRouterCommand.SetPlayback>()
        repeat(10_000) { step ->
            val play = step % 2 == 0
            val stale = intent.offer(AndroidRouterCommand.SetPlayback(play))
            val reverse = intent.offer(AndroidRouterCommand.SetPlayback(!play))
            val newest = intent.offer(AndroidRouterCommand.SetPlayback(play))
            assertFalse(intent.consume(stale))
            assertFalse(intent.consume(reverse))
            assertEquals(play, intent.latest()?.requested)
            assertTrue(intent.consume(newest))
            assertNull(intent.latest())
            assertFalse(intent.consume(newest))
        }
    }

    @Test
    fun returningToTheSameEpisodeDoesNotReviveAnEarlierSelection() {
        val queue = PendingRouterCommand<AndroidRouterCommand.SelectItem>()
        val first = queue.offer(AndroidRouterCommand.SelectItem("one"))
        val second = queue.offer(AndroidRouterCommand.SelectItem("two"))
        val latest = queue.offer(AndroidRouterCommand.SelectItem("one"))
        assertEquals(first, latest)
        assertFalse(queue.consume(first))
        assertFalse(queue.consume(second))
        assertTrue(queue.consume(latest))
        assertNull(queue.latest())
    }

    @Test
    fun anOldDecoderCannotChangeTheRouteOrAdvanceItsReplacement() {
        val outgoing = player()
        val replacement = player()
        val pending =
            listOf(
                AndroidRouterCommand.Advance(outgoing, 10L),
                AndroidRouterCommand.FallbackFromTunnel(outgoing, 1_000L),
                AndroidRouterCommand.FallbackToSoftware(outgoing, 2_000L),
                AndroidRouterCommand.FallbackToEnhanced(outgoing, 3_000L),
                AndroidRouterCommand.AdaptiveTransition(outgoing, 4_000L, null),
            )
        pending.forEach { command ->
            assertTrue(command.belongsTo(outgoing))
            assertFalse(command.belongsTo(null))
            assertFalse(command.belongsTo(replacement))
        }
    }

    /** Ownership checks must not call into a released decoder, even for equality. */
    private fun player(): YPlayer =
        Proxy.newProxyInstance(YPlayer::class.java.classLoader, arrayOf(YPlayer::class.java)) { _, _, _ ->
            error("A retired player was called")
        } as YPlayer
}
