package com.yfuse.feature.detail

import app.cash.turbine.test
import com.arkivanov.mvikotlin.extensions.coroutines.labels
import com.arkivanov.mvikotlin.extensions.coroutines.states
import com.arkivanov.mvikotlin.main.store.DefaultStoreFactory
import com.russhwolf.settings.MapSettings
import com.yfuse.core.data.PlaybackProgressProjection
import com.yfuse.core.data.PlaybackTrackRequest
import com.yfuse.core.data.dto.toMediaDetail
import com.yfuse.core.model.SavedServer
import com.yfuse.core.sync.ServerSyncManager
import com.yfuse.core.sync.playback.PlaybackSyncStore
import com.yfuse.feature.json
import com.yfuse.feature.testRegistry
import com.yfuse.feature.testRepo
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.io.IOException
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

class DetailStoreTest {
    @Test
    fun fresh_metadata_does_not_reset_a_user_selection_and_partial_sources_stay_loading() {
        val server = SavedServer("one", "http://one", "Server", "u", "User", "token")
        val detail =
            com.yfuse.core.data.dto
                .BaseItemDto(Id = "e1", Name = "Old", Type = "Episode")
                .toMediaDetail()
        val original =
            DetailState(
                detail = detail,
                server = server,
                playTarget = detail,
                selectedVersionId = "second",
                selectedEpisodeId = "e2",
            )
        val refreshed =
            with(DetailReducer) { original.reduce(DetailMsg.Refreshed(detail.copy(title = "Fresh"), server)) }
        assertEquals("Fresh", refreshed.detail?.title)
        assertEquals("second", refreshed.selectedVersionId)
        assertEquals("e2", refreshed.selectedEpisodeId)
        assertEquals(detail, refreshed.playTarget)
        val partial = with(DetailReducer) { refreshed.reduce(DetailMsg.SourcesLoaded(emptyList(), complete = false)) }
        assertTrue(partial.sourcesLoading)
        val finished = with(DetailReducer) { partial.reduce(DetailMsg.SourcesLoaded(emptyList())) }
        assertEquals(false, finished.sourcesLoading)
    }

    private lateinit var testPlaybackTrackRequest: PlaybackTrackRequest
    private lateinit var testSyncManager: ServerSyncManager
    private val realTimeWaitDispatcher = Dispatchers.Default.limitedParallelism(1)

    private suspend fun <T> awaitRealTime(block: suspend () -> T): T =
        withContext(realTimeWaitDispatcher) {
            withTimeout(10.seconds) { block() }
        }

    @BeforeTest
    fun setUp() {
        val syncRegistry = testRegistry()
        val syncRepo = testRepo(dispatcher = Dispatchers.Unconfined) { json("{}") }
        testPlaybackTrackRequest = PlaybackTrackRequest()
        testSyncManager = ServerSyncManager(syncRepo, syncRegistry, MapSettings())
        startKoin {
            modules(
                module {
                    single { testPlaybackTrackRequest }
                    single { testSyncManager }
                },
            )
        }
    }

    @AfterTest
    fun tearDown() {
        stopKoin()
    }

    @Test
    fun fresh_cached_detail_skips_the_request_until_retry_and_keeps_selected_version() =
        runTest {
            val refreshStarted = CompletableDeferred<Unit>()
            val releaseRefresh = CompletableDeferred<Unit>()
            val registry =
                testRegistry().apply {
                    addOrUpdate(SavedServer("one", "http://one", "Server", "u", "user", "token"))
                }
            var detailRequests = 0
            val repo =
                testRepo(dispatcher = Dispatchers.Unconfined) { request ->
                    if (request.url.encodedPath.endsWith("/Items/m1")) {
                        detailRequests++
                        if (detailRequests > 1) {
                            refreshStarted.complete(Unit)
                            releaseRefresh.await()
                            json(MOVIE_ONE.replace("电影", "更新后的电影"))
                        } else {
                            json(MOVIE_ONE)
                        }
                    } else {
                        json("""{"Items":[]}""")
                    }
                }
            val server = requireNotNull(registry.serverById("one"))
            val cached = repo.itemDetail(server, "m1", includeInheritedPeople = false).getOrThrow()
            val store =
                DetailStoreFactory(
                    DefaultStoreFactory(),
                    repo,
                    registry,
                    "m1",
                    "one",
                    mainContext = Dispatchers.Unconfined,
                    playbackTrackRequest = testPlaybackTrackRequest,
                    syncManager = testSyncManager,
                ).create()
            try {
                assertEquals(cached.title, store.state.detail?.title)
                assertEquals("m1", store.state.playTarget?.id)
                assertEquals(false, store.state.loading)
                assertEquals(false, store.state.selectionLoading)
                assertEquals(1, detailRequests)
                store.accept(DetailIntent.SelectVersion("v2"))
                assertEquals("v2", store.state.selectedVersionId)
                store.accept(DetailIntent.Retry)
                refreshStarted.await()
                releaseRefresh.complete(Unit)
                store.states.first { it.detail?.title == "更新后的电影" }
                assertEquals("v2", store.state.selectedVersionId)
                assertEquals("m1", store.state.playTarget?.id)
            } finally {
                releaseRefresh.complete(Unit)
                store.dispose()
            }
        }

    @Test
    fun initial_series_catalog_retries_transient_failure_before_failing() =
        runTest {
            val seasonAttempts = AtomicInteger()
            val store =
                seriesStore(
                    beforeFirstSeasons = {
                        if (seasonAttempts.incrementAndGet() == 1) {
                            throw IOException("transient reset")
                        }
                    },
                    mainContext = UnconfinedTestDispatcher(testScheduler),
                )
            try {
                advanceUntilIdle()
                assertEquals(2, seasonAttempts.get())
                assertEquals(listOf("e1", "e2"), store.state.episodes.map { it.id })
                assertNull(store.state.episodesError)
                assertEquals(false, store.state.episodesLoading)
            } finally {
                store.dispose()
            }
        }

    @Test
    fun series_source_enrichment_preserves_previously_discovered_servers_while_loading() =
        runTest {
            val releasePlayTarget = CompletableDeferred<Unit>()
            val secondEnrichmentStarted = CompletableDeferred<Unit>()
            val releaseSecondEnrichment = CompletableDeferred<Unit>()
            val store =
                seriesStore(
                    includeSecondSource = true,
                    beforeInitialEpisodes = { releasePlayTarget.await() },
                    beforeSecondEpisodes = {
                        secondEnrichmentStarted.complete(Unit)
                        releaseSecondEnrichment.await()
                    },
                    mainContext = UnconfinedTestDispatcher(testScheduler),
                )
            try {
                runCurrent()
                assertEquals(
                    setOf("one", "two"),
                    store.state.sources
                        .map { it.serverId }
                        .toSet(),
                )
                releasePlayTarget.complete(Unit)
                secondEnrichmentStarted.await()
                assertTrue(store.state.sources.any { it.serverId == "two" && it.reachable && it.itemId == "s2" })
                releaseSecondEnrichment.complete(Unit)
                advanceUntilIdle()
                assertEquals(
                    setOf("one", "two"),
                    store.state.sources
                        .map { it.serverId }
                        .toSet(),
                )
                assertEquals(false, store.state.sourcesLoading)
            } finally {
                releasePlayTarget.complete(Unit)
                releaseSecondEnrichment.complete(Unit)
                store.dispose()
            }
        }

    @Test
    fun episode_content_and_play_button_do_not_wait_for_inherited_cast() =
        runTest {
            val castRequest = CompletableDeferred<Unit>()
            val finishCast = CompletableDeferred<Unit>()
            val registry =
                testRegistry().apply {
                    addOrUpdate(SavedServer("one", "http://one", "主库", "u", "user", "tok1"))
                }
            val repo =
                testRepo(dispatcher = Dispatchers.Unconfined) { request ->
                    when {
                        request.url.encodedPath.endsWith("/Items/e1") -> json(EPISODE_ONE)
                        request.url.encodedPath.endsWith("/Items/s1") -> {
                            castRequest.complete(Unit)
                            finishCast.await()
                            json("""{"Id":"s1","Name":"剧集","People":[{"Id":"p1","Name":"演员"}]}""")
                        }
                        else -> json("""{"Items":[]}""")
                    }
                }
            val store =
                DetailStoreFactory(
                    DefaultStoreFactory(),
                    repo,
                    registry,
                    "e1",
                    "one",
                    mainContext = Dispatchers.Unconfined,
                    playbackTrackRequest = testPlaybackTrackRequest,
                    syncManager = testSyncManager,
                ).create()
            try {
                castRequest.await()
                assertEquals("e1", store.state.detail?.id)
                assertEquals("e1", store.state.playTarget?.id)
                assertEquals(false, store.state.loading)
                assertEquals(false, store.state.selectionLoading)
                assertTrue(
                    store.state.detail
                        ?.people
                        .isNullOrEmpty(),
                )
                finishCast.complete(Unit)
                store.states.first { it.detail?.people?.isNotEmpty() == true }
                assertEquals(
                    "演员",
                    store.state.detail
                        ?.people
                        ?.single()
                        ?.name,
                )
            } finally {
                store.dispose()
            }
        }

