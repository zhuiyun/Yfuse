package com.yfuse.core2.legacy

import com.yfuse.core.model.PlaybackChapter
import com.yfuse.core.model.namedPlaybackChapters
import com.yfuse.core.playback.AudioEnhancementMode
import com.yfuse.core.playback.PlaybackDiscMenuCommand
import com.yfuse.core.playback.PlaybackFailureKind
import com.yfuse.core2.api.YChapter
import com.yfuse.core2.api.YPlaybackFailureCategory
import com.yfuse.core2.api.YPlaybackPhase
import com.yfuse.core2.api.YPlayer
import com.yfuse.core2.api.YPlayerState
import com.yfuse.core2.api.YTrack
import com.yfuse.core2.api.YTrackType
import com.yfuse.feature.player.EngineTrack
import com.yfuse.feature.player.PlaybackAudioOutputMode
import com.yfuse.feature.player.PlaybackDiagnostics
import com.yfuse.feature.player.PlaybackDynamicRangeOutputMode
import com.yfuse.feature.player.PlaybackOutputEvidence
import com.yfuse.feature.player.PlaybackRenderEvidence
import com.yfuse.feature.player.PlaybackState
import com.yfuse.feature.player.PlaybackVideoRenderApi
import com.yfuse.feature.player.VideoEngine
import kotlinx.coroutines.ExperimentalForInheritanceCoroutinesApi
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.StateFlow
import kotlin.concurrent.Volatile

/**
 * Temporary reverse bridge used while PlayerRoot presentation still speaks [VideoEngine].
 *
 * YCore players expose their real route and output evidence through today's UI. The
 * adapter owns no playback policy and no renderer; it only translates the stable product contract
 * into the legacy presentation contract. Remove it after the remaining UI and backend-specific
 * queue surfaces consume [YPlayer] directly.
 */
