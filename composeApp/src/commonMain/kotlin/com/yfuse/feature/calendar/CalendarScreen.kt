package com.yfuse.feature.calendar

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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.arkivanov.mvikotlin.extensions.coroutines.states
import com.yfuse.app.systemNavigationContentInset
import com.yfuse.core.data.FollowedSeries
import com.yfuse.core.designsystem.AppIcons
import com.yfuse.core.designsystem.AppShapes
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.Dimens
import com.yfuse.core.designsystem.DisclosureContent
import com.yfuse.core.designsystem.ErrorState
import com.yfuse.core.designsystem.HapticSignal
import com.yfuse.core.designsystem.InlineLoadingContent
import com.yfuse.core.designsystem.LocalAccentColors
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.PageHint
import com.yfuse.core.designsystem.PlatformBackHandler
import com.yfuse.core.designsystem.SkeletonHandoff
import com.yfuse.core.designsystem.StatusBarIconStyle
import com.yfuse.core.designsystem.pressable
import com.yfuse.core.designsystem.pressableTarget
import com.yfuse.core.designsystem.rememberDisclosureProgress
import com.yfuse.core.designsystem.touchTarget
import com.yfuse.core.model.CalendarDay
import com.yfuse.core.model.CalendarEntry
import com.yfuse.core.util.rememberShareHandler
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import com.yfuse.core.designsystem.ThemeIcon as Icon
import com.yfuse.core.designsystem.ThemeText as Text

private val CalendarToolbarControlHeight = 30.dp

/**
 * 追剧日历 — broadcasts by day, each marked with what this library has.
 *
 * Date navigation selects a day's featured poster and compact updates, using the app theme.
 */
