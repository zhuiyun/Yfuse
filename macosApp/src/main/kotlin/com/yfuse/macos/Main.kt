package com.yfuse.macos

import com.yfuse.core.designsystem.contentHandoff
import com.yfuse.core.designsystem.motionAwareAnimateContentSize
import com.yfuse.core.designsystem.liveStatus
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.HorizontalScrollbar
import androidx.compose.foundation.Image
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.yfuse.app.LocalWideWindow
import com.yfuse.core.designsystem.AppBackdrop
import com.yfuse.core.designsystem.AppIcons
import com.yfuse.core.designsystem.GlassSearchField
import com.yfuse.core.designsystem.LocalAccentColors
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.PlayerSurfaceColors
import com.yfuse.core.designsystem.YfuseTheme
import com.yfuse.core.designsystem.backdropSource
import com.yfuse.core.designsystem.rememberBackdropState
import com.yfuse.core.designsystem.resolveDark
import com.yfuse.core.designsystem.useDualPaneLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Image as SkiaImage

internal val muted: Color @Composable get() = LocalPalette.current.sub
internal val panel: Color @Composable get() = LocalPalette.current.card2
internal val accent: Color @Composable get() = LocalAccentColors.current.accent
internal val colors @Composable get() = MaterialTheme.colorScheme

internal fun loadBrandMark(): ImageBitmap {
    val bytes = checkNotNull(Tab::class.java.getResourceAsStream("/yfuse-mark.png")).use { it.readBytes() }
    return SkiaImage.makeFromEncoded(bytes).toComposeImageBitmap()
}

fun main() =
    application {
        val scope = rememberCoroutineScope()
        val fixture = System.getenv("YFUSE_MAC_SMOKE")
        val app = remember { MacController(scope, fixture != null) }
        var closing by remember { mutableStateOf(false) }
        val mark = remember { loadBrandMark() }
        val state = rememberWindowState(width = 1190.dp, height = 788.dp)
        Window(
            icon = remember(mark) { BitmapPainter(mark) },
            onPreviewKeyEvent = { event ->
                if (event.type == KeyEventType.KeyDown) {
                    when {
                        event.key == Key.Escape && app.detail != null -> {
                            app.show(null)
                            true
                        }
                        event.key == Key.Escape && app.previous.isNotEmpty() -> {
                            app.back()
                            true
                        }
                        (event.key == Key.K && (event.nativeKeyEvent as? java.awt.event.KeyEvent)?.let { it.isMetaDown || it.isControlDown } == true) -> {
                            app.navigate(Tab.Search)
                            true
                        }
                        (event.key == Key.R && (event.nativeKeyEvent as? java.awt.event.KeyEvent)?.let { it.isMetaDown || it.isControlDown } == true) -> {
                            app.refresh()
                            true
                        }
                        else -> false
                    }
                } else false
            },
            onCloseRequest = {
                if (!closing) {
                    closing = true
                    scope.launch {
                        if (app.shutdown()) exitApplication()
                        closing = false
                    }
                }
            },
            state = state,
            title = "Yfuse · ${MacBuildConfig.VERSION_NAME}",
        ) {
            val systemDark = isSystemInDarkTheme()
            val dark = app.themeMode.resolveDark(systemDark)
            var titleInset by remember(window) { mutableStateOf(0.dp) }
            LaunchedEffect(window) { window.minimumSize = java.awt.Dimension(900, 630) }
            LaunchedEffect(window, dark, state.placement) {
                if (!app.ycore.loaded) return@LaunchedEffect
                while (!window.isShowing) withFrameNanos { }
                // AppKit can be waiting for AWT to finish a resize. Never block the
                // AWT event thread while the native bridge waits for AppKit.
                val handle = window.windowHandle
                val height = withContext(Dispatchers.IO) { MacNative.styleTitleBar(handle, dark) }
                if (height < 0) return@LaunchedEffect
                // Only the backdrop extends under AppKit's title and traffic lights.
                titleInset = if (state.placement == WindowPlacement.Fullscreen) 0.dp else height.dp
                window.rootPane.putClientProperty("apple.awt.fullWindowContent", true)
                window.rootPane.putClientProperty("apple.awt.transparentTitleBar", true)
            }
            LaunchedEffect(Unit) {
                app.start()
                if (fixture != null) {
                    check(app.ready && app.ycore.loaded)
                    app.smokeTitleBar(window, systemDark) { titleInset }
                    app.smokePages()
                    smokeTest(fixture)
                    check(app.shutdown())
                    exitApplication()
                }
            }
            DesktopHome(app, mark, dark, titleInset)
        }
    }

