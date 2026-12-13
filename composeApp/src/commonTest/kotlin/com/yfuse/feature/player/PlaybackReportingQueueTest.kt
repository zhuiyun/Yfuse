package com.yfuse.feature.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class PlaybackReportingQueueTest {
    @Test
    fun installedOrderAndFirstMetadataMatchSurviveDuplicatesAndForeignSessions() {
        val first = PlayerMediaItem("a", "url", "alt", "a", serverId = "one", playSessionId = "session")
        val second = first.copy(id = "b")
        val installed = listOf(first, second)
        val refreshed = second.copy(title = "new")
        val metadata =
            listOf(
                refreshed,
                first.copy(serverId = "another"),
                first.copy(playSessionId = "other"),
                second.copy(title = "later"),
            )
        val result = playbackReportingQueue(installed, metadata)
        assertSame(first, result.first())
        assertSame(refreshed, result.last())
        assertSame(installed, playbackReportingQueue(installed, installed))
    }

    @Test
    fun longReorderedPlaylistsOnlyReadMetadataOnce() {
        val queue = List(2_000) { PlayerMediaItem("id-$it", "url-$it", "", "Title") }
        val latest =
            object : AbstractList<PlayerMediaItem>() {
                var reads = 0
                override val size = queue.size

                override fun get(index: Int): PlayerMediaItem {
                    reads++
                    return queue[lastIndex - index]
                }
            }
        assertEquals(queue, playbackReportingQueue(queue, latest))
        assertEquals(queue.size, latest.reads)
    }
}
