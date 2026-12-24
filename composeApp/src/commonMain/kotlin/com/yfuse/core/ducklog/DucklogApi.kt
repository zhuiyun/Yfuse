package com.yfuse.core.ducklog

import com.yfuse.core.sync.parseEpisodeWatchKey
import com.yfuse.core.trakt.HttpTraktApi
import com.yfuse.core.trakt.TrackingService
import com.yfuse.core.trakt.TraktApi
import com.yfuse.core.trakt.TraktIds
import com.yfuse.core.trakt.body
import com.yfuse.core.trakt.boundedText
import com.yfuse.core.trakt.traktPlaybackMedia
import io.ktor.client.HttpClient
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.request.preparePost
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

internal const val DUCKLOG_SITE = "https://ducklog.feifeiduck.cn"
private val API = TrackingService.Ducklog.api
internal const val DUCKLOG_CLIENT = "aca65fa5007dc4f3dd12abb427b47b3a763cb153ba175f31"

internal class DucklogError(
    val status: Int,
    val code: String = "",
    val retrySeconds: Int = 0,
) : Exception()

internal class Pairing(
    val device: String,
    val code: String,
    val interval: Int,
    val lifetime: Int,
)

@Serializable
internal class Grant(
    val access: String,
    val refresh: String,
)

internal enum class PlaybackEvent { Start, Pause, Stop }

internal data class DucklogMedia(
    val type: String,
    val ids: TraktIds,
    val season: Int? = null,
    val number: Int? = null,
)

internal fun ducklogMedia(
    type: String,
    ids: Map<String, String>,
    keys: List<String> = emptyList(),
): DucklogMedia? {
    val kind = type.lowercase()
    if (kind != "movie" && kind != "episode") return null
    if (kind == "episode") {
        for (key in keys) {
            val ep = parseEpisodeWatchKey(key) ?: continue
            if (ep.seasonNumber < 0 || ep.episodeNumber < 1) continue
            val show = ep.seriesKey
            val provider = show.substringBefore(':').lowercase()
            if (provider !in setOf("tmdb", "imdb", "tvdb")) continue
            val series = traktPlaybackMedia(kind, mapOf(provider to show.substringAfter(':', ""))) ?: continue
            return DucklogMedia(kind, series.ids, ep.seasonNumber, ep.episodeNumber)
        }
    }
    val external = ids.filterKeys { !it.equals("trakt", ignoreCase = true) }
    val media = traktPlaybackMedia(kind, external) ?: return null
    return DucklogMedia(kind, media.ids)
}

internal interface DucklogApi {
    val library: TraktApi

    suspend fun exchangeBrowser(
        code: String,
        verifier: String,
    ): Grant

    suspend fun requestCode(): Pairing

    suspend fun exchange(device: String): Grant

    suspend fun refresh(refresh: String): Grant

    suspend fun revoke(access: String)

    suspend fun username(access: String): String

    suspend fun report(
        access: String,
        media: DucklogMedia,
        event: PlaybackEvent,
        progress: Float,
    )
}

internal class HttpDucklogApi(
    private val client: HttpClient,
) : DucklogApi {
    override val library = HttpTraktApi(client, TrackingService.Ducklog)

    private suspend fun read(response: HttpResponse): JsonObject {
        val body = response.boundedText(128 * 1024)
        val obj = runCatching { Json.parseToJsonElement(body).jsonObject }.getOrNull()
        val status = response.status.value
        if (status !in 200..299) {
            throw DucklogError(
                status,
                obj
                    ?.get("error")
                    ?.jsonPrimitive
                    ?.contentOrNull
                    .orEmpty(),
                response.headers["Retry-After"]?.toIntOrNull() ?: 0,
            )
        }
        return obj ?: buildJsonObject {}
    }

    private suspend fun auth(
        path: String,
        fields: Map<String, String> = emptyMap(),
    ) = client
        .preparePost("$DUCKLOG_SITE/oauth/$path") {
            contentType(ContentType.Application.Json)
            setBody(
                buildJsonObject {
                    put("client_id", DUCKLOG_CLIENT)
                    fields.forEach { (name, value) -> put(name, value) }
                },
            )
        }.execute { read(it) }

    private fun JsonObject.required(key: String) =
        getValue(key).jsonPrimitive.contentOrNull?.takeIf { it.isNotBlank() } ?: throw DucklogError(0)

    private fun JsonObject.grant() = Grant(required("access_token"), required("refresh_token"))

    override suspend fun requestCode(): Pairing {
        val response = auth("device/code")
        return Pairing(
            response.required("device_code"),
            response.required("user_code"),
            response["interval"]?.jsonPrimitive?.intOrNull?.coerceIn(1, 600) ?: 5,
            response
                .getValue("expires_in")
                .jsonPrimitive.intOrNull
                ?.coerceIn(1, 1800) ?: throw DucklogError(0),
        )
    }

    override suspend fun exchange(device: String) = auth("device/token", mapOf("code" to device)).grant()

    override suspend fun exchangeBrowser(
        code: String,
        verifier: String,
    ) = auth(
        "token",
        mapOf(
            "grant_type" to "authorization_code",
            "code" to code,
            "code_verifier" to verifier,
            "redirect_uri" to DUCKLOG_CALLBACK,
        ),
    ).grant()

    override suspend fun refresh(refresh: String) =
        auth("token", mapOf("grant_type" to "refresh_token", "refresh_token" to refresh)).grant()

    override suspend fun revoke(access: String) {
        auth("revoke", mapOf("token" to access))
    }

    private fun io.ktor.client.request.HttpRequestBuilder.authorize(access: String) {
        header("trakt-api-key", DUCKLOG_CLIENT)
        header("trakt-api-version", "2")
        bearerAuth(access)
    }

    override suspend fun username(access: String) =
        client.prepareGet("$API/users/me?extended=full") { authorize(access) }.execute { read(it).required("username") }

    override suspend fun report(
        access: String,
        media: DucklogMedia,
        event: PlaybackEvent,
        progress: Float,
    ) {
        require(media.ids.trakt == null && media.type in setOf("movie", "episode") && progress in 0f..100f)
        client
            .preparePost("$API/scrobble/${event.name.lowercase()}") {
                authorize(access)
                contentType(ContentType.Application.Json)
                setBody(
                    buildJsonObject {
                        if (media.season != null && media.number != null) {
                            putJsonObject("show") { put("ids", media.ids.body()) }
                            putJsonObject("episode") {
                                put("season", media.season)
                                put("number", media.number)
                            }
                        } else {
                            putJsonObject(media.type) { put("ids", media.ids.body()) }
                        }
                        put("progress", progress)
                    },
                )
            }.execute {
                if (it.status.value != 409 || event != PlaybackEvent.Stop) read(it)
            }
    }
}
