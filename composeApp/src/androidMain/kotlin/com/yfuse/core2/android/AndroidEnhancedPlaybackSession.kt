package com.yfuse.core2.android

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Build
import android.os.SystemClock
import android.view.Surface
import android.view.WindowManager
import com.yfuse.core.logging.AppLog
import com.yfuse.core2.api.YAudioEffect
import com.yfuse.core2.api.YDolbyAtmosOutputMode
import com.yfuse.core2.api.YDualDolbyEvidenceState
import com.yfuse.core2.api.YInitialTrackSelection
import com.yfuse.core2.api.YMediaSourceHints
import com.yfuse.core2.api.YOutputEvidenceResetReason
import com.yfuse.core2.api.YPlaybackException
import com.yfuse.core2.api.YPlaybackFailureCategory
import com.yfuse.core2.api.YPlaybackFailureStage
import com.yfuse.core2.api.YPlaybackRoute
import com.yfuse.core2.api.yPlaybackStage
import com.yfuse.core2.bitstream.YBitstream
import com.yfuse.core2.bitstream.YParameterSets
import com.yfuse.core2.bitstream.YSamplePacking
import com.yfuse.core2.capability.YAudioOutputPath
import com.yfuse.core2.capability.YAudioRequirement
import com.yfuse.core2.capability.YDeviceCapabilities
import com.yfuse.core2.capability.YHdrType
import com.yfuse.core2.capability.YVideoCodec
import com.yfuse.core2.demux.YAudioTrackFormat
import com.yfuse.core2.demux.YCompressedSample
import com.yfuse.core2.demux.YDemuxOpenResult
import com.yfuse.core2.demux.YDemuxSource
import com.yfuse.core2.demux.YDemuxTrack
import com.yfuse.core2.demux.YDemuxTrackType
import com.yfuse.core2.demux.YDemuxer
import com.yfuse.core2.demux.YSampleFlag
import com.yfuse.core2.demux.YTrackId
import com.yfuse.core2.demux.YVideoTrackFormat
import com.yfuse.core2.dolby.FailClosedYDolbyVisionFelEvidenceProvider
import com.yfuse.core2.dolby.YDolbyVisionConfig
import com.yfuse.core2.dolby.YDolbyVisionFelCompositionRequest
import com.yfuse.core2.dolby.YDolbyVisionFelEvidenceProvider
import com.yfuse.core2.dolby.verifyDolbyVisionFelComposition
import com.yfuse.core2.network.YBufferConditions
import com.yfuse.core2.network.YBufferController
import com.yfuse.core2.network.YPlaybackBufferGate
import com.yfuse.core2.recovery.passthroughRestorable
import com.yfuse.core2.recovery.requiresPcmAudioPath
import com.yfuse.core2.render.YFrameRateSwitchMode
import com.yfuse.core2.render.YRenderedFrameRateSampler
import com.yfuse.core2.render.YScalingFilter
import com.yfuse.core2.render.gpuColorPipelineConfig
import com.yfuse.core2.render.videoFrameRateHint
import com.yfuse.core2.strategy.YDecodePath
import com.yfuse.core2.strategy.YPlaybackPlan
import com.yfuse.core2.strategy.YRenderPath
import com.yfuse.core2.subtitle.YSubtitleCueBuffer
import com.yfuse.core2.subtitle.YSubtitleDecodeResult
import com.yfuse.core2.sync.YAvSync
import com.yfuse.core2.sync.YClockSnapshot
import com.yfuse.core2.sync.YMediaClock
import kotlinx.coroutines.CancellationException

private data class PreparedVideoAccessUnit(
    val data: ByteArray,
    val hdr10PlusPayload: ByteArray?,
)

/**
 * Single-owner media worker for the Core2 NativeEnhanced graph.
 *
 * This class intentionally contains no Compose/UI code. The demuxer yields compressed samples;
 * hardware and platform-software codecs go through MediaCodec, while the terminal compatibility
 * route decodes through the optional FFmpeg extension and presents bounded RGBA/PCM frames. All
 * methods must be called serially from one playback worker.
 */
