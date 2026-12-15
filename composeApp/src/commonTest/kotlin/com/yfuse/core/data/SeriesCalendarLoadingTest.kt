package com.yfuse.core.data

import com.russhwolf.settings.MapSettings
import com.yfuse.core.model.AiringScheduleAuthority
import com.yfuse.core.model.CalendarDay
import com.yfuse.core.model.Episode
import com.yfuse.core.model.LibraryStatus
import com.yfuse.core.model.MediaServerKind
import com.yfuse.core.model.SavedServer
import com.yfuse.core.security.TestSecureStore
import com.yfuse.feature.json
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SeriesCalendarLoadingTest {
    @Test
    fun library_series_outside_the_publication_gets_its_exact_future_schedule() =
        runTest {
            val external = client { json("{}") }
            val library =
                client { request ->
                    if (request.url.encodedPath.endsWith("/Episodes") || request.url.encodedPath.endsWith("/NextUp")) {
                        json("""{"Items":[]}""")
                    } else {
                        json(
                            """{"Items":[{"Id":"unpublished","Name":"美人余","Type":"Series",
                                "ProviderIds":{"Tmdb":"42"},"UserData":{"IsFavorite":true}}]}""",
                        )
                    }
                }
            try {
                val settings = MapSettings()
                val registry = ServerRegistry(settings, TestSecureStore()).apply { addOrUpdate(server) }
                val schedules = OfficialAiringScheduleCatalog(external, settings)
                val future =
                    com.yfuse.core.model.AiringEpisode(
                        showTmdbId = 42,
                        showTitle = "美人余",
                        posterPath = null,
                        seasonNumber = 1,
                        episodeNumber = 2,
                        episodeTitle = null,
                        airDate = "2026-10-12",
                        origin = com.yfuse.core.model.ShowOrigin.Domestic,
                    )
                val requested = mutableListOf<Int>()
                val repo =
                    AiringCalendarRepository(
                        EmbyRepository(library),
                        registry,
                        schedules,
                        CalendarIdentityResolver(schedules, settings),
                        CalendarFollowStore(settings),
                        supplementalSchedules =
                            SeriesAiringScheduleFallback(fetch = { id, _ ->
                                requested += id
                                Result.success(listOf(future))
                            }),
                    )
                val rows = repo.calendar(today = "2026-10-11").getOrThrow().flatMap(CalendarDay::entries)
                assertTrue(42 in requested)
                assertEquals("2026-10-12", rows.single { it.episode.showTmdbId == 42 }.episode.airDate)
                assertEquals(LibraryStatus.Unaired, rows.single { it.episode.showTmdbId == 42 }.status)
            } finally {
                external.close()
                library.close()
            }
        }

    @Test
    fun detailIncludesEveryPublishedDateBeyondTheOldSixtyDayWindow() =
        runTest {
            val external = client { json("{}") }
            val library = client { error("No server configured") }
            try {
                val settings = MapSettings()
                val schedules = OfficialAiringScheduleCatalog(external, settings)
                val known = schedules.series(272938, "师兄太稳健").orEmpty()
                assertTrue(known.isNotEmpty())
                val today =
                    com.yfuse.core.util
                        .shiftIsoDate(known.minOf { it.airDate }, -61)
                val repository =
                    AiringCalendarRepository(
                        EmbyRepository(library),
                        ServerRegistry(settings, TestSecureStore()),
                        schedules,
                        CalendarIdentityResolver(schedules, settings),
                        CalendarFollowStore(settings),
                    )
                val result = repository.seriesCalendar(272938, "师兄太稳健", today = today).getOrThrow()
                assertEquals(known.map { it.airDate }.distinct().sorted(), result.map { it.date })
            } finally {
                external.close()
                library.close()
            }
        }

    private val server = SavedServer("server", "https://library.example", "家庭影院", "user", "用户", "token")
    private val episode =
        Episode(
            id = "episode-1",
            name = "第一集",
            indexNumber = 1,
            seasonNumber = 1,
            seasonId = null,
            overview = null,
            runtimeMinutes = null,
            primaryTag = null,
            playedPercentage = null,
            resumePositionTicks = null,
            premiereDate = "2026-09-04",
        )

    @Test
    fun global_calendar_resolves_inventory_before_a_stalled_publication_refresh() =
        runTest {
            val external = client { awaitCancellation() }
            var catalogCalls = 0
            val library =
                client { request ->
                    if (request.url.encodedPath.endsWith("/Episodes")) {
                        json(
                            """{"Items":[{"Id":"episode-13","Type":"Episode",""" +
                                """"IndexNumber":13,"ParentIndexNumber":1}]}""",
                        )
                    } else {
                        catalogCalls++
                        json("""{"Items":[{"Id":"series","Name":"师兄太稳健","ProviderIds":{"Tmdb":"272938"}}]}""")
                    }
                }
            try {
                val repo = repository(external, library)
                val playable = CompletableDeferred<Unit>()
                val loading =
                    async {
                        repo.calendar(today = "2026-08-25", onPreview = { days ->
                            if (days
                                    .flatMap(
                                        CalendarDay::entries,
                                    ).any { it.itemId == "episode-13" }
                            ) {
                                playable.complete(Unit)
                            }
                        })
                    }
                playable.await()
                assertTrue(currentTime < 5_000)
                assertFalse(loading.isCompleted)
                val previews = mutableListOf<List<CalendarDay>>()
                val second = async { repo.calendar(today = "2026-08-25", onPreview = previews::add) }
                runCurrent()
                assertTrue(
                    previews.isNotEmpty(),
                    "A second screen must preview before the first load releases its lock",
                )
                loading.await().getOrThrow()
                val firstLoadCalls = catalogCalls
                second.await().getOrThrow()
                assertEquals(
                    firstLoadCalls,
                    catalogCalls,
                    "Unchanged publication and shared result should reuse the inventory query",
                )
            } finally {
                external.close()
                library.close()
            }
        }

    @Test
    fun fast_server_reports_playable_while_another_server_and_schedule_refresh_are_still_pending() =
        runTest {
            val external = client { awaitCancellation() }
            val lookups = mutableListOf<String?>()
            val library =
                client { request ->
                    if (request.url.host == "slow.example") awaitCancellation()
                    if (request.url.encodedPath.endsWith("/Episodes")) {
                        json(
                            """{"Items":[{"Id":"episode-13","Name":"第13集","Type":"Episode",""" +
                                """"IndexNumber":13,"ParentIndexNumber":1}]}""",
                        )
                    } else {
                        lookups += request.url.parameters["AnyProviderIdEquals"]
                        json("""{"Items":[{"Id":"series","Name":"师兄太稳健","ProviderIds":{"Tmdb":"272938"}}]}""")
                    }
                }
            try {
                val settings = MapSettings()
                val registry =
                    ServerRegistry(settings, TestSecureStore()).apply {
                        addOrUpdate(server.copy(id = "slow", baseUrl = "https://slow.example"))
                        addOrUpdate(server)
                    }
                val schedules = OfficialAiringScheduleCatalog(external, settings)
                val repository =
                    AiringCalendarRepository(
                        EmbyRepository(library),
                        registry,
                        schedules,
                        CalendarIdentityResolver(schedules, settings),
                        CalendarFollowStore(settings),
                    )
                val playable = CompletableDeferred<List<CalendarDay>>()
                val load =
                    async {
                        repository.seriesCalendar(272938, "师兄太稳健", today = "2026-08-25", onPreview = { days ->
                            if (days.any { day ->
                                    day.entries.any { it.itemId == "episode-13" }
                                }
                            ) {
                                playable.complete(days)
                            }
                        })
                    }
                playable.await()
                assertTrue(currentTime < 5_000, "Availability must not wait for the schedule or slow server")
                assertFalse(load.isCompleted)
                assertEquals(listOf<String?>("tmdb.272938"), lookups)
                val finalRows = load.await().getOrThrow().flatMap(CalendarDay::entries)
                assertTrue(finalRows.any { it.itemId == "episode-13" && it.status == LibraryStatus.Available })
            } finally {
                external.close()
                library.close()
            }
        }

    @Test
    fun known_library_episode_is_visible_before_stalled_external_schedules_finish() =
        runTest {
            val preview = CompletableDeferred<List<CalendarDay>>()
            val external = client { awaitCancellation() }
            val library = client { error("Complete library hint must not issue another lookup") }
            try {
                val repository = repository(external, library)
                val load =
                    async {
                        repository.seriesCalendar(
                            42,
                            "剧集",
                            today = "2026-09-04",
                            libraryHint =
                                SeriesCalendarLibraryHint(
                                    42,
                                    server,
                                    "series",
                                    listOf(episode),
                                    episodesComplete = true,
                                ),
                            onPreview = { preview.complete(it) },
                        )
                    }
                val first =
                    preview
                        .await()
                        .single()
                        .entries
                        .single()
                assertEquals(LibraryStatus.Available, first.status)
                assertEquals("episode-1", first.itemId)
                assertEquals(AiringScheduleAuthority.Library, first.episode.scheduleAuthority)
                assertFalse(load.isCompleted)
                assertEquals(
                    LibraryStatus.Available,
                    load
                        .await()
                        .getOrThrow()
                        .single()
                        .entries
                        .single()
                        .status,
                )
            } finally {
                external.close()
                library.close()
            }
        }

    @Test
    fun tracked_series_reads_its_own_episodes_before_external_requests_or_catalog_scans() =
        runTest {
            val order = mutableListOf<String>()
            val external =
                client {
                    order += "external"
                    awaitCancellation()
                }
            val library =
                client { request ->
                    order += request.url.encodedPath
                    assertEquals("/Shows/series/Episodes", request.url.encodedPath)
                    json(
                        """{"Items":[{"Id":"episode-1","Name":"第一集","Type":"Episode","IndexNumber":1,"ParentIndexNumber":1,"PremiereDate":"2026-09-04T00:00:00Z"}]}""",
                    )
                }
            try {
                val result =
                    repository(external, library)
                        .seriesCalendar(
                            FollowedSeries(42, "剧集", serverId = server.id, seriesItemId = "series"),
                            today = "2026-09-04",
                        ).getOrThrow()
                assertEquals("/Shows/series/Episodes", order.first())
                assertEquals(1, order.count { it == "/Shows/series/Episodes" })
                assertEquals(
                    LibraryStatus.Available,
                    result
                        .single()
                        .entries
                        .single()
                        .status,
                )
            } finally {
                external.close()
                library.close()
            }
        }

    @Test
    fun a_partial_detail_season_does_not_mark_other_seasons_missing() {
        val hint = SeriesCalendarLibraryHint(42, server, "series", listOf(episode))
        val otherSeason = libraryAiringSchedule(hint, "剧集").single().copy(seasonNumber = 2)
        assertEquals(
            LibraryStatus.Unknown,
            calendarPreviewDays(listOf(otherSeason), "2026-09-04", hint)
                .single()
                .entries
                .single()
                .status,
        )
    }

    @Test
    fun server_episodes_without_dates_do_not_get_invented_broadcast_dates() {
        val hint = SeriesCalendarLibraryHint(42, server, "series", listOf(episode.copy(premiereDate = null)))
        assertTrue(libraryAiringSchedule(hint, "剧集").isEmpty())
    }

    @Test
    fun an_external_timeout_without_library_or_cached_dates_is_a_retryable_failure() =
        runTest {
            val external = client { awaitCancellation() }
            val library = client { error("No series to resolve") }
            try {
                val result = repository(external, library).seriesCalendar(42, "剧集", today = "2026-09-04")
                assertTrue(result.isFailure)
            } finally {
                external.close()
                library.close()
            }
        }

    private fun repository(
        external: HttpClient,
        library: HttpClient,
        savedServer: SavedServer = server,
        localStore: CalendarLocalStore = NoOpCalendarLocalStore,
    ): AiringCalendarRepository {
        val settings = MapSettings()
        val registry = ServerRegistry(settings, TestSecureStore()).apply { addOrUpdate(savedServer) }
        val schedules = OfficialAiringScheduleCatalog(external, settings)
        return AiringCalendarRepository(
            EmbyRepository(library),
            registry,
            schedules,
            CalendarIdentityResolver(schedules, settings),
            CalendarFollowStore(settings),
            localStore,
        )
    }

    @Test
    fun cancelling_calendar_storage_stops_the_load_instead_of_reporting_a_write_failure() =
        runTest {
            for (stage in listOf("snapshot", "binding_read", "binding_write", "calendar_write")) {
                val cancelled = CancellationException("Cancelled $stage")
                val localStore =
                    object : CalendarLocalStore by NoOpCalendarLocalStore {
                        override suspend fun readCalendar(
                            fromDate: String,
                            toDate: String,
                            scope: String,
                        ): CalendarLocalSnapshot? {
                            if (stage == "snapshot") throw cancelled
                            return null
                        }

                        override suspend fun readBindings(
                            serverId: String,
                            tmdbIds: Set<Int>,
                        ): Map<Int, String> {
                            if (stage == "binding_read") throw cancelled
                            return emptyMap()
                        }

                        override suspend fun upsertBindings(bindings: List<CalendarSeriesBinding>) {
                            if (stage == "binding_write") throw cancelled
                        }

                        override suspend fun replaceCalendarWindow(
                            fromDate: String,
                            toDate: String,
                            scope: String,
                            days: List<CalendarDay>,
                            scheduleSyncedAtEpochMs: Long,
                            resourcesCheckedAtEpochMs: Long,
                            seriesScope: Set<Int>?,
                        ) {
                            if (stage == "calendar_write") throw cancelled
                        }
                    }
                val external = client { json("{}") }
                val library = client { error("Complete hint must not need a network lookup") }
                try {
                    assertEquals(
                        cancelled.message,
                        assertFailsWith<CancellationException>(stage) {
                            repository(external, library, localStore = localStore).seriesCalendar(
                                42,
                                "剧集",
                                today = "2026-09-04",
                                libraryHint =
                                    SeriesCalendarLibraryHint(
                                        42,
                                        server,
                                        "series",
                                        listOf(episode),
                                        episodesComplete = true,
                                    ),
                            )
                        }.message,
                    )
                } finally {
                    external.close()
                    library.close()
                }
            }
        }

    @Test
    fun a_real_binding_write_failure_keeps_resolved_calendar_rows_available() =
        runTest {
            val external = client { json("{}") }
            val library = client { error("Complete hint must not need a network lookup") }
            val localStore =
                object : CalendarLocalStore by NoOpCalendarLocalStore {
                    override suspend fun upsertBindings(bindings: List<CalendarSeriesBinding>) {
                        error("Storage unavailable")
                    }
                }
            try {
                val rows =
                    repository(external, library, localStore = localStore)
                        .seriesCalendar(
                            42,
                            "剧集",
                            today = "2026-09-04",
                            libraryHint =
                                SeriesCalendarLibraryHint(
                                    42,
                                    server,
                                    "series",
                                    listOf(episode),
                                    episodesComplete = true,
                                ),
                        ).getOrThrow()
                        .flatMap(CalendarDay::entries)
                assertEquals(LibraryStatus.Available, rows.single().status)
            } finally {
                external.close()
                library.close()
            }
        }

    @Test
    fun tracking_artwork_uses_the_plex_poster_path_and_current_server_token() =
        runTest {
            val external = client { error("Artwork must not need an external schedule") }
            val library =
                client {
                    json(
                        """{"MediaContainer":{"Metadata":[{"ratingKey":"series","type":"show","title":"剧集","thumb":"/library/metadata/series/thumb/123"}]}}""",
                    )
                }
            try {
                val urls =
                    repository(external, library, server.copy(kind = MediaServerKind.Plex)).trackingPosterUrls(
                        FollowedSeries(42, "剧集", serverId = server.id, seriesItemId = "series"),
                    )
                assertTrue(urls.isNotEmpty())
                assertTrue(urls.first().contains("/photo/:/transcode"), urls.toString())
                assertTrue(urls.first().contains("X-Plex-Token=token"), urls.toString())
                assertFalse(urls.first().contains("/Items/series/Images/Primary"))
            } finally {
                external.close()
                library.close()
            }
        }

    @Test
    fun all_calendar_entry_points_only_request_the_server_schedule_feed() =
        runTest {
            val requests = mutableListOf<String>()
            val external =
                client { request ->
                    requests += request.url.encodedPath
                    // A failed refresh must keep the previously verified/bundled server publication.
                    json("{}")
                }
            val library = client { json("""{"Items":[]}""") }
            try {
                val settings = MapSettings()
                val schedules = OfficialAiringScheduleCatalog(external, settings)
                val follows = CalendarFollowStore(settings).apply { follow(FollowedSeries(272938, "师兄太稳健")) }
                val registry = ServerRegistry(settings, TestSecureStore())
                val repository =
                    AiringCalendarRepository(
                        EmbyRepository(library),
                        registry,
                        schedules,
                        CalendarIdentityResolver(schedules, settings),
                        follows,
                    )
                assertTrue(repository.calendar(today = "2026-08-25", forceRefresh = true).getOrThrow().isNotEmpty())
                assertTrue(repository.homeCalendar(today = "2026-08-25", forceRefresh = true).getOrThrow().isNotEmpty())
                assertTrue(repository.followedCalendar(today = "2026-08-25").getOrThrow().isEmpty())
                follows.setReminder(272938, CalendarReminderMode.AtBroadcast)
                assertTrue(repository.followedCalendar(today = "2026-08-25").getOrThrow().isNotEmpty())
                assertTrue(
                    repository
                        .seriesCalendar(
                            272938,
                            "师兄太稳健",
                            today = "2026-08-25",
                            forceRefresh = true,
                        ).getOrThrow()
                        .isNotEmpty(),
                )
                assertTrue(requests.isNotEmpty())
                assertTrue(requests.all { it == "/api/v1/calendar/schedules" }, requests.toString())
            } finally {
                external.close()
                library.close()
            }
        }

    private fun TestScope.client(handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData) =
        HttpClient(
            MockEngine(
                MockEngineConfig().apply {
                    dispatcher = StandardTestDispatcher(testScheduler)
                    addHandler(handler)
                },
            ),
        ) {
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
        }
}
