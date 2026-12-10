package com.yfuse.core2.android

import android.content.Context
import com.yfuse.core.logging.AppLog
import com.yfuse.core2.api.YMediaItem
import com.yfuse.core2.api.YMediaSourceHints
import com.yfuse.core2.api.YPlaybackException
import com.yfuse.core2.bitstream.YBitstream
import com.yfuse.core2.bitstream.YDolbyVisionNalEvidence
import com.yfuse.core2.capability.YAudioRequirement
import com.yfuse.core2.capability.YContainer
import com.yfuse.core2.capability.YHdrType
import com.yfuse.core2.capability.YVideoCodec
import com.yfuse.core2.capability.YVideoRequirement
import com.yfuse.core2.demux.YDemuxTrackType
import com.yfuse.core2.dolby.YDolbyVisionStreamEvidence
import com.yfuse.core2.network.YTransportCredentials
import com.yfuse.core2.strategy.YPlaybackRequest
import com.yfuse.core2.strategy.shouldRequestEnhancedProbe
import kotlinx.coroutines.CancellationException

/**
 * Deep metadata probe over the demux-only FFmpeg bridge.
 *
 * It is deliberately invoked only for formats where the platform extractor failed or may hide
 * important bitstream metadata (notably Matroska/TS Dolby Vision). No packet is decoded here.
 */
