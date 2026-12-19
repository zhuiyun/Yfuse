package com.yfuse.feature.player

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import com.yfuse.core.logging.AppLog
import com.yfuse.core2.android.AndroidPlaybackMemoryBudget
import com.yfuse.core2.android.BufferedScrubMedia
import com.yfuse.core2.android.core2CustomHeaders
import com.yfuse.core2.android.core2MediaHeaders
import com.yfuse.core2.android.requiresYCoreAdaptiveProxy
import com.yfuse.core2.api.YBufferRangeCoverage
import com.yfuse.core2.api.YBufferSnapshot
import com.yfuse.core2.api.YBufferedRange
import com.yfuse.core2.api.normalizeBufferedRanges
import com.yfuse.core2.api.retainBufferedRanges
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import kotlin.time.TimeSource

private const val PREVIEW_SCHEME = "yfuse-preview://"
private const val SCRUB_FRAME_WIDTH = 320
private const val SCRUB_FRAME_HEIGHT = 180
private val localFileBufferSnapshot = YBufferSnapshot()
private val previewSessions = mutableStateMapOf<String, LocalFramePreviewSession>()
private val previewDecoder = Dispatchers.IO.limitedParallelism(1)

@Composable
internal fun rememberLocalFrameStoryboard(
    item: PlayerMediaItem?,
    playback: State<PlaybackState>,
    engineKey: Any?,
    durationMs: Long,
): TrickplayStoryboard? {
    val context = LocalContext.current.applicationContext
    val duration = durationMs.takeIf { it > 0 } ?: item?.durationMsHint ?: 0
    val unavailable =
        when {
            item == null -> "no_local_item"
            Build.VERSION.SDK_INT < Build.VERSION_CODES.O_MR1 -> "android_api"
            item.drmConfiguration != null || item.activeVersion?.drmConfiguration != null -> "protected_media"
            item.rawDiscUri != null || item.activeVersion?.discSource == true -> "disc_source"
            duration <= 0L -> "unknown_duration"
            else -> null
        }
    LaunchedEffect(item?.id, engineKey, unavailable) {
        if (unavailable != null) {
            AppLog.info("player.seek_preview", "unavailable", attributes = mapOf("reason" to unavailable))
        }
    }
    val session =
        remember(
            context,
            item?.id,
            item?.serverId,
            item?.versionId,
            item?.activeVersion?.id,
            item?.url,
            item?.transcodeUrl,
            item?.playMethod,
            item?.drmConfiguration,
            item?.activeVersion?.drmConfiguration,
            item?.rawDiscUri,
            item?.activeVersion?.discSource,
            item?.customHeaders,
            item?.transportCredentials,
            playback,
            engineKey,
        ) {
            if (item == null || (unavailable != null && unavailable != "unknown_duration")) {
                null
            } else {
                LocalFramePreviewSession(context, item, playback)
            }
        }
    DisposableEffect(session) {
        session?.let {
            it.attach()
            previewSessions[it.id] = it
        }
        onDispose {
            session?.let {
                previewSessions.remove(it.id)
                it.close()
            }
        }
    }
    // Forward-only snapshots move with the playhead, even before the first scrub.
    LaunchedEffect(session) {
        if (session != null && !session.isLocal) {
            snapshotFlow { playback.value.bufferSnapshot }.collect { session.record(it) }
        }
    }
    LaunchedEffect(session, duration) {
        if (session != null && !session.isLocal && duration > 0L) session.warmThumbnails()
    }
    return remember(session, duration) {
        session?.takeIf { duration > 0 }?.let {
            TrickplayStoryboard(
                "$PREVIEW_SCHEME${it.id}/{index}",
                SCRUB_FRAME_WIDTH,
                SCRUB_FRAME_HEIGHT,
                1,
                1,
                SCRUB_FRAME_INTERVAL_MS,
                (duration / SCRUB_FRAME_INTERVAL_MS + 1).coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
            )
        }
    }
}

internal fun isLocalFramePreview(frame: TrickplayFrame) = frame.url.startsWith(PREVIEW_SCHEME)

internal fun YBufferSnapshot.hasScrubPosition(position: Long): Boolean =
    coverage != YBufferRangeCoverage.Unknown &&
        position >= 0 &&
        ranges.any { position >= it.startMs && position < it.endMs }

/**
 * Tracks locally buffered ranges observed within the current playback [sessionId] so rewinding
 * into recently played bytes that remain in [BufferedScrubMedia] — including after a seek within
 * the same session — stays eligible for local-only frame decoding, while unbuffered positions are
 * rejected before decoding.
 */
