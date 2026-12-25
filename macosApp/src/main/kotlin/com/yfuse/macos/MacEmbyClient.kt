package com.yfuse.macos

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.Json
import java.util.UUID

internal class MacEmbyClient : AutoCloseable {
    private val json = Json { ignoreUnknownKeys = true }
    private val client =
        HttpClient(OkHttp) {
            install(ContentNegotiation) { json(json) }
        }

    suspend fun authenticate(
        name: String,
        rawUrl: String,
        username: String,
        password: String,
        serverKind: String,
    ): Result<MacServerConfig> =
        runCatching {
            val baseUrl = normalizeBaseUrl(rawUrl)
            val response: EmbyAuthResponse =
                client
                    .post("$baseUrl/Users/AuthenticateByName") {
                        contentType(ContentType.Application.Json)
                        header(
                            "X-Emby-Authorization",
                            """MediaBrowser Client="Yfuse macOS", Device="Mac", DeviceId="yfuse-macos", Version="${MacBuildConfig.VERSION_NAME}"""",
                        )
                        setBody(EmbyAuthRequest(username = username.trim(), password = password))
                    }.body()
            val token = requireNotNull(response.accessToken?.takeIf(String::isNotBlank)) { "未返回访问令牌" }
            val userId = requireNotNull(response.user?.id?.takeIf(String::isNotBlank)) { "未返回用户 ID" }
            MacServerConfig(
                id = UUID.randomUUID().toString(),
                name = name.trim().ifBlank { baseUrl },
                baseUrl = baseUrl,
                username = response.user.name ?: username.trim(),
                userId = userId,
                accessToken = token,
                serverKind = serverKind,
            )
        }

    suspend fun fetchRecentItems(
        server: MacServerConfig,
        limit: Int = 36,
    ): Result<List<MacMediaItem>> =
        runCatching {
            val response: EmbyItemsResponse =
                client
                    .get("${server.baseUrl}/Users/${server.userId}/Items") {
                        header("X-Emby-Token", server.accessToken)
                        parameter("Recursive", "true")
                        parameter("IncludeItemTypes", "Movie,Series")
                        parameter("SortBy", "DateCreated")
                        parameter("SortOrder", "Descending")
                        parameter("Fields", "Overview")
                        parameter("Limit", limit)
                    }.body()
            response.items.map { it.toMacMediaItem(server.id) }
        }

    suspend fun fetchResumeItems(
        server: MacServerConfig,
        limit: Int = 20,
    ): Result<List<MacMediaItem>> =
        runCatching {
            val response: EmbyItemsResponse =
                client
                    .get("${server.baseUrl}/Users/${server.userId}/Items/Resume") {
                        header("X-Emby-Token", server.accessToken)
                        parameter("Recursive", "true")
                        parameter("MediaTypes", "Video")
                        parameter("Limit", limit)
                    }.body()
            response.items.map { it.toMacMediaItem(server.id) }
        }

    suspend fun setFavorite(
        server: MacServerConfig,
        itemId: String,
        favorite: Boolean,
    ): Result<Unit> =
        runCatching {
            val url = "${server.baseUrl}/Users/${server.userId}/FavoriteItems/$itemId"
            if (favorite) {
                client.post(url) { header("X-Emby-Token", server.accessToken) }
            } else {
                client.delete(url) { header("X-Emby-Token", server.accessToken) }
            }
            Unit
        }

    override fun close() {
        client.close()
    }

    companion object {
        fun normalizeBaseUrl(raw: String): String {
            val trimmed = raw.trim().trimEnd('/')
            require(trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
                "服务器地址必须以 http:// 或 https:// 开头"
            }
            return trimmed
        }
    }
}

private fun EmbyItemDto.toMacMediaItem(serverId: String): MacMediaItem =
    MacMediaItem(
        id = id,
        serverId = serverId,
        title = name.ifBlank { id },
        type = type,
        year = productionYear,
        overview = overview.orEmpty(),
        isFavorite = userData?.isFavorite == true,
        played = userData?.played == true,
        playedPercentage = userData?.playedPercentage,
    )
