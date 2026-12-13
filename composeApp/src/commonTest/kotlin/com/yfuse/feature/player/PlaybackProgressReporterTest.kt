package com.yfuse.feature.player

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PlaybackProgressReporterTest {
    @Test
    fun lostClockOnFailureKeepsTheLastPositionOnlyForTheSameEpisode() =
        runTest {
            val events = mutableListOf<Event>()
            val reporter =
                PlaybackProgressReporter(
                    listOf(
                        PlayerMediaItem("e1", "direct", "hls", "第一集"),
                        PlayerMediaItem("e2", "direct", "hls", "第二集"),
                    ),
                    RecordingSink(events),
                    backgroundScope,
                )
            reporter.update(PlaybackState(playing = true, positionMs = 95_000L, durationMs = 600_000L))
            runCurrent()
            val failure = PlaybackState(error = "定位失败")
            reporter.update(failure)
            runCurrent()
            assertEquals(950_000_000L, events.last().ticks)
            reporter.close(failure.copy(currentIndex = 1))
            runCurrent()
            assertEquals(950_000_000L, events.last { it.itemId == "e1" }.ticks)
            assertEquals("e2", events.last().itemId)
            assertEquals(0L, events.last().ticks)
        }

    @Test
    fun realRewindAndImmediateCloseOnFailureHaveDifferentClocks() =
        runTest {
            for (failed in listOf(true, false)) {
                val events = mutableListOf<Event>()
                val reporter =
                    PlaybackProgressReporter(
                        listOf(PlayerMediaItem("movie", "direct", "hls", "电影")),
                        RecordingSink(events),
                        backgroundScope,
                    )
                reporter.update(PlaybackState(playing = true, positionMs = 92_000L))
                runCurrent()
                reporter.close(PlaybackState(error = if (failed) "定位失败" else null))
                runCurrent()
                assertEquals(if (failed) 920_000_000L else 0L, events.last().ticks)
            }
        }

    @Test
    fun ended_only_change_is_reported_without_waiting_for_close() =
        runTest {
            val events = mutableListOf<Event>()
            val reporter =
                PlaybackProgressReporter(
                    listOf(PlayerMediaItem("movie", "direct", "hls", "电影")),
                    RecordingSink(events),
                    backgroundScope,
                )
            val paused = PlaybackState(playing = false, positionMs = 60_000L, durationMs = 60_000L)
            reporter.update(paused)
            runCurrent()
            reporter.update(paused.copy(ended = true))
            runCurrent()
            assertEquals(listOf("started", "stopped"), events.map(Event::kind))
            reporter.close(paused.copy(ended = true))
            runCurrent()
            assertEquals(listOf("started", "stopped"), events.map(Event::kind))
        }

    @Test
    fun one_sink_exception_does_not_prevent_the_later_stop_attempt() =
        runTest {
            val delivered = mutableListOf<String>()
            var failFirstStart = true
            val sink =
                object : PlaybackEventSink {
                    override suspend fun started(
                        itemId: String,
                        sessionId: String,
                        positionTicks: Long,
                        isPaused: Boolean,
                    ) {
                        if (failFirstStart) {
                            failFirstStart = false
                            error("temporary sink failure")
                        }
                        delivered += "started"
                    }

                    override suspend fun progress(
                        itemId: String,
                        sessionId: String,
                        positionTicks: Long,
                        isPaused: Boolean,
                    ) {
                        delivered += "progress"
                    }

                    override suspend fun stopped(
                        itemId: String,
                        sessionId: String,
                        positionTicks: Long,
                        isPaused: Boolean,
                    ) {
                        delivered += "stopped"
                    }
                }
            val reporter =
                PlaybackProgressReporter(
                    items = listOf(PlayerMediaItem("movie", "direct", "hls", "电影")),
                    sink = sink,
                    scope = this,
                )

            reporter.update(PlaybackState(playing = true, positionMs = 1_000L))
            runCurrent()
            reporter.close(PlaybackState(playing = false, positionMs = 8_000L))
            runCurrent()

            assertEquals(listOf("progress", "stopped"), delivered)
        }

    @Test
    fun reports_start_seek_transition_and_stop_in_order() =
        runTest {
            val events = mutableListOf<Event>()
            val reporter =
                PlaybackProgressReporter(
                    items =
                        listOf(
                            PlayerMediaItem("e1", "direct-1", "transcode-1", "第一集"),
                            PlayerMediaItem("e2", "direct-2", "transcode-2", "第二集"),
                        ),
                    sink = RecordingSink(events),
                    scope = this,
                )

            reporter.update(PlaybackState(playing = true, positionMs = 1_000L, currentIndex = 0, itemCount = 2))
            runCurrent()
            reporter.update(PlaybackState(playing = true, positionMs = 7_000L, currentIndex = 0, itemCount = 2))
            runCurrent()
            reporter.update(PlaybackState(playing = true, positionMs = 18_000L, currentIndex = 0, itemCount = 2))
            runCurrent()
            reporter.update(PlaybackState(playing = true, positionMs = 0L, currentIndex = 1, itemCount = 2))
            runCurrent()
            reporter.close(PlaybackState(playing = false, positionMs = 4_000L, currentIndex = 1, itemCount = 2))
            runCurrent()

            assertEquals(
                listOf(
                    "started:e1:10000000:false",
                    "progress:e1:70000000:false",
                    "progress:e1:180000000:false",
                    "stopped:e1:180000000:false",
                    "started:e2:0:false",
                    "progress:e2:40000000:true",
                    "stopped:e2:40000000:true",
                ),
                events.map(Event::summary),
            )
            assertEquals(events[0].sessionId, events[1].sessionId)
            assertEquals(events[1].sessionId, events[3].sessionId)
        }

    @Test
    fun natural_end_reports_stopped_without_waiting_for_screen_close() =
        runTest {
            val events = mutableListOf<Event>()
            val reporter =
                PlaybackProgressReporter(
                    items = listOf(PlayerMediaItem("movie", "direct", "transcode", "电影")),
                    sink = RecordingSink(events),
                    scope = this,
                )

            reporter.update(PlaybackState(playing = true, positionMs = 2_000L))
            runCurrent()
            reporter.update(
                PlaybackState(
                    playing = false,
                    positionMs = 7_200_000L,
                    durationMs = 7_200_000L,
                    buffering = false,
                    ended = true,
                ),
            )
            runCurrent()
            reporter.close(PlaybackState(positionMs = 7_200_000L, durationMs = 7_200_000L, ended = true))
            runCurrent()

            assertEquals(
                listOf(
                    "started:movie:20000000:false",
                    "stopped:movie:72000000000:true",
                ),
                events.map(Event::summary),
            )
        }

    /**
     * The reports have to name the session the stream URLs were built with. When they did not,
     * `Playing/Stopped` described a session the server had no encoding for, so the transcode
     * it was reporting the end of kept running.
     */
    @Test
    fun reports_carry_the_session_id_the_stream_urls_were_built_with() =
        runTest {
            val events = mutableListOf<Event>()
            val reporter =
                PlaybackProgressReporter(
                    items =
                        listOf(
                            PlayerMediaItem(
                                id = "e1",
                                url = "direct-1?PlaySessionId=yfuse-abc",
                                transcodeUrl = "transcode-1?PlaySessionId=yfuse-abc",
                                title = "第一集",
                                playSessionId = "yfuse-abc",
                            ),
                        ),
                    sink = RecordingSink(events),
                    scope = this,
                )

            reporter.update(PlaybackState(playing = true, positionMs = 1_000L))
            runCurrent()
            reporter.close(PlaybackState(positionMs = 5_000L))
            runCurrent()

            assertEquals(listOf("started", "progress", "stopped"), events.map(Event::kind))
            assertEquals(List(3) { "yfuse-abc" }, events.map(Event::sessionId))
        }

    @Test
    fun version_handover_stops_old_session_and_reports_the_new_session() =
        runTest {
            val events = mutableListOf<Event>()
            val sink = RecordingSink(events)
            val original =
                PlayerMediaItem(
                    id = "movie",
                    url = "direct/original",
                    transcodeUrl = "hls/original",
                    title = "电影",
                    playSessionId = "session-original",
                    versions =
                        listOf(
                            PlayerMediaVersion(
                                id = "alternate",
                                label = "备用版本",
                                detail = "",
                                url = "direct/alternate",
                                transcodeUrl = "hls/alternate",
                                fallbackTranscodeUrl = "progressive/alternate",
                                playSessionId = "session-alternate",
                            ),
                        ),
                )

            val reporter = PlaybackProgressReporter(listOf(original), sink, this)
            reporter.update(PlaybackState(playing = true, positionMs = 1_000L))
            runCurrent()
            reporter.rebind(
                items = listOf(original.withVersion("alternate")),
                state = PlaybackState(playing = true, positionMs = 3_000L),
            )
            runCurrent()
            reporter.close(PlaybackState(positionMs = 5_000L))
            runCurrent()

            assertEquals(
                listOf(
                    "session-original",
                    "session-original",
                    "session-alternate",
                    "session-alternate",
                    "session-alternate",
                ),
                events.map(Event::sessionId),
            )
            assertEquals(
                listOf("started", "stopped", "started", "progress", "stopped"),
                events.map(Event::kind),
            )
        }

    @Test
    fun appending_an_episode_does_not_restart_the_active_session() =
        runTest {
            val events = mutableListOf<Event>()
            val first =
                PlayerMediaItem(
                    "e1",
                    "direct-1",
                    "hls-1",
                    "第一集",
                    playSessionId = "session-1",
                )
            val second =
                PlayerMediaItem(
                    "e2",
                    "direct-2",
                    "hls-2",
                    "第二集",
                    playSessionId = "session-2",
                )
            val reporter = PlaybackProgressReporter(listOf(first), RecordingSink(events), this)
            reporter.update(PlaybackState(playing = true, currentIndex = 0, positionMs = 1_000L))
            runCurrent()

            reporter.rebind(
                listOf(first, second),
                PlaybackState(playing = true, currentIndex = 0, positionMs = 2_000L),
            )
            runCurrent()
            assertEquals(listOf("started"), events.map(Event::kind))

            reporter.update(PlaybackState(playing = true, currentIndex = 1, positionMs = 0L))
            runCurrent()
            reporter.close(PlaybackState(currentIndex = 1, positionMs = 1_000L))
            runCurrent()

            assertEquals(
                listOf("session-1", "session-1", "session-2", "session-2", "session-2"),
                events.map(Event::sessionId),
            )
            assertEquals(
                listOf("started", "stopped", "started", "progress", "stopped"),
                events.map(Event::kind),
            )
        }

    @Test
    fun reordering_the_queue_follows_the_active_session_instead_of_the_old_numeric_index() =
        runTest {
            val events = mutableListOf<Event>()
            val first =
                PlayerMediaItem(
                    "e1",
                    "direct-1",
                    "hls-1",
                    "第一集",
                    playSessionId = "session-1",
                )
            val second =
                PlayerMediaItem(
                    "e2",
                    "direct-2",
                    "hls-2",
                    "第二集",
                    playSessionId = "session-2",
                )
            val reporter = PlaybackProgressReporter(listOf(first, second), RecordingSink(events), this)
            reporter.update(
                PlaybackState(playing = true, currentIndex = 1, positionMs = 1_000L, itemCount = 2),
            )
            runCurrent()

            // Queue refresh arrives before the rebuilt engine publishes its remapped index. Index 1
            // still means e2 in the old queue, but means e1 in the new queue.
            reporter.rebind(
                listOf(second, first),
                PlaybackState(playing = true, currentIndex = 1, positionMs = 2_000L, itemCount = 2),
            )
            runCurrent()
            reporter.update(
                PlaybackState(playing = true, currentIndex = 0, positionMs = 2_000L, itemCount = 2),
            )
            runCurrent()
            reporter.close(
                PlaybackState(playing = false, currentIndex = 0, positionMs = 3_000L, itemCount = 2),
            )
            runCurrent()

            assertEquals(listOf("e2", "e2", "e2"), events.map(Event::itemId))
            assertEquals(listOf("started", "progress", "stopped"), events.map(Event::kind))
            assertTrue(events.all { it.sessionId == "session-2" })
        }

    @Test
    fun shrinking_the_queue_remaps_the_active_index_without_starting_the_session_twice() =
        runTest {
            val events = mutableListOf<Event>()
            val first =
                PlayerMediaItem(
                    "e1",
                    "direct-1",
                    "hls-1",
                    "第一集",
                    playSessionId = "session-1",
                )
            val second =
                PlayerMediaItem(
                    "e2",
                    "direct-2",
                    "hls-2",
                    "第二集",
                    playSessionId = "session-2",
                )
            val third =
                PlayerMediaItem(
                    "e3",
                    "direct-3",
                    "hls-3",
                    "第三集",
                    playSessionId = "session-3",
                )
            val reporter =
                PlaybackProgressReporter(
                    listOf(first, second, third),
                    RecordingSink(events),
                    this,
                )
            reporter.update(
                PlaybackState(playing = true, currentIndex = 2, positionMs = 1_000L, itemCount = 3),
            )
            runCurrent()

            // e3 survives at index 1. The old implementation left activeIndex=2 pointing past the
            // shortened list, then treated the next update as a second start of the same session.
            reporter.rebind(
                listOf(second, third),
                PlaybackState(playing = true, currentIndex = 2, positionMs = 2_000L, itemCount = 3),
            )
            runCurrent()
            reporter.update(
                PlaybackState(playing = true, currentIndex = 1, positionMs = 2_000L, itemCount = 2),
            )
            runCurrent()
            reporter.close(
                PlaybackState(playing = false, currentIndex = 1, positionMs = 3_000L, itemCount = 2),
            )
            runCurrent()

            assertEquals(listOf("e3", "e3", "e3"), events.map(Event::itemId))
            assertEquals(listOf("started", "progress", "stopped"), events.map(Event::kind))
            assertTrue(events.all { it.sessionId == "session-3" })
        }

    @Test
    fun recoverable_engine_error_does_not_delete_session_before_handover() =
        runTest {
            val events = mutableListOf<Event>()
            val item =
                PlayerMediaItem(
                    "movie",
                    "direct",
                    "hls",
                    "电影",
                    playSessionId = "session",
                )
            val reporter = PlaybackProgressReporter(listOf(item), RecordingSink(events), this)
            reporter.update(PlaybackState(playing = true, positionMs = 1_000L))
            runCurrent()

            reporter.update(
                PlaybackState(
                    playing = false,
                    positionMs = 1_500L,
                    error = "当前引擎失败",
                    fallbacksExhausted = true,
                ),
            )
            runCurrent()

            assertEquals(listOf("started", "progress"), events.map(Event::kind))
            reporter.close(PlaybackState(positionMs = 1_500L, error = "全部失败"))
            runCurrent()
            assertEquals("stopped", events.last().kind)
        }

    @Test
    fun an_entry_without_a_session_id_still_gets_one() =
        runTest {
            // Offline files, and queues marshalled by a build that predates the field.
            val events = mutableListOf<Event>()
            val reporter =
                PlaybackProgressReporter(
                    items = listOf(PlayerMediaItem("e1", "file:///movie.mkv", "", "本地文件")),
                    sink = RecordingSink(events),
                    scope = this,
                )

            reporter.update(PlaybackState(playing = true, positionMs = 1_000L))
            runCurrent()
            reporter.close(PlaybackState(positionMs = 1_000L))
            runCurrent()

            assertTrue(events.isNotEmpty())
            assertTrue(events.all { it.sessionId.isNotBlank() }, events.toString())
        }

    @Test
    fun slow_sink_coalesces_seek_storm_and_closes_with_the_latest_state() =
        runTest {
            val events = mutableListOf<Event>()
            val releaseStarted = CompletableDeferred<Unit>()
            val sink =
                object : PlaybackEventSink {
                    override suspend fun started(
                        itemId: String,
                        sessionId: String,
                        positionTicks: Long,
                        isPaused: Boolean,
                    ) {
                        releaseStarted.await()
                        events += Event("started", itemId, sessionId, positionTicks, isPaused)
                    }

                    override suspend fun progress(
                        itemId: String,
                        sessionId: String,
                        positionTicks: Long,
                        isPaused: Boolean,
                    ) {
                        events += Event("progress", itemId, sessionId, positionTicks, isPaused)
                    }

                    override suspend fun stopped(
                        itemId: String,
                        sessionId: String,
                        positionTicks: Long,
                        isPaused: Boolean,
                    ) {
                        events += Event("stopped", itemId, sessionId, positionTicks, isPaused)
                    }
                }
            val reporter =
                PlaybackProgressReporter(
                    items = listOf(PlayerMediaItem("movie", "direct", "hls", "电影")),
                    sink = sink,
                    scope = this,
                )

            reporter.update(PlaybackState(playing = true, positionMs = 1_000L))
            runCurrent()
            repeat(2_000) { index ->
                reporter.update(
                    PlaybackState(
                        playing = true,
                        positionMs = (index + 2L) * 6_000L,
                    ),
                )
            }
            val finalPositionMs = 12_345_000L
            reporter.close(PlaybackState(playing = false, positionMs = finalPositionMs))

            releaseStarted.complete(Unit)
            runCurrent()

            assertEquals(listOf("started", "progress", "stopped"), events.map(Event::kind))
            assertEquals(finalPositionMs * 10_000L, events[1].ticks)
            assertEquals(finalPositionMs * 10_000L, events[2].ticks)
        }

    @Test
    fun a_natural_advance_stops_the_departed_episode_where_it_was_last_seen() =
        runTest {
            val events = mutableListOf<Event>()
            val reporter =
                PlaybackProgressReporter(
                    items =
                        listOf(
                            PlayerMediaItem("e1", "direct-1", "transcode-1", "第1集"),
                            PlayerMediaItem("e2", "direct-2", "transcode-2", "第2集"),
                        ),
                    sink = RecordingSink(events),
                    // The actor outlives the test body; no close() here, so it must not hold runTest.
                    scope = backgroundScope,
                )

            fun first(positionMs: Long) =
                PlaybackState(
                    playing = true,
                    positionMs = positionMs,
                    durationMs = 60_000L,
                    currentIndex = 0,
                    itemCount = 2,
                )

            reporter.update(first(50_000L))
            runCurrent()
            // Sampled every half second to the end; none of these is due for a ten-second report.
            var positionMs = 50_500L
            while (positionMs <= 59_500L) {
                reporter.update(first(positionMs))
                positionMs += 500L
            }
            runCurrent()
            // The queue advances before the first episode reports an ended state.
            reporter.update(
                PlaybackState(playing = true, positionMs = 0L, durationMs = 58_000L, currentIndex = 1, itemCount = 2),
            )
            runCurrent()

            assertEquals(
                listOf(
                    "started:e1:500000000:false",
                    "stopped:e1:595000000:false",
                    "started:e2:0:false",
                ),
                events.map(Event::summary),
            )
        }

    @Test
    fun a_departure_never_moves_the_stop_of_a_different_entry() =
        runTest {
            val events = mutableListOf<Event>()
            val reporter =
                PlaybackProgressReporter(
                    items =
                        listOf(
                            PlayerMediaItem("e1", "direct-1", "transcode-1", "第1集"),
                            PlayerMediaItem("e2", "direct-2", "transcode-2", "第2集"),
                            PlayerMediaItem("e3", "direct-3", "transcode-3", "第3集"),
                        ),
                    sink = RecordingSink(events),
                    // The actor outlives the test body; no close() here, so it must not hold runTest.
                    scope = backgroundScope,
                )

            reporter.update(PlaybackState(playing = true, positionMs = 30_000L, currentIndex = 0, itemCount = 3))
            runCurrent()
            // Two quick switches before the actor runs: the departure names e2, which never started.
            reporter.update(PlaybackState(playing = true, positionMs = 2_000L, currentIndex = 1, itemCount = 3))
            reporter.update(PlaybackState(playing = true, positionMs = 0L, currentIndex = 2, itemCount = 3))
            runCurrent()

            assertEquals(
                listOf(
                    "started:e1:300000000:false",
                    "stopped:e1:300000000:false",
                    "started:e3:0:false",
                ),
                events.map(Event::summary),
            )
        }

    @Test
    fun rebindAndTheSamePlayerTickKeepThePlayingEpisodeUntilTheEngineRemaps() =
        runTest {
            val queue = listOf(episode("one"), episode("two"))
            val events = mutableListOf<Event>()
            val reporter = PlaybackProgressReporter(queue, RecordingSink(events), backgroundScope)
            val sample = PlaybackState(playing = true, currentIndex = 1, positionMs = 42_000L, itemCount = 2)
            reporter.update(sample)
            runCurrent()
            val oldClock = sample.copy(positionMs = 43_000L)
            reporter.rebind(queue.reversed(), oldClock)
            reporter.update(oldClock)
            PlaybackBackgroundNotifier.notifyAppBackground()
            runCurrent()
            reporter.close(oldClock.copy(playing = false))
            runCurrent()
            assertTrue(events.all { it.itemId == "two" }, events.toString())
            assertEquals("stopped:two:430000000:true", events.last().summary())
        }

    @Test
    fun invalidEngineIndexNeverReportsAnotherEpisodesClock() =
        runTest {
            val events = mutableListOf<Event>()
            val queue = listOf(episode("first"), episode("current"), episode("last"))
            val reporter = PlaybackProgressReporter(queue, RecordingSink(events), backgroundScope)
            val sample = PlaybackState(playing = true, currentIndex = 1, positionMs = 30_000L)
            reporter.update(sample)
            runCurrent()
            reporter.update(sample.copy(positionMs = 32_000L))
            reporter.update(PlaybackState(currentIndex = -1))
            runCurrent()
            reporter.close(PlaybackState(currentIndex = 3, ended = true))
            runCurrent()
            assertEquals(listOf("current", "current"), events.map(Event::itemId))
            assertEquals(320_000_000L, events.last().ticks)
        }

    @Test
    fun preloadingFollowsTheNewQueueEvenWhenTheReportingActorHasNotCaughtUp() =
        runTest {
            val warmed = mutableListOf<String>()
            val preloader =
                object : PlaybackSourcePreloader {
                    override fun preload(item: PlayerMediaItem): PlaybackSourcePreload {
                        warmed += item.id
                        return noOpPlaybackSourcePreload()
                    }
                }
            val current = episode("current")
            val reporter =
                PlaybackProgressReporter(
                    listOf(current, episode("removed")),
                    RecordingSink(mutableListOf()),
                    backgroundScope,
                    sourcePreloader = preloader,
                )
            val nearEnd = PlaybackState(playing = true, positionMs = 51_000L, durationMs = 60_000L)
            reporter.rebind(listOf(current, episode("next")), nearEnd)
            reporter.update(nearEnd)
            reporter.close(nearEnd)
            runCurrent()
            assertEquals(listOf("next"), warmed)
        }

    @Test
    fun aTimedOutStopDoesNotLoseTheNextStartOrTerminateReporting() =
        runTest {
            val events = mutableListOf<Event>()
            val recording = RecordingSink(events)
            val sink =
                object : PlaybackEventSink by recording {
                    override suspend fun stoppedWithMethod(
                        itemId: String,
                        sessionId: String,
                        positionTicks: Long,
                        isPaused: Boolean,
                        playMethod: String,
                    ) {
                        if (itemId == "one") throw kotlinx.coroutines.CancellationException("request timeout")
                        recording.stopped(itemId, sessionId, positionTicks, isPaused)
                    }
                }
            val reporter = PlaybackProgressReporter(listOf(episode("one"), episode("two")), sink, backgroundScope)
            reporter.update(PlaybackState(playing = true))
            runCurrent()
            val second = PlaybackState(playing = true, currentIndex = 1, positionMs = 7_000L)
            reporter.update(second)
            runCurrent()
            reporter.close(second)
            runCurrent()
            assertEquals(
                listOf("started:one:0:false", "started:two:70000000:false", "stopped:two:70000000:false"),
                events.map(Event::summary),
            )
        }

    @Test
    fun closeOnANewIndexFlushesTheFinalUnreportedSampleOfTheDepartedItem() =
        runTest {
            val events = mutableListOf<Event>()
            val reporter = PlaybackProgressReporter(listOf(episode("one"), episode("two")), RecordingSink(events), this)
            val first = PlaybackState(playing = true, positionMs = 33_000L)
            reporter.update(first)
            runCurrent()
            reporter.update(first.copy(positionMs = 36_000L))
            reporter.close(PlaybackState(currentIndex = 1, positionMs = 500L))
            runCurrent()
            assertEquals(360_000_000L, events.single { it.kind == "stopped" && it.itemId == "one" }.ticks)
            assertEquals("stopped:two:5000000:true", events.last().summary())
        }

    @Test
    fun cancellingTheOwnerReleasesItsBackgroundListenerEvenWithoutClose() =
        runTest {
            val before = PlaybackBackgroundNotifier.listenerCount()
            val job = Job()
            val scope = CoroutineScope(coroutineContext + job)
            val reporter = PlaybackProgressReporter(listOf(episode("one")), RecordingSink(mutableListOf()), scope)
            assertEquals(before + 1, PlaybackBackgroundNotifier.listenerCount())
            job.cancel()
            runCurrent()
            assertEquals(before, PlaybackBackgroundNotifier.listenerCount())
            reporter.close(PlaybackState())
            assertEquals(before, PlaybackBackgroundNotifier.listenerCount())
        }

    private fun episode(id: String) = PlayerMediaItem(id, "direct/$id", "hls/$id", id, playSessionId = "play-$id")

    private data class Event(
        val kind: String,
        val itemId: String,
        val sessionId: String,
        val ticks: Long,
        val paused: Boolean,
    ) {
        fun summary() = "$kind:$itemId:$ticks:$paused"
    }

    private class RecordingSink(
        private val events: MutableList<Event>,
    ) : PlaybackEventSink {
        override suspend fun started(
            itemId: String,
            sessionId: String,
            positionTicks: Long,
            isPaused: Boolean,
        ) {
            events += Event("started", itemId, sessionId, positionTicks, isPaused)
        }

        override suspend fun progress(
            itemId: String,
            sessionId: String,
            positionTicks: Long,
            isPaused: Boolean,
        ) {
            events += Event("progress", itemId, sessionId, positionTicks, isPaused)
        }

        override suspend fun stopped(
            itemId: String,
            sessionId: String,
            positionTicks: Long,
            isPaused: Boolean,
        ) {
            events += Event("stopped", itemId, sessionId, positionTicks, isPaused)
        }
    }
}
