package com.yfuse.feature.calendar

import com.russhwolf.settings.MapSettings
import com.yfuse.core.data.CalendarReminderMode
import com.yfuse.core.model.AiringEpisode
import com.yfuse.core.model.CalendarEntry
import com.yfuse.core.model.LibraryStatus
import com.yfuse.core.model.ShowOrigin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CalendarReminderStateTest {
    @Test
    fun recentBurstsAndLegacyKeysSurvivePruningRegardlessOfKeyOrder() {
        val settings = MapSettings()
        val now = 40 * 86_400_000L
        val prefix = "calendar.reminder.sent."
        repeat(1_020) { settings.putLong("${prefix}air.$it", now - it) }
        settings.putLong("${prefix}z.old", now - 2 * 86_400_000L)
        settings.putLong("${prefix}expired", 1L)
        settings.putBoolean("${prefix}before.legacy", true)
        settings.putBoolean("other", true)
        pruneReminderDedupKeys(settings, now)
        pruneReminderDedupKeys(settings, now + 90 * 60_000L)
        assertTrue(settings.hasKey("${prefix}air.0"))
        assertEquals(now, settings.getLongOrNull("${prefix}before.legacy"))
        assertFalse(settings.hasKey("${prefix}z.old"))
        assertFalse(settings.hasKey("${prefix}expired"))
        assertTrue(settings.getBoolean("other", false))
        pruneReminderDedupKeys(settings, now + 2 * 86_400_000L)
        assertEquals(1_001, settings.keys.size)
        assertTrue(settings.hasKey("${prefix}air.0"))
        assertFalse(settings.hasKey("${prefix}air.1019"))
    }

    @Test
    fun onlyTimeBasedRemindersWaitForExactTimes() {
        for (mode in CalendarReminderMode.entries) {
            val timed = mode == CalendarReminderMode.AtBroadcast || mode == CalendarReminderMode.BeforeAndAtBroadcast
            assertEquals(timed, broadcastReminderHint(mode, emptyList(), 0L) != null)
        }
    }

    @Test
    fun unknownDateMissingTimeEndedAndResumedAreDifferentStates() {
        val episode = AiringEpisode(1, "剧", null, 1, 1, null, "2026-09-22", ShowOrigin.Domestic)

        fun hint(vararg rows: AiringEpisode) =
            broadcastReminderHint(
                CalendarReminderMode.AtBroadcast,
                rows.map { CalendarEntry(it, LibraryStatus.Unknown) },
                now = 1_789_920_000_000L,
                today = "2026-09-22",
            )
        val old = episode.copy(airDate = "2026-09-10", seriesEnded = true)
        assertEquals("暂无后续排期，已保留提醒设置", hint())
        assertEquals("暂无后续排期，已保留提醒设置", hint(old.copy(seriesEnded = false)))
        assertEquals("本剧已完结", hint(old))
        assertEquals("等待公布播出时间，公布后将自动提醒", hint(old, episode))
        assertEquals(null, hint(old, episode.copy(airTime = "18:00", timeZoneId = "Asia/Shanghai")))
    }
}
