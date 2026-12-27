package com.yfuse.feature.personal

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.yfuse.app.systemNavigationContentInset
import com.yfuse.core.designsystem.AppIcons
import com.yfuse.core.designsystem.AppShapes
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.DialogPresence
import com.yfuse.core.designsystem.Dimens
import com.yfuse.core.designsystem.ErrorState
import com.yfuse.core.designsystem.FallbackImage
import com.yfuse.core.designsystem.GlassDialog
import com.yfuse.core.designsystem.ItemAction
import com.yfuse.core.designsystem.LocalAccentColors
import com.yfuse.core.designsystem.LocalAccessibilityOptions
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.MediaSharedElementKey
import com.yfuse.core.designsystem.Motion
import com.yfuse.core.designsystem.SwipeActionsRow
import com.yfuse.core.designsystem.Tips
import com.yfuse.core.designsystem.YfButton
import com.yfuse.core.designsystem.YfButtonTone
import com.yfuse.core.designsystem.YfFormField
import com.yfuse.core.designsystem.motionItems
import com.yfuse.core.designsystem.pressable
import com.yfuse.core.designsystem.sharedMediaArtwork
import com.yfuse.core.designsystem.sharedMediaOnClick
import com.yfuse.core.model.MediaServerKind
import com.yfuse.core.model.SavedServer
import com.yfuse.core.network.EmbyImages
import com.yfuse.core.network.TmdbImages
import com.yfuse.core.personal.PersonalCollection
import com.yfuse.core.personal.PersonalEntry
import com.yfuse.core.personal.PersonalMediaRef
import com.yfuse.feature.profile.LocalSettingsShowBackButton
import com.yfuse.core.designsystem.ThemeIcon as Icon
import com.yfuse.core.designsystem.ThemeText as Text

internal val PersonalContentTabs =
    listOf(PersonalCenterTab.WatchLater, PersonalCenterTab.Favorites, PersonalCenterTab.History)