@Composable
fun CalendarScreen(component: CalendarComponent) {
    val original by component.store.states.collectAsState(component.store.state)
    val graph =
        org.koin.core.context.GlobalContext
            .get()
    val namespace by graph.get<com.yfuse.core.personal.PersonalLibraryRepository>().namespace.collectAsState()
    val visible = com.yfuse.core.designsystem.LocalRouteVisible.current
    val restrict =
        remember(namespace, visible, original) {
            val scoped =
                com.yfuse.core.personal
                    .PersonalScopedSettings(graph.get()) { namespace }
            val cache = mutableMapOf<String, Boolean>()

            fun hidden(key: String) = cache.getOrPut(key) { scoped.getBoolean(key, false) }
            val mask: (CalendarEntry) -> Boolean = { entry ->
                hidden("spoiler.tmdb.${entry.episode.showTmdbId}") ||
                    hidden(
                        com.yfuse.feature.detail
                            .spoilerKey(entry.serverId, entry.seriesItemId),
                    ) ||
                    entry.sources.any {
                        hidden(
                            com.yfuse.feature.detail
                                .spoilerKey(it.serverId, it.seriesItemId),
                        )
                    }
            }
            mask
        }
    val followedSeries by component.followStore.followed.collectAsState()
    val state =
        remember(original, restrict, followedSeries) {
            val tracked = followedSeries.mapTo(hashSetOf(), FollowedSeries::tmdbId)

            fun display(days: List<CalendarDay>) =
                protectCalendarDays(days, restrict).map { day ->
                    day.copy(
                        entries =
                            day.entries.map { entry ->
                                val followed = entry.episode.showTmdbId in tracked
                                if (entry.followed == followed) entry else entry.copy(followed = followed)
                            },
                    )
                }
            val current = display(original.days)
            original.copy(
                days = current,
                confirmedDays =
                    if (original.days ===
                        original.confirmedDays
                    ) {
                        current
                    } else {
                        display(original.confirmedDays)
                    },
            )
        }
    val palette = LocalPalette.current
    val accent = LocalAccentColors.current
    val days = state.visibleDays
    var selectedDate by rememberSaveable(state.today) { mutableStateOf(state.today) }
    var pickedDate by rememberSaveable(state.today, state.filter) { mutableStateOf(false) }
    val dayDates = remember(days) { days.map(CalendarDay::date) }
    LaunchedEffect(state.filter, dayDates, state.refreshing) {
        if (!state.refreshing && !pickedDate) {
            selectedDate = calendarDateAfterFiltering(days, state.today, selectedDate)
        }
    }
    val bottomContentInset = systemNavigationContentInset()
    val share = rememberShareHandler()
    var changesRevision by remember { mutableStateOf(0) }
    val scheduleChanges =
        remember(days, state.refreshing, changesRevision) {
            val ids = days.flatMap(CalendarDay::entries).mapTo(hashSetOf()) { it.episode.showTmdbId }
            component.scheduleChanges().filter { it.tmdbId in ids }
        }
    var changesExpanded by rememberSaveable { mutableStateOf(false) }
    var dialogEntry by remember { mutableStateOf<CalendarEntry?>(null) }
    var dialogSeriesDays by remember { mutableStateOf<List<CalendarDay>?>(null) }
    var dialogRefreshing by remember { mutableStateOf(false) }
    val dialogScope = rememberCoroutineScope()
    // The open sheet's 刷新. It answers for one show, so it goes when that sheet does: left to land
    // later, it wrote its show's schedule under the next show's sheet, which found nothing of its
    // own there and vanished.
    var dialogRefresh by remember { mutableStateOf<Job?>(null) }

    LaunchedEffect(dialogEntry?.episode?.titleKey) {
        dialogRefresh?.cancel()
        val entry = dialogEntry ?: return@LaunchedEffect
        dialogSeriesDays = null
        dialogRefreshing = true
        component
            .seriesCalendar(
                entry = entry,
                onPreview = { preview ->
                    if (preview.isNotEmpty()) {
                        dialogSeriesDays = preview
                        dialogRefreshing = false
                    }
                },
            ).onSuccess { loaded ->
                if (loaded.isNotEmpty()) dialogSeriesDays = loaded
            }
        dialogRefreshing = false
    }

    val handleBack: () -> Unit = {
        when {
            dialogEntry != null -> {
                dialogRefresh?.cancel()
                dialogEntry = null
                dialogSeriesDays = null
            }
            changesExpanded -> changesExpanded = false
            state.section == CalendarSection.Settings ->
                component.store.accept(CalendarIntent.SelectSection(CalendarSection.Tracking))
            state.section != CalendarSection.Schedule ->
                component.store.accept(CalendarIntent.SelectSection(CalendarSection.Schedule))
            else -> component.onBack()
        }
    }
    PlatformBackHandler(
        enabled =
            dialogEntry != null ||
                changesExpanded ||
                state.section != CalendarSection.Schedule,
        onBack = handleBack,
    )

    // Unlike the artwork-heavy home hero this route always has a quiet page background.
    // Re-assert the icon contrast when navigating here; otherwise the light icons selected
    // for the hero remain white on this light full-screen page.
    StatusBarIconStyle(darkIcons = !palette.isDark)

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            // Light, frameless header matching PlaybackHistory / SettingsPage instead of a heavy full-width glass pill.
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Dimens.pageHorizontal)
                        .padding(top = 4.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    Modifier
                        .pressableTarget(
                            shape = CircleShape,
                            role = Role.Button,
                            onClickLabel = "返回",
                            onClick = handleBack,
                        ).size(38.dp)
                        .clip(CircleShape)
                        .background(palette.card.copy(alpha = if (palette.isDark) 0.72f else 0.84f))
                        .border(
                            Dimens.hairline,
                            palette.text.copy(alpha = if (palette.isDark) 0.14f else 0.08f),
                            CircleShape,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        AppIcons.ChevronLeft,
                        contentDescription = "返回",
                        tint = palette.text,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        state.section.label,
                        style = AppTypography.section.strong,
                        color = palette.text,
                        textAlign = TextAlign.Start,
                    )
                    if (state.section == CalendarSection.Schedule) {
                        Text(
                            when {
                                state.filter == CalendarFilter.Domestic -> "按本机时间显示"
                                state.foreignChartRefreshFailed -> if (days.isEmpty()) "热榜暂时无法加载" else "热榜更新失败 · 保留已有排期"
                                else -> "TMDB 播出热榜 · 含已追外剧"
                            },
                            style = AppTypography.caption.regular,
                            color = palette.sub2,
                        )
                    }
                }
                val toolbarFill = palette.text.copy(alpha = if (palette.isDark) 0.09f else 0.06f)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (state.section != CalendarSection.Settings) {
                        val target =
                            if (state.section ==
                                CalendarSection.Schedule
                            ) {
                                CalendarSection.Tracking
                            } else {
                                CalendarSection.Settings
                            }
                        Text(
                            target.label,
                            style = AppTypography.caption.strong,
                            color = accent.accent,
                            modifier =
                                Modifier
                                    .pressableTarget(
                                        shape = AppShapes.pill,
                                        role = Role.Button,
                                        onClickLabel = target.label,
                                        onClick = {
                                            changesExpanded = false
                                            component.store.accept(CalendarIntent.SelectSection(target))
                                        },
                                    ).clip(AppShapes.pill)
                                    .background(accent.accent.copy(alpha = if (palette.isDark) 0.18f else 0.10f))
                                    .heightIn(min = CalendarToolbarControlHeight)
                                    .padding(horizontal = 12.dp, vertical = 7.dp),
                        )
                    }
                    Box(
                        Modifier
                            .pressableTarget(
                                CircleShape,
                                enabled = !state.refreshing,
                                onClickLabel = "刷新追剧日历",
                            ) { component.store.accept(CalendarIntent.Refresh) }
                            .size(CalendarToolbarControlHeight)
                            .clip(CircleShape)
                            .background(toolbarFill),
                        contentAlignment = Alignment.Center,
                    ) {
                        InlineLoadingContent(loading = state.refreshing, slotSize = 15.dp, color = accent.accent) {
                            Icon(
                                AppIcons.Refresh,
                                contentDescription = "刷新",
                                tint = palette.text,
                                modifier = Modifier.size(15.dp),
                            )
                        }
                    }
                }
            }

            if (state.section == CalendarSection.Schedule) {
                CalendarCategoryBar(
                    selected = state.filter,
                    onSelect = {
                        changesExpanded = false
                        component.store.accept(CalendarIntent.SelectFilter(it))
                    },
                )
            }
            Spacer(Modifier.height(4.dp))

            Column(Modifier.fillMaxSize()) {
                if (state.section == CalendarSection.Schedule) {
                    if (state.refreshNotice != null) {
                        Text(
                            if (state.confirmedDays.isNotEmpty()) {
                                "状态更新失败，正在显示上次结果 · 点击重试"
                            } else {
                                "媒体库状态待确认 · 点击重试"
                            },
                            style = AppTypography.caption.medium,
                            color = palette.error,
                            modifier =
                                Modifier
                                    .padding(horizontal = Dimens.pageHorizontal, vertical = 4.dp)
                                    .pressable(onClickLabel = "重新加载追剧日历", onClick = {
                                        component.store.accept(CalendarIntent.Refresh)
                                    })
                                    .touchTarget(),
                        )
                    }
                    DisclosureContent(
                        expanded = changesExpanded && scheduleChanges.isNotEmpty(),
                        progress = rememberDisclosureProgress(changesExpanded && scheduleChanges.isNotEmpty()),
                    ) {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = Dimens.pageHorizontal)
                                .padding(bottom = 8.dp),
                        ) {
                            Column(
                                Modifier.heightIn(max = 160.dp).verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                scheduleChanges.forEach { change ->
                                    Text(
                                        "${change.title} · ${change.displayMessage}",
                                        style = AppTypography.caption.reading,
                                        color = palette.sub,
                                    )
                                }
                            }
                            Text(
                                "知道了",
                                style = AppTypography.caption.strong,
                                color = accent.accent,
                                modifier =
                                    Modifier
                                        .align(Alignment.End)
                                        .pressable {
                                            component.acknowledgeScheduleChanges(scheduleChanges)
                                            changesRevision++
                                            changesExpanded = false
                                        }.touchTarget(),
                            )
                        }
                    }
                    SkeletonHandoff(
                        loading = (state.loading || state.refreshing) && days.isEmpty(),
                        modifier = Modifier.fillMaxSize(),
                        skeleton = { CalendarLoadingContent() },
                    ) {
                        when {
                            state.error != null && days.isEmpty() ->
                                ErrorState(
                                    message = state.error,
                                    animateEntrance = false,
                                    onRetry = { component.store.accept(CalendarIntent.Refresh) },
                                    modifier = Modifier.align(Alignment.Center),
                                )

                            days.isEmpty() ->
                                PageHint(
                                    if (state.filter == CalendarFilter.Domestic) {
                                        "近期暂无国产剧排期"
                                    } else if (state.foreignChartRefreshFailed) {
                                        "热榜暂时无法加载，近期没有可显示的已追外剧排期"
                                    } else {
                                        "近期暂无热门或已追外剧排期"
                                    },
                                    Modifier.align(Alignment.Center),
                                    actionLabel = "刷新排期",
                                    animateEntrance = false,
                                    onAction = { component.store.accept(CalendarIntent.Refresh) },
                                )

                            else ->
                                CalendarPosterResults(
                                    days = days,
                                    today = state.today,
                                    selectedDate = selectedDate,
                                    onSelectDate = {
                                        pickedDate = true
                                        selectedDate = it
                                    },
                                    scheduleChangesCount = scheduleChanges.size,
                                    changesExpanded = changesExpanded,
                                    onToggleChanges = { changesExpanded = !changesExpanded },
                                    bottomContentInset = bottomContentInset,
                                    onOpen = { entry -> dialogEntry = entry },
                                    onPlay = { entry ->
                                        if (entry.canOpenCalendarPlayback()) {
                                            entry.itemId?.let { component.onPlayItem(entry.serverId, it) }
                                        }
                                    },
                                    onFollow = component::toggleFollow,
                                    backdrop = component::featuredBackdrop,
                                    liftMenu = { display ->
                                        val entry = display.entry
                                        calendarEntryLiftMenu(
                                            display = display,
                                            onOpenCalendar = { dialogEntry = entry },
                                            onOpenInLibrary =
                                                entry.openItemId?.let { itemId ->
                                                    { component.onOpenItem(entry.serverId, itemId) }
                                                },
                                            onFollow =
                                                if (entry.followed || !entry.episode.canFollow) {
                                                    null
                                                } else {
                                                    { component.toggleFollow(entry) }
                                                },
                                        )
                                    },
                                )
                        }
                    }
                } else {
                    CalendarAuxiliaryPane(
                        state = state,
                        followedSeries = followedSeries,
                        component = component,
                        bottomContentInset = bottomContentInset,
                        onOpenCalendar = { dialogEntry = it },
                        onExportCalendar = { share.shareCalendar(component.exportCalendar(state.visibleDays)) },
                        onExportDiagnostics = {
                            share.shareText(component.diagnosticReport(state.days))
                        },
                    )
                }
            }
        }
        dialogEntry?.let { entry ->
            val followed =
                followedSeries.firstOrNull {
                    entry.episode.canFollow && it.tmdbId == entry.episode.showTmdbId
                }
            AiringShowCalendarDialog(
                initialEntry = entry,
                days = dialogSeriesDays?.let { protectCalendarDays(it, restrict) } ?: state.days,
                today = state.today,
                followedSeries = followed,
                refreshing = dialogRefreshing,
                onOpen = { target ->
                    target.openItemId?.let { itemId ->
                        component.onOpenItem(target.serverId, itemId)
                        dialogEntry = null
                    }
                },
                onToggleFollow = { component.toggleFollow(entry) },
                onReminderChanged = { mode, minutes ->
                    if (entry.episode.canFollow) component.setReminder(entry.episode.showTmdbId, mode, minutes)
                },
                onRefresh = {
                    dialogRefresh?.cancel()
                    dialogRefresh =
                        dialogScope.launch {
                            dialogRefreshing = true
                            val refreshed = component.seriesCalendar(entry, forceRefresh = true)
                            // Cancelled with its sheet, and checked as well: only that show's sheet
                            // may take the answer, or put its spinner away.
                            if (dialogEntry?.episode?.titleKey != entry.episode.titleKey) return@launch
                            refreshed.onSuccess { loaded ->
                                if (loaded.isNotEmpty()) dialogSeriesDays = loaded
                            }
                            dialogRefreshing = false
                        }
                },
                onDismiss = {
                    dialogRefresh?.cancel()
                    dialogEntry = null
                    dialogSeriesDays = null
                },
            )
        }
    }
}

