package com.yfuse.macos

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AppleHdrDolbyTest {
    @Test
    fun deviceProfileNegotiatesFmp4HevcDolbyVisionAndAtmosWhenEnabled() {
        val profile =
            appleDeviceProfile(
                clientName = "Yfuse macOS",
                forceHls = false,
                hdr = AppleHdrNegotiation(hdrEnabled = true, dolbyVisionEnabled = true, spatialAudioEnabled = true),
            )
        val json = profile.toString()
        assertTrue(json.contains("\"Container\":\"mp4\""))
        assertTrue(json.contains("DOVIWithHDR10"))
        assertTrue(json.contains("hvc1|hev1|dvh1|dvhe"))
        assertTrue(json.contains("HDR10|HLG"))
        assertTrue(json.contains("eac3"))
    }

    @Test
    fun deviceProfileDropsDolbyVisionWhenOnlyHdrIsEnabled() {
        val profile =
            appleDeviceProfile(
                clientName = "Yfuse macOS",
                forceHls = false,
                hdr = AppleHdrNegotiation(hdrEnabled = true, dolbyVisionEnabled = false, spatialAudioEnabled = true),
            )
        val json = profile.toString()
        assertTrue(json.contains("HDR10|HLG"))
        assertFalse(json.contains("DOVI"))
        assertFalse(json.contains("dvh1"))
    }

    @Test
    fun deviceProfileFallsBackTo8BitSdrAndStereoWhenHdrAndSpatialAudioDisabled() {
        val profile =
            appleDeviceProfile(
                clientName = "Yfuse macOS",
                forceHls = true,
                hdr = AppleHdrNegotiation(hdrEnabled = false, dolbyVisionEnabled = false, spatialAudioEnabled = false),
            )
        val json = profile.toString()
        assertTrue(json.contains("\"Value\":\"8\""))
        assertTrue(json.contains("\"Value\":\"SDR\""))
        assertFalse(json.contains("HDR10"))
        assertFalse(json.contains("DOVI"))
        assertFalse(json.contains("eac3"))
    }

    @Test
    fun displayCapabilitiesParseEdrHeadroomAndDolbyFlags() {
        val caps = AppleDisplayCapabilities.fromNative(longArrayOf(1L, 1L, 1L, 400L, 250L, 7L))
        assertTrue(caps.eligibleForHdr)
        assertTrue(caps.supportsDolbyVision)
        assertTrue(caps.supportsDolbyAtmos)
        assertEquals(4.0f, caps.potentialEdrHeadroom)
        assertEquals(2.5f, caps.currentEdrHeadroom)
        assertTrue(caps.summary.contains("4.00×"))
        assertTrue(caps.summary.contains("杜比视界"))
        assertTrue(caps.summary.contains("杜比全景声"))

        val sdr = AppleDisplayCapabilities.fromNative(longArrayOf(0L, 0L, 0L, 100L, 100L, 0L))
        assertFalse(sdr.eligibleForHdr)
        assertTrue(sdr.summary.contains("SDR"))
    }
}
