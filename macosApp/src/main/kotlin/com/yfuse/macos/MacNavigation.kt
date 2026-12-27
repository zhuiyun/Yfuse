package com.yfuse.macos

import androidx.compose.foundation.HorizontalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yfuse.app.BottomNavigationDock
import com.yfuse.app.NavigationTab
import com.yfuse.core.designsystem.AppIcons
import com.yfuse.core.designsystem.BackdropState
import com.yfuse.core.designsystem.GlassSearchField

internal enum class Tab(val label: String) {
    Library("媒体库"), Home("首页"), History("观看"), Servers("服务器与来源"), Profile("我的与设置"),
    Lists("我的片单"), Calendar("追剧日历"), Discover("发现"), Search("搜索"),
    Sync("账号与同步"), Stats("观影统计"), Family("家庭资料"), Ducklog("Ducklog"), Playback("播放设置"), Appearance("外观与交互"),
    Diagnostics("数据与诊断"), About("关于 Yfuse"),
}

internal val dockTabs = listOf(Tab.Library, Tab.Home, Tab.History, Tab.Servers, Tab.Profile)

internal fun nextTrail(trail: List<Tab>, current: Tab, next: Tab, root: Boolean): List<Tab> = when {
    root -> emptyList()
    current == next -> trail
    next in trail -> trail.take(trail.indexOf(next))
    else -> trail + current
}

internal val settingsPages = setOf(
    Tab.Profile, Tab.Lists, Tab.Family, Tab.Stats, Tab.Appearance, Tab.Diagnostics,
    Tab.Sync, Tab.Ducklog, Tab.Playback, Tab.About,
)

private val routes = mapOf(
    NavigationTab.Browse to Tab.Library,
    NavigationTab.CustomHome to Tab.Home,
    NavigationTab.Watching to Tab.History,
    NavigationTab.Servers to Tab.Servers,
    NavigationTab.Profile to Tab.Profile,
    NavigationTab.Search to Tab.Search,
)

@Composable
internal fun NavigationDock(app: MacController, backdrop: BackdropState) {
    val current = if (app.tab in routes.values || app.tab in settingsPages) app.tab else app.previous.firstOrNull() ?: app.tab
    val active = routes.entries.firstOrNull { it.value == current }?.key
        ?: if (current in settingsPages) NavigationTab.Profile else NavigationTab.Watching
    var collapsed by remember { mutableStateOf(false) }
    BottomNavigationDock(
        active = active,
        collapsed = collapsed,
        onSelect = { app.navigate(routes.getValue(it), root = true) },
        onExpand = { collapsed = false },
        onLongPressTab = { collapsed = true },
        onSearch = { app.navigate(Tab.Search) },
        backdrop = backdrop,
    )
}

