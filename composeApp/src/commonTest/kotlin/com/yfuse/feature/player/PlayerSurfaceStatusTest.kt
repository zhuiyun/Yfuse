package com.yfuse.feature.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlayerSurfaceStatusTest {
    private val slowLink = PlaybackDiagnostics(networkBitsPerSecond = 2_080_000L, bitrateBitsPerSecond = 13_347_310L)
    private val fastLink = PlaybackDiagnostics(networkBitsPerSecond = 18_000_000L, bitrateBitsPerSecond = 6_224_456L)

    @Test
    fun starting_switching_items_and_rebuffering_do_not_show_routine_messages() {
        for (index in listOf(0, 1)) {
            val state = PlaybackState(currentIndex = index, buffering = false, diagnostics = fastLink)
            assertFalse(showPlaybackNetworkWarning(state, waitingForPicture = true, reconnecting = false))
            val rebuffering = state.copy(buffering = true)
            assertFalse(showPlaybackNetworkWarning(rebuffering, waitingForPicture = false, reconnecting = false))
        }
        assertFalse(showPlaybackNetworkWarning(PlaybackState(), waitingForPicture = true, reconnecting = false))
    }

    @Test
    fun a_measured_shortfall_only_matters_while_waiting_for_playback() {
        val state = PlaybackState(buffering = false, diagnostics = slowLink)
        assertFalse(showPlaybackNetworkWarning(state, waitingForPicture = false, reconnecting = false))
        assertTrue(showPlaybackNetworkWarning(state, waitingForPicture = true, reconnecting = false))
        val rebuffering = state.copy(buffering = true)
        assertTrue(showPlaybackNetworkWarning(rebuffering, waitingForPicture = false, reconnecting = false))
    }

    @Test
    fun reconnects_and_terminal_states_do_not_show_a_bandwidth_warning() {
        val state = PlaybackState(buffering = true, diagnostics = slowLink)
        assertFalse(showPlaybackNetworkWarning(state, waitingForPicture = true, reconnecting = true))
        val ended = state.copy(ended = true)
        val failed = state.copy(error = "片源不可用")
        assertFalse(showPlaybackNetworkWarning(ended, waitingForPicture = false, reconnecting = false))
        assertFalse(showPlaybackNetworkWarning(failed, waitingForPicture = false, reconnecting = false))
    }

    @Test
    fun a_transition_lands_in_the_fitted_picture_only_when_its_size_is_known() {
        val sized = PlaybackState(videoHeight = 1_080, diagnostics = PlaybackDiagnostics(videoWidth = 1_920))
        assertEquals(1_920f / 1_080f, transitionAspectRatio(VideoScaleMode.Fit, sized))
        assertNull(transitionAspectRatio(VideoScaleMode.Fill, sized))
        assertNull(transitionAspectRatio(VideoScaleMode.Fit, PlaybackState()))
    }
}
