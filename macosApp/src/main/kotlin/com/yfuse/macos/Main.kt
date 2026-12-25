package com.yfuse.macos

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import kotlinx.coroutines.launch
import java.awt.Desktop
import java.net.URI
import java.util.UUID

private enum class MacTab(val label: String) {
    Library("媒体库"),
    History("播放记录"),
    Lists("收藏与待看"),
    Calendar("追剧日历"),
    Servers("服务器与内核"),
}

private val YfuseDarkColors =
    darkColorScheme(
        primary = Color(0xFF4C8DFF),
        background = Color(0xFF0E1117),
        surface = Color(0xFF161B22),
        surfaceVariant = Color(0xFF1F2630),
        onBackground = Color(0xFFF0F4F8),
        onSurface = Color(0xFFF0F4F8),
    )

fun main() =
    application {
        val windowState = rememberWindowState(width = 1180.dp, height = 760.dp)
        Window(
            onCloseRequest = ::exitApplication,
            title = "Yfuse ${MacBuildConfig.VERSION_NAME}",
            state = windowState,
        ) {
            val fixture = System.getenv("YFUSE_MAC_SMOKE")
            if (fixture == null) {
                YfuseMacApp()
            } else {
                LaunchedEffect(Unit) {
                    smokeTest(fixture)
                    exitApplication()
                }
            }
        }
    }