/** The profile's own titles, separate from its settings and the servers' current lists. */
@Composable
internal fun PersonalContentScreen(
    state: PersonalCenterState,
    onIntent: (PersonalCenterIntent) -> Unit,
    servers: List<SavedServer>,
    onBack: () -> Unit,
    onOpenMedia: (PersonalMediaRef) -> Unit,
    initialTab: PersonalCenterTab,
    onSwipeable: (Boolean) -> Unit,
    onBrowse: (() -> Unit)?,
) {
    val library = state.library
    val contentScope = state.scopeToken
    var tab by rememberSaveable(contentScope, initialTab) { mutableStateOf(initialTab) }
    var query by rememberSaveable(contentScope) { mutableStateOf("") }
    var searching by rememberSaveable(contentScope) { mutableStateOf(false) }
    var tools by remember(contentScope) { mutableStateOf(false) }
    var selectedEntry by remember(contentScope) { mutableStateOf<PersonalEntry?>(null) }
    val collections = listOf(library.watchLater, library.favorites, library.history)
    val canImport = state.canImport && servers.any { it.kind != MediaServerKind.Plex }
    val selectedIndex = PersonalContentTabs.indexOf(tab).coerceAtLeast(0)
    val pending = state.pendingRemoval?.identity
    val visible =
        remember(collections[selectedIndex], pending, query) {
            collections[selectedIndex].filter {
                it.identity != pending &&
                    it.media.title.contains(query.trim(), ignoreCase = true)
            }
        }
    val counts = remember(collections, pending) { collections.map { list -> list.count { it.identity != pending } } }
    val recent =
        remember(library.history, pending, tab, query, library.activeProfile.id, visible.isEmpty()) {
            if (visible.isNotEmpty() || tab == PersonalCenterTab.History || query.isNotBlank()) {
                emptyList()
            } else {
                personalRecentEntries(library.history, library.activeProfile.id, pending)
            }
        }
    SideEffect { onSwipeable(visible.isNotEmpty()) }
    val watchLaterScroll = rememberSaveable(contentScope, saver = LazyListState.Saver) { LazyListState() }
    val favoritesScroll = rememberSaveable(contentScope, saver = LazyListState.Saver) { LazyListState() }
    val historyScroll = rememberSaveable(contentScope, saver = LazyListState.Saver) { LazyListState() }
    val searchScroll = rememberSaveable(contentScope, saver = LazyListState.Saver) { LazyListState() }
    val scroll =
        if (query.isNotBlank()) {
            searchScroll
        } else {
            listOf(
                watchLaterScroll,
                favoritesScroll,
                historyScroll,
            )[selectedIndex]
        }
    Column(Modifier.fillMaxSize().statusBarsPadding().imePadding()) {
        PersonalContentHeader(
            profileName = library.activeProfile.name,
            onBack = onBack,
            searching = searching,
            onSearch = {
                searching = !searching
                if (!searching) query = ""
            },
            canImport = canImport,
            onTools = { tools = true },
        )
        PersonalContentFilters(tab, counts) { tab = it }
        if (searching) {
            YfFormField(
                value = query,
                onValueChange = { query = it },
                label = "搜索${tab.label}",
                modifier = Modifier.fillMaxWidth().padding(horizontal = Dimens.pageHorizontal, vertical = 6.dp),
            )
        }
        LazyColumn(
            state = scroll,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(top = 18.dp, bottom = systemNavigationContentInset()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            state.message?.let { notice -> item(key = "personal-message") { PersonalContentNotice(notice) } }
            state.failure?.let { failed ->
                item(key = "personal-error") {
                    ErrorState(failed, { onIntent(PersonalCenterIntent.RetryFailure) }, Modifier.fillMaxWidth())
                }
            }
            library.error?.takeIf { it != state.failure }?.let { failed ->
                item(key = "personal-library-error") { PersonalContentNotice(failed, error = true) }
            }
            if (visible.isEmpty() && state.failure == null && library.error == null) {
                item(key = "personal-empty") {
                    PersonalEmptyPanel(
                        tab = tab,
                        query = query,
                        canImport = canImport,
                        browseLabel = if (servers.isEmpty()) "添加服务器" else "浏览媒体库",
                        onBrowse = onBrowse,
                        onAction = { if (query.isNotBlank()) query = "" else tools = true },
                    )
                }
                if (recent.isNotEmpty()) {
                    item(key = "personal-recent") {
                        RecentShelf(recent, servers, onOpenMedia, onAll = { tab = PersonalCenterTab.History })
                    }
                }
            }
            motionItems(visible, key = { it.identity }) { entry ->
                PersonalContentCard(
                    entry = entry,
                    servers = servers,
                    onOpen = { onOpenMedia(entry.media) },
                    onOptions = { selectedEntry = entry },
                    onRemove = { onIntent(PersonalCenterIntent.RemoveEntry(entry)) },
                )
            }
        }
    }
    PersonalContentTools(tools, state, servers, onIntent) { tools = false }
    PersonalEntryOptions(selectedEntry, onOpenMedia, onIntent) { selectedEntry = null }
}

@Composable
private fun PersonalContentHeader(
    profileName: String,
    onBack: () -> Unit,
    searching: Boolean,
    onSearch: () -> Unit,
    canImport: Boolean,
    onTools: () -> Unit,
) {
    val palette = LocalPalette.current
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (LocalSettingsShowBackButton.current) ContentIconButton(AppIcons.ChevronLeft, "返回", onBack)
        Column(Modifier.weight(1f).padding(start = 6.dp)) {
            Text("我的片单", style = AppTypography.hero.strong, color = palette.text)
            if (profileName.isNotBlank() && profileName != "个人") {
                Text(
                    profileName,
                    style = AppTypography.body.medium,
                    color = palette.sub,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        ContentIconButton(
            if (searching) AppIcons.Close else AppIcons.Search,
            if (searching) "收起搜索" else "搜索片单",
            onSearch,
        )
        if (canImport) ContentIconButton(AppIcons.Download, "导入片单", onTools)
    }
}

@Composable
private fun PersonalContentFilters(
    selected: PersonalCenterTab,
    counts: List<Int>,
    onSelect: (PersonalCenterTab) -> Unit,
) {
    val palette = LocalPalette.current
    val accent = LocalAccentColors.current.accent
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Dimens.pageHorizontal)
            .height(IntrinsicSize.Min)
            .selectableGroup()
            .drawBehind {
                drawRect(
                    palette.border,
                    Offset(0f, size.height - 1.dp.toPx()),
                    Size(size.width, 1.dp.toPx()),
                )
            },
    ) {
        PersonalContentTabs.forEachIndexed { index, tab ->
            val active = tab == selected
            val label = tab.label
            FlowRow(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .heightIn(min = 48.dp)
                    .pressable(role = Role.Tab, onClickLabel = label, onClick = { onSelect(tab) })
                    .semantics {
                        contentDescription = "$label，${counts[index]} 项"
                        this.selected = active
                    }.drawBehind {
                        if (active) {
                            val w = 32.dp.toPx()
                            drawRect(
                                accent,
                                Offset((size.width - w) / 2, size.height - 3.dp.toPx()),
                                Size(w, 3.dp.toPx()),
                            )
                        }
                    }.padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.Center,
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    label,
                    style = if (active) AppTypography.synopsisReading else AppTypography.synopsisPreview,
                    color = if (active) palette.text else palette.sub,
                )
                Text(
                    counts[index].toString(),
                    style = AppTypography.body.strong,
                    color = if (active) accent else palette.sub,
                    maxLines = 1,
                    modifier =
                        Modifier
                            .background((if (active) accent else palette.sub).copy(alpha = 0.10f), AppShapes.pill)
                            .padding(horizontal = 7.dp, vertical = 2.dp),
                )
            }
        }
    }
}

