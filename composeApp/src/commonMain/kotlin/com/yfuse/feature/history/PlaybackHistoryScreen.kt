package com.yfuse.feature.history

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yfuse.app.floatingNavigationContentInset
import com.yfuse.app.systemNavigationContentInset
import com.yfuse.core.designsystem.ActionToast
import com.yfuse.core.designsystem.AppIcons
import com.yfuse.core.designsystem.AppShapes
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.Dimens
import com.yfuse.core.designsystem.HapticSignal
import com.yfuse.core.designsystem.LocalAccentColors
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.LocalRouteVisible
import com.yfuse.core.designsystem.MediaSharedElementKey
import com.yfuse.core.designsystem.PageHint
import com.yfuse.core.designsystem.ScrollToTopOnReselect
import com.yfuse.core.designsystem.StatusBarIconStyle
import com.yfuse.core.designsystem.motionItems
import com.yfuse.core.designsystem.pressable
import com.yfuse.core.designsystem.pressableTarget
import com.yfuse.core.designsystem.sharedMediaArtwork
import com.yfuse.core.designsystem.sharedMediaOnClick
import com.yfuse.core.model.MediaServerKind
import com.yfuse.core.network.EmbyImages
import com.yfuse.core.network.TmdbImages
import com.yfuse.feature.profile.SettingsPage
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import com.yfuse.core.designsystem.ThemeIcon as Icon
import com.yfuse.core.designsystem.ThemeText as Text

