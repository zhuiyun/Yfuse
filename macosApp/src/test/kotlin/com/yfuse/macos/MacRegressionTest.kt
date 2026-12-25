package com.yfuse.macos

import com.sun.net.httpserver.HttpServer
import com.yfuse.core.model.PlaybackSegment
import com.yfuse.core.model.PlaybackSegmentType
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import java.net.InetSocketAddress
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal class TestVault : Vault {
    val entries = mutableMapOf<String, String>()

    override fun read(key: String) = entries[key]

    override fun put(
        key: String,
        value: String,
    ) {
        entries[key] = value
    }

    override fun remove(key: String) {
        entries.remove(key)
    }
}

class MacRegressionTest {
    @Test
    fun sameTitleOnDifferentServersKeepsIndependentActions() {
        val another = movie.copy(serverId = "other")
        assertFalse(movie.matches(another))
        val cloud = movie.copy(serverId = DUCK)
        assertTrue(movie.matches(cloud))
        val removed = MacAppSnapshot(history = listOf(movie.history())).removeHistory(listOf(movie.history()), 34)
        val snapshot = removed.mergeCloud(LibrarySync(listOf(cloud.history()), emptyList(), emptyList()), emptyList())
        assertTrue(snapshot.history.isEmpty())
    }

    private val server =
        MacServerConfig("s", "Home", "https://example.com", "alice", "u", "fixture-token", deviceId = "device")
    private val movie = MacMediaItem("a", "s", "Film", durationMs = 120000, ids = mapOf("tmdb" to "44"))

    @Test fun migratesSecretsOnlyAfterVaultWrite() {
        val file = Files.createTempDirectory("yfuse-store").resolve("state.json").toFile()
        val vault = TestVault()
        val original =
            """{"servers":[{"name":"Home","baseUrl":"https://example.com","id":"s","accessToken":"legacy-token"}]}"""
        file.writeText(original)
        val denied =
            object : Vault by vault {
                override fun put(
                    key: String,
                    value: String,
                ) {
                    error("locked")
                }
            }
        assertFails { MacLocalStore(file, denied).load() }
        assertEquals(original, file.readText())
        val store = MacLocalStore(file, vault)
        val snapshot = store.load()
        assertEquals("legacy-token", snapshot.active?.accessToken)
        assertTrue(file.parentFile.listFiles()!!.none { it.readText().contains("legacy-token") })
        assertEquals("legacy-token", MacLocalStore(file, vault).load().active?.accessToken)
        store.save(snapshot.withoutServer("s"))
        assertNull(vault.read("server:s"))
    }

    @Test fun safeRecoveryAndNoSilentReset() {
        val file = Files.createTempDirectory("yfuse-corrupt").resolve("state.json").toFile()
        val vault = TestVault()
        file.writeText("{")
        assertFails { MacLocalStore(file, vault).load() }
        val saved = MacAppSnapshot(servers = listOf(server))
        MacLocalStore(file, vault).save(saved)
        file.writeText("[")
        val store = MacLocalStore(file, vault)
        assertEquals(saved, store.load())
        assertTrue(store.restored)
        assertTrue(file.parentFile.listFiles()!!.any { it.extension == "damaged" && it.readText() == "[" })
    }

    @Test fun rejectsWrongServerAndHttpErrors(): Unit =
        runBlocking {
            val mock = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            mock.createContext("/") { ex ->
                val status =
                    when (ex.requestMethod) {
                        "POST" -> 401
                        "DELETE" -> 500
                        else -> 403
                    }
                val bytes = """{"Message":"error"}""".toByteArray()
                ex.sendResponseHeaders(status, bytes.size.toLong())
                ex.responseBody.use { it.write(bytes) }
            }
            mock.start()
            try {
                val s = server.copy(baseUrl = "http://127.0.0.1:${mock.address.port}")
                MacEmbyClient().use { api ->
                    assertEquals(401, assertFailsWith<ApiProblem> { api.setFavorite(s, movie, true) }.status)
                    assertEquals(500, assertFailsWith<ApiProblem> { api.setFavorite(s, movie, false) }.status)
                    assertEquals(403, assertFailsWith<ApiProblem> { api.browse(s) }.status)
                    assertEquals(403, assertFailsWith<ApiProblem> { api.resume(s) }.status)
                    assertFailsWith<IllegalArgumentException> {
                        api.setFavorite(
                            s,
                            movie.copy(serverId = "other"),
                            true,
                        )
                    }
                }
            } finally {
                mock.stop(0)
            }
        }

