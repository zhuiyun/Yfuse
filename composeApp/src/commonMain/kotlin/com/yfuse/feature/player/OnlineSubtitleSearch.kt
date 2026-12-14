package com.yfuse.feature.player

import kotlin.math.abs

enum class OnlineSubtitleFilter(
    val label: String,
) {
    All("全部"),
    Simplified("简体"),
    Traditional("繁体"),
    Bilingual("双语"),
}

data class OnlineSubtitleResult(
    val id: String,
    val name: String,
    val format: String,
    val language: String,
    val filters: Set<OnlineSubtitleFilter>,
    val durationMs: Long,
    val hint: String? = null,
)

data class OnlineSubtitleState(
    val query: String,
    val filter: OnlineSubtitleFilter = OnlineSubtitleFilter.All,
    val searching: Boolean = false,
    val loadingId: String? = null,
    val activating: Boolean = false,
    val results: List<OnlineSubtitleResult> = emptyList(),
    val message: String? = null,
    val appliedId: String? = null,
) {
    val busy: Boolean get() = searching || loadingId != null
}

data class OnlineSubtitleActions(
    val onQuery: (String) -> Unit = {},
    val onSearch: () -> Unit = {},
    val onFilter: (OnlineSubtitleFilter) -> Unit = {},
    val onLoad: (String) -> Unit = {},
    val onCancel: () -> Unit = {},
    val onApplied: () -> Unit = {},
)

private val episodeTag = Regex("""(?i)S(\d{1,3})[ ._-]*E(\d{1,4})(?!\d)""")
private val yearTag = Regex("""\b(?:19|20)\d{2}\b""")
private val releaseTag = Regex("""(?i)(?:^|[ ._-])(2160p|1080p|720p|bluray|web[ ._-]?dl|remux)(?:[ ._-]|$)""")
private val videoSuffix = Regex("""(?i)\.(?:mkv|mp4|m4v|mov|avi|ts|m2ts|iso|webm|flv|rmvb|wmv)$""")
private val unsafeQuery = Regex("""(?i)://|[/\\?#]|(?:token|password|api[_-]?key|authorization)\s*[:=]""")

internal const val MAX_SUBTITLE_QUERY = 120

internal fun String.validSubtitleQuery(): Boolean =
    isNotBlank() && length <= MAX_SUBTITLE_QUERY && !unsafeQuery.containsMatchIn(this) && none { it.isISOControl() }

/** Only the visible, editable title leaves the device, and only on an explicit search. */
internal fun PlayerMediaItem.subtitleQuery(): String {
    val base = seriesName?.takeIf(String::isNotBlank) ?: title
    if (unsafeQuery.containsMatchIn(base) || base.any { it.isISOControl() }) return ""
    val name =
        base.trim().replace(videoSuffix, "").let { value ->
            val cut = releaseTag.find(value)?.range?.first ?: value.length
            value.take(cut).replace(Regex("""[._]+"""), " ").trim()
        }
    if (name.isBlank()) return ""
    val episode = episodeNumber
    val tag =
        when {
            episode != null && episode > 0 -> {
                val season = seasonNumber?.takeIf { it >= 0 }?.let { "S" + it.toString().padStart(2, '0') }.orEmpty()
                season + "E" + episode.toString().padStart(2, '0')
            }
            year != null && year in 1880..2100 && !name.contains(year.toString()) -> year.toString()
            else -> ""
        }
    val titleOnly = if (episode != null) name.replace(episodeTag, "").trim() else name
    return if (tag.isEmpty()) {
        titleOnly.take(MAX_SUBTITLE_QUERY)
    } else {
        (titleOnly.take(MAX_SUBTITLE_QUERY - tag.length - 1).trimEnd() + " " + tag).trim()
    }
}

internal fun rankOnlineSubtitles(
    results: List<OnlineSubtitleResult>,
    item: PlayerMediaItem,
    durationMs: Long,
): List<OnlineSubtitleResult> {
    val runtime = durationMs.takeIf { it > 0 } ?: item.durationMsHint
    val version =
        item.activeVersion
            ?.label
            .orEmpty()
            .lowercase()
    val title =
        (item.seriesName ?: item.title)
            .replace(videoSuffix, "")
            .split(releaseTag, limit = 2)
            .first()
            .filter(Char::isLetterOrDigit)
            .lowercase()
    val ranked =
        results.map { result ->
            val episode = episodeTag.find(result.name)?.groupValues
            val wrongEpisode =
                episode != null &&
                    item.episodeNumber != null &&
                    (
                        episode[2].toIntOrNull() != item.episodeNumber ||
                            item.seasonNumber != null &&
                            episode[1].toIntOrNull() != item.seasonNumber
                    )
            val year = yearTag.find(result.name)?.value?.toIntOrNull()
            val wrongYear = item.episodeNumber == null && year != null && item.year != null && year != item.year
            val delta = if (runtime > 0 && result.durationMs > 0) abs(runtime - result.durationMs) else null
            val warning =
                when {
                    wrongEpisode -> "季集不符"
                    wrongYear -> "年份不符"
                    delta != null && delta > maxOf(30_000L, runtime / 20) -> "可能不同步"
                    else -> null
                }
            var score = if (warning != null) -100 else 0
            if (title.length >= 2 && title in result.name.filter(Char::isLetterOrDigit).lowercase()) score += 10
            if (episode != null && item.episodeNumber != null && !wrongEpisode) score += 26
            if (year != null && year == item.year) score += 6
            if (result.filters.isNotEmpty()) score += 18
            if (OnlineSubtitleFilter.Simplified in result.filters) score += 4
            if (OnlineSubtitleFilter.Bilingual in result.filters) score += 2
            if (delta != null && delta <= 15_000L) score += 22
            if (releaseTag
                    .find(result.name)
                    ?.groupValues
                    ?.get(1)
                    ?.lowercase()
                    ?.let { it in version } == true
            ) {
                score += 3
            }
            score to result.copy(hint = warning ?: "推荐".takeIf { score >= 40 && result.filters.isNotEmpty() })
        }
    return ranked.sortedByDescending { it.first }.map { it.second }
}