internal class AndroidEnhancedMediaProbe(
    private val createDemuxer: () -> AndroidFfmpegDemuxer = ::AndroidFfmpegDemuxer,
    private val clock: () -> Long = System::nanoTime,
    /** Test seam replacing the FFmpeg open; production always demuxes the real source. */
    private val probeSource: ((YMediaItem) -> YCore2ProbeResult?)? = null,
    private val context: Context? = null,
) {
    private val probeCacheLock = Any()
    private val preparedDemux = AndroidPreparedMediaSlot<AndroidPreparedEnhancedDemux> { it.close() }

    fun takePreparedDemux(item: YMediaItem): AndroidPreparedEnhancedDemux? = preparedDemux.take(item)

    fun closePreparedDemux() = preparedDemux.close()

    fun returnPreparedDemux(
        item: YMediaItem,
        source: AndroidPreparedEnhancedDemux,
    ) = preparedDemux.offer(item, source)

    /**
     * Recent deep-probe failures, each with the nanoTime after which it may be retried.
     *
     * Route evaluation runs again for every recovery tier and every in-place retry. When FFmpeg
     * cannot open a source, each of those evaluations used to pay the full open (about five
     * seconds over the network) for the same answer before the actual open failed again in
     * milliseconds. Remembering the failure briefly keeps the recovery chain honest about time
     * without pinning the route: a recovered network is retried after the window, while a
     * refreshed URL, authorization or explicit viewer retry is attempted immediately.
     */
    private val failureCache = HashMap<EnhancedProbeFailureKey, TimedProbeFailure>()
    private var retryGeneration = 0L

    /** A viewer retry must read the source again, even inside the automatic recovery cooldown. */
    fun resetFailuresForRetry() {
        synchronized(probeCacheLock) {
            retryGeneration++
            failureCache.clear()
        }
    }

    /**
     * Successful deep probes for this evaluator's lifetime, newest last.
     *
     * The reasoning matches [AndroidCore2MediaProbe]: this opens the real source over the network
     * to read bitstream metadata, route evaluation can run several times during one cold start,
     * and every repeat re-reads the same bytes for the same answer while the first frame waits.
     */
    private val probeCache = LinkedHashMap<String, YCore2ProbeResult.Success>()

    /**
     * [knownDolbyEvidence] is the platform probe's own RPU/enhancement-layer scan of the same
     * source. When it already saw RPU NAL units there is nothing left for the sample read here
     * to learn, so the probe stops at stream metadata instead of pulling 24 more video samples.
     */
    fun probe(
        item: YMediaItem,
        knownDolbyEvidence: YDolbyVisionNalEvidence? = null,
        retainForPlayback: Boolean = false,
        budget: AndroidProbeBudget? = null,
    ): YCore2ProbeResult? {
        budget?.ensureActive()
        val cacheKey = item.enhancedProbeCacheKey()
        // Media identity may survive a refreshed URL or authorization headers; failures may not.
        val failureKey =
            EnhancedProbeFailureKey(cacheKey, item.uri, item.headers.toMap(), item.transportCredentials)
        val now = clock()
        val probeGeneration =
            synchronized(probeCacheLock) {
                probeCache[cacheKey]?.let { cached -> return cached }
                failureCache[failureKey]?.let { failed ->
                    if (now - failed.retryAfterNs < 0L) return failed.result
                    failureCache.remove(failureKey)
                }
                retryGeneration
            }
        val result =
            yCoreStartupStage("enhanced_probe", item) {
                if (budget == null) {
                    probeUncached(item, knownDolbyEvidence, retainForPlayback, null)
                } else {
                    runMetadataProbeStage(
                        parent = budget,
                        lane = AndroidMetadataProbeLane.enhanced,
                        limitMs = 18_000L,
                        stageName = "enhanced",
                        reserveMs = 2_000L,
                        unavailable = { YCore2ProbeResult.Failure(YCore2ProbeFailure.Deadline) },
                        busy = { YCore2ProbeResult.Failure(YCore2ProbeFailure.Busy) },
                    ) { stage -> probeUncached(item, knownDolbyEvidence, retainForPlayback, stage) }
                }
            }
        budget?.ensureActive()
        synchronized(probeCacheLock) {
            // A cancelled native probe may finish late; it cannot poison the viewer's new attempt.
            if (probeGeneration != retryGeneration) return result
            when (result) {
                is YCore2ProbeResult.Success -> {
                    failureCache.remove(failureKey)
                    probeCache.remove(cacheKey)
                    probeCache[cacheKey] = result
                    while (probeCache.size > MAX_CACHED_ENHANCED_PROBES) {
                        probeCache.remove(probeCache.keys.first())
                    }
                }
                // Failures are remembered only for a short window, never for the session: a
                // failure here is often an unreachable source, and the route must become
                // playable again as soon as the network recovers.
                is YCore2ProbeResult.Failure -> {
                    // Busy means another probe held the lane and this one never looked at the
                    // source. Caching it skipped the deep probe for the next 30 seconds of starts.
                    // A runtime fault (out of memory) says as little about the source.
                    if (result.reason != YCore2ProbeFailure.Busy &&
                        result.reason != YCore2ProbeFailure.RuntimeFault
                    ) {
                        failureCache[failureKey] =
                            TimedProbeFailure(result, retryAfterNs = clock() + FAILED_ENHANCED_PROBE_RETRY_NS)
                        while (failureCache.size > MAX_CACHED_ENHANCED_PROBES) {
                            failureCache.remove(failureCache.keys.first())
                        }
                    }
                }
                null -> Unit
            }
        }
        return result
    }

    private fun probeUncached(
        item: YMediaItem,
        knownDolbyEvidence: YDolbyVisionNalEvidence?,
        retainForPlayback: Boolean,
        budget: AndroidProbeBudget?,
    ): YCore2ProbeResult? {
        probeSource?.let { source -> return source(item) }
        val demuxer = createDemuxer()
        if (!demuxer.available) return null
        var proxy: AndroidYCoreHttpProxy? = null
        var retained = false
        var sampledVideo = false
        var proxyCancellation: AutoCloseable? = null
        val demuxCancellation = budget?.onCancel(demuxer::cancelPendingRead)
        return try {
            budget?.ensureActive()
            if (context != null && shouldProxyEnhancedSourceUri(item.uri)) {
                proxy =
                    AndroidYCoreHttpProxy(
                        context = context,
                        userAgent =
                            item.headers.entries
                                .firstOrNull { it.key.equals("User-Agent", true) }
                                ?.value
                                .orEmpty(),
                        cacheMaximumBytes = item.cacheMaximumBytes,
                    )
                proxyCancellation = proxy?.let { budget?.onCancel(it::close) }
            }
            budget?.ensureActive()
            demuxer.sourceFailure = { proxy?.sourceFailure(item.uri) }
            val source =
                (
                    proxy?.enhancedSource(item, probeOnly = !retainForPlayback)
                        ?: enhancedDemuxSource(item, probeOnly = !retainForPlayback)
                ).copy(
                    startupAnalysis = retainForPlayback && item.allowsShortDemuxAnalysis(),
                )
            var result = demuxer.open(source, budget = budget)
            if (source.startupAnalysis && !result.hasRequiredStartupTracks(item)) {
                AppLog.info(
                    "player.core2",
                    "demux_analysis_expanded",
                    "Incomplete startup tracks require full analysis",
                )
                // Container hints are not proof. Reopen with the full analysis budget if incomplete.
                budget?.ensureActive()
                result = demuxer.open(source.copy(startupAnalysis = false), budget = budget)
            }
            budget?.ensureActive()
            val videoTrack =
                result.tracks.firstOrNull { it.type == YDemuxTrackType.Video && it.video != null }
            val audioTrack =
                result.tracks.preferredAudioTrack(item.initialTrackSelection?.audio)
                    ?: result.tracks.firstOrNull { it.type == YDemuxTrackType.Audio && it.audio != null }
            val audio = audioTrack?.audio
            if (videoTrack == null) {
                // Audio-only media reaches the enhanced probe whenever the platform extractor could
                // not open the container at all, so it has to be answered here too.
                val audioOnly = audio ?: return YCore2ProbeResult.Failure(YCore2ProbeFailure.NoPlayableTrack)
                return YCore2ProbeResult.Success(
                    playbackRequest =
                        YPlaybackRequest(
                            container = result.container,
                            video = ENHANCED_AUDIO_ONLY_VIDEO_PLACEHOLDER,
                            audio =
                                YAudioRequirement(
                                    codec = audioOnly.codec,
                                    channelCount = audioOnly.channelCount.coerceAtLeast(1),
                                    sampleRate = audioOnly.sampleRate.coerceAtLeast(1),
                                ),
                            audioOnly = true,
                            platformDemuxSupported = false,
                            enhancedDemuxSupported = true,
                            preferTunnel = false,
                        ),
                    videoMime = "",
                    audioMime = audioOnly.mimeType,
                    durationMs = (result.durationUs ?: 0L).coerceAtLeast(0L) / 1_000L,
                )
            }
            val video = requireNotNull(videoTrack.video)
            val packing = video.samplePacking
            var rpuCount = 0
            var enhancementLayerCount = 0
            if (knownDolbyEvidence?.rpuPresent == true) {
                rpuCount = knownDolbyEvidence.rpuCount
                enhancementLayerCount = knownDolbyEvidence.enhancementLayerCount
            } else if (packing != null && (video.dolbyVisionConfig != null || item.sourceHints?.dolbyVision == true)) {
                sampledVideo = true
                demuxer.selectTracks(setOf(videoTrack.id))
                for (sampleIndex in 0 until DOLBY_PROBE_SAMPLE_LIMIT) {
                    budget?.ensureActive()
                    val sample = demuxer.readSample() ?: break
                    if (sample.trackId != videoTrack.id) continue
                    val evidence = YBitstream.dolbyVisionEvidence(sample.data, packing)
                    rpuCount += evidence.rpuCount
                    enhancementLayerCount += evidence.enhancementLayerCount
                    // Routing uses presence. Once both kinds are observed, more packets cannot change it.
                    if (rpuCount > 0 && enhancementLayerCount > 0) break
                }
            }
            val dolbyEvidence =
                video.dolbyVisionConfig?.let { config ->
                    YDolbyVisionStreamEvidence(
                        config = config,
                        observedNals = YDolbyVisionNalEvidence(rpuCount, enhancementLayerCount),
                    )
                }
            val probe =
                YCore2ProbeResult.Success(
                    playbackRequest =
                        YPlaybackRequest(
                            container = result.container,
                            video =
                                YVideoRequirement(
                                    codec = video.codec,
                                    width = video.width,
                                    height = video.height,
                                    frameRate = video.frameRate,
                                    bitDepth = video.bitDepth,
                                    hdrType = video.hdrType,
                                    dolbyVisionProfile = video.dolbyVisionConfig?.profile,
                                ),
                            audio =
                                audio?.let {
                                    YAudioRequirement(
                                        codec = it.codec,
                                        channelCount = it.channelCount.coerceAtLeast(1),
                                        sampleRate = it.sampleRate.coerceAtLeast(1),
                                    )
                                },
                            platformDemuxSupported = false,
                            enhancedDemuxSupported = true,
                            fallbackHdrType =
                                video.dolbyVisionConfig?.compatibleBaseHdr
                                    ?: YHdrType.Hdr10.takeIf { video.hdrType == YHdrType.Hdr10Plus },
                            preferTunnel = false,
                        ),
                    videoMime = video.mimeType,
                    audioMime = audio?.mimeType,
                    durationMs = (result.durationUs ?: 0L).coerceAtLeast(0L) / 1_000L,
                    dolbyVisionConfig = video.dolbyVisionConfig,
                    dolbyVisionStreamEvidence = dolbyEvidence,
                    unconfiguredDolbyVisionSignal =
                        video.dolbyVisionConfig == null && (rpuCount > 0 || enhancementLayerCount > 0),
                )
            if (retainForPlayback &&
                probe.unconfiguredDolbyVisionSignal.not() &&
                result.tracks.count { it.audio != null } >= (item.sourceHints?.audioTrackCount ?: 0) &&
                video.width > 0 &&
                video.height > 0
            ) {
                // A full open retains FFmpeg's analyzed packets. NAL sampling advances them, so
                // only then seek back; metadata-only probes do not incur a redundant range seek.
                val reset =
                    runCatching {
                        if (sampledVideo) demuxer.seekTo(0L)
                        demuxer.selectTracks(emptySet())
                    }.isSuccess
                if (reset) {
                    val transfer = {
                        demuxer.clearProbeDeadline()
                        preparedDemux
                            .exchange(item, AndroidPreparedEnhancedDemux(demuxer, result, proxy))
                            .also { retained = true }
                    }
                    val previous = if (budget != null) budget.ifActive(transfer) else transfer()
                    previous?.let { runCatching(it::close) }
                }
            }
            probe
        } catch (failure: Throwable) {
            if (failure is CancellationException) throw failure
            budget?.ensureActive()
            val typed = proxy?.sourceFailure(item.uri) ?: failure.mediaSourceFailure() ?: failure as? YPlaybackException
            logEnhancedProbeFailure(item, failure, typed)
            probeThrowableFailure(failure) { typed?.mediaSourceFailure() }
        } finally {
            demuxCancellation?.close()
            proxyCancellation?.close()
            if (!retained) {
                try {
                    demuxer.close()
                } finally {
                    proxy?.close()
                }
            }
        }
    }

    private class TimedProbeFailure(
        val result: YCore2ProbeResult.Failure,
        val retryAfterNs: Long,
    )
}