internal class AndroidEnhancedPlaybackSession(
    context: Context,
    @Volatile private var demuxer: YDemuxer = AndroidFfmpegDemuxer(),
    private val videoDecoder: AndroidMediaCodecVideoNode = AndroidMediaCodecVideoNode(),
    private val audioDecoder: AndroidMediaCodecAudioNode = AndroidMediaCodecAudioNode(),
    private val audioRenderer: AndroidAudioTrackRenderNode = AndroidAudioTrackRenderNode(context),
    private val encodedAudioRenderer: AndroidEncodedAudioTrackRenderNode = AndroidEncodedAudioTrackRenderNode(),
    private val runtimeCapabilities: AndroidRuntimeCapabilityRegistry? = null,
    private val felEvidenceProvider: YDolbyVisionFelEvidenceProvider =
        FailClosedYDolbyVisionFelEvidenceProvider,
    frameRateSwitchMode: YFrameRateSwitchMode = YFrameRateSwitchMode.SeamlessOnly,
    private val preferredRemoteBufferTargetUs: Long? = null,
) {
    private val anime4KContext = context.applicationContext
    private var demuxReadAhead = AndroidDemuxReadAheadNode(demuxer)
    private val wallClock = YMediaClock()
    private val frameRateManager = AndroidFrameRateManager(context, frameRateSwitchMode)
    private val capabilityProvider = AndroidYCapabilityProvider(context)
    private val gpuEvidenceStore = AndroidYCoreGpuEvidenceStore(context)
    private val displayPeakNits = context.yCoreDisplayPeakNits()

    private var plan: YPlaybackPlan? = null
    val activePlaybackPlan: YPlaybackPlan? get() = plan
    private var sourceRemote = false
    private var openResult: YDemuxOpenResult? = null
    private var sourceVideoTrack: YDemuxTrack? = null
    private var effectiveVideoTrack: YVideoTrackFormat? = null
    private var audioTrack: YDemuxTrack? = null
    private var subtitleTrack: YDemuxTrack? = null
    private val subtitleCues = YSubtitleCueBuffer()
    private var surfaceSubtitles: SurfaceSubtitleCheckpoint? = null
    private var secondarySubtitleTrack: YDemuxTrack? = null
    private val secondarySubtitleCues = YSubtitleCueBuffer()
    private var audioOutputPath = YAudioOutputPath.None
    private var surface: Surface? = null
    private val inputQueue = AndroidDemuxInputQueue()
    private val videoAccessUnits = AndroidAccessUnitCache<YCompressedSample, PreparedVideoAccessUnit>()
    private var pendingVideoOutput: YCodecOutputResult.Buffer? = null
    private val pendingAudioOutput =
        AndroidPendingAudioOutput<YAudioCodecOutputResult.Buffer>(audioDecoder::releaseOutput)
    private var pendingEncodedAudioData: java.nio.ByteBuffer? = null
    private var pendingSoftwareVideoOutput: YSoftwareVideoDecodeResult.Frame? = null
    private var pendingSoftwareAudioOutput: YSoftwareAudioDecodeResult.Frame? = null
    private var pendingSoftwareAudioPrepared = false
    private var softwareAudioDrainStartedNs = 0L
    private val softwarePcmOutput = SoftwarePcmOutput(Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
    private var softwareDecoder: AndroidFfmpegSoftwareDecoderNode? = null
    private val softwareVideoRenderer = AndroidSoftwareVideoRenderNode()
    private var gpuVideoOutput: AndroidVulkanVideoOutput? = null
    private var softwareVideoActive = false
    private var softwareAudioActive = false
    private var playing = false
    private var outputActive = false
    private var prepared = false
    private var audioRendererConfigured = false
    private val audioStartupWatchdog = AudioDecoderStartupWatchdog()
    private val rejectedPassthroughTracks = mutableSetOf<YTrackId>()
    private var isolateVideoTimestamps = true
    private var inputEnded = false
    private var deferredSourceFailure: Throwable? = null
    private var videoInputEnded = false
    private var audioInputEnded = false
    private var videoOutputEnded = false
    private var audioOutputEnded = false
    private var softwareVideoDecodeEnded = false
    private var softwareRenderedFrameCountSeen = 0

    @Volatile
    private var firstVideoFrameRendered = false
    private val videoOutputEpoch = AndroidVideoOutputEpoch()
    private val renderedFrameRateSampler = YRenderedFrameRateSampler()
    private val pausedPreview = AndroidPausedVideoPreview()
    private val videoEosGate = AndroidVideoEosGate()
    private val surfaceCompletion = AndroidSurfacePlaybackCompletion()
    private var seekPrerollVideoOutput: YCodecOutputResult.Buffer? = null
    private var emptyTailSeekRetries = 0
    private var droppedFrames = 0
    private var audioFallbackCount = 0
    private var observedAudioRoutingGeneration = 0L
    private var runtimeRenderRecorded = false
    private var gpuEvidenceRecorded = false
    private var runtimeCapabilityKey: YRuntimeVideoCapabilityKey? = null

    /** A keyframe's in-band parameter sets, when the container record carried none; every configure uses them. */
    private var videoInBandParameterSets: YParameterSets? = null

    /** The record carried no parameter sets and no keyframe has supplied them yet. */
    private var videoParameterSetsPending = false
    private var p7RpuQueued = false
    private var p7EnhancementLayerQueued = false
    private var dualDolbyEvidence = YDualDolbyEvidenceState()

    @Volatile
    private var lastAvSyncOffsetUs: Long? = null

    private var seekVideoTargetUs = 0L
    private var seekAudioTargetUs = 0L
    private var lastQueuedUs = 0L
    private var lastVideoUs = 0L
    private var maxInputAheadUs = DEFAULT_INPUT_AHEAD_US
    private var bufferPlan = YBufferController.plan(YBufferConditions(remote = false))
    private var bufferGate = YPlaybackBufferGate(remote = false, resumePlaybackUs = 0L)
    private var lastBufferReplanNs = 0L
    private var diagnosticItem: com.yfuse.core2.api.YMediaItem? = null
    private var diagnosticSequence = 0L
    private var lastBufferDiagnosticNs = 0L
    private var lastDiagnosticOutputAllowed: Boolean? = null
    private var lastGatePositionUs = 0L
    private val bufferWaitMonitor = AndroidBufferWaitMonitor()

    @Volatile
    private var speed = 1f
    private var audioDelayMs = 0L

    val previewPending: Boolean get() = pausedPreview.active

    fun setAudioDelayMs(value: Long) {
        audioDelayMs = value
        audioRenderer.setAudioDelayMs(value)
        if (value != 0L && isAudioPassthrough()) {
            switchPassthroughToPcm(currentPositionUs(), countFailure = false)
        } else {
            restorePassthroughIfAvailable()
        }
    }

    private var audioEffect = YAudioEffect.Off

    /** Effects process PCM, so a bitstreamed track decodes while one is on; kept across opens. */
    fun setAudioEffect(value: YAudioEffect) {
        audioEffect = value
        audioRenderer.setAudioEffect(value)
        if (value != YAudioEffect.Off && isAudioPassthrough()) {
            switchPassthroughToPcm(currentPositionUs(), countFailure = false)
        } else {
            restorePassthroughIfAvailable()
        }
    }

    fun open(
        source: YDemuxSource,
        plan: YPlaybackPlan,
        surface: Surface,
        startPositionUs: Long = 0L,
        runtimeCapabilityKey: YRuntimeVideoCapabilityKey? = null,
        requireDolbyVisionIdentity: Boolean = false,
        expectedAudio: Boolean = false,
        sourceHints: YMediaSourceHints? = null,
        allowAudioPassthrough: Boolean = true,
        preparedDemux: AndroidPreparedEnhancedDemux? = null,
        probeBudget: AndroidProbeBudget? = null,
        initialTrackSelection: YInitialTrackSelection? = null,
        diagnosticItem: com.yfuse.core2.api.YMediaItem? = null,
        resolveSoftwareRecoveryFromDemux: Boolean = false,
        sourceFailure: (() -> YPlaybackException?)? = null,
    ): YDemuxOpenResult {
        val savedSubtitles = resetForOpen(diagnosticItem)
        val adoptedOpen =
            if (preparedDemux != null) {
                demuxReadAhead.release()
                demuxer = preparedDemux.demuxer
                demuxReadAhead = AndroidDemuxReadAheadNode(demuxer)
                // Establish ownership before validating the (revocable) Surface so failure cleanup
                // also closes a transferred native context when output disappears during handoff.
                demuxReadAhead.adoptOpen(preparedDemux.openResult)
            } else {
                null
            }
        (demuxer as? AndroidFfmpegDemuxer)?.sourceFailure = sourceFailure
        AppLog.info(
            "player.core2",
            "enhanced_source_adoption",
            "Enhanced source ownership resolved",
            attributes =
                mapOf(
                    "playbackTrace" to
                        com.yfuse.core.logging
                            .playbackDiagnosticTrace(diagnosticItem?.playbackSessionId),
                    "preparedDemuxReused" to (adoptedOpen != null).toString(),
                    "sourceTrace" to
                        com.yfuse.core.logging
                            .playbackDiagnosticTrace(diagnosticItem?.uri),
                ),
        )
        dualDolbyEvidence = dualDolbyEvidence.invalidate(YOutputEvidenceResetReason.SourceChanged)
        this.runtimeCapabilityKey = runtimeCapabilityKey
        require(
            plan.route in
                setOf(
                    YPlaybackRoute.NativeEnhanced,
                    YPlaybackRoute.GpuEnhanced,
                    YPlaybackRoute.SoftwareFallback,
                ),
        ) {
            "Enhanced session requires an enhanced route"
        }
        require(plan.renderPath in setOf(YRenderPath.SurfaceDirect, YRenderPath.Gpu)) {
            "Enhanced session render path is unsupported"
        }
        require(surface.isValid) { "Enhanced session requires a valid Surface" }

        // The loopback demux URL is HTTP for local documents as well. Buffer and
        // failure policies follow the original media, not the transport adapter.
        val remote = source.usesRemoteBuffering(diagnosticItem)
        val result =
            yPlaybackStage(
                category = if (remote) YPlaybackFailureCategory.Network else YPlaybackFailureCategory.Container,
                stage = YPlaybackFailureStage.SourceOpen,
                safeDetail = "Enhanced source open",
            ) {
                yCoreStartupStage("enhanced_source_open", diagnosticItem) {
                    adoptedOpen ?: openWithStartupAnalysis(source, probeBudget)
                }
            }
        savedSubtitles?.let { demuxReadAhead.restoreSurfaceText(it, diagnosticItem, result.tracks) }
        val videoTrack =
            result.tracks.firstOrNull { it.type == YDemuxTrackType.Video && it.video != null }
                ?: throw YPlaybackException(
                    category = YPlaybackFailureCategory.Container,
                    stage = YPlaybackFailureStage.Demux,
                    safeDetail = "Enhanced demux contains no video track",
                )
        val resolvedPlan =
            if (resolveSoftwareRecoveryFromDemux) {
                softwareRecoveryPlanFromDemux(
                    requireNotNull(videoTrack.video),
                    diagnosticItem?.drmConfiguration != null,
                )
            } else {
                plan
            }
        val capabilities = capabilityProvider.current()
        val softwareAudioAvailable = (demuxer as? AndroidFfmpegDemuxer)?.softwareDecodeAvailable == true
        val audioSelection =
            selectEnhancedAudioTrack(
                tracks = result.tracks,
                capabilities =
                    if (allowAudioPassthrough) {
                        capabilities
                    } else {
                        capabilities.copy(
                            audioPassthrough = emptySet(),
                        )
                    },
                plan = resolvedPlan,
                softwareDecodeAvailable = softwareAudioAvailable,
                preference = initialTrackSelection?.audio,
            )
        val audioTrack = audioSelection?.track
        val initialSubtitleTrack = initialSubtitleTrack(result.tracks, initialTrackSelection)
        if (expectedAudio && result.tracks.none { it.type == YDemuxTrackType.Audio && it.audio != null }) {
            throw YPlaybackException(
                category = YPlaybackFailureCategory.Container,
                stage = YPlaybackFailureStage.Demux,
                safeDetail = hiddenServerAudioTrackDetail(ENHANCED_HIDDEN_AUDIO_DETAIL, sourceHints),
            )
        }
        if (
            result.tracks.any { it.type == YDemuxTrackType.Audio && it.audio != null } &&
            audioTrack == null
        ) {
            throw YPlaybackException(
                category = YPlaybackFailureCategory.Decoder,
                stage = YPlaybackFailureStage.AudioDecoderConfigure,
                safeDetail = "Enhanced route has no playable audio decoder",
            )
        }
        val initialAudioOutputPath =
            if (
                (audioDelayMs != 0L || audioEffect != YAudioEffect.Off) &&
                audioSelection?.outputPath == YAudioOutputPath.Passthrough
            ) {
                YAudioOutputPath.DecodePcm
            } else {
                audioSelection?.outputPath ?: YAudioOutputPath.None
            }
        audioSelection?.let { selection ->
            AppLog.info(
                category = "player.core2",
                event = "enhanced_audio_route_resolved",
                message = "YCore resolved audio from the opened demux tracks",
                attributes =
                    mapOf(
                        "codec" to requireNotNull(selection.track.audio).codec.name,
                        "plannedAudioPath" to resolvedPlan.audioPath.name,
                        "plannedSoftwareAudio" to resolvedPlan.softwareAudioDecode.toString(),
                        "selectedAudioPath" to selection.outputPath.name,
                        "selectedSoftwareAudio" to selection.preferSoftware.toString(),
                        "softwareAudioAvailable" to softwareAudioAvailable.toString(),
                        "videoDecodePath" to resolvedPlan.decodePath.name,
                        "inputHdr" to resolvedPlan.inputHdrType.name,
                    ),
            )
        }
        val sourceVideo = requireNotNull(videoTrack.video)
        validateEnhancedDolbyVisionIdentity(
            required = requireDolbyVisionIdentity,
            config = sourceVideo.dolbyVisionConfig,
        )
        // A pure check of the track against the plan: reopening the same route repeats its verdict.
        val effectiveVideo =
            yVideoFormatStage("Enhanced video format validation") {
                effectiveVideoTrack(sourceVideo, resolvedPlan)
            }
        softwareVideoActive = resolvedPlan.decodePath == YDecodePath.Software
        softwareAudioActive = audioSelection?.preferSoftware == true
        val softwareNode =
            if (softwareVideoActive || softwareAudioActive) {
                val ffmpegDemuxer =
                    demuxer as? AndroidFfmpegDemuxer
                        ?: error("FFmpeg software decode requires the native FFmpeg demuxer")
                AndroidFfmpegSoftwareDecoderNode(ffmpegDemuxer).also {
                    check(it.available) { "YCore FFmpeg software decoder extension is unavailable" }
                    softwareDecoder = it
                }
            } else {
                null
            }

        val initialTrackIds =
            buildSet {
                add(videoTrack.id)
                audioTrack?.let { add(it.id) }
                initialSubtitleTrack?.let { add(it.id) }
            }
        var initialTracksSelected = false
        var videoDecoderConfigureFailure: Throwable? = null
        try {
            if (softwareVideoActive) {
                yPlaybackStage(
                    category = YPlaybackFailureCategory.Decoder,
                    stage = YPlaybackFailureStage.VideoDecoderConfigure,
                    safeDetail = "FFmpeg software video decoder configure",
                ) {
                    requireNotNull(softwareNode).configureVideo(
                        trackId = videoTrack.id,
                        toneMapHdrToSdr = resolvedPlan.softwareVideoToneMap,
                        requireProfile5Mapping = resolvedPlan.inputHdrType == YHdrType.DolbyVision,
                    )
                    softwareVideoRenderer.geometry = effectiveVideo.geometry
                    softwareVideoRenderer.attach(surface)
                }
            } else {
                // The format is checked before any output or decoder exists: a codec configuration
                // record our parser rejects is the container's deterministic failure, never the
                // decoder's, and it is reported as such instead of as a decoder configure failure.
                val parameterSetsMissing =
                    yVideoFormatStage(ENHANCED_VIDEO_FORMAT_DETAIL) { videoParameterSetsMissing(effectiveVideo) }
                val keyframeParameterSets =
                    if (parameterSetsMissing) {
                        // A record without parameter sets leaves them to the keyframes. Starting the
                        // tracks first lets the decoder be configured from the first one's in-band sets.
                        selectInitialTracks(initialTrackIds)
                        initialTracksSelected = true
                        firstVideoSampleParameterSets(videoTrack.id, sourceVideo, initialTrackIds, remote)
                    } else {
                        null
                    }
                videoInBandParameterSets = keyframeParameterSets
                videoParameterSetsPending = parameterSetsMissing && keyframeParameterSets == null
                val videoFormat =
                    yVideoFormatStage(ENHANCED_VIDEO_FORMAT_DETAIL) {
                        AndroidMediaFormatFactory.video(
                            effectiveVideo,
                            keyframeParameterSets,
                            displayRotation = resolvedPlan.route != YPlaybackRoute.GpuEnhanced,
                        )
                    }
                val decoderSurface =
                    if (resolvedPlan.route == YPlaybackRoute.GpuEnhanced) {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                            val sourcePeakNits =
                                effectiveVideo.hdrStaticMetadata?.let { metadata ->
                                    maxOf(metadata.maxContentLightLevel, metadata.maxDisplayLuminance)
                                        .takeIf { it > 0 }
                                        ?.toFloat()
                                }
                            AndroidVulkanVideoOutput(
                                width = effectiveVideo.width,
                                height = effectiveVideo.height,
                                target = surface,
                                colorConfig =
                                    gpuColorPipelineConfig(
                                        sourceHdrType = effectiveVideo.hdrType,
                                        outputHdrType = resolvedPlan.outputHdrType,
                                        bitDepth = effectiveVideo.bitDepth,
                                        staticPeakNits = sourcePeakNits,
                                        displayPeakNits = displayPeakNits,
                                        scalingFilter = YScalingFilter.Lanczos,
                                        sourceRange = effectiveVideo.colorRange,
                                        sourceMatrix = effectiveVideo.colorMatrix,
                                        sourcePrimaries = effectiveVideo.colorPrimaries,
                                        chromaLocation = effectiveVideo.chromaLocation,
                                        geometry = effectiveVideo.geometry,
                                        hdrStaticMetadata = effectiveVideo.hdrStaticMetadata,
                                    ),
                            ).also {
                                // Owned before the readiness check: the output already runs a frame
                                // thread and an ImageReader, and the catch below closes it on this
                                // or any later open failure instead of leaving it to the next open.
                                gpuVideoOutput = it
                                check(it.isReady) { "Vulkan swapchain/ImageReader output is unavailable" }
                            }.decoderSurface
                        } else {
                            error("GpuEnhanced requires Android 9 HardwareBuffer")
                        }
                    } else {
                        surface
                    }
                yPlaybackStage(
                    category = YPlaybackFailureCategory.Decoder,
                    stage = YPlaybackFailureStage.VideoDecoderConfigure,
                    safeDetail = "Enhanced video decoder configure",
                ) {
                    try {
                        videoDecoder.configure(
                            videoFormat,
                            decoderSurface,
                            resolvedPlan.decoderName,
                            isolateFrameTimestamps =
                                isolateVideoTimestamps && resolvedPlan.renderPath == YRenderPath.SurfaceDirect,
                            anime4KContext =
                                anime4KContext.takeIf {
                                    resolvedPlan.renderPath == YRenderPath.SurfaceDirect &&
                                        effectiveVideo.hdrType == com.yfuse.core2.capability.YHdrType.Sdr
                                },
                        )
                    } catch (failure: Throwable) {
                        videoDecoderConfigureFailure = failure
                        throw failure
                    }
                }
                runtimeCapabilityKey?.let { runtimeCapabilities?.recordConfigured(it) }
                if (resolvedPlan.route != YPlaybackRoute.GpuEnhanced) attachVideoRenderEvidence()
            }
            frameRateManager.attach(surface, videoFrameRateHint(effectiveVideo.frameRate))
            audioTrack?.audio?.let { format ->
                when (initialAudioOutputPath) {
                    YAudioOutputPath.DecodePcm ->
                        yPlaybackStage(
                            category = YPlaybackFailureCategory.Decoder,
                            stage = YPlaybackFailureStage.AudioDecoderConfigure,
                            safeDetail = "Enhanced audio decoder configure",
                        ) {
                            softwareAudioActive = configurePcmDecoder(audioTrack, softwareAudioActive)
                        }
                    YAudioOutputPath.Passthrough -> {
                        try {
                            yPlaybackStage(
                                category = YPlaybackFailureCategory.AudioSink,
                                stage = YPlaybackFailureStage.AudioRenderer,
                                safeDetail = "Enhanced encoded audio configure",
                            ) {
                                encodedAudioRenderer.configure(
                                    format,
                                    exactDolbyAtmosTransport =
                                        capabilityProvider
                                            .current()
                                            .hasExactDolbyAtmosPassthrough(format.codec),
                                )
                            }
                        } catch (failure: Exception) {
                            logPassthroughFallback("open_configure", format, failure)
                            rejectedPassthroughTracks += audioTrack.id
                            audioFallbackCount++
                            audioOutputPath = YAudioOutputPath.DecodePcm
                            softwareAudioActive =
                                yPlaybackStage(
                                    category = YPlaybackFailureCategory.Decoder,
                                    stage = YPlaybackFailureStage.AudioDecoderConfigure,
                                    safeDetail = "Enhanced PCM fallback decoder configure",
                                ) {
                                    configurePcmDecoder(audioTrack, preferSoftware = false)
                                }
                        }
                    }
                    YAudioOutputPath.None -> error("Enhanced route selected an audio track without an output path")
                }
            }
            if (!initialTracksSelected) selectInitialTracks(initialTrackIds)
        } catch (throwable: Throwable) {
            // Only MediaCodec's own refusal to configure is evidence against the planned decoder.
            // 1.0.83 also counted the GPU output, the format builder and our hvcC parser here.
            if (throwable !is CancellationException) {
                videoDecoderConfigureFailure?.let { failure ->
                    runtimeCapabilityKey?.let { key -> runtimeCapabilities?.recordConfigureFailure(key, failure) }
                }
            }
            inputQueue.clear()
            videoInBandParameterSets = null
            videoParameterSetsPending = false
            frameRateManager.clear()
            runCatching(videoDecoder::release)
            runCatching(audioDecoder::release)
            runCatching(encodedAudioRenderer::release)
            runCatching(softwareVideoRenderer::release)
            // After the decoder that feeds it, in the same order as close().
            runCatching { gpuVideoOutput?.close() }
            gpuVideoOutput = null
            releaseSoftwareDecoder()
            softwareDecoder = null
            runCatching(demuxReadAhead::close)
            throw throwable
        }

        this.plan = resolvedPlan
        sourceRemote = remote
        this.openResult = result
        this.sourceVideoTrack = videoTrack
        this.effectiveVideoTrack = effectiveVideo
        this.audioTrack = audioTrack
        this.subtitleTrack = initialSubtitleTrack
        if (audioTrack == null) {
            audioOutputPath = YAudioOutputPath.None
        } else if (audioOutputPath == YAudioOutputPath.None) {
            audioOutputPath = initialAudioOutputPath
        }
        this.surface = surface
        bufferPlan =
            YBufferController
                .plan(
                    YBufferConditions(
                        remote = remote,
                        mediaBitRateBitsPerSecond = result.bitRateBitsPerSecond,
                        preferredTargetAheadUs = preferredRemoteBufferTargetUs,
                        speed = speed,
                        memoryBudgetBytes = playbackDemuxMemoryBudgetBytes(demuxReadAhead.snapshot().memoryBudgetBytes),
                    ),
                )
        lastBufferReplanNs = 0L
        maxInputAheadUs = bufferPlan.targetAheadUs
        bufferGate =
            YPlaybackBufferGate(
                remote = remote,
                resumePlaybackUs = bufferPlan.resumePlaybackUs,
                startupPlaybackUs = bufferPlan.startupPlaybackUs,
            ).also { it.updateThresholds(bufferPlan) }
        demuxReadAhead.configure(
            targetAheadUs = maxInputAheadUs,
            mediaBitRateBitsPerSecond = result.bitRateBitsPerSecond,
            memoryBudgetBytes = bufferPlan.maximumBytes,
        )
        audioRendererConfigured = audioTrack != null && audioOutputPath == YAudioOutputPath.Passthrough
        captureAudioRoutingGeneration()
        prepared = true
        resetEndState()
        if (startPositionUs > 0L) {
            yCoreStartupStage("enhanced_initial_seek", diagnosticItem) { seekTo(startPositionUs) }
        } else {
            wallClock.seek(0L, System.nanoTime())
        }
        return result
    }

    private fun resetForOpen(item: com.yfuse.core2.api.YMediaItem?): SurfaceSubtitleCheckpoint? {
        val savedSubtitles = surfaceSubtitles
        surfaceSubtitles = null
        close()
        diagnosticItem = item
        diagnosticSequence = 0L
        lastBufferDiagnosticNs = 0L
        lastDiagnosticOutputAllowed = null
        bufferWaitMonitor.reset()
        return savedSubtitles
    }

    private fun initialSubtitleTrack(
        tracks: List<YDemuxTrack>,
        selection: YInitialTrackSelection?,
    ): YDemuxTrack? {
        if (selection?.subtitlesDisabled == true) return null
        return tracks.preferredSubtitleTrack(selection?.subtitle)?.takeIf {
            it.subtitle?.format?.let { format ->
                format.textOverlaySupported || demuxReadAhead.supportsSubtitleFormat(format)
            } == true
        }
    }

    private fun openWithStartupAnalysis(
        source: YDemuxSource,
        probeBudget: AndroidProbeBudget?,
    ): YDemuxOpenResult {
        val startupItem = diagnosticItem?.takeIf { it.allowsShortDemuxAnalysis() }
        val openingSource = source.copy(startupAnalysis = startupItem != null)
        val opened = demuxReadAhead.open(openingSource, probeBudget)
        if (startupItem == null || opened.hasRequiredStartupTracks(startupItem)) return opened
        probeBudget?.ensureActive()
        AppLog.info(
            "player.core2",
            "demux_analysis_expanded",
            "Incomplete startup tracks require full analysis",
        )
        return demuxReadAhead.open(source.copy(startupAnalysis = false), probeBudget)
    }

    private fun selectInitialTracks(trackIds: Set<YTrackId>) {
        yCoreStartupStage("enhanced_select_tracks_first_packet", diagnosticItem) {
            demuxReadAhead.selectTracks(trackIds)
        }
    }

    /**
     * The in-band parameter sets of the first video sample, for a container record that carried none.
     *
     * FFmpeg has normally read that packet already while analysing the stream, so this seldom waits.
     * On a slow or stalled source it gives up after [FIRST_VIDEO_SAMPLE_WAIT_NS] and the decoder
     * starts csd-less and reads the sets in-band, as before. The sample stays pending, so the pump
     * still queues it first.
     */
    private fun firstVideoSampleParameterSets(
        videoTrackId: YTrackId,
        source: YVideoTrackFormat,
        selectedTrackIds: Set<YTrackId>,
        remote: Boolean,
    ): YParameterSets? =
        yCoreStartupStage("enhanced_first_keyframe_parameter_sets", diagnosticItem) {
            val otherTracks = selectedTrackIds - videoTrackId
            val deadlineNs = System.nanoTime() + FIRST_VIDEO_SAMPLE_WAIT_NS
            var parameterSets: YParameterSets? = null
            while (true) {
                when (val next = demuxReadAhead.pollSample(otherTracks)) {
                    is YQueuedDemuxResult.Sample -> {
                        inputQueue.retain(next)
                        parameterSets = inBandParameterSets(next.value.data, source)
                        break
                    }
                    is YQueuedDemuxResult.Failed ->
                        yPlaybackStage(
                            category =
                                if (remote) YPlaybackFailureCategory.Network else YPlaybackFailureCategory.Container,
                            stage = YPlaybackFailureStage.Demux,
                            safeDetail = "Enhanced first video sample read",
                        ) {
                            throw next.cause
                        }
                    YQueuedDemuxResult.EndOfInput -> break
                    YQueuedDemuxResult.Empty -> {
                        if (System.nanoTime() >= deadlineNs) break
                        Thread.sleep(FIRST_VIDEO_SAMPLE_POLL_MS)
                    }
                }
            }
            parameterSets
        }

    /**
     * Keeps the first queued keyframe's parameter sets when none were known at configure time, so a
     * decoder rebuilt later (an empty tail seek, the timestamp-identity fallback) is configured with
     * them as well. Only that keyframe is scanned.
     */
    private fun rememberInBandParameterSets(sample: YCompressedSample) {
        if (!videoParameterSetsPending || YSampleFlag.Sync !in sample.flags) return
        videoParameterSetsPending = false
        val source = sourceVideoTrack?.video ?: return
        videoInBandParameterSets = inBandParameterSets(sample.data, source)
    }

    fun selectedAudioTrackId(): YTrackId? = audioTrack?.id

    fun selectedSubtitleTrackId(): YTrackId? = subtitleTrack?.id

    fun play() {
        check(prepared) { "Enhanced session is not prepared" }
        val previewResumeUs = pausedPreview.takeResumePosition()
        playing = true
        if (previewResumeUs != null) {
            seekTo(previewResumeUs)
        } else if (ended()) {
            seekTo(0L)
        }
        refreshOutputGate()
    }

    fun pause() {
        if (!prepared) return
        renderedFrameRateSampler.reset()
        val position = currentPositionUs()
        playing = false
        audioStartupWatchdog.pause()
        bufferWaitMonitor.reset()
        lastGatePositionUs = position
        outputActive = false
        pauseAudio()
        wallClock.pause(position, System.nanoTime())
    }

    fun setSpeed(value: Float) {
        require(value.isFinite() && value > 0f) { "Playback speed must be finite and positive" }
        val position = currentPositionUs()
        speed = value
        refreshAdaptiveBufferPlan(demuxReadAhead.snapshot(), force = true)
        wallClock.setSpeed(value, position, System.nanoTime())
        videoDecoder.setPlaybackSpeed(value)
        if (isAudioPassthrough() && requiresPcmAudioPath(false, false, value)) {
            switchPassthroughToPcm(position, countFailure = false)
            return
        }
        if (audioRendererConfigured && !isAudioPassthrough()) audioRenderer.setSpeed(value)
        restorePassthroughIfAvailable()
    }

    /** Gives passthrough back once speed is 1.0 and the delay 0 again; see [passthroughRestorable]. */
    private fun restorePassthroughIfAvailable() {
        val track = audioTrack ?: return
        val format = track.audio ?: return
        if (!prepared) return
        val capabilities = capabilityProvider.current()
        val devicePath =
            capabilities.audioOutputPath(
                YAudioRequirement(
                    codec = format.codec,
                    channelCount = format.channelCount,
                    sampleRate = format.sampleRate,
                ),
            )
        val restorable =
            passthroughRestorable(
                currentPath = audioOutputPath,
                devicePath = devicePath,
                protectedContent = false,
                passthroughRejected = track.id in rejectedPassthroughTracks,
                speed = speed,
                audioDelayMs = audioDelayMs,
                audioEffectActive = audioEffect != YAudioEffect.Off,
            )
        // Re-selecting the same track re-plans its path, and restores the PCM one if the sink fails.
        if (restorable) selectAudioTrack(track.id, capabilities)
    }

    fun setOutputSurface(next: Surface) {
        require(next.isValid) { "Output Surface is invalid" }
        check(prepared) { "Enhanced session is not prepared" }
        renderedFrameRateSampler.reset()
        dualDolbyEvidence = dualDolbyEvidence.invalidate(YOutputEvidenceResetReason.SurfaceChanged)
        videoOutputEpoch.reset()
        yPlaybackStage(
            category = YPlaybackFailureCategory.Renderer,
            stage = YPlaybackFailureStage.VideoRenderer,
            safeDetail = "Enhanced Surface rebind",
        ) {
            // A frame proven on the previous Surface cannot prove output on its replacement.
            firstVideoFrameRendered = false
            runtimeRenderRecorded = false
            gpuEvidenceRecorded = false
            p7RpuQueued = false
            p7EnhancementLayerQueued = false
            if (softwareVideoActive) {
                softwareVideoRenderer.attach(next)
                softwareRenderedFrameCountSeen = 0
            } else if (gpuVideoOutput != null) {
                check(requireNotNull(gpuVideoOutput).setTargetSurface(next)) {
                    "Vulkan output Surface recreation failed"
                }
            } else {
                videoDecoder.setOutputSurface(next)
            }
        }
        frameRateManager.reattach(next)
        surface = next
        if (!softwareVideoActive && gpuVideoOutput == null) attachVideoRenderEvidence()
    }

    fun selectAudioTrack(
        trackId: YTrackId,
        capabilities: YDeviceCapabilities,
    ): Boolean {
        val previous = audioTrack?.id ?: return false
        val positionUs = currentPositionUs()
        return playbackTrackSwitch(
            change = { applyAudioTrack(trackId, capabilities, positionUs, false) },
            restore = { applyAudioTrack(previous, capabilities, positionUs, true) },
            rejected = { error ->
                AppLog.warning(
                    category = "player.core2",
                    event = "audio_track_switch_rejected",
                    message = "Restored previous Enhanced audio track",
                    throwable = error,
                )
            },
        )
    }

    private fun applyAudioTrack(
        trackId: YTrackId,
        capabilities: YDeviceCapabilities,
        positionUs: Long,
        restoring: Boolean,
    ) {
        check(prepared) { "Enhanced session is not prepared" }
        val nextTrack =
            requireNotNull(openResult)
                .tracks
                .firstOrNull { it.id == trackId && it.type == YDemuxTrackType.Audio && it.audio != null }
                ?: error("Selected audio track is unavailable")
        val format = requireNotNull(nextTrack.audio)
        val devicePath =
            capabilities.audioOutputPath(
                YAudioRequirement(
                    codec = format.codec,
                    channelCount = format.channelCount,
                    sampleRate = format.sampleRate,
                ),
            )
        val passthroughRejected = trackId in rejectedPassthroughTracks
        var nextPath =
            if (
                devicePath == YAudioOutputPath.Passthrough &&
                (
                    audioDelayMs != 0L ||
                        audioEffect != YAudioEffect.Off ||
                        requiresPcmAudioPath(false, passthroughRejected, speed)
                )
            ) {
                YAudioOutputPath.DecodePcm
            } else {
                devicePath
            }
        var nextUsesSoftware = devicePath == YAudioOutputPath.None
        if (nextUsesSoftware) nextPath = YAudioOutputPath.DecodePcm
        require(nextPath != YAudioOutputPath.None) { "Selected audio track has no device output path" }
        if (
            !restoring &&
            audioTrack?.id == trackId &&
            audioOutputPath == nextPath &&
            softwareAudioActive == nextUsesSoftware
        ) {
            return
        }

        dualDolbyEvidence = dualDolbyEvidence.invalidate(YOutputEvidenceResetReason.AudioTrackChanged)

        pauseAudio()
        demuxReadAhead.pauseReadAhead()
        releasePendingAudioOutput()
        pendingEncodedAudioData = null
        pendingSoftwareAudioOutput = null
        runCatching(audioRenderer::release)
        runCatching(encodedAudioRenderer::release)
        runCatching(audioDecoder::release)
        audioRendererConfigured = false
        when (nextPath) {
            YAudioOutputPath.DecodePcm ->
                yPlaybackStage(
                    category = YPlaybackFailureCategory.Decoder,
                    stage = YPlaybackFailureStage.AudioDecoderConfigure,
                    safeDetail = "Enhanced audio track switch decoder configure",
                ) {
                    nextUsesSoftware = configurePcmDecoder(nextTrack, nextUsesSoftware)
                }
            YAudioOutputPath.Passthrough -> {
                try {
                    yPlaybackStage(
                        category = YPlaybackFailureCategory.AudioSink,
                        stage = YPlaybackFailureStage.AudioRenderer,
                        safeDetail = "Enhanced audio track switch sink configure",
                    ) {
                        encodedAudioRenderer.configure(
                            format,
                            exactDolbyAtmosTransport = capabilities.hasExactDolbyAtmosPassthrough(format.codec),
                        )
                    }
                    audioRendererConfigured = true
                } catch (failure: Exception) {
                    logPassthroughFallback("track_switch_configure", format, failure)
                    rejectedPassthroughTracks += trackId
                    audioFallbackCount++
                    nextPath = YAudioOutputPath.DecodePcm
                    nextUsesSoftware =
                        yPlaybackStage(
                            category = YPlaybackFailureCategory.Decoder,
                            stage = YPlaybackFailureStage.AudioDecoderConfigure,
                            safeDetail = "Enhanced switched-track PCM fallback configure",
                        ) {
                            configurePcmDecoder(nextTrack, preferSoftware = false)
                        }
                }
            }
            YAudioOutputPath.None -> error("Selected audio track has no output path")
        }
        audioTrack = nextTrack
        audioOutputPath = nextPath
        softwareAudioActive = nextUsesSoftware
        captureAudioRoutingGeneration()
        seekToInternal(positionUs, tailRetry = false, resetVideoDecoder = false, selectedTracks = selectedTrackIds())
        if (playing) refreshOutputGate()
    }

    fun selectSubtitleTrack(
        trackId: YTrackId?,
        secondary: Boolean = false,
    ) {
        check(prepared) { "Enhanced session is not prepared" }
        val position = currentPositionUs()
        val nextTrack =
            trackId?.let { selectedId ->
                requireNotNull(openResult)
                    .tracks
                    .firstOrNull {
                        it.id == selectedId &&
                            it.type == YDemuxTrackType.Subtitle &&
                            it.subtitle?.format?.let { format ->
                                format.textOverlaySupported ||
                                    demuxReadAhead.supportsSubtitleFormat(format)
                            } == true
                    } ?: error("Selected subtitle track is unavailable for the Core2 text overlay")
            }
        val previousTrack = if (secondary) secondarySubtitleTrack else subtitleTrack
        if (previousTrack?.id == nextTrack?.id) return
        if (secondary) {
            if (nextTrack != null && nextTrack.id == subtitleTrack?.id) return
            secondarySubtitleTrack = nextTrack
            secondarySubtitleCues.clear()
        } else {
            subtitleTrack = nextTrack
            subtitleCues.clear()
            if (nextTrack != null && nextTrack.id == secondarySubtitleTrack?.id) {
                secondarySubtitleTrack = null
                secondarySubtitleCues.clear()
            }
        }
        inputQueue.clear()
        videoAccessUnits.clear()
        if (nextTrack != null || previousTrack != null) {
            seekToInternal(
                position,
                tailRetry = false,
                resetVideoDecoder = false,
                selectedTracks = selectedTrackIds(),
                // A remote packet read can outlive the normal control deadline. Keep the
                // subtitle switch on the demux owner instead of failing an otherwise playable video.
                trackSelectionTimeoutMs = SUBTITLE_TRACK_SELECTION_TIMEOUT_MS.takeIf { sourceRemote },
            )
        }
    }

    fun seekTo(positionUs: Long) {
        seekToInternal(
            positionUs = positionUs,
            tailRetry = false,
            resetVideoDecoder = false,
            allowQueuedSeek = true,
        )
    }

    private fun seekToInternal(
        positionUs: Long,
        tailRetry: Boolean,
        resetVideoDecoder: Boolean,
        selectedTracks: Set<YTrackId>? = null,
        trackSelectionTimeoutMs: Long? = null,
        allowQueuedSeek: Boolean = false,
    ) {
        check(prepared) { "Enhanced session is not prepared" }
        renderedFrameRateSampler.reset()
        dualDolbyEvidence = dualDolbyEvidence.invalidate(YOutputEvidenceResetReason.Seek)
        val target = positionUs.coerceAtLeast(0L)
        videoOutputEpoch.reset()
        if (playing) pausedPreview.clear() else pausedPreview.begin(target)
        var retained = false
        if (!tailRetry) emptyTailSeekRetries = 0
        yPlaybackStage(
            category = sourceFailureCategory(),
            stage = YPlaybackFailureStage.Seek,
            safeDetail = "Enhanced source seek",
        ) {
            // Ordinary remote seeks, including a recovery's initial seek, wait on the same busy
            // owner as a subtitle switch; the short local deadline failed them on a slow link.
            val controlTimeoutMs = trackSelectionTimeoutMs ?: REMOTE_SEEK_CONTROL_TIMEOUT_MS.takeIf { sourceRemote }
            try {
                if (selectedTracks == null) {
                    retained =
                        allowQueuedSeek &&
                        sourceVideoTrack?.id?.let { demuxReadAhead.seekInQueue(target, it) } == true
                    AppLog.info(
                        category = "player.core2",
                        event = "enhanced_seek_source",
                        attributes =
                            mapOf(
                                "targetMs" to (target / 1_000L).toString(),
                                "retainedQueue" to retained.toString(),
                            ),
                    )
                    if (!retained) {
                        if (controlTimeoutMs != null) {
                            demuxReadAhead.seekTo(target, controlTimeoutMs)
                        } else {
                            demuxReadAhead.seekTo(target)
                        }
                    }
                } else if (controlTimeoutMs != null) {
                    demuxReadAhead.selectTracks(selectedTracks, target, controlTimeoutMs)
                } else {
                    demuxReadAhead.selectTracks(selectedTracks, target)
                }
            } catch (timeout: DemuxControlTimeoutException) {
                // The owner is busy, but this is not evidence that the remote source failed.
                throw YPlaybackException(
                    category = YPlaybackFailureCategory.Unknown,
                    stage = YPlaybackFailureStage.Seek,
                    safeDetail = "Demux control timed out",
                    cause = timeout,
                )
            }
        }
        releasePendingAudioOutput()
        pendingEncodedAudioData = null
        pendingSoftwareAudioOutput = null
        if (softwareVideoActive) softwareVideoRenderer.flush()
        if (softwareVideoActive || softwareAudioActive) softwareDecoder?.flush()
        if (!softwareVideoActive) {
            if (resetVideoDecoder || !isolateVideoTimestamps && surface?.isValid == true) {
                videoDecoder.release()
                // The rebuilt decoder gets the same csd as the first one, including parameter sets
                // taken from a keyframe when the container record carried none.
                val videoFormat =
                    yVideoFormatStage(ENHANCED_VIDEO_FORMAT_DETAIL) {
                        AndroidMediaFormatFactory.video(
                            requireNotNull(effectiveVideoTrack),
                            videoInBandParameterSets,
                            displayRotation = gpuVideoOutput == null,
                        )
                    }
                yPlaybackStage(
                    category = YPlaybackFailureCategory.Decoder,
                    stage = YPlaybackFailureStage.VideoDecoderConfigure,
                    safeDetail = "Enhanced video decoder reset after empty seek",
                ) {
                    videoDecoder.configure(
                        videoFormat,
                        gpuVideoOutput?.decoderSurface
                            ?: requireNotNull(surface).also { check(it.isValid) },
                        requireNotNull(plan).decoderName,
                        isolateFrameTimestamps =
                            isolateVideoTimestamps && requireNotNull(plan).renderPath == YRenderPath.SurfaceDirect,
                        anime4KContext =
                            anime4KContext.takeIf {
                                plan?.renderPath == YRenderPath.SurfaceDirect &&
                                    effectiveVideoTrack?.hdrType == com.yfuse.core2.capability.YHdrType.Sdr
                            },
                    )
                }
                runtimeCapabilityKey?.let { runtimeCapabilities?.recordConfigured(it) }
                if (requireNotNull(plan).route != YPlaybackRoute.GpuEnhanced) {
                    attachVideoRenderEvidence()
                }
            } else {
                videoDecoder.flush()
            }
        }
        if (audioTrack != null && !isAudioPassthrough() && !softwareAudioActive) {
            // The node rebuilds a decoder that has not reported its PCM format instead of flushing it.
            yPlaybackStage(
                category = YPlaybackFailureCategory.Decoder,
                stage = YPlaybackFailureStage.AudioDecoderConfigure,
                safeDetail = "Enhanced audio decoder seek flush",
            ) {
                audioDecoder.flush()
            }
        }
        if (audioRendererConfigured) flushAudio()
        inputQueue.clear()
        videoAccessUnits.clear()
        pendingVideoOutput = null
        pendingSoftwareVideoOutput = null
        gpuVideoOutput?.let { gpu ->
            check(gpu.resetOutputEvidence { replacement -> videoDecoder.setOutputSurface(replacement) }) {
                "Vulkan seek output generation reset failed"
            }
        }
        subtitleCues.clear(demuxReadAhead.retainedTextAt(subtitleTrack, target))
        secondarySubtitleCues.clear(demuxReadAhead.retainedTextAt(secondarySubtitleTrack, target))
        resetEndState()
        seekVideoTargetUs = target
        seekAudioTargetUs = target
        lastQueuedUs = target
        lastVideoUs = target
        firstVideoFrameRendered = false
        if (!softwareVideoActive && gpuVideoOutput == null) attachVideoRenderEvidence()
        runtimeRenderRecorded = false
        p7RpuQueued = false
        p7EnhancementLayerQueued = false
        wallClock.seek(target, System.nanoTime())
        outputActive = false
        bufferGate.reposition(retained)
        lastGatePositionUs = target
        if (!playing) wallClock.pause(target, System.nanoTime())
    }

    /** Runs one bounded non-blocking media iteration. */
    fun pump(): Boolean =
        try {
            pumpInternal()
        } catch (failure: CodecTimestampIdentityException) {
            if (!isolateVideoTimestamps) throw failure
            isolateVideoTimestamps = false
            seekToInternal(currentPositionUs(), tailRetry = false, resetVideoDecoder = true)
            AppLog.warning(
                category = "player.core2",
                event = "codec_media_timestamp_retry",
                message = "Retrying Enhanced hardware decoder with original media timestamps",
            )
            true
        } catch (failure: VideoCodecOutputStateException) {
            throw YPlaybackException(
                category = YPlaybackFailureCategory.Decoder,
                stage = YPlaybackFailureStage.VideoDecoderQueue,
                safeDetail = "Enhanced video decoder rejected output",
                cause = failure,
            )
        } catch (failure: YPlaybackException) {
            if (!recoverAudioDecoderFailure(failure)) throw failure
            true
        }

    private fun pumpInternal(): Boolean {
        if (!prepared || (!playing && !pausedPreview.active)) return false
        if (pausedPreview.active && surface?.isValid != true) return false
        // Complete an elapsed Surface deadline before any gate can skip the terminal side effects.
        if (ended()) {
            pauseAtEnd()
            return true
        }
        var didWork = handleAudioRoutingChange()
        // Check before the buffer gate: a blocked audio decoder can itself hold the queue back.
        didWork = recoverMissingAudioOutput() || didWork
        if (playing && !refreshOutputGate()) return didWork
        didWork = collectSoftwareRenderProgress() || didWork
        if (playing) didWork = drainAudio() || didWork
        if (!pausedPreview.submitted) {
            didWork = drainVideo() || didWork
            if (!pausedPreview.submitted) didWork = feedInput() || didWork
        } else if (!softwareVideoActive) {
            didWork =
                pausedPreview.recycleSubmittedOutput(videoDecoder::dequeueOutput) {
                    videoDecoder.releaseOutput(it, render = false)
                } ||
                didWork
        }
        if (pausedPreview.active && (gpuVideoOutput?.outputVerified ?: firstVideoFrameRendered)) {
            pausedPreview.frameRendered()
        }
        didWork = pausedPreview.finishCallbackWait() || didWork
        check(gpuVideoOutput?.measurementFailed != true) {
            "Vulkan decoded-frame output did not satisfy the measured presentation/P010 gate"
        }
        if (softwareVideoActive) {
            yPlaybackStage(
                category = YPlaybackFailureCategory.Renderer,
                stage = YPlaybackFailureStage.VideoRenderer,
                safeDetail = "FFmpeg software render worker",
            ) {
                softwareVideoRenderer.throwIfFailed()
            }
        }
        if (ended()) {
            pauseAtEnd()
        }
        return didWork
    }

    fun snapshot(): YEnhancedPlaybackSnapshot {
        collectSoftwareRenderProgress()
        val subtitlePositionUs = currentPositionUs()
        subtitleCues.prune(subtitlePositionUs - SUBTITLE_HISTORY_US, subtitlePositionUs)
        secondarySubtitleCues.prune(subtitlePositionUs - SUBTITLE_HISTORY_US, subtitlePositionUs)
        val subtitleActiveSecondary = secondarySubtitleCues.activeDisplayCount(subtitlePositionUs)
        val subtitleRetainedCount = subtitleCues.retainedCueCount + secondarySubtitleCues.retainedCueCount
        val subtitleRetainedBytes = subtitleCues.retainedBitmapBytes + secondarySubtitleCues.retainedBitmapBytes
        val subtitleDroppedFuture =
            subtitleCues.droppedFutureDisplayCount + secondarySubtitleCues.droppedFutureDisplayCount
        val gpu = gpuVideoOutput
        val readAhead = demuxReadAhead.snapshot(includeTimestampRanges = true)
        val videoVerified = gpu?.outputVerified ?: firstVideoFrameRendered
        if (videoVerified && pausedPreview.resumePending) pausedPreview.frameRendered()
        if (gpu != null && videoVerified) firstVideoFrameRendered = true
        if (videoVerified && !runtimeRenderRecorded) {
            runtimeRenderRecorded = true
            runtimeCapabilityKey?.let { runtimeCapabilities?.recordRendered(it) }
        }
        if (gpu != null && videoVerified && !gpuEvidenceRecorded) {
            gpuEvidenceRecorded = true
            gpuEvidenceStore.recordVerified(
                runtimeCapabilityKey?.toGpuEvidenceKey(requireNotNull(plan)),
                gpu.currentFeatureMask,
            )
        }
        val passthrough = isAudioPassthrough()
        val audioRendering =
            audioRendererConfigured &&
                if (passthrough) encodedAudioRenderer.outputAdvancing else audioRenderer.outputAdvancing
        val sourceCodec = audioTrack?.audio?.codec
        val spatialized = !passthrough && audioRenderer.spatialAudioOutput
        val atmosOutputMode =
            if (passthrough) {
                encodedAudioRenderer.dolbyAtmosOutputMode
            } else if (audioRendering && spatialized && sourceCodec.isDolbyAtmosSource()) {
                YDolbyAtmosOutputMode.AtmosSourceSpatializedPcm
            } else {
                YDolbyAtmosOutputMode.None
            }
        val dolbyVisionOutput =
            videoVerified &&
                plan?.renderPath == YRenderPath.SurfaceDirect &&
                plan?.usesHdrFallback == false &&
                effectiveVideoTrack?.dolbyVisionConfig != null &&
                plan?.outputHdrType == YHdrType.DolbyVision
        dualDolbyEvidence =
            dualDolbyEvidence
                .observeVideo(
                    outputVerified = videoVerified,
                    dolbyVisionVerified = dolbyVisionOutput,
                ).observeAudio(
                    outputVerified = audioRendering,
                    atmosSourceDetected = sourceCodec.isDolbyAtmosSource(),
                    outputMode = atmosOutputMode,
                )
        val outputEvidence = dualDolbyEvidence
        val dolbyVisionConfig = effectiveVideoTrack?.dolbyVisionConfig
        val felComposed =
            dolbyVisionConfig != null &&
                verifyDolbyVisionFelComposition(
                    YDolbyVisionFelCompositionRequest(
                        config = dolbyVisionConfig,
                        decoderName = videoDecoder.decoderName,
                        renderedFrameObserved = outputEvidence.videoOutputVerified,
                        rpuAccessUnitObserved = p7RpuQueued,
                        enhancementLayerAccessUnitObserved = p7EnhancementLayerQueued,
                    ),
                    felEvidenceProvider,
                )
        val outputEnded = ended()
        if (prepared && playing && outputEnded) pauseAtEnd()
        val renderedFrameRate =
            if (playing && videoVerified && !outputEnded) {
                val count =
                    when {
                        gpu != null -> gpu.renderedFrameCount.toLong()
                        softwareVideoActive -> softwareVideoRenderer.snapshot().renderedFrameCount.toLong()
                        else -> videoOutputEpoch.renderedFrameCount
                    }
                renderedFrameRateSampler.sample(count, SystemClock.elapsedRealtime())
            } else {
                renderedFrameRateSampler.reset()
                null
            }
        return YEnhancedPlaybackSnapshot(
            positionUs = currentPositionUs(),
            durationUs = openResult?.durationUs ?: 0L,
            playing = playing && outputActive && !outputEnded,
            buffering = playing && (!outputActive || !videoVerified) && !outputEnded,
            ended = outputEnded,
            firstVideoFrameRendered = outputEvidence.videoOutputVerified,
            pausedPreviewSubmittedUnconfirmed = pausedPreview.submittedUnconfirmed,
            outputHdrType = plan?.outputHdrType ?: YHdrType.Sdr,
            softwareVideoToneMapped = plan?.softwareVideoToneMap == true,
            videoDecoderName =
                if (softwareVideoActive) FFMPEG_SOFTWARE_VIDEO_NAME else videoDecoder.decoderName,
            audioDecoderName =
                when {
                    isAudioPassthrough() -> encodedAudioRenderer.name
                    softwareAudioActive -> FFMPEG_SOFTWARE_AUDIO_NAME
                    else -> audioDecoder.decoderName
                },
            audioRendering = outputEvidence.audioOutputVerified,
            audioPassthrough = passthrough,
            immersiveAudioCarrierOutput = encodedAudioRenderer.immersiveCarrierOutput,
            dolbyAtmosSourceDetected = outputEvidence.dolbyAtmosSourceDetected,
            dolbyAtmosOutputMode = outputEvidence.dolbyAtmosOutputMode,
            audioOutputRoute =
                if (passthrough) encodedAudioRenderer.audioRouteLabel else audioRenderer.audioRouteLabel,
            audioOutputRouteVerified =
                if (passthrough) encodedAudioRenderer.audioRouteVerified else audioRenderer.audioRouteVerified,
            audioOutputFingerprint =
                if (passthrough) encodedAudioRenderer.audioRouteFingerprint else audioRenderer.audioRouteFingerprint,
            dolbyAtmosOutput = outputEvidence.dolbyAtmosOutputMode.encodedPassthrough,
            spatialAudioOutput = spatialized,
            headTrackingAvailable = !passthrough && audioRenderer.headTrackingAvailable,
            audioFallbackCount = audioFallbackCount,
            audioUnderrunCount = if (passthrough) encodedAudioRenderer.underrunCount else audioRenderer.underrunCount,
            audioSinkDiagnostics = if (passthrough) emptyMap() else audioRenderer.outputDiagnostics(),
            droppedFrames = droppedFrames,
            renderedFrameRate = renderedFrameRate,
            avSyncOffsetUs = lastAvSyncOffsetUs,
            sourceQueueBytes = readAhead.queuedBytes,
            sourceBufferedUs = readAhead.bufferedDurationUs,
            sourceBuffer = readAhead,
            sourceStarvationCount = readAhead.starvationCount,
            sourceNetworkBitsPerSecond = readAhead.throughputBitsPerSecond,
            subtitleCues = subtitleCues.toList(),
            secondarySubtitleCues = secondarySubtitleCues.toList(),
            subtitleDiagnostics =
                mapOf(
                    "primaryFormat" to (subtitleTrack?.subtitle?.format?.name ?: "none"),
                    "secondaryFormat" to (secondarySubtitleTrack?.subtitle?.format?.name ?: "none"),
                    "bitmapDisplaySetApi" to if (FfmpegNativeBridge.subtitleDisplaySetAvailable) "2" else "unavailable",
                    "primaryReplaceCount" to subtitleCues.replacementCount.toString(),
                    "primaryClearCount" to subtitleCues.clearCount.toString(),
                    "secondaryReplaceCount" to secondarySubtitleCues.replacementCount.toString(),
                    "secondaryClearCount" to secondarySubtitleCues.clearCount.toString(),
                    "primaryActiveDisplays" to subtitleCues.activeDisplayCount(subtitlePositionUs).toString(),
                    "secondaryActiveDisplays" to subtitleActiveSecondary.toString(),
                    "retainedCueCount" to subtitleRetainedCount.toString(),
                    "retainedBitmapBytes" to subtitleRetainedBytes.toString(),
                    "droppedFutureDisplays" to subtitleDroppedFuture.toString(),
                ),
            nativeGpuFeatureMask = gpu?.currentFeatureMask ?: 0L,
            gpuFrameDurationNs = gpu?.lastGpuFrameDurationNs ?: 0L,
            anime4KDescription = videoDecoder.anime4KDescription,
            dolbyVisionRpuApplied =
                videoVerified &&
                    plan?.renderPath == YRenderPath.SurfaceDirect &&
                    plan?.outputHdrType == YHdrType.DolbyVision &&
                    p7RpuQueued,
            dolbyVisionEnhancementLayerDelivered = p7EnhancementLayerQueued,
            dolbyVisionFelComposed = felComposed,
            outputEvidenceGeneration = outputEvidence.generation,
            outputEvidenceResetReason = outputEvidence.lastResetReason,
        )
    }

    /** May be called during open/release from another thread without touching codec ownership. */
    fun cancelPendingRead() {
        (demuxer as? AndroidFfmpegDemuxer)?.cancelPendingRead()
    }

    fun clearProbeDeadline() {
        (demuxer as? AndroidFfmpegDemuxer)?.clearProbeDeadline()
    }

    fun closeForSurfaceChange(positionUs: Long) {
        if (prepared) {
            surfaceSubtitles =
                diagnosticItem?.let { item ->
                    demuxReadAhead.textForSurfaceLoss(item, openResult?.tracks.orEmpty(), positionUs)
                }
        }
        close()
    }

    fun close() {
        renderedFrameRateSampler.reset()
        cancelPendingRead()
        videoOutputEpoch.reset()
        pausedPreview.clear()
        demuxReadAhead.awaitReleaseBarrier()
        pendingVideoOutput?.let { output ->
            runCatching { videoDecoder.releaseOutput(output, render = false) }
        }
        pendingVideoOutput = null
        pendingSoftwareVideoOutput = null
        releasePendingAudioOutput()
        pendingEncodedAudioData = null
        pendingSoftwareAudioOutput = null
        inputQueue.clear()
        videoAccessUnits.clear()
        runCatching(audioRenderer::release)
        runCatching(encodedAudioRenderer::release)
        runCatching(audioDecoder::release)
        runCatching(videoDecoder::release)
        runCatching(softwareVideoRenderer::release)
        runCatching { gpuVideoOutput?.close() }
        gpuVideoOutput = null
        releaseSoftwareDecoder()
        softwareDecoder = null
        frameRateManager.clear()
        runCatching(demuxReadAhead::close)
        plan = null
        runtimeCapabilityKey = null
        videoInBandParameterSets = null
        videoParameterSetsPending = false
        runtimeRenderRecorded = false
        gpuEvidenceRecorded = false
        p7RpuQueued = false
        p7EnhancementLayerQueued = false
        sourceRemote = false
        openResult = null
        sourceVideoTrack = null
        effectiveVideoTrack = null
        audioTrack = null
        subtitleTrack = null
        secondarySubtitleTrack = null
        subtitleCues.clear()
        secondarySubtitleCues.clear()
        audioOutputPath = YAudioOutputPath.None
        softwareVideoActive = false
        softwareAudioActive = false
        surface = null
        playing = false
        outputActive = false
        prepared = false
        audioRendererConfigured = false
        rejectedPassthroughTracks.clear()
        firstVideoFrameRendered = false
        droppedFrames = 0
        audioFallbackCount = 0
        p7RpuQueued = false
        p7EnhancementLayerQueued = false
        resetEndState()
    }

    fun release() {
        surfaceSubtitles = null
        close()
        demuxReadAhead.release()
    }

    private fun feedInput(): Boolean {
        if (inputEnded) return queueEndOfStream()
        val result =
            inputQueue.pump(
                poll = demuxReadAhead::pollSample,
                queue = ::queueSample,
                onSourceFailure = { deferredSourceFailure = it },
            )
        if (result.starved && outputActive && lastQueuedUs - currentPositionUs() <= REBUFFER_OUTPUT_MARGIN_US) {
            bufferGate.markStarved()
            suspendOutputForBuffering()
        }
        if (result.ended) inputEnded = true
        return result.didWork
    }

    private fun queueSample(queuedSample: YQueuedDemuxResult.Sample): Boolean {
        val generation = inputQueue.generation
        val sample = queuedSample.value
        if (YSampleFlag.Encrypted in sample.flags) {
            error("Encrypted enhanced-demux samples require the dedicated DRM route")
        }

        val videoTrack = requireNotNull(sourceVideoTrack)
        if (sample.trackId == videoTrack.id &&
            (plan?.extractsDolbyBaseLayerFor(videoTrack.video) == true || plan?.convertsDolbyProfile7To8 == true) &&
            preparedVideoAccessUnit(sample).data.isEmpty()
        ) {
            // Stripping EL or a malformed RPU can leave no data for MediaCodec or FFmpeg.
            videoAccessUnits.queued(sample)
            return true
        }
        val queued =
            when (sample.trackId) {
                videoTrack.id -> {
                    if (softwareVideoActive) {
                        val softwareSample =
                            if (requireNotNull(plan).extractsDolbyBaseLayerFor(videoTrack.video)) {
                                sample.copy(data = preparedVideoAccessUnit(sample).data)
                            } else {
                                sample
                            }
                        yPlaybackStage(
                            category = YPlaybackFailureCategory.Decoder,
                            stage = YPlaybackFailureStage.VideoDecoderQueue,
                            safeDetail = "FFmpeg software video access unit",
                        ) {
                            requireNotNull(softwareDecoder).queueVideo(softwareSample).toCodecQueueResult()
                        }
                    } else {
                        val preparedUnit = preparedVideoAccessUnit(sample)
                        val hdr10PlusPayload = preparedUnit.hdr10PlusPayload
                        hdr10PlusPayload?.let(videoDecoder::setHdr10PlusMetadata)
                        gpuVideoOutput?.queueHdr10PlusMetadata(sample.presentationTimeUs, hdr10PlusPayload)
                        yPlaybackStage(
                            category = YPlaybackFailureCategory.Decoder,
                            stage = YPlaybackFailureStage.VideoDecoderQueue,
                            safeDetail = "Enhanced video access unit",
                        ) {
                            videoDecoder.queueAccessUnit(
                                data = java.nio.ByteBuffer.wrap(preparedUnit.data),
                                presentationTimeUs = sample.presentationTimeUs,
                                flags = sample.toExtractorFlags(),
                            )
                        }
                    }
                }
                audioTrack?.id -> if (pausedPreview.active) YCodecQueueResult.Queued else queueAudioSample(sample)
                subtitleTrack?.id, secondarySubtitleTrack?.id -> {
                    queueSubtitleSample(sample, queuedSample.subtitleResult)
                    YCodecQueueResult.Queued
                }
                else -> YCodecQueueResult.Queued
            }
        if (generation != inputQueue.generation) return true
        if (queued != YCodecQueueResult.Queued) {
            return false
        }
        if (sample.trackId == audioTrack?.id && !pausedPreview.active) audioStartupWatchdog.inputQueued()
        if (sample.trackId == videoTrack.id && !softwareVideoActive) {
            videoEosGate.inputQueued()
            recordDolbyVisionLayerDelivery(preparedVideoAccessUnit(sample).data)
            rememberInBandParameterSets(sample)
        }
        videoAccessUnits.queued(sample)
        lastQueuedUs = maxOf(lastQueuedUs, sample.presentationTimeUs)
        return true
    }

    private fun preparedVideoAccessUnit(sample: YCompressedSample): PreparedVideoAccessUnit =
        videoAccessUnits.getOrPrepare(sample) {
            yPlaybackStage(
                category = YPlaybackFailureCategory.Container,
                stage = YPlaybackFailureStage.Bitstream,
                safeDetail = "Enhanced video bitstream normalization",
            ) {
                val video = sourceVideoTrack?.video
                PreparedVideoAccessUnit(
                    data = transformVideoSample(sample.data),
                    hdr10PlusPayload =
                        video
                            ?.takeIf { it.codec == YVideoCodec.H265 }
                            ?.samplePacking
                            ?.let { YBitstream.hdr10PlusItuT35Payload(sample.data, it) },
                )
            }
        }

    private fun queueEndOfStream(): Boolean {
        var queued = false
        if (!videoInputEnded) {
            val videoQueued =
                if (softwareVideoActive) {
                    requireNotNull(softwareDecoder).queueVideo(null)
                } else if (
                    plan?.renderPath == YRenderPath.SurfaceDirect &&
                    deferredSourceFailure == null &&
                    !videoEosGate.mayQueueEndOfStream(firstVideoFrameRendered)
                ) {
                    false
                } else {
                    videoDecoder.queueEndOfStream(lastQueuedUs) == YCodecQueueResult.Queued
                }
            if (videoQueued) {
                videoInputEnded = true
                queued = true
            }
        }
        if (!audioInputEnded && audioTrack != null) {
            if (isAudioPassthrough()) {
                audioInputEnded = true
                audioOutputEnded = true
                queued = true
            } else if (
                if (softwareAudioActive) {
                    requireNotNull(softwareDecoder).queueAudio(null)
                } else {
                    audioDecoder.queueEndOfStream(lastQueuedUs) == YCodecQueueResult.Queued
                }
            ) {
                audioInputEnded = true
                queued = true
            }
        }
        return queued
    }

    private fun transformVideoSample(data: ByteArray): ByteArray =
        transformEnhancedVideoSample(
            data = data,
            sourceTrack = requireNotNull(sourceVideoTrack?.video),
            currentPlan = requireNotNull(plan),
            softwareVideoActive = softwareVideoActive,
        )

    /** Records input to the exact Dolby decoder without inferring enhancement-layer composition. */
    private fun recordDolbyVisionLayerDelivery(data: ByteArray) {
        val source = sourceVideoTrack?.video ?: return
        val config = source.dolbyVisionConfig ?: return
        if (config.profile != 7 || plan?.usesHdrFallback == true) return
        // Both native HEVC and converted P8.1 are queued in Annex B. Inspect only accepted bytes.
        if (source.samplePacking == null || source.codec != YVideoCodec.H265) return
        if (p7RpuQueued && (p7EnhancementLayerQueued || plan?.convertsDolbyProfile7To8 == true)) return
        val evidence = runCatching { YBitstream.dolbyVisionEvidence(data, YSamplePacking.AnnexB) }.getOrNull() ?: return
        p7RpuQueued = p7RpuQueued || evidence.rpuPresent
        p7EnhancementLayerQueued = p7EnhancementLayerQueued || evidence.enhancementLayerPresent
    }

    private fun drainAudio(): Boolean {
        if (audioTrack == null || audioOutputEnded) return false
        if (isAudioPassthrough()) return false
        if (softwareAudioActive) return drainSoftwareAudio()
        pendingAudioOutput.current?.let { return writePendingAudioOutput(it) }
        val dequeued =
            yPlaybackStage(
                category = YPlaybackFailureCategory.Decoder,
                stage = YPlaybackFailureStage.AudioDecoderQueue,
                safeDetail = "Enhanced audio decoder output",
            ) {
                audioDecoder.dequeueOutput()
            }
        return when (val output = dequeued) {
            YAudioCodecOutputResult.TryAgain -> false
            is YAudioCodecOutputResult.FormatChanged -> {
                yPlaybackStage(
                    category = YPlaybackFailureCategory.AudioSink,
                    stage = YPlaybackFailureStage.AudioRenderer,
                    safeDetail = "Enhanced PCM sink configure",
                ) {
                    audioRenderer.configureIfChanged(output.format)
                }
                audioRendererConfigured = true
                captureAudioRoutingGeneration()
                audioRenderer.setSpeed(speed)
                if (outputActive) audioRenderer.play()
                true
            }
            is YAudioCodecOutputResult.Buffer -> {
                val config = output.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                val renderable =
                    !config && output.size > 0 && output.presentationTimeUs >= seekAudioTargetUs
                if (!renderable) {
                    audioDecoder.releaseOutput(output)
                    if (output.endOfStream) audioOutputEnded = true
                    true
                } else {
                    val pending =
                        yPlaybackStage(
                            category = YPlaybackFailureCategory.Decoder,
                            stage = YPlaybackFailureStage.AudioDecoderQueue,
                            safeDetail = "Enhanced audio decoder output",
                        ) {
                            check(audioRendererConfigured) { "PCM output arrived before AudioTrack format" }
                            pendingAudioOutput.hold(
                                output = output,
                                data = audioDecoder.outputData(output),
                            )
                        }
                    writePendingAudioOutput(pending)
                }
            }
        }
    }

    private fun writePendingAudioOutput(pending: PendingAudioBuffer<YAudioCodecOutputResult.Buffer>): Boolean {
        val written =
            yPlaybackStage(
                category = YPlaybackFailureCategory.AudioSink,
                stage = YPlaybackFailureStage.AudioRenderer,
                safeDetail = "Enhanced PCM non-blocking write",
            ) {
                audioRenderer.writeNonBlocking(pending.data, pending.output.presentationTimeUs)
            }
        return when (decodedAudioDrainProgress(written, pending.data.remaining())) {
            YDecodedAudioDrainProgress.Backpressured -> false
            YDecodedAudioDrainProgress.Pending -> true
            YDecodedAudioDrainProgress.Complete -> {
                pendingAudioOutput.complete(pending)
                seekAudioTargetUs = 0L
                if (pending.output.endOfStream) audioOutputEnded = true
                true
            }
        }
    }

    private fun drainVideo(): Boolean {
        if (videoOutputEnded) return false
        if (softwareVideoActive) return drainSoftwareVideo()
        val output =
            pendingVideoOutput ?: when (val dequeued = videoDecoder.dequeueOutput()) {
                YCodecOutputResult.TryAgain -> return false
                is YCodecOutputResult.FormatChanged -> {
                    gpuVideoOutput?.updateDecodedFormat(dequeued.format) { replacementSurface ->
                        videoDecoder.setOutputSurface(replacementSurface)
                    }
                    return true
                }
                is YCodecOutputResult.Buffer -> dequeued
            }

        val config = output.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
        val renderable = !config && output.size > 0 && output.presentationTimeUs >= seekVideoTargetUs
        val seekPreroll =
            !config &&
                output.size > 0 &&
                seekVideoTargetUs > 0L &&
                output.presentationTimeUs < seekVideoTargetUs
        if (seekPreroll) {
            pendingVideoOutput = null
            seekPrerollVideoOutput?.let { videoDecoder.releaseOutput(it, render = false) }
            seekPrerollVideoOutput = output
            if (!output.endOfStream) return true
            renderSeekPrerollAtEnd()
            return true
        }
        if (output.endOfStream && seekVideoTargetUs > 0L && seekPrerollVideoOutput != null) {
            pendingVideoOutput = null
            videoDecoder.releaseOutput(output, render = false)
            renderSeekPrerollAtEnd()
            return true
        }
        if (
            output.endOfStream &&
            seekVideoTargetUs > 0L &&
            !firstVideoFrameRendered &&
            retryEmptyTailSeek(output)
        ) {
            return true
        }
        if (!renderable) {
            pendingVideoOutput = null
            videoDecoder.releaseOutput(output, render = false)
            if (output.endOfStream) videoOutputEnded = true
            return true
        }
        seekPrerollVideoOutput?.let { videoDecoder.releaseOutput(it, render = false) }
        seekPrerollVideoOutput = null

        // Never hold the interleaved demux pipeline merely because the audio sink is priming
        // or its clock is stale. Video backpressure can prevent the next audio packet from being
        // decoded, so waiting for audio here creates a circular wait. Pace against the media
        // wall clock until a real audio clock is available; the audio fault detector stays active.

        val currentUs = audioRenderer.videoClockPositionUs(currentPositionUs())
        val nowNs = System.nanoTime()
        val desiredRenderNs =
            if (audioTrack != null) {
                audioPresentationTimeNs(
                    output.presentationTimeUs,
                    wallClock.presentationTimeNs(output.presentationTimeUs),
                )
            } else {
                wallClock.presentationTimeNs(output.presentationTimeUs)
            }
        val decision =
            if (pausedPreview.active) {
                YVideoFrameReleaseDecision.Render(nowNs)
            } else {
                preserveFirstVideoFrame(
                    decision =
                        videoFrameReleaseDecision(
                            presentationTimeUs = output.presentationTimeUs,
                            masterPositionUs = currentUs,
                            desiredReleaseTimeNs = desiredRenderNs,
                            nowNs = nowNs,
                            maximumScheduleAheadUs = MAX_VIDEO_SCHEDULE_AHEAD_US,
                            lateDropThresholdNs = LATE_FRAME_DROP_NS,
                            lateImmediateAllowanceNs = LATE_FRAME_IMMEDIATE_NS,
                        ),
                    firstFrameRendered = firstVideoFrameRendered,
                    nowNs = nowNs,
                )
            }
        when (decision) {
            YVideoFrameReleaseDecision.Hold -> {
                pendingVideoOutput = output
                return false
            }
            YVideoFrameReleaseDecision.Drop -> {
                pendingVideoOutput = null
                videoDecoder.releaseOutput(output, render = false)
                droppedFrames++
            }
            is YVideoFrameReleaseDecision.Render -> {
                val gpu = gpuVideoOutput
                if (gpu != null && decision.tooEarlyToPresentOnArrival(nowNs)) {
                    pendingVideoOutput = output
                    return false
                }
                pendingVideoOutput = null
                yPlaybackStage(
                    category = YPlaybackFailureCategory.Renderer,
                    stage = YPlaybackFailureStage.VideoRenderer,
                    safeDetail = "Enhanced video frame release",
                ) {
                    videoOutputEpoch.submitted(output.presentationTimeUs)
                    val alignedReleaseTimeNs = AndroidVideoVsyncSampler.align(decision.releaseTimeNs)
                    // Recorded first with the exact VSync-aligned timestamp passed to MediaCodec:
                    // the image can reach the renderer's thread before releaseOutput returns.
                    gpu?.recordFrame(alignedReleaseTimeNs, output.presentationTimeUs)
                    videoDecoder.releaseOutput(
                        output,
                        render = true,
                        renderTimeNs = alignedReleaseTimeNs,
                        alignToVsync = false,
                    )
                    surfaceCompletion.frameReleased(alignedReleaseTimeNs)
                }
                pausedPreview.frameSubmitted()
            }
        }
        lastVideoUs = output.presentationTimeUs
        seekVideoTargetUs = 0L
        if (output.endOfStream) videoOutputEnded = true
        return true
    }

    private fun releaseSoftwareDecoder() {
        runCatching { softwareDecoder?.release() }
        softwarePcmOutput.release()
    }

    private fun drainSoftwareAudio(): Boolean {
        pendingSoftwareAudioOutput?.let { return writePendingSoftwareAudioOutput(it) }
        return when (val output = requireNotNull(softwareDecoder).receiveAudio()) {
            YSoftwareAudioDecodeResult.TryAgain -> false
            YSoftwareAudioDecodeResult.Ended -> {
                audioOutputEnded = true
                true
            }
            is YSoftwareAudioDecodeResult.Frame -> {
                if (output.presentationTimeUs >= seekAudioTargetUs) {
                    pendingSoftwareAudioOutput = output
                    pendingSoftwareAudioPrepared = false
                    softwareAudioDrainStartedNs = 0L
                    writePendingSoftwareAudioOutput(output)
                } else {
                    true
                }
            }
        }
    }

    private fun writePendingSoftwareAudioOutput(output: YSoftwareAudioDecodeResult.Frame): Boolean {
        val prepared =
            if (pendingSoftwareAudioPrepared) {
                output
            } else {
                if (!prepareSoftwareAudioOutput(output)) return false
                softwarePcmOutput.convert(output).also {
                    pendingSoftwareAudioOutput = it
                    pendingSoftwareAudioPrepared = true
                }
            }
        val written =
            yPlaybackStage(
                category = YPlaybackFailureCategory.AudioSink,
                stage = YPlaybackFailureStage.AudioRenderer,
                safeDetail = "FFmpeg software PCM non-blocking write",
            ) {
                audioRenderer.writeNonBlocking(prepared.data, prepared.presentationTimeUs)
            }
        return when (decodedAudioDrainProgress(written, prepared.data.remaining())) {
            YDecodedAudioDrainProgress.Backpressured -> false
            YDecodedAudioDrainProgress.Pending -> true
            YDecodedAudioDrainProgress.Complete -> {
                pendingSoftwareAudioOutput = null
                seekAudioTargetUs = 0L
                true
            }
        }
    }

    private fun prepareSoftwareAudioOutput(output: YSoftwareAudioDecodeResult.Frame): Boolean {
        if (audioRendererConfigured && softwarePcmOutput.matches(output)) return true
        if (audioRendererConfigured && audioRenderer.hasPendingPcm()) {
            if (!outputActive) return false
            val now = System.nanoTime()
            if (softwareAudioDrainStartedNs == 0L) softwareAudioDrainStartedNs = now
            check(
                now - softwareAudioDrainStartedNs < 5_000_000_000L,
            ) { "Old PCM output did not drain before format change" }
            return false
        }
        yPlaybackStage(
            category = YPlaybackFailureCategory.AudioSink,
            stage = YPlaybackFailureStage.AudioRenderer,
            safeDetail = "FFmpeg software PCM sink configure",
        ) {
            softwarePcmOutput.configure(output) { encoding ->
                val pcmEncoding =
                    when (encoding) {
                        AndroidPcmSampleFormat.Float32 -> AudioFormat.ENCODING_PCM_FLOAT
                        AndroidPcmSampleFormat.Signed24Packed -> AudioFormat.ENCODING_PCM_24BIT_PACKED
                        else -> AudioFormat.ENCODING_PCM_16BIT
                    }
                val format =
                    MediaFormat.createAudioFormat(
                        MediaFormat.MIMETYPE_AUDIO_RAW,
                        output.sampleRate,
                        output.channelCount,
                    )
                format.setInteger(MediaFormat.KEY_PCM_ENCODING, pcmEncoding)
                audioRenderer.configureIfChanged(format)
            }
        }
        audioRendererConfigured = true
        captureAudioRoutingGeneration()
        audioRenderer.setSpeed(speed)
        if (outputActive) audioRenderer.play()
        return true
    }

    private fun drainSoftwareVideo(): Boolean {
        if (softwareVideoDecodeEnded) return false
        val renderProgress = softwareVideoRenderer.snapshot()
        val minimumPresentationUs =
            softwareVideoMinimumPresentationUs(
                seekTargetUs = seekVideoTargetUs,
                masterPositionUs = audioRenderer.videoClockPositionUs(currentPositionUs()),
                renderedRealtimeNs = renderProgress.renderedRealtimeNs,
                nowNs = System.nanoTime(),
                preview = pausedPreview.active,
            )
        val output =
            pendingSoftwareVideoOutput
                ?: when (val decoded = requireNotNull(softwareDecoder).receiveVideo(minimumPresentationUs)) {
                    YSoftwareVideoDecodeResult.TryAgain -> return false
                    is YSoftwareVideoDecodeResult.Skipped -> {
                        droppedFrames++
                        lastVideoUs = decoded.presentationTimeUs
                        return true
                    }
                    YSoftwareVideoDecodeResult.Ended -> {
                        softwareVideoDecodeEnded = true
                        val render = softwareVideoRenderer.snapshot()
                        if (render.idle) {
                            videoOutputEnded = true
                            // Seeking past the last video frame in software mode can reach EOS
                            // before any frame >= seekVideoTargetUs renders; release paused preview
                            // and allow ended() to complete instead of spinning/hanging forever.
                            if (!firstVideoFrameRendered && (seekVideoTargetUs > 0L || droppedFrames > 0)) {
                                firstVideoFrameRendered = true
                            }
                            if (pausedPreview.active) {
                                pausedPreview.frameSubmitted()
                                pausedPreview.frameRendered()
                            }
                        }
                        return true
                    }
                    is YSoftwareVideoDecodeResult.Frame -> decoded
                }
        if (output.presentationTimeUs < seekVideoTargetUs) {
            pendingSoftwareVideoOutput = null
            return true
        }

        // Software video must use the same bounded fallback pacing as hardware video. Holding
        // this reusable FFmpeg frame until audio starts can also block interleaved audio input.
        val currentUs = audioRenderer.videoClockPositionUs(currentPositionUs())
        val nowNs = System.nanoTime()
        val desiredRenderNs =
            if (audioTrack != null) {
                audioPresentationTimeNs(
                    output.presentationTimeUs,
                    wallClock.presentationTimeNs(output.presentationTimeUs),
                )
            } else {
                wallClock.presentationTimeNs(output.presentationTimeUs)
            }
        val decision =
            if (pausedPreview.active) {
                YVideoFrameReleaseDecision.Render(nowNs)
            } else {
                preserveSoftwareVideoProgress(
                    decision =
                        videoFrameReleaseDecision(
                            presentationTimeUs = output.presentationTimeUs,
                            masterPositionUs = currentUs,
                            desiredReleaseTimeNs = desiredRenderNs,
                            nowNs = nowNs,
                            maximumScheduleAheadUs = MAX_VIDEO_SCHEDULE_AHEAD_US,
                            lateDropThresholdNs = LATE_FRAME_DROP_NS,
                            lateImmediateAllowanceNs = LATE_FRAME_IMMEDIATE_NS,
                        ),
                    renderedRealtimeNs = renderProgress.renderedRealtimeNs,
                    nowNs = nowNs,
                )
            }
        when (decision) {
            YVideoFrameReleaseDecision.Hold -> {
                pendingSoftwareVideoOutput = output
                return false
            }
            YVideoFrameReleaseDecision.Drop -> {
                pendingSoftwareVideoOutput = null
                droppedFrames++
                lastVideoUs = output.presentationTimeUs
            }
            is YVideoFrameReleaseDecision.Render -> {
                if (decision.releaseTimeNs > nowNs + SOFTWARE_RENDER_EARLY_TOLERANCE_NS) {
                    pendingSoftwareVideoOutput = output
                    return false
                }
                val accepted =
                    yPlaybackStage(
                        category = YPlaybackFailureCategory.Renderer,
                        stage = YPlaybackFailureStage.VideoRenderer,
                        safeDetail = "FFmpeg software video frame queue",
                    ) {
                        softwareVideoRenderer.tryRender(output)
                    }
                if (!accepted) {
                    pendingSoftwareVideoOutput = output
                    return false
                }
                pendingSoftwareVideoOutput = null
                pausedPreview.frameSubmitted()
            }
        }
        seekVideoTargetUs = 0L
        return true
    }

    private fun collectSoftwareRenderProgress(): Boolean {
        if (!softwareVideoActive) return false
        val render = softwareVideoRenderer.snapshot()
        var changed = false
        if (render.renderedFrameCount > softwareRenderedFrameCountSeen) {
            softwareRenderedFrameCountSeen = render.renderedFrameCount
            firstVideoFrameRendered = true
            lastVideoUs = render.presentationTimeUs
            lastAvSyncOffsetUs =
                audioClockSnapshot()?.let { clock ->
                    YAvSync.offsetUs(
                        videoPresentationTimeUs = render.presentationTimeUs,
                        videoRenderedRealtimeNs = render.renderedRealtimeNs,
                        master = YClockSnapshot(clock.positionUs, clock.realtimeNs),
                        speed = speed,
                    )
                }
            changed = true
        }
        if (softwareVideoDecodeEnded && render.idle && !videoOutputEnded) {
            videoOutputEnded = true
            changed = true
        }
        return changed
    }

    private fun renderSeekPrerollAtEnd() {
        val candidate = seekPrerollVideoOutput ?: return
        seekPrerollVideoOutput = null
        yPlaybackStage(
            category = YPlaybackFailureCategory.Renderer,
            stage = YPlaybackFailureStage.VideoRenderer,
            safeDetail = "Enhanced seek tail frame release",
        ) {
            videoOutputEpoch.submitted(candidate.presentationTimeUs)
            videoDecoder.releaseOutput(candidate, render = true)
            surfaceCompletion.frameReleased(System.nanoTime())
        }
        lastVideoUs = candidate.presentationTimeUs
        seekVideoTargetUs = 0L
        pausedPreview.frameSubmitted()
        videoOutputEnded = true
    }

    private fun retryEmptyTailSeek(output: YCodecOutputResult.Buffer): Boolean {
        val retryTargetUs =
            emptyTailSeekRetryTarget(
                currentTargetUs = seekVideoTargetUs,
                retryCount = emptyTailSeekRetries,
            ) ?: return false
        pendingVideoOutput = null
        videoDecoder.releaseOutput(output, render = false)
        emptyTailSeekRetries++
        seekToInternal(
            positionUs = retryTargetUs,
            tailRetry = true,
            resetVideoDecoder = true,
        )
        return true
    }

    private fun currentPositionUs(): Long {
        val audio = audioClockSnapshot()
        if (audio != null) {
            // Preserve the last measured audio anchor for a smooth, paced clock fallback.
            wallClock.seek(audio.positionUs, audio.realtimeNs)
            return audio.positionUs
        }
        return if (outputActive) wallClock.positionUs(System.nanoTime()) else lastVideoUs.coerceAtLeast(0L)
    }

    /**
     * Keeps media time frozen during startup/rebuffering and releases both clocks together only
     * after the compressed queue reaches the resume watermark.
     */
    private fun refreshOutputGate(): Boolean {
        if (!outputActive) {
            yPlaybackStage(
                category = if (sourceRemote) YPlaybackFailureCategory.Network else YPlaybackFailureCategory.Container,
                stage = YPlaybackFailureStage.Demux,
                safeDetail = "Enhanced buffered source read",
            ) {
                if (deferredSourceFailure == null) {
                    demuxReadAhead.ensureReadAhead(hasPendingInput = inputQueue.pendingCount > 0)
                }
            }
        }
        val nowNs = System.nanoTime()
        val readAhead = demuxReadAhead.snapshot()
        val positionUs = currentPositionUs()
        if (outputActive) bufferGate.recordPlaybackProgress(positionUs - lastGatePositionUs)
        lastGatePositionUs = positionUs
        val waitingUs =
            if (outputActive) {
                0L
            } else {
                bufferWaitMonitor.observe(
                    nowNs,
                    readAhead.packetsRead,
                    readAhead.generation,
                )
            }
        refreshAdaptiveBufferPlan(readAhead)
        val decision =
            bufferGate.evaluate(
                bufferedDurationUs = readAhead.bufferedDurationUs,
                endOfInput = readAhead.endOfInput,
                bufferFull = readAhead.atCapacity,
                rebufferWaitUs = waitingUs,
            )
        logBufferCapacityLimit(
            "Enhanced",
            decision,
            readAhead.bufferedDurationUs,
            readAhead.queuedBytes,
            readAhead.queueBudgetBytes,
        )
        if (lastDiagnosticOutputAllowed != decision.outputAllowed || nowNs - lastBufferDiagnosticNs >= 5_000_000_000L) {
            lastBufferDiagnosticNs = nowNs
            lastDiagnosticOutputAllowed = decision.outputAllowed
            val detailed = demuxReadAhead.snapshot(includeTrackDetails = true)
            val trace =
                com.yfuse.core.logging
                    .playbackDiagnosticTrace(diagnosticItem?.playbackSessionId)
            AppLog.info(
                "player.core2",
                "enhanced_buffer_progress",
                "Enhanced buffer progress $trace #${++diagnosticSequence}",
                attributes =
                    mapOf(
                        "playbackTrace" to trace,
                        "positionMs" to (positionUs / 1_000L).toString(),
                        "phase" to decision.phase.name,
                        "outputAllowed" to decision.outputAllowed.toString(),
                        "bufferedMs" to (readAhead.bufferedDurationUs / 1_000L).toString(),
                        "requiredMs" to (decision.requiredBufferedUs / 1_000L).toString(),
                        "targetMs" to (bufferPlan.targetAheadUs / 1_000L).toString(),
                        "waitMs" to (waitingUs / 1_000L).toString(),
                        "queueBytes" to readAhead.queuedBytes.toString(),
                        "memoryBudgetBytes" to readAhead.memoryBudgetBytes.toString(),
                        "queueBudgetBytes" to readAhead.queueBudgetBytes.toString(),
                        "plannedBudgetBytes" to bufferPlan.maximumBytes.toString(),
                        "queueSamples" to readAhead.queuedSamples.toString(),
                        "fillScheduled" to readAhead.fillScheduled.toString(),
                        "readElapsedMs" to readAhead.readElapsedMs.toString(),
                        "lastPacketAgeMs" to readAhead.lastPacketAgeMs.toString(),
                        "packetsRead" to readAhead.packetsRead.toString(),
                        "demuxThroughputBps" to readAhead.throughputBitsPerSecond.toString(),
                        "trackBufferedUs" to detailed.trackBufferedUs.toString(),
                        "pendingTrackCount" to inputQueue.pendingCount.toString(),
                        "endOfInput" to readAhead.endOfInput.toString(),
                        "atCapacity" to readAhead.atCapacity.toString(),
                        "generation" to readAhead.generation.toString(),
                        "softwareVideo" to softwareVideoActive.toString(),
                        "renderedFrames" to
                            if (softwareVideoActive) {
                                softwareVideoRenderer.snapshot().renderedFrameCount.toString()
                            } else {
                                "${gpuVideoOutput?.renderedFrameCount ?: videoOutputEpoch.renderedFrameCount}"
                            },
                        "droppedFrames" to droppedFrames.toString(),
                        "lastVideoMs" to (lastVideoUs / 1_000L).toString(),
                        "pendingVideoFrame" to
                            (pendingSoftwareVideoOutput != null || pendingVideoOutput != null).toString(),
                        "firstVideoFrameRendered" to firstVideoFrameRendered.toString(),
                    ),
            )
        }
        if (decision.outputAllowed) {
            bufferWaitMonitor.reset()
        } else if (sourceRemote && bufferWaitMonitor.stalled(nowNs)) {
            demuxReadAhead.cancelPendingRead()
            throw YPlaybackException(
                category = YPlaybackFailureCategory.Network,
                stage = YPlaybackFailureStage.Demux,
                safeDetail = "Enhanced buffer made no packet progress for 35 seconds",
                cause = java.net.SocketTimeoutException("Buffered source stopped progressing"),
            )
        }
        if (decision.outputAllowed && !outputActive) {
            val position = currentPositionUs()
            outputActive = true
            wallClock.start(position, System.nanoTime())
            if (audioRendererConfigured) playAudio()
        } else if (!decision.outputAllowed && outputActive) {
            suspendOutputForBuffering()
        }
        return decision.outputAllowed
    }

    private fun refreshAdaptiveBufferPlan(
        readAhead: YDemuxReadAheadSnapshot,
        force: Boolean = false,
    ) {
        val memoryBudgetBytes = playbackDemuxMemoryBudgetBytes(readAhead.memoryBudgetBytes)
        val budgetChanged = memoryBudgetBytes != bufferPlan.maximumBytes
        val budgetShrank = memoryBudgetBytes < bufferPlan.maximumBytes
        val stalledRead =
            readAhead.fillScheduled &&
                readAhead.readElapsedMs >= STALLED_BUFFER_READ_MS &&
                readAhead.lastPacketAgeMs >= STALLED_BUFFER_READ_MS &&
                readAhead.bufferedDurationUs < bufferPlan.resumePlaybackUs
        if (!sourceRemote || !force && !budgetChanged && readAhead.throughputBitsPerSecond <= 0L && !stalledRead) return
        val nowNs = System.nanoTime()
        if (!force && !budgetShrank && nowNs - lastBufferReplanNs < BUFFER_REPLAN_INTERVAL_NS) return
        lastBufferReplanNs = nowNs
        val next =
            YBufferController.plan(
                YBufferConditions(
                    remote = true,
                    mediaBitRateBitsPerSecond = openResult?.bitRateBitsPerSecond ?: 0L,
                    // A blocked remote read is a measured lack of progress, not an unknown rate.
                    measuredNetworkBitsPerSecond =
                        if (stalledRead) 0L else readAhead.throughputBitsPerSecond.takeIf { it > 0L },
                    preferredTargetAheadUs = preferredRemoteBufferTargetUs,
                    speed = speed,
                    memoryBudgetBytes = memoryBudgetBytes,
                ),
            )
        if (next == bufferPlan) return
        bufferPlan = next
        maxInputAheadUs = next.targetAheadUs
        bufferGate.updateThresholds(next)
        demuxReadAhead.configure(
            targetAheadUs = next.targetAheadUs,
            mediaBitRateBitsPerSecond = openResult?.bitRateBitsPerSecond,
            memoryBudgetBytes = next.maximumBytes,
        )
    }

    private fun suspendOutputForBuffering() {
        if (!outputActive) return
        val position = currentPositionUs()
        outputActive = false
        pauseAudio()
        wallClock.pause(position, System.nanoTime())
    }

    private fun pauseAtEnd() {
        // Keep the last position tied to output that really reached a sink. Inflating an early
        // transport EOF to the container's declared duration hid truncation from the adaptive
        // layer and made it auto-advance as if the episode completed normally.
        val renderedEndUs = maxOf(lastVideoUs, audioClockSnapshot()?.positionUs ?: 0L)
        val endUs =
            openResult
                ?.durationUs
                ?.takeIf { it > 0L }
                ?.let(renderedEndUs::coerceAtMost)
                ?: renderedEndUs
        playing = false
        outputActive = false
        pauseAudio()
        wallClock.pause(endUs, System.nanoTime())
    }

    private var audioDrainStartedNs: Long? = null

    private fun ended(): Boolean {
        // A failed source may never produce a first frame. Drain actual queues without waiting
        // for presentation/paused-preview evidence that cannot arrive from that failed input.
        val drained =
            if (deferredSourceFailure != null) {
                videoOutputEnded &&
                    (audioTrack == null || audioOutputEnded) &&
                    pendingVideoOutput == null &&
                    pendingSoftwareVideoOutput == null
            } else {
                decoderEnded()
            }
        if (!drained) {
            audioDrainStartedNs = null
            return false
        }
        if (!isAudioPassthrough() && audioTrack != null && audioRenderer.hasPendingPcm()) {
            val now = System.nanoTime()
            val started = audioDrainStartedNs ?: now.also { audioDrainStartedNs = it }
            if (now - started < 2_000_000_000L) return false
        }
        deferredSourceFailure?.let { failure ->
            deferredSourceFailure = null
            yPlaybackStage(
                category = sourceFailureCategory(),
                stage = YPlaybackFailureStage.Demux,
                safeDetail = "Enhanced compressed source failed after buffered output drained",
            ) { throw failure }
        }
        return true
    }

    private fun decoderEnded(): Boolean =
        if (!softwareVideoActive && plan?.renderPath == YRenderPath.SurfaceDirect) {
            surfaceCompletion.ended(
                decoderOutputEnded = videoOutputEnded,
                audioOutputEnded = audioTrack == null || audioOutputEnded,
                pausedPreviewPending = pausedPreview.resumePending,
            )
        } else {
            videoOutputEnded &&
                (audioTrack == null || audioOutputEnded) &&
                !pausedPreview.resumePending &&
                (gpuVideoOutput?.outputVerified ?: firstVideoFrameRendered)
        }

    private fun resetEndState() {
        audioStartupWatchdog.reset()
        audioDrainStartedNs = null
        videoEosGate.reset()
        surfaceCompletion.reset()
        inputQueue.advanceGeneration()
        inputEnded = false
        deferredSourceFailure = null
        videoInputEnded = false
        audioInputEnded = audioTrack == null
        videoOutputEnded = false
        audioOutputEnded = audioTrack == null
        softwareVideoDecodeEnded = false
        softwareRenderedFrameCountSeen = softwareVideoRenderer.snapshot().renderedFrameCount
        pendingVideoOutput = null
        pendingSoftwareVideoOutput = null
        seekPrerollVideoOutput = null
        lastAvSyncOffsetUs = null
    }

    private fun queueAudioSample(sample: YCompressedSample): YCodecQueueResult {
        if (!isAudioPassthrough()) {
            return try {
                yPlaybackStage(
                    category = YPlaybackFailureCategory.Decoder,
                    stage = YPlaybackFailureStage.AudioDecoderQueue,
                    safeDetail = "Enhanced audio access unit",
                ) {
                    if (softwareAudioActive) {
                        requireNotNull(softwareDecoder).queueAudio(sample).toCodecQueueResult()
                    } else {
                        audioDecoder.queueAccessUnit(
                            data = java.nio.ByteBuffer.wrap(sample.data),
                            presentationTimeUs = sample.presentationTimeUs,
                            flags = sample.toExtractorFlags(),
                        )
                    }
                }
            } catch (failure: YPlaybackException) {
                if (!recoverAudioDecoderFailure(failure)) throw failure
                // This packet was removed from demux read-ahead but not yet accepted by the
                // input pump. Retry it once in the owned software decoder before consuming it.
                queueAudioSample(sample)
            }
        }
        if (sample.presentationTimeUs >= seekAudioTargetUs) {
            try {
                val data = pendingEncodedAudioData ?: java.nio.ByteBuffer.wrap(sample.data)
                pendingEncodedAudioData = data
                val written =
                    yPlaybackStage(
                        category = YPlaybackFailureCategory.AudioSink,
                        stage = YPlaybackFailureStage.AudioRenderer,
                        safeDetail = "Enhanced encoded audio non-blocking write",
                    ) {
                        encodedAudioRenderer.writeNonBlocking(data, sample.presentationTimeUs)
                    }
                if (decodedAudioDrainProgress(written, data.remaining()) != YDecodedAudioDrainProgress.Complete) {
                    return YCodecQueueResult.TryAgain
                }
                pendingEncodedAudioData = null
            } catch (failure: Exception) {
                logPassthroughFallback("write", audioTrack?.audio, failure)
                pendingEncodedAudioData = null
                val position = currentPositionUs()
                rejectedPassthroughTracks += requireNotNull(audioTrack).id
                switchPassthroughToPcm(position, countFailure = true)
                return YCodecQueueResult.Queued
            }
            seekAudioTargetUs = 0L
        }
        return YCodecQueueResult.Queued
    }

    private fun releasePendingAudioOutput() {
        pendingAudioOutput.discard()
    }

    private fun queueSubtitleSample(
        sample: YCompressedSample,
        decodedResult: YSubtitleDecodeResult?,
    ) {
        val track =
            listOfNotNull(subtitleTrack, secondarySubtitleTrack).firstOrNull { it.id == sample.trackId } ?: return
        val format = track.subtitle?.format ?: return
        val cues = if (track.id == secondarySubtitleTrack?.id) secondarySubtitleCues else subtitleCues
        val positionUs = currentPositionUs()
        cues.prune(positionUs - SUBTITLE_HISTORY_US, positionUs)
        if (decodedResult != null) {
            cues.apply(decodedResult)
        } else if (format.textOverlaySupported) {
            sample.decodeTextCue(format)?.let(cues::add)
        }
        cues.prune(positionUs - SUBTITLE_HISTORY_US, positionUs)
    }

    private fun selectedTrackIds(): Set<YTrackId> =
        buildSet {
            sourceVideoTrack?.let { add(it.id) }
            audioTrack?.let { add(it.id) }
            subtitleTrack?.let { add(it.id) }
            secondarySubtitleTrack?.let { add(it.id) }
        }

    private fun isAudioPassthrough(): Boolean = audioTrack != null && audioOutputPath == YAudioOutputPath.Passthrough

    private fun configurePcmDecoder(
        track: YDemuxTrack,
        preferSoftware: Boolean,
    ): Boolean {
        audioStartupWatchdog.reset()
        val format = requireNotNull(track.audio)
        if (!preferSoftware) {
            try {
                audioDecoder.configure(AndroidMediaFormatFactory.audio(format))
                return false
            } catch (failure: Exception) {
                runCatching(audioDecoder::release)
                val software = softwareDecoderOrNull() ?: throw failure
                software.configureAudio(track.id)
                return true
            }
        }
        requireNotNull(softwareDecoderOrNull()).configureAudio(track.id)
        return true
    }

    /** Recover only the stalled audio path; live streams must not be reopened/seeked for this. */
    private fun recoverMissingAudioOutput(): Boolean {
        val eligible =
            playing &&
                firstVideoFrameRendered &&
                audioTrack != null &&
                !audioInputEnded &&
                !softwareAudioActive &&
                !isAudioPassthrough() &&
                !audioRendererConfigured
        if (!audioStartupWatchdog.shouldFallback(System.nanoTime(), eligible)) return false
        return switchHardwareAudioToSoftware(runtimeFailure = false)
    }

    private fun recoverAudioDecoderFailure(failure: YPlaybackException): Boolean {
        if (!canRecoverEnhancedAudioDecoder(
                failure = failure,
                softwareActive = softwareAudioActive,
                passthrough = isAudioPassthrough(),
                hasTrack = audioTrack != null,
            )
        ) {
            return false
        }
        return switchHardwareAudioToSoftware(runtimeFailure = true)
    }

    private fun switchHardwareAudioToSoftware(runtimeFailure: Boolean): Boolean {
        val software = softwareDecoderOrNull() ?: return false
        val track = requireNotNull(audioTrack)
        val positionUs = currentPositionUs()
        yPlaybackStage(
            category = YPlaybackFailureCategory.Decoder,
            stage = YPlaybackFailureStage.AudioDecoderConfigure,
            safeDetail = "Enhanced hardware audio decoder fallback",
        ) {
            software.configureAudio(track.id)
        }
        pendingAudioOutput.discard()
        runCatching(audioDecoder::release)
        softwareAudioActive = true
        audioFallbackCount++
        // Remaining queued packets may precede the picture. Keep the existing media timeline.
        seekAudioTargetUs = maxOf(seekAudioTargetUs, positionUs)
        AppLog.warning(
            category = "player.core2",
            event = if (runtimeFailure) "enhanced_audio_decoder_fallback" else "enhanced_audio_startup_fallback",
            message = "Hardware audio output unavailable; switched only audio to FFmpeg",
            attributes =
                mapOf(
                    "codec" to (track.audio?.codec?.name ?: "unknown"),
                    "positionMs" to (positionUs / 1_000L).toString(),
                ),
        )
        return true
    }

    /**
     * A refused passthrough sink is recoverable, so playback carries on as PCM. Diagnostics used to
     * show only the PCM path and a fallback count; the refusal itself is what explains the downgrade.
     */
    private fun logPassthroughFallback(
        stage: String,
        format: YAudioTrackFormat?,
        failure: Exception,
    ) {
        AppLog.warning(
            category = "player.core2",
            event = "enhanced_passthrough_pcm_fallback",
            message = "Enhanced audio passthrough failed; continuing as PCM",
            throwable = failure,
            attributes =
                mapOf(
                    "stage" to stage,
                    "codec" to (format?.codec?.name ?: "unknown"),
                    "channelCount" to (format?.channelCount?.toString() ?: "unknown"),
                    "sampleRate" to (format?.sampleRate?.toString() ?: "unknown"),
                ),
        )
    }

    private fun switchPassthroughToPcm(
        positionUs: Long,
        countFailure: Boolean,
    ) {
        val track = checkNotNull(audioTrack) { "PCM fallback requires an audio track" }
        pauseAudio()
        demuxReadAhead.pauseReadAhead()
        runCatching(encodedAudioRenderer::release)
        runCatching(audioRenderer::release)
        runCatching(audioDecoder::release)
        audioRendererConfigured = false
        softwareAudioActive =
            yPlaybackStage(
                category = YPlaybackFailureCategory.Decoder,
                stage = YPlaybackFailureStage.AudioDecoderConfigure,
                safeDetail = "Enhanced runtime PCM fallback configure",
            ) {
                configurePcmDecoder(track, preferSoftware = false)
            }
        audioOutputPath = YAudioOutputPath.DecodePcm
        if (countFailure) audioFallbackCount++
        captureAudioRoutingGeneration()
        seekToInternal(positionUs, tailRetry = false, resetVideoDecoder = false, selectedTracks = selectedTrackIds())
    }

    private fun handleAudioRoutingChange(): Boolean {
        val generation =
            if (isAudioPassthrough()) {
                encodedAudioRenderer.routingChangeGeneration
            } else {
                audioRenderer.routingChangeGeneration
            }
        if (generation == observedAudioRoutingGeneration) return false
        observedAudioRoutingGeneration = generation
        dualDolbyEvidence = dualDolbyEvidence.invalidate(YOutputEvidenceResetReason.AudioRouteChanged)
        val activeTrack = audioTrack ?: return false
        val format = activeTrack.audio ?: return false
        if (!isAudioPassthrough()) return true

        val capabilities = capabilityProvider.current()
        val nextPath =
            capabilities.audioOutputPath(
                YAudioRequirement(
                    codec = format.codec,
                    channelCount = format.channelCount,
                    sampleRate = format.sampleRate,
                ),
            )
        if (nextPath != YAudioOutputPath.Passthrough) {
            rejectedPassthroughTracks += activeTrack.id
            switchPassthroughToPcm(currentPositionUs(), countFailure = true)
        } else {
            encodedAudioRenderer.updateExactDolbyAtmosTransport(
                capabilities.hasExactDolbyAtmosPassthrough(format.codec),
            )
        }
        return true
    }

    private fun captureAudioRoutingGeneration() {
        observedAudioRoutingGeneration =
            if (isAudioPassthrough()) {
                encodedAudioRenderer.routingChangeGeneration
            } else {
                audioRenderer.routingChangeGeneration
            }
    }

    private fun softwareDecoderOrNull(): AndroidFfmpegSoftwareDecoderNode? {
        softwareDecoder?.let { return it.takeIf { node -> node.available } }
        val ffmpegDemuxer = demuxer as? AndroidFfmpegDemuxer ?: return null
        if (!ffmpegDemuxer.softwareDecodeAvailable) return null
        return AndroidFfmpegSoftwareDecoderNode(ffmpegDemuxer).also { softwareDecoder = it }
    }

    private fun sourceFailureCategory(): YPlaybackFailureCategory =
        if (sourceRemote) YPlaybackFailureCategory.Network else YPlaybackFailureCategory.Container

    private fun audioClockSnapshot(): YAudioClockSnapshot? =
        if (isAudioPassthrough()) encodedAudioRenderer.clockSnapshot() else audioRenderer.clockSnapshot()

    private fun attachVideoRenderEvidence() {
        renderedFrameRateSampler.reset()
        val generation = videoOutputEpoch.reset()
        firstVideoFrameRendered = false
        videoDecoder.setOnFrameRenderedListener { presentationTimeUs, realtimeNs ->
            if (!videoOutputEpoch.rendered(
                    generation,
                    presentationTimeUs,
                    realtimeNs,
                    frameIdentityIsolated = videoDecoder.frameTimestampIdentityIsolated,
                ) {
                    firstVideoFrameRendered = true
                }
            ) {
                return@setOnFrameRenderedListener
            }
            if (!runtimeRenderRecorded) {
                runtimeRenderRecorded = true
                runtimeCapabilityKey?.let { runtimeCapabilities?.recordRendered(it) }
            }
            val audioClock =
                if (videoOutputEpoch.recordRenderTime(generation, realtimeNs)) audioClockSnapshot() else null
            lastAvSyncOffsetUs =
                audioClock?.let { clock ->
                    YAvSync.offsetUs(
                        videoPresentationTimeUs = presentationTimeUs,
                        videoRenderedRealtimeNs = realtimeNs,
                        master = YClockSnapshot(clock.positionUs, clock.realtimeNs),
                        speed = speed,
                    )
                }
        }
    }

    private fun audioPresentationTimeNs(
        presentationTimeUs: Long,
        fallbackRealtimeNs: Long,
    ): Long =
        if (isAudioPassthrough()) {
            encodedAudioRenderer.presentationTimeNs(presentationTimeUs, fallbackRealtimeNs)
        } else {
            audioRenderer.presentationTimeNs(presentationTimeUs, fallbackRealtimeNs)
        }

    private fun playAudio() {
        if (isAudioPassthrough()) {
            encodedAudioRenderer.play()
        } else {
            audioRenderer.setSpeed(speed)
            audioRenderer.play()
        }
    }

    private fun pauseAudio() {
        if (isAudioPassthrough()) encodedAudioRenderer.pause() else audioRenderer.pause()
    }

    private fun flushAudio() {
        if (isAudioPassthrough()) encodedAudioRenderer.flush() else audioRenderer.flush()
    }

    private fun effectiveVideoTrack(
        source: YVideoTrackFormat,
        plan: YPlaybackPlan,
    ): YVideoTrackFormat = resolveEffectiveEnhancedVideoTrack(source, plan)
}

