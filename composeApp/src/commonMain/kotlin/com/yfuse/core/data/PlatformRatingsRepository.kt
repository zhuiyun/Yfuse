package com.yfuse.core.data

import com.yfuse.core.model.MediaRating
import com.yfuse.core.model.RatingSource
import com.yfuse.core.model.validRatings
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Public media IDs only. This client has no account/server authentication interceptors. */
class PlatformRatingsRepository(
    private val publicClient: HttpClient,
    private val tmdb: TmdbRepository,
    private val now: () -> Long = System::currentTimeMillis,
    private val parsingDispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    private data class Cached(
        val ratings: List<MediaRating>,
        val expires: Long,
    )

    private val mutex = Mutex()
    private val cache = linkedMapOf<String, Cached>()

    suspend fun ratings(
        type: String,
        providerIds: Map<String, String>,
    ): List<MediaRating> {
        val kind =
            when (type) {
                "Movie" -> "movie"
                "Series" -> "tv"
                else -> return emptyList()
            }

        fun id(name: String) = providerIds.entries.firstOrNull { it.key.equals(name, true) }?.value
        val tmdbId = id("tmdb")?.toIntOrNull()?.takeIf { it > 0 }
        val imdbId = id("imdb")?.takeIf(::validImdbId)
        if (tmdbId == null && imdbId == null) return emptyList()
        val key = "$kind:$tmdbId:$imdbId"
        return mutex.withLock {
            cache[key]?.takeIf { it.expires > now() }?.let { return@withLock it.ratings }
            val result =
                coroutineScope {
                    val identity = async { tmdbId?.let { safeOptional { tmdb.ratingIdentity(kind, it) } } }
                    val imdb =
                        async {
                            val exactImdb = imdbId ?: identity.await()?.second?.takeIf(::validImdbId)
                            exactImdb?.let { exactId ->
                                safeOptional {
                                    val cinemetaType = if (kind == "tv") "series" else "movie"
                                    val response =
                                        publicClient.get(
                                            "https://v3-cinemeta.strem.io/meta/$cinemetaType/$exactId.json",
                                        )
                                    val payload = response.bodyAsText()
                                    withContext(parsingDispatcher) { parseCinemetaRating(payload, exactId) }
                                }
                            }
                        }
                    listOfNotNull(identity.await()?.first, imdb.await()).validRatings()
                }
            cache.remove(key)
            // Failed/missing sources retry soon; successful metadata is shared by carousel and detail.
            val ttl =
                when {
                    result.size == 2 -> 21_600_000L
                    result.isNotEmpty() -> 300_000L
                    else -> 30_000L
                }
            cache[key] = Cached(result, now() + ttl)
            while (cache.size > 128) cache.remove(cache.keys.first())
            result
        }
    }
}

private suspend fun <T> safeOptional(block: suspend () -> T): T? =
    try {
        withTimeoutOrNull(6_000) { block() }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

internal fun validImdbId(id: String): Boolean = Regex("tt[0-9]{5,12}").matches(id)

internal fun parseCinemetaRating(
    payload: String,
    expectedId: String,
): MediaRating? =
    runCatching {
        if (!validImdbId(expectedId)) return null
        val meta = Json.parseToJsonElement(payload).jsonObject["meta"]?.jsonObject ?: return null
        if (meta["id"]?.jsonPrimitive?.contentOrNull != expectedId) return null
        meta["imdbRating"]
            ?.jsonPrimitive
            ?.doubleOrNull
            ?.let { MediaRating(RatingSource.Imdb, it) }
            ?.takeIf { it.valid }
    }.getOrNull()