internal class LocalScrubRangeTracker {
    private var sessionId: String = ""
    private var generation: Long = -1L
    private var observedRanges: List<YBufferedRange> = emptyList()
    private var lastSnapshot: YBufferSnapshot? = null

    @Synchronized
    fun record(snapshot: YBufferSnapshot): List<YBufferedRange> {
        if (lastSnapshot == snapshot) return observedRanges
        lastSnapshot = snapshot
        if (snapshot.coverage == YBufferRangeCoverage.Unknown) {
            // YCore temporarily has no queue timestamps after a seek. Cached bytes and decoded
            // frames still belong to the named session. Unowned snapshots cannot establish that.
            if (snapshot.sessionId.isEmpty() || snapshot.sessionId != sessionId) {
                observedRanges = emptyList()
            }
            sessionId = snapshot.sessionId
            generation = snapshot.generation
            return observedRanges
        }
        val sessionChanged =
            snapshot.sessionId != sessionId ||
                (snapshot.sessionId.isEmpty() && snapshot.generation != generation)
        if (sessionChanged) {
            sessionId = snapshot.sessionId
            generation = snapshot.generation
            observedRanges = normalizeBufferedRanges(snapshot.ranges)
        } else {
            generation = snapshot.generation
            if (snapshot.ranges.isNotEmpty()) {
                observedRanges = retainBufferedRanges(observedRanges, snapshot.ranges)
            }
        }
        return observedRanges
    }

    @Synchronized
    fun rangeContaining(
        snapshot: YBufferSnapshot,
        positionMs: Long,
    ): YBufferedRange? {
        if (positionMs < 0L) return null
        val ranges = record(snapshot)
        return ranges.firstOrNull { positionMs >= it.startMs && positionMs < it.endMs }
    }

    @Synchronized
    fun clear() {
        sessionId = ""
        generation = -1L
        observedRanges = emptyList()
        lastSnapshot = null
    }
}

