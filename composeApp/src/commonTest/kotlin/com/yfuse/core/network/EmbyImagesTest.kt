package com.yfuse.core.network

import com.yfuse.core.data.dto.BaseItemDto
import com.yfuse.core.data.dto.toMediaDetail
import com.yfuse.core.model.MediaDetail
import com.yfuse.core.model.MediaItem
import com.yfuse.core.model.Person
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EmbyImagesTest {
    private val item =
        MediaItem(
            id = "ep1",
            title = "第 5 集",
            subtitle = null,
            type = "Episode",
            posterItemId = "series1",
            posterTag = "ptag",
            backdropItemId = "series1",
            backdropTag = "btag",
            playedPercentage = null,
        )

    private val detail =
        MediaDetail(
            id = "series1",
            title = "剧",
            type = "Series",
            seriesId = null,
            overview = null,
            year = null,
            genres = emptyList(),
            runtimeMinutes = null,
            officialRating = null,
            communityRating = null,
            posterItemId = "series1",
            posterTag = "ptag",
            backdropItemId = "series1",
            backdropTag = "btag",
            resumePositionTicks = null,
            people = emptyList(),
        )

    @Test
    fun historyEpisodeWithPersistedStillUsesTheSeriesPoster() {
        val stale =
            detail.copy(
                id = "episode",
                type = "Episode",
                seriesId = "series1",
                posterItemId = "episode",
                posterTag = "still",
            )
        val url = EmbyImages.poster("http://emby", stale, accessToken = "t")
        assertNotNull(url)
        assertTrue("/Items/series1/Images/Primary?" in url)
        assertFalse("tag=still" in url)
        assertTrue("api_key=t" in url)
        val resolved = stale.copy(posterItemId = "series1", posterTag = "series-tag")
        assertTrue("tag=series-tag" in EmbyImages.poster("http://emby", resolved).orEmpty())
    }

    @Test
    fun historyPosterNormalizationPreservesPlexAndPublicArtwork() {
        val episode = detail.copy(id = "episode", type = "Episode", seriesId = "series", posterItemId = "episode")
        val plex =
            EmbyImages.poster(
                "http://plex:32400",
                episode.copy(posterTag = "plex:/library/metadata/series/thumb/1"),
            )
        assertTrue("/photo/:/transcode?" in plex.orEmpty())
        assertFalse("/Items/" in plex.orEmpty())
        val publicPoster = "https://image.tmdb.org/t/p/w500/poster.jpg"
        assertEquals(publicPoster, EmbyImages.poster("", episode.copy(posterTag = publicPoster)))
        val fallback =
            BaseItemDto(
                Id = "episode",
                Type = "Episode",
                SeriesId = "series",
                ImageTags = mapOf("Primary" to "plex:/library/metadata/season/thumb/1"),
            ).toMediaDetail()
        assertTrue("/photo/:/transcode?" in EmbyImages.poster("http://plex:32400", fallback).orEmpty())
    }

    /**
     * The blank-artwork bug this pins: a server that requires authentication answers 401
     * to a token-less image request, so a builder that quietly drops the token takes a
     * whole screen's posters down with it.
     */
    @Test
    fun every_builder_carries_the_session_token() {
        val urls =
            listOfNotNull(
                EmbyImages.primary("http://emby", "item1", "tag", accessToken = "t"),
                EmbyImages.backdropOf("http://emby", "item1", "tag", accessToken = "t"),
                EmbyImages.backdropAt("http://emby", "item1", 2, "tag", accessToken = "t"),
                EmbyImages.poster("http://emby", item, accessToken = "t"),
                EmbyImages.backdrop("http://emby", item, accessToken = "t"),
                EmbyImages.poster("http://emby", detail, accessToken = "t"),
                EmbyImages.backdrop("http://emby", detail, accessToken = "t"),
                EmbyImages.avatar("http://emby", Person("p1", "名字", null, "tag"), accessToken = "t"),
            )

        assertEquals(8, urls.size)
        urls.forEach { assertTrue("api_key=t" in it, it) }
    }

    @Test
    fun a_blank_token_is_left_off_entirely() {
        val url = EmbyImages.primary("http://emby", "item1", "tag", accessToken = "")

        assertEquals(
            "http://emby/Items/item1/Images/Primary?tag=tag&maxHeight=450&quality=85&format=webp",
            url,
        )
    }

    @Test
    fun the_backdrop_index_addresses_the_image_and_the_tag_cache_busts_it() {
        val url = EmbyImages.backdropAt("HTTP://emby/", "item1", 3, "btag", accessToken = "t")

        assertEquals(
            "http://emby/Items/item1/Images/Backdrop/3?tag=btag&maxWidth=1280&quality=85&format=webp&api_key=t&ApiKey=t",
            url,
        )
    }

    @Test
    fun plex_artwork_tag_uses_photo_transcode_and_plex_token() {
        val url =
            EmbyImages.primary(
                "http://plex:32400",
                "100",
                "plex:/library/metadata/100/thumb/1",
                accessToken = "plex token",
            )

        assertNotNull(url)
        assertTrue("/photo/:/transcode" in url)
        assertTrue(
            "X-Plex-Token=plex+token" in url ||
                "X-Plex-Token=plex%20token" in url,
        )
        assertFalse("api_key=" in url)
    }

    @Test
    fun an_item_without_a_backdrop_has_no_backdrop_url() {
        assertNull(EmbyImages.backdrop("http://emby", item.copy(backdropItemId = null)))
    }

    /** Emby serves the item's default image when no tag is known; the tag is not required. */
    @Test
    fun a_missing_tag_still_produces_a_url() {
        val url = EmbyImages.primary("http://emby", "item1", tag = null, accessToken = "t")

        assertEquals(
            "http://emby/Items/item1/Images/Primary?maxHeight=450&quality=85&format=webp&api_key=t&ApiKey=t",
            url,
        )
    }

    /**
     * Every artwork request asks for WebP, which is roughly a quarter to a third smaller
     * than the JPEG Emby serves by default and is the largest single saving available on a
     * screen made mostly of posters.
     */
    @Test
    fun every_builder_asks_for_the_compact_encoding() {
        val urls =
            listOfNotNull(
                EmbyImages.primary("http://emby", "item1", "tag", accessToken = "t"),
                EmbyImages.backdropOf("http://emby", "item1", "tag", accessToken = "t"),
                EmbyImages.backdropAt("http://emby", "item1", 2, "tag", accessToken = "t"),
                EmbyImages.poster("http://emby", item, accessToken = "t"),
                EmbyImages.backdrop("http://emby", item, accessToken = "t"),
                EmbyImages.poster("http://emby", detail, accessToken = "t"),
                EmbyImages.backdrop("http://emby", detail, accessToken = "t"),
                EmbyImages.avatar("http://emby", Person("p1", "名字", null, "tag"), accessToken = "t"),
            )

        assertEquals(8, urls.size)
        urls.forEach { assertTrue("format=webp" in it, it) }
    }

    /**
     * The encoding has to reach the cache key, or a change of format would be served the
     * previous format's bytes out of Coil's disk cache under the same identity.
     */
    @Test
    fun the_encoding_is_part_of_the_cached_identity() {
        val url = EmbyImages.primary("http://emby", "item1", "tag", accessToken = "t")

        val key = imageCacheKeyForUrl(checkNotNull(url))
        assertTrue("format=webp" in key, key)
        assertTrue("api_key" !in key, key)
    }

    @Test
    fun a_missing_server_or_item_produces_nothing() {
        assertNull(EmbyImages.primary("", "item1", "tag"))
        assertNull(EmbyImages.primary("http://emby", "", "tag"))
        assertNull(EmbyImages.backdropAt("http://emby", "item1", index = -1, tag = "tag"))
    }
}
