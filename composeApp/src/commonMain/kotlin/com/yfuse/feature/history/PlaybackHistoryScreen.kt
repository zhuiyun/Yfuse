package com.yfuse.feature.history

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import com.yfuse.app.rootListBottomInset
import com.yfuse.app.systemNavigationContentInset
import com.yfuse.core.designsystem.ActionToast
import com.yfuse.core.designsystem.AppIcons
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.Dimens
import com.yfuse.core.designsystem.GlassActionPill
import com.yfuse.core.designsystem.GlassDialog
import com.yfuse.core.designsystem.GlassSearchField
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.LocalRouteVisible
import com.yfuse.core.designsystem.MediaSharedElementKey
import com.yfuse.core.designsystem.OverlayHeader
import com.yfuse.core.designsystem.PageHint
import com.yfuse.core.designsystem.ScrollToTopOnReselect
import com.yfuse.core.designsystem.StatusBarIconStyle
import com.yfuse.core.designsystem.dragSelect
import com.yfuse.core.designsystem.dragSelectRow
import com.yfuse.core.designsystem.motionItems
import com.yfuse.core.designsystem.rememberDragSelectState
import com.yfuse.core.model.MediaServerKind
import com.yfuse.core.network.EmbyImages
import com.yfuse.core.network.TmdbImages
import com.yfuse.core.personal.PersonalEntry
import com.yfuse.feature.player.isStreamLink
import com.yfuse.feature.profile.OpenStreamLinkDialog
import com.yfuse.feature.profile.SettingsPage
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import com.yfuse.core.designsystem.ThemeText as Text

@Composable
internal fun rememberPlaybackHistoryRows(component: PlaybackHistoryComponent): List<PlaybackHistoryRow> {
    val personal by component.personal.state.collectAsState()
    val policy by component.personal.policy.collectAsState()
    val sessions by component.viewing.sessions.collectAsState()
    val servers by component.registry.data.collectAsState()
    val snapshot by component.pauses.collectAsState()
    val revision by component.personal.contentRevision.collectAsState()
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
    val removals = com.yfuse.app.LocalRemovals.current
    val pending =
        removals.pending
            ?.takeIf { it.token == scopeToken }
            ?.history
            .orEmpty()
    val progressByItem =
        remember(personal.history, servers, scopeToken, progressRevision) {
            // Preserve the first match used for legacy aliases, once per profile snapshot.
            val mediaKeys =
                buildMap {
                    personal.history.forEach { entry ->
                        val itemId = entry.media.serverItemId ?: return@forEach
                        val server = playbackHistoryServer(entry.media, servers.servers) ?: return@forEach
                        val identity = server.id to itemId
                        if (identity !in this) put(identity, entry.media.mediaKey)
                    }
                }
            component.historyProgress(mediaKeys)
        }
    val entries =
        remember(personal.history, snapshot, revision, scopeToken) {
            if (snapshot == null) personal.history else component.personal.historyForProjection()
        }
    val rows =
        remember(entries, pending, sessions, servers, policy, metadata, scopeToken, progressByItem, snapshot) {
            val currentMetadata =
                metadata
                    .filterKeys { it.scopeToken == scopeToken }
                    .mapKeys { it.key.serverId to it.key.itemId }
            playbackHistoryRows(
                entries,
                sessions,
                servers.servers,
                policy,
                currentMetadata,
                ducklog = snapshot,
                pending = pending,
            ) { serverId, itemId ->
                progressByItem[serverId to itemId]
            }
        }
    val visible = LocalRouteVisible.current
    DisposableEffect(component) {
        onDispose { component.updateVisibleRows(emptyList()) }
    }
    LaunchedEffect(component, scopeToken, visible) {
        if (visible) component.refreshHistory()
    }
    return rows
}

