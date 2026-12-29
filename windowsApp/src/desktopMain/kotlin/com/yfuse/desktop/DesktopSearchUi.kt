package com.yfuse.desktop

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.*
import com.yfuse.feature.search.RecentSearches
import com.yfuse.feature.search.SearchField
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive

/** Queries are local to this desktop session. Nothing is added to the synced media database. */
internal class DesktopSearchHistory {
    var terms by mutableStateOf(emptyList<String>())
        private set

    var requestedGenre by mutableStateOf<String?>(null)
        private set

    fun requestGenre(genre: String) {
        requestedGenre = genre.trim().takeIf { it.isNotEmpty() }
    }

    fun consumeGenre() { requestedGenre = null }

    fun record(text: String) {
        val term = text.trim().takeIf { it.isNotEmpty() } ?: return
        terms = (listOf(term) + terms.filterNot { it.equals(term, ignoreCase = true) }).take(12)
    }

    fun forget(term: String) { terms = terms - term }
    fun clear() { terms = emptyList() }
}

private enum class SearchMedia(val label: String, val types: String) {
    All("全部", "Movie,Series"), Movies("电影", "Movie"), Series("剧集", "Series"),
}

private val suggestions = listOf("沙丘", "科幻", "悬疑", "动画", "纪录片")

/** Remote search is scoped to this page. It must never replace the library feed or its categories. */
@Composable
internal fun DesktopSearchPane(app: DesktopController) {
    val server = app.data.active?.takeIf { it.accessToken.isNotBlank() }
    key(server?.id, server?.baseUrl, server?.userId, server?.accessToken) {
        SearchContent(app, server)
    }
}

@Composable
private fun SearchContent(app: DesktopController, server: DesktopServerConfig?) {
    val history = app.recentSearches
    var source by remember { mutableStateOf<String?>(null) }
    var sourceDialog by remember { mutableStateOf(false) }
    val all = app.data.servers
    val options = all.searchScope(source)
    if (sourceDialog) {
        GlassDialog(onDismiss = { sourceDialog = false }) {
            OverlayHeader("搜索范围", onClose = { sourceDialog = false })
            OverlayOptionRow("全部服务器", source == null, { source = null; sourceDialog = false },
                description = "仅搜索已连接且启用聚合的服务器。")
            for (entry in all) {
                OverlayOptionRow(entry.name, source == entry.id, { source = entry.id; sourceDialog = false },
                    description = app.accessFor(entry).label)
            }
        }
    }
    var genre by remember { mutableStateOf<String?>(null) }
    var input by remember { mutableStateOf("") }
    var submitted by remember { mutableStateOf("") }
    var revision by remember { mutableIntStateOf(0) }
    var filter by remember { mutableStateOf(SearchMedia.All) }
    var busy by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val query = input.trim()
    fun edit(value: String) {
        input = value
        if (genre != value.trim()) genre = null
        if (value.trim() != submitted) {
            submitted = ""
            filter = SearchMedia.All
            busy = false
        }
    }
    fun submit(value: String) {
        val text = value.trim()
        if (text.isBlank() || (busy && text == submitted)) return
        input = text
        submitted = text
        history.record(text)
        revision++
    }
    LaunchedEffect(history.requestedGenre) {
        history.requestedGenre?.let {
            genre = it
            source = server?.id
            submit(it)
            history.consumeGenre()
        }
    }
    Column(
        Modifier.widthIn(max = 876.dp).fillMaxSize()
            .semantics { heading(); contentDescription = DesktopTab.Search.label },
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (app.previous.isNotEmpty()) IconButton(onClick = app::back) { Icon(AppIcons.ChevronLeft, "返回") }
            Box(Modifier.weight(1f)) {
                SearchField(
                    query = input, onQueryChange = ::edit, onSubmit = { submit(input) }, onClear = { edit("") },
                    focusRequester = focus, loading = busy, label = "搜索电影、剧集和个人片单",
                )
            }
            if (all.size > 1 || all.any { it.aggregateEnabled == false } || source != null) {
                GlassToolbarIconButton(AppIcons.Filter, "搜索范围", { sourceDialog = true },
                    badge = if (source == null) 0 else 1)
            }
            if (query.isNotEmpty()) {
                TextButton(onClick = { submit(input) }, enabled = !busy) { Text("搜索") }
            }
        }
        if (query.isEmpty()) {
            RecentSearches(
                title = if (history.terms.isEmpty()) "试试搜索" else "搜索记录",
                terms = history.terms.ifEmpty { suggestions },
                canEdit = history.terms.isNotEmpty(), onSelect = ::submit,
                onForget = history::forget, onClearAll = history::clear,
            )
        } else {
            Row(Modifier.fillMaxWidth().padding(horizontal = Dimens.pageHorizontal), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (submitted.isEmpty()) "本机匹配" else "搜索结果", Modifier.weight(1f),
                    style = AppTypography.section.strong,
                )
                SettingSegmentControl(SearchMedia.entries.map { it.label }, filter.ordinal, expanded = false) {
                    filter = SearchMedia.entries[it]
                }
            }
            val eligible = options.filter { it.accessToken.isNotBlank() && !app.needsLogin(it) }
            key(query, submitted, revision, filter, source, eligible.map { it.copy(movies = null, series = null) }) {
                SearchResults(app, eligible, source, query, submitted.isNotEmpty(), filter, genre,
                    chooseSource = { sourceDialog = true }) { busy = it }
            }
        }
    }
}

