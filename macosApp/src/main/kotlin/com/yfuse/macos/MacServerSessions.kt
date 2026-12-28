package com.yfuse.macos

import com.yfuse.core.model.SavedServer

internal enum class ServerAccess(val label: String) {
    Unknown("待检查"), Checking("检查中…"), Available("已连接"), Missing("缺少登录授权"),
    Refused("授权已失效"), Forbidden("没有访问权限"), Unavailable("连接失败");

    val needsSignIn get() = this == Missing || this == Refused
}

internal fun MacServerConfig.sameSession(other: MacServerConfig?): Boolean =
    other != null && id == other.id && userId == other.userId && baseUrl == other.baseUrl &&
        serverKind == other.serverKind && deviceId == other.deviceId && accessToken == other.accessToken

internal fun Throwable.serverAccess(): ServerAccess = when ((this as? ApiProblem)?.status) {
    401 -> ServerAccess.Refused
    403 -> ServerAccess.Forbidden
    else -> ServerAccess.Unavailable
}

/** Reuse only a newer session for this exact endpoint, service type and user. Never send the
 * old token to a replacement host. Confirm with a read-only request before saving anything. */
internal suspend fun MacEmbyClient.recoverSession(
    server: MacServerConfig,
    cloud: List<SavedServer>,
): MacServerConfig? {
    val candidates = cloud.filter { server.matchesSession(it) }
    val saved = candidates.singleOrNull { it.id == server.id } ?: candidates.singleOrNull() ?: return null
    val token = saved.accessToken.trim().takeIf { it.isNotEmpty() && it != server.accessToken } ?: return null
    val next = server.copy(accessToken = token)
    browse(next, limit = 1)
    return next
}

/** A restored connection may use the mobile ID. Keep local references usable after that move. */
internal fun MacAppSnapshot.remapServers(aliases: Map<String, String>): MacAppSnapshot {
    if (aliases.isEmpty()) return this
    fun rename(id: String) = aliases[id] ?: id
    fun key(value: String): String {
        val id = aliases.keys.firstOrNull { value.startsWith("$it:") } ?: return value
        return rename(id) + value.removePrefix(id)
    }
    fun remap(item: MacMediaItem) = item.copy(serverId = rename(item.serverId))
    return copy(
        activeServerId = activeServerId?.let(::rename),
        favorites = favorites.map(::remap),
        watchlist = watchlist.map(::remap),
        history = history.map { it.copy(serverId = rename(it.serverId), media = it.media?.let(::remap)) },
        hiddenHistory = hiddenHistory.mapKeys { key(it.key) },
        calendar = calendar.map { it.copy(serverId = it.serverId?.let(::rename)) },
        viewingSessions = viewingSessions.map {
            it.copy(
                media = it.media.copy(serverId = it.media.serverId?.let(::rename), mediaKey = key(it.media.mediaKey)),
                seriesKey = it.seriesKey?.let(::key),
            )
        },
    )
}
