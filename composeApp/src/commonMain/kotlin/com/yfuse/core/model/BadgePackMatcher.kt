package com.yfuse.core.model

import kotlinx.serialization.json.Json

/**
 * Dual-mode matcher supporting both:
 * 1. Standard regex packs (e.g. `xinyue4capyplayer.json`, BetterFormatter v1 presets) matched
 *    against canonicalized spec tokens + raw filename/metadata text.
 * 2. BetterFormatter v2 invisible Unicode marker protocol (`src/protocol.mjs`), where markers
 *    (`\u2063` + 7 bits of `\u200b`/`\u200d` + `\u2063`) are synthesized from structured media
 *    facts so combined badges (`Atmos + DV`, `TrueHD + Atmos`, DV HDR-suppression) work natively.
 */
object BadgePackMatcher {
    private const val MARKER_FRAME = '\u2063'
    private const val MARKER_ZERO = '\u200b'
    private const val MARKER_ONE = '\u200d'
    private const val MAX_REGEX_CACHE_ENTRIES = 2_500
    private const val DEFAULT_MAX_BADGES = 16

    private val json =
        Json {
            ignoreUnknownKeys = true
            isLenient = true
            coerceInputValues = true
        }

    // Cache compiled Regex (or null if invalid on this runtime) keyed by pattern string.
    private val regexCache = LinkedHashMap<String, CompiledPattern>()

    private data class CompiledPattern(
        val regex: Regex?,
    )

    /**
     * Parses a Fusion Filters / CapyPlayer / BetterFormatter JSON string into a [BadgePackDocument].
     * Throws [IllegalArgumentException] when the payload contains no usable filters.
     */
    fun parseDocument(rawJson: String): BadgePackDocument {
        val trimmed = rawJson.trim()
        require(trimmed.isNotEmpty()) { "徽章配置 JSON 为空" }
        val document = json.decodeFromString(BadgePackDocument.serializer(), trimmed)
        require(document.filters.isNotEmpty()) { "徽章配置不包含任何有效的 filters 规则" }
        return document
    }

    /**
     * Resolves display badges for [input] using [pack], falling back to built-in [MediaSpecBadge]
     * items for the source specifications that no enabled external rule represents.
     */
    fun resolve(
        pack: ImportedBadgePack?,
        input: BadgeMatchInput,
        maxBadges: Int = DEFAULT_MAX_BADGES,
    ): List<ResolvedSpecBadge> {
        if (pack == null) {
            return input.badges.map { ResolvedSpecBadge.BuiltIn(it) }
        }
        val plainText = buildPlainMatchText(input)
        val markers = encodeBetterFormatterMarkers(input)
        val matched = ArrayList<ResolvedSpecBadge>()
        val seenIds = HashSet<String>()
        val coveredBadges = HashSet<MediaSpecBadge>()
        val markersWithoutBadge by lazy {
            input.badges.associateWith { badge ->
                val remaining = input.copy(badges = input.badges - badge)
                encodeBetterFormatterMarkers(remaining)
            }
        }

        for (filter in pack.document.filters) {
            if (matched.size >= maxBadges) break
            if (!filter.isEnabled) continue
            if (filter.type.isNotBlank() && !filter.type.equals(BadgeFilter.FILTER_TYPE, ignoreCase = true)) continue
            if (!pack.isGroupEnabled(filter.groupId)) continue
            if (filter.pattern.isBlank()) continue
            if (!seenIds.add(filter.id)) continue

            val markerRule = MARKER_FRAME in filter.pattern
            val target = if (markerRule) markers else plainText
            if (target.isEmpty()) continue
            val regex = compileCached(filter.pattern) ?: continue

            fun matches(text: String): Boolean = runCatching { regex.containsMatchIn(text) }.getOrDefault(false)

            val inferred = inferFallbackSpecBadge(filter)
            if (!matches(target)) {
                // A Dolby Vision priority rule can deliberately hide an HDR fallback layer.
                if (markerRule &&
                    (inferred == MediaSpecBadge.HDR10 || inferred == MediaSpecBadge.HDR10_PLUS) &&
                    MediaSpecBadge.DOLBY_VISION in input.badges &&
                    matches(markersWithoutBadge.getValue(MediaSpecBadge.DOLBY_VISION))
                ) {
                    coveredBadges.add(inferred)
                }
                continue
            }
            val canonicalMatch =
                if (inferred == null && !markerRule) {
                    input.badges.singleOrNull { matches(it.canonicalMatchToken()) }
                } else {
                    inferred
                }
            val represented =
                input.badges.filterTo(linkedSetOf()) { badge ->
                    badge == canonicalMatch || (markerRule && !matches(markersWithoutBadge.getValue(badge)))
                }
            val fallback = canonicalMatch?.takeIf { it in represented } ?: represented.firstOrNull()
            coveredBadges.addAll(represented)
            val imageUrl = filter.imageURL.trim()
            if (imageUrl.isNotEmpty()) {
                matched.add(
                    ResolvedSpecBadge.ExternalImage(
                        id = filter.id,
                        name = filter.name,
                        imageUrl = imageUrl,
                        tagColorHex = filter.tagColor,
                        borderColorHex = filter.borderColor,
                        textColorHex = filter.textColor,
                        tagStyle = filter.tagStyle,
                        fallbackBadge = fallback,
                        coveredBadges = represented,
                    ),
                )
            } else {
                matched.add(
                    ResolvedSpecBadge.ExternalText(
                        id = filter.id,
                        name = filter.name,
                        tagColorHex = filter.tagColor,
                        borderColorHex = filter.borderColor,
                        textColorHex = filter.textColor,
                        tagStyle = filter.tagStyle,
                        fallbackBadge = fallback,
                    ),
                )
            }
        }

        for (badge in input.badges) {
            if (badge !in coveredBadges) matched.add(ResolvedSpecBadge.BuiltIn(badge))
        }
        return matched
    }

