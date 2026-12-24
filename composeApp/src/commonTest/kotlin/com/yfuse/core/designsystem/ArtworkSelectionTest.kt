package com.yfuse.core.designsystem

import kotlin.test.Test
import kotlin.test.assertSame

class ArtworkSelectionTest {
    @Test
    fun changingBackupDoesNotResetSuccessfulPainterOrLeakAcrossPrimaryRequests() {
        val selection = ArtworkSelection()
        val original = listOf("primary", "backup")
        val updated = listOf("primary", "new")
        val other = listOf("other", "backup")
        assertSame(updated, selection.resolve(updated))
        selection.record(original, "primary")
        assertSame(original, selection.resolve(updated))
        selection.record(original, "backup")
        assertSame(updated, selection.resolve(updated))
        assertSame(other, selection.resolve(other))
        assertSame(emptyList<String>(), selection.resolve(emptyList()))
    }
}