@Composable
fun PlaybackHistoryScreen(
    component: PlaybackHistoryComponent,
    rootTab: Boolean = false,
    contentEntries: (@Composable () -> Unit)? = null,
) {
    val personal by component.personal.state.collectAsState()
    val policy by component.personal.policy.collectAsState()
    val sessions by component.viewing.sessions.collectAsState()
    val servers by component.registry.data.collectAsState()
    val progressRevision by component.progressChanges.collectAsState()
    // Metadata enriches one card at a time. Reconcile deduplication only after the list settles,
    // so new provider aliases cannot remove or reshape rows halfway through a fling.
    val metadata by produceState(component.metadata.value, component) {
        combine(component.metadata, snapshotFlow { component.listState.isScrollInProgress }) { cache, scrolling ->
            cache to scrolling
        }.collectLatest { (cache, scrolling) ->
            if (!scrolling) {
                delay(120L)
                value = cache
            }
        }
    }
    val scopeToken = component.personal.scopeToken
    val rows =
        remember(personal.history, sessions, servers, policy, metadata, scopeToken, progressRevision) {
            val currentMetadata =
                metadata
                    .filterKeys { it.scopeToken == scopeToken }
                    .mapKeys { it.key.serverId to it.key.itemId }
            playbackHistoryRows(
                personal.history,
                sessions,
                servers.servers,
                policy,
                currentMetadata,
            ) { serverId, itemId ->
                component.progressForItem(serverId, itemId)
            }
        }
    val visible = LocalRouteVisible.current
    LaunchedEffect(component, scopeToken, rows, visible) {
        if (!visible) {
            component.updateVisibleRows(emptyList())
        } else {
            snapshotFlow {
                component.listState.layoutInfo.visibleItemsInfo
                    .mapNotNull { it.key as? String }
            }.distinctUntilChanged()
                .collect { keys -> component.updateVisibleRows(playbackHistoryLoadWindow(rows, keys)) }
        }
    }
    DisposableEffect(component) {
        onDispose { component.updateVisibleRows(emptyList()) }
    }
    var notice by remember { mutableStateOf<String?>(null) }
    var gridView by remember { mutableStateOf(false) }
    var editMode by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var activeFilter by remember { mutableStateOf(HistoryFilter.All) }
    LaunchedEffect(rows.isEmpty()) {
        if (rows.isEmpty()) {
            editMode = false
            confirmClear = false
        }
    }
    val filteredRows =
        remember(rows, searchQuery, activeFilter) {
            val needle = searchQuery.trim().lowercase()
            rows.filter { row ->
                val matchesFilter =
                    when (activeFilter) {
                        HistoryFilter.All -> true
                        HistoryFilter.InProgress -> !row.entry.completed && row.progress > 0f && row.progress < 0.98f
                        HistoryFilter.Movie ->
                            row.episodeLabel == null &&
                                !row.entry.media.mediaType
                                    .equals("tv", ignoreCase = true)
                        HistoryFilter.Series ->
                            row.episodeLabel != null ||
                                row.entry.media.mediaType
                                    .equals("tv", ignoreCase = true)
                    }
                val matchesQuery =
                    needle.isEmpty() ||
                        row.title.lowercase().contains(needle) ||
                        row.episodeLabel?.lowercase()?.contains(needle) == true ||
                        row.server
                            ?.serverName
                            ?.lowercase()
                            ?.contains(needle) == true
                matchesFilter && matchesQuery
            }
        }
    val grouped = remember(filteredRows) { groupHistoryRowsByRecency(filteredRows) }
    StatusBarIconStyle(darkIcons = !LocalPalette.current.isDark)
    if (rootTab) ScrollToTopOnReselect(component.listState)
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
        val gridColumns =
            when {
                maxWidth >= 840.dp -> 4
                maxWidth >= 600.dp -> 3
                else -> 2
            }
        var searchExpanded by remember { mutableStateOf(false) }
        val showSearchField = searchExpanded || searchQuery.isNotBlank()
        val subtitle =
            if (personal.profiles.size > 1) {
                "${personal.activeProfile.name} · ${rows.size} 部作品"
            } else {
                "${rows.size} 部作品 · 最近观看优先"
            }
        SettingsPage(
            title = "播放记录",
            subtitle = subtitle,
            onBack = component.onBack,
            state = component.listState,
            showBackButton = !rootTab,
            bottomContentInset = if (rootTab) floatingNavigationContentInset() else systemNavigationContentInset(),
            bottomBlur = rootTab,
            headerActions =
                if (rows.isNotEmpty()) {
                    {
                        val headerPalette = LocalPalette.current
                        val headerAccent = LocalAccentColors.current.accent
                        com.yfuse.core.designsystem.GlassToolbarIconButton(
                            icon = AppIcons.Search,
                            contentDescription = if (showSearchField) "收起搜索" else "搜索观看记录",
                            onClick = {
                                if (showSearchField) {
                                    searchQuery = ""
                                    searchExpanded = false
                                } else {
                                    searchExpanded = true
                                }
                            },
                            tint = if (showSearchField) headerAccent else headerPalette.text,
                            iconSize = 18.dp,
                        )
                        com.yfuse.core.designsystem.GlassToolbarIconButton(
                            icon = if (gridView) AppIcons.EpisodeList else AppIcons.Grid,
                            contentDescription = if (gridView) "切换为沉浸列表" else "切换为宫格视图",
                            onClick = { gridView = !gridView },
                            tint = headerPalette.text,
                            iconSize = 18.dp,
                        )
                        com.yfuse.core.designsystem.GlassToolbarIconButton(
                            icon = if (editMode) AppIcons.Check else AppIcons.Remove,
                            contentDescription = if (editMode) "完成管理" else "管理或删除播放记录",
                            onClick = {
                                editMode = !editMode
                                if (!editMode) confirmClear = false
                            },
                            tint = if (editMode) headerAccent else headerPalette.text,
                            iconSize = 18.dp,
                        )
                    }
                } else {
                    null
                },
        ) {
            if (contentEntries != null) item(key = "watching-entries") { contentEntries() }
            if (editMode && rows.isNotEmpty()) {
                item(key = "history-manage-bar") {
                    val barPalette = LocalPalette.current
                    val barAccent = LocalAccentColors.current.accent
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = Dimens.pageHorizontal)
                            .clip(AppShapes.thumb)
                            .background(
                                if (confirmClear) {
                                    barPalette.error.copy(alpha = if (barPalette.isDark) 0.18f else 0.10f)
                                } else {
                                    barPalette.text.copy(alpha = if (barPalette.isDark) 0.09f else 0.05f)
                                },
                            ).padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            if (confirmClear) "确认清空全部 ${rows.size} 条播放记录？" else "点击卡片按钮删除单条，或长按任意记录删除",
                            style = AppTypography.caption.medium,
                            color = if (confirmClear) barPalette.error else barPalette.sub,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (confirmClear) {
                            Text(
                                "取消",
                                style = AppTypography.caption.strong,
                                color = barPalette.sub,
                                modifier =
                                    Modifier
                                        .pressable(role = Role.Button, onClickLabel = "取消清空") {
                                            confirmClear = false
                                        }.padding(horizontal = 6.dp, vertical = 4.dp),
                            )
                            Text(
                                "确认清空",
                                style = AppTypography.caption.strong,
                                color = barPalette.error,
                                modifier =
                                    Modifier
                                        .clip(AppShapes.pill)
                                        .background(barPalette.error.copy(alpha = if (barPalette.isDark) 0.24f else 0.14f))
                                        .pressable(role = Role.Button, onClickLabel = "确认清空播放记录") {
                                            component.clearHistory()
                                            confirmClear = false
                                            editMode = false
                                            notice = "已清空全部播放记录"
                                        }.padding(horizontal = 10.dp, vertical = 4.dp),
                            )
                        } else {
                            Text(
                                "清空全部",
                                style = AppTypography.caption.strong,
                                color = barPalette.error,
                                modifier =
                                    Modifier
                                        .pressable(role = Role.Button, onClickLabel = "清空全部播放记录") {
                                            confirmClear = true
                                        }.padding(horizontal = 6.dp, vertical = 4.dp),
                            )
                            Text(
                                "完成",
                                style = AppTypography.caption.strong,
                                color = barAccent,
                                modifier =
                                    Modifier
                                        .pressable(role = Role.Button, onClickLabel = "退出管理模式") {
                                            editMode = false
                                        }.padding(horizontal = 6.dp, vertical = 4.dp),
                            )
                        }
                    }
                }
            }
            if (rows.isNotEmpty()) {
                item(key = "history-view-toggle") {
                    HistorySearchAndFilterBar(
                        query = searchQuery,
                        onQueryChange = { searchQuery = it },
                        searchVisible = showSearchField,
                        filter = activeFilter,
                        onFilterChange = { activeFilter = it },
                    )
                }
            }
            if (rows.isEmpty()) {
                item(key = "history-empty") {
                    Box(Modifier.fillMaxWidth().padding(vertical = 72.dp), contentAlignment = Alignment.Center) {
                        PageHint("还没有播放记录，观看影片后会显示在这里")
                    }
                }
            } else if (filteredRows.isEmpty()) {
                item(key = "history-filter-empty") {
                    Box(Modifier.fillMaxWidth().padding(vertical = 52.dp), contentAlignment = Alignment.Center) {
                        PageHint(
                            text = "没有符合筛选条件的播放记录",
                            actionLabel = "重置筛选",
                            onAction = {
                                searchQuery = ""
                                activeFilter = HistoryFilter.All
                            },
                        )
                    }
                }
            }
            grouped.forEach { (bucket, bucketRows) ->
                item(key = "history-bucket-${bucket.name}") {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = Dimens.pageHorizontal)
                            .padding(top = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            bucket.label,
                            style = AppTypography.section.strong,
                            color = LocalPalette.current.text,
                        )
                        Text(
                            "${bucketRows.size}",
                            style = AppTypography.caption.medium,
                            color = LocalPalette.current.sub,
                            modifier =
                                Modifier
                                    .clip(CircleShape)
                                    .background(
                                        LocalPalette.current.text.copy(
                                            alpha = if (LocalPalette.current.isDark) 0.10f else 0.06f,
                                        ),
                                    ).padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }
                if (gridView) {
                    val columns = gridColumns
                    val chunks = bucketRows.chunked(columns)
                    motionItems(
                        chunks,
                        key = { chunk -> "grid-${chunk.first().entry.identity}" },
                        contentType = { "history-grid-row" },
                    ) { chunk ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = Dimens.pageHorizontal),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            chunk.forEach { row ->
                                val key = component.metadataKey(row)
                                val rowMetadata =
                                    remember(component, key) {
                                        component.metadata
                                            .map { cache -> cache[key] to cache.containsKey(key) }
                                            .distinctUntilChanged()
                                    }
                                val loaded by rowMetadata.collectAsState(
                                    component.metadata.value.let { it[key] to it.containsKey(key) },
                                )
                                val enriched =
                                    remember(row, loaded) {
                                        row.copy(metadata = loaded.first, metadataLoaded = loaded.second)
                                    }
                                PlaybackHistoryGridTile(
                                    row = enriched,
                                    posterState = component.posterState(row),
                                    sharedKey = key?.let { MediaSharedElementKey(it.serverId, it.itemId) },
                                    editMode = editMode,
                                    onDelete = {
                                        if (component.removeRow(row)) {
                                            notice = "已删除「${row.title}」的播放记录"
                                        }
                                    },
                                    onOpen = {
                                        if (!component.open(row)) notice = "暂时无法打开详情，请先连接这条记录的来源服务器"
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            repeat((columns - chunk.size).coerceAtLeast(0)) {
                                Box(Modifier.weight(1f))
                            }
                        }
                    }
                } else {
                    motionItems(bucketRows, key = { it.entry.identity }, contentType = { "history-card" }) { row ->
                        val key = component.metadataKey(row)
                        val rowMetadata =
                            remember(component, key) {
                                component.metadata
                                    .map { cache -> cache[key] to cache.containsKey(key) }
                                    .distinctUntilChanged()
                            }
                        val loaded by rowMetadata.collectAsState(
                            component.metadata.value.let { it[key] to it.containsKey(key) },
                        )
                        val enriched =
                            remember(row, loaded) {
                                row.copy(metadata = loaded.first, metadataLoaded = loaded.second)
                            }
                        PlaybackHistoryRichRowCard(
                            row = enriched,
                            posterState = component.posterState(row),
                            sharedKey = key?.let { MediaSharedElementKey(it.serverId, it.itemId) },
                            editMode = editMode,
                            onContinue =
                                if (component.canContinue(row)) {
                                    (
                                        {
                                            if (!component.continuePlayback(row)) notice = "来源已变化，请重新打开影片"
                                        }
                                    )
                                } else {
                                    null
                                },
                            onDelete = {
                                if (component.removeRow(row)) {
                                    notice = "已删除「${row.title}」的播放记录"
                                }
                            },
                            onOpen = {
                                if (!component.open(row)) notice = "暂时无法打开详情，请先连接这条记录的来源服务器"
                            },
                        )
                    }
                }
            }
        }
        ActionToast(message = notice, onDismiss = { notice = null })
    }
}

