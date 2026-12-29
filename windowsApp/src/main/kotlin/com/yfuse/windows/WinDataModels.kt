package com.yfuse.windows

import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import java.time.LocalDate
import java.util.UUID

@Serializable
data class WinServerConfig(
    val id: String,
    val name: String,
    val baseUrl: String,
    val username: String = "",
    val userId: String = "",
    @Transient val accessToken: String = "",
    val serverKind: String = "Emby",
    val movies: Int? = null,
    val series: Int? = null,
    val deviceId: String = "",
    val iconEmoji: String? = null,
    val iconTint: Long? = null,
    val note: String? = null,
    val aggregateEnabled: Boolean? = null,
    val routes: List<com.yfuse.core.model.ServerRoute> = emptyList(),
) {
    override fun toString() = "WinServerConfig($id, $serverKind)"
}

@Serializable
data class WinMediaItem(
    val id: String,
    val serverId: String,
    val title: String,
    val type: String = "Movie",
    val year: Int? = null,
    val overview: String = "",
    val isFavorite: Boolean = false,
    val played: Boolean = false,
    val playedPercentage: Double? = null,
    val durationMs: Long = 0,
    val positionMs: Long = 0,
    val lastPlayed: Long = 0,
    val ids: Map<String, String> = emptyMap(),
    val seriesId: String? = null,
    val season: Int? = null,
    val episode: Int? = null,
    val imageId: String = id,
    val premiere: String? = null,
    val introStart: Long? = null,
    val introEnd: Long? = null,
    val creditsStart: Long? = null,
    val rating: Double? = null,
    val unplayed: Int? = null,
    val hasBackdrop: Boolean = false,
    val genres: List<String> = emptyList(),
) {
    val key get() = "$serverId:$id"
    val isEpisode get() = type == "Episode"
    val isSeries get() = type == "Series"
    val episodeLabel get() = if (isEpisode) "S${season ?: 0}E${episode ?: 0}" else ""

    fun aliases(): Set<String> = ids.map { (k, v) -> "$type:$k:$v:$episodeLabel" }.toSet()

    fun matches(other: WinMediaItem) =
        key == other.key ||
            (
                (serverId == "ducklog" || other.serverId == "ducklog") &&
                    ids.isNotEmpty() &&
                    aliases().any { it in other.aliases() }
            )
}

@Serializable
data class WinHistoryEntry(
    val mediaId: String,
    val serverId: String,
    val title: String,
    val type: String = "Movie",
    val year: Int? = null,
    val progressPercent: Double = 0.0,
    val completed: Boolean = false,
    val updatedAtEpochMs: Long = 0L,
    val media: WinMediaItem? = null,
) {
    fun item() = media ?: WinMediaItem(mediaId, serverId, title, type, year)

    val key get() = "$serverId:$mediaId"

    fun historyKeys() = listOf(key) + item().aliases().map { "external:$it" }
}

internal fun WinMediaItem.history() =
    WinHistoryEntry(
        id,
        serverId,
        title,
        type,
        year,
        if (played) 100.0 else (playedPercentage ?: 0.0).coerceIn(0.0, 100.0),
        played,
        lastPlayed,
        this,
    )

@Serializable
data class WinCalendarEntry(
    val id: String,
    val title: String,
    val episodeLabel: String,
    val airDate: String,
    val platform: String = "",
    val inLibrary: Boolean = false,
    val serverId: String? = null,
)

@Serializable
data class WinAppearance(
    val theme: String = "Dark",
    val glass: String = "Liquid",
    val reduceTransparency: Boolean = false,
    val reduceMotion: Boolean = false,
    val largeText: Boolean = false,
    val posterWidth: Int = 151,
    val showFeature: Boolean = true,
    val wallpaper: String? = null,
    val motionTheme: String = "Classic",
    val posterNames: Boolean = false,
    val posterRatingBadge: Boolean = true,
    val posterWatchedBadge: Boolean = true,
)

@Serializable
data class WinAppSnapshot(
    val servers: List<WinServerConfig> = emptyList(),
    val activeServerId: String? = null,
    val history: List<WinHistoryEntry> = emptyList(),
    val favorites: List<WinMediaItem> = emptyList(),
    val watchlist: List<WinMediaItem> = emptyList(),
    val calendar: List<WinCalendarEntry> = emptyList(),
    val ducklogUsername: String? = null,
    val ducklogEnabled: Boolean = false,
    val deviceId: String = UUID.randomUUID().toString(),
    val hiddenHistory: Map<String, Long> = emptyMap(),
    val autoSkip: Boolean = false,
    val onlineMarkers: Boolean = false,
    val viewingSessions: List<com.yfuse.core.personal.LocalViewingSession> = emptyList(),
    val appearance: WinAppearance = WinAppearance(),
    val homeShelfOrder: List<String> = emptyList(),
    val hiddenHomeShelves: Set<String> = emptySet(),
    val homePage: String = "all",
) {
    val active get() = servers.firstOrNull { it.id == activeServerId } ?: servers.firstOrNull()

    fun withoutServer(id: String): WinAppSnapshot {
        val remaining = servers.filterNot { it.id == id }
        return copy(
            servers = remaining,
            activeServerId = remaining.firstOrNull { it.id == active?.id }?.id ?: remaining.firstOrNull()?.id,
            history = history.filterNot { it.serverId == id },
            viewingSessions = viewingSessions.filterNot { it.media.serverId == id },
            favorites = favorites.filterNot { it.serverId == id },
            watchlist = watchlist.filterNot { it.serverId == id },
            calendar = calendar.filterNot { it.serverId == id },
            hiddenHistory = hiddenHistory.filterKeys { !it.startsWith("$id:") },
        )
    }

    fun removeHistory(
        entries: List<WinHistoryEntry>,
        now: Long,
    ): WinAppSnapshot {
        val removed = entries.map { it.key }.toSet()
        return copy(
            history = history.filterNot { it.key in removed },
            viewingSessions = viewingSessions.filterNot { it.media.mediaKey in removed },
            hiddenHistory =
                hiddenHistory +
                    entries.flatMap { entry ->
                        entry.historyKeys().map { it to maxOf(now, entry.updatedAtEpochMs) }
                    },
        )
    }

    fun mergeHistory(incoming: List<WinHistoryEntry>): WinAppSnapshot {
        val next =
            (
                history +
                    incoming.filter { entry ->
                        entry.historyKeys().none { key -> (hiddenHistory[key] ?: -1L) >= entry.updatedAtEpochMs }
                    }
            ).sortedByDescending { it.updatedAtEpochMs }
                .distinctBy { it.key }
        return copy(history = next, hiddenHistory = hiddenHistory - next.map { it.key }.toSet())
    }

    fun recent() =
        history
            .sortedByDescending { it.updatedAtEpochMs }
            .distinctBy {
                it.media?.seriesId?.let { show -> "${it.serverId}:series:$show" } ?: it.key
            }.take(12)
}

internal fun calendarEntry(
    title: String,
    episode: String,
    date: String,
): WinCalendarEntry {
    require(title.isNotBlank() && episode.isNotBlank()) { "请填写剧名和集数" }
    val day = runCatching { LocalDate.parse(date.trim()) }.getOrNull() ?: error("日期须为有效的 yyyy-MM-dd")
    return WinCalendarEntry(UUID.randomUUID().toString(), title.trim(), episode.trim(), day.toString())
}
