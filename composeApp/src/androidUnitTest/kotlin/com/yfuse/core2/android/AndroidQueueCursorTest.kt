package com.yfuse.core2.android

import com.yfuse.core2.api.YMediaItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AndroidQueueCursorTest {
    @Test
    fun pause_before_or_after_the_end_notification_preserves_the_current_item() {
        assertTrue(mayAdvanceEndedItem(true, false, true, null))
        assertFalse(mayAdvanceEndedItem(true, false, true, pendingPlay = false))
        assertFalse(mayAdvanceEndedItem(true, false, false, null))
        assertTrue(mayAdvanceEndedItem(true, false, false, pendingPlay = true))
        assertFalse(mayAdvanceEndedItem(true, true, true, pendingPlay = true))
        assertFalse(mayAdvanceEndedItem(false, false, true, null))
    }

    @Test
    fun inserting_history_and_reordering_the_catalog_keep_the_same_active_media() {
        val current = YMediaItem("e2", "https://media/e2")
        val previous = YMediaItem("e1", "https://media/e1")
        val next = YMediaItem("e3", "https://media/e3")
        var items = listOf(current)
        var index: Int by AndroidQueueCursor(current.id) { items }
        items = listOf(previous, current, next)
        assertEquals(1, index)
        index = 2
        items = listOf(next, previous, current)
        assertEquals(0, index)
        assertEquals(next.id, items[index].id)
    }

    @Test
    fun repeatedStateTicksReadOneSlotUntilThePlayingItemMoves() {
        val catalog = List(2_000) { YMediaItem("id-$it", "https://media/$it") }.toMutableList()
        var reads = 0
        val items =
            object : AbstractList<YMediaItem>() {
                override val size get() = catalog.size

                override fun get(index: Int): YMediaItem {
                    reads++
                    return catalog[index]
                }
            }
        var index by AndroidQueueCursor(catalog.last().id) { items }
        assertEquals(1_999, index)
        reads = 0
        repeat(100) { assertEquals(1_999, index) }
        assertEquals(100, reads)

        val moved = catalog.removeAt(catalog.lastIndex)
        catalog.add(1, moved)
        assertEquals(1, index)
        index = 10
        val selected = catalog.removeAt(10)
        assertFailsWith<IllegalStateException> { items[index] }
        catalog.add(0, selected)
        assertEquals(0, index)
    }
}