@Composable
internal fun rememberScrubBitmap(
    frame: TrickplayFrame,
    positionMs: Long,
    probeCachedFrame: Boolean = false,
    trace: SeekPreviewTrace? = null,
): ScrubPreviewImage? {
    val uri = remember(frame.url) { Uri.parse(frame.url) }
    val session = uri.host?.let(previewSessions::get)
    if (session == null) {
        if (trace != null) SideEffect { trace.blocked(positionMs, "session_missing") }
        return null
    }
    val playback = session.playback.value
    val evidence = session.bufferEvidence(playback)
    val previewPosition = if (positionMs > 0L && positionMs == playback.durationMs) positionMs - 1L else positionMs
    val rangeAtTarget = session.retainedRange(evidence, previewPosition)
    val probe = probeCachedFrame || (!session.isLocal && trace != null && rangeAtTarget == null)
    val frameMs = scrubTargetMs(previewPosition, rangeAtTarget, session.isLocal || probe)
    DisposableEffect(session, trace) {
        if (trace != null) session.beginInteraction()
        onDispose { if (trace != null) session.endInteraction() }
    }
    if (trace != null) {
        SideEffect {
            val range = evidence.ranges.firstOrNull { previewPosition >= it.startMs && previewPosition < it.endMs }
            val decision =
                when {
                    session.isLocal -> "local_file"
                    range != null -> "reported_range"
                    probe -> "probe_cache"
                    frameMs != null -> "retained_range"
                    evidence.coverage == YBufferRangeCoverage.Unknown -> "no_range_evidence"
                    else -> "outside_range"
                }
            trace.check(
                positionMs,
                evidence,
                playback.diagnostics.playMethod,
                decision,
                range ?: rangeAtTarget ?: evidence.ranges.minByOrNull {
                    minOf(kotlin.math.abs(it.startMs - previewPosition), kotlin.math.abs(it.endMs - previewPosition))
                },
                frameMs,
                session.mediaKind,
            )
        }
    }
    var lastDecoded by remember(session, evidence.sessionId, trace) {
        mutableStateOf<Pair<Long, ImageBitmap>?>(null)
    }

    val latestFrameMs = rememberUpdatedState(frameMs)
    val latestTrace = rememberUpdatedState(trace)
    val latestProbe = rememberUpdatedState(probe)
    LaunchedEffect(session, evidence.sessionId, probeCachedFrame, trace) {
        snapshotFlow { latestFrameMs.value }
            .filterNotNull()
            .conflate()
            .collect { targetMs ->
                val request = latestTrace.value
                val hit = session.cachedBitmap(evidence.sessionId, targetMs)
                if (hit != null) {
                    request?.cacheHit(targetMs)
                    lastDecoded = targetMs to hit
                    return@collect
                }
                val bitmap =
                    readScrubFrame(
                        localFile = session.isLocal,
                        stepPreview = probeCachedFrame,
                        focused = request != null,
                        targetChanged = { waitMs ->
                            val changed =
                                withTimeoutOrNull(waitMs) {
                                    snapshotFlow { latestFrameMs.value }.first { it != targetMs }
                                    true
                                } ?: false
                            // A sibling cell may have decoded this frame during backoff.
                            val ready = if (changed) null else session.cachedBitmap(evidence.sessionId, targetMs)
                            if (ready != null) {
                                request?.cacheHit(targetMs)
                                lastDecoded = targetMs to ready
                            }
                            changed || ready != null
                        },
                    ) {
                        session.decode(targetMs, request, verifyTimestamp = latestProbe.value && !probeCachedFrame) {
                            latestFrameMs.value == targetMs && latestTrace.value === request
                        }
                    }
                try {
                    ensureActive()
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    bitmap?.recycle()
                    throw cancelled
                }
                val now = session.bufferEvidence(session.playback.value)
                if (bitmap == null) return@collect
                val decision =
                    scrubDecodeDisposition(
                        sameSession = now.sessionId == evidence.sessionId,
                        stillEligible = session.frameTime(now, targetMs, latestProbe.value) != null,
                        sameRequest = latestTrace.value === request && latestFrameMs.value == targetMs,
                    )
                if (decision == ScrubDecodeDisposition.Discard) {
                    request?.discarded(if (now.sessionId != evidence.sessionId) "session_changed" else "range_changed")
                    bitmap.recycle()
                } else {
                    // A reversal may return to this exact second. Never bind a late result to the
                    // new position, but keep the valid image under its original timestamp.
                    val image = bitmap.asImageBitmap()
                    session.cacheBitmap(evidence.sessionId, targetMs, image)
                    // Publish under its real timestamp, even if the finger moved while decoding.
                    lastDecoded = targetMs to image
                    if (decision != ScrubDecodeDisposition.Display) request?.discarded("target_changed")
                }
            }
    }

    if (frameMs == null) return null

    val cached = session.cachedBitmap(evidence.sessionId, frameMs)
    if (cached != null) {
        if (trace != null) {
            SideEffect {
                trace.cacheHit(frameMs)
                trace.selectedSample(frameMs)
            }
        }
        return ScrubPreviewImage(cached, exact = true)
    }
    // lastDecoded also publishes newly cached bitmaps to Compose.
    matchingScrubSample(frameMs, lastDecoded)?.let { bitmap ->
        if (trace != null) SideEffect { trace.selectedSample(frameMs) }
        return ScrubPreviewImage(bitmap, exact = true)
    }
    if (trace == null) return null
    heldScrubSample(previewPosition, lastDecoded, rangeAtTarget, session.isLocal)?.let { (at, bitmap) ->
        return ScrubPreviewImage(bitmap, exact = false, samplePositionMs = at)
    }
    if (probe) return null
    val nearby =
        nearbyScrubSample(previewPosition, frameMs, rangeAtTarget) {
            session.cachedBitmap(evidence.sessionId, it)?.let { bitmap -> it to bitmap }
        } ?: return null
    return ScrubPreviewImage(nearby.second, exact = false, samplePositionMs = nearby.first)
}

internal enum class ScrubDecodeDisposition { Discard, CacheOnly, Display }

internal fun scrubDecodeDisposition(
    sameSession: Boolean,
    stillEligible: Boolean,
    sameRequest: Boolean,
): ScrubDecodeDisposition =
    when {
        !sameSession || !stillEligible -> ScrubDecodeDisposition.Discard
        !sameRequest -> ScrubDecodeDisposition.CacheOnly
        else -> ScrubDecodeDisposition.Display
    }

internal fun <T : Any> matchingScrubSample(
    frameMs: Long,
    sample: Pair<Long, T>?,
): T? = sample?.takeIf { it.first == frameMs }?.second

