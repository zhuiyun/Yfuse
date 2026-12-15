package com.yfuse.feature.player

import com.yfuse.core2.api.YBufferedRange
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ScrubPreviewPolicyTest {
    @Test
    fun heldFrameNeverCrossesAHoleOrFollowsADistantJump() {
        val sample = 10_000L to "decoded"
        val range = YBufferedRange(9_000L, 15_000L)
        assertEquals(sample, heldScrubSample(11_800L, sample, range, false))
        assertNull(heldScrubSample(13_000L, sample, range, false))
        assertNull(heldScrubSample(11_000L, sample, YBufferedRange(10_500L, 15_000L), false))
        assertNull(heldScrubSample(11_000L, sample, null, false))
        assertNull(heldScrubSample<String>(11_000L, null, range, false))
        assertEquals(sample, heldScrubSample(11_000L, sample, null, true))
    }

    @Test
    fun aHeldDragCanProbeLocalBytesWhileTheAudioQueueIsEmpty() {
        assertEquals(7_000L, scrubTargetMs(7_833, null, true))
        assertEquals(8_000L, scrubTargetMs(8_237, null, true))
        assertNull(scrubTargetMs(8_237, null, false))
        assertEquals(8_237L, scrubTargetMs(8_237, YBufferedRange(8_237, 8_300), false))
        assertNull(scrubTargetMs(-1, null, true))
    }

    @Test
    fun substituteIsAtMostOneSecondAwayInTheSameContiguousRange() {
        val range = YBufferedRange(10_000, 20_000)
        assertEquals(11_000L, nearbyScrubSample(10_500, 10_000, range) { it })
        assertEquals(18_000L, nearbyScrubSample(19_000, 19_000, range) { it })
        assertNull(nearbyScrubSample(19_001, 19_000, range) { it })
        assertNull(nearbyScrubSample(20_000, 20_000, range) { it })
        assertNull(nearbyScrubSample(10_500, 10_000, null) { it })
    }

    @Test
    fun warmingIsBoundedAndStopsOnThinBuffers() {
        assertNull(nextWarmScrubTarget(5_000, YBufferedRange(5_000, 12_000)) { false })
        val range = YBufferedRange(0, 85_000)
        assertEquals(6_000L, nextWarmScrubTarget(5_000, range) { false })
        assertEquals(7_000L, nextWarmScrubTarget(5_000, range) { it == 6_000L })
        assertNull(nextWarmScrubTarget(5_000, range) { it < 66_000 })
        assertEquals(24, scrubCacheLimit(128L * 1024 * 1024))
        assertEquals(120, scrubCacheLimit(1L shl 30))
    }
}
