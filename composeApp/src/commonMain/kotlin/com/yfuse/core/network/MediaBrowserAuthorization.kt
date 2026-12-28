package com.yfuse.core.network

/** Jellyfin 12 accepts the standard Authorization scheme; legacy Emby headers stay compatible. */
fun mediaBrowserAuthorization(
    accessToken: String,
    identity: String? = null,
): String {
    val prefix = identity?.takeIf { it.startsWith("MediaBrowser ") } ?: "MediaBrowser"
    val escaped = accessToken.replace("\\", "\\\\").replace("\"", "\\\"")
    require('\r' !in escaped && '\n' !in escaped) { "Invalid access token" }
    return prefix + (if (prefix == "MediaBrowser") " " else ", ") + "Token=\"$escaped\""
}
