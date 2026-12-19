package com.yfuse.core2.strategy

import com.yfuse.core2.api.YPlaybackRoute
import com.yfuse.core2.capability.YAudioOutputPath
import com.yfuse.core2.capability.YAudioRequirement
import com.yfuse.core2.capability.YContainer
import com.yfuse.core2.capability.YDeviceCapabilities
import com.yfuse.core2.capability.YHdrType
import com.yfuse.core2.capability.YVideoCodec
import com.yfuse.core2.capability.YVideoDecoderCapability
import com.yfuse.core2.capability.YVideoRequirement
import com.yfuse.core2.hdr.YHdrRouteDecision
import com.yfuse.core2.hdr.YHdrRouter

enum class YDemuxPath {
    Platform,
    Enhanced,
    Software,
}

enum class YDecodePath {
    Hardware,
    PlatformSoftware,
    Software,
}

enum class YRenderPath {
    Tunnel,
    SurfaceDirect,
    Gpu,
}

/** User intent translated at the product/Core2 boundary. */
enum class YDecoderPreference {
    HardwarePreferred,
    Software,
    Automatic,
}

/** Product playback policy that must remain visible to Core2's own route planner. */
enum class YOptimizationPreference {
    Balanced,
    PowerSaver,
    Quality,
    Compatibility,
}

enum class YP7Preference {
    Automatic,
    Profile81,
    Hdr10,
}

data class YPlaybackRequest(
    val container: YContainer,
    val video: YVideoRequirement,
    val audio: YAudioRequirement? = null,
    /**
     * The media has no video track at all - music, audiobooks, audio-only versions.
     *
     * [video] carries a neutral placeholder in that case and is never consulted: the whole video
     * decision tree (decoder selection, HDR routing, tunnel eligibility) has nothing to decide.
     */
    val audioOnly: Boolean = false,
    val platformDemuxSupported: Boolean,
    val enhancedDemuxSupported: Boolean = true,
    /** HDR-compatible base layer, e.g. HDR10 for Dolby Vision Profile 8.1. */
    val fallbackHdrType: YHdrType? = null,
    val preferTunnel: Boolean = true,
    val allowAudioPassthrough: Boolean = true,
    val decoderPreference: YDecoderPreference = YDecoderPreference.Automatic,
    val optimizationPreference: YOptimizationPreference = YOptimizationPreference.Balanced,
    /**
     * True only when the platform demuxer exposed the audio track represented by [audio].
     *
     * An enhanced probe may refine a successful platform video probe. If MediaExtractor missed the
     * audio track, video can still be platform-capable while the executable A/V graph must remain on
     * the enhanced demuxer so the audio track is not silently discarded.
     */
    val platformAudioDemuxSupported: Boolean = platformDemuxSupported,
    /**
     * True when the server's stream list contains at least one audio track.
     *
     * A platform probe that found video but no audio is then a demuxer that hid the track, not
     * a video-only file: NativeDirect would open the container and refuse it at Demux anyway, so
     * the planner keeps such media on the enhanced demuxer from the start.
     */
    val sourceDeclaresAudio: Boolean = false,
    val p7Preference: YP7Preference = YP7Preference.Automatic,
)

data class YPlaybackPlan(
    val route: YPlaybackRoute,
    val demuxPath: YDemuxPath,
    val decodePath: YDecodePath,
    val renderPath: YRenderPath,
    val outputHdrType: YHdrType,
    /** Dynamic range entering the selected decoder/render pipeline before output conversion. */
    val inputHdrType: YHdrType = outputHdrType,
    val decoderName: String? = null,
    val nativeAudio: Boolean = true,
    val audioPath: YAudioOutputPath = YAudioOutputPath.DecodePcm,
    val softwareAudioDecode: Boolean = false,
    val softwareVideoToneMap: Boolean = false,
    /** True when the original HDR representation cannot be used and a compatible base is selected. */
    val usesHdrFallback: Boolean = false,
    /** True when Profile 7 MEL/FEL is converted in-band into single-layer Profile 8.1 DV. */
    val convertsDolbyProfile7To8: Boolean = false,
    val reason: String,
)

fun interface YPlaybackStrategy {
    fun plan(
        request: YPlaybackRequest,
        capabilities: YDeviceCapabilities,
    ): YPlaybackPlan
}

