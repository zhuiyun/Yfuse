package com.yfuse.macos

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import java.net.InetSocketAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MacHistoryDetailTest {
    private val server = MacServerConfig("s", "Home", "http://127.0.0.1", "alice", "u", "fixture-token", deviceId = "device")

    @Test fun historyAndPosterResolveSameSeries(): Unit = runBlocking {
        val mock = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val episode = """{"Id":"ep","Type":"Episode","SeriesId":"show","ParentIndexNumber":2,"IndexNumber":9,"RunTimeTicks":1200000000}"""
        mock.createContext("/") { exchange ->
            val json = when (exchange.requestURI.path) {
                "/Users/u/Items/ep" -> episode
                "/Users/u/Items/show" -> """{"Id":"show","Type":"Series","Name":"Example"}"""
                "/Shows/show/Episodes" -> """{"Items":[$episode]}"""
                else -> "{}"
            }.toByteArray()
            exchange.sendResponseHeaders(200, json.size.toLong())
            exchange.responseBody.use { it.write(json) }
        }
        mock.start()
        val app = MacController(this, smoke = true)
        try {
            app.ready = true
            val source = server.copy(baseUrl = "http://127.0.0.1:${mock.address.port}")
            val entry = MacHistoryEntry("ep", source.id, "Example", "Episode", progressPercent = 25.0, updatedAtEpochMs = 3)
            app.change { it.copy(servers = listOf(source), history = listOf(entry)) }
            val poster = MacMediaItem("show", source.id, "Example", "Series")
            for (origin in listOf(entry.item(), poster)) {
                app.show(origin)
                kotlinx.coroutines.withTimeout(5000) {
                    while (app.episodes.isEmpty()) kotlinx.coroutines.delay(10)
                }
                assertEquals(poster.key, app.detail?.key)
                assertTrue(app.detail!!.isSeries)
                val target = checkNotNull(com.yfuse.desktop.lastWatchedEpisode(app.episodes, app.data.history))
                assertEquals("S2E9", target.episodeLabel)
                assertEquals(30000L, resumeMs(target, entry, false))
                app.show(null)
            }
        } finally {
            mock.stop(0)
            app.shutdown()
        }
    }

    @Test fun newestEpisodeMustBelongToThisSeriesAndServer() {
        val first = MacMediaItem("one", "s", "First", "Episode", season = 1, episode = 1)
        val second = first.copy(id = "two", season = 2, lastPlayed = 4)
        val episodes = listOf(first, second)
        val foreign = first.copy(serverId = "other", lastPlayed = 8).history()
        assertEquals(second, com.yfuse.desktop.lastWatchedEpisode(episodes, listOf(foreign, first.history())))
        val recent = first.history().copy(updatedAtEpochMs = 6)
        assertEquals(first, com.yfuse.desktop.lastWatchedEpisode(episodes, listOf(foreign, recent)))
        assertNull(com.yfuse.desktop.lastWatchedEpisode(listOf(first), listOf(foreign)))
    }

}
