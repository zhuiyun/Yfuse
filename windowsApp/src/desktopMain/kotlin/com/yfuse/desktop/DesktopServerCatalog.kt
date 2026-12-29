package com.yfuse.desktop

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.*
import com.yfuse.feature.servers.*
import androidx.compose.foundation.focusable
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*

internal enum class ServerAccess(val label: String) {
    Unknown("待检查"), Pending("使用时验证"), Checking("检查中…"), Available("已连接"), Missing("缺少登录授权"),
    Refused("授权已失效"), Forbidden("没有访问权限"), Unavailable("连接失败");

    val needsSignIn get() = this == Missing || this == Refused
}

internal fun DesktopServerConfig.sameSession(other: DesktopServerConfig?): Boolean =
    other != null && id == other.id && userId == other.userId && baseUrl == other.baseUrl &&
        serverKind == other.serverKind && deviceId == other.deviceId && accessToken == other.accessToken

@Composable
internal fun DesktopServerCatalog(
    app: DesktopController,
    recover: (() -> Unit)? = null,
    openAccount: (() -> Unit)? = null,
    automaticConnection: Boolean = true,
    setAutomaticConnection: ((Boolean) -> Unit)? = null,
    extraActions: @Composable RowScope.() -> Unit = {},
) {
    val servers = app.data.servers
    var openLink by remember { mutableStateOf(false) }
    if (openLink) OpenStreamDialog(app) { openLink = false }
    var filter by remember { mutableIntStateOf(0) }
    var alphabetical by remember { mutableStateOf(false) }
    val visible = servers.filter {
        when (filter) {
            1 -> app.accessFor(it) == ServerAccess.Available
            2 -> app.accessFor(it).needsSignIn
            else -> true
        }
    }.let { if (alphabetical) it.sortedBy { server -> server.name.lowercase() } else it }
    val quick = remember { ServerMenuState() }
    var editor by remember { mutableStateOf<Pair<String, ServerEditorPage>?>(null) }
    var menu by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<DesktopServerConfig?>(null) }
    var draft by remember { mutableStateOf(ServerDraft()) }
    var signingIn by remember { mutableStateOf<String?>(null) }
    val grid = rememberLazyGridState()
    LaunchedEffect(servers.map { it.id }) { app.refreshServers() }
    LaunchedEffect(app.openForm, signingIn) {
        if (app.openForm) grid.scrollToItem(0) else {
            app.serverFormMessage = ""
            draft = ServerDraft()
            signingIn = null
        }
    }

    fun login(server: DesktopServerConfig) {
        menu = null
        draft = ServerDraft().apply {
            editAddress(server.baseUrl)
            name = server.name
            user = server.username
            kind = server.serverKind
        }
        signingIn = server.id
        app.openForm = true
    }

    val target = servers.firstOrNull { it.id == quick.id }
    val panel = target?.let { server ->
        fun edit(page: ServerEditorPage) { editor = server.id to page }
        val aggregate = server.aggregateEnabled != false
        ServerMenuContent(server.id, server.name, server.iconTint, serverMenuActions(
            canManage = true, current = app.data.active?.id == server.id, aggregate = aggregate,
            configure = { edit(ServerEditorPage.Configuration) },
            toggleAggregation = { app.updateServer(server) { it.copy(aggregateEnabled = !aggregate) } },
            makeDefault = { app.select(server.id) },
            routes = { edit(ServerEditorPage.Routes) },
            refresh = {
                when {
                    app.accessFor(server).needsSignIn -> login(server)
                    server.accessToken.isBlank() -> app.select(server.id)
                    else -> app.countMedia(server)
                }
            },
            icon = { edit(ServerEditorPage.Icon) },
            more = { menu = server.id },
            remove = { deleting = server },
        ))
    }
    val largeText = desktopServerRows()
    val localOnly = setAutomaticConnection != null && servers.isNotEmpty() && servers.all {
        it.accessToken.isBlank() && (app.accessFor(it) == ServerAccess.Pending || app.accessFor(it) == ServerAccess.Checking)
    }
    Box(Modifier.fillMaxSize()) {
        LazyVerticalGrid(
            if (largeText) GridCells.Fixed(1) else GridCells.Adaptive(
                168.dp * androidx.compose.ui.platform.LocalDensity.current.fontScale.coerceIn(1f, 1.3f)
            ), state = grid, modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(end = 12.dp, bottom = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (localOnly && setAutomaticConnection != null) {
                item(key = "startup", span = { GridItemSpan(maxLineSpan) }) {
                    StartupConnectionRow(automaticConnection, setAutomaticConnection)
                }
            }
            if (servers.isEmpty()) {
                item(key = "connect", span = { GridItemSpan(maxLineSpan) }) {
                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                        SourceActionGrid(
                            actions = buildList {
                                add(SourceAction("添加服务器", "连接 Emby 或 Jellyfin") { app.openForm = true })
                                add(SourceAction("打开链接", "播放 HTTP 或 HTTPS 视频地址") { openLink = true })
                                if (openAccount != null) {
                                    add(SourceAction("账号与同步", "从 Yfuse 账号恢复服务器和片单", openAccount))
                                }
                            },
                            wide = maxWidth >= 720.dp && !largeText,
                        )
                    }
                }
            }
            if (servers.isNotEmpty() && visible.isEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    PageHint(
                        title = "没有符合条件的服务器", text = "选择其他状态或查看全部服务器。",
                        icon = AppIcons.Filter, modifier = Modifier.fillMaxWidth(),
                        actionLabel = "清除筛选", onAction = { filter = 0 },
                    )
                }
            }
            items(visible, key = { "server:" + it.id }) { server ->
                val access = app.accessFor(server)
                val anchor = remember { ServerCardAnchor() }
                ServerTile(
                    server, access, app.data.active?.id == server.id,
                    app.data.history.firstOrNull { it.serverId == server.id }?.lastWatchedDay(),
                    onClick = { if (access.needsSignIn) login(server) else app.select(server.id) },
                    onMore = { anchor.open(quick, server.id) },
                    modifier = Modifier.serverMenuAnchor(anchor, quick, server.id),
                )
            }
            if (servers.isNotEmpty()) {
                item(key = "sources", span = { GridItemSpan(maxLineSpan) }) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val current = app.data.active
                        if (localOnly && current != null) {
                            GlassActionPill(
                                "连接默认服务器", { app.select(current.id) }, Modifier.weight(1f), AppIcons.TabLibrary,
                                enabled = app.accessFor(current) == ServerAccess.Pending,
                            )
                        } else if (servers.any { it.accessToken.isNotBlank() }) {
                            GlassActionPill("检查连接", app::refreshServers, Modifier.weight(1f), AppIcons.Refresh)
                        }
                        GlassActionPill("打开链接", { openLink = true }, Modifier.weight(1f), AppIcons.Play)
                        extraActions()
                    }
                }
            }
        }
        VerticalScrollbar(rememberScrollbarAdapter(grid), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
        val menuFocus = remember { FocusRequester() }
        val keys = if (panel == null) Modifier else Modifier.focusRequester(menuFocus)
            .onPreviewKeyEvent { event ->
                if (event.key == Key.Escape && event.type == KeyEventType.KeyDown) {
                    quick.close()
                    true
                } else false
            }.focusable()
        ServerMenuPanel(quick, panel, keys)
        LaunchedEffect(panel?.id) {
            if (panel == null) quick.close() else menuFocus.requestFocus()
        }
    }
    editor?.let { (id, page) ->
        servers.firstOrNull { it.id == id }?.let { server ->
            key(id, server.baseUrl) {
                DesktopServerEditor(app, server, page, { editor = null }) {
                    editor = null
                    login(server)
                }
            }
        }
    }
    if (app.openForm) {
        DesktopServerForm(draft, app.connecting, DesktopEmbyClient::normalizeBaseUrl, app::connect,
            dismiss = { app.openForm = false }, signingIn = signingIn != null,
            message = app.serverFormMessage)
    }
    if (app.openServerFilters) {
        GlassDialog(onDismiss = { app.openServerFilters = false }) {
            OverlayHeader(title = "筛选与排序", onClose = { app.openServerFilters = false })
            SettingSegmentControl(listOf("全部", "已连接", "需要登录"), filter, true) { filter = it }
            SwitchRow("按名称排序", alphabetical) { alphabetical = it }
            GlassActionPill("完成", { app.openServerFilters = false }, Modifier.fillMaxWidth(), prominent = true)
        }
    }
    servers.firstOrNull { it.id == menu }?.let { server ->
        GlassDialog(onDismiss = { menu = null }) {
            OverlayHeader(title = server.name, subtitle = server.username + " · " + server.baseUrl, onClose = { menu = null })
            if (setAutomaticConnection != null) {
                StartupConnectionRow(automaticConnection, setAutomaticConnection)
            }
            OverlayActionRow("服务配置", { menu = null; editor = server.id to ServerEditorPage.Configuration })
            if (server.accessToken.isNotBlank()) {
                OverlayActionRow("检查连接", { menu = null; app.countMedia(server) })
            }
            if (app.accessFor(server).needsSignIn && recover != null) {
                OverlayActionRow("恢复授权", { menu = null; recover() },
                    description = "检查云端是否有可用的登录授权，仅恢复缺少授权或授权已失效的服务器。")
            }
            OverlayActionRow(if (app.accessFor(server).needsSignIn) "重新登录" else "使用账号登录", { login(server) })
            OverlayActionRow("删除服务器", { menu = null; deleting = server }, destructive = true)
        }
    }
    deleting?.let { server ->
        ConfirmDialog(
            title = "删除 ${server.name}？",
            message = "同时移除本机与此服务器关联的历史、观影统计、收藏和想看。",
            confirmLabel = "删除", destructive = true, onDismiss = { deleting = null },
            onConfirm = { app.delete(server.id); deleting = null },
        )
    }
}

