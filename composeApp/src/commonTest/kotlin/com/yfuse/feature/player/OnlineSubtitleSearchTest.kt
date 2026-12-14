package com.yfuse.feature.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OnlineSubtitleSearchTest {
    private val movie =
        PlayerMediaItem(
            id = "id",
            url = "https://server.invalid/private.mkv?token=private",
            transcodeUrl = "",
            title = "Big.Buck.Bunny.1080p.BluRay.mkv",
            year = 2008,
            durationMsHint = 590_000,
        )

    @Test
    fun usesOnlyEditableMetadataAndKeepsEpisodeCoordinates() {
        assertEquals("Big Buck Bunny 2008", movie.subtitleQuery())
        assertEquals("长夜 S02E07", movie.copy(seriesName = "长夜", seasonNumber = 2, episodeNumber = 7).subtitleQuery())
        assertEquals(
            "长夜 S00E02",
            movie.copy(title = "长夜.S00E02.mkv", seasonNumber = 0, episodeNumber = 2).subtitleQuery(),
        )
        assertEquals("电影 (2008)", movie.copy(title = "电影 (2008)").subtitleQuery())
        assertEquals("", movie.copy(title = movie.url).subtitleQuery())
        assertEquals("", movie.copy(title = "/nas/name/movie.mkv").subtitleQuery())
        assertFalse("token=abc".validSubtitleQuery())
        assertFalse("  ".validSubtitleQuery())
        assertFalse("x".repeat(MAX_SUBTITLE_QUERY + 1).validSubtitleQuery())
        assertTrue("王国 S01E01".validSubtitleQuery())
    }

    private fun entry(
        name: String,
        durationMs: Long,
    ) = OnlineSubtitleResult(name, name, "SRT", "简体", setOf(OnlineSubtitleFilter.Simplified), durationMs)

    @Test
    fun realRuntimeOverridesMetadataAndMismatchesAreNeverRecommended() {
        val matches =
            listOf(entry("long", 1765240), entry("short", 580000), entry("unknown", 0), entry("movie.1997", 580000))
        val ranked = rankOnlineSubtitles(matches, movie, 0L)
        assertEquals("short", ranked.first().id)
        assertEquals("推荐", ranked.first().hint)
        assertEquals("年份不符", ranked.single { it.id.contains("1997") }.hint)
        assertEquals("可能不同步", ranked.single { it.id == "long" }.hint)
        assertNull(ranked.single { it.id == "unknown" }.hint)
        assertEquals("long", rankOnlineSubtitles(matches, movie, 1765240L).first().id)
    }

    @Test
    fun aMatchingTitleIsPreferredWhenTimingAndLanguageTie() {
        val matches = listOf(entry("Other.mkv", 580000), entry("Big_Buck_Bunny.chs.srt", 580000))
        assertEquals("Big_Buck_Bunny.chs.srt", rankOnlineSubtitles(matches, movie, 0L).first().id)
    }

    @Test
    fun similarDurationDoesNotOutrankAnExactEpisode() {
        val item = movie.copy(episodeNumber = 2, seasonNumber = 1)
        val ranked = rankOnlineSubtitles(listOf(entry("S01E03", 590000), entry("S01E02", 583000)), item, 0L)
        assertEquals("S01E02", ranked.first().name)
        assertEquals("季集不符", ranked.last().hint)
    }
}