@Composable
internal fun YfuseMacApp() {
    val store = remember { MacLocalStore() }
    val emby = remember { MacEmbyClient() }
    val ycore = remember { YCoreNativeBridge.probeAndLoad() }
    val scope = rememberCoroutineScope()

    var snapshot by remember { mutableStateOf(store.load()) }
    var activeTab by remember { mutableStateOf(MacTab.Library) }
    var libraryItems by remember { mutableStateOf<List<MacMediaItem>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    DisposableEffect(Unit) {
        onDispose { emby.close() }
    }

    fun updateSnapshot(transform: (MacAppSnapshot) -> MacAppSnapshot) {
        val next = transform(snapshot)
        snapshot = next
        runCatching { store.save(next) }
    }

    val activeServer = snapshot.servers.firstOrNull { it.id == snapshot.activeServerId } ?: snapshot.servers.firstOrNull()

    fun refreshActiveServer() {
        val server = activeServer ?: return
        scope.launch {
            loading = true
            statusMessage = "正在同步 ${server.name}…"
            val recent = emby.fetchRecentItems(server)
            val resume = emby.fetchResumeItems(server)
            recent
                .onSuccess { items ->
                    libraryItems = items
                    val remoteFavs = items.filter { it.isFavorite }
                    if (remoteFavs.isNotEmpty()) {
                        updateSnapshot { current ->
                            val merged = (remoteFavs + current.favorites).distinctBy { "${it.serverId}:${it.id}" }
                            current.copy(favorites = merged)
                        }
                    }
                    statusMessage = "已加载 ${items.size} 部作品"
                }.onFailure { error ->
                    statusMessage = "拉取媒体库失败：${error.message}"
                }
            resume.onSuccess { resumeItems ->
                if (resumeItems.isNotEmpty()) {
                    val now = System.currentTimeMillis()
                    updateSnapshot { current ->
                        val incoming =
                            resumeItems.map { item ->
                                MacHistoryEntry(
                                    mediaId = item.id,
                                    serverId = item.serverId,
                                    title = item.title,
                                    type = item.type,
                                    year = item.year,
                                    progressPercent = item.playedPercentage ?: 0.0,
                                    completed = item.played,
                                    updatedAtEpochMs = now,
                                )
                            }
                        val merged = (incoming + current.history).distinctBy { "${it.serverId}:${it.mediaId}" }
                        current.copy(history = merged)
                    }
                }
            }
            loading = false
        }
    }

    LaunchedEffect(activeServer?.id) {
        if (activeServer != null) refreshActiveServer()
    }

    MaterialTheme(colorScheme = YfuseDarkColors) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Row(modifier = Modifier.fillMaxSize()) {
                Sidebar(
                    activeTab = activeTab,
                    activeServer = activeServer,
                    ycore = ycore,
                    onSelect = { activeTab = it },
                )
                Column(
                    modifier =
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .padding(24.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column {
                            Text(
                                text = activeTab.label,
                                fontSize = 24.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            statusMessage?.let {
                                Text(
                                    text = it,
                                    fontSize = 13.sp,
                                    color = Color(0xFF9BA8B8),
                                )
                            }
                        }
                        if (activeServer != null && activeTab == MacTab.Library) {
                            Button(onClick = ::refreshActiveServer, enabled = !loading) {
                                Text(if (loading) "刷新中…" else "刷新媒体库")
                            }
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    when (activeTab) {
                        MacTab.Library ->
                            LibraryPane(
                                server = activeServer,
                                items = libraryItems,
                                favorites = snapshot.favorites,
                                watchlist = snapshot.watchlist,
                                onToggleFavorite = { item ->
                                    val isFav = snapshot.favorites.any { it.serverId == item.serverId && it.id == item.id }
                                    updateSnapshot { cur ->
                                        val nextFavs =
                                            if (isFav) {
                                                cur.favorites.filterNot { it.serverId == item.serverId && it.id == item.id }
                                            } else {
                                                listOf(item.copy(isFavorite = true)) + cur.favorites
                                            }
                                        cur.copy(favorites = nextFavs)
                                    }
                                    activeServer?.let { srv ->
                                        scope.launch { emby.setFavorite(srv, item.id, !isFav) }
                                    }
                                },
                                onToggleWatchlist = { item ->
                                    val inList = snapshot.watchlist.any { it.serverId == item.serverId && it.id == item.id }
                                    updateSnapshot { cur ->
                                        val nextList =
                                            if (inList) {
                                                cur.watchlist.filterNot { it.serverId == item.serverId && it.id == item.id }
                                            } else {
                                                listOf(item) + cur.watchlist
                                            }
                                        cur.copy(watchlist = nextList)
                                    }
                                },
                                onPlay = { item ->
                                    val now = System.currentTimeMillis()
                                    updateSnapshot { cur ->
                                        val entry =
                                            MacHistoryEntry(
                                                mediaId = item.id,
                                                serverId = item.serverId,
                                                title = item.title,
                                                type = item.type,
                                                year = item.year,
                                                progressPercent = item.playedPercentage ?: 5.0,
                                                completed = false,
                                                updatedAtEpochMs = now,
                                            )
                                        cur.copy(
                                            history =
                                                listOf(entry) +
                                                    cur.history.filterNot {
                                                        it.serverId == item.serverId && it.mediaId == item.id
                                                    },
                                        )
                                    }
                                    activeServer?.let { srv ->
                                        val url = "${srv.baseUrl}/web/index.html#!/item?id=${item.id}"
                                        runCatching {
                                            if (Desktop.isDesktopSupported()) Desktop.getDesktop().browse(URI(url))
                                        }
                                    }
                                },
                                onGoServers = { activeTab = MacTab.Servers },
                            )
                        MacTab.History ->
                            HistoryPane(
                                history = snapshot.history,
                                onRemove = { entry ->
                                    updateSnapshot { cur ->
                                        cur.copy(
                                            history =
                                                cur.history.filterNot {
                                                    it.serverId == entry.serverId && it.mediaId == entry.mediaId
                                                },
                                        )
                                    }
                                },
                                onClearAll = { updateSnapshot { it.copy(history = emptyList()) } },
                            )
                        MacTab.Lists ->
                            ListsPane(
                                favorites = snapshot.favorites,
                                watchlist = snapshot.watchlist,
                                onRemoveFavorite = { item ->
                                    updateSnapshot { cur ->
                                        cur.copy(
                                            favorites =
                                                cur.favorites.filterNot {
                                                    it.serverId == item.serverId && it.id == item.id
                                                },
                                        )
                                    }
                                },
                                onRemoveWatchlist = { item ->
                                    updateSnapshot { cur ->
                                        cur.copy(
                                            watchlist =
                                                cur.watchlist.filterNot {
                                                    it.serverId == item.serverId && it.id == item.id
                                                },
                                        )
                                    }
                                },
                            )
                        MacTab.Calendar ->
                            CalendarPane(
                                entries = snapshot.calendar,
                                onAdd = { title, episode, date ->
                                    updateSnapshot { cur ->
                                        cur.copy(
                                            calendar =
                                                listOf(
                                                    MacCalendarEntry(
                                                        id = UUID.randomUUID().toString(),
                                                        title = title,
                                                        episodeLabel = episode,
                                                        airDate = date,
                                                    ),
                                                ) + cur.calendar,
                                        )
                                    }
                                },
                                onRemove = { id ->
                                    updateSnapshot { cur ->
                                        cur.copy(calendar = cur.calendar.filterNot { it.id == id })
                                    }
                                },
                            )
                        MacTab.Servers ->
                            ServersPane(
                                servers = snapshot.servers,
                                activeServerId = activeServer?.id,
                                ycore = ycore,
                                onSelect = { id -> updateSnapshot { it.copy(activeServerId = id) } },
                                onDelete = { id ->
                                    updateSnapshot { cur ->
                                        val remaining = cur.servers.filterNot { it.id == id }
                                        cur.copy(
                                            servers = remaining,
                                            activeServerId = remaining.firstOrNull()?.id,
                                        )
                                    }
                                },
                                onConnect = { name, url, user, pass, kind ->
                                    scope.launch {
                                        loading = true
                                        statusMessage = "正在连接服务器…"
                                        emby
                                            .authenticate(name, url, user, pass, kind)
                                            .onSuccess { server ->
                                                updateSnapshot { cur ->
                                                    cur.copy(
                                                        servers = cur.servers + server,
                                                        activeServerId = server.id,
                                                    )
                                                }
                                                statusMessage = "已连接 ${server.name}"
                                                activeTab = MacTab.Library
                                            }.onFailure { error ->
                                                statusMessage = "连接失败：${error.message}"
                                            }
                                        loading = false
                                    }
                                },
                            )
                    }
                }
            }
        }
    }
}

@Composable
private fun Sidebar(
    activeTab: MacTab,
    activeServer: MacServerConfig?,
    ycore: YCoreNativeStatus,
    onSelect: (MacTab) -> Unit,
) {
    Column(
        modifier =
            Modifier
                .width(240.dp)
                .fillMaxHeight()
                .background(Color(0xFF131720))
                .padding(18.dp),
    ) {
        Text("Yfuse", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Color.White)
        Text(
            "macOS · v${MacBuildConfig.VERSION_NAME} (${MacBuildConfig.VERSION_CODE})",
            fontSize = 12.sp,
            color = Color(0xFF8B98A8),
        )
        Spacer(Modifier.height(22.dp))
        MacTab.entries.forEach { tab ->
            val selected = tab == activeTab
            Box(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (selected) Color(0xFF23324D) else Color.Transparent)
                        .clickable { onSelect(tab) }
                        .padding(horizontal = 14.dp, vertical = 11.dp),
            ) {
                Text(
                    text = tab.label,
                    color = if (selected) Color(0xFF84B6FF) else Color(0xFFD0D8E2),
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    fontSize = 14.sp,
                )
            }
            Spacer(Modifier.height(6.dp))
        }
        Spacer(Modifier.weight(1f))
        Card(
            colors = CardDefaults.cardColors(containerColor = Color(0xFF1A202C)),
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(12.dp)) {
                Text(
                    text = activeServer?.name ?: "未连接媒体服务器",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = if (ycore.loaded) "YCore 原生内核已就绪 (${ycore.architecture})" else "YCore 仅元数据模式",
                    fontSize = 11.sp,
                    color = if (ycore.loaded) Color(0xFF4ADE80) else Color(0xFFFBBF24),
                )
            }
        }
    }
}