private data class EnhancedProbeFailureKey(
    val mediaKey: String,
    val uri: String,
    val headers: Map<String, String>,
    val credentials: YTransportCredentials?,
) {
    override fun toString(): String = "EnhancedProbeFailureKey([redacted])"
}

private val ENHANCED_AUDIO_ONLY_VIDEO_PLACEHOLDER =
    YVideoRequirement(
        codec = YVideoCodec.Unknown,
        width = 0,
        height = 0,
        frameRate = 0f,
        bitDepth = 8,
        hdrType = YHdrType.Sdr,
        surfaceOutputRequired = false,
    )

private const val DOLBY_PROBE_SAMPLE_LIMIT = 24

internal fun YCore2ProbeResult.Success.requiresEnhancedTruthProbe(hintedHighDynamicRange: Boolean = false): Boolean {
    val request = playbackRequest
    // Platform TS extraction can expose AAC while silently omitting its HEVC video stream.
    if (request.audioOnly && request.container in setOf(YContainer.MpegTs, YContainer.M2ts)) return true
    // A successful video probe is not proof that MediaExtractor exposed every elementary stream.
    // When it reports no audio at all, ask FFmpeg once before treating the source as video-only.
    if (request.audio == null) return true
    // Some platform extractors report video/dolby-vision but omit dvcC/dvvC/dvwC, especially for
    // Matroska and MPEG-TS. Never treat that missing container metadata as an unsupported profile:
    // require YCore's bounded FFmpeg truth probe before the route planner sees the stream.
    if (request.video.hdrType == YHdrType.DolbyVision && dolbyVisionConfig == null) return true
    return shouldRequestEnhancedProbe(
        container = request.container,
        videoCodec = request.video.codec,
        audioCodec = request.audio?.codec,
        hdrType = request.video.hdrType,
        bitDepth = request.video.bitDepth,
        hintedHighDynamicRange = hintedHighDynamicRange,
    )
}

