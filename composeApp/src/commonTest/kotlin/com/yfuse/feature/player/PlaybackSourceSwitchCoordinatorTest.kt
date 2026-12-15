package com.yfuse.feature.player

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class PlaybackSourceSwitchCoordinatorTest {
    private val original = PlaybackSourceSwitchContext(1, 2, 3, 0, "episode", "server", "session", Any())

    @Test
    fun obsolete_request_never_stops_the_replacement_encoder() =
        runTest {
            val coordinator = PlaybackSourceSwitchCoordinator()
            val stale = coordinator.begin(original)
            val current = coordinator.begin(original)
            val replaced = original.copy(playSessionId = "replacement")
            assertEquals(
                PlaybackSourceSwitchPreparation.Superseded,
                coordinator.prepare(stale, { original }) { error("must not clean up after a newer request") },
            )
            assertEquals(
                PlaybackSourceSwitchPreparation.Superseded,
                coordinator.prepare(current, { replaced }) { error("must not stop a new session") },
            )
        }

    @Test
    fun delayed_cleanup_cannot_replace_a_changed_playback_request() =
        runTest {
            val replacements =
                listOf(
                    original.copy(queueRevision = 2),
                    original.copy(itemIndex = 1),
                    original.copy(itemId = "next-episode"),
                    original.copy(serverId = "other-server"),
                    original.copy(playSessionId = "new-session"),
                    original.copy(engineGeneration = 3),
                    original.copy(runtimeSessionGeneration = 4),
                    original.copy(engineIdentity = Any()),
                )
            for (replacement in replacements) {
                val coordinator = PlaybackSourceSwitchCoordinator()
                var current = original
                val request = coordinator.begin(current)
                val encoderStopped = CompletableDeferred<Boolean>()
                val pending = async { coordinator.prepare(request, { current }) { encoderStopped.await() } }
                runCurrent()
                assertFalse(pending.isCompleted)

                current = replacement
                encoderStopped.complete(true)

                assertEquals(PlaybackSourceSwitchPreparation.Superseded, pending.await(), replacement.toString())
            }
        }

    @Test
    fun queue_edit_or_leave_and_return_invalidates_even_an_identical_media_identity() =
        runTest {
            val coordinator = PlaybackSourceSwitchCoordinator()
            val request = coordinator.begin(original)
            val encoderStopped = CompletableDeferred<Boolean>()
            val pending = async { coordinator.prepare(request, { original }) { encoderStopped.await() } }
            runCurrent()

            coordinator.invalidate()
            encoderStopped.complete(true)

            assertEquals(PlaybackSourceSwitchPreparation.Superseded, pending.await())
        }

    @Test
    fun observed_same_engine_media_round_trip_does_not_revive_an_old_switch() =
        runTest {
            val coordinator = PlaybackSourceSwitchCoordinator()
            val first = PlaybackState(currentIndex = 0)
            coordinator.observePlayback(original.engineIdentity, first)
            val request = coordinator.begin(original)
            val encoderStopped = CompletableDeferred<Boolean>()
            val pending = async { coordinator.prepare(request, { original }) { encoderStopped.await() } }
            runCurrent()

            coordinator.observePlayback(original.engineIdentity, first.copy(currentIndex = 1))
            coordinator.observePlayback(original.engineIdentity, first)
            encoderStopped.complete(true)

            assertEquals(PlaybackSourceSwitchPreparation.Superseded, pending.await())
        }

    @Test
    fun seek_and_output_evidence_resets_do_not_supersede_a_same_item_switch() =
        runTest {
            val coordinator = PlaybackSourceSwitchCoordinator()
            var state = PlaybackState(currentIndex = 0, positionMs = 10_000L)
            coordinator.observePlayback(original.engineIdentity, state)
            val request = coordinator.begin(original)
            val encoderStopped = CompletableDeferred<Boolean>()
            val pending = async { coordinator.prepare(request, { original }) { encoderStopped.await() } }
            runCurrent()

            // MediaCodec flush, surface replacement and audio-route changes reset output evidence
            // while the current media request stays the same. The handover should use its live position.
            state =
                state.copy(
                    positionMs = 75_000L,
                    diagnostics =
                        state.diagnostics.copy(
                            outputEvidenceGeneration = state.diagnostics.outputEvidenceGeneration + 1,
                            outputEvidence =
                                state.diagnostics.outputEvidence.copy(
                                    sessionRevision = state.diagnostics.outputEvidence.sessionRevision + 1,
                                ),
                        ),
                )
            coordinator.observePlayback(original.engineIdentity, state)
            encoderStopped.complete(true)

            assertEquals(PlaybackSourceSwitchPreparation.Ready, pending.await())
        }

    @Test
    fun a_new_version_or_server_switch_supersedes_an_older_switch_of_either_kind() =
        runTest {
            val coordinator = PlaybackSourceSwitchCoordinator()
            val first = coordinator.begin(original)
            val firstEncoderStopped = CompletableDeferred<Boolean>()
            val pending = async { coordinator.prepare(first, { original }) { firstEncoderStopped.await() } }
            runCurrent()

            val second = coordinator.begin(original)
            assertEquals(PlaybackSourceSwitchPreparation.Ready, coordinator.prepare(second, { original }) { true })
            firstEncoderStopped.complete(true)

            assertEquals(PlaybackSourceSwitchPreparation.Superseded, pending.await())
        }

    @Test
    fun unchanged_playback_requires_successful_cleanup_before_the_switch_is_ready() =
        runTest {
            val coordinator = PlaybackSourceSwitchCoordinator()
            val request = coordinator.begin(original)
            val encoderStopped = CompletableDeferred<Boolean>()
            val pending = async { coordinator.prepare(request, { original }) { encoderStopped.await() } }
            runCurrent()
            assertFalse(pending.isCompleted)
            encoderStopped.complete(false)
            assertEquals(PlaybackSourceSwitchPreparation.CleanupRejected, pending.await())
        }

    @Test
    fun cancellation_does_not_publish_a_preparation_result() =
        runTest {
            val coordinator = PlaybackSourceSwitchCoordinator()
            val request = coordinator.begin(original)
            val encoderStopped = CompletableDeferred<Boolean>()
            var result: PlaybackSourceSwitchPreparation? = null
            val pending = async { result = coordinator.prepare(request, { original }) { encoderStopped.await() } }
            runCurrent()
            pending.cancel()
            encoderStopped.complete(true)
            pending.join()
            assertEquals(null, result)
        }
}
