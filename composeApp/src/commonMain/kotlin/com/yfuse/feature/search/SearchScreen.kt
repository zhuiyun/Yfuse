@file:OptIn(ExperimentalLayoutApi::class)

package com.yfuse.feature.search

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imeNestedScroll
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.arkivanov.decompose.extensions.compose.subscribeAsState
import com.arkivanov.mvikotlin.extensions.coroutines.states
import com.yfuse.app.floatingNavigationContentInset
import com.yfuse.core.data.CrossServerMediaHit
import com.yfuse.core.designsystem.ActionToast
import com.yfuse.core.designsystem.GlassLift
import com.yfuse.core.designsystem.MinTouchTarget
import com.yfuse.core.designsystem.GlassSurfaceRole
import com.yfuse.core.designsystem.glassControlSurface
import com.yfuse.core.designsystem.rememberBackdropState
import com.yfuse.core.designsystem.backdropSource
import com.yfuse.core.designsystem.motionAwareScrollToItem
import kotlinx.coroutines.launch
import com.yfuse.core.designsystem.AppIcons
import com.yfuse.core.designsystem.AppShapes
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.Brand
import com.yfuse.core.designsystem.ConfirmDialog
import com.yfuse.core.designsystem.Dimens
import com.yfuse.core.designsystem.DisclosureContent
import com.yfuse.core.designsystem.ErrorState
import com.yfuse.core.designsystem.FallbackImage
import com.yfuse.core.designsystem.ItemAction
import com.yfuse.core.designsystem.LiftAnchor
import com.yfuse.core.designsystem.LiftMenu
import com.yfuse.core.designsystem.LocalAccentColors
import com.yfuse.core.designsystem.LocalAccessibilityOptions
import com.yfuse.core.designsystem.LocalInListPane
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.LocalRouteVisible
import com.yfuse.core.designsystem.MediaSharedElementKey
import com.yfuse.core.designsystem.Motion
import com.yfuse.core.designsystem.OfficialNavDisplay
import com.yfuse.core.designsystem.OrbProgress
import com.yfuse.core.designsystem.OrbProgressDefaults
import com.yfuse.core.designsystem.PageHint
import com.yfuse.core.designsystem.Poster
import com.yfuse.core.designsystem.RatingBadges
import com.yfuse.core.designsystem.SKELETON_PHASE_STEP_MS
import com.yfuse.core.designsystem.ScrollToTopOnReselect
import com.yfuse.core.designsystem.SettingRow
import com.yfuse.core.designsystem.Shadows
import com.yfuse.core.designsystem.SkeletonBlock
import com.yfuse.core.designsystem.StatusBarIconStyle
import com.yfuse.core.designsystem.YfChip
import com.yfuse.core.designsystem.glass
import com.yfuse.core.designsystem.glassControlHighlight
import com.yfuse.core.designsystem.glassSelection
import com.yfuse.core.designsystem.liftAnchor
import com.yfuse.core.designsystem.liftable
import com.yfuse.core.designsystem.liquidGlass
import com.yfuse.core.designsystem.mediaLazyItemKey
import com.yfuse.core.designsystem.motionItem
import com.yfuse.core.designsystem.motionItems
import com.yfuse.core.designsystem.motionItemsIndexed
import com.yfuse.core.designsystem.overlayDismiss
import com.yfuse.core.designsystem.pressable
import com.yfuse.core.designsystem.pressableTarget
import com.yfuse.core.designsystem.rememberDelayedBusy
import com.yfuse.core.designsystem.rememberDisclosureProgress
import com.yfuse.core.designsystem.rememberGlassSelectionStyle
import com.yfuse.core.designsystem.rememberTouchTargetFocus
import com.yfuse.core.designsystem.searchFieldArrival
import com.yfuse.core.designsystem.shadow
import com.yfuse.core.designsystem.sharedMediaOnClick
import com.yfuse.core.designsystem.skeletonFill
import com.yfuse.core.designsystem.skeletonSweep
import com.yfuse.core.designsystem.touchTarget
import com.yfuse.core.model.MediaItem
import com.yfuse.core.model.MediaRating
import com.yfuse.core.model.RatingSource
import com.yfuse.core.network.EmbyImages
import com.yfuse.core.util.PosterCardSharer
import com.yfuse.core.util.rememberPosterCardSharer
import com.yfuse.feature.detail.DetailScreen
import com.yfuse.feature.home.TmdbInfoScreen
import com.yfuse.feature.library.favoriteLiftAction
import com.yfuse.feature.library.liftRemainingLabel
import com.yfuse.feature.library.mediaItemLiftMenu
import com.yfuse.feature.library.playedLiftAction
import com.yfuse.feature.library.posterShareCard
import com.yfuse.feature.library.shareLiftAction
import com.yfuse.feature.person.PersonScreen
import com.yfuse.feature.player.PlayerScreen
import com.yfuse.feature.widgets.WidgetPrimaryButton
import com.yfuse.feature.widgets.WidgetSecondaryButton
import com.yfuse.feature.widgets.WidgetSheet
import com.yfuse.core.designsystem.ThemeIcon as Icon
import com.yfuse.core.designsystem.ThemeText as Text

@Composable
fun SearchScreen(component: SearchComponent) {
    val focusRequest by component.focusRequest.subscribeAsState()
    val stack by component.stack.subscribeAsState()
    // I-18. The tab is composed afresh each time it is switched to — the dock's 搜索 key, most
    // often. Arriving on a page with nothing searched is arriving to type, so the field takes
    // focus as it already did from the launcher's shortcut. A search already on the page, a query
    // or a playlist that came along with the switch, or a detail page on top keeps what is shown.
    LaunchedEffect(Unit) {
        val home = stack.active.instance as? SearchComponent.Child.Home ?: return@LaunchedEffect
        val state = home.component.store.state
        if (state.query.isEmpty() && !state.hasSearched && !state.loading && state.person == null) {
            component.requestFocus()
        }
    }
    OfficialNavDisplay(
        backStack = stack.items,
        onBack = component::navigateBack,
        contentKey = { routeKey(it.configuration) },
        modifier = Modifier.fillMaxSize(),
        listPane = { it.instance is SearchComponent.Child.Home || it.instance is SearchComponent.Child.Person },
        isLauncher = { it.instance is SearchComponent.Child.Player },
        isDetail = { it.instance is SearchComponent.Child.Detail },
    ) { entry ->
        val instance = entry.instance
        when (instance) {
            is SearchComponent.Child.Home ->
                SearchHomeScreen(
                    component = instance.component,
                    focusRequest = focusRequest,
                    consumeFocusRequest = component::consumeFocusRequest,
                )
            is SearchComponent.Child.Detail -> DetailScreen(instance.component)
            is SearchComponent.Child.Player -> PlayerScreen(instance.component)
            is SearchComponent.Child.Person -> PersonScreen(instance.component)
            is SearchComponent.Child.Info -> TmdbInfoScreen(instance.component)
        }
    }
}

/** Includes the complete immutable Decompose configuration in the saved-content identity. */
private fun routeKey(configuration: SearchComponent.Config): String = "search:$configuration"

/**
 * The chips shown before anything has been typed.
 *
 * These used to sit under a 热门搜索 heading, which this app has no way to know: there is
 * no trending endpoint behind it and the list was five hard-coded words. They are offered
 * as suggestions now, which is what they always were.
 */
