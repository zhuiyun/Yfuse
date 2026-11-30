package com.yfuse.shortcuts

import com.yfuse.core.sync.episodeWatchKey
import com.yfuse.core.sync.playback.PlaybackStateRecord
import kotlin.test.Test
import kotlin.test.assertEquals

class AppShortcutsTest {
    @Test
    fun deduplicatesSameMediaAcrossServersAndPrefersActiveServer() {
        val states =
            listOf(
                record(
                    mediaKey = "tmdb:movie:19995",
                    serverId = "server-a",
                    serverItemId = "item-a1",
                    lastPlayedAtEpochMs = 5_000L,
                ),
                record(
                    mediaKey = "tmdb:movie:19995",
                    serverId = "server-b",
                    serverItemId = "item-b1",
                    lastPlayedAtEpochMs = 5_000L,
                ),
                record(
                    mediaKey = "tmdb:movie:603",
                    serverId = "server-a",
                    serverItemId = "item-a2",
                    lastPlayedAtEpochMs = 4_000L,
                ),
            )
        val titles =
            mapOf(
                ("server-a" to "item-a1") to "阿凡达",
                ("server-b" to "item-b1") to "阿凡达",
                ("server-a" to "item-a2") to "黑客帝国",
            )

        val selected =
            selectResumeShortcutCandidates(
                states = states,
                activeServerId = "server-b",
                resolveTitle = { s, i -> titles[s to i] },
            )

        assertEquals(2, selected.size)
        assertEquals("server-b", selected[0].serverId)
        assertEquals("item-b1", selected[0].serverItemId)
        assertEquals("阿凡达", selected[0].title)
        assertEquals("server-a", selected[1].serverId)
        assertEquals("黑客帝国", selected[1].title)
    }

    @Test
    fun deduplicatesMultipleEpisodesOfSameSeriesAndDuplicateTitles() {
        val states =
            listOf(
                record(
                    mediaKey =
                        episodeWatchKey(
                            ownProviderIds = emptyMap(),
                            seriesProviderIds = mapOf("Tmdb" to "1399"),
                            seasonNumber = 1,
                            episodeNumber = 2,
                            fallbackId = "ep-2",
                        ),
                    serverId = "server-a",
                    serverItemId = "ep-2",
                    lastPlayedAtEpochMs = 9_000L,
                ),
                record(
                    mediaKey =
                        episodeWatchKey(
                            ownProviderIds = emptyMap(),
                            seriesProviderIds = mapOf("Tmdb" to "1399"),
                            seasonNumber = 1,
                            episodeNumber = 1,
                            fallbackId = "ep-1",
                        ),
                    serverId = "server-a",
                    serverItemId = "ep-1",
                    lastPlayedAtEpochMs = 8_000L,
                ),
                record(
                    mediaKey = "local:movie:copy-1",
                    serverId = "server-a",
                    serverItemId = "copy-1",
                    lastPlayedAtEpochMs = 7_000L,
                ),
                record(
                    mediaKey = "local:movie:copy-2",
                    serverId = "server-b",
                    serverItemId = "copy-2",
                    lastPlayedAtEpochMs = 6_000L,
                ),
                record(
                    mediaKey = "tmdb:movie:27205",
                    serverId = "server-a",
                    serverItemId = "inception",
                    lastPlayedAtEpochMs = 5_000L,
                ),
            )
        val titles =
            mapOf(
                ("server-a" to "ep-2") to "权力的游戏",
                ("server-a" to "ep-1") to "权力的游戏 S1E1",
                ("server-a" to "copy-1") to "  沙丘  ",
                ("server-b" to "copy-2") to "沙丘",
                ("server-a" to "inception") to "盗梦空间",
            )

        val selected =
            selectResumeShortcutCandidates(
                states = states,
                activeServerId = "server-a",
                resolveTitle = { s, i -> titles[s to i] },
                limit = 3,
            )

        assertEquals(listOf("ep-2", "copy-1", "inception"), selected.map { it.serverItemId })
    }

    @Test
    fun untitledDuplicateDoesNotShadowTitledBinding() {
        val states =
            listOf(
                record(
                    mediaKey = "tmdb:movie:19995",
                    serverId = "server-a",
                    serverItemId = "missing-cache",
                    lastPlayedAtEpochMs = 5_000L,
                ),
                record(
                    mediaKey = "tmdb:movie:19995",
                    serverId = "server-b",
                    serverItemId = "cached-item",
                    lastPlayedAtEpochMs = 5_000L,
                ),
            )
        val titles = mapOf(("server-b" to "cached-item") to "阿凡达")

        val selected =
            selectResumeShortcutCandidates(
                states = states,
                activeServerId = "server-a",
                resolveTitle = { s, i -> titles[s to i] },
            )

        assertEquals(1, selected.size)
        assertEquals("server-b", selected[0].serverId)
        assertEquals("cached-item", selected[0].serverItemId)
    }

    private fun record(
        mediaKey: String,
        serverId: String,
        serverItemId: String,
        lastPlayedAtEpochMs: Long,
        positionMs: Long = 120_000L,
        played: Boolean = false,
        aliases: List<String> = emptyList(),
    ): PlaybackStateRecord =
        PlaybackStateRecord(
            mediaKey = mediaKey,
            aliases = aliases,
            positionMs = positionMs,
            durationMs = 3_600_000L,
            played = played,
            lastPlayedAtEpochMs = lastPlayedAtEpochMs,
            deviceId = "test-device",
            serverId = serverId,
            serverItemId = serverItemId,
        )
}
