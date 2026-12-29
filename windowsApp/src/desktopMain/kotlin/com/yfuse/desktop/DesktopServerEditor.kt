package com.yfuse.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.*
import com.yfuse.core.model.ServerRoute
import com.yfuse.core.model.normalizedRoutes
import com.yfuse.feature.servers.ServerEditorGroup
import com.yfuse.feature.servers.ServerEditorTitle
import com.yfuse.feature.servers.ServerFormInput
import com.yfuse.feature.servers.ServerFormRow

internal enum class ServerEditorPage(val title: String) {
    Configuration("服务配置"), Routes("切换线路"), Icon("修改图标"),
}

internal fun List<DesktopServerConfig>.excludedFromAggregation(): Set<String> =
    filter { it.aggregateEnabled == false }.mapTo(mutableSetOf()) { it.id }

internal fun DesktopController.updateServer(
    expected: DesktopServerConfig,
    edit: (DesktopServerConfig) -> DesktopServerConfig,
): Boolean {
    val current = data.servers.firstOrNull { it.id == expected.id } ?: return false
    if (!expected.sameSession(current)) {
        status = "服务器已变更，请重新选择"
        return false
    }
    val changed = edit(current)
    change { snapshot ->
        snapshot.copy(servers = snapshot.servers.map { if (it.id == current.id) changed else it })
    }
    return true
}

internal fun DesktopServerConfig.availableRoutes(): List<ServerRoute> {
    val valid = routes.normalizedRoutes().filter {
        runCatching { DesktopEmbyClient.normalizeBaseUrl(it.url) }.isSuccess
    }
    val url = baseUrl.trimEnd('/')
    if (valid.any { it.url == url }) return valid
    val id = ServerRoute.nextId(valid.map { it.id })
    return (listOf(ServerRoute(id, if (valid.isEmpty()) "主线路" else "当前线路", url)) + valid)
        .take(ServerRoute.MAX_ROUTES)
}

@Composable
internal fun DesktopServerEditor(
    app: DesktopController,
    server: DesktopServerConfig,
    initial: ServerEditorPage,
    dismiss: () -> Unit,
    signIn: () -> Unit,
) {
    var page by remember { mutableStateOf(initial) }
    var name by remember { mutableStateOf(server.name) }
    var note by remember { mutableStateOf(server.note.orEmpty()) }
    var route by remember { mutableStateOf<ServerRoute?>(null) }
    val close: () -> Unit = { if (page == initial) dismiss() else page = initial }
    val target = route
    if (target != null) {
        val warning = if (target.url.startsWith("http://")) "HTTP 会明文传输授权。" else ""
        ConfirmDialog(
            title = "切换到${target.name}？",
            message = "将使用 ${server.name} 的现有授权连接 ${target.url}。$warning 请确认它是同一台受信任的服务器。",
            confirmLabel = "切换线路", onDismiss = { route = null },
            onConfirm = {
                route = null
                if (app.playing || app.connecting || app.accessFor(server) == ServerAccess.Checking) {
                    app.status = "请先结束播放或等待连接完成"
                } else if (server.availableRoutes().contains(target) && app.updateServer(server) {
                        it.copy(baseUrl = target.url, routes = it.availableRoutes(), movies = null, series = null)
                    }) {
                    dismiss()
                    app.select(server.id)
                }
            },
        )
        return
    }
    GlassDialog(onDismiss = close, maxWidth = 600.dp, contentPadding = 18.dp) {
        OverlayHeader(page.title, subtitle = server.name, onClose = close)
        when (page) {
            ServerEditorPage.Configuration -> {
                ServerEditorGroup {
                    ServerFormInput("名称", name, true, capsule = true, placeholder = "服务器名称") { name = it }
                    ServerFormInput("备注", note, false, capsule = true, placeholder = "备注（可选）") { note = it.take(200) }
                }
                ServerEditorTitle("服务器地址")
                val address = remember(server.baseUrl) { ServerDraft().apply { editAddress(server.baseUrl) } }
                ServerEditorGroup {
                    // Treat the connection as a single endpoint. Never submit a saved
                    // token to a partly edited host or restore a password into the form.
                    val fields = listOf(
                        "主机" to address.host, "路径" to address.path.ifBlank { "/" },
                        "端口" to address.port, "HTTPS" to if (address.https) "开启" else "关闭",
                    )
                    for ((label, value) in fields) {
                        ServerFormRow(label, divider = true, capsule = true) {
                            Text(value, color = LocalPalette.current.text, style = AppTypography.body.regular)
                        }
                    }
                    OverlayActionRow("切换线路", { page = ServerEditorPage.Routes },
                        description = "备用线路 ${server.availableRoutes().size - 1}")
                }
                ServerEditorTitle("登录信息")
                ServerEditorGroup {
                    ServerFormRow("用户名", divider = true, capsule = true) {
                        Text(server.username.ifBlank { "未设置" }, style = AppTypography.body.regular)
                    }
                    OverlayActionRow("重新登录", signIn, description = "保留现有授权，重新登录时再输入密码。")
                    OverlayActionRow("修改图标", { page = ServerEditorPage.Icon })
                }
                YfButton(label = "保存", modifier = Modifier.fillMaxWidth(), enabled = name.isNotBlank(), onClick = {
                    if (app.updateServer(server) { it.copy(name = name.trim(), note = note.trim()) }) dismiss()
                })
            }
            ServerEditorPage.Routes -> ServerRoutesEditor(app, server) { route = it }
            ServerEditorPage.Icon -> {
                var emoji by remember { mutableStateOf(server.iconEmoji.orEmpty()) }
                ServerEditorGroup {
                    ServerFormInput("图标", emoji, false, capsule = true, placeholder = "输入表情或首字，留空使用名称") { emoji = it }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (symbol in listOf("🎬", "🎞️", "📺", "🍿", "🏠")) {
                        GlassActionPill(symbol, { emoji = symbol }, Modifier.weight(1f), prominent = emoji == symbol)
                    }
                }
                YfButton(label = "保存", modifier = Modifier.fillMaxWidth(), onClick = {
                    val label = emoji.trim()
                    val icon = if (label.isBlank()) "" else Regex("\\X").find(label)?.value.orEmpty()
                    if (app.updateServer(server) { it.copy(iconEmoji = icon) }) close()
                })
            }
        }
    }
}