@Composable
fun PlaybackHistoryScreen(
    component: PlaybackHistoryComponent,
    rootTab: Boolean = false,
    contentEntries: (@Composable () -> Unit)? = null,
) {
    val rows = rememberPlaybackHistoryRows(component)
    val personal by component.personal.state.collectAsState()
    val policy by component.personal.policy.collectAsState()
    val scopeToken = component.personal.scopeToken
    val removals = com.yfuse.app.LocalRemovals.current
    val visible = LocalRouteVisible.current
    var notice by remember { mutableStateOf<String?>(null) }
    var linkOpen by remember(scopeToken) { mutableStateOf(false) }
    var linkEntry by remember(scopeToken) { mutableStateOf<PersonalEntry?>(null) }

    fun openLink(entry: PersonalEntry?) {
        if (component.personal.policy.value.child ||
            (entry != null && entry.profileId != component.personal.activeProfileId)
        ) {
            notice = "当前资料无法打开此链接"
            return
        }
        linkEntry = entry
        linkOpen = true
    }
    var gridView by rememberSaveable(scopeToken) { mutableStateOf(false) }
    var editMode by remember(scopeToken) { mutableStateOf(false) }
    var target by remember(scopeToken) { mutableStateOf<PlaybackHistoryRow?>(null) }
    var clearing by remember(scopeToken) { mutableStateOf<List<PersonalEntry>>(emptyList()) }
    var clearingFiltered by remember(scopeToken) { mutableStateOf(false) }

    fun stage(entries: List<PersonalEntry>) {
        removals.stage(component.personal, scopeToken, history = entries)
        clearing = emptyList()
        target = null
        notice = null
    }
    var searchQuery by rememberSaveable(scopeToken) { mutableStateOf("") }
    var activeFilter by rememberSaveable(scopeToken) { mutableStateOf(HistoryFilter.All) }
    LaunchedEffect(rows.isEmpty()) {
        if (rows.isEmpty()) {
            editMode = false
        }
    }
    val filteredRows =
        remember(rows, searchQuery, activeFilter) {
            val needle = searchQuery.trim().lowercase()
            rows.filter { row ->
                val matchesFilter =
                    when (activeFilter) {
                        HistoryFilter.All -> true
                        HistoryFilter.InProgress -> row.inProgress
                        HistoryFilter.Movie -> row.isMovie
                        HistoryFilter.Series -> row.isSeries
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
    val sweep = rememberDragSelectState<String>()
    val keys = remember(grouped) { grouped.flatMap { it.second }.map { it.entry.identity } }
    var selected by remember(
        scopeToken,
        editMode,
        keys,
        activeFilter,
        searchQuery,
    ) { mutableStateOf(emptySet<String>()) }

    fun toggle(row: PlaybackHistoryRow) {
        val id = row.entry.identity
        selected = if (id in selected) selected - id else selected + id
    }

    fun confirmSelection() {
        clearing = filteredRows.filter { it.entry.identity in selected }.flatMap { it.mergedEntries }
    }
    StatusBarIconStyle(darkIcons = !LocalPalette.current.isDark)
    if (rootTab) ScrollToTopOnReselect(component.listState)
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
        val gridColumns =
            when {
                maxWidth >= 840.dp -> 4
                maxWidth >= 600.dp -> 3
                else -> 2
            }
        var searchExpanded by rememberSaveable(scopeToken) { mutableStateOf(false) }
        var focusSearch by remember(scopeToken) { mutableStateOf(false) }
        val focusManager = LocalFocusManager.current
        val showSearchField = searchExpanded || searchQuery.isNotBlank()
        val resume = if (rootTab && !editMode && !showSearchField) filteredRows.firstResumeRow() else null
        val gridKeys =
            remember(grouped, gridView, gridColumns) {
                if (gridView) historyGridKeys(grouped, gridColumns) else emptyMap()
            }
        LaunchedEffect(component, scopeToken, filteredRows, gridKeys, visible) {
            if (!visible) {
                component.updateVisibleRows(emptyList())
            } else {
                snapshotFlow {
                    component.listState.layoutInfo.visibleItemsInfo
                        .mapNotNull { it.key as? String }
                }.distinctUntilChanged().collect { keys ->
                    val identities = if (gridView) keys.flatMap { gridKeys[it].orEmpty() } else keys
                    component.updateVisibleRows(playbackHistoryLoadWindow(filteredRows, identities))
                }
            }
        }
        val count = if (editMode) filteredRows.size else rows.size
        val subtitle =
            when {
                editMode && selected.isNotEmpty() -> "已选 ${selected.size} 部作品"
                personal.profiles.size > 1 -> "${personal.activeProfile.name} · $count 部作品"
                editMode -> "长按滑动多选 · $count 部作品"
                maxWidth < 360.dp || !rootTab -> "$count 部作品"
                else -> "$count 部作品 · 最近观看优先"
            }
        SettingsPage(
            title = if (rootTab) "观看" else "播放记录",
            subtitle = subtitle,
            onBack = component.onBack,
            state = component.listState,
            modifier =
                Modifier.dragSelect(
                    sweep,
                    component.listState,
                    keys,
                    selected,
                    { selected = it },
                    enabled = editMode,
                ),
            showBackButton = !rootTab,
            bottomContentInset = if (rootTab) rootListBottomInset() else systemNavigationContentInset(),
            bottomBlur = rootTab,
            itemSpacing = Dimens.space.md,
            headerActions =
                if (rows.isNotEmpty()) {
                    {
                        HistoryToolbarActions(
                            searching = showSearchField,
                            grid = gridView,
                            managing = editMode,
                            onDeleteSelected = if (selected.isEmpty()) null else ::confirmSelection,
                            onSearch = {
                                if (showSearchField) {
                                    focusManager.clearFocus()
                                    searchQuery = ""
                                    searchExpanded = false
                                    focusSearch = false
                                } else {
                                    searchExpanded = true
                                    focusSearch = true
                                    component.listState.requestScrollToItem(0)
                                }
                            },
                            onSwitchView = { gridView = !gridView },
                            onManage = {
                                focusManager.clearFocus()
                                editMode = !editMode
                            },
                        )
                    }
                } else {
                    null
                },
        ) {
            if (showSearchField && rows.isNotEmpty()) {
                item(key = "history-search") {
                    val requester = remember { FocusRequester() }
                    GlassSearchField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        label = "搜索观看记录或服务器",
                        modifier = Modifier.padding(horizontal = Dimens.pageHorizontal).focusRequester(requester),
                    )
                    LaunchedEffect(focusSearch) {
                        if (focusSearch) {
                            requester.requestFocus()
                            focusSearch = false
                        }
                    }
                }
            }
            if (contentEntries != null) item(key = "watching-entries") { contentEntries() }
            if (editMode && rows.isNotEmpty()) {
                item(key = "history-manage-bar") {
                    val filtered = searchQuery.isNotBlank() || activeFilter != HistoryFilter.All
                    Box(
                        Modifier.fillMaxWidth().padding(horizontal = Dimens.pageHorizontal),
                        contentAlignment = Alignment.CenterEnd,
                    ) {
                        if (selected.isNotEmpty()) {
                            GlassActionPill("删除已选 ${selected.size} 部", ::confirmSelection, icon = AppIcons.Remove)
                        } else {
                            GlassActionPill(
                                label = if (filtered) "清空筛选结果" else "清空全部",
                                icon = AppIcons.Remove,
                                enabled = filteredRows.isNotEmpty(),
                                onClick = {
                                    clearingFiltered = filtered
                                    clearing = filteredRows.flatMap { it.mergedEntries }
                                },
                            )
                        }
                    }
                }
            }
            if (rows.isNotEmpty()) {
                item(key = "history-view-toggle") {
                    HistoryFilterBar(filter = activeFilter, onFilterChange = { activeFilter = it })
                }
            }
            if (rows.isEmpty()) {
                item(key = "history-empty") {
                    Box(
                        Modifier.fillMaxWidth().padding(vertical = Dimens.space.xxl),
                        contentAlignment = Alignment.Center,
                    ) {
                        PageHint(
                            title = "还没有播放记录",
                            text = "播放过的影片会出现在这里。",
                            icon = AppIcons.TabWatching,
                            actionLabel = if (rootTab && !policy.child) "打开链接" else null,
                            onAction = if (rootTab && !policy.child) ({ openLink(null) }) else null,
                        )
                    }
                }
            } else if (filteredRows.isEmpty()) {
                item(key = "history-filter-empty") {
                    Box(
                        Modifier.fillMaxWidth().padding(vertical = Dimens.space.xxl),
                        contentAlignment = Alignment.Center,
                    ) {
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
                    HistoryDateHeader(bucket, bucketRows.size, first = bucket == grouped.first().first)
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
                            horizontalArrangement = Arrangement.spacedBy(Dimens.space.md),
                        ) {
                            chunk.forEach { row ->
                                HistoryItem(
                                    component,
                                    row,
                                    editMode,
                                    featured = row.entry.identity == resume?.entry?.identity,
                                    grid = true,
                                    onDelete = { target = row },
                                    onNotice = { notice = it },
                                    onOpenLink = { openLink(row.entry) },
                                    selected = row.entry.identity in selected,
                                    onToggle = { toggle(row) },
                                    modifier = Modifier.weight(1f).dragSelectRow(sweep, row.entry.identity),
                                )
                            }
                            repeat((columns - chunk.size).coerceAtLeast(0)) {
                                Box(Modifier.weight(1f))
                            }
                        }
                    }
                } else {
                    motionItems(bucketRows, key = { it.entry.identity }, contentType = { "history-card" }) { row ->
                        HistoryItem(
                            component,
                            row,
                            editMode,
                            featured = row.entry.identity == resume?.entry?.identity,
                            grid = false,
                            selected = row.entry.identity in selected,
                            onToggle = { toggle(row) },
                            modifier = Modifier.dragSelectRow(sweep, row.entry.identity),
                            onDelete = { target = row },
                            onNotice = { notice = it },
                            onOpenLink = { openLink(row.entry) },
                        )
                    }
                }
            }
        }
        if (linkOpen && !policy.child && visible) {
            OpenStreamLinkDialog(
                history = linkEntry,
                onDismiss = {
                    linkOpen = false
                    linkEntry = null
                },
            )
        }
        target?.let { row ->
            GlassDialog(onDismiss = { target = null }) {
                OverlayHeader(title = "删除观看记录", onClose = { target = null })
                Text("「${row.title}」 · ${personal.activeProfile.name}，不删除视频文件", color = LocalPalette.current.sub)
                TextButton(onClick = { stage(listOf(row.entry)) }) {
                    Text(row.episodeLabel?.let { "仅删除 $it" } ?: "仅删除当前记录")
                }
                if (row.mergedEntries.size > 1) {
                    TextButton(onClick = { stage(row.mergedEntries) }) {
                        Text("删除本作品全部 ${row.mergedEntries.size} 条记录", color = LocalPalette.current.error)
                    }
                }
            }
        }
        if (clearing.isNotEmpty()) {
            com.yfuse.core.designsystem.ConfirmDialog(
                title =
                    when {
                        selected.isNotEmpty() -> "删除所选观看记录？"
                        clearingFiltered -> "清空筛选结果？"
                        else -> "清空播放记录？"
                    },
                message = "将移除「${personal.activeProfile.name}」中选中作品的 ${clearing.size} 条记录，含合并剧集。开启同步后也会影响其他设备。",
                confirmLabel = "删除 ${clearing.size} 条",
                destructive = true,
                onConfirm = {
                    stage(clearing)
                    editMode = false
                },
                onDismiss = { clearing = emptyList() },
            )
        }
        ActionToast(message = notice, onDismiss = { notice = null })
    }
}