/**
 * Core2's deterministic route planner.
 *
 * Policy order is intentionally hardware-first: keep the compressed stream in the platform
 * hardware path whenever possible; use enhanced demux only to make the bitstream acceptable to
 * that path; use GPU processing only when native display output cannot satisfy the requested
 * dynamic range; software decoding is the terminal compatibility fallback.
 */
class DefaultYPlaybackStrategy : YPlaybackStrategy {
    override fun plan(
        request: YPlaybackRequest,
        capabilities: YDeviceCapabilities,
    ): YPlaybackPlan {
        if (request.audioOnly) return planAudioOnly(request, capabilities)
        val demuxPath = selectDemuxPath(request)

        // DRM/secure video cannot leave the protected platform decoder path. In that one case the
        // user's software preference is safely overridden instead of creating an impossible route.
        val forceSoftware =
            request.decoderPreference == YDecoderPreference.Software &&
                !request.video.secureDecodeRequired
        val effectiveDecoderPreference =
            if (
                request.video.secureDecodeRequired &&
                request.decoderPreference == YDecoderPreference.Software
            ) {
                YDecoderPreference.HardwarePreferred
            } else {
                request.decoderPreference
            }
        val originalDecoder =
            if (forceSoftware) {
                null
            } else {
                capabilities.preferredDecoder(request.video, effectiveDecoderPreference)
            }
        val fallbackRequirement =
            request.fallbackHdrType
                ?.takeIf { it != request.video.hdrType }
                ?.let {
                    request.video.copy(
                        hdrType = it,
                        dolbyVisionProfile = null,
                    )
                }
        val fallbackDecoder =
            if (forceSoftware) {
                null
            } else {
                fallbackRequirement?.let { capabilities.preferredDecoder(it, effectiveDecoderPreference) }
            }
        val fallbackNativeOutput =
            fallbackDecoder != null &&
                capabilities.supportsDisplayHdr(requireNotNull(fallbackRequirement).hdrType)
        val profile7To8Requirement = request.profile81Requirement(capabilities, forceSoftware, originalDecoder)
        val profile7To8Decoder =
            profile7To8Requirement?.let { capabilities.preferredDecoder(it, effectiveDecoderPreference) }
        val preferHdr10Base =
            profile7To8Decoder != null &&
                !request.video.secureDecodeRequired &&
                fallbackRequirement?.hdrType == YHdrType.Hdr10 &&
                fallbackDecoder?.hardwareAccelerated == true &&
                fallbackNativeOutput &&
                when (request.p7Preference) {
                    YP7Preference.Automatic ->
                        request.optimizationPreference == YOptimizationPreference.Compatibility ||
                            profile7To8Decoder.preferHdr10ToConvertedProfile7
                    YP7Preference.Profile81 -> false
                    YP7Preference.Hdr10 -> true
                }
        val convertsDolbyProfile7To8 = profile7To8Decoder != null && !preferHdr10Base
        val originalNativeOutput =
            (originalDecoder != null || convertsDolbyProfile7To8) &&
                capabilities.supportsDisplayHdr(request.video.hdrType)
        val usesHdrFallback =
            when {
                originalNativeOutput -> false
                request.optimizationPreference == YOptimizationPreference.Quality &&
                    originalDecoder != null -> false
                fallbackNativeOutput -> true
                request.video.dolbyVisionProfile == 7 && fallbackDecoder != null -> true
                originalDecoder != null -> false
                fallbackDecoder != null -> true
                else -> false
            }
        val selectedRequirement =
            when {
                convertsDolbyProfile7To8 -> profile7To8Requirement
                usesHdrFallback -> fallbackRequirement
                originalDecoder != null -> request.video
                fallbackDecoder != null -> fallbackRequirement
                else -> null
            }
        val selectedDecoder =
            when {
                convertsDolbyProfile7To8 -> profile7To8Decoder
                usesHdrFallback -> fallbackDecoder
                else -> originalDecoder ?: fallbackDecoder
            }
        val effectiveDemuxPath =
            if (convertsDolbyProfile7To8 || preferHdr10Base) {
                // Both transformations operate on compressed packets in the enhanced demuxer.
                YDemuxPath.Enhanced
            } else {
                demuxPath
            }
        val decodePath =
            if (selectedDecoder?.hardwareAccelerated == false) {
                YDecodePath.PlatformSoftware
            } else {
                YDecodePath.Hardware
            }
        val audioCapabilities =
            if (request.allowAudioPassthrough) {
                capabilities
            } else {
                capabilities.copy(audioPassthrough = emptySet())
            }
        val audioPath = audioCapabilities.audioOutputPath(request.audio)
        val nativeAudio = request.audio == null || audioPath != YAudioOutputPath.None

        if (
            effectiveDemuxPath != null &&
            selectedDecoder != null &&
            selectedRequirement != null &&
            nativeAudio
        ) {
            val hdrRoute = YHdrRouter.decide(selectedRequirement.hdrType, capabilities)
            val displayCanPresent = hdrRoute is YHdrRouteDecision.Native
            val renderPath =
                when {
                    !displayCanPresent -> YRenderPath.Gpu
                    effectiveDemuxPath == YDemuxPath.Platform &&
                        selectedDecoder.hardwareAccelerated &&
                        canUseNativeTunnel(request, capabilities, selectedDecoder) -> YRenderPath.Tunnel
                    else -> YRenderPath.SurfaceDirect
                }
            val route =
                when {
                    renderPath == YRenderPath.Gpu -> YPlaybackRoute.GpuEnhanced
                    effectiveDemuxPath == YDemuxPath.Enhanced -> YPlaybackRoute.NativeEnhanced
                    renderPath == YRenderPath.Tunnel -> YPlaybackRoute.NativeTunnel
                    else -> YPlaybackRoute.NativeDirect
                }
            val outputHdr =
                when (hdrRoute) {
                    is YHdrRouteDecision.Native -> hdrRoute.outputType
                    is YHdrRouteDecision.GpuToneMap -> hdrRoute.outputType
                }
            return YPlaybackPlan(
                route = route,
                demuxPath = effectiveDemuxPath,
                decodePath = decodePath,
                renderPath = renderPath,
                inputHdrType = selectedRequirement.hdrType,
                outputHdrType = outputHdr,
                decoderName = selectedDecoder.name,
                nativeAudio = true,
                audioPath = audioPath,
                usesHdrFallback = usesHdrFallback,
                convertsDolbyProfile7To8 = convertsDolbyProfile7To8,
                reason =
                    when {
                        convertsDolbyProfile7To8 ->
                            "Convert Dolby Vision Profile 7 in-band to single-layer Profile 8.1 for native Dolby output"
                        usesHdrFallback ->
                            "Original HDR path unsupported; use compatible ${selectedRequirement.hdrType} base layer"
                        !selectedDecoder.hardwareAccelerated ->
                            "No hardware decoder is available; use the platform software codec under YCore scheduling"
                        effectiveDemuxPath == YDemuxPath.Enhanced ->
                            "Platform extractor is insufficient; normalize compressed samples then keep hardware decode"
                        renderPath == YRenderPath.Tunnel ->
                            "Platform demux, tunneled hardware video and HW_AV_SYNC audio are available"
                        renderPath == YRenderPath.Gpu ->
                            "Hardware decode is available but the display cannot present ${selectedRequirement.hdrType}; tone-map through GPU"
                        else ->
                            "Use platform/native hardware decode with direct Surface presentation"
                    },
            )
        }

        planHardwareVideoWithSoftwareAudio(
            request = request,
            capabilities = capabilities,
            selectedDecoder = selectedDecoder,
            selectedRequirement = selectedRequirement,
            usesHdrFallback = usesHdrFallback,
            convertsDolbyProfile7To8 = convertsDolbyProfile7To8,
            nativeAudio = nativeAudio,
        )?.let { return it }

        return planSoftwareFallback(
            request,
            capabilities,
            selectedDecoder,
            selectedRequirement,
            usesHdrFallback,
            nativeAudio,
        )
    }