    /**
     * Encodes a 0..127 BetterFormatter v2 marker id into `\u2063` + 7 bits of `\u200b`/`\u200d` + `\u2063`.
     */
    internal fun encodeMarker(id: Int): String {
        require(id in 0..127) { "marker id must be 0..127" }
        val bits =
            buildString(7) {
                for (bit in 6 downTo 0) {
                    append(if (((id shr bit) and 1) == 1) MARKER_ONE else MARKER_ZERO)
                }
            }
        return "$MARKER_FRAME$bits$MARKER_FRAME"
    }

    /**
     * Synthesizes a BetterFormatter v2 marker string matching `src/protocol.mjs` ids (0..77)
     * from structured [BadgeMatchInput] facts.
     */
    internal fun encodeBetterFormatterMarkers(input: BadgeMatchInput): String {
        val ids = LinkedHashSet<Int>()
        val lowerText = (input.rawText + " " + input.hints.joinToString(" ")).lowercase()

        for (badge in input.badges) {
            when (badge) {
                MediaSpecBadge.UHD_4K -> ids.add(BF_RES_4K)
                MediaSpecBadge.HD_1080P -> ids.add(BF_RES_1080P)
                MediaSpecBadge.HD_720P -> ids.add(BF_RES_720P)
                MediaSpecBadge.SD -> Unit
                MediaSpecBadge.DOLBY_VISION -> ids.add(BF_DV)
                MediaSpecBadge.HDR10_PLUS -> {
                    ids.add(BF_HDR10_PLUS)
                    ids.add(BF_HDR)
                }
                MediaSpecBadge.HDR10 -> {
                    ids.add(BF_HDR10)
                    ids.add(BF_HDR)
                }
                MediaSpecBadge.HLG -> ids.add(BF_HDR)
                MediaSpecBadge.SDR -> ids.add(BF_SDR)
                MediaSpecBadge.DOLBY_ATMOS -> ids.add(BF_ATMOS)
                MediaSpecBadge.DOLBY_TRUEHD -> ids.add(BF_TRUEHD)
                MediaSpecBadge.DOLBY_DIGITAL_PLUS -> ids.add(BF_DD_PLUS)
                MediaSpecBadge.DOLBY_DIGITAL -> ids.add(BF_DD)
                MediaSpecBadge.DTS_X -> ids.add(BF_DTS_X)
                MediaSpecBadge.DTS_HD -> {
                    ids.add(BF_DTS_HD)
                    if ("ma" in lowerText || "master" in lowerText) {
                        ids.add(BF_DTS_HD_MA)
                    }
                }
                MediaSpecBadge.DTS -> ids.add(BF_DTS)
                MediaSpecBadge.CH_7_1 -> ids.add(BF_CH_71)
                MediaSpecBadge.CH_5_1 -> ids.add(BF_CH_51)
                MediaSpecBadge.HEVC_H265,
                MediaSpecBadge.AVC_H264,
                MediaSpecBadge.AV1,
                MediaSpecBadge.VP9,
                MediaSpecBadge.FLAC,
                MediaSpecBadge.AAC,
                MediaSpecBadge.BIT_10,
                MediaSpecBadge.FPS_60,
                -> Unit
            }
        }

        if ("remux" in lowerText) ids.add(BF_REMUX)
        if ("bluray" in lowerText || "blu-ray" in lowerText || "bdmv" in lowerText) ids.add(BF_BLURAY)
        if ("web-dl" in lowerText || "webdl" in lowerText || "webrip" in lowerText) ids.add(BF_WEB)
        if ("imax enhanced" in lowerText || "imax.enhanced" in lowerText) {
            ids.add(BF_IMAX_ENHANCED)
            ids.add(BF_IMAX)
        } else if ("imax" in lowerText) {
            ids.add(BF_IMAX)
        }
        if ("6.1" in lowerText) ids.add(BF_CH_61)
        if ("seadex" in lowerText) ids.add(BF_SEADEX)

        if (ids.isEmpty()) return ""
        return buildString(ids.size * 9) {
            ids.forEach { append(encodeMarker(it)) }
        }
    }

