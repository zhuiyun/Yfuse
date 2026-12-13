package com.yfuse.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.yfuse.app.floatingNavigationContentInset
import com.yfuse.core.data.CrossServerMediaGroup
import com.yfuse.core.data.CrossServerMediaHit
import com.yfuse.core.data.EmbyRepository
import com.yfuse.core.data.ServerRegistry
import com.yfuse.core.designsystem.AppIcons
import com.yfuse.core.designsystem.AppShapes
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.Dimens
import com.yfuse.core.designsystem.ErrorState
import com.yfuse.core.designsystem.GlassDialog
import com.yfuse.core.designsystem.ItemAction
import com.yfuse.core.designsystem.LocalAccentColors
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.OrbProgress
import com.yfuse.core.designsystem.OrbProgressDefaults
import com.yfuse.core.designsystem.OverlayHeader
import com.yfuse.core.designsystem.OverlayOptionRow
import com.yfuse.core.designsystem.PageHint
import com.yfuse.core.designsystem.StatusBarIconStyle
import com.yfuse.core.designsystem.YfChip
import com.yfuse.core.designsystem.motionItems
import com.yfuse.core.designsystem.overlayAction
import com.yfuse.core.designsystem.pressable
import com.yfuse.core.designsystem.touchTarget
import com.yfuse.core.model.LibrarySort
import com.yfuse.core.network.EmbyImages
import com.yfuse.core.personal.PersonalLibraryRepository
import com.yfuse.feature.filesource.FileSourcePosterCard
import com.yfuse.feature.filesource.FileSourceTitlePlayerHost
import com.yfuse.feature.filesource.FileSourceTitleSheet
import com.yfuse.feature.filesource.fileSourceId
import com.yfuse.feature.filesource.rememberFileSourceLibraryShelf
import com.yfuse.feature.filesource.rememberFileSourceTitlePlayer
import kotlinx.coroutines.launch
import org.koin.core.context.GlobalContext
import com.yfuse.core.designsystem.ThemeText as Text

