package com.yfuse.app

import com.russhwolf.settings.MapSettings
import com.yfuse.core.personal.PersonalLibraryRepository
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PendingRemovalsTest {
    @Test
    fun replacingUndoToastAccumulatesDownloadsAndIgnoresStaleDismissals() {
        val owner = PersonalLibraryRepository(MapSettings())
        val queue = PendingRemovals()
        queue.stage(owner, owner.scopeToken, setOf("A"))
        val old = assertNotNull(queue.pending)
        queue.stage(owner, owner.scopeToken, setOf("B", "C"))
        assertFalse(queue.take(old))
        val batch = assertNotNull(queue.pending)
        assertEquals(setOf("A", "B", "C"), batch.downloads)
        assertTrue(queue.take(batch))
        assertNull(queue.pending)
        assertFalse(queue.take(batch))
    }
}
