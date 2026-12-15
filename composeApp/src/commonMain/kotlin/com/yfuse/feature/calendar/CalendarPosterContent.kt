package com.yfuse.feature.calendar

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.AppIcons
import com.yfuse.core.designsystem.AppShapes
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.Dimens
import com.yfuse.core.designsystem.FallbackImage
import com.yfuse.core.designsystem.HapticSignal
import com.yfuse.core.designsystem.HeroInk
import com.yfuse.core.designsystem.HeroTextShadow
import com.yfuse.core.designsystem.LiftMenu
import com.yfuse.core.designsystem.LocalAccentColors
import com.yfuse.core.designsystem.LocalAccessibilityOptions
import com.yfuse.core.designsystem.LocalHaptics
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.Motion
import com.yfuse.core.designsystem.Semantic
import com.yfuse.core.designsystem.pressable
import com.yfuse.core.designsystem.pressableTarget
import com.yfuse.core.model.CalendarDataIssue
import com.yfuse.core.model.CalendarDay
import com.yfuse.core.model.CalendarEntry
import com.yfuse.core.model.LibraryStatus
import com.yfuse.core.model.ShowOrigin
import com.yfuse.core.network.TmdbImages
import com.yfuse.core.util.isoWeekdayLabel
import com.yfuse.core.util.shiftIsoDate
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import com.yfuse.core.designsystem.ThemeIcon as Icon
import com.yfuse.core.designsystem.ThemeText as Text

internal fun calendarFeaturedEntry(entries: List<CalendarDisplayEntry>): CalendarDisplayEntry? =
    entries.firstOrNull { it.entry.canOpenCalendarPlayback() }
        ?: entries.firstOrNull { it.entry.followed }
        ?: entries.firstOrNull { it.entry.inLibrary }
        ?: entries.firstOrNull {
            !isForeignDailySoap(it.entry) &&
                (
                    it.entry.episode.showTitle
                        .containsCjk() ||
                        it.entry.episode.origin == ShowOrigin.Domestic
                ) &&
                (it.entry.episode.posterPath != null || it.entry.posterUrls.isNotEmpty())
        }
        ?: entries.firstOrNull { !isForeignDailySoap(it.entry) }
        ?: entries.firstOrNull()

internal fun CalendarEntry.canOpenCalendarPlayback(): Boolean =
    itemId != null && status in setOf(LibraryStatus.Available, LibraryStatus.InProgress, LibraryStatus.Watched)

internal fun calendarDateAfterFiltering(
    days: List<CalendarDay>,
    today: String,
    selectedDate: String,
): String =
    when {
        days.isEmpty() || days.any { it.date == selectedDate } -> selectedDate
        else -> days.firstOrNull { it.date >= today }?.date ?: days.last().date
    }