    @Test
    fun version_selects_first_and_selected_version_plays() {
        runTest {
            val store = movieStore()
            store.states.first { it.playTarget?.id == "m1" && it.sources.size == 2 }

            store.labels.test {
                store.accept(DetailIntent.SelectVersion("v2"))
                assertEquals("v2", store.state.selectedVersionId)
                expectNoEvents()

                store.accept(DetailIntent.SelectVersion("v2"))
                assertEquals(
                    DetailLabel.Play("one", "m1", 40_000_000L, "v2"),
                    awaitItem(),
                )
                cancelAndConsumeRemainingEvents()
            }
            store.dispose()
        }
    }

    @Test
    fun resource_selection_updates_main_play_target_before_playing() {
        runTest {
            val store = movieStore()
            store.states.first { it.playTarget?.id == "m1" && it.sources.size == 2 }

            store.labels.test(timeout = 10.seconds) {
                store.accept(DetailIntent.SelectSource("two", "m2"))
                store.states.first { !it.selectionLoading && it.playTarget?.id == "m2" }

                assertEquals("two", store.state.playServer?.id)
                assertEquals("two", store.state.server?.id)
                assertEquals("m2", store.state.detail?.id)
                assertEquals("m2", store.state.playSourceDetail?.id)
                assertEquals("w1", store.state.selectedVersionId)
                assertEquals(90_000_000L, store.state.playPositionTicks)
                expectNoEvents()

                store.accept(DetailIntent.SelectSource("two", "m2"))
                assertEquals(
                    DetailLabel.Play("two", "m2", 90_000_000L, "w1"),
                    awaitItem(),
                )
                cancelAndConsumeRemainingEvents()
            }
            store.dispose()
        }
    }

    @Test
    fun quality_sorting_does_not_replace_the_current_server_as_the_default_selection() =
        runTest {
            val lowQualityCurrent =
                MOVIE_ONE
                    .replace("Height\":2160", "Height\":480")
                    .replace("Height\":1080", "Height\":360")
            val store = movieStore(movieOneBody = lowQualityCurrent)
            store.states.first { it.playTarget?.id == "m1" && it.sources.size == 2 }

            assertEquals(
                "two",
                store.state.sources
                    .bestSourcesFirst()
                    .first()
                    .serverId,
            )
            assertEquals("one", store.state.selectedSourceServerId)
            assertEquals("m1", store.state.selectedSourceItemId)
            assertEquals("one", store.state.playServer?.id)
            store.dispose()
        }

    @Test
    fun resource_selection_retries_transient_connection_failures_then_succeeds() =
        runTest {
            val attempts = AtomicInteger()
            val store =
                movieStore(
                    m2DetailFailure = {
                        IOException("server closed the connection")
                            .takeIf { attempts.incrementAndGet() < 3 }
                    },
                    mainContext = UnconfinedTestDispatcher(testScheduler),
                )
            store.states.first { it.playTarget?.id == "m1" && it.sources.size == 2 }

            store.accept(DetailIntent.SelectSource("two", "m2"))
            store.states.first { !it.selectionLoading && it.playTarget?.id == "m2" }

            assertEquals(3, attempts.get())
            assertEquals("two", store.state.playServer?.id)
            assertNull(store.state.actionMessage)
            store.dispose()
        }

    @Test
    fun resource_selection_stops_after_bounded_network_retries() =
        runTest {
            val attempts = AtomicInteger()
            val store =
                movieStore(
                    m2DetailFailure = {
                        attempts.incrementAndGet()
                        IOException("server closed the connection")
                    },
                    mainContext = UnconfinedTestDispatcher(testScheduler),
                )
            store.states.first { it.playTarget?.id == "m1" && it.sources.size == 2 }

            store.accept(DetailIntent.SelectSource("two", "m2"))
            store.states.first { !it.selectionLoading && it.sourceFailure != null }

            assertEquals(3, attempts.get())
            assertEquals("one", store.state.selectedSourceServerId)
            assertEquals("m1", store.state.selectedSourceItemId)
            assertNull(store.state.actionMessage)
            assertEquals(SourceSelectionFailure.NetworkUnavailable, store.state.sourceFailure)
            assertEquals(
                "资源服务器暂时无法连接，已保留当前播放版本",
                store.state.sourceFailure?.toDetailMessage(),
            )
            store.dispose()
        }

    @Test
    fun resource_selection_does_not_retry_a_cloudflare_access_block() =
        runTest {
            val attempts = AtomicInteger()
            val store =
                movieStore(
                    m2DetailFailure = {
                        attempts.incrementAndGet()
                        null
                    },
                    m2CloudflareBlocked = true,
                    mainContext = UnconfinedTestDispatcher(testScheduler),
                )
            store.states.first { it.playTarget?.id == "m1" && it.sources.size == 2 }

            store.accept(DetailIntent.SelectSource("two", "m2"))
            store.states.first { !it.selectionLoading && it.sourceFailure != null }

            assertEquals(1, attempts.get())
            assertNull(store.state.actionMessage)
            assertEquals(
                SourceSelectionFailure.AccessDenied(provider = "Cloudflare"),
                store.state.sourceFailure,
            )
            assertEquals(
                "访问被 Cloudflare 拦截，请更换网络或联系服务器管理员",
                store.state.sourceFailure?.toDetailMessage(),
            )
            store.dispose()
        }

    @Test
    fun tapping_a_pending_resource_again_queues_play_after_resolution() =
        runTest {
            val started = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val store =
                movieStore(
                    beforeM2Detail = {
                        started.complete(Unit)
                        release.await()
                    },
                )
            store.states.first { it.playTarget?.id == "m1" && it.sources.size == 2 }

            store.labels.test {
                store.accept(DetailIntent.SelectSource("two", "m2"))
                started.await()
                store.accept(DetailIntent.SelectSource("two", "m2"))
                if (store.state.actionMessage == null) {
                    store.states.first {
                        it.actionMessage == "正在切换资源，完成后将自动播放"
                    }
                }
                assertEquals("正在切换资源，完成后将自动播放", store.state.actionMessage)
                assertTrue(store.state.resolvingPlay)

                release.complete(Unit)
                assertEquals(
                    DetailLabel.Play("two", "m2", 90_000_000L, "w1"),
                    awaitItem(),
                )
                assertTrue(!store.state.resolvingPlay)
                cancelAndConsumeRemainingEvents()
            }
            store.dispose()
        }

    @Test
    fun initial_playback_enrichment_only_spins_after_play_is_requested() =
        runBlocking {
            val started = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val store =
                seriesStore(
                    beforeInitialEpisodes = {
                        started.complete(Unit)
                        release.await()
                    },
                )
            try {
                awaitRealTime { started.await() }
                assertTrue(store.state.selectionLoading)
                assertTrue(!store.state.resolvingPlay)

                store.labels.test(timeout = 10.seconds) {
                    store.accept(DetailIntent.Play)
                    assertTrue(store.state.resolvingPlay)
                    release.complete(Unit)
                    assertEquals(
                        DetailLabel.Play("one", "e1", 10_000_000L, "ev1"),
                        awaitItem(),
                    )
                    assertTrue(!store.state.resolvingPlay)
                    assertTrue(!store.state.sourcesLoading)
                    com.yfuse.core.playback.PlaybackLaunchTimings
                        .find("one", "e1")
                        ?.stage("first_video_output", output = true)
                    store.states.first { it.sources.isNotEmpty() }
                    cancelAndConsumeRemainingEvents()
                }
            } finally {
                release.complete(Unit)
                store.dispose()
            }
        }

    @Test
    fun playback_resolution_has_a_deadline_and_clears_the_spinner() =
        runTest {
            var initialRequests = 0
            val store =
                seriesStore(
                    beforeInitialEpisodes = {
                        initialRequests++
                        awaitCancellation()
                    },
                    playbackResolutionTimeoutMs = 50L,
                    mainContext = UnconfinedTestDispatcher(testScheduler),
                )
            try {
                store.states.first { it.detail != null && !it.selectionLoading }
                assertTrue(!store.state.resolvingPlay)
                assertTrue(!store.state.sourcesLoading)

                store.accept(DetailIntent.Play)
                store.states.first { it.actionMessage == "播放信息加载超时，请检查网络后重试" }

                assertTrue(!store.state.resolvingPlay)
                assertEquals(1, initialRequests)
            } finally {
                store.dispose()
            }
        }

    @Test
    fun history_shows_the_parent_series_and_keeps_the_recorded_season_and_episode() =
        runTest {
            val store =
                seriesStore(
                    historyId = "e3",
                    seasonTwoEpisodesFailure = { null },
                    mainContext = UnconfinedTestDispatcher(testScheduler),
                )
            try {
                val ready = store.states.first { it.playTarget != null && !it.episodesLoading }
                assertEquals("s1", ready.detail?.id)
                assertEquals("season2", ready.selectedSeasonId)
                assertEquals("e3", ready.selectedEpisodeId)
                assertEquals("e3", ready.playTarget?.id)
            } finally {
                store.dispose()
            }
        }