private class LocalFramePreviewSession(
    private val context: Context,
    private val item: PlayerMediaItem,
    val playback: State<PlaybackState>,
) {
    val id = UUID.randomUUID().toString()

    @Volatile private var buffer: BufferedScrubMedia.Session? = null
    private val source = if (item.startsWithServerTranscode()) item.transcodeUrl else item.url
    private val sourceUri = Uri.parse(source)
    private val localSource =
        sourceUri.takeIf { it.scheme?.lowercase() in setOf("file", "content", "android.resource") }
    val isLocal: Boolean get() = localSource != null
    private val adaptive = !isLocal && item.requiresYCoreAdaptiveProxy(source)
    val mediaKind: String get() =
        when {
            isLocal -> "local"
            adaptive -> "adaptive"
            else -> "progressive"
        }
    private val credentials = item.transportCredentials.takeUnless { item.startsWithServerTranscode() }
    private val rangeTracker = LocalScrubRangeTracker()
    private val bitmapCacheLock = Any()
    private var bitmapCacheSessionId: String = ""
    private val bitmapCache = LruCache<Long, ImageBitmap>(scrubCacheLimit(Runtime.getRuntime().maxMemory()))

    @Volatile private var interactions = 0
    private val retrieverLock = Any()
    private var retrieverClosed = false
    private var retrieverInUse = false
    private var cachedRetriever: MediaMetadataRetriever? = null
    private var cachedInput: BufferedScrubMedia.Input? = null
    private var cachedBufferSession: BufferedScrubMedia.Session? = null

    fun attach() {
        synchronized(retrieverLock) {
            retrieverClosed = false
        }
        if (isLocal) return
        val transportUri =
            when (sourceUri.scheme?.lowercase()) {
                "webdav" -> "http:${source.substringAfter(':')}"
                "webdavs" -> "https:${source.substringAfter(':')}"
                else -> source
            }
        // Progressive media shares the player's authenticated range cache. Adaptive segments
        // retain their separate manifest/child credential rules.
        val headers =
            if (adaptive) {
                item.core2CustomHeaders(source)
            } else {
                item.core2MediaHeaders(source)
            }
        buffer = BufferedScrubMedia.attach(transportUri, headers, credentials)
    }

    fun close() {
        val releaseRetriever: MediaMetadataRetriever?
        val closeInput: BufferedScrubMedia.Input?
        synchronized(retrieverLock) {
            retrieverClosed = true
            if (retrieverInUse) {
                releaseRetriever = null
                closeInput = null
            } else {
                releaseRetriever = cachedRetriever
                closeInput = cachedInput
                cachedRetriever = null
                cachedInput = null
                cachedBufferSession = null
            }
        }
        runCatching { releaseRetriever?.release() }
        runCatching { closeInput?.close() }
        buffer?.close()
        buffer = null
        rangeTracker.clear()
        synchronized(bitmapCacheLock) {
            bitmapCache.evictAll()
            bitmapCacheSessionId = ""
        }
    }

    fun record(snapshot: YBufferSnapshot) {
        rangeTracker.record(snapshot)
    }

    fun bufferEvidence(state: PlaybackState): YBufferSnapshot =
        if (isLocal) localFileBufferSnapshot else state.bufferSnapshot

    fun retainedRange(
        snapshot: YBufferSnapshot,
        positionMs: Long,
    ): YBufferedRange? = rangeTracker.rangeContaining(snapshot, positionMs)

    fun frameTime(
        snapshot: YBufferSnapshot,
        positionMs: Long,
        probeCachedFrame: Boolean,
    ): Long? = scrubTargetMs(positionMs, retainedRange(snapshot, positionMs), isLocal || probeCachedFrame)

    fun cachedBitmap(
        sessionId: String,
        frameMs: Long,
    ): ImageBitmap? =
        synchronized(bitmapCacheLock) {
            if (bitmapCacheSessionId != sessionId) {
                bitmapCache.evictAll()
                bitmapCacheSessionId = sessionId
                return null
            }
            bitmapCache.get(frameMs)
        }

    fun cacheBitmap(
        sessionId: String,
        frameMs: Long,
        bitmap: ImageBitmap,
    ) {
        synchronized(bitmapCacheLock) {
            if (bitmapCacheSessionId != sessionId) {
                bitmapCache.evictAll()
                bitmapCacheSessionId = sessionId
            }
            bitmapCache.put(frameMs, bitmap)
        }
    }

    fun beginInteraction() {
        interactions++
    }

    fun endInteraction() {
        interactions--
    }

    suspend fun warmThumbnails() {
        var lastAttempt: Pair<String, Long>? = null
        while (true) {
            delay(400L)
            if (!AndroidPlaybackMemoryBudget.allowsSpeculativeWork) {
                synchronized(bitmapCacheLock) { bitmapCache.trimToSize(8) }
                continue
            }
            val state = playback.value
            if (interactions > 0 || state.buffering || !state.playing) continue
            val current = state.bufferSnapshot
            val owner = current.sessionId
            if (owner.isBlank()) continue
            val range = current.ranges.firstOrNull { state.positionMs in it.startMs until it.endMs }
            if (!isLocal && (range == null || range.endMs - state.positionMs < 3_000L * state.speed)) continue
            val target =
                nextWarmScrubTarget(state.positionMs, range) {
                    lastAttempt == (owner to it) || cachedBitmap(owner, it) != null
                } ?: continue
            lastAttempt = owner to target
            val bitmap =
                decode(target, null) {
                    interactions == 0 &&
                        AndroidPlaybackMemoryBudget.allowsSpeculativeWork &&
                        playback.value.let { it.playing && !it.buffering && it.bufferSnapshot.sessionId == owner }
                } ?: continue
            val now = playback.value.bufferSnapshot
            if (now.sessionId == owner &&
                now.hasScrubPosition(target) &&
                AndroidPlaybackMemoryBudget.allowsSpeculativeWork
            ) {
                cacheBitmap(owner, target, bitmap.asImageBitmap())
            } else {
                bitmap.recycle()
            }
        }
    }

    suspend fun decode(
        timeMs: Long,
        trace: SeekPreviewTrace?,
        verifyTimestamp: Boolean = false,
        stillRequested: () -> Boolean,
    ): Bitmap? {
        val attempt = trace?.decoding(timeMs) ?: 0
        val started = TimeSource.Monotonic.markNow()
        var deferredBlack = false
        var refining = false
        val log =
            PreviewStage(canRefine = {
                if (!refining && trace != null) deferredBlack = true
                refining &&
                    trace != null &&
                    stillRequested() &&
                    !Thread.currentThread().isInterrupted
            }) { stage, fields ->
                trace?.stage(
                    attempt,
                    timeMs,
                    stage,
                    fields + ("attemptMs" to started.elapsedNow().inWholeMilliseconds.toString()),
                )
                Unit
            }
        log("queued", emptyMap())
        try {
            suspend fun readOnce(): ScrubDecodeResult =
                withContext(previewDecoder) {
                    // This decoder is shared with every filmstrip cell. Recheck after queueing.
                    if (!stillRequested()) return@withContext ScrubDecodeResult(null, "target_changed")
                    val timeUs = timeMs * 1_000L
                    val decoded =
                        runInterruptible {
                            if (localSource != null) {
                                decodeLocalReusable(localSource, timeUs, log)
                            } else {
                                buffer?.let { session ->
                                    val gap = if (adaptive) null else session.blockingGap(timeUs)
                                    if (gap != null) {
                                        log("waiting_for_cache", mapOf("missOffset" to gap.toString()))
                                        ScrubDecodeResult(null, "waiting_for_cache")
                                    } else if (verifyTimestamp &&
                                        com.yfuse.core2.android.FfmpegNativeBridge.available
                                    ) {
                                        // Prefer a PTS-checked read when queue evidence is missing.
                                        cachedNativeScrubResult(session, timeUs, log)
                                    } else if (adaptive) {
                                        cachedScrubResult(session, timeUs, log)
                                    } else {
                                        decodeProgressiveReusable(session, timeUs, log)
                                    }
                                } ?: ScrubDecodeResult(null, "cache_not_attached")
                            }
                        }
                    try {
                        ensureActive()
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        decoded.bitmap?.recycle()
                        throw cancelled
                    }
                    decoded
                }
            val first = readOnce()
            val result =
                if (deferredBlack && first.bitmap != null && stillRequested()) {
                    // Release the single decoder while checking whether the finger has settled.
                    val retry =
                        try {
                            kotlinx.coroutines.delay(88L)
                            refining = true
                            if (stillRequested()) readOnce() else null
                        } catch (cancelled: kotlinx.coroutines.CancellationException) {
                            first.bitmap.recycle()
                            throw cancelled
                        } catch (_: Exception) {
                            null
                        }
                    if (retry?.bitmap != null) {
                        if (retry.bitmap !== first.bitmap) first.bitmap.recycle()
                        retry
                    } else {
                        first
                    }
                } else {
                    first
                }
            trace?.decoded(timeMs, result.outcome, started.elapsedNow().inWholeMilliseconds)
            log("complete", mapOf("result" to result.outcome))
            return result.bitmap
        } catch (e: kotlinx.coroutines.CancellationException) {
            log("cancelled", emptyMap())
            throw e
        } catch (e: Exception) {
            val reason = e.javaClass.simpleName
            trace?.decoded(timeMs, "decode_exception", started.elapsedNow().inWholeMilliseconds)
            log("exception", mapOf("exceptionType" to reason))
            return null
        }
    }

    private fun decodeLocalReusable(
        uri: Uri,
        timeUs: Long,
        log: PreviewStage?,
    ): ScrubDecodeResult {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O_MR1) {
            return ScrubDecodeResult(null, "platform_no_frame")
        }
        val first = tryLocalReusable(uri, timeUs, log)
        if (first.bitmap != null) return first
        // If a cached retriever failed transiently, retry once with a fresh instance.
        if (first.outcome == "platform_reused_miss") {
            val fresh = decodeScaledScrubFrame(timeUs, log) { it.setDataSource(context, uri) }
            return ScrubDecodeResult(fresh, if (fresh == null) "platform_no_frame" else "platform_frame")
        }
        return first
    }

    private fun tryLocalReusable(
        uri: Uri,
        timeUs: Long,
        log: PreviewStage?,
    ): ScrubDecodeResult {
        var retriever: MediaMetadataRetriever?
        var reused = false
        synchronized(retrieverLock) {
            if (retrieverClosed) return ScrubDecodeResult(null, "session_closed")
            retrieverInUse = true
            retriever = cachedRetriever
            cachedRetriever = null
            cachedInput = null
            cachedBufferSession = null
            if (retriever != null) reused = true
        }
        var keep = false
        val bitmap =
            try {
                val active =
                    retriever ?: MediaMetadataRetriever().also { created ->
                        retriever = created
                        log?.invoke("platform_open", mapOf("reused" to "false"))
                        created.setDataSource(context, uri)
                    }
                if (reused) log?.invoke("platform_reuse", mapOf("reused" to "true"))
                extractScaledScrubFrame(active, timeUs, log)?.also { keep = true }
            } catch (e: Exception) {
                log?.invoke(
                    "platform_failure",
                    mapOf("exceptionType" to e.javaClass.simpleName, "reused" to reused.toString()),
                )
                null
            } finally {
                var releaseNow: MediaMetadataRetriever? = null
                synchronized(retrieverLock) {
                    retrieverInUse = false
                    if (keep && !retrieverClosed && retriever != null) {
                        cachedRetriever = retriever
                    } else {
                        releaseNow = retriever
                    }
                }
                runCatching { releaseNow?.release() }
            }
        return when {
            bitmap != null -> ScrubDecodeResult(bitmap, "platform_frame")
            reused -> ScrubDecodeResult(null, "platform_reused_miss")
            else -> ScrubDecodeResult(null, "platform_no_frame")
        }
    }

    private fun decodeProgressiveReusable(
        session: BufferedScrubMedia.Session,
        positionUs: Long,
        log: PreviewStage?,
    ): ScrubDecodeResult {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O_MR1) {
            return cachedNativeScrubResult(session, positionUs, log)
        }
        log?.invoke("strategy", mapOf("firstDecoder" to "platform"))
        var retriever: MediaMetadataRetriever? = null
        var input: BufferedScrubMedia.Input? = null
        var reused = false
        var staleRetriever: MediaMetadataRetriever? = null
        var staleInput: BufferedScrubMedia.Input? = null
        synchronized(retrieverLock) {
            if (retrieverClosed) return ScrubDecodeResult(null, "session_closed")
            retrieverInUse = true
            val existingRetriever = cachedRetriever
            val existingInput = cachedInput
            val existingSession = cachedBufferSession
            cachedRetriever = null
            cachedInput = null
            cachedBufferSession = null
            if (existingRetriever != null &&
                existingInput != null &&
                existingSession === session &&
                existingInput.valid()
            ) {
                retriever = existingRetriever
                input = existingInput
                reused = true
            } else {
                staleRetriever = existingRetriever
                staleInput = existingInput
            }
        }
        runCatching { staleRetriever?.release() }
        runCatching { staleInput?.close() }

        var keep = false
        var bitmap: Bitmap? = null
        var activeInput: BufferedScrubMedia.Input? = input
        try {
            val timeUs: Long
            if (reused) {
                timeUs = positionUs
                log?.invoke("platform_reuse", mapOf("reused" to "true"))
            } else {
                val created = session.input(positionUs) ?: return ScrubDecodeResult(null, "cache_input_missing")
                activeInput = created.first
                timeUs = created.second
                val createdRetriever = MediaMetadataRetriever()
                retriever = createdRetriever
                log?.invoke("platform_open", mapOf("reused" to "false"))
                createdRetriever.setDataSource(created.first)
            }
            val data = activeInput!!
            val raw = extractScaledScrubFrame(retriever!!, timeUs, log, retryExact = data::valid)
            val usable = data.frameUsable()
            log?.invoke(
                "platform_result",
                mapOf(
                    "bitmap" to (raw != null).toString(),
                    "accepted" to (raw != null && usable).toString(),
                    "readerClosed" to data.readerClosed.toString(),
                    "sessionCurrent" to session.current().toString(),
                    "missOffset" to data.firstMissPosition.toString(),
                    "reused" to reused.toString(),
                ),
            )
            if (raw != null && usable) {
                bitmap = raw
                keep = data.valid()
            } else {
                raw?.recycle()
            }
        } catch (e: Exception) {
            log?.invoke(
                "platform_failure",
                mapOf(
                    "exceptionType" to e.javaClass.simpleName,
                    "reused" to reused.toString(),
                    "cacheStore" to (activeInput?.lastStore ?: "none"),
                    "missOffset" to (activeInput?.firstMissPosition ?: -1L).toString(),
                ),
            )
        } finally {
            var releaseNow: MediaMetadataRetriever? = null
            var closeInputNow: BufferedScrubMedia.Input? = null
            synchronized(retrieverLock) {
                retrieverInUse = false
                if (keep && !retrieverClosed && retriever != null && activeInput != null) {
                    cachedRetriever = retriever
                    cachedInput = activeInput
                    cachedBufferSession = session
                } else {
                    releaseNow = retriever
                    closeInputNow = activeInput
                }
            }
            runCatching { releaseNow?.release() }
            runCatching { closeInputNow?.close() }
        }
        if (bitmap != null) return ScrubDecodeResult(bitmap, "platform_frame")
        if (!session.current()) return ScrubDecodeResult(null, "session_closed")
        if (reused && activeInput?.firstMissPosition == -1L) {
            // A stale cursor may recover on reopen. A known cache hole needs the native reader.
            return cachedScrubResult(session, positionUs, log)
        }
        return cachedNativeScrubResult(session, positionUs, log)
    }
}

