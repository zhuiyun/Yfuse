package com.yfuse.core2.android

import com.yfuse.core.logging.AppLog
import com.yfuse.core2.api.YPlayerDiagnostics

internal fun NativeDirectPacingMetrics.logQoe(
    positionUs: Long,
    decoderName: String?,
    demux: AndroidMediaExtractorReadAheadNode,
    audioRenderer: AndroidAudioTrackRenderNode,
    passthrough: Boolean,
    droppedFrames: Int,
    pendingAudioBytes: Int,
    diagnostics: YPlayerDiagnostics,
    lastAvSyncOffsetUs: Long?,
    avSyncMeasurementStatus: String,
) {
    val transportQoe = demux.transportQoeSnapshot()
    val readAhead = demux.snapshot()
    AppLog.info(
        category = "player.core2",
        event = "native_direct_qoe",
        message = "YCore sampled device-local playback pacing",
        attributes =
            mapOf(
                "decoder" to decoderName.orEmpty(),
                "positionMs" to (positionUs / 1_000L).toString(),
                "renderedFrames" to renderedFrameCount.toString(),
                "droppedFrames" to droppedFrames.toString(),
                "longRenderGaps" to longRenderGapCount.toString(),
                "maximumRenderGapMs" to
                    (maximumRenderGapNs / 1_000_000L).toString(),
                "audioUnderruns" to audioRenderer.underrunCount.toString(),
                "audioBackpressure" to audioBackpressureCount.toString(),
                "pendingAudioBytes" to pendingAudioBytes.toString(),
                "audioClockSource" to
                    if (passthrough) {
                        "EncodedAudioTrack"
                    } else {
                        audioRenderer.clockSource
                    },
                "audioClockStalled" to
                    (!passthrough && audioRenderer.clockStalled).toString(),
                "slowPumps" to slowPumpCount.toString(),
                "maximumPumpMs" to (maximumPumpDurationNs / 1_000_000L).toString(),
                "sourcePrefetchDepth" to (transportQoe?.depthBlocks?.toString() ?: ""),
                "sourcePrefetchHits" to (transportQoe?.hitCount?.toString() ?: ""),
                "sourceSynchronousLoads" to
                    (transportQoe?.synchronousLoadCount?.toString() ?: ""),
                "sourceMaximumWaitMs" to
                    (transportQoe?.maximumResolveWaitMs?.toString() ?: ""),
                "sourceMaximumLoadMs" to
                    (transportQoe?.maximumRemoteLoadMs?.toString() ?: ""),
                // Without these two a long sourceMaximumWaitMs cannot be attributed: a
                // zero load time reads identically whether the bytes came from the disk
                // cache or the wait happened inside YCore rather than on the network.
                "sourceMaximumCacheMs" to
                    (transportQoe?.maximumCacheLoadMs?.toString() ?: ""),
                // A pump that froze on a stalled origin used to leave no trace. Read live
                // rather than from transportQoe: that snapshot is refreshed on the owner
                // thread, which is the thread the fetch is blocking.
                "sourceBlockedReadMs" to demux.blockedForegroundReadMs().toString(),
                "sourcePromotedPrefetches" to
                    (transportQoe?.promotedPrefetchCount?.toString() ?: ""),
                "demuxQueuedSamples" to readAhead.queuedSamples.toString(),
                "demuxQueuedBytes" to readAhead.queuedBytes.toString(),
                "demuxBufferedMs" to
                    (readAhead.bufferedDurationUs / 1_000L).toString(),
                "demuxStarvations" to readAhead.starvationCount.toString(),
                "rebufferDurationMs" to
                    diagnostics.rebufferDurationMs
                        .toString(),
                "longestRebufferMs" to
                    diagnostics.longestRebufferMs
                        .toString(),
                "sourceMaximumCacheWriteMs" to (transportQoe?.maximumCacheWriteMs?.toString() ?: ""),
                "sourceFailedCacheWrites" to (transportQoe?.failedCacheWriteCount?.toString() ?: ""),
                "sourceDroppedCacheWrites" to (transportQoe?.droppedCacheWriteCount?.toString() ?: ""),
                "avOffsetMs" to (lastAvSyncOffsetUs?.div(1_000L)?.toString() ?: ""),
                "avMeasurement" to avSyncMeasurementStatus,
            ),
    )
}
