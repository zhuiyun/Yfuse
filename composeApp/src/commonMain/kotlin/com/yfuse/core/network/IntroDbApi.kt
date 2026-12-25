package com.yfuse.core.network

import com.yfuse.core.model.PlaybackSegment
import com.yfuse.core.model.PlaybackSegmentType
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

internal data class IntroDbQuery(
    val tmdb: Long?,
    val tvdb: Long?,
    val imdb: String?,
    val season: Int?,
    val episode: Int?,
    val durationMs: Long,
) {
    val type get() = if (season == null) "movie" else "tv"
}

@Serializable
private data class RangeMs(
    @SerialName("start_ms") val start: Long? = null,
    @SerialName("end_ms") val end: Long? = null,
) {
    fun intro(duration: Long): PlaybackSegment? {
        val from = start ?: 0L
        val to = end ?: return null
        if (from < 0 || to !in 1 until duration / 3 || to - from !in 5_000L..600_000L) return null
        return PlaybackSegment(PlaybackSegmentType.Intro, from, to)
    }

    fun credits(duration: Long): PlaybackSegment? {
        val from = start ?: return null
        if (from !in (duration * 4 / 5) until duration || duration - from !in 5_000L..600_000L) return null
        // Only a terminal range may advance the queue. Leave mid-credit scenes intact.
        if (end != null && end !in (duration - 2_000)..(duration + 2_000)) return null
        return PlaybackSegment(PlaybackSegmentType.Credits, from, null)
    }
}

@Serializable
private data class TheIntroResponse(
    val type: String,
    @SerialName("tvdb_id") val tvdb: Long,
    val season: Int? = null,
    val episode: Int? = null,
    val intro: List<RangeMs>? = null,
    val credits: List<RangeMs>? = null,
)

@Serializable
private data class IntroResponse(
    @SerialName("imdb_id") val imdb: String,
    @SerialName("media_type") val type: String,
    val season: Int? = null,
    val episode: Int? = null,
    val intro: RangeMs? = null,
    val outro: RangeMs? = null,
    @SerialName("post_credits") val scene: JsonObject? = null,
    @SerialName("no_intro") val noIntro: Boolean = false,
    @SerialName("no_outro") val noOutro: Boolean = false,
)

/** Uses the anonymous marker client. No playback URL, credentials or local title are sent. */
internal class IntroDbApi(
    private val client: HttpClient,
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun markers(query: IntroDbQuery): Map<PlaybackSegment, String> {
        if (query.durationMs !in 1L..36_000_000L) return emptyMap()
        val result = mutableMapOf<PlaybackSegment, String>()
        val first = read(query, theIntro = true)
        first.forEach { result[it] = "TheIntroDB" }
        if (first.size < 2 && query.imdb != null && query.season != 0) {
            read(query, theIntro = false).forEach { marker ->
                if (first.none { it.type == marker.type }) result[marker] = "IntroDB"
            }
        }
        return result
    }

    private suspend fun read(
        query: IntroDbQuery,
        theIntro: Boolean,
    ): List<PlaybackSegment> {
        val url = if (theIntro) "https://api.theintrodb.org/v4/media" else "https://api.introdb.app/segments"
        return try {
            val response =
                client.get(url) {
                    if (theIntro) {
                        when {
                            query.tvdb != null -> parameter("tvdb_id", query.tvdb)
                            query.tmdb != null -> parameter("tmdb_id", query.tmdb)
                            else -> parameter("imdb_id", query.imdb)
                        }
                        parameter("duration_ms", query.durationMs)
                    } else {
                        parameter("imdb_id", query.imdb)
                        if (query.season == null) parameter("is_movie", true)
                    }
                    query.season?.let { parameter("season", it) }
                    query.episode?.let { parameter("episode", it) }
                }
            if (response.status.value != 200) return emptyList()
            val raw = response.bodyAsText()
            if (raw.length > 64_000) return emptyList()
            val duration = query.durationMs
            if (theIntro) {
                val data = json.decodeFromString<TheIntroResponse>(raw)
                if (data.type != query.type ||
                    data.tvdb <= 0 ||
                    (query.tvdb != null && data.tvdb != query.tvdb) ||
                    data.season != query.season ||
                    data.episode != query.episode
                ) {
                    return emptyList()
                }
                listOfNotNull(
                    data.intro
                        .orEmpty()
                        .singleOrNull()
                        ?.intro(duration),
                    data.credits
                        .orEmpty()
                        .mapNotNull { it.credits(duration) }
                        .singleOrNull(),
                )
            } else {
                val data = json.decodeFromString<IntroResponse>(raw)
                if (data.type != query.type ||
                    data.imdb != query.imdb ||
                    (query.season != null && (data.season != query.season || data.episode != query.episode))
                ) {
                    return emptyList()
                }
                listOfNotNull(
                    data.intro?.takeUnless { data.noIntro }?.intro(duration),
                    data.outro?.takeUnless { data.noOutro || data.scene != null }?.credits(duration),
                )
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptyList()
        }
    }
}