@Composable
private fun PersonalContentCard(
    entry: PersonalEntry,
    servers: List<SavedServer>,
    onOpen: () -> Unit,
    onOptions: () -> Unit,
    onRemove: () -> Unit,
) {
    val palette = LocalPalette.current
    val media = entry.media
    val sharedKey =
        media.serverId?.takeIf { it.isNotBlank() }?.let { server ->
            media.serverItemId?.takeIf { it.isNotBlank() }?.let { MediaSharedElementKey(server, it) }
        }
    val openPoster = sharedMediaOnClick(sharedKey, AppShapes.card, onOpen)
    SwipeActionsRow(
        modifier = Modifier.padding(horizontal = Dimens.pageHorizontal),
        tipId = Tips.SWIPE_ROW_HISTORY,
        trailing =
            ItemAction(
                "移除",
                AppIcons.Close,
                destructive = true,
                undoable = true,
                id = "personal.remove",
                onSelect = onRemove,
            ),
    ) { actions ->
        Row(
            Modifier.fillMaxWidth().background(palette.card2, AppShapes.card).padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                actions
                    .weight(
                        1f,
                    ).pressable(
                        onClickLabel = "查看作品",
                        onLongClick = onOptions,
                        onLongClickLabel = "作品操作",
                        onClick = openPoster,
                    ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                PersonalContentPoster(entry.media, servers, sharedKey)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        entry.media.title,
                        style = AppTypography.body.strong,
                        color = palette.text,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val metadata =
                        listOfNotNull(
                            entry.media.year?.toString(),
                            personalMediaTypeLabel(entry.media.mediaType),
                        ).joinToString(" · ")
                    if (metadata.isNotEmpty()) {
                        Text(
                            metadata,
                            style = AppTypography.caption.regular,
                            color = palette.sub2,
                        )
                    }
                    if (entry.collection == PersonalCollection.History) PersonalHistoryProgress(entry)
                }
            }
            // A focused remote or keyboard can reach removal without performing a swipe.
            ContentIconButton(AppIcons.More, "${entry.media.title}的操作", onOptions)
        }
    }
}

@Composable
private fun PersonalContentPoster(
    media: PersonalMediaRef,
    servers: List<SavedServer>,
    sharedKey: MediaSharedElementKey?,
) {
    val palette = LocalPalette.current
    val urls = remember(media, servers) { personalPosterUrls(media, servers) }
    Box(
        Modifier
            .size(width = 64.dp, height = 96.dp)
            .sharedMediaArtwork(sharedKey, AppShapes.card, urls)
            .clip(AppShapes.card)
            .background(palette.card3),
        contentAlignment = Alignment.Center,
    ) {
        Icon(AppIcons.Bookmark, null, tint = palette.sub2, modifier = Modifier.size(24.dp))
        FallbackImage(urls, null, Modifier.fillMaxSize())
    }
}

private fun personalPosterUrls(
    media: PersonalMediaRef,
    servers: List<SavedServer>,
): List<String?> {
    val server = servers.firstOrNull { it.id == media.serverId }
    // Personal references retain item identity, not Plex's artwork path; never request an
    // Emby endpoint on a Plex server just to fill a poster slot.
    val serverPoster =
        server?.takeUnless { it.kind == MediaServerKind.Plex }?.let {
            EmbyImages.primary(
                it.baseUrl,
                media.serverItemId.orEmpty(),
                tag = null,
                maxHeight = 220,
                accessToken = it.accessToken,
            )
        }
    return listOf(serverPoster, TmdbImages.poster(media.posterPath, "w185"), TmdbImages.media(media.posterPath, "w185"))
}

private fun personalMediaTypeLabel(type: String): String? =
    when (type.lowercase()) {
        "movie" -> "电影"
        "series", "tv" -> "剧集"
        "episode" -> "单集"
        "season" -> "季"
        else -> null
    }