private class PreviewStage(
    val canRefine: () -> Boolean,
    val emit: (String, Map<String, String>) -> Unit,
) {
    operator fun invoke(
        stage: String,
        fields: Map<String, String>,
    ) = emit(stage, fields)
}

private data class ScrubDecodeResult(
    val bitmap: Bitmap?,
    val outcome: String,
)

private fun extractScaledScrubFrame(
    decoder: MediaMetadataRetriever,
    timeUs: Long,
    log: PreviewStage?,
    retryExact: () -> Boolean = { true },
): Bitmap? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O_MR1) return null
    log?.invoke("platform_extract", mapOf("option" to "closest_sync"))
    val sync =
        decoder.getScaledFrameAtTime(
            timeUs,
            MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
            SCRUB_FRAME_WIDTH,
            SCRUB_FRAME_HEIGHT,
        )
    val peak = sync?.previewPeak()
    log?.invoke("sample_luma", mapOf("syncPeak" to (peak?.toString() ?: "unknown")))
    // Only retry uniform black samples for the active focus. A night scene or a missing
    // replacement must never be hidden. Both reads stay on this same cache-only cursor.
    if (sync != null && (peak == null || peak > 4 || log?.canRefine?.invoke() != true)) return sync
    if (!retryExact()) return sync
    log?.invoke("platform_extract", mapOf("option" to "closest"))
    val exact =
        try {
            decoder.getScaledFrameAtTime(
                timeUs,
                MediaMetadataRetriever.OPTION_CLOSEST,
                SCRUB_FRAME_WIDTH,
                SCRUB_FRAME_HEIGHT,
            )
        } catch (failure: RuntimeException) {
            if (sync == null) throw failure
            null
        }
    if (exact == null || exact === sync) return sync
    val exactPeak = exact.previewPeak()
    log?.invoke("sample_luma", mapOf("exactPeak" to (exactPeak?.toString() ?: "unknown")))
    if (sync != null && (exactPeak == null || exactPeak <= 4)) {
        exact.recycle()
        return sync
    }
    sync?.recycle()
    return exact
}