    @Test
    fun cached_resume_episode_without_files_fetches_playback_fields_before_publishing_target() =
        runTest {
            var playbackFieldRequests = 0
            val store =
                seriesStore(
                    seedLightEpisodeSnapshot = true,
                    onFirstEpisodeDetail = { fields ->
                        if (fields?.contains("MediaSources") == true) playbackFieldRequests++
                    },
                    mainContext = UnconfinedTestDispatcher(testScheduler),
                )
            try {
                val ready = store.states.first { it.playTarget?.versions?.isNotEmpty() == true }
                assertEquals("e1", ready.playTarget?.id)
                assertEquals(
                    "ev1",
                    ready.playTarget
                        ?.versions
                        ?.singleOrNull()
                        ?.id,
                )
                assertEquals(1, playbackFieldRequests)
            } finally {
                store.dispose()
            }
        }

    @Test
    fun slow_resume_does_not_block_lists_and_late_result_confirms_the_episode() =
        runTest {
            val store =
                seriesStore(
                    includeSecondSource = true,
                    beforeInitialEpisodes = { delay(6_000L) },
                    mainContext = UnconfinedTestDispatcher(testScheduler),
                )
            try {
                runCurrent()
                assertEquals(2, store.state.episodes.size)
                assertEquals(2, store.state.sources.size)
                assertTrue(!store.state.sourcesLoading)
                assertNull(store.state.playTarget)
                assertEquals(
                    "已收录",
                    store.state.sources
                        .first { it.serverId == "two" }
                        .source
                        ?.quality,
                )
                advanceTimeBy(5_001)
                assertTrue(!store.state.selectionLoading)
                assertNull(store.state.playTarget)
                advanceUntilIdle()
                assertEquals("e1", store.state.playTarget?.id)
                assertTrue(!store.state.sourcesLoading)
                val alternate = store.state.sources.single { it.serverId == "two" }
                assertTrue(alternate.source?.let { it.quality != "已收录" } == true)
                assertEquals(listOf("e1", "e2"), store.state.episodes.map { it.id })
            } finally {
                store.dispose()
            }
        }

    @Test
    fun choosing_episode_while_resume_is_pending_keeps_the_new_episode_and_its_resources() =
        runTest {
            val release = CompletableDeferred<Unit>()
            val store =
                seriesStore(
                    includeSecondSource = true,
                    beforeInitialEpisodes = { release.await() },
                    mainContext = UnconfinedTestDispatcher(testScheduler),
                )
            try {
                store.states.first { it.episodes.size == 2 && it.sources.size == 2 }
                store.accept(DetailIntent.SelectEpisode("e2", 0L))
                store.states.first { it.playTarget?.id == "e2" && !it.sourcesLoading }
                release.complete(Unit)
                advanceUntilIdle()
                assertEquals("e2", store.state.selectedEpisodeId)
                assertEquals("e2", store.state.playTarget?.id)
                assertNull(
                    store.state.sources
                        .first { it.serverId == "two" }
                        .source,
                )
            } finally {
                release.complete(Unit)
                store.dispose()
            }
        }

    @Test
    fun browsing_another_season_while_resume_is_pending_keeps_that_season() =
        runTest {
            val release = CompletableDeferred<Unit>()
            val store =
                seriesStore(
                    beforeInitialEpisodes = { release.await() },
                    seasonTwoEpisodesFailure = { null },
                    mainContext = UnconfinedTestDispatcher(testScheduler),
                )
            try {
                store.states.first { it.episodes.size == 2 }
                store.accept(DetailIntent.SelectSeason("season2"))
                store.states.first { it.listedSeasonId == "season2" }
                release.complete(Unit)
                advanceUntilIdle()
                assertEquals("e1", store.state.playTarget?.id)
                assertEquals("season2", store.state.selectedSeasonId)
                assertEquals(listOf("e3"), store.state.episodes.map { it.id })
            } finally {
                release.complete(Unit)
                store.dispose()
            }
        }

    @Test
    fun resource_retry_recovers_the_alternate_library_while_resume_remains_unavailable() =
        runTest {
            var alternateOffline = true
            var seasonRequests = 0
            val store =
                seriesStore(
                    includeSecondSource = true,
                    beforeInitialEpisodes = { awaitCancellation() },
                    beforeFirstSeasons = { seasonRequests++ },
                    beforeSecondSourceLookup = { if (alternateOffline) error("library unavailable") },
                    mainContext = UnconfinedTestDispatcher(testScheduler),
                )
            try {
                advanceUntilIdle()
                assertNull(store.state.playTarget)
                assertTrue(store.state.sourcesError != null)
                assertEquals(2, store.state.episodes.size)
                alternateOffline = false
                store.accept(DetailIntent.RetrySources)
                advanceUntilIdle()
                assertNull(store.state.sourcesError)
                assertEquals(
                    "s2",
                    store.state.sources
                        .single { it.serverId == "two" }
                        .itemId,
                )
                assertNull(store.state.playTarget)
                assertEquals(1, seasonRequests)
            } finally {
                store.dispose()
            }
        }

    @Test
    fun retrying_a_failed_episode_directory_only_reloads_that_directory() =
        runTest {
            var seasonsRequests = 0
            var targetRequests = 0
            val store =
                seriesStore(
                    beforeFirstSeasons = {
                        if (++seasonsRequests == 1) error("season catalog unavailable")
                    },
                    beforeInitialEpisodes = { targetRequests++ },
                    mainContext = UnconfinedTestDispatcher(testScheduler),
                )
            try {
                store.states.first { it.episodesError != null && it.playTarget?.id == "e1" }
                assertTrue(!store.state.episodesLoading)
                assertTrue(store.state.sources.isNotEmpty())
                store.accept(DetailIntent.RetryEpisodes)
                store.states.first { it.episodes.size == 2 && it.episodesError == null }
                assertEquals(2, seasonsRequests)
                assertEquals(1, targetRequests)
            } finally {
                store.dispose()
            }
        }

    @Test
    fun late_playback_resolution_is_reused_by_the_play_tap() =
        runTest {
            val release = CompletableDeferred<Unit>()
            var initialRequests = 0
            val store =
                seriesStore(
                    beforeInitialEpisodes = { release.await() },
                    onFirstEpisodesRequest = { if (it == null) initialRequests++ },
                    playbackResolutionTimeoutMs = 50L,
                    mainContext = UnconfinedTestDispatcher(testScheduler),
                )
            try {
                store.states.first { it.detail != null && !it.selectionLoading }
                release.complete(Unit)
                testScheduler.runCurrent()
                store.labels.test {
                    store.accept(DetailIntent.Play)
                    assertEquals(DetailLabel.Play("one", "e1", 10_000_000L, "ev1"), awaitItem())
                    assertEquals(1, initialRequests)
                    cancelAndConsumeRemainingEvents()
                }
            } finally {
                release.complete(Unit)
                store.dispose()
            }
        }

    @Test
    fun newer_failed_resource_switch_keeps_the_last_committed_source() =
        runTest {
            val firstStarted = CompletableDeferred<Unit>()
            val firstCancelled = CompletableDeferred<Unit>()
            var thirdAttempts = 0
            val store =
                movieStore(
                    includeThirdSource = true,
                    beforeM2Detail = {
                        firstStarted.complete(Unit)
                        try {
                            awaitCancellation()
                        } finally {
                            firstCancelled.complete(Unit)
                        }
                    },
                    m3DetailFailure = {
                        thirdAttempts++
                        IOException("third server disconnected")
                    },
                )
            store.states.first { it.playTarget?.id == "m1" && it.sources.size == 3 }

            store.accept(DetailIntent.SelectSource("two", "m2"))
            firstStarted.await()
            store.accept(DetailIntent.SelectSource("three", "m3"))
            firstCancelled.await()
            store.states.first { !it.selectionLoading && it.sourceFailure != null }

            assertEquals(3, thirdAttempts)
            assertEquals(SourceSelectionFailure.NetworkUnavailable, store.state.sourceFailure)
            assertEquals("one", store.state.selectedSourceServerId)
            assertEquals("m1", store.state.selectedSourceItemId)
            assertEquals("one", store.state.playServer?.id)
            assertEquals("m1", store.state.playTarget?.id)
            store.dispose()
        }

    @Test
    fun stalled_resource_switch_has_a_wall_clock_deadline() =
        runTest {
            val started = CompletableDeferred<Unit>()
            val store =
                movieStore(
                    beforeM2Detail = {
                        started.complete(Unit)
                        awaitCancellation()
                    },
                    sourceSelectionTimeoutMs = 50L,
                )
            store.states.first { it.playTarget?.id == "m1" && it.sources.size == 2 }

            store.accept(DetailIntent.SelectSource("two", "m2"))
            started.await()
            store.states.first { !it.selectionLoading && it.sourceFailure != null }

            assertEquals(SourceSelectionFailure.Timeout, store.state.sourceFailure)
            assertEquals(
                "资源切换等待超时，请检查网络后再试",
                store.state.sourceFailure?.toDetailMessage(),
            )
            assertEquals("m1", store.state.playTarget?.id)
            store.dispose()
        }