@Composable
private fun LibraryPane(
    server: MacServerConfig?,
    items: List<MacMediaItem>,
    favorites: List<MacMediaItem>,
    watchlist: List<MacMediaItem>,
    onToggleFavorite: (MacMediaItem) -> Unit,
    onToggleWatchlist: (MacMediaItem) -> Unit,
    onPlay: (MacMediaItem) -> Unit,
    onGoServers: () -> Unit,
) {
    if (server == null) {
        EmptyPane("尚未配置 Emby / Jellyfin 服务器", "添加服务器") { onGoServers() }
        return
    }
    if (items.isEmpty()) {
        EmptyPane("暂无媒体内容，点击右上角刷新媒体库", null, null)
        return
    }
    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = 24.dp),
    ) {
        items(items, key = { "${it.serverId}:${it.id}" }) { item ->
            val isFav = favorites.any { it.serverId == item.serverId && it.id == item.id }
            val inWatch = watchlist.any { it.serverId == item.serverId && it.id == item.id }
            Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF161B22))) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(item.title, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                        Text(
                            "${item.type}${item.year?.let { " · $it" }.orEmpty()}",
                            fontSize = 12.sp,
                            color = Color(0xFF8B98A8),
                        )
                        if (item.overview.isNotBlank()) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                item.overview,
                                fontSize = 12.sp,
                                color = Color(0xFFB3C0D0),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { onToggleFavorite(item) }) {
                            Text(if (isFav) "已收藏" else "收藏")
                        }
                        OutlinedButton(onClick = { onToggleWatchlist(item) }) {
                            Text(if (inWatch) "已待看" else "待看")
                        }
                        Button(onClick = { onPlay(item) }) {
                            Text("播放")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HistoryPane(
    history: List<MacHistoryEntry>,
    onRemove: (MacHistoryEntry) -> Unit,
    onClearAll: () -> Unit,
) {
    if (history.isEmpty()) {
        EmptyPane("暂无播放记录", null, null)
        return
    }
    Column {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            OutlinedButton(onClick = onClearAll) { Text("清空记录") }
        }
        Spacer(Modifier.height(10.dp))
        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(history, key = { "${it.serverId}:${it.mediaId}" }) { entry ->
                Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF161B22))) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(entry.title, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                            Spacer(Modifier.height(6.dp))
                            LinearProgressIndicator(
                                progress = { (entry.progressPercent / 100.0).toFloat().coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth(0.6f),
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                if (entry.completed) "已看完" else "进度 ${entry.progressPercent.toInt()}%",
                                fontSize = 12.sp,
                                color = Color(0xFF8B98A8),
                            )
                        }
                        OutlinedButton(onClick = { onRemove(entry) }) { Text("移除") }
                    }
                }
            }
        }
    }
}

