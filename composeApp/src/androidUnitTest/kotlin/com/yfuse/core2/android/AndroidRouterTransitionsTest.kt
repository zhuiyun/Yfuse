package com.yfuse.core2.android

import com.yfuse.core2.api.YBufferSnapshot
import com.yfuse.core2.api.YChapter
import com.yfuse.core2.api.YOutputEvidenceResetReason
import com.yfuse.core2.api.YPlaybackPhase
import com.yfuse.core2.api.YPlayerDiagnostics
import com.yfuse.core2.api.YPlayerState
import com.yfuse.core2.api.YTrack
import com.yfuse.core2.api.YTrackType
import com.yfuse.core2.subtitle.YSubtitleCue
import com.yfuse.core2.subtitle.YSubtitlePayload
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AndroidRouterTransitionsTest {
    @Test
    fun firstFrameOfNewEpisodeCannotShowTheOldSubtitleOrBuffer() {
        val cues = listOf(YSubtitleCue("one", 0, 5_000_000, YSubtitlePayload.Text("first episode")))
        val previous =
            YPlayerState(
                phase = YPlaybackPhase.Ready,
                playing = true,
                playbackRequested = true,
                positionMs = 51_000,
                durationMs = 60_000,
                bufferedPositionMs = 58_000,
                bufferSnapshot = YBufferSnapshot(sessionId = "old"),
                speed = 1.5f,
                itemCount = 2,
                audioTracks = listOf(YTrack("a", YTrackType.Audio, "old audio")),
                subtitleTracks = listOf(YTrack("s", YTrackType.Subtitle, "old text")),
                subtitleCues = cues,
                secondarySubtitleCues = cues,
                secondarySubtitleTrackId = "s",
                chapters = listOf(YChapter(1_000, "old chapter")),
                diagnostics = YPlayerDiagnostics(outputEvidenceGeneration = 9, videoOutputVerified = true),
            )
        val next = previous.preparingQueueItem(1, 3)
        assertEquals(YPlaybackPhase.Preparing, next.phase)
        assertTrue(next.playbackRequested && next.buffering)
        assertFalse(next.playing)
        assertEquals(1.5f, next.speed)
        assertEquals(1, next.currentIndex)
        assertEquals(3, next.itemCount)
        assertEquals(0L, next.positionMs)
        assertEquals(0L, next.durationMs)
        assertEquals(0L, next.bufferedPositionMs)
        assertEquals(YBufferSnapshot(), next.bufferSnapshot)
        assertTrue(next.audioTracks.isEmpty() && next.subtitleTracks.isEmpty())
        assertTrue(next.subtitleCues.isEmpty() && next.secondarySubtitleCues.isEmpty())
        assertNull(next.secondarySubtitleTrackId)
        assertTrue(next.chapters.isEmpty())
        assertFalse(next.diagnostics.videoOutputVerified)
        assertEquals(10L, next.diagnostics.outputEvidenceGeneration)
        assertEquals(YOutputEvidenceResetReason.SourceChanged, next.diagnostics.outputEvidenceResetReason)
        val paused = previous.preparingQueueItem(1, 2, requested = false)
        assertFalse(paused.playbackRequested || paused.buffering)
    }
}
