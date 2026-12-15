package com.yfuse.feature.calendar

import com.yfuse.core.model.AiringEpisode
import com.yfuse.core.model.AiringKind
import com.yfuse.core.model.CalendarEntry
import com.yfuse.core.model.LibraryStatus
import com.yfuse.core.model.ShowOrigin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CalendarFilterTest {
    private fun entry(
        status: LibraryStatus,
        followed: Boolean = false,
        inLibrary: Boolean = false,
    ): CalendarEntry =
        CalendarEntry(
            episode =
                AiringEpisode(
                    showTmdbId = 42,
                    showTitle = "测试剧集",
                    posterPath = null,
                    seasonNumber = 1,
                    episodeNumber = 1,
                    episodeTitle = null,
                    airDate = "2026-08-25",
                    origin = ShowOrigin.Foreign,
                ),
            status = status,
            followed = followed,
            seriesItemId = "series".takeIf { inLibrary },
            discoveryOnly = !followed && !inLibrary,
        )

    @Test
    fun only_two_series_categories_are_exposed() {
        assertEquals(listOf("国产剧", "热门外剧"), CalendarFilter.entries.map { it.label })
    }

    @Test
    fun availability_does_not_hide_a_selected_broadcast() {
        assertTrue(CalendarFilter.Foreign.accepts(entry(LibraryStatus.Unaired)))
        assertTrue(CalendarFilter.Foreign.accepts(entry(LibraryStatus.Available, inLibrary = true)))
        assertTrue(CalendarFilter.Foreign.accepts(entry(LibraryStatus.Missing, followed = true)))
    }

    @Test
    fun neither_category_accepts_a_movie_or_an_unknown_region() {
        val ep = entry(LibraryStatus.Unknown)
        for (filter in CalendarFilter.entries) {
            for (origin in ShowOrigin.entries) {
                assertFalse(
                    filter.accepts(ep.copy(episode = ep.episode.copy(kind = AiringKind.Movie, origin = origin))),
                )
            }
            assertFalse(filter.accepts(ep.copy(episode = ep.episode.copy(origin = ShowOrigin.Unknown))))
        }
    }
}