internal fun validateEnhancedDolbyVisionIdentity(
    required: Boolean,
    config: YDolbyVisionConfig?,
) {
    if (!required || config != null) return
    throw YPlaybackException(
        category = YPlaybackFailureCategory.Container,
        stage = YPlaybackFailureStage.Bitstream,
        safeDetail = "Enhanced demux did not expose a Dolby Vision configuration",
    )
}

private fun YCompressedSample.toExtractorFlags(): Int =
    when {
        YSampleFlag.Encrypted in flags -> 2
        YSampleFlag.Sync in flags -> 1
        else -> 0
    }

private fun Boolean.toCodecQueueResult(): YCodecQueueResult =
    if (this) YCodecQueueResult.Queued else YCodecQueueResult.TryAgain

private fun Context.yCoreDisplayPeakNits(): Float? =
    runCatching {
        val activeDisplay =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                display
            } else {
                getSystemService(WindowManager::class.java)?.defaultDisplay
            }
        activeDisplay
            ?.hdrCapabilities
            ?.desiredMaxLuminance
            ?.takeIf { it.isFinite() && it > 0f }
    }.getOrNull()

private const val DEFAULT_INPUT_AHEAD_US = 1_500_000L
private const val REBUFFER_OUTPUT_MARGIN_US = 750_000L
private const val MAX_VIDEO_SCHEDULE_AHEAD_US = 250_000L
private const val LATE_FRAME_DROP_NS = 100_000_000L
private const val LATE_FRAME_IMMEDIATE_NS = 50_000_000L
private const val SOFTWARE_RENDER_EARLY_TOLERANCE_NS = 2_000_000L
private const val SUBTITLE_HISTORY_US = 60_000_000L
private const val SUBTITLE_TRACK_SELECTION_TIMEOUT_MS = 12_000L
private const val REMOTE_SEEK_CONTROL_TIMEOUT_MS = 12_000L
private const val STALLED_BUFFER_READ_MS = 2_000L
private const val BUFFER_REPLAN_INTERVAL_NS = 2_000_000_000L
private const val FFMPEG_SOFTWARE_VIDEO_NAME = "FFmpeg software video"
private const val FFMPEG_SOFTWARE_AUDIO_NAME = "FFmpeg software audio"
private const val ENHANCED_VIDEO_FORMAT_DETAIL = "Enhanced video codec configuration"

/** Bounds the startup wait for a keyframe's parameter sets; the decoder starts csd-less after it. */
private const val FIRST_VIDEO_SAMPLE_WAIT_NS = 2_000_000_000L
private const val FIRST_VIDEO_SAMPLE_POLL_MS = 10L
