package com.yfuse.macos

import com.sun.net.httpserver.HttpServer
import com.yfuse.feature.player.ExternalStreamUrl
import com.yfuse.feature.player.parseExternalStreamUrl
import kotlinx.coroutines.runBlocking
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MacPlaybackTest {
    private class ScriptedPlayer(
        vararg states: PlayerSample,
        private val nativeError: String = "",
    ) : PlayerPort {
        val opened = mutableListOf<String>()
        val seeks = mutableListOf<Long>()
        val speeds = mutableListOf<Float>()
        override fun setSpeed(speed: Float) { speeds += speed }
        var closes = 0
        private val samples = states.iterator()

        override fun open(
            url: String,
            title: String,
            start: Long,
        ): Boolean {
            opened += url
            return true
        }

        override fun poll(duration: Long) = samples.next()

        override fun seek(ms: Long) {
            seeks += ms
        }

        override fun lastError(): String = nativeError

        override fun close() { closes++ }
    }

    private val closed = PlayerSample(-1, 0, 0, false, false, false)
    private val playing = PlayerSample(2, 1000, 100000, true, false, true)

    @Test
    fun directLinkValidatesInputAndClosesAfterFirstFrame() {
        listOf("file:///private/tmp/video", "https://", "https://host:99999/path", "https://x/y z").forEach {
            assertTrue(parseExternalStreamUrl(it) is ExternalStreamUrl.Rejected)
        }
        val link = parseExternalStreamUrl("  HTTPS://fixture.invalid/movie.m3u8  ")
        assertTrue(link is ExternalStreamUrl.Accepted)
        val player = ScriptedPlayer(playing, playing, closed)
        var frames = 0
        runBlocking { playStreamLink(link, player, 1.25f) { frames++ } }
        assertEquals(listOf(1.25f), player.speeds)
        assertEquals(listOf("https://fixture.invalid/movie.m3u8"), player.opened)
        assertEquals(1, player.closes)
        assertEquals(1, frames)
    }

    @Test
    fun automaticAdvanceRespectsServerOrderAndStopsAtLastEpisode() {
        val episode = MacMediaItem("first", "a", "第 1 集", "Episode", seriesId = "show")
        val next = episode.copy(id = "second", title = "第 2 集")
        val queue = listOf(episode, episode, next.copy(serverId = "b"), next.copy(seriesId = "another"), next)
        assertEquals(next, nextEpisode(episode, queue))
        assertEquals(null, nextEpisode(next, queue))
        assertEquals(null, nextEpisode(episode.copy(id = "removed"), queue))
    }

    private fun fixture(
        player: ScriptedPlayer,
        assertions: (List<MacHistoryEntry>, List<String>) -> Unit,
    ): Unit =
        runBlocking {
            val origin = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            val reports = CopyOnWriteArrayList<String>()
            origin.createContext("/") { exchange ->
                val path = exchange.requestURI.path
                val body = exchange.requestBody.readBytes().decodeToString()
                val response =
                    when {
                        path.endsWith("PlaybackInfo") -> {
                            if (body.contains("\"EnableDirectPlay\":true")) {
                                """{"MediaSources":[{"Id":"v","SupportsDirectPlay":true}],"PlaySessionId":"s"}"""
                            } else {
                                """{"MediaSources":[{"Id":"v","TranscodingUrl":"/Videos/v/master.m3u8"}],
                            "PlaySessionId":"s"}"""
                            }
                        }
                        else -> {
                            reports += path
                            "{}"
                        }
                    }.toByteArray()
                exchange.sendResponseHeaders(200, response.size.toLong())
                exchange.responseBody.use { it.write(response) }
            }
            origin.start()
            val server =
                MacServerConfig(
                    "s",
                    "Sample",
                    "http://127.0.0.1:${origin.address.port}",
                    "demo",
                    "user",
                    "fixture",
                    deviceId = "device",
                )
            val movie = MacMediaItem("v", "s", "Video", durationMs = 100000, introStart = 0, introEnd = 7000)
            val records = mutableListOf<MacHistoryEntry>()
            try {
                MacEmbyClient().use { client ->
                    MacDucklog(vault = TestVault()).use { cloud ->
                        MacPlayback(client, cloud, player).use { session ->
                            session.run(server, movie, 0, true, false, { false }, { records += it }, { })
                        }
                    }
                }
                assertions(records, reports)
            } finally {
                origin.stop(0)
            }
        }

    @Test
    fun closeDuringStartupNeverCreatesHistoryOrPlaybackEvent() {
        fixture(ScriptedPlayer(playing.copy(frame = false), closed)) { records, reports ->
            assertTrue(records.isEmpty())
            assertTrue(reports.isEmpty())
        }
    }

    @Test
    fun directPlayFailureRetriesHlsAndOnlyReportsDecodedFrames() {
        val player =
            ScriptedPlayer(
                playing.copy(phase = 4, frame = false),
                playing,
                playing.copy(position = 2000, playing = false),
                playing.copy(position = 3000),
                playing.copy(phase = 3, position = 100000, playing = false),
            )
        fixture(player) { records, reports ->
            assertEquals(2, player.opened.size)
            assertTrue(player.opened.first().contains("/Videos/v/stream?"))
            assertTrue(player.opened.last().contains("/Videos/v/master.m3u8?"))
            assertEquals(listOf(7000L), player.seeks)
            assertEquals(1.0, records.first().progressPercent)
            assertFalse(records.first().completed)
            assertTrue(records.last().completed)
            assertEquals(listOf("", "/Progress", "/Progress", "/Stopped").map { "/Sessions/Playing$it" }, reports)
        }
    }

    @Test
    fun directLinkUsesSharedValidationAndNoServerParameters(): Unit =
        runBlocking {
            val accepted =
                com.yfuse.feature.player.parseExternalStreamUrl("https://stream.example.com/movie.m3u8")
                    as com.yfuse.feature.player.ExternalStreamUrl.Accepted
            val player = ScriptedPlayer(playing, playing.copy(phase = 3, position = 100000, playing = false))
            var firstFrame = false
            playStreamLink(accepted, player) { firstFrame = true }
            assertTrue(firstFrame)
            assertEquals(listOf("https://stream.example.com/movie.m3u8"), player.opened)
        }

    @Test
    fun deviceProfileAdvertisesMkvAndFullDirectPlayCodecs() {
        val profile = appleDeviceProfile("Yfuse macOS", forceHls = false)
        val direct = profile.array("DirectPlayProfiles")
        assertTrue(direct.any { it.str("Container")?.contains("mkv") == true })
        assertTrue(direct.any { it.str("AudioCodec")?.contains("dts") == true })
        assertTrue(profile.toString().contains("hev1"))
    }

    @Test
    fun noTranscodeServerUsesDirectPlayAndDoesNotRetryHlsOnFailure(): Unit =
        runBlocking {
            val origin = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            origin.createContext("/") { exchange ->
                val response =
                    """{"MediaSources":[{"Id":"v","SupportsDirectPlay":false,"SupportsDirectStream":false,"SupportsTranscoding":false}],"PlaySessionId":"s"}"""
                        .toByteArray()
                exchange.sendResponseHeaders(200, response.size.toLong())
                exchange.responseBody.use { it.write(response) }
            }
            origin.start()
            val server =
                MacServerConfig(
                    "s",
                    "NoTranscode",
                    "http://127.0.0.1:${origin.address.port}",
                    "demo",
                    "user",
                    "secret-token",
                    deviceId = "device",
                )
            val movie = MacMediaItem("v", "s", "MKV Film", durationMs = 100000)
            val player = ScriptedPlayer(playing.copy(phase = 4, frame = false), nativeError = "Server returned 403 Forbidden")
            try {
                MacEmbyClient().use { client ->
                    MacDucklog(vault = TestVault()).use { cloud ->
                        MacPlayback(client, cloud, player).use { session ->
                            val error =
                                runCatching {
                                    session.run(server, movie, 0, false, false, { false }, { }, { })
                                }.exceptionOrNull()
                            assertTrue(error != null)
                            assertTrue(error.message.orEmpty().contains("403 Forbidden"))
                        }
                    }
                }
                assertEquals(1, player.opened.size)
                assertTrue(player.opened.single().contains("/Videos/v/stream?"))
                assertTrue(player.opened.single().contains("Static=true"))
                assertFalse(player.opened.single().contains("master.m3u8"))
            } finally {
                origin.stop(0)
            }
        }

    @Test
    fun externalDirectStreamUrlIsPreservedWithoutLeakingApiKey(): Unit =
        runBlocking {
            val origin = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            origin.createContext("/") { exchange ->
                val response =
                    """{"MediaSources":[{"Id":"v","SupportsDirectPlay":true,"SupportsTranscoding":false,"DirectStreamUrl":"https://cdn.example.net/drive/file.mkv?sig=abc"}],"PlaySessionId":"s"}"""
                        .toByteArray()
                exchange.sendResponseHeaders(200, response.size.toLong())
                exchange.responseBody.use { it.write(response) }
            }
            origin.start()
            val server =
                MacServerConfig(
                    "s",
                    "Cloud302",
                    "http://127.0.0.1:${origin.address.port}",
                    "demo",
                    "user",
                    "secret-emby-token",
                    deviceId = "device",
                )
            val movie = MacMediaItem("v", "s", "302 Movie", durationMs = 100000)
            try {
                MacEmbyClient().use { client ->
                    val choice = client.stream(server, movie, forceHls = false)
                    assertEquals("https://cdn.example.net/drive/file.mkv?sig=abc", choice.url)
                    assertFalse(choice.url.contains("api_key"))
                    assertFalse(choice.url.contains("secret-emby-token"))
                    assertFalse(choice.transcode)
                    assertFalse(choice.canTranscode)
                }
            } finally {
                origin.stop(0)
            }
        }
}