@Composable
internal fun HistoryDateHeader(
    bucket: HistoryTimeBucket,
    count: Int,
    first: Boolean,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Dimens.pageHorizontal)
            .padding(top = if (first) 0.dp else Dimens.space.xs),
        horizontalArrangement = Arrangement.spacedBy(Dimens.space.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            bucket.label,
            style = AppTypography.section.strong,
            color = LocalPalette.current.text,
        )
        Text(
            "$count",
            style = AppTypography.caption.medium,
            color = LocalPalette.current.sub,
            modifier =
                Modifier
                    .clip(CircleShape)
                    .background(
                        LocalPalette.current.text.copy(
                            alpha = if (LocalPalette.current.isDark) 0.10f else 0.06f,
                        ),
                    ).padding(horizontal = Dimens.space.sm, vertical = 2.dp),
        )
    }
}

/** A single work owns the artwork, detail destination and resume controls in either layout. */
@Composable
private fun HistoryItem(
    component: PlaybackHistoryComponent,
    row: PlaybackHistoryRow,
    editMode: Boolean,
    featured: Boolean,
    grid: Boolean,
    selected: Boolean,
    onToggle: () -> Unit,
    onDelete: () -> Unit,
    onNotice: (String) -> Unit,
    onOpenLink: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val key = component.metadataKey(row)
    val enriched = rememberHistoryArtwork(component, row, key)
    val sharedKey = key?.let { MediaSharedElementKey(it.serverId, it.itemId) }
    val link = row.entry.media.isStreamLink
    val play: (() -> Unit)? =
        when {
            link -> onOpenLink
            component.canContinue(row) -> {
                { if (!component.continuePlayback(enriched)) onNotice("请重新连接来源服务器") }
            }
            else -> null
        }
    val open: () -> Unit = {
        if (link) {
            onOpenLink()
        } else if (!component.open(row)) {
            onNotice("暂时无法打开详情，请先连接这条记录的来源服务器")
        }
    }
    Column(modifier) {
        if (grid) {
            PlaybackHistoryGridTile(
                row = enriched,
                posterState = component.posterState(row),
                sharedKey = sharedKey,
                editMode = editMode,
                featured = featured,
                onContinue = play,
                onDelete = onDelete,
                selected = selected,
                onOpen = if (editMode) onToggle else open,
            )
        } else {
            PlaybackHistoryRichRowCard(
                row = enriched,
                posterState = component.posterState(row),
                sharedKey = sharedKey,
                editMode = editMode,
                featured = featured,
                onContinue = play,
                onDelete = onDelete,
                selected = selected,
                onOpen = if (editMode) onToggle else open,
            )
        }
        if (featured && link) {
            GlassActionPill(label = "重新输入链接", onClick = onOpenLink)
        } else if (featured) {
            HistoryResumeActions(component, row, play == null, grid, onNotice)
        }
    }
}