internal fun YCore2ProbeResult.Success.requiresEnhancedTruthProbe(item: YMediaItem): Boolean =
    (
        playbackRequest.audioOnly &&
            (
                item.mimeType?.startsWith(
                    "video/",
                    ignoreCase = true,
                ) == true ||
                    !item.sourceHints?.videoCodec.isNullOrBlank()
            )
    ) ||
        (item.sourceHints?.dolbyVision == true && dolbyVisionConfig == null) ||
        requiresEnhancedTruthProbe(hintedHighDynamicRange = item.sourceHints.hintsHighDynamicRange())

/** True when the server labels the source HDR/HLG/Dolby Vision, whatever the platform extractor says. */
internal fun YMediaSourceHints?.hintsHighDynamicRange(): Boolean {
    if (this == null) return false
    if (dolbyVision) return true
    val label = dynamicRange?.uppercase() ?: return false
    return HIGH_DYNAMIC_RANGE_LABEL_MARKERS.any(label::contains)
}

/**
 * Everything a deep probe result depends on besides the bytes it reads.
 *
 * [com.yfuse.core2.network.YCacheIdentity] is preferred over the URI for the same reason as in
 * [AndroidCore2MediaProbe]: a playback URI carries a rotating play-session id that would defeat
 * the cache within a single launch.
 */