    private fun selectDemuxPath(request: YPlaybackRequest): YDemuxPath? {
        val platformDemuxCoversSelectedAudio =
            if (request.audio == null) !request.sourceDeclaresAudio else request.platformAudioDemuxSupported
        return when {
            request.optimizationPreference == YOptimizationPreference.Compatibility &&
                request.enhancedDemuxSupported -> YDemuxPath.Enhanced
            request.platformDemuxSupported && platformDemuxCoversSelectedAudio -> YDemuxPath.Platform
            request.enhancedDemuxSupported -> YDemuxPath.Enhanced
            else -> null
        }
    }

    private fun planSoftwareFallback(
        request: YPlaybackRequest,
        capabilities: YDeviceCapabilities,
        selectedDecoder: YVideoDecoderCapability?,
        selectedRequirement: YVideoRequirement?,
        usesHdrFallback: Boolean,
        nativeAudio: Boolean,
    ): YPlaybackPlan {
        val fallbackHdrType = selectedRequirement?.hdrType ?: request.video.hdrType
        val displayCanPresentFallback = capabilities.supportsDisplayHdr(fallbackHdrType)
        val softwareVideo = selectedDecoder == null || !displayCanPresentFallback
        val softwareVideoToneMap =
            softwareVideo &&
                request.enhancedDemuxSupported &&
                !request.video.secureDecodeRequired &&
                fallbackHdrType.supportsOwnedSoftwareToneMap()
        return YPlaybackPlan(
            route = YPlaybackRoute.SoftwareFallback,
            demuxPath = if (request.enhancedDemuxSupported) YDemuxPath.Enhanced else YDemuxPath.Software,
            decodePath =
                when {
                    softwareVideo -> YDecodePath.Software
                    selectedDecoder?.hardwareAccelerated == true -> YDecodePath.Hardware
                    else -> YDecodePath.PlatformSoftware
                },
            renderPath = if (softwareVideo) YRenderPath.Gpu else YRenderPath.SurfaceDirect,
            inputHdrType = fallbackHdrType,
            outputHdrType =
                if (softwareVideo) YHdrType.Sdr else fallbackHdrType,
            decoderName = selectedDecoder?.name?.takeUnless { softwareVideo },
            nativeAudio = request.audio == null || request.enhancedDemuxSupported,
            audioPath = if (request.audio == null) YAudioOutputPath.None else YAudioOutputPath.DecodePcm,
            softwareAudioDecode = request.audio != null && !nativeAudio && request.enhancedDemuxSupported,
            softwareVideoToneMap = softwareVideoToneMap,
            usesHdrFallback = usesHdrFallback,
            reason =
                when {
                    softwareVideoToneMap ->
                        "Decode $fallbackHdrType and tone-map to SDR inside YCore"
                    !nativeAudio && request.enhancedDemuxSupported ->
                        "Selected audio codec has no platform decoder; use FFmpeg PCM software decode"
                    !nativeAudio ->
                        "Selected audio codec has no executable decode path"
                    else ->
                        "No compatible platform video decoder exists; use FFmpeg software video decode"
                },
        )
    }

