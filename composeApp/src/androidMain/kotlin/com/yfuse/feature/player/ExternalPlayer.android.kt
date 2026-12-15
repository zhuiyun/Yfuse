package com.yfuse.feature.player

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import com.yfuse.core.designsystem.ConfirmDialog

/**
 * User-triggered escape hatch for a representation the in-app engines cannot render.
 *
 * The authenticated URL is handed directly to Android's chosen player and is never logged or
 * copied to an intermediate file. Only media-safe schemes are allowed.
 */
internal fun openExternalPlayer(
    context: Context,
    mediaUrl: String,
    title: String,
    positionMs: Long = 0L,
    headers: Map<String, String> = emptyMap(),
): Boolean {
    val uri = runCatching { Uri.parse(mediaUrl) }.getOrNull() ?: return false
    if (uri.scheme?.lowercase() !in setOf("http", "https", "content", "file")) return false
    val intent =
        Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "video/*")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            putExtra(Intent.EXTRA_TITLE, title)
            // The de-facto handover contract MX Player, VLC and Just Player all read: a title,
            // the position to start from, and request headers as alternating key/value pairs.
            putExtra("title", title)
            if (positionMs > 0L) putExtra("position", positionMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
            if (headers.isNotEmpty()) {
                putExtra("headers", headers.flatMap { (key, value) -> listOf(key, value) }.toTypedArray())
            }
        }
    // No `resolveActivity` gate: since Android 11 it answers null for every package the
    // manifest's <queries> does not name, and the chooser itself reports the empty case.
    return try {
        context.startActivity(Intent.createChooser(intent, "选择外部播放器"))
        true
    } catch (_: ActivityNotFoundException) {
        false
    }
}

private const val HANDOFF_PREFERENCES = "player_external_handoff"
private const val CREDENTIAL_HANDOFF_ACKNOWLEDGED = "credential_handoff_acknowledged"

internal data class ExternalPlayerRequest(
    val mediaUrl: String,
    val title: String,
    val positionMs: Long,
    val headers: Map<String, String>,
)

/** The credential acknowledgement uses the same modal surface as the rest of the player. */
@Composable
internal fun rememberExternalPlayerOpener(
    context: Context,
    onUnavailable: () -> Unit,
): (ExternalPlayerRequest) -> Unit {
    var pending by remember(context) { mutableStateOf<ExternalPlayerRequest?>(null) }
    val unavailable by rememberUpdatedState(onUnavailable)
    val preferences = remember(context) { context.getSharedPreferences(HANDOFF_PREFERENCES, Context.MODE_PRIVATE) }

    fun open(request: ExternalPlayerRequest) {
        if (!openExternalPlayer(
                context,
                request.mediaUrl,
                request.title,
                request.positionMs,
                request.headers,
            )
        ) {
            unavailable()
        }
    }
    pending?.let { request ->
        ConfirmDialog(
            title = "外部播放器会拿到登录凭据",
            message =
                "这个视频链接带有你的服务器登录凭据。交给外部播放器后，在凭据有效期间那个应用都能用它访问你的媒体库。" +
                    "只在你信任它时继续；这台设备以后不再询问。",
            confirmLabel = "继续",
            onConfirm = {
                preferences.edit().putBoolean(CREDENTIAL_HANDOFF_ACKNOWLEDGED, true).apply()
                pending = null
                open(request)
            },
            onDismiss = { pending = null },
        )
    }
    return { request ->
        if (!mediaUrlCarriesCredential(request.mediaUrl) ||
            preferences.getBoolean(CREDENTIAL_HANDOFF_ACKNOWLEDGED, false)
        ) {
            open(request)
        } else {
            pending = request
        }
    }
}
