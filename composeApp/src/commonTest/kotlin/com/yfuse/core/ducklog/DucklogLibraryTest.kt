package com.yfuse.core.ducklog

import com.russhwolf.settings.MapSettings
import com.yfuse.core.data.ServerRegistry
import com.yfuse.core.model.SavedServer
import com.yfuse.core.personal.PersonalCollection
import com.yfuse.core.personal.PersonalLibraryRepository
import com.yfuse.core.personal.PersonalMediaRef
import com.yfuse.core.security.TestSecureStore
import com.yfuse.core.sync.ServerSyncManager
import com.yfuse.core.sync.setFavorite
import com.yfuse.core.trakt.PersonalTraktImportSink
import com.yfuse.feature.history.historyProgressText
import com.yfuse.feature.history.inProgress
import com.yfuse.feature.history.playbackHistoryRows
import com.yfuse.feature.json
import com.yfuse.feature.testRepo
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class DucklogLibraryTest {
    private val film = PersonalMediaRef("tmdb:603", "Matrix", "Movie", tmdbId = 603)
    private val cloud = """[{"type":"movie","movie":{"title":"Cloud film","ids":{"trakt":700}}}]"""

    @Test
    fun mergeUsesDucklogOnlyAndExcludesOriginalTraktIdsAndUnfinishedHistory() =
        runTest {
            val f = Fixture(this)
            try {
                f.login()
                f.personal.setFavorite(film, true)
                f.personal.setWatchLater(film, true)
                f.personal.recordHistory(film, 100, 100, true)
                f.personal.recordHistory(PersonalMediaRef("tmdb:77", "Unfinished", "Movie"), 2, 100, false)
                f.personal.setFavorite(PersonalMediaRef("trakt:81", "Trakt only", "Movie"), true)
                f.personal.setWatchLater(PersonalMediaRef("tmdb:66/s1e2", "Episode", "Episode"), true)
                runCurrent()
                assertTrue(f.paths.isEmpty())
                f.awaitLibrary()
                assertEquals(setOf("/sync/favorites", "/sync/watchlist", "/sync/history"), f.writes.keys)
                val results = f.repo.state.value.results
                assertEquals(3, results.sumOf { it.uploaded })
                assertEquals(3, results.sumOf { it.skipped })
                f.writes.values.forEach { body ->
                    assertTrue(body.contains(""""tmdb":603"""))
                    assertFalse(body.contains("trakt"))
                }
                assertTrue(f.writes.getValue("/sync/history").contains("watched_at"))
                assertTrue(results.none { it.error != null })
            } finally {
                f.close()
            }
        }

    @Test
    fun firstLoginReadsPagesAndConvertsDucklogAliasesWithoutEchoingImports() =
        runTest {
            val f = Fixture(this)
            try {
                f.login()
                f.pageOne = cloud
                f.twoPages = true
                f.awaitLibrary()
                assertTrue(f.writes.isEmpty())
                assertEquals(2, f.paths.count { it == "/sync/favorites" })
                val results = f.repo.state.value.results
                assertEquals(1, results.single { it.collection == PersonalCollection.Favorite }.imported)
                val favorites = f.personal.state.value.favorites
                val keys = favorites.map { it.media.mediaKey }.toSet()
                assertEquals(setOf("tmdb:700"), keys)
            } finally {
                f.close()
            }
        }

    @Test
    fun interruptedDownloadDoesNotApplyChangesAndNextSyncRespectsRateLimit() =
        runTest {
            val f = Fixture(this)
            try {
                f.login()
                f.pageOne = cloud
                f.twoPages = true
                f.limited = true
                f.awaitLibrary()
                val results = f.repo.state.value.results
                val error = assertNotNull(results.single().error)
                assertTrue(error.contains("Ducklog"))
                val favorites = f.personal.state.value.favorites
                assertTrue(favorites.isEmpty())
                val count = f.paths.size
                advanceTimeBy(1000)
                assertEquals(count, f.paths.size)
                f.limited = false
                advanceTimeBy(30_000)
                f.awaitLibrary()
                assertEquals(1, f.personal.state.value.favorites.size)
            } finally {
                f.close()
            }
        }

    @Test
    fun synchronousProfileChangeBlocksOldCredentialsBeforeFlowUpdate() =
        runTest {
            val f = Fixture(this)
            try {
                f.login()
                val ticket = assertNotNull(f.repo.capture())
                f.personal.bindAccount("different")
                f.repo.report(ticket, ducklogMedia("movie", mapOf("tmdb" to "603")), PlaybackEvent.Start, 0, 100)
                advanceTimeBy(2_000)
                assertTrue(f.paths.isEmpty())
            } finally {
                f.close()
            }
        }

    @Test
    fun existingAndNewFavoritesAreAutomaticAndRemovalReachesDucklog() =
        runTest {
            val f = Fixture(this)
            try {
                f.personal.bindAccount("account")
                f.personal.setFavorite(film, true)
                f.login()
                f.awaitLibrary()
                assertEquals(1, f.postPaths.count { it == "/sync/favorites" })
                f.pageOne = f.filmPage
                f.personal.setFavorite(film, false)
                f.awaitLibrary()
                assertEquals(1, f.postPaths.count { it == "/sync/favorites/remove" })
                f.pageOne = "[]"
                f.personal.setFavorite(film, true)
                f.personal.setFavorite(film, false)
                f.personal.setFavorite(film, true)
                f.awaitLibrary()
                assertEquals(2, f.postPaths.count { it == "/sync/favorites" })
                assertEquals(1, f.paths.count { it == "/sync/history" })
            } finally {
                f.close()
            }
        }

    @Test
    fun serverHeartAndWatchLaterUseCurrentGrantAndIgnoreDelayedResponsesAfterSwitch() =
        runTest {
            val f = Fixture(this)
            try {
                f.login()
                f.awaitLibrary()
                val media = film.copy(serverId = "emby", serverItemId = "42")
                val lists = f.serverLists
                assertNotNull(lists.edit(media, PersonalCollection.Favorite, true)).invoke()
                assertNotNull(lists.edit(media, PersonalCollection.WatchLater, true)).invoke()
                assertNotNull(lists.edit(media, PersonalCollection.History, true)).invoke()
                f.awaitLibrary()
                assertEquals(setOf("/sync/favorites", "/sync/watchlist", "/sync/history"), f.postPaths.toSet())
                val stale = assertNotNull(lists.edit(media, PersonalCollection.Favorite, true))
                f.personal.bindAccount("other")
                stale()
                assertTrue(
                    f.personal.state.value.favorites
                        .isEmpty(),
                )
            } finally {
                f.close()
            }
        }

    @Test
    fun pausedSyncIsSilentAndReenablingCatchesUpIncludingOfflineRetry() =
        runTest {
            val f = Fixture(this)
            try {
                f.login()
                f.repo.enable(false)
                runCurrent()
                f.personal.setWatchLater(film, true)
                advanceTimeBy(5_000)
                assertTrue(f.paths.isEmpty())
                f.offline = true
                f.repo.enable(true)
                f.awaitLibrary()
                assertTrue(
                    f.repo.state.value.results
                        .any { it.error != null },
                )
                f.offline = false
                advanceTimeBy(7_000)
                f.awaitLibrary()
                assertEquals(listOf("/sync/watchlist"), f.postPaths)
            } finally {
                f.close()
            }
        }

    @Test
    fun foregroundPullRemovesRemoteFavoriteWithoutResurrectingIt() =
        runTest {
            val f = Fixture(this)
            try {
                f.pageOne = cloud
                f.login()
                f.awaitLibrary()
                assertEquals(1, f.personal.state.value.favorites.size)
                f.pageOne = "[]"
                advanceTimeBy(35_000)
                f.foreground.value = true
                f.awaitLibrary()
                assertTrue(
                    f.personal.state.value.favorites
                        .isEmpty(),
                )
                assertTrue(f.writes.isEmpty())
            } finally {
                f.close()
            }
        }

    @Test
    fun pageRefreshCombinesPausesWithHistoryWithoutEchoingOrRestoringHiddenItems() =
        runTest {
            val f = Fixture(this)
            try {
                f.login()
                f.awaitLibrary()
                f.playbackPage =
                    """[{"type":"movie","progress":42.5,"paused_at":"2026-01-01T00:00:00Z",
                        "movie":{"title":"Matrix","ids":{"trakt":603}}}]"""
                advanceTimeBy(11_000)
                repeat(3) { f.repo.refreshHistory() }
                f.awaitLibrary()
                assertEquals(2, f.paths.count { it == "/sync/playback" })
                assertEquals(1, f.paths.count { it == "/sync/favorites" })

                fun rows() =
                    playbackHistoryRows(
                        f.personal.historyForProjection(),
                        emptyList(),
                        emptyList(),
                        f.personal.policy.value,
                        ducklog = f.resume.snapshots.value,
                    )
                val row = rows().single()
                assertTrue(row.inProgress)
                assertEquals("已看 42%", historyProgressText(row))
                assertEquals("tmdb:603", row.entry.media.mediaKey)
                assertTrue(
                    f.personal.removeHistorySnapshot(f.personal.scopeToken, mapOf(row.entry.identity to row.entry)),
                )
                assertTrue(rows().isEmpty())
                assertTrue(f.writes.isEmpty())
                f.repo.enable(false)
                runCurrent()
                assertEquals(null, f.resume.snapshots.value)
            } finally {
                f.close()
            }
        }

    @Test
    fun remoteProgressIsScopedToGrantAndNeverUsesAnOlderOrWrongMediaPoint() =
        runTest {
            val f = Fixture(this)
            try {
                f.playbackPage =
                    """[{"type":"movie","progress":42.5,"paused_at":"2026-01-01T00:00:00Z","movie":{"ids":{"trakt":603}}}]"""
                f.login()
                f.awaitLibrary()

                fun lookup(
                    kind: String = "movie",
                    local: Long? = null,
                ) = f.resume.position(kind, "tmdb:603", emptyList(), 100_000L, local)
                assertEquals(42_500L, lookup())
                assertEquals(null, lookup("episode"))
                assertEquals(null, lookup(local = 1_780_000_000_000L))
                f.personal.bindAccount("other")
                assertEquals(null, lookup())
            } finally {
                f.close()
            }
        }

    @Test
    fun quickForegroundReturnRefreshesAnEpisodeEvenWhenActivityTimestampsAreNull() =
        runTest {
            val f = Fixture(this)
            try {
                f.activity = """{"movies":{"paused_at":null},"episodes":{"paused_at":null}}"""
                f.login()
                f.awaitPlaybackRefresh()
                f.playbackPage =
                    """[{"type":"episode","progress":25.0,"paused_at":"2026-01-01T00:00:00Z","show":{"ids":{"tmdb":88}},"episode":{"season":1,"number":2,"ids":{"tmdb":9}}}]"""
                f.foreground.value = true
                advanceTimeBy(5_000)
                assertEquals(1, f.paths.count { it == "/sync/playback" })
                advanceTimeBy(25_000)
                f.awaitPlaybackRefresh()
                assertEquals(2, f.paths.count { it == "/sync/playback" }, f.playbackTimes.toString())
                assertEquals(30_000L, f.resume.position("Episode", "tmdb:88/s1e2", emptyList(), 120_000L, null))
                assertEquals(null, f.resume.position("Episode", "tmdb:88/s1e3", emptyList(), 120_000L, null))
            } finally {
                f.close()
            }
        }

    @Test
    fun unchangedCloudActivitySkipsReadingListsButDoesNotHideALocalEdit() =
        runTest {
            val f = Fixture(this)
            try {
                f.activity =
                    """{"all":"t","favorites":{"updated_at":"t"},"movies":{"paused_at":"p"},"episodes":{"paused_at":"p"}}"""
                f.login()
                f.awaitLibrary()
                advanceTimeBy(35_000)
                f.foreground.value = true
                f.awaitLibrary()
                assertEquals(1, f.paths.count { it == "/sync/favorites" })
                assertEquals(1, f.paths.count { it == "/sync/playback" })
                f.personal.setFavorite(film, true)
                f.awaitLibrary()
                assertEquals(listOf("/sync/favorites"), f.postPaths)
            } finally {
                f.close()
            }
        }

    @Test
    fun existingEmbyFavoriteBackfillsThenTheNormalServerHeartRemovesIt() =
        runTest {
            val f = Fixture(this, withServer = true)
            try {
                f.login()
                f.awaitLibrary()
                val favorite =
                    f.personal.state.value.favorites
                        .single()
                assertEquals(603, favorite.media.tmdbId)
                assertEquals(listOf("/sync/favorites"), f.postPaths)
                f.pageOne = f.filmPage
                val manager = ServerSyncManager(f.emby, f.registry, f.settings, serverLists = f.serverLists)
                manager.setFavorite(f.server, favorite.media, false).getOrThrow()
                f.awaitLibrary()
                assertTrue(
                    f.personal.state.value.favorites
                        .isEmpty(),
                )
                assertEquals(listOf("/sync/favorites", "/sync/favorites/remove"), f.postPaths)
            } finally {
                f.close()
            }
        }

    private class Fixture(
        val scope: TestScope,
        withServer: Boolean = false,
    ) {
        val personal = PersonalLibraryRepository(MapSettings(), nowEpochMs = { now() })
        val paths = mutableListOf<String>()
        val playbackTimes = mutableListOf<Long>()
        val postPaths = mutableListOf<String>()
        val foreground = MutableStateFlow(false)
        val settings = MapSettings()
        val server =
            SavedServer(
                id = SavedServer.idOf("https://emby.test", "user"),
                baseUrl = "https://emby.test",
                serverName = "Emby",
                userId = "user",
                userName = "User",
                accessToken = "test",
            )
        val registry = ServerRegistry(settings, TestSecureStore())
        val emby by lazy {
            testRepo { request ->
                if (request.url.parameters["Filters"] == "IsFavorite") {
                    json(
                        """{"Items":[{"Id":"42","Name":"Matrix","Type":"Movie","ProviderIds":{"Tmdb":"603"}}],"TotalRecordCount":1}""",
                    )
                } else {
                    json("""{"Items":[],"TotalRecordCount":0}""")
                }
            }
        }
        val serverLists =
            if (withServer) {
                registry.addOrUpdate(server)
                DucklogServerLists(personal, registry, emby)
            } else {
                DucklogServerLists(personal)
            }
        val filmPage = """[{"type":"movie","movie":{"title":"Matrix","ids":{"tmdb":603}}}]"""
        var offline = false
        val writes = mutableMapOf<String, String>()
        var pageOne = "[]"
        var activity = """{"all":"stable"}"""
        var playbackPage = "[]"
        val resume = DucklogResumeCache()
        var twoPages = false
        var limited = false

        // Share the virtual clock so a pending response cannot race the next five-minute refresh.
        private fun testEngine(handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData) =
            MockEngine(
                MockEngineConfig().apply {
                    dispatcher = StandardTestDispatcher(scope.testScheduler)
                    addHandler(handler)
                },
            )

        val client =
            HttpClient(
                testEngine { request ->
                    val path = request.url.encodedPath
                    if (path == "/oauth/token") {
                        assertEquals("ducklog.feifeiduck.cn", request.url.host)
                        return@testEngine respond("""{"access_token":"duck","refresh_token":"refresh"}""")
                    }
                    assertEquals("ducklog-api.feifeiduck.cn", request.url.host)
                    assertEquals(DUCKLOG_CLIENT, request.headers["trakt-api-key"])
                    assertEquals("Bearer duck", request.headers["Authorization"])
                    if (path == "/users/me") return@testEngine respond("""{"username":"name"}""")
                    if (path == "/sync/playback") playbackTimes += scope.testScheduler.currentTime
                    paths += path
                    if (offline) return@testEngine respond("{}", HttpStatusCode.ServiceUnavailable)
                    when {
                        path == "/sync/last_activities" -> respond(activity)
                        path == "/sync/playback" ->
                            respond(
                                playbackPage,
                                headers = headersOf("X-Pagination-Page-Count", "1"),
                            )
                        request.method == HttpMethod.Post -> {
                            postPaths += path
                            writes[path] = request.body.toByteArray().decodeToString()
                            if (path.endsWith("/remove")) {
                                return@testEngine respond("""{"deleted":{"movies":1},"not_found":{}}""")
                            }
                            respond("""{"added":{"movies":1},"not_found":{"movies":[]}}""", HttpStatusCode.Created)
                        }
                        request.url.parameters["page"] == "2" && limited ->
                            respond("{}", HttpStatusCode.TooManyRequests, headersOf("Retry-After", "30"))
                        else ->
                            respond(
                                if (path == "/sync/favorites" &&
                                    request.url.parameters["page"] == "1"
                                ) {
                                    pageOne
                                } else {
                                    "[]"
                                },
                                headers = headersOf("X-Pagination-Page-Count", if (twoPages) "2" else "1"),
                            )
                    }
                },
            ) { install(ContentNegotiation) { json() } }
        val repo =
            DucklogRepository(
                HttpDucklogApi(client),
                TestSecureStore(),
                MutableStateFlow("account:default"),
                scope.backgroundScope,
                PersonalTraktImportSink(personal),
                foreground = foreground,
                serverLists = serverLists,
                resume = resume,
                now = ::now,
            )

        private fun now() = 1_789_000_000_000 + scope.testScheduler.currentTime

        suspend fun login() {
            personal.bindAccount("account")
            scope.runCurrent()
            val state = assertNotNull(repo.startBrowserLogin()).substringAfter("&state=")
            repo.handleCallback("$DUCKLOG_CALLBACK?state=$state&code=browser")
            val result = repo.state.first { !it.busy }
            assertNotNull(result.link, result.message)
        }

        suspend fun awaitPlaybackRefresh() {
            // Finish the 800ms debounce, then drain callbacks without letting runTest
            // jump to the five-minute poll while a response is being delivered.
            scope.advanceTimeBy(801L)
            scope.runCurrent()
            val at = scope.testScheduler.currentTime
            kotlinx.coroutines.withTimeout(5_000L) {
                repo.state.first { it.syncProgress == null }
            }
            assertTrue(scope.testScheduler.currentTime - at < 5_000L, playbackTimes.toString())
        }

        suspend fun awaitLibrary() {
            scope.advanceTimeBy(801L)
            scope.runCurrent()
            repo.state.first { it.syncProgress == null }
        }

        fun close() {
            repo.close()
            registry.close()
            client.close()
        }
    }
}