@Composable
internal fun CalendarPosterResults(
    days: List<CalendarDay>,
    today: String,
    selectedDate: String,
    onSelectDate: (String) -> Unit,
    scheduleChangesCount: Int = 0,
    changesExpanded: Boolean = false,
    onToggleChanges: () -> Unit = {},
    bottomContentInset: Dp,
    onOpen: (CalendarEntry) -> Unit,
    onPlay: (CalendarEntry) -> Unit,
    onFollow: (CalendarEntry) -> Unit,
    backdrop: suspend (CalendarEntry) -> String?,
    liftMenu: (CalendarDisplayEntry) -> LiftMenu,
) {
    val palette = LocalPalette.current
    val accent = LocalAccentColors.current
    val haptics = LocalHaptics.current
    val reduceMotion = LocalAccessibilityOptions.current.reduceMotion
    val daysByDate = remember(days) { days.associateBy(CalendarDay::date) }
    val entries =
        remember(daysByDate, selectedDate) {
            coalesceCalendarEntries(daysByDate[selectedDate]?.entries.orEmpty())
        }
    val week = remember(days, selectedDate) { calendarWeekDays(days, selectedDate) }
    val firstWeek = remember(days, today) { currentWeekStart(minOf(days.minOfOrNull { it.date } ?: today, today)) }
    val lastWeek = remember(days, today) { currentWeekStart(maxOf(days.maxOfOrNull { it.date } ?: today, today)) }
    val minDate = firstWeek
    val maxDate = remember(lastWeek) { shiftIsoDate(lastWeek, 6) }
    val selectDateWithHaptic: (String) -> Unit = { target ->
        if (target != selectedDate) {
            haptics.play(HapticSignal.Select)
            onSelectDate(target)
        }
    }
    val dateSummary =
        remember(selectedDate, entries) {
            val month =
                selectedDate
                    .substring(5, 7)
                    .toIntOrNull()
                    ?.toString()
                    .orEmpty()
            val day =
                selectedDate
                    .takeLast(2)
                    .toIntOrNull()
                    ?.toString()
                    .orEmpty()
            "${month}月${day}日 ${isoWeekdayLabel(
                selectedDate,
            )} · ${entries.distinctBy { it.entry.episode.titleKey }.size}部"
        }

    Column(Modifier.fillMaxSize()) {
        androidx.compose.foundation.layout.BoxWithConstraints(
            Modifier.fillMaxWidth().padding(horizontal = Dimens.pageHorizontal, vertical = 2.dp),
        ) {
            val fontScale = androidx.compose.ui.platform.LocalDensity.current.fontScale
            val minimumWidth = if (scheduleChangesCount > 0) 420.dp else 345.dp
            val compact = maxWidth < minimumWidth * fontScale
            Column(Modifier.fillMaxWidth()) {
                if (compact) {
                    Text(dateSummary, style = AppTypography.body.strong, color = palette.text)
                }
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
                ) {
                    if (!compact) {
                        Text(
                            dateSummary,
                            style = AppTypography.body.strong,
                            color = palette.text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    androidx.compose.foundation.layout.FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (scheduleChangesCount > 0) {
                            Row(
                                Modifier
                                    .pressableTarget(
                                        shape = AppShapes.pill,
                                        onClickLabel =
                                            if (changesExpanded) "收起排期调整" else "查看 $scheduleChangesCount 条排期调整",
                                        onClick = onToggleChanges,
                                    ).clip(AppShapes.pill)
                                    .background(accent.accent.copy(alpha = if (palette.isDark) 0.16f else 0.10f))
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    "${scheduleChangesCount}条调整",
                                    style = AppTypography.caption.medium,
                                    color = accent.accent,
                                    maxLines = 1,
                                )
                                Icon(
                                    if (changesExpanded) AppIcons.ChevronDown else AppIcons.ChevronRight,
                                    contentDescription = null,
                                    tint = accent.accent,
                                    modifier = Modifier.size(11.dp),
                                )
                            }
                        }
                        if (selectedDate != today) {
                            Text(
                                "今天",
                                style = AppTypography.caption.strong,
                                color = accent.accent,
                                modifier =
                                    Modifier
                                        .pressableTarget(
                                            shape = AppShapes.pill,
                                            onClickLabel = "回到今天",
                                        ) { onSelectDate(today) }
                                        .clip(AppShapes.pill)
                                        .background(accent.accent.copy(alpha = if (palette.isDark) 0.18f else 0.10f))
                                        .padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Box(
                                Modifier
                                    .pressableTarget(
                                        shape = CircleShape,
                                        enabled = week.first().date > firstWeek,
                                        onClickLabel = "上一周",
                                    ) {
                                        onSelectDate(shiftIsoDate(selectedDate, -7))
                                    }.size(28.dp)
                                    .clip(CircleShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    AppIcons.ChevronLeft,
                                    "上一周",
                                    tint =
                                        if (week.first().date >
                                            firstWeek
                                        ) {
                                            palette.sub
                                        } else {
                                            palette.hint.copy(alpha = 0.35f)
                                        },
                                    modifier = Modifier.size(14.dp),
                                )
                            }
                            Box(
                                Modifier
                                    .pressableTarget(
                                        shape = CircleShape,
                                        enabled = week.first().date < lastWeek,
                                        onClickLabel = "下一周",
                                    ) {
                                        onSelectDate(shiftIsoDate(selectedDate, 7))
                                    }.size(28.dp)
                                    .clip(CircleShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    AppIcons.ChevronRight,
                                    "下一周",
                                    tint =
                                        if (week.first().date <
                                            lastWeek
                                        ) {
                                            palette.sub
                                        } else {
                                            palette.hint.copy(alpha = 0.35f)
                                        },
                                    modifier = Modifier.size(14.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
        val weekStarts =
            remember(firstWeek, lastWeek) {
                generateSequence(firstWeek) { date -> if (date < lastWeek) shiftIsoDate(date, 7) else null }.toList()
            }
        val selectedWeek = weekStarts.indexOf(week.first().date).coerceAtLeast(0)
        val pager = rememberPagerState(initialPage = selectedWeek) { weekStarts.size }
        val weekday by rememberUpdatedState(week.indexOfFirst { it.date == selectedDate }.coerceAtLeast(0))
        val chooseDate by rememberUpdatedState(selectDateWithHaptic)
        LaunchedEffect(selectedWeek, weekStarts) {
            if (pager.currentPage != selectedWeek) pager.scrollToPage(selectedWeek)
        }
        LaunchedEffect(pager, weekStarts) {
            snapshotFlow { pager.settledPage }.drop(1).collect { index ->
                weekStarts.getOrNull(index)?.let { start -> chooseDate(shiftIsoDate(start, weekday)) }
            }
        }
        HorizontalPager(state = pager, key = { weekStarts[it] }) { index ->
            val visibleWeek = remember(days, weekStarts[index]) { calendarWeekDays(days, weekStarts[index]) }
            CalendarWeekNavigator(visibleWeek, today, selectedDate) { chooseDate(it.date) }
        }
        Box(
            Modifier
                .fillMaxWidth()
                .padding(top = 6.dp)
                .height(0.5.dp)
                .background(palette.border.copy(alpha = 0.6f)),
        )
        val dragOffset =
            remember(selectedDate, minDate, maxDate, reduceMotion) {
                androidx.compose.animation.core
                    .Animatable(0f)
            }
        val dragScope = androidx.compose.runtime.rememberCoroutineScope()
        val calm =
            com.yfuse.core.designsystem
                .calmMotion()
        val dragEnabled = !reduceMotion && !calm
        AnimatedContent(
            targetState = selectedDate,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clipToBounds()
                    .graphicsLayer {
                        val dx = dragOffset.value
                        if (dx != 0f && dragEnabled) {
                            translationX = dx
                            val dragRatio = (kotlin.math.abs(dx) / size.width.coerceAtLeast(1f)).coerceIn(0f, 0.35f)
                            val s = 1f - dragRatio * 0.06f
                            scaleX = s
                            scaleY = s
                            alpha = 1f - dragRatio * 0.35f
                        }
                    }.pointerInput(selectedDate, minDate, maxDate, dragEnabled) {
                        var accumulated = 0f
                        val thresholdPx = 72.dp.toPx()
                        val maxPullPx = 110.dp.toPx()
                        detectHorizontalDragGestures(
                            onDragStart = { accumulated = 0f },
                            onDragCancel = {
                                accumulated = 0f
                                dragScope.launch {
                                    dragOffset.animateTo(0f, Motion.settle(reduceMotion))
                                }
                            },
                            onDragEnd = {
                                val switched =
                                    if (accumulated <= -thresholdPx) {
                                        val next = shiftIsoDate(selectedDate, 1)
                                        if (next <= maxDate) {
                                            selectDateWithHaptic(next)
                                            true
                                        } else {
                                            false
                                        }
                                    } else if (accumulated >= thresholdPx) {
                                        val prev = shiftIsoDate(selectedDate, -1)
                                        if (prev >= minDate) {
                                            selectDateWithHaptic(prev)
                                            true
                                        } else {
                                            false
                                        }
                                    } else {
                                        false
                                    }
                                accumulated = 0f
                                dragScope.launch {
                                    if (switched || reduceMotion) {
                                        dragOffset.snapTo(0f)
                                    } else {
                                        dragOffset.animateTo(0f, Motion.overscroll())
                                    }
                                }
                            },
                            onHorizontalDrag = { _, dragAmount ->
                                accumulated += dragAmount
                                if (dragEnabled) {
                                    val atEdge =
                                        (accumulated < 0f && selectedDate >= maxDate) ||
                                            (accumulated > 0f && selectedDate <= minDate)
                                    val factor = if (atEdge) 0.24f else 0.55f
                                    val visual = (accumulated * factor).coerceIn(-maxPullPx, maxPullPx)
                                    dragScope.launch { dragOffset.snapTo(visual) }
                                }
                            },
                        )
                    },
            transitionSpec = {
                val transform =
                    if (reduceMotion) {
                        androidx.compose.animation.EnterTransition.None togetherWith
                            androidx.compose.animation.ExitTransition.None
                    } else if (calm) {
                        fadeIn(Motion.tween(Motion.QUICK)) togetherWith fadeOut(Motion.tween(Motion.QUICK))
                    } else {
                        val forward = targetState > initialState
                        val enter =
                            slideInHorizontally(Motion.tween(Motion.STANDARD)) { full ->
                                if (forward) full / 4 else -full / 4
                            } + fadeIn(Motion.tween(Motion.STANDARD))
                        val exit =
                            slideOutHorizontally(Motion.tween(Motion.QUICK)) { full ->
                                if (forward) -full / 5 else full / 5
                            } + fadeOut(Motion.tween(Motion.QUICK))
                        enter togetherWith exit
                    }
                transform using Motion.sizeTransform(reduceMotion)
            },
            label = "calendarDaySwipe",
        ) { activeDate ->
            val dayEntries =
                remember(daysByDate, activeDate) {
                    coalesceCalendarEntries(daysByDate[activeDate]?.entries.orEmpty())
                }
            val isPastDate = activeDate < today
            val featuredCandidate = remember(dayEntries) { calendarFeaturedEntry(dayEntries) }
            // Only promote a Hero banner when the user actually has a playable, followed, or in-library show;
            // otherwise render a unified vertical poster list so 5-6 shows fit cleanly above the fold.
            val featured =
                remember(featuredCandidate) {
                    featuredCandidate?.takeIf {
                        it.entry.canOpenCalendarPlayback() || it.entry.followed || it.entry.inLibrary
                    }
                }
            val rest = remember(dayEntries, featured) { dayEntries.filterNot { it === featured } }
            androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
                val wideCalendar = maxWidth >= 600.dp
                if (wideCalendar && featured != null) {
                    Row(
                        Modifier
                            .fillMaxSize()
                            .padding(
                                start = Dimens.pageHorizontal,
                                end = Dimens.pageHorizontal,
                                top = 4.dp,
                                bottom = bottomContentInset + 16.dp,
                            ),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Box(Modifier.weight(0.46f)) {
                            CalendarFeaturedPoster(
                                display = featured,
                                resolveBackdrop = backdrop,
                                onOpen = { onOpen(featured.entry) },
                                onPlay = { onPlay(featured.entry) },
                                onFollow = { onFollow(featured.entry) },
                            )
                        }
                        LazyColumn(
                            Modifier.weight(0.54f).fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (rest.isNotEmpty()) {
                                item(key = "remaining-heading", contentType = "calendar-heading") {
                                    Row(
                                        Modifier.fillMaxWidth().padding(bottom = 2.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text("当日更多", style = AppTypography.body.strong, color = palette.text)
                                        Text(
                                            "${rest.size} 部",
                                            style = AppTypography.caption.medium,
                                            color = palette.sub,
                                        )
                                    }
                                }
                                items(
                                    items = rest,
                                    key = { it.entry.episode.mediaKey },
                                    contentType = { "calendar-row" },
                                ) { display ->
                                    CalendarPosterRow(
                                        display = display,
                                        isPastDate = isPastDate,
                                        onOpen = { onOpen(display.entry) },
                                        onPlay = { onPlay(display.entry) },
                                        onFollow = { onFollow(display.entry) },
                                    )
                                }
                            } else {
                                item(key = "calendar-wide-single") {
                                    Text(
                                        if (activeDate == today) "今天仅有这一部更新" else "$activeDate 仅有这一部更新",
                                        style = AppTypography.body.regular,
                                        color = palette.sub,
                                        modifier = Modifier.padding(vertical = 24.dp),
                                    )
                                }
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        Modifier.fillMaxSize(),
                        contentPadding =
                            PaddingValues(
                                start = Dimens.pageHorizontal,
                                end = Dimens.pageHorizontal,
                                top = 10.dp,
                                bottom = bottomContentInset + 16.dp,
                            ),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (featured != null) {
                            item(
                                key = "featured:${featured.entry.episode.mediaKey}",
                                contentType = "calendar-featured",
                            ) {
                                CalendarFeaturedPoster(
                                    display = featured,
                                    resolveBackdrop = backdrop,
                                    onOpen = { onOpen(featured.entry) },
                                    onPlay = { onPlay(featured.entry) },
                                    onFollow = { onFollow(featured.entry) },
                                )
                            }
                        } else if (rest.isEmpty()) {
                            item(key = "calendar-empty", contentType = "calendar-empty") {
                                Text(
                                    "这一天没有排期，左右滑动或点选其他日期。",
                                    style = AppTypography.body.regular,
                                    color = palette.sub,
                                    modifier = Modifier.padding(vertical = 36.dp),
                                )
                            }
                        }
                        if (rest.isNotEmpty()) {
                            if (featured != null) {
                                item(key = "remaining-heading", contentType = "calendar-heading") {
                                    Row(
                                        Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 2.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text("当日更多", style = AppTypography.body.strong, color = palette.text)
                                        Text(
                                            "${rest.size} 部",
                                            style = AppTypography.caption.medium,
                                            color = palette.sub,
                                        )
                                    }
                                }
                            }
                            items(
                                items = rest,
                                key = { it.entry.episode.mediaKey },
                                contentType = { "calendar-row" },
                            ) { display ->
                                CalendarPosterRow(
                                    display = display,
                                    isPastDate = isPastDate,
                                    onOpen = { onOpen(display.entry) },
                                    onPlay = { onPlay(display.entry) },
                                    onFollow = { onFollow(display.entry) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CalendarFeaturedPoster(
    display: CalendarDisplayEntry,
    resolveBackdrop: suspend (CalendarEntry) -> String?,
    onOpen: () -> Unit,
    onPlay: () -> Unit,
    onFollow: () -> Unit,
) {
    val entry = display.entry
    val palette = LocalPalette.current
    val accent = LocalAccentColors.current
    var backdropPath by remember(entry.episode.titleKey) { mutableStateOf<String?>(null) }
    LaunchedEffect(entry.episode.titleKey) { backdropPath = resolveBackdrop(entry) }
    val urls =
        remember(backdropPath, entry.episode.posterPath, entry.posterUrls) {
            listOf(
                TmdbImages.backdrop(backdropPath),
                TmdbImages.media(backdropPath, "w780"),
                TmdbImages.poster(entry.episode.posterPath),
            ) + entry.posterUrls
        }
    val statusText = remember(entry) { calendarPosterStatus(entry) }
    val heroBadge =
        remember(entry) {
            when {
                entry.canOpenCalendarPlayback() -> "可播放"
                entry.followed -> "正在追"
                entry.inLibrary -> "媒体库"
                entry.episode.platforms.isNotEmpty() -> entry.episode.platforms.first()
                entry.episode.origin == ShowOrigin.Domestic -> "国产"
                entry.episode.origin == ShowOrigin.Foreign -> "海外"
                else -> null
            }
        }
    val cardBorder = palette.text.copy(alpha = if (palette.isDark) 0.14f else 0.08f)

    Box(
        Modifier
            .fillMaxWidth()
            .height(144.dp)
            .clip(AppShapes.card)
            .background(palette.card3)
            .border(Dimens.hairline, cardBorder, AppShapes.card)
            .pressable(onClickLabel = "查看${entry.episode.showTitle}排期", focusShape = AppShapes.card, onClick = onOpen),
    ) {
        FallbackImage(
            urls = urls,
            contentDescription = null,
            fitNarrow = true,
            modifier = Modifier.matchParentSize(),
        )
        Box(
            Modifier.matchParentSize().background(
                Brush.verticalGradient(
                    0f to Color.Transparent,
                    0.26f to HeroInk.copy(alpha = 0.14f),
                    0.56f to HeroInk.copy(alpha = 0.56f),
                    0.82f to HeroInk.copy(alpha = 0.82f),
                    1f to HeroInk.copy(alpha = 0.92f),
                ),
            ),
        )
        if (heroBadge != null) {
            Text(
                heroBadge,
                style = AppTypography.caption.strong,
                color = Color.White,
                maxLines = 1,
                modifier =
                    Modifier
                        .align(Alignment.TopStart)
                        .padding(start = 12.dp, top = 10.dp)
                        .clip(AppShapes.pill)
                        .background(HeroInk.copy(alpha = 0.52f))
                        .padding(horizontal = 8.dp, vertical = 3.dp),
            )
        }
        Row(
            Modifier
                .fillMaxWidth()
                .align(Alignment.BottomStart)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    entry.episode.showTitle,
                    style = AppTypography.section.strong.copy(shadow = HeroTextShadow),
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "${display.episodeLabel} · $statusText",
                    style = AppTypography.caption.medium,
                    color = Color.White.copy(alpha = 0.88f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (entry.canOpenCalendarPlayback()) {
                Box(
                    Modifier
                        .pressableTarget(shape = CircleShape, onClickLabel = "打开可播放内容", onClick = onPlay)
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(accent.accent),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(AppIcons.Play, null, tint = accent.onAccent, modifier = Modifier.size(16.dp))
                }
            } else if (entry.episode.canFollow) {
                Row(
                    Modifier
                        .pressableTarget(
                            shape = AppShapes.pill,
                            haptic = HapticSignal.Confirm,
                            onClickLabel = if (entry.followed) "取消追剧" else "追剧",
                            onClick = onFollow,
                        ).clip(AppShapes.pill)
                        .background(
                            if (entry.followed) {
                                accent.accent.copy(alpha = 0.90f)
                            } else {
                                Color.White.copy(alpha = 0.22f)
                            },
                        ).padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        if (entry.followed) AppIcons.Check else AppIcons.Bell,
                        null,
                        tint = if (entry.followed) accent.onAccent else Color.White,
                        modifier = Modifier.size(13.dp),
                    )
                    Text(
                        if (entry.followed) "已追" else "追剧",
                        style = AppTypography.caption.strong,
                        color = if (entry.followed) accent.onAccent else Color.White,
                        maxLines = 1,
                    )
                }
            } else {
                Icon(
                    AppIcons.ChevronRight,
                    "查看排期",
                    tint = Color.White.copy(alpha = 0.86f),
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@Composable
private fun CalendarPosterRow(
    display: CalendarDisplayEntry,
    isPastDate: Boolean,
    onOpen: () -> Unit,
    onPlay: () -> Unit,
    onFollow: () -> Unit,
) {
    val entry = display.entry
    val palette = LocalPalette.current
    val accent = LocalAccentColors.current
    val cardSurface = palette.card.compositeOver(palette.background)
    val cardBorder =
        if (palette.isDark) palette.border.copy(alpha = 0.65f) else palette.border.copy(alpha = 0.90f)
    val posters =
        remember(entry.episode.posterPath, entry.posterUrls) {
            listOf(
                TmdbImages.poster(entry.episode.posterPath, "w185"),
                TmdbImages.media(entry.episode.posterPath, "w185"),
            ) + entry.posterUrls
        }
    val statusText = remember(entry, isPastDate) { calendarPosterStatus(entry, isPastDate) }
    val statusColor =
        when (entry.status) {
            LibraryStatus.Available, LibraryStatus.InProgress -> palette.statusText(Semantic.Success)
            LibraryStatus.Missing -> palette.statusText(Semantic.Warning)
            else -> palette.sub2
        }
    val playable = entry.canOpenCalendarPlayback()

    Row(
        Modifier
            .fillMaxWidth()
            .clip(AppShapes.card)
            .background(cardSurface)
            .border(Dimens.hairline, cardBorder.copy(alpha = cardBorder.alpha * 0.36f), AppShapes.card)
            .pressable(focusShape = AppShapes.card, onClickLabel = "查看${entry.episode.showTitle}排期", onClick = onOpen)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.spacedBy(11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FallbackImage(
            posters,
            null,
            Modifier
                .width(50.dp)
                .height(72.dp)
                .clip(AppShapes.thumb)
                .background(palette.card3),
        )
        val episodeMeta =
            remember(display.episodeLabel, entry.episode.platforms, entry.episode.origin) {
                val sourceTag =
                    entry.episode.platforms
                        .firstOrNull()
                        ?.takeIf(String::isNotBlank)
                        ?: when (entry.episode.origin) {
                            ShowOrigin.Domestic -> "国产"
                            ShowOrigin.Foreign -> "海外"
                            ShowOrigin.Unknown -> null
                        }
                listOfNotNull(display.episodeLabel, sourceTag).joinToString(" · ")
            }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                entry.episode.showTitle,
                style = AppTypography.body.strong,
                color = palette.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                episodeMeta,
                style = AppTypography.caption.medium,
                color = if (playable) accent.accent else palette.sub,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                statusText,
                style = AppTypography.caption.regular,
                color = statusColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (playable) {
            Box(
                Modifier
                    .pressableTarget(
                        shape = CircleShape,
                        onClickLabel = "播放${entry.episode.showTitle}",
                        onClick = onPlay,
                    ).size(34.dp)
                    .clip(CircleShape)
                    .background(accent.accent),
                contentAlignment = Alignment.Center,
            ) {
                Icon(AppIcons.Play, null, tint = accent.onAccent, modifier = Modifier.size(14.dp))
            }
        } else if (entry.episode.canFollow) {
            val reduceMotion = LocalAccessibilityOptions.current.reduceMotion
            val followBg by androidx.compose.animation.animateColorAsState(
                targetValue =
                    if (entry.followed) {
                        accent.accent.copy(alpha = if (palette.isDark) 0.22f else 0.12f)
                    } else {
                        palette.text.copy(alpha = if (palette.isDark) 0.08f else 0.05f)
                    },
                animationSpec = Motion.settle(reduceMotion),
                label = "calendarFollowBg",
            )
            val followTint by androidx.compose.animation.animateColorAsState(
                targetValue = if (entry.followed) accent.accent else palette.sub,
                animationSpec = Motion.settle(reduceMotion),
                label = "calendarFollowTint",
            )
            if (entry.followed) {
                Row(
                    Modifier
                        .pressableTarget(
                            shape = AppShapes.pill,
                            haptic = HapticSignal.Confirm,
                            onClickLabel = "取消追剧",
                            onClick = onFollow,
                        ).clip(AppShapes.pill)
                        .background(followBg)
                        .padding(horizontal = 9.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(AppIcons.Check, null, tint = followTint, modifier = Modifier.size(12.dp))
                    Text("已追", style = AppTypography.caption.strong, color = followTint, maxLines = 1)
                }
            } else {
                Row(
                    Modifier
                        .pressableTarget(
                            shape = AppShapes.pill,
                            haptic = HapticSignal.Confirm,
                            onClickLabel = "追剧",
                            onClick = onFollow,
                        ).clip(AppShapes.pill)
                        .background(followBg)
                        .padding(horizontal = 9.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    com.yfuse.core.designsystem.BurstIcon(
                        icon = AppIcons.Bell,
                        active = false,
                        contentDescription = null,
                        tint = followTint,
                        burstColor = accent.accent,
                        iconSize = 13.dp,
                    )
                    Text("追剧", style = AppTypography.caption.medium, color = followTint, maxLines = 1)
                }
            }
        }
    }
}

internal fun calendarPosterStatus(
    entry: CalendarEntry,
    isPastDate: Boolean = false,
): String {
    val rawTime = broadcastTimeLabel(entry.episode)
    val timeLabel =
        when {
            rawTime != null -> rawTime
            isPastDate && entry.status != LibraryStatus.Unaired -> null
            else -> "时间待定"
        }
    val stateLabel =
        if (entry.discoveryOnly && !entry.followed) {
            when (entry.status) {
                LibraryStatus.Unaired -> "未播出"
                else -> "未收录"
            }
        } else {
            when (entry.status) {
                LibraryStatus.Available -> "可播放"
                LibraryStatus.InProgress -> "继续观看"
                LibraryStatus.Watched -> "已看"
                LibraryStatus.Unaired -> "未播出"
                LibraryStatus.Missing -> "待入库"
                LibraryStatus.Unknown ->
                    when (entry.dataIssue) {
                        CalendarDataIssue.NoServer -> "未连接媒体库"
                        CalendarDataIssue.LibraryLookupFailed -> "查询失败"
                        CalendarDataIssue.IdentityUnmatched -> "待匹配"
                        null -> if (entry.availabilityStale) "查询中" else "待确认"
                    }
            }
        }
    return listOfNotNull(timeLabel, stateLabel).joinToString(" · ")
}