private fun YMediaItem.enhancedProbeCacheKey(): String =
    listOf(
        cacheIdentity?.let { identity -> "id:${identity.scope}/${identity.mediaId}/${identity.version}" }
            ?: "uri:$uri",
        mimeType.orEmpty(),
        (sourceHints?.dolbyVision == true).toString(),
        initialTrackSelection?.orNull().toString(),
    ).joinToString("\u0000")

private const val MAX_CACHED_ENHANCED_PROBES = 4
private val HIGH_DYNAMIC_RANGE_LABEL_MARKERS = listOf("HDR", "HLG", "DOLBY", "PQ")
private const val FAILED_ENHANCED_PROBE_RETRY_NS = 30_000_000_000L

private fun logEnhancedProbeFailure(
    item: YMediaItem,
    failure: Throwable,
    typed: YPlaybackException?,
) {
    // The deep probe is the first FFmpeg open of a source. When it fails, the bundle
    // needs the same typed detail the playback open reports, or the five seconds it
    // cost stay unexplained between "route_selected" lines.
    AppLog.warning(
        category = "player.core2",
        event = "enhanced_probe_failed",
        message = "YCore FFmpeg truth probe could not open the source",
        throwable = failure,
        attributes =
            mapOf(
                "failureCategory" to (typed?.category?.name ?: "Unknown"),
                "failureStage" to (typed?.stage?.name ?: "Unknown"),
                "failureDetail" to typed?.safeDetail.orEmpty(),
                "sourceScheme" to item.uri.substringBefore(':').lowercase(),
            ),
    )
}
