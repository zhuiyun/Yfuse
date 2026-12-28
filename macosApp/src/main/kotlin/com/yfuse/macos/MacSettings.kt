package com.yfuse.macos

import com.yfuse.desktop.DesktopCalendarForm
import com.yfuse.desktop.DesktopServerForm
import com.yfuse.desktop.ServerDraft
import androidx.compose.foundation.HorizontalScrollbar
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import java.awt.Desktop
import java.net.URI
import java.time.LocalDate

@Composable
internal fun Confirm(
    title: String,
    text: String,
    cancel: () -> Unit,
    ok: () -> Unit,
) {
    com.yfuse.core.designsystem.GlassDialog(onDismiss = cancel) {
        com.yfuse.core.designsystem.OverlayHeader(title = title, subtitle = text, onClose = cancel)
        com.yfuse.core.designsystem.OverlayButtonRow(
            dismissLabel = "取消",
            confirmLabel = "确认",
            onDismiss = cancel,
            onConfirm = ok,
        )
    }
}

internal fun MacServerConfig.counts() = "电影 ${movies ?: "—"}  ·  剧集 ${series ?: "—"}"

@Composable
private fun SettingsCard(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .glass()
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
    )
}

@Composable
private fun Setting(
    title: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    com.yfuse.core.designsystem.SwitchRow(title, checked, embedded = true, onChange = onChange)
}