    internal fun buildPlainMatchText(input: BadgeMatchInput): String {
        val tokens = ArrayList<String>(input.badges.size + 2)
        if (input.rawText.isNotBlank()) tokens.add(input.rawText)
        if (input.hints.isNotEmpty()) tokens.add(input.hints.joinToString(" "))
        for (badge in input.badges) {
            tokens.add(badge.canonicalMatchToken())
        }
        return tokens.joinToString(" ").trim()
    }

    private fun compileCached(pattern: String): Regex? {
        regexCache[pattern]?.let { return it.regex }
        val compiled = runCatching { Regex(pattern) }.getOrNull()
        if (regexCache.size >= MAX_REGEX_CACHE_ENTRIES) {
            val firstKey = regexCache.keys.firstOrNull()
            if (firstKey != null) regexCache.remove(firstKey)
        }
        regexCache[pattern] = CompiledPattern(compiled)
        return compiled
    }

    private fun inferFallbackSpecBadge(filter: BadgeFilter): MediaSpecBadge? {
        val key = "${filter.id} ${filter.name}".lowercase()
        return when {
            "4k" in key || "2160" in key -> MediaSpecBadge.UHD_4K
            "1080" in key -> MediaSpecBadge.HD_1080P
            "720" in key -> MediaSpecBadge.HD_720P
            "480" in key || key.endsWith(" sd") -> MediaSpecBadge.SD
            "vision" in key || filter.id == "a-dv" || filter.id == "v-dv" -> MediaSpecBadge.DOLBY_VISION
            "hdr10+" in key || "hdr10p" in key -> MediaSpecBadge.HDR10_PLUS
            "hdr10" in key || filter.id == "v-h10" -> MediaSpecBadge.HDR10
            "hlg" in key -> MediaSpecBadge.HLG
            "sdr" in key -> MediaSpecBadge.SDR
            "hevc" in key || "265" in key -> MediaSpecBadge.HEVC_H265
            "avc" in key || "264" in key -> MediaSpecBadge.AVC_H264
            "av1" in key -> MediaSpecBadge.AV1
            "vp9" in key -> MediaSpecBadge.VP9
            "atmos" in key -> MediaSpecBadge.DOLBY_ATMOS
            "truehd" in key -> MediaSpecBadge.DOLBY_TRUEHD
            "dd+" in key || "ddp" in key || "digital plus" in key -> MediaSpecBadge.DOLBY_DIGITAL_PLUS
            "dolby digital" in key || filter.id == "a-dd" -> MediaSpecBadge.DOLBY_DIGITAL
            "dts:x" in key || "dtsx" in key -> MediaSpecBadge.DTS_X
            "dts-hd" in key || "dtshd" in key || "dtsma" in key -> MediaSpecBadge.DTS_HD
            filter.id == "a-dts" || filter.name.equals("DTS", ignoreCase = true) -> MediaSpecBadge.DTS
            "flac" in key -> MediaSpecBadge.FLAC
            "aac" in key -> MediaSpecBadge.AAC
            "7.1" in key || "71" in filter.id -> MediaSpecBadge.CH_7_1
            "5.1" in key || "51" in filter.id -> MediaSpecBadge.CH_5_1
            "10bit" in key || "10-bit" in key -> MediaSpecBadge.BIT_10
            "60fps" in key -> MediaSpecBadge.FPS_60
            else -> null
        }
    }