@Composable
private fun ListsPane(
    favorites: List<MacMediaItem>,
    watchlist: List<MacMediaItem>,
    onRemoveFavorite: (MacMediaItem) -> Unit,
    onRemoveWatchlist: (MacMediaItem) -> Unit,
) {
    var showFavorites by remember { mutableStateOf(true) }
    Column {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(
                onClick = { showFavorites = true },
                colors =
                    ButtonDefaults.buttonColors(
                        containerColor = if (showFavorites) Color(0xFF4C8DFF) else Color(0xFF1F2630),
                    ),
            ) {
                Text("收藏 (${favorites.size})")
            }
            Button(
                onClick = { showFavorites = false },
                colors =
                    ButtonDefaults.buttonColors(
                        containerColor = if (!showFavorites) Color(0xFF4C8DFF) else Color(0xFF1F2630),
                    ),
            ) {
                Text("待看 (${watchlist.size})")
            }
        }
        Spacer(Modifier.height(14.dp))
        val list = if (showFavorites) favorites else watchlist
        if (list.isEmpty()) {
            EmptyPane(if (showFavorites) "暂无收藏作品" else "暂无待看作品", null, null)
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(list, key = { "${it.serverId}:${it.id}" }) { item ->
                    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF161B22))) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column {
                                Text(item.title, fontWeight = FontWeight.SemiBold)
                                Text(
                                    "${item.type}${item.year?.let { " · $it" }.orEmpty()}",
                                    fontSize = 12.sp,
                                    color = Color(0xFF8B98A8),
                                )
                            }
                            OutlinedButton(
                                onClick = {
                                    if (showFavorites) onRemoveFavorite(item) else onRemoveWatchlist(item)
                                },
                            ) {
                                Text("移除")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CalendarPane(
    entries: List<MacCalendarEntry>,
    onAdd: (title: String, episode: String, date: String) -> Unit,
    onRemove: (String) -> Unit,
) {
    var title by remember { mutableStateOf("") }
    var episode by remember { mutableStateOf("S01E01") }
    var date by remember { mutableStateOf("2026-12-25") }
    Column {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = title,
                onValueChange = { title = it },
                label = { Text("剧集名称") },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                value = episode,
                onValueChange = { episode = it },
                label = { Text("集数") },
                singleLine = true,
                modifier = Modifier.width(120.dp),
            )
            OutlinedTextField(
                value = date,
                onValueChange = { date = it },
                label = { Text("播出日期") },
                singleLine = true,
                modifier = Modifier.width(150.dp),
            )
            Button(
                onClick = {
                    if (title.isNotBlank()) {
                        onAdd(title.trim(), episode.trim(), date.trim())
                        title = ""
                    }
                },
            ) {
                Text("添加追剧")
            }
        }
        Spacer(Modifier.height(14.dp))
        if (entries.isEmpty()) {
            EmptyPane("暂无追剧排期，可在上方添加关注的剧集", null, null)
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(entries, key = { it.id }) { entry ->
                    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF161B22))) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column {
                                Text("${entry.title} · ${entry.episodeLabel}", fontWeight = FontWeight.SemiBold)
                                Text("播出日期：${entry.airDate}", fontSize = 12.sp, color = Color(0xFF8B98A8))
                            }
                            OutlinedButton(onClick = { onRemove(entry.id) }) { Text("取消追剧") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ServersPane(
    servers: List<MacServerConfig>,
    activeServerId: String?,
    ycore: YCoreNativeStatus,
    onSelect: (String) -> Unit,
    onDelete: (String) -> Unit,
    onConnect: (name: String, url: String, user: String, pass: String, kind: String) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("http://") }
    var user by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }

    LazyColumn(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item {
            Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF161B22))) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("YCore 原生运行时", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                    Text("状态：${ycore.detail}", fontSize = 13.sp, color = Color(0xFFB3C0D0))
                    ycore.libraryPath?.let { Text("路径：$it", fontSize = 12.sp, color = Color(0xFF8B98A8)) }
                    ycore.sha256?.let { Text("SHA-256：$it", fontSize = 12.sp, color = Color(0xFF8B98A8)) }
                }
            }
        }
        item {
            Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF161B22))) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("添加 Emby / Jellyfin 服务器", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = name,
                            onValueChange = { name = it },
                            label = { Text("名称") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = url,
                            onValueChange = { url = it },
                            label = { Text("服务器地址") },
                            singleLine = true,
                            modifier = Modifier.weight(2f),
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = user,
                            onValueChange = { user = it },
                            label = { Text("用户名") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = pass,
                            onValueChange = { pass = it },
                            label = { Text("密码") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        Button(
                            onClick = { onConnect(name, url, user, pass, "Emby") },
                            modifier = Modifier.align(Alignment.CenterVertically),
                        ) {
                            Text("登录并连接")
                        }
                    }
                }
            }
        }
        items(servers, key = { it.id }) { server ->
            val selected = server.id == activeServerId
            Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF161B22))) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column {
                        Text(
                            "${server.name}${if (selected) "（当前）" else ""}",
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text("${server.baseUrl} · ${server.username}", fontSize = 12.sp, color = Color(0xFF8B98A8))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!selected) {
                            Button(onClick = { onSelect(server.id) }) { Text("切换") }
                        }
                        OutlinedButton(onClick = { onDelete(server.id) }) { Text("删除") }
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyPane(
    message: String,
    actionLabel: String?,
    onAction: (() -> Unit)?,
) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(message, color = Color(0xFF8B98A8), fontSize = 15.sp)
            if (actionLabel != null && onAction != null) {
                Spacer(Modifier.height(14.dp))
                Button(onClick = onAction) { Text(actionLabel) }
            }
        }
    }
}