    @Test fun serverChangeRejectsStaleResponsesAndRemovesOnlyOwnedLists() {
        val requests = ServerRequests()
        val first = requests.next()
        val last = requests.next()
        assertFalse(requests.accepts(first, "s", "s"))
        assertFalse(requests.accepts(last, "s", "new"))
        assertTrue(requests.accepts(last, "s", "s"))
        val data =
            MacAppSnapshot(
                listOf(server, server.copy(id = "two"), server.copy(id = "three")),
                "three",
                listOf(movie.history()),
                listOf(movie),
                listOf(movie),
            )
        assertEquals(data, data.serverLists(server, emptyList(), emptyList()))
        val next = data.withoutServer(server.id)
        assertEquals("three", next.active?.id)
        assertTrue(next.history.isEmpty() && next.favorites.isEmpty() && next.watchlist.isEmpty())
        assertTrue(
            data
                .copy(activeServerId = "s")
                .serverLists(server, emptyList(), emptyList())
                .favorites
                .isEmpty(),
        )
    }

    @Test fun historyUsesRealProgressAndDoesNotResurrectDeletes() {
        val before = PlayerSample(1, 5000, 100000, false, false, false)
        assertNull(before.history(movie, 10))
        val entry = before.copy(phase = 2, frame = true, playing = true).history(movie, 11)!!
        assertEquals(5.0, entry.progressPercent)
        val data = MacAppSnapshot().mergeHistory(listOf(entry))
        val cleared = data.removeHistory(listOf(entry), 12)
        assertTrue(cleared.mergeHistory(listOf(entry)).history.isEmpty())
        assertEquals(1, cleared.mergeHistory(listOf(entry.copy(updatedAtEpochMs = 13))).history.size)
        assertEquals(6000, resumeMs(movie, entry, false))
        assertEquals(0, resumeMs(movie, entry, true))
        assertEquals(0, resumeMs(movie, entry.copy(completed = true), false))
    }

    @Test fun latestTwelveGroupEpisodesBySeries() {
        val old = (0..15).map { movie.copy(id = "$it", lastPlayed = it.toLong()).history() }
        val episodes =
            (1..3).map {
                movie.copy(id = "e$it", type = "Episode", seriesId = "series", lastPlayed = 20L + it).history()
            }
        val recent = MacAppSnapshot().mergeHistory(old + episodes).recent()
        assertEquals(12, recent.size)
        assertEquals("e3", recent.first().mediaId)
        assertEquals("15", recent[1].mediaId)
    }

    @Test fun cloudUsesExternalSeriesIdsAndNewestTimestamp() {
        val row =
            wireJson
                .parseToJsonElement(
                    """{"type":"episode","show":{"title":"Test","ids":{"tvdb":45,"trakt":98}},
                    "episode":{"season":1,"number":3},"progress":55,"paused_at":"2026-01-01T10:00:00Z"}""",
                ).jsonObject
        val ep = cloudItem(row)!!
        assertEquals(
            "45",
            ep
                .trackingBody()
                .obj("show")
                .obj("ids")
                .str("tvdb"),
        )
        assertNull(
            ep
                .trackingBody()
                .obj("show")
                .obj("ids")
                .str("trakt"),
        )
        val local = ep.copy(serverId = "s", id = "local", lastPlayed = ep.lastPlayed + 1, playedPercentage = 70.0)
        val synced =
            MacAppSnapshot(
                history = listOf(local.history()),
            ).mergeCloud(LibrarySync(listOf(ep.history()), emptyList(), emptyList()), emptyList())
        assertEquals(70.0, synced.history.single().progressPercent)
    }

    @Test fun serverMarkersOverrideOnlineAndKeepTerminalCredits() {
        val list =
            markerList(
                movie.copy(introStart = 1000, introEnd = 6000),
                listOf(
                    PlaybackSegment(PlaybackSegmentType.Intro, 0, 5000),
                    PlaybackSegment(PlaybackSegmentType.Credits, 110000, null),
                ),
            )
        assertEquals(2, list.size)
        assertEquals(1000, list.first().startMs)
    }

    @Test fun urlAndCalendarChecks() {
        listOf("https://", "https://test@host", "http://site?token=foo", "https://site#fragment").forEach {
            assertFails { MacEmbyClient.normalizeBaseUrl(it) }
        }
        assertFails { MacEmbyClient.safeStreamUrl(server.baseUrl, "https://elsewhere.invalid/a") }
        assertFails { MacEmbyClient.safeStreamUrl(server.baseUrl, "//elsewhere.invalid/a") }
        assertEquals(
            "https://example.com/emby/Videos/a",
            MacEmbyClient.safeStreamUrl("https://example.com/emby", "/emby/Videos/a"),
        )
        assertFails { calendarEntry("show", "S1", "2026-02-30") }
        assertEquals("2028-02-29", calendarEntry("show", "S1", "2028-02-29").airDate)
    }

    @Test fun releaseMatchesHostOnly() {
        val releases =
            wireJson
                .parseToJsonElement(
                    """[{"tag_name":"mac-3.1.7","draft":false,"prerelease":false,
                    "assets":[{"name":"Yfuse-3.1.7-arm64.dmg"}]}]""",
                ).jsonArray
        assertNull(newestMacRelease(releases, "x86_64", "3.1.6"))
        assertNull(newestMacRelease(releases, "arm64", "3.1.7"))
        assertEquals("3.1.7", newestMacRelease(releases, "aarch64", "3.1.6")?.version)
    }
}
