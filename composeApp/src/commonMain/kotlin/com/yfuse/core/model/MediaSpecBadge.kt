package com.yfuse.core.model

/** Built-in vector badge rendering style when no external badge pack is active. */
enum class BuiltInBadgeStyle(
    val key: String,
) {
    Colorful("colorful"),
    Monochrome("monochrome"),
}

/**
 * Standardized media technical specification badges, ordered by display priority:
 * resolution -> dynamic range -> video codec -> audio format -> extras.
 */
enum class MediaSpecBadge {
    // 分辨率
    UHD_4K,
    HD_1080P,
    HD_720P,
    SD,

    // 动态范围
    DOLBY_VISION,
    HDR10_PLUS,
    HDR10,
    HLG,
    SDR,

    // 视频编码
    HEVC_H265,
    AVC_H264,
    AV1,
    VP9,

    // 音频格式
    DOLBY_ATMOS,
    DOLBY_TRUEHD,
    DOLBY_DIGITAL_PLUS,
    DOLBY_DIGITAL,
    DTS_X,
    DTS_HD,
    DTS,
    FLAC,
    AAC,

    // 附加
    CH_7_1,
    CH_5_1,
    BIT_10,
    FPS_60,
}

fun SourceInfo.toSpecBadges(): List<MediaSpecBadge> =
    buildList {
        resolveResolutionBadge(
            width = videoWidth,
            height = videoHeight,
            fallbackLabel = quality,
        )?.let(::add)

        val hasVideoFacts =
            videoWidth != null ||
                videoHeight != null ||
                !videoCodec.isNullOrBlank() ||
                !videoRange.isNullOrBlank()
        resolveDynamicRangeBadge(
            isDolbyVision = dolbyVision,
            hints = listOfNotNull(videoRange, rangeLabel, quality),
            allowSdrFallback = hasVideoFacts,
        )?.let(::add)

        parseVideoCodecBadge(videoCodec)?.let(::add)

        if (dolbyAtmos) {
            add(MediaSpecBadge.DOLBY_ATMOS)
        }
        audioCodecs.forEach { codec ->
            addAll(parseAudioFormatBadges(codec = codec, profile = null, displayTitle = null))
        }

        resolveChannelBadge(maxAudioChannels)?.let(::add)

        if ((videoBitDepth ?: 0) >= 10) {
            add(MediaSpecBadge.BIT_10)
        }
        if ((parseFrameRate(frameRate) ?: 0.0) >= HIGH_FRAME_RATE_THRESHOLD) {
            add(MediaSpecBadge.FPS_60)
        }
    }.distinct().sortedBy(MediaSpecBadge::ordinal)

fun MediaVersion.toSpecBadges(): List<MediaSpecBadge> =
    buildList {
        resolveResolutionBadge(
            width = video?.width,
            height = videoHeight ?: video?.height,
            fallbackLabel = null,
        )?.let(::add)

        val hasVideoFacts = video != null || videoHeight != null || !videoCodec.isNullOrBlank()
        resolveDynamicRangeBadge(
            isDolbyVision = isDolbyVision,
            hints = listOfNotNull(videoRange, video?.videoRange, video?.profile, video?.displayTitle),
            allowSdrFallback = hasVideoFacts,
        )?.let(::add)

        parseVideoCodecBadge(videoCodec ?: video?.codec)?.let(::add)

        if (hasDolbyAtmos) {
            add(MediaSpecBadge.DOLBY_ATMOS)
        }
        audioTracks.forEach { track ->
            addAll(
                parseAudioFormatBadges(
                    codec = track.codec,
                    profile = track.profile,
                    displayTitle = track.displayTitle,
                ),
            )
        }

        val maxChannels = audioTracks.mapNotNull(AudioTrackInfo::effectiveChannelCount).maxOrNull()
        resolveChannelBadge(maxChannels)?.let(::add)

        if ((video?.bitDepth ?: 0) >= 10) {
            add(MediaSpecBadge.BIT_10)
        }
        if ((video?.frameRate ?: 0.0) >= HIGH_FRAME_RATE_THRESHOLD) {
            add(MediaSpecBadge.FPS_60)
        }
    }.distinct().sortedBy(MediaSpecBadge::ordinal)

