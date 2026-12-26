package com.yfuse.windows

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class CinemaTest {
    @Test
    fun backdropWinsWithoutLoadingPoster() = runBlocking {
        val requests = mutableListOf<Artwork>()
        val result = loadArtwork(Artwork.Card) { requests.add(it); it.path }
        assertEquals("Backdrop/0", result)
        assertEquals(listOf(Artwork.Card), requests)
    }

    @Test
    fun invalidBackdropFallsBackOnlyOnce() = runBlocking {
        val requests = mutableListOf<Artwork>()
        val result = loadArtwork(Artwork.Feature) {
            requests.add(it)
            if (it != Artwork.Poster) error("decode failed")
            it.path
        }
        assertEquals("Primary", result)
        assertEquals(listOf(Artwork.Feature, Artwork.Poster), requests)
    }

    @Test
    fun cancelledScrollDoesNotRequestAnotherImage() = runBlocking {
        val requests = mutableListOf<Artwork>()
        assertFailsWith<CancellationException> {
            loadArtwork<Unit>(Artwork.Card) {
                requests.add(it)
                throw CancellationException()
            }
        }
        assertEquals(listOf(Artwork.Card), requests)
    }

    @Test
    fun dateGroupsUseLocalTimeAndKeepUnknownDates() {
        val record = WinHistoryEntry("a", "s", "title")
        assertEquals("更早", record.day())
        val first = record.copy(updatedAtEpochMs = 1)
        assertEquals("1969-12-31", first.day(ZoneOffset.ofHours(-8)))
        assertEquals("1970-01-01", first.day(ZoneOffset.ofHours(8)))
    }

    @Test
    fun episodeFactsIncludeSeasonAndRunningTime() {
        val episode = WinMediaItem("a", "s", "title", "Episode", season = 2, episode = 7, durationMs = 1800000)
        assertEquals("S2E7  ·  30 分钟", episode.facts())
    }
}