@Composable
internal fun PageHeader(app: MacController, mark: androidx.compose.ui.graphics.ImageBitmap) {
    val srv = app.data.active
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (app.previous.isNotEmpty()) {
            IconButton(onClick = app::back) { Icon(AppIcons.ChevronLeft, "返回") }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(app.tab.label, fontSize = 26.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp)
            val subtitle = when (app.tab) {
                Tab.History -> "${app.data.history.size} 部作品 · 最近观看优先"
                Tab.Library -> srv?.counts().orEmpty()
                Tab.Discover -> "来自最近入库与个人片单"
                else -> ""
            }
            if (subtitle.isNotEmpty()) Text(subtitle, color = muted, fontSize = 12.5.sp)
        }
        if (app.status.isNotBlank()) {
            Box(Modifier.widthIn(max = 260.dp).glass(50).padding(horizontal = 12.dp, vertical = 6.dp)) {
                Text(app.status, color = muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (!app.ycore.loaded) {
            StatusBadgePill(label = app.ycore.detail, dotColor = com.yfuse.core.designsystem.Brand.Danger)
        }
        if (app.syncing) {
            StatusBadgePill(label = "同步中…", dotColor = accent)
        }
        app.update?.let { u ->
            TextButton(onClick = { app.task { u.open() } }) { Text("下载新版 ${u.version}") }
        }
        if (app.tab == Tab.Library && srv != null) {
            Surface(
                onClick = { app.navigate(Tab.Servers) },
                shape = RoundedCornerShape(50),
                color = com.yfuse.core.designsystem.LocalPalette.current.card,
                border = androidx.compose.foundation.BorderStroke(1.dp, com.yfuse.core.designsystem.LocalPalette.current.border),
            ) {
                Row(
                    Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(Modifier.size(7.dp).background(com.yfuse.core.designsystem.Brand.Online, RoundedCornerShape(50)))
                    Text(srv.name, Modifier.widthIn(max = 120.dp), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            IconButton(onClick = { app.query = ""; app.refresh(); app.sync() }, enabled = !app.loading) {
                Icon(AppIcons.Refresh, "刷新并清除搜索")
            }
        }
        androidx.compose.foundation.Image(mark, "Yfuse", Modifier.size(34.dp))
    }
}

@Composable
internal fun EmptyPanel(app: MacController, icon: ImageVector, title: String, message: String) {
    Box(Modifier.fillMaxSize().padding(top = 12.dp), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = 680.dp).fillMaxWidth().glass(22).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(Modifier.size(60.dp).background(colors.primaryContainer, RoundedCornerShape(18.dp)), contentAlignment = Alignment.Center) {
                Icon(icon, null, Modifier.size(30.dp), tint = accent)
            }
            Text(title, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
            Text(message, color = muted, fontSize = 14.sp)
            val add = app.data.active == null
            OutlinedButton(onClick = {
                if (add) app.navigate(Tab.Servers, add = true) else app.navigate(Tab.Library, root = true)
            }) {
                Icon(if (add) AppIcons.Add else AppIcons.TabLibrary, null, Modifier.size(19.dp))
                Text(if (add) "  添加服务器" else "  浏览媒体库")
            }
        }
    }
}

@Composable
internal fun Watching(app: MacController) {
    var openLink by remember { mutableStateOf(false) }
    if (openLink) {
        val dismiss = { openLink = false }
        com.yfuse.core.designsystem.GlassDialog(onDismiss = dismiss) {
            com.yfuse.core.designsystem.OverlayHeader(
                title = "打开链接",
                subtitle = if (!app.ycore.loaded) app.ycore.detail else "粘贴 HTTP 或 HTTPS 视频地址。地址和进度不会保存。",
                onClose = dismiss,
            )
            com.yfuse.feature.profile.StreamLinkField(onDismiss = dismiss, canPlay = app.ycore.loaded && !app.playing, onPlay = app::openLink)
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        com.yfuse.feature.history.WatchingEntrySection(
            onOpenDiscovery = { app.navigate(Tab.Discover) },
            onOpenCalendar = { app.navigate(Tab.Calendar) },
        )
        if (app.data.history.isEmpty()) {
            if (app.data.active != null || app.data.ducklogEnabled) Row {
                TextButton(onClick = { app.refresh(); app.sync() }) { Text("同步观看记录") }
            }
            Box(Modifier.fillMaxWidth().padding(vertical = 72.dp), contentAlignment = Alignment.Center) {
                com.yfuse.core.designsystem.PageHint(
                    "还没有播放记录，观看影片后会显示在这里",
                    actionLabel = "打开链接",
                    onAction = { openLink = true },
                )
            }
        } else {
            com.yfuse.core.designsystem.OverlayActionRow(
                label = "打开链接",
                description = "输入 HTTP / HTTPS 视频地址直接播放",
                onClick = { openLink = true },
            )
            History(app)
        }
    }
}

@Composable
internal fun SearchPane(app: MacController) {
    var term by remember { mutableStateOf(app.query) }
    fun submit() {
        app.query = term.trim()
        app.browse()
        app.navigate(Tab.Library, root = true)
    }
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            GlassSearchField(
                term, { term = it }, "搜索电影、剧集和个人片单", Modifier.weight(1f),
                onSubmit = { if (app.data.active != null) submit() },
            )
            if (app.data.active != null) TextButton(onClick = { submit() }) { Text("搜索服务器") }
        }
        val matches = remember(app.data, term, app.items) {
            (app.data.history.map { it.item() } + app.data.watchlist + app.data.favorites + app.items)
                .distinctBy { it.key }.filter { it.title.contains(term.trim(), true) }
        }
        if (matches.isEmpty()) {
            EmptyPanel(app, AppIcons.Search, "暂无本地结果",
                if (app.data.active == null) "连接媒体服务器后还可以搜索完整媒体库。" else "点击「搜索服务器」查找完整媒体库。")
        } else {
            LazyColumn {
                items(matches, key = { it.key }) { media ->
                    EntryRow(media.title, media.facts(), AppIcons.Movie, accent) { app.show(media) }
                }
            }
        }
    }
}

@Composable
internal fun Showcase(app: MacController) {
    val data = app.data
    val latest = if (app.searchTerm.isEmpty()) app.items else emptyList()
    val rails = if (app.tab == Tab.Home) {
        listOf("继续观看" to data.recent().filterNot { it.completed }.map { it.item() },
            "我的收藏" to data.favorites, "想看" to data.watchlist, "最近入库" to latest)
    } else {
        val pool = (latest + data.favorites + data.watchlist).distinctBy { it.key }
        listOf("电影" to pool.filterNot { it.isSeries || it.isEpisode }, "剧集" to pool.filter { it.isSeries || it.isEpisode })
    }
    val slides = rails.flatMap { it.second }.distinctBy { it.key }.take(6)
    if (slides.isEmpty()) {
        EmptyPanel(app, AppIcons.TabHome, "还没有可展示的作品", "连接服务器或添加片单后，在这里浏览作品。")
        return
    }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (app.showFeature) item { Feature(app, slides) }
        rails.filter { it.second.isNotEmpty() }.forEach { (title, media) ->
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(title, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                    val row = rememberLazyListState()
                    LazyRow(state = row, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        items(media, key = { it.key }) { entry ->
                            Box(Modifier.width(app.posterWidth.dp)) { MediaTile(app, entry) }
                        }
                    }
                    HorizontalScrollbar(rememberScrollbarAdapter(row), Modifier.fillMaxWidth().height(9.dp))
                }
            }
        }
    }
}
