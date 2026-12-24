package com.yfuse.core.ducklog

import com.yfuse.core.personal.PersonalCollection
import com.yfuse.core.trakt.TraktPage
import com.yfuse.core.trakt.libraryMedia
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.time.Instant

/** Null means that the service does not provide the hint. Never skip a read on that basis. */
internal fun JsonObject.activityFor(collection: PersonalCollection?): String? {
    fun field(
        section: String,
        name: String,
    ): String? {
        val value = (this[section] as? JsonObject)?.get(name) as? JsonPrimitive
        return value?.contentOrNull?.takeIf { it.isNotBlank() }
    }

    fun times(key: String): String? {
        val movies = field("movies", key) ?: return null
        val episodes = field("episodes", key) ?: return null
        return "$movies/$episodes"
    }
    return when (collection) {
        PersonalCollection.Favorite -> field("favorites", "updated_at")
        PersonalCollection.WatchLater -> field("watchlist", "updated_at")
        PersonalCollection.History -> times("watched_at")
        null -> times("paused_at")
    }
}

/**
 * The service reports a percentage, never a duration. Keep it separate from the local
 * playback store, and resolve it against the actual version selected at launch.
 */
class DucklogResumeCache {
    private data class Point(
        val time: Long,
        val percent: Double,
    )

    private class Snapshot(
        val ticket: Any,
        val current: () -> Boolean,
        val positions: Map<String, Point>,
    )

    @Volatile private var snapshot: Snapshot? = null

    internal fun clear(ticket: Any) {
        if (snapshot?.ticket === ticket) snapshot = null
    }

    internal suspend fun replace(
        ticket: Any,
        current: () -> Boolean,
        now: Long,
        read: suspend (Int) -> TraktPage,
    ) {
        val points = mutableMapOf<String, Point>()
        for (page in 1..200) {
            if (!current()) return
            val response = read(page)
            if (!current()) return
            for (item in response.items) {
                if (item.type != "episode" && item.type != "movie") continue
                val progress = item.progress?.takeIf { it > 0.0 && it < 100.0 } ?: continue
                val timestamp = item.pausedAt ?: continue
                val time = runCatching { Instant.parse(timestamp).toEpochMilli() }.getOrNull() ?: continue
                if (time <= 0 || time > now + 300_000L) continue
                val point = Point(time, progress)
                for (key in item.libraryMedia()?.aliases().orEmpty()) {
                    if ((points[key]?.time ?: 0L) < time) points[key] = point
                }
            }
            if (!response.hasNext) {
                if (current()) snapshot = Snapshot(ticket, current, points)
                return
            }
        }
        error("Ducklog 续播清单过大")
    }

    internal fun position(
        type: String,
        mediaKey: String,
        aliases: List<String>,
        durationMs: Long,
        localTime: Long?,
    ): Long? {
        val loaded = snapshot ?: return null
        if (durationMs <= 0L || !loaded.current()) return null
        val kind = type.lowercase()
        val latest =
            (aliases + mediaKey)
                .mapNotNull { loaded.positions["$kind:$it"] }
                .maxByOrNull { it.time } ?: return null
        if (localTime != null && localTime >= latest.time) return null
        return (durationMs * (latest.percent / 100.0)).toLong().takeIf { it in 1 until durationMs }
    }
}
