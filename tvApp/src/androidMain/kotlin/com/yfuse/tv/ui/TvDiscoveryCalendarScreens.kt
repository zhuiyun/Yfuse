package com.yfuse.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.arkivanov.mvikotlin.extensions.coroutines.states
import com.yfuse.core.designsystem.AppIcons
import com.yfuse.core.designsystem.ItemAction
import com.yfuse.core.designsystem.LiftMenu
import com.yfuse.core.designsystem.LocalAccessibilityOptions
import com.yfuse.core.designsystem.motionAwareScrollToItem
import com.yfuse.core.designsystem.returnLocator
import com.yfuse.core.model.CalendarEntry
import com.yfuse.core.model.LibraryStatus
import com.yfuse.core.network.TmdbImages
import com.yfuse.feature.calendar.CalendarComponent
import com.yfuse.feature.calendar.CalendarFilter
import com.yfuse.feature.calendar.CalendarIntent
import com.yfuse.feature.calendar.CalendarState
import com.yfuse.feature.home.TmdbInfoComponent
import kotlinx.coroutines.launch

@Composable
internal fun TvTmdbInfoScreen(
    component: TmdbInfoComponent,
    focusMemory: TvUiFocusMemory,
) {
    val state by component.state.collectAsState()
    val following by component.following.collectAsState()
    val item = state.detail.item
    val backRequester = remember { FocusRequester() }
    val backStableId = "tmdb-info:${item.id}:back"
    // A page opened to be watched starts on 播放, not on the way back out of it.
    val playRequester = remember { FocusRequester() }
    TvRestoreRouteFocusEffect(
        route = "tmdb-info",
        focusMemory = focusMemory,
        lazyFallback = focusMemory.targetId("tmdb-info:${item.id}:hero", "tmdb-info:${item.id}:play"),
        contentGeneration = listOf(item.id, state.loading, state.playable, state.sources.size),
        exitStableId = backStableId,
    )

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = TvSafeVertical + 24.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        item(key = "tmdb-info:hero:${item.mediaType}:${item.id}") {
            Box(
                Modifier
                    // Whole while focus is on 播放, 追剧 or 返回 — see TvFocusPivot.
                    .tvKeepWholeInView()
                    .fillMaxWidth()
                    .height(455.dp)
                    .clip(RoundedCornerShape(bottomStart = 20.dp, bottomEnd = 20.dp))
                    .background(TvSurface),
            ) {
                TvLoadingImage(
                    model = rememberTvImage(TmdbImages.backdrop(item.backdropPath, "w1280")),
                    // Silent: the title is written over it, and the backdrop read it a second time.
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(
                            Brush.horizontalGradient(
                                0f to Color.Black.copy(alpha = 0.94f),
                                0.62f to Color.Black.copy(alpha = 0.35f),
                                1f to Color.Transparent,
                            ),
                        ).background(
                            Brush.verticalGradient(
                                0f to Color.Transparent,
                                0.75f to Color.Transparent,
                                1f to TvBackground,
                            ),
                        ),
                )
                Column(
                    Modifier
                        .align(Alignment.CenterStart)
                        .width(640.dp)
                        .padding(start = TvSafeHorizontal),
                ) {
                    TvActionButton(
                        label = "返回",
                        stableId = backStableId,
                        focusScope = "tmdb-info:${item.id}:hero",
                        focusMemory = focusMemory,
                        onClick = component.onBack,
                        modifier = Modifier.width(118.dp),
                        icon = AppIcons.ChevronLeft,
                        focusRequester = backRequester,
                    )
                    Spacer(Modifier.height(18.dp))
                    Text(
                        item.title,
                        color = Color.White,
                        fontSize = TvType.display,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    state.detail.tagline?.takeIf(String::isNotBlank)?.let { tagline ->
                        Spacer(Modifier.height(7.dp))
                        Text(tagline, color = TvAccent, fontSize = TvType.body, maxLines = 1)
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        listOfNotNull(
                            item.year,
                            state.detail.runtimeMinutes?.let { "$it 分钟" },
                            item.rating?.let { "%.1f 分".format(it) },
                            state.detail.numberOfSeasons?.let { "$it 季" },
                            state.detail.genres
                                .take(3)
                                .joinToString(" / ")
                                .takeIf(String::isNotBlank),
                        ).joinToString("  ·  "),
                        color = Color.White.copy(alpha = 0.82f),
                        fontSize = TvType.caption,
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        item.overview.orEmpty(),
                        color = Color.White.copy(alpha = 0.74f),
                        fontSize = TvType.caption,
                        lineHeight = TvType.readingLineHeight,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(18.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(11.dp)) {
                        TvActionButton(
                            label = if (state.resolvingPlay) "正在准备" else "播放",
                            stableId = "tmdb-info:${item.id}:play",
                            focusScope = "tmdb-info:${item.id}:hero",
                            focusMemory = focusMemory,
                            onClick = component::play,
                            modifier = Modifier.width(170.dp),
                            icon = AppIcons.Play,
                            primary = state.playable,
                            focusRequester = playRequester,
                        )
                        if (item.mediaType == "tv") {
                            TvActionButton(
                                label = if (following) "已追剧" else "追剧",
                                stableId = "tmdb-info:${item.id}:follow",
                                focusScope = "tmdb-info:${item.id}:hero",
                                focusMemory = focusMemory,
                                onClick = component::toggleFollow,
                                modifier = Modifier.width(150.dp),
                                icon = if (following) AppIcons.HeartFilled else AppIcons.Heart,
                                selected = following,
                            )
                        }
                    }
                    state.error?.let { error ->
                        Spacer(Modifier.height(10.dp))
                        Text(error, color = TvDanger, fontSize = TvType.caption)
                    }
                    // The page keeps what the list gave it; the rest can be asked for again.
                    state.detailError?.let { detailError ->
                        Spacer(Modifier.height(10.dp))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(detailError, color = TvOnSurfaceMuted, fontSize = TvType.caption)
                            TvActionButton(
                                label = "重试",
                                stableId = "tmdb-info:${item.id}:retry-detail",
                                focusScope = "tmdb-info:${item.id}:hero",
                                focusMemory = focusMemory,
                                onClick = {
                                    // The row goes as the request starts; focus waits on 播放, not on nothing.
                                    runCatching { playRequester.requestFocus() }
                                    component.retryDetail()
                                },
                                icon = AppIcons.Refresh,
                            )
                        }
                    }
                }
            }
        }
        if (state.sources.isNotEmpty()) {
            item(key = "tmdb-info:sources:${item.id}") {
                TvMediaRow(
                    title = "可用服务器",
                    sectionKey = "tmdb-info:${item.id}:sources",
                    items =
                        state.sources.map { source ->
                            TvMediaCardModel(
                                stableId = "server:${source.serverId}:${source.itemId ?: "missing"}",
                                title = source.serverName,
                                subtitle =
                                    when {
                                        !source.reachable -> "服务器不可达"
                                        source.itemId == null -> "媒体库中没有此内容"
                                        source.isCurrent -> "当前服务器 · 按确定播放"
                                        else -> "按确定从此服务器播放"
                                    },
                                serverId = source.serverId,
                                badge = if (source.isCurrent) "当前" else null,
                                artworkShape = TvArtworkShape.Landscape,
                                onClick = {
                                    source.itemId?.let { component.playSource(source.serverId, it) }
                                },
                            )
                        },
                    focusMemory = focusMemory,
                    navigationRequester = backRequester,
                    modifier = Modifier.padding(horizontal = TvSafeHorizontal),
                )
            }
        }
        if (state.detail.cast.isNotEmpty()) {
            item(key = "tmdb-info:cast:${item.id}") {
                Column(
                    Modifier.padding(horizontal = TvSafeHorizontal),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text("演职人员", color = TvOnSurface, fontSize = TvType.section, fontWeight = FontWeight.Bold)
                    Text(
                        state.detail.cast.take(10).joinToString("   ") { person ->
                            listOfNotNull(person.name, person.role).joinToString(" · ")
                        },
                        color = TvOnSurfaceMuted,
                        fontSize = TvType.caption,
                        lineHeight = TvType.readingLineHeight,
                    )
                }
            }
        }
    }
}

