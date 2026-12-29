package com.yfuse.windows

import com.yfuse.desktop.DesktopDetail
import com.yfuse.core.designsystem.FailedImagePlaceholder
import com.yfuse.core.designsystem.PlayerSurfaceColors
import androidx.compose.foundation.Image
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import com.yfuse.core.designsystem.GlassSearchField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.runtime.CompositionLocalProvider
import com.yfuse.app.LocalWideWindow
import com.yfuse.core.designsystem.AppBackdrop
import com.yfuse.core.designsystem.LocalAccentColors
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.YfuseTheme
import com.yfuse.core.designsystem.backdropSource
import com.yfuse.core.designsystem.rememberBackdropState
import com.yfuse.core.designsystem.resolveDark
import com.yfuse.core.designsystem.useDualPaneLayout
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.yfuse.core.designsystem.AppIcons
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
        check(System.getProperty("os.name").startsWith("Windows") || System.getenv("YFUSE_WINDOWS_SMOKE") == "1")
        val scope = rememberCoroutineScope()
        val fixture = System.getenv("YFUSE_WINDOWS_SMOKE")
        val app = remember { WinController(scope, fixture != null) }
        var closing by remember { mutableStateOf(false) }
        val mark = remember { loadBrandMark() }
        Window(
            icon = remember(mark) { BitmapPainter(mark) },
            onPreviewKeyEvent = { event ->
                if (event.type == KeyEventType.KeyDown) {
                    when {
                        event.key == Key.Escape && app.detail != null -> {
                            app.show(null)
                            true
                        }
                        event.key == Key.Escape && (app.previous.isNotEmpty() || (app.tab == Tab.Library && app.library.destination != null)) -> {
                            app.back()
                            true
                        }
                        (event.key == Key.K && (event.nativeKeyEvent as? java.awt.event.KeyEvent)?.let { it.isControlDown || it.isMetaDown } == true) -> {
                            app.navigate(Tab.Search)
                            true
                        }
                        (event.key == Key.R && (event.nativeKeyEvent as? java.awt.event.KeyEvent)?.let { it.isControlDown || it.isMetaDown } == true) -> {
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
            state = rememberWindowState(width = 1190.dp, height = 788.dp),
            title = "Yfuse · ${WinBuildConfig.VERSION_NAME}",
        ) {
            LaunchedEffect(Unit) { window.minimumSize = java.awt.Dimension(900, 630) }
            LaunchedEffect(Unit) {
                app.start()
                if (fixture != null) {
                    check(app.ready)
                    withFrameNanos { }
                    app.smokePages()
                    println("YFUSE_WINDOWS_UI_SMOKE_OK")
                    check(app.shutdown())
                    exitApplication()
                }
            }
            DesktopHome(app, mark)
        }
    }

@Composable
internal fun DesktopHome(app: WinController, mark: ImageBitmap) {
    YfuseTheme(
        dark = app.themeMode.resolveDark(isSystemInDarkTheme()),
        accessibility = if (app.playing) app.accessibility.copy(reduceMotion = true) else app.accessibility,
        particleActive = !app.playing,
        motionTheme = com.yfuse.core.designsystem.MotionTheme.entries.firstOrNull { it.name == app.data.appearance.motionTheme }
            ?: com.yfuse.core.designsystem.MotionTheme.Classic,
        glassStyle = app.glassStyle,
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val contentWidth = maxWidth.coerceAtMost(1440.dp)
            val wide = useDualPaneLayout(maxWidth, maxHeight)
            val backdrop = rememberBackdropState()
            CompositionLocalProvider(
                LocalWideWindow provides wide,
                androidx.compose.material3.LocalContentColor provides LocalPalette.current.text,
            ) {
                val split = wide && (maxWidth >= 1040.dp || androidx.compose.ui.platform.LocalDensity.current.fontScale < 1.25f)
                val sideDetail = split && app.tab !in settingsPages && app.detail != null
                AppBackdrop(Modifier.fillMaxSize().backdropSource(backdrop), imageUri = app.data.appearance.wallpaper) {
                    Column(
                        Modifier.align(Alignment.TopCenter).widthIn(max = 1440.dp).fillMaxSize()
                            .padding(
                                horizontal = if (app.tab in settingsPages) 0.dp else
                                    com.yfuse.desktop.desktopPageInset(app.tab, contentWidth, wide),
                                vertical = 10.dp,
                            )
                            .padding(bottom = com.yfuse.app.dockHeight() + 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        val settings = app.tab in settingsPages
                        if (app.savingError) {
                            Row(
                                Modifier.fillMaxWidth().glass(16).padding(horizontal = 14.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                StatusBadgePill("保存异常", com.yfuse.core.designsystem.Brand.Danger)
                                Text("保存失败，请检查 Windows 凭据和磁盘权限。", Modifier.weight(1f), color = colors.error, fontSize = 13.sp)
                                TextButton(onClick = app::retrySave) { Text("重新保存") }
                            }
                        }
                        when {
                            app.problem != null -> Box(Modifier.fillMaxWidth().glass(16).padding(16.dp)) {
                                Text(app.problem.orEmpty(), color = colors.error)
                            }
                            !app.ready -> LinearProgressIndicator(Modifier.fillMaxWidth())
                            settings -> PersonalCenter(app)
                            else -> com.yfuse.desktop.DesktopBrowser(
                                app, split, sideDetail,
                                header = { page, divided -> PageHeader(app, mark, page, divided) },
                                content = { page ->
                                    when (page) {
                                        Tab.Home, Tab.Discover -> Showcase(app)
                                        Tab.History -> Watching(app)
                                        Tab.Servers -> com.yfuse.desktop.DesktopServerCatalog(app)
                                        else -> error("Unhandled page: $page")
                                    }
                                },
                                detail = { DesktopDetail(app, it, inline = true) },
                            )
                        }
                    }
                }
                Box(Modifier.align(Alignment.BottomCenter)) { NavigationDock(app, backdrop) }
                if (!sideDetail) app.detail?.let { key(it.key) { DesktopDetail(app, it) } }
            }
        }
    }
}

@Composable
internal fun Poster(
    app: WinController,
    item: WinMediaItem,
    modifier: Modifier,
    artwork: Artwork = Artwork.Poster,
    contentScale: ContentScale = ContentScale.Crop,
    radius: Int = 12,
    category: Boolean = false,
) {
    val server = app.data.servers.find { it.id == item.serverId }
    key(server?.id, server?.baseUrl, server?.accessToken, item.imageId, artwork) {
        val bitmap by produceState<ImageBitmap?>(null) {
            if (server != null && server.accessToken.isNotBlank()) {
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
        val fill = when {
            category -> LocalPalette.current.reducedFill.control
            artwork == Artwork.Poster -> Color.Transparent
            else -> panel
        }
        Box(clipMod.background(fill), contentAlignment = Alignment.Center) {
            val image = bitmap
            val imgAlpha by androidx.compose.animation.core.animateFloatAsState(
                if (image != null) 1f else 0f,
                androidx.compose.animation.core.tween(if (app.accessibility.reduceMotion) 90 else 200),
            )
            if (image != null && artwork == Artwork.Feature) {
                com.yfuse.desktop.DesktopFeatureArtwork(
                    image, item.title, contentScale, Modifier.fillMaxSize().graphicsLayer { alpha = imgAlpha },
                )
            } else if (image != null) {
                Image(
                    image,
                    item.title,
                    Modifier.fillMaxSize().graphicsLayer { alpha = imgAlpha },
                    contentScale = contentScale,
                )
            } else if (artwork == Artwork.Poster || category) {
                FailedImagePlaceholder(if (category) null else item.title)
            } else {
                val position = when (artwork) {
                    Artwork.Feature -> Alignment.CenterEnd
                    Artwork.Card -> Alignment.TopEnd
                    Artwork.Poster -> Alignment.Center
                }
                Box(
                    Modifier.fillMaxSize().background(
                        Brush.linearGradient(listOf(colors.primaryContainer, panel)),
                    )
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

internal fun WinHistoryEntry.label() =
    when {
        completed -> "重播"
        progressPercent > 0 -> "续播 ${progressPercent.toInt()}%"
        else -> "播放"
    }

@Composable
internal fun Progress(entry: WinHistoryEntry) {
    CinemaProgressBar(progress = (entry.progressPercent / 100).toFloat().coerceIn(0f, 1f))
}

@Composable
internal fun History(app: WinController) {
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
