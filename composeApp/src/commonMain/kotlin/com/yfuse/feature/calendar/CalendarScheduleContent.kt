package com.yfuse.feature.calendar

import androidx.compose.animation.core.animateFloatAsState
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
import com.yfuse.core.designsystem.AppShapes
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.Dimens
import com.yfuse.core.designsystem.HapticSignal
import com.yfuse.core.designsystem.LocalAccentColors
import com.yfuse.core.designsystem.LocalAccessibilityOptions
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.Motion
import com.yfuse.core.designsystem.SkeletonBlock
import com.yfuse.core.designsystem.flatGlass
import com.yfuse.core.designsystem.floatingLightEnabled
import com.yfuse.core.designsystem.glass
import com.yfuse.core.designsystem.glassSelection
import com.yfuse.core.designsystem.lightPool
import com.yfuse.core.designsystem.pressable
import com.yfuse.core.model.CalendarDay
import com.yfuse.core.util.isoWeekdayLabel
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
    val lit = floatingLightEnabled()
    val selectionStyle =
        com.yfuse.core.designsystem
            .rememberGlassSelectionStyle()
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
                                    .glass(
                                        AppShapes.thumb,
                                        accent.accent.copy(alpha = if (palette.isDark) 0.12f else 0.07f),
                                    )
                            else ->
                                Modifier
                                    .glass(
                                        AppShapes.thumb,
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
                    modifier =
                        Modifier.drawBehind {
                            val alpha = underline.value.coerceIn(0f, 1f)
                            if (lit && alpha > 0f) {
                                val radius = size.height * 0.55f
                                lightPool(accent.accent, center, radius * 1.35f, 0.25f * alpha)
                                drawCircle(
                                    accent.accent,
                                    radius,
                                    alpha = alpha,
                                    style =
                                        androidx.compose.ui.graphics.drawscope
                                            .Stroke(1.dp.toPx()),
                                )
                            }
                        },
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
