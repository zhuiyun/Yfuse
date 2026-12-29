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
            key(query, submitted, revision, filter) {
                SearchResults(app, server, query, submitted.isNotEmpty(), filter, genre) { busy = it }
            }
        }
    }
}

@Composable
private fun SearchResults(
    app: DesktopController, server: DesktopServerConfig?, query: String, submitted: Boolean,
    filter: SearchMedia, genre: String?, progress: (Boolean) -> Unit,
) {
    val local = remember(app.data, app.items, query, filter, genre) {
        (app.data.history.map { it.item() } + app.data.watchlist + app.data.favorites + app.items)
            .filter { if (genre == null) it.title.contains(query, ignoreCase = true) else genre in it.genres }
            .filter { filter == SearchMedia.All || if (filter == SearchMedia.Series) it.isSeries || it.isEpisode else it.type == "Movie" }
    }
    val remote = server?.takeIf { submitted && !app.needsLogin(it) }
    var media by remember { mutableStateOf(emptyList<DesktopMediaItem>()) }
    var total by remember { mutableIntStateOf(0) }
    var start by remember { mutableIntStateOf(0) }
    var loaded by remember { mutableIntStateOf(0) }
    var retry by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(remote != null) }
    var failure by remember { mutableStateOf<String?>(null) }
    val grid = rememberLazyGridState()
    LaunchedEffect(remote != null, start, retry) {
        loading = remote != null
        failure = null
        progress(loading)
        if (remote == null) return@LaunchedEffect
        try {
            val page = app.emby.browse(remote, if (genre == null) query else "", start = start, type = filter.types,
                criteria = ShelfQuery(genre = genre))
            ensureActive()
            media = if (start == 0) page.items else media + page.items
            loaded = start + page.items.size
            total = if (page.items.isEmpty()) loaded else page.total
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ensureActive()
            failure = e.libraryMessage()
        } finally {
            loading = false
            if (isActive) progress(false)
        }
    }
    val results = remember(media, local) { (media + local).distinctBy { it.key } }
    Box(Modifier.fillMaxSize().padding(horizontal = Dimens.pageHorizontal)) {
        LazyVerticalGrid(
            columns = GridCells.Adaptive(app.gridPosterWidth()),
            modifier = Modifier.fillMaxSize(), state = grid,
            contentPadding = PaddingValues(end = 12.dp, bottom = 18.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(if (app.posterNames) 12.dp else 20.dp),
        ) {
            if (submitted && remote == null) item(span = { GridItemSpan(maxLineSpan) }) {
                OverlayActionRow(
                    label = if (server == null) "添加服务器" else "管理服务器授权",
                    description = "连接后可搜索完整媒体库。",
                    onClick = { app.navigate(DesktopTab.Servers, add = server == null) },
                )
            }
            if (results.isEmpty() && !loading && failure == null) item(span = { GridItemSpan(maxLineSpan) }) {
                PageHint(
                    title = if (submitted) "没有找到相关作品" else "暂无本地结果",
                    text = if (!submitted && server != null) "按回车搜索服务器。" else "换个关键词或切换分类试试。",
                    icon = AppIcons.Search, modifier = Modifier.fillMaxWidth().padding(top = 28.dp),
                )
            }
            items(results, key = { it.key }) { LibraryPoster(app, it) }
            if (failure != null) item(span = { GridItemSpan(maxLineSpan) }) {
                OverlayActionRow(label = "重试搜索", description = failure.orEmpty(), onClick = { retry++ })
            } else if (!loading && loaded < total) item(span = { GridItemSpan(maxLineSpan) }) {
                TextButton(onClick = { start = loaded }) { Text("加载更多 · 已显示 $loaded / $total") }
            }
        }
        VerticalScrollbar(rememberScrollbarAdapter(grid), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
    }
}
