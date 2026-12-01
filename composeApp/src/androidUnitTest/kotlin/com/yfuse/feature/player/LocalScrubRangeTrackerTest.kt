package com.yfuse.feature.player

import com.yfuse.core2.api.YBufferRangeCoverage
import com.yfuse.core2.api.YBufferRangeSource
import com.yfuse.core2.api.YBufferSnapshot
import com.yfuse.core2.api.YBufferedRange
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class LocalScrubRangeTrackerTest {
    @Test
    fun rapidDragRetainsItsDecodedFrameUntilThereIsANearerAuthorizedSample() {
        val cached = mutableMapOf(30_000L to "first")
        assertEquals(30_000L to "first", selectDragPreviewSample(42_000L, 30_000L, true, cached::get))
        assertNull(selectDragPreviewSample(42_000L, 30_000L, false, cached::get))
        cached[41_000L] = "near"
        assertEquals(41_000L to "near", selectDragPreviewSample(42_000L, 30_000L, true, cached::get))
        cached.clear()
        assertNull(selectDragPreviewSample(42_000L, 30_000L, true, cached::get))
    }

    @Test
    fun transientSeekSnapshotRetainsOnlyTheNamedOwnersRanges() {
        val tracker = LocalScrubRangeTracker()
        val range = YBufferedRange(4_000L, 10_000L)
        val before =
            YBufferSnapshot(
                sessionId = "first",
                generation = 1L,
                coverage = YBufferRangeCoverage.ForwardOnly,
                ranges = listOf(range),
            )
        tracker.record(before)
        val seeking = YBufferSnapshot(sessionId = before.sessionId)
        assertEquals(range, tracker.rangeContaining(seeking, 5_000L))
        assertNull(tracker.rangeContaining(seeking, 12_000L))
        val resumed = before.copy(generation = 2L, ranges = listOf(YBufferedRange(15_000L, 20_000L)))
        assertEquals(range, tracker.rangeContaining(resumed, 5_000L))
        assertNull(tracker.rangeContaining(YBufferSnapshot(sessionId = "second"), 5_000L))
        tracker.record(before)
        assertNull(tracker.rangeContaining(YBufferSnapshot(), 5_000L))
    }

    @Test
    fun `observed forward ranges remain eligible when rewinding within the same generation`() {
        val tracker = LocalScrubRangeTracker()
        val atTenSeconds =
            YBufferSnapshot(
                sessionId = "s1",
                generation = 1L,
                source = YBufferRangeSource.YCoreQueue,
                coverage = YBufferRangeCoverage.ForwardOnly,
                ranges = listOf(YBufferedRange(10_000L, 35_000L)),
            )
        tracker.record(atTenSeconds)

        // The first scrub starts at 25s, after the forward range moved past the rewind target.
        val atTwentyFiveSeconds =
            atTenSeconds.copy(ranges = listOf(YBufferedRange(25_000L, 50_000L)))
        val range = tracker.rangeContaining(atTwentyFiveSeconds, 18_000L)
        assertNotNull(range)
        assertEquals(YBufferedRange(10_000L, 50_000L), range)
        // Unbuffered future stays rejected.
        assertNull(tracker.rangeContaining(atTwentyFiveSeconds, 55_000L))

        // A seek within the same session bumps generation but keeps previously observed ranges
        // eligible so immediate rewind/micro-adjustments can still decode from local bytes.
        val afterSeek =
            atTwentyFiveSeconds.copy(
                generation = 2L,
                ranges = listOf(YBufferedRange(60_000L, 85_000L)),
            )
        assertNotNull(tracker.rangeContaining(afterSeek, 18_000L))
        assertNotNull(tracker.rangeContaining(afterSeek, 65_000L))
        // Unbuffered gaps remain rejected.
        assertNull(tracker.rangeContaining(afterSeek, 55_000L))

        // Switching playback session clears earlier ranges.
        val nextSession =
            afterSeek.copy(
                sessionId = "s2",
                generation = 1L,
                ranges = listOf(YBufferedRange(120_000L, 145_000L)),
            )
        assertNull(tracker.rangeContaining(nextSession, 18_000L))
        assertNotNull(tracker.rangeContaining(nextSession, 125_000L))
    }
}
