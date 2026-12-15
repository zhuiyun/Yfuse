package com.yfuse.core.cast

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CastStateMachineTest {
    @Test
    fun outputEvidenceMustMatchTheCurrentQueueItem() {
        val state = CastState(sessionRevision = 3L, currentQueueIndex = 1, queueSize = 2)
        assertEquals(state, state.withReceiverOutputReceipt(3L, true, true, true, "old", 0))
        assertTrue(state.withReceiverOutputReceipt(3L, true, true, true, "new", 1).outputEvidence.dolbyVisionOutput)
    }

    private val receiver = CastDevice("chromecast:lounge", "客厅电视")

    @Test
    fun a_delayed_queue_mirror_cannot_advance_the_wrong_episode() {
        val ended =
            CastState(
                activeDevice = receiver,
                sessionConfirmed = true,
                status = CastPlaybackStatus.Ended,
                currentQueueIndex = 2,
                queueSize = 3,
            )
        assertFalse(ended.endedOnItem(1))
        assertTrue(ended.endedOnItem(2))
        assertFalse(ended.copy(termination = CastTermination.UserStop).endedOnItem(2))
        assertFalse(ended.copy(status = CastPlaybackStatus.Playing).endedOnItem(2))
        assertTrue(ended.copy(queueSize = 0, currentQueueIndex = 0).endedOnItem(4))
    }

    @Test
    fun onlyTrimTheRemoteTailWhenCancellationBelongsToThatEpisode() {
        val current =
            CastState(
                activeDevice = receiver,
                sessionConfirmed = true,
                status = CastPlaybackStatus.Playing,
                queueSize = 4,
                currentQueueIndex = 1,
            )
        assertTrue(current.shouldTrimQueue(allowAutoAdvance = false, localIndex = 1))
        assertFalse(current.shouldTrimQueue(allowAutoAdvance = true, localIndex = 1))
        assertFalse(current.shouldTrimQueue(allowAutoAdvance = false, localIndex = 0))
        assertFalse(current.copy(queueSize = 2).shouldTrimQueue(allowAutoAdvance = false, localIndex = 1))
        assertFalse(current.copy(status = CastPlaybackStatus.Ended).shouldTrimQueue(false, 1))
    }

    @Test
    fun receiver_state_transitions_only_become_active_after_confirmation() {
        val connecting = CastState().connectingTo(receiver, positionMs = 42_000L)

        assertEquals(CastPlaybackStatus.Connecting, connecting.status)
        assertEquals(1L, connecting.sessionRevision)
        assertEquals(42_000L, connecting.positionMs)
        assertFalse(connecting.positionConfirmed)
        assertFalse(connecting.hasActiveSession)

        val buffering =
            connecting.remoteUpdate(
                status = CastPlaybackStatus.Buffering,
                positionMs = 42_500L,
                durationMs = 120_000L,
            )
        assertTrue(buffering.sessionConfirmed)
        assertTrue(buffering.positionConfirmed)
        assertTrue(buffering.hasActiveSession)

        val playing = buffering.remoteUpdate(CastPlaybackStatus.Playing, positionMs = 43_000L)
        assertTrue(playing.lastRemoteWasPlaying)

        val paused = playing.remoteUpdate(CastPlaybackStatus.Paused, positionMs = 44_000L)
        assertFalse(paused.lastRemoteWasPlaying)

        val ended = paused.remoteUpdate(CastPlaybackStatus.Ended, positionMs = 120_000L)
        assertEquals(CastPlaybackStatus.Ended, ended.status)
        assertFalse(ended.lastRemoteWasPlaying)
    }

    @Test
    fun command_failure_preserves_last_confirmed_transport_intent() {
        val failed =
            CastState()
                .connectingTo(receiver, positionMs = 0L)
                .remoteUpdate(CastPlaybackStatus.Playing, positionMs = 15_000L)
                .commandFailed("接收端拒绝调节音量")

        assertEquals(CastPlaybackStatus.Error, failed.status)
        assertTrue(failed.sessionConfirmed)
        assertTrue(failed.lastRemoteWasPlaying)
        assertEquals("接收端拒绝调节音量", failed.error)
    }

    @Test
    fun an_acknowledged_resume_while_buffering_restores_local_playback_until_the_next_confirmed_pause() {
        val paused = CastState().connectingTo(receiver, 20_000L).remoteUpdate(CastPlaybackStatus.Paused, 21_000L)
        assertFalse(paused.remoteUpdate(CastPlaybackStatus.Buffering).lastRemoteWasPlaying)
        val resuming = paused.remoteUpdate(CastPlaybackStatus.Buffering, resumeConfirmed = true)
        assertEquals(21_000L, resuming.positionMs)
        assertTrue(resuming.remoteUpdate(CastPlaybackStatus.Buffering).lastRemoteWasPlaying)
        assertFalse(resuming.remoteUpdate(CastPlaybackStatus.Paused).lastRemoteWasPlaying)
    }

    @Test
    fun unexpected_disconnect_recovers_from_last_confirmed_remote_position() {
        val disconnected =
            CastState()
                .connectingTo(receiver, positionMs = 0L)
                .remoteUpdate(CastPlaybackStatus.Playing, positionMs = 91_250L)
                .unexpectedDisconnect("连接中断")

        assertEquals(
            CastRecoveryDecision(positionMs = 91_250L, resumePlayback = true, reason = "连接中断"),
            castRecoveryDecision(disconnected, fallbackPositionMs = 7_000L),
        )
    }

    @Test
    fun unconfirmed_remote_position_uses_local_fallback_on_disconnect() {
        val disconnected =
            CastState()
                .connectingTo(receiver, positionMs = 30_000L)
                .unexpectedDisconnect("加载期间连接中断")

        assertEquals(
            CastRecoveryDecision(positionMs = 12_000L, resumePlayback = false, reason = "加载期间连接中断"),
            castRecoveryDecision(disconnected, fallbackPositionMs = 12_000L),
        )
    }

    @Test
    fun a_load_the_receiver_never_played_resumes_here_from_this_phones_position() {
        // 2026-10-01: PLAYING at 0:00:00 from a cast started at 1:08. Stopping put the phone at 0.
        val accepted =
            CastState()
                .connectingTo(receiver, positionMs = 68_187L)
                .remoteUpdate(CastPlaybackStatus.Buffering)
                .copy(lastRemoteWasPlaying = true, relayed = true)
        assertFalse(accepted.positionConfirmed)
        assertTrue(accepted.hasActiveSession)

        val failed = accepted.startFailed("「客厅电视」读取视频后没有开始播放，可能不支持它的格式")
        assertFalse(failed.hasActiveSession)
        assertFalse(failed.relayed)
        assertEquals(CastTermination.Unexpected, failed.termination)
        assertEquals(
            CastRecoveryDecision(
                positionMs = 68_187L,
                resumePlayback = true,
                reason = "「客厅电视」读取视频后没有开始播放，可能不支持它的格式",
            ),
            castRecoveryDecision(failed, fallbackPositionMs = 68_187L),
        )
    }

    @Test
    fun a_relayed_session_is_marked_until_the_next_load_or_its_end() {
        val relayed =
            CastState()
                .connectingTo(receiver, positionMs = 0L)
                .remoteUpdate(CastPlaybackStatus.Playing)
                .copy(relayed = true)
        assertTrue(relayed.remoteUpdate(CastPlaybackStatus.Paused).relayed)
        assertFalse(relayed.connectingTo(receiver, positionMs = 0L).relayed)
        assertFalse(relayed.userStopped().relayed)
        assertFalse(relayed.unexpectedDisconnect("连接中断").relayed)
    }

    @Test
    fun explicit_stop_never_triggers_disconnect_recovery() {
        val stopped =
            CastState()
                .connectingTo(receiver, positionMs = 1_000L)
                .remoteUpdate(CastPlaybackStatus.Paused, positionMs = 2_000L)
                .userStopped()

        assertEquals(CastTermination.UserStop, stopped.termination)
        assertFalse(stopped.hasActiveSession)
        assertNull(castRecoveryDecision(stopped, fallbackPositionMs = 3_000L))
    }

    @Test
    fun receiver_evidence_is_revision_scoped_and_cleared_between_loads() {
        val first =
            CastState()
                .connectingTo(receiver, positionMs = 0L)
                .withReceiverCapabilities(
                    revision = 1L,
                    dolbyVision = CastCapability.Supported,
                    dolbyAtmos = CastCapability.Supported,
                    requestedMedia = CastCapability.Supported,
                ).withReceiverOutputReceipt(
                    revision = 1L,
                    playbackConfirmed = true,
                    dolbyVisionOutput = true,
                    dolbyAtmosOutput = true,
                    detail = "PLAYING",
                )

        assertTrue(first.capabilities.receiverConfirmed)
        assertTrue(first.outputEvidence.dolbyVisionOutput)
        assertTrue(first.outputEvidence.dolbyAtmosOutput)

        val second = first.connectingTo(receiver, positionMs = 10_000L)
        assertEquals(2L, second.sessionRevision)
        assertFalse(second.capabilities.receiverConfirmed)
        assertFalse(second.outputEvidence.receiverConfirmed)
        assertEquals(
            second,
            second.withReceiverOutputReceipt(
                revision = 1L,
                playbackConfirmed = true,
                dolbyVisionOutput = true,
                dolbyAtmosOutput = true,
                detail = "stale",
            ),
        )
    }

    @Test
    fun receiver_queue_and_track_state_are_revision_local() {
        val remote =
            CastState()
                .connectingTo(receiver, positionMs = 0L)
                .remoteUpdate(
                    status = CastPlaybackStatus.Playing,
                    queueSize = 3,
                    currentQueueIndex = 2,
                    tracks =
                        listOf(
                            CastTrack(7L, CastTrackKind.Audio, "国语", "zh", selected = true),
                            CastTrack(9L, CastTrackKind.Subtitle, "简体", "zh", selected = false),
                        ),
                )

        assertEquals(3, remote.queueSize)
        assertEquals(2, remote.currentQueueIndex)
        assertEquals(7L, remote.tracks.single { it.selected }.id)

        val nextLoad = remote.connectingTo(receiver, positionMs = 0L)
        assertEquals(0, nextLoad.queueSize)
        assertTrue(nextLoad.tracks.isEmpty())
    }

    @Test
    fun dlna_time_and_cast_start_position_are_bounded_and_precise() {
        assertEquals(3_723_500L, parseDlnaTimeMillis("01:02:03.500"))
        assertEquals("00:01:30", formatDlnaTime(90_999L))
        assertEquals("00:00:00", formatDlnaTime(-1L))
        assertNull(parseDlnaTimeMillis("NOT_IMPLEMENTED"))
        assertNull(parseDlnaTimeMillis("00:61:00"))

        val requestedStart = CastState().connectingTo(receiver, positionMs = -1L)
        assertEquals(0L, requestedStart.positionMs)
    }

    @Test
    fun invalid_or_missing_url_is_rejected_without_a_load_attempt() {
        assertEquals("没有可用的投屏地址", castMediaUrlError(""))
        assertEquals("投屏地址必须使用 HTTP 或 HTTPS", castMediaUrlError("file:///video.mkv"))
        assertEquals("投屏地址无效", castMediaUrlError("https://server/video id"))
        assertNull(castMediaUrlError("https://server/video.mkv"))
    }
}