@Composable
private fun HistoryResumeActions(
    component: PlaybackHistoryComponent,
    row: PlaybackHistoryRow,
    reconnect: Boolean,
    grid: Boolean,
    onNotice: (String) -> Unit,
) {
    val manager = component.downloads
    val media = row.entry.media
    val downloads =
        manager
            ?.items
            ?.collectAsState()
            ?.value
            .orEmpty()
    val local =
        downloads.firstOrNull {
            it.playable && it.itemId == media.serverItemId && it.serverId == media.serverId
        }
    val verifiedId by produceState<String?>(null, manager, local?.id, local?.localPath) {
        value = null
        val path = local?.localPath ?: return@produceState
        val readable =
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                (manager?.probeLocal(path) ?: -1L) >= 0L
            }
        if (readable) value = local.id
    }
    val downloaded = local?.takeIf { it.id == verifiedId }
    if (!reconnect && downloaded == null) return
    androidx.compose.foundation.layout.FlowRow(
        Modifier.fillMaxWidth().padding(horizontal = if (grid) 0.dp else Dimens.pageHorizontal).padding(top = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(Dimens.space.sm, Alignment.End),
        verticalArrangement = Arrangement.spacedBy(Dimens.space.xs),
    ) {
        if (reconnect) {
            if (media.serverId != null || row.server != null) {
                GlassActionPill(label = "重新连接", onClick = { component.reconnect(row.server) })
            }
            GlassActionPill(label = "查找片源", onClick = {
                if (!component.open(row)) onNotice("暂无可确认的同一版本")
            })
        }
        if (downloaded != null) {
            GlassActionPill(label = "已下载版", onClick = { component.showDownloads(downloaded.id) })
        }
    }
}