private val suggestedTerms = listOf("沙丘", "科幻", "悬疑", "动画", "纪录片")

/** 搜索 — `padding:52px 18px 100px; gap:20px`. */
@Composable
private fun SearchHomeScreen(
    component: SearchHomeComponent,
    focusRequest: Int,
    consumeFocusRequest: (Int) -> Boolean,
) {
    var showPeople by remember { mutableStateOf(false) }
    var compactResults by rememberSaveable { mutableStateOf(false) }
    var filtersOpen by remember { mutableStateOf(false) }
    val playlistEditor = remember { SmartPlaylistEditorState() }
    val sharer = rememberPosterCardSharer()
    val state by component.store.states.collectAsState(component.store.state)
    val access by component.access.collectAsState()
    val fileSources by component.fileSources.sources.collectAsState()
    val fileLaunch by component.fileSources.launch.collectAsState()
    val fileNotice by component.fileSources.notice.collectAsState()
    var sourceFilter by rememberSaveable { mutableStateOf("all") }
    val includeServers = sourceFilter == "all" || sourceFilter == "servers"
    LaunchedEffect(includeServers) { component.store.accept(SearchIntent.SetRemoteSearchEnabled(includeServers)) }
    val fileResults = rememberFileSourceSearch(component, state, sourceFilter, access.canManageServers)
    val showFileSearch =
        access.canManageServers && fileSources.isNotEmpty() && sourceFilter != "servers" && state.query.isNotBlank()
    val hasFileCoverage = fileResults.matches > 0 || fileResults.unindexedSources > 0 || fileResults.partialSources > 0
    val showFileCoverage = showFileSearch && (!includeServers || hasFileCoverage)
    LaunchedEffect(access.canManageServers, fileSources) {
        if (!access.canManageServers) {
            component.fileSources.closeBrowser()
            sourceFilter = "all"
        } else if (sourceFilter.startsWith("source:") && fileSources.none { "source:${it.id}" == sourceFilter }) {
            sourceFilter = "all"
        }
    }
    val actionMessage by component.flags.message.collectAsState()
    val palette = LocalPalette.current
    val store = component.store
    val fieldFocusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val routeVisible = LocalRouteVisible.current
    val awaitingFirstResults = state.loading && state.groups.isEmpty()
    // Both waits are earned and then held, on the clock every loader shares: a server that
    // answers at once flashes neither the skeleton nor the orb, and a slower one keeps them up
    // long enough to be read. Results that land during the skeleton's hold wait for it rather
    // than appear beneath it; clearing the search is not a result, and takes it down at once.
    val requestShown = rememberDelayedBusy(state.loading)
    val skeletonShown = rememberDelayedBusy(awaitingFirstResults) && (awaitingFirstResults || state.hasSearched)
    val holdingResults = awaitingFirstResults || skeletonShown
    // Every letter typed is a new state. The filtered and ranked lists are worked out once per
    // change to what they come from, not on each of the several reads a recomposition makes, and
    // the rows handed the same lists stay skippable.
    val visibleAggregated =
        remember(state.aggregated, state.type, state.sort, state.searchedQuery) { state.visibleAggregated }
    val visibleGroups = remember(state.groups, state.type) { state.visibleGroups }
    val availableTypes = remember(state.groups, state.type) { state.availableTypes }
    val visibleResultCount =
        if (state.aggregated.isNotEmpty()) visibleAggregated.size else visibleGroups.sumOf { it.items.size }
    val resultHandoff =
        rememberSearchResultsHandoff(
            if (holdingResults) SearchResultsPhase.Loading else state.resultsPhase(visibleResultCount),
            loading = requestShown,
            presentationKey = state.presentationKey(),
            skeleton = skeletonShown,
        )
    var coverageExpanded by remember(state.searchedQuery) { mutableStateOf(false) }
    // Clears the floating dock as it is actually laid out, not a fixed 122dp that left the last
    // result under the glass with three-button navigation or large text.
    val bottomContentInset = floatingNavigationContentInset()
    StatusBarIconStyle(darkIcons = !palette.isDark)
    ScrollToTopOnReselect(component.listState)

    val inListPane = LocalInListPane.current
    LaunchedEffect(focusRequest, routeVisible, inListPane) {
        if (!routeVisible || inListPane) {
            focusManager.clearFocus(force = true)
            keyboard?.hide()
        } else if (consumeFocusRequest(focusRequest)) {
            fieldFocusRequester.requestFocus()
            keyboard?.show()
        }
    }

    val stickySearchBarVisible by remember(component.listState) {
        derivedStateOf { component.listState.firstVisibleItemIndex > 0 }
    }
    val stickyScope = rememberCoroutineScope()
    val searchBackdrop = rememberBackdropState()
    val showStickySearch = stickySearchBarVisible && state.query.isNotBlank()
    val reduceMotion = LocalAccessibilityOptions.current.reduceMotion
    val stickySourceLabel =
        when {
            sourceFilter == "servers" -> "媒体服务器"
            sourceFilter == "files" -> "文件来源"
            sourceFilter.startsWith("source:") ->
                fileSources.firstOrNull { "source:${it.id}" == sourceFilter }?.name ?: "文件来源"
            else -> "全部来源"
        }
    val stickyFilterCount = state.filterCount - if (state.type != SearchType.All) 1 else 0

    // Page-level light, in order: the skeleton sweep while the first results load, then the
    // handoff's own pulse and arrival sweep. Each draws only while its clock is running.
    Box(
        Modifier
            .fillMaxSize()
            .imePadding()
            .imeNestedScroll()
            .skeletonSweep(enabled = skeletonShown)
            .then(resultHandoff.page),
    ) {
        LazyColumn(
            state = component.listState,
            modifier = Modifier.fillMaxSize().statusBarsPadding()
                .backdropSource(searchBackdrop, record = { showStickySearch && routeVisible }),
            contentPadding = PaddingValues(top = Dimens.contentTop, bottom = bottomContentInset),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            motionItem(key = "search-field") {
                Column {
                    SearchField(
                        query = state.query,
                        onQueryChange = { store.accept(SearchIntent.QueryChanged(it)) },
                        onSubmit = { store.accept(SearchIntent.Submit) },
                        onClear = { store.accept(SearchIntent.Clear) },
                        focusRequester = fieldFocusRequester,
                        motion = resultHandoff.field,
                        iconMotion = resultHandoff.icon,
                        loading = requestShown,
                    )
                }
            }
            state.playlistName?.let { name ->
                motionItem(key = "search-playlist-banner") {
                    PlaylistBanner(
                        name = name,
                        onExit = { store.accept(SearchIntent.ExitPlaylist) },
                    )
                }
            }

            if (access.canManageServers && fileSources.isNotEmpty()) {
                motionItem(key = "search-source-filter") {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = Dimens.pageHorizontal),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val options =
                            listOf("all" to "全部来源", "servers" to "媒体服务器", "files" to "文件来源") +
                                fileSources.map { "source:${it.id}" to it.name }
                        items(options, key = { it.first }) { option ->
                            SearchFilterChoice(option.second, sourceFilter == option.first, {
                                sourceFilter =
                                    option.first
                                store.accept(
                                    SearchIntent.SetRemoteSearchEnabled(
                                        option.first == "all" || option.first == "servers",
                                    ),
                                )
                            })
                        }
                    }
                }
            }
            state.person?.let { person ->
                motionItem(key = "search-person-banner") {
                    PersonBanner(
                        person = person,
                        onClear = { store.accept(SearchIntent.SelectPerson(null)) },
                    )
                }
            }

            if (includeServers && skeletonShown) {
                motionItem(key = "search-skeleton") {
                    SearchSkeleton(compact = compactResults, perServer = !state.mergesServers)
                }
            }

            // Nothing typed yet: the chip row alone, no empty results heading.
            if (includeServers && (state.hasSearched || state.error != null) && !holdingResults) {
                motionItem(key = "search-results-heading") {
                    Column(
                        Modifier.padding(horizontal = Dimens.pageHorizontal).then(resultHandoff.item(key = "heading")),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        ResultsHeading(
                            types = availableTypes,
                            selected = state.type,
                            onSelectType = { store.accept(SearchIntent.SetType(it)) },
                            compact = compactResults,
                            onToggleCompact = { compactResults = !compactResults },
                            filters = state.filterCount - if (state.type != SearchType.All) 1 else 0,
                            onOpenFilters = {
                                focusManager.clearFocus(force = true)
                                keyboard?.hide()
                                filtersOpen = true
                            },
                        )
                        if (state.unavailableGroups.isNotEmpty() || state.emptyServerCount > 0) {
                            SearchCoverageNotice(
                                resultCount = visibleResultCount,
                                unavailable = state.unavailableGroups,
                                emptyServerCount = state.emptyServerCount,
                                expanded = coverageExpanded,
                                onToggle = { coverageExpanded = !coverageExpanded },
                                onOpenServerSettings = component.onOpenServerSettings,
                                onRetry = { store.accept(SearchIntent.RetryServer(it)) },
                                retryEnabled = !state.loading && state.query.trim() == state.searchedQuery,
                            )
                        } else {
                            Text(
                                if (visibleResultCount == 0) "媒体服务器搜索结果" else "媒体服务器 · $visibleResultCount 条结果",
                                style = AppTypography.caption.medium,
                                color = palette.sub2,
                                modifier = Modifier.padding(top = 2.dp, bottom = 6.dp),
                            )
                        }
                    }
                }
                when {
                    state.error != null ->
                        motionItem(key = "search-results-error") {
                            ErrorState(
                                message = state.error!!,
                                onRetry = { store.accept(SearchIntent.Retry) },
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = Dimens.pageHorizontal)
                                        .then(resultHandoff.item(key = "error")),
                                // The handoff already brings it in; its own rise on top moved it twice.
                                animateEntrance = false,
                            )
                        }

                    // 没有找到相关内容 — `400 12px Manrope`, `--pg-hint`, `padding:20px 0`.
                    visibleGroups.all { it.items.isEmpty() } &&
                        !state.loading &&
                        (!showFileSearch || fileResults.hits.isEmpty()) ->
                        motionItem(key = "search-results-empty") {
                            Box(
                                Modifier
                                    .padding(horizontal = Dimens.pageHorizontal)
                                    .then(resultHandoff.item(key = "empty")),
                            ) {
                                EmptyResults(
                                    filtered = state.type != SearchType.All,
                                    onShowAllTypes = { store.accept(SearchIntent.SetType(SearchType.All)) },
                                )
                            }
                        }

                    state.aggregated.isNotEmpty() ->
                        motionItemsIndexed(
                            items = visibleAggregated,
                            key = { _, group -> group.identity },
                            contentType = { _, _ -> "aggregated-search-result" },
                        ) { index, group ->
                            val recommended = group.recommended
                            ResultRow(
                                baseUrl = component.serverBaseUrl(recommended.serverId),
                                accessToken = component.serverAccessToken(recommended.serverId),
                                serverId = recommended.serverId,
                                item = recommended.item,
                                compact = compactResults,
                                sourceSummary =
                                    if (group.copies.size > 1) {
                                        "${group.copies.size} 个片源 · 推荐 ${recommended.serverName}"
                                    } else {
                                        null
                                    },
                                onClick = {
                                    component.onOpenItem(recommended.serverId, recommended.item.id)
                                },
                                liftMenu = {
                                    searchLiftMenu(
                                        component,
                                        recommended.serverId,
                                        recommended.item,
                                        group.copies,
                                        sharer,
                                    )
                                },
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = Dimens.pageHorizontal)
                                        .then(resultHandoff.item(index + 1, key = group.identity)),
                            )
                        }

                    else ->
                        motionItemsIndexed(
                            items = visibleGroups,
                            key = { _, group -> "server-results-${group.serverId}" },
                            contentType = { _, _ -> "server-search-group" },
                        ) { index, group ->
                            ServerGroup(
                                group = group,
                                baseUrl = component.serverBaseUrl(group.serverId),
                                accessToken = component.serverAccessToken(group.serverId),
                                compact = compactResults,
                                onOpenItem = {
                                    component.onOpenItem(group.serverId, it)
                                },
                                liftMenu = { item -> searchLiftMenu(component, group.serverId, item, sharer = sharer) },
                                onLoadMore = {
                                    store.accept(SearchIntent.LoadMore(group.serverId))
                                },
                                modifier =
                                    Modifier.padding(horizontal = Dimens.pageHorizontal).then(
                                        resultHandoff.item(
                                            index + 1,
                                            key = "server-results-${group.serverId}",
                                        ),
                                    ),
                            )
                        }
                }
            }

            if (showFileCoverage) {
                motionItem(key = "search-file-coverage") {
                    FileSourceSearchCoverage(fileResults, state.sort == SearchSort.RecentlyAdded)
                }
                motionItemsIndexed(
                    fileResults.hits,
                    key = { _, hit -> "indexed:${hit.id}" },
                    contentType = { _, _ -> "indexed-file-result" },
                ) { _, hit ->
                    FileSourceSearchResult(hit) {
                        if (component.access.value.canManageServers) {
                            component.fileSources.playIndexed(hit.source.id, hit.file.path)
                        }
                    }
                }
            }

            if (includeServers && state.people.isNotEmpty() && state.person == null) {
                motionItem(key = "search-people-toggle") {
                    com.yfuse.feature.library.LibraryAction(
                        if (showPeople) "收起相关人物" else "查看相关人物（${state.people.size}）",
                    ) { showPeople = !showPeople }
                }
                if (showPeople) {
                    motionItem(key = "search-people") {
                        PeopleRow(
                            people = state.people,
                            baseUrl = component::serverBaseUrl,
                            accessToken = component::serverAccessToken,
                            onSelect = { store.accept(SearchIntent.SelectPerson(it)) },
                        )
                    }
                }
            }

            if (!state.hasSearched && state.query.isBlank()) {
                motionItem(key = "search-recent") {
                    RecentSearches(
                        title = if (state.recent.isEmpty()) "试试搜索" else "搜索记录",
                        terms = state.recent.ifEmpty { suggestedTerms },
                        canEdit = state.recent.isNotEmpty(),
                        onSelect = { store.accept(SearchIntent.QueryChanged(it)) },
                        onForget = { store.accept(SearchIntent.ForgetRecent(it)) },
                        onClearAll = { store.accept(SearchIntent.ClearRecent) },
                    )
                }
            }
        }

        if (showStickySearch) {
            Row(
                Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = Dimens.pageHorizontal, vertical = 6.dp)
                    .shadow(GlassLift.control, AppShapes.pill)
                    .glassControlSurface(GlassSurfaceRole.Regular, AppShapes.pill, searchBackdrop)
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    Modifier
                        .weight(1f)
                        .heightIn(min = MinTouchTarget)
                        .pressable(
                            pressedScale = 0.98f,
                            focusShape = AppShapes.pill,
                            onClickLabel = "返回修改搜索词",
                            onClick = {
                                stickyScope.launch {
                                    component.listState.motionAwareScrollToItem(0, reduceMotion = reduceMotion)
                                    fieldFocusRequester.requestFocus()
                                    keyboard?.show()
                                }
                            },
                        ),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(AppIcons.Search, contentDescription = null, tint = palette.sub, modifier = Modifier.size(16.dp))
                    Text(
                        text =
                            if (access.canManageServers && fileSources.isNotEmpty()) {
                                "${state.query.trim()} · $stickySourceLabel"
                            } else {
                                state.query.trim()
                            },
                        style = AppTypography.body.medium,
                        color = palette.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (includeServers) {
                    val filterLabel = if (stickyFilterCount > 0) "筛选 $stickyFilterCount" else "筛选"
                    Box(
                        Modifier
                            .heightIn(min = MinTouchTarget)
                            .pressable(
                                pressedScale = 0.97f,
                                focusShape = AppShapes.pill,
                                onClickLabel = "打开筛选",
                                onClick = {
                                    focusManager.clearFocus(force = true)
                                    keyboard?.hide()
                                    filtersOpen = true
                                },
                            ).padding(horizontal = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            filterLabel,
                            style = AppTypography.caption.strong,
                            color = if (stickyFilterCount > 0) LocalAccentColors.current.accent else palette.sub,
                            maxLines = 1,
                        )
                    }
                }
            }
        }

        ActionToast(
            message = fileNotice ?: actionMessage,
            onDismiss = {
                component.fileSources.dismissNotice()
                component.flags.dismissMessage()
            },
        )
    }

    if (access.canManageServers) {
        fileLaunch?.let { prepared ->
            com.yfuse.feature.player.PlayerLauncher(
                prepared.items,
                prepared.startIndex,
                prepared.startPositionMs,
                onLaunched = component.fileSources::consumeLaunch,
            )
        }
    }

    if (filtersOpen) {
        SearchFilterSheet(
            state = state,
            onIntent = store::accept,
            playlistEditor = playlistEditor,
            onDismiss = { filtersOpen = false },
        )
    }
    SmartPlaylistDialogs(playlistEditor, onApply = { store.accept(SearchIntent.ApplyPlaylist(it)) })
}