private fun Bitmap.previewPeak(): Int? {
    if (isRecycled || width < 1 || height < 1) return null
    return try {
        previewPeakLuma(width, height) { x, y -> getPixel(x, y) }
    } catch (_: IllegalStateException) {
        null // Hardware-only bitmap.
    }
}

private inline fun decodeScaledScrubFrame(
    timeUs: Long,
    log: PreviewStage?,
    setSource: (MediaMetadataRetriever) -> Unit,
): Bitmap? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O_MR1) return null
    val decoder = MediaMetadataRetriever()
    return try {
        log?.invoke("platform_open", emptyMap())
        setSource(decoder)
        extractScaledScrubFrame(decoder, timeUs, log)
    } catch (e: Exception) {
        log?.invoke("platform_failure", mapOf("exceptionType" to e.javaClass.simpleName))
        null
    } finally {
        runCatching { decoder.release() }
    }
}

internal fun decodeCachedScrubFrame(
    session: BufferedScrubMedia.Session,
    positionUs: Long,
): Bitmap? = cachedScrubResult(session, positionUs).bitmap

private fun cachedScrubResult(
    session: BufferedScrubMedia.Session,
    positionUs: Long,
    log: PreviewStage? = null,
): ScrubDecodeResult {
    log?.invoke("strategy", mapOf("firstDecoder" to "platform"))
    val (input, timeUs) = session.input(positionUs) ?: return ScrubDecodeResult(null, "cache_input_missing")
    val platform =
        input.use { data ->
            val bitmap = decodeScaledScrubFrame(timeUs, log) { it.setDataSource(data) }
            val usable = data.frameUsable()
            log?.invoke(
                "platform_result",
                mapOf(
                    "bitmap" to (bitmap != null).toString(),
                    "accepted" to (bitmap != null && usable).toString(),
                    "readerClosed" to data.readerClosed.toString(),
                    "sessionCurrent" to session.current().toString(),
                    "missOffset" to data.firstMissPosition.toString(),
                ),
            )
            if (usable) {
                bitmap
            } else {
                bitmap?.recycle()
                null
            }
        }
    if (platform != null) return ScrubDecodeResult(platform, "platform_frame")
    if (!session.current()) return ScrubDecodeResult(null, "session_closed")
    return cachedNativeScrubResult(session, positionUs, log)
}

