package com.yfuse.feature.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.yfuse.core.data.TheOtherDbRepository
import com.yfuse.core.model.PlaybackSegment
import com.yfuse.core.model.PlaybackSegmentType
import com.yfuse.core.model.matchOnlineSkipSegments
import com.yfuse.core.network.IntroDbApi
import com.yfuse.core.network.IntroDbQuery
import com.yfuse.core.network.TheOtherDbQuery
import com.yfuse.core.network.TheOtherDbVersion

/** Episode-owned TMDB ids are never mistaken for the parent show's TMDB id. */
internal fun PlayerMediaItem.onlineSkipQuery(): TheOtherDbQuery? =
    introDbQuery(0L)?.let { query -> query.tmdb?.let { TheOtherDbQuery(it, query.season, query.episode) } }

/** Only show-level identities can be used alongside season and episode. */
internal fun PlayerMediaItem.introDbQuery(durationMs: Long): IntroDbQuery? {
    val tv =
        seriesId != null ||
            seriesKey != null ||
            episodeNumber != null ||
            mediaType.equals("Episode", true) ||
            mediaType.equals("tv", true)
    val season = if (tv) seasonNumber?.takeIf { it >= 0 } ?: return null else null
    val episode = if (tv) episodeNumber?.takeIf { it > 0 } ?: return null else null
    val keys =
        if (tv) {
            val suffix = "/s${season}e$episode"
            listOfNotNull(seriesKey?.removePrefix("provider:")) +
                (matchKeys + watchKey).filter { it.endsWith(suffix) }.map { it.removeSuffix(suffix) }
        } else {
            providerIds.map { (key, value) -> "${key.lowercase()}:$value" } + matchKeys + watchKey
        }

    fun id(provider: String): String? =
        keys.firstNotNullOfOrNull {
            it
                .takeIf { key ->
                    key.startsWith("$provider:")
                }?.substringAfter(':')
                ?.removePrefix(if (tv) "tv:" else "movie:")
        }
    val tmdb = id("tmdb")?.toLongOrNull()?.takeIf { it > 0 }
    val tvdb = id("tvdb")?.toLongOrNull()?.takeIf { it > 0 }
    val imdb = id("imdb")?.takeIf { it.matches(Regex("tt[0-9]{7,8}")) }
    if (tmdb == null && tvdb == null && imdb == null) return null
    return IntroDbQuery(tmdb, tvdb, imdb, season, episode, durationMs)
}

internal data class OnlineSkipMarkers(
    val segments: List<PlaybackSegment> = emptyList(),
    val status: String = "等待在线标记",
    val sources: Map<PlaybackSegmentType, String> = emptyMap(),
)

/** Re-keying clears results synchronously and cancels the previous source's in-flight request. */
@Composable
internal fun rememberOnlineSkipMarkers(
    item: PlayerMediaItem?,
    durationMs: Long,
    enabled: Boolean,
    repository: TheOtherDbRepository,
    intro: IntroDbApi? = null,
): OnlineSkipMarkers {
    val query = remember(item) { item?.onlineSkipQuery() }
    var versions by remember(item?.id, item?.serverId, item?.versionId, item?.url, query, enabled) {
        mutableStateOf<List<TheOtherDbVersion>?>(null)
    }
    var finished by remember(item?.id, item?.serverId, item?.versionId, item?.url, query, enabled) {
        mutableStateOf(false)
    }
    LaunchedEffect(item?.id, item?.serverId, item?.versionId, item?.url, query, enabled, repository) {
        if (enabled && query != null) {
            versions = repository.versions(query)
            finished = true
        }
    }
    val lookup =
        remember(item, durationMs, enabled, intro) {
            if (enabled && intro != null) item?.introDbQuery(durationMs) else null
        }
    var community by remember(item?.id, item?.serverId, item?.versionId, item?.url, lookup) {
        mutableStateOf<Map<PlaybackSegment, String>?>(null)
    }
    LaunchedEffect(item?.id, item?.serverId, item?.versionId, item?.url, lookup, intro) {
        if (lookup != null && durationMs > 0L) community = intro?.markers(lookup)
    }
    val exact =
        remember(versions, query, durationMs, enabled) {
            if (enabled &&
                query != null
            ) {
                matchOnlineSkipSegments(versions.orEmpty(), query, durationMs)
            } else {
                emptyList()
            }
        }
    val selected =
        remember(exact, community) {
            val matches = exact.associateWith { "TheOtherDB" }.toMutableMap()
            community.orEmpty().forEach { (segment, provider) ->
                if (exact.none { it.type == segment.type }) matches[segment] = provider
            }
            matches
        }
    val status =
        when {
            !enabled -> "在线获取已关闭"
            query == null && lookup == null -> "缺少作品编号或季集信息，可手动设置"
            durationMs <= 0L -> "等待视频时长以匹配版本"
            selected.isNotEmpty() -> "已匹配 ${selected.values.distinct().joinToString(" / ")} 标记"
            (query != null && !finished) || (lookup != null && community == null) -> "正在获取在线标记"
            versions == null && community == null -> "在线获取失败，仍可手动设置"
            else -> "暂无匹配此版本的在线标记"
        }
    return OnlineSkipMarkers(selected.keys.toList(), status, selected.mapKeys { it.key.type })
}
