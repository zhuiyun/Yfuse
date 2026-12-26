package com.yfuse.windows

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WinDucklogTest {
    @Test
    fun pairingRefreshPlaybackAndDisconnect(): Unit =
        runBlocking {
            val requests = CopyOnWriteArrayList<String>()
            val phase = AtomicInteger()
            val engine =
                MockEngine { request ->
                    val path = request.url.encodedPath
                    requests.add(path)
                    assertNull(request.headers["X-Emby-Token"])
                    if (path.startsWith("/oauth/")) {
                        assertEquals("ducklog.feifeiduck.cn", request.url.host)
                        assertNull(request.headers[HttpHeaders.Authorization])
                    } else {
                        assertEquals("ducklog-api.feifeiduck.cn", request.url.host)
                        assertEquals("2", request.headers["trakt-api-version"])
                    }
                    when (path) {
                        "/oauth/device/code" ->
                            respond("""{"user_code":"PAIR","device_code":"fixture","interval":1,"expires_in":30}""")
                        "/oauth/device/token" -> respond("""{"access_token":"old","refresh_token":"first"}""")
                        "/users/me" -> respond("""{"username":"tester"}""")
                        "/oauth/token" -> {
                            phase.incrementAndGet()
                            respond("""{"access_token":"new","refresh_token":"second"}""")
                        }
                        "/oauth/revoke" -> respond("{}")
                        else -> {
                            if (request.headers[HttpHeaders.Authorization] == "Bearer old") {
                                respond("{}", HttpStatusCode.Unauthorized)
                            } else {
                                assertEquals("Bearer new", request.headers[HttpHeaders.Authorization])
                                when (path) {
                                    "/sync/playback" ->
                                        respond(
                                            """[{"type":"movie","movie":{"title":"Film","ids":{"tmdb":24}},
                                                "progress":30,"paused_at":"2026-12-01T00:00:00Z"}]""",
                                        )
                                    "/sync/favorites" ->
                                        respond(
                                            "[]",
                                            headers = headersOf("X-Pagination-Page-Count", "1"),
                                        )
                                    "/sync/watchlist", "/sync/history" -> respond("[]")
                                    "/scrobble/start", "/scrobble/stop" -> respond("{}")
                                    "/sync/watchlist/remove" -> respond("""{"not_found":{"movies":[]}}""")
                                    else -> error("Unexpected request $path")
                                }
                            }
                        }
                    }
                }
            val vault = TestVault()
            WinDucklog(HttpClient(engine), vault).use { api ->
                assertEquals("tester", api.pair { assertEquals("PAIR", it) })
                val result = api.sync()
                assertEquals(30.0, result.history.single().progressPercent)
                assertEquals(1, phase.get())
                val media = result.history.single().item()
                api.report(media, "start", 30.0)
                api.report(media, "stop", 60.0)
                api.list(media, "watchlist", false)
                assertTrue(
                    vault.entries.values
                        .single()
                        .contains("second"),
                )
                assertFalse(
                    vault.entries.values
                        .single()
                        .contains("first"),
                )
                api.disconnect()
                assertTrue(vault.entries.isEmpty())
                assertTrue(requests.containsAll(listOf("/scrobble/start", "/scrobble/stop", "/sync/watchlist/remove")))
            }
        }
}