/**
 * 浮起菜单 on a search result. Search results are snapshots, so the flags come through the
 * component, which remembers what was changed here since the search ran. A title found on more
 * than one server lists each copy, so holding and sliding opens the one wanted.
 */
private fun searchLiftMenu(
    component: SearchHomeComponent,
    serverId: String,
    listed: MediaItem,
    copies: List<CrossServerMediaHit> = emptyList(),
    sharer: PosterCardSharer? = null,
): LiftMenu {
    val item = component.flags.current(serverId, listed)
    val resumeTicks = item.resumePositionTicks?.takeIf { it > 0L && !item.played }
    // A series resolves its episode in 详情, which the card opens; it gets no play row here.
    val playable = item.type != "Series"
    return mediaItemLiftMenu(
        item = item,
        backdropUrl =
            EmbyImages.backdrop(
                component.serverBaseUrl(serverId),
                item,
                accessToken = component.serverAccessToken(serverId),
            ),
        onOpen = { component.onOpenItem(serverId, item.id) },
        actions =
            listOf(
                if (playable) {
                    listOfNotNull(
                        ItemAction(
                            label = if (resumeTicks != null) "继续播放" else "播放",
                            icon = AppIcons.Play,
                            detail = item.liftRemainingLabel(),
                            leavesPage = true,
                            onSelect = { component.onPlayItem(serverId, item.id, resumeTicks ?: 0L) },
                        ),
                        resumeTicks?.let {
                            ItemAction(
                                label = "从头播放",
                                icon = AppIcons.Refresh,
                                leavesPage = true,
                                onSelect = { component.onPlayItem(serverId, item.id, 0L) },
                            )
                        },
                    )
                } else {
                    emptyList()
                },
                listOfNotNull(
                    playedLiftAction(item.played) { component.flags.setPlayed(serverId, listed, it) },
                    favoriteLiftAction(item.isFavorite) { component.flags.setFavorite(serverId, listed, it) },
                    sharer?.let { share ->
                        shareLiftAction {
                            val poster =
                                EmbyImages.poster(
                                    component.serverBaseUrl(serverId),
                                    item,
                                    accessToken = component.serverAccessToken(serverId),
                                )
                            share.sharePosterCard(item.posterShareCard(poster))
                        }
                    },
                ),
                copies.takeIf { it.size > 1 }.orEmpty().map { copy ->
                    ItemAction(
                        label = "在 ${copy.serverName} 打开",
                        icon = AppIcons.Server,
                        leavesPage = true,
                        onSelect = { component.onOpenItem(copy.serverId, copy.item.id) },
                    )
                },
            ),
    )
}

