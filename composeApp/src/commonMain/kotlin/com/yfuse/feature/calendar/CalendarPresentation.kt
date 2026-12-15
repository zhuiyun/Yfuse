package com.yfuse.feature.calendar

import com.yfuse.core.designsystem.AppIcons
import com.yfuse.core.designsystem.ItemAction
import com.yfuse.core.designsystem.LiftMenu
import com.yfuse.core.model.AiringAccessTier
import com.yfuse.core.model.AiringEpisode
import com.yfuse.core.model.AiringScheduleAuthority
import com.yfuse.core.model.CalendarDataIssue
import com.yfuse.core.model.CalendarDay
import com.yfuse.core.model.CalendarEntry
import com.yfuse.core.model.LibraryStatus
import com.yfuse.core.model.ShowOrigin
import com.yfuse.core.util.daysBetweenIso
import com.yfuse.core.util.isoWeekdayLabel
import com.yfuse.core.util.shiftIsoDate

internal val calendarWeekdays = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")

internal fun calendarWeekdayIndex(date: String): Int = calendarWeekdays.indexOf(isoWeekdayLabel(date)).coerceAtLeast(0)

internal fun currentWeekStart(today: String): String = shiftIsoDate(today, -calendarWeekdayIndex(today))

internal fun calendarWeekDays(
    days: List<CalendarDay>,
    today: String,
): List<CalendarDay> {
    val start = currentWeekStart(today)
    val byDate = days.associateBy(CalendarDay::date)
    return (0..6).map { offset ->
        val date = shiftIsoDate(start, offset)
        byDate[date] ?: CalendarDay(date = date, entries = emptyList())
    }
}

/** `今天` / `明天` / `3 天前` — a date alone makes the reader do the arithmetic. */
internal fun dayLabel(
    date: String,
    today: String,
): String =
    when (val delta = daysBetweenIso(today, date)) {
        0 -> "今天"
        1 -> "明天"
        2 -> "2 天后"
        -1 -> "昨天"
        -2 -> "前天"
        else -> if (delta > 0) "$delta 天后" else "${-delta} 天前"
    }

/**
 * 浮起菜单 on an entry of 追剧中心: the episode in the library once it has arrived, the show's airing
 * calendar (what a tap opens), and 追剧 for a show not followed yet. 取消追剧 stays in 追剧管理,
 * where it can be undone.
 */
internal fun calendarEntryLiftMenu(
    display: CalendarDisplayEntry,
    onOpenCalendar: () -> Unit,
    onOpenInLibrary: (() -> Unit)?,
    onFollow: (() -> Unit)?,
): LiftMenu {
    val entry = display.entry
    return LiftMenu(
        title = entry.episode.showTitle,
        meta = display.episodeLabel,
        onOpen = onOpenCalendar,
        sections =
            listOf(
                listOfNotNull(
                    onOpenInLibrary?.let {
                        ItemAction(label = "在媒体库打开", icon = AppIcons.Play, leavesPage = true, onSelect = it)
                    },
                    ItemAction(label = "播出日历", icon = AppIcons.WatchCalendar, onSelect = onOpenCalendar),
                ),
                listOfNotNull(onFollow?.let { ItemAction(label = "追剧", icon = AppIcons.Bell, onSelect = it) }),
            ),
    )
}

internal data class CalendarDisplayEntry(
    val entry: CalendarEntry,
    val episodeLabel: String,
    val statusLine: String? = null,
)

internal fun calendarSeasonPrefix(seasonNumber: Int): String? =
    when {
        seasonNumber <= 1 -> null
        seasonNumber >= 1900 -> "${seasonNumber}年"
        else -> "第 $seasonNumber 季"
    }

/** Unified Chinese episode coordinate for calendar cards (avoids mixing `第 2 集` with `S3 E10` / `S2026 E237`). */
internal fun calendarEpisodeLabel(episode: AiringEpisode): String {
    if (episode.isMovie) return "电影上映"
    val coordinate =
        listOfNotNull(
            calendarSeasonPrefix(episode.seasonNumber),
            "第 ${episode.episodeNumber} 集",
        ).joinToString(" · ")
    val title =
        episode.episodeTitle?.takeIf {
            it.isNotBlank() && it != "第 ${episode.episodeNumber} 集"
        }
    return listOfNotNull(coordinate, title).joinToString(" · ")
}

internal fun isForeignDailySoap(entry: CalendarEntry): Boolean {
    val ep = entry.episode
    return ep.origin == ShowOrigin.Foreign &&
        !entry.followed &&
        !entry.inLibrary &&
        (ep.seasonNumber >= 1900 || ep.episodeNumber >= 100)
}

internal fun String.containsCjk(): Boolean = any { ch -> ch in '\u4e00'..'\u9fff' }

