package com.yfuse.desktop

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.*
import com.yfuse.core.model.MediaContainer
import com.yfuse.core.model.MediaContainerKind
import com.yfuse.core.model.MediaItem
import com.yfuse.feature.library.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive

private fun DesktopMediaItem.gridItem() = MediaItem(
    id = id, title = title, type = type, subtitle = null,
    posterItemId = imageId, posterTag = null, backdropItemId = null, backdropTag = null,
    playedPercentage = playedPercentage,
    resumePositionTicks = positionMs.coerceIn(0, Long.MAX_VALUE / 10_000L) * 10_000L,
    year = year, runtimeMinutes = (durationMs / 60_000L).toInt(), communityRating = rating,
    played = played, unplayedCount = unplayed,
)

@Composable
internal fun ShelfGrid(app: DesktopController, server: DesktopServerConfig, shelf: Shelf) {
    var query by remember { mutableStateOf(ShelfQuery()) }
    val grid = rememberLazyGridState()
    val local = when (shelf.kind) {
        ShelfKind.Favorites -> app.data.favorites
        ShelfKind.Later -> app.data.watchlist
        else -> null
    }?.filter { it.serverId == server.id }
    var media by remember(query) { mutableStateOf(emptyList<DesktopMediaItem>()) }
    var total by remember(query) { mutableIntStateOf(0) }
    var offset by remember(query) { mutableIntStateOf(0) }
    var loaded by remember(query) { mutableIntStateOf(0) }
    var loading by remember(query) { mutableStateOf(local == null) }
    var retry by remember { mutableIntStateOf(0) }
    var error by remember(query) { mutableStateOf<String?>(null) }
    LaunchedEffect(query, offset, retry) {
        if (local != null) return@LaunchedEffect
        loading = true
        error = null
        try {
            if (offset == 0) grid.scrollToItem(0)
            val page = app.emby.shelfPage(server, shelf, offset, query)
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

    var options by remember { mutableStateOf(false) }
    var sort by remember { mutableStateOf(false) }
    var pick by remember { mutableStateOf(false) }
    var genres by remember { mutableStateOf(emptyList<String>()) }
    var tags by remember { mutableStateOf(emptyList<String>()) }
    var genreError by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    var genreLoading by remember { mutableStateOf(false) }
    if (options && shelf.kind == ShelfKind.Library) {
        LaunchedEffect(attempt) {
            genreError = null
            genreLoading = true
            try {
                genres = app.emby.genres(server, shelf.id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                genreError = e.libraryMessage()
            } finally {
                genreLoading = false
            }
        }
        LaunchedEffect(attempt) {
            tags = try {
                app.emby.tags(server, shelf.id)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Tags are optional. A server without them still has its own genre list.
                emptyList()
            }
        }
    }
    val results = (local ?: media).map(app.library::withPlayed)
        .filterNot { query.unplayedOnly && it.played }
    val directory = shelf.kind == ShelfKind.Playlists
    val sortable = shelf.kind == ShelfKind.Library || shelf.kind == ShelfKind.Recent
    val state = GridState(
        loading = loading && offset == 0, totalCount = local?.size ?: total, error = error, sortable = sortable,
        items = remember(results) { if (directory) emptyList() else results.map { it.gridItem() } },
        containers = remember(results) {
            if (directory) results.map { MediaContainer(it.id, it.title, MediaContainerKind.Playlist, server.id) } else emptyList()
        },
        directoryKind = MediaContainerKind.Playlist.takeIf { directory },
        containerKind = MediaContainerKind.Playlist.takeIf { shelf.kind == ShelfKind.Playlist },
        sort = query.sort, genre = query.genre, genres = genres, tags = tags, tag = query.tag,
        genresLoading = genreLoading, genreLoadError = genreError,
        resolutionFilterable = sortable, resolution = query.resolution, unplayedOnly = query.unplayedOnly,
    )
    var requested by remember { mutableStateOf<Int?>(null) }
    BoxWithConstraints(Modifier.fillMaxSize().testTag("library-grid")) {
        val minimum = app.gridPosterWidth()
        val available = (maxWidth - 14.dp).value
        val adaptive = adaptiveGridColumns(available, minimum.value, 10f)
        val defaults = if (maxWidth in 300.dp..599.dp && minimum == MediaSizing.posterGridMinimumWidth) 3 else null
        val readable = 60f * (minimum / MediaSizing.posterGridMinimumWidth)
        val explicit = clampedGridColumns(requested ?: defaults, available, minimum.value, readable, 10f)
        val columns = explicit ?: adaptive
        val cap = clampedGridColumns(Int.MAX_VALUE, available, minimum.value, readable, 10f) ?: adaptive
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            LibraryGridHeader(
                shelf.title, state, hasOptions = sortable || results.isNotEmpty(), filterCount = query.filterCount,
                pending = loading && offset == 0, onBack = { app.show(null); app.library.back() },
                onPick = { pick = true }, onSort = { sort = true }, onOptions = { options = true },
            )
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            error?.let { OverlayActionRow("重试", { retry++ }, description = it) }
            if (!loading && error == null && results.isEmpty()) {
                val filtered = query.filterCount > 0
                PageHint(
                    title = "这个分类下没有内容", text = if (!filtered) "可返回媒体库浏览其他分类。" else "试试其他分类。",
                    icon = AppIcons.TabLibrary, modifier = Modifier.fillMaxWidth(),
                    actionLabel = if (!filtered) "返回媒体库" else "清除筛选",
                    onAction = { if (filtered) query = ShelfQuery(query.sort) else app.library.back() },
                )
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(columns), state = grid,
                    contentPadding = PaddingValues(end = 14.dp, bottom = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(if (app.posterNames) 12.dp else 20.dp),
                ) {
                    // Membership is ordered. A playlist may contain the same movie more than once.
                    itemsIndexed(results, key = { index, item -> "$index:${item.key}" }) { _, item ->
                        if (directory) {
                            LibraryPoster(app, item, showRating = false) {
                                app.library.open(Shelf(item.title, ShelfKind.Playlist, item.id))
                            }
                        } else {
                            LibraryPoster(app, item, showRating = explicit?.let(::gridShowsRating) ?: true)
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
        if (sort) {
            LibraryGridSortDialog(query.sort, { query = query.copy(sort = it); sort = false }, { sort = false })
        }
        if (options) {
            LibraryGridOptionsDialog(
                state, columns, GRID_MIN_COLUMNS..cap, { requested = (columns + it).coerceIn(GRID_MIN_COLUMNS, cap) },
                onIntent = { intent ->
                    when (intent) {
                        is GridIntent.SetSort -> query = query.copy(sort = intent.sort)
                        is GridIntent.SetGenre -> query = query.copy(genre = intent.genre, tag = null)
                        is GridIntent.SetTag -> query = query.copy(tag = intent.tag, genre = null)
                        is GridIntent.SetResolution -> query = query.copy(resolution = intent.resolution)
                        is GridIntent.SetUnplayedOnly -> query = query.copy(unplayedOnly = intent.value)
                        GridIntent.RetryGenres -> attempt++
                        else -> Unit
                    }
                },
                onDismiss = { options = false },
            )
        }
        if (pick && state.items.isNotEmpty()) {
            val byId = remember(results) { results.associateBy { it.id } }
            RandomPickSheet(
                items = state.items, speed = app.pickPlaybackSpeed(),
                onOpen = { byId[it.id]?.let(app::show) },
                onPlay = { byId[it.id]?.let { item -> if (app.ycore.loaded && !app.playing) app.play(item) else app.show(item) } },
                onDismiss = { pick = false },
                poster = { mediaItem, _, modifier ->
                    byId[mediaItem.id]?.let { PickArtwork(app, it, modifier.clip(AppShapes.card).background(posterPlaceholderBrush())) }
                },
            )
        }
    }
}
