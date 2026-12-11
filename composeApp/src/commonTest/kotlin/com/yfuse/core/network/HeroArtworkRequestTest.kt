package com.yfuse.core.network

import com.yfuse.core.model.MediaItem
import com.yfuse.core.model.TmdbItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HeroArtworkRequestTest {
    private val item = TmdbItem(1, "Film", null, "/poster.jpg", "/backdrop.jpg", null, "movie", null)

    @Test
    fun tall_phone_requests_a_poster_large_enough_to_cover_the_frame() {
        val request = HeroArtworkRequest.forFrame(1080f, 1800f)
        assertEquals(listOf("poster", "backdrop"), request.urls("poster", "backdrop"))
        assertEquals(1920, request.posterHeight)
        assertEquals(1080, request.backdropWidth)
        assertEquals("https://image.tmdb.org/t/p/original/poster.jpg", request.urls(item).first())
    }

    @Test
    fun landscape_keeps_the_backdrop_and_both_tmdb_hosts_ahead_of_the_poster() {
        val request = HeroArtworkRequest.forFrame(1920f, 1080f)
        assertEquals(1920, request.backdropWidth)
        assertEquals(listOf("backdrop", "poster"), request.urls("poster", "backdrop"))
        val urls = request.urls(item).filterNotNull()
        assertEquals(4, urls.distinct().size)
        assertTrue(urls.take(2).all { it.endsWith("/original/backdrop.jpg") })
        assertTrue(urls.drop(2).all { it.endsWith("/w780/poster.jpg") })
    }

    @Test
    fun a_missing_portrait_falls_back_to_both_landscape_hosts() {
        val request = HeroArtworkRequest.forFrame(720f, 1000f)
        assertEquals(listOf("wide"), request.urls(null, "wide").filterNotNull())
        val urls = request.urls(item.copy(posterPath = null)).filterNotNull()
        assertEquals(2, urls.size)
        assertTrue(urls.all { it.endsWith("/w1280/backdrop.jpg") })
    }

    @Test
    fun thumbnail_and_hero_requests_remain_separate_on_the_same_server() {
        val movie = MediaItem("7", "Film", null, "Movie", "7", "poster", "7", "backdrop", null)
        val request = HeroArtworkRequest.forFrame(1080f, 1800f)
        val urls = request.urls("https://server", movie, "token").filterNotNull()
        assertTrue("/Images/Primary?tag=poster&maxHeight=1920" in urls.first())
        assertTrue("/Images/Backdrop/0?tag=backdrop&maxWidth=1080" in urls.last())
        assertTrue(urls.all { "api_key=token" in it })
        assertTrue(EmbyImages.poster("https://server", movie, accessToken = "token") !in urls)
    }

    @Test
    fun hd_renditions_at_provider_boundaries_can_use_a_resized_image() {
        val portrait = HeroArtworkRequest.forFrame(780f, 1170f)
        assertTrue(portrait.urls(item).first()!!.endsWith("/w780/poster.jpg"))
        val landscape = HeroArtworkRequest.forFrame(1280f, 720f)
        assertTrue(landscape.urls(item).first()!!.endsWith("/w1280/backdrop.jpg"))
    }

    @Test
    fun url_sizes_are_stable_across_small_resizes_and_bounded_on_large_screens() {
        assertEquals(artworkEdge(601f), artworkEdge(630f))
        assertEquals(600, artworkEdge(600f))
        assertEquals(3840, artworkEdge(8000f))
    }
}
