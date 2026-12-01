package com.yfuse.feature.player

import com.yfuse.core.logging.AppLog
import com.yfuse.core2.api.YBufferSnapshot
import com.yfuse.core2.api.YBufferedRange
import com.yfuse.core2.api.YPlaybackRoute
import kotlin.random.Random
import kotlin.time.TimeSource

/** One UI-owned trace per gesture. Moving the finger updates the summary without writing a log per sample. */
internal class SeekPreviewTrace(
    private val input: String,
    initialTargetMs: Long,
    private val fromMs: Long? = null,
) {
    val request = Random.nextLong().toULong().toString(16)
    private val startedAt = TimeSource.Monotonic.markNow()
    private var started = false
    private var checked = false
    private var finished = false
    private var targetMs = initialTargetMs
    private var shownMs: Long? = null
    private var firstFrameMs: Long? = null
    private var decision = "not_checked"
    private var media = "unknown"
    private var coverage = "Unknown"
    private var sampleMs: Long? = null
    private var containingRange: YBufferedRange? = null
    private var rangeCount = 0
    private var generation = 0L
    private var route = "Unknown"
    private var attempts = 0
    private var decodeTargetMs: Long? = null
    private var decodeResult = "not_attempted"
    private var decodeElapsedMs = 0L
    private var lastCompletedDecodeResult: String? = null
    private var lastCompletedDecodeMs: Long? = null

    fun start() {
        if (started || finished) return
        started = true
        emit("requested")
    }

    fun blocked(
        positionMs: Long,
        reason: String,
    ) {
        targetMs = positionMs
        decision = reason
        firstCheck()
    }

    fun check(
        positionMs: Long,
        snapshot: YBufferSnapshot,
        playMethod: String,
        reason: String,
        range: YBufferedRange?,
        sampleMs: Long?,
        media: String,
    ) {
        targetMs = positionMs
        this.sampleMs = sampleMs
        this.media = media
        containingRange = range
        coverage = snapshot.coverage.name
        rangeCount = snapshot.ranges.size
        generation = snapshot.generation
        route = YPlaybackRoute.entries.firstOrNull { it.name == playMethod }?.name ?: "Unknown"
        decision = reason
        firstCheck()
    }

    private fun firstCheck() {
        if (checked || finished) return
        start()
        checked = true
        emit("range_checked")
    }

    fun cacheHit(sampleMs: Long) {
        if (decodeTargetMs == sampleMs && (decodeResult == "platform_frame" || decodeResult == "ffmpeg_frame")) return
        decodeTargetMs = sampleMs
        decodeResult = "bitmap_cache"
        decodeElapsedMs = 0L
    }

    fun decoding(sampleMs: Long) {
        attempts++
        decodeTargetMs = sampleMs
        decodeResult = "decoding"
        decodeElapsedMs = 0L
    }

    fun decoded(
        sampleMs: Long,
        result: String,
        elapsedMs: Long,
    ) {
        decodeTargetMs = sampleMs
        decodeResult = result
        decodeElapsedMs = elapsedMs
        lastCompletedDecodeResult = result
        lastCompletedDecodeMs = elapsedMs
    }

    fun discarded(reason: String) {
        decodeResult = reason
    }

    fun shown(positionMs: Long) {
        if (finished) return
        shownMs = positionMs
        if (firstFrameMs != null) return
        start()
        firstFrameMs = startedAt.elapsedNow().inWholeMilliseconds
        emit("frame_shown")
    }

    fun finish(reason: String) {
        if (finished) return
        start()
        finished = true
        emit("finished", reason)
    }

    private fun emit(
        event: String,
        reason: String? = null,
    ) {
        val attributes =
            buildMap {
                put("request", request)
                put("input", input)
                put("targetMs", targetMs.toString())
                fromMs?.let { put("fromMs", it.toString()) }
                if (event == "requested") return@buildMap
                put("route", route)
                put("media", media)
                put("rangeDecision", decision)
                put("coverage", coverage)
                put("rangeCount", rangeCount.toString())
                sampleMs?.let { put("sampleMs", it.toString()) }
                containingRange?.let {
                    put("rangeStartMs", it.startMs.toString())
                    put("rangeEndMs", it.endMs.toString())
                }
                put("generation", generation.toString())
                put("decodeAttempts", attempts.toString())
                put("decodeResult", decodeResult)
                if (decodeResult == "decoding") {
                    lastCompletedDecodeResult?.let { put("lastDecodeResult", it) }
                    lastCompletedDecodeMs?.let { put("lastDecodeMs", it.toString()) }
                }
                decodeTargetMs?.let {
                    put("decodeTargetMs", it.toString())
                    put("decodeMs", decodeElapsedMs.toString())
                }
                shownMs?.let { put("shownMs", it.toString()) }
                firstFrameMs?.let { put("firstFrameMs", it.toString()) }
                reason?.let { put("endReason", it) }
                put("elapsedMs", startedAt.elapsedNow().inWholeMilliseconds.toString())
            }
        AppLog.info("player.seek_preview", event, attributes = attributes)
    }
}
