package com.yfuse.core2.android

import com.yfuse.core2.api.YPlaybackRoute
import com.yfuse.core2.capability.YAudioCodec
import com.yfuse.core2.capability.YAudioRequirement
import com.yfuse.core2.capability.YContainer
import com.yfuse.core2.capability.YDeviceCapabilities
import com.yfuse.core2.capability.YHdrType
import com.yfuse.core2.capability.YVideoCodec
import com.yfuse.core2.capability.YVideoDecoderCapability
import com.yfuse.core2.capability.YVideoRequirement
import com.yfuse.core2.quirk.YDeviceIdentity
import com.yfuse.core2.strategy.DefaultYPlaybackStrategy
import com.yfuse.core2.strategy.YOptimizationPreference
import com.yfuse.core2.strategy.YP7Preference
import com.yfuse.core2.strategy.YPlaybackRequest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AndroidP7PlaybackRouteTest {
    private val phone = YDeviceIdentity("OPPO", "PLG110", "", 37)
    private val source =
        YPlaybackRequest(
            container = YContainer.Matroska,
            video =
                YVideoRequirement(
                    YVideoCodec.H265,
                    3840,
                    2160,
                    bitDepth = 10,
                    hdrType = YHdrType.DolbyVision,
                    dolbyVisionProfile = 7,
                ),
            audio = YAudioRequirement(YAudioCodec.TrueHdAtmos, channelCount = 8),
            platformDemuxSupported = true,
            fallbackHdrType = YHdrType.Hdr10,
        )
    private val dolby =
        YVideoDecoderCapability(
            "c2.dolby.decoder.hevc",
            YVideoCodec.H265,
            setOf(YHdrType.DolbyVision),
            dolbyVisionProfiles = setOf(8),
            maxBitDepth = 10,
        )
    private val hevc = YVideoDecoderCapability("main10", YVideoCodec.H265, setOf(YHdrType.Hdr10), maxBitDepth = 10)
    private val caps =
        YDeviceCapabilities(listOf(dolby, hevc), displayHdrTypes = setOf(YHdrType.DolbyVision, YHdrType.Hdr10))

    private fun plan(
        device: YDeviceIdentity = phone,
        request: YPlaybackRequest = source,
        capabilities: YDeviceCapabilities = caps,
    ) = androidCore2QuirkDatabase().adjust(device, request, capabilities).let {
        DefaultYPlaybackStrategy().plan(it.request, it.capabilities)
    }

    @Test
    fun explicitConversionOverridesCompatibilityButRequiresDolbyDisplayAndDecoder() {
        val request =
            source.copy(
                p7Preference = YP7Preference.Profile81,
                optimizationPreference = YOptimizationPreference.Compatibility,
            )
        assertTrue(plan(request = request).convertsDolbyProfile7To8)
        val noDisplay = caps.copy(displayHdrTypes = setOf(YHdrType.Hdr10))
        val noDecoder = caps.copy(videoDecoders = listOf(hevc))
        for (deviceCaps in listOf(noDisplay, noDecoder)) {
            val result = plan(request = request, capabilities = deviceCaps)
            assertFalse(result.convertsDolbyProfile7To8)
            assertEquals(YHdrType.Hdr10, result.outputHdrType)
        }
    }

    @Test
    fun explicitBaseOnlyReplacesConversionWhenAvailable() {
        val request = source.copy(p7Preference = YP7Preference.Hdr10)
        val other = phone.copy(model = "other")
        assertEquals(YHdrType.Hdr10, plan(other, request).outputHdrType)
        assertTrue(plan(other, request, caps.copy(videoDecoders = listOf(dolby))).convertsDolbyProfile7To8)
        val native = dolby.copy(dolbyVisionProfiles = setOf(7, 8))
        val nativePlan = plan(other, request, caps.copy(videoDecoders = listOf(native, hevc)))
        assertEquals(YHdrType.DolbyVision, nativePlan.outputHdrType)
        assertFalse(nativePlan.convertsDolbyProfile7To8)
    }

    @Test
    fun affectedConversionUsesEnhancedHdr10WithSoftwareOrNativeAudio() {
        for (audio in listOf(emptySet(), setOf(YAudioCodec.TrueHdAtmos))) {
            val plan = plan(capabilities = caps.copy(audioPassthrough = audio))
            assertEquals(YPlaybackRoute.NativeEnhanced, plan.route)
            assertEquals("main10", plan.decoderName)
            assertEquals(YHdrType.Hdr10, plan.outputHdrType)
            assertTrue(plan.usesHdrFallback)
            assertFalse(plan.convertsDolbyProfile7To8)
            assertEquals(audio.isEmpty(), plan.softwareAudioDecode)
        }
    }

    @Test
    fun exactDolbyPlaybackStillWins() {
        val nativeP7 =
            plan(capabilities = caps.copy(videoDecoders = listOf(dolby.copy(dolbyVisionProfiles = setOf(7, 8)), hevc)))
        val nativeP8 = plan(request = source.copy(video = source.video.copy(dolbyVisionProfile = 8)))
        for (plan in listOf(nativeP7, nativeP8)) {
            assertEquals(dolby.name, plan.decoderName)
            assertFalse(plan.convertsDolbyProfile7To8)
            assertEquals(YHdrType.DolbyVision, plan.outputHdrType)
        }
    }

    @Test
    fun otherOutputsAndUnavailableHdr10KeepConvertedDolby() {
        val plans =
            listOf(
                plan(device = phone.copy(model = "other")),
                plan(device = phone.copy(androidApi = 36)),
                plan(capabilities = caps.copy(videoDecoders = listOf(dolby.copy(name = "other.dolby"), hevc))),
                plan(capabilities = caps.copy(videoDecoders = listOf(dolby))),
                plan(capabilities = caps.copy(displayHdrTypes = setOf(YHdrType.DolbyVision))),
                plan(request = source.copy(fallbackHdrType = null)),
            )
        for (plan in plans) assertTrue(plan.convertsDolbyProfile7To8)
    }
}
