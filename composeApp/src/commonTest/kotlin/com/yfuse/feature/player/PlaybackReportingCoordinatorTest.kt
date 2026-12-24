package com.yfuse.feature.player

import com.russhwolf.settings.MapSettings
import com.yfuse.core.data.PlaybackEventOutbox
import com.yfuse.core.data.PlaybackOutboxEventKind
import com.yfuse.core.data.PlaybackProgressEvent
import com.yfuse.core.data.dto.PlaybackReportDto
import com.yfuse.core.model.SavedServer
import com.yfuse.core.network.EmbyError
import com.yfuse.core.network.EmbyErrorException
import com.yfuse.feature.json
import com.yfuse.feature.testRegistry
import com.yfuse.feature.testRepo
import io.ktor.client.engine.mock.toByteArray
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PlaybackReportingCoordinatorTest {
    @Test
    fun reportsProgressAndRealPlaybackTransitionsThroughEmbyHttp() =
        runTest {
            val requests = mutableListOf<Pair<String, PlaybackReportDto>>()
            val repo =
                testRepo { request ->
                    val body = request.body.toByteArray().decodeToString()
                    requests += request.url.encodedPath to Json.decodeFromString(PlaybackReportDto.serializer(), body)
                    json("{}")
                }
            val sink = EmbyPlaybackEventSink(repo, SavedServer("server", "https://emby.example", "Emby", "u", "U", "t"))
            val item = PlayerMediaItem("movie", "direct", "", "Movie", playSessionId = "session")
            val reporter = PlaybackProgressReporter(listOf(item), sink, this)
            val playing = PlaybackState(playing = true, buffering = false)
            reporter.update(playing)
            runCurrent()
            for (second in 1..10) {
                reporter.update(playing.copy(positionMs = second * 1_000L))
            }
            runCurrent()
            val stalled = playing.copy(playing = false, buffering = true, positionMs = 11_000L)
            reporter.update(stalled.forProgressReporting(playbackRequested = true))
            reporter.update(playing.copy(positionMs = 12_000L))
            runCurrent()
            val paused = playing.copy(playing = false, positionMs = 13_000L)
            reporter.update(paused)
            reporter.update(paused)
            runCurrent()
            PlaybackBackgroundNotifier.notifyAppBackground()
            runCurrent()
            reporter.update(paused.copy(positionMs = 25_000L))
            runCurrent()
            reporter.update(playing.copy(positionMs = 25_000L))
            runCurrent()
            reporter.close(playing.copy(ended = true, playing = false, positionMs = 30_000L))
            runCurrent()

            val start = "/Sessions/Playing"
            assertEquals(listOf(start) + List(5) { "$start/Progress" } + "$start/Stopped", requests.map { it.first })
            val reports = requests.map { it.second }
            assertTrue(reports.all { it.ItemId == "movie" && it.PlaySessionId == "session" })
            assertEquals(
                listOf(null, "TimeUpdate", "Pause", "TimeUpdate", "TimeUpdate", "Unpause", null),
                reports.map { it.EventName },
            )
            assertEquals(listOf(false, false, true, true, true, false, true), reports.map { it.IsPaused })
            assertEquals(listOf(0L, 10L, 13L, 13L, 25L, 25L, 30L), reports.map { it.PositionTicks / 10_000_000L })
        }

    @Test
    fun aBurstOfQueueRefreshesCannotDropTheStopCommand() =
        runTest {
            val outbox = PlaybackEventOutbox(MapSettings())
            val sink = ReliablePlaybackEventSink("server", outbox, LocalPlaybackEventSink, wakeDelivery = {})
            val item = PlayerMediaItem("movie", "direct", "", "Movie", playSessionId = "session")
            val reporter = PlaybackProgressReporter(listOf(item), sink, this)
            val playing = PlaybackState(playing = true, buffering = false)
            reporter.update(playing)
            runCurrent()
            repeat(20) { index ->
                reporter.rebind(listOf(item.copy(title = "Title $index")), playing.copy(playing = index % 2 == 1))
            }
            reporter.close(playing.copy(positionMs = 30_000L))
            runCurrent()
            val stop = outbox.events.value.last()
            assertEquals(PlaybackOutboxEventKind.Stopped, stop.kind)
            assertEquals(300_000_000L, stop.positionTicks)
        }

    @Test
    fun switchingEpisodesStartsANewSessionWithoutAnUnpause() =
        runTest {
            val outbox = PlaybackEventOutbox(MapSettings())
            val sink = ReliablePlaybackEventSink("server", outbox, LocalPlaybackEventSink, wakeDelivery = {})
            val items =
                listOf(
                    PlayerMediaItem("one", "direct1", "", "One", playSessionId = "first"),
                    PlayerMediaItem("two", "direct2", "", "Two", playSessionId = "second"),
                )
            val reporter = PlaybackProgressReporter(items, sink, this)
            val playing = PlaybackState(playing = true, buffering = false, itemCount = 2)
            reporter.update(playing)
            reporter.update(playing.copy(playing = false, positionMs = 7_000L))
            val next = playing.copy(currentIndex = 1)
            reporter.update(next)
            runCurrent()
            reporter.close(next)
            runCurrent()

            val reports = outbox.events.value
            assertEquals(listOf("first", "first", "first", "second", "second"), reports.map { it.sessionId })
            val progress = reports.single { it.kind == PlaybackOutboxEventKind.Progress }
            assertEquals(PlaybackProgressEvent.Pause, progress.progressEvent)
        }

    @Test
    fun rapidPauseAndResumeSurviveCloseFailedDeliveryAndProcessRestart() =
        runTest {
            val settings = MapSettings()
            val outbox = PlaybackEventOutbox(settings) { 0L }
            val sink = ReliablePlaybackEventSink("server", outbox, LocalPlaybackEventSink, wakeDelivery = {})
            val item = PlayerMediaItem("movie", "direct", "", "Movie", playSessionId = "s")
            val reporter = PlaybackProgressReporter(listOf(item), sink, this)
            val playing = PlaybackState(playing = true, buffering = false)
            reporter.update(playing)
            reporter.update(playing.copy(playing = false, positionMs = 1_000L))
            reporter.update(playing.copy(positionMs = 1_000L))
            reporter.update(playing.copy(playing = false, positionMs = 2_000L))
            reporter.rebind(listOf(item.copy(title = "New title")), playing.copy(positionMs = 2_000L))
            reporter.update(playing.copy(positionMs = 20_000L))
            reporter.close(playing.copy(playing = false, positionMs = 21_000L))
            runCurrent()

            // Start is already acknowledged. The first pause fails before the app restarts.
            val failed =
                outbox.flush("server") {
                    if (it.kind == PlaybackOutboxEventKind.Started) {
                        Result.success(Unit)
                    } else {
                        Result.failure(Exception("offline"))
                    }
                }
            assertEquals(1, failed.deliveredCount)
            assertEquals(5, failed.pendingCount)
            val requests = mutableListOf<PlaybackReportDto>()
            val repo =
                testRepo { request ->
                    val body = request.body.toByteArray().decodeToString()
                    requests += Json.decodeFromString(PlaybackReportDto.serializer(), body)
                    json("{}")
                }
            val registry = testRegistry()
            registry.addOrUpdate(SavedServer("server", "https://emby.example", "Emby", "u", "U", "t"))
            val restored = PlaybackEventOutbox(settings) { 10_000L }
            val coordinator = PlaybackReportingCoordinator(repo, registry, restored, scope = backgroundScope)
            assertEquals(5, coordinator.flushPendingOnce().deliveredCount)
            assertEquals(listOf("Pause", "Unpause", "Pause", "Unpause", null), requests.map { it.EventName })
            assertEquals(listOf(1L, 1L, 2L, 2L, 21L), requests.map { it.PositionTicks / 10_000_000L })
            assertTrue(restored.events.value.isEmpty())
        }

    @Test
    fun an_authentication_blocked_head_does_not_spin_on_later_ready_events() =
        runTest {
            var requests = 0
            val repo =
                testRepo {
                    requests++
                    json("{}")
                }
            val registry = testRegistry()
            registry.addOrUpdate(
                SavedServer("server", "https://emby.example", "Emby", "user", "User", "token"),
            )
            val outbox = PlaybackEventOutbox(MapSettings())
            enqueue(outbox, PlaybackOutboxEventKind.Started, 10L)
            enqueue(outbox, PlaybackOutboxEventKind.Progress, 20L)
            outbox.flush("server") { Result.failure(EmbyErrorException(EmbyError.Unauthorized)) }
            val coordinator = PlaybackReportingCoordinator(repo, registry, outbox, scope = backgroundScope)

            coordinator.flushPending()
            runCurrent()

            assertEquals(0, requests)
            assertEquals(2, outbox.events.value.size)
            assertTrue(
                outbox.events.value
                    .first()
                    .authenticationRequired,
            )
            coordinator.resumeAfterAuthentication("server")
            runCurrent()
            assertEquals(2, requests)
            assertTrue(outbox.events.value.isEmpty())
        }

    @Test
    fun concurrentFlushPassesShareTheOrderedServerLane() =
        runTest {
            val deliveredPaths = mutableListOf<String>()
            val repo =
                testRepo { request ->
                    synchronized(deliveredPaths) {
                        deliveredPaths += request.url.encodedPath
                    }
                    json("{}")
                }
            val registry = testRegistry()
            val server =
                SavedServer(
                    id = "server",
                    baseUrl = "https://emby.example",
                    serverName = "Emby",
                    userId = "user",
                    userName = "User",
                    accessToken = "token",
                )
            registry.addOrUpdate(server)
            val outbox = PlaybackEventOutbox(MapSettings())
            enqueue(outbox, PlaybackOutboxEventKind.Started, positionTicks = 10L)
            enqueue(outbox, PlaybackOutboxEventKind.Progress, positionTicks = 20L)
            val coordinator = PlaybackReportingCoordinator(repo, registry, outbox)

            val summaries =
                listOf(
                    async { coordinator.flushPendingOnce() },
                    async { coordinator.flushPendingOnce() },
                ).awaitAll()

            assertEquals(
                listOf("/Sessions/Playing", "/Sessions/Playing/Progress"),
                synchronized(deliveredPaths) { deliveredPaths.toList() },
            )
            assertEquals(2, summaries.sumOf(PlaybackOutboxFlushSummary::deliveredCount))
            assertTrue(outbox.events.value.isEmpty())
            assertTrue(summaries.all { !it.hasRetryablePending })
        }

    @Test
    fun removedServerStaysQueuedWithoutCreatingAWorkerRetryLoop() =
        runTest {
            val outbox = PlaybackEventOutbox(MapSettings())
            enqueue(outbox, PlaybackOutboxEventKind.Started, positionTicks = 10L)
            val coordinator =
                PlaybackReportingCoordinator(
                    repository = testRepo { error("No request expected") },
                    registry = testRegistry(),
                    outbox = outbox,
                )

            val summary = coordinator.flushPendingOnce()

            assertEquals(1, summary.pendingCount)
            assertTrue(summary.unavailableServer)
            assertFalse(summary.hasRetryablePending)
            assertEquals(1, outbox.events.value.size)
        }

    @Test
    fun disabledProgressSyncKeepsRemoteReportsLocalOnly() =
        runTest {
            var requests = 0
            val repo =
                testRepo {
                    requests++
                    error("Disabled progress sync must not reach HTTP")
                }
            val registry = testRegistry()
            registry.addOrUpdate(
                SavedServer(
                    id = "server",
                    baseUrl = "https://emby.example",
                    serverName = "Emby",
                    userId = "user",
                    userName = "User",
                    accessToken = "token",
                ),
            )
            val outbox = PlaybackEventOutbox(MapSettings())
            val coordinator =
                PlaybackReportingCoordinator(
                    repository = repo,
                    registry = registry,
                    outbox = outbox,
                    progressSyncEnabled = MutableStateFlow(false),
                )

            coordinator
                .sinkFor("server")!!
                .progress(
                    itemId = "item",
                    sessionId = "session",
                    positionTicks = 20L,
                    isPaused = false,
                )

            assertTrue(outbox.events.value.isEmpty())
            assertEquals(0, requests)

            enqueue(outbox, PlaybackOutboxEventKind.Progress, positionTicks = 30L)
            val summary = coordinator.flushPendingOnce()

            assertEquals(1, summary.pendingCount)
            assertFalse(summary.hasRetryablePending)
            assertEquals(1, outbox.events.value.size)
            assertEquals(0, requests)
        }

    private fun enqueue(
        outbox: PlaybackEventOutbox,
        kind: PlaybackOutboxEventKind,
        positionTicks: Long,
    ) {
        outbox.enqueue(
            kind = kind,
            serverId = "server",
            itemId = "item",
            sessionId = "session",
            positionTicks = positionTicks,
            isPaused = false,
            playMethod = "DirectPlay",
        )
    }
}
