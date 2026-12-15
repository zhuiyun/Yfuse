package com.yfuse.core.data

import com.russhwolf.settings.MapSettings
import com.yfuse.backend.CalendarBackendApi
import com.yfuse.backend.OfficialScheduleEnvelope
import com.yfuse.core.model.AiringEpisode
import com.yfuse.core.model.AiringKind
import com.yfuse.core.model.AiringScheduleAuthority
import com.yfuse.core.model.CalendarDay
import com.yfuse.core.model.CalendarEntry
import com.yfuse.core.model.LibraryStatus
import com.yfuse.core.model.ShowOrigin
import com.yfuse.core.security.TestSecureStore
import com.yfuse.core.util.shiftIsoDate
import com.yfuse.feature.json
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.HttpRequestData
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DomesticAiringCalendarRepositoryTest {
    @Test
    fun foreground_adds_domestic_drama_and_only_the_followed_foreign_show_without_a_chart() =
        runTest {
            val added = episode()
            var calls = 0
            fixture(
                lookup =
                    DomesticAiringScheduleLookup { _, _, _ ->
                        calls++
                        DomesticAiringScheduleResult(listOf(added), complete = true)
                    },
                signedPublication = true,
            ).use { fixture ->
                fixture.catalog.refreshIfDue(force = true).getOrThrow()
                val publishedForeign =
                    fixture.catalog.between("2026-10-29", "2026-11-19").filter { it.origin == ShowOrigin.Foreign }
                assertTrue(publishedForeign.isNotEmpty(), "The signed fixture must exercise foreign preservation")
                val chosen = publishedForeign.first().showTmdbId
                fixture.follows.follow(FollowedSeries(chosen, "已追外剧"))
                val rows =
                    fixture.repository
                        .calendar(today = "2026-11-05")
                        .getOrThrow()
                        .flatMap(CalendarDay::entries)

                assertEquals(1, calls)
                assertEquals(added, rows.single { it.episode.mediaKey == added.mediaKey }.episode)
                val source = publishedForeign.filter { it.showTmdbId == chosen }.associateBy { it.mediaKey }
                val displayed = rows.map { it.episode }.filter { it.origin == ShowOrigin.Foreign }
                assertEquals(source.keys, displayed.map { it.mediaKey }.toSet())
                for (local in displayed) {
                    val raw = source.getValue(local.mediaKey)
                    val instant = raw.broadcastEpochMillis()
                    assertEquals(instant, local.broadcastEpochMillis())
                    val date =
                        instant?.let {
                            java.time.Instant
                                .ofEpochMilli(
                                    it,
                                ).atZone(java.time.ZoneId.systemDefault())
                                .toLocalDate()
                                .toString()
                        } ?: raw.airDate
                    assertEquals(date, local.airDate)
                    assertEquals(
                        raw,
                        local.copy(
                            airDate = raw.airDate,
                            airTime = raw.airTime,
                            timeZoneId = raw.timeZoneId,
                            releaseAtUtc = raw.releaseAtUtc,
                        ),
                    )
                }
                assertFalse(rows.single { it.episode.mediaKey == added.mediaKey }.followed)
                assertEquals(
                    chosen,
                    fixture.follows.followed.value
                        .single()
                        .tmdbId,
                )
                assertTrue(fixture.follows.notificationSubscriptions().isEmpty())
            }
        }

    @Test
    fun signed_schedule_wins_the_same_episode_coordinate_and_keeps_its_provenance() =
        runTest {
            var discovered = emptyList<AiringEpisode>()
            fixture(
                lookup = DomesticAiringScheduleLookup { _, _, _ -> DomesticAiringScheduleResult(discovered, true) },
                signedPublication = true,
            ).use { fixture ->
                fixture.catalog.refreshIfDue(force = true).getOrThrow()
                val published = fixture.catalog.series(272938, "师兄太稳健")!!.first()
                discovered =
                    listOf(
                        published.copy(
                            airDate = shiftIsoDate(published.airDate, 1),
                            scheduleAuthority = AiringScheduleAuthority.Tmdb,
                            scheduleProvider = "TMDB",
                            scheduleRevision = null,
                            scheduleEvidence = emptyList(),
                        ),
                    )
                val rows =
                    fixture.repository
                        .calendar(today = published.airDate)
                        .getOrThrow()
                        .flatMap(CalendarDay::entries)
                assertEquals(published, rows.single { it.episode.mediaKey == published.mediaKey }.episode)
                assertTrue(published.scheduleRevision != null)
            }
        }

    @Test
    fun a_signed_date_outside_the_window_cannot_be_reintroduced_by_a_conflicting_metadata_date() =
        runTest {
            var discovered = emptyList<AiringEpisode>()
            fixture(
                lookup = DomesticAiringScheduleLookup { _, _, _ -> DomesticAiringScheduleResult(discovered, true) },
                signedPublication = true,
            ).use { fixture ->
                fixture.catalog.refreshIfDue(force = true).getOrThrow()
                val published = fixture.catalog.series(272938, "师兄太稳健")!!.first()
                val incorrectDay = shiftIsoDate(published.airDate, 1)
                discovered =
                    listOf(published.copy(airDate = incorrectDay, scheduleAuthority = AiringScheduleAuthority.Tmdb))
                val rows =
                    fixture.repository
                        .calendar(pastDays = 0, futureDays = 0, today = incorrectDay)
                        .getOrThrow()
                        .flatMap(CalendarDay::entries)
                assertTrue(rows.none { it.episode.mediaKey == published.mediaKey })
            }
        }

    @Test
    fun reminder_calendar_never_runs_foreground_discovery_even_with_a_manual_subscription() =
        runTest {
            var calls = 0
            fixture(
                lookup =
                    DomesticAiringScheduleLookup { _, _, _ ->
                        calls++
                        error("Background reminders must not discover unrelated shows")
                    },
            ).use { fixture ->
                fixture.follows.follow(FollowedSeries(272938, "师兄太稳健", reminderMode = CalendarReminderMode.AtBroadcast))
                val rows = fixture.repository.followedCalendar(today = "2026-08-25").getOrThrow()
                assertTrue(rows.isNotEmpty())
                assertEquals(0, calls)
            }
        }

    @Test
    fun incomplete_discovery_preserves_previous_domestic_rows_and_prefers_new_coordinates() =
        runTest {
            val old = episode()
            val retained = episode(id = 9_000_002)
            val updated = old.copy(airDate = "2026-11-06")
            fixture(
                lookup =
                    DomesticAiringScheduleLookup {
                            _,
                            _,
                            _,
                        ->
                        DomesticAiringScheduleResult(listOf(updated), false)
                    },
                local = listOf(old, retained),
            ).use { fixture ->
                val rows =
                    fixture.repository
                        .calendar(today = "2026-11-05")
                        .getOrThrow()
                        .flatMap(CalendarDay::entries)
                assertEquals(updated, rows.single { it.episode.mediaKey == old.mediaKey }.episode)
                assertEquals(retained, rows.single { it.episode.mediaKey == retained.mediaKey }.episode)
            }
        }

    @Test
    fun discovery_failure_keeps_locally_known_domestic_rows() =
        runTest {
            val old = episode()
            fixture(
                lookup = DomesticAiringScheduleLookup { _, _, _ -> error("Metadata source is offline") },
                local = listOf(old),
            ).use { fixture ->
                val rows =
                    fixture.repository
                        .calendar(today = "2026-11-05")
                        .getOrThrow()
                        .flatMap(CalendarDay::entries)
                assertEquals(old, rows.single { it.episode.mediaKey == old.mediaKey }.episode)
            }
        }

    @Test
    fun caller_cancellation_is_not_reported_as_an_empty_successful_schedule() =
        runTest {
            fixture(
                lookup = DomesticAiringScheduleLookup { _, _, _ -> throw CancellationException("Calendar closed") },
                local = listOf(episode()),
            ).use { fixture ->
                assertFailsWith<CancellationException> { fixture.repository.calendar(today = "2026-11-05") }
            }
        }

    @Test
    fun background_home_refresh_does_not_discover_or_satisfy_the_later_foreground_cache() =
        runTest {
            var calls = 0
            val known = episode()
            fixture(
                lookup =
                    DomesticAiringScheduleLookup { _, _, _ ->
                        calls++
                        DomesticAiringScheduleResult(listOf(known), true)
                    },
                local = listOf(known),
            ).use { fixture ->
                val background =
                    fixture.repository.homeCalendar(today = "2026-11-05", includeDomesticDiscovery = false).getOrThrow()
                assertEquals(0, calls)
                assertTrue(background.flatMap(CalendarDay::entries).any { it.episode == known })

                val foreground = fixture.repository.calendar(today = "2026-11-05").getOrThrow()
                assertEquals(1, calls, "A background cache hit cannot replace foreground discovery")
                assertTrue(foreground.flatMap(CalendarDay::entries).any { it.episode == known })
            }
        }

    @Test
    fun cancelling_stalled_discovery_never_persists_the_initial_official_only_preview() =
        runTest {
            var discoveryStarted = false
            val known = episode()
            fixture(
                lookup =
                    DomesticAiringScheduleLookup { _, _, _ ->
                        discoveryStarted = true
                        awaitCancellation()
                    },
                signedPublication = true,
                local = listOf(known),
            ).use { fixture ->
                fixture.catalog.refreshIfDue(force = true).getOrThrow()
                val published = fixture.catalog.between("2026-10-29", "2026-11-19")
                assertTrue(published.isNotEmpty())
                fixture.follows.follow(FollowedSeries(published.first().showTmdbId, "已追剧集"))
                val previews = mutableListOf<List<CalendarDay>>()
                val load =
                    async {
                        fixture.repository.calendar(today = "2026-11-05", onPreview = { previews += it })
                    }
                // The same test dispatcher drains initial availability work before cancellation;
                // only the explicitly stalled discovery remains pending.
                runCurrent()
                assertTrue(discoveryStarted)
                assertTrue(load.isActive)
                val previewRows = previews.flatten().flatMap(CalendarDay::entries)
                assertTrue(
                    previewRows.any { row ->
                        published.any {
                            row.episode.mediaKey == it.mediaKey &&
                                row.episode.broadcastEpochMillis() == it.broadcastEpochMillis()
                        }
                    },
                )
                assertEquals(0, fixture.localStore.writes)
                load.cancelAndJoin()
                assertEquals(0, fixture.localStore.writes)
                assertEquals(listOf(known), fixture.localStore.rows.map { it.episode })
            }
        }

    @Test
    fun an_unchanged_final_publication_is_still_persisted_exactly_once() =
        runTest {
            fixture(
                lookup = DomesticAiringScheduleLookup { _, _, _ -> DomesticAiringScheduleResult(emptyList(), true) },
                signedPublication = true,
            ).use { fixture ->
                fixture.catalog.refreshIfDue(force = true).getOrThrow()
                // A single published row also makes the pre-merge and sorted final lists
                // identical, so this exercises the episodes == cached optimization.
                val published = fixture.catalog.between("2026-12-01", "2026-12-01")
                assertEquals(1, published.size)
                fixture.follows.follow(FollowedSeries(published.single().showTmdbId, "已追剧集"))
                val result =
                    fixture.repository.calendar(pastDays = 0, futureDays = 0, today = "2026-12-01").getOrThrow()
                assertEquals(published.toSet(), result.flatMap(CalendarDay::entries).map { it.episode }.toSet())
                assertEquals(1, fixture.localStore.writes)
                assertEquals(result.flatMap(CalendarDay::entries), fixture.localStore.rows)
            }
        }

    @Test
    fun offlineChartNeverUsesAnotherDateWindowAndKeepsExactWindowCache() =
        runTest {
            var online = true
            val client =
                chartClient {
                    check(online)
                    """{"results":[{"id":77,"name":"热播剧","origin_country":["KR"]}]}"""
                }
            try {
                val chart = PopularForeignCalendar(client, MapSettings())
                val saved = chart.load("2026-11-01", "2026-11-15", false)
                assertEquals(setOf(77), saved.keys)
                online = false
                assertTrue(chart.load("2026-11-02", "2026-11-16", false).isEmpty())
                assertTrue(chart.refreshFailed)
                assertEquals(saved, chart.load("2026-11-01", "2026-11-15", true))
            } finally {
                client.close()
            }
        }

    @Test
    fun chartFillsAfterFilteringWithoutDuplicatingOrOverFetching() =
        runTest {
            val pages = mutableListOf<Int>()
            val client =
                chartClient { request ->
                    val page = request.url.parameters["page"]!!.toInt()
                    pages += page
                    val rows = if (page == 1) (1..5) else (5..24)
                    val shows = rows.joinToString { """{"id":$it,"name":"剧$it","origin_country":["KR"]}""" }
                    """{"total_pages":9,"results":[{"id":80,"name":"国产","origin_country":["CN"]},$shows]}"""
                }
            try {
                val titles = PopularForeignCalendar(client, MapSettings()).load("2026-11-01", "2026-11-15", false)
                assertEquals((1..20).toList(), titles.keys.toList())
                assertEquals(listOf(1, 2), pages)
            } finally {
                client.close()
            }
        }

    @Test
    fun chart_uses_real_air_dates_and_excludes_non_drama_and_domestic_rows_before_looking_up_titles() =
        runTest {
            val requests = mutableListOf<HttpRequestData>()
            var online = true
            val client =
                chartClient { request ->
                    requests += request
                    check(online)
                    """{"results":[
                        {"id":1,"name":"韩剧","origin_country":["KR"],"genre_ids":[18]},
                        {"id":2,"name":"美剧","origin_country":["US"]},
                        {"id":3,"name":"内地剧","origin_country":["CN"]},
                        {"id":4,"name":"合拍剧","origin_country":["US","HK"]},
                        {"id":5,"name":"地区待定"},
                        {"id":6,"name":"真人秀","origin_country":["JP"],"genre_ids":[10764]},
                        {"id":7,"name":"访谈","origin_country":["GB"],"genre_ids":[10767]},
                        {"id":8,"name":"纪录片","origin_country":["FR"],"genre_ids":[99]},
                        {"id":9,"name":"肥皂剧","origin_country":["US"],"genre_ids":[10766]}
                    ]}"""
                }
            try {
                val settings = MapSettings()
                var time = 0L
                val chart = PopularForeignCalendar(client, settings) { time }
                val titles = mapOf(1 to "韩剧", 2 to "美剧")
                assertEquals(titles, chart.load("2026-11-01", "2026-11-15", false))
                assertEquals(titles, chart.load("2026-11-01", "2026-11-15", false))
                assertFalse(chart.refreshFailed)
                val url = requests.single().url
                assertEquals("/3/discover/tv", url.encodedPath)
                assertEquals("popularity.desc", url.parameters["sort_by"])
                assertEquals("2026-11-01", url.parameters["air_date.gte"])
                assertEquals("2026-11-15", url.parameters["air_date.lte"])
                assertEquals("1", url.parameters["page"])
                online = false
                val restored = PopularForeignCalendar(client, settings) { time }
                assertEquals(titles, restored.load("2026-11-01", "2026-11-15", true))
                assertTrue(restored.refreshFailed)
                time = 7 * 60 * 60_000L
                assertEquals(titles, restored.load("2026-11-01", "2026-11-15", false))
                assertEquals(3, requests.size)
                time = 4 * 24 * 60 * 60_000L
                assertTrue(restored.load("2026-11-01", "2026-11-15", false).isEmpty())
            } finally {
                client.close()
            }
        }

    @Test
    fun chart_and_follows_use_only_confirmed_dates_and_never_subscribe_discoveries() =
        runTest {
            var chartRows =
                """[{"id":101,"name":"热榜","origin_country":["US"]},{"id":102,"name":"待定","origin_country":["GB"]}]"""
            val client = chartClient { """{"results":$chartRows}""" }
            val requested = mutableListOf<Int>()
            val fallback =
                SeriesAiringScheduleFallback(fetch = { id, title ->
                    requested += id
                    val row = episode(id).copy(showTitle = title, origin = ShowOrigin.Foreign)
                    Result.success(if (id == 102) emptyList() else listOf(row, row.copy(kind = AiringKind.Movie)))
                })
            try {
                val old = episode(104).copy(origin = ShowOrigin.Foreign)
                fixture(
                    lookup =
                        DomesticAiringScheduleLookup {
                                _,
                                _,
                                _,
                            ->
                            DomesticAiringScheduleResult(listOf(episode()), true)
                        },
                    local = listOf(old, episode().copy(kind = AiringKind.Movie)),
                    foreignChart = PopularForeignCalendar(client, MapSettings()),
                    supplemental = fallback,
                ).use { fixture ->
                    fixture.follows.follow(FollowedSeries(103, "已追"))
                    val previews = mutableListOf<CalendarDay>()
                    val days =
                        fixture.repository
                            .calendar(
                                today = "2026-11-05",
                                onPreview = { previews += it },
                            ).getOrThrow()
                    val rows = days.flatMap(CalendarDay::entries)
                    assertEquals(setOf(101, 102, 103), requested.toSet())
                    assertEquals(setOf(101, 103, 9_000_001), rows.map { it.episode.showTmdbId }.toSet())
                    assertTrue(
                        (previews + days).flatMap(CalendarDay::entries).none {
                            it.episode.isMovie ||
                                it.episode == old
                        },
                    )
                    assertEquals(
                        103,
                        fixture.follows.followed.value
                            .single()
                            .tmdbId,
                    )
                    assertTrue(fixture.follows.notificationSubscriptions().isEmpty())
                    assertFalse(rows.single { it.episode.showTmdbId == 101 }.followed)
                    chartRows = "[]"
                    val next = fixture.repository.homeCalendar(today = "2026-11-05", forceRefresh = true).getOrThrow()
                    val remaining =
                        next
                            .flatMap(
                                CalendarDay::entries,
                            ).filter { it.episode.origin == ShowOrigin.Foreign }
                    assertEquals(103, remaining.single().episode.showTmdbId)
                    assertTrue(remaining.single().followed)
                    assertTrue(fixture.localStore.rows.none { it.episode.showTmdbId == 101 })
                }
            } finally {
                client.close()
            }
        }

    @Test
    fun domestic_preview_does_not_wait_for_a_stalled_foreign_schedule() =
        runTest {
            val client = chartClient { """{"results":[{"id":101,"name":"热榜","origin_country":["US"]}]}""" }
            try {
                val added = episode()
                fixture(
                    lookup =
                        DomesticAiringScheduleLookup {
                                _,
                                _,
                                _,
                            ->
                            DomesticAiringScheduleResult(listOf(added), true)
                        },
                    foreignChart = PopularForeignCalendar(client, MapSettings()),
                    supplemental = SeriesAiringScheduleFallback(fetch = { _, _ -> awaitCancellation() }),
                ).use { fixture ->
                    val previews = mutableListOf<CalendarDay>()
                    val load =
                        async {
                            fixture.repository.calendar(today = "2026-11-05", onPreview = { previews += it })
                        }
                    runCurrent()
                    assertTrue(load.isActive)
                    assertTrue(previews.flatMap(CalendarDay::entries).any { it.episode == added })
                    assertEquals(0, fixture.localStore.writes)
                    load.cancelAndJoin()
                }
            } finally {
                client.close()
            }
        }

    @Test
    fun failed_series_lookup_retains_only_eligible_foreign_dates_until_an_authoritative_empty_result() =
        runTest {
            val known = episode(101).copy(origin = ShowOrigin.Foreign)
            var offline = true
            fixture(
                lookup = DomesticAiringScheduleLookup { _, _, _ -> DomesticAiringScheduleResult(emptyList(), true) },
                local = listOf(known, known.copy(showTmdbId = 102)),
                supplemental =
                    SeriesAiringScheduleFallback(fetch = { _, _ ->
                        if (offline) Result.failure(IllegalStateException("offline")) else Result.success(emptyList())
                    }),
            ).use { fixture ->
                fixture.follows.follow(FollowedSeries(101, known.showTitle))
                val days = fixture.repository.calendar(today = "2026-11-05").getOrThrow()
                assertEquals(listOf(known), days.flatMap(CalendarDay::entries).map { it.episode })
                offline = false
                assertTrue(
                    fixture.repository
                        .calendar(today = "2026-11-05", forceRefresh = true)
                        .getOrThrow()
                        .isEmpty(),
                )
            }
        }

    private fun TestScope.chartClient(body: (HttpRequestData) -> String) =
        HttpClient(
            MockEngine(
                MockEngineConfig().apply {
                    dispatcher = StandardTestDispatcher(testScheduler)
                    addHandler { request -> json(body(request)) }
                },
            ),
        ) {
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
        }

    private fun fixture(
        lookup: DomesticAiringScheduleLookup,
        signedPublication: Boolean = false,
        local: List<AiringEpisode> = emptyList(),
        foreignChart: PopularForeignCalendar? = null,
        supplemental: SeriesAiringScheduleFallback? = null,
    ): Fixture {
        val settings = MapSettings()
        val envelope =
            if (signedPublication) {
                Json { ignoreUnknownKeys = true }.decodeFromString(
                    OfficialScheduleEnvelope.serializer(),
                    File("src/commonTest/fixtures/calendar-production-r12.json").readText(),
                )
            } else {
                null
            }
        val catalog =
            OfficialAiringScheduleCatalog(
                object : CalendarBackendApi {
                    override val enabled = signedPublication

                    override suspend fun fetch(revision: String): OfficialScheduleEnvelope =
                        checkNotNull(envelope) { "Disabled backend must not be requested" }
                },
                settings,
            )
        val localStore = RecordingCalendarStore(local)
        val library = HttpClient(MockEngine { error("No media server is configured") })
        val follows = CalendarFollowStore(settings)
        val repository =
            AiringCalendarRepository(
                EmbyRepository(library),
                ServerRegistry(settings, TestSecureStore()),
                catalog,
                CalendarIdentityResolver(catalog, settings),
                follows,
                localStore = localStore,
                domesticSchedules = lookup,
                foreignChart = foreignChart,
                supplementalSchedules = supplemental,
            )
        return Fixture(repository, catalog, follows, library, localStore)
    }

    private class Fixture(
        val repository: AiringCalendarRepository,
        val catalog: OfficialAiringScheduleCatalog,
        val follows: CalendarFollowStore,
        val library: HttpClient,
        val localStore: RecordingCalendarStore,
    ) : AutoCloseable {
        override fun close() = library.close()
    }

    private class RecordingCalendarStore(
        local: List<AiringEpisode>,
    ) : CalendarLocalStore by NoOpCalendarLocalStore {
        var rows = local.map { CalendarEntry(it, LibraryStatus.Unknown, discoveryOnly = true) }
            private set
        var writes = 0
            private set

        override suspend fun readCalendar(
            fromDate: String,
            toDate: String,
            scope: String,
        ) = CalendarLocalSnapshot(
            rows
                .filter { it.episode.airDate in fromDate..toDate }
                .groupBy { it.episode.airDate }
                .map { (date, entries) -> CalendarDay(date, entries) },
            syncState = null,
        )

        override suspend fun replaceCalendarWindow(
            fromDate: String,
            toDate: String,
            scope: String,
            days: List<CalendarDay>,
            scheduleSyncedAtEpochMs: Long,
            resourcesCheckedAtEpochMs: Long,
            seriesScope: Set<Int>?,
        ) {
            writes++
            rows =
                rows.filterNot {
                    it.episode.airDate in fromDate..toDate &&
                        (seriesScope == null || it.episode.showTmdbId in seriesScope)
                } + days.flatMap(CalendarDay::entries)
        }
    }

    private fun episode(id: Int = 9_000_001) =
        AiringEpisode(id, "未关注国产$id", null, 1, 1, null, "2026-11-05", ShowOrigin.Domestic, scheduleProvider = "TMDB")
}