internal class YPlayerVideoEngineAdapter(
    val player: YPlayer,
) : VideoEngine {
    override val state: StateFlow<PlaybackState> = player.asPlaybackStateFlow()

    override val playbackRequested: Boolean get() = player.playbackRequested

    override fun play() = player.play()

    override fun pause() = player.pause()

    override fun prepareForHandover() {
        player.pause()
        // Detach before Compose creates the replacement so the outgoing codec cannot retain an old
        // frame or keep an AudioTrack/video Surface active beside the next backend.
        player.setVideoOutput(null)
    }

    override fun seekTo(positionMs: Long) = player.seekTo(positionMs)

    override fun setSpeed(speed: Float) = player.setSpeed(speed)

    override val supportsAudioDelay: Boolean get() = player.supportsAudioDelay

    override fun setAudioDelayMs(delayMs: Long): Boolean = player.setAudioDelayMs(delayMs)

    override val supportsAudioEnhancement: Boolean get() = player.supportsAudioEffects

    override fun setAudioEnhancement(mode: AudioEnhancementMode): Boolean = player.setAudioEffect(mode.toYAudioEffect())

    override fun selectAudioTrack(id: String) = player.selectTrack(YTrackType.Audio, id)

    override fun selectSubtitleTrack(id: String) = player.selectTrack(YTrackType.Subtitle, id)

    override val supportsSecondarySubtitleTrack: Boolean get() = player.supportsSecondarySubtitleTrack

    override fun selectSecondarySubtitleTrack(id: String): Boolean = player.selectSecondarySubtitleTrack(id)

    override val supportsSecondarySubtitleOffset: Boolean get() = player.supportsSecondarySubtitleOffset

    override fun setSecondarySubtitleOffsetMs(offsetMs: Long): Boolean = player.setSecondarySubtitleOffsetMs(offsetMs)

    // Core2Surface presents and styles subtitles above the direct video Surface. Capability
    // changes stay in that presentation layer and never select a different playback engine.
    override val supportsSubtitleOffset: Boolean = true

    override val supportsSubtitleScale: Boolean = true

    override val supportsSubtitleBrightness: Boolean = true

    override val supportsSubtitlePosition: Boolean = true

    override val supportsSubtitleAppearance: Boolean = true

    private val nativeSubtitles = player as? YNativeSubtitleStyleTarget

    @Volatile
    private var nativeSubtitleStyle = YNativeSubtitleStyle()

    private fun styleNativeSubtitles(change: (YNativeSubtitleStyle) -> YNativeSubtitleStyle): Boolean {
        val target = nativeSubtitles ?: return true
        val next = change(nativeSubtitleStyle)
        nativeSubtitleStyle = next
        return target.setNativeSubtitleStyle(next)
    }

    override fun setSubtitleOffsetMs(offsetMs: Long): Boolean = styleNativeSubtitles { it.copy(offsetMs = offsetMs) }

    override fun setSubtitleScale(scale: Float): Boolean = styleNativeSubtitles { it.copy(scale = scale) }

    // The player screen folds brightness into the appearance it sends whenever appearance is
    // supported, which it always is here; a separate brightness has nothing left to carry.
    override fun setSubtitleBrightness(brightness: Float): Boolean = true

    override fun setSubtitlePosition(position: Float): Boolean = styleNativeSubtitles { it.copy(position = position) }

    override fun setSubtitleAppearance(appearance: com.yfuse.feature.player.SubtitleAppearance): Boolean =
        styleNativeSubtitles { it.copy(appearance = appearance) }

    override fun selectItem(index: Int) = player.selectItem(index)

    override fun setPauseAtEndOfCurrentItem(enabled: Boolean) = player.setPauseAtEndOfCurrentItem(enabled)

    override fun setVideoSuspended(suspended: Boolean) = player.setVideoSuspended(suspended)

    override val videoOutputSuspended: Boolean get() = player.videoOutputSuspended

    override val supportsBackgroundAudio: Boolean get() = player.supportsBackgroundAudio

    override fun selectDiscTitle(index: Int): Boolean = player.selectDiscTitle(index)

    override fun selectDiscChapter(index: Int): Boolean = player.selectDiscChapter(index)

    override fun selectDiscAngle(index: Int): Boolean = player.selectDiscAngle(index)

    override fun sendDiscMenuCommand(command: PlaybackDiscMenuCommand): Boolean = player.sendDiscMenuCommand(command)

    override fun currentPositionMs(): Long = player.currentPositionMs()

    override fun retry() = player.retry()

    override fun release() = player.release()
}

/** Returns the product player without wrapping a Core2 player back through the Legacy contract. */
internal fun VideoEngine.asYPlayer(): YPlayer =
    if (this is YPlayerVideoEngineAdapter) {
        player
    } else {
        VideoEngineYPlayerAdapter(this)
    }

/**
 * Product presentation bridge used while YPlayerState intentionally omits Legacy-only extensions.
 * Legacy keeps its full state object; native Core2 state is translated once at the UI boundary.
 */
internal fun YPlayer.asPlaybackStateFlow(): StateFlow<PlaybackState> =
    if (this is VideoEngineYPlayerAdapter) {
        presentationState
    } else {
        ReverseMappedStateFlow(state, LegacyPlaybackStateMapper()::map)
    }

@OptIn(ExperimentalForInheritanceCoroutinesApi::class)
private class ReverseMappedStateFlow<Source, Target>(
    private val source: StateFlow<Source>,
    private val transform: (Source) -> Target,
) : StateFlow<Target> {
    private data class Mapping<S, T>(
        val source: S,
        val target: T,
    )

    private val mappingLock = Any()
    private var mapping: Mapping<Source, Target>? = null

    private fun mapped(value: Source): Target =
        synchronized(mappingLock) {
            mapping?.takeIf { it.source == value }?.let { return@synchronized it.target }
            transform(value).also { mapping = Mapping(value, it) }
        }

    override val value: Target get() = mapped(source.value)

    override val replayCache: List<Target> get() = listOf(value)

    override suspend fun collect(collector: FlowCollector<Target>): Nothing =
        source.collect { value ->
            collector.emit(mapped(value))
        }
}

