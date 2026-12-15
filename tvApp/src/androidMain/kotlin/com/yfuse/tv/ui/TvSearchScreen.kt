package com.yfuse.tv.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.arkivanov.mvikotlin.extensions.coroutines.states
import com.yfuse.core.designsystem.AppIcons
import com.yfuse.core.designsystem.ItemAction
import com.yfuse.core.designsystem.LiftMenu
import com.yfuse.core.designsystem.LocalAccessibilityOptions
import com.yfuse.core.designsystem.contentHandoff
import com.yfuse.core.model.MediaItem
import com.yfuse.core.network.EmbyImages
import com.yfuse.feature.library.favoriteLiftAction
import com.yfuse.feature.library.liftRemainingLabel
import com.yfuse.feature.library.mediaItemLiftMenu
import com.yfuse.feature.library.playedLiftAction
import com.yfuse.feature.search.SearchHomeComponent
import com.yfuse.feature.search.SearchIntent
import com.yfuse.feature.search.SearchType
import com.yfuse.tv.focus.FocusCandidate

private val tvSearchSuggestions = listOf("科幻", "悬疑", "动画", "纪录片", "奥斯卡")

private data class TvSearchResult(
    val serverId: String,
    val serverName: String,
    val item: MediaItem,
)

@Composable
internal fun TvSearchHomeScreen(
    component: SearchHomeComponent,
    focusMemory: TvUiFocusMemory,
    navigationRequester: FocusRequester,
    contentRequester: FocusRequester,
) {
    val state by component.store.states.collectAsState(component.store.state)
    val store = component.store
    val access by component.access.collectAsState()
    var focusSubmittedError by remember { mutableStateOf(false) }
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current

    fun submitSearch() {
        focusSubmittedError = true
        keyboard?.hide()
        store.accept(SearchIntent.Submit)
    }
    var managingRecent by remember { mutableStateOf(false) }
    var confirmingClear by remember(managingRecent, state.recent, state.query) { mutableStateOf(false) }
    var pendingForget by remember(managingRecent, state.recent, state.query) { mutableStateOf<String?>(null) }

    // Move focus before removing the row that currently owns the remote.
    fun moveFocusOffTerms(term: String? = null) {
        if (term != null && focusMemory.requestFocus("search:terms", "search:recent:$term")) return
        val suggestion = tvSearchSuggestions.firstOrNull { it !in state.recent }
        if (suggestion != null && focusMemory.requestFocus("search:terms", "search:suggestion:$suggestion")) return
        focusMemory.requestFocus("search:filters", "search:type:${state.type.name}")
    }
    if (confirmingClear) {
        TvConfirmDialog(
            title = "清空全部搜索记录？",
            message = "将删除当前资料的 ${state.recent.size} 条搜索记录，无法撤销。",
            confirmLabel = "清空",
            focusScope = "search:clear-confirm",
            focusMemory = focusMemory,
            onDismiss = { confirmingClear = false },
            onConfirm = {
                confirmingClear = false
                moveFocusOffTerms()
                store.accept(SearchIntent.ClearRecent)
                managingRecent = false
            },
        )
    }
    pendingForget?.let { term ->
        TvConfirmDialog(
            title = "删除这条搜索记录？",
            message = term,
            confirmLabel = "删除",
            focusScope = "search:forget",
            focusMemory = focusMemory,
            onDismiss = { pendingForget = null },
            onConfirm = {
                val index = state.recent.indexOf(term)
                pendingForget = null
                if (index >= 0) {
                    moveFocusOffTerms(state.recent.getOrNull(index + 1) ?: state.recent.getOrNull(index - 1))
                    store.accept(SearchIntent.ForgetRecent(term))
                }
            },
        )
    }
    // on a row that no longer exists.
    androidx.compose.runtime.LaunchedEffect(state.recent.isEmpty()) {
        if (state.recent.isEmpty() && managingRecent) managingRecent = false
    }
    val results =
        state.visibleGroups
            .flatMap { group ->
                group.items.map { TvSearchResult(group.serverId, group.serverName, it) }
            }.distinctBy { it.serverId to it.item.id }
    androidx.compose.runtime.LaunchedEffect(focusSubmittedError, state.error, state.loading) {
        if (focusSubmittedError && !state.loading) {
            if (state.error != null && results.isEmpty()) {
                focusMemory.requestFocus("search:error", "search:error:empty-action")
            }
            focusSubmittedError = false
        }
    }
    val resultScope = "search:results:${state.searchedQuery}"
    val resultCandidates =
        results.mapIndexed { index, hit ->
            val stableId = "server:${hit.serverId}:${hit.item.id}"
            FocusCandidate(
                targetId = focusMemory.targetId(resultScope, stableId),
                sectionId = resultScope,
                itemStableId = stableId,
                index = index,
            )
        }
    val filterCandidates =
        state.availableTypes.mapIndexed { index, type ->
            val stableId = "search:type:${type.name}"
            FocusCandidate(
                targetId = focusMemory.targetId("search:filters", stableId),
                sectionId = "search:filters",
                itemStableId = stableId,
                index = index,
            )
        } +
            listOfNotNull(
                "search:clear".takeIf { state.query.isNotBlank() }?.let { stableId ->
                    FocusCandidate(
                        targetId = focusMemory.targetId("search:filters", stableId),
                        sectionId = "search:filters",
                        itemStableId = stableId,
                        index = state.availableTypes.size,
                    )
                },
            )
    val searchCandidates = filterCandidates + resultCandidates
    val resultGridState = focusMemory.gridState("search:${state.searchedQuery}")
    TvRestoreRouteFocusEffect(
        route = "search",
        focusMemory = focusMemory,
        fallback = contentRequester,
        contentGeneration = listOf(state.loading, state.searchedQuery, results.size),
        candidates = searchCandidates,
        scrollToAnchor = { anchor ->
            if (anchor.sectionId == resultScope && resultCandidates.isNotEmpty()) {
                resultGridState.revealForRestore(anchor.fallbackIndex.coerceIn(0, resultCandidates.lastIndex))
            }
        },
    )

    Column(
        Modifier
            .fillMaxSize()
            .padding(top = TvSafeVertical, bottom = TvSafeVertical),
    ) {
        Text("搜索", color = TvOnSurface, fontSize = TvType.display, fontWeight = FontWeight.ExtraBold)
        Spacer(Modifier.height(14.dp))
        TvSearchField(
            query = state.query,
            onQueryChange = { store.accept(SearchIntent.QueryChanged(it)) },
            onSubmit = ::submitSearch,
            focusRequester = contentRequester,
            navigationRequester = navigationRequester,
            // The field is not a focus-memory target: say it has focus, or results arriving while
            // the viewer types would restore an older card over it.
            onFocused = { focusMemory.settleRestore("search") },
        )
        Spacer(Modifier.height(13.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            state.availableTypes.forEach { type ->
                TvActionButton(
                    label = type.label,
                    stableId = "search:type:${type.name}",
                    focusScope = "search:filters",
                    focusMemory = focusMemory,
                    onClick = { store.accept(SearchIntent.SetType(type)) },
                    modifier = Modifier.width(116.dp),
                    selected = type == state.type,
                    selectable = true,
                    navigationRequester = navigationRequester,
                    returnToNavigationOnLeft = type == SearchType.All,
                )
            }
            if (state.query.isNotBlank()) {
                TvActionButton(
                    label = "清空",
                    stableId = "search:clear",
                    focusScope = "search:filters",
                    focusMemory = focusMemory,
                    onClick = {
                        // The key goes with the text it clears; focus waits on the chosen type.
                        focusMemory.requestFocus("search:filters", "search:type:${state.type.name}")
                        store.accept(SearchIntent.Clear)
                    },
                    modifier = Modifier.width(116.dp),
                    icon = AppIcons.Close,
                )
            }
        }
        Spacer(Modifier.height(18.dp))

        // Results fade in over the searching state rather than cutting in.
        val arrival = Modifier.contentHandoff(state.loading && results.isEmpty())
        when {
            state.loading && results.isEmpty() -> TvLoadingState("正在搜索所有服务器")
            state.error != null && results.isEmpty() ->
                TvEmptyState(
                    title = "搜索失败",
                    description = state.errorMessage(access.canManageServers),
                    actionLabel = state.recovery(access.canManageServers).label,
                    onAction = component::recoverSearch,
                    focusScope = "search:error",
                    focusMemory = focusMemory,
                    navigationRequester = navigationRequester,
                )
            !state.hasSearched -> {
                Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
                    // History and canned suggestions used to be merged into one row, which left no
                    // way to tell your own searches apart or to remove one.
                    if (state.recent.isNotEmpty()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            Text(
                                "最近搜索",
                                color = TvOnSurface,
                                fontSize = TvType.section,
                                fontWeight = FontWeight.Bold,
                            )
                            TvActionButton(
                                label = if (managingRecent) "完成" else "管理",
                                stableId = "search:manage-recent",
                                focusScope = "search:terms",
                                focusMemory = focusMemory,
                                onClick = { managingRecent = !managingRecent },
                                modifier = Modifier.width(104.dp),
                                selected = managingRecent,
                            )
                            if (managingRecent) {
                                TvActionButton(
                                    label = "清空记录",
                                    stableId = "search:clear-recent",
                                    focusScope = "search:terms",
                                    focusMemory = focusMemory,
                                    onClick = { confirmingClear = true },
                                    modifier = Modifier.width(150.dp),
                                )
                            }
                        }
                        LazyRow(
                            modifier = Modifier.tvFocusBleed(),
                            contentPadding = TvFocusBleedPadding,
                            horizontalArrangement = Arrangement.spacedBy(11.dp),
                        ) {
                            itemsIndexed(
                                state.recent,
                                key = { _, term -> "search-recent:$term" },
                            ) { index, term ->
                                TvActionButton(
                                    label = if (managingRecent) "删除 $term" else term,
                                    stableId = "search:recent:$term",
                                    focusScope = "search:terms",
                                    focusMemory = focusMemory,
                                    onClick = {
                                        if (managingRecent) {
                                            pendingForget = term
                                        } else {
                                            store.accept(SearchIntent.QueryChanged(term))
                                            submitSearch()
                                        }
                                    },
                                    modifier = Modifier.width(if (managingRecent) 186.dp else 150.dp),
                                    navigationRequester = navigationRequester,
                                    returnToNavigationOnLeft = index == 0,
                                )
                            }
                        }
                    }

                    val suggestions = tvSearchSuggestions.filterNot { it in state.recent }
                    if (suggestions.isNotEmpty()) {
                        Text(
                            "搜索建议",
                            color = TvOnSurface,
                            fontSize = TvType.section,
                            fontWeight = FontWeight.Bold,
                        )
                        LazyRow(
                            modifier = Modifier.tvFocusBleed(),
                            contentPadding = TvFocusBleedPadding,
                            horizontalArrangement = Arrangement.spacedBy(11.dp),
                        ) {
                            itemsIndexed(
                                suggestions.take(10),
                                key = { _, term -> "search-suggestion:$term" },
                            ) { index, term ->
                                TvActionButton(
                                    label = term,
                                    stableId = "search:suggestion:$term",
                                    focusScope = "search:terms",
                                    focusMemory = focusMemory,
                                    onClick = {
                                        store.accept(SearchIntent.QueryChanged(term))
                                        submitSearch()
                                    },
                                    modifier = Modifier.width(150.dp),
                                    navigationRequester = navigationRequester,
                                    returnToNavigationOnLeft = index == 0 && state.recent.isEmpty(),
                                )
                            }
                        }
                    }

                    Text(
                        "按确定键打开电视键盘，也可以使用遥控器语音输入。",
                        color = TvOnSurfaceMuted,
                        fontSize = TvType.caption,
                    )
                }
            }
            results.isEmpty() ->
                TvEmptyState(
                    title = "没有找到内容",
                    description = "换一个片名、演员或类型试试。",
                    focusScope = "search:empty-results",
                    focusMemory = focusMemory,
                )
            else -> {
                Text(
                    "找到 ${state.visibleResultCount} 个结果",
                    color = TvOnSurfaceMuted,
                    fontSize = TvType.caption,
                    modifier = arrival,
                )
                Spacer(Modifier.height(10.dp))
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 142.dp),
                    state = resultGridState,
                    modifier = Modifier.fillMaxSize().tvFocusBleed().then(arrival),
                    contentPadding = TvFocusBleedPadding,
                    horizontalArrangement = Arrangement.spacedBy(17.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    itemsIndexed(
                        items = results,
                        key = { _, hit -> "search:server:${hit.serverId}:${hit.item.id}" },
                    ) { index, hit ->
                        // No guess at which cards sit in the first column: left out of the page is
                        // the tab content's own exit, see TvRootTabContent.
                        TvMediaCard(
                            model = hit.toTvCard(component),
                            focusScope = resultScope,
                            focusMemory = focusMemory,
                            fallbackIndex = index,
                            onFocused = {
                                val group = state.visibleGroups.firstOrNull { it.serverId == hit.serverId }
                                if (
                                    index >= results.lastIndex - 5 &&
                                    group?.canLoadMore == true &&
                                    !group.loadingMore
                                ) {
                                    store.accept(SearchIntent.LoadMore(hit.serverId))
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

private val searchFieldShape = RoundedCornerShape(14.dp)

@Composable
private fun TvSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    onSubmit: () -> Unit,
    focusRequester: FocusRequester,
    navigationRequester: FocusRequester,
    onFocused: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val border by animateColorAsState(
        if (focused) Color.White else Color.White.copy(alpha = 0.16f),
        animationSpec = TvFocusMotion.spec(LocalAccessibilityOptions.current.reduceMotion),
        label = "tv-search-border",
    )
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 62.dp)
            .onFocusChanged {
                focused = it.hasFocus
                if (it.hasFocus) onFocused()
            }.border(3.dp, border, searchFieldShape)
            .background(if (focused) Color.White else TvSurface, searchFieldShape)
            .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            AppIcons.Search,
            contentDescription = null,
            tint = if (focused) Color.Black else TvOnSurfaceMuted,
        )
        Spacer(Modifier.width(14.dp))
        BasicTextField(
            value = query,
            onValueChange = onQueryChange,
            modifier =
                Modifier
                    .weight(1f)
                    .focusRequester(focusRequester)
                    .onPreviewKeyEvent { event ->
                        if (
                            event.type == KeyEventType.KeyDown &&
                            event.key == Key.DirectionLeft &&
                            query.isEmpty()
                        ) {
                            navigationRequester.requestFocus()
                            true
                        } else {
                            false
                        }
                    },
            singleLine = true,
            textStyle =
                TextStyle(
                    color = if (focused) Color.Black else TvOnSurface,
                    fontSize = TvType.body,
                    fontWeight = FontWeight.Medium,
                ),
            cursorBrush = SolidColor(if (focused) Color.Black else TvAccent),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { onSubmit() }),
            decorationBox = { inner ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) {
                        Text(
                            "搜索影片、剧集或演员",
                            color = if (focused) Color.Black.copy(alpha = 0.48f) else TvOnSurfaceMuted,
                            fontSize = TvType.body,
                        )
                    }
                    inner()
                }
            },
        )
    }
}

