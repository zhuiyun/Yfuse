package com.yfuse.desktop

import androidx.compose.foundation.HorizontalScrollbar
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.yfuse.core.data.HomeShelfLayout
import com.yfuse.core.designsystem.*
import com.yfuse.feature.home.HomeShelfEditorSheet
import com.yfuse.feature.home.HomeShelfOption
import com.yfuse.feature.servers.SERVER_LARGE_TEXT_SCALE
import com.yfuse.feature.servers.serverPageInset
import com.yfuse.feature.widgets.WidgetPageHeader
import com.yfuse.feature.widgets.widgetHomeHorizontalPadding

@Composable
internal fun desktopServerRows() = LocalAccessibilityOptions.current.largeText ||
    LocalDensity.current.fontScale >= SERVER_LARGE_TEXT_SCALE

@Composable
internal fun desktopPageInset(tab: DesktopTab, width: Dp, wide: Boolean): Dp = when (tab) {
    DesktopTab.Servers -> serverPageInset(width, desktopServerRows(), Dimens.pageHorizontal)
    DesktopTab.Home -> widgetHomeHorizontalPadding(width)
    else -> if (wide) Dimens.pageHorizontal else 0.dp
}

private val pages = linkedMapOf("all" to "我的首页", "films" to "电影", "shows" to "剧集")
private val shelves = linkedMapOf("resume" to "继续观看", "favorites" to "我的收藏", "later" to "想看", "recent" to "最近入库")

@Composable
internal fun DesktopShowcase(
    app: DesktopController,
    feature: @Composable (List<DesktopMediaItem>) -> Unit,
    empty: @Composable () -> Unit,
) {
    val data = app.data
    val home = app.tab == DesktopTab.Home
    val page = data.homePage.takeIf { it in pages } ?: "all"
    val layout = HomeShelfLayout(data.homeShelfOrder, data.hiddenHomeShelves)
    val ids = shelves.keys.toList()
    var editing by remember { mutableStateOf(false) }
    var choosing by remember { mutableStateOf(false) }
    fun save(layout: HomeShelfLayout) {
        app.change { it.copy(homeShelfOrder = layout.order, hiddenHomeShelves = layout.hidden) }
    }
    val rails = remember(data, app.items, home, page) {
        val latest = app.items
        val hidden = data.servers.excludedFromAggregation()
        if (home) {
            val entries = mapOf(
                "resume" to data.recent().filterNot { it.completed }.map { it.item() },
                "favorites" to data.favorites, "later" to data.watchlist, "recent" to latest,
            )
            layout.visible(ids).map { id ->
                shelves.getValue(id) to entries.getValue(id).filter { media ->
                    if (media.serverId in hidden) return@filter false
                    when (page) {
                        "films" -> !media.isSeries && !media.isEpisode
                        "shows" -> media.isSeries || media.isEpisode
                        else -> true
                    }
                }.distinctBy { it.key }
            }
        } else {
            val pool = (latest + data.favorites + data.watchlist).filterNot { it.serverId in hidden }.distinctBy { it.key }
            listOf("电影" to pool.filterNot { it.isSeries || it.isEpisode }, "剧集" to pool.filter { it.isSeries || it.isEpisode })
        }
    }
    if (choosing) {
        GlassDialog(onDismiss = { choosing = false }) {
            OverlayHeader(title = "切换页面", onClose = { choosing = false })
            pages.forEach { (key, name) ->
                OverlayOptionRow(label = name, selected = key == page, onClick = {
                    app.change { it.copy(homePage = key) }
                    choosing = false
                })
            }
        }
    }
    if (editing) {
        HomeShelfEditorSheet(
            options = layout.arranged(ids).map { HomeShelfOption(it, shelves.getValue(it)) },
            hidden = layout.hidden,
            onMove = { id, to -> save(layout.moved(ids, id, to)) },
            onToggle = { id, visible -> save(layout.withVisible(id, visible)) },
            onReset = { save(HomeShelfLayout()) },
            onDismiss = { editing = false },
        )
    }
    Column(Modifier.fillMaxSize()) {
        if (home) {
            WidgetPageHeader(pages.getValue(page), true, { choosing = true }, { editing = true })
        }
        if (rails.isEmpty()) {
            PageHint(title = "没有显示的栏目", text = "在首页编辑中打开想看的栏目。", icon = AppIcons.TabHome,
                modifier = Modifier.fillMaxSize(), actionLabel = "编辑首页", onAction = { editing = true })
        } else if (rails.all { it.second.isEmpty() }) {
            empty()
        } else {
            val slides = remember(rails) { rails.flatMap { it.second }.filter { it.hasBackdrop }.distinctBy { it.key }.take(6) }
            key(page) {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    if (app.showFeature && slides.isNotEmpty()) item { feature(slides) }
                    rails.filter { it.second.isNotEmpty() }.forEach { (title, media) ->
                        item(key = title) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                SectionHeader(title)
                                val row = rememberLazyListState()
                                LazyRow(state = row, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    items(media, key = { it.key }) { entry ->
                                        Box(Modifier.width(app.posterRailWidth)) { LibraryPoster(app, entry) }
                                    }
                                }
                                HorizontalScrollbar(rememberScrollbarAdapter(row), Modifier.fillMaxWidth().height(9.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}