@Composable
private fun PersonalHistoryProgress(entry: PersonalEntry) {
    val palette = LocalPalette.current
    val position = entry.positionMs.coerceAtLeast(0L)
    val minutes = position / 60_000
    val seconds = (position / 1_000 % 60).toString().padStart(2, '0')
    Text(
        if (entry.completed) "已看完" else "看到 $minutes:$seconds",
        style = AppTypography.caption.regular,
        color = palette.sub,
    )
    if (entry.durationMs > 0L) {
        val progress = if (entry.completed) 1f else (position.toDouble() / entry.durationMs).toFloat().coerceIn(0f, 1f)
        val displayed =
            animateFloatAsState(
                progress,
                Motion.settle(LocalAccessibilityOptions.current.reduceMotion),
                label = "historyProgress",
            )
        val ink = LocalAccentColors.current.accent
        Box(
            Modifier
                .fillMaxWidth()
                .height(3.dp)
                .clip(AppShapes.track)
                .background(palette.card3),
        ) {
            Box(
                Modifier.fillMaxSize().drawBehind {
                    val width = size.width * displayed.value.coerceIn(0f, 1f)
                    val left = if (layoutDirection == LayoutDirection.Rtl) size.width - width else 0f
                    drawRect(ink, Offset(left, 0f), Size(width, size.height))
                },
            )
        }
    }
}

@Composable
private fun ContentIconButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    Box(
        Modifier.size(48.dp).pressable(onClickLabel = label, label = label, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, null, tint = LocalPalette.current.text, modifier = Modifier.size(22.dp))
    }
}

@Composable
private fun PersonalContentNotice(
    notice: String,
    error: Boolean = false,
) {
    Text(
        notice,
        style = AppTypography.caption.regular,
        color = if (error) LocalPalette.current.error else LocalPalette.current.sub2,
        modifier = Modifier.padding(horizontal = Dimens.pageHorizontal),
    )
}

internal fun personalRecentEntries(
    history: List<PersonalEntry>,
    profile: String,
    pending: String?,
): List<PersonalEntry> =
    history
        .asSequence()
        .filter {
            !it.deleted &&
                it.profileId == profile &&
                it.identity != pending &&
                it.collection == PersonalCollection.History
        }.distinctBy { it.media.identity }
        .take(3)
        .toList()

@Composable
private fun PersonalEmptyPanel(
    tab: PersonalCenterTab,
    query: String,
    canImport: Boolean,
    browseLabel: String,
    onBrowse: (() -> Unit)?,
    onAction: () -> Unit,
) {
    val palette = LocalPalette.current
    val accent = LocalAccentColors.current.accent
    val search = query.isNotBlank()
    val showImport = canImport && tab != PersonalCenterTab.History
    val icon =
        when {
            search -> AppIcons.Search
            tab == PersonalCenterTab.Favorites -> AppIcons.HeartFilled
            tab == PersonalCenterTab.History -> AppIcons.Play
            else -> AppIcons.BookmarkFilled
        }
    val title =
        when {
            search -> "没有找到相关影片"
            tab == PersonalCenterTab.Favorites -> "还没有收藏"
            tab == PersonalCenterTab.History -> "还没有观看记录"
            else -> "想看什么，先记在这里"
        }
    val detail =
        when {
            search -> "换个关键词，或清空搜索查看全部。"
            tab == PersonalCenterTab.Favorites -> "在影片详情页点爱心，随时回看喜欢的作品。"
            tab == PersonalCenterTab.History -> "播放影片后，在这里查看进度和已看记录。"
            else -> "在影片详情页点「想看」，下次就能在这里找到。"
        }
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Dimens.pageHorizontal)
            .background(Brush.verticalGradient(listOf(accent.copy(alpha = 0.115f), palette.card2)), AppShapes.card)
            .padding(horizontal = 20.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(112.dp, 78.dp), contentAlignment = Alignment.Center) {
            listOf(-20f, 20f).forEach { angle ->
                Box(
                    Modifier
                        .offset(x = angle.dp, y = 4.dp)
                        .rotate(angle)
                        .size(44.dp, 58.dp)
                        .background(
                            accent.copy(
                                alpha =
                                    if (angle >
                                        0
                                    ) {
                                        0.22f
                                    } else {
                                        0.14f
                                    },
                            ),
                            RoundedCornerShape(9.dp),
                        ),
                )
            }
            Box(
                Modifier
                    .size(48.dp, 66.dp)
                    .background(
                        Brush.linearGradient(listOf(accent, accent.copy(alpha = 0.74f))),
                        RoundedCornerShape(10.dp),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, null, tint = Color.White, modifier = Modifier.size(28.dp))
            }
        }
        Text(title, style = AppTypography.section.strong, color = palette.text, textAlign = TextAlign.Center)
        Text(detail, style = AppTypography.body.reading, color = palette.sub, textAlign = TextAlign.Center)
        if (search || showImport) {
            YfButton(if (search) "清空搜索" else "从服务器导入", onAction, Modifier.padding(top = 6.dp))
        } else if (onBrowse != null) {
            YfButton(browseLabel, onBrowse, Modifier.padding(top = 6.dp))
        }
    }
}

