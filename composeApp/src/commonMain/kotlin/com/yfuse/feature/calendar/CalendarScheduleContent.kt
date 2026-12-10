package com.yfuse.feature.calendar

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.AppIcons
import com.yfuse.core.designsystem.AppShapes
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.Dimens
import com.yfuse.core.designsystem.HapticSignal
import com.yfuse.core.designsystem.LiftMenu
import com.yfuse.core.designsystem.LocalAccentColors
import com.yfuse.core.designsystem.LocalAccessibilityOptions
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.Motion
import com.yfuse.core.designsystem.SkeletonBlock
import com.yfuse.core.designsystem.flatGlass
import com.yfuse.core.designsystem.glassSelection
import com.yfuse.core.designsystem.pressable
import com.yfuse.core.designsystem.touchTarget
import com.yfuse.core.model.CalendarDay
import com.yfuse.core.model.CalendarEntry
import com.yfuse.core.util.isoWeekdayLabel
import com.yfuse.core.designsystem.ThemeIcon as Icon
import com.yfuse.core.designsystem.ThemeText as Text

/** Keep the calendar's header and day-row geometry while the first request is pending. */
@Composable
internal fun CalendarLoadingContent() {
    val palette = LocalPalette.current
    Column(
        Modifier
            .fillMaxSize()
            .padding(horizontal = Dimens.pageHorizontal)
            .flatGlass(AppShapes.card, palette.card2, palette.border)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(Dimens.space.lg),
    ) {
        SkeletonBlock(Modifier.width(130.dp).height(20.dp))
        repeat(3) { index ->
            SkeletonBlock(Modifier.width(100.dp).height(16.dp), phaseMs = index * Motion.SKELETON_PHASE_STEP)
            Row(horizontalArrangement = Arrangement.spacedBy(Dimens.space.md)) {
                SkeletonBlock(Modifier.width(62.dp).height(88.dp), phaseMs = index * Motion.SKELETON_PHASE_STEP)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Dimens.space.md)) {
                    SkeletonBlock(
                        Modifier.fillMaxWidth(0.8f).height(16.dp),
                        phaseMs =
                            index * Motion.SKELETON_PHASE_STEP,
                    )
                    SkeletonBlock(
                        Modifier.fillMaxWidth(0.55f).height(14.dp),
                        phaseMs =
                            index * Motion.SKELETON_PHASE_STEP,
                    )
                }
            }
        }
    }
}

@Composable
internal fun CalendarWeekHeader(
    days: List<CalendarDay>,
    today: String,
    displayDate: String,
    filter: CalendarFilter,
    filtersExpanded: Boolean,
    error: String?,
    hasConfirmedData: Boolean,
    changesCount: Int,
    changesExpanded: Boolean,
    onToggleChanges: () -> Unit,
    onToggleFilters: () -> Unit,
    onRetry: () -> Unit,
) {
    val palette = LocalPalette.current
    val accent = LocalAccentColors.current
    val weekShowCount =
        remember(days, displayDate) {
            calendarWeekDays(days, displayDate)
                .flatMap(CalendarDay::entries)
                .distinctBy { it.episode.titleKey }
                .size
        }
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Dimens.pageHorizontal, vertical = 2.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Dimens.space.sm),
        ) {
            Column(
                Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .then(
                        if (changesCount > 0) {
                            Modifier.pressable(
                                role = Role.Button,
                                onClickLabel = if (changesExpanded) "收起排期调整" else "查看 $changesCount 条排期调整",
                                onClick = onToggleChanges,
                            )
                        } else {
                            Modifier
                        },
                    ).padding(vertical = Dimens.space.sm),
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    "${displayDate
                        .substring(
                            5,
                            7,
                        ).toIntOrNull() ?: ""}月${displayDate.takeLast(2).toIntOrNull() ?: ""}日",
                    style = AppTypography.section.strong,
                    color = palette.text,
                )
                Text(
                    "${isoWeekdayLabel(displayDate)} · ${dayLabel(displayDate, today)} · 该周 $weekShowCount 部",
                    style = AppTypography.caption.regular,
                    color = palette.sub,
                )
                if (changesCount > 0) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Text(
                            "$changesCount 条排期调整",
                            style = AppTypography.caption.regular,
                            color = palette.sub2,
                        )
                        Icon(
                            if (changesExpanded) AppIcons.ChevronDown else AppIcons.ChevronRight,
                            contentDescription = null,
                            tint = palette.sub2,
                            modifier = Modifier.size(12.dp),
                        )
                    }
                }
            }
            Row(
                Modifier
                    .pressable(
                        onClickLabel = if (filtersExpanded) "收起日历筛选" else "展开日历筛选",
                        onClick = onToggleFilters,
                    ).heightIn(min = 48.dp)
                    .padding(horizontal = Dimens.space.md),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    filter.label,
                    style = AppTypography.caption.strong,
                    color = accent.accent,
                )
                Icon(
                    AppIcons.ChevronDown,
                    contentDescription = null,
                    tint = accent.accent,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
        if (error != null && days.isNotEmpty()) {
            Spacer(Modifier.height(5.dp))
            Text(
                if (hasConfirmedData) {
                    "状态更新失败，正在显示上次结果 · 点击重试"
                } else {
                    "媒体库状态待确认 · 点击重试"
                },
                style = AppTypography.caption.medium,
                color = palette.error,
                modifier =
                    Modifier
                        .pressable(onClickLabel = "重新加载追剧日历", onClick = onRetry)
                        .touchTarget(),
            )
        }
    }
}