    /**
     * The one missing piece is a platform decoder for the selected audio codec.
     *
     * The enhanced session decodes that audio to PCM with FFmpeg while video stays on the hardware
     * decoder, so the graph is NativeEnhanced with software audio. Letting audio alone demote it to
     * SoftwareFallback kept a hardware video plan under a software label, and the router's Dolby
     * guard, which exists for FFmpeg video decode, then refused it (1.0.83: Dolby Vision profile 5
     * with E-AC-3 JOC, on a device without a platform E-AC-3 decoder and with passthrough off).
     *
     * Only display-native hardware decode qualifies. GPU presentation, a platform software codec
     * and secure video keep their existing fallback plans.
     */
    private fun planHardwareVideoWithSoftwareAudio(
        request: YPlaybackRequest,
        capabilities: YDeviceCapabilities,
        selectedDecoder: YVideoDecoderCapability?,
        selectedRequirement: YVideoRequirement?,
        usesHdrFallback: Boolean,
        convertsDolbyProfile7To8: Boolean,
        nativeAudio: Boolean,
    ): YPlaybackPlan? {
        val hdrRoute = selectedRequirement?.let { YHdrRouter.decide(it.hdrType, capabilities) }
        if (
            nativeAudio ||
            request.audio == null ||
            !request.enhancedDemuxSupported ||
            request.video.secureDecodeRequired ||
            selectedDecoder == null ||
            !selectedDecoder.hardwareAccelerated ||
            selectedRequirement == null ||
            hdrRoute !is YHdrRouteDecision.Native
        ) {
            return null
        }
        return YPlaybackPlan(
            route = YPlaybackRoute.NativeEnhanced,
            demuxPath = YDemuxPath.Enhanced,
            decodePath = YDecodePath.Hardware,
            renderPath = YRenderPath.SurfaceDirect,
            inputHdrType = selectedRequirement.hdrType,
            outputHdrType = hdrRoute.outputType,
            decoderName = selectedDecoder.name,
            nativeAudio = true,
            audioPath = YAudioOutputPath.DecodePcm,
            softwareAudioDecode = true,
            usesHdrFallback = usesHdrFallback,
            convertsDolbyProfile7To8 = convertsDolbyProfile7To8,
            reason =
                "Selected audio codec has no platform decoder; decode it to PCM with FFmpeg " +
                    "and keep hardware video decode",
        )
    }

