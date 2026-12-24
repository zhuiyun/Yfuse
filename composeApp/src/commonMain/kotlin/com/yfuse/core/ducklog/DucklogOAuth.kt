package com.yfuse.core.ducklog

import com.yfuse.core.security.platformCryptoPrimitives
import com.yfuse.core.security.toBase64Url
import kotlinx.serialization.Serializable
import java.net.URLDecoder
import java.net.URLEncoder

internal const val DUCKLOG_CALLBACK = "yfuse://ducklog/callback"
internal const val AUTH_WINDOW_MS = 10 * 60_000L

/** Stored only in the active user's encrypted partition while the browser is open. */
@Serializable
internal class BrowserLogin(
    val state: String,
    val verifier: String,
    val createdAt: Long,
) {
    fun isValid(now: Long) = now >= createdAt && now - createdAt < AUTH_WINDOW_MS

    fun url(): String {
        val challenge = platformCryptoPrimitives().sha256(verifier.encodeToByteArray()).toBase64Url()
        val redirect = URLEncoder.encode(DUCKLOG_CALLBACK, "UTF-8")
        return "$DUCKLOG_SITE/oauth/authorize?response_type=code&client_id=$DUCKLOG_CLIENT" +
            "&redirect_uri=$redirect&code_challenge=$challenge&code_challenge_method=S256" +
            "&scope=public+offline_access&state=$state"
    }

    companion object {
        fun create(now: Long): BrowserLogin {
            val crypto = platformCryptoPrimitives()
            return BrowserLogin(crypto.randomBytes(32).toBase64Url(), crypto.randomBytes(32).toBase64Url(), now)
        }
    }
}

internal class DucklogCallback(
    val state: String,
    val code: String?,
) {
    companion object {
        /** Reject alternate hosts, paths, fragments, duplicate parameters and ambiguous replies. */
        fun parse(uri: String): DucklogCallback? {
            if (uri.length > 4096 || !uri.startsWith("$DUCKLOG_CALLBACK?") || '#' in uri) return null
            val args = mutableMapOf<String, String>()
            try {
                for (pair in uri.substringAfter('?').split('&')) {
                    val key = URLDecoder.decode(pair.substringBefore('='), "UTF-8")
                    val value = URLDecoder.decode(pair.substringAfter('=', ""), "UTF-8")
                    if (value.isBlank() || value.any { it.isISOControl() } || args.put(key, value) != null) return null
                }
            } catch (_: IllegalArgumentException) {
                return null
            }
            val state = args["state"] ?: return null
            if (args.size != 2 || (args["code"] == null && args["error"] != "access_denied")) return null
            return DucklogCallback(state, args["code"])
        }
    }
}