    @Test
    fun changing_version_clears_track_choice_missing_from_new_file() {
        runTest {
            val store = movieStore()
            store.states.first { it.playTarget?.id == "m1" }

            store.accept(DetailIntent.SelectAudioLanguage("英语"))
            store.accept(DetailIntent.SelectVersion("v2"))

            assertEquals("v2", store.state.selectedVersionId)
            assertNull(store.state.preferredAudioLanguage)
            store.dispose()
        }
    }

    @Test
    fun episode_selects_first_and_selected_episode_plays_its_version() {
        runTest {
            val store = seriesStore()
            if (store.state.playTarget?.id != "e1" || store.state.episodes.size != 2) {
                store.states.first { it.playTarget?.id == "e1" && it.episodes.size == 2 }
            }

            store.labels.test {
                store.accept(DetailIntent.SelectEpisode("e2", 20_000_000L))
                if (store.state.selectionLoading || store.state.playTarget?.id != "e2") {
                    store.states.first { !it.selectionLoading && it.playTarget?.id == "e2" }
                }

                assertEquals("ev2", store.state.selectedVersionId)
                assertEquals(20_000_000L, store.state.playPositionTicks)
                expectNoEvents()

                store.accept(DetailIntent.SelectEpisode("e2", 20_000_000L))
                assertEquals(
                    DetailLabel.Play("one", "e2", 20_000_000L, "ev2"),
                    awaitItem(),
                )
                cancelAndConsumeRemainingEvents()
            }
            store.dispose()
        }
    }

    @Test
    fun episode_cards_load_in_parallel_with_seasons_and_can_be_used_before_file_metadata() =
        runTest {
            val seasons = CompletableDeferred<Unit>()
            val files = CompletableDeferred<Unit>()
            var numberedRequests = 0
            val store =
                seriesStore(
                    seedLightEpisodeSnapshot = true,
                    beforeFirstSeasons = { seasons.await() },
                    onNumberedDirectory = { numberedRequests++ },
                    beforeSeasonFiles = { files.await() },
                    mainContext = UnconfinedTestDispatcher(testScheduler),
                )
            try {
                runCurrent()
                assertEquals(1, numberedRequests)
                val listed = store.states.first { it.episodes.size == 2 && !it.episodesLoading }
                assertTrue(
                    listed.episodes
                        .first()
                        .versions
                        .isEmpty(),
                )
                assertTrue(listed.episodesForDownload.isEmpty())
                assertEquals("season1", listed.listedSeasonId)
                seasons.complete(Unit)
                store.accept(DetailIntent.SelectEpisode("e2", 0L))
                store.states.first { it.playTarget?.id == "e2" }
                files.complete(Unit)
                val enriched =
                    store.states.first {
                        it.episodes
                            .first()
                            .versions
                            .isNotEmpty()
                    }
                assertEquals(
                    "ev1",
                    enriched.episodesForDownload
                        .first()
                        .versions
                        .first()
                        .id,
                )
                assertEquals("e2", enriched.selectedEpisodeId)
            } finally {
                seasons.complete(Unit)
                files.complete(Unit)
                store.dispose()
            }
        }

    @Test
    fun a_stalled_numbered_directory_falls_back_to_the_real_season_id() =
        runTest {
            val store =
                seriesStore(
                    onNumberedDirectory = { awaitCancellation() },
                    mainContext = UnconfinedTestDispatcher(testScheduler),
                )
            try {
                advanceUntilIdle()
                assertEquals(listOf("e1", "e2"), store.state.episodes.map { it.id })
                assertEquals("season1", store.state.listedSeasonId)
                assertNull(store.state.episodesError)
            } finally {
                store.dispose()
            }
        }

    @Test
    fun initial_series_play_target_does_not_wait_for_the_catalog() =
        runBlocking {
            val catalogStarted = CompletableDeferred<Unit>()
            val releaseCatalog = CompletableDeferred<Unit>()
            val store =
                seriesStore(
                    beforeFirstSeasons = {
                        catalogStarted.complete(Unit)
                        releaseCatalog.await()
                    },
                )
            try {
                catalogStarted.await()
                val ready = awaitRealTime { store.states.first { !it.selectionLoading } }

                assertEquals("e1", ready.playTarget?.id)
                assertTrue(ready.episodesLoading)
                store.labels.test(timeout = 10.seconds) {
                    store.accept(DetailIntent.Play)
                    assertEquals(
                        DetailLabel.Play("one", "e1", 10_000_000L, "ev1"),
                        awaitItem(),
                    )
                    cancelAndConsumeRemainingEvents()
                }
            } finally {
                releaseCatalog.complete(Unit)
                store.dispose()
            }
        }

    @Test
    fun initial_series_target_uses_its_own_directory_before_the_episode_list() =
        runTest {
            var episodeDirectoryRequests = 0
            val store =
                seriesStore(
                    onFirstEpisodesRequest = { episodeDirectoryRequests++ },
                    mainContext = UnconfinedTestDispatcher(testScheduler),
                )
            try {
                store.states.first { it.playTarget?.id == "e1" && it.episodes.size == 2 }

                assertEquals(2, episodeDirectoryRequests)
                assertEquals(listOf("e1", "e2"), store.state.episodes.map { it.id })
            } finally {
                store.dispose()
            }
        }

    @Test
    fun resource_comparison_reuses_the_resolved_current_version() =
        runTest {
            val lookupHosts = mutableListOf<String>()
            val store =
                movieStore(
                    onSourceLookup = { lookupHosts += it },
                    mainContext = UnconfinedTestDispatcher(testScheduler),
                )
            try {
                store.states.first { it.sources.size == 2 && !it.sourcesLoading }
                assertEquals(listOf("two"), lookupHosts)
                assertEquals(
                    "m1",
                    store.state.sources
                        .first { it.isCurrent }
                        .itemId,
                )
            } finally {
                store.dispose()
            }
        }

    @Test
    fun episode_selection_timeout_clears_loading_and_restores_the_committed_episode() =
        runTest {
            val store =
                seriesStore(
                    beforeEpisodeTwoDetail = { awaitCancellation() },
                    sourceSelectionTimeoutMs = 50L,
                    mainContext = UnconfinedTestDispatcher(testScheduler),
                )
            try {
                store.states.first { it.playTarget?.id == "e1" && it.episodes.size == 2 }

                store.accept(DetailIntent.SelectEpisode("e2", 20_000_000L))
                store.states.first { !it.selectionLoading && it.actionMessage != null }

                assertEquals("e1", store.state.playTarget?.id)
                assertEquals("e1", store.state.selectedEpisodeId)
                assertEquals("剧集切换等待超时，请检查网络后重试", store.state.actionMessage)
            } finally {
                store.dispose()
            }
        }

    @Test
    fun newer_episode_selection_cancels_the_old_request_without_leaking_loading() =
        runBlocking {
            val oldRequestStarted = CompletableDeferred<Unit>()
            val releaseOldRequest = CompletableDeferred<Unit>()
            val store =
                seriesStore(
                    beforeEpisodeTwoDetail = {
                        oldRequestStarted.complete(Unit)
                        releaseOldRequest.await()
                    },
                )
            try {
                awaitRealTime {
                    store.states.first { it.playTarget?.id == "e1" && it.episodes.size == 2 }
                }

                store.accept(DetailIntent.SelectEpisode("e2", 20_000_000L))
                oldRequestStarted.await()
                store.accept(DetailIntent.SelectEpisode("e1", 10_000_000L))
                awaitRealTime {
                    store.states.first {
                        !it.selectionLoading &&
                            it.playTarget?.id == "e1" &&
                            it.selectedEpisodeId == "e1"
                    }
                }

                releaseOldRequest.complete(Unit)
                assertEquals("e1", store.state.playTarget?.id)
                assertTrue(!store.state.selectionLoading)
            } finally {
                releaseOldRequest.complete(Unit)
                store.dispose()
            }
        }

    @Test
    fun play_while_episode_is_resolving_waits_for_and_plays_the_new_episode() =
        runBlocking {
            val started = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val store =
                seriesStore(
                    beforeEpisodeTwoDetail = {
                        started.complete(Unit)
                        release.await()
                    },
                )
            try {
                awaitRealTime {
                    store.states.first { it.playTarget?.id == "e1" && it.episodes.size == 2 }
                }

                store.labels.test(timeout = 10.seconds) {
                    store.accept(DetailIntent.SelectEpisode("e2", 20_000_000L))
                    started.await()
                    store.accept(DetailIntent.Play)
                    expectNoEvents()

                    release.complete(Unit)
                    assertEquals(
                        DetailLabel.Play("one", "e2", 20_000_000L, "ev2"),
                        awaitItem(),
                    )
                    assertEquals("e2", store.state.playTarget?.id)
                    cancelAndConsumeRemainingEvents()
                }
            } finally {
                release.complete(Unit)
                store.dispose()
            }
        }