internal fun List<DesktopServerConfig>.searchScope(selected: String?): List<DesktopServerConfig> =
    filter { if (selected != null) it.id == selected else it.aggregateEnabled != false }

private data class SearchPage(
    val items: List<DesktopMediaItem> = emptyList(),
    val loaded: Int = 0,
    val total: Int = Int.MAX_VALUE,
    val failure: String? = null,
)

@Composable
private fun SearchResults(
    app: DesktopController, eligible: List<DesktopServerConfig>, selected: String?, query: String, submitted: Boolean,
    filter: SearchMedia, genre: String?, chooseSource: () -> Unit, progress: (Boolean) -> Unit,
) {
    val local = remember(app.data, app.items, query, filter, genre, selected) {
        val hidden = app.data.servers.excludedFromAggregation()
        (app.data.history.map { it.item() } + app.data.watchlist + app.data.favorites + app.items)
            .filter { if (selected == null) it.serverId !in hidden else it.serverId == selected }
            .filter { if (genre == null) it.title.contains(query, ignoreCase = true) else genre in it.genres }
            .filter { filter == SearchMedia.All || if (filter == SearchMedia.Series) it.isSeries || it.isEpisode else it.type == "Movie" }
    }
    val remote = eligible.takeIf { submitted }.orEmpty()
    var pages by remember { mutableStateOf(emptyMap<String, SearchPage>()) }
    var request by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(remote.isNotEmpty()) }
    val grid = rememberLazyGridState()
    LaunchedEffect(request) {
        loading = remote.isNotEmpty()
        progress(loading)
        if (!loading) return@LaunchedEffect
        val permits = Semaphore(3)
        val retrying = pages.values.any { it.failure != null }
        try {
            coroutineScope {
                remote.mapNotNull { server ->
                    val prior = pages[server.id] ?: SearchPage()
                    if (prior.loaded >= prior.total || (retrying && prior.failure == null)) return@mapNotNull null
                    async {
                        val next = try {
                            val page = permits.withPermit {
                                app.emby.browse(server, if (genre == null) query else "", start = prior.loaded,
                                    type = filter.types, criteria = ShelfQuery(genre = genre))
                            }
                            val loaded = prior.loaded + page.items.size
                            SearchPage(prior.items + page.items, loaded, if (page.items.isEmpty()) loaded else page.total)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            prior.copy(failure = server.name + " · " + e.libraryMessage())
                        }
                        ensureActive()
                        pages = pages + (server.id to next)
                    }
                }.awaitAll()
            }
        } finally {
            loading = false
            if (isActive) progress(false)
        }
    }
    val results = remember(pages, local) {
        (remote.flatMap { pages[it.id]?.items.orEmpty() } + local).distinctBy { it.key }
    }
    val failure = pages.values.mapNotNull { it.failure }.joinToString("，").ifBlank { null }
    val loaded = pages.values.sumOf { it.loaded.toLong() }
    val total = pages.values.sumOf { it.total.toLong() }
    // Resolve the rows together. Lazy measurement must not see a later loading flag
    // paired with the previous frame's empty result list.
    val waiting = loading
    if (results.isEmpty() && waiting && failure == null) {
        PageHint(
            title = "正在搜索", text = "正在读取服务器结果…", icon = AppIcons.Search,
            modifier = Modifier.fillMaxSize().padding(horizontal = Dimens.pageHorizontal),
        )
        return
    }
    Box(Modifier.fillMaxSize().padding(horizontal = Dimens.pageHorizontal)) {
        LazyVerticalGrid(
            columns = GridCells.Adaptive(app.gridPosterWidth()),
            modifier = Modifier.fillMaxSize(), state = grid,
            contentPadding = PaddingValues(end = 12.dp, bottom = 18.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(if (app.posterNames) 12.dp else 20.dp),
        ) {
            if (submitted && remote.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                val missing = app.data.servers.isEmpty()
                val noTargets = !missing && app.data.servers.searchScope(selected).isEmpty()
                OverlayActionRow(
                    label = if (noTargets) "搜索范围" else if (missing) "添加服务器" else "管理服务器授权",
                    description = when {
                        noTargets && selected != null -> "筛选的服务器已移除，请重置筛选"
                        noTargets -> "所有服务器均已禁用聚合，请指定服务器搜索"
                        else -> "连接后可搜索完整媒体库。"
                    },
                    onClick = { if (noTargets) chooseSource() else app.navigate(DesktopTab.Servers, add = missing) },
                )
            }
            if (results.isEmpty() && !waiting && failure == null) item(span = { GridItemSpan(maxLineSpan) }) {
                PageHint(
                    title = if (submitted) "没有找到相关作品" else "暂无本地结果",
                    text = if (!submitted && eligible.isNotEmpty()) "按回车搜索服务器。" else "换个关键词或切换分类试试。",
                    icon = AppIcons.Search, modifier = Modifier.fillMaxWidth().padding(top = 28.dp),
                )
            }
            items(results, key = { it.key }) { LibraryPoster(app, it) }
            if (failure != null) item(span = { GridItemSpan(maxLineSpan) }) {
                OverlayActionRow(label = "重试搜索", description = failure.orEmpty(), onClick = { if (!loading) request++ })
            } else if (!waiting && loaded < total) item(span = { GridItemSpan(maxLineSpan) }) {
                TextButton(onClick = { request++ }) { Text("加载更多 · 已显示 $loaded / $total") }
            }
        }
        VerticalScrollbar(rememberScrollbarAdapter(grid), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
    }
}