@Composable
internal fun TvCalendarScreen(
    component: CalendarComponent,
    focusMemory: TvUiFocusMemory,
) {
    val state by component.store.states.collectAsState(component.store.state)
    val store = component.store
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val reduceMotion = LocalAccessibilityOptions.current.reduceMotion
    var locatedDate by remember { mutableStateOf<String?>(null) }
    var jumping by remember { mutableStateOf(false) }
    val follows by component.followStore.followed.collectAsState()
    var confirmUnfollow by remember { mutableStateOf<Int?>(null) }

    fun requestFollowChange(entry: CalendarEntry) {
        if (component.followStore.isFollowing(entry.episode)) {
            confirmUnfollow = entry.episode.showTmdbId
        } else {
            component.toggleFollow(entry)
        }
    }

    follows.firstOrNull { it.tmdbId == confirmUnfollow }?.let { series ->
        TvConfirmDialog(
            title = "取消追剧？",
            message = "取消后将移除《${series.title}》的追剧记录和提醒。",
            confirmLabel = "取消追剧",
            focusScope = "calendar:unfollow",
            focusMemory = focusMemory,
            onDismiss = { confirmUnfollow = null },
            onConfirm = {
                confirmUnfollow = null
                component.unfollow(series.tmdbId)
            },
        )
    }

    fun locate(
        index: Int,
        unwatched: Boolean = false,
    ) {
        if (jumping || index !in state.visibleDays.indices) return
        val day = state.visibleDays[index]
        val entryIndex = if (unwatched) day.entries.indexOfFirst { it.canContinueFromCalendar() } else 0
        val entry = day.entries.getOrNull(entryIndex) ?: return
        jumping = true
        scope.launch {
            try {
                listState.motionAwareScrollToItem(index + 1, reduceMotion = reduceMotion)
                focusMemory.rowState("calendar:${day.date}").scrollToItem(entryIndex)
                locatedDate = day.date
                // The destination is composed after the scroll. Move focus only on explicit navigation.
                withFrameNanos { }
                focusMemory.requestFocus("calendar:${day.date}", tvCalendarCardId(entry))
            } finally {
                jumping = false
            }
        }
    }
    val primaryRequester = remember { FocusRequester() }
    TvRestoreRouteFocusEffect(
        route = "calendar",
        focusMemory = focusMemory,
        fallback = primaryRequester,
        contentGeneration = listOf(state.loading, state.filter, state.visibleDays.size),
    )

    LazyColumn(
        Modifier.fillMaxSize(),
        state = listState,
        contentPadding = PaddingValues(horizontal = TvSafeHorizontal, vertical = TvSafeVertical),
        verticalArrangement = Arrangement.spacedBy(22.dp),
    ) {
        item(key = "calendar:header") {
            Column(verticalArrangement = Arrangement.spacedBy(13.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TvActionButton(
                            label = "返回",
                            stableId = "calendar:back",
                            focusScope = "calendar:header",
                            focusMemory = focusMemory,
                            onClick = component.onBack,
                            modifier = Modifier.width(118.dp),
                            icon = AppIcons.ChevronLeft,
                            focusRequester = primaryRequester,
                        )
                        Text("追剧日历", color = TvOnSurface, fontSize = TvType.display, fontWeight = FontWeight.ExtraBold)
                    }
                    TvActionButton(
                        label = if (state.refreshing) "刷新中…" else "刷新",
                        stableId = "calendar:refresh",
                        focusScope = "calendar:header",
                        focusMemory = focusMemory,
                        onClick = { if (!store.state.refreshing) store.accept(CalendarIntent.Refresh) },
                        modifier = Modifier.width(155.dp),
                    )
                }
                tvCalendarNotice(state)?.let { Text(it, color = TvWarning, fontSize = TvType.caption) }
                val todayIndex = nearestCalendarDayIndex(state.visibleDays, state.today, unwatched = false)
                val unwatchedIndex = nearestCalendarDayIndex(state.visibleDays, state.today, unwatched = true)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TvActionButton(
                        label = "今天 / 最近日期",
                        stableId = "calendar:today",
                        focusScope = "calendar:header",
                        focusMemory = focusMemory,
                        onClick = { locate(todayIndex) },
                        modifier = Modifier.width(210.dp),
                        enabled = !jumping && todayIndex >= 0,
                    )
                    TvActionButton(
                        label = "最近未看",
                        stableId = "calendar:unwatched",
                        focusScope = "calendar:header",
                        focusMemory = focusMemory,
                        onClick = { locate(unwatchedIndex, unwatched = true) },
                        modifier = Modifier.width(170.dp),
                        enabled = !jumping && unwatchedIndex >= 0,
                    )
                }
                LazyRow(
                    modifier = Modifier.tvFocusBleed(),
                    contentPadding = TvFocusBleedPadding,
                    horizontalArrangement = Arrangement.spacedBy(9.dp),
                ) {
                    itemsIndexed(CalendarFilter.entries, key = { _, filter -> "calendar:filter:${filter.name}" }) {
                            index,
                            filter,
                        ->
                        TvActionButton(
                            label = filter.label,
                            stableId = "calendar:filter:${filter.name}",
                            focusScope = "calendar:filters",
                            focusMemory = focusMemory,
                            onClick = { store.accept(CalendarIntent.SelectFilter(filter)) },
                            modifier = Modifier.width(130.dp),
                            selected = filter == state.filter,
                            selectable = true,
                            navigationRequester = primaryRequester,
                            returnToNavigationOnLeft = index == 0,
                        )
                    }
                }
            }
        }
        when {
            (state.loading || state.refreshing) && state.visibleDays.isEmpty() ->
                item(key = "calendar:loading") {
                    TvLoadingState("正在更新追剧日历")
                }
            state.error != null && state.days.isEmpty() ->
                item(key = "calendar:error") {
                    TvEmptyState(
                        title = "日历加载失败",
                        description = state.error.orEmpty(),
                        actionLabel = "重试",
                        onAction = { store.accept(CalendarIntent.Refresh) },
                        focusScope = "calendar:error",
                        focusMemory = focusMemory,
                    )
                }
            state.visibleDays.isEmpty() ->
                item(key = "calendar:empty") {
                    TvEmptyState(
                        title = if (tvCalendarNotice(state) != null) "排期暂未更新" else "近期暂无${state.filter.label}排期",
                        description = "可切换分类或重新获取排期。",
                        actionLabel = "刷新排期",
                        onAction = { if (!store.state.refreshing) store.accept(CalendarIntent.Refresh) },
                        focusScope = "calendar:empty",
                        focusMemory = focusMemory,
                    )
                }
            else ->
                state.visibleDays.forEach { day ->
                    item(key = "calendar:day:${day.date}") {
                        TvMediaRow(
                            title = if (day.date == state.today) "今天 · ${day.date}" else day.date,
                            sectionKey = "calendar:${day.date}",
                            modifier = Modifier.returnLocator(locatedDate == day.date),
                            items =
                                day.entries.map { entry ->
                                    entry.toCalendarTvCard(
                                        component,
                                        follows.any { it.tmdbId == entry.episode.showTmdbId },
                                        ::requestFollowChange,
                                    )
                                },
                            focusMemory = focusMemory,
                            navigationRequester = primaryRequester,
                        )
                    }
                }
        }
    }
}