@Composable
internal fun AdaptiveCalendarResults(
    days: List<CalendarDay>,
    today: String,
    selectedDate: String,
    onSelectDate: (String) -> Unit,
    scheduleChangesCount: Int = 0,
    changesExpanded: Boolean = false,
    onToggleChanges: () -> Unit = {},
    bottomContentInset: androidx.compose.ui.unit.Dp,
    onOpen: (CalendarEntry) -> Unit,
    onPlay: (CalendarEntry) -> Unit,
    onFollow: (CalendarEntry) -> Unit,
    backdrop: suspend (CalendarEntry) -> String?,
    liftMenu: (CalendarDisplayEntry) -> LiftMenu,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        if (maxWidth >= 900.dp) {
            TabletWeekCalendar(
                days = days,
                today = today,
                bottomContentInset = bottomContentInset,
                onOpen = onOpen,
                liftMenu = liftMenu,
            )
        } else {
            CalendarPosterResults(
                days = days,
                today = today,
                selectedDate = selectedDate,
                onSelectDate = onSelectDate,
                scheduleChangesCount = scheduleChangesCount,
                changesExpanded = changesExpanded,
                onToggleChanges = onToggleChanges,
                bottomContentInset = bottomContentInset,
                onOpen = onOpen,
                onPlay = onPlay,
                onFollow = onFollow,
                backdrop = backdrop,
                liftMenu = liftMenu,
            )
        }
    }
}

/** Single-row lightweight 7-day strip: zero subcomposition, never wraps into 2 rows, shows dot indicators. */
@Composable
internal fun CalendarWeekNavigator(
    days: List<CalendarDay>,
    today: String,
    selectedDate: String?,
    onSelect: (CalendarDay) -> Unit,
) {
    val palette = LocalPalette.current
    val accent = LocalAccentColors.current
    val selectionStyle =
        com.yfuse.core.designsystem
            .rememberGlassSelectionStyle()
    val anyTrackedInWeek =
        remember(days) {
            days.any { d -> d.entries.any { it.followed || it.inLibrary || it.canOpenCalendarPlayback() } }
        }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Dimens.pageHorizontal, vertical = 2.dp)
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(Dimens.space.xs),
    ) {
        days.forEach { day ->
            val active = day.date == selectedDate
            val underline =
                animateFloatAsState(
                    if (active) 1f else 0f,
                    Motion.settle(LocalAccessibilityOptions.current.reduceMotion),
                    label = "calendar-selected-day",
                )
            val isToday = day.date == today
            val hasEntries = day.entries.isNotEmpty()
            val hasTracked =
                day.entries.any { it.followed || it.inLibrary || it.canOpenCalendarPlayback() }
            val weekday =
                remember(day.date, isToday) {
                    if (isToday) "今" else isoWeekdayLabel(day.date).removePrefix("周")
                }
            val dayNumber = remember(day.date) { day.date.takeLast(2).trimStart('0') }
            Column(
                Modifier
                    .weight(1f)
                    .heightIn(min = com.yfuse.core.designsystem.MinTouchTarget)
                    .then(
                        when {
                            active ->
                                Modifier.glassSelection(AppShapes.thumb, selectionStyle)
                            isToday ->
                                Modifier
                                    .clip(AppShapes.thumb)
                                    .background(accent.accent.copy(alpha = if (palette.isDark) 0.12f else 0.07f))
                            else ->
                                Modifier
                                    .clip(AppShapes.thumb)
                                    .background(
                                        palette.text.copy(alpha = if (palette.isDark) 0.04f else 0.025f),
                                    )
                        },
                    ).pressable(
                        haptic = HapticSignal.Select,
                        focusShape = AppShapes.thumb,
                        role = Role.Tab,
                        onClickLabel = "查看${day.date}排期",
                    ) { onSelect(day) }
                    .semantics { selected = active }
                    .drawBehind {
                        val half = size.width * 0.23f * underline.value
                        if (half > 0f) {
                            val y = size.height - 1.dp.toPx()
                            drawLine(
                                accent.accent,
                                Offset(size.width / 2 - half, y),
                                Offset(size.width / 2 + half, y),
                                2.dp.toPx(),
                            )
                        }
                    }.padding(vertical = Dimens.space.xs),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    weekday,
                    style = AppTypography.caption.medium,
                    color =
                        if (active || isToday) {
                            accent.accent
                        } else {
                            palette.sub2
                        },
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                )
                Text(
                    dayNumber,
                    style = if (active) AppTypography.body.strong else AppTypography.body.medium,
                    color = if (active) accent.accent else palette.text,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                )
                Box(
                    Modifier
                        .size(4.dp)
                        .clip(CircleShape)
                        .background(
                            when {
                                !hasEntries -> androidx.compose.ui.graphics.Color.Transparent
                                anyTrackedInWeek && !hasTracked -> androidx.compose.ui.graphics.Color.Transparent
                                hasTracked -> accent.accent
                                active -> accent.accent.copy(alpha = 0.75f)
                                else -> palette.sub2.copy(alpha = 0.32f)
                            },
                        ),
                )
            }
        }
    }
}