@Composable
private fun StartupConnectionRow(enabled: Boolean, onChange: (Boolean) -> Unit) {
    SwitchRow(
        "启动时连接当前服务器", enabled,
        description = if (enabled) "下次启动可能会请求钥匙串授权。关闭后，选择服务器时再连接。"
            else "下次启动先打开本机资料，选择服务器时再读取授权。",
        onChange = onChange,
    )
}

@Composable
private fun ServerTile(
    server: DesktopServerConfig,
    access: ServerAccess,
    current: Boolean,
    watched: String?,
    onClick: () -> Unit,
    onMore: () -> Unit,
    modifier: Modifier,
) {
    val palette = LocalPalette.current
    val tint = serverTintColor(server.id, server.iconTint)
    val color = when {
        access.needsSignIn || access == ServerAccess.Forbidden -> Semantic.Warning
        access == ServerAccess.Available -> Semantic.Success
        access == ServerAccess.Unavailable -> Semantic.Error
        else -> palette.sub2
    }
    val label = when {
        access.needsSignIn -> "重新登录"
        access == ServerAccess.Pending -> "连接"
        current -> "打开媒体库"
        else -> "切换到"
    }
    Box(
        modifier.fillMaxWidth().semantics { selected = current }
            .pressable(onClickLabel = label + server.name, onLongClick = onMore, onLongClickLabel = "更多操作", onClick = onClick)
            .serverOverviewSurface(current, tint),
    ) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth().padding(end = 30.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.size(30.dp).background(tint.copy(alpha = .22f), CircleShape), contentAlignment = Alignment.Center) {
                    Text(server.iconEmoji?.takeIf { it.isNotBlank() } ?: server.name.take(1),
                        style = AppTypography.body.strong, color = palette.statusText(tint), maxLines = 1)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(server.name, style = AppTypography.body.strong, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(listOfNotNull(server.serverKind.takeUnless { it == "Emby" }, server.username.ifBlank { "主线路" })
                        .joinToString(" · "), style = AppTypography.caption.regular, color = palette.sub2,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            server.note?.takeIf(String::isNotBlank)?.let {
                Text(it, style = AppTypography.caption.regular, color = palette.sub, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (server.aggregateEnabled == false) {
                Text("已禁用聚合", style = AppTypography.caption.medium, color = palette.sub)
            }
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(5.dp).background(color, CircleShape))
                    Text(access.label, color = palette.statusText(color), style = AppTypography.caption.medium)
                }
                Text(if (watched == null) "未看过" else "$watched 看过", style = AppTypography.caption.regular, color = palette.sub2)
            }
            Row(Modifier.fillMaxWidth().heightIn(min = 22.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Icon(AppIcons.TabLibrary, null, Modifier.size(14.dp), tint = palette.sub)
                val total = if (server.movies != null && server.series != null) (server.movies + server.series).toString() else "—"
                Text("总资源 $total", Modifier.weight(1f), style = AppTypography.caption.medium.copy(fontFeatureSettings = "tnum"))
                if (current) Text(
                    if (access == ServerAccess.Available) "使用中" else "默认",
                    style = AppTypography.caption.strong, color = LocalAccentColors.current.accent,
                )
            }
            Text(server.resourceCounts(), style = AppTypography.caption.medium.copy(fontFeatureSettings = "tnum"), color = palette.sub)
        }
        GlassToolbarIconButton(AppIcons.More, server.name + "更多操作", onMore, Modifier.align(Alignment.TopEnd))
    }
}

@Composable
internal fun OpenStreamDialog(app: DesktopController, dismiss: () -> Unit) {
    GlassDialog(onDismiss = dismiss) {
        OverlayHeader(
            title = "打开链接",
            subtitle = if (!app.ycore.loaded) app.ycore.detail else "粘贴 HTTP 或 HTTPS 视频地址。地址和进度不会保存。",
            onClose = dismiss,
        )
        com.yfuse.feature.profile.StreamLinkField(
            onDismiss = dismiss, canPlay = app.ycore.loaded && !app.playing, onPlay = app::openLink,
        )
    }
}
