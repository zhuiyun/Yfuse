package com.yfuse.feature.calendar

import com.yfuse.core.model.AiringEpisode
import com.yfuse.core.model.CalendarDataIssue
import com.yfuse.core.model.CalendarDay
import com.yfuse.core.model.CalendarEntry
import com.yfuse.core.model.LibraryStatus
import com.yfuse.core.model.ShowOrigin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CalendarPosterContentTest {
    @Test
    fun filtering_selects_the_first_future_update_but_all_keeps_the_date_chosen_by_the_user() {
        val days = listOf(CalendarDay("2026-11-05", listOf(entry)))
        assertEquals(
            "2026-11-05",
            calendarDateAfterFiltering(days, "2026-11-04", "2026-11-04", CalendarFilter.Upcoming),
        )
        assertEquals("2026-11-03", calendarDateAfterFiltering(days, "2026-11-04", "2026-11-03", CalendarFilter.All))
        assertEquals("2026-11-04", calendarDateAfterFiltering(days, "2026-11-04", "2026-11-05", CalendarFilter.Today))
    }

    @Test
    fun featured_poster_prefers_a_playable_episode_over_a_followed_future_release() {
        val followed = entry.copy(followed = true)
        val playable =
            entry.copy(
                episode = entry.episode.copy(showTmdbId = 43),
                status = LibraryStatus.Available,
                itemId = "episode",
            )
        val rows = coalesceCalendarEntries(listOf(followed, playable))
        assertEquals(playable, calendarFeaturedEntry(rows)?.entry)
        assertFalse(followed.canOpenCalendarPlayback())
        assertTrue(playable.canOpenCalendarPlayback())
    }

    @Test
    fun a_series_folder_is_not_an_episode_play_target() {
        assertFalse(entry.copy(seriesItemId = "folder", status = LibraryStatus.Available).canOpenCalendarPlayback())
        assertFalse(entry.copy(itemId = "episode", status = LibraryStatus.Unaired).canOpenCalendarPlayback())
    }

    @Test
    fun date_only_releases_do_not_display_midnight_as_a_broadcast_time() {
        assertEquals("时间待定 · 未播出", calendarPosterStatus(entry))
    }

    @Test
    fun calendar_episode_labels_use_consistent_chinese_formatting() {
        assertEquals(
            "第 2 集",
            calendarEpisodeLabel(entry.episode.copy(seasonNumber = 1, episodeNumber = 2)),
        )
        assertEquals(
            "第 3 季 · 第 10 集",
            calendarEpisodeLabel(entry.episode.copy(seasonNumber = 3, episodeNumber = 10)),
        )
        assertEquals(
            "2026年 · 第 237 集",
            calendarEpisodeLabel(entry.episode.copy(seasonNumber = 2026, episodeNumber = 237)),
        )
    }

    @Test
    fun status_labels_explain_discovery_and_lookup_issues_instead_of_generic_unknown() {
        val discoveryUnknown = entry.copy(status = LibraryStatus.Unknown, discoveryOnly = true, followed = false)
        assertEquals("时间待定 · 未收录", calendarPosterStatus(discoveryUnknown))

        val noServer = entry.copy(status = LibraryStatus.Unknown, dataIssue = CalendarDataIssue.NoServer)
        assertEquals("时间待定 · 未连接媒体库", calendarPosterStatus(noServer))

        val stale = entry.copy(status = LibraryStatus.Unknown, availabilityStale = true)
        assertEquals("时间待定 · 查询中", calendarPosterStatus(stale))
    }

    @Test
    fun unfollowed_foreign_daily_soaps_sort_after_regular_and_localized_shows() {
        val soap =
            entry.copy(
                episode =
                    AiringEpisode(
                        showTmdbId = 100,
                        showTitle = "The Bold and the Beautiful",
                        posterPath = "/soap.jpg",
                        seasonNumber = 2026,
                        episodeNumber = 237,
                        episodeTitle = null,
                        airDate = "2026-12-04",
                        origin = ShowOrigin.Foreign,
                        airTime = "13:30",
                        timeZoneId = "America/New_York",
                    ),
            )
        val localized =
            entry.copy(
                episode =
                    AiringEpisode(
                        showTmdbId = 101,
                        showTitle = "疾风劲草",
                        posterPath = "/domestic.jpg",
                        seasonNumber = 1,
                        episodeNumber = 2,
                        episodeTitle = null,
                        airDate = "2026-12-04",
                        origin = ShowOrigin.Domestic,
                        airTime = "12:00",
                        timeZoneId = "Asia/Shanghai",
                    ),
            )
        val anime =
            entry.copy(
                episode =
                    AiringEpisode(
                        showTmdbId = 102,
                        showTitle = "The Apothecary Diaries",
                        posterPath = "/anime.jpg",
                        seasonNumber = 3,
                        episodeNumber = 10,
                        episodeTitle = null,
                        airDate = "2026-12-04",
                        origin = ShowOrigin.Foreign,
                        airTime = "22:30",
                        timeZoneId = "Asia/Tokyo",
                    ),
            )

        val rows = coalesceCalendarEntries(listOf(soap, anime, localized))
        assertEquals(
            listOf("疾风劲草", "The Apothecary Diaries", "The Bold and the Beautiful"),
            rows.map { it.entry.episode.showTitle },
        )
        assertEquals("疾风劲草", calendarFeaturedEntry(rows)?.entry?.episode?.showTitle)
    }

    private val entry =
        CalendarEntry(
            AiringEpisode(42, "剧集", null, 1, 1, null, "2026-11-05", ShowOrigin.Foreign),
            LibraryStatus.Unaired,
        )
}