    @Test
    fun favorite_state_survives_switching_to_another_episode() =
        runTest {
            val started = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val store =
                seriesStore(
                    beforeEpisodeTwoDetail = {
                        started.complete(Unit)
                        release.await()
                    },
                    mainContext = UnconfinedTestDispatcher(testScheduler),
                )
            try {
                store.states.first { it.playTarget?.id == "e1" && it.episodes.size == 2 }

                store.accept(DetailIntent.SelectEpisode("e2", 20_000_000L))
                started.await()
                store.accept(DetailIntent.ToggleFavorite)
                store.states.first { it.detail?.isFavorite == true }

                release.complete(Unit)
                store.states.first { !it.selectionLoading && it.playTarget?.id == "e2" }

                assertTrue(store.state.detail?.isFavorite == true)
                assertTrue(store.state.playSourceDetail?.isFavorite == true)
            } finally {
                release.complete(Unit)
                store.dispose()
            }
        }

    @Test
    fun player_selection_syncs_episode_and_version_together() {
        runTest {
            val store = seriesStore()
            if (store.state.playTarget?.id != "e1" || store.state.episodes.size != 2) {
                store.states.first { it.playTarget?.id == "e1" && it.episodes.size == 2 }
            }

            store.accept(
                DetailIntent.SyncPlaybackSelection(
                    serverId = "one",
                    itemId = "e2",
                    versionId = "ev2b",
                ),
            )
            if (
                store.state.selectionLoading ||
                store.state.playTarget?.id != "e2" ||
                store.state.selectedVersionId != "ev2b"
            ) {
                store.states.first {
                    !it.selectionLoading &&
                        it.playTarget?.id == "e2" &&
                        it.selectedVersionId == "ev2b"
                }
            }

            assertEquals("e2", store.state.selectedEpisodeId)
            assertEquals("ev2b", store.state.selectedVersionId)
            store.dispose()
        }
    }

    @Test
    fun cross_server_player_selection_commits_its_exact_episode_and_version() =
        runTest {
            val store =
                seriesStore(
                    includeSecondSource = true,
                    secondEpisodesBody = """{"Items":[$ALT_EPISODE_ONE,$ALT_EPISODE_NINE]}""",
                )
            store.states.first {
                it.playTarget?.id == "e1" && it.episodes.size == 2 && it.sources.size == 2
            }

            store.accept(
                DetailIntent.SyncPlaybackSelection(
                    serverId = "two",
                    itemId = "ae9",
                    versionId = "aev9",
                ),
            )
            store.states.first {
                !it.selectionLoading &&
                    it.playServer?.id == "two" &&
                    it.playTarget?.id == "ae9"
            }

            assertEquals("two", store.state.server?.id)
            assertEquals("s2", store.state.detail?.id)
            assertEquals("s2", store.state.playSourceDetail?.id)
            assertEquals("ae9", store.state.selectedEpisodeId)
            assertEquals("aev9", store.state.selectedVersionId)
            assertEquals(listOf("ae1", "ae9"), store.state.episodes.map { it.id })
            store.dispose()
        }

    @Test
    fun server_switch_during_episode_resolution_keeps_the_newly_selected_coordinate() =
        runTest {
            val started = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val store =
                seriesStore(
                    includeSecondSource = true,
                    beforeEpisodeTwoDetail = {
                        started.complete(Unit)
                        release.await()
                    },
                    secondEpisodesBody = """{"Items":[$ALT_EPISODE_ONE,$ALT_EPISODE_TWO]}""",
                )
            store.states.first {
                it.playTarget?.id == "e1" && it.episodes.size == 2 && it.sources.size == 2
            }

            store.accept(DetailIntent.SelectEpisode("e2", 20_000_000L))
            started.await()
            store.accept(DetailIntent.SelectSource("two", "s2"))
            store.states.first { !it.selectionLoading && it.playTarget?.id == "ae2" }
            release.complete(Unit)

            assertEquals("two", store.state.playServer?.id)
            assertEquals("ae2", store.state.selectedEpisodeId)
            assertEquals(1, store.state.playTarget?.seasonNumber)
            assertEquals(2, store.state.playTarget?.episodeNumber)
            store.dispose()
        }

    @Test
    fun stale_episode_response_cannot_commit_while_server_switch_is_resolving() =
        runTest {
            val oldEpisodeStarted = CompletableDeferred<Unit>()
            val releaseOldEpisode = CompletableDeferred<Unit>()
            val newServerStarted = CompletableDeferred<Unit>()
            val releaseNewServer = CompletableDeferred<Unit>()
            val switchingServer = AtomicBoolean(false)
            val store =
                seriesStore(
                    includeSecondSource = true,
                    beforeEpisodeTwoDetail = {
                        oldEpisodeStarted.complete(Unit)
                        releaseOldEpisode.await()
                    },
                    beforeSecondEpisodes = {
                        if (switchingServer.get()) {
                            newServerStarted.complete(Unit)
                            releaseNewServer.await()
                        }
                    },
                    secondEpisodesBody = """{"Items":[$ALT_EPISODE_ONE,$ALT_EPISODE_TWO]}""",
                )
            try {
                awaitRealTime {
                    store.states.first {
                        it.playTarget?.id == "e1" && it.episodes.size == 2 && it.sources.size == 2
                    }
                }

                store.accept(DetailIntent.SelectEpisode("e2", 20_000_000L))
                awaitRealTime { oldEpisodeStarted.await() }
                switchingServer.set(true)
                store.accept(DetailIntent.SelectSource("two", "s2"))
                awaitRealTime { newServerStarted.await() }

                // The old request finishes first. It must not make the page look ready or replace
                // the committed target while the explicitly chosen server is still resolving.
                releaseOldEpisode.complete(Unit)
                runCurrent()
                assertTrue(store.state.selectionLoading)
                assertEquals("one", store.state.playServer?.id)
                assertEquals("e1", store.state.playTarget?.id)

                releaseNewServer.complete(Unit)
                awaitRealTime { store.states.first { !it.selectionLoading } }
                assertEquals("two", store.state.playServer?.id)
                assertEquals("ae2", store.state.playTarget?.id)
                assertEquals("ae2", store.state.selectedEpisodeId)
            } finally {
                releaseOldEpisode.complete(Unit)
                releaseNewServer.complete(Unit)
                store.dispose()
            }
        }

    @Test
    fun episode_tap_during_server_switch_restarts_resolution_and_plays_new_coordinate() =
        runTest {
            val firstServerResolutionStarted = CompletableDeferred<Unit>()
            val releaseFirstResolution = CompletableDeferred<Unit>()
            var switchingServer = false
            var serverResolutionCalls = 0
            val store =
                seriesStore(
                    includeSecondSource = true,
                    beforeSecondEpisodes = {
                        if (switchingServer) {
                            serverResolutionCalls++
                            if (serverResolutionCalls == 1) {
                                firstServerResolutionStarted.complete(Unit)
                                releaseFirstResolution.await()
                            }
                        }
                    },
                    secondEpisodesBody = """{"Items":[$ALT_EPISODE_ONE,$ALT_EPISODE_TWO]}""",
                )
            store.states.first {
                it.playTarget?.id == "e1" && it.episodes.size == 2 && it.sources.size == 2
            }

            store.labels.test {
                switchingServer = true
                store.accept(DetailIntent.SelectSource("two", "s2"))
                firstServerResolutionStarted.await()

                // The source request started for episode 1. Choosing episode 2 must restart it
                // with the new coordinate; the following play tap waits for that exact target.
                store.accept(DetailIntent.SelectEpisode("e2", 20_000_000L))
                store.accept(DetailIntent.Play)
                releaseFirstResolution.complete(Unit)

                assertEquals(
                    DetailLabel.Play("two", "ae2", 0L, "aev2"),
                    awaitItem(),
                )
                assertTrue(serverResolutionCalls >= 2)
                assertEquals("two", store.state.playServer?.id)
                assertEquals("ae2", store.state.selectedEpisodeId)
                cancelAndConsumeRemainingEvents()
            }
            store.dispose()
        }