@Composable
internal fun Servers(app: MacController) {
    val data = app.data
    if (app.tab == Tab.Servers) LaunchedEffect(data.servers.map { it.id }) {
        data.servers.forEach(app::countMedia)
    }
    var deleting by remember { mutableStateOf<MacServerConfig?>(null) }
    val draft = remember { ServerDraft() }
    val grid = rememberLazyGridState()
    val scrollScope = androidx.compose.runtime.rememberCoroutineScope()
    val adding = app.openForm
    LaunchedEffect(adding) { if (adding) grid.scrollToItem(0) }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (app.tab == Tab.Servers && data.servers.isEmpty() && !adding) {
            Box(Modifier.fillMaxSize().padding(bottom = 56.dp), contentAlignment = Alignment.Center) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    com.yfuse.core.designsystem.PageHint(
                        title = "添加第一台服务器",
                        text = "使用服务器地址和账号连接 Emby 或 Jellyfin，或登录 Yfuse 账号一键恢复手机端服务器。",
                        icon = com.yfuse.core.designsystem.AppIcons.SettingsServer,
                        actionLabel = "添加服务器",
                        onAction = { app.openForm = true },
                    )
                    com.yfuse.core.designsystem.YfInlineLinkButton(
                        label = "登录 Yfuse 账号同步服务器",
                        onClick = { app.navigate(Tab.Account) },
                    )
                }
            }
            return@Column
        }
        if (app.tab == Tab.Servers) {
            com.yfuse.core.designsystem.OverlayActionRow(
                label = if (adding) "收起添加表单" else "添加服务器",
                description = if (adding) null else "连接 Emby 或 Jellyfin",
                modifier = Modifier.padding(end = 14.dp),
                onClick = {
                    if (adding) draft.password = ""
                    app.openForm = !adding
                },
            )
        }
        Box(Modifier.fillMaxSize()) {
            LazyVerticalGrid(
                GridCells.Adaptive(382.dp), Modifier.fillMaxSize(), state = grid,
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(end = 14.dp, bottom = 25.dp),
            ) {
                if (app.tab == Tab.Servers) {
                    if (adding) item(span = { GridItemSpan(maxLineSpan) }) {
                        SettingsCard {
                            DesktopServerForm(draft, app.connecting, { MacEmbyClient.normalizeBaseUrl(it) }, app::connect)
                        }
                    }
                    items(data.servers, key = { it.id }) { server ->
                        val isActive = server.id == data.active?.id
                        SettingsCard {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Box(
                                        Modifier
                                            .size(10.dp)
                                            .background(
                                                com.yfuse.core.designsystem.serverBadgeColor(server.id),
                                                androidx.compose.foundation.shape.CircleShape,
                                            ),
                                    )
                                    Text(
                                        server.name + "   ·   " + server.serverKind,
                                        Modifier.weight(1f),
                                        fontSize = 17.sp,
                                        fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (isActive) {
                                        StatusBadgePill("当前", com.yfuse.core.designsystem.Brand.Online)
                                    }
                                }
                                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(server.counts(), color = accent, fontSize = 13.5.sp)
                                    Text(
                                        "${server.username}  ·  ${server.baseUrl}",
                                        fontSize = 12.5.sp,
                                        color = muted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    if (!isActive) {
                                        Button(onClick = { app.select(server.id) }) { Text("切换") }
                                    }
                                    TextButton(onClick = {
                                        app.openForm = true
                                        scrollScope.launch { grid.scrollToItem(0) }
                                        draft.editAddress(server.baseUrl)
                                        draft.name = server.name
                                        draft.user = server.username
                                        draft.kind = server.serverKind
                                        draft.password = ""
                                        draft.allowHttp = false
                                        app.status = "已填入账号，请在上方输入密码"
                                    }) { Text("重新登录") }
                                    TextButton(onClick = { deleting = server }) { Text("删除") }
                                }
                            }
                        }
                    }
                } else if (app.tab == Tab.Ducklog) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        SettingsCard {
                            Text("Ducklog  ·  ${data.ducklogUsername ?: "未连接"}", fontSize = 18.sp)
                            Text("使用设备码授权，同步已看、续播、收藏和想看。移除本地记录不会删除云端历史。", color = muted, fontSize = 13.sp)
                            if (data.ducklogUsername == null) {
                                if (app.pairingCode.isNotBlank()) {
                                    Text("配对码   ${app.pairingCode}", fontSize = 24.sp, color = accent)
                                    Text(ACTIVATE)
                                    Button(
                                        onClick = { app.task { Desktop.getDesktop().browse(URI(ACTIVATE)) } },
                                    ) { Text("前往 Ducklog 授权") }
                                }
                                if (app.pairing) {
                                    TextButton(onClick = app::cancelPair) { Text("取消配对") }
                                } else {
                                    Button(onClick = app::pair) { Text("获取配对码") }
                                }
                            } else {
                                Setting("自动同步", data.ducklogEnabled) { app.setSync(it) }
                                Row {
                                    Button(
                                        onClick = app::sync,
                                        enabled = data.ducklogEnabled && !app.syncing,
                                    ) { Text(if (app.syncing) "同步中…" else "立即同步") }
                                    TextButton(onClick = { app.setSync(false, true) }) { Text("断开连接") }
                                }
                            }
                        }
                    }
                } else {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        val caps = app.ycore.displayCaps
                        com.yfuse.core.designsystem.SettingsCard {
                            Column(
                                Modifier.fillMaxWidth().padding(18.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text("播放与 HDR / 杜比", fontSize = 18.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
                                Text(
                                    "Yfuse  ${MacBuildConfig.VERSION_NAME}   ·   YCore  ${app.ycore.architecture}",
                                    color = accent,
                                    style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                                )
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    CapabilityChip(
                                        label = if (caps.eligibleForHdr) "EDR %.2f×".format(caps.potentialEdrHeadroom) else "SDR 显示屏",
                                        active = caps.eligibleForHdr,
                                    )
                                    CapabilityChip(label = "杜比视界", active = caps.supportsDolbyVision)
                                    CapabilityChip(label = "杜比全景声 / 空间音频", active = caps.supportsDolbyAtmos)
                                }
                                Text(app.ycore.detail, color = muted, fontSize = 12.5.sp)
                            }
                            com.yfuse.core.designsystem.SettingsDivider()
                            Setting("系统级 HDR 输出（EDR 动态元数据）", data.hdrOutput) { value ->
                                app.change { it.copy(hdrOutput = value) }
                            }
                            if (data.hdrOutput) {
                                com.yfuse.core.designsystem.SettingsDivider()
                                Setting("杜比视界直通（Profile 5 / 8 · fMP4 HLS）", data.dolbyVisionOutput) { value ->
                                    app.change { it.copy(dolbyVisionOutput = value) }
                                }
                            }
                            com.yfuse.core.designsystem.SettingsDivider()
                            Setting("空间音频与杜比全景声（EAC3 / 多声道）", data.spatialAudioOutput) { value ->
                                app.change { it.copy(spatialAudioOutput = value) }
                            }
                            com.yfuse.core.designsystem.SettingsDivider()
                            Setting("自动跳过片头片尾", data.autoSkip) { value -> app.change { it.copy(autoSkip = value) } }
                            if (data.autoSkip) {
                                com.yfuse.core.designsystem.SettingsDivider()
                                Setting("使用 TheIntroDB / IntroDB 补充标记", data.onlineMarkers) { value ->
                                    app.change { it.copy(onlineMarkers = value) }
                                }
                            }
                            com.yfuse.core.designsystem.SettingsDivider()
                            Setting("启动时检查 macOS 更新", data.autoUpdate) { value -> app.change { it.copy(autoUpdate = value) } }
                            com.yfuse.core.designsystem.SettingsDivider()
                            Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp)) {
                                TextButton(onClick = { app.checkUpdate(true) }) { Text("检查更新") }
                            }
                        }
                    }
                }
            }
            VerticalScrollbar(rememberScrollbarAdapter(grid), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
        }
    }
    deleting?.let { server ->
        Confirm("删除 ${server.name}？", "同时移除本机与此服务器关联的历史、观影统计、收藏和想看。", { deleting = null }) {
            app.delete(server.id)
            deleting = null
        }
    }
}