/**
 * A calendar card's id: its episode's. It used to be what the card opens, which for an episode the
 * library does not have yet is the show, so two such episodes of one show on one day shared it and
 * their row threw on the repeated key. An episode also keeps its id, and so its focus, once the
 * library gets it.
 */
internal fun tvCalendarCardId(entry: CalendarEntry): String = entry.episode.mediaKey

internal fun tvCalendarNotice(state: CalendarState): String? =
    when {
        state.refreshing -> null
        state.refreshNotice != null -> "刷新失败，已保留上次排期"
        state.filter == CalendarFilter.Foreign && state.foreignChartRefreshFailed ->
            "热榜更新失败，仅显示已有排期和已追外剧"
        else -> null
    }

private fun CalendarEntry.toCalendarTvCard(
    component: CalendarComponent,
    isFollowing: Boolean,
    onFollowChange: (CalendarEntry) -> Unit,
): TvMediaCardModel {
    val target = openItemId
    // The follow store throws on a show TMDB has not identified yet, so pressing one crashed.
    val followable = episode.canFollow
    val entry = this
    val openInLibrary: (() -> Unit)? = target?.let { itemId -> { component.onOpenItem(serverId, itemId) } }
    val follow: (() -> Unit)? =
        if (followable) {
            { onFollowChange(entry) }
        } else {
            null
        }
    return TvMediaCardModel(
        stableId = tvCalendarCardId(this),
        title = episode.showTitle,
        subtitle = if (isFollowing) "已追剧 · ${episode.episodeLabel}" else episode.episodeLabel,
        imageUrl = posterUrls.firstOrNull(),
        imageFallbackUrls = posterUrls.drop(1) + TmdbImages.poster(episode.posterPath),
        serverId = serverId,
        progress = playedPercentage?.div(100.0)?.toFloat(),
        badge =
            when (status) {
                LibraryStatus.Unaired -> "未播"
                LibraryStatus.Missing -> "待入库"
                LibraryStatus.Available -> "可观看"
                LibraryStatus.InProgress -> "继续观看"
                LibraryStatus.Watched -> "已看"
                LibraryStatus.Unknown -> if (isFollowing) null else "发现"
            },
        quickActions =
            if (openInLibrary == null && follow == null) {
                null
            } else {
                {
                    tvCalendarQuickActions(
                        title = episode.showTitle,
                        meta = episode.episodeLabel,
                        onOpenInLibrary = openInLibrary,
                        onFollow = follow,
                        // Asked as the panel opens: a press on the card may have toggled it since.
                        following = component.followStore.isFollowing(episode),
                    )
                }
            },
        onClick = {
            if (target != null) {
                component.onOpenItem(serverId, target)
            } else if (followable) {
                onFollowChange(entry)
            }
        },
    )
}

/**
 * 长按面板 on a 追剧 card: the phone's 追剧中心 menu as far as the television has the pages for it —
 * 在媒体库打开 once the library has the episode, else the show it belongs to, and 追剧, or 取消追剧
 * for a show already [following]. Both shortcuts require confirmation to remove a follow. The caller
 * offers no panel at all when neither row applies.
 */
internal fun tvCalendarQuickActions(
    title: String,
    meta: String?,
    onOpenInLibrary: (() -> Unit)?,
    onFollow: (() -> Unit)?,
    following: Boolean = false,
): LiftMenu =
    LiftMenu(
        title = title,
        meta = meta,
        sections =
            listOf(
                listOfNotNull(
                    onOpenInLibrary?.let {
                        ItemAction(label = "在媒体库打开", icon = AppIcons.Play, leavesPage = true, onSelect = it)
                    },
                ),
                listOfNotNull(
                    onFollow?.let {
                        ItemAction(
                            label = if (following) "取消追剧" else "追剧",
                            icon = AppIcons.Bell,
                            destructive = following,
                            onSelect = it,
                        )
                    },
                ),
            ),
    )
