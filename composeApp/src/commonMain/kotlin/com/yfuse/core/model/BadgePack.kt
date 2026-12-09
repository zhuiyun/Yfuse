package com.yfuse.core.model

import kotlinx.serialization.Serializable

/**
 * Fusion Filters / CapyPlayer / BetterFormatter compatible external badge pack JSON schema.
 *
 * Both `9mousaa/BetterFormatter` (legacy & modern) and `xinyue4capyplayer.json` share this
 * top-level `{ "groups": [...], "filters": [...] }` document format.
 */
@Serializable
data class BadgePackDocument(
    val groups: List<BadgeGroup> = emptyList(),
    val filters: List<BadgeFilter> = emptyList(),
)

@Serializable
data class BadgeGroup(
    val id: String,
    val name: String,
    val color: String = TRANSPARENT_HEX,
    val borderColor: String = TRANSPARENT_HEX,
    val isExpanded: Boolean = true,
)

@Serializable
data class BadgeFilter(
    val id: String,
    val groupId: String = "",
    val name: String,
    val pattern: String = "",
    val imageURL: String = "",
    val tagColor: String = TRANSPARENT_HEX,
    val borderColor: String = TRANSPARENT_HEX,
    val textColor: String = TRANSPARENT_HEX,
    val tagStyle: String = DEFAULT_TAG_STYLE,
    val isEnabled: Boolean = true,
    val type: String = FILTER_TYPE,
) {
    companion object {
        const val FILTER_TYPE = "filter"
        const val DEFAULT_TAG_STYLE = "filled and bordered"
    }
}

/**
 * Lightweight metadata stored in preferences index (separate from the potentially large
 * [BadgePackDocument] payload cached in dedicated storage).
 */
@Serializable
data class BadgePackSummary(
    val id: String,
    val name: String,
    val sourceUrl: String? = null,
    val importedAtEpochMs: Long = 0L,
    val groupCount: Int = 0,
    val filterCount: Int = 0,
    val disabledGroupIds: Set<String> = emptySet(),
) {
    fun isGroupEnabled(groupId: String): Boolean = groupId.isBlank() || groupId !in disabledGroupIds
}

/**
 * Fully loaded external badge pack combining [summary] metadata and its parsed [document].
 */
data class ImportedBadgePack(
    val summary: BadgePackSummary,
    val document: BadgePackDocument,
) {
    val id: String get() = summary.id
    val name: String get() = summary.name
    val sourceUrl: String? get() = summary.sourceUrl
    val disabledGroupIds: Set<String> get() = summary.disabledGroupIds

    fun isGroupEnabled(groupId: String): Boolean = summary.isGroupEnabled(groupId)
}

/**
 * Render-ready badge item emitted by [BadgePackMatcher.resolve].
 *
 * UI layers render [ExternalImage] via Coil (supporting both PNG and SVG), [ExternalText] as a
 * styled pill, and [BuiltIn] via the native vector [MediaSpecBadge] renderer.
 */
sealed interface ResolvedSpecBadge {
    val accessibilityLabel: String

    data class ExternalImage(
        val id: String,
        val name: String,
        val imageUrl: String,
        val tagColorHex: String = TRANSPARENT_HEX,
        val borderColorHex: String = TRANSPARENT_HEX,
        val textColorHex: String = TRANSPARENT_HEX,
        val tagStyle: String = BadgeFilter.DEFAULT_TAG_STYLE,
        val fallbackBadge: MediaSpecBadge? = null,
        val coveredBadges: Set<MediaSpecBadge> = emptySet(),
    ) : ResolvedSpecBadge {
        override val accessibilityLabel: String get() = name
    }

    data class ExternalText(
        val id: String,
        val name: String,
        val tagColorHex: String = TRANSPARENT_HEX,
        val borderColorHex: String = TRANSPARENT_HEX,
        val textColorHex: String = TRANSPARENT_HEX,
        val tagStyle: String = BadgeFilter.DEFAULT_TAG_STYLE,
        val fallbackBadge: MediaSpecBadge? = null,
    ) : ResolvedSpecBadge {
        override val accessibilityLabel: String get() = name
    }

    data class BuiltIn(
        val badge: MediaSpecBadge,
    ) : ResolvedSpecBadge {
        override val accessibilityLabel: String get() = badge.name
    }
}

/**
 * Combined structured + raw text input fed into [BadgePackMatcher].
 */
data class BadgeMatchInput(
    val badges: List<MediaSpecBadge>,
    val rawText: String = "",
    val hints: Set<String> = emptySet(),
)

fun SourceInfo.toBadgeMatchInput(
    title: String? = null,
    fileName: String? = null,
): BadgeMatchInput {
    val badges = toSpecBadges()
    val raw =
        listOfNotNull(
            title,
            fileName,
            quality,
            rangeLabel,
            videoRange,
            videoCodec,
            container,
            frameRate,
            audioCodecs.joinToString(" ").takeIf(String::isNotBlank),
            videoBitDepth?.let { "${it}bit" },
            maxAudioChannels?.let { channels ->
                when {
                    channels >= 8 -> "7.1"
                    channels >= 6 -> "5.1"
                    else -> null
                }
            },
        ).joinToString(" ")
    return BadgeMatchInput(badges = badges, rawText = raw)
}

fun MediaVersion.toBadgeMatchInput(title: String? = null): BadgeMatchInput {
    val badges = toSpecBadges()
    val raw =
        listOfNotNull(
            title,
            name,
            path,
            videoType,
            container,
            videoCodec,
            videoRange,
            video?.displayTitle,
            video?.codec,
            video?.profile,
            video?.videoRange,
            video?.bitDepth?.let { "${it}bit" },
            audioTracks
                .joinToString(" ") { track ->
                    listOfNotNull(track.displayTitle, track.codec, track.profile, track.channels, track.language)
                        .joinToString(" ")
                }.takeIf(String::isNotBlank),
            subtitleTracks
                .joinToString(" ") { track ->
                    listOfNotNull(track.title, track.language, track.codec).joinToString(" ")
                }.takeIf(String::isNotBlank),
        ).joinToString(" ")
    return BadgeMatchInput(badges = badges, rawText = raw)
}

fun List<MediaSpecBadge>.toBadgeMatchInput(rawText: String = ""): BadgeMatchInput =
    BadgeMatchInput(badges = this, rawText = rawText)

internal const val TRANSPARENT_HEX = "#00000000"