@Composable
private fun PlaybackHistoryCard(
    row: PlaybackHistoryRow,
    posterState: PlaybackHistoryPosterState,
    onRetry: () -> Unit,
    sharedKey: MediaSharedElementKey?,
    onContinue: (() -> Unit)?,
    onOpen: () -> Unit,
) {
    val palette = LocalPalette.current
    val entry = row.entry
    val inset = 12.dp
    val posterShape = AppShapes.card.inset(inset)
    Row(
        Modifier
            .padding(horizontal = Dimens.pageHorizontal)
            .fillMaxWidth()
            .clip(AppShapes.card)
            .background(palette.card2)
            .border(Dimens.hairline, palette.border, AppShapes.card)
            .pressable(
                onClickLabel = "查看${row.title}的详情",
                focusShape = AppShapes.card,
                onClick = sharedMediaOnClick(sharedKey, posterShape, onOpen),
            ).padding(inset),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val urls = remember(row) { playbackHistoryPosterUrls(row) }
        // Clip the container before the placeholder or image is drawn, including its first frame.
        Box(
            Modifier
                .size(width = 72.dp, height = 108.dp)
                .sharedMediaArtwork(sharedKey, posterShape, urls)
                .clip(posterShape)
                .background(palette.card3),
            contentAlignment = Alignment.Center,
        ) {
            Icon(AppIcons.Play, null, tint = palette.sub2, modifier = Modifier.size(24.dp))
            PlaybackHistoryPoster(urls, posterState)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                row.title,
                style = AppTypography.body.strong,
                color = palette.text,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val metadata =
                listOfNotNull(
                    row.episodeLabel,
                    entry.media.year?.toString(),
                    row.server?.serverName,
                ).joinToString(" · ")
            if (metadata.isNotBlank()) {
                Text(
                    metadata,
                    style = AppTypography.caption.regular,
                    color = palette.sub2,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val failed = row.metadataLoaded && row.metadata?.complete != true
            Text(
                row.overview
                    ?: if (failed) {
                        "简介暂时无法加载，点此重试"
                    } else if (!row.metadataLoaded && row.server != null && !entry.media.serverItemId.isNullOrBlank()) {
                        "简介加载中…"
                    } else {
                        "暂无简介"
                    },
                style = AppTypography.caption.regular,
                color = palette.sub2,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = if (failed) Modifier.pressable(onClickLabel = "重新加载简介和海报", onClick = onRetry) else Modifier,
            )
            Text(
                if (entry.completed) {
                    "已看完"
                } else {
                    "看到 ${historyPositionLabel(entry.positionMs)}" +
                        if (row.durationMs > 0) " / ${historyPositionLabel(row.durationMs)}" else ""
                },
                style = AppTypography.caption.regular,
                color = palette.sub,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(3.dp)
                    .clip(AppShapes.track)
                    .background(palette.card3),
            ) {
                Box(Modifier.fillMaxWidth(row.progress).height(3.dp).background(LocalAccentColors.current.accent))
            }
            if (onContinue != null) {
                TextButton(onClick = onContinue) {
                    Text(if (entry.completed) "重新播放" else "继续播放", color = LocalAccentColors.current.accent)
                }
            }
            Text(
                remember(entry.watchedAtEpochMs) { historyWatchedAtLabel(entry.watchedAtEpochMs) },
                style = AppTypography.caption.regular,
                color = palette.sub2,
            )
        }
    }
}

internal fun playbackHistoryPosterUrls(row: PlaybackHistoryRow): List<String?> {
    val media = row.entry.media
    val server = row.server
    val artwork = row.metadata?.series ?: row.metadata?.item
    val tag = artwork?.posterTag ?: row.session?.posterTag
    val posterId =
        (artwork?.posterItemId ?: row.session?.posterItemId ?: media.serverItemId)?.takeIf(
            String::isNotBlank,
        )
    val poster =
        server
            ?.takeIf {
                posterId != null &&
                    (
                        it.kind != MediaServerKind.Plex ||
                            tag?.startsWith(
                                "plex:",
                            ) == true
                    )
            }?.let {
                EmbyImages.primary(
                    it.baseUrl,
                    posterId.orEmpty(),
                    tag,
                    240,
                    it.accessToken,
                )
            }
    return listOf(poster, TmdbImages.poster(media.posterPath, "w185"), TmdbImages.media(media.posterPath, "w185"))
}

internal fun historyPositionLabel(positionMs: Long): String {
    val seconds = positionMs.coerceAtLeast(0L) / 1_000
    val tail = (seconds % 60).toString().padStart(2, '0')
    return if (seconds >= 3_600) {
        "${seconds / 3_600}:${(seconds / 60 % 60).toString().padStart(2, '0')}:$tail"
    } else {
        "${seconds / 60}:$tail"
    }
}

private val HistoryDateFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

private fun historyWatchedAtLabel(epochMs: Long): String =
    if (epochMs <= 0) {
        "观看时间未知"
    } else {
        HistoryDateFormat.format(Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()))
    }

/** Visible cards first, followed by just one neighbour on each side for prefetch. */
internal fun playbackHistoryLoadWindow(
    rows: List<PlaybackHistoryRow>,
    visibleKeys: List<String>,
): List<PlaybackHistoryRow> {
    val indices = rows.withIndex().associate { it.value.entry.identity to it.index }
    val visible = visibleKeys.mapNotNull(indices::get).distinct()
    if (visible.isEmpty()) return emptyList()
    val neighbours = listOf(visible.min() - 1, visible.max() + 1).filter { it in rows.indices && it !in visible }
    return (visible + neighbours).map(rows::get)
}

private enum class HistoryFilter(
    val label: String,
) {
    All("全部"),
    InProgress("未看完"),
    Movie("电影"),
    Series("剧集"),
}

@Composable
private fun HistorySearchAndFilterBar(
    query: String,
    onQueryChange: (String) -> Unit,
    searchVisible: Boolean,
    filter: HistoryFilter,
    onFilterChange: (HistoryFilter) -> Unit,
) {
    val palette = LocalPalette.current
    val accent = LocalAccentColors.current.accent
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (searchVisible) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Dimens.pageHorizontal)
                    .heightIn(min = 44.dp)
                    .clip(AppShapes.pill)
                    .background(palette.text.copy(alpha = if (palette.isDark) 0.08f else 0.055f))
                    .border(1.dp, palette.border.copy(alpha = if (palette.isDark) 0.5f else 0.7f), AppShapes.pill)
                    .padding(start = 12.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(AppIcons.Search, contentDescription = null, tint = palette.sub2, modifier = Modifier.size(15.dp))
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) {
                        Text("搜索观看记录或服务器…", style = AppTypography.caption.regular, color = palette.hint)
                    }
                    BasicTextField(
                        value = query,
                        onValueChange = onQueryChange,
                        singleLine = true,
                        textStyle = AppTypography.caption.medium.copy(color = palette.text),
                        cursorBrush = SolidColor(accent),
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .semantics { contentDescription = "搜索观看记录或服务器" },
                    )
                }
                if (query.isNotEmpty()) {
                    Box(
                        Modifier
                            .size(44.dp)
                            .pressable(focusShape = CircleShape, onClickLabel = "清除搜索") { onQueryChange("") },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            AppIcons.Close,
                            contentDescription = "清除搜索",
                            tint = palette.sub,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
        }
        LazyRow(
            modifier = Modifier.fillMaxWidth().selectableGroup(),
            contentPadding =
                androidx.compose.foundation.layout
                    .PaddingValues(horizontal = Dimens.pageHorizontal),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(HistoryFilter.entries, key = { it.name }) { item ->
                val selected = item == filter
                Text(
                    item.label,
                    style = if (selected) AppTypography.caption.strong else AppTypography.caption.medium,
                    color = if (selected) accent else palette.sub,
                    modifier =
                        Modifier
                            .pressableTarget(
                                shape = AppShapes.pill,
                                role = Role.RadioButton,
                                haptic = HapticSignal.Select,
                                onClick = { onFilterChange(item) },
                            ).clip(AppShapes.pill)
                            .background(
                                if (selected) {
                                    accent.copy(alpha = if (palette.isDark) 0.22f else 0.12f)
                                } else {
                                    palette.text.copy(alpha = if (palette.isDark) 0.07f else 0.045f)
                                },
                            ).border(
                                1.dp,
                                if (selected) accent.copy(alpha = 0.55f) else palette.border.copy(alpha = 0.45f),
                                AppShapes.pill,
                            ).semantics { this.selected = selected }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }
    }
}
