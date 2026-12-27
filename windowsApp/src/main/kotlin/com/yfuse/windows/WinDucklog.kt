package com.yfuse.windows

import io.ktor.client.HttpClient
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.request
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpMethod
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

internal const val DUCK = "ducklog"
private const val SITE = "https://ducklog.feifeiduck.cn"
private const val API = "https://ducklog-api.feifeiduck.cn"
private const val CLIENT = "aca65fa5007dc4f3dd12abb427b47b3a763cb153ba175f31"
internal const val ACTIVATE = "$SITE/activate"

internal data class LibrarySync(
    val history: List<WinHistoryEntry>,
    val favorites: List<WinMediaItem>,
    val watchlist: List<WinMediaItem>,
)

internal fun cloudItem(
    row: JsonObject,
    watched: Boolean = false,
): WinMediaItem? {
    val type = row.str("type") ?: return null
    if (type !in setOf("movie", "episode", "show")) return null
    val show = row.obj(if (type == "movie") "movie" else "show")
    val ids = show.obj("ids").providerIds()
    val provider = listOf("tmdb", "imdb", "tvdb").firstOrNull { it in ids } ?: return null
    val key = "$provider-${ids[provider]}"
    val ep = row.obj("episode")
    val season = ep.long("season")?.toInt()
    val number = ep.long("number")?.toInt()
    if (type == "episode" && (season == null || number == null)) return null
    val title = show.str("title")?.takeIf { it.isNotBlank() } ?: return null
    return WinMediaItem(
        id = if (type == "episode") "$key-$season-$number" else "$type-$key",
        serverId = DUCK,
        title = title,
        year = show.long("year")?.toInt(),
        type =
            when (type) {
                "movie" -> "Movie"
                "episode" -> "Episode"
                else -> "Series"
            },
        played = watched,
        playedPercentage = if (watched) 100.0 else row.str("progress")?.toDoubleOrNull(),
        ids = ids,
        season = season,
        episode = number,
        seriesId = if (type == "episode") key else null,
        lastPlayed = (row.str("watched_at") ?: row.str("paused_at")).timestamp(),
    )
}

internal fun WinMediaItem.trackingBody() =
    buildJsonObject {
        putJsonObject(if (type == "Movie") "movie" else "show") {
            putJsonObject("ids") {
                for ((provider, value) in ids) {
                    if (provider == "imdb") {
                        put(provider, value)
                    } else if (provider == "tmdb" || provider == "tvdb") {
                        value.toLongOrNull()?.let { put(provider, it) }
                    }
                }
            }
        }
        if (isEpisode) {
            putJsonObject("episode") {
                put("season", season)
                put("number", episode)
            }
        }
    }

