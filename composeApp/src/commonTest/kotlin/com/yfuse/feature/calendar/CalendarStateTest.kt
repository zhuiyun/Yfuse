package com.yfuse.feature.calendar

import com.yfuse.core.model.AiringEpisode
import com.yfuse.core.model.AiringKind
import com.yfuse.core.model.CalendarDay
import com.yfuse.core.model.CalendarEntry
import com.yfuse.core.model.LibraryStatus
import com.yfuse.core.model.ShowOrigin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CalendarStateTest {
    @Test
    fun upcoming_keeps_a_foreign_broadcast_whose_origin_date_is_yesterday() {
        val upcoming = entry("美剧", "2026-11-03", status = LibraryStatus.Unaired)
        val state =
            CalendarState(
                days = listOf(CalendarDay("2026-11-03", listOf(upcoming))),
                today = "2026-11-04",
                filter = CalendarFilter.Foreign,
            )
        assertEquals(listOf(upcoming), state.visibleDays.single().entries)
    }

    @Test
    fun refreshing_a_tv_series_preserves_the_movie_with_the_same_numeric_id() {
        val show = entry("剧集", "2026-11-04")
        val movie = show.copy(episode = show.episode.copy(kind = AiringKind.Movie, seasonNumber = 0, episodeNumber = 0))
        val refreshed = show.copy(episode = show.episode.copy(episodeNumber = 2))
        val merged =
            mergeTrackedSeriesCalendar(
                listOf(CalendarDay("2026-11-04", listOf(show, movie))),
                listOf(CalendarDay("2026-11-04", listOf(refreshed))),
                show.episode.showTmdbId,
            )
        assertEquals(setOf(movie, refreshed), merged.single().entries.toSet())
    }

    private fun entry(
        title: String,
        date: String,
        origin: ShowOrigin = ShowOrigin.Foreign,
        seriesItemId: String? = null,
        status: LibraryStatus = LibraryStatus.Missing,
    ) = CalendarEntry(
        episode =
            AiringEpisode(
                showTmdbId = title.hashCode(),
                showTitle = title,
                posterPath = null,
                seasonNumber = 1,
                episodeNumber = 1,
                episodeTitle = null,
                airDate = date,
                origin = origin,
            ),
        status = status,
        seriesItemId = seriesItemId,
    )

    private fun state(vararg days: CalendarDay) =
        CalendarState(
            loading = false,
            days = days.toList(),
            filter = CalendarFilter.Foreign,
            today = "2026-08-01",
        )

    @Test
    fun domestic_does_not_include_foreign_series() {
        val subject =
            state(
                CalendarDay(
                    "2026-08-01",
                    listOf(
                        entry("跟的剧", "2026-08-01", origin = ShowOrigin.Domestic, seriesItemId = "series-1"),
                        entry("没跟的剧", "2026-08-01"),
                    ),
                ),
            ).copy(filter = CalendarFilter.Domestic)

        val titles = subject.visibleDays.flatMap { it.entries }.map { it.episode.showTitle }

        assertEquals(listOf("跟的剧"), titles)
    }

    @Test
    fun a_filter_that_empties_a_day_drops_the_day() {
        val subject =
            state(
                CalendarDay("2026-07-31", listOf(entry("没跟的剧", "2026-07-31"))),
                CalendarDay("2026-08-01", listOf(entry("跟的剧", "2026-08-01", origin = ShowOrigin.Domestic))),
            ).copy(filter = CalendarFilter.Domestic)

        assertEquals(listOf("2026-08-01"), subject.visibleDays.map { it.date })
    }

    @Test
    fun filtering_everything_away_is_told_apart_from_having_no_schedule() {
        val nothingFollowed =
            state(
                CalendarDay("2026-08-01", listOf(entry("没跟的剧", "2026-08-01"))),
            ).copy(filter = CalendarFilter.Domestic)

        assertTrue(nothingFollowed.filteredToNothing)
        // An empty schedule is a different message: nothing is airing, not nothing matched.
        assertFalse(state().filteredToNothing)
    }

    @Test
    fun the_list_opens_on_today_rather_than_a_week_ago() {
        val subject =
            state(
                CalendarDay("2026-07-30", listOf(entry("a", "2026-07-30"))),
                CalendarDay("2026-07-31", listOf(entry("b", "2026-07-31"))),
                CalendarDay("2026-08-01", listOf(entry("c", "2026-08-01"))),
                CalendarDay("2026-08-02", listOf(entry("d", "2026-08-02"))),
            )

        assertEquals(2, subject.todayIndex)
    }

    @Test
    fun a_today_with_no_broadcasts_lands_on_the_next_day_that_has_one() {
        val subject =
            state(
                CalendarDay("2026-07-30", listOf(entry("a", "2026-07-30"))),
                CalendarDay("2026-08-03", listOf(entry("b", "2026-08-03"))),
            )

        assertEquals(1, subject.todayIndex)
    }

    @Test
    fun a_window_entirely_in_the_past_lands_on_its_last_day() {
        val subject =
            state(
                CalendarDay("2026-07-20", listOf(entry("a", "2026-07-20"))),
                CalendarDay("2026-07-21", listOf(entry("b", "2026-07-21"))),
            )

        assertEquals(1, subject.todayIndex)
        // And an empty calendar must not index into nothing.
        assertEquals(0, state().todayIndex)
    }

    @Test
    fun a_missing_episode_still_opens_the_show_it_belongs_to() {
        val missing = entry("跟的剧", "2026-08-01", seriesItemId = "series-1")
        val available = missing.copy(itemId = "ep-4", status = LibraryStatus.Available)

        assertEquals("series-1", missing.openItemId)
        // The episode wins when there is one — that is what the row is about.
        assertEquals("ep-4", available.openItemId)
        assertTrue(missing.inLibrary)
        assertFalse(entry("没跟的剧", "2026-08-01").inLibrary)
    }

    @Test
    fun single_series_refresh_replaces_only_that_series() {
        val target = entry("刷新剧", "2026-08-01")
        val untouched = entry("保留剧", "2026-08-01")
        val refreshed =
            target.copy(
                episode = target.episode.copy(airDate = "2026-08-02", episodeNumber = 2),
                status = LibraryStatus.Available,
            )

        val merged =
            mergeTrackedSeriesCalendar(
                current = listOf(CalendarDay("2026-08-01", listOf(target, untouched))),
                refreshed = listOf(CalendarDay("2026-08-02", listOf(refreshed))),
                tmdbId = target.episode.showTmdbId,
            )

        assertEquals(listOf("2026-08-01", "2026-08-02"), merged.map(CalendarDay::date))
        assertEquals(
            listOf("保留剧", "刷新剧"),
            merged.flatMap(CalendarDay::entries).map { it.episode.showTitle },
        )
    }

    @Test
    fun domestic_includes_all_platforms_and_excludes_movies() {
        fun scheduled(
            id: Int,
            platform: String,
            kind: AiringKind,
        ) = CalendarEntry(
            episode =
                AiringEpisode(
                    showTmdbId = id,
                    showTitle = "条目$id",
                    posterPath = null,
                    seasonNumber = 1,
                    episodeNumber = 1,
                    episodeTitle = null,
                    airDate = "2026-08-25",
                    origin = ShowOrigin.Domestic,
                    kind = kind,
                    platforms = listOf(platform),
                ),
            status = LibraryStatus.Available,
        )
        val subject =
            CalendarState(
                loading = false,
                days =
                    listOf(
                        CalendarDay(
                            "2026-08-25",
                            listOf(
                                scheduled(1, "平台A", AiringKind.Episode),
                                scheduled(2, "平台A", AiringKind.Movie),
                                scheduled(3, "平台B", AiringKind.Episode),
                            ),
                        ),
                    ),
                filter = CalendarFilter.Domestic,
                today = "2026-08-25",
            )

        assertEquals(
            listOf(1, 3),
            subject.visibleDays
                .single()
                .entries
                .map { it.episode.showTmdbId },
        )
    }

    @Test
    fun a_schedule_preview_stops_the_blocking_loading_state() {
        val preview = listOf(CalendarDay("2026-08-26", listOf(entry("新剧", "2026-08-26"))))

        val result = CalendarState(loading = true).withCalendarPreview(preview)

        assertFalse(result.loading)
        assertEquals(preview, result.days)
        assertEquals(null, result.error)
    }

    @Test
    fun a_later_unresolved_preview_does_not_replace_resolved_inventory() {
        val resolved = entry("新剧", "2026-08-26", status = LibraryStatus.Available)
        val unresolved =
            entry("新剧", "2026-08-26", status = LibraryStatus.Unknown)
                .copy(availabilityStale = true)
        val extra =
            entry("另一部剧", "2026-08-27", status = LibraryStatus.Unknown)
                .copy(availabilityStale = true)

        val result =
            CalendarState(
                loading = true,
                days = listOf(CalendarDay("2026-08-26", listOf(resolved))),
            ).withCalendarPreview(
                listOf(
                    CalendarDay("2026-08-26", listOf(unresolved)),
                    CalendarDay("2026-08-27", listOf(extra)),
                ),
            )

        assertEquals(
            LibraryStatus.Available,
            result.days
                .first()
                .entries
                .single()
                .status,
        )
        assertFalse(
            result.days
                .first()
                .entries
                .single()
                .availabilityStale,
        )
        assertEquals(2, result.days.size)
    }

    @Test
    fun corrected_preview_moves_the_episode_and_preserves_resolved_inventory() {
        val known = entry("已改期", "2026-08-26", status = LibraryStatus.Available)
        val corrected = entry("已改期", "2026-08-27").copy(followed = true, availabilityStale = true)
        val result =
            mergeCalendarPreview(
                listOf(CalendarDay("2026-08-26", listOf(known))),
                listOf(CalendarDay("2026-08-27", listOf(corrected))),
            )
        assertEquals("2026-08-27", result.single().date)
        assertEquals(known.copy(episode = corrected.episode, followed = true), result.single().entries.single())
    }

    @Test
    fun an_enrichment_timeout_keeps_an_available_preview_without_an_error_page() {
        val preview = listOf(CalendarDay("2026-08-26", listOf(entry("新剧", "2026-08-26"))))
        val result =
            CalendarState(loading = false, days = preview)
                .withCalendarLoadFailure("日历加载超时，请检查网络后重试")

        assertEquals(preview, result.days)
        assertEquals(null, result.error)
        assertEquals("日历加载超时，请检查网络后重试", result.refreshNotice)
        assertFalse(result.loading)
    }

    @Test
    fun a_load_failure_is_still_visible_when_no_schedule_is_available() {
        val message = "日历加载超时，请检查网络后重试"

        val result = CalendarState(loading = true).withCalendarLoadFailure(message)

        assertEquals(message, result.error)
        assertTrue(result.days.isEmpty())
        assertFalse(result.loading)
    }
}