/**
 * 筛选 — every filter the store already understands. Choices apply at once and the sheet stays
 * up, so several can be set in one visit; they last through new words and ✕ until 清除筛选
 * resets them all. 媒体库 and 风格 belong to one server, so they appear once one is picked here,
 * or straight away when there is only one.
 */
@Composable
private fun SearchFilterSheet(
    state: SearchState,
    onIntent: (SearchIntent) -> Unit,
    playlistEditor: SmartPlaylistEditorState,
    onDismiss: () -> Unit,
) {
    WidgetSheet("筛选", onDismiss, Modifier.fillMaxHeight(0.82f)) {
        Text(
            if (state.filterCount == 0) "全部内容 · 选择后即时生效" else "已选 ${state.filterCount} 项 · 更改即时生效",
            color = LocalPalette.current.sub2,
            style = AppTypography.caption.regular,
            modifier = Modifier.fillMaxWidth().padding(start = 2.dp, bottom = 16.dp),
        )
        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            if (state.hasSearched && state.error == null) {
                item(key = "saved-filters") {
                    SmartPlaylistShelf(
                        state = state,
                        onApply = { onIntent(SearchIntent.ApplyPlaylist(it)) },
                        embedded = true,
                        editorState = playlistEditor,
                        onOpenEditor = onDismiss,
                    )
                }
            }
            item(key = "type") {
                SearchFilterLabel("内容类型", state.type.label)
                SearchFilterChips {
                    SearchType.entries.forEach { type ->
                        SearchFilterChoice(type.label, state.type == type, { onIntent(SearchIntent.SetType(type)) })
                    }
                }
            }
            item(key = "watch-status") {
                SearchFilterLabel("观看状态", state.watchStatus.label)
                SearchFilterChips {
                    SearchWatchStatus.entries.forEach { status ->
                        SearchFilterChoice(
                            label = status.label,
                            selected = state.watchStatus == status,
                            onClick = { onIntent(SearchIntent.SetWatchStatus(status)) },
                        )
                    }
                }
            }
            item(key = "sort") {
                SearchFilterLabel("排序", state.sort.label)
                SearchFilterChips {
                    SearchSort.entries.forEach { sort ->
                        SearchFilterChoice(sort.label, state.sort == sort, { onIntent(SearchIntent.SetSort(sort)) })
                    }
                }
            }
            if (state.serverOptions.size > 1) {
                item(key = "server") {
                    SearchFilterLabel(
                        "服务器",
                        state.serverOptions.firstOrNull { it.id == state.serverId }?.label ?: "全部服务器",
                    )
                    SearchFilterGrid(state.serverOptions, state.serverId, "全部服务器") {
                        onIntent(SearchIntent.SetServer(it))
                    }
                }
            }
            if (state.libraryOptions.isNotEmpty()) {
                item(key = "library") {
                    SearchFilterLabel(
                        "媒体库",
                        state.libraryOptions.firstOrNull { it.id == state.libraryId }?.label ?: "全部媒体库",
                    )
                    SearchFilterGrid(state.libraryOptions, state.libraryId, "全部媒体库") {
                        onIntent(SearchIntent.SetLibrary(it))
                    }
                }
            }
            item(key = "year") {
                SearchFilterLabel("年份", state.year?.toString() ?: "不限")
                LazyRow(
                    modifier = Modifier.selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    // Keep the scroll anchor stable when another year is added to the list.
                    item(key = "year-any", contentType = "year-choice") {
                        SearchFilterChoice("不限", state.year == null, { onIntent(SearchIntent.SetYear(null)) })
                    }
                    items(state.yearOptions, key = { year -> "year-$year" }, contentType = { "year-choice" }) { year ->
                        SearchFilterChoice(
                            year.toString(),
                            state.year == year,
                            { onIntent(SearchIntent.SetYear(year)) },
                        )
                    }
                }
            }
            if (state.genreOptions.isNotEmpty()) {
                item(key = "genre") {
                    SearchFilterLabel("风格", state.genre ?: "全部")
                    SearchFilterChips {
                        SearchFilterChoice("全部", state.genre == null, { onIntent(SearchIntent.SetGenre(null)) })
                        state.genreOptions.forEach { genre ->
                            SearchFilterChoice(genre, state.genre == genre, { onIntent(SearchIntent.SetGenre(genre)) })
                        }
                    }
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(top = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            WidgetSecondaryButton(
                onClick = { onIntent(SearchIntent.ClearFilters) },
                modifier = Modifier.weight(1f),
                enabled = state.filterCount > 0,
            ) { Text("重置筛选") }
            WidgetPrimaryButton(
                onClick = overlayDismiss(onDismiss),
                modifier = Modifier.weight(1f),
            ) {
                Text("完成")
            }
        }
    }
}

/**
 * `--pg-card3` fill, `1px solid rgba(61,100,201,.4)`, `radius:20px`,
 * `padding:11px 16px`, `gap:8px`, `0 6px 18px rgba(90,120,180,.15)`.
 */
@Composable
internal fun SearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onClear: () -> Unit,
    focusRequester: FocusRequester,
    motion: Modifier = Modifier,
    iconMotion: Modifier = Modifier,
    loading: Boolean = false,
) {
    val palette = LocalPalette.current
    val accent = LocalAccentColors.current
    val shape = AppShapes.pill
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Dimens.pageHorizontal)
            .heightIn(min = 50.dp)
            .searchFieldArrival()
            // Keep the shadow stable while loading feedback animates inside the intact field.
            .shadow(Shadows.searchBarFocused, shape)
            .then(motion)
            .glassControlSurface(GlassSurfaceRole.Regular, shape)
            // The conditional clear action already owns a 48dp touch target. Vertical padding
            // here would add to that real layout height and make the field jump when text appears.
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(AppIcons.Search, null, tint = accent.accent, modifier = Modifier.size(15.dp).then(iconMotion))
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (query.isEmpty()) {
                Text("搜索电影、剧集、演员", style = AppTypography.body.regular, color = palette.sub2)
            }
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                textStyle = AppTypography.body.regular.copy(color = palette.text),
                cursorBrush = SolidColor(accent.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions =
                    KeyboardActions(
                        onSearch = {
                            onSubmit()
                            // The results land under the keyboard; pressing search means read them.
                            focusManager.clearFocus(force = true)
                            keyboard?.hide()
                        },
                    ),
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester)
                        .semantics { contentDescription = "搜索电影、剧集、演员" },
            )
        }
        // The field itself says the search is running: the same orb as every other loader,
        // at the end of the row where the answer will land.
        val reduce = LocalAccessibilityOptions.current.reduceMotion || !LocalRouteVisible.current
        AnimatedVisibility(
            visible = loading,
            enter = fadeIn(Motion.tween(if (reduce) 0 else Motion.QUICK)),
            exit = fadeOut(Motion.tween(if (reduce) 0 else Motion.QUICK)),
        ) {
            Box(Modifier.size(SearchFieldOrbSize), contentAlignment = Alignment.Center) {
                OrbProgress(size = SearchFieldOrbSize, contentDescription = "正在搜索")
            }
        }
        if (query.isNotEmpty()) {
            Icon(
                AppIcons.Close,
                contentDescription = "清空搜索",
                tint = palette.sub2,
                // 13dp was the smallest control in the app, and it sits at the end of a
                // text field the user is actively typing in.
                modifier =
                    Modifier
                        .pressable(onClick = onClear)
                        .touchTarget()
                        .size(13.dp),
            )
        }
    }
}