@Composable
fun UnifiedLibraryScreen(
    repository: EmbyRepository,
    registry: ServerRegistry,
    onBack: () -> Unit,
    onOpenItem: (String, String) -> Unit,
) {
    val servers by registry.data.collectAsState()
    val access =
        remember { runCatching { GlobalContext.get().getOrNull<PersonalLibraryRepository>() }.getOrNull()?.policy }
    val policy = access?.collectAsState()?.value
    val canSeeShares = policy?.canManageServers ?: true
    // 文件来源's 片库, merged by TMDB id with the servers' copies of the same titles.
    val shelf = rememberFileSourceLibraryShelf(allowed = canSeeShares)
    var query by remember { mutableStateOf(UnifiedLibraryQuery()) }
    val pager =
        remember(repository, shelf, policy, servers.servers, query) {
            UnifiedLibraryPager(
                extraHits = { query -> shelf?.hits(query.type.itemType, query.unplayedOnly).orEmpty() },
                libraries = repository::libraries,
                page = { server, library, offset, limit, unplayed ->
                    repository.libraryItems(
                        server,
                        library,
                        LibrarySort.Name,
                        startIndex = offset,
                        limit = limit,
                        unplayedOnly = unplayed,
                    )
                },
            )
        }
    val state = key(pager) { pager.state.collectAsState().value }
    // Slow libraries can enrich a group without displacing a card already on screen.
    val visibleGroups =
        key(pager) {
            com.yfuse.feature.search
                .rememberSearchRows(state.groups, listOf(pager)) { it.identity }
        }
    var sources by remember(policy, servers.servers) { mutableStateOf<CrossServerMediaGroup?>(null) }
    var shareTitle by remember(policy, servers.servers) { mutableStateOf<List<CrossServerMediaHit>?>(null) }
    val scope = rememberCoroutineScope()
    val palette = LocalPalette.current
    StatusBarIconStyle(darkIcons = !palette.isDark)
    LaunchedEffect(pager, query) {
        pager.reset(servers.servers, query)
        pager.loadMore()
    }
    // A scan finishing while this page is open adds its titles without reading the servers again.
    LaunchedEffect(pager, shelf) {
        shelf?.libraries?.collect { pager.refreshExtras() }
    }
    // A share's copy opens the title's files rather than a server's detail page.
    val openCopy: (CrossServerMediaGroup, CrossServerMediaHit) -> Unit = { group, copy ->
        when {
            registry.serverById(copy.serverId) != null -> onOpenItem(copy.serverId, copy.item.id)
            copy.fileSourceId != null -> shareTitle = group.copies.filter { it.fileSourceId != null }
        }
    }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            LibraryPageHeader("全部服务器", onBack) {
                LibraryAction(if (state.loading) "读取中…" else "刷新", enabled = !state.loading, onClick = {
                    scope.launch { pager.refresh(servers.servers, query) }
                })
            }
            LazyRow(
                contentPadding = PaddingValues(horizontal = Dimens.pageHorizontal),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(UnifiedLibraryType.entries) { type ->
                    YfChip(type.label, selected = query.type == type, onClick = { query = query.copy(type = type) })
                }
                item {
                    YfChip("只看未看", selected = query.unplayedOnly, role = Role.Checkbox, onClick = {
                        query =
                            query.copy(unplayedOnly = !query.unplayedOnly)
                    })
                }
            }
            Text(
                "已加载 ${visibleGroups.size} 部 · 已读完 ${state.completedLibraries}/${state.libraryCount} 个库" +
                    if (state.failures.isEmpty()) "" else " · ${state.failures.size} 项失败",
                style = AppTypography.caption.regular,
                color = palette.sub2,
                modifier = Modifier.padding(horizontal = Dimens.pageHorizontal, vertical = 8.dp),
            )
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(0.5.dp)
                    .background(palette.border.copy(alpha = 0.6f)),
            )
            LazyVerticalGrid(
                columns =
                    GridCells.Adaptive(
                        posterMinimumWidth(LocalDensity.current.fontScale, captions = true, base = 125.dp),
                    ),
                modifier = Modifier.weight(1f),
                // The dock's real clearance — it grows with 三键导航 and 大号文字 — not a fixed 122dp.
                contentPadding =
                    PaddingValues(
                        start = Dimens.pageHorizontal,
                        top = 10.dp,
                        end = Dimens.pageHorizontal,
                        bottom = floatingNavigationContentInset(),
                    ),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                if (servers.servers.isEmpty() && state.groups.isEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        PageHint(
                            "当前资料没有可访问的服务器，请在服务器页添加或由家长关联媒体用户。",
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                if (state.failures.isNotEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            ErrorState(
                                message =
                                    state.failures.entries.joinToString(
                                        "\n",
                                    ) { (source, error) -> "$source：$error" },
                                // A server that failed before its libraries were even listed has nothing
                                // to retry one library at a time; only rediscovering it helps.
                                onRetry = {
                                    if (state.libraryCount == 0) {
                                        scope.launch { pager.refresh(servers.servers, query) }
                                    } else {
                                        scope.launch { pager.loadMore(retryFailures = true) }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                retryLabel = "重试失败的库",
                            )
                            Text("连接失败的服务器可使用顶部刷新重新发现。", style = AppTypography.caption.regular, color = palette.sub2)
                        }
                    }
                }
                motionItems(visibleGroups, key = { it.identity }) { group ->
                    // A server's copy draws the card when there is one; it has the richer page.
                    val hit =
                        group.recommended.takeIf { it.fileSourceId == null }
                            ?: group.copies.firstOrNull { it.fileSourceId == null }
                            ?: group.recommended
                    val server = registry.serverById(hit.serverId)
                    if (server == null && hit.fileSourceId != null && shelf != null) {
                        Column {
                            FileSourcePosterCard(
                                title = shelf.title(hit),
                                hit = hit,
                                onClick = { openCopy(group, hit) },
                            )
                            LibraryAction("${group.copies.size} 个片源 · 选择") { sources = group }
                        }
                    } else if (server != null) {
                        Column {
                            PosterCard(
                                baseUrl = server.baseUrl,
                                accessToken = server.accessToken,
                                serverId = server.id,
                                item = hit.item,
                                showProgress = true,
                                onClick = { onOpenItem(server.id, hit.item.id) },
                                // The long press used to open the 片源 sheet; the lift lists the same
                                // copies, so holding and sliding to a server opens its copy in one move.
                                liftMenu = {
                                    mediaItemLiftMenu(
                                        item = hit.item,
                                        backdropUrl =
                                            EmbyImages.backdrop(
                                                server.baseUrl,
                                                hit.item,
                                                accessToken = server.accessToken,
                                            ),
                                        onOpen = { onOpenItem(server.id, hit.item.id) },
                                        actions =
                                            listOf(
                                                group.copies.map { copy ->
                                                    ItemAction(
                                                        label = "在 ${copy.serverName} 打开",
                                                        icon = AppIcons.Server,
                                                        detail = if (copy == group.recommended) "推荐" else null,
                                                        leavesPage = true,
                                                        onSelect = { openCopy(group, copy) },
                                                    )
                                                },
                                            ),
                                    )
                                },
                            )
                            LibraryAction("${group.copies.size} 个片源 · 选择") { sources = group }
                        }
                    }
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    when {
                        state.loading ->
                            Row(
                                Modifier.fillMaxWidth().padding(vertical = 12.dp),
                                horizontalArrangement = Arrangement.spacedBy(9.dp, Alignment.CenterHorizontally),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                OrbProgress(size = OrbProgressDefaults.Inline, contentDescription = null)
                                Text("正在读取媒体库…", color = palette.sub2)
                            }
                        state.hasMore -> LibraryAction("加载更多", onClick = { scope.launch { pager.loadMore() } })
                        // The hint above already says why a page with no servers is empty.
                        servers.servers.isEmpty() -> {}
                        state.groups.isEmpty() && state.failures.isEmpty() ->
                            PageHint(
                                "当前筛选没有内容",
                                modifier = Modifier.fillMaxWidth(),
                                actionLabel = if (query != UnifiedLibraryQuery()) "清除筛选" else null,
                                onAction = { query = UnifiedLibraryQuery() },
                            )
                        else -> Text("已读完可用媒体库", style = AppTypography.caption.regular, color = palette.sub2)
                    }
                }
            }
        }
        com.yfuse.core.designsystem.GlassProgressiveBlur(
            edge = com.yfuse.core.designsystem.GlassEdge.Bottom,
            backdrop = null,
            modifier = Modifier.align(Alignment.BottomCenter),
            size = floatingNavigationContentInset(),
            scrimColor = palette.background,
        )
    }
    if (shelf != null) {
        val player = rememberFileSourceTitlePlayer(shelf)
        shareTitle?.let { copies ->
            FileSourceTitleSheet(shelf = shelf, player = player, copies = copies, onDismiss = { shareTitle = null })
        }
        FileSourceTitlePlayerHost(player, onLaunched = { shareTitle = null })
    }
    sources?.let { group ->
        GlassDialog(
            onDismiss = { sources = null },
            shape = AppShapes.sheet,
            anchorOrigin =
                androidx.compose.ui.graphics
                    .TransformOrigin(0.5f, 0.5f),
        ) {
            OverlayHeader(group.recommended.item.title, onClose = { sources = null })
            group.copies.forEach { hit ->
                OverlayOptionRow(
                    label =
                        listOfNotNull(
                            hit.serverName,
                            "文件来源".takeIf { hit.fileSourceId != null },
                            "${hit.item.year ?: "年份未知"}",
                        ).joinToString(" · "),
                    selected = hit == group.recommended,
                    onClick =
                        overlayAction {
                            sources = null
                            openCopy(group, hit)
                        },
                )
            }
        }
    }
}

@Composable
internal fun LibraryAction(
    label: String,
    selected: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val palette = LocalPalette.current
    Text(
        if (selected) "✓ $label" else label,
        style = AppTypography.caption.strong,
        color = if (enabled) LocalAccentColors.current.accent else palette.sub2.copy(alpha = 0.5f),
        modifier =
            Modifier
                .pressable(
                    enabled = enabled,
                    onClick = onClick,
                ).touchTarget()
                .padding(horizontal = 8.dp, vertical = 8.dp),
    )
}
