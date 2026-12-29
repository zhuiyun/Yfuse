package com.yfuse.feature.search

import com.arkivanov.mvikotlin.extensions.coroutines.states
import com.arkivanov.mvikotlin.main.store.DefaultStoreFactory
import com.russhwolf.settings.MapSettings
import com.yfuse.core.data.PlaybackPreferences
import com.yfuse.core.data.SearchHistory
import com.yfuse.core.data.SmartPlaylist
import com.yfuse.core.model.MediaItem
import com.yfuse.core.model.SavedServer
import com.yfuse.feature.json
import com.yfuse.feature.testRegistry
import com.yfuse.feature.testRepo
import io.ktor.http.Url
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SearchStoreTest {
    private lateinit var dispatcher: TestDispatcher

    @BeforeTest
    fun setUp() {
        dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
    }

    @AfterTest
    fun tearDown() {
        try {
            // MockEngine and the Store share this scheduler. Drain cancellation here so an
            // assertion or handler failure belongs to the test that launched it instead of
            // surfacing as UncaughtExceptionsBeforeTest in the following test on Linux CI.
            dispatcher.scheduler.advanceUntilIdle()
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun aggregateExclusionDoesNotBlockExplicitSearch() =
        runTest {
            val registry = twoServers()
            registry.setAggregation("b", false)
            val hosts = mutableSetOf<String>()
            val repo =
                testRepo(dispatcher) { request ->
                    if (request.url.parameters["SearchTerm"] != null) hosts.add(request.url.host)
                    json("""{"Items":[]}""")
                }
            val store = SearchStoreFactory(DefaultStoreFactory(), repo, registry).create()
            try {
                advanceUntilIdle()
                store.accept(SearchIntent.QueryChanged("沙丘"))
                store.accept(SearchIntent.Submit)
                advanceUntilIdle()
                assertEquals(setOf("one"), hosts.toSet())
                hosts.clear()
                registry.setAggregation("b", true)
                advanceUntilIdle()
                assertEquals(setOf("one", "two"), hosts.toSet())
                registry.setAggregation("b", false)
                advanceUntilIdle()
                hosts.clear()
                store.accept(SearchIntent.SetServer("b"))
                store.accept(SearchIntent.Submit)
                advanceUntilIdle()
                assertEquals(setOf("two"), hosts.toSet())
            } finally {
                store.dispose()
            }
        }

    @Test
    fun addingTheFirstServerRestoresTheSubmittedSearch() =
        runTest {
            val registry = testRegistry()
            val searched = mutableListOf<String>()
            val people = mutableListOf<String>()
            val repo =
                testRepo(dispatcher) { request ->
                    val calls = if (request.url.encodedPath.endsWith("/Persons")) people else searched
                    request.url.parameters["SearchTerm"]?.let(calls::add)
                    json("""{"Items":[]}""")
                }
            val store = SearchStoreFactory(DefaultStoreFactory(), repo, registry).create()
            try {
                store.accept(SearchIntent.QueryChanged("沙丘"))
                store.accept(SearchIntent.Submit)
                advanceUntilIdle()
                assertEquals(SearchRecovery.AddServer, store.state.recovery(canManageServers = true))
                assertEquals(SearchRecovery.Retry, store.state.recovery(canManageServers = false))
                registry.addOrUpdate(SavedServer("a", "http://one", "A", "u", "u", "tok"))
                advanceUntilIdle()
                assertEquals(listOf("沙丘"), searched)
                assertEquals(listOf("沙丘"), people)
                assertNull(store.state.error)
            } finally {
                store.dispose()
            }
        }

    @Test
    fun file_source_scope_keeps_queries_local_and_reenabling_servers_runs_current_query() =
        runTest {
            val registry = testRegistry().apply { addOrUpdate(SavedServer("a", "http://one", "A", "u", "u", "tok")) }
            val searched = mutableListOf<String>()
            val repo =
                testRepo(dispatcher) { request ->
                    request.url.parameters["SearchTerm"]?.let(searched::add)
                    json("""{"Items":[]}""")
                }
            val store = SearchStoreFactory(DefaultStoreFactory(), repo, registry).create()
            try {
                store.accept(SearchIntent.SetRemoteSearchEnabled(false))
                store.accept(SearchIntent.QueryChanged("private filename"))
                store.accept(SearchIntent.Submit)
                advanceUntilIdle()
                assertTrue(searched.isEmpty())
                assertEquals("private filename", store.state.searchedQuery)
                assertFalse(store.state.loading)
                assertNull(store.state.error)
                store.accept(SearchIntent.SetRemoteSearchEnabled(true))
                advanceUntilIdle()
                assertTrue("private filename" in searched)
            } finally {
                store.dispose()
            }
        }

    @Test
    fun switching_to_file_scope_cancels_an_old_server_result() =
        runTest {
            val registry = testRegistry().apply { addOrUpdate(SavedServer("a", "http://one", "A", "u", "u", "tok")) }
            val pending = CompletableDeferred<Unit>()
            val repo =
                testRepo(dispatcher) { request ->
                    if (request.url.parameters["SearchTerm"] == "old") {
                        pending.await()
                        json("""{"Items":[{"Id":"old","Name":"old","Type":"Movie"}]}""")
                    } else {
                        json("""{"Items":[]}""")
                    }
                }
            val store = SearchStoreFactory(DefaultStoreFactory(), repo, registry).create()
            try {
                store.accept(SearchIntent.QueryChanged("old"))
                store.accept(SearchIntent.Submit)
                runCurrent()
                store.accept(SearchIntent.SetRemoteSearchEnabled(false))
                pending.complete(Unit)
                advanceUntilIdle()
                assertTrue(store.state.groups.isEmpty())
                assertTrue(store.state.items.isEmpty())
                assertFalse(store.state.loading)
            } finally {
                pending.complete(Unit)
                store.dispose()
            }
        }

    @Test
    fun typing_a_new_query_immediately_invalidates_the_old_request_before_debounce() =
        runTest {
            val registry = testRegistry().apply { addOrUpdate(SavedServer("a", "http://one", "甲", "u", "u", "tok")) }
            val oldResponse = CompletableDeferred<Unit>()
            val history = SearchHistory(MapSettings())
            val repo =
                testRepo(dispatcher) { request ->
                    if (request.url.encodedPath.endsWith("/Items")) {
                        val query = request.url.parameters["SearchTerm"].orEmpty()
                        if (query == "old") oldResponse.await()
                        json("""{"Items":[{"Id":"$query","Name":"$query","Type":"Movie"}]}""")
                    } else {
                        json("""{"Items":[]}""")
                    }
                }
            val store = SearchStoreFactory(DefaultStoreFactory(), repo, registry, history).create()
            try {
                store.accept(SearchIntent.QueryChanged("old"))
                store.accept(SearchIntent.Submit)
                runCurrent()
                store.accept(SearchIntent.QueryChanged("new"))
                oldResponse.complete(Unit)
                runCurrent()
                assertTrue(history.load().isEmpty(), "An invalidated query must not record a success during debounce")
                advanceUntilIdle()
                assertEquals(listOf("new"), store.state.items.map { it.id })
                assertEquals(listOf("new"), history.load())
            } finally {
                oldResponse.complete(Unit)
                store.dispose()
            }
        }

    @Test
    fun changing_a_filter_for_the_same_words_does_not_append_the_previous_page() =
        runTest {
            val registry = testRegistry().apply { addOrUpdate(SavedServer("a", "http://one", "甲", "u", "u", "tok")) }
            val pageResponse = CompletableDeferred<Unit>()
            val repo =
                testRepo(dispatcher) { request ->
                    if (!request.url.encodedPath.endsWith("/Items")) return@testRepo json("""{"Items":[]}""")
                    val paged = request.url.parameters["StartIndex"] == "1"
                    if (paged) pageResponse.await()
                    val series = request.url.parameters["IncludeItemTypes"] == "Series"
                    val id =
                        if (series) {
                            "series"
                        } else if (paged) {
                            "stale"
                        } else {
                            "movie"
                        }
                    val type = if (series) "Series" else "Movie"
                    json("""{"Items":[{"Id":"$id","Name":"Title","Type":"$type"}],"TotalRecordCount":2}""")
                }
            val store = SearchStoreFactory(DefaultStoreFactory(), repo, registry).create()
            try {
                store.accept(SearchIntent.QueryChanged("Title"))
                store.accept(SearchIntent.Submit)
                advanceUntilIdle()
                store.accept(SearchIntent.LoadMore("a"))
                runCurrent()
                store.accept(SearchIntent.SetType(SearchType.Series))
                advanceUntilIdle()
                pageResponse.complete(Unit)
                runCurrent()
                assertEquals(
                    listOf("series"),
                    store.state.groups
                        .single()
                        .items
                        .map { it.id },
                )
                assertNull(
                    store.state.groups
                        .single()
                        .loadMoreError,
                )
            } finally {
                pageResponse.complete(Unit)
                store.dispose()
            }
        }

    @Test
    fun saved_rule_searches_without_keywords_and_paginates_on_the_selected_server() =
        runTest {
            val registry =
                testRegistry().apply {
                    addOrUpdate(SavedServer("a", "http://one", "甲", "u", "u", "tok"))
                    addOrUpdate(SavedServer("b", "http://two", "乙", "u", "u", "tok"))
                }
            val offsets = mutableListOf<Int>()
            val repo =
                testRepo(dispatcher) { request ->
                    assertEquals("one", request.url.host)
                    if (request.url.encodedPath.endsWith("/Items")) {
                        assertEquals("", request.url.parameters["SearchTerm"])
                        assertEquals("false", request.url.parameters["IsPlayed"])
                        assertEquals("Movie", request.url.parameters["IncludeItemTypes"])
                        assertEquals("DateCreated", request.url.parameters["SortBy"])
                        val offset = request.url.parameters["StartIndex"]?.toInt() ?: 0
                        offsets += offset
                        json("""{"Items":[{"Id":"m$offset","Name":"Movie","Type":"Movie"}],"TotalRecordCount":2}""")
                    } else {
                        json("""{"Items":[]}""")
                    }
                }
            val store = SearchStoreFactory(DefaultStoreFactory(), repo, registry).create()
            try {
                store.accept(
                    SearchIntent.ApplyPlaylist(
                        com.yfuse.core.data
                            .SmartPlaylist("未看", serverId = "a", type = "Movie", watchStatus = "Unplayed"),
                    ),
                )
                advanceUntilIdle()
                assertTrue(store.state.hasSearched)
                assertEquals(1, store.state.items.size)
                store.accept(SearchIntent.LoadMore("a"))
                advanceUntilIdle()
                assertEquals(listOf(0, 1), offsets)
                assertEquals(
                    2,
                    store.state.groups
                        .single()
                        .items.size,
                )
            } finally {
                store.dispose()
            }
        }

    @Test
    fun submit_searches_default_server_and_exposes_results() =
        runTest {
            val registry = testRegistry()
            registry.addOrUpdate(
                SavedServer("id1", "http://host:8096", "我的服务器", "u1", "zhuiyun", "tok"),
            )
            val repo =
                testRepo(dispatcher) { request ->
                    // 筛选's 媒体库 and 风格 for the only server load alongside, with no word.
                    if (request.url.encodedPath.endsWith("/Views") || request.url.encodedPath.endsWith("/Genres")) {
                        return@testRepo json("""{"Items":[]}""")
                    }
                    assertEquals("沙丘", request.url.parameters["SearchTerm"])
                    json(
                        """{"Items":[{"Id":"m1","Name":"沙丘2","Type":"Movie","ProductionYear":2024,""" +
                            """"ImageTags":{"Primary":"poster"}}]}""",
                    )
                }
            val store = SearchStoreFactory(DefaultStoreFactory(), repo, registry).create()

            store.accept(SearchIntent.QueryChanged("  沙丘  "))
            store.accept(SearchIntent.Submit)

            val state = store.states.first { it.hasSearched && !it.loading }
            assertEquals("沙丘", state.searchedQuery)
            assertEquals(1, state.items.size)
            assertEquals("沙丘2", state.items.first().title)
            assertEquals(null, state.error)
            store.dispose()
        }

    @Test
    fun submit_without_server_shows_actionable_error() =
        runTest {
            val store =
                SearchStoreFactory(
                    DefaultStoreFactory(),
                    testRepo(dispatcher) { json("""{"Items":[]}""") },
                    testRegistry(),
                ).create()

            store.accept(SearchIntent.QueryChanged("沙丘"))
            store.accept(SearchIntent.Submit)

            val state = store.states.first { it.hasSearched && it.error != null }
            assertTrue(state.error!!.contains("到「服务器」添加"))
            assertTrue(state.items.isEmpty())
            store.dispose()
        }

    @Test
    fun smart_source_groups_provider_copies_and_switch_disables_aggregation() =
        runTest {
            val registry =
                testRegistry().apply {
                    addOrUpdate(SavedServer("id1", "http://one:8096", "甲", "u1", "user", "tok"))
                    addOrUpdate(SavedServer("id2", "http://two:8096", "乙", "u2", "user", "tok"))
                }
            val preferences = PlaybackPreferences(MapSettings())
            val repo =
                testRepo(dispatcher) { request ->
                    if (request.url.encodedPath.endsWith("/Persons")) {
                        return@testRepo json("""{"Items":[]}""")
                    }
                    val itemId = if (request.url.host == "one") "m1" else "m2"
                    json(
                        """{"Items":[{"Id":"$itemId","Name":"黑客帝国","Type":"Movie",""" +
                            """"ProductionYear":1999,"ProviderIds":{"Tmdb":"603"}}]}""",
                    )
                }

            suspend fun search(): SearchState {
                val store =
                    SearchStoreFactory(
                        DefaultStoreFactory(),
                        repo,
                        registry,
                        playbackPreferences = preferences,
                    ).create()
                store.accept(SearchIntent.QueryChanged("黑客帝国"))
                store.accept(SearchIntent.Submit)
                return store.states
                    .first { it.hasSearched && !it.loading }
                    .also { store.dispose() }
            }

            val aggregated = search()
            assertTrue(aggregated.mergesServers)
            assertEquals(1, aggregated.aggregated.size)
            assertEquals(
                2,
                aggregated.aggregated
                    .single()
                    .copies.size,
            )

            preferences.setSmartCrossServerSource(false)
            val grouped = search()
            assertTrue(grouped.aggregated.isEmpty())
            assertFalse(grouped.mergesServers)
        }

    @Test
    fun fast_server_results_are_visible_while_a_slow_server_is_still_loading() =
        runTest {
            val slowServerRelease = CompletableDeferred<Unit>()
            val registry =
                testRegistry().apply {
                    addOrUpdate(SavedServer("slow", "http://slow:8096", "慢服务器", "u1", "user", "tok"))
                    addOrUpdate(SavedServer("fast", "http://fast:8096", "快服务器", "u2", "user", "tok"))
                }
            val repo =
                testRepo(dispatcher) { request ->
                    if (request.url.host == "slow") slowServerRelease.await()
                    json(
                        """{"Items":[{"Id":"${request.url.host}","Name":"沙丘","Type":"Movie"}]}""",
                    )
                }
            val store = SearchStoreFactory(DefaultStoreFactory(), repo, registry).create()

            store.accept(SearchIntent.QueryChanged("沙丘"))
            store.accept(SearchIntent.Submit)

            val partial = store.states.first { it.loading && it.groups.any { group -> group.serverId == "fast" } }
            assertEquals(listOf("fast"), partial.groups.map { it.serverId })
            assertEquals("沙丘", partial.items.single().title)

            slowServerRelease.complete(Unit)
            val complete = store.states.first { it.hasSearched && !it.loading }
            assertEquals(listOf("slow", "fast"), complete.groups.map { it.serverId })
            store.dispose()
        }

    @Test
    fun type_filter_narrows_the_groups_and_the_heading_count() {
        val state =
            SearchState(
                groups =
                    listOf(
                        ServerSearchGroup(
                            serverId = "id1",
                            serverName = "甲",
                            items = listOf(mediaItem("m1", "Movie"), mediaItem("s1", "Series")),
                        ),
                        ServerSearchGroup(
                            serverId = "id2",
                            serverName = "乙",
                            items = listOf(mediaItem("s2", "Series")),
                        ),
                    ),
            )

        assertEquals(3, state.visibleCount)
        assertEquals(listOf(SearchType.All, SearchType.Movie, SearchType.Series), state.availableTypes)

        val movies = state.copy(type = SearchType.Movie)
        // 乙 held no movies, so it drops out entirely rather than showing an empty heading.
        assertEquals(listOf("甲"), movies.visibleGroups.map { it.serverName })
        assertEquals(1, movies.visibleCount)
    }

    @Test
    fun type_filter_is_not_offered_for_a_kind_nothing_matched() {
        val state =
            SearchState(
                groups =
                    listOf(
                        ServerSearchGroup("id1", "甲", items = listOf(mediaItem("m1", "Movie"))),
                    ),
            )

        assertEquals(listOf(SearchType.All, SearchType.Movie), state.availableTypes)
    }

    @Test
    fun a_new_query_resets_the_previous_type_filter() =
        runTest {
            val registry = testRegistry()
            registry.addOrUpdate(
                SavedServer("id1", "http://host:8096", "我的服务器", "u1", "zhuiyun", "tok"),
            )
            val store =
                SearchStoreFactory(
                    DefaultStoreFactory(),
                    testRepo(dispatcher) { json("""{"Items":[]}""") },
                    registry,
                ).create()
            store.accept(SearchIntent.SetType(SearchType.Movie))

            store.accept(SearchIntent.QueryChanged("沙丘"))
            store.accept(SearchIntent.Submit)

            val state = store.states.first { it.hasSearched && !it.loading }
            assertEquals(SearchType.All, state.type)
            store.dispose()
        }

    @Test
    fun a_failed_server_is_kept_in_coverage_but_not_the_result_stream() {
        val state =
            SearchState(
                groups =
                    listOf(
                        ServerSearchGroup("id1", "甲", items = listOf(mediaItem("m1", "Movie"))),
                        ServerSearchGroup("id2", "乙", error = "连接失败"),
                    ),
                type = SearchType.Movie,
            )

        assertEquals(listOf("甲"), state.visibleGroups.map { it.serverName })
        assertEquals(listOf("乙"), state.unavailableGroups.map { it.serverName })
        // The failed group contributes no titles, so it does not inflate the count.
        assertEquals(1, state.visibleCount)
    }

    @Test
    fun every_failed_server_keeps_actionable_per_server_context() =
        runTest {
            val registry = testRegistry()
            registry.addOrUpdate(
                SavedServer("id1", "http://host:8096", "我的服务器", "u1", "zhuiyun", "tok"),
            )
            val store =
                SearchStoreFactory(
                    DefaultStoreFactory(),
                    testRepo(dispatcher) { error("network unavailable") },
                    registry,
                ).create()

            store.accept(SearchIntent.QueryChanged("沙丘"))
            store.accept(SearchIntent.Submit)

            val state = store.states.first { it.hasSearched && !it.loading }
            assertEquals(null, state.error)
            assertEquals(listOf("我的服务器"), state.unavailableGroups.map { it.serverName })
            assertTrue(
                state.unavailableGroups
                    .single()
                    .error
                    .orEmpty()
                    .isNotBlank(),
            )
            store.dispose()
        }

    @Test
    fun loadingAnotherPageKeepsCopiesMergedAcrossServers() =
        runTest {
            val registry =
                testRegistry().apply {
                    addOrUpdate(SavedServer("id1", "http://one:8096", "甲", "u1", "user", "tok"))
                    addOrUpdate(SavedServer("id2", "http://two:8096", "乙", "u2", "user", "tok"))
                }
            val repo =
                testRepo(dispatcher) { request ->
                    if (!request.url.encodedPath.endsWith("/Items")) return@testRepo json("""{"Items":[]}""")
                    val next = request.url.parameters["StartIndex"] == "1"
                    val id =
                        if (next) {
                            "m3"
                        } else if (request.url.host == "one") {
                            "m1"
                        } else {
                            "m2"
                        }
                    val tmdb = if (next) "604" else "603"
                    val year = if (next) 2003 else 1999
                    json(
                        """{"Items":[{"Id":"$id","Name":"黑客帝国","Type":"Movie",""" +
                            """"ProductionYear":$year,"ProviderIds":{"Tmdb":"$tmdb"}}],"TotalRecordCount":2}""",
                    )
                }
            val store =
                SearchStoreFactory(
                    DefaultStoreFactory(),
                    repo,
                    registry,
                    playbackPreferences = PlaybackPreferences(MapSettings()),
                ).create()
            try {
                store.accept(SearchIntent.QueryChanged("黑客帝国"))
                store.accept(SearchIntent.Submit)
                val first = store.states.first { it.hasSearched && !it.loading }
                assertEquals(
                    2,
                    first.aggregated
                        .single()
                        .copies.size,
                )
                store.accept(SearchIntent.LoadMore("id1"))
                val loaded = store.states.first { it.groups.any { group -> group.items.size == 2 } }
                assertTrue(loaded.mergesServers)
                assertEquals(listOf(1, 2), loaded.aggregated.map { it.copies.size }.sorted())
            } finally {
                store.dispose()
            }
        }

    @Test
    fun load_more_appends_the_next_server_page_without_duplicates() =
        runTest {
            val registry = testRegistry()
            registry.addOrUpdate(
                SavedServer("id1", "http://host:8096", "我的服务器", "u1", "zhuiyun", "tok"),
            )
            val starts = mutableListOf<String?>()
            val repo =
                testRepo(dispatcher) { request ->
                    // Cast, and 筛选's 媒体库 and 风格 for the only server, are no page of titles.
                    if (!request.url.encodedPath.endsWith("/Items")) {
                        return@testRepo json("""{"Items":[]}""")
                    }
                    val start = request.url.parameters["StartIndex"]
                    starts += start
                    if (start == null) {
                        json(
                            """{"Items":[{"Id":"m1","Name":"沙丘","Type":"Movie"}],"TotalRecordCount":2}""",
                        )
                    } else {
                        assertEquals("1", start)
                        json(
                            """{"Items":[{"Id":"m1","Name":"沙丘","Type":"Movie"},{"Id":"m2","Name":"沙丘2","Type":"Movie"}],"TotalRecordCount":2}""",
                        )
                    }
                }
            val store = SearchStoreFactory(DefaultStoreFactory(), repo, registry).create()

            store.accept(SearchIntent.QueryChanged("沙丘"))
            store.accept(SearchIntent.Submit)
            store.states.first { it.hasSearched && !it.loading && it.groups.singleOrNull()?.canLoadMore == true }
            store.accept(SearchIntent.LoadMore("id1"))

            val loaded =
                store.states.first {
                    it.groups.singleOrNull()?.let { group -> !group.loadingMore && group.items.size == 2 } == true
                }
            assertEquals(
                listOf("m1", "m2"),
                loaded.groups
                    .single()
                    .items
                    .map { it.id },
            )
            assertEquals(listOf(null, "1"), starts)
            store.dispose()
        }

    @Test
    fun clear_resets_query_results_and_error() =
        runTest {
            val registry = testRegistry()
            registry.addOrUpdate(
                SavedServer("id1", "http://host:8096", "我的服务器", "u1", "zhuiyun", "tok"),
            )
            val store =
                SearchStoreFactory(
                    DefaultStoreFactory(),
                    testRepo(dispatcher) {
                        delay(10_000)
                        json("""{"Items":[]}""")
                    },
                    registry,
                ).create()

            store.accept(SearchIntent.QueryChanged("沙丘"))
            store.accept(SearchIntent.Submit)
            store.accept(SearchIntent.Clear)

            assertEquals(
                SearchState(
                    serverOptions = listOf(SearchOption("id1", "我的服务器")),
                ),
                store.state,
            )
            store.dispose()
        }

    @Test
    fun a_new_word_leaves_the_smart_playlist_and_every_filter_it_brought() =
        runTest {
            val searched = mutableListOf<Pair<String, String?>>()
            val store =
                SearchStoreFactory(DefaultStoreFactory(), recordingRepo(searched), twoServers()).create()
            try {
                store.accept(SearchIntent.ApplyPlaylist(narrowPlaylist()))
                advanceUntilIdle()
                assertEquals("未看科幻", store.state.playlistName)
                assertEquals(7, store.state.filterCount)
                searched.clear()

                store.accept(SearchIntent.QueryChanged("沙丘"))

                assertNull(store.state.playlistName)
                assertEquals(0, store.state.filterCount)
                store.accept(SearchIntent.Submit)
                advanceUntilIdle()
                // Both servers again, and neither is asked for the playlist's watch state.
                assertEquals(setOf("one" to null, "two" to null), searched.toSet())
            } finally {
                store.dispose()
            }
        }

    @Test
    fun clearing_the_search_drops_the_smart_playlist_filters() =
        runTest {
            val store =
                SearchStoreFactory(DefaultStoreFactory(), recordingRepo(mutableListOf()), twoServers()).create()
            try {
                store.accept(SearchIntent.ApplyPlaylist(narrowPlaylist(query = "沙丘")))
                advanceUntilIdle()

                store.accept(SearchIntent.Clear)

                assertNull(store.state.playlistName)
                assertEquals(0, store.state.filterCount)
                assertEquals("", store.state.query)
                assertFalse(store.state.hasSearched)
            } finally {
                store.dispose()
            }
        }

    @Test
    fun exiting_a_playlist_searches_its_words_everywhere_without_its_filters() =
        runTest {
            val searched = mutableListOf<Pair<String, String?>>()
            val store =
                SearchStoreFactory(DefaultStoreFactory(), recordingRepo(searched), twoServers()).create()
            try {
                store.accept(SearchIntent.ApplyPlaylist(narrowPlaylist(query = "沙丘")))
                advanceUntilIdle()
                searched.clear()

                store.accept(SearchIntent.ExitPlaylist)
                advanceUntilIdle()

                assertNull(store.state.playlistName)
                assertEquals(0, store.state.filterCount)
                assertEquals("沙丘", store.state.searchedQuery)
                assertEquals(setOf("one" to null, "two" to null), searched.toSet())
            } finally {
                store.dispose()
            }
        }

    @Test
    fun exiting_a_playlist_without_words_returns_to_the_start_page() =
        runTest {
            val store =
                SearchStoreFactory(DefaultStoreFactory(), recordingRepo(mutableListOf()), twoServers()).create()
            try {
                store.accept(SearchIntent.ApplyPlaylist(narrowPlaylist()))
                advanceUntilIdle()
                assertTrue(store.state.hasSearched)

                store.accept(SearchIntent.ExitPlaylist)
                advanceUntilIdle()

                assertFalse(store.state.hasSearched)
                assertEquals(0, store.state.filterCount)
                assertTrue(store.state.groups.isEmpty())
            } finally {
                store.dispose()
            }
        }

    @Test
    fun a_playlist_whose_server_was_removed_stops_blocking_the_next_search() =
        runTest {
            val store =
                SearchStoreFactory(DefaultStoreFactory(), recordingRepo(mutableListOf()), twoServers()).create()
            try {
                store.accept(SearchIntent.ApplyPlaylist(SmartPlaylist("旧片单", serverId = "gone")))
                advanceUntilIdle()
                // Servers exist; what is missing is the one the playlist named.
                assertTrue("片单" in store.state.error.orEmpty())
                assertEquals(SearchRecovery.ExitPlaylist, store.state.recovery(canManageServers = true))

                store.accept(SearchIntent.QueryChanged("沙丘"))
                store.accept(SearchIntent.Submit)
                advanceUntilIdle()

                assertNull(store.state.error)
                assertEquals(listOf("a", "b"), store.state.groups.map { it.serverId })
            } finally {
                store.dispose()
            }
        }

    @Test
    fun the_only_server_offers_its_libraries_and_genres_without_being_picked() =
        runTest {
            val log = ServerLog()
            val store = SearchStoreFactory(DefaultStoreFactory(), facetRepo(log), oneServer()).create()
            try {
                advanceUntilIdle()

                assertNull(store.state.serverId)
                assertEquals("a", store.state.facetServerId)
                assertEquals(listOf(SearchOption("lib", "电影")), store.state.libraryOptions)
                assertEquals(listOf("科幻", "动画"), store.state.genreOptions)

                store.accept(SearchIntent.SetLibrary("lib"))
                advanceUntilIdle()

                // 风格 narrows to the chosen library; the libraries themselves are not asked twice.
                assertEquals("lib", store.state.libraryId)
                assertEquals(listOf("科幻"), store.state.genreOptions)
                assertEquals(listOf(null, "lib"), log.genres)
                assertEquals(listOf("one"), log.libraries)
            } finally {
                store.dispose()
            }
        }

    @Test
    fun a_library_and_genre_on_the_only_server_narrow_its_search() =
        runTest {
            val log = ServerLog()
            val store = SearchStoreFactory(DefaultStoreFactory(), facetRepo(log), oneServer()).create()
            try {
                advanceUntilIdle()
                store.accept(SearchIntent.QueryChanged("沙丘"))
                store.accept(SearchIntent.Submit)
                advanceUntilIdle()

                store.accept(SearchIntent.SetLibrary("lib"))
                store.accept(SearchIntent.SetGenre("科幻"))
                advanceUntilIdle()

                assertNull(store.state.serverId)
                assertEquals(2, store.state.filterCount)
                val narrowed = log.titles.last()
                assertEquals("one", narrowed.host)
                assertEquals("lib", narrowed.parameters["ParentId"])
                assertEquals("科幻", narrowed.parameters["Genres"])
            } finally {
                store.dispose()
            }
        }

    @Test
    fun a_second_server_withdraws_the_libraries_until_one_is_picked() =
        runTest {
            val registry = oneServer()
            val store = SearchStoreFactory(DefaultStoreFactory(), facetRepo(ServerLog()), registry).create()
            try {
                advanceUntilIdle()
                store.accept(SearchIntent.SetLibrary("lib"))
                advanceUntilIdle()

                registry.addOrUpdate(SavedServer("b", "http://two", "乙", "u", "u", "tok"))
                advanceUntilIdle()

                // The library belonged to one server of two now, and nothing says which.
                assertNull(store.state.facetServerId)
                assertNull(store.state.libraryId)
                assertTrue(store.state.libraryOptions.isEmpty())
                assertTrue(store.state.genreOptions.isEmpty())

                store.accept(SearchIntent.SetServer("b"))
                advanceUntilIdle()

                assertEquals("b", store.state.facetServerId)
                assertEquals(listOf(SearchOption("lib", "电影")), store.state.libraryOptions)
            } finally {
                store.dispose()
            }
        }

    @Test
    fun clearing_filters_keeps_the_only_servers_libraries_on_offer() =
        runTest {
            val log = ServerLog()
            val store = SearchStoreFactory(DefaultStoreFactory(), facetRepo(log), oneServer()).create()
            try {
                advanceUntilIdle()
                store.accept(SearchIntent.SetLibrary("lib"))
                advanceUntilIdle()

                store.accept(SearchIntent.ClearFilters)

                // The panel stays open over this: 媒体库 must not blink out and back.
                assertNull(store.state.libraryId)
                assertEquals(listOf(SearchOption("lib", "电影")), store.state.libraryOptions)
                advanceUntilIdle()
                assertEquals(listOf("科幻", "动画"), store.state.genreOptions)
                assertEquals(listOf(null, "lib", null), log.genres)
                assertEquals(listOf("one"), log.libraries)
            } finally {
                store.dispose()
            }
        }

    @Test
    fun libraries_that_failed_to_load_are_asked_for_again() =
        runTest {
            val log = ServerLog().apply { librariesDown = true }
            val store = SearchStoreFactory(DefaultStoreFactory(), facetRepo(log), oneServer()).create()
            try {
                advanceUntilIdle()
                assertTrue(store.state.libraryOptions.isEmpty())

                log.librariesDown = false
                store.accept(SearchIntent.QueryChanged("沙丘"))
                store.accept(SearchIntent.Submit)
                advanceUntilIdle()

                assertEquals(listOf("one", "one"), log.libraries)
                assertEquals(listOf(SearchOption("lib", "电影")), store.state.libraryOptions)
            } finally {
                store.dispose()
            }
        }

    @Test
    fun a_new_word_keeps_what_the_filter_panel_holds() =
        runTest {
            val log = ServerLog()
            val store = SearchStoreFactory(DefaultStoreFactory(), facetRepo(log), twoServers()).create()
            try {
                store.accept(SearchIntent.QueryChanged("沙丘"))
                store.accept(SearchIntent.Submit)
                advanceUntilIdle()
                store.accept(SearchIntent.SetServer("b"))
                store.accept(SearchIntent.SetYear(2021))
                store.accept(SearchIntent.SetWatchStatus(SearchWatchStatus.Unplayed))
                store.accept(SearchIntent.SetSort(SearchSort.Rating))
                store.accept(SearchIntent.SetType(SearchType.Movie))
                advanceUntilIdle()
                log.titles.clear()

                store.accept(SearchIntent.QueryChanged("沙丘2"))
                store.accept(SearchIntent.Submit)
                advanceUntilIdle()

                assertEquals("b", store.state.serverId)
                assertEquals(2021, store.state.year)
                assertEquals(SearchWatchStatus.Unplayed, store.state.watchStatus)
                assertEquals(SearchSort.Rating, store.state.sort)
                // The type chips start over with the new results.
                assertEquals(SearchType.All, store.state.type)
                val refined = log.titles.single()
                assertEquals("two", refined.host)
                assertEquals("沙丘2", refined.parameters["SearchTerm"])
                assertEquals("2021", refined.parameters["ProductionYear"])
                assertEquals("false", refined.parameters["IsPlayed"])
            } finally {
                store.dispose()
            }
        }

    @Test
    fun clearing_the_words_keeps_what_the_filter_panel_holds() =
        runTest {
            val store = SearchStoreFactory(DefaultStoreFactory(), facetRepo(ServerLog()), twoServers()).create()
            try {
                store.accept(SearchIntent.QueryChanged("沙丘"))
                store.accept(SearchIntent.Submit)
                advanceUntilIdle()
                store.accept(SearchIntent.SetServer("b"))
                store.accept(SearchIntent.SetLibrary("lib"))
                store.accept(SearchIntent.SetYear(2021))
                advanceUntilIdle()

                store.accept(SearchIntent.Clear)

                assertEquals("", store.state.query)
                assertFalse(store.state.hasSearched)
                assertTrue(store.state.groups.isEmpty())
                // 筛选 still shows them, with the options to change them.
                assertEquals("b", store.state.serverId)
                assertEquals("lib", store.state.libraryId)
                assertEquals(2021, store.state.year)
                assertEquals(3, store.state.filterCount)
                assertEquals(listOf(SearchOption("lib", "电影")), store.state.libraryOptions)
            } finally {
                store.dispose()
            }
        }

    private fun oneServer() =
        testRegistry().apply {
            addOrUpdate(SavedServer("a", "http://one", "甲", "u", "u", "tok"))
        }

    private fun twoServers() =
        testRegistry().apply {
            addOrUpdate(SavedServer("a", "http://one", "甲", "u", "u", "tok"))
            addOrUpdate(SavedServer("b", "http://two", "乙", "u", "u", "tok"))
        }

    /** Every filter a saved rule can carry, so a leftover one shows in [SearchState.filterCount]. */
    private fun narrowPlaylist(query: String = "") =
        SmartPlaylist(
            name = "未看科幻",
            query = query,
            serverId = "a",
            libraryId = "lib",
            type = "Movie",
            year = 2020,
            genre = "科幻",
            watchStatus = "Unplayed",
            sort = "Rating",
        )

    /** Answers every call with nothing, recording the host and watch filter of each title search. */
    private fun recordingRepo(searched: MutableList<Pair<String, String?>>) =
        testRepo(dispatcher) { request ->
            if (request.url.encodedPath.endsWith("/Items")) {
                searched += request.url.host to request.url.parameters["IsPlayed"]
            }
            json("""{"Items":[]}""")
        }

    /** What a [facetRepo] was asked: the host of each 媒体库 request, the library of each 风格 one. */
    private class ServerLog {
        val libraries = mutableListOf<String>()
        val genres = mutableListOf<String?>()
        val titles = mutableListOf<Url>()
        var librariesDown = false
    }

    /**
     * Every server holds one library, 电影, and the genres 科幻 and 动画, only 科幻 within the
     * library; every title search finds 沙丘, so none falls back to shorter words.
     */
    private fun facetRepo(log: ServerLog) =
        testRepo(dispatcher) { request ->
            val path = request.url.encodedPath
            when {
                path.endsWith("/Views") -> {
                    log.libraries += request.url.host
                    if (log.librariesDown) error("服务器离线")
                    json("""{"Items":[{"Id":"lib","Name":"电影","CollectionType":"movies"}]}""")
                }
                path.endsWith("/Genres") -> {
                    val library = request.url.parameters["ParentId"]
                    log.genres += library
                    val genres =
                        if (library == null) {
                            """{"Id":"g1","Name":"科幻"},{"Id":"g2","Name":"动画"}"""
                        } else {
                            """{"Id":"g1","Name":"科幻"}"""
                        }
                    json("""{"Items":[$genres]}""")
                }
                path.endsWith("/Items") -> {
                    log.titles += request.url
                    json("""{"Items":[{"Id":"m1","Name":"沙丘","Type":"Movie"}],"TotalRecordCount":1}""")
                }
                else -> json("""{"Items":[]}""")
            }
        }

    private fun mediaItem(
        id: String,
        type: String,
    ) = MediaItem(
        id = id,
        title = id,
        subtitle = null,
        type = type,
        posterItemId = id,
        posterTag = null,
        backdropItemId = null,
        backdropTag = null,
        playedPercentage = null,
    )
}