    @Test
    fun cross_server_episode_resolution_retries_and_keeps_the_same_coordinate() =
        runTest {
            var selectingSecond = false
            var resolvedSecondEpisode = false
            var selectionEpisodeAttempts = 0
            var secondNextUpCalls = 0
            val store =
                seriesStore(
                    includeSecondSource = true,
                    beforeSecondEpisodes = {
                        if (selectingSecond && !resolvedSecondEpisode) {
                            selectionEpisodeAttempts++
                            if (selectionEpisodeAttempts == 1) {
                                throw IOException("temporary episode catalog failure")
                            }
                        }
                    },
                    onSecondEpisodeDetail = { resolvedSecondEpisode = true },
                    onSecondNextUp = { secondNextUpCalls++ },
                )
            store.states.first {
                it.playTarget?.id == "e1" && it.episodes.size == 2 && it.sources.size == 2
            }

            selectingSecond = true
            store.accept(DetailIntent.SelectSource("two", "s2"))
            store.states.first { !it.selectionLoading && it.playTarget?.id == "ae1" }

            assertEquals(2, selectionEpisodeAttempts)
            assertEquals(0, secondNextUpCalls)
            assertEquals(1, store.state.playTarget?.seasonNumber)
            assertEquals(1, store.state.playTarget?.episodeNumber)
            assertEquals("two", store.state.playServer?.id)
            store.dispose()
        }

    @Test
    fun source_without_the_current_episode_does_not_fall_back_to_next_up() =
        runTest {
            var secondNextUpCalls = 0
            val store =
                seriesStore(
                    includeSecondSource = true,
                    secondEpisodesBody = """{"Items":[$ALT_EPISODE_NINE]}""",
                    onSecondNextUp = { secondNextUpCalls++ },
                )
            store.states.first {
                it.playTarget?.id == "e1" && it.episodes.size == 2 && it.sources.size == 2
            }

            store.accept(DetailIntent.SelectSource("two", "s2"))
            store.states.first { !it.selectionLoading && it.sourceFailure != null }

            assertEquals(0, secondNextUpCalls)
            assertEquals(
                SourceSelectionFailure.EpisodeMissing(season = 1, episode = 1),
                store.state.sourceFailure,
            )
            assertEquals("one", store.state.selectedSourceServerId)
            assertEquals("s1", store.state.selectedSourceItemId)
            assertEquals("e1", store.state.playTarget?.id)
            assertEquals(
                "该资源没有第 1 季第 1 集，请选择其他播放版本",
                store.state.sourceFailure?.toDetailMessage(),
            )
            store.dispose()
        }

    @Test
    fun browsing_a_season_retries_its_episodes_and_leaves_what_play_opens() =
        runTest {
            val attempts = AtomicInteger()
            val store =
                seriesStore(
                    seasonTwoEpisodesFailure = {
                        IOException("temporary catalog failure")
                            .takeIf { attempts.incrementAndGet() < 3 }
                    },
                    mainContext = UnconfinedTestDispatcher(testScheduler),
                )
            store.states.first { it.playTarget?.id == "e1" && it.episodes.size == 2 }

            store.accept(DetailIntent.SelectSeason("season2"))
            store.states.first { !it.episodesLoading && it.episodes.map { episode -> episode.id } == listOf("e3") }

            assertEquals(3, attempts.get())
            assertEquals("season2", store.state.selectedSeasonId)
            assertEquals("season2", store.state.listedSeasonId)
            // 继续播放 is still next-up's: browsing used to put 播放 on the season's first episode.
            assertTrue(!store.state.selectionLoading)
            assertEquals("e1", store.state.playTarget?.id)
            assertEquals("e1", store.state.selectedEpisodeId)
            assertEquals(10_000_000L, store.state.playPositionTicks)

            // Picking an episode is what moves 播放, and the browsed season stays on show.
            store.accept(DetailIntent.SelectEpisode("e3", 0L))
            store.states.first { !it.selectionLoading && it.playTarget?.id == "e3" }
            assertEquals("season2", store.state.selectedSeasonId)
            assertEquals(listOf("e3"), store.state.episodes.map { it.id })
            store.dispose()
        }

    @Test
    fun a_failed_season_after_one_still_loading_returns_to_the_season_on_show() =
        runTest {
            val seasonTwoStarted = CompletableDeferred<Unit>()
            val releaseSeasonTwo = CompletableDeferred<Unit>()
            val store =
                seriesStore(
                    seasonTwoEpisodesFailure = { null },
                    beforeSeasonTwoEpisodes = {
                        seasonTwoStarted.complete(Unit)
                        releaseSeasonTwo.await()
                    },
                    seasonThreeEpisodesFailure = { IOException("catalog unavailable") },
                    mainContext = UnconfinedTestDispatcher(testScheduler),
                )
            try {
                store.states.first { it.playTarget?.id == "e1" && it.episodes.size == 2 && !it.episodesLoading }

                store.accept(DetailIntent.SelectSeason("season2"))
                seasonTwoStarted.await()
                store.accept(DetailIntent.SelectSeason("season3"))
                store.states.first { !it.episodesLoading && it.actionMessage != null }

                // Not season 2, which never loaded: the episodes on show are still season 1's.
                assertEquals("season1", store.state.selectedSeasonId)
                assertEquals(listOf("e1", "e2"), store.state.episodes.map { it.id })

                // Season 2 answering late is no longer the season asked for.
                releaseSeasonTwo.complete(Unit)
                advanceUntilIdle()
                assertEquals("season1", store.state.selectedSeasonId)
                assertEquals(listOf("e1", "e2"), store.state.episodes.map { it.id })
            } finally {
                releaseSeasonTwo.complete(Unit)
                store.dispose()
            }
        }

    @Test
    fun marking_an_episode_keeps_the_listed_season_and_the_open_sheet() =
        runTest {
            val store =
                seriesStore(
                    seasonTwoEpisodesFailure = { null },
                    mainContext = UnconfinedTestDispatcher(testScheduler),
                )
            try {
                store.states.first { it.playTarget?.id == "e1" && it.episodes.size == 2 && !it.episodesLoading }
                store.accept(DetailIntent.SelectSeason("season2"))
                store.states.first { !it.episodesLoading && it.episodes.map { episode -> episode.id } == listOf("e3") }
                store.accept(DetailIntent.OpenProgressManager)
                store.accept(DetailIntent.ToggleProgressEpisode("e3"))

                store.accept(DetailIntent.MarkEpisodes(setOf("e3"), played = true))
                advanceUntilIdle()

                // 播放's target was asked for again; the season the rail and the sheet show was not
                // reloaded for next-up's, so the sheet's selection still names a row it lists.
                assertEquals("season2", store.state.selectedSeasonId)
                assertEquals(listOf("e3"), store.state.episodes.map { it.id })
                assertTrue(store.state.episodes.all { it.played })
                assertTrue(store.state.progressManagerOpen)
                assertEquals(setOf("e3"), store.state.progressSelection)
                assertEquals("e1", store.state.playTarget?.id)
            } finally {
                store.dispose()
            }
        }

    @Test
    fun exhausted_season_load_keeps_the_previous_episode_directory() =
        runTest {
            val attempts = AtomicInteger()
            val store =
                seriesStore(
                    seasonTwoEpisodesFailure = {
                        attempts.incrementAndGet()
                        IOException("catalog unavailable")
                    },
                    mainContext = UnconfinedTestDispatcher(testScheduler),
                )
            try {
                store.states.first { it.playTarget?.id == "e1" && it.episodes.size == 2 }

                store.accept(DetailIntent.SelectSeason("season2"))
                store.states.first { !it.episodesLoading && it.actionMessage != null }

                assertEquals(3, attempts.get())
                assertTrue(!store.state.episodesLoading)
                assertEquals("season1", store.state.selectedSeasonId)
                assertEquals(listOf("e1", "e2"), store.state.episodes.map { it.id })
                assertTrue(store.state.actionMessage?.isNotBlank() == true)
            } finally {
                store.dispose()
            }
        }

    @Test
    fun watchLaterMembershipRestoresAndCanBeRemoved() =
        runTest {
            var deletedEntryIds: String? = null
            val store =
                movieStore(
                    watchLaterEntryIds = listOf("entry-1", "entry-2"),
                    onWatchLaterDelete = { deletedEntryIds = it },
                    mainContext = UnconfinedTestDispatcher(testScheduler),
                )
            try {
                store.states.first { it.playTarget?.id == "m1" && !it.watchLaterBusy }
                assertTrue(store.state.watchLater)

                store.accept(DetailIntent.ToggleWatchLater)
                store.states.first { !it.watchLater && !it.watchLaterBusy }

                assertTrue(!store.state.watchLater)
                assertEquals("entry-1,entry-2", deletedEntryIds)
                assertNull(store.state.actionMessage)
            } finally {
                store.dispose()
            }
        }

    @Test
    fun initial_watch_later_lookup_is_not_presented_as_a_user_sync() =
        runBlocking {
            val started = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val store =
                movieStore(
                    beforeWatchLaterLookup = {
                        started.complete(Unit)
                        release.await()
                    },
                )
            try {
                awaitRealTime { started.await() }

                assertTrue(store.state.watchLaterLoading)
                assertTrue(!store.state.watchLaterMutating)

                release.complete(Unit)
                awaitRealTime { store.states.first { !it.watchLaterBusy } }
                assertTrue(!store.state.watchLaterMutating)
            } finally {
                release.complete(Unit)
                store.dispose()
            }
        }