private fun TvSearchResult.toTvCard(component: SearchHomeComponent): TvMediaCardModel =
    TvMediaCardModel(
        stableId = "server:$serverId:${item.id}",
        title = item.title,
        subtitle = listOfNotNull(serverName, item.year?.toString()).joinToString(" · "),
        imageUrl =
            EmbyImages.poster(
                component.serverBaseUrl(serverId),
                item,
                accessToken = component.serverAccessToken(serverId),
            ),
        serverId = serverId,
        progress = item.playedPercentage?.div(100.0)?.toFloat(),
        badge = item.communityRating?.let { "%.1f".format(it) },
        quickActions = { tvQuickActions(component) },
        onClick = { component.onOpenItem(serverId, item.id) },
    )

/**
 * 长按面板 on a result: the phone's 浮起菜单 for it (SearchScreen's `searchLiftMenu`), less 分享 — a
 * television has nothing to share to — and less 在…打开, since the television lists each server's
 * copy as a card of its own. Results are a snapshot: the flags go through the component, which
 * remembers what was changed here since the search ran, so the panel offers 取消收藏 once the title
 * is a favourite. A series resolves its episode in 详情, which the card opens; it has no 播放 here.
 */
private fun TvSearchResult.tvQuickActions(component: SearchHomeComponent): LiftMenu {
    val listed = item
    val current = component.flags.current(serverId, listed)
    val resumeTicks = current.resumePositionTicks?.takeIf { it > 0L && !current.played }
    val play =
        if (current.type == "Series") {
            emptyList()
        } else {
            listOfNotNull(
                ItemAction(
                    label = if (resumeTicks != null) "继续播放" else "播放",
                    icon = AppIcons.Play,
                    detail = current.liftRemainingLabel(),
                    leavesPage = true,
                    onSelect = { component.onPlayItem(serverId, current.id, resumeTicks ?: 0L) },
                ),
                resumeTicks?.let {
                    ItemAction(
                        label = "从头播放",
                        icon = AppIcons.Refresh,
                        leavesPage = true,
                        onSelect = { component.onPlayItem(serverId, current.id, 0L) },
                    )
                },
            )
        }
    return mediaItemLiftMenu(
        item = current,
        backdropUrl =
            EmbyImages.backdrop(
                component.serverBaseUrl(serverId),
                current,
                accessToken = component.serverAccessToken(serverId),
            ),
        onOpen = { component.onOpenItem(serverId, current.id) },
        actions =
            listOf(
                play,
                listOf(
                    playedLiftAction(current.played) { component.flags.setPlayed(serverId, listed, it) },
                    favoriteLiftAction(current.isFavorite) { component.flags.setFavorite(serverId, listed, it) },
                ),
            ),
    )
}