private class LegacyPlaybackStateMapper {
    private var audioSource: List<YTrack>? = null
    private var subtitleSource: List<YTrack>? = null
    private var chapterSource: Pair<List<YChapter>, Long>? = null
    private var audio: List<EngineTrack> = emptyList()
    private var subtitles: List<EngineTrack> = emptyList()
    private var chapters: List<PlaybackChapter> = emptyList()

    fun map(state: YPlayerState): PlaybackState {
        if (audioSource != state.audioTracks) {
            audioSource = state.audioTracks
            audio = state.audioTracks.map(YTrack::toEngineTrack)
        }
        if (subtitleSource != state.subtitleTracks) {
            subtitleSource = state.subtitleTracks
            subtitles = state.subtitleTracks.map(YTrack::toEngineTrack)
        }
        // Position ticks keep the same list, so the progress bar is not handed a new one each time.
        val chapterKey = state.chapters to state.durationMs
        if (chapterSource != chapterKey) {
            chapterSource = chapterKey
            chapters =
                namedPlaybackChapters(
                    state.chapters.asSequence().map { it.startMs to it.title },
                    runtimeMs = state.durationMs.takeIf { it > 0L },
                )
        }
        return state.toLegacyPlaybackState(audio, subtitles, chapters)
    }
}

private fun YPlayerState.toLegacyPlaybackState(
    audio: List<EngineTrack>,
    subtitles: List<EngineTrack>,
    chapters: List<PlaybackChapter>,
): PlaybackState =
    PlaybackState(
        playing = playing,
        buffering = buffering,
        positionMs = positionMs,
        durationMs = durationMs,
        bufferedPositionMs = bufferedPositionMs,
        bufferSnapshot = bufferSnapshot,
        speed = speed,
        videoHeight = diagnostics.videoHeight,
        currentIndex = currentIndex,
        itemCount = itemCount,
        audioTracks = audio,
        subtitleTracks = subtitles,
        secondarySubtitleTrackId = secondarySubtitleTrackId,
        secondarySubtitleOffsetMs = secondarySubtitleOffsetMs,
        discNavigation = discNavigation,
        chapters = chapters,
        error = error,
        errorKind = errorCategory?.toLegacyFailureKind(),
        ended = phase == YPlaybackPhase.Ended,
        fallbacksExhausted = phase == YPlaybackPhase.Failed,
        automaticFallbackBlocked =
            errorCategory == YPlaybackFailureCategory.Authorization ||
                errorCategory == YPlaybackFailureCategory.Drm,
        diagnostics =
            PlaybackDiagnostics(
                engine = "YCore 2.0",
                decoder = diagnostics.decoder.ifBlank { "等待解码器" },
                videoCodec = diagnostics.videoCodec.ifBlank { "未知" },
                playMethod = diagnostics.route.name,
                videoWidth = diagnostics.videoWidth,
                dynamicRange = diagnostics.dynamicRange,
                audioFormat = diagnostics.audioCodec,
                videoOutput = diagnostics.videoOutput.ifBlank { "等待首帧" },
                audioOutput = diagnostics.audioOutput.ifBlank { "等待音频输出" },
                videoReadiness =
                    PlaybackRenderEvidence.readiness(
                        verified = diagnostics.videoOutputVerified,
                        released = phase == YPlaybackPhase.Idle,
                    ),
                audioReadiness =
                    PlaybackRenderEvidence.readiness(
                        verified = diagnostics.audioOutputVerified,
                        released = phase == YPlaybackPhase.Idle,
                    ),
                dolbyVisionOutput = diagnostics.dolbyVisionOutput,
                dolbyVisionRpuApplied = diagnostics.dolbyVisionRpuApplied,
                dolbyVisionEnhancementLayerComposed = diagnostics.dolbyVisionFelComposed,
                immersiveAudioCarrierOutput = diagnostics.immersiveAudioCarrierOutput,
                dolbyAtmosSourceDetected = diagnostics.dolbyAtmosSourceDetected,
                dolbyAtmosOutputMode = diagnostics.dolbyAtmosOutputMode,
                audioOutputRoute = diagnostics.audioOutputRoute,
                audioOutputRouteVerified = diagnostics.audioOutputRouteVerified,
                dolbyAtmosOutput = diagnostics.dolbyAtmosOutput,
                spatialAudioOutput = diagnostics.spatialAudioOutput,
                headTrackingAvailable = diagnostics.headTrackingAvailable,
                avSyncOffsetMs = diagnostics.avSyncOffsetMs,
                avSyncMeasurement = diagnostics.avSyncMeasurement,
                plannedRenderPath = diagnostics.renderer,
                planningReason = diagnostics.reason,
                mediaProbe = diagnostics.demuxer,
                bitrateBitsPerSecond = diagnostics.bitrateBitsPerSecond,
                frameRate = diagnostics.frameRate,
                renderedFrameRate = diagnostics.renderedFrameRate,
                droppedFrames = diagnostics.droppedFrames,
                bufferedDurationMs = (bufferedPositionMs - positionMs).coerceAtLeast(0L),
                bufferEvents = diagnostics.bufferEvents,
                rebufferDurationMs = diagnostics.rebufferDurationMs,
                longestRebufferMs = diagnostics.longestRebufferMs,
                sourceQueueBytes = diagnostics.sourceQueueBytes,
                sourceBufferedMs = diagnostics.sourceBufferedMs,
                sourceStarvationCount = diagnostics.sourceStarvationCount,
                networkBitsPerSecond = diagnostics.networkBitsPerSecond,
                outputEvidence = diagnostics.toPlaybackOutputEvidence(phase),
                outputEvidenceGeneration = diagnostics.outputEvidenceGeneration,
                outputEvidenceResetReason = diagnostics.outputEvidenceResetReason.name,
            ),
    )

