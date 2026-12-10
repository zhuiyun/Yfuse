package com.yfuse.core2.android

import android.content.Context
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Build
import com.yfuse.core.logging.AppLog
import com.yfuse.core2.api.YChapter
import com.yfuse.core2.api.YMediaItem
import com.yfuse.core2.api.YPlaybackException
import com.yfuse.core2.api.YPlaybackRoute
import com.yfuse.core2.bitstream.YBitstream
import com.yfuse.core2.bitstream.YDolbyVisionNalEvidence
import com.yfuse.core2.bitstream.YSamplePacking
import com.yfuse.core2.capability.YAudioRequirement
import com.yfuse.core2.capability.YCapabilityProvider
import com.yfuse.core2.capability.YContainer
import com.yfuse.core2.capability.YHdrType
import com.yfuse.core2.capability.YVideoCodec
import com.yfuse.core2.capability.YVideoRequirement
import com.yfuse.core2.demux.YMatroskaChapterParser
import com.yfuse.core2.demux.YMatroskaChaptersResult
import com.yfuse.core2.dolby.YDolbyVisionCodecFamily
import com.yfuse.core2.dolby.YDolbyVisionConfig
import com.yfuse.core2.dolby.YDolbyVisionRouteDecision
import com.yfuse.core2.dolby.YDolbyVisionRouter
import com.yfuse.core2.dolby.YDolbyVisionStreamEvidence
import com.yfuse.core2.dolby.YMatroskaDolbyVisionMetadataParser
import com.yfuse.core2.dolby.YMatroskaDolbyVisionMetadataResult
import com.yfuse.core2.dolby.YMatroskaTrackCodec
import com.yfuse.core2.dolby.YMatroskaTrackCodecParser
import com.yfuse.core2.dolby.YMatroskaTrackCodecResult
import com.yfuse.core2.quirk.YDeviceIdentity
import com.yfuse.core2.quirk.YDeviceQuirkAction
import com.yfuse.core2.quirk.YDeviceQuirkDatabase
import com.yfuse.core2.quirk.YDeviceQuirkRule
import com.yfuse.core2.quirk.YTextMatch
import com.yfuse.core2.render.YNativeGpuRuntimeProbe
import com.yfuse.core2.strategy.DefaultYPlaybackStrategy
import com.yfuse.core2.strategy.YDecodePath
import com.yfuse.core2.strategy.YDecoderPreference
import com.yfuse.core2.strategy.YDemuxPath
import com.yfuse.core2.strategy.YOptimizationPreference
import com.yfuse.core2.strategy.YPlaybackPlan
import com.yfuse.core2.strategy.YPlaybackRequest
import com.yfuse.core2.strategy.YPlaybackStrategy
import com.yfuse.core2.strategy.YRenderPath
import com.yfuse.core2.strategy.enhancedAudioCodecIsMoreReliable
import kotlinx.coroutines.CancellationException
import java.nio.ByteBuffer

internal enum class YCore2ProbeFailure {
    SourceUnavailable,

    /** The stage ran out of time; the source may simply be slow. */
    Deadline,

    /** Another probe held the lane, so this one never ran. Carries no evidence about the source. */
    Busy,

    NoPlayableTrack,
    NoVideoTrack,
    UnknownVideoCodec,

    /**
     * The process, not the source, failed: out of memory or stack while probing. Like [Busy] it
     * carries no evidence about the source and is never remembered as a failure of it.
     */
    RuntimeFault,
}

/**
 * What a probe that threw reports. A [VirtualMachineError] (OutOfMemoryError, StackOverflowError)
 * says the process was short of memory at that moment; classing it as an unavailable source made
 * later starts skip a route that works as soon as memory is back.
 */
internal fun probeThrowableFailure(
    error: Throwable,
    sourceFailure: () -> YPlaybackException?,
): YCore2ProbeResult.Failure =
    if (error is VirtualMachineError) {
        YCore2ProbeResult.Failure(YCore2ProbeFailure.RuntimeFault)
    } else {
        YCore2ProbeResult.Failure(YCore2ProbeFailure.SourceUnavailable, sourceFailure())
    }

internal sealed interface YCore2ProbeResult {
    data class Success(
        val playbackRequest: YPlaybackRequest,
        val videoMime: String,
        val audioMime: String?,
        val durationMs: Long,
        val dolbyVisionConfig: YDolbyVisionConfig? = null,
        val dolbyVisionStreamEvidence: YDolbyVisionStreamEvidence? = null,
        /** Dolby NAL units were observed even though the container omitted its profile record. */
        val unconfiguredDolbyVisionSignal: Boolean = false,
        /** The video's pixel aspect ratio when the container states one; see [statedPixelAspectRatio]. */
        val pixelAspectRatio: Double? = null,
        /** Chapters the container declares, which MediaExtractor does not report. */
        val chapters: List<YChapter> = emptyList(),
    ) : YCore2ProbeResult

    data class Failure(
        val reason: YCore2ProbeFailure,
        val sourceFailure: com.yfuse.core2.api.YPlaybackException? = null,
    ) : YCore2ProbeResult
}

internal data class YCore2RouteDecision(
    val probe: YCore2ProbeResult.Success,
    val plan: YPlaybackPlan,
) {
    val nativeTunnelExecutable: Boolean
        get() =
            plan.route == YPlaybackRoute.NativeTunnel &&
                plan.demuxPath == YDemuxPath.Platform &&
                plan.renderPath == YRenderPath.Tunnel &&
                plan.nativeAudio &&
                !plan.usesHdrFallback

    val audioOnly: Boolean get() = probe.playbackRequest.audioOnly

    val nativeDirectExecutable: Boolean
        get() =
            plan.route == YPlaybackRoute.NativeDirect &&
                plan.demuxPath == YDemuxPath.Platform &&
                plan.renderPath == YRenderPath.SurfaceDirect &&
                plan.nativeAudio &&
                !plan.usesHdrFallback

    val nativeEnhancedExecutable: Boolean
        get() =
            !audioOnly &&
                plan.route == YPlaybackRoute.NativeEnhanced &&
                plan.demuxPath == YDemuxPath.Enhanced &&
                plan.renderPath == YRenderPath.SurfaceDirect &&
                plan.nativeAudio

    // Only NativeDirect executes audio-only media. The enhanced session is built around a video
    // track and a valid Surface, so routing an audio-only source there would fail at open time;
    // leaving it non-executable lets the router fall back instead.
    val ffmpegSoftwareExecutable: Boolean
        get() =
            !audioOnly &&
                plan.route == YPlaybackRoute.SoftwareFallback &&
                plan.demuxPath == YDemuxPath.Enhanced &&
                (
                    plan.decodePath == YDecodePath.Software &&
                        plan.renderPath == YRenderPath.Gpu &&
                        !probe.playbackRequest.video.secureDecodeRequired &&
                        (
                            probe.playbackRequest.video.hdrType == YHdrType.Sdr ||
                                plan.softwareVideoToneMap &&
                                plan.outputHdrType == YHdrType.Sdr &&
                                probe.playbackRequest.video.softwareToneMapWithinBounds()
                        ) &&
                        probe.playbackRequest.video.softwareDecodeWithinBounds() ||
                        plan.decodePath != YDecodePath.Software &&
                        plan.renderPath == YRenderPath.SurfaceDirect
                ) &&
                plan.nativeAudio
}

private fun YVideoRequirement.softwareDecodeWithinBounds(): Boolean =
    width in 1..SOFTWARE_VIDEO_MAX_WIDTH &&
        height in 1..SOFTWARE_VIDEO_MAX_HEIGHT &&
        width.toLong() * height.toLong() <= SOFTWARE_VIDEO_MAX_PIXELS &&
        (frameRate <= 0f || frameRate <= SOFTWARE_VIDEO_MAX_FRAME_RATE)

