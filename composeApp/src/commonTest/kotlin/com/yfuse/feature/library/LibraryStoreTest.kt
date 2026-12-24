package com.yfuse.feature.library

import com.arkivanov.mvikotlin.extensions.coroutines.states
import com.arkivanov.mvikotlin.main.store.DefaultStoreFactory
import com.russhwolf.settings.MapSettings
import com.yfuse.core.data.FAVORITES_COLLECTION_ID
import com.yfuse.core.data.LibraryCache
import com.yfuse.core.data.WATCH_LATER_COLLECTION_ID
import com.yfuse.core.model.HomeContent
import com.yfuse.core.model.HomeRow
import com.yfuse.core.model.LibraryCounts
import com.yfuse.core.model.MediaItem
import com.yfuse.core.model.SavedServer
import com.yfuse.feature.homeRoutes
import com.yfuse.feature.json
import com.yfuse.feature.testRegistry
import com.yfuse.feature.testRepo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LibraryStoreTest {
    @Test
    fun switchingProfilesOnTheSameServerReplacesCachedContentEvenWhenOffline() =
        runTest {
            val registry =
                testRegistry().apply {
                    addOrUpdate(SavedServer("one", "http://one", "One", "u", "User", "token"))
                }
            val cache = LibraryCache(MapSettings())
            val profile = kotlinx.coroutines.flow.MutableStateFlow("parent")
            cache.scopedTo("parent").write("one", content("parent", 2), 123L, "u")
            cache.scopedTo("child").write("one", content("child", 1), 456L, "u")
            val dispatcher = UnconfinedTestDispatcher(testScheduler)
            val store =
                LibraryStoreFactory(
                    DefaultStoreFactory(),
                    testRepo(dispatcher) { throw IOException("Offline") },
                    registry,
                    cache,
                    mainContext = dispatcher,
                    workContext = dispatcher,
                    profileNamespace = profile,
                ).create()
            try {
                advanceUntilIdle()
                assertEquals(
                    "parent",
                    store.state.content.featured
                        .single()
                        .id,
                )
                profile.value = "child"
                advanceUntilIdle()
                assertEquals(
                    "child",
                    store.state.content.featured
                        .single()
                        .id,
                )
                assertEquals(456L, store.state.updatedAtEpochMs)
                profile.value = "another"
                advanceUntilIdle()
                assertTrue(store.state.content.isEmpty)
            } finally {
                store.dispose()
            }
        }

    @Test
    fun unavailable_cache_storage_does_not_block_live_library() =
        runTest {
            val registry =
                testRegistry().apply {
                    addOrUpdate(
                        SavedServer("one", "http://one", "One", "u", "User", "token"),
                    )
                }
            val store =
                LibraryStoreFactory(
                    DefaultStoreFactory(),
                    testRepo(dispatcher = UnconfinedTestDispatcher(testScheduler)) { homeRoutes(it) },
                    registry,
                    LibraryCache(MapSettings(), storage = { error("cache unavailable") }),
                    mainContext = UnconfinedTestDispatcher(testScheduler),
                    workContext = UnconfinedTestDispatcher(testScheduler),
                ).create()
            try {
                advanceUntilIdle()
                assertEquals(LibraryContentSource.Live, store.state.contentSource)
                assertTrue(!store.state.content.isEmpty)
            } finally {
                store.dispose()
            }
        }

    @Test
    fun slow_counts_do_not_hide_previews_and_switching_server_replaces_progress() =
        runTest {
            val registry =
                testRegistry().apply {
                    addOrUpdate(SavedServer("old", "http://old:8096", "旧服务器", "u1", "user", "one"))
                    addOrUpdate(SavedServer("new", "http://new:8096", "新服务器", "u1", "user", "two"))
                }
            val store =
                LibraryStoreFactory(
                    DefaultStoreFactory(),
                    testRepo(dispatcher = UnconfinedTestDispatcher(testScheduler)) { request ->
                        if (request.url.host == "old" &&
                            request.url.encodedPath.endsWith("/Counts")
                        ) {
                            awaitCancellation()
                        }
                        homeRoutes(request, movieCount = if (request.url.host == "old") 1 else 99)
                    },
                    registry,
                    LibraryCache(MapSettings()),
                    mainContext = UnconfinedTestDispatcher(testScheduler),
                    workContext = UnconfinedTestDispatcher(testScheduler),
                ).create()
            try {
                runCurrent()
                assertTrue(store.state.loading)
                assertTrue(
                    store.state.content.rows
                        .any { it.libraryId == "lib1" && it.items.isNotEmpty() },
                )
                registry.setDefault("new")
                advanceUntilIdle()
                assertEquals("new", store.state.currentServer?.id)
                assertEquals(
                    99,
                    store.state.content.counts
                        ?.movieCount,
                )
                assertTrue(!store.state.loading)
            } finally {
                store.dispose()
            }
        }

    @Test
    fun loads_home_content_for_default_server() =
        runTest {
            val registry = testRegistry()
            registry.addOrUpdate(SavedServer("id1", "http://host:8096", "我的服务器", "u1", "zhuiyun", "tok"))
            val store =
                LibraryStoreFactory(
                    DefaultStoreFactory(),
                    testRepo(dispatcher = UnconfinedTestDispatcher(testScheduler)) { homeRoutes(it) },
                    registry,
                    LibraryCache(MapSettings()),
                    nowEpochMs = { 1_700_000_000_000L },
                    mainContext = UnconfinedTestDispatcher(testScheduler),
                    workContext = UnconfinedTestDispatcher(testScheduler),
                ).create()

            val s = store.states.first { !it.loading && !it.content.isEmpty }
            assertEquals("我的服务器", s.currentServer?.serverName)
            assertTrue(s.content.resume.isEmpty())
            assertTrue(s.content.rows.isNotEmpty())
            assertEquals(42, s.content.counts?.movieCount)
            assertEquals(7, s.content.counts?.seriesCount)
            assertEquals(LibraryContentSource.Live, s.contentSource)
            assertEquals(1_700_000_000_000L, s.updatedAtEpochMs)
            store.dispose()
            advanceUntilIdle()
        }

    @Test
    fun no_server_shows_empty() =
        runTest {
            val store =
                LibraryStoreFactory(
                    DefaultStoreFactory(),
                    testRepo(dispatcher = UnconfinedTestDispatcher(testScheduler)) { json("{}") },
                    testRegistry(),
                    LibraryCache(MapSettings()),
                    mainContext = UnconfinedTestDispatcher(testScheduler),
                    workContext = UnconfinedTestDispatcher(testScheduler),
                ).create()
            val s = store.states.first()
            assertEquals(null, s.currentServer)
            assertTrue(s.content.isEmpty)
            store.dispose()
            advanceUntilIdle()
        }

    @Test
    fun a_play_history_change_is_written_only_once_its_undo_has_gone() =
        runTest {
            val server = SavedServer("one", "http://one", "One", "u", "User", "token")
            val registry = testRegistry().apply { addOrUpdate(server) }
            val first = historyItem("e1")
            val second = historyItem("e2")
            val cache =
                LibraryCache(MapSettings()).apply {
                    write(server.id, HomeContent(resume = listOf(first, second)), updatedAtEpochMs = 1L)
                }
            val forgotten = mutableListOf<String>()
            val marked = mutableListOf<String>()
            val store =
                LibraryStoreFactory(
                    DefaultStoreFactory(),
                    // The live load never answers, so the cached 播放记录 stays on the page.
                    testRepo(dispatcher = UnconfinedTestDispatcher(testScheduler)) { awaitCancellation() },
                    registry,
                    cache,
                    mainContext = UnconfinedTestDispatcher(testScheduler),
                    workContext = UnconfinedTestDispatcher(testScheduler),
                    forgetHistory = { _, itemId -> forgotten += itemId },
                    playedWriter = { _, item, value ->
                        marked += "${item.id}:$value"
                        Result.success(Unit)
                    },
                ).create()
            try {
                runCurrent()
                assertEquals(listOf("e1", "e2"), store.state.historyIds())

                store.accept(LibraryIntent.HideFromHistory(first, watched = true))
                assertEquals(listOf("e2"), store.state.historyIds())
                assertEquals("e1", store.state.historyUndoKey)
                assertTrue(marked.isEmpty())

                // 撤销: back where it was, and the place it was stopped at was never touched.
                store.accept(LibraryIntent.UndoHistoryChange("e1"))
                assertEquals(listOf("e1", "e2"), store.state.historyIds())
                assertEquals(null, store.state.historyUndoKey)
                assertTrue(marked.isEmpty())

                // A second change sends the first on its way; the toast leaving sends the second.
                store.accept(LibraryIntent.HideFromHistory(first, watched = true))
                store.accept(LibraryIntent.HideFromHistory(second, watched = false))
                runCurrent()
                assertEquals(listOf("e1:true"), marked)
                assertTrue(forgotten.isEmpty())
                store.accept(LibraryIntent.DismissMessage)
                assertEquals(listOf("e2"), forgotten)
                assertTrue(store.state.historyIds().isEmpty())
                assertEquals(null, store.state.actionMessage)
            } finally {
                store.dispose()
            }
        }

    private fun LibraryState.historyIds(): List<String> = content.resume.map { it.id }

    private fun historyItem(id: String): MediaItem =
        MediaItem(
            id = id,
            title = "某剧 $id",
            subtitle = null,
            type = "Episode",
            posterItemId = id,
            posterTag = null,
            backdropItemId = null,
            backdropTag = null,
            playedPercentage = 30.0,
            resumePositionTicks = 600_000_000L,
        )

    @Test
    fun personal_categories_are_not_repeated_as_library_shelves() {
        val item = content("m1", movieCount = 1).featured.single()
        val shelves =
            listOf(
                HomeRow(FAVORITES_COLLECTION_ID, "我的收藏", listOf(item)),
                HomeRow(WATCH_LATER_COLLECTION_ID, "稍后观看", listOf(item)),
                HomeRow("movies", "电影", listOf(item)),
                HomeRow("movies", "电影（重复）", listOf(item)),
                HomeRow("unavailable", "暂不可用的库", emptyList(), loadFailed = true),
                HomeRow("empty", "空库", emptyList()),
            ).libraryShelfRows()

        assertEquals(listOf("movies", "unavailable"), shelves.map { it.libraryId })
    }

    @Test
    fun stale_server_response_cannot_replace_the_new_server_home() =
        runTest {
            val oldRequestStarted = CompletableDeferred<Unit>()
            val releaseOldRequest = CompletableDeferred<Unit>()
            val oldRequestSettled = CompletableDeferred<Unit>()
            val registry =
                testRegistry().apply {
                    addOrUpdate(SavedServer("old", "http://old:8096", "旧服务器", "u1", "user", "old-token"))
                    addOrUpdate(SavedServer("new", "http://new:8096", "新服务器", "u1", "user", "new-token"))
                }
            val store =
                LibraryStoreFactory(
                    DefaultStoreFactory(),
                    testRepo(dispatcher = UnconfinedTestDispatcher(testScheduler)) { request ->
                        val oldServer = request.url.host == "old"
                        if (oldServer && request.url.encodedPath.endsWith("/Views")) {
                            oldRequestStarted.complete(Unit)
                            try {
                                releaseOldRequest.await()
                            } catch (cancelled: CancellationException) {
                                oldRequestSettled.complete(Unit)
                                throw cancelled
                            }
                        }
                        homeRoutes(
                            request,
                            movieCount = if (oldServer) 1 else 99,
                            seriesCount = if (oldServer) 2 else 88,
                        ).also {
                            if (oldServer && request.url.encodedPath.endsWith("/Items/Latest")) {
                                oldRequestSettled.complete(Unit)
                            }
                        }
                    },
                    registry,
                    LibraryCache(MapSettings()),
                    mainContext = UnconfinedTestDispatcher(testScheduler),
                    workContext = UnconfinedTestDispatcher(testScheduler),
                ).create()

            oldRequestStarted.await()
            registry.setDefault("new")
            store.states.first {
                it.currentServer?.id == "new" && !it.loading && !it.content.isEmpty
            }

            releaseOldRequest.complete(Unit)
            oldRequestSettled.await()
            advanceUntilIdle()

            assertEquals("new", store.state.currentServer?.id)
            assertEquals(null, store.state.error)
            assertEquals(
                99,
                store.state.content.counts
                    ?.movieCount,
            )
            assertEquals(
                88,
                store.state.content.counts
                    ?.seriesCount,
            )
            assertTrue(
                store.state.content.rows
                    .isNotEmpty(),
            )
            store.dispose()
            advanceUntilIdle()
        }

    @Test
    fun token_rotation_with_the_same_server_id_reloads_the_home() =
        runTest {
            val oldRequestStarted = CompletableDeferred<Unit>()
            val releaseOldRequest = CompletableDeferred<Unit>()
            val oldRequestSettled = CompletableDeferred<Unit>()
            val registry =
                testRegistry().apply {
                    addOrUpdate(
                        SavedServer(
                            "same",
                            "http://same:8096",
                            "服务器",
                            "u1",
                            "user",
                            "old-token",
                        ),
                    )
                }
            val store =
                LibraryStoreFactory(
                    DefaultStoreFactory(),
                    testRepo(dispatcher = UnconfinedTestDispatcher(testScheduler)) { request ->
                        val oldToken = request.headers["X-Emby-Token"] == "old-token"
                        if (oldToken && request.url.encodedPath.endsWith("/Views")) {
                            oldRequestStarted.complete(Unit)
                            try {
                                releaseOldRequest.await()
                            } catch (cancelled: CancellationException) {
                                oldRequestSettled.complete(Unit)
                                throw cancelled
                            }
                        }
                        homeRoutes(
                            request,
                            movieCount = if (oldToken) 1 else 99,
                            seriesCount = if (oldToken) 2 else 88,
                        )
                    },
                    registry,
                    LibraryCache(MapSettings()),
                    mainContext = UnconfinedTestDispatcher(testScheduler),
                    workContext = UnconfinedTestDispatcher(testScheduler),
                ).create()

            oldRequestStarted.await()
            assertTrue(
                registry.replace(
                    "same",
                    SavedServer(
                        "same",
                        "http://same:8096",
                        "服务器",
                        "u1",
                        "user",
                        "new-token",
                    ),
                ),
            )
            val refreshed =
                store.states.first {
                    !it.loading && it.content.counts?.movieCount == 99
                }

            releaseOldRequest.complete(Unit)
            oldRequestSettled.await()
            advanceUntilIdle()

            assertEquals("new-token", refreshed.currentServer?.accessToken)
            assertEquals(
                99,
                store.state.content.counts
                    ?.movieCount,
            )
            assertEquals(null, store.state.error)
            store.dispose()
            advanceUntilIdle()
        }

    @Test
    fun token_rotation_does_not_replace_fresh_memory_with_an_old_cache_snapshot() =
        runTest {
            val newRequestStarted = CompletableDeferred<Unit>()
            val releaseNewRequest = CompletableDeferred<Unit>()
            val registry =
                testRegistry().apply {
                    addOrUpdate(
                        SavedServer(
                            "same",
                            "http://same:8096",
                            "服务器",
                            "u1",
                            "user",
                            "old-token",
                        ),
                    )
                }
            val cache = LibraryCache(MapSettings())
            val store =
                LibraryStoreFactory(
                    DefaultStoreFactory(),
                    testRepo(dispatcher = UnconfinedTestDispatcher(testScheduler)) { request ->
                        val newToken = request.headers["X-Emby-Token"] == "new-token"
                        if (newToken && request.url.encodedPath.endsWith("/Views")) {
                            newRequestStarted.complete(Unit)
                            releaseNewRequest.await()
                        }
                        homeRoutes(
                            request,
                            movieCount = if (newToken) 88 else 99,
                            seriesCount = if (newToken) 77 else 66,
                        )
                    },
                    registry,
                    cache,
                    mainContext = UnconfinedTestDispatcher(testScheduler),
                    workContext = UnconfinedTestDispatcher(testScheduler),
                ).create()

            store.states.first { !it.loading && it.content.counts?.movieCount == 99 }
            cache.write(
                "same",
                store.state.content.copy(
                    counts =
                        store.state.content.counts
                            ?.copy(movieCount = 1),
                ),
                updatedAtEpochMs = 1_600_000_000_000L,
            )

            assertTrue(
                registry.replace(
                    "same",
                    SavedServer(
                        "same",
                        "http://same:8096",
                        "服务器",
                        "u1",
                        "user",
                        "new-token",
                    ),
                ),
            )
            newRequestStarted.await()

            assertTrue(store.state.loading)
            assertEquals(
                99,
                store.state.content.counts
                    ?.movieCount,
            )

            releaseNewRequest.complete(Unit)
            val refreshed =
                store.states.first {
                    !it.loading && it.content.counts?.movieCount == 88
                }
            assertEquals("new-token", refreshed.currentServer?.accessToken)
            assertEquals(LibraryContentSource.Live, refreshed.contentSource)
            store.dispose()
            advanceUntilIdle()
        }

    @Test
    fun cachedColdStartBecomesLiveAndAdvancesTimestamp() =
        runTest {
            val requestStarted = CompletableDeferred<Unit>()
            val releaseRequest = CompletableDeferred<Unit>()
            val oldUpdatedAt = 1_600_000_000_000L
            val liveUpdatedAt = 1_700_000_000_000L
            val server = SavedServer("id1", "http://host:8096", "服务器", "u1", "user", "token")
            val registry = testRegistry().apply { addOrUpdate(server) }
            val cache =
                LibraryCache(MapSettings()).apply {
                    write(server.id, content("cached", movieCount = 1), oldUpdatedAt)
                }
            val store =
                LibraryStoreFactory(
                    DefaultStoreFactory(),
                    testRepo(dispatcher = UnconfinedTestDispatcher(testScheduler)) { request ->
                        if (request.url.encodedPath.endsWith("/Views")) {
                            requestStarted.complete(Unit)
                            releaseRequest.await()
                        }
                        homeRoutes(request, movieCount = 42, seriesCount = 7)
                    },
                    registry,
                    cache,
                    nowEpochMs = { liveUpdatedAt },
                    mainContext = UnconfinedTestDispatcher(testScheduler),
                    workContext = UnconfinedTestDispatcher(testScheduler),
                ).create()

            requestStarted.await()
            assertEquals(LibraryContentSource.Cached, store.state.contentSource)
            assertEquals(
                "cached",
                store.state.content.featured
                    .single()
                    .id,
            )
            assertEquals(oldUpdatedAt, store.state.updatedAtEpochMs)
            assertTrue(store.state.loading)

            releaseRequest.complete(Unit)
            val live = store.states.first { !it.loading && it.contentSource == LibraryContentSource.Live }
            assertEquals(42, live.content.counts?.movieCount)
            assertEquals(liveUpdatedAt, live.updatedAtEpochMs)
            assertEquals(liveUpdatedAt, cache.readSnapshot(server.id)?.updatedAtEpochMs)
            store.dispose()
            advanceUntilIdle()
        }

    @Test
    fun cachedFailureKeepsContentAndMarksItOffline() =
        runTest {
            val updatedAt = 1_600_000_000_000L
            val server = SavedServer("id1", "http://offline:8096", "服务器", "u1", "user", "token")
            val registry = testRegistry().apply { addOrUpdate(server) }
            val cache =
                LibraryCache(MapSettings()).apply {
                    write(server.id, content("cached", movieCount = 3), updatedAt)
                }
            val store =
                LibraryStoreFactory(
                    DefaultStoreFactory(),
                    testRepo(dispatcher = UnconfinedTestDispatcher(testScheduler)) { throw IOException("offline") },
                    registry,
                    cache,
                    mainContext = UnconfinedTestDispatcher(testScheduler),
                    workContext = UnconfinedTestDispatcher(testScheduler),
                ).create()

            val failed = store.states.first { !it.loading && it.error != null }

            assertEquals(LibraryContentSource.Cached, failed.contentSource)
            assertEquals(
                "cached",
                failed.content.featured
                    .single()
                    .id,
            )
            assertEquals(3, failed.content.counts?.movieCount)
            assertEquals(updatedAt, failed.updatedAtEpochMs)
            store.dispose()
            advanceUntilIdle()
        }

    @Test
    fun carousel_interleaves_libraries_rotates_on_pull_and_keeps_history_after_reopening() =
        runTest {
            val server = SavedServer("id1", "http://offline:8096", "服务器", "u1", "user", "token")
            val registry = testRegistry().apply { addOrUpdate(server) }
            val settings = MapSettings()

            fun item(
                id: String,
                art: String? = "backdrop",
            ) = content(id, movieCount = 1).featured.single().copy(backdropTag = art)
            val a = listOf(item("missing", art = null)) + (1..16).map { item("a$it") }
            val b = listOf(item("a1")) + (1..16).map { item("b$it") }
            LibraryCache(settings).write(
                server.id,
                HomeContent(
                    resume = listOf(item("resume")),
                    rows = listOf(HomeRow("a", "影视库 A", a), HomeRow("b", "影视库 B", b)),
                ),
                updatedAtEpochMs = 1_600_000_000_000L,
                userId = server.userId,
            )
            var date = "2026-11-26"

            fun createStore() =
                LibraryStoreFactory(
                    DefaultStoreFactory(),
                    testRepo(dispatcher = UnconfinedTestDispatcher(testScheduler)) { throw IOException("offline") },
                    registry,
                    LibraryCache(settings),
                    mainContext = UnconfinedTestDispatcher(testScheduler),
                    workContext = UnconfinedTestDispatcher(testScheduler),
                    currentDate = { date },
                ).create()

            val first: List<String>
            val second: List<String>
            val store = createStore()
            try {
                advanceUntilIdle()
                first = store.state.featuredSlides.map(MediaItem::id)
                assertEquals(listOf("a1", "a2", "b1", "a3", "b2", "a4", "b3", "a5"), first)
                store.accept(LibraryIntent.Resume)
                assertTrue(!store.state.refreshing && !store.state.loading)
                advanceUntilIdle()
                assertEquals(first, store.state.featuredSlides.map(MediaItem::id))
                store.accept(LibraryIntent.Retry)
                advanceUntilIdle()
                assertEquals(first, store.state.featuredSlides.map(MediaItem::id))
                store.accept(LibraryIntent.Refresh)
                advanceUntilIdle()
                second = store.state.featuredSlides.map(MediaItem::id)
                assertEquals(8, second.size)
                assertTrue(first.intersect(second.toSet()).isEmpty())
            } finally {
                store.dispose()
            }

            val reopened = createStore()
            try {
                advanceUntilIdle()
                assertEquals(second, reopened.state.featuredSlides.map(MediaItem::id))
                assertNull(LibraryCache(settings).readCarousel(server.copy(userId = "other")))
                date = "2026-11-27"
                reopened.accept(LibraryIntent.CheckFeaturedDate)
                val third = reopened.state.featuredSlides.map(MediaItem::id)
                assertEquals(8, third.size)
                assertTrue((first + second).intersect(third.toSet()).isEmpty())
                reopened.accept(LibraryIntent.CheckFeaturedDate)
                assertEquals(third, reopened.state.featuredSlides.map(MediaItem::id))
            } finally {
                reopened.dispose()
            }
        }

    @Test
    fun serverSwitchUsesOnlyTheSelectedServersCacheAndFreshness() =
        runTest {
            val first = SavedServer("first", "http://first:8096", "一号", "u1", "user", "one")
            val second = SavedServer("second", "http://second:8096", "二号", "u2", "user", "two")
            val registry =
                testRegistry().apply {
                    addOrUpdate(first)
                    addOrUpdate(second)
                }
            val cache =
                LibraryCache(MapSettings()).apply {
                    write(first.id, content("first-cache", movieCount = 1), 1_600_000_000_001L)
                    write(second.id, content("second-cache", movieCount = 2), 1_600_000_000_002L)
                }
            val store =
                LibraryStoreFactory(
                    DefaultStoreFactory(),
                    testRepo(dispatcher = UnconfinedTestDispatcher(testScheduler)) { throw IOException("offline") },
                    registry,
                    cache,
                    mainContext = UnconfinedTestDispatcher(testScheduler),
                    workContext = UnconfinedTestDispatcher(testScheduler),
                ).create()

            store.states.first { it.currentServer?.id == first.id && !it.loading && it.error != null }
            registry.setDefault(second.id)
            val switched =
                store.states.first {
                    it.currentServer?.id == second.id && !it.loading && it.error != null
                }

            assertEquals(LibraryContentSource.Cached, switched.contentSource)
            assertEquals(
                "second-cache",
                switched.content.featured
                    .single()
                    .id,
            )
            assertEquals(2, switched.content.counts?.movieCount)
            assertEquals(1_600_000_000_002L, switched.updatedAtEpochMs)
            store.dispose()
            advanceUntilIdle()
        }

    /**
     * [libraryLoadLeftForegroundSince] backs `load_completed`'s `appBackgrounded` attribute. A
     * frozen background process can make a load "take" 92 s (see the 1.0.83 diagnostics) that
     * was mostly a frozen gap starting and ending in the foreground - only a transition
     * timestamp, not the foreground state sampled at either end, catches that.
     */
    @Test
    fun library_load_left_foreground_only_when_a_transition_overlaps_the_load() {
        assertTrue(
            libraryLoadLeftForegroundSince(
                sinceEpochMs = 10_000L,
                currentlyForeground = false,
                lastTransitionEpochMs = 0L,
            ),
            "still backgrounded now must always be flagged",
        )
        assertTrue(
            libraryLoadLeftForegroundSince(
                sinceEpochMs = 10_000L,
                currentlyForeground = true,
                lastTransitionEpochMs = 15_000L,
            ),
            "foreground at both ends but a round trip through background during the load",
        )
        assertEquals(
            false,
            libraryLoadLeftForegroundSince(
                sinceEpochMs = 10_000L,
                currentlyForeground = true,
                lastTransitionEpochMs = 1_000L,
            ),
        )
    }

    private fun content(
        id: String,
        movieCount: Int,
    ): HomeContent =
        HomeContent(
            featured =
                listOf(
                    MediaItem(
                        id = id,
                        title = id,
                        subtitle = null,
                        type = "Movie",
                        posterItemId = id,
                        posterTag = null,
                        backdropItemId = null,
                        backdropTag = null,
                        playedPercentage = null,
                    ),
                ),
            counts = LibraryCounts(movieCount = movieCount, seriesCount = 0),
        )
}
