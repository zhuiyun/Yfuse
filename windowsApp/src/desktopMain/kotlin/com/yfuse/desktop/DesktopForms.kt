package com.yfuse.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.input.KeyboardType
import com.yfuse.core.model.MediaServerKind
import com.yfuse.feature.servers.*
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.*
import java.time.LocalDate

// A draft lives only for the lifetime of the dialog. Never persist the original password.
@Stable
internal class ServerDraft {
    var name by mutableStateOf("")
    var user by mutableStateOf("")
    var password by mutableStateOf("")
    var kind by mutableStateOf("Emby")
    var allowHttp by mutableStateOf(false)
    var https by mutableStateOf(true)
        private set
    var host by mutableStateOf("")
        private set
    var port by mutableStateOf("443")
        private set
    var path by mutableStateOf("")
        private set
    val address: String
        get() {
            val scheme = if (https) "https" else "http"
            val suffix = port.takeUnless { it.isBlank() || it == if (https) "443" else "80" }
            return "$scheme://$host" + suffix?.let { ":$it" }.orEmpty() + normalizeBasePath(path)
        }

    fun editAddress(value: String) {
        allowHttp = false
        val parsed = parseServerAddress(value)
        host = parsed?.host ?: value
        if (parsed == null) return
        if (parsed.https != null) {
            https = parsed.https
            // An absolute URL is authoritative, including the absence of a custom port or path.
            port = parsed.port ?: if (https) "443" else "80"
            path = parsed.basePath
        } else {
            parsed.port?.let { port = it }
            if (parsed.basePath.isNotBlank()) path = parsed.basePath
        }
    }

    fun toggleProtocol() {
        allowHttp = false
        if (port == defaultServerPort(https) || port == "80") port = defaultServerPort(!https)
        https = !https
    }

    fun editPort(value: String) { allowHttp = false; port = value.trim() }
    fun editPath(value: String) { allowHttp = false; path = value }
}

@Composable
internal fun DesktopServerForm(
    draft: ServerDraft,
    connecting: Boolean,
    normalize: (String) -> String,
    connect: (String, String, String, String, String, Boolean) -> Unit,
    dismiss: () -> Unit,
    signingIn: Boolean,
    message: String,
) {
    val valid = remember(draft.address, draft.host, draft.port) {
        parseServerAddress(draft.host) != null && validServerPort(draft.port) &&
            runCatching { normalize(draft.address) }.isSuccess
    }
    val canSubmit = !connecting && valid && draft.user.isNotBlank() && (draft.https || draft.allowHttp)
    fun submit() {
        if (!canSubmit) return
        connect(draft.name, draft.address, draft.user, draft.password, draft.kind, draft.allowHttp)
        draft.password = ""
    }
    DisposableEffect(draft) { onDispose { draft.password = "" } }
    GlassDialog(
        onDismiss = dismiss, dismissEnabled = !connecting, dimBackground = true,
        maxWidth = 600.dp, contentPadding = 18.dp,
    ) {
        OverlayHeader(
            title = if (signingIn) "重新登录服务器" else "登录服务器",
            subtitle = if (signingIn) "同步仅保存登录授权，原密码不会上传或回填。" else null,
            onClose = if (connecting) null else dismiss,
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            for (kind in listOf(MediaServerKind.Emby, MediaServerKind.Jellyfin)) {
                ServerProviderSegment(kind.name, kind, MediaServerKind.valueOf(draft.kind), Modifier.weight(1f), !connecting) {
                    draft.kind = kind.name
                }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            ServerFormInput("显示名称", draft.name, false, !connecting, "留空使用服务器名称", capsule = true) {
                draft.name = it
            }
            ServerFormInput("服务器地址", draft.host, false, !connecting, "media.example.com",
                capsule = true, keyboardType = KeyboardType.Uri,
                leading = {
                    GlassActionPill(if (draft.https) "https://" else "http://", draft::toggleProtocol,
                        Modifier.padding(end = 8.dp), enabled = !connecting, compact = true)
                }, onValueChange = draft::editAddress)
            if (!valid && draft.host.isNotBlank()) {
                Text("请填写有效的服务器地址和端口。", color = LocalPalette.current.error,
                    style = AppTypography.caption.medium, modifier = Modifier.liveStatus())
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.weight(1f)) {
                    ServerFormInput("端口", draft.port, false, !connecting, keyboardType = KeyboardType.Number,
                        capsule = true, onValueChange = draft::editPort)
                }
                Box(Modifier.weight(1f)) {
                    ServerFormInput("路径（可空）", draft.path, false, !connecting, capsule = true, onValueChange = draft::editPath)
                }
            }
            ServerFormInput("用户名", draft.user, false, !connecting, "输入用户名", capsule = true) { draft.user = it }
            ServerFormInput("密码", draft.password, false, !connecting, "留空表示无密码",
                password = true, autoFocus = signingIn, capsule = true, onSubmit = ::submit) { draft.password = it }
        }
        if (!draft.https) {
            SwitchRow("我信任此网络并允许 HTTP 连接", checked = draft.allowHttp, enabled = !connecting,
                description = "HTTP 会明文传输密码和令牌。建议使用 HTTPS。", onChange = { draft.allowHttp = it })
        }
        if (message.isNotBlank()) Text(message, color = LocalPalette.current.sub,
            style = AppTypography.body.regular, modifier = Modifier.liveStatus())
        YfButton(label = if (connecting) "登录中…" else "登录并连接", modifier = Modifier.fillMaxWidth(),
            enabled = canSubmit, loading = connecting, onClick = ::submit)
    }
}

@Composable
internal fun DesktopCalendarForm(
    onAdd: (String, String, String) -> Unit,
    onRefresh: () -> Unit,
) {
    var title by remember { mutableStateOf("") }
    var episode by remember { mutableStateOf("S01E01") }
    var date by remember { mutableStateOf(LocalDate.now().toString()) }
    val validDate = remember(date) { runCatching { LocalDate.parse(date.trim()) }.isSuccess }
    val actions: @Composable () -> Unit = {
        YfButton(
            "添加",
            modifier = Modifier.widthIn(max = 112.dp),
            enabled = title.isNotBlank() && episode.isNotBlank() && validDate,
            onClick = {
                onAdd(title.trim(), episode.trim(), date.trim())
                title = ""
            },
        )
        TextButton(onClick = onRefresh) { Text("刷新") }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        val separate = maxWidth < 620.dp * scale
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (separate) YfFormField(title, { title = it }, "剧集名称", Modifier.fillMaxWidth())
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Dimens.space.md),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (!separate) YfFormField(title, { title = it }, "剧集名称", Modifier.weight(1f))
                YfFormField(episode, { episode = it }, "集数", if (separate) Modifier.weight(1f) else Modifier.width(110.dp * scale))
                YfFormField(date, { date = it }, "播出日期", if (separate) Modifier.weight(1.4f) else Modifier.width(154.dp * scale))
                if (!separate) actions()
            }
            if (!validDate) {
                Text(
                    "请按年-月-日填写有效日期，例如 2026-12-28。",
                    style = AppTypography.body.medium, color = LocalPalette.current.error, modifier = Modifier.liveStatus(),
                )
            }
            if (separate) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    actions()
                }
            }
        }
    }
}
