package com.yfuse.macos

import androidx.compose.foundation.HorizontalScrollbar
import androidx.compose.foundation.Image
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Image as SkiaImage

internal enum class Tab(
    val label: String,
) {
    Library("媒体库"),
    History("观看记录"),
    Lists("收藏与待看"),
    Calendar("追剧日历"),
    Servers("服务器与设置"),
}

internal val muted = Color(0xffb4bfd2)
internal val panel = Color(0xff171f2e)
internal val accent = Color(0xff8bbdff)
private val colors =
    darkColorScheme(
        primary = accent,
        onPrimary = Color(0xff072448),
        background = Color(0xff090c13),
        surface = Color(0xff111a26),
        surfaceVariant = panel,
        onSurface = Color(0xffedf4ff),
    )

fun main() =
    application {
        val scope = rememberCoroutineScope()
        val fixture = System.getenv("YFUSE_MAC_SMOKE")
        val app = remember { MacController(scope, fixture != null) }
        var closing by remember { mutableStateOf(false) }
        val mark = remember {
            val bytes = checkNotNull(Tab::class.java.getResourceAsStream("/yfuse-mark.png")).use { it.readBytes() }
            SkiaImage.makeFromEncoded(bytes).toComposeImageBitmap()
        }
        Window(
            icon = remember(mark) { BitmapPainter(mark) },
            onCloseRequest = {
                if (!closing) {
                    closing = true
                    scope.launch {
                        if (app.shutdown()) exitApplication()
                        closing = false
                    }
                }
            },
            state = rememberWindowState(width = 1190.dp, height = 788.dp),
            title = "Yfuse · ${MacBuildConfig.VERSION_NAME}",
        ) {
            LaunchedEffect(Unit) { window.minimumSize = java.awt.Dimension(900, 630) }
            MaterialTheme(colorScheme = colors) {
                LaunchedEffect(Unit) {
                    app.start()
                    if (fixture != null) {
                        check(app.ready && app.ycore.loaded)
                        withFrameNanos { }
                        app.smokePages()
                        smokeTest(fixture)
                        check(app.shutdown())
                        exitApplication()
                    }
                }
                DesktopHome(app, mark)
            }
        }
    }