    private fun MediaSpecBadge.canonicalMatchToken(): String =
        when (this) {
            MediaSpecBadge.UHD_4K -> "4K 2160p UHD"
            MediaSpecBadge.HD_1080P -> "1080p FHD"
            MediaSpecBadge.HD_720P -> "720p"
            MediaSpecBadge.SD -> "480p SD"
            MediaSpecBadge.DOLBY_VISION -> "Dolby Vision DoVi DV"
            MediaSpecBadge.HDR10_PLUS -> "HDR10+"
            MediaSpecBadge.HDR10 -> "HDR10"
            MediaSpecBadge.HLG -> "HLG"
            MediaSpecBadge.SDR -> "SDR"
            MediaSpecBadge.HEVC_H265 -> "HEVC H.265 H265 x265"
            MediaSpecBadge.AVC_H264 -> "AVC H.264 H264 x264"
            MediaSpecBadge.AV1 -> "AV1"
            MediaSpecBadge.VP9 -> "VP9"
            MediaSpecBadge.DOLBY_ATMOS -> "Dolby Atmos"
            MediaSpecBadge.DOLBY_TRUEHD -> "TrueHD"
            MediaSpecBadge.DOLBY_DIGITAL_PLUS -> "Dolby Digital Plus DDP"
            MediaSpecBadge.DOLBY_DIGITAL -> "Dolby Digital AC3"
            MediaSpecBadge.DTS_X -> "DTS:X"
            MediaSpecBadge.DTS_HD -> "DTS-HD"
            MediaSpecBadge.DTS -> "DTS"
            MediaSpecBadge.FLAC -> "FLAC"
            MediaSpecBadge.AAC -> "AAC"
            MediaSpecBadge.CH_7_1 -> "7.1"
            MediaSpecBadge.CH_5_1 -> "5.1"
            MediaSpecBadge.BIT_10 -> "10Bit"
            MediaSpecBadge.FPS_60 -> "60fps"
        }

    // BetterFormatter v2 protocol.mjs marker IDs (0..77)
    private const val BF_REMUX = 0
    private const val BF_BLURAY = 1
    private const val BF_WEB = 2
    private const val BF_RES_4K = 12
    private const val BF_RES_1080P = 13
    private const val BF_RES_720P = 14
    private const val BF_SDR = 15
    private const val BF_HDR = 16
    private const val BF_HDR10 = 17
    private const val BF_HDR10_PLUS = 18
    private const val BF_DV = 19
    private const val BF_IMAX = 20
    private const val BF_IMAX_ENHANCED = 21
    private const val BF_ATMOS = 22
    private const val BF_TRUEHD = 23
    private const val BF_DD_PLUS = 24
    private const val BF_DD = 25
    private const val BF_DTS_X = 26
    private const val BF_DTS_HD_MA = 27
    private const val BF_DTS_HD = 28
    private const val BF_DTS = 29
    private const val BF_CH_51 = 30
    private const val BF_CH_61 = 31
    private const val BF_CH_71 = 32
    private const val BF_SEADEX = 33
}
