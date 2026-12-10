package com.yfuse.core.model

import com.yfuse.core.data.dto.MediaSourceDto
import com.yfuse.core.data.dto.MediaStreamDto
import com.yfuse.core.data.dto.toSourceInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MediaSpecBadgeTest {
    @Test
    fun widescreen_3840x1600_maps_to_uhd_4k_and_dolby_vision_suppresses_hdr10_and_sdr() {
        val version =
            MediaVersion(
                id = "v1",
                name = "4K Remux",
                container = "mkv",
                sizeBytes = 50_000_000_000L,
                bitrateBps = 68_000_000,
                videoCodec = "hevc",
                videoHeight = 1600,
                videoRange = "HDR10",
                video =
                    VideoStreamInfo(
                        codec = "HEVC",
                        width = 3840,
                        height = 1600,
                        frameRate = 59.94,
                        videoRange = "HDR10",
                        bitDepth = 10,
                        dolbyProfile = 8,
                    ),
                audioTracks =
                    listOf(
                        AudioTrackInfo(
                            codec = "truehd",
                            channels = "7.1",
                            language = "英语",
                            profile = "Dolby TrueHD + Dolby Atmos",
                            channelCount = 8,
                        ),
                        AudioTrackInfo(
                            codec = "ac3",
                            channels = "5.1",
                            language = "英语",
                            channelCount = 6,
                        ),
                    ),
            )

        assertEquals(
            listOf(
                MediaSpecBadge.UHD_4K,
                MediaSpecBadge.DOLBY_VISION,
                MediaSpecBadge.HEVC_H265,
                MediaSpecBadge.DOLBY_ATMOS,
                MediaSpecBadge.DOLBY_TRUEHD,
                MediaSpecBadge.DOLBY_DIGITAL,
                MediaSpecBadge.CH_7_1,
                MediaSpecBadge.BIT_10,
                MediaSpecBadge.FPS_60,
            ),
            version.toSpecBadges(),
        )
    }

    @Test
    fun audio_track_spec_badges_distinguish_atmos_eac3_dts_variants_and_channels() {
        val eac3Atmos =
            AudioTrackInfo(
                codec = "eac3",
                channels = "5.1",
                language = "英语",
                profile = "Dolby Digital Plus + Dolby Atmos",
                channelCount = 6,
            )
        assertEquals(
            listOf(
                MediaSpecBadge.DOLBY_ATMOS,
                MediaSpecBadge.DOLBY_DIGITAL_PLUS,
                MediaSpecBadge.CH_5_1,
            ),
            eac3Atmos.toSpecBadges(),
        )

        val joc = eac3Atmos.copy(codec = "eac3_joc", profile = null)
        assertTrue(MediaSpecBadge.DOLBY_ATMOS in joc.toSpecBadges())
        assertTrue(MediaSpecBadge.DOLBY_ATMOS !in joc.copy(codec = "truehd").toSpecBadges())

        val dtsX =
            AudioTrackInfo(
                codec = "dts",
                channels = "7.1",
                language = "英语",
                profile = "DTS:X",
                channelCount = null,
            )
        assertEquals(
            listOf(MediaSpecBadge.DTS_X, MediaSpecBadge.CH_7_1),
            dtsX.toSpecBadges(),
        )

        val dtsHd =
            AudioTrackInfo(
                codec = "dts",
                channels = "5.1",
                language = "英语",
                profile = "DTS-HD MA",
                channelCount = 6,
            )
        assertEquals(
            listOf(MediaSpecBadge.DTS_HD, MediaSpecBadge.CH_5_1),
            dtsHd.toSpecBadges(),
        )

        val flac = AudioTrackInfo(codec = "flac", channels = "2.0", language = "日语", channelCount = 2)
        assertEquals(listOf(MediaSpecBadge.FLAC), flac.toSpecBadges())

        val aac = AudioTrackInfo(codec = "aac", channels = "2.0", language = "中文", channelCount = 2)
        assertEquals(listOf(MediaSpecBadge.AAC), aac.toSpecBadges())
    }

    @Test
    fun source_info_maps_dynamic_range_video_codecs_and_placeholder_safely() {
        val hdr10PlusAv1 =
            SourceInfo(
                quality = "1080P HDR10+",
                size = "8.2 GB",
                bitrate = "14 Mbps",
                rangeLabel = "HDR10+",
                videoWidth = 1920,
                videoHeight = 800,
                videoRange = "HDR10+",
                videoBitDepth = 10,
                videoCodec = "av01",
                audioCodecs = listOf("eac3", "aac"),
                maxAudioChannels = 6,
                container = "mkv",
            )
        assertEquals(
            listOf(
                MediaSpecBadge.HD_1080P,
                MediaSpecBadge.HDR10_PLUS,
                MediaSpecBadge.AV1,
                MediaSpecBadge.DOLBY_DIGITAL_PLUS,
                MediaSpecBadge.AAC,
                MediaSpecBadge.CH_5_1,
                MediaSpecBadge.BIT_10,
            ),
            hdr10PlusAv1.toSpecBadges(),
        )

        val hlgVp9 =
            SourceInfo(
                quality = "720P HLG",
                size = null,
                bitrate = null,
                rangeLabel = "HLG",
                videoWidth = 1280,
                videoHeight = 720,
                videoRange = "HLG",
                videoCodec = "vp9",
                frameRate = "60fps",
            )
        assertEquals(
            listOf(
                MediaSpecBadge.HD_720P,
                MediaSpecBadge.HLG,
                MediaSpecBadge.VP9,
                MediaSpecBadge.FPS_60,
            ),
            hlgVp9.toSpecBadges(),
        )

        val sdAvc =
            SourceInfo(
                quality = "480P",
                size = null,
                bitrate = null,
                videoWidth = 720,
                videoHeight = 480,
                videoCodec = "h264",
                audioCodecs = listOf("dts"),
            )
        assertEquals(
            listOf(
                MediaSpecBadge.SD,
                MediaSpecBadge.SDR,
                MediaSpecBadge.AVC_H264,
                MediaSpecBadge.DTS,
            ),
            sdAvc.toSpecBadges(),
        )

        // Placeholder SourceInfo without real stream metadata must not fabricate badges.
        assertTrue(SourceInfo("已收录", null, null).toSpecBadges().isEmpty())
    }

    @Test
    fun media_source_dto_populates_source_info_codecs_and_container() {
        val dto =
            MediaSourceDto(
                Id = "src-1",
                Name = "UHD",
                Container = "mkv",
                Size = 40_000_000_000L,
                Bitrate = 60_000_000,
                MediaStreams =
                    listOf(
                        MediaStreamDto(
                            Type = "Video",
                            Codec = "hevc",
                            Width = 3840,
                            Height = 1600,
                            VideoRange = "HDR10",
                            BitDepth = 10,
                            AverageFrameRate = 23.976,
                            DvProfile = 7,
                        ),
                        MediaStreamDto(
                            Type = "Audio",
                            Codec = "dts",
                            Profile = "DTS-HD MA",
                            Channels = 8,
                        ),
                        MediaStreamDto(
                            Type = "Audio",
                            Codec = "eac3",
                            Profile = "Dolby Digital Plus + Dolby Atmos",
                            Channels = 6,
                        ),
                    ),
            )

        val source = requireNotNull(dto.toSourceInfo())
        assertEquals("hevc", source.videoCodec)
        assertEquals(listOf("DTS-HD", "eac3"), source.audioCodecs)
        assertEquals("mkv", source.container)
        assertEquals(
            listOf(
                MediaSpecBadge.UHD_4K,
                MediaSpecBadge.DOLBY_VISION,
                MediaSpecBadge.HEVC_H265,
                MediaSpecBadge.DOLBY_ATMOS,
                MediaSpecBadge.DOLBY_DIGITAL_PLUS,
                MediaSpecBadge.DTS_HD,
                MediaSpecBadge.CH_7_1,
                MediaSpecBadge.BIT_10,
            ),
            source.toSpecBadges(),
        )
    }
}