@Composable
private fun CalendarCategoryBar(
    selected: CalendarFilter,
    onSelect: (CalendarFilter) -> Unit,
) {
    val palette = LocalPalette.current
    val accent = LocalAccentColors.current
    val entries = CalendarFilter.entries
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = Dimens.pageHorizontal)
                .clip(AppShapes.pill)
                .background(palette.text.copy(alpha = if (palette.isDark) 0.08f else 0.05f))
                .padding(3.dp)
                .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        entries.forEach { section ->
            val active = section == selected
            Box(
                modifier =
                    Modifier
                        .weight(1f)
                        .heightIn(min = 32.dp)
                        .clip(AppShapes.pill)
                        .then(
                            if (active) {
                                Modifier
                                    .background(palette.card)
                                    .border(
                                        0.5.dp,
                                        palette.text.copy(alpha = if (palette.isDark) 0.14f else 0.08f),
                                        AppShapes.pill,
                                    )
                            } else {
                                Modifier
                            },
                        ).pressable(
                            haptic = HapticSignal.Select,
                            role = Role.Tab,
                            focusShape = AppShapes.pill,
                            onClickLabel = "切换到${section.label}",
                        ) { onSelect(section) }
                        .semantics { this.selected = active }
                        .padding(vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    section.label,
                    style = if (active) AppTypography.caption.strong else AppTypography.caption.medium,
                    color = if (active) accent.accent else palette.sub,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun CalendarAuxiliaryPane(
    state: CalendarState,
    followedSeries: List<FollowedSeries>,
    component: CalendarComponent,
    bottomContentInset: androidx.compose.ui.unit.Dp,
    onOpenCalendar: (CalendarEntry) -> Unit,
    onExportCalendar: () -> Unit,
    onExportDiagnostics: () -> Unit,
) {
    when (state.section) {
        CalendarSection.Schedule -> Unit
        CalendarSection.Tracking ->
            CalendarTrackingPane(
                followedSeries = followedSeries,
                onOpenCalendar = onOpenCalendar,
                calendarDays = state.days,
                component = component,
                bottomContentInset = bottomContentInset,
            )
        CalendarSection.Settings ->
            CalendarSettingsPane(
                state = state,
                component = component,
                bottomContentInset = bottomContentInset,
                onExportCalendar = onExportCalendar,
                onExportDiagnostics = onExportDiagnostics,
            )
    }
}

internal fun protectCalendarDays(
    days: List<CalendarDay>,
    hide: (CalendarEntry) -> Boolean,
): List<CalendarDay> =
    days.map { day ->
        day.copy(
            entries =
                day.entries.map { entry ->
                    if (entry.status == com.yfuse.core.model.LibraryStatus.Watched || !hide(entry)) {
                        entry
                    } else {
                        entry.copy(episode = entry.episode.copy(episodeTitle = null))
                    }
                },
        )
    }
