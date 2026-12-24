package com.yfuse.core.ducklog

import com.yfuse.core.security.TestSecureStore
import com.yfuse.core.trakt.TraktApi
import com.yfuse.core.trakt.TraktIds
import com.yfuse.feature.player.DucklogPlayback
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.URLDecoder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class DucklogTest {
    private val movie = DucklogMedia("movie", TraktIds(tmdb = 603))

    private class Fake : DucklogApi {
        override val library: TraktApi get() = error("Unexpected library call")
        var exchanges = 0

        override suspend fun exchangeBrowser(
            code: String,
            verifier: String,
        ): Grant {
            exchanges++
            return Grant(name, "refresh-$name")
        }

        var name = "A"
        val posts = mutableListOf<String>()
        var expired = false
        var reportFailure: DucklogError? = null
        val failures = mutableListOf<DucklogError>()
        var polls = 0
        var revoked: String? = null

        override suspend fun requestCode() = Pairing("private", "PUBLIC", 5, 60)

        override suspend fun exchange(device: String): Grant {
            polls++
            if (failures.isNotEmpty()) throw failures.removeAt(0)
            return Grant(name, "refresh-$name")
        }

        override suspend fun refresh(refresh: String) = Grant("new-$refresh", "rotated")

        override suspend fun revoke(access: String) {
            revoked = access
        }

        override suspend fun username(access: String) = name

        override suspend fun report(
            access: String,
            media: DucklogMedia,
            event: PlaybackEvent,
            progress: Float,
        ) {
            reportFailure?.let {
                reportFailure = null
                throw it
            }
            if (expired) {
                expired = false
                throw DucklogError(401)
            }
            posts += "$access/$event/$progress"
        }
    }

    @Test
    fun browserLoginSurvivesColdStartAndConsumesTheRightCallbackOnce() =
        runTest {
            val api = Fake()
            val owner = MutableStateFlow<String?>("one:home")
            val secure = TestSecureStore()
            val first = DucklogRepository(api, secure, owner, backgroundScope)
            runCurrent()
            val url = assertNotNull(first.startBrowserLogin())
            assertTrue(url.startsWith("$DUCKLOG_SITE/oauth/authorize?"))
            assertFalse(url.contains("code_verifier") || url.contains("client_secret"))
            val args =
                url.substringAfter('?').split('&').associate {
                    it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8")
                }
            assertEquals("code", args["response_type"])
            assertEquals(DUCKLOG_CALLBACK, args["redirect_uri"])
            assertEquals(DUCKLOG_CLIENT, args["client_id"])
            assertEquals("public offline_access", args["scope"])
            assertEquals("S256", args["code_challenge_method"])
            assertEquals(43, args["code_challenge"]?.length)
            first.close()
            owner.value = null
            val second = DucklogRepository(api, secure, owner, backgroundScope)
            val uri = "$DUCKLOG_CALLBACK?code=test&state=${args.getValue("state")}"
            second.handleCallback(uri)
            runCurrent()
            assertEquals(0, api.exchanges)
            owner.value = "one:home"
            runCurrent()
            assertNotNull(second.capture())
            second.handleCallback(uri)
            runCurrent()
            assertEquals(1, api.exchanges)
            second.close()
        }

    @Test
    fun browserRejectsForeignUrlsReplaysDuplicateStateDenialAndExpiredRequests() =
        runTest {
            val api = Fake()
            val owner = MutableStateFlow<String?>("one:home")
            val repo = DucklogRepository(api, TestSecureStore(), owner, backgroundScope) { testScheduler.currentTime }
            runCurrent()

            fun begin() = assertNotNull(repo.startBrowserLogin()).substringAfter("&state=")
            val nonce = begin()
            val callback = "$DUCKLOG_CALLBACK?code=one&state=$nonce"
            listOf(
                callback.replace("ducklog", "ducklog.invalid"),
                callback.replace("/callback", "/callback/extra"),
                callback.replace("yfuse://", "https://"),
                "$callback#fragment",
                "$callback&state=$nonce",
                "$callback&%73tate=foreign",
                "$callback&error=access_denied",
                "$callback&code=two",
                "$DUCKLOG_CALLBACK?state=$nonce&code=%ZZ",
            ).forEach { assertNull(DucklogCallback.parse(it)) }
            repo.handleCallback("$DUCKLOG_CALLBACK?code=one&state=wrong")
            runCurrent()
            assertTrue(repo.state.value.awaitingBrowser)
            repo.handleCallback("$DUCKLOG_CALLBACK?error=access_denied&state=$nonce")
            runCurrent()
            assertFalse(repo.state.value.busy)
            repo.handleCallback(callback)
            val old = begin()
            advanceTimeBy(AUTH_WINDOW_MS)
            repo.handleCallback("$DUCKLOG_CALLBACK?code=one&state=$old")
            runCurrent()
            assertFalse(repo.state.value.busy)
            val original = begin()
            owner.value = "one:guest"
            runCurrent()
            owner.value = "one:home"
            runCurrent()
            repo.handleCallback("$DUCKLOG_CALLBACK?code=one&state=$original")
            runCurrent()
            assertEquals(0, api.exchanges)
            assertNull(repo.capture())
            repo.close()
        }

    @Test
    fun pkceUsesThePublishedS256Example() {
        val request = BrowserLogin("test", "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk", 10)
        assertTrue(request.url().contains("code_challenge=E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM&"))
    }

    @Test
    fun ownerSwitchAndRelinkingInvalidateOldPlayers() =
        runTest {
            val owner = MutableStateFlow<String?>("one:home")
            val service = Fake()
            val repo = DucklogRepository(service, TestSecureStore(), owner, backgroundScope)
            runCurrent()
            repo.connect()
            advanceTimeBy(5001)
            val first = assertNotNull(repo.capture())
            repo.report(first, movie, PlaybackEvent.Start, 0, 100)
            runCurrent()
            owner.value = "two:home"
            service.name = "B"
            runCurrent()
            assertNull(repo.capture())
            assertNull(repo.state.value.username)
            repo.connect()
            advanceTimeBy(5001)
            val second = assertNotNull(repo.capture())
            repo.report(first, movie, PlaybackEvent.Stop, 90, 100)
            repo.report(second, movie, PlaybackEvent.Pause, 50, 100)
            runCurrent()
            assertEquals(listOf("A/Start/0.0", "B/Pause/50.0"), service.posts)
            owner.value = "one:home"
            runCurrent()
            assertEquals("A", repo.state.value.username)
            repo.report(first, movie, PlaybackEvent.Stop, 90, 100)
            runCurrent()
            assertEquals(2, service.posts.size)
            repo.disconnect()
            runCurrent()
            assertNull(repo.capture())
            assertEquals("A", service.revoked)
            owner.value = "two:home"
            runCurrent()
            assertEquals("B", repo.state.value.username)
            owner.value = null
            runCurrent()
            assertFalse(repo.state.value.signedIn)
            assertNull(repo.capture())
            repo.close()
        }

    @Test
    fun pendingAndRateLimitRespectIntervalsAndCanBeCancelled() =
        runTest {
            val api = Fake()
            api.failures += DucklogError(400, "authorization_pending")
            api.failures += DucklogError(429, retrySeconds = 15)
            val repo = DucklogRepository(api, TestSecureStore(), MutableStateFlow("a"), backgroundScope)
            runCurrent()
            repo.connect()
            advanceTimeBy(24000)
            assertEquals(2, api.polls)
            assertEquals("PUBLIC", repo.state.value.code)
            repo.cancelPairing()
            advanceTimeBy(10000)
            assertNull(repo.capture())
            assertEquals(2, api.polls)
            assertNull(repo.state.value.code)
            repo.close()
        }

    @Test
    fun aFailedPauseCannotOvertakeResumeAndFailedStopRetries() =
        runTest {
            val api = Fake()
            val repo = DucklogRepository(api, TestSecureStore(), MutableStateFlow("a"), backgroundScope)
            runCurrent()
            repo.connect()
            advanceTimeBy(5001)
            val ticket = assertNotNull(repo.capture())
            api.reportFailure = DucklogError(503)
            repo.report(ticket, movie, PlaybackEvent.Pause, 10, 100)
            runCurrent()
            repo.report(ticket, movie, PlaybackEvent.Start, 14, 100)
            advanceTimeBy(4000)
            api.reportFailure = DucklogError(503)
            repo.report(ticket, movie, PlaybackEvent.Stop, 25, 100)
            advanceTimeBy(4000)
            assertEquals(listOf("A/Start/14.0", "A/Stop/25.0"), api.posts)
            repo.close()
        }

    @Test
    fun refreshIsSavedAndDisabledOwnersNeverReport() =
        runTest {
            val owner = MutableStateFlow<String?>("first")
            val api = Fake()
            val secure = TestSecureStore()
            val repo = DucklogRepository(api, secure, owner, backgroundScope)
            runCurrent()
            repo.connect()
            advanceTimeBy(5001)
            api.expired = true
            repo.report(repo.capture(), movie, PlaybackEvent.Stop, 115, 100)
            runCurrent()
            owner.value = null
            runCurrent()
            owner.value = "first"
            runCurrent()
            val ticket = assertNotNull(repo.capture())
            repo.report(ticket, movie, PlaybackEvent.Start, 2, 100)
            repo.enable(false)
            runCurrent()
            assertNull(repo.capture())
            repo.report(ticket, movie, PlaybackEvent.Pause, 25, 100)
            runCurrent()
            assertEquals(listOf("new-refresh-A/Stop/100.0", "new-refresh-A/Start/2.0"), api.posts)
            repo.close()
        }

    @Test
    fun coldPlaybackWaitsForTheSameOwnerOnly() =
        runTest {
            val owner = MutableStateFlow<String?>("first")
            val api = Fake()
            val secure = TestSecureStore()
            val original = DucklogRepository(api, secure, owner, backgroundScope)
            runCurrent()
            original.connect()
            advanceTimeBy(5001)
            original.close()
            val repo = DucklogRepository(api, secure, owner, backgroundScope)
            val pending = assertNotNull(repo.pendingPlaybackOwner())
            assertNull(repo.capture())
            val ticket = assertNotNull(repo.captureAfterRestore(pending))
            repo.report(ticket, movie, PlaybackEvent.Stop, 25, 100)
            runCurrent()
            assertEquals(listOf("A/Stop/25.0"), api.posts)
            owner.value = "other"
            assertNull(repo.captureAfterRestore(pending))
            repo.close()
        }

    @Test
    fun serverRuntimeBridgesMissingDurationAndNeverReplacesKnownEngineTime() {
        val sample = DucklogPlayback()
        sample.updateDuration(0, 120_000)
        assertEquals(120_000L, sample.duration)
        sample.updateDuration(124_000, 120_000)
        sample.updateDuration(-1, 120_000)
        assertEquals(124_000L, sample.duration)
    }

    @Test
    fun nowPlayingHeartbeatsFollowProgressButNeverRunDuringBufferingOrAfterStop() {
        val p = DucklogPlayback()
        p.duration = 180_000L
        p.change(true, false, false)
        repeat(29) {
            p.position += 1_000L
            assertFalse(p.tick(false))
        }
        assertFalse(p.tick(true))
        assertTrue(p.tick(false))
        assertFalse(p.tick(false))
        p.position = 100_000L
        assertTrue(p.tick(false))
        p.change(false, false, false)
        repeat(35) { assertFalse(p.tick(false)) }
        p.change(true, false, false)
        p.leave()
        repeat(35) { assertFalse(p.tick(false)) }
    }

    @Test
    fun tvExpiredPairingClearsTheCodeAndAllowsFreshAuthorization() =
        runTest {
            val api = Fake()
            val owner = MutableStateFlow<String?>("first")
            val repo = DucklogRepository(api, TestSecureStore(), owner, backgroundScope) { testScheduler.currentTime }
            runCurrent()
            api.failures += DucklogError(410)
            repo.connect()
            runCurrent()
            assertEquals("PUBLIC", repo.state.value.code)
            assertEquals(60_000L, repo.state.value.codeExpiresAt)
            advanceTimeBy(5001)
            assertNull(repo.state.value.code)
            assertTrue(
                repo.state.value.message
                    .orEmpty()
                    .contains("过期"),
            )
            repo.connect()
            advanceTimeBy(5001)
            assertEquals("A", repo.state.value.username)
            assertNull(repo.state.value.code)
            assertNotNull(repo.capture())
            repo.close()
        }

    @Test
    fun playbackSkipsBufferingAndOnlyStopsOnce() {
        val p = DucklogPlayback()
        assertNull(p.change(false, false, false))
        assertEquals(PlaybackEvent.Start, p.change(true, false, false))
        assertNull(p.change(false, true, false))
        assertNull(p.change(true, false, false))
        assertEquals(PlaybackEvent.Pause, p.change(false, false, false))
        assertEquals(PlaybackEvent.Start, p.change(true, false, false))
        assertEquals(PlaybackEvent.Stop, p.change(false, false, true))
        assertNull(p.leave())
        assertEquals(movie, ducklogMedia("Movie", mapOf("TMDb" to "603")))
        assertNull(ducklogMedia("Episode", mapOf("trakt" to "603")))
        assertNull(ducklogMedia("Series", mapOf("tmdb" to "603")))
    }

    @Test
    fun officialAuthAndScrobbleUseSeparateOriginsAndOnlyDucklogIdentifiers() =
        runTest {
            val client =
                HttpClient(
                    MockEngine { req ->
                        val path = req.url.encodedPath
                        val body = req.body.toByteArray().decodeToString()
                        assertFalse(body.contains("client_secret"))
                        val auth = req.headers[HttpHeaders.Authorization]
                        if (path.startsWith("/oauth")) {
                            assertEquals("ducklog.feifeiduck.cn", req.url.host)
                            assertNull(auth)
                            assertTrue(body.contains("client_id"))
                        } else {
                            assertEquals("ducklog-api.feifeiduck.cn", req.url.host)
                            assertEquals("Bearer access", auth)
                            assertEquals("2", req.headers["trakt-api-version"])
                        }
                        when (path) {
                            "/oauth/device/code" ->
                                respond(
                                    """{"device_code":"private","user_code":"CODE","interval":5,"expires_in":60}""",
                                )
                            "/oauth/device/token" -> {
                                assertEquals(
                                    "private",
                                    Json
                                        .parseToJsonElement(body)
                                        .jsonObject
                                        .getValue("code")
                                        .jsonPrimitive.content,
                                )
                                respond("""{"access_token":"access","refresh_token":"refresh"}""")
                            }
                            "/oauth/token" -> {
                                val data = Json.parseToJsonElement(body).jsonObject
                                assertEquals("authorization_code", data.getValue("grant_type").jsonPrimitive.content)
                                assertEquals(DUCKLOG_CALLBACK, data.getValue("redirect_uri").jsonPrimitive.content)
                                assertEquals("test", data.getValue("code").jsonPrimitive.content)
                                assertEquals("proof", data.getValue("code_verifier").jsonPrimitive.content)
                                respond("""{"access_token":"access","refresh_token":"refresh"}""")
                            }
                            "/users/me" -> respond("""{"username":"test"}""")
                            "/scrobble/start" -> {
                                assertEquals("""{"movie":{"ids":{"tmdb":603}},"progress":20.0}""", body)
                                respond("{}")
                            }
                            "/scrobble/pause" -> {
                                val expected = """{"show":{"ids":{"tmdb":1396}},"episode":{"season":1,"number":2}"""
                                assertEquals(expected + ""","progress":40.0}""", body)
                                respond("{}")
                            }
                            else -> error("Unexpected request")
                        }
                    },
                ) { install(ContentNegotiation) { json() } }
            try {
                val api = HttpDucklogApi(client)
                val grant = api.exchange(api.requestCode().device)
                assertEquals("access", api.exchangeBrowser("test", "proof").access)
                assertEquals("test", api.username(grant.access))
                api.report(grant.access, movie, PlaybackEvent.Start, 20f)
                val ep = ducklogMedia("Episode", mapOf("Trakt" to "202"), listOf("tmdb:1396/s1e2"))
                api.report(grant.access, assertNotNull(ep), PlaybackEvent.Pause, 40f)
            } finally {
                client.close()
            }
        }
}
