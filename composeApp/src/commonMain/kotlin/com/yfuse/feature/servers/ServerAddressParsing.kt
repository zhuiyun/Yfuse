package com.yfuse.feature.servers

internal data class ParsedServerAddress(
    val https: Boolean?,
    val host: String,
    val port: String?,
    val basePath: String,
)

internal fun defaultServerPort(https: Boolean): String = if (https) "443" else "8096"

/**
 * A port that only HTTPS answers on — 443, or Emby and Jellyfin's 8920 — names the protocol as
 * well, so `192.168.1.8:8920` is not sent over the LAN host's HTTP guess.
 */
internal fun portImpliesHttps(port: String?): Boolean = port == "443" || port == "8920"

/**
 * A host that is almost certainly on the user's own network: a private IPv4 address (10/8,
 * 172.16/12, 192.168/16), loopback, `localhost`, or an mDNS `.local` name. Emby and Jellyfin
 * answer those on plain HTTP, port 8096; HTTPS there needs a certificate few home servers have.
 *
 * Narrower than `isLocalServiceHost`, which also takes any single-label name: a domain being
 * typed passes through one ("media" before ".example.com"), and the protocol would flip with
 * every keystroke. An IPv4 address only counts once all four parts are there.
 */
internal fun isLanServerHost(host: String): Boolean {
    val name = host.trim().trimEnd('.').lowercase()
    if (name == "localhost" || name.endsWith(".local")) return true
    val parts = name.split('.').map { part -> part.takeIf { it.all(Char::isDigit) }?.toIntOrNull() }
    if (parts.size != 4 || parts.any { it == null || it > 255 }) return false
    val (first, second) = parts.filterNotNull()
    return first == 10 || first == 127 || (first == 172 && second in 16..31) || (first == 192 && second == 168)
}

/**
 * Accepts `host`, `host:port`, and complete HTTP(S) URLs with an optional base path.
 * A partial scheme such as `http://` is deliberately left untouched while typing.
 */
internal fun parseServerAddress(value: String): ParsedServerAddress? {
    val trimmed = value.trim()
    if (trimmed.isBlank() || trimmed.any(Char::isWhitespace)) return null

    val schemeEnd = trimmed.indexOf("://")
    val scheme = if (schemeEnd >= 0) trimmed.substring(0, schemeEnd) else null
    if (scheme != null && !scheme.equals("http", true) && !scheme.equals("https", true)) {
        return null
    }
    val remainder = if (schemeEnd >= 0) trimmed.substring(schemeEnd + 3) else trimmed
    val authorityEnd =
        listOf(remainder.indexOf('/'), remainder.indexOf('?'), remainder.indexOf('#'))
            .filter { it >= 0 }
            .minOrNull()
            ?: remainder.length
    val authority = remainder.substring(0, authorityEnd)
    if (authority.isBlank() || '@' in authority) return null

    val host: String
    val port: String?
    if (authority.startsWith('[')) {
        val closing = authority.indexOf(']')
        if (closing <= 1) return null
        host = authority.substring(0, closing + 1)
        val suffix = authority.substring(closing + 1)
        port =
            when {
                suffix.isBlank() -> null
                suffix.startsWith(':') && suffix.drop(1).all(Char::isDigit) -> suffix.drop(1)
                else -> return null
            }
    } else {
        val colon = authority.lastIndexOf(':')
        if (colon >= 0) {
            val candidatePort = authority.substring(colon + 1)
            if (candidatePort.isBlank() || !candidatePort.all(Char::isDigit)) return null
            host = authority.substring(0, colon)
            port = candidatePort
        } else {
            host = authority
            port = null
        }
    }
    if (host.isBlank()) return null
    val path =
        remainder
            .substring(authorityEnd)
            .substringBefore('?')
            .substringBefore('#')
    return ParsedServerAddress(
        https = scheme?.equals("https", ignoreCase = true),
        host = host,
        port = port,
        basePath = normalizeBasePath(path),
    )
}

internal fun normalizeBasePath(value: String): String {
    val path =
        value
            .trim()
            .substringBefore('?')
            .substringBefore('#')
            .trim('/')
    return if (path.isBlank()) "" else "/$path"
}

internal fun validServerPort(value: String): Boolean =
    value.isBlank() || value.toIntOrNull()?.let { it in 1..65_535 } == true

/**
 * Splits a saved server's absolute baseUrl (e.g. `https://demo.example.com:8096`) back into
 * the (https, host, port) triple the add-server form expects. Falls back to the form's
 * defaults when the URL is missing components, so editing never throws.
 */
internal fun parseBaseUrl(baseUrl: String): ParsedServerAddress {
    val parsed = parseServerAddress(baseUrl)
    val https = parsed?.https ?: true
    return parsed?.copy(
        https = https,
        port = parsed.port ?: defaultServerPort(https),
    ) ?: ParsedServerAddress(
        https = true,
        host = baseUrl.trim(),
        port = defaultServerPort(true),
        basePath = "",
    )
}