fun AudioTrackInfo.toSpecBadges(): List<MediaSpecBadge> =
    buildList {
        addAll(
            parseAudioFormatBadges(
                codec = codec,
                profile = profile,
                displayTitle = displayTitle,
            ),
        )
        resolveChannelBadge(effectiveChannelCount())?.let(::add)
    }.distinct().sortedBy(MediaSpecBadge::ordinal)

private const val HIGH_FRAME_RATE_THRESHOLD = 55.0

private fun resolveResolutionBadge(
    width: Int?,
    height: Int?,
    fallbackLabel: String?,
): MediaSpecBadge? {
    val safeWidth = width?.takeIf { it > 0 }
    val safeHeight = height?.takeIf { it > 0 }
    val dims = listOfNotNull(safeWidth, safeHeight)
    if (dims.isNotEmpty()) {
        val longEdge = dims.max()
        val shortEdge = dims.min()
        return when {
            // Wide aspect ratios like 3840x1600 retain full UHD horizontal resolution.
            longEdge >= 3000 || shortEdge >= 1600 -> MediaSpecBadge.UHD_4K
            longEdge >= 1800 || shortEdge >= 1000 -> MediaSpecBadge.HD_1080P
            longEdge >= 1200 || shortEdge >= 700 -> MediaSpecBadge.HD_720P
            else -> MediaSpecBadge.SD
        }
    }
    val label = fallbackLabel?.trim()?.lowercase()?.takeIf(String::isNotEmpty) ?: return null
    return when {
        "4k" in label || "2160" in label || "uhd" in label -> MediaSpecBadge.UHD_4K
        "1080" in label -> MediaSpecBadge.HD_1080P
        "720" in label -> MediaSpecBadge.HD_720P
        "480" in label || "576" in label || label == "sd" || "sd " in label || " sd" in label || "标清" in label ->
            MediaSpecBadge.SD
        else -> null
    }
}

private fun resolveDynamicRangeBadge(
    isDolbyVision: Boolean,
    hints: List<String>,
    allowSdrFallback: Boolean,
): MediaSpecBadge? {
    if (isDolbyVision || hints.any(::mentionsDolbyVisionSpec)) {
        return MediaSpecBadge.DOLBY_VISION
    }
    val combined = hints.joinToString(" ").lowercase()
    return when {
        "hdr10+" in combined || "hdr10plus" in combined || "hdr10 plus" in combined ->
            MediaSpecBadge.HDR10_PLUS
        "hlg" in combined -> MediaSpecBadge.HLG
        "hdr10" in combined || "hdr" in combined || "smpte2084" in combined ->
            MediaSpecBadge.HDR10
        allowSdrFallback -> MediaSpecBadge.SDR
        else -> null
    }
}

private fun mentionsDolbyVisionSpec(value: String): Boolean {
    val lower = value.lowercase()
    return "dolby vision" in lower ||
        "dolbyvision" in lower ||
        "dovi" in lower ||
        lower.startsWith("dvhe") ||
        lower.startsWith("dvh1") ||
        lower.startsWith("dvav") ||
        lower.startsWith("dva1") ||
        lower.startsWith("dav1")
}

private fun parseVideoCodecBadge(codec: String?): MediaSpecBadge? {
    val normalized = codec?.trim()?.lowercase()?.takeIf(String::isNotEmpty) ?: return null
    return when {
        normalized in setOf("hevc", "h265", "h.265", "x265", "hev1", "hvc1", "dvhe", "dvh1") ||
            normalized.startsWith("dvhe.") ||
            normalized.startsWith("dvh1.") ||
            normalized.startsWith("hev1.") ||
            normalized.startsWith("hvc1.") -> MediaSpecBadge.HEVC_H265

        normalized in setOf("h264", "h.264", "avc", "avc1", "x264", "dvav", "dva1") ||
            normalized.startsWith("avc1.") ||
            normalized.startsWith("dvav.") ||
            normalized.startsWith("dva1.") -> MediaSpecBadge.AVC_H264

        normalized in setOf("av1", "av01", "dav1") ||
            normalized.startsWith("av01.") ||
            normalized.startsWith("dav1.") -> MediaSpecBadge.AV1

        normalized in setOf("vp9", "vp09") ||
            normalized.startsWith("vp09.") -> MediaSpecBadge.VP9

        else -> null
    }
}

