package com.yfuse.core2.android

import com.yfuse.core2.api.YOutputEvidenceResetReason
import com.yfuse.core2.api.YPlaybackPhase
import com.yfuse.core2.api.YPlayerDiagnostics
import com.yfuse.core2.api.YPlayerState

/** The next episode owns a fresh clock, buffer, tracks and output evidence from its first UI frame. */
internal fun YPlayerState.preparingQueueItem(
    index: Int,
    count: Int,
    requested: Boolean = playbackRequested,
): YPlayerState =
    YPlayerState(
        phase = YPlaybackPhase.Preparing,
        playbackRequested = requested,
        buffering = requested,
        speed = speed,
        currentIndex = index,
        itemCount = count,
        secondarySubtitleOffsetMs = secondarySubtitleOffsetMs,
        diagnostics =
            YPlayerDiagnostics(
                outputEvidenceGeneration = diagnostics.outputEvidenceGeneration.coerceAtMost(Long.MAX_VALUE - 1) + 1,
                outputEvidenceResetReason = YOutputEvidenceResetReason.SourceChanged,
            ),
    )
