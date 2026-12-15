package com.yfuse.feature.calendar

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import com.russhwolf.settings.Settings
import com.yfuse.core.data.CalendarReminderMode
import com.yfuse.core.data.broadcastEpochMillis
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.LocalAccentColors
import com.yfuse.core.designsystem.ThemeText
import com.yfuse.core.designsystem.pressable
import com.yfuse.core.model.CalendarEntry
import com.yfuse.core.util.currentEpochMillis
import com.yfuse.core.util.currentIsoDate

/** Null when notifications are available, or when this platform has no permission UI. */
internal val LocalCalendarNotificationSettings = compositionLocalOf<(() -> Unit)?> { null }

@Composable
internal fun CalendarNotificationWarning() {
    val openSettings = LocalCalendarNotificationSettings.current ?: return
    ThemeText(
        "系统通知已关闭，无法接收提醒 · 去设置",
        style = AppTypography.caption.strong,
        color = LocalAccentColors.current.accent,
        modifier = Modifier.pressable { openSettings() },
    )
}

internal fun broadcastReminderHint(
    mode: CalendarReminderMode,
    entries: List<CalendarEntry>,
    now: Long = currentEpochMillis(),
    today: String = currentIsoDate(),
): String? {
    if (mode != CalendarReminderMode.AtBroadcast && mode != CalendarReminderMode.BeforeAndAtBroadcast) return null
    var pendingDate: String? = null
    var timedDate: String? = null
    var ended = false
    for (entry in entries) {
        val episode = entry.episode
        ended = ended || episode.seriesEnded
        val date = episode.airDate
        val at = episode.broadcastEpochMillis()
        if (at != null && at >= now && (timedDate == null || date < timedDate)) timedDate = date
        if (at == null && date >= today && (pendingDate == null || date < pendingDate)) pendingDate = date
    }
    return when {
        timedDate != null && (pendingDate == null || timedDate <= pendingDate) -> null
        pendingDate != null -> "等待公布播出时间，公布后将自动提醒"
        ended -> "本剧已完结"
        else -> "暂无后续排期，已保留提醒设置"
    }
}

private const val SENT_PREFIX = "calendar.reminder.sent."
private const val MAX_SENT = 1_000
private const val DAY_MS = 86_400_000L

/** The cap is soft during a burst. Never evict a record within a reminder's active window. */
internal fun pruneReminderDedupKeys(
    settings: Settings,
    now: Long,
) {
    val sent =
        settings.keys.filter { it.startsWith(SENT_PREFIX) }.mapNotNull { key ->
            // Older versions stored booleans. Give them a full protection period on upgrade.
            val timestamp =
                runCatching { settings.getLongOrNull(key) }.getOrNull()
                    ?: now.also { settings.putLong(key, it) }
            if (now - timestamp > 30 * DAY_MS) {
                settings.remove(key)
                null
            } else {
                key to timestamp
            }
        }
    if (sent.size <= MAX_SENT) return
    sent
        .filter { now - it.second > DAY_MS }
        .sortedBy { it.second }
        .take(sent.size - MAX_SENT)
        .forEach { settings.remove(it.first) }
}