internal class WinDucklog(
    private val client: HttpClient = httpClient(),
    private val vault: Vault = WindowsVault,
) : AutoCloseable {
    private val lock = Mutex()
    private var grant: JsonObject? = null

    private suspend fun auth(
        path: String,
        vararg fields: Pair<String, String>,
    ) = client.post("$SITE/oauth/$path") {
        jsonBody(
            buildJsonObject {
                put("client_id", CLIENT)
                fields.forEach { put(it.first, it.second) }
            },
        )
    }

    private fun HttpRequestBuilder.headersFor(token: String) {
        header("trakt-api-key", CLIENT)
        header("trakt-api-version", "2")
        bearerAuth(token)
    }

    private fun bind(data: JsonObject) {
        val clean =
            buildJsonObject {
                for (key in listOf("access_token", "refresh_token")) {
                    put(
                        key,
                        data.str(key)?.takeIf(String::isNotBlank) ?: error("Ducklog 授权不完整"),
                    )
                }
            }
        vault.put(DUCK, clean.toString())
        grant = clean
    }

    private fun current() =
        grant ?: vault.read(DUCK)?.let { wireJson.parseToJsonElement(it).jsonObject.also { g -> grant = g } }
            ?: error("请重新连接 Ducklog")

    private suspend fun request(
        path: String,
        body: JsonObject? = null,
    ): HttpResponse {
        suspend fun send(token: String) =
            client.request("$API/$path") {
                headersFor(token)
                if (body != null) {
                    method = HttpMethod.Post
                    jsonBody(body)
                }
            }
        val token = lock.withLock { current().getValue("access_token").jsonPrimitive.content }
        val first = send(token)
        if (first.status.value != 401) return first.checked()
        val renewed =
            lock.withLock {
                if (current().str("access_token") == token) {
                    val result =
                        auth(
                            "token",
                            "grant_type" to "refresh_token",
                            "refresh_token" to current().str("refresh_token")!!,
                        )
                    bind(result.objectBody())
                }
                current().str("access_token")!!
            }
        return send(renewed).checked()
    }

    suspend fun pair(showCode: suspend (String) -> Unit): String {
        val info = auth("device/code").objectBody()
        val code = info.str("device_code") ?: error("未获得设备授权码")
        showCode(info.str("user_code") ?: error("未获得配对码"))
        var seconds = (info.long("interval") ?: 5L).coerceIn(1, 60)
        val deadline = System.nanoTime() + (info.long("expires_in") ?: 600).coerceIn(1, 1800) * 1_000_000_000
        while (System.nanoTime() < deadline) {
            delay(seconds * 1000)
            val response = auth("device/token", "code" to code)
            if (response.status.value == 429) {
                seconds = maxOf(seconds + 5, response.headers["Retry-After"]?.toLongOrNull() ?: 0)
                continue
            }
            if (response.status.value == 400) {
                val cause = wireJson.parseToJsonElement(response.bodyAsText()).jsonObject.str("error")
                if (cause == "authorization_pending") continue
                if (cause == "slow_down") {
                    seconds += 5
                    continue
                }
                error("Ducklog 未授权，请重新获取配对码")
            }
            val data = response.objectBody()
            val user =
                client
                    .get("$API/users/me?extended=full") { headersFor(data.str("access_token") ?: error("缺少授权")) }
                    .objectBody()
                    .str("username") ?: error("未获取到 Ducklog 用户")
            lock.withLock { bind(data) }
            return user
        }
        error("配对码已过期")
    }

    suspend fun disconnect() =
        lock.withLock {
            val token = current().str("access_token")
            vault.remove(DUCK)
            grant = null
            if (token != null) {
                try {
                    auth("revoke", "token" to token).checked()
                } catch (
                    _: java.io.IOException,
                ) {
                    // local revocation remains effective
                }
            }
        }

    private suspend fun rows(kind: String): List<WinMediaItem> {
        val result = mutableListOf<WinMediaItem>()
        var page = 1
        while (true) {
            val response = request("sync/$kind?page=$page&limit=100")
            val list = wireJson.parseToJsonElement(response.bodyAsText()).jsonArray
            result += list.mapNotNull { (it as? JsonObject)?.let { obj -> cloudItem(obj, kind == "history") } }
            val pages = response.headers["X-Pagination-Page-Count"]?.toIntOrNull()
            if (list.isEmpty() || (pages == null && list.size < 100) || (pages != null && page >= pages)) break
            check(++page <= 1000) { "Ducklog 分页异常，已保留本地数据" }
        }
        return result.distinctBy { it.key }
    }

    suspend fun sync() =
        coroutineScope {
            val history = async { rows("history") }
            val resume = async { rows("playback") }
            val favorites = async { rows("favorites") }
            val watchlist = async { rows("watchlist") }
            LibrarySync((resume.await() + history.await()).map { it.history() }, favorites.await(), watchlist.await())
        }

    suspend fun report(
        item: WinMediaItem,
        event: String,
        percent: Double,
    ) {
        if (item.ids.isEmpty() || (item.isEpisode && (item.season == null || item.episode == null))) return
        request(
            "scrobble/$event",
            JsonObject(
                item.trackingBody() + ("progress" to JsonPrimitive(percent.coerceIn(0.0, 100.0))),
            ),
        )
    }

    suspend fun list(
        item: WinMediaItem,
        kind: String,
        add: Boolean,
    ) {
        if (item.ids.isEmpty() || item.isEpisode) return
        val type = if (item.isSeries) "show" else "movie"
        val result =
            request(
                "sync/$kind" + if (add) "" else "/remove",
                buildJsonObject {
                    putJsonArray(type + "s") { add(item.trackingBody().getValue(type)) }
                },
            ).objectBody()
        check(
            result["not_found"] is JsonObject &&
                result.obj("not_found").values.all {
                    (it is JsonArray && it.isEmpty()) || (it as? JsonPrimitive)?.intOrNull == 0
                },
        ) { "Ducklog 未匹配此作品" }
    }

    override fun close() = client.close()
}

internal fun WinAppSnapshot.mergeCloud(
    cloud: LibrarySync,
    local: List<WinMediaItem>,
): WinAppSnapshot {
    val known =
        (local + history.map { it.item() } + favorites + watchlist)
            .filterNot { it.serverId == DUCK }
            .sortedByDescending { it.serverId == active?.id }
    val lookup = mutableMapOf<String, WinMediaItem>()
    known.forEach { item -> item.aliases().forEach { lookup.putIfAbsent(it, item) } }
    val incoming =
        cloud.history.map { entry ->
            val item = entry.item()
            val match = item.aliases().firstNotNullOfOrNull { lookup[it] }
            if (match == null) {
                entry
            } else {
                match
                    .copy(
                        played = entry.completed,
                        playedPercentage = entry.progressPercent,
                        lastPlayed = entry.updatedAtEpochMs,
                        positionMs = (entry.progressPercent * match.durationMs / 100).toLong(),
                    ).history()
            }
        }

    fun merged(
        old: List<WinMediaItem>,
        remote: List<WinMediaItem>,
    ): List<WinMediaItem> {
        val locals = old.filterNot { it.serverId == DUCK }
        val aliases = locals.flatMap { it.aliases() }.toSet()
        return locals + remote.filterNot { item -> item.aliases().any { it in aliases } }
    }
    return copy(
        history = history.filterNot { it.serverId == DUCK },
        favorites = merged(favorites, cloud.favorites),
        watchlist = merged(watchlist, cloud.watchlist),
    ).mergeHistory(incoming)
}