@Composable
internal fun DesktopHome(
    app: MacController,
    mark: ImageBitmap,
    dark: Boolean = app.themeMode.resolveDark(isSystemInDarkTheme()),
    titleInset: Dp = 0.dp,
) {
    YfuseTheme(
        dark = dark,
        accessibility = app.accessibility,
        glassStyle = app.glassStyle,
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val wide = useDualPaneLayout(maxWidth, maxHeight - titleInset)
            val backdrop = rememberBackdropState()
            CompositionLocalProvider(
                LocalWideWindow provides wide,
                androidx.compose.material3.LocalContentColor provides LocalPalette.current.text,
            ) {
                AppBackdrop(Modifier.fillMaxSize().backdropSource(backdrop)) {
                    Column(
                        Modifier.align(Alignment.TopCenter).widthIn(max = 1440.dp).fillMaxSize()
                            .padding(top = titleInset)
                            .padding(horizontal = if (wide) 20.dp else 0.dp, vertical = 10.dp)
                            .padding(bottom = com.yfuse.app.dockHeight() + 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        val settings = app.tab in settingsPages
                        if (!settings) PageHeader(app, mark)
                        if (app.savingError) {
                            Row(
                                Modifier.fillMaxWidth().glass(16).padding(horizontal = 14.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                StatusBadgePill("保存异常", com.yfuse.core.designsystem.Brand.Danger)
                                Text("保存失败，请检查钥匙串和磁盘权限。", Modifier.weight(1f), color = colors.error, fontSize = 13.sp)
                                TextButton(onClick = app::retrySave) { Text("重新保存") }
                            }
                        }
                        when {
                            app.problem != null -> Box(Modifier.fillMaxWidth().glass(16).padding(16.dp)) {
                                Text(app.problem.orEmpty(), color = colors.error)
                            }
                            !app.ready -> LinearProgressIndicator(Modifier.fillMaxWidth())
                            settings -> PersonalCenter(app)
                            else -> Box(Modifier.weight(1f).fillMaxWidth().contentHandoff(app.tab)) {
                                key(app.tab) {
                                    when (app.tab) {
                                        Tab.Library -> Library(app)
                                        Tab.Home, Tab.Discover -> Showcase(app)
                                        Tab.History -> Watching(app)
                                        Tab.Calendar -> CalendarPane(app)
                                        Tab.Servers -> Servers(app)
                                        Tab.Search -> SearchPane(app)
                                        else -> error("Unhandled page: ${app.tab}")
                                    }
                                }
                            }
                        }
                    }
                }
                Box(Modifier.align(Alignment.BottomCenter)) { NavigationDock(app, backdrop) }
                app.detail?.let { Detail(app, it) }
            }
        }
    }
}

@Composable
private fun Library(app: MacController) {
    val recent = app.data.recent()
    val server = app.data.active
    if (server == null && recent.isEmpty() && app.items.isEmpty()) {
        EmptyPanel(app, AppIcons.TabLibrary, "连接你的媒体库", "添加 Emby 或 Jellyfin 服务器后，在这里浏览影片和剧集。")
        return
    }
    val grid = rememberLazyGridState()
    LaunchedEffect(server?.id, app.items.firstOrNull()?.key) { grid.scrollToItem(0) }
    Box(Modifier.fillMaxSize()) {
        LazyVerticalGrid(
            GridCells.Adaptive(app.posterWidth.dp),
            Modifier.fillMaxSize(),
            state = grid,
            contentPadding = PaddingValues(end = 14.dp, bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (app.showFeature && app.searchTerm.isBlank() && app.items.isNotEmpty()) {
                val slides = app.items.take(6)
                item(span = { GridItemSpan(maxLineSpan) }) { Feature(app, slides) }
            }
            if (app.searchTerm.isBlank() && recent.isNotEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("观看记录", Modifier.weight(1f), fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                            TextButton(onClick = { app.navigate(Tab.History) }) { Text("全部记录  ›") }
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
                        Button(onClick = { app.navigate(Tab.Servers) }) { Text("连接媒体服务器") }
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
    contentScale: ContentScale = ContentScale.Crop,
    radius: Int = 12,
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
        val clipMod = if (radius > 0) modifier.clip(RoundedCornerShape(radius.dp)) else modifier
        Box(clipMod.background(panel), contentAlignment = Alignment.Center) {
            val image = bitmap
            val imgAlpha by androidx.compose.animation.core.animateFloatAsState(
                if (image != null) 1f else 0f,
                androidx.compose.animation.core.tween(if (app.accessibility.reduceMotion) 90 else 200),
            )
            if (image != null) {
                Image(
                    image,
                    item.title,
                    Modifier.fillMaxSize().graphicsLayer { alpha = imgAlpha },
                    contentScale = contentScale,
                )
            } else {
                val position = when (artwork) {
                    Artwork.Feature -> Alignment.CenterEnd
                    Artwork.Card -> Alignment.TopEnd
                    Artwork.Poster -> Alignment.Center
                }
                Box(
                    Modifier.fillMaxSize().background(Brush.linearGradient(listOf(colors.primaryContainer, panel)))
                        .padding(if (artwork == Artwork.Feature) 36.dp else 12.dp),
                    contentAlignment = position,
                ) {
                    Icon(
                        if (item.isSeries || item.isEpisode) AppIcons.Series else AppIcons.Movie, null,
                        Modifier.size(if (artwork == Artwork.Feature) 76.dp else 28.dp),
                        tint = muted.copy(alpha = .48f),
                    )
                }
            }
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
    CinemaProgressBar(progress = (entry.progressPercent / 100).toFloat().coerceIn(0f, 1f))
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
    val dismiss = { app.show(null) }
    com.yfuse.core.designsystem.GlassDialog(onDismiss = dismiss, scrollable = false, maxWidth = 660.dp) {
        com.yfuse.core.designsystem.OverlayHeader(
            title = item.title,
            subtitle = item.facts().ifBlank { null },
            onClose = dismiss,
        )
        Spacer(Modifier.height(12.dp))
        val scroll = rememberScrollState()
        Column(
            Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(scroll),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(Modifier.fillMaxWidth().height(if (item.isSeries) 116.dp else 210.dp).glass(18)) {
                Poster(app, item, Modifier.fillMaxSize(), Artwork.Feature, radius = 0)
                if (history != null) {
                    Column(
                        Modifier.align(Alignment.BottomStart).fillMaxWidth()
                            .background(Brush.verticalGradient(listOf(Color.Transparent, PlayerSurfaceColors.Scrim.copy(alpha = 0.94f))))
                            .padding(start = 16.dp, end = 16.dp, top = 40.dp, bottom = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(history.label(), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        Progress(history)
                    }
                }
            }
            if (!item.isSeries) DetailOverview(item)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { app.toggle(item, true) },
                    enabled = item.key !in app.pending,
                    shape = RoundedCornerShape(50),
                ) {
                    Icon(
                        if (favorite) AppIcons.HeartFilled else AppIcons.Heart,
                        null,
                        Modifier.size(18.dp),
                        tint = if (favorite) com.yfuse.core.designsystem.Brand.Danger else LocalPalette.current.text,
                    )
                    Text(if (favorite) "  取消收藏" else "  收藏")
                }
                OutlinedButton(
                    onClick = { app.toggle(item, false) },
                    enabled = item.key !in app.pending,
                    shape = RoundedCornerShape(50),
                ) {
                    Icon(
                        if (later) AppIcons.BookmarkFilled else AppIcons.Bookmark,
                        null,
                        Modifier.size(18.dp),
                        tint = if (later) accent else LocalPalette.current.text,
                    )
                    Text(if (later) "  移出想看" else "  想看")
                }
            }
            if (item.isSeries) {
                val seasons = rememberLazyListState()
                LazyRow(state = seasons, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(choices.keys.toList()) { s ->
                        FilterChip(season == s, { season = s }, {
                            Text(if (s == 0) "特别篇" else "第 $s 季")
                        })
                    }
                }
                HorizontalScrollbar(rememberScrollbarAdapter(seasons), Modifier.fillMaxWidth().height(8.dp))
                val episodes = rememberLazyListState()
                LaunchedEffect(item.key, season) { episodes.scrollToItem(0) }
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 215.dp),
                    state = episodes,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(choices[season].orEmpty(), key = { it.key }) { ep ->
                        val epEnabled = !app.playing && app.ycore.loaded
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .testTag("episode-${ep.key}")
                                .glass(14)
                                .clickable(enabled = epEnabled) { app.play(ep) }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Box(
                                Modifier
                                    .background(accent.copy(alpha = 0.16f), RoundedCornerShape(8.dp))
                                    .padding(horizontal = 8.dp, vertical = 3.dp),
                            ) {
                                Text(ep.episodeLabel.ifBlank { "EP" }, color = accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                            Text(
                                ep.title.removePrefix(item.title).trim(' ', '·'),
                                Modifier.weight(1f),
                                fontSize = 13.5.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Icon(
                                AppIcons.Play,
                                null,
                                Modifier.size(15.dp),
                                tint = if (epEnabled) accent else muted.copy(alpha = 0.4f),
                            )
                        }
                    }
                }
            }
            if (item.isSeries) DetailOverview(item)
            if (app.status.isNotBlank()) {
                Text(app.status, Modifier.liveStatus(), color = muted, fontSize = 12.sp, maxLines = 2)
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = dismiss) { Text("关闭") }
            if (!item.isSeries && (history != null || item.positionMs > 0)) {
                TextButton(enabled = app.ycore.loaded && !app.playing, onClick = { app.play(item, true) }) { Text("从头播放") }
            }
            if (!item.isSeries) {
                Button(
                    onClick = { app.play(item) },
                    enabled = !app.playing && app.ycore.loaded,
                    shape = RoundedCornerShape(50),
                ) {
                    Icon(AppIcons.Play, null, Modifier.size(15.dp))
                    Text("  ${history?.label() ?: if (item.positionMs > 0) "续播" else "播放"}")
                }
            }
        }
    }
}

@Composable
private fun DetailOverview(item: MacMediaItem) {
    var expanded by remember(item.key) { mutableStateOf(false) }
    Text(
        item.overview.ifBlank { "暂无简介" },
        modifier = Modifier.motionAwareAnimateContentSize(),
        fontSize = 14.sp,
        lineHeight = 21.sp,
        color = LocalPalette.current.text.copy(alpha = 0.90f),
        maxLines = if (expanded) Int.MAX_VALUE else 3,
        overflow = TextOverflow.Ellipsis,
    )
    if (item.overview.isNotBlank()) {
        TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) "收起简介" else "完整简介") }
    }
}

@Composable
internal fun History(app: MacController) {
    var clear by remember { mutableStateOf(false) }
    var search by remember { mutableStateOf("") }
    val groups = remember(app.data.history, search) {
        app.data.history.filter { it.title.contains(search, true) }
            .sortedByDescending { it.updatedAtEpochMs }.groupBy { it.day() }
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            GlassSearchField(search, { search = it }, "搜索观看记录", Modifier.weight(1f))
            TextButton(onClick = {
                app.refresh()
                app.sync()
            }) { Text("同步") }
            TextButton(onClick = { clear = true }, enabled = groups.isNotEmpty()) {
                Text(if (search.isBlank()) "清空记录" else "清空筛选结果")
            }
        }
        if (groups.isEmpty()) Text("未找到匹配的记录", color = muted)
        val scroll = rememberLazyListState()
        LaunchedEffect(search) { scroll.scrollToItem(0) }
        Box(Modifier.fillMaxSize()) {
            LazyColumn(Modifier.fillMaxSize().padding(end = 14.dp), state = scroll, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                groups.forEach { (day, records) ->
                    item {
                        Text(
                            if (day == java.time.LocalDate.now().toString()) "今天" else day,
                            color = accent,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(top = 4.dp, bottom = 2.dp),
                        )
                    }
                    items(records, key = { it.key }) { entry ->
                        val item = entry.item()
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .glass(20)
                                .padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            Poster(app, item, Modifier.width(164.dp).height(92.dp).clickable { app.show(item) }, Artwork.Card, radius = 10)
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                Text(entry.title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    (
                                        app.data.servers
                                            .find { it.id == entry.serverId }
                                            ?.name ?: if (entry.serverId == DUCK) "Ducklog" else "本机记录"
                                    ) + if (item.episodeLabel.isNotBlank()) "  ·  ${item.episodeLabel}" else "",
                                    color = muted,
                                    fontSize = 12.5.sp,
                                )
                                Progress(entry)
                            }
                            Button(
                                onClick = { app.play(item) },
                                enabled = !app.playing && (item.isSeries || app.ycore.loaded),
                                shape = RoundedCornerShape(50),
                            ) {
                                Icon(AppIcons.Play, null, Modifier.size(14.dp))
                                Text("  ${entry.label()}")
                            }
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
        Confirm(if (search.isBlank()) "清空全部本地观看记录？" else "清空筛选出的观看记录？",
            "相应的本机观影统计也会移除，云端记录将保留。", { clear = false }) {
            app.change { it.removeHistory(groups.values.flatten(), System.currentTimeMillis()) }
            clear = false
        }
    }
}