/** Types and presentation tools share a row; whole groups wrap when text needs the room. */
@Composable
private fun ResultsHeading(
    types: List<SearchType>,
    selected: SearchType,
    onSelectType: (SearchType) -> Unit,
    compact: Boolean,
    onToggleCompact: () -> Unit,
    filters: Int,
    onOpenFilters: () -> Unit,
) {
    val palette = LocalPalette.current
    val selection = rememberGlassSelectionStyle()
    FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        if (types.size > 1) {
            Row(
                Modifier.selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                types.forEach { type ->
                    YfChip(
                        label = type.label,
                        selected = type == selected,
                        onClick = { onSelectType(type) },
                        onClickLabel = "筛选 ${type.label}",
                    )
                }
            }
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                if (compact) "简介" else "紧凑",
                style = AppTypography.caption.strong,
                color = palette.sub,
                modifier =
                    Modifier
                        .pressable(
                            onClickLabel = if (compact) "显示结果简介" else "显示紧凑结果",
                            onClick = onToggleCompact,
                        ).touchTarget()
                        .padding(horizontal = 8.dp, vertical = 8.dp),
            )
            Row(
                Modifier
                    .pressableTarget(AppShapes.chip, onClickLabel = "打开筛选与已保存片单", onClick = onOpenFilters)
                    .then(if (filters > 0) Modifier.glassSelection(AppShapes.chip, selection) else Modifier)
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    if (filters > 0) "筛选 $filters" else "筛选",
                    style = AppTypography.caption.strong,
                    color = selection.contentColor,
                )
                Icon(AppIcons.ChevronDown, null, tint = selection.contentColor, modifier = Modifier.size(12.dp))
            }
        }
    }
}