internal val PlaybackHistoryRow.isMovie: Boolean
    get() =
        episodeLabel == null &&
            !entry.media.isStreamLink &&
            entry.media.mediaType.equals("movie", ignoreCase = true)

internal val PlaybackHistoryRow.isSeries: Boolean
    get() = episodeLabel != null || entry.media.mediaType.lowercase() in setOf("tv", "series", "episode")

internal val PlaybackHistoryRow.inProgress: Boolean
    get() =
        !entry.completed &&
            (pause != null || (entry.positionMs > 0 && (durationMs <= 0 || entry.positionMs < durationMs)))

internal fun List<PlaybackHistoryRow>.firstResumeRow(): PlaybackHistoryRow? = firstOrNull { it.inProgress }

internal fun historyGridKeys(
    groups: List<Pair<HistoryTimeBucket, List<PlaybackHistoryRow>>>,
    columns: Int,
): Map<String, List<String>> =
    buildMap {
        groups.forEach { (_, group) ->
            group.chunked(columns).forEach { chunk ->
                put("grid-${chunk.first().entry.identity}", chunk.map { it.entry.identity })
            }
        }
    }

@Composable
internal fun rememberHistoryArtwork(
    component: PlaybackHistoryComponent,
    row: PlaybackHistoryRow,
    metadataKey: PlaybackHistoryMetadataKey? = component.metadataKey(row),
): PlaybackHistoryRow {
    // Both the library rail and the full history can paint this item as soon as its detail arrives.
    // Only list deduplication needs to wait for scrolling to settle.
    if (metadataKey != null) {
        return androidx.compose.runtime.key(component, metadataKey) {
            val metadata =
                remember {
                    component.metadata
                        .map { cache -> cache[metadataKey] to cache.containsKey(metadataKey) }
                        .distinctUntilChanged()
                }
            val loaded by metadata.collectAsState(
                component.metadata.value.let { it[metadataKey] to it.containsKey(metadataKey) },
            )
            row.copy(metadata = loaded.first, metadataLoaded = loaded.second)
        }
    }
    if (row.entry.media.serverId != null || row.entry.media.posterPath != null || !LocalRouteVisible.current) return row
    return androidx.compose.runtime.key(component, component.personal.scopeToken, row.entry.identity) {
        val artwork by produceState<com.yfuse.core.model.TmdbItem?>(null) {
            delay(120L)
            value = component.artwork(row)
        }
        row.copy(artwork = artwork)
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
    val path = media.posterPath ?: row.artwork?.posterPath
    return listOf(poster, TmdbImages.poster(path, "w185"), TmdbImages.media(path, "w185"))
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
