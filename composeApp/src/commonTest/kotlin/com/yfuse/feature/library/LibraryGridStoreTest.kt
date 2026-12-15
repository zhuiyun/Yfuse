package com.yfuse.feature.library

import com.arkivanov.mvikotlin.extensions.coroutines.states
import com.arkivanov.mvikotlin.main.store.DefaultStoreFactory
import com.yfuse.core.data.FAVORITES_COLLECTION_ID
import com.yfuse.core.data.WATCH_LATER_COLLECTION_ID
import com.yfuse.core.model.LibraryResolution
import com.yfuse.core.model.LibrarySort
import com.yfuse.core.model.MediaContainerKind
import com.yfuse.core.model.SavedServer
import com.yfuse.core.sync.UnqueuedFavoriteFailure
import com.yfuse.core.sync.UserStateWriter
import com.yfuse.feature.json
import com.yfuse.feature.testRegistry
import com.yfuse.feature.testRepo
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpMethod
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LibraryGridStoreTest {
    @Test
    fun playedIsMirroredLocallyWhileUnqueuedFavoriteFailureRollsBack() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val local = mutableListOf<Pair<String, Boolean>>()
            val writer =
                object : UserStateWriter by UserStateWriter.Silent {
                    override suspend fun setFavorite(
                        server: SavedServer,
                        itemId: String,
                        title: String,
                        value: Boolean,
                    ): Result<Unit> = Result.failure(UnqueuedFavoriteFailure(IllegalStateException("Offline")))
                }
            val store =
                LibraryGridStoreFactory(
                    DefaultStoreFactory(),
                    gridRepo(dispatcher) { json(page(0, 1, 1)) },
                    registry(),
                    "lib1",
                    mainContext = dispatcher,
                    userStateWriter = writer,
                    markLocalPlayed = { _, item, value -> local.add(item.id to value) },
                ).create()
            try {
                advanceUntilIdle()
                store.accept(GridIntent.SetPlayed("m0", true))
                store.accept(GridIntent.SetFavorite("m0", true))
                advanceUntilIdle()
                assertEquals(listOf("m0" to true), local)
                assertTrue(
                    store.state.items
                        .single()
                        .played,
                )
                assertFalse(
                    store.state.items
                        .single()
                        .isFavorite,
                )
                assertEquals("收藏修改失败，请重试", store.state.actionMessage)
            } finally {
                store.dispose()
            }
        }

    @Test
    fun favoriteCopiesDeduplicateAcrossPagesWithoutRepeatingTheServerOffset() =
        runTest {
            val starts = mutableListOf<Int>()
            val repo =
                gridRepo { request ->
                    if (request.url.encodedPath.endsWith("/Genres")) {
                        json("""{"Items":[]}""")
                    } else {
                        val start = request.url.parameters["StartIndex"]?.toInt() ?: 0
                        starts += start
                        val rows =
                            if (start == 0) {
                                """{"Id":"copy1","Name":"电影","Type":"Movie","ProviderIds":{"Tmdb":"603"}},
                       {"Id":"copy2","Name":"电影","Type":"Movie","ProviderIds":{"Tmdb":"603"}}"""
                            } else {
                                """{"Id":"copy3","Name":"电影","Type":"Movie","ProviderIds":{"Tmdb":"603"}},
                       {"Id":"next","Name":"续集","Type":"Movie","ProviderIds":{"Tmdb":"604"}}"""
                            }
                        json("""{"Items":[$rows],"TotalRecordCount":4}""")
                    }
                }
            val store =
                LibraryGridStoreFactory(
                    DefaultStoreFactory(),
                    repo,
                    registry(),
                    FAVORITES_COLLECTION_ID,
                    mainContext = UnconfinedTestDispatcher(testScheduler),
                ).create()
            try {
                val first = store.states.first { !it.loading && it.items.isNotEmpty() }
                assertEquals(listOf("copy1"), first.items.map { it.id })
                assertEquals(2, first.nextStartIndex)
                store.accept(GridIntent.LoadMore)
                val last = store.states.first { it.nextStartIndex == 4 }
                assertEquals(listOf("copy1", "next"), last.items.map { it.id })
                assertFalse(last.canLoadMore)
                assertEquals(listOf(0, 2), starts)
            } finally {
                store.dispose()
            }
        }

    private fun registry() =
        testRegistry().apply {
            addOrUpdate(SavedServer("id1", "http://host:8096", "我的服务器", "u1", "zhuiyun", "tok"))
        }

    /**
     * The grid asks for a plain library's tags beside its genres. These tests are about pages and
     * genres, so the tag request is answered here, empty, before it reaches their handlers.
     */
    private fun gridRepo(
        dispatcher: CoroutineDispatcher? = null,
        handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData,
    ) = testRepo(dispatcher) { request ->
        if (request.url.encodedPath.endsWith("/Tags")) json("""{"Items":[]}""") else this.handler(request)
    }

    /** `{"Items":[…],"TotalRecordCount":total}` holding [count] items numbered from [from]. */
    private fun page(
        from: Int,
        count: Int,
        total: Int,
    ): String {
        val items =
            (from until from + count).joinToString(",") {
                """{"Id":"m$it","Name":"电影$it","Type":"Movie"}"""
            }
        return """{"Items":[$items],"TotalRecordCount":$total}"""
    }

    @Test
    fun load_more_appends_the_next_page_and_stops_at_the_total() =
        runTest {
            val requested = mutableListOf<String?>()
            val repo =
                gridRepo { request ->
                    requested += request.url.parameters["StartIndex"]
                    val start = request.url.parameters["StartIndex"]?.toInt() ?: 0
                    if (request.url.encodedPath.endsWith("/Genres")) {
                        json("""{"Items":[]}""")
                    } else {
                        json(page(from = start, count = if (start == 0) 60 else 30, total = 90))
                    }
                }
            val store =
                LibraryGridStoreFactory(
                    DefaultStoreFactory(),
                    repo,
                    registry(),
                    "lib1",
                    mainContext = UnconfinedTestDispatcher(testScheduler),
                ).create()

            val first = store.states.first { !it.loading && it.items.isNotEmpty() }
            assertEquals(60, first.items.size)
            assertEquals(90, first.totalCount)
            assertTrue(first.canLoadMore)

            store.accept(GridIntent.LoadMore)

            val second = store.states.first { it.items.size > 60 }
            assertEquals(90, second.items.size)
            assertFalse(second.canLoadMore)
            assertTrue(requested.contains("60"), "second page was not requested: $requested")
            store.dispose()
            runCurrent()
        }

    @Test
    fun a_repeated_item_is_merged_rather_than_duplicated() =
        runTest {
            // Emby's order is not total, so a title can sit on both sides of a page boundary.
            val repo =
                gridRepo { request ->
                    val start = request.url.parameters["StartIndex"]?.toInt() ?: 0
                    if (request.url.encodedPath.endsWith("/Genres")) {
                        json("""{"Items":[]}""")
                    } else if (start == 0) {
                        json(page(from = 0, count = 2, total = 4))
                    } else {
                        json(page(from = 1, count = 2, total = 4))
                    }
                }
            val store =
                LibraryGridStoreFactory(
                    DefaultStoreFactory(),
                    repo,
                    registry(),
                    "lib1",
                    mainContext = UnconfinedTestDispatcher(testScheduler),
                ).create()
            store.states.first { !it.loading && it.items.isNotEmpty() }

            store.accept(GridIntent.LoadMore)

            val merged = store.states.first { it.items.size > 2 }
            assertEquals(listOf("m0", "m1", "m2"), merged.items.map { it.id })
            store.dispose()
            runCurrent()
        }

    @Test
    fun an_entirely_duplicated_page_advances_the_server_offset() =
        runTest {
            val requested = mutableListOf<Int>()
            val repo =
                gridRepo { request ->
                    val start = request.url.parameters["StartIndex"]?.toInt() ?: 0
                    if (request.url.encodedPath.endsWith("/Genres")) {
                        json("""{"Items":[]}""")
                    } else {
                        requested += start
                        when (start) {
                            0 -> json(page(from = 0, count = 2, total = 6))
                            2 -> json(page(from = 0, count = 2, total = 6))
                            else -> json(page(from = 4, count = 2, total = 6))
                        }
                    }
                }
            val store =
                LibraryGridStoreFactory(
                    DefaultStoreFactory(),
                    repo,
                    registry(),
                    "lib1",
                    mainContext = UnconfinedTestDispatcher(testScheduler),
                ).create()
            store.states.first { !it.loading && it.nextStartIndex == 2 }

            store.accept(GridIntent.LoadMore)

            val duplicated = store.states.first { !it.loadingMore && it.nextStartIndex == 4 }
            assertEquals(listOf("m0", "m1"), duplicated.items.map { it.id })
            assertTrue(duplicated.canLoadMore)

            store.accept(GridIntent.LoadMore)

            val completed = store.states.first { !it.loadingMore && it.nextStartIndex == 6 }
            assertEquals(listOf("m0", "m1", "m4", "m5"), completed.items.map { it.id })
            assertFalse(completed.canLoadMore)
            assertEquals(listOf(0, 2, 4), requested)
            store.dispose()
            runCurrent()
        }

    @Test
    fun changing_the_sort_reloads_from_the_first_page() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val sorts = mutableListOf<String?>()
            val repo =
                gridRepo(dispatcher) { request ->
                    if (request.url.encodedPath.endsWith("/Genres")) {
                        json("""{"Items":[]}""")
                    } else {
                        sorts += request.url.parameters["SortBy"]
                        json(page(from = 0, count = 3, total = 3))
                    }
                }
            val store =
                LibraryGridStoreFactory(
                    DefaultStoreFactory(),
                    repo,
                    registry(),
                    "lib1",
                    mainContext = dispatcher,
                ).create()
            advanceUntilIdle()
            assertTrue(!store.state.loading && store.state.items.isNotEmpty())

            store.accept(GridIntent.SetSort(LibrarySort.Name))

            advanceUntilIdle()
            val sorted = store.state
            assertEquals(LibrarySort.Name, sorted.sort)
            assertFalse(sorted.loading)
            assertEquals(3, sorted.items.size)
            assertEquals(listOf<String?>("DateCreated", "SortName"), sorts)
            store.dispose()
            advanceUntilIdle()
        }

    @Test
    fun changing_sort_keeps_the_existing_grid_until_the_replacement_page_arrives() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val releaseSortedPage = CompletableDeferred<Unit>()
            val repo =
                gridRepo(dispatcher) { request ->
                    if (request.url.encodedPath.endsWith("/Genres")) {
                        json("""{"Items":[]}""")
                    } else {
                        if (request.url.parameters["SortBy"] == "SortName") releaseSortedPage.await()
                        json(page(from = 0, count = 2, total = 2))
                    }
                }
            val store =
                LibraryGridStoreFactory(
                    DefaultStoreFactory(),
                    repo,
                    registry(),
                    "lib1",
                    mainContext = dispatcher,
                ).create()
            advanceUntilIdle()
            val previousIds = store.state.items.map { it.id }

            store.accept(GridIntent.SetSort(LibrarySort.Name))
            runCurrent()

            assertTrue(store.state.loading)
            assertTrue(store.state.retainingPreviousCriteria)
            assertEquals(previousIds, store.state.items.map { it.id })

            releaseSortedPage.complete(Unit)
            advanceUntilIdle()
            assertFalse(store.state.retainingPreviousCriteria)
            assertEquals(previousIds, store.state.items.map { it.id })
            store.dispose()
        }

    @Test
    fun failed_filter_change_never_displays_items_from_the_previous_criteria() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            var filteredAttempts = 0
            val repo =
                gridRepo(dispatcher) { request ->
                    when {
                        request.url.encodedPath.endsWith("/Genres") ->
                            json("""{"Items":[{"Id":"g1","Name":"科幻"}]}""")
                        request.url.parameters["Genres"] == "科幻" -> {
                            filteredAttempts += 1
                            if (filteredAttempts == 1) {
                                throw kotlinx.io.IOException("filtered request failed")
                            }
                            json(page(from = 0, count = 2, total = 2))
                        }
                        else -> json(page(from = 0, count = 2, total = 2))
                    }
                }
            val store =
                LibraryGridStoreFactory(
                    DefaultStoreFactory(),
                    repo,
                    registry(),
                    "lib1",
                    mainContext = dispatcher,
                ).create()
            advanceUntilIdle()
            assertTrue(!store.state.loading && store.state.items.size == 2)
            assertTrue(store.state.genres.isNotEmpty())

            store.accept(GridIntent.SetGenre("科幻"))
            advanceUntilIdle()

            val failed = store.state
            assertEquals("科幻", failed.genre)
            assertTrue(failed.error != null)
            assertTrue(failed.items.isEmpty())
            assertEquals(0, failed.totalCount)
            assertEquals(0, failed.nextStartIndex)

            store.accept(GridIntent.Retry)
            advanceUntilIdle()
            val recovered = store.state
            assertTrue(!recovered.loading && recovered.items.size == 2)
            assertEquals(2, filteredAttempts)
            assertEquals("科幻", recovered.genre)
            assertEquals(null, recovered.error)
            store.dispose()
            advanceUntilIdle()
        }

    @Test
    fun a_failed_unplayed_only_change_never_displays_items_from_the_previous_criteria() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            var unplayedAttempts = 0
            val repo =
                gridRepo(dispatcher) { request ->
                    when {
                        request.url.encodedPath.endsWith("/Genres") -> json("""{"Items":[]}""")
                        request.url.parameters["IsPlayed"] == "false" -> {
                            unplayedAttempts += 1
                            if (unplayedAttempts == 1) {
                                throw kotlinx.io.IOException("filtered request failed")
                            }
                            json(page(from = 0, count = 1, total = 1))
                        }
                        else -> json(page(from = 0, count = 2, total = 2))
                    }
                }
            val store =
                LibraryGridStoreFactory(
                    DefaultStoreFactory(),
                    repo,
                    registry(),
                    "lib1",
                    mainContext = dispatcher,
                ).create()
            advanceUntilIdle()
            assertEquals(2, store.state.items.size)

            store.accept(GridIntent.SetUnplayedOnly(true))
            advanceUntilIdle()

            // The chip reads 只看未看, so the watched titles from before may not stay under it.
            val failed = store.state
            assertTrue(failed.unplayedOnly)
            assertTrue(failed.error != null)
            assertTrue(failed.items.isEmpty())
            assertEquals(0, failed.totalCount)
            assertEquals(0, failed.nextStartIndex)

            store.accept(GridIntent.Retry)
            advanceUntilIdle()
            val recovered = store.state
            assertEquals(listOf("m0"), recovered.items.map { it.id })
            assertTrue(recovered.unplayedOnly)
            assertEquals(null, recovered.error)
            assertEquals(2, unplayedAttempts)

            store.accept(GridIntent.ClearFilters)
            advanceUntilIdle()
            assertFalse(store.state.unplayedOnly)
            assertEquals(2, store.state.items.size)
            store.dispose()
            advanceUntilIdle()
        }

    @Test
    fun unplayed_only_is_offered_on_a_plain_library_alone() {
        assertTrue(GridState().unplayedFilterable)
        // A collection's endpoint has no IsPlayed filter, so its grid has no chip that does nothing.
        assertFalse(GridState(containerKind = MediaContainerKind.BoxSet).unplayedFilterable)
        assertFalse(
            GridState(containerKind = MediaContainerKind.Playlist, resolutionFilterable = false).unplayedFilterable,
        )
        assertFalse(GridState(resolutionFilterable = false).unplayedFilterable)
    }

    @Test
    fun the_index_loads_the_rest_of_a_set_it_can_hold_whole() =
        runTest {
            val requests = mutableListOf<Pair<Int, Int?>>()
            val repo =
                gridRepo { request ->
                    if (request.url.encodedPath.endsWith("/Genres")) {
                        json("""{"Items":[]}""")
                    } else {
                        val start = request.url.parameters["StartIndex"]?.toInt() ?: 0
                        val limit = request.url.parameters["Limit"]?.toInt()
                        requests += start to limit
                        json(page(from = start, count = minOf(limit ?: 0, 700 - start), total = 700))
                    }
                }
            val store =
                LibraryGridStoreFactory(
                    DefaultStoreFactory(),
                    repo,
                    registry(),
                    "lib1",
                    mainContext = UnconfinedTestDispatcher(testScheduler),
                ).create()
            val first = store.states.first { !it.loading && it.items.isNotEmpty() }
            assertEquals(60, first.items.size)
            assertTrue(first.indexFillable)

            store.accept(GridIntent.LoadIndex)

            val whole = store.states.first { !it.loadingMore && !it.canLoadMore }
            assertEquals(700, whole.items.size)
            assertEquals(null, whole.loadMoreError)
            // A few large pages rather than the dozen screenfuls scrolling would have asked for.
            assertEquals(listOf<Pair<Int, Int?>>(0 to 60, 60 to 300, 360 to 300, 660 to 300), requests)
            store.dispose()
            runCurrent()
        }

    @Test
    fun a_set_past_the_index_limit_is_left_to_paging() =
        runTest {
            val starts = mutableListOf<Int>()
            val repo =
                gridRepo { request ->
                    if (request.url.encodedPath.endsWith("/Genres")) {
                        json("""{"Items":[]}""")
                    } else {
                        val start = request.url.parameters["StartIndex"]?.toInt() ?: 0
                        starts += start
                        json(page(from = start, count = 60, total = GRID_INDEX_FILL_LIMIT + 1))
                    }
                }
            val store =
                LibraryGridStoreFactory(
                    DefaultStoreFactory(),
                    repo,
                    registry(),
                    "lib1",
                    mainContext = UnconfinedTestDispatcher(testScheduler),
                ).create()
            val first = store.states.first { !it.loading && it.items.isNotEmpty() }
            assertFalse(first.indexFillable)

            store.accept(GridIntent.LoadIndex)
            runCurrent()

            assertEquals(listOf(0), starts)
            assertEquals(60, store.state.items.size)
            assertFalse(store.state.loadingMore)
            store.dispose()
            runCurrent()
        }

    @Test
    fun a_failed_page_ends_the_index_fill_and_keeps_what_arrived() =
        runTest {
            val repo =
                gridRepo { request ->
                    val start = request.url.parameters["StartIndex"]?.toInt() ?: 0
                    val limit = request.url.parameters["Limit"]?.toInt() ?: 0
                    when {
                        request.url.encodedPath.endsWith("/Genres") -> json("""{"Items":[]}""")
                        start == 360 -> throw kotlinx.io.IOException("network down")
                        else -> json(page(from = start, count = minOf(limit, 700 - start), total = 700))
                    }
                }
            val store =
                LibraryGridStoreFactory(
                    DefaultStoreFactory(),
                    repo,
                    registry(),
                    "lib1",
                    mainContext = UnconfinedTestDispatcher(testScheduler),
                ).create()
            store.states.first { !it.loading && it.items.isNotEmpty() }

            store.accept(GridIntent.LoadIndex)

            val stopped = store.states.first { it.loadMoreError != null }
            assertEquals(360, stopped.items.size)
            assertFalse(stopped.loadingMore)
            assertTrue(stopped.canLoadMore)
            // The footer's 重试 takes it from here; the grid itself has not failed.
            assertEquals(null, stopped.error)
            store.dispose()
            runCurrent()
        }

    @Test
    fun a_new_sort_ends_the_index_fill_for_the_old_order() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val releaseFill = CompletableDeferred<Unit>()
            val requests = mutableListOf<Pair<String?, Int>>()
            val repo =
                gridRepo(dispatcher) { request ->
                    if (request.url.encodedPath.endsWith("/Genres")) {
                        json("""{"Items":[]}""")
                    } else {
                        val start = request.url.parameters["StartIndex"]?.toInt() ?: 0
                        val limit = request.url.parameters["Limit"]?.toInt() ?: 0
                        requests += request.url.parameters["SortBy"] to start
                        if (start > 0) releaseFill.await()
                        json(page(from = start, count = minOf(limit, 700 - start), total = 700))
                    }
                }
            val store =
                LibraryGridStoreFactory(
                    DefaultStoreFactory(),
                    repo,
                    registry(),
                    "lib1",
                    mainContext = dispatcher,
                ).create()
            advanceUntilIdle()
            store.accept(GridIntent.LoadIndex)
            runCurrent()
            assertTrue(store.state.loadingMore)

            store.accept(GridIntent.SetSort(LibrarySort.Name))
            releaseFill.complete(Unit)
            advanceUntilIdle()

            val sorted = store.state
            assertEquals(LibrarySort.Name, sorted.sort)
            assertFalse(sorted.loading || sorted.loadingMore)
            assertEquals(60, sorted.items.size)
            assertEquals(listOf<Pair<String?, Int>>("DateCreated" to 0, "DateCreated" to 60, "SortName" to 0), requests)
            store.dispose()
            advanceUntilIdle()
        }

    @Test
    fun genres_fill_the_filter_row_and_a_selection_narrows_the_query() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val genres = mutableListOf<String?>()
            val repo =
                gridRepo(dispatcher) { request ->
                    if (request.url.encodedPath.endsWith("/Genres")) {
                        json("""{"Items":[{"Id":"g1","Name":"科幻"},{"Id":"g2","Name":"悬疑"}]}""")
                    } else {
                        genres += request.url.parameters["Genres"]
                        json(page(from = 0, count = 1, total = 1))
                    }
                }
            val store =
                LibraryGridStoreFactory(
                    DefaultStoreFactory(),
                    repo,
                    registry(),
                    "lib1",
                    mainContext = dispatcher,
                ).create()
            advanceUntilIdle()
            assertTrue(
                store.state.genres.isNotEmpty() &&
                    !store.state.loading &&
                    store.state.items.isNotEmpty(),
            )

            store.accept(GridIntent.SetGenre("科幻"))

            advanceUntilIdle()
            assertEquals("科幻", store.state.genre)
            assertFalse(store.state.loading)
            assertEquals(listOf(null, "科幻"), genres)
            store.dispose()
            advanceUntilIdle()
        }

    @Test
    fun tags_join_the_filter_row_and_a_tag_takes_the_genre_s_place() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val queries = mutableListOf<Pair<String?, String?>>()
            val repo =
                testRepo(dispatcher) { request ->
                    when {
                        request.url.encodedPath.endsWith("/Genres") ->
                            json("""{"Items":[{"Id":"g1","Name":"爱情"}]}""")
                        request.url.encodedPath.endsWith("/Tags") ->
                            json(
                                """{"Items":[{"Id":"t1","Name":"短剧"},{"Id":"t2","Name":" 竖屏 "},""" +
                                    """{"Id":"t3","Name":"短剧"}]}""",
                            )
                        else -> {
                            queries += request.url.parameters["Genres"] to request.url.parameters["Tags"]
                            json(page(from = 0, count = 1, total = 1))
                        }
                    }
                }
            val store =
                LibraryGridStoreFactory(
                    DefaultStoreFactory(),
                    repo,
                    registry(),
                    "lib1",
                    mainContext = dispatcher,
                ).create()
            advanceUntilIdle()
            assertEquals(listOf("短剧", "竖屏"), store.state.tags)

            store.accept(GridIntent.SetGenre("爱情"))
            advanceUntilIdle()
            store.accept(GridIntent.SetTag("短剧"))
            advanceUntilIdle()

            assertEquals("短剧", store.state.tag)
            assertEquals(null, store.state.genre)
            assertEquals(listOf<Pair<String?, String?>>(null to null, "爱情" to null, null to "短剧"), queries)
            store.dispose()
            advanceUntilIdle()
        }

    @Test
    fun media_spec_filter_reloads_with_server_side_4k_parameters() =
        runTest {
            val requests = mutableListOf<Pair<String?, String?>>()
            val dispatcher = StandardTestDispatcher(testScheduler)
            val repo =
                gridRepo(dispatcher) { request ->
                    if (request.url.encodedPath.endsWith("/Genres")) {
                        json("""{"Items":[]}""")
                    } else {
                        requests +=
                            (
                                request.url.parameters["IsHD"] to
                                    request.url.parameters["MinWidth"]
                            )
                        json(page(from = 0, count = 1, total = 1))
                    }
                }
            val store =
                LibraryGridStoreFactory(
                    DefaultStoreFactory(),
                    repo,
                    registry(),
                    "lib1",
                    mainContext = dispatcher,
                ).create()
            advanceUntilIdle()
            assertFalse(store.state.loading)
            assertTrue(store.state.items.isNotEmpty())

            store.accept(GridIntent.SetResolution(LibraryResolution.FourK))

            advanceUntilIdle()
            val filtered = store.state
            assertFalse(filtered.loading)
            assertEquals(LibraryResolution.FourK, filtered.resolution)
            assertEquals(listOf(null to null, "true" to "2560"), requests)
            store.dispose()
            advanceUntilIdle()
        }

    @Test
    fun retry_recovers_genres_after_the_initial_facet_request_fails() =
        runTest {
            var genreAttempts = 0
            val repo =
                gridRepo { request ->
                    if (request.url.encodedPath.endsWith("/Genres")) {
                        genreAttempts += 1
                        if (genreAttempts == 1) {
                            throw kotlinx.io.IOException("facet timeout")
                        }
                        json("""{"Items":[{"Id":"g1","Name":"科幻"}]}""")
                    } else {
                        json(page(from = 0, count = 1, total = 1))
                    }
                }
            val store =
                LibraryGridStoreFactory(
                    DefaultStoreFactory(),
                    repo,
                    registry(),
                    "lib1",
                    mainContext = StandardTestDispatcher(testScheduler),
                ).create()
            val failedState =
                async(start = CoroutineStart.UNDISPATCHED) {
                    store.states.first {
                        !it.loading && it.items.isNotEmpty() && it.genreLoadError != null
                    }
                }
            runCurrent()
            val failed = failedState.await()
            assertTrue(store.state.genres.isEmpty())
            assertTrue(failed.genreLoadError!!.isNotBlank())

            val recoveredState =
                async(start = CoroutineStart.UNDISPATCHED) {
                    store.states.first { it.genres == listOf("科幻") }
                }
            store.accept(GridIntent.RetryGenres)

            val recovered = recoveredState.await()
            assertEquals(2, genreAttempts)
            assertEquals(listOf("科幻"), recovered.genres)
            assertEquals(null, recovered.genreLoadError)
            store.dispose()
            runCurrent()
        }

    @Test
    fun a_failed_page_keeps_what_is_already_loaded() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val repo =
                gridRepo(dispatcher) { request ->
                    val start = request.url.parameters["StartIndex"]?.toInt() ?: 0
                    when {
                        request.url.encodedPath.endsWith("/Genres") -> json("""{"Items":[]}""")
                        start == 0 -> json(page(from = 0, count = 2, total = 10))
                        else -> throw kotlinx.io.IOException("network down")
                    }
                }
            val store =
                LibraryGridStoreFactory(
                    DefaultStoreFactory(),
                    repo,
                    registry(),
                    "lib1",
                    mainContext = dispatcher,
                ).create()
            advanceUntilIdle()
            assertEquals(2, store.state.items.size)
            store.accept(GridIntent.LoadMore)
            advanceUntilIdle()

            val failed = store.state
            assertFalse(failed.loadingMore)
            assertTrue(failed.loadMoreError?.isNotBlank() == true)
            assertEquals(2, failed.items.size)
            // The page-level failure must not become the whole screen's error state.
            assertEquals(null, failed.error)
            store.dispose()
            advanceUntilIdle()
        }

    @Test
    fun playlist_grid_keeps_first_entry_order_deduplicates_media_and_ignores_sort_intents() =
        runTest {
            val sortParameters = mutableListOf<String?>()
            val repo =
                gridRepo { request ->
                    sortParameters += request.url.parameters["SortBy"]
                    json(
                        """{"Items":[{"Id":"m1","Name":"第一部（再次）","Type":"Movie","PlaylistItemId":"e2"},{"Id":"m1","Name":"第一部","Type":"Movie","PlaylistItemId":"e1"}],"TotalRecordCount":2}""",
                    )
                }
            val store =
                LibraryGridStoreFactory(
                    storeFactory = DefaultStoreFactory(),
                    repo = repo,
                    registry = registry(),
                    libraryId = "p1",
                    serverId = "id1",
                    containerKind = MediaContainerKind.Playlist,
                    mainContext = UnconfinedTestDispatcher(testScheduler),
                ).create()

            val loaded = store.states.first { !it.loading && it.items.isNotEmpty() }
            assertEquals(listOf("e2"), loaded.items.map { it.playlistItemId })
            assertEquals(1, loaded.totalCount)
            assertFalse(loaded.sortable)

            store.accept(GridIntent.SetSort(LibrarySort.Name))

            assertEquals(LibrarySort.RecentlyAdded, store.state.sort)
            assertEquals(listOf<String?>(null), sortParameters)
            store.dispose()
            runCurrent()
        }

    @Test
    fun favorites_grid_deduplicates_repeated_media_ids() =
        runTest {
            val repo =
                gridRepo {
                    json(
                        """{"Items":[{"Id":"m1","Name":"第一部","Type":"Movie"},{"Id":"m1","Name":"第一部（重复）","Type":"Movie"}],"TotalRecordCount":2}""",
                    )
                }
            val store =
                LibraryGridStoreFactory(
                    DefaultStoreFactory(),
                    repo,
                    registry(),
                    FAVORITES_COLLECTION_ID,
                    mainContext = UnconfinedTestDispatcher(testScheduler),
                ).create()

            val loaded = store.states.first { !it.loading && it.items.isNotEmpty() }
            assertEquals(listOf("m1"), loaded.items.map { it.id })
            assertEquals(1, loaded.totalCount)
            store.dispose()
            runCurrent()
        }

    @Test
    fun watch_later_grid_deduplicates_repeated_media_ids() =
        runTest {
            val repo =
                gridRepo { request ->
                    if (request.url.encodedPath.endsWith("/Playlists/p1/Items")) {
                        json(
                            """{"Items":[{"Id":"m1","Name":"第一部","Type":"Movie"},{"Id":"m1","Name":"第一部（重复）","Type":"Movie"}],"TotalRecordCount":2}""",
                        )
                    } else {
                        json("""{"Items":[{"Id":"p1","Name":"稍后观看","Type":"Playlist"}]}""")
                    }
                }
            val store =
                LibraryGridStoreFactory(
                    DefaultStoreFactory(),
                    repo,
                    registry(),
                    WATCH_LATER_COLLECTION_ID,
                    mainContext = UnconfinedTestDispatcher(testScheduler),
                ).create()

            val loaded = store.states.first { !it.loading && it.items.isNotEmpty() }
            assertEquals(listOf("m1"), loaded.items.map { it.id })
            assertEquals(1, loaded.totalCount)
            store.dispose()
            runCurrent()
        }

    @Test
    fun playlist_removal_commits_the_optimistic_local_change() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            var removedEntryId: String? = null
            val repo =
                gridRepo(dispatcher) { request ->
                    if (request.method == HttpMethod.Delete) {
                        removedEntryId = request.url.parameters["EntryIds"]
                        json("{}")
                    } else {
                        json(
                            """{"Items":[{"Id":"m1","Name":"第一部","Type":"Movie","PlaylistItemId":"e1"},{"Id":"m2","Name":"第二部","Type":"Movie","PlaylistItemId":"e2"}],"TotalRecordCount":2}""",
                        )
                    }
                }
            val store =
                LibraryGridStoreFactory(
                    DefaultStoreFactory(),
                    repo,
                    registry(),
                    "p1",
                    serverId = "id1",
                    containerKind = MediaContainerKind.Playlist,
                    mainContext = dispatcher,
                ).create()
            advanceUntilIdle()
            assertEquals(2, store.state.items.size)

            store.accept(GridIntent.RequestRemove("m1"))
            assertEquals("e1", store.state.pendingRemoval?.playlistItemId)
            store.accept(GridIntent.ConfirmRemove)

            advanceUntilIdle()
            val committed = store.state
            assertTrue(committed.actionMessage != null)
            assertEquals("e1", removedEntryId)
            assertEquals(listOf("e2"), committed.items.map { it.playlistItemId })
            assertEquals(1, committed.totalCount)
            store.dispose()
            advanceUntilIdle()
        }

    @Test
    fun failed_container_removal_rolls_the_item_back_in_place() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val repo =
                gridRepo(dispatcher) { request ->
                    if (request.method == HttpMethod.Delete) {
                        throw kotlinx.io.IOException("offline")
                    }
                    json(
                        """{"Items":[{"Id":"m1","Name":"第一部","Type":"Movie","PlaylistItemId":"e1"},{"Id":"m2","Name":"第二部","Type":"Movie","PlaylistItemId":"e2"}],"TotalRecordCount":2}""",
                    )
                }
            val store =
                LibraryGridStoreFactory(
                    DefaultStoreFactory(),
                    repo,
                    registry(),
                    "p1",
                    serverId = "id1",
                    containerKind = MediaContainerKind.Playlist,
                    mainContext = dispatcher,
                ).create()
            advanceUntilIdle()
            assertEquals(2, store.state.items.size)

            store.accept(GridIntent.RequestRemove("m1"))
            store.accept(GridIntent.ConfirmRemove)

            // MockEngine and the Store share this scheduler, so the failed request and rollback
            // finish deterministically before the state is asserted or the Store is disposed.
            advanceUntilIdle()
            val rolledBack = store.state
            assertTrue(rolledBack.actionMessage != null)
            assertEquals(listOf("e1", "e2"), rolledBack.items.map { it.playlistItemId })
            assertEquals(2, rolledBack.totalCount)
            assertTrue(rolledBack.locallyRemovedRowIds.isEmpty())
            store.dispose()
            advanceUntilIdle()
        }

    @Test
    fun grid_keeps_the_origin_server_after_default_server_switches() =
        runTest {
            val registry =
                testRegistry().apply {
                    addOrUpdate(SavedServer("id1", "http://one.test", "一号", "u1", "one", "tok1"))
                    addOrUpdate(SavedServer("id2", "http://two.test", "二号", "u2", "two", "tok2"))
                    setDefault("id1")
                }
            val requestedHosts = mutableListOf<String>()
            val repo =
                gridRepo { request ->
                    requestedHosts += request.url.host
                    if (request.url.encodedPath.endsWith("/Genres")) {
                        json("""{"Items":[]}""")
                    } else {
                        json(page(from = 0, count = 1, total = 1))
                    }
                }
            val store =
                LibraryGridStoreFactory(
                    storeFactory = DefaultStoreFactory(),
                    repo = repo,
                    registry = registry,
                    libraryId = "lib1",
                    serverId = "id1",
                    mainContext = StandardTestDispatcher(testScheduler),
                ).create()

            registry.setDefault("id2")
            runCurrent()
            store.states.first { !it.loading && it.items.isNotEmpty() }

            assertTrue(requestedHosts.isNotEmpty())
            assertTrue(requestedHosts.all { it == "one.test" }, requestedHosts.toString())
            store.dispose()
            runCurrent()
        }

    @Test
    fun container_directory_pages_and_deduplicates_by_container_identity() =
        runTest {
            val starts = mutableListOf<Int>()
            val repo =
                gridRepo { request ->
                    val start = request.url.parameters["StartIndex"]?.toInt() ?: 0
                    starts += start
                    if (start == 0) {
                        json(
                            """{"Items":[{"Id":"c1","Name":"合集1","Type":"BoxSet"},{"Id":"c2","Name":"合集2","Type":"BoxSet"}],"TotalRecordCount":4}""",
                        )
                    } else {
                        json(
                            """{"Items":[{"Id":"c2","Name":"合集2","Type":"BoxSet"},{"Id":"c3","Name":"合集3","Type":"BoxSet"}],"TotalRecordCount":4}""",
                        )
                    }
                }
            val store =
                LibraryGridStoreFactory(
                    DefaultStoreFactory(),
                    repo,
                    registry(),
                    "directory",
                    serverId = "id1",
                    directoryKind = MediaContainerKind.BoxSet,
                    mainContext = UnconfinedTestDispatcher(testScheduler),
                ).create()
            store.states.first { !it.loading && it.containers.size == 2 }

            store.accept(GridIntent.LoadMore)

            val appended = store.states.first { !it.loadingMore && it.nextStartIndex == 4 }
            assertEquals(listOf("c1", "c2", "c3"), appended.containers.map { it.id })
            assertEquals(listOf(0, 2), starts)
            assertFalse(appended.canLoadMore)
            store.dispose()
            runCurrent()
        }
}
