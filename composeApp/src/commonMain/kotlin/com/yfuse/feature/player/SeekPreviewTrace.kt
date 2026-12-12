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
    private var diagnosticRange: YBufferedRange? = null
    private var rangeCount = 0
    private var generation = 0L
    private var route = "Unknown"
    private var attempts = 0
    private var decodeTargetMs: Long? = null
    private var decodeResult = "not_attempted"
    private var decodeElapsedMs = 0L
    private var lastCompletedDecodeResult: String? = null
    private var lastCompletedDecodeMs: Long? = null

    private var displayedSampleMs: Long? = null
    private var windowDrawn = false
    private var imageDrawn = false
    private var loggedImage = false
    private var visibleBounds = "unmeasured"
    private var lastLeftPx = 0
    private var lastBottomPx = 0
    private var lastRangeDecision = ""
    private var rangeTransitions = 0
    private var activeDecodeAt: kotlin.time.TimeMark? = null

    fun placed(
        width: Int,
        height: Int,
        visibleWidth: Int,
        visibleHeight: Int,
        left: Int = 0,
        top: Int = 0,
    ) {
        val status = if (visibleWidth > 0 && visibleHeight > 0) "visible" else "clipped"
        lastLeftPx = left
        lastBottomPx = top + visibleHeight
        if (visibleBounds == status || finished) return
        visibleBounds = status
        event(
            "window_layout",
            mapOf(
                "bounds" to status,
                "size" to "${width}x$height",
                "visibleSize" to "${visibleWidth}x$visibleHeight",
                "leftPx" to left.toString(),
                "topPx" to top.toString(),
            ),
        )
    }

    fun released(target: Long) {
        targetMs = target
        event(
            "finger_released",
            mapOf(
                "targetMs" to target.toString(),
                "elapsedMs" to startedAt.elapsedNow().inWholeMilliseconds.toString(),
            ),
        )
    }

    val targetSampleDrawn: Boolean get() = imageDrawn && sampleMs != null && displayedSampleMs == sampleMs

    fun selectedSample(sample: Long) {
        if (displayedSampleMs != sample) imageDrawn = false
        displayedSampleMs = sample
    }

    fun drawn(withImage: Boolean) {
        if (finished) return
        imageDrawn = withImage && sampleMs != null && displayedSampleMs == sampleMs
        if (imageDrawn && !loggedImage) {
            loggedImage = true
            event("image_drawn")
        } else if (!imageDrawn && !windowDrawn) {
            event("placeholder_drawn")
        }
        windowDrawn = true
    }

    private fun event(
        name: String,
        fields: Map<String, String> = emptyMap(),
    ) {
        AppLog.info("player.seek_preview", name, attributes = fields + mapOf("request" to request, "input" to input))
    }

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
        resetSample(null)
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
        if (this.sampleMs != sampleMs) resetSample(sampleMs)
        this.media = media
        diagnosticRange = range
        coverage = snapshot.coverage.name
        rangeCount = snapshot.ranges.size
        generation = snapshot.generation
        route = YPlaybackRoute.entries.firstOrNull { it.name == playMethod }?.name ?: "Unknown"
        decision = reason
        firstCheck()
    }

    private fun resetSample(sample: Long?) {
        sampleMs = sample
        displayedSampleMs = null
        shownMs = null
        imageDrawn = false
    }

    private fun firstCheck() {
        if (finished || lastRangeDecision == decision) return
        lastRangeDecision = decision
        if (checked) {
            if (++rangeTransitions <= 8) emit("range_changed")
            return
        }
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

    fun decoding(sampleMs: Long): Int {
        activeDecodeAt = TimeSource.Monotonic.markNow()
        attempts++
        decodeTargetMs = sampleMs
        decodeResult = "decoding"
        decodeElapsedMs = 0L
        return attempts
    }

    // Worker callbacks use only immutable request metadata. Native work may finish after release.
    fun stage(
        attempt: Int,
        sampleMs: Long,
        stage: String,
        fields: Map<String, String> = emptyMap(),
    ) {
        if (attempt <= 12 || attempt % 16 == 0) {
            event("decode_stage", fields + mapOf("attempt" to "$attempt", "sampleMs" to "$sampleMs", "stage" to stage))
        }
    }

    fun decoded(
        sampleMs: Long,
        result: String,
        elapsedMs: Long,
    ) {
        decodeTargetMs = sampleMs
        decodeResult = result
        decodeElapsedMs = elapsedMs
        activeDecodeAt = null
        lastCompletedDecodeResult = result
        lastCompletedDecodeMs = elapsedMs
    }

    fun discarded(reason: String) {
        decodeResult = reason
        event("frame_discarded", mapOf("reason" to reason))
    }

    fun shown(positionMs: Long) {
        if (finished || positionMs != targetMs || !targetSampleDrawn) return
        shownMs = positionMs
        if (firstFrameMs != null) return
        start()
        firstFrameMs = startedAt.elapsedNow().inWholeMilliseconds
        emit("frame_shown")
    }

    fun inputEnded(reason: String) {
        if (!finished) {
            event(
                "input_ended",
                mapOf(
                    "reason" to reason,
                    "elapsedMs" to startedAt.elapsedNow().inWholeMilliseconds.toString(),
                ),
            )
        }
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
                sampleMs?.let {
                    put("sampleMs", it.toString())
                    put("sampleOffsetMs", (it - targetMs).toString())
                }
                diagnosticRange?.let {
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
                displayedSampleMs?.let { put("displaySampleMs", it.toString()) }
                shownMs?.let { put("shownMs", it.toString()) }
                firstFrameMs?.let { put("firstFrameMs", it.toString()) }
                if (reason != null) {
                    put("endReason", reason)
                    put(
                        "displayResult",
                        when {
                            visibleBounds == "clipped" -> "window_clipped"
                            imageDrawn -> "image_drawn"
                            !checked -> "preview_not_composed"
                            !windowDrawn && visibleBounds == "unmeasured" -> "window_not_laid_out"
                            !windowDrawn -> "window_not_drawn"
                            decodeResult == "decoding" -> "released_during_decode"
                            else -> "placeholder_only"
                        },
                    )
                    put("windowDrawn", windowDrawn.toString())
                    put("imageDrawn", imageDrawn.toString())
                    put("bounds", visibleBounds)
                    if (visibleBounds != "unmeasured") {
                        put("leftPx", lastLeftPx.toString())
                        put("bottomPx", lastBottomPx.toString())
                    }
                    activeDecodeAt?.let { put("inFlightMs", it.elapsedNow().inWholeMilliseconds.toString()) }
                }
                put("elapsedMs", startedAt.elapsedNow().inWholeMilliseconds.toString())
            }
        AppLog.info("player.seek_preview", event, attributes = attributes)
    }
}
