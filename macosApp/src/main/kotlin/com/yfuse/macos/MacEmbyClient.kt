package com.yfuse.macos

import com.yfuse.core.network.mediaBrowserAuthorization
import com.yfuse.desktop.ShelfQuery
import com.yfuse.desktop.shelfFilters
import com.yfuse.desktop.LibrarySection
import com.yfuse.desktop.LIBRARY_TYPES
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsBytes
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.URLBuilder
import io.ktor.http.contentLength
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.net.URI
import java.time.Instant
import java.util.UUID

internal val wireJson = Json { ignoreUnknownKeys = true }

internal fun JsonObject.str(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull

internal fun JsonObject.long(key: String) = str(key)?.toLongOrNull()

internal fun JsonObject.obj(key: String) = get(key) as? JsonObject ?: JsonObject(emptyMap())

internal fun JsonObject.array(key: String) = (get(key) as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty()

internal fun String?.timestamp() = runCatching { Instant.parse(this).toEpochMilli() }.getOrDefault(0L)

internal fun String.requireId() = apply { require(matches(Regex("[a-zA-Z0-9_-]{1,160}"))) { "无效的媒体编号" } }

internal fun httpClient() =
    HttpClient(OkHttp) {
        followRedirects = false
        engine {
            config {
                followRedirects(false)
                followSslRedirects(false)
            }
        }
        install(HttpTimeout) {
            connectTimeoutMillis = 8000
            requestTimeoutMillis = 18000
        }
    }

internal class ApiProblem(
    val status: Int,
    detail: String = "",
) : Exception(
        when (status) {
            401 -> "服务器拒绝了这次授权（401）"
            403 -> "没有访问权限"
            429 -> "服务限流，请稍后重试"
            else -> "请求失败（HTTP $status）"
        } + detail,
    )

internal fun HttpResponse.checked() = apply { if (!status.isSuccess()) throw ApiProblem(status.value) }

internal suspend fun HttpResponse.objectBody() = wireJson.parseToJsonElement(checked().bodyAsText()).jsonObject

internal fun HttpRequestBuilder.jsonBody(value: JsonObject) {
    contentType(ContentType.Application.Json)
    setBody(value.toString())
}

internal fun Throwable.description(): String =
    when (this) {
        is ApiProblem, is IllegalStateException, is IllegalArgumentException ->
            message?.takeIf {
                !it.contains("://") &&
                    it.length < 100
            }
                ?: "返回数据格式异常"
        is java.io.IOException -> "网络或证书异常，请检查连接"
        else -> "操作失败，请检查服务器和授权"
    }

internal data class MediaPage(
    val items: List<MacMediaItem>,
    val total: Int,
)

internal data class StreamChoice(
    val url: String,
    val session: String,
    val source: String,
    val transcode: Boolean,
    val canTranscode: Boolean = true,
)

internal const val PAGE = 48

internal data class AppleHdrNegotiation(
    val hdrEnabled: Boolean = true,
    val dolbyVisionEnabled: Boolean = true,
    val spatialAudioEnabled: Boolean = true,
)

internal fun appleDeviceProfile(
    clientName: String,
    forceHls: Boolean,
    hdr: AppleHdrNegotiation = AppleHdrNegotiation(),
): JsonObject =
    buildJsonObject {
        put("Name", clientName)
        val audioCodecs =
            if (hdr.spatialAudioEnabled) {
                "aac,ac3,eac3,dts,dca,truehd,flac,opus,vorbis,alac,mp3,pcm"
            } else {
                "aac,dts,dca,flac,opus,vorbis,alac,mp3,pcm"
            }
        val videoCodecs =
            if (hdr.hdrEnabled) {
                "hevc,h264,av1,vp9,vp8,mpeg4,mpeg2video,vc1"
            } else {
                "h264,hevc,av1,vp9,vp8,mpeg4,mpeg2video,vc1"
            }
        putJsonArray("DirectPlayProfiles") {
            if (!forceHls) {
                // YCore macOS embeds FFmpeg + VideoToolbox so MKV/TS/MP4/WebM direct-play & 302 links work without transcoding.
                addJsonObject {
                    put("Container", "mkv,mp4,m4v,mov,ts,m2ts,webm,flv,avi")
                    put("Type", "Video")
                    put("VideoCodec", videoCodecs)
                    put("AudioCodec", audioCodecs)
                }
                addJsonObject {
                    put("Container", "hls,m3u8")
                    put("Type", "Video")
                    put("VideoCodec", videoCodecs)
                    put("AudioCodec", audioCodecs)
                }
            }
        }
        putJsonArray("TranscodingProfiles") {
            if (hdr.hdrEnabled) {
                addJsonObject {
                    put("Type", "Video")
                    put("Protocol", "hls")
                    put("Context", "Streaming")
                    put("Container", "mp4")
                    put("VideoCodec", "hevc,h264")
                    put("AudioCodec", if (hdr.spatialAudioEnabled) "eac3,ac3,aac" else "aac")
                    put("SegmentLength", 6)
                    put("MinSegments", 2)
                    put("BreakOnNonKeyFrames", true)
                }
            }
            addJsonObject {
                put("Type", "Video")
                put("Protocol", "hls")
                put("Context", "Streaming")
                put("Container", "ts")
                put("VideoCodec", "h264")
                put("AudioCodec", "aac")
            }
        }
        putJsonArray("CodecProfiles") {
            addJsonObject {
                put("Type", "Video")
                put("Codec", "hevc")
                putJsonArray("Conditions") {
                    addJsonObject {
                        put("Condition", "LessThanEqual")
                        put("Property", "VideoBitDepth")
                        put("Value", if (hdr.hdrEnabled) "10" else "8")
                        put("IsRequired", false)
                    }
                    val ranges =
                        buildList {
                            add("SDR")
                            if (hdr.hdrEnabled) {
                                add("HDR10")
                                add("HLG")
                                if (hdr.dolbyVisionEnabled) {
                                    add("DOVI")
                                    add("DOVIWithHDR10")
                                    add("DOVIWithHLG")
                                    add("DOVIWithSDR")
                                    add("DOVIWithEL")
                                    add("DOVIWithHDR10Plus")
                                }
                            }
                        }.joinToString("|")
                    addJsonObject {
                        put("Condition", "EqualsAny")
                        put("Property", "VideoRangeType")
                        put("Value", ranges)
                        put("IsRequired", false)
                    }
                    addJsonObject {
                        put("Condition", "EqualsAny")
                        put("Property", "VideoCodecTag")
                        put("Value", if (hdr.dolbyVisionEnabled && hdr.hdrEnabled) "hvc1|hev1|dvh1|dvhe" else "hvc1|hev1")
                        put("IsRequired", false)
                    }
                }
            }
            if (hdr.spatialAudioEnabled) {
                addJsonObject {
                    put("Type", "VideoAudio")
                    put("Codec", "eac3,ac3")
                    putJsonArray("Conditions") {
                        addJsonObject {
                            put("Condition", "LessThanEqual")
                            put("Property", "AudioChannels")
                            put("Value", "8")
                            put("IsRequired", false)
                        }
                    }
                }
            }
        }
        putJsonArray("SubtitleProfiles") {
            for (fmt in listOf("srt", "subrip", "ass", "ssa", "vtt", "pgssub", "dvdsub")) {
                addJsonObject {
                    put("Format", fmt)
                    put("Method", "Embed")
                }
            }
            for (fmt in listOf("srt", "ass", "ssa", "vtt")) {
                addJsonObject {
                    put("Format", fmt)
                    put("Method", "External")
                }
            }
            addJsonObject {
                put("Format", "vtt")
                put("Method", "Hls")
            }
        }
    }

internal class MacEmbyClient(
    private val client: HttpClient = httpClient(),
) : AutoCloseable {
    private fun HttpRequestBuilder.auth(server: MacServerConfig) {
        val device = server.deviceId.requireId()
        val version = MacBuildConfig.VERSION_NAME
        val name = "Yfuse macOS"
        val info = """MediaBrowser Client="$name", Device="Mac", DeviceId="$device", Version="$version""""
        val token = server.accessToken.trim()
        // Same scheme as the Android client. Only attach credentials to the configured origin.
        // Both OkHttp and Ktor redirects are off, including for requests with custom X-Emby headers.
        header("Authorization", if (token.isEmpty()) info else mediaBrowserAuthorization(token, info))
        header("X-Emby-Authorization", info)
        header("X-Emby-Client", name)
        header("X-Emby-Client-Version", version)
        header("X-Emby-Device-Id", device)
        header("X-Emby-Device-Name", "Mac")
        if (token.isNotEmpty()) header("X-Emby-Token", token)
    }

    suspend fun authenticate(
        name: String,
        rawUrl: String,
        username: String,
        password: String,
        kind: String,
        device: String,
    ): MacServerConfig {
        val url = normalizeBaseUrl(rawUrl)
        val initial =
            MacServerConfig(
                UUID.randomUUID().toString(),
                name.trim().ifBlank { url },
                url,
                serverKind = kind,
                deviceId = device,
            )
        val data =
            client
                .post("$url/Users/AuthenticateByName") {
                    auth(initial)
                    jsonBody(
                        buildJsonObject {
                            put("Username", username.trim())
                            put("Pw", password)
                        },
                    )
                }.objectBody()
        val user = data.obj("User")
        return initial.copy(
            username = user.str("Name") ?: username.trim(),
            userId = user.str("Id")?.requireId() ?: error("缺少用户 ID"),
            accessToken = data.str("AccessToken")?.takeIf { it.isNotBlank() } ?: error("缺少授权"),
        )
    }

    private fun MacServerConfig.userPath() = "$baseUrl/Users/${userId.requireId()}"

    private val fields = "Overview,ProviderIds,PremiereDate,DateCreated,Chapters,UserData,Genres"

    private fun page(
        server: MacServerConfig,
        body: JsonObject,
    ): MediaPage {
        check(body["Items"] is JsonArray) { "服务器未返回媒体列表" }
        val items = body.array("Items").map { it.toItem(server.id) }
        return MediaPage(items, body.long("TotalRecordCount")?.toInt() ?: items.size)
    }

    suspend fun browse(
        server: MacServerConfig,
        query: String = "",
        start: Int = 0,
        filter: String? = null,
        type: String = "Movie,Series",
        limit: Int = PAGE,
        external: String? = null,
        parentId: String? = null,
        criteria: ShelfQuery = ShelfQuery(),
    ): MediaPage {
        val body =
            client
                .get("${server.userPath()}/Items") {
                    auth(server)
                    parameter("Recursive", true)
                    parameter("IncludeItemTypes", type)
                    parameter("SortBy", if (filter == "IsPlayed") "DatePlayed" else criteria.sort.sortBy)
                    parameter("SortOrder", if (criteria.sort.descending) "Descending" else "Ascending")
                    if (parentId != null) parameter("ParentId", parentId.requireId())
                    shelfFilters(criteria)
                    parameter("StartIndex", start)
                    parameter("Limit", limit)
                    parameter("Fields", fields)
                    if (filter != null) parameter("Filters", filter)
                    if (query.isNotBlank()) parameter("SearchTerm", query.trim())
                    if (external != null) parameter("AnyProviderIdEquals", external)
                }.objectBody()
        return page(server, body)
    }

    suspend fun libraries(server: MacServerConfig): List<LibrarySection> {
        val body = client.get("${server.userPath()}/Views") { auth(server) }.objectBody()
        check(body["Items"] is JsonArray) { "服务器未返回媒体库目录" }
        return body.array("Items").mapNotNull { entry ->
            val id = entry.str("Id")?.takeIf { it.matches(Regex("[a-zA-Z0-9_-]{1,160}")) } ?: return@mapNotNull null
            val name = entry.str("Name")?.takeIf(String::isNotBlank) ?: return@mapNotNull null
            LibrarySection(id, name)
        }.distinctBy { it.id }
    }

    suspend fun genres(server: MacServerConfig, library: String): List<String> =
        libraryLabels(server, library, tags = false)

    suspend fun tags(server: MacServerConfig, library: String): List<String> =
        libraryLabels(server, library, tags = true)

    private suspend fun libraryLabels(server: MacServerConfig, library: String, tags: Boolean): List<String> {
        val jellyfinTags = tags && server.serverKind.equals("Jellyfin", ignoreCase = true)
        val path = if (!tags) "Genres" else if (jellyfinTags) "Items/Filters" else "Tags"
        val body = client.get("${server.baseUrl}/$path") {
            auth(server)
            parameter("UserId", server.userId)
            parameter("ParentId", library.requireId())
            parameter("IncludeItemTypes", LIBRARY_TYPES)
            if (!jellyfinTags) {
                parameter("Recursive", true)
                parameter("Limit", 200)
                parameter("SortBy", "SortName")
                parameter("SortOrder", "Ascending")
            }
        }.objectBody()
        val labels = if (jellyfinTags) {
            (body["Tags"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        } else {
            body.array("Items").mapNotNull { it.str("Name") }
        }
        return labels.map { it.trim() }.filter { it.isNotBlank() }.distinct().take(200)
    }

    suspend fun playlist(server: MacServerConfig, id: String, start: Int): MediaPage =
        page(server, client.get("${server.baseUrl}/Playlists/${id.requireId()}/Items") {
            auth(server)
            parameter("UserId", server.userId)
            parameter("Fields", fields)
            parameter("StartIndex", start)
            parameter("Limit", PAGE)
        }.objectBody())

    suspend fun favorites(server: MacServerConfig): List<MacMediaItem> {
        val items = mutableListOf<MacMediaItem>()
        do {
            val page = browse(server, start = items.size, filter = "IsFavorite", limit = 150)
            val previous = items.size
            items.addAll(page.items)
            if (items.size >= page.total) break
            check(items.size > previous && items.size < 50_000) { "收藏分页异常" }
        } while (true)
        return items.distinctBy { it.key }
    }

    suspend fun resume(server: MacServerConfig) =
        page(
            server,
            client
                .get("${server.userPath()}/Items/Resume") {
                    auth(server)
                    parameter("MediaTypes", "Video")
                    parameter("Fields", fields)
                    parameter("Limit", 100)
                }.objectBody(),
        ).items

    suspend fun detail(
        server: MacServerConfig,
        id: String,
    ) = client
        .get("${server.userPath()}/Items/${id.requireId()}") {
            auth(server)
            parameter("Fields", fields)
        }.objectBody()
        .toItem(server.id)

    suspend fun episodes(
        server: MacServerConfig,
        show: MacMediaItem,
    ): List<MacMediaItem> {
        require(show.serverId == server.id && show.isSeries)
        val result = mutableListOf<MacMediaItem>()
        do {
            val data =
                client
                    .get("${server.baseUrl}/Shows/${show.id.requireId()}/Episodes") {
                        auth(server)
                        parameter("UserId", server.userId)
                        parameter("Fields", fields)
                        parameter("StartIndex", result.size)
                        parameter("Limit", 200)
                    }.objectBody()
            val p = page(server, data)
            result.addAll(p.items.map { it.copy(ids = show.ids, seriesId = show.id, imageId = show.id) })
            if (p.items.isEmpty() || result.size >= p.total) break
            check(result.size < 20_000) { "剧集分页异常" }
        } while (true)
        return result.distinctBy { it.id }
    }

    suspend fun lookup(
        server: MacServerConfig,
        foreign: MacMediaItem,
    ): MacMediaItem? {
        if (foreign.serverId == server.id) return detail(server, foreign.id)
        val kind = if (foreign.isEpisode) "Series" else foreign.type
        for ((provider, value) in foreign.ids) {
            val match =
                browse(server, type = kind, external = "$provider.$value").items.firstOrNull {
                    it.ids[provider] == value && it.type == kind
                } ?: continue
            if (!foreign.isEpisode) return match
            return episodes(server, match).firstOrNull { it.season == foreign.season && it.episode == foreign.episode }
        }
        return null
    }

    suspend fun setFavorite(server: MacServerConfig, item: MacMediaItem, favorite: Boolean) =
        setUserFlag(server, item, "FavoriteItems", favorite)

    suspend fun setPlayed(server: MacServerConfig, item: MacMediaItem, played: Boolean) {
        require(!item.isSeries) { "请按集标记观看状态" }
        setUserFlag(server, item, "PlayedItems", played)
    }

    private suspend fun setUserFlag(server: MacServerConfig, item: MacMediaItem, path: String, enabled: Boolean) {
        require(server.id == item.serverId)
        check(server.accessToken.isNotBlank()) { "缺少服务器授权，请从云端恢复或登录" }
        client.request("${server.userPath()}/$path/${item.id.requireId()}") {
            auth(server)
            method = if (enabled) HttpMethod.Post else HttpMethod.Delete
        }.checked()
    }

    suspend fun poster(
        server: MacServerConfig,
        item: MacMediaItem,
        artwork: Artwork = Artwork.Poster,
    ): ByteArray {
        require(server.id == item.serverId)
        val response =
            client
                .get("${server.baseUrl}/Items/${item.imageId.requireId()}/Images/${artwork.path}") {
                    auth(server)
                    parameter("maxWidth", artwork.width)
                    parameter("quality", 86)
                }.checked()
        require((response.contentLength() ?: 0) <= 4_194_304)
        return response.bodyAsBytes().also { require(it.size <= 4_194_304) }
    }

    suspend fun stream(
        server: MacServerConfig,
        item: MacMediaItem,
        forceHls: Boolean,
        hdr: AppleHdrNegotiation = AppleHdrNegotiation(),
    ): StreamChoice {
        require(item.serverId == server.id && !item.isSeries)
        val id = item.id.requireId()
        val info =
            client
                .post("${server.baseUrl}/Items/$id/PlaybackInfo") {
                    auth(server)
                    parameter("UserId", server.userId)
                    jsonBody(
                        buildJsonObject {
                            put("UserId", server.userId)
                            put("IsPlayback", true)
                            put("AutoOpenLiveStream", true)
                            put("MaxStreamingBitrate", 140_000_000)
                            put("EnableDirectPlay", !forceHls)
                            put("EnableDirectStream", !forceHls)
                            put("EnableTranscoding", true)
                            put("DeviceProfile", appleDeviceProfile("Yfuse macOS", forceHls, hdr))
                        },
                    )
                }.objectBody()
        val source = info.array("MediaSources").firstOrNull() ?: error("未找到可用片源")
        val session = info.str("PlaySessionId") ?: UUID.randomUUID().toString()
        val sourceId = source.str("Id") ?: id
        val supportsDirectPlay = source.str("SupportsDirectPlay") == "true"
        val supportsDirectStream = source.str("SupportsDirectStream") == "true"
        val supportsTranscoding = source.str("SupportsTranscoding") != "false"
        val directStreamUrl = source.str("DirectStreamUrl")?.takeIf(String::isNotBlank)
        val transcodingUrl = source.str("TranscodingUrl")?.takeIf(String::isNotBlank)
        val hls =
            when {
                forceHls -> true
                supportsDirectPlay || supportsDirectStream -> false
                !supportsTranscoding -> false
                else -> true
            }
        val raw =
            if (hls) {
                safeStreamUrl(server.baseUrl, transcodingUrl ?: "/Videos/$id/master.m3u8")
            } else if (directStreamUrl != null) {
                safePlaybackUrl(server.baseUrl, directStreamUrl)
            } else {
                safeStreamUrl(server.baseUrl, "/Videos/$id/stream")
            }
        val sameOrigin = isSameOrigin(server.baseUrl, raw)
        val url =
            if (!sameOrigin) {
                // External 302 / CDN direct stream URLs must never receive Emby/Jellyfin API keys.
                raw
            } else {
                URLBuilder(raw)
                    .apply {
                        fun fallback(
                            key: String,
                            value: String,
                        ) {
                            if (parameters[key] == null) parameters.append(key, value)
                        }
                        fallback("api_key", server.accessToken)
                        fallback("DeviceId", server.deviceId)
                        fallback("MediaSourceId", sourceId)
                        fallback("PlaySessionId", session)
                        if (!hls) {
                            if (directStreamUrl == null) fallback("Static", "true")
                        } else if (transcodingUrl == null) {
                            fallback("VideoCodec", if (hdr.hdrEnabled) "hevc,h264" else "h264")
                            fallback("AudioCodec", if (hdr.spatialAudioEnabled) "eac3,ac3,aac" else "aac")
                            fallback("SegmentContainer", if (hdr.hdrEnabled) "mp4" else "ts")
                        }
                    }.buildString()
            }
        return StreamChoice(url, session, sourceId, transcode = hls, canTranscode = supportsTranscoding)
    }

    suspend fun report(
        server: MacServerConfig,
        item: MacMediaItem,
        stream: StreamChoice,
        action: String,
        position: Long,
        paused: Boolean,
    ) {
        require(item.serverId == server.id)
        client
            .post("${server.baseUrl}/Sessions/Playing$action") {
                auth(server)
                jsonBody(
                    buildJsonObject {
                        put("ItemId", item.id)
                        put("MediaSourceId", stream.source)
                        put("PlaySessionId", stream.session)
                        put("PlayMethod", if (stream.transcode) "Transcode" else "DirectPlay")
                        put("PositionTicks", position * 10000)
                        put("IsPaused", paused)
                        put("CanSeek", true)
                    },
                )
            }.checked()
    }

    suspend fun upcoming(server: MacServerConfig): List<MacCalendarEntry> {
        val response =
            client
                .get("${server.baseUrl}/Shows/Upcoming") {
                    auth(server)
                    parameter("UserId", server.userId)
                    parameter("Fields", "PremiereDate")
                    parameter("Limit", 200)
                }.objectBody()
        return page(server, response).items.mapNotNull { episode ->
            val date = episode.premiere ?: return@mapNotNull null
            if (runCatching { java.time.LocalDate.parse(date) }.isFailure) return@mapNotNull null
            MacCalendarEntry(episode.key, episode.title, episode.episodeLabel, date, server.name, true, server.id)
        }
    }

    override fun close() = client.close()

    companion object {
        fun normalizeBaseUrl(raw: String): String {
            val trimmed = raw.trim().trimEnd('/')
            val u = runCatching { URI(trimmed) }.getOrNull()
            require(
                u != null &&
                    u.scheme in listOf("http", "https") &&
                    !u.host.isNullOrBlank() &&
                    u.userInfo == null &&
                    u.query == null &&
                    u.fragment == null &&
                    u.port in -1..65535 &&
                    u.port != 0,
            ) { "请填写有效的 HTTP 或 HTTPS 服务器地址" }
            return trimmed
        }

        fun safeStreamUrl(
            base: String,
            path: String,
        ): String {
            val origin = URI(base)
            val relative = URI(path)
            val url =
                when {
                    relative.isAbsolute -> relative
                    relative.rawAuthority != null -> error("不允许跨站播放地址")
                    origin.path.isNotEmpty() && path.startsWith(origin.path + "/") -> origin.resolve(relative)
                    else -> URI(base + "/" + path.trimStart('/'))
                }
            require(
                url.scheme == origin.scheme &&
                    url.host == origin.host &&
                    url.port == origin.port &&
                    url.userInfo == null,
            ) {
                "不允许跨站播放地址"
            }
            return url.toASCIIString()
        }

        fun safePlaybackUrl(
            base: String,
            path: String,
        ): String {
            val origin = URI(base)
            val relative = URI(path)
            val url =
                when {
                    relative.isAbsolute -> relative
                    relative.rawAuthority != null -> error("播放地址格式无效")
                    origin.path.isNotEmpty() && path.startsWith(origin.path + "/") -> origin.resolve(relative)
                    else -> URI(base + "/" + path.trimStart('/'))
                }
            require(
                url.scheme in listOf("http", "https") &&
                    !url.host.isNullOrBlank() &&
                    url.userInfo == null &&
                    url.port in -1..65535 &&
                    url.port != 0,
            ) {
                "播放地址格式无效"
            }
            return url.toASCIIString()
        }

        fun isSameOrigin(
            base: String,
            target: String,
        ): Boolean {
            val a = runCatching { URI(base) }.getOrNull() ?: return false
            val b = runCatching { URI(target) }.getOrNull() ?: return false
            return a.scheme == b.scheme && a.host == b.host && a.port == b.port
        }
    }
}

internal fun JsonObject.providerIds() =
    entries
        .mapNotNull { (k, v) ->
            val name = k.lowercase()
            val value = (v as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            when {
                name == "imdb" && value.matches(Regex("tt[0-9]+")) -> name to value
                name in setOf("tvdb", "tmdb") && (value.toLongOrNull() ?: 0) > 0 -> name to value
                else -> null
            }
        }.toMap()

private fun JsonObject.imageTagsPresent(name: String): Boolean =
    (get(name) as? JsonArray)?.any { it is JsonPrimitive && it.isString && it.content.isNotBlank() } == true

internal fun JsonObject.toItem(serverId: String): MacMediaItem {
    val id = str("Id")?.requireId() ?: error("媒体信息不完整")
    val data = obj("UserData")
    val duration = (long("RunTimeTicks") ?: 0) / 10_000
    val position = (data.long("PlaybackPositionTicks") ?: 0) / 10_000
    val series = str("SeriesId")
    val title = listOfNotNull(str("SeriesName"), str("Name")).joinToString(" · ").ifBlank { id }

    fun chapter(kind: String) =
        array("Chapters")
            .firstOrNull {
                it.str("MarkerType") == kind
            }?.long("StartPositionTicks")
            ?.div(10000)
    return MacMediaItem(
        id,
        serverId,
        title,
        str("Type") ?: "Movie",
        long("ProductionYear")?.toInt(),
        str("Overview").orEmpty(),
        data.str("IsFavorite") == "true",
        data.str("Played") == "true" && position == 0L,
        data.str("PlayedPercentage")?.toDoubleOrNull() ?: if (duration > 0) position * 100.0 / duration else null,
        duration,
        position,
        data.str("LastPlayedDate").timestamp(),
        if (series == null) obj("ProviderIds").providerIds() else emptyMap(),
        series,
        long("ParentIndexNumber")?.toInt(),
        long("IndexNumber")?.toInt(),
        series ?: id,
        str("PremiereDate")?.take(10),
        chapter("IntroStart"),
        chapter("IntroEnd"),
        chapter("CreditsStart"),
        str("CommunityRating")?.toDoubleOrNull()?.takeIf { it in 0.0..10.0 },
        data.long("UnplayedItemCount")?.takeIf { it in 1..Int.MAX_VALUE }?.toInt(),
        hasBackdrop = imageTagsPresent("BackdropImageTags") || (series != null && imageTagsPresent("ParentBackdropImageTags")),
        genres = (get("Genres") as? JsonArray)?.mapNotNull {
            (it as? JsonPrimitive)?.takeIf { value -> value.isString }?.content?.trim()?.takeIf(String::isNotBlank)
        }?.distinct()?.take(6).orEmpty(),
    )
}