    @Test
    fun failedWatchLaterRemovalRollsBackMembership() =
        runTest {
            val store =
                movieStore(
                    watchLaterEntryIds = listOf("entry-1"),
                    watchLaterDeleteFailure = { IOException("offline") },
                    mainContext = UnconfinedTestDispatcher(testScheduler),
                )
            try {
                store.states.first { it.playTarget?.id == "m1" && !it.watchLaterBusy }
                assertTrue(store.state.watchLater)

                store.accept(DetailIntent.ToggleWatchLater)
                store.states.first { !it.watchLaterBusy && it.actionMessage != null }

                assertTrue(store.state.watchLater)
                assertTrue(store.state.actionMessage?.isNotBlank() == true)
            } finally {
                store.dispose()
            }
        }

    private fun movieStore(
        m2DetailFailure: (() -> Throwable?)? = null,
        m2CloudflareBlocked: Boolean = false,
        beforeM2Detail: suspend () -> Unit = {},
        includeThirdSource: Boolean = false,
        m3DetailFailure: (() -> Throwable?)? = null,
        sourceSelectionTimeoutMs: Long = 45_000L,
        movieOneBody: String = MOVIE_ONE,
        watchLaterEntryIds: List<String> = emptyList(),
        watchLaterDeleteFailure: (() -> Throwable?)? = null,
        onWatchLaterDelete: (String?) -> Unit = {},
        beforeWatchLaterLookup: suspend () -> Unit = {},
        onSourceLookup: (String) -> Unit = {},
        mainContext: CoroutineDispatcher = Dispatchers.Unconfined,
    ): com.arkivanov.mvikotlin.core.store.Store<
        DetailIntent,
        DetailState,
        DetailLabel,
    > {
        val registry =
            testRegistry().apply {
                addOrUpdate(SavedServer("one", "http://one", "主库", "u", "user", "tok1"))
                addOrUpdate(SavedServer("two", "http://two", "备库", "u", "user", "tok2"))
                if (includeThirdSource) {
                    addOrUpdate(
                        SavedServer("three", "http://three", "第三库", "u", "user", "tok3"),
                    )
                }
            }
        val localProgress = PlaybackSyncStore(MapSettings()) { 1_000L }
        localProgress.seedServerProgressIfAbsent("one", "m1", positionMs = 4_000L, played = false)
        localProgress.seedServerProgressIfAbsent("two", "m2", positionMs = 9_000L, played = false)
        val repo =
            testRepo(
                dispatcher = mainContext,
                progressProjection = PlaybackProgressProjection(localProgress) { true },
            ) { request ->
                val host = request.url.host
                val path = request.url.encodedPath
                when {
                    path.endsWith("/Playlists/yfuse-watch-later/Items") -> {
                        if (request.method == HttpMethod.Delete) {
                            watchLaterDeleteFailure?.invoke()?.let { throw it }
                            onWatchLaterDelete(request.url.parameters["EntryIds"])
                            json("{}")
                        } else {
                            val items =
                                watchLaterEntryIds.joinToString(",") { entryId ->
                                    """{"Id":"m1","Name":"电影一","Type":"Movie","PlaylistItemId":"$entryId"}"""
                                }
                            json("""{"Items":[$items],"TotalRecordCount":${watchLaterEntryIds.size}}""")
                        }
                    }
                    request.url.parameters["IncludeItemTypes"] == "Playlist" &&
                        request.url.parameters["SearchTerm"] == "稍后观看" -> {
                        beforeWatchLaterLookup()
                        json(
                            if (watchLaterEntryIds.isEmpty()) {
                                """{"Items":[]}"""
                            } else {
                                """{"Items":[{"Id":"yfuse-watch-later","Name":"稍后观看","Type":"Playlist"}]}"""
                            },
                        )
                    }
                    path.endsWith("/Items/m1") -> json(movieOneBody)
                    path.endsWith("/Items/m2") -> {
                        beforeM2Detail()
                        m2DetailFailure?.invoke()?.let { throw it }
                        if (m2CloudflareBlocked) {
                            respond(
                                content =
                                    "<!doctype html><title>Cloudflare</title>" +
                                        "<p>Sorry, you have been blocked</p>",
                                status = HttpStatusCode.Forbidden,
                                headers = headersOf(HttpHeaders.ContentType, "text/html"),
                            )
                        } else {
                            json(MOVIE_TWO)
                        }
                    }
                    path.endsWith("/Items/m3") -> {
                        m3DetailFailure?.invoke()?.let { throw it }
                        json(MOVIE_THREE)
                    }
                    path.endsWith("/Similar") -> json("""{"Items":[]}""")
                    path.endsWith("/Items") -> {
                        if (request.url.parameters["SearchTerm"] == "电影" ||
                            request.url.parameters["AnyProviderIdEquals"] != null
                        ) {
                            onSourceLookup(host)
                        }
                        json(
                            if (host == "one") {
                                """{"Items":[$movieOneBody]}"""
                            } else if (host == "two") {
                                """{"Items":[$MOVIE_TWO]}"""
                            } else {
                                """{"Items":[$MOVIE_THREE]}"""
                            },
                        )
                    }
                    else -> json("{}")
                }
            }
        return DetailStoreFactory(
            DefaultStoreFactory(),
            repo,
            registry,
            itemId = "m1",
            serverId = "one",
            sourceSelectionTimeoutMs = sourceSelectionTimeoutMs,
            mainContext = mainContext,
            playbackTrackRequest = testPlaybackTrackRequest,
            syncManager = testSyncManager,
        ).create()
    }

