package com.yfuse.feature.player

import com.yfuse.core2.api.YBufferRangeCoverage
import com.yfuse.core2.api.YBufferRangeSource
import com.yfuse.core2.api.YBufferSnapshot
import com.yfuse.core2.api.YBufferedRange
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LocalScrubRangeTrackerTest {
    @Test
    fun reversalCanReuseAValidLateFrameButSwitchingSessionCannot() {
        assertEquals(ScrubDecodeDisposition.Display, scrubDecodeDisposition(true, true, true))
        assertEquals(ScrubDecodeDisposition.CacheOnly, scrubDecodeDisposition(true, true, false))
        assertEquals(ScrubDecodeDisposition.Discard, scrubDecodeDisposition(false, true, false))
        assertEquals(ScrubDecodeDisposition.Discard, scrubDecodeDisposition(false, true, true))
        assertEquals(ScrubDecodeDisposition.Discard, scrubDecodeDisposition(true, false, true))
    }

    @Test
    fun rapidDragsNeverAttachAnOldOrAdjacentSampleToTheNewTime() {
        val old = 60_000L to "first"
        assertNull(matchingScrubSample(720_000L, old))
        assertNull(matchingScrubSample(720_000L, 719_000L to "near"))
        assertEquals("target", matchingScrubSample(720_000L, 720_000L to "target"))
        assertNull(matchingScrubSample(180_000L, 720_000L to "late"))
    }

    @Test
    fun traceCountsOnlyADrawnMatchingSampleAndResetsWhenTheTargetMoves() {
        val trace = SeekPreviewTrace("picture", 60_000L)
        val snapshot = YBufferSnapshot(sessionId = "sample")
        trace.check(60_000L, snapshot, "", "local_file", null, 60_000L, "file")
        trace.selectedSample(60_000L)
        assertFalse(trace.targetSampleDrawn)
        trace.drawn(true)
        assertTrue(trace.targetSampleDrawn)
        trace.check(720_000L, snapshot, "", "local_file", null, 720_000L, "file")
        assertFalse(trace.targetSampleDrawn)
        trace.selectedSample(60_000L)
        trace.drawn(true)
        assertFalse(trace.targetSampleDrawn)
        trace.selectedSample(720_000L)
        trace.drawn(true)
        assertTrue(trace.targetSampleDrawn)
        trace.blocked(180_000L, "session_missing")
        assertFalse(trace.targetSampleDrawn)
    }

    @Test
    fun newestRangeSurvivesCapacityInBothDirectionsWithoutFillingGaps() {
        val tracker = LocalScrubRangeTracker()

        fun checkWindow(index: Int) {
            val start = index * 3_000L
            val snapshot =
                YBufferSnapshot(
                    sessionId = "one",
                    generation = index.toLong(),
                    coverage = YBufferRangeCoverage.ForwardOnly,
                    ranges = listOf(YBufferedRange(start, start + 1_500L)),
                )
            assertNotNull(tracker.rangeContaining(snapshot, start + 500L))
            assertNull(tracker.rangeContaining(snapshot, start + 1_500L))
            assertEquals(minOf(index + 1, 256), tracker.record(snapshot).size)
        }
        for (index in 0..300) checkWindow(index)
        val earlier =
            YBufferSnapshot(
                sessionId = "one",
                generation = 301L,
                coverage = YBufferRangeCoverage.ForwardOnly,
                ranges = listOf(YBufferedRange(0L, 1_500L), YBufferedRange(2_000_000L, 2_000_500L)),
            )
        assertNotNull(tracker.rangeContaining(earlier, 500L))
        assertNotNull(tracker.rangeContaining(earlier, 2_000_001L))
        assertEquals(256, tracker.record(earlier).size)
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