private fun cachedNativeScrubResult(
    session: BufferedScrubMedia.Session,
    positionUs: Long,
    log: PreviewStage?,
): ScrubDecodeResult {
    // Each decoder gets its own reader, since sparse input records misses per cursor.
    val (retry, at) = session.input(positionUs) ?: return ScrubDecodeResult(null, "cache_input_lost")
    return retry.use {
        val details = LongArray(7) { -1L }
        log?.invoke("ffmpeg_enter", mapOf("sourceSize" to it.size.toString()))
        val pixels =
            com.yfuse.core2.android.FfmpegNativeBridge
                .cachedPreview(it, at, details)
        val stages =
            listOf(
                "setup",
                "container_open",
                "video_stream",
                "codec_open",
                "seek",
                "packet_read",
                "packet_send",
                "frame_receive",
                "timestamp",
                "scale",
                "done",
            )
        log?.invoke(
            "ffmpeg_result",
            mapOf(
                "nativeStage" to (stages.getOrNull(details[0].toInt()) ?: "legacy_or_unavailable"),
                "nativeError" to details[1].toString(),
                "cacheStore" to it.lastStore,
                "missingRegion" to
                    when {
                        it.firstMissPosition < 0 -> "none"
                        it.firstMissPosition < 524288L -> "header"
                        it.sourceLength - it.firstMissPosition <= 16777216L -> "tail"
                        else -> "body"
                    },
                "nativeResult" to
                    when {
                        pixels != null -> "frame"
                        !session.current() -> "session_closed"
                        it.firstMissPosition >= 0 -> "cache_hole"
                        details[5] == 1L -> "deadline"
                        details[6] == 1L -> "byte_limit"
                        details[1] < 0 && details[0] >= 0 -> "ffmpeg_error"
                        details[3] >= 512 -> "packet_limit"
                        else -> "no_frame"
                    },
                "bytesRead" to details[2].toString(),
                "packetsRead" to details[3].toString(),
                "frameUs" to details[4].toString(),
                "deadline" to details[5].toString(),
                "byteLimit" to details[6].toString(),
                "missOffset" to it.firstMissPosition.toString(),
                "rgbaBytes" to (pixels?.size ?: 0).toString(),
            ),
        )
        if (!session.current()) return ScrubDecodeResult(null, "session_closed")
        if (!it.valid()) {
            session.recordGap(positionUs, it, metadata = details[0] == 1L || details[0] == 4L)
            return ScrubDecodeResult(null, "cache_read_miss")
        }
        if (pixels == null) {
            val available = com.yfuse.core2.android.FfmpegNativeBridge.available
            return ScrubDecodeResult(null, if (available) "ffmpeg_no_frame" else "ffmpeg_unavailable")
        }
        if (pixels.size !=
            SCRUB_FRAME_WIDTH * SCRUB_FRAME_HEIGHT * 4
        ) {
            return ScrubDecodeResult(null, "invalid_frame_size")
        }
        val bitmap =
            Bitmap.createBitmap(SCRUB_FRAME_WIDTH, SCRUB_FRAME_HEIGHT, Bitmap.Config.ARGB_8888).apply {
                copyPixelsFromBuffer(java.nio.ByteBuffer.wrap(pixels))
            }
        ScrubDecodeResult(bitmap, "ffmpeg_frame")
    }
}