/**
 * HDR-to-SDR mapping is per-pixel work on top of software decode: about 25 ms per 1080p frame over
 * the conversion threads, and four times that at 4K. Past 1080p30 the route would drop most frames,
 * so such sources go to a route that maps on the GPU.
 */
private fun YVideoRequirement.softwareToneMapWithinBounds(): Boolean =
    width in 1..SOFTWARE_TONE_MAP_MAX_WIDTH &&
        height in 1..SOFTWARE_TONE_MAP_MAX_HEIGHT &&
        (frameRate <= 0f || frameRate <= SOFTWARE_TONE_MAP_MAX_FRAME_RATE)

private const val SOFTWARE_VIDEO_MAX_WIDTH = 4096
private const val SOFTWARE_VIDEO_MAX_HEIGHT = 4096
private const val SOFTWARE_VIDEO_MAX_PIXELS = 4096L * 2160L
private const val SOFTWARE_VIDEO_MAX_FRAME_RATE = 60f
private const val SOFTWARE_TONE_MAP_MAX_WIDTH = 1920
private const val SOFTWARE_TONE_MAP_MAX_HEIGHT = 1088
private const val SOFTWARE_TONE_MAP_MAX_FRAME_RATE = 30.5f

/**
 * Bounded metadata truth source for deciding whether one item may enter Core2.
 *
 * The probe returns only normalized capability facts. Source URIs and headers are intentionally
 * excluded from every result so diagnostics can never expose media tokens.
 */
