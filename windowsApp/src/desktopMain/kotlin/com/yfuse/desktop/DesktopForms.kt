package com.yfuse.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.*
import java.time.LocalDate

// The grid may dispose the form when scrolling. Keep the draft in the page, never in saved state.
@Stable
internal class ServerDraft {
    var name by mutableStateOf("")
    var address by mutableStateOf("https://")
        private set
    var user by mutableStateOf("")
    var password by mutableStateOf("")
    var kind by mutableStateOf("Emby")
    var allowHttp by mutableStateOf(false)

    fun editAddress(value: String) {
        if (address != value) allowHttp = false
        address = value
    }
}

@Composable
internal fun DesktopServerForm(
    draft: ServerDraft,
    connecting: Boolean,
    normalize: (String) -> String,
    connect: (String, String, String, String, String, Boolean) -> Unit,
) {
    val types = listOf("Emby", "Jellyfin")
    val valid = remember(draft.address) { runCatching { normalize(draft.address) }.isSuccess }
    val http = draft.address.trim().startsWith("http:", ignoreCase = true)
    var reveal by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.space.md)) {
        Text(
            "连接媒体服务器",
            modifier = Modifier.weight(1f).semantics { heading() },
            style = AppTypography.section.strong,
        )
        SettingSegmentControl(types, types.indexOf(draft.kind), expanded = false) { index ->
            if (!connecting) draft.kind = types[index]
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(Dimens.space.md)) {
        YfFormField(draft.name, { draft.name = it }, "名称（可选）", Modifier.weight(1f), enabled = !connecting)
        YfFormField(
            draft.address, draft::editAddress, "服务器地址", Modifier.weight(2f),
            placeholder = "https://media.example.com", enabled = !connecting,
        )
    }
    Row(horizontalArrangement = Arrangement.spacedBy(Dimens.space.md)) {
        YfFormField(draft.user, { draft.user = it }, "用户名", Modifier.weight(1f), enabled = !connecting)
        YfFormField(
            draft.password, { draft.password = it }, "密码", Modifier.weight(1f), enabled = !connecting,
            visualTransformation = if (reveal) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = AppIcons.Eye,
            trailingIconContentDescription = if (reveal) "隐藏密码" else "显示密码",
            onTrailingIconClick = { reveal = !reveal },
        )
    }
    if (!valid && draft.address.trim() !in listOf("", "https://", "http://")) {
        Text(
            "请填写完整的 HTTP 或 HTTPS 服务器地址。",
            color = LocalPalette.current.error, style = AppTypography.body.medium, modifier = Modifier.liveStatus(),
        )
    }
    if (http) {
        SwitchRow(
            "我信任此网络并允许 HTTP 连接", checked = draft.allowHttp, enabled = !connecting,
            description = "HTTP 会明文传输密码和令牌。建议使用 HTTPS。",
            onChange = { draft.allowHttp = it },
        )
    }
    YfButton(
        label = if (connecting) "登录中…" else "登录并连接",
        modifier = Modifier.widthIn(max = 280.dp),
        enabled = !connecting && valid && draft.user.isNotBlank() && (!http || draft.allowHttp),
        loading = connecting,
        onClick = {
            connect(draft.name, draft.address, draft.user, draft.password, draft.kind, draft.allowHttp)
            draft.password = ""
            reveal = false
        },
    )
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
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Dimens.space.md),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                YfFormField(title, { title = it }, "剧集名称", Modifier.weight(1f))
                YfFormField(episode, { episode = it }, "集数", Modifier.width(110.dp * scale))
                YfFormField(date, { date = it }, "播出日期", Modifier.width(154.dp * scale))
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