    /**
     * Audio-only media never enters the video decision tree.
     *
     * Rejecting it at the container stage - which is what happens when a video track is required -
     * leaves music, audiobooks and audio-only versions unplayable on a native-only artifact.
     */
    private fun planAudioOnly(
        request: YPlaybackRequest,
        capabilities: YDeviceCapabilities,
    ): YPlaybackPlan {
        val audioCapabilities =
            if (request.allowAudioPassthrough) {
                capabilities
            } else {
                capabilities.copy(audioPassthrough = emptySet())
            }
        val audioPath = audioCapabilities.audioOutputPath(request.audio)
        val platformDemux = request.platformDemuxSupported && request.platformAudioDemuxSupported
        if (platformDemux && audioPath != YAudioOutputPath.None) {
            return YPlaybackPlan(
                route = YPlaybackRoute.NativeDirect,
                demuxPath = YDemuxPath.Platform,
                decodePath = YDecodePath.Hardware,
                renderPath = YRenderPath.SurfaceDirect,
                outputHdrType = YHdrType.Sdr,
                decoderName = null,
                nativeAudio = true,
                audioPath = audioPath,
                reason = "Audio-only source; platform audio decode with no video pipeline",
            )
        }
        // The enhanced and software sessions are built around a video track, so an audio-only
        // source that the platform extractor cannot serve has no executable native route. The plan
        // stays honest about that and the router falls back rather than failing at open time.
        return YPlaybackPlan(
            route = YPlaybackRoute.SoftwareFallback,
            demuxPath = if (request.enhancedDemuxSupported) YDemuxPath.Enhanced else YDemuxPath.Software,
            decodePath = YDecodePath.Software,
            renderPath = YRenderPath.Gpu,
            outputHdrType = YHdrType.Sdr,
            nativeAudio = false,
            audioPath = audioPath,
            softwareAudioDecode = audioPath == YAudioOutputPath.None,
            reason =
                if (platformDemux) {
                    "Audio-only source whose codec has no platform audio decoder"
                } else {
                    "Audio-only source that the platform extractor cannot demux"
                },
        )
    }
}

private fun YPlaybackRequest.profile81Requirement(
    capabilities: YDeviceCapabilities,
    forceSoftware: Boolean,
    originalDecoder: YVideoDecoderCapability?,
): YVideoRequirement? =
    if (!forceSoftware &&
        !video.secureDecodeRequired &&
        originalDecoder == null &&
        enhancedDemuxSupported &&
        video.hdrType == YHdrType.DolbyVision &&
        video.dolbyVisionProfile == 7 &&
        video.codec == YVideoCodec.H265 &&
        capabilities.supportsDisplayHdr(YHdrType.DolbyVision)
    ) {
        video.copy(bitDepth = maxOf(video.bitDepth, 10), dolbyVisionProfile = 8)
    } else {
        null
    }

private fun YDeviceCapabilities.preferredDecoder(
    requirement: YVideoRequirement,
    preference: YDecoderPreference,
) = when (preference) {
    YDecoderPreference.HardwarePreferred ->
        videoDecoders
            .asSequence()
            .filter { it.supports(requirement) }
            .filter { it.hardwareAccelerated }
            .sortedWith(
                compareByDescending<com.yfuse.core2.capability.YVideoDecoderCapability> {
                    it.tunneledPlayback
                }.thenByDescending { it.adaptivePlayback },
            ).firstOrNull()
            ?: bestDecoder(requirement)
    YDecoderPreference.Automatic -> bestDecoder(requirement)
    YDecoderPreference.Software -> null
}

private fun YHdrType.supportsOwnedSoftwareToneMap(): Boolean =
    this in setOf(YHdrType.Hdr10, YHdrType.Hdr10Plus, YHdrType.Hlg)