internal class AndroidCore2MediaProbe(
    context: Context,
) {
    private val appContext = context.applicationContext
    private val probeCacheLock = Any()
    private val preparedExtractor = AndroidPreparedExtractorSlot()

    fun takePreparedExtractor(item: YMediaItem): YPlatformExtractorSource? = preparedExtractor.take(item)

    fun closePreparedExtractor() = preparedExtractor.close()

    fun returnPreparedExtractor(
        item: YMediaItem,
        source: YPlatformExtractorSource,
    ) = preparedExtractor.offer(item, source)

    /**
     * Successful probes for this evaluator's lifetime, newest last.
     *
     * A probe opens a MediaExtractor on the real source: for remote Matroska that is a TLS
     * handshake, the redirects behind the media URL, the container header, and a second range at
     * the file's tail for its Cues. One cold start ran that repeatedly - route evaluation, a
     * re-evaluation when the planned route was blocked, and again for every rebuild - and each
     * repeat re-read the same bytes to reach the same answer, in front of the first frame.
     *
     * Scope is deliberately one player session. The result describes the bytes at a source, so it
     * cannot go stale within a session, and nothing survives to poison the next one.
     */
    private val probeCache = LinkedHashMap<String, YCore2ProbeResult.Success>()

    fun adopt(
        item: YMediaItem,
        prepared: PreparedCurrentItem,
    ) {
        synchronized(probeCacheLock) {
            probeCache[item.probeCacheKey()] = prepared.probe
            while (probeCache.size > MAX_CACHED_PROBES) probeCache.remove(probeCache.keys.first())
        }
        preparedExtractor.offer(item, prepared.extractor)
    }

    fun probe(
        item: YMediaItem,
        budget: AndroidProbeBudget? = null,
    ): YCore2ProbeResult {
        budget?.ensureActive()
        val cacheKey = item.probeCacheKey()
        synchronized(probeCacheLock) { probeCache[cacheKey] }?.let { cached -> return cached }
        val result =
            yCoreStartupStage("platform_probe", item) {
                if (budget == null) {
                    probeUncached(item, null)
                } else {
                    runMetadataProbeStage(
                        parent = budget,
                        lane = AndroidMetadataProbeLane.platform,
                        limitMs = 8_000L,
                        stageName = "platform",
                        reserveMs = 2_000L,
                        unavailable = { YCore2ProbeResult.Failure(YCore2ProbeFailure.Deadline) },
                        busy = { YCore2ProbeResult.Failure(YCore2ProbeFailure.Busy) },
                    ) { stage -> probeUncached(item, stage) }
                }
            }
        budget?.ensureActive()
        // Only successes are retained. A failure here is usually an unreachable source, and
        // remembering that would keep a route unplayable for the rest of the session even once
        // the network recovers.
        if (result is YCore2ProbeResult.Success) {
            synchronized(probeCacheLock) {
                probeCache.remove(cacheKey)
                probeCache[cacheKey] = result
                while (probeCache.size > MAX_CACHED_PROBES) {
                    probeCache.remove(probeCache.keys.first())
                }
            }
        }
        return result
    }

    private fun probeUncached(
        item: YMediaItem,
        budget: AndroidProbeBudget?,
    ): YCore2ProbeResult {
        val demux = AndroidMediaExtractorDemuxNode(appContext, probeBudget = budget)
        var retained = false

        fun retain(result: YCore2ProbeResult): YCore2ProbeResult {
            if (result is YCore2ProbeResult.Success) {
                demux.resetAfterProbe()
                val transfer = {
                    preparedExtractor.exchange(item, demux).also { retained = true }
                }
                val previous = if (budget != null) budget.ifActive(transfer) else transfer()
                previous?.let { runCatching(it::release) }
            }
            return result
        }
        return try {
            demux.open(item.toProbeSource())
            val videoIndex =
                demux.findFirstTrack("video/")
                    ?: return retain(demux.probeAudioOnly(item))
            val videoFormat = demux.trackFormat(videoIndex)
            val videoMime =
                videoFormat.getString(MediaFormat.KEY_MIME)?.lowercase()
                    ?: return YCore2ProbeResult.Failure(YCore2ProbeFailure.UnknownVideoCodec)
            val container = item.containerHint()
            val dolbyVisionConfig =
                videoFormat.dolbyVisionConfigOrNull(videoMime)
                    ?: demux.matroskaDolbyVisionConfigOrNull(container, videoMime)
            val resolvedContainer =
                if (container == YContainer.Unknown && dolbyVisionConfig != null) {
                    YContainer.Matroska
                } else {
                    container
                }
            val dolbySampleProbeCount =
                dolbyVisionSampleProbeCount(
                    dolbyVisionConfig = dolbyVisionConfig,
                    videoMime = videoMime,
                    container = resolvedContainer,
                    sourceHintDolbyVision = item.sourceHints?.dolbyVision == true,
                )
            val observedDolbyVisionNals =
                if (dolbySampleProbeCount > 0) {
                    demux.probeDolbyVisionNals(videoIndex, videoFormat, dolbySampleProbeCount)
                } else {
                    EMPTY_DOLBY_NAL_EVIDENCE
                }
            val unconfiguredDolbyVisionSignal = observedDolbyVisionNals.rpuPresent
            if (unconfiguredDolbyVisionSignal) {
                AppLog.info(
                    category = "player.core2",
                    event = "dolby_rpu_identity_recovered",
                    message = "YCore confirmed Dolby Vision RPU NAL units through MediaExtractor",
                    attributes =
                        mapOf(
                            "rpuCount" to observedDolbyVisionNals.rpuCount.toString(),
                            "enhancementLayerCount" to
                                observedDolbyVisionNals.enhancementLayerCount.toString(),
                        ),
                )
            }
            val effectiveVideoMime =
                if (dolbyVisionConfig != null || unconfiguredDolbyVisionSignal) {
                    MIME_DOLBY_VISION
                } else {
                    videoMime
                }
            val videoCodec =
                effectiveVideoMime.toCore2VideoCodec(videoFormat, dolbyVisionConfig)
                    ?: return YCore2ProbeResult.Failure(YCore2ProbeFailure.UnknownVideoCodec)
            val audioIndex =
                platformAudioTracks(demux.trackCount, demux::trackFormat)
                    .initialAudioIndex(item.initialTrackSelection?.audio)
            val audioFormat = audioIndex?.let(demux::trackFormat)
            val audioMime = audioFormat?.getString(MediaFormat.KEY_MIME)?.lowercase()
            if (audioIndex == null && (item.sourceHints?.audioTrackCount ?: 0) > 0) {
                demux.reportHiddenPlatformAudio(item, resolvedContainer)
            }

            val video =
                YVideoRequirement(
                    codec = videoCodec,
                    width = videoFormat.intOrZero(MediaFormat.KEY_WIDTH),
                    height = videoFormat.intOrZero(MediaFormat.KEY_HEIGHT),
                    frameRate = videoFormat.frameRateOrZero(),
                    bitDepth = if (dolbyVisionConfig != null) 10 else videoFormat.bitDepth(videoMime),
                    hdrType = videoFormat.hdrType(effectiveVideoMime),
                    dolbyVisionProfile = dolbyVisionConfig?.profile,
                    secureDecodeRequired = item.drmConfiguration != null,
                )
            val audio =
                audioFormat?.let { format ->
                    YAudioRequirement(
                        // Unknown for DTS behind an AAC label too, which sends it to the FFmpeg truth probe.
                        codec = format.platformAudioCodec(),
                        channelCount = format.intOrZero(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1),
                        sampleRate = format.intOrZero(MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(1),
                    )
                }
            val durationUs =
                listOfNotNull(videoFormat, audioFormat)
                    .mapNotNull(MediaFormat::durationUsOrNullForProbe)
                    .maxOrNull()
                    ?: 0L
            YCore2ProbeResult
                .Success(
                    playbackRequest =
                        YPlaybackRequest(
                            container = resolvedContainer,
                            video = video,
                            audio = audio,
                            platformDemuxSupported = true,
                            platformAudioDemuxSupported = audioIndex != null,
                            enhancedDemuxSupported = true,
                            fallbackHdrType =
                                dolbyVisionConfig?.compatibleBaseHdr
                                    ?: YHdrType.Hdr10.takeIf { video.hdrType == YHdrType.Hdr10Plus },
                            preferTunnel = true,
                        ),
                    videoMime = effectiveVideoMime,
                    audioMime = audioMime,
                    durationMs = durationUs / 1_000L,
                    dolbyVisionConfig = dolbyVisionConfig,
                    dolbyVisionStreamEvidence =
                        dolbyVisionConfig?.let { config ->
                            YDolbyVisionStreamEvidence(config, observedDolbyVisionNals)
                        },
                    unconfiguredDolbyVisionSignal = unconfiguredDolbyVisionSignal,
                    pixelAspectRatio = videoFormat.statedPixelAspectRatio(),
                    chapters =
                        if (resolvedContainer == YContainer.Matroska || resolvedContainer == YContainer.WebM) {
                            demux.matroskaChapters()
                        } else {
                            emptyList()
                        },
                ).let(::retain)
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            budget?.ensureActive()
            probeThrowableFailure(error) { error.mediaSourceFailure() }
        } finally {
            if (!retained) demux.release()
        }
    }

    /**
     * Probe result for a source with no video track.
     *
     * [YPlaybackRequest.video] carries a neutral placeholder that the audio-only planner never
     * reads; it exists only so the request stays a single non-null shape for every caller.
     */
    private fun AndroidMediaExtractorDemuxNode.probeAudioOnly(item: YMediaItem): YCore2ProbeResult {
        val audioIndex =
            platformAudioTracks(trackCount, ::trackFormat).initialAudioIndex(item.initialTrackSelection?.audio)
                ?: return YCore2ProbeResult.Failure(YCore2ProbeFailure.NoPlayableTrack)
        val audioFormat = trackFormat(audioIndex)
        val audioMime = audioFormat.getString(MediaFormat.KEY_MIME)?.lowercase()
        val durationUs = audioFormat.durationUsOrNullForProbe() ?: 0L
        return YCore2ProbeResult.Success(
            playbackRequest =
                YPlaybackRequest(
                    container = item.containerHint(),
                    video = AUDIO_ONLY_VIDEO_PLACEHOLDER,
                    audio =
                        YAudioRequirement(
                            codec = audioFormat.platformAudioCodec(),
                            channelCount =
                                audioFormat.intOrZero(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1),
                            sampleRate =
                                audioFormat.intOrZero(MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(1),
                        ),
                    audioOnly = true,
                    platformDemuxSupported = true,
                    enhancedDemuxSupported = true,
                    preferTunnel = false,
                ),
            videoMime = "",
            audioMime = audioMime,
            durationMs = durationUs / 1_000L,
        )
    }
}

private val AUDIO_ONLY_VIDEO_PLACEHOLDER =
    YVideoRequirement(
        codec = YVideoCodec.Unknown,
        width = 0,
        height = 0,
        frameRate = 0f,
        bitDepth = 8,
        hdrType = YHdrType.Sdr,
        surfaceOutputRequired = false,
    )

internal fun shouldProbeMatroskaDolbyVision(
    container: YContainer,
    videoMime: String,
): Boolean =
    (container == YContainer.Matroska || container == YContainer.Unknown) &&
        videoMime in MATROSKA_DOLBY_BASE_MIME_TYPES

internal fun dolbyVisionSampleProbeCount(
    dolbyVisionConfig: YDolbyVisionConfig?,
    videoMime: String,
    container: YContainer,
    sourceHintDolbyVision: Boolean,
): Int {
    if (dolbyVisionConfig != null || videoMime != MIME_HEVC) return 0
    if (sourceHintDolbyVision) return DOLBY_SAMPLE_PROBE_COUNT
    return if (container == YContainer.Unknown || container == YContainer.Matroska) {
        DOLBY_FALLBACK_SAMPLE_PROBE_COUNT
    } else {
        0
    }
}

private fun AndroidMediaExtractorDemuxNode.probeDolbyVisionNals(
    videoTrackIndex: Int,
    videoFormat: MediaFormat,
    sampleLimit: Int = DOLBY_SAMPLE_PROBE_COUNT,
): YDolbyVisionNalEvidence {
    selectTrack(videoTrackIndex)
    val buffer =
        ByteBuffer.allocateDirect(
            videoFormat
                .maxInputSizeOr(DOLBY_SAMPLE_PROBE_DEFAULT_BYTES)
                .coerceIn(DOLBY_SAMPLE_PROBE_MIN_BYTES, DOLBY_SAMPLE_PROBE_MAX_BYTES),
        )
    var rpuCount = 0
    var enhancementLayerCount = 0
    for (ignored in 0 until sampleLimit) {
        val sample = readSample(buffer) ?: break
        val bytes = ByteArray(sample.data.remaining())
        sample.data.duplicate().get(bytes)
        val evidence =
            DOLBY_SAMPLE_PACKINGS
                .mapNotNull { packing ->
                    runCatching { YBitstream.dolbyVisionEvidence(bytes, packing) }.getOrNull()
                }.maxByOrNull { it.rpuCount + it.enhancementLayerCount }
        rpuCount += evidence?.rpuCount ?: 0
        enhancementLayerCount += evidence?.enhancementLayerCount ?: 0
        if (rpuCount > 0) return YDolbyVisionNalEvidence(rpuCount, enhancementLayerCount)
        if (!advance()) break
    }
    return YDolbyVisionNalEvidence(rpuCount, enhancementLayerCount)
}

private fun AndroidMediaExtractorDemuxNode.matroskaDolbyVisionConfigOrNull(
    container: YContainer,
    videoMime: String,
): YDolbyVisionConfig? {
    if (!shouldProbeMatroskaDolbyVision(container, videoMime)) return null
    for (maximumBytes in MATROSKA_METADATA_PROBE_BYTES) {
        val bytes = readSourcePrefix(maximumBytes) ?: return null
        when (val result = YMatroskaDolbyVisionMetadataParser.parse(bytes)) {
            is YMatroskaDolbyVisionMetadataResult.Found -> {
                AppLog.info(
                    category = "player.core2",
                    event = "matroska_dolby_config_recovered",
                    message = "YCore recovered Dolby Vision configuration from Matroska metadata",
                    attributes =
                        mapOf(
                            "profile" to
                                result.metadata.config.profile
                                    .toString(),
                            "codec" to result.metadata.codecId,
                            "mappingType" to result.metadata.blockAddIdType.toString(16),
                        ),
                )
                return result.metadata.config
            }
            YMatroskaDolbyVisionMetadataResult.Absent,
            YMatroskaDolbyVisionMetadataResult.Invalid,
            -> return null
            YMatroskaDolbyVisionMetadataResult.Truncated -> Unit
        }
        if (bytes.size < maximumBytes) return null
    }
    return null
}

/**
 * The container's chapters, from the header MediaExtractor has just read, which the block cache
 * therefore already holds. Chapters the SeekHead places further into the file are not fetched:
 * that would put another remote read between the viewer and the first frame, for progress-bar
 * marks.
 */
private fun AndroidMediaExtractorDemuxNode.matroskaChapters(): List<YChapter> {
    for (maximumBytes in MATROSKA_CHAPTER_PROBE_BYTES) {
        val bytes = runCatching { readSourcePrefix(maximumBytes) }.getOrNull() ?: return emptyList()
        when (val result = YMatroskaChapterParser.parse(bytes)) {
            is YMatroskaChaptersResult.Found -> {
                AppLog.info(
                    category = "player.core2",
                    event = "matroska_chapters_read",
                    message = "YCore read the container's chapters",
                    attributes = mapOf("chapters" to result.chapters.size.toString()),
                )
                return result.chapters
            }
            YMatroskaChaptersResult.Truncated -> if (bytes.size < maximumBytes) return emptyList()
            YMatroskaChaptersResult.Absent,
            YMatroskaChaptersResult.Invalid,
            is YMatroskaChaptersResult.Elsewhere,
            -> return emptyList()
        }
    }
    return emptyList()
}

/**
 * Names the audio track MediaExtractor hid.
 *
 * The platform extractor drops any Matroska audio CodecID it does not map, silently. The server
 * knows what it declared and the container header knows what it carries; recording both is what
 * turns "did not expose a server-declared audio track" into an actionable codec name.
 */
private fun AndroidMediaExtractorDemuxNode.reportHiddenPlatformAudio(
    item: YMediaItem,
    container: YContainer,
) {
    val hints = item.sourceHints
    val matroskaCodecIds =
        if (container == YContainer.Matroska) matroskaTrackCodecIdsOrNull() else null
    AppLog.warning(
        category = "player.core2",
        event = "platform_audio_track_hidden",
        message = "MediaExtractor exposed no audio track for a source that declares one",
        attributes =
            mapOf(
                "container" to container.name,
                "serverAudioTracks" to (hints?.audioTrackCount ?: 0).toString(),
                "serverAudioCodecs" to hints?.audioCodecs.orEmpty().joinToString(","),
                "matroskaAudioCodecIds" to
                    matroskaCodecIds
                        ?.filter(YMatroskaTrackCodec::audio)
                        ?.joinToString(",", transform = YMatroskaTrackCodec::codecId)
                        .orEmpty(),
                "matroskaTrackCodecIds" to
                    matroskaCodecIds
                        ?.joinToString(",") { track -> "${track.trackType}:${track.codecId}" }
                        .orEmpty(),
            ),
    )
}

private fun AndroidMediaExtractorDemuxNode.matroskaTrackCodecIdsOrNull(): List<YMatroskaTrackCodec>? {
    for (maximumBytes in MATROSKA_METADATA_PROBE_BYTES) {
        val bytes = runCatching { readSourcePrefix(maximumBytes) }.getOrNull() ?: return null
        when (val result = YMatroskaTrackCodecParser.parse(bytes)) {
            is YMatroskaTrackCodecResult.Found -> return result.tracks
            YMatroskaTrackCodecResult.Invalid -> return null
            YMatroskaTrackCodecResult.Truncated -> Unit
        }
        if (bytes.size < maximumBytes) return null
    }
    return null
}

/** Evaluates the best current route against platform and bounded FFmpeg metadata truth. */
internal class AndroidCore2RouteEvaluator(
    context: Context,
    private val decoderPreference: YDecoderPreference = YDecoderPreference.Automatic,
    private val optimizationPreference: YOptimizationPreference = YOptimizationPreference.Balanced,
    private val capabilityProvider: YCapabilityProvider = AndroidYCapabilityProvider(context),
    private val strategy: YPlaybackStrategy = DefaultYPlaybackStrategy(),
    private val enhancedProbe: AndroidEnhancedMediaProbe =
        AndroidEnhancedMediaProbe(context = context.applicationContext),
    private val quirkDatabase: YDeviceQuirkDatabase = androidCore2QuirkDatabase(),
    private val deviceIdentity: YDeviceIdentity = androidDeviceIdentity(),
    private val codecConfigurationProbe: AndroidCodecConfigurationProbe = AndroidCodecConfigurationProbe(),
    private val codecSampleProbe: AndroidCodecSampleProbe = AndroidCodecSampleProbe(context),
    private val nativeGpuRuntimeProbe: YNativeGpuRuntimeProbe = AndroidYCoreGpuRuntime.probe(context),
) {
    private val appContext = context.applicationContext
    private val platformProbe = AndroidCore2MediaProbe(context)

    // One evaluation owns this evidence. A refreshed item/budget can probe again; the
    // inconclusive fallback for the same start must not pay a second platform open.
    private var lastPlatformAttempt: Triple<YMediaItem, AndroidProbeBudget?, YCore2ProbeResult>? = null
    val sourceFacts = kotlinx.coroutines.flow.MutableStateFlow<AndroidPlaybackProbeFacts?>(null)

    fun resetForRetry() {
        lastPlatformAttempt = null
        enhancedProbe.resetFailuresForRetry()
    }

    suspend fun adoptCurrentItem(
        item: YMediaItem,
        positionMs: Long,
        budget: AndroidProbeBudget,
    ): Boolean {
        val prepared = AndroidCurrentItemPreparation.claim(item, positionMs, budget) ?: return false
        platformProbe.adopt(item, prepared)
        return true
    }

    /** Separate resource ownership, identical decoder/optimization/quirk policy. */
    fun newPreparationEvaluator(): AndroidCore2RouteEvaluator =
        AndroidCore2RouteEvaluator(
            context = appContext,
            decoderPreference = decoderPreference,
            optimizationPreference = optimizationPreference,
            capabilityProvider = capabilityProvider,
            strategy = strategy,
            quirkDatabase = quirkDatabase,
            deviceIdentity = deviceIdentity,
            nativeGpuRuntimeProbe = nativeGpuRuntimeProbe,
        )

    fun takePreparedExtractor(item: YMediaItem): YPlatformExtractorSource? = platformProbe.takePreparedExtractor(item)

    fun closePreparedExtractor() = platformProbe.closePreparedExtractor()

    fun takePreparedEnhancedDemux(item: YMediaItem): AndroidPreparedEnhancedDemux? =
        enhancedProbe.takePreparedDemux(item)

    fun closePreparedEnhancedDemux() = enhancedProbe.closePreparedDemux()

    fun adoptPreparedSources(
        item: YMediaItem,
        prepared: AndroidNextItemSources,
    ): Boolean {
        var adopted = false
        prepared.extractor.take(item)?.let {
            platformProbe.returnPreparedExtractor(item, it)
            adopted = true
        }
        prepared.enhanced.take(item)?.let {
            enhancedProbe.returnPreparedDemux(item, it)
            adopted = true
        }
        prepared.close()
        return adopted
    }

    private val runtimeCapabilities = AndroidRuntimeCapabilityRegistry(context)

    /** Preserves exact platform/container evidence when capability routing cannot advertise a plan. */
    fun probePlatformForNativeAttempt(
        item: YMediaItem,
        budget: AndroidProbeBudget? = null,
    ): YCore2ProbeResult.Success? {
        budget?.ensureActive()
        val previous = lastPlatformAttempt?.takeIf { it.first == item && it.second === budget }
        return (previous?.third ?: platformProbe.probe(item, budget))
            .sourceSuccessOrThrow()
            ?.withConfirmedDolbyVisionSourceHint(item)
    }

    /**
     * [rememberedProbe] is a probe result this device has already proven on screen for exactly
     * this media (see [AndroidYCoreVerifiedRouteMemory]); with one supplied, the platform and
     * FFmpeg probes are skipped and the evaluation starts at planning. Every device-side gate
     * still runs: quirks, Dolby routing, the runtime decoder evidence and the failure memory.
     */
    fun evaluate(
        item: YMediaItem,
        preferTunnel: Boolean = true,
        allowAudioPassthrough: Boolean = true,
        rememberedProbe: YCore2ProbeResult.Success? = null,
        prepareSourceForPlayback: Boolean = true,
        budget: AndroidProbeBudget? = null,
    ): YCore2RouteDecision? {
        budget?.ensureActive()
        val resolved =
            try {
                rememberedProbe ?: resolveProbe(item, prepareSourceForPlayback, budget)
            } catch (failure: Throwable) {
                sourceFacts.value = null
                runCatching { closePreparedExtractor() }
                runCatching { closePreparedEnhancedDemux() }
                throw failure
            }
        budget?.ensureActive()
        if (resolved == null) {
            sourceFacts.value = null
            closePreparedExtractor()
            closePreparedEnhancedDemux()
            return null
        }
        sourceFacts.value = AndroidPlaybackProbeFacts(item, resolved)
        val decision =
            yCoreStartupStage("route_decision", item) {
                decide(item, resolved, preferTunnel, allowAudioPassthrough, budget)
            }
        budget?.ensureActive()
        // Other demuxers cannot adopt this extractor. Stop its speculative downloads immediately.
        if (decision?.nativeDirectExecutable != true) closePreparedExtractor()
        if (decision?.plan?.demuxPath != YDemuxPath.Enhanced) closePreparedEnhancedDemux()
        return decision
    }

    /** The platform probe, refined by the FFmpeg truth probe where the policy asks for it. */
    private fun resolveProbe(
        item: YMediaItem,
        prepareSourceForPlayback: Boolean,
        budget: AndroidProbeBudget?,
    ): YCore2ProbeResult.Success? {
        val platformResult = platformProbe.probe(item, budget)
        lastPlatformAttempt = Triple(item, budget, platformResult)
        val platform = platformResult.sourceSuccessOrThrow()?.withConfirmedDolbyVisionSourceHint(item)
        if (skipEnhancedProbeAfterDeadline(platformResult, item)) {
            // A deadline is not proof that the container needs FFmpeg, and a lane still busy
            // after playback's wait is no evidence at all. Let the normal native open attempt
            // read it, without first adding another 18-second probe.
            return null
        }
        val sourceClaimsDolbyVision = item.sourceHints?.dolbyVision == true
        val resolved =
            when {
                platform == null && item.drmConfiguration != null -> null
                platform == null ->
                    (
                        enhancedProbe
                            .probe(
                                item,
                                budget = budget,
                                retainForPlayback = prepareSourceForPlayback,
                            ).sourceSuccessOrThrow()
                    )?.takeUnless { it.unconfiguredDolbyVisionSignal }
                item.drmConfiguration != null ->
                    platform.takeUnless {
                        sourceClaimsDolbyVision && platform.dolbyVisionConfig == null
                    }
                platform.requiresEnhancedTruthProbe(item) -> {
                    val requiresDolbyProfileTruth =
                        sourceClaimsDolbyVision ||
                            platform.playbackRequest.video.hdrType == YHdrType.DolbyVision &&
                            platform.dolbyVisionConfig == null
                    val deep =
                        (
                            enhancedProbe
                                .probe(
                                    item,
                                    budget = budget,
                                    knownDolbyEvidence = platform.dolbyVisionStreamEvidence?.observedNals,
                                    retainForPlayback =
                                        prepareSourceForPlayback &&
                                            (
                                                platform.playbackRequest.audioOnly ||
                                                    !platform.playbackRequest.platformAudioDemuxSupported ||
                                                    platform.playbackRequest.audio == null
                                            ),
                                ).sourceSuccessOrThrow()
                        )?.preservingPlatformDemuxCapability(platform)
                    when {
                        deep?.dolbyVisionConfig != null -> deep
                        deep?.unconfiguredDolbyVisionSignal == true -> return null
                        // Server metadata is only a hint. When the bounded FFmpeg/NAL probe sees
                        // ordinary HEVC/HDR and no Dolby signal, trust the local bitstream truth
                        // instead of permanently blocking a mislabeled source.
                        requiresDolbyProfileTruth && deep != null -> deep
                        // The platform identified Dolby Vision but did not expose its configuration.
                        // Do not let a generic HEVC plan bypass the exact-profile Dolby router.
                        requiresDolbyProfileTruth ->
                            platform.takeIf { it.dolbyVisionConfig != null } ?: return null
                        deep != null &&
                            (
                                deep.materiallyOverrides(platform) ||
                                    deep.dolbyVisionStreamEvidence != null
                            ) -> deep
                        else -> platform
                    }
                }
                else -> platform
            }
        return resolved
    }

    private fun decide(
        item: YMediaItem,
        resolved: YCore2ProbeResult.Success,
        preferTunnel: Boolean,
        allowAudioPassthrough: Boolean,
        budget: AndroidProbeBudget?,
    ): YCore2RouteDecision? {
        val requested =
            resolved.playbackRequest.copy(
                enhancedDemuxSupported = resolved.playbackRequest.enhancedDemuxSupported,
                sourceDeclaresAudio = (item.sourceHints?.audioTrackCount ?: 0) > 0,
                preferTunnel = preferTunnel && !resolved.unconfiguredDolbyVisionSignal,
                allowAudioPassthrough = allowAudioPassthrough,
                decoderPreference = decoderPreference,
                optimizationPreference = optimizationPreference,
            )
        val adjustment = quirkDatabase.adjust(deviceIdentity, requested, capabilityProvider.current())
        val request = adjustment.request
        val normalizedProbe = resolved.copy(playbackRequest = request)
        var capabilities = adjustment.capabilities
        val dolbyDecision =
            resolved.dolbyVisionConfig?.let { config ->
                YDolbyVisionRouter.decide(
                    video = request.video,
                    evidence = resolved.dolbyVisionStreamEvidence ?: YDolbyVisionStreamEvidence(config),
                    capabilities = capabilities,
                    gpuProcessingSupported = nativeGpuRuntimeProbe.canAttemptNativeVulkan,
                )
            }
        // Dolby routing is authoritative, not a diagnostic decoration. A profile/display/decoder
        // mismatch or an unverified Profile 5 IPT-PQ-c2 GPU output must not fall through to the
        // BT.2020-only Vulkan/HEVC pipeline and produce a green/magenta picture.
        val unverifiedProfile5GpuOutput =
            dolbyDecision is YDolbyVisionRouteDecision.GpuDecoded &&
                dolbyDecision.requiresRuntimeColorVerification &&
                resolved.dolbyVisionConfig?.compatibleBaseHdr == null
        if (dolbyDecision is YDolbyVisionRouteDecision.Unsupported || unverifiedProfile5GpuOutput) {
            if (!request.enhancedDemuxSupported ||
                item.drmConfiguration != null ||
                request.video.secureDecodeRequired ||
                request.video.codec !in setOf(YVideoCodec.H265, YVideoCodec.Av1) ||
                request.video.hdrType != YHdrType.DolbyVision
            ) {
                return null
            }
            val basePlan = yCoreInternalSoftwareRecoveryPlan(YHdrType.DolbyVision, resolved.dolbyVisionConfig)
            return basePlan?.let { YCore2RouteDecision(normalizedProbe, it) }
        }
        var plan = strategy.plan(request, capabilities)
        val unseenRuntimeKey = runtimeVideoCapabilityKey(request, plan)
        if (
            unseenRuntimeKey != null &&
            plan.renderPath != YRenderPath.Tunnel &&
            runtimeCapabilities.evidence(unseenRuntimeKey) == null
        ) {
            val probeResult =
                if (item.drmConfiguration != null) {
                    YCodecConfigurationProbeResult.Inconclusive
                } else if (plan.demuxPath == YDemuxPath.Platform) {
                    codecSampleProbe.probe(
                        item,
                        unseenRuntimeKey.decoderName,
                        preparedExtractor = platformProbe.takePreparedExtractor(item),
                        returnPreparedExtractor = { platformProbe.returnPreparedExtractor(item, it) },
                        budget = budget,
                    )
                } else {
                    codecConfigurationProbe.probe(
                        decoderName = unseenRuntimeKey.decoderName,
                        mimeType = normalizedProbe.activeProbeMime(plan),
                        requirement = request.video.effectiveForProbe(plan),
                        item = item,
                        budget = budget,
                    )
                }
            when (probeResult) {
                YCodecConfigurationProbeResult.Rendered ->
                    runtimeCapabilities.recordRendered(unseenRuntimeKey)
                YCodecConfigurationProbeResult.Configured ->
                    runtimeCapabilities.recordConfigured(unseenRuntimeKey)
                YCodecConfigurationProbeResult.Rejected -> {
                    runtimeCapabilities.recordRejected(unseenRuntimeKey)
                    capabilities =
                        capabilities.copy(
                            videoDecoders =
                                capabilities.videoDecoders.filterNot {
                                    it.name == unseenRuntimeKey.decoderName
                                },
                        )
                    plan = strategy.plan(request, capabilities)
                }
                YCodecConfigurationProbeResult.Inconclusive -> Unit
            }
        }
        while (true) {
            val runtimeKey = runtimeVideoCapabilityKey(request, plan) ?: break
            if (!runtimeCapabilities.isRejected(runtimeKey)) break
            val remaining = capabilities.videoDecoders.filterNot { it.name == runtimeKey.decoderName }
            if (remaining.size == capabilities.videoDecoders.size) break
            capabilities = capabilities.copy(videoDecoders = remaining)
            plan = strategy.plan(request, capabilities)
        }
        if (adjustment.matchedRuleIds.isNotEmpty()) {
            plan =
                plan.copy(
                    reason =
                        "${plan.reason}; device rules=" +
                            adjustment.matchedRuleIds.sorted().joinToString(","),
                )
        }
        if (dolbyDecision != null) {
            val dolbyLabel =
                when {
                    plan.extractsDolbyBaseLayer && plan.softwareVideoToneMap -> "DV compatible base tone-mapped to SDR"
                    plan.extractsDolbyBaseLayer ->
                        "DV compatible-base=${plan.inputHdrType}, GPU=${plan.renderPath == YRenderPath.Gpu}"
                    plan.inputHdrType == YHdrType.DolbyVision && plan.softwareVideoToneMap ->
                        "DV RPU colour conversion to SDR"
                    else -> dolbyDecision.diagnosticLabel()
                }
            plan =
                plan.copy(
                    reason = "${plan.reason}; $dolbyLabel",
                )
        }
        return YCore2RouteDecision(normalizedProbe, plan)
    }
}

private fun YVideoRequirement.effectiveForProbe(plan: YPlaybackPlan): YVideoRequirement =
    when {
        plan.convertsDolbyProfile7To8 -> copy(hdrType = YHdrType.DolbyVision, dolbyVisionProfile = 8)
        plan.usesHdrFallback -> copy(hdrType = plan.inputHdrType, dolbyVisionProfile = null)
        else -> this
    }

private fun YCore2ProbeResult.Success.activeProbeMime(plan: YPlaybackPlan): String =
    if (plan.convertsDolbyProfile7To8) {
        MIME_DOLBY_VISION
    } else if (!plan.usesHdrFallback && playbackRequest.video.hdrType == YHdrType.DolbyVision) {
        videoMime
    } else {
        when (playbackRequest.video.codec) {
            YVideoCodec.H264 -> "video/avc"
            YVideoCodec.H265 -> "video/hevc"
            YVideoCodec.Av1 -> "video/av01"
            YVideoCodec.Vp9 -> "video/x-vnd.on2.vp9"
            YVideoCodec.Vc1 -> "video/wvc1"
            YVideoCodec.Mpeg2 -> "video/mpeg2"
            YVideoCodec.ProRes -> "video/prores"
            YVideoCodec.Unknown -> videoMime
        }
    }

private fun YDolbyVisionRouteDecision.diagnosticLabel(): String =
    when (this) {
        is YDolbyVisionRouteDecision.Native ->
            "DV P$profile native, enhancement=$enhancementLayerKind, FEL-claim=$canClaimFelComposition"
        is YDolbyVisionRouteDecision.ConvertedProfile81 ->
            "DV P7->P8.1 RPU conversion, sourceEnhancement=$sourceEnhancementLayerKind"
        is YDolbyVisionRouteDecision.GpuDecoded ->
            "DV P$profile MediaCodec decoded to Vulkan, enhancement=$enhancementLayerKind"
        is YDolbyVisionRouteDecision.CompatibleBase ->
            "DV compatible-base=$hdrType, GPU=$gpuProcessed"
        is YDolbyVisionRouteDecision.Unsupported -> "DV unsupported=$reason"
    }

private fun androidDeviceIdentity(): YDeviceIdentity =
    YDeviceIdentity(
        manufacturer = Build.MANUFACTURER.orEmpty(),
        model = Build.MODEL.orEmpty(),
        soc = if (Build.VERSION.SDK_INT >= 31) Build.SOC_MODEL.orEmpty() else Build.HARDWARE.orEmpty(),
        androidApi = Build.VERSION.SDK_INT,
    )

/** Conservative built-in rules. Product/device lab results can append versioned rules here. */
private fun androidCore2QuirkDatabase(): YDeviceQuirkDatabase =
    YDeviceQuirkDatabase(
        rules =
            listOf(
                YDeviceQuirkRule(
                    id = "platform-software-c2-no-tunnel-v1",
                    decoder = YTextMatch.Prefix("c2.android."),
                    actions = setOf(YDeviceQuirkAction.DisableTunnel),
                ),
                YDeviceQuirkRule(
                    id = "platform-software-omx-no-tunnel-v1",
                    decoder = YTextMatch.Prefix("OMX.google."),
                    actions = setOf(YDeviceQuirkAction.DisableTunnel),
                ),
            ),
    )

/** Do not retry a demuxer already proven to omit an expected audio stream. */
internal fun YCore2ProbeResult.Success.requiresEnhancedAudioDemux(sourceAudioTrackCount: Int): Boolean =
    (playbackRequest.audio != null || sourceAudioTrackCount > 0) &&
        (playbackRequest.audio == null || !playbackRequest.platformAudioDemuxSupported)

internal fun YCore2RouteDecision.runtimeCapabilityKey(): YRuntimeVideoCapabilityKey? =
    runtimeVideoCapabilityKey(probe.playbackRequest, plan)

internal fun YCore2ProbeResult.Success.materiallyOverrides(platform: YCore2ProbeResult.Success): Boolean =
    playbackRequest.audioOnly != platform.playbackRequest.audioOnly ||
        dolbyVisionConfig != null &&
        platform.dolbyVisionConfig == null ||
        playbackRequest.video.hdrType != platform.playbackRequest.video.hdrType ||
        playbackRequest.video.codec != platform.playbackRequest.video.codec ||
        playbackRequest.video.bitDepth > platform.playbackRequest.video.bitDepth ||
        playbackRequest.audio.hasReliableCodecWhen(platform.playbackRequest.audio)

/**
 * Enriches a successful platform probe with FFmpeg metadata without erasing an already proven
 * platform demux path.
 *
 * The enhanced probe describes the capabilities of the probe that produced its metadata, so its
 * request correctly has [YPlaybackRequest.platformDemuxSupported] set to false. When that result is
 * used to refine a separate successful MediaExtractor probe (for example, to identify AC-3 that an
 * OEM extractor exposed as `audio/unknown`), the combined source supports both demuxers. Treating
 * the deep-probe flag as source truth unnecessarily routed otherwise playable MKV files back through
 * FFmpeg and made a metadata improvement change the actual playback transport.
 */
internal fun YCore2ProbeResult.Success.preservingPlatformDemuxCapability(
    platform: YCore2ProbeResult.Success,
): YCore2ProbeResult.Success =
    copy(
        playbackRequest =
            playbackRequest.copy(
                platformDemuxSupported =
                    playbackRequest.platformDemuxSupported ||
                        platform.playbackRequest.platformDemuxSupported &&
                        (!platform.playbackRequest.audioOnly || playbackRequest.audioOnly),
                platformAudioDemuxSupported =
                    platform.playbackRequest.audio != null &&
                        platform.playbackRequest.platformAudioDemuxSupported,
                enhancedDemuxSupported =
                    playbackRequest.enhancedDemuxSupported ||
                        platform.playbackRequest.enhancedDemuxSupported,
            ),
        // FFmpeg's probe reports neither; the tunnel route sizes the picture by the ratio.
        pixelAspectRatio = pixelAspectRatio ?: platform.pixelAspectRatio,
        chapters = chapters.ifEmpty { platform.chapters },
    )

private fun YAudioRequirement?.hasReliableCodecWhen(platform: YAudioRequirement?): Boolean =
    enhancedAudioCodecIsMoreReliable(
        platformCodec = platform?.codec,
        enhancedCodec = this?.codec,
    )

/**
 * Everything a probe result depends on besides the bytes it reads.
 *
 * [com.yfuse.core2.network.YCacheIdentity] is the credential-free content identity and is
 * preferred, because a playback URI carries a rotating play-session id that would defeat the
 * cache within a single launch. The remaining fields are the item facts the probe branches on.
 */
private fun YMediaItem.probeCacheKey(): String =
    listOf(
        cacheIdentity?.let { identity -> "id:${identity.scope}/${identity.mediaId}/${identity.version}" }
            ?: "uri:$uri",
        mimeType.orEmpty(),
        (drmConfiguration != null).toString(),
        (sourceHints?.dolbyVision == true).toString(),
        (sourceHints?.audioTrackCount ?: 0).toString(),
        initialTrackSelection?.orNull().toString(),
        (disc != null).toString(),
    ).joinToString("\u0000")

private const val MAX_CACHED_PROBES = 4

private fun YMediaItem.toProbeSource(): YAndroidMediaSource =
    YAndroidMediaSource(
        uri = uri,
        headers = headers,
        originBoundHeaderNames = originBoundHeaderNames,
        credentials = transportCredentials,
        bitrateBitsPerSecond = sourceHints?.bitrateBitsPerSecond ?: 0L,
        cacheIdentity = cacheIdentity,
        cacheMaximumBytes = cacheMaximumBytes,
    )

/**
 * A server-confirmed P5 tag is sufficient to prevent the platform extractor from silently
 * downgrading the track to generic HEVC. Other profiles still require full local container truth
 * because their enhancement/base-layer shape cannot be inferred from a profile number alone.
 */
internal fun YCore2ProbeResult.Success.withConfirmedDolbyVisionSourceHint(
    item: YMediaItem,
): YCore2ProbeResult.Success {
    val hints = item.sourceHints ?: return this
    if (!hints.dolbyVision || hints.dolbyVisionProfile != 5 || dolbyVisionConfig != null) return this
    val config =
        YDolbyVisionConfig(
            versionMajor = 1,
            versionMinor = 0,
            profile = 5,
            level = 0,
            rpuPresent = hints.dolbyRpuPresent != false,
            enhancementLayerPresent = false,
            baseLayerPresent = hints.dolbyBaseLayerPresent != false,
            baseLayerCompatibilityId = 0,
            metadataCompression = 0,
        )
    return copy(
        playbackRequest =
            playbackRequest.copy(
                video =
                    playbackRequest.video.copy(
                        codec = YVideoCodec.H265,
                        bitDepth = maxOf(playbackRequest.video.bitDepth, 10),
                        hdrType = YHdrType.DolbyVision,
                        dolbyVisionProfile = 5,
                    ),
                fallbackHdrType = null,
            ),
        videoMime = MIME_DOLBY_VISION,
        dolbyVisionConfig = config,
        dolbyVisionStreamEvidence = YDolbyVisionStreamEvidence(config),
    )
}

private fun String.toCore2VideoCodec(
    format: MediaFormat,
    dolbyVisionConfig: YDolbyVisionConfig?,
): YVideoCodec? =
    when (lowercase()) {
        "video/avc" -> YVideoCodec.H264
        "video/hevc" -> YVideoCodec.H265
        "video/av01" -> YVideoCodec.Av1
        "video/x-vnd.on2.vp9" -> YVideoCodec.Vp9
        "video/wvc1", "video/vc1", "video/x-ms-wmv" -> YVideoCodec.Vc1
        "video/mpeg2" -> YVideoCodec.Mpeg2
        "video/dolby-vision" ->
            when (dolbyVisionConfig?.codecFamily) {
                YDolbyVisionCodecFamily.Hevc -> YVideoCodec.H265
                YDolbyVisionCodecFamily.Avc -> YVideoCodec.H264
                YDolbyVisionCodecFamily.Av1 -> YVideoCodec.Av1
                YDolbyVisionCodecFamily.Unknown, null -> format.dolbyVisionCodecFromPlatformProfile()
            }
        else -> null
    }

private fun MediaFormat.dolbyVisionCodecFromPlatformProfile(): YVideoCodec {
    val platformProfile = intOrZero(MediaFormat.KEY_PROFILE)
    return when (platformProfile) {
        MediaCodecInfo.CodecProfileLevel.DolbyVisionProfileDvav110 -> YVideoCodec.Av1
        MediaCodecInfo.CodecProfileLevel.DolbyVisionProfileDvavSe -> YVideoCodec.H264
        else -> YVideoCodec.H265
    }
}

/** AOSP MP4 extraction exposes dvcC/dvvC/dvwC as the opaque `csd-2` MediaFormat buffer. */
private fun MediaFormat.dolbyVisionConfigOrNull(mime: String): YDolbyVisionConfig? {
    if (mime != MIME_DOLBY_VISION) return null
    if (containsKey(CSD_2)) {
        val parsed =
            runCatching {
                val source = checkNotNull(getByteBuffer(CSD_2)).duplicate()
                val bytes = ByteArray(source.remaining())
                source.get(bytes)
                YDolbyVisionConfig.parse(bytes)
            }.getOrNull()
        if (parsed != null) return parsed
    }
    // Matroska extractors on several Android builds expose the semantic profile in KEY_PROFILE
    // but omit dvcC/dvvC. P5 is single-layer and has no compatible ordinary-HEVC fallback, so its
    // minimal configuration can be reconstructed without inventing EL/FEL facts.
    val profile = intOrZero(MediaFormat.KEY_PROFILE).toSemanticDolbyVisionProfile()
    if (profile != 5) return null
    return YDolbyVisionConfig(
        versionMajor = 1,
        versionMinor = 0,
        profile = profile,
        level = 0,
        rpuPresent = true,
        enhancementLayerPresent = false,
        baseLayerPresent = true,
        baseLayerCompatibilityId = 0,
        metadataCompression = 0,
    )
}

private fun MediaFormat.intOrZero(key: String): Int =
    if (containsKey(key)) {
        runCatching { getInteger(key) }
            .getOrDefault(0)
    } else {
        0
    }

private fun MediaFormat.frameRateOrZero(): Float {
    if (!containsKey(MediaFormat.KEY_FRAME_RATE)) return 0f
    return runCatching { getFloat(MediaFormat.KEY_FRAME_RATE) }
        .recoverCatching { getInteger(MediaFormat.KEY_FRAME_RATE).toFloat() }
        .getOrDefault(0f)
}

private fun MediaFormat.durationUsOrNullForProbe(): Long? =
    if (containsKey(MediaFormat.KEY_DURATION)) runCatching { getLong(MediaFormat.KEY_DURATION) }.getOrNull() else null

private fun MediaFormat.hdrType(mime: String): YHdrType {
    if (mime == "video/dolby-vision") return YHdrType.DolbyVision
    val transfer = intOrZero(MediaFormat.KEY_COLOR_TRANSFER)
    return when (transfer) {
        COLOR_TRANSFER_ST2084 ->
            if (containsKey(MediaFormat.KEY_HDR10_PLUS_INFO)) YHdrType.Hdr10Plus else YHdrType.Hdr10
        COLOR_TRANSFER_HLG -> YHdrType.Hlg
        else -> YHdrType.Sdr
    }
}

private fun MediaFormat.bitDepth(mime: String): Int {
    if (mime == "video/dolby-vision") return 10
    val profile = intOrZero(MediaFormat.KEY_PROFILE)
    return when (mime) {
        "video/hevc" ->
            if (
                profile == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10 ||
                profile == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10 ||
                profile == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10Plus
            ) {
                10
            } else {
                8
            }
        "video/av01" ->
            if (
                profile == MediaCodecInfo.CodecProfileLevel.AV1ProfileMain10 ||
                profile == MediaCodecInfo.CodecProfileLevel.AV1ProfileMain10HDR10 ||
                profile == MediaCodecInfo.CodecProfileLevel.AV1ProfileMain10HDR10Plus
            ) {
                10
            } else {
                8
            }
        "video/x-vnd.on2.vp9" ->
            if (
                profile == MediaCodecInfo.CodecProfileLevel.VP9Profile2 ||
                profile == MediaCodecInfo.CodecProfileLevel.VP9Profile3 ||
                profile == MediaCodecInfo.CodecProfileLevel.VP9Profile2HDR ||
                profile == MediaCodecInfo.CodecProfileLevel.VP9Profile3HDR ||
                profile == MediaCodecInfo.CodecProfileLevel.VP9Profile2HDR10Plus ||
                profile == MediaCodecInfo.CodecProfileLevel.VP9Profile3HDR10Plus
            ) {
                10
            } else {
                8
            }
        "video/avc" ->
            if (profile == MediaCodecInfo.CodecProfileLevel.AVCProfileHigh10) 10 else 8
        else -> 8
    }
}

internal fun YMediaItem.containerHint(): YContainer {
    val sourceContainer = sourceHints?.container?.lowercase().orEmpty()
    if ("matroska" in sourceContainer || sourceContainer == "mkv") return YContainer.Matroska
    if ("webm" in sourceContainer) return YContainer.WebM
    if ("mpegts" in sourceContainer || "mpeg-ts" in sourceContainer) return YContainer.MpegTs
    if ("mp4" in sourceContainer) return YContainer.Mp4

    val mime = mimeType?.lowercase().orEmpty()
    if ("matroska" in mime) return YContainer.Matroska
    if ("webm" in mime) return YContainer.WebM
    if ("quicktime" in mime) return YContainer.Mov
    if ("mp2t" in mime || "mpegts" in mime) return YContainer.MpegTs
    if ("mp4" in mime) return YContainer.Mp4

    val path = uri.substringBefore('?').substringBefore('#').lowercase()
    return when {
        path.endsWith(".mpd") -> YContainer.Mp4
        path.endsWith(".m3u8") -> YContainer.MpegTs
        path.endsWith(".mkv") -> YContainer.Matroska
        path.endsWith(".webm") -> YContainer.WebM
        path.endsWith(".mov") -> YContainer.Mov
        path.endsWith(".m2ts") || path.endsWith(".mts") -> YContainer.M2ts
        path.endsWith(".ts") -> YContainer.MpegTs
        path.endsWith(".iso") -> YContainer.Iso
        path.endsWith(".mp4") || path.endsWith(".m4v") -> YContainer.Mp4
        else -> YContainer.Unknown
    }
}

internal fun MediaFormat.applyDolbyVisionConfiguration(config: YDolbyVisionConfig): MediaFormat =
    apply {
        setString(MediaFormat.KEY_MIME, MIME_DOLBY_VISION)
        config.profile.toAndroidDolbyVisionProfile()?.let { setInteger(MediaFormat.KEY_PROFILE, it) }
        if (!containsKey(CSD_2)) {
            setByteBuffer(CSD_2, ByteBuffer.wrap(config.toConfigurationBytes()))
        }
    }

private const val MIME_DOLBY_VISION = "video/dolby-vision"
private const val MIME_HEVC = "video/hevc"
private const val CSD_2 = "csd-2"
private const val COLOR_TRANSFER_ST2084 = 6
private const val COLOR_TRANSFER_HLG = 7
private val MATROSKA_DOLBY_BASE_MIME_TYPES =
    setOf("video/hevc", "video/avc", "video/av01", MIME_DOLBY_VISION)
private val MATROSKA_METADATA_PROBE_BYTES = intArrayOf(512 * 1024, 4 * 1024 * 1024)

/** Within the first block the cache fetched for MediaExtractor's own header read. */
private val MATROSKA_CHAPTER_PROBE_BYTES = intArrayOf(256 * 1024, 1024 * 1024)
private const val DOLBY_SAMPLE_PROBE_COUNT = 24
private const val DOLBY_FALLBACK_SAMPLE_PROBE_COUNT = 4
private const val DOLBY_SAMPLE_PROBE_MIN_BYTES = 256 * 1024
private const val DOLBY_SAMPLE_PROBE_DEFAULT_BYTES = 2 * 1024 * 1024
private const val DOLBY_SAMPLE_PROBE_MAX_BYTES = 32 * 1024 * 1024
private val DOLBY_SAMPLE_PACKINGS =
    listOf(
        YSamplePacking.AnnexB,
        YSamplePacking.LengthPrefixed(4),
        YSamplePacking.LengthPrefixed(2),
        YSamplePacking.LengthPrefixed(1),
    )
private val EMPTY_DOLBY_NAL_EVIDENCE = YDolbyVisionNalEvidence(0, 0)
