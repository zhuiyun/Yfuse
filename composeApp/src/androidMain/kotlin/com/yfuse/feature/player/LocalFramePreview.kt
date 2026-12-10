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
import com.yfuse.core2.android.BufferedScrubMedia
import com.yfuse.core2.android.core2CustomHeaders
import com.yfuse.core2.android.core2MediaHeaders
import com.yfuse.core2.android.requiresYCoreAdaptiveProxy
import com.yfuse.core2.api.YBufferRangeCoverage
import com.yfuse.core2.api.YBufferSnapshot
import com.yfuse.core2.api.YBufferedRange
import com.yfuse.core2.api.normalizeBufferedRanges
import kotlinx.coroutines.Dispatchers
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
private const val SCRUB_FRAME_INTERVAL_MS = 1_000L
private const val SCRUB_FRAME_WIDTH = 320
private const val SCRUB_FRAME_HEIGHT = 180
private const val SCRUB_BITMAP_CACHE_MAX_FRAMES = 24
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

@Composable
internal fun BindScrubPreviewSurface(
    board: TrickplayStoryboard?,
    sampler: AmbientFrameSampler,
) {
    val id = board?.urlPattern?.removePrefix(PREVIEW_SCHEME)?.substringBefore('/')
    val session = id?.let(previewSessions::get)
    DisposableEffect(session, sampler) {
        session?.surfaceSampler = sampler
        onDispose { if (session?.surfaceSampler === sampler) session.surfaceSampler = null }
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
            observedRanges = snapshot.ranges
        } else {
            generation = snapshot.generation
            if (snapshot.ranges.isNotEmpty()) {
                observedRanges = normalizeBufferedRanges(observedRanges + snapshot.ranges)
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
    val frameMs = session.frameTime(evidence, previewPosition, probeCachedFrame)
    if (trace != null) {
        SideEffect {
            val range = evidence.ranges.firstOrNull { previewPosition >= it.startMs && previewPosition < it.endMs }
            val decision =
                when {
                    session.isLocal -> "local_file"
                    range != null -> "reported_range"
                    probeCachedFrame -> "probe_cache"
                    frameMs != null -> "retained_range"
                    evidence.coverage == YBufferRangeCoverage.Unknown -> "no_range_evidence"
                    else -> "outside_range"
                }
            trace.check(
                positionMs,
                evidence,
                playback.diagnostics.playMethod,
                decision,
                range ?: session.retainedRange(evidence, previewPosition) ?: evidence.ranges.minByOrNull {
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
    // Seed a picture drag with its already rendered frame while the target thumbnail decodes.
    // Treat the copy only as evidence for the sampled playhead, never as an arbitrary seek target.
    var surfaceFrame by remember(session, evidence.sessionId, trace) { mutableStateOf<Pair<Long, ImageBitmap>?>(null) }
    LaunchedEffect(session, evidence.sessionId, trace) {
        if (trace == null || probeCachedFrame) return@LaunchedEffect
        val start = session.playback.value
        val target = latestFrameMs.value ?: return@LaunchedEffect
        if (start.buffering ||
            kotlin.math.abs(start.positionMs - target) > SCRUB_FRAME_INTERVAL_MS
        ) {
            return@LaunchedEffect
        }
        val copied = session.surfaceSampler?.snapshot(SCRUB_FRAME_WIDTH) ?: return@LaunchedEffect
        val now = session.playback.value
        if (now.buffering ||
            kotlin.math.abs(now.positionMs - start.positionMs) > SCRUB_FRAME_INTERVAL_MS ||
            session.bufferEvidence(now).sessionId != evidence.sessionId
        ) {
            return@LaunchedEffect
        }
        surfaceFrame = start.positionMs to copied
    }
    val latestTrace = rememberUpdatedState(trace)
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
                        targetChanged = { waitMs ->
                            withTimeoutOrNull(waitMs) {
                                snapshotFlow { latestFrameMs.value }.first { it != targetMs }
                                true
                            } ?: false
                        },
                    ) { session.decode(targetMs, request) }
                try {
                    ensureActive()
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    bitmap?.recycle()
                    throw cancelled
                }
                val now = session.bufferEvidence(session.playback.value)
                if (bitmap != null &&
                    now.sessionId == evidence.sessionId &&
                    session.frameTime(now, targetMs, probeCachedFrame) != null
                ) {
                    val image = bitmap.asImageBitmap()
                    session.cacheBitmap(evidence.sessionId, targetMs, image)
                    lastDecoded = targetMs to image
                } else if (bitmap != null) {
                    request?.discarded(if (now.sessionId != evidence.sessionId) "session_changed" else "range_changed")
                    bitmap.recycle()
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
    val recent = lastDecoded
    if (recent?.first == frameMs) {
        if (trace != null) SideEffect { trace.selectedSample(frameMs) }
        return ScrubPreviewImage(recent.second, exact = true)
    }
    if (probeCachedFrame) return null
    val fallback =
        selectDragPreviewSample(frameMs, recent?.first, keepRecent = trace != null) { sample ->
            if (session.frameTime(evidence, sample, false) ==
                null
            ) {
                null
            } else {
                session.cachedBitmap(evidence.sessionId, sample)
            }
        } ?: surfaceFrame?.takeIf { kotlin.math.abs(frameMs - it.first) <= 3 * SCRUB_FRAME_INTERVAL_MS } ?: return null
    if (trace != null) SideEffect { trace.selectedSample(fallback.first) }
    return ScrubPreviewImage(fallback.second, exact = false)
}

/** Prefer adjacent samples. During a drag, keep the last decodable sample from this gesture. */
internal fun <T : Any> selectDragPreviewSample(
    frameMs: Long,
    recentMs: Long?,
    keepRecent: Boolean,
    cached: (Long) -> T?,
): Pair<Long, T>? {
    if (recentMs != null && kotlin.math.abs(recentMs - frameMs) <= SCRUB_FRAME_INTERVAL_MS) {
        cached(recentMs)?.let { return recentMs to it }
    }
    for (adjacent in listOf(frameMs - SCRUB_FRAME_INTERVAL_MS, frameMs + SCRUB_FRAME_INTERVAL_MS)) {
        cached(adjacent)?.let { return adjacent to it }
    }
    if (keepRecent && recentMs != null) cached(recentMs)?.let { return recentMs to it }
    return null
}

private class LocalFramePreviewSession(
    private val context: Context,
    private val item: PlayerMediaItem,
    val playback: State<PlaybackState>,
) {
    val id = UUID.randomUUID().toString()
    var surfaceSampler: AmbientFrameSampler? = null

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
    private val bitmapCache = LruCache<Long, ImageBitmap>(SCRUB_BITMAP_CACHE_MAX_FRAMES)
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
    ): Long? {
        if (positionMs < 0L) return null
        val sampledMs = positionMs / SCRUB_FRAME_INTERVAL_MS * SCRUB_FRAME_INTERVAL_MS
        if (isLocal || probeCachedFrame) return sampledMs
        return rangeTracker.rangeContaining(snapshot, positionMs)?.let { maxOf(it.startMs, sampledMs) }
    }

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

    suspend fun decode(
        timeMs: Long,
        trace: SeekPreviewTrace?,
    ): Bitmap? {
        val attempt = trace?.decoding(timeMs) ?: 0
        val started = TimeSource.Monotonic.markNow()
        val log: PreviewStage = { stage, fields ->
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
            val result =
                withContext(previewDecoder) {
                    val timeUs = timeMs * 1_000L
                    val decoded =
                        runInterruptible {
                            if (localSource != null) {
                                decodeLocalReusable(localSource, timeUs, log)
                            } else {
                                buffer?.let { session ->
                                    if (adaptive) {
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
                mapOf("exceptionType" to e.javaClass.simpleName, "reused" to reused.toString()),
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

private typealias PreviewStage = (String, Map<String, String>) -> Unit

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
    return decoder.getScaledFrameAtTime(
        timeUs,
        MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
        SCRUB_FRAME_WIDTH,
        SCRUB_FRAME_HEIGHT,
    ) ?: run {
        if (!retryExact()) return null
        log?.invoke("platform_extract", mapOf("option" to "closest"))
        decoder.getScaledFrameAtTime(
            timeUs,
            MediaMetadataRetriever.OPTION_CLOSEST,
            SCRUB_FRAME_WIDTH,
            SCRUB_FRAME_HEIGHT,
        )
    }
}

private inline fun decodeScaledScrubFrame(
    timeUs: Long,
    noinline log: PreviewStage?,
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
        if (!it.valid()) return ScrubDecodeResult(null, "cache_read_miss")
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
