package com.yfuse.feature.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SeekPositionCardTest {
    @Test
    fun liveAndBoundedTimelinesUseTheDisplayedPosition() {
        assertEquals(0L, seekCardTarget(-50, 20_000))
        assertEquals(20_000L, seekCardTarget(21_000, 20_000))
        assertEquals(21_000L, seekCardTarget(21_000, 0))
        assertEquals("1:07:09", formatTime(seekCardTarget(4_029_000, -1)))
    }

    @Test
    fun chapterUnderThumbExcludesSkipMarkersAndUsesLastDuplicate() {
        val chapters =
            listOf(
                PlaybackProgressMarker(100, "片头"),
                PlaybackProgressMarker(200, "B", chapter = true),
                PlaybackProgressMarker(100, "A", chapter = true),
                PlaybackProgressMarker(200, "C", chapter = true),
            ).chapterMarkers()
        assertNull(chapterNameAt(chapters, 99))
        assertEquals("A", chapterNameAt(chapters, 199))
        assertEquals("C", chapterNameAt(chapters, 200))
        assertEquals("C", chapterNameAt(chapters, Long.MAX_VALUE))
    }
}