@Composable
private fun DesktopHome(app: MacController, mark: ImageBitmap) {
    val data = app.data
    val srv = data.active
    Surface(Modifier.fillMaxSize(), color = colors.background) {
        BoxWithConstraints(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(listOf(Color(0xff162339), colors.background), endY = 850f),
            ),
            contentAlignment = Alignment.TopCenter,
        ) {
            val compact = maxWidth < 1050.dp
            Column(
                Modifier.widthIn(max = 1520.dp).fillMaxSize().padding(horizontal = if (compact) 18.dp else 32.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Image(mark, contentDescription = null, modifier = Modifier.size(33.dp))
                    Spacer(Modifier.width(9.dp))
                    Text("Yfuse", color = accent, fontSize = 25.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.weight(1f))
                    Row(Modifier.glass(28).padding(4.dp)) {
                        Tab.entries.forEach { dest ->
                            val active = app.tab == dest
                            Text(
                                dest.label,
                                Modifier.clip(RoundedCornerShape(50))
                                    .background(if (active) accent else Color.Transparent)
                                    .clickable(enabled = app.ready) {
                                        app.show(null)
                                        app.tab = dest
                                        if (dest == Tab.Library || dest == Tab.History || dest == Tab.Lists) app.sync()
                                        if (dest == Tab.Calendar) app.loadCalendar()
                                    }.padding(horizontal = if (compact) 12.dp else 19.dp, vertical = 9.dp),
                                color = if (active) colors.onPrimary else Color.White,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { app.tab = Tab.Servers }, enabled = app.ready) {
                        Text(srv?.name ?: "添加服务器", Modifier.widthIn(max = if (compact) 112.dp else 180.dp),
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(app.tab.label, fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
                            if (app.tab == Tab.Library && srv != null && !compact && app.update == null) {
                                Text(srv.counts(), Modifier.padding(start = 12.dp), color = muted, fontSize = 12.sp)
                            }
                        }
                        if (app.status.isNotBlank()) {
                            Text(
                                app.status,
                                fontSize = 13.sp,
                                color = muted,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (!app.ycore.loaded) {
                        Text("内核加载失败", color = colors.error, fontSize = 12.sp)
                    } else if (data.ducklogEnabled && (!compact || app.tab != Tab.Library)) {
                        Text(if (app.syncing) "Ducklog 同步中…" else "Ducklog 已启用", color = muted, fontSize = 12.sp)
                    }
                    app.update?.let { u ->
                        TextButton(onClick = { app.task { u.open() } }) { Text("下载新版 ${u.version}") }
                    }
                    if (app.tab == Tab.Library && srv != null) {
                        OutlinedTextField(
                            app.query,
                            { app.query = it },
                            Modifier.width(245.dp),
                            singleLine = true,
                            placeholder = { Text("搜索电影和剧集") },
                            shape = RoundedCornerShape(28.dp),
                            keyboardActions = KeyboardActions(onDone = { app.browse() }, onSearch = { app.browse() }),
                        )
                        TextButton(onClick = { app.browse() }) { Text("搜索") }
                        OutlinedButton(onClick = {
                            app.query = ""
                            app.refresh()
                            app.sync()
                        }, enabled = !app.loading) { Text("刷新") }
                    }
                }
                if (app.savingError) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("保存失败，请检查钥匙串和磁盘权限。", color = colors.error)
                        TextButton(onClick = app::retrySave) { Text("重新保存") }
                    }
                }
                when {
                    app.problem != null -> Text(app.problem.orEmpty(), color = colors.error)
                    !app.ready -> LinearProgressIndicator()
                    else ->
                        when (app.tab) {
                            Tab.Library -> Library(app)
                            Tab.History -> History(app)
                            Tab.Lists -> Lists(app)
                            Tab.Calendar -> CalendarPane(app)
                            Tab.Servers -> Servers(app)
                        }
                }
            }
        }
    }
    app.detail?.let { Detail(app, it) }
}

@Composable
private fun Library(app: MacController) {
    val recent = app.data.recent()
    val server = app.data.active
    val grid = rememberLazyGridState()
    LaunchedEffect(server?.id, app.items.firstOrNull()?.key) { grid.scrollToItem(0) }
    Box(Modifier.fillMaxSize()) {
        LazyVerticalGrid(
            GridCells.Adaptive(151.dp),
            Modifier.fillMaxSize(),
            state = grid,
            contentPadding = PaddingValues(end = 14.dp, bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (app.searchTerm.isBlank() && app.items.isNotEmpty()) {
                val slides = app.items.take(6)
                item(span = { GridItemSpan(maxLineSpan) }) { Feature(app, slides) }
            }
            if (app.searchTerm.isBlank() && recent.isNotEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("观看记录", Modifier.weight(1f), fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                            TextButton(onClick = {
                                app.tab = Tab.History
                                app.sync()
                            }) { Text("全部记录  ›") }
                        }
                        val row = rememberLazyListState()
                        LazyRow(state = row, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            items(recent, key = { it.key }) { entry ->
                                RecentCard(app, entry)
                            }
                        }
                        HorizontalScrollbar(rememberScrollbarAdapter(row), Modifier.fillMaxWidth().height(9.dp))
                    }
                }
            }
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        if (app.searchTerm.isBlank()) "最近入库" else "搜索结果 · ${app.searchTerm}",
                        maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 19.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (server == null) {
                        Button(onClick = { app.tab = Tab.Servers }) { Text("连接媒体服务器") }
                    } else if (!app.loading && app.items.isEmpty()) {
                        Text("暂无可显示的作品", color = muted)
                    }
                    if (app.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
            items(app.items, key = { it.key }) { item ->
                MediaTile(app, item)
            }
            if (app.hasMore) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    OutlinedButton(onClick = {
                        app.browse(true)
                    }, enabled = !app.loading) { Text("加载更多 · 已显示 ${app.items.size} / ${app.total}") }
                }
            }
        }
        VerticalScrollbar(rememberScrollbarAdapter(grid), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
    }
}

@Composable
internal fun Poster(
    app: MacController,
    item: MacMediaItem,
    modifier: Modifier,
    artwork: Artwork = Artwork.Poster,
) {
    val server = app.data.servers.find { it.id == item.serverId }
    key(server?.id, item.imageId, artwork) {
        val bitmap by produceState<ImageBitmap?>(null) {
            if (server != null) {
                try {
                    value = withContext(Dispatchers.IO) {
                        loadArtwork(artwork) { kind ->
                            SkiaImage.makeFromEncoded(app.emby.poster(server, item, kind)).toComposeImageBitmap()
                        }
                    }
                } catch (e: Exception) {
                    currentCoroutineContext().ensureActive()
                }
            }
        }
        Box(modifier.clip(RoundedCornerShape(12.dp)).background(panel), contentAlignment = Alignment.Center) {
            bitmap?.let { Image(it, item.title, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                ?: Text(item.title.take(1), fontSize = 25.sp, color = accent)
        }
    }
}

internal fun MacHistoryEntry.label() =
    when {
        completed -> "重播"
        progressPercent > 0 -> "续播 ${progressPercent.toInt()}%"
        else -> "播放"
    }

@Composable
internal fun Progress(entry: MacHistoryEntry) {
    LinearProgressIndicator(progress = {
        (entry.progressPercent / 100).toFloat().coerceIn(0f, 1f)
    }, modifier = Modifier.fillMaxWidth())
}

@Composable
private fun Detail(
    app: MacController,
    item: MacMediaItem,
) {
    val history = app.data.history.firstOrNull { it.key == item.key }
    val choices = app.episodes.groupBy { it.season ?: 0 }.toSortedMap()
    var season by remember(choices.keys.toList()) { mutableStateOf(choices.keys.firstOrNull() ?: 1) }
    val favorite = app.data.favorites.any { it.matches(item) }
    val later = app.data.watchlist.any { it.matches(item) }
    AlertDialog(
        onDismissRequest = { app.show(null) },
        containerColor = colors.background,
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.fillMaxWidth().height(188.dp).glass()) {
                    Poster(app, item, Modifier.fillMaxSize(), Artwork.Feature)
                    Column(
                        Modifier.align(Alignment.BottomStart).fillMaxWidth()
                            .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xf0090c13))))
                            .padding(start = 16.dp, end = 16.dp, top = 40.dp, bottom = 14.dp),
                    ) {
                        Text(item.title, fontSize = 23.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold,
                            color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(item.facts(), color = Color.White, fontSize = 13.sp)
                        if (history != null) Progress(history)
                    }
                }
                var expanded by remember(item.key) { mutableStateOf(false) }
                Text(item.overview.ifBlank { "暂无简介" }, fontSize = 14.sp,
                    maxLines = if (expanded) Int.MAX_VALUE else 3, overflow = TextOverflow.Ellipsis)
                if (item.overview.isNotBlank()) {
                    TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) "收起简介" else "完整简介") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = {
                        app.toggle(item, true)
                    }, enabled = item.key !in app.pending) { Text(if (favorite) "取消收藏" else "收藏") }
                    OutlinedButton(onClick = {
                        app.toggle(item, false)
                    }, enabled = item.key !in app.pending) { Text(if (later) "移出待看" else "加入待看") }
                }
                if (item.isSeries) {
                    val seasons = rememberLazyListState()
                    LazyRow(state = seasons, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(choices.keys.toList()) { s ->
                            FilterChip(season == s, { season = s }, {
                                Text(
                                    if (s ==
                                        0
                                    ) {
                                        "特别篇"
                                    } else {
                                        "第 $s 季"
                                    },
                                )
                            })
                        }
                    }
                    HorizontalScrollbar(rememberScrollbarAdapter(seasons), Modifier.fillMaxWidth().height(8.dp))
                    val episodes = rememberLazyListState()
                    LaunchedEffect(season) { episodes.scrollToItem(0) }
                    LazyColumn(Modifier.heightIn(max = 215.dp), state = episodes) {
                        items(choices[season].orEmpty(), key = { it.key }) { ep ->
                            TextButton(
                                onClick = { app.play(ep) },
                                modifier = Modifier.fillMaxWidth(),
                                enabled = !app.playing,
                            ) {
                                Text(
                                    "▶   ${ep.episodeLabel}   ${ep.title.removePrefix(item.title).trim(' ','·')}",
                                    Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
                Text(app.status, color = muted, fontSize = 12.sp, maxLines = 2)
            }
        },
        confirmButton = {
            if (!item.isSeries) {
                Button(onClick = { app.play(item) }, enabled = !app.playing) {
                    Text("▶  ${history?.label() ?: if (item.positionMs > 0) "续播" else "播放"}")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = { app.show(null) }) { Text("关闭") }
            if (!item.isSeries &&
                (history != null || item.positionMs > 0)
            ) {
                TextButton(onClick = { app.play(item, true) }) { Text("从头播放") }
            }
        },
    )
}

@Composable
private fun History(app: MacController) {
    var clear by remember { mutableStateOf(false) }
    var search by remember { mutableStateOf("") }
    val groups = remember(app.data.history, search) {
        app.data.history.filter { it.title.contains(search, true) }
            .sortedByDescending { it.updatedAtEpochMs }.groupBy { it.day() }
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                search,
                { search = it },
                Modifier.weight(1f),
                singleLine = true,
                placeholder = { Text("搜索观看记录") },
            )
            TextButton(onClick = {
                app.refresh()
                app.sync()
            }) { Text("同步") }
            TextButton(onClick = { clear = true }, enabled = groups.isNotEmpty()) { Text("清空记录") }
        }
        if (groups.isEmpty()) Text("暂无观看记录", color = muted)
        val scroll = rememberLazyListState()
        LaunchedEffect(search) { scroll.scrollToItem(0) }
        Box(Modifier.fillMaxSize()) {
            LazyColumn(Modifier.fillMaxSize().padding(end = 14.dp), state = scroll, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                groups.forEach { (day, records) ->
                    item { Text(if (day == java.time.LocalDate.now().toString()) "今天" else day, color = accent) }
                    items(records, key = { it.key }) { entry ->
                        val item = entry.item()
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .glass()
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            Poster(app, item, Modifier.width(160.dp).height(90.dp).clickable { app.show(item) }, Artwork.Card)
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(entry.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    (
                                        app.data.servers
                                            .find { it.id == entry.serverId }
                                            ?.name ?: "Ducklog"
                                    ) + "   " + item.episodeLabel,
                                    color = muted,
                                )
                                Progress(entry)
                            }
                            Button(onClick = { app.play(item) }, enabled = !app.playing) { Text("▶  ${entry.label()}") }
                            TextButton(
                                onClick = { app.change { it.removeHistory(listOf(entry), System.currentTimeMillis()) } },
                            ) { Text("移除") }
                        }
                    }
                }
            }
            VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
        }
    }
    if (clear) {
        Confirm("清空全部本地观看记录？", "云端记录将保留。", { clear = false }) {
            app.change { it.removeHistory(it.history, System.currentTimeMillis()) }
            clear = false
        }
    }
}

@Composable
private fun Lists(app: MacController) {
    var fav by remember { mutableStateOf(true) }
    val data = app.data
    val entries = if (fav) data.favorites else data.watchlist
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FilterChip(fav, { fav = true }, { Text("收藏  ${data.favorites.size}") })
            FilterChip(!fav, { fav = false }, { Text("待看  ${data.watchlist.size}") })
        }
        if (entries.isEmpty()) Text("还没有添加作品", color = muted)
        key(fav) {
            val grid = rememberLazyGridState()
            Box(Modifier.fillMaxSize()) {
                LazyVerticalGrid(
                    GridCells.Adaptive(151.dp), Modifier.fillMaxSize(), state = grid,
                    contentPadding = PaddingValues(end = 14.dp, bottom = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    items(entries, key = { it.key }) { item ->
                        MediaTile(app, item) { app.toggle(item, fav) }
                    }
                }
                VerticalScrollbar(rememberScrollbarAdapter(grid), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
            }
        }
    }
}