@Composable
internal fun CalendarPane(app: MacController) {
    val rows = (app.calendar + app.data.calendar).sortedBy { it.airDate }
    val days = rows.map { it.airDate }.distinct()
    var selected by remember { mutableStateOf<String?>(null) }
    val day = selected?.takeIf { it in days }
    val rail = rememberLazyListState()
    val scroll = rememberLazyListState()
    LaunchedEffect(day) { scroll.scrollToItem(0) }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (days.isNotEmpty()) {
            LazyRow(state = rail, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item { FilterChip(day == null, { selected = null }, { Text("全部  ${rows.size}") }) }
                items(days) { value ->
                    FilterChip(day == value, { selected = value }, {
                        Text(if (value == LocalDate.now().toString()) "今天" else value)
                    })
                }
            }
            HorizontalScrollbar(rememberScrollbarAdapter(rail), Modifier.fillMaxWidth().height(8.dp))
        }
        DesktopCalendarForm(
            onAdd = { title, episode, date ->
                app.task {
                    val entry = calendarEntry(title, episode, date)
                    app.change { it.copy(calendar = it.calendar + entry) }
                    selected = null
                    app.status = "已添加追剧"
                }
            },
            onRefresh = app::loadCalendar,
        )
        if (rows.isEmpty()) Text("暂无播出安排，可手动添加追剧。", color = muted)
        Box(Modifier.fillMaxSize()) {
            LazyColumn(Modifier.fillMaxSize().padding(end = 14.dp), state = scroll,
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(rows.filter { day == null || it.airDate == day }, key = { it.id }) { entry ->
                    SettingsCard {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(13.dp),
                        ) {
                            Text(entry.airDate, color = accent)
                            Text("${entry.title} · ${entry.episodeLabel}", Modifier.weight(1f))
                            if (entry.serverId == null) {
                                TextButton(onClick = {
                                    app.change { d ->
                                        d.copy(
                                            calendar = d.calendar.filterNot { it.id == entry.id },
                                        )
                                    }
                                }) { Text("移除") }
                            } else {
                                Text(entry.platform, color = muted)
                            }
                        }
                    }
                }
            }
            VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
        }
    }
}
