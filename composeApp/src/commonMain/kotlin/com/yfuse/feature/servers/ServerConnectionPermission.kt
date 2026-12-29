package com.yfuse.feature.servers

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import com.yfuse.core.designsystem.ConfirmDialog
import com.yfuse.core.network.isLocalServiceHost
import com.yfuse.core.network.localNetworkConnectionsRestricted
import com.yfuse.core.network.localNetworkPermissionGranted
import com.yfuse.core.network.rememberLocalNetworkPermissionRequest
import io.ktor.http.Url

/** A hostname may resolve to a LAN even when it is not visibly a private address. */
internal fun serverMayNeedLanPermission(url: String): Boolean {
    val host =
        runCatching {
            Url(url)
                .host
                .lowercase()
                .removeSurrounding("[", "]")
                .removePrefix("::ffff:")
                .trimEnd('.')
        }.getOrNull()
            ?.takeIf { it.isNotBlank() } ?: return false
    if (host == "localhost" || host.endsWith(".localhost") || host == "::1") return false
    val ipv4 = host.split('.').let { parts -> parts.size == 4 && parts.all { it.toIntOrNull() in 0..255 } }
    if (ipv4 && host.startsWith("127.")) return false
    return host.isLocalServiceHost() || (!ipv4 && ':' !in host)
}

/** Loopback stays inside this app's profile and does not require LAN permission. */
internal fun serverUsesLocalNetwork(url: String): Boolean {
    val host =
        runCatching {
            Url(url)
                .host
                .lowercase()
                .removeSurrounding("[", "]")
                .removePrefix("::ffff:")
        }.getOrNull()
            ?.takeIf { it.isNotBlank() } ?: return false
    if (host == "localhost" || host.endsWith(".localhost") || host == "::1" || host.startsWith("127.")) return false
    return host.isLocalServiceHost()
}

internal fun ServersIntent.connectsToServer(): Boolean =
    this == ServersIntent.Submit ||
        this == ServersIntent.LoginAndSave ||
        this is ServersIntent.LoginWithPassword ||
        this == ServersIntent.StartQuickConnect ||
        this is ServersIntent.SelectDiscovered ||
        this is ServersIntent.SelectPlexCloudServer ||
        this is ServersIntent.SignInWithSession

internal fun connectionIntentAfterPermission(
    action: ServersIntent,
    endpoint: String,
    granted: Boolean,
): ServersIntent =
    when {
        granted || !serverUsesLocalNetwork(endpoint) -> action
        // A phone is waiting to hear how its session went: it is answered, not dropped.
        action is ServersIntent.SignInWithSession -> action.copy(localNetworkDenied = true)
        else -> ServersIntent.LocalNetworkPermissionDenied
    }

/** The address [action] connects to, where it names its own; the form's otherwise. */
private fun ServersIntent.endpointOr(form: String): String =
    when (this) {
        is ServersIntent.SelectDiscovered -> server.address
        is ServersIntent.SignInWithSession -> server.baseUrl
        else -> form
    }

/** Ask on explicit connection actions, including hostnames whose DNS can resolve to a LAN. */
@Composable
fun rememberServerConnectionIntent(
    state: ServersState,
    onIntent: (ServersIntent) -> Unit,
): (ServersIntent) -> Unit {
    var pending by remember { mutableStateOf<ServersIntent?>(null) }
    var requesting by remember { mutableStateOf(false) }
    val currentState by rememberUpdatedState(state)
    val dispatch by rememberUpdatedState(onIntent)

    fun complete(granted: Boolean) {
        val action = pending ?: return
        pending = null
        requesting = false
        if (!currentState.dialogVisible) return
        val endpoint = action.endpointOr(currentState.form.url)
        // A refused LAN permission must not prevent connecting to an Internet server.
        dispatch(connectionIntentAfterPermission(action, endpoint, granted))
    }
    val request = rememberLocalNetworkPermissionRequest(onGranted = { complete(true) }, onDenied = { complete(false) })
    if (pending != null && !requesting) {
        ConfirmDialog(
            title = "允许访问局域网？",
            message = "连接家庭服务器需要查找附近设备。允许后才能访问局域网地址，公网地址可先尝试直接连接。",
            confirmLabel = "继续授权",
            dismissLabel = "暂不允许",
            onConfirm = {
                requesting = true
                request()
            },
            onDismiss = { complete(false) },
        )
    }
    return { action ->
        if (action.connectsToServer() &&
            localNetworkConnectionsRestricted() &&
            !localNetworkPermissionGranted() &&
            serverMayNeedLanPermission(action.endpointOr(currentState.form.url))
        ) {
            if (pending == null) {
                pending = action
            }
        } else {
            dispatch(action)
        }
    }
}
