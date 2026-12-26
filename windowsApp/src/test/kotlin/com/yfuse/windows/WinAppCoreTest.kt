package com.yfuse.windows

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WinAppCoreTest {
    @Test
    fun localStoreRoundTripsServersHistoryListsAndCalendar() {
        val tempDir = Files.createTempDirectory("yfuse-windows-store").toFile()
        try {
            val store = WinLocalStore(File(tempDir, "state.json"), TestVault())
            val initial =
                WinAppSnapshot(
                    servers =
                        listOf(
                            WinServerConfig(
                                "s1",
                                "Home Emby",
                                "https://emby.example.com",
                                "alice",
                                "u1",
                                "tok",
                                deviceId = "device",
                            ),
                        ),
                    activeServerId = "s1",
                    history =
                        listOf(
                            WinHistoryEntry("m1", "s1", "Dune", "Movie", 2021, 45.0, false, 1_700_000_000_000L),
                        ),
                    favorites = listOf(WinMediaItem("m1", "s1", "Dune", "Movie", 2021, isFavorite = true)),
                    watchlist = listOf(WinMediaItem("m2", "s1", "Arrival", "Movie", 2016)),
                    calendar = listOf(WinCalendarEntry("c1", "Severance", "S02E01", "2026-12-25")),
                )
            store.save(initial)
            assertEquals(initial, store.load())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun normalizeBaseUrlTrimsSlashAndRejectsInvalidSchemes() {
        assertEquals("https://emby.example.com", WinEmbyClient.normalizeBaseUrl(" https://emby.example.com/// "))
        assertEquals("http://192.168.1.10:8096", WinEmbyClient.normalizeBaseUrl("http://192.168.1.10:8096/"))
        assertFailsWith<IllegalArgumentException> {
            WinEmbyClient.normalizeBaseUrl("ftp://emby.example.com")
        }
    }

}
