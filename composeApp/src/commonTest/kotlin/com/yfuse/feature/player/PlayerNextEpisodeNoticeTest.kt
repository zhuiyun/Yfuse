package com.yfuse.feature.player

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PlayerNextEpisodeNoticeTest {
    private val first = PlaybackTimelineIdentity(4, "server", "A")
    private val next = PlaybackTimelineIdentity(5, "server", "B")

    @Test
    fun only_a_forward_handoff_waiting_for_its_first_picture_can_show_the_notice() {
        val handoff = NextEpisodeHandoff()
        assertFalse(handoff.awaitingNext(first, true))
        assertFalse(handoff.awaitingNext(first, false))
        assertTrue(handoff.awaitingNext(next, true))
        assertTrue(handoff.awaitingNext(next, true))
        assertFalse(handoff.awaitingNext(next, false))
        assertFalse(handoff.awaitingNext(next, true))
        assertFalse(handoff.awaitingNext(first, true))
        assertFalse(handoff.awaitingNext(next.copy(queueIndex = 8), true))
    }

    @Test
    fun queue_reindex_source_switch_and_an_already_ready_episode_stay_quiet() {
        val handoff = NextEpisodeHandoff()
        assertFalse(handoff.awaitingNext(first, false))
        val moved = first.copy(queueIndex = first.queueIndex + 1)
        assertFalse(handoff.awaitingNext(moved, true))
        assertFalse(handoff.awaitingNext(moved.copy(serverId = "backup"), true))
        val ready = next.copy(queueIndex = moved.queueIndex + 1)
        assertFalse(handoff.awaitingNext(ready, false))
        assertFalse(handoff.awaitingNext(ready, true))
    }
}