@Composable
private fun ServerRoutesEditor(
    app: DesktopController,
    server: DesktopServerConfig,
    choose: (ServerRoute) -> Unit,
) {
    val entries = server.availableRoutes()
    var name by remember { mutableStateOf("") }
    var address by remember { mutableStateOf("") }
    var deleting by remember { mutableStateOf<ServerRoute?>(null) }
    ServerEditorGroup {
        for (item in entries) {
            val active = item.url == server.baseUrl.trimEnd('/')
            OverlayOptionRow(item.name, active, onClick = { if (!active) choose(item) }, description = item.url)
            if (!active && item != entries.first()) {
                if (deleting == item) {
                    OverlayButtonRow(
                        dismissLabel = "取消", confirmLabel = "确认移除", onDismiss = { deleting = null },
                        onConfirm = {
                            app.updateServer(server) { it.copy(routes = it.availableRoutes() - item) }
                            deleting = null
                        },
                    )
                } else {
                    OverlayActionRow("移除${item.name}", { deleting = item }, destructive = true)
                }
            }
        }
    }
    if (entries.size < ServerRoute.MAX_ROUTES) {
        val url = runCatching { DesktopEmbyClient.normalizeBaseUrl(address) }.getOrNull()
            ?.takeIf { it.length <= ServerRoute.MAX_URL_CHARS }
        val duplicate = entries.any { it.url == url }
        ServerEditorTitle("添加备用线路")
        ServerEditorGroup {
            ServerFormInput("线路名称", name, true, capsule = true, placeholder = "备用线路") { name = it }
            ServerFormInput("线路地址", address, false, capsule = true, placeholder = "https://media.example.com") { address = it }
        }
        if (address.isNotBlank() && (url == null || duplicate)) {
            Text(if (duplicate) "此地址已存在" else "请填写完整的 HTTP 或 HTTPS 地址", color = LocalPalette.current.error)
        }
        YfButton(label = "添加线路", enabled = url != null && !duplicate, modifier = Modifier.fillMaxWidth(), onClick = {
            if (url != null && !duplicate) {
                val added = ServerRoute(ServerRoute.nextId(entries.map { it.id }),
                    ServerRoute.sanitizeName(name, "备用线路"), url)
                app.updateServer(server) { it.copy(routes = (entries + added).normalizedRoutes()) }
                name = ""
                address = ""
            }
        })
    }
}
