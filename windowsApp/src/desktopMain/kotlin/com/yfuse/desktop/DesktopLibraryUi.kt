package com.yfuse.desktop

import androidx.compose.foundation.HorizontalScrollbar
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.*
import com.yfuse.feature.library.LibraryCategoryTile
import com.yfuse.feature.library.libraryRetryLabel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

@Composable
internal fun LibraryShortcuts(app: DesktopController, server: DesktopServerConfig) {
    val directory = app.library
    val favorites = app.data.favorites.filter { it.serverId == server.id }
    val later = app.data.watchlist.filter { it.serverId == server.id }
    val state = rememberLazyListState()

    @Composable
    fun Shortcut(shelf: Shelf, icon: ImageVector, cover: DesktopMediaItem?, count: String?, failed: Boolean = false) {
        LibraryCategoryTile(
            title = shelf.title,
            countLabel = if (failed) libraryRetryLabel() else count,
            fallbackIcon = icon,
            onClick = { if (failed) directory.refresh(server) else directory.open(shelf) },
            cover = if (cover == null) null else {
                { LibraryArtwork(app, cover, Modifier.fillMaxSize()) }
            },
        )
    }
    Column(Modifier.fillMaxWidth().testTag("library-categories")) {
        val scope = rememberCoroutineScope()
        fun page(direction: Int) {
            val info = state.layoutInfo
            val step = (info.visibleItemsInfo.size - 1).coerceAtLeast(1)
            val next = (state.firstVisibleItemIndex + step * direction).coerceIn(0, (info.totalItemsCount - 1).coerceAtLeast(0))
            scope.launch { state.scrollToItem(next) }
        }
        Box(Modifier.fillMaxWidth()) {
            LazyRow(state = state, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                item("favorites") {
                    Shortcut(Shelf("我的收藏", ShelfKind.Favorites), AppIcons.Heart, favorites.firstOrNull(), "${favorites.size} 部")
                }
                item("later") {
                    Shortcut(Shelf("稍后观看", ShelfKind.Later), AppIcons.Bookmark, later.firstOrNull(), "${later.size} 部")
                }
                items(directory.sections, key = { "library:" + it.id }) { section ->
                    Shortcut(
                        Shelf(section.title, ShelfKind.Library, section.id), AppIcons.TabLibrary,
                        section.preview.firstOrNull(), section.total?.let { "$it 部" }, failed = section.failed,
                    )
                }
                item("playlists") {
                    Shortcut(Shelf("播放列表", ShelfKind.Playlists), AppIcons.TabLibrary, directory.playlistCover, null)
                }
            }
            if (state.canScrollBackward) {
                GlassToolbarIconButton(
                    AppIcons.ChevronLeft, "上一组分类", { page(-1) },
                    modifier = Modifier.align(Alignment.CenterStart), standalone = true,
                )
            }
            if (state.canScrollForward) {
                GlassToolbarIconButton(
                    AppIcons.ChevronRight, "下一组分类", { page(1) },
                    modifier = Modifier.align(Alignment.CenterEnd), standalone = true,
                )
            }
        }
        HorizontalScrollbar(rememberScrollbarAdapter(state), Modifier.fillMaxWidth().height(9.dp))
        if (directory.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        directory.failure?.let {
            OverlayActionRow("重试分类", { directory.refresh(server) }, description = it)
        }
    }
}

@Composable
internal fun LibraryShelf(app: DesktopController, section: LibrarySection) {
    val row = rememberLazyListState()
    Column {
        SectionHeader(
            title = section.title,
            actionLabel = "全部",
            onAction = { app.library.open(Shelf(section.title, ShelfKind.Library, section.id)) },
        )
        if (section.failed) {
            Text("暂时无法加载，点击“全部”查看或刷新重试", color = LocalPalette.current.sub, style = AppTypography.caption.regular)
        }
        if (section.preview.isNotEmpty()) {
            LazyRow(state = row, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(section.preview, key = { it.key }) { media ->
                    Box(Modifier.width(app.posterWidth.dp)) { LibraryPoster(app, media) }
                }
            }
            HorizontalScrollbar(rememberScrollbarAdapter(row), Modifier.fillMaxWidth().height(9.dp))
        }
    }
}

@Composable
private fun GenreOptions(app: DesktopController, server: DesktopServerConfig, shelf: Shelf, genre: String?, choose: (String?) -> Unit) {
    var genres by remember { mutableStateOf(emptyList<String>()) }
    var error by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(attempt) {
        error = false
        try {
            genres = app.emby.genres(server, shelf.id)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            error = true
        }
    }
    if (error) {
        TextButton(onClick = { attempt++ }) { Text("重试分类") }
    } else if (genres.isNotEmpty()) {
        val row = rememberLazyListState()
        Column {
            LazyRow(state = row, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                item { Text("分类", style = AppTypography.body.strong) }
                item { GlassActionPill("全部", { choose(null) }, prominent = genre == null, compact = true) }
                items(genres, key = { it }) { name ->
                    GlassActionPill(name, { choose(name) }, prominent = name == genre, compact = true)
                }
            }
            HorizontalScrollbar(rememberScrollbarAdapter(row), Modifier.fillMaxWidth().height(8.dp))
        }
    }
}

@Composable
internal fun ShelfGrid(app: DesktopController, server: DesktopServerConfig, shelf: Shelf) {
    var genre by remember { mutableStateOf<String?>(null) }
    var order by remember { mutableStateOf(LibraryOrder.Newest) }
    val grid = rememberLazyGridState()
    val local = when (shelf.kind) {
        ShelfKind.Favorites -> app.data.favorites
        ShelfKind.Later -> app.data.watchlist
        else -> null
    }?.filter { it.serverId == server.id }
    var media by remember(genre, order) { mutableStateOf(emptyList<DesktopMediaItem>()) }
    var total by remember(genre, order) { mutableIntStateOf(0) }
    var offset by remember(genre, order) { mutableIntStateOf(0) }
    var loaded by remember(genre, order) { mutableIntStateOf(0) }
    var loading by remember(genre, order) { mutableStateOf(local == null) }
    var retry by remember { mutableIntStateOf(0) }
    var error by remember(genre, order) { mutableStateOf<String?>(null) }
    LaunchedEffect(genre, order, offset, retry) {
        if (local != null) return@LaunchedEffect
        loading = true
        error = null
        try {
            if (offset == 0) grid.scrollToItem(0)
            val page = app.emby.shelfPage(server, shelf, offset, genre, order)
            ensureActive()
            media = if (offset == 0) page.items else media + page.items
            loaded = offset + page.items.size
            total = if (page.items.isEmpty()) loaded else maxOf(page.total, loaded)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.libraryMessage()
        } finally {
            loading = false
        }
    }
    val results = local ?: media
    Column(Modifier.fillMaxSize().testTag("library-grid"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                "${local?.size ?: total} 部", style = AppTypography.body.medium.copy(fontFeatureSettings = "tnum"),
                color = LocalPalette.current.sub, modifier = Modifier.weight(1f),
            )
            if (shelf.kind == ShelfKind.Library || shelf.kind == ShelfKind.Recent) {
                val options = LibraryOrder.entries
                SettingSegmentControl(options.map { it.label }, order.ordinal, expanded = false) { order = options[it] }
            }
        }
        if (shelf.kind == ShelfKind.Library) GenreOptions(app, server, shelf, genre) { genre = it }
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        error?.let { OverlayActionRow("重试", { retry++ }, description = it) }
        if (!loading && error == null && results.isEmpty()) {
            PageHint(
                title = "这个分类下没有内容", text = if (genre == null) "可返回媒体库浏览其他分类。" else "试试其他分类。",
                icon = AppIcons.TabLibrary, modifier = Modifier.fillMaxWidth(),
                actionLabel = if (genre == null) "返回媒体库" else "清除筛选",
                onAction = { if (genre != null) genre = null else app.library.open(null) },
            )
        }
        Box(Modifier.fillMaxWidth().weight(1f)) {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(app.posterWidth.dp), state = grid,
                contentPadding = PaddingValues(end = 14.dp, bottom = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                // Playlist membership is ordered and can contain the same movie more than once.
                itemsIndexed(results, key = { index, item -> "$index:${item.key}" }) { _, item ->
                    if (shelf.kind == ShelfKind.Playlists) {
                        LibraryCategoryTile(
                            item.title, null, AppIcons.TabLibrary, {
                                app.library.open(Shelf(item.title, ShelfKind.Playlist, item.id))
                            },
                        ) { LibraryArtwork(app, item, Modifier.fillMaxSize()) }
                    } else {
                        LibraryPoster(app, item)
                    }
                }
                if (local == null && loaded < total && error == null) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        GlassActionPill("加载更多 · 已显示 $loaded / $total", { offset = loaded }, enabled = !loading)
                    }
                }
            }
            VerticalScrollbar(rememberScrollbarAdapter(grid), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
        }
    }
}

