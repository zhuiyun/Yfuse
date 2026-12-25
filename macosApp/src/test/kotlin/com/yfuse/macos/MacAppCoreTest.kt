package com.yfuse.macos

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MacAppCoreTest {
    @Test
    fun localStoreRoundTripsServersHistoryListsAndCalendar() {
        val tempDir = Files.createTempDirectory("yfuse-macos-store").toFile()
        try {
            val store = MacLocalStore(File(tempDir, "state.json"), TestVault())
            val initial =
                MacAppSnapshot(
                    servers =
                        listOf(
                            MacServerConfig(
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
                            MacHistoryEntry("m1", "s1", "Dune", "Movie", 2021, 45.0, false, 1_700_000_000_000L),
                        ),
                    favorites = listOf(MacMediaItem("m1", "s1", "Dune", "Movie", 2021, isFavorite = true)),
                    watchlist = listOf(MacMediaItem("m2", "s1", "Arrival", "Movie", 2016)),
                    calendar = listOf(MacCalendarEntry("c1", "Severance", "S02E01", "2026-12-25")),
                )
            store.save(initial)
            assertEquals(initial, store.load())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun normalizeBaseUrlTrimsSlashAndRejectsInvalidSchemes() {
        assertEquals("https://emby.example.com", MacEmbyClient.normalizeBaseUrl(" https://emby.example.com/// "))
        assertEquals("http://192.168.1.10:8096", MacEmbyClient.normalizeBaseUrl("http://192.168.1.10:8096/"))
        assertFailsWith<IllegalArgumentException> {
            MacEmbyClient.normalizeBaseUrl("ftp://emby.example.com")
        }
    }

    @Test
    fun ycoreNativeBridgeBuildsArchSpecificCandidates() {
        val armCandidates = YCoreNativeBridge.buildCandidateFiles("aarch64")
        assertTrue(armCandidates.any { it.path.replace('\\', '/').endsWith("macos-arm64/libycore.dylib") })

        val x64Candidates = YCoreNativeBridge.buildCandidateFiles("x86_64")
        assertTrue(x64Candidates.any { it.path.replace('\\', '/').endsWith("macos-x64/libycore.dylib") })
    }

    @Test
    fun ycoreNativeBridgeReportsMissingLibraryGracefully() {
        val emptyDir = Files.createTempDirectory("yfuse-empty-native").toFile()
        try {
            val status = YCoreNativeBridge.probeAndLoad(listOf(emptyDir))
            if (status.libraryPath == null) {
                assertFalse(status.loaded)
            }
        } finally {
            emptyDir.deleteRecursively()
        }
    }
}