/** Collapses a same-day multi-episode drop into one card without losing per-episode counts. */
internal fun coalesceCalendarEntries(entries: List<CalendarEntry>): List<CalendarDisplayEntry> =
    entries
        .groupBy { entry ->
            listOf(
                entry.episode.titleKey,
                entry.episode.seasonNumber.toString(),
                entry.episode.releaseAtUtc ?: entry.episode.airTime.orEmpty(),
                entry.episode.platforms.joinToString("|"),
            ).joinToString(":")
        }.values
        .map { group ->
            if (group.size == 1 || group.first().episode.isMovie) {
                val entry = group.first()
                return@map CalendarDisplayEntry(entry, calendarEpisodeLabel(entry.episode))
            }
            val sorted = group.sortedBy { it.episode.episodeNumber }
            val numbers = sorted.map { it.episode.episodeNumber }
            val rangeLabel =
                if (numbers.zipWithNext().all { (a, b) -> b == a + 1 }) {
                    "第 ${numbers.first()}～${numbers.last()} 集"
                } else {
                    numbers.joinToString("、", prefix = "第 ", postfix = " 集")
                }
            val label =
                listOfNotNull(
                    calendarSeasonPrefix(sorted.first().episode.seasonNumber),
                    rangeLabel,
                ).joinToString(" · ")
            val representative =
                sorted.maxBy { entry ->
                    val open = if (entry.openItemId != null) 10 else 0
                    open +
                        when (entry.status) {
                            LibraryStatus.InProgress -> 6
                            LibraryStatus.Available -> 5
                            LibraryStatus.Watched -> 4
                            LibraryStatus.Missing -> 3
                            LibraryStatus.Unaired -> 2
                            LibraryStatus.Unknown -> 1
                        }
                }
            val available =
                sorted.count {
                    it.status in setOf(LibraryStatus.Available, LibraryStatus.InProgress, LibraryStatus.Watched)
                }
            val inventoryConfirmed = sorted.none { it.status == LibraryStatus.Unknown }
            CalendarDisplayEntry(
                entry = representative,
                episodeLabel = label,
                statusLine =
                    if (inventoryConfirmed) {
                        "$available/${sorted.size} 集已入库 · ${broadcastStateLabel(representative)}"
                    } else {
                        broadcastStateLabel(representative)
                    },
            )
        }.sortedWith(
            // User-tracked/library shows first, then regular shows, then unfollowed foreign daily soaps;
            // within each tier sort by local broadcast time so a Seoul 20:00 is 19:00 here.
            compareBy<CalendarDisplayEntry> { display ->
                val e = display.entry
                when {
                    e.canOpenCalendarPlayback() -> 0
                    e.followed || e.inLibrary -> 1
                    isForeignDailySoap(e) -> 4
                    e.episode.showTitle.containsCjk() || e.episode.origin == ShowOrigin.Domestic -> 2
                    else -> 3
                }
            }.thenBy { localAirMinutes(it.entry.episode) }
                .thenBy { it.entry.episode.showTitle },
        )

internal fun broadcastStateLabel(entry: CalendarEntry): String {
    if (entry.discoveryOnly && !entry.followed) return "播出参考 · 不在媒体库"
    when (entry.dataIssue) {
        CalendarDataIssue.NoServer -> return "未连接媒体库，仅显示排期"
        CalendarDataIssue.LibraryLookupFailed -> return "媒体库查询失败，请刷新"
        CalendarDataIssue.IdentityUnmatched -> return "剧集身份待确认"
        null -> Unit
    }
    val episode = entry.episode
    val state =
        when (entry.status) {
            LibraryStatus.Unaired -> "等待播出"
            LibraryStatus.Missing -> "已播出，等待入库"
            LibraryStatus.Available -> "已入库未观看"
            LibraryStatus.InProgress -> "已入库"
            LibraryStatus.Watched -> "已完成"
            LibraryStatus.Unknown -> "仅供播出参考"
        }
    if (episode.scheduleAuthority == AiringScheduleAuthority.Tmdb) {
        return listOfNotNull(episode.scheduleProvider?.let { "$it 播出参考" }, state).joinToString(" · ")
    }
    val tier =
        when (episode.accessTier) {
            AiringAccessTier.Member -> "会员"
            AiringAccessTier.SviP -> "SVIP"
            AiringAccessTier.Free -> "免费"
            AiringAccessTier.Unknown -> null
        }
    return buildList {
        add(
            when (episode.scheduleAuthority) {
                AiringScheduleAuthority.Official -> "官方排期"
                AiringScheduleAuthority.Verified -> "多源确认"
                AiringScheduleAuthority.Library -> "媒体服务器日期"
                else -> "预计排期"
            },
        )
        episode.scheduleProvider?.let(::add)
        episode.scheduleConfidence?.let { add("可信度 $it") }
        broadcastTimeLabel(episode)?.let(::add)
        addAll(episode.platforms.take(2))
        tier?.let(::add)
        add(state)
    }.distinct().joinToString(" · ")
}

internal data class CalendarWeekStats(
    val scheduled: Int,
    val available: Int,
)

internal fun calendarWeeklyStats(
    days: List<CalendarDay>,
    today: String,
): Map<String, CalendarWeekStats> {
    val weekdayIndex = calendarWeekdayIndex(today)
    return days
        .flatMap(CalendarDay::entries)
        .filter { entry ->
            val delta = daysBetweenIso(today, entry.episode.airDate)
            delta in -weekdayIndex..(6 - weekdayIndex)
        }.groupBy { it.episode.titleKey }
        .mapValues { (_, entries) ->
            CalendarWeekStats(
                scheduled = entries.size,
                available =
                    entries.count {
                        it.status == LibraryStatus.Available ||
                            it.status == LibraryStatus.InProgress ||
                            it.status == LibraryStatus.Watched
                    },
            )
        }
}