private fun parseAudioFormatBadges(
    codec: String?,
    profile: String?,
    displayTitle: String?,
): List<MediaSpecBadge> {
    val normalizedCodec = codec?.trim()?.lowercase().orEmpty()
    val descriptor =
        listOfNotNull(codec, profile, displayTitle)
            .joinToString(" ")
            .lowercase()
    if (descriptor.isBlank()) return emptyList()

    return buildList {
        if (descriptor.mentionsAtmos()) {
            add(MediaSpecBadge.DOLBY_ATMOS)
        }
        val baseFormat =
            when {
                normalizedCodec in setOf("truehd", "mlp") ||
                    "truehd" in descriptor ||
                    "true hd" in descriptor -> MediaSpecBadge.DOLBY_TRUEHD

                normalizedCodec in setOf("eac3", "e-ac-3", "ec-3", "ec3", "dd+", "ddp") ||
                    "eac3" in descriptor ||
                    "e-ac-3" in descriptor ||
                    "ec-3" in descriptor ||
                    "dd+" in descriptor ||
                    "ddp" in descriptor ||
                    "dolby digital plus" in descriptor ||
                    "dolby digital+" in descriptor -> MediaSpecBadge.DOLBY_DIGITAL_PLUS

                normalizedCodec in setOf("ac3", "ac-3", "dd") ||
                    "ac3" in descriptor ||
                    "ac-3" in descriptor ||
                    "dolby digital" in descriptor -> MediaSpecBadge.DOLBY_DIGITAL

                "dts:x" in descriptor ||
                    "dts-x" in descriptor ||
                    "dtsx" in descriptor ||
                    "dts x" in descriptor -> MediaSpecBadge.DTS_X

                "dts-hd" in descriptor ||
                    "dts hd" in descriptor ||
                    "dtshd" in descriptor ||
                    "dts-ma" in descriptor ||
                    "dts ma" in descriptor ||
                    "dts master" in descriptor ||
                    "dts-hr" in descriptor ||
                    "dts hr" in descriptor -> MediaSpecBadge.DTS_HD

                normalizedCodec in setOf("dts", "dca") ||
                    "dts" in descriptor -> MediaSpecBadge.DTS

                normalizedCodec == "flac" || "flac" in descriptor -> MediaSpecBadge.FLAC

                normalizedCodec == "aac" ||
                    normalizedCodec.startsWith("mp4a") ||
                    "aac" in descriptor -> MediaSpecBadge.AAC

                else -> null
            }
        baseFormat?.let(::add)
    }
}

private fun AudioTrackInfo.effectiveChannelCount(): Int? {
    channelCount?.takeIf { it > 0 }?.let { return it }
    val layout = channels?.trim()?.lowercase() ?: return null
    return when {
        "7.1" in layout -> 8
        "5.1" in layout -> 6
        else ->
            layout
                .removeSuffix("声道")
                .trim()
                .toIntOrNull()
                ?.takeIf { it > 0 }
    }
}

private fun resolveChannelBadge(channelCount: Int?): MediaSpecBadge? {
    val count = channelCount ?: return null
    return when {
        count >= 8 -> MediaSpecBadge.CH_7_1
        count >= 6 -> MediaSpecBadge.CH_5_1
        else -> null
    }
}

private fun parseFrameRate(label: String?): Double? {
    val raw =
        label
            ?.trim()
            ?.lowercase()
            ?.removeSuffix("fps")
            ?.trim() ?: return null
    return raw.toDoubleOrNull()
}