@Composable
private fun RecentShelf(
    entries: List<PersonalEntry>,
    servers: List<SavedServer>,
    onOpen: (PersonalMediaRef) -> Unit,
    onAll: () -> Unit,
) {
    val palette = LocalPalette.current
    Column(Modifier.fillMaxWidth().padding(horizontal = Dimens.pageHorizontal)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("最近观看", style = AppTypography.section.strong, color = palette.text, modifier = Modifier.weight(1f))
            Row(
                Modifier.heightIn(min = 48.dp).pressable(onClickLabel = "全部观看历史", onClick = onAll),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("全部历史", style = AppTypography.body.medium, color = palette.sub)
                Icon(AppIcons.ChevronRight, null, tint = palette.sub, modifier = Modifier.size(16.dp))
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            entries.forEach { entry ->
                val media = entry.media
                Column(
                    Modifier.weight(1f).pressable(onClickLabel = media.title, onClick = { onOpen(media) }),
                    verticalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .aspectRatio(0.70f)
                            .clip(AppShapes.control)
                            .background(palette.card3),
                        contentAlignment = Alignment.Center,
                    ) {
                        val urls = remember(media, servers) { personalPosterUrls(media, servers) }
                        if (urls.any { !it.isNullOrBlank() }) {
                            FallbackImage(urls, null, Modifier.fillMaxSize())
                        } else {
                            Icon(AppIcons.Play, null, tint = palette.sub, modifier = Modifier.size(24.dp))
                        }
                    }
                    Text(
                        media.title,
                        style = AppTypography.body.strong,
                        color = palette.text,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    PersonalHistoryProgress(entry)
                }
            }
            repeat(3 - entries.size) { Box(Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun PersonalContentTools(
    open: Boolean,
    state: PersonalCenterState,
    servers: List<SavedServer>,
    onIntent: (PersonalCenterIntent) -> Unit,
    onDismiss: () -> Unit,
) {
    DialogPresence(Unit.takeIf { open }) {
        GlassDialog(
            onDismiss = onDismiss,
            alignment = Alignment.TopEnd,
            windowPadding = PaddingValues(start = 24.dp, top = 56.dp, end = Dimens.pageHorizontal, bottom = 24.dp),
            contentPadding = 14.dp,
            maxWidth = 264.dp,
            anchorOrigin =
                androidx.compose.ui.graphics
                    .TransformOrigin(1f, 0f),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("片单工具", style = AppTypography.section.strong)
                Text("把媒体服务器中的收藏与想看加入当前片单。", style = AppTypography.body.regular)
                YfButton(
                    label = "从媒体服务器导入",
                    loading = state.busy,
                    enabled = state.canImport && servers.any { it.kind != MediaServerKind.Plex },
                    onClick = {
                        onIntent(PersonalCenterIntent.ImportFromServers(servers))
                        onDismiss()
                    },
                )
                YfButton("关闭", onDismiss, tone = YfButtonTone.Secondary)
            }
        }
    }
}

@Composable
private fun PersonalEntryOptions(
    entry: PersonalEntry?,
    onOpenMedia: (PersonalMediaRef) -> Unit,
    onIntent: (PersonalCenterIntent) -> Unit,
    onDismiss: () -> Unit,
) {
    DialogPresence(entry) { selected ->
        if (selected != null) {
            GlassDialog(onDismiss) {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text(selected.media.title, style = AppTypography.section.strong)
                    YfButton("查看作品", {
                        onDismiss()
                        onOpenMedia(selected.media)
                    })
                    YfButton("移除${if (selected.collection == PersonalCollection.History) "观看记录" else "作品"}", {
                        onDismiss()
                        onIntent(PersonalCenterIntent.RemoveEntry(selected))
                    }, tone = YfButtonTone.Destructive)
                    YfButton("取消", onDismiss, tone = YfButtonTone.Secondary)
                }
            }
        }
    }
}