internal fun com.yfuse.core2.api.YPlayerDiagnostics.toPlaybackOutputEvidence(
    phase: YPlaybackPhase,
): PlaybackOutputEvidence {
    val released = phase == YPlaybackPhase.Idle
    val videoReadiness = PlaybackRenderEvidence.readiness(videoOutputVerified, released)
    val audioReadiness = PlaybackRenderEvidence.readiness(audioOutputVerified, released)
    val rendered = videoOutputVerified && !released
    val decoderParts = decoder.split(" + ", limit = 2)
    val videoTrackKnown =
        videoCodec.isNotBlank() || videoWidth > 0 || videoHeight > 0 || videoOutputVerified
    val audioTrackKnown = audioCodec.isNotBlank() || audioOutputVerified
    return PlaybackOutputEvidence(
        sessionRevision = if (phase == YPlaybackPhase.Idle) 0L else outputEvidenceGeneration.coerceAtLeast(1L),
        videoReadiness = videoReadiness,
        audioReadiness = audioReadiness,
        videoConfidence = PlaybackRenderEvidence.confidence(videoOutputVerified),
        audioConfidence = PlaybackRenderEvidence.confidence(audioOutputVerified),
        // Prefer typed identities. A single legacy label with both tracks present is
        // ambiguous: audio may have started before the video Surface was attached.
        videoDecoder =
            videoDecoderName.ifBlank {
                when {
                    !videoTrackKnown -> ""
                    decoderParts.size > 1 || !audioTrackKnown -> decoderParts.firstOrNull().orEmpty()
                    else -> ""
                }
            },
        audioDecoder =
            audioDecoderName.ifBlank {
                when {
                    !audioTrackKnown -> ""
                    decoderParts.size > 1 -> decoderParts[1]
                    !videoTrackKnown -> decoderParts.firstOrNull().orEmpty()
                    else -> ""
                }
            },
        inputDynamicRange = dynamicRange,
        outputDynamicRange =
            when {
                !rendered -> ""
                dolbyVisionOutput -> "DolbyVision"
                dolbyBaseHdr10 -> "HDR10"
                dolbyToneMappedToSdr -> "SDR"
                convertedP7To81 ||
                    dynamicRange.startsWith("DolbyVision", ignoreCase = true) ||
                    dynamicRange.startsWith("Dolby Vision", ignoreCase = true) -> ""
                else -> dynamicRange
            },
        dynamicRangeOutputMode =
            when {
                !rendered -> PlaybackDynamicRangeOutputMode.Unknown
                dolbyVisionOutput -> PlaybackDynamicRangeOutputMode.DolbyVisionMediaCodec
                dolbyBaseHdr10 -> PlaybackDynamicRangeOutputMode.Hdr10BaseLayer
                dolbyToneMappedToSdr -> PlaybackDynamicRangeOutputMode.HdrToSdrToneMapped
                else -> PlaybackDynamicRangeOutputMode.Unknown
            },
        convertedP7To81 = rendered && dolbyVisionOutput && convertedP7To81,
        dolbyVisionRpuRendered = rendered && dolbyVisionRpuApplied,
        dolbyVisionFelComposed = rendered && !convertedP7To81 && dolbyVisionFelComposed,
        renderApi =
            when (route) {
                com.yfuse.core2.api.YPlaybackRoute.NativeDirect,
                com.yfuse.core2.api.YPlaybackRoute.NativeEnhanced,
                com.yfuse.core2.api.YPlaybackRoute.NativeTunnel,
                -> PlaybackVideoRenderApi.MediaCodecSurface
                com.yfuse.core2.api.YPlaybackRoute.GpuEnhanced -> PlaybackVideoRenderApi.Vulkan
                else -> PlaybackVideoRenderApi.Unknown
            },
        audioMode =
            when {
                !audioOutputVerified -> PlaybackAudioOutputMode.Unknown
                route == com.yfuse.core2.api.YPlaybackRoute.NativeTunnel -> PlaybackAudioOutputMode.Tunnel
                dolbyAtmosOutputMode.encodedPassthrough -> PlaybackAudioOutputMode.Passthrough
                else -> PlaybackAudioOutputMode.Pcm
            },
        tunneledPlayback = route == com.yfuse.core2.api.YPlaybackRoute.NativeTunnel,
        codecResetCount = codecResetCount,
        audioUnderrunCount = audioUnderrunCount,
        droppedFramesMeasured = droppedFramesMeasured,
        avSyncMeasured = avSyncMeasured,
        rendererDetail = renderer,
    )
}

private fun YTrack.toEngineTrack(): EngineTrack =
    EngineTrack(
        id = id,
        label = label,
        language = language,
        selected = selected,
        codec = codec,
    )

private fun YPlaybackFailureCategory.toLegacyFailureKind(): PlaybackFailureKind =
    when (this) {
        YPlaybackFailureCategory.Authorization -> PlaybackFailureKind.Authorization
        YPlaybackFailureCategory.Drm -> PlaybackFailureKind.Drm
        YPlaybackFailureCategory.Network -> PlaybackFailureKind.Network
        YPlaybackFailureCategory.Container -> PlaybackFailureKind.Container
        YPlaybackFailureCategory.SeekTimeout -> PlaybackFailureKind.SeekTimeout
        YPlaybackFailureCategory.Decoder -> PlaybackFailureKind.Decoder
        YPlaybackFailureCategory.Renderer -> PlaybackFailureKind.Renderer
        YPlaybackFailureCategory.AudioSink -> PlaybackFailureKind.AudioSink
        YPlaybackFailureCategory.Unknown -> PlaybackFailureKind.Unknown
    }