@Composable
private fun HistoryRail(app: DesktopController, entries: List<DesktopHistoryEntry>, fromServer: Boolean) {
    val row = rememberLazyListState()
    Column {
        if (fromServer) {
            SectionHeader("服务器续播")
        } else {
            SectionHeader("观看记录", actionLabel = "全部", onAction = { app.navigate(DesktopTab.History) })
        }
        LazyRow(state = row, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(entries, key = { it.key }) { entry ->
                LibraryRecentCard(app, entry)
            }
        }
        HorizontalScrollbar(rememberScrollbarAdapter(row), Modifier.fillMaxWidth().height(9.dp))
    }
}

@Composable
internal fun DesktopLibraryPage(app: DesktopController) {
    val server = app.data.active
    val (resume, recent) = remember(app.data.history, server?.id, app.library.resumeKeys) {
        // Filter before grouping and limiting. Activity on a different server must not hide this one.
        val visible = app.data.history.filter { server == null || it.serverId == server.id }
        app.data.copy(history = visible).recent().partition { !it.completed && it.key in app.library.resumeKeys }
    }
    val grid = rememberLazyGridState()
    val shelf = app.library.destination
    val hasHero = app.showFeature && app.items.isNotEmpty() && shelf == null
    LaunchedEffect(server?.id, app.showFeature) { grid.scrollToItem(0) }
    // Keep a server switcher within reach even when its hero has scrolled out of view.
    LaunchedEffect(grid, hasHero) {
        snapshotFlow { hasHero && grid.firstVisibleItemIndex == 0 && grid.firstVisibleItemScrollOffset == 0 }
            .collect { app.library.heroActionsVisible = it }
    }
    DisposableEffect(app.library) {
        onDispose { app.library.heroActionsVisible = false }
    }
    if (server != null && server.accessToken.isBlank() && !app.needsLogin(server)) {
        val waiting = app.accessFor(server) == ServerAccess.Checking
        PageHint(
            title = if (waiting) "正在读取本机授权" else "连接${server.name}",
            text = "连接后即可浏览这台服务器的媒体库。",
            modifier = Modifier.fillMaxSize(), icon = AppIcons.Lock,
            actionLabel = if (waiting) null else "读取授权", onAction = { app.select(server.id) },
        )
        return
    }
    if (server != null && shelf != null) {
        key(server.id, shelf, app.library.revision) { ShelfGrid(app, server, shelf) }
        return
    }
    if (server == null && recent.isEmpty() && app.items.isEmpty()) {
        Box(Modifier.fillMaxWidth().padding(vertical = Dimens.space.xxl), contentAlignment = Alignment.Center) {
            com.yfuse.feature.library.LibraryConnectPrompt { app.navigate(DesktopTab.Servers, add = true) }
        }
        return
    }
    val home = server != null
    val sections = app.library.sections.filter { it.preview.isNotEmpty() || it.failed }
    val hasShelves = home && sections.any { it.preview.isNotEmpty() }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val heroHeight = (maxHeight * .58f).coerceIn(232.dp, 440.dp)
        LazyVerticalGrid(
            GridCells.Adaptive(app.posterWidth.dp),
            Modifier.fillMaxSize(),
            state = grid,
            contentPadding = PaddingValues(end = 14.dp, bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (hasHero) {
                val slides = app.items.take(6)
                item(key = "library-hero", span = { GridItemSpan(maxLineSpan) }) { LibraryFeature(app, slides, heroHeight) }
            }
            if (recent.isNotEmpty()) {
                item(key = "library-history", span = { GridItemSpan(maxLineSpan) }) {
                    HistoryRail(app, recent, fromServer = false)
                }
            }
            if (resume.isNotEmpty()) {
                item(key = "library-resume", span = { GridItemSpan(maxLineSpan) }) {
                    HistoryRail(app, resume, fromServer = true)
                }
            }
            if (home) {
                item(key = "shortcuts", span = { GridItemSpan(maxLineSpan) }) {
                    if (app.needsLogin(server)) {
                        com.yfuse.core.designsystem.OverlayActionRow(
                            label = "管理服务器授权",
                            description = "打开服务器页面以检查授权或重新登录。",
                            onClick = { app.navigate(DesktopTab.Servers) },
                        )
                    } else {
                        LibraryShortcuts(app, server)
                    }
                }
            }
            if (hasShelves) {
                sections.forEach { section ->
                    item(key = "shelf:" + section.id, span = { GridItemSpan(maxLineSpan) }) { LibraryShelf(app, section) }
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    com.yfuse.core.designsystem.GlassActionPill("全部最近入库", {
                        app.library.open(Shelf("最近入库", ShelfKind.Recent))
                    })
                }
                return@LazyVerticalGrid
            }
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SectionHeader("最近入库")
                    if (server == null) {
                        Button(onClick = { app.navigate(DesktopTab.Servers) }) { Text("连接媒体服务器") }
                    } else if (!app.loading && app.items.isEmpty()) {
                        Text("暂无可显示的作品", color = LocalPalette.current.sub)
                    }
                    if (app.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
            items(app.items, key = { it.key }) { item ->
                LibraryPoster(app, item)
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