    private fun seriesStore(
        historyId: String? = null,
        includeSecondSource: Boolean = false,
        seedLightEpisodeSnapshot: Boolean = false,
        onFirstEpisodeDetail: (String?) -> Unit = {},
        beforeEpisodeTwoDetail: suspend () -> Unit = {},
        beforeInitialEpisodes: suspend () -> Unit = {},
        onFirstEpisodesRequest: (String?) -> Unit = {},
        beforeFirstSeasons: suspend () -> Unit = {},
        onNumberedDirectory: suspend () -> Unit = {},
        beforeSeasonFiles: suspend () -> Unit = {},
        beforeSecondEpisodes: suspend () -> Unit = {},
        beforeSecondSourceLookup: () -> Unit = {},
        secondEpisodesBody: String = """{"Items":[$ALT_EPISODE_ONE]}""",
        onSecondEpisodeDetail: () -> Unit = {},
        onSecondNextUp: () -> Unit = {},
        seasonTwoEpisodesFailure: (() -> Throwable?)? = null,
        beforeSeasonTwoEpisodes: suspend () -> Unit = {},
        /** Lists a third season as well, whose episodes fail as this says. */
        seasonThreeEpisodesFailure: (() -> Throwable?)? = null,
        sourceSelectionTimeoutMs: Long = 45_000L,
        playbackResolutionTimeoutMs: Long = PLAYBACK_RESOLUTION_TIMEOUT_MS,
        mainContext: CoroutineDispatcher = Dispatchers.Unconfined,
    ): com.arkivanov.mvikotlin.core.store.Store<
        DetailIntent,
        DetailState,
        DetailLabel,
    > {
        val registry =
            testRegistry().apply {
                addOrUpdate(SavedServer("one", "http://one", "主库", "u", "user", "tok1"))
                if (includeSecondSource) {
                    addOrUpdate(SavedServer("two", "http://two", "备库", "u", "user", "tok2"))
                }
            }
        val seasons =
            buildList {
                add("""{"Id":"season1","Name":"第 1 季","IndexNumber":1}""")
                if (seasonTwoEpisodesFailure != null || seasonThreeEpisodesFailure != null) {
                    add("""{"Id":"season2","Name":"第 2 季","IndexNumber":2}""")
                }
                if (seasonThreeEpisodesFailure != null) {
                    add("""{"Id":"season3","Name":"第 3 季","IndexNumber":3}""")
                }
            }
        val localProgress = PlaybackSyncStore(MapSettings()) { 1_000L }
        localProgress.seedServerProgressIfAbsent("one", "e1", positionMs = 1_000L, played = false)
        localProgress.seedServerProgressIfAbsent("one", "e2", positionMs = 2_000L, played = false)
        localProgress.seedServerProgressIfAbsent("two", "ae1", positionMs = 3_000L, played = false)
        val repo =
            testRepo(
                dispatcher = mainContext,
                progressProjection = PlaybackProgressProjection(localProgress) { true },
            ) { request ->
                val host = request.url.host
                val path = request.url.encodedPath
                when {
                    path.endsWith("/Items/s1") -> json(SERIES)
                    path.endsWith("/Items/s2") -> json(SERIES_TWO)
                    path.endsWith("/Items/e1") -> {
                        val fields = request.url.parameters["Fields"]
                        onFirstEpisodeDetail(fields)
                        json(if (fields?.contains("MediaSources") == true) EPISODE_ONE else EPISODE_ONE_LIGHT)
                    }
                    path.endsWith("/Items/e2") -> {
                        beforeEpisodeTwoDetail()
                        json(EPISODE_TWO)
                    }
                    path.endsWith("/Items/e3") -> json(EPISODE_THREE)
                    path.endsWith("/Items/ae1") -> {
                        onSecondEpisodeDetail()
                        json(ALT_EPISODE_ONE)
                    }
                    path.endsWith("/Items/ae2") -> json(ALT_EPISODE_TWO)
                    path.endsWith("/Items/ae9") -> json(ALT_EPISODE_NINE)
                    path.endsWith("/Shows/NextUp") -> {
                        if (host == "two") {
                            onSecondNextUp()
                            json("""{"Items":[$ALT_EPISODE_NINE]}""")
                        } else {
                            json(
                                """{"Items":[{"Id":"e1","Name":"第一集","Type":"Episode",""" +
                                    """"UserData":{"PlaybackPositionTicks":10000000}}]}""",
                            )
                        }
                    }
                    path.endsWith("/Shows/s1/Seasons") -> {
                        beforeFirstSeasons()
                        json("""{"Items":[${seasons.joinToString(",")}]}""")
                    }
                    path.endsWith("/Shows/s2/Seasons") ->
                        json(
                            """{"Items":[{"Id":"aseason1","Name":"第 1 季","IndexNumber":1}]}""",
                        )
                    path.endsWith("/Shows/s1/Episodes") -> {
                        val coordinateLookup = request.url.parameters["Season"] != null
                        val withFiles = "MediaSources" in request.url.parameters["Fields"].orEmpty()
                        if (coordinateLookup && !withFiles) {
                            onNumberedDirectory()
                        }
                        if (withFiles && request.url.parameters["SeasonId"] != null) beforeSeasonFiles()
                        if (!coordinateLookup) {
                            onFirstEpisodesRequest(request.url.parameters["SeasonId"])
                        }
                        if (request.url.parameters["SeasonId"] == null && !coordinateLookup) {
                            beforeInitialEpisodes()
                        }
                        when (request.url.parameters["SeasonId"]) {
                            "season2" -> {
                                if (!withFiles) {
                                    beforeSeasonTwoEpisodes()
                                    seasonTwoEpisodesFailure?.invoke()?.let { throw it }
                                }
                                json("""{"Items":[$EPISODE_THREE]}""")
                            }
                            "season3" -> {
                                seasonThreeEpisodesFailure?.invoke()?.let { throw it }
                                json("""{"Items":[]}""")
                            }
                            else -> {
                                val first = if (coordinateLookup && !withFiles) EPISODE_ONE_LIGHT else EPISODE_ONE
                                json("""{"Items":[$first,$EPISODE_TWO]}""")
                            }
                        }
                    }
                    path.endsWith("/Shows/s2/Episodes") -> {
                        beforeSecondEpisodes()
                        json(secondEpisodesBody)
                    }
                    path.endsWith("/Similar") -> json("""{"Items":[]}""")
                    path.endsWith("/Items") -> {
                        if (host == "two") beforeSecondSourceLookup()
                        json(
                            if (host == "two") {
                                """{"Items":[$SERIES_TWO]}"""
                            } else {
                                """{"Items":[$SERIES]}"""
                            },
                        )
                    }
                    else -> json("{}")
                }
            }
        if (seedLightEpisodeSnapshot) {
            runBlocking {
                repo
                    .itemDetail(
                        registry.serverById("one")!!,
                        "e1",
                        includeInheritedPeople = false,
                        includePlaybackFields = false,
                    ).getOrThrow()
            }
        }
        return DetailStoreFactory(
            DefaultStoreFactory(),
            repo,
            registry,
            itemId = historyId ?: "s1",
            fromHistory = historyId != null,
            serverId = "one",
            sourceSelectionTimeoutMs = sourceSelectionTimeoutMs,
            playbackResolutionTimeoutMs = playbackResolutionTimeoutMs,
            mainContext = mainContext,
            playbackTrackRequest = testPlaybackTrackRequest,
            syncManager = testSyncManager,
        ).create()
    }

    private companion object {
        const val MOVIE_ONE =
            """{"Id":"m1","Name":"电影","Type":"Movie",""" +
                """"UserData":{"PlaybackPositionTicks":40000000},"MediaSources":[""" +
                """{"Id":"v1","Name":"原盘","MediaStreams":[""" +
                """{"Type":"Video","Height":2160},{"Type":"Audio","Language":"eng"}]},""" +
                """{"Id":"v2","Name":"压制","MediaStreams":[""" +
                """{"Type":"Video","Height":1080},{"Type":"Audio","Language":"chi"}]}]}"""

        const val MOVIE_TWO =
            """{"Id":"m2","Name":"电影","Type":"Movie",""" +
                """"UserData":{"PlaybackPositionTicks":90000000},"MediaSources":[""" +
                """{"Id":"w1","Name":"备库版本","MediaStreams":[""" +
                """{"Type":"Video","Height":720},{"Type":"Audio","Language":"chi"}]}]}"""

        const val MOVIE_THREE =
            """{"Id":"m3","Name":"电影","Type":"Movie",""" +
                """"UserData":{"PlaybackPositionTicks":0},"MediaSources":[""" +
                """{"Id":"x1","Name":"第三库版本","MediaStreams":[""" +
                """{"Type":"Video","Height":1080},{"Type":"Audio","Language":"chi"}]}]}"""

        const val SERIES =
            """{"Id":"s1","Name":"剧集","Type":"Series","ProviderIds":{"Tmdb":"1"}}"""

        const val SERIES_TWO =
            """{"Id":"s2","Name":"剧集","Type":"Series","ProviderIds":{"Tmdb":"1"}}"""

        const val EPISODE_ONE =
            """{"Id":"e1","Name":"第一集","Type":"Episode",""" +
                """"SeriesId":"s1","SeriesName":"剧集","ParentIndexNumber":1,""" +
                """"IndexNumber":1,"SeasonId":"season1",""" +
                """"UserData":{"PlaybackPositionTicks":10000000},"MediaSources":[""" +
                """{"Id":"ev1","Name":"第一集版本","MediaStreams":[""" +
                """{"Type":"Video","Height":1080}]}]}"""

        const val EPISODE_ONE_LIGHT =
            """{"Id":"e1","Name":"第一集","Type":"Episode",""" +
                """"SeriesId":"s1","SeriesName":"剧集","ParentIndexNumber":1,""" +
                """"IndexNumber":1,"SeasonId":"season1",""" +
                """"UserData":{"PlaybackPositionTicks":10000000}}"""

        const val EPISODE_TWO =
            """{"Id":"e2","Name":"第二集","Type":"Episode",""" +
                """"SeriesId":"s1","SeriesName":"剧集","ParentIndexNumber":1,""" +
                """"IndexNumber":2,"SeasonId":"season1",""" +
                """"UserData":{"PlaybackPositionTicks":20000000},"MediaSources":[""" +
                """{"Id":"ev2","Name":"第二集版本","MediaStreams":[""" +
                """{"Type":"Video","Height":2160}]},{"Id":"ev2b","Name":"第二集压制版",""" +
                """"MediaStreams":[{"Type":"Video","Height":1080}]}]}"""

        const val EPISODE_THREE =
            """{"Id":"e3","Name":"第三集","Type":"Episode",""" +
                """"SeriesId":"s1","SeriesName":"剧集","ParentIndexNumber":2,""" +
                """"IndexNumber":1,"SeasonId":"season2","MediaSources":[""" +
                """{"Id":"ev3","Name":"第三集版本","MediaStreams":[""" +
                """{"Type":"Video","Height":1080}]}]}"""

        const val ALT_EPISODE_ONE =
            """{"Id":"ae1","Name":"第一集","Type":"Episode",""" +
                """"SeriesId":"s2","SeriesName":"剧集","ParentIndexNumber":1,""" +
                """"IndexNumber":1,"SeasonId":"aseason1",""" +
                """"UserData":{"PlaybackPositionTicks":30000000},"MediaSources":[""" +
                """{"Id":"aev1","Name":"备库第一集","MediaStreams":[""" +
                """{"Type":"Video","Height":1080}]}]}"""

        const val ALT_EPISODE_NINE =
            """{"Id":"ae9","Name":"第九集","Type":"Episode",""" +
                """"SeriesId":"s2","SeriesName":"剧集","ParentIndexNumber":1,""" +
                """"IndexNumber":9,"SeasonId":"aseason1","MediaSources":[""" +
                """{"Id":"aev9","Name":"备库第九集","MediaStreams":[""" +
                """{"Type":"Video","Height":720}]}]}"""

        const val ALT_EPISODE_TWO =
            """{"Id":"ae2","Name":"第二集","Type":"Episode",""" +
                """"SeriesId":"s2","SeriesName":"剧集","ParentIndexNumber":1,""" +
                """"IndexNumber":2,"SeasonId":"aseason1","MediaSources":[""" +
                """{"Id":"aev2","Name":"备库第二集","MediaStreams":[""" +
                """{"Type":"Video","Height":1080}]}]}"""
    }
}
