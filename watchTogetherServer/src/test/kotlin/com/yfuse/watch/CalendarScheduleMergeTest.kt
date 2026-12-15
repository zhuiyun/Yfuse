package com.yfuse.watch

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CalendarScheduleMergeTest {
    @Test
    fun reversed_dates_cannot_enter_a_new_publication_from_a_fragment_or_a_retained_snapshot() {
        val first = CalendarEpisode(1, "2026-12-17")
        val second = CalendarEpisode(2, "2026-12-04")
        val previous = schedule(listOf(second))
        val incoming = schedule(listOf(first)).copy(revision = "next")
        assertEquals(previous.copy(revision = "next"), mergeCollectedCalendarSchedule(previous, incoming))
        val invalid = schedule(listOf(first, second))
        assertFalse(invalid.hasConsistentDates())
        val corrected = schedule(listOf(CalendarEpisode(1, "2026-12-03")))
        assertEquals(corrected, mergeCollectedCalendarSchedule(invalid, corrected))
        assertTrue(schedule(listOf(second, CalendarEpisode(1, "2026-12-04"))).hasConsistentDates())
        assertTrue(schedule(listOf(second, CalendarEpisode(5, "2026-12-11"))).hasConsistentDates())
    }

    @Test
    fun one_precise_premiere_does_not_give_retained_future_episodes_a_clock() {
        val previous = schedule(listOf(CalendarEpisode(4, "2026-09-23")))
        val opening = calendarEpisodeWithClock(1, "2026-09-22", "18:00", "Asia/Shanghai")
        val incoming = schedule(listOf(opening)).copy(airTime = "18:00", timeZoneId = "Asia/Shanghai")
        val merged = mergeCollectedCalendarSchedule(previous, incoming)
        assertEquals(null, merged.airTime)
        assertEquals(null, merged.timeZoneId)
        assertEquals(opening, merged.episodes.first())
        assertEquals(CalendarEpisode(4, "2026-09-23"), merged.episodes.last())
    }

    @Test
    fun a_daily_post_keeps_the_future_dates_from_the_complete_calendar() {
        val previous = schedule(listOf(CalendarEpisode(1, "2026-10-11"), CalendarEpisode(2, "2026-10-12")))
        val update = schedule(listOf(CalendarEpisode(1, "2026-10-11"))).copy(revision = "2026-10-11-r2")
        val merged = mergeCollectedCalendarSchedule(previous, update)
        assertEquals(listOf("2026-10-11", "2026-10-12"), merged.episodes.map { it.airDate })
        assertEquals(update.revision, merged.revision)
    }

    @Test
    fun a_published_correction_updates_its_coordinate_and_keeps_other_dates() {
        val previous = schedule(listOf(CalendarEpisode(1, "2026-10-11"), CalendarEpisode(2, "2026-10-12")))
        val update = schedule(listOf(CalendarEpisode(1, "2026-10-10")))
        assertEquals(
            listOf("2026-10-10", "2026-10-12"),
            mergeCollectedCalendarSchedule(previous, update).episodes.map { it.airDate },
        )
    }

    @Test
    fun seasons_and_access_tiers_are_never_spliced_together() {
        val previous = schedule(listOf(CalendarEpisode(1, "2026-10-11"), CalendarEpisode(2, "2026-10-12")))
        val otherSeason = schedule(listOf(CalendarEpisode(1, "2026-10-20"))).copy(seasonNumber = 2)
        val otherTier = otherSeason.copy(seasonNumber = 1, accessTier = "Free")
        assertEquals(otherSeason, mergeCollectedCalendarSchedule(previous, otherSeason))
        assertEquals(otherTier, mergeCollectedCalendarSchedule(previous, otherTier))
    }

    private fun schedule(episodes: List<CalendarEpisode>) =
        CalendarSeries(
            tmdbId = 42,
            title = "剧集",
            seasonNumber = 1,
            platforms = listOf("腾讯视频"),
            accessTier = "Member",
            sourceUrl = "https://v.qq.com/example",
            revision = "2026-10-11-r1",
            updatedAt = "2026-10-11T01:00:00Z",
            episodes = episodes,
        )
}