/** Cast matches, newest kind of result first. Tapping one opens their titles. */
@Composable
private fun PeopleRow(
    people: List<PersonHit>,
    baseUrl: (String) -> String,
    accessToken: (String) -> String,
    onSelect: (PersonHit) -> Unit,
) {
    val palette = LocalPalette.current
    Column {
        Text(
            "演员",
            style = AppTypography.body.strong,
            color = palette.text,
            modifier =
                Modifier
                    .padding(horizontal = Dimens.pageHorizontal)
                    .padding(bottom = 10.dp),
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = Dimens.pageHorizontal),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            motionItems(people, key = { "${it.serverId}-${it.personId}" }) { person ->
                Column(
                    Modifier.width(64.dp).pressable { onSelect(person) },
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    // The image draws nothing when the server has no headshot, so the
                    // tinted disc underneath is what keeps the row's rhythm either way.
                    Box(
                        Modifier
                            .size(56.dp)
                            .clip(CircleShape)
                            .background(skeletonFill()),
                    ) {
                        FallbackImage(
                            urls =
                                listOf(
                                    EmbyImages.primary(
                                        baseUrl(person.serverId),
                                        person.personId,
                                        person.imageTag,
                                        maxHeight = 200,
                                        accessToken = accessToken(person.serverId),
                                    ),
                                ),
                            contentDescription = person.name,
                            // 56dp of face has nothing to resolve into.
                            progressive = false,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        person.name,
                        style = AppTypography.caption.strong,
                        color = palette.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

/** What the results are, once they stopped being a title search. */
@Composable
private fun PersonBanner(
    person: PersonHit,
    onClear: () -> Unit,
) {
    val palette = LocalPalette.current
    val accent = LocalAccentColors.current
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Dimens.pageHorizontal)
            .glass(AppShapes.chip, palette.card2, palette.border)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "${person.name} · ${person.serverName}",
            style = AppTypography.body.strong,
            color = palette.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            "返回搜索结果",
            style = AppTypography.caption.strong,
            color = accent.accent,
            modifier = Modifier.pressable(onClick = onClear).touchTarget(),
        )
    }
}

/**
 * Which smart playlist the results come from, and the way out of it. Its filters show in 筛选
 * like any others but belong to the playlist: 退出片单 drops them with it, as a new word or
 * clearing the search does.
 */
@Composable
private fun PlaylistBanner(
    name: String,
    onExit: () -> Unit,
) {
    val palette = LocalPalette.current
    val accent = LocalAccentColors.current
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Dimens.pageHorizontal)
            .glass(AppShapes.chip, palette.card2, palette.border)
            .padding(horizontal = Dimens.space.lg, vertical = Dimens.space.sm),
        horizontalArrangement = Arrangement.spacedBy(Dimens.space.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "智能片单 · $name",
            style = AppTypography.body.strong,
            color = palette.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            "退出片单",
            style = AppTypography.caption.strong,
            color = accent.accent,
            modifier = Modifier.pressable(onClick = onExit).touchTarget(),
        )
    }
}

/**
 * One server's block of results — its name, its state, then its titles, at the size 显示简介 /
 * 紧凑结果 has chosen for every result row.
 */
@Composable
private fun ServerGroup(
    group: ServerSearchGroup,
    baseUrl: String,
    accessToken: String,
    compact: Boolean,
    onOpenItem: (String) -> Unit,
    liftMenu: (MediaItem) -> LiftMenu,
    onLoadMore: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalPalette.current
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(bottom = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(if (group.error == null) Brand.Online else Brand.Offline),
                )
                Text(group.serverName, style = AppTypography.body.strong, color = palette.text)
            }
            Text(
                if (group.error == null) {
                    if (group.totalCount > group.items.size) {
                        "${group.items.size} / ${group.totalCount} 部"
                    } else {
                        "${group.items.size} 部"
                    }
                } else {
                    "连接失败"
                },
                style = AppTypography.caption.strong,
                color = palette.sub2,
            )
        }
        if (group.error != null) {
            Text(
                group.error,
                style = AppTypography.caption.regular,
                color = palette.hint,
                modifier = Modifier.fillMaxWidth().glass(AppShapes.card).padding(12.dp),
            )
        } else if (group.items.size > 1) {
            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                motionItemsIndexed(
                    items = group.items,
                    key = { index, item ->
                        mediaLazyItemKey("search:${group.serverId}", index, item.id)
                    },
                ) { _, item ->
                    ResultRow(
                        baseUrl = baseUrl,
                        accessToken = accessToken,
                        serverId = group.serverId,
                        item = item,
                        compact = compact,
                        onClick = { onOpenItem(item.id) },
                        liftMenu = { liftMenu(item) },
                        modifier = Modifier.width(SearchResultCardWidth),
                    )
                }
            }
        } else {
            group.items.forEach { item ->
                ResultRow(
                    baseUrl = baseUrl,
                    accessToken = accessToken,
                    serverId = group.serverId,
                    item = item,
                    compact = compact,
                    onClick = { onOpenItem(item.id) },
                    liftMenu = { liftMenu(item) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        if (group.canLoadMore || group.loadingMore || group.loadMoreError != null) {
            val accent = LocalAccentColors.current
            Row(
                Modifier
                    .fillMaxWidth()
                    .pressableTarget(
                        AppShapes.chip,
                        enabled = !group.loadingMore,
                        onClickLabel = if (group.loadMoreError == null) "加载更多结果" else "重试加载更多",
                        onClick = onLoadMore,
                    ).glass(AppShapes.chip, palette.card2, palette.border)
                    .padding(horizontal = 14.dp, vertical = 9.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (group.loadingMore) {
                    OrbProgress(size = OrbProgressDefaults.Inline, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                }
                Text(
                    when {
                        group.loadingMore -> "正在加载更多…"
                        group.loadMoreError != null -> "加载失败，点击重试"
                        else -> "加载更多（还剩 ${group.totalCount - group.items.size} 部）"
                    },
                    style = AppTypography.caption.strong,
                    color = if (group.loadMoreError == null) accent.accent else palette.sub,
                )
            }
        }
    }
}

/** Keeps empty/offline servers out of the main result stream without hiding coverage. */
@Composable
private fun SearchCoverageNotice(
    resultCount: Int,
    onRetry: (String?) -> Unit,
    retryEnabled: Boolean,
    unavailable: List<ServerSearchGroup>,
    emptyServerCount: Int,
    expanded: Boolean,
    onToggle: () -> Unit,
    onOpenServerSettings: () -> Unit,
) {
    val palette = LocalPalette.current
    val accent = LocalAccentColors.current
    val hiddenCount = unavailable.size + emptyServerCount
    val coverageInset = 12.dp
    val groupShape = AppShapes.card.inset(coverageInset)
    val disclosure = rememberDisclosureProgress(expanded)
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                if (resultCount == 0) "搜索结果" else "$resultCount 条结果",
                style = AppTypography.caption.medium,
                color = palette.sub2,
            )
            Row(
                Modifier
                    .weight(1f)
                    .pressable(
                        onClickLabel = if (expanded) "收起服务器搜索状态" else "查看 $hiddenCount 台无结果或不可用服务器",
                        onClick = onToggle,
                    ).touchTarget()
                    .padding(start = 6.dp, end = 2.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "$hiddenCount 台未返回结果",
                    style = AppTypography.caption.regular,
                    color = palette.sub2,
                    modifier = Modifier.weight(1f, fill = false),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.width(4.dp))
                Icon(
                    AppIcons.ChevronRight,
                    contentDescription = null,
                    tint = palette.sub2,
                    modifier = Modifier.size(12.dp).graphicsLayer { rotationZ = disclosure.value * 90f },
                )
            }
        }
        DisclosureContent(expanded, disclosure) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(AppShapes.card)
                    .background(palette.card2)
                    .border(Dimens.hairline, palette.border, AppShapes.card)
                    .padding(coverageInset),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (emptyServerCount > 0) {
                    Text(
                        "$emptyServerCount 台服务器没有匹配内容",
                        style = AppTypography.caption.regular,
                        color = palette.hint,
                    )
                }
                if (unavailable.size > 1) {
                    SettingRow(
                        "重试失败服务器",
                        "保留已有结果",
                        enabled = retryEnabled && unavailable.any { !it.retrying },
                        onClick = { onRetry(null) },
                    )
                }
                unavailable.forEach { group ->
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(groupShape)
                            .background(palette.card3)
                            .border(Dimens.hairline, palette.border, groupShape)
                            .padding(horizontal = 11.dp, vertical = 9.dp),
                    ) {
                        SettingRow(
                            "重试此服务器",
                            if (group.retrying) "正在重试…" else "重新连接并搜索",
                            enabled = retryEnabled,
                            loading = group.retrying,
                            onClick = { onRetry(group.serverId) },
                        )
                        Text(
                            group.serverName,
                            style = AppTypography.caption.strong,
                            color = palette.text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            group.error.orEmpty(),
                            style = AppTypography.caption.regular,
                            color = palette.hint,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (unavailable.isNotEmpty()) {
                    Text(
                        "前往「服务器」检查登录",
                        style = AppTypography.caption.strong,
                        color = accent.accent,
                        modifier =
                            Modifier
                                .align(Alignment.End)
                                .pressable(
                                    onClickLabel = "前往服务器设置重新登录",
                                    onClick = onOpenServerSettings,
                                ).touchTarget(),
                    )
                }
            }
        }
    }
}

/**
 * Nothing matched. Narrowed to one type, the way out is to widen it again, one tap from here
 * rather than back up at the chips. The search handoff already brings this in, so the hint's
 * own entrance stays off.
 */
@Composable
private fun EmptyResults(
    filtered: Boolean,
    onShowAllTypes: () -> Unit,
) {
    if (filtered) {
        PageHint(
            "这个类型下没有匹配的内容",
            modifier = Modifier.fillMaxWidth(),
            actionLabel = "查看全部类型",
            onAction = onShowAllTypes,
            icon = AppIcons.Search,
            animateEntrance = false,
        )
    } else {
        PageHint(
            "所有服务器中都没有找到相关内容\n试试片名的一部分",
            modifier = Modifier.fillMaxWidth(),
            icon = AppIcons.Search,
            animateEntrance = false,
        )
    }
}

/**
 * Result-shaped placeholders while the servers answer, in the shape the answer will take: the
 * merged list's rows, or a server's heading over its reel of cards when results come grouped
 * by server, each at the size 显示简介 / 紧凑结果 has chosen. A placeholder of any other shape
 * is replaced by a page that jumps.
 *
 * The spinner this replaces was pinned 110dp below the status bar and floated over the
 * page, so it landed on top of whatever results were already there.
 */
@Composable
private fun SearchSkeleton(
    compact: Boolean,
    perServer: Boolean,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Dimens.pageHorizontal),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SkeletonBlock(Modifier.width(72.dp).height(12.dp), shape = AppShapes.micro)
        if (perServer) {
            Row(
                Modifier.fillMaxWidth().padding(bottom = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SkeletonBlock(Modifier.size(6.dp), shape = CircleShape)
                    SkeletonBlock(Modifier.width(88.dp).height(13.dp), shape = AppShapes.micro, phaseMs = 60)
                }
                SkeletonBlock(Modifier.width(36.dp).height(10.dp), shape = AppShapes.micro, phaseMs = 120)
            }
            // The reel's first card, and the next peeking past the edge as it will on the real one.
            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                userScrollEnabled = false,
            ) {
                items(2) { card ->
                    SkeletonResultRow(
                        compact = compact,
                        phaseMs = SKELETON_PHASE_STEP_MS * card,
                        modifier = Modifier.width(SearchResultCardWidth),
                    )
                }
            }
        } else {
            // Rows breathe one after another down the page, and the lines inside a row after
            // its poster, so the placeholder reads as a wave rather than a blink.
            repeat(3) { row ->
                SkeletonResultRow(
                    compact = compact,
                    phaseMs = SKELETON_PHASE_STEP_MS * row,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

/** One [ResultRow] in placeholder form: the same card, padding and poster size. */
@Composable
private fun SkeletonResultRow(
    compact: Boolean,
    phaseMs: Int,
    modifier: Modifier = Modifier,
) {
    val palette = LocalPalette.current
    Row(
        modifier
            .clip(AppShapes.card)
            .background(palette.card)
            .border(Dimens.hairline, palette.border, AppShapes.card)
            .padding(resultCardInset),
        horizontalArrangement = Arrangement.spacedBy(11.dp),
    ) {
        SkeletonBlock(
            Modifier
                .width(if (compact) SearchCompactPosterWidth else SearchPosterWidth)
                .height(if (compact) SearchCompactPosterHeight else SearchPosterHeight),
            shape = resultPosterShape,
            phaseMs = phaseMs,
        )
        Column(
            Modifier.weight(1f).padding(top = 4.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SkeletonBlock(Modifier.fillMaxWidth().height(13.dp), shape = AppShapes.micro, phaseMs = phaseMs + 60)
            SkeletonBlock(Modifier.width(80.dp).height(10.dp), shape = AppShapes.micro, phaseMs = phaseMs + 120)
            // The synopsis only the full row carries.
            if (!compact) {
                SkeletonBlock(Modifier.fillMaxWidth().height(10.dp), shape = AppShapes.micro, phaseMs = phaseMs + 180)
                SkeletonBlock(
                    Modifier.fillMaxWidth(0.7f).height(10.dp),
                    shape = AppShapes.micro,
                    phaseMs = phaseMs + 240,
                )
            }
        }
    }
}

/**
 * Result row — poster, identity, and as much of the synopsis as the row can hold.
 *
 * The poster is [SearchPosterWidth]×[SearchPosterHeight]. It was 60×90, which is a
 * thumbnail: at that size a poster is a coloured rectangle, and a poster is how most
 * people recognise a title they have already seen. The synopsis is the other half —
 * search across several servers returns near-identical names (a remake, a series and its
 * film, two cuts of one title), and the two lines that say what the thing actually is
 * were only available by opening each one in turn.
 *
 * Both lines are optional. The row is at least the poster's height and can grow with its
 * metadata, including the rating displayed beside the artwork.
 */
@Composable
private fun ResultRow(
    baseUrl: String,
    accessToken: String,
    serverId: String,
    item: MediaItem,
    sourceSummary: String? = null,
    compact: Boolean = false,
    onClick: () -> Unit,
    liftMenu: (() -> LiftMenu)? = null,
    modifier: Modifier = Modifier,
) {
    val palette = LocalPalette.current
    val accent = LocalAccentColors.current
    val sharedKey = MediaSharedElementKey(serverId, item.id)
    // The poster below carries the shared-element key, but the row's click never registered it,
    // so the artwork was the one poster in the app that did not grow into 详情.
    val open = sharedMediaOnClick(sharedKey, sourceShape = resultPosterShape, onClick = onClick)
    val artwork = remember { LiftAnchor() }
    val posterUrl = EmbyImages.poster(baseUrl, item, maxHeight = 360, accessToken = accessToken)
    val rating = item.communityRating?.let { MediaRating(RatingSource.Library, it) }?.takeIf { it.valid }
    Row(
        modifier
            .liftable(
                menu = liftMenu?.let { build -> { build().withArtwork(listOfNotNull(posterUrl)) } },
                anchor = artwork,
                onOpen = open,
            ).pressable(onClick = open)
            .clip(AppShapes.card)
            .background(palette.card)
            .border(Dimens.hairline, palette.border, AppShapes.card)
            .padding(resultCardInset),
        horizontalArrangement = Arrangement.spacedBy(11.dp),
    ) {
        Poster(
            url = posterUrl,
            // Results are grouped per server, and the same server added under two
            // accounts is two groups holding the same item ids. A shared-element key
            // repeated within one screen leaves one of its copies undrawn, so the group
            // it belongs to is part of the key.
            modifier =
                Modifier
                    .liftAnchor(artwork)
                    .width(
                        if (compact) SearchCompactPosterWidth else SearchPosterWidth,
                    ).height(if (compact) SearchCompactPosterHeight else SearchPosterHeight),
            shape = resultPosterShape,
            sharedTransitionKey = sharedKey,
            fitNarrow = true,
        )
        Column(
            Modifier
                .weight(1f)
                .heightIn(min = if (compact) SearchCompactPosterHeight else SearchPosterHeight)
                .padding(vertical = 2.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Text(
                    item.title,
                    style = AppTypography.body.strong,
                    color = palette.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                // Beside the title rather than centred down the right edge: on a row this
                // tall a vertically centred chip floats away from the thing it labels.
                Text(
                    if (item.type == "Series") "剧集" else "影片",
                    style = AppTypography.caption.strong,
                    color = accent.accent,
                    maxLines = 1,
                    modifier =
                        Modifier
                            .clip(AppShapes.thumb)
                            .background(accent.container)
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
            sourceSummary?.let { summary ->
                Spacer(Modifier.height(5.dp))
                Row(
                    Modifier
                        .clip(AppShapes.chip)
                        .background(accent.container)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        AppIcons.Cloud,
                        contentDescription = null,
                        tint = accent.accent,
                        modifier = Modifier.size(11.dp),
                    )
                    Text(
                        summary,
                        style = AppTypography.caption.strong,
                        color = accent.accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (item.subtitle != null) {
                Spacer(Modifier.height(4.dp))
                Text(
                    item.subtitle,
                    style = AppTypography.caption.regular,
                    color = palette.sub2,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            rating?.let {
                Spacer(Modifier.height(4.dp))
                RatingBadges(listOf(it))
            }
            item.overview?.takeIf { !compact && it.isNotBlank() }?.let { overview ->
                Spacer(Modifier.height(6.dp))
                Text(
                    overview,
                    style = AppTypography.caption.reading,
                    color = palette.sub,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** Search-result poster. A 2:3 crop, large enough to be recognised rather than counted. */
private val SearchPosterWidth = 76.dp
private val resultCardInset = 8.dp
private val resultPosterShape = AppShapes.card.inset(resultCardInset)

/** The loader at the end of the field: the orb's ring needs a little more room than a 15dp glyph. */
private val SearchFieldOrbSize = 18.dp
private val SearchPosterHeight = 114.dp

/** 紧凑结果's poster, the same 2:3, for rows that leave the synopsis out. */
private val SearchCompactPosterWidth = 52.dp
private val SearchCompactPosterHeight = 78.dp

/**
 * A card in a server's result reel. Widened with the poster and the synopsis: at the old
 * 270dp the two lines of copy were about ten characters each, which is a column, not a
 * sentence. The next card still peeks past the edge, which is what says the row scrolls.
 */
private val SearchResultCardWidth = 300.dp

/**
 * 搜索记录 chips, plus the suggestions shown before there is any history.
 *
 * Removing one term used to be a long-press with nothing on screen to suggest it. 编辑
 * turns the row into chips that each carry a ×, so the action is visible and still costs
 * the row no space while it is not being used. The long-press is kept for anyone who
 * already knows it.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun RecentSearches(
    title: String,
    terms: List<String>,
    canEdit: Boolean,
    onSelect: (String) -> Unit,
    onForget: (String) -> Unit,
    onClearAll: () -> Unit,
) {
    val palette = LocalPalette.current
    var editing by remember { mutableStateOf(false) }
    // 清空 sits one chip away from 编辑 and wipes every term at once, with no way back.
    var confirmClear by remember { mutableStateOf(false) }
    // History emptied while the row was in edit mode has nothing left to edit.
    LaunchedEffect(canEdit) { if (!canEdit) editing = false }
    Column(Modifier.padding(horizontal = Dimens.pageHorizontal)) {
        Row(
            Modifier.fillMaxWidth().padding(bottom = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, style = AppTypography.body.strong, color = palette.text)
            if (canEdit) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    HistoryAction(
                        label = if (editing) "完成" else "编辑",
                        accent = editing,
                        onClick = { editing = !editing },
                    )
                    HistoryAction(label = "清空", accent = false, onClick = { confirmClear = true })
                }
            }
        }
        if (confirmClear) {
            ConfirmDialog(
                title = "清空搜索记录？",
                message = "将删除全部 ${terms.size} 条搜索记录，删除后不能恢复。",
                confirmLabel = "确认清空",
                destructive = true,
                onConfirm = {
                    confirmClear = false
                    onClearAll()
                },
                onDismiss = { confirmClear = false },
            )
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            terms.forEach { term ->
                val actionFocus = rememberTouchTargetFocus(AppShapes.chip)
                Row(
                    Modifier
                        .pressable(
                            focusShape = actionFocus,
                            onClickLabel = if (editing) "删除搜索记录" else "搜索",
                            onLongClick = { if (canEdit) onForget(term) },
                            onLongClickLabel = if (canEdit) "删除搜索记录" else null,
                            onClick = { if (editing) onForget(term) else onSelect(term) },
                        ).touchTarget(focus = actionFocus)
                        .glass(AppShapes.chip, palette.card2)
                        .padding(horizontal = 13.dp, vertical = 7.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        term,
                        style = AppTypography.caption.medium,
                        color = palette.body,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (editing) {
                        Icon(
                            AppIcons.Close,
                            contentDescription = "删除「$term」",
                            tint = palette.sub2,
                            modifier = Modifier.size(10.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HistoryAction(
    label: String,
    accent: Boolean,
    onClick: () -> Unit,
) {
    val palette = LocalPalette.current
    val accentColors = LocalAccentColors.current
    Text(
        label,
        style = AppTypography.caption.strong,
        color = if (accent) accentColors.accent else palette.sub2,
        modifier =
            Modifier
                .pressableTarget(AppShapes.chip, onClick = onClick)
                .glass(
                    shape = AppShapes.chip,
                    fill = if (accent) accentColors.container else palette.card2,
                    border = if (accent) glassControlHighlight(accentColors, palette.isDark) else palette.border,
                ).padding(horizontal = 11.dp, vertical = 6.dp),
    )
}
