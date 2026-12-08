package com.yfuse.feature.home

import com.arkivanov.mvikotlin.core.store.Store
import com.arkivanov.mvikotlin.main.store.DefaultStoreFactory
import com.russhwolf.settings.MapSettings
import com.yfuse.core.data.PlaybackProgressProjection
import com.yfuse.core.data.TmdbHomeCache
import com.yfuse.core.data.TmdbRepository
import com.yfuse.core.model.MediaItem
import com.yfuse.core.model.MediaServerKind
import com.yfuse.core.model.SavedServer
import com.yfuse.core.sync.playback.PlaybackMutationKind
import com.yfuse.core.sync.playback.PlaybackSyncStore
import com.yfuse.core.sync.playback.PlaybackSyncTrigger
import com.yfuse.feature.homeRoutes
import com.yfuse.feature.json
import com.yfuse.feature.testRegistry
import com.yfuse.feature.testRepo
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.io.IOException
import kotlinx.serialization.json.Json
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HomeLibraryShelvesTest {
    private val scheduler = TestCoroutineScheduler()

    @BeforeTest fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher(scheduler))

    @AfterTest fun tearDown() = Dispatchers.resetMain()

    @Test
    fun shelf_source_follows_the_servers_that_contributed_cards() {
        val entry = episode("e1", series = "s1")
        assertEquals("媒体库", homeShelfSource(emptyList()))
        for (kind in MediaServerKind.entries) {
            val single = entry.copy(server = entry.server.copy(kind = kind))
            assertEquals(kind.name, homeShelfSource(listOf(single, single)))
            val another = single.copy(server = single.server.copy(id = "another"))
            assertEquals("多个服务器", homeShelfSource(listOf(single, another)))
        }
    }

    @Test
    fun next_up_leaves_out_a_show_continue_watching_already_holds() {
        val resume = listOf(episode("e3", series = "s1"))
        val nextUp =
            listOf(
                // The local next-up list names a half-watched episode as its own next one.
                episode("e3", series = "s1"),
                episode("e4", series = "s1"),
                episode("f1", series = "s2", title = "另一部剧"),
            )

        assertEquals(listOf("f1"), homeNextUpShelf(nextUp, resume).map { it.item.id })
    }

    @Test
    fun next_up_keeps_one_card_per_show() {
        val nextUp =
            listOf(
                episode("e6", series = "s1"),
                episode("e3", series = "s1"),
                episode("f1", series = "s2", title = "另一部剧"),
            )

        assertEquals(listOf("e6", "f1"), homeNextUpShelf(nextUp, emptyList()).map { it.item.id })
    }

    @Test
    fun across_servers_a_show_is_known_by_its_name_and_a_film_is_never_a_show() {
        val resume = listOf(episode("e3", series = "s1", title = "某剧"), movie("m1", title = "另一部剧"))
        val nextUp =
            listOf(
                episode("x4", series = "t9", title = "某 剧", server = TWO),
                episode("y1", series = "t8", title = "另一部剧", server = TWO),
            )

        assertEquals(listOf("y1"), homeNextUpShelf(nextUp, resume).map { it.item.id })
    }

    @Test
    fun a_shelf_page_says_what_the_home_page_leaves_out() {
        assertEquals("Emby · 3 项", libraryRowPageCaption("Emby", shown = 3, total = 3))
        assertEquals("媒体库 · 显示 16 项，共 57 项", libraryRowPageCaption("媒体库", shown = 16, total = 57))
    }

    @Test
    fun marking_a_card_watched_writes_it_to_the_server_and_takes_it_off_both_shelves() =
        runTest(scheduler) {
            val registry = testRegistry().apply { addOrUpdate(ONE) }
            val progress = PlaybackSyncStore(MapSettings()) { 1_000L }
            progress.updatePlayback(
                mediaKey = "emby:e1",
                aliases = emptyList(),
                positionMs = 30_000L,
                durationMs = 100_000L,
                played = false,
                sessionId = "local",
                serverId = ONE.id,
                serverItemId = "e1",
                mutationKind = PlaybackMutationKind.AutoProgress,
                trigger = PlaybackSyncTrigger.Periodic,
            )
            val writes = mutableListOf<String>()
            val store =
                HomeStoreFactory(
                    storeFactory = DefaultStoreFactory(),
                    tmdb = unreachableTmdb(),
                    emby =
                        testRepo(
                            dispatcher = UnconfinedTestDispatcher(testScheduler),
                            progressProjection = PlaybackProgressProjection(progress) { true },
                        ) { request ->
                            when {
                                "/PlayedItems/" in request.url.encodedPath -> {
                                    writes += "${request.method.value} ${request.url.encodedPath}"
                                    json("{}")
                                }
                                request.url.parameters["Ids"] == "e1" ->
                                    json(
                                        """{"Items":[{"Id":"e1","Name":"第1集","Type":"Episode",""" +
                                            """"SeriesName":"某剧","SeriesId":"s1","RunTimeTicks":1000000000}]}""",
                                    )
                                else -> homeRoutes(request)
                            }
                        },
                    registry = registry,
                    cache = TmdbHomeCache(MapSettings()),
                    cacheDispatcher = UnconfinedTestDispatcher(testScheduler),
                ).create()
            try {
                advanceUntilIdle()
                val entry = store.state.resume.single()
                assertEquals(listOf("e1"), store.state.nextUp.map { it.item.id })
                // The half-watched episode is not offered twice, a shelf apart.
                assertTrue(homeNextUpShelf(store.state.nextUp, store.state.resume).isEmpty())

                store.accept(HomeIntent.SetPlayed(entry, true))
                advanceUntilIdle()

                assertEquals(listOf("POST /Users/u/PlayedItems/e1"), writes)
                assertTrue(store.state.resume.isEmpty())
                assertTrue(store.state.nextUp.isEmpty())
                assertEquals("已标记为看过", store.state.actionMessage)
            } finally {
                store.dispose()
            }
        }

    @Test
    fun a_watched_mark_from_the_lift_waits_out_its_undo_before_anything_is_written() =
        runTest(scheduler) {
            val registry = testRegistry().apply { addOrUpdate(ONE) }
            val progress = PlaybackSyncStore(MapSettings()) { 1_000L }
            progress.updatePlayback(
                mediaKey = "emby:e1",
                aliases = emptyList(),
                positionMs = 30_000L,
                durationMs = 100_000L,
                played = false,
                sessionId = "local",
                serverId = ONE.id,
                serverItemId = "e1",
                mutationKind = PlaybackMutationKind.AutoProgress,
                trigger = PlaybackSyncTrigger.Periodic,
            )
            val writes = mutableListOf<String>()
            val store =
                HomeStoreFactory(
                    storeFactory = DefaultStoreFactory(),
                    tmdb = unreachableTmdb(),
                    emby =
                        testRepo(
                            dispatcher = UnconfinedTestDispatcher(testScheduler),
                            progressProjection = PlaybackProgressProjection(progress) { true },
                        ) { request ->
                            when {
                                "/PlayedItems/" in request.url.encodedPath -> {
                                    writes += "${request.method.value} ${request.url.encodedPath}"
                                    json("{}")
                                }
                                request.url.parameters["Ids"] == "e1" ->
                                    json(
                                        """{"Items":[{"Id":"e1","Name":"第1集","Type":"Episode",""" +
                                            """"SeriesName":"某剧","SeriesId":"s1","RunTimeTicks":1000000000}]}""",
                                    )
                                else -> homeRoutes(request)
                            }
                        },
                    registry = registry,
                    cache = TmdbHomeCache(MapSettings()),
                    cacheDispatcher = UnconfinedTestDispatcher(testScheduler),
                ).create()
            try {
                advanceUntilIdle()
                val entry = store.state.resume.single()

                store.accept(HomeIntent.SetEntryPlayed(entry, played = true, undoable = true))
                advanceUntilIdle()
                assertTrue(writes.isEmpty())
                assertTrue(store.state.resume.isEmpty())
                assertTrue(store.state.nextUp.isEmpty())
                assertEquals(entry.key, store.state.resumeUndoKey)

                // 撤销 puts the card back on both shelves, and nothing ever touched its resume point.
                store.accept(HomeIntent.UndoResumeChange(entry.key))
                advanceUntilIdle()
                assertEquals(listOf(entry.key), store.state.resume.map { it.key })
                assertEquals(listOf("e1"), store.state.nextUp.map { it.item.id })
                assertTrue(writes.isEmpty())

                // The toast leaving writes it, without a second toast saying so.
                store.accept(HomeIntent.SetEntryPlayed(entry, played = true, undoable = true))
                store.accept(HomeIntent.DismissMessage)
                advanceUntilIdle()
                assertEquals(listOf("POST /Users/u/PlayedItems/e1"), writes)
                assertTrue(store.state.resume.isEmpty())
                assertEquals(null, store.state.actionMessage)
            } finally {
                store.dispose()
            }
        }

    @Test
    fun marking_several_cards_watched_holds_them_under_one_undo_that_brings_them_all_back() =
        runTest(scheduler) {
            val writes = mutableListOf<String>()
            val store = twoFilmStore(writes)
            try {
                advanceUntilIdle()
                val shelf = store.state.resume
                assertEquals(setOf("m1", "m2"), shelf.map { it.item.id }.toSet())

                store.accept(HomeIntent.MarkEntriesWatched(shelf))
                advanceUntilIdle()
                assertTrue(writes.isEmpty())
                assertTrue(store.state.resume.isEmpty())
                assertEquals("已将「${shelf.first().item.title}」等 2 项标记为已看", store.state.actionMessage)

                // One 撤销 puts both back, in the order they had, and nothing was ever written.
                store.accept(HomeIntent.UndoResumeChange(checkNotNull(store.state.resumeUndoKey)))
                advanceUntilIdle()
                assertEquals(shelf.map { it.key }, store.state.resume.map { it.key })
                assertTrue(writes.isEmpty())

                // The toast leaving writes both, without a second toast saying so.
                store.accept(HomeIntent.MarkEntriesWatched(shelf))
                store.accept(HomeIntent.DismissMessage)
                advanceUntilIdle()
                assertEquals(setOf("POST /Users/u/PlayedItems/m1", "POST /Users/u/PlayedItems/m2"), writes.toSet())
                assertTrue(store.state.resume.isEmpty())
                assertEquals(null, store.state.actionMessage)
            } finally {
                store.dispose()
            }
        }

    @Test
    fun removing_several_cards_forgets_none_of_them_until_the_undo_has_gone() =
        runTest(scheduler) {
            val forgotten = mutableListOf<String>()
            val store = twoFilmStore(mutableListOf(), forgetResume = { server, item -> forgotten += "$server:$item" })
            try {
                advanceUntilIdle()
                val shelf = store.state.resume

                store.accept(HomeIntent.RemoveEntriesFromResume(shelf))
                advanceUntilIdle()
                assertTrue(store.state.resume.isEmpty())
                assertEquals("已从继续观看移除「${shelf.first().item.title}」等 2 项", store.state.actionMessage)
                assertTrue(forgotten.isEmpty())

                store.accept(HomeIntent.UndoResumeChange(checkNotNull(store.state.resumeUndoKey)))
                advanceUntilIdle()
                assertEquals(shelf.map { it.key }, store.state.resume.map { it.key })
                assertTrue(forgotten.isEmpty())

                store.accept(HomeIntent.RemoveEntriesFromResume(shelf))
                store.accept(HomeIntent.DismissMessage)
                advanceUntilIdle()
                assertEquals(setOf("one:m1", "one:m2"), forgotten.toSet())
            } finally {
                store.dispose()
            }
        }

    /** One server whose 继续观看 is two films, m1 and m2, each part-way through on this device. */
    private fun twoFilmStore(
        writes: MutableList<String>,
        forgetResume: ((serverId: String, itemId: String) -> Unit)? = null,
    ): Store<HomeIntent, HomeState, HomeLabel> {
        val registry = testRegistry().apply { addOrUpdate(ONE) }
        val progress = PlaybackSyncStore(MapSettings()) { 1_000L }
        listOf("m1", "m2").forEach { id ->
            progress.updatePlayback(
                mediaKey = "emby:$id",
                aliases = emptyList(),
                positionMs = 30_000L,
                durationMs = 100_000L,
                played = false,
                sessionId = "local",
                serverId = ONE.id,
                serverItemId = id,
                mutationKind = PlaybackMutationKind.AutoProgress,
                trigger = PlaybackSyncTrigger.Periodic,
            )
        }
        return HomeStoreFactory(
            storeFactory = DefaultStoreFactory(),
            tmdb = unreachableTmdb(),
            emby =
                testRepo(
                    dispatcher = UnconfinedTestDispatcher(scheduler),
                    progressProjection = PlaybackProgressProjection(progress) { true },
                ) { request ->
                    when {
                        "/PlayedItems/" in request.url.encodedPath -> {
                            writes += "${request.method.value} ${request.url.encodedPath}"
                            json("{}")
                        }
                        request.url.parameters["Ids"] != null ->
                            json(
                                """{"Items":[{"Id":"m1","Name":"片一","Type":"Movie","RunTimeTicks":1000000000},""" +
                                    """{"Id":"m2","Name":"片二","Type":"Movie","RunTimeTicks":1000000000}]}""",
                            )
                        else -> homeRoutes(request)
                    }
                },
            registry = registry,
            cache = TmdbHomeCache(MapSettings()),
            cacheDispatcher = UnconfinedTestDispatcher(scheduler),
            forgetResume = forgetResume,
        ).create()
    }

    private fun unreachableTmdb(): TmdbRepository =
        TmdbRepository(
            HttpClient(
                MockEngine(
                    MockEngineConfig().apply {
                        dispatcher = UnconfinedTestDispatcher(scheduler)
                        addHandler { throw IOException("TMDB unavailable") }
                    },
                ),
            ) {
                install(ContentNegotiation) {
                    json(Json { ignoreUnknownKeys = true })
                }
            },
        )

    private fun episode(
        id: String,
        series: String,
        title: String = "某剧",
        server: SavedServer = ONE,
    ) = HomeResumeEntry(media(id, title, type = "Episode", posterItemId = series), server)

    private fun movie(
        id: String,
        title: String,
        server: SavedServer = ONE,
    ) = HomeResumeEntry(media(id, title, type = "Movie", posterItemId = id), server)

    private fun media(
        id: String,
        title: String,
        type: String,
        posterItemId: String,
    ) = MediaItem(
        id = id,
        title = title,
        subtitle = null,
        type = type,
        posterItemId = posterItemId,
        posterTag = null,
        backdropItemId = null,
        backdropTag = null,
        playedPercentage = null,
    )

    private companion object {
        val ONE = SavedServer("one", "http://one", "One", "u", "User", "token")
        val TWO = SavedServer("two", "http://two", "Two", "u", "User", "token")
    }
}
