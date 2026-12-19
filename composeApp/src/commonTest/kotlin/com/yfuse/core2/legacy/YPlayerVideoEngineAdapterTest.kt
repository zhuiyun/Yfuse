package com.yfuse.core2.legacy

import com.yfuse.core.playback.PlaybackDiscKind
import com.yfuse.core.playback.PlaybackDiscMenuCommand
import com.yfuse.core.playback.PlaybackDiscNavigationState
import com.yfuse.core.playback.PlaybackFailureKind
import com.yfuse.core2.api.YOutputEvidenceResetReason
import com.yfuse.core2.api.YPlaybackFailureCategory
import com.yfuse.core2.api.YPlaybackPhase
import com.yfuse.core2.api.YPlaybackRoute
import com.yfuse.core2.api.YPlayer
import com.yfuse.core2.api.YPlayerDiagnostics
import com.yfuse.core2.api.YPlayerState
import com.yfuse.core2.api.YTrack
import com.yfuse.core2.api.YTrackType
import com.yfuse.core2.api.YVideoOutput
import com.yfuse.feature.player.SubtitleAppearance
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class YPlayerVideoEngineAdapterTest {
    @Test
    fun p7RouteRequiresRenderedFramesAndDoesNotCopySourceIntoFallbackOutput() {
        val converted =
            YPlayerDiagnostics(
                dynamicRange = "DolbyVision",
                videoOutputVerified = true,
                dolbyVisionOutput = true,
                convertedP7To81 = true,
            )
        assertTrue(converted.toPlaybackOutputEvidence(YPlaybackPhase.Ready).convertedP7To81)
        assertFalse(converted.toPlaybackOutputEvidence(YPlaybackPhase.Idle).convertedP7To81)
        val waiting = converted.copy(videoOutputVerified = false).toPlaybackOutputEvidence(YPlaybackPhase.Ready)
        assertFalse(waiting.convertedP7To81)
        assertEquals("", waiting.outputDynamicRange)
        val base = converted.copy(convertedP7To81 = false, dolbyVisionOutput = false, dolbyBaseHdr10 = true)
        assertEquals("HDR10", base.toPlaybackOutputEvidence(YPlaybackPhase.Ready).outputDynamicRange)
        val sdr = base.copy(dolbyBaseHdr10 = false, dolbyToneMappedToSdr = true)
        assertEquals("SDR", sdr.toPlaybackOutputEvidence(YPlaybackPhase.Ready).outputDynamicRange)
    }

    @Test
    fun seek_timeout_remains_distinct_through_both_player_adapters() {
        val player = FakeYPlayer()
        player.mutableState.value =
            YPlayerState(
                phase = YPlaybackPhase.Failed,
                positionMs = 6_516_170L,
                error = "timeout",
                errorCategory = YPlaybackFailureCategory.SeekTimeout,
            )
        val engine = YPlayerVideoEngineAdapter(player)
        assertEquals(PlaybackFailureKind.SeekTimeout, engine.state.value.errorKind)
        val restored = VideoEngineYPlayerAdapter(engine).state.value
        assertEquals(YPlaybackFailureCategory.SeekTimeout, restored.errorCategory)
        assertEquals(6_516_170L, restored.positionMs)
    }

    @Test
    fun buffered_duration_is_mapped_from_the_current_playable_range() {
        val player = FakeYPlayer()
        player.mutableState.value = YPlayerState(positionMs = 10_000L, bufferedPositionMs = 97_000L)
        val flow = player.asPlaybackStateFlow()
        assertEquals(87_000L, flow.value.diagnostics.bufferedDurationMs)
        player.mutableState.value = player.mutableState.value.copy(positionMs = 100_000L)
        assertEquals(0L, flow.value.diagnostics.bufferedDurationMs)
    }

    @Test
    fun background_audio_capability_and_video_suspension_follow_the_active_backend() {
        assertFalse(YPlayerVideoEngineAdapter(FakeYPlayer()).supportsBackgroundAudio)
        var supported = true
        val suspensions = mutableListOf<Boolean>()
        val backend =
            object : YPlayer by FakeYPlayer() {
                override val supportsBackgroundAudio: Boolean get() = supported

                override fun setVideoSuspended(suspended: Boolean) {
                    suspensions += suspended
                }
            }
        val adapter = YPlayerVideoEngineAdapter(backend)
        assertTrue(adapter.supportsBackgroundAudio)
        adapter.setVideoSuspended(true)
        adapter.setVideoSuspended(false)
        assertEquals(listOf(true, false), suspensions)
        supported = false
        assertFalse(adapter.supportsBackgroundAudio)
    }

    @Test
    fun position_ticks_reuse_track_lists_but_selection_changes_are_published() {
        val player = FakeYPlayer()
        player.mutableState.value =
            YPlayerState(
                audioTracks = listOf(YTrack("a", YTrackType.Audio, "Audio")),
                subtitleTracks = listOf(YTrack("s", YTrackType.Subtitle, "Subtitle")),
            )
        val flow = player.asPlaybackStateFlow()
        val first = flow.value
        assertSame(first, flow.value)
        player.mutableState.value = player.mutableState.value.copy(positionMs = 500L)
        val tick = flow.value
        assertEquals(500L, tick.positionMs)
        assertSame(first.audioTracks, tick.audioTracks)
        assertSame(first.subtitleTracks, tick.subtitleTracks)
        player.mutableState.value =
            player.mutableState.value.copy(
                subtitleTracks = listOf(YTrack("s", YTrackType.Subtitle, "Subtitle", selected = true)),
            )
        assertTrue(
            flow.value.subtitleTracks
                .single()
                .selected,
        )
        assertSame(tick.audioTracks, flow.value.audioTracks)
    }

    @Test
    fun `an audio decoder before Surface attachment is never video evidence`() {
        val evidence =
            YPlayerDiagnostics(
                decoder = "c2.android.aac.decoder",
                videoCodec = "video/dolby-vision",
                audioCodec = "audio/mp4a-latm",
                audioDecoderName = "c2.android.aac.decoder",
            ).toPlaybackOutputEvidence(YPlaybackPhase.Ready)
        assertEquals("", evidence.videoDecoder)
        assertEquals("c2.android.aac.decoder", evidence.audioDecoder)
    }

    @Test
    fun `typed decoder identities replace an obsolete combined label`() {
        val evidence =
            YPlayerDiagnostics(
                decoder = "c2.android.aac.decoder",
                videoCodec = "video/dolby-vision",
                audioCodec = "audio/mp4a-latm",
                videoDecoderName = "c2.qti.dv.decoder",
                audioDecoderName = "c2.android.aac.decoder",
            ).toPlaybackOutputEvidence(YPlaybackPhase.Ready)
        assertEquals("c2.qti.dv.decoder", evidence.videoDecoder)
        assertEquals("c2.android.aac.decoder", evidence.audioDecoder)
    }

    @Test
    fun `a single untyped decoder with both tracks is ambiguous`() {
        val evidence =
            YPlayerDiagnostics(
                decoder = "c2.android.aac.decoder",
                videoCodec = "video/dolby-vision",
                audioCodec = "audio/mp4a-latm",
            ).toPlaybackOutputEvidence(YPlaybackPhase.Ready)
        assertEquals("", evidence.videoDecoder)
        assertEquals("", evidence.audioDecoder)
    }

    @Test
    fun `secondary subtitle controls reach the native product player`() {
        var track: String? = null
        var offset = 0L
        val player =
            object : YPlayer by FakeYPlayer() {
                override val supportsSecondarySubtitleTrack: Boolean = true
                override val supportsSecondarySubtitleOffset: Boolean = true

                override fun selectSecondarySubtitleTrack(id: String): Boolean {
                    track = id
                    return true
                }

                override fun setSecondarySubtitleOffsetMs(offsetMs: Long): Boolean {
                    offset = offsetMs
                    return true
                }
            }
        val engine = YPlayerVideoEngineAdapter(player)
        assertTrue(engine.supportsSecondarySubtitleTrack)
        assertTrue(engine.supportsSecondarySubtitleOffset)
        assertTrue(engine.selectSecondarySubtitleTrack("sub:2"))
        assertTrue(engine.setSecondarySubtitleOffsetMs(1500L))
        assertEquals("sub:2", track)
        assertEquals(1500L, offset)
        assertFalse(YPlayerVideoEngineAdapter(FakeYPlayer()).supportsSecondarySubtitleTrack)
    }

    @Test
    fun `product player binding unwraps the native Core2 player`() {
        val player = FakeYPlayer()

        assertSame(player, YPlayerVideoEngineAdapter(player).asYPlayer())
    }

    @Test
    fun `Core2 state keeps machine failure and verified output evidence in Legacy UI`() {
        val player = FakeYPlayer()
        val engine = YPlayerVideoEngineAdapter(player)
        player.mutableState.value =
            YPlayerState(
                phase = YPlaybackPhase.Failed,
                positionMs = 5_000L,
                durationMs = 10_000L,
                discNavigation =
                    PlaybackDiscNavigationState(
                        kind = PlaybackDiscKind.BluRay,
                        chapterCount = 8,
                    ),
                error = "failed",
                errorCategory = YPlaybackFailureCategory.Decoder,
                diagnostics =
                    YPlayerDiagnostics(
                        route = YPlaybackRoute.NativeDirect,
                        bufferEvents = 3,
                        demuxer = "MediaExtractor",
                        decoder = "c2.vendor.hevc.decoder",
                        renderer = "Surface",
                        dynamicRange = "Dolby Vision",
                        videoOutput = "Surface 直出",
                        videoOutputVerified = true,
                        outputEvidenceGeneration = 7L,
                        outputEvidenceResetReason = YOutputEvidenceResetReason.SurfaceChanged,
                        dolbyVisionOutput = true,
                        dolbyVisionRpuApplied = true,
                        dolbyVisionEnhancementLayerDelivered = true,
                        dolbyVisionFelComposed = false,
                    ),
            )

        val state = engine.state.value
        assertEquals(3, state.diagnostics.bufferEvents)
        assertEquals(PlaybackFailureKind.Decoder, state.errorKind)
        assertTrue(state.fallbacksExhausted)
        assertFalse(state.automaticFallbackBlocked)
        assertTrue(state.diagnostics.dolbyVisionOutput)
        assertTrue(state.diagnostics.dolbyVisionRpuApplied)
        assertFalse(state.diagnostics.dolbyVisionEnhancementLayerComposed)
        assertEquals("c2.vendor.hevc.decoder", state.diagnostics.decoder)
        assertEquals(7L, state.diagnostics.outputEvidence.sessionRevision)
        assertEquals("SurfaceChanged", state.diagnostics.outputEvidenceResetReason)
        assertEquals(
            com.yfuse.feature.player.PlaybackDynamicRangeOutputMode.DolbyVisionMediaCodec,
            state.diagnostics.outputEvidence.dynamicRangeOutputMode,
        )
        assertEquals(8, state.discNavigation.chapterCount)
    }

    @Test
    fun `authorization failure blocks automatic retry chain without becoming decoder penalty`() {
        val player = FakeYPlayer()
        val engine = YPlayerVideoEngineAdapter(player)
        player.mutableState.value =
            YPlayerState(
                phase = YPlaybackPhase.Failed,
                error = "denied",
                errorCategory = YPlaybackFailureCategory.Authorization,
            )

        assertEquals(PlaybackFailureKind.Authorization, engine.state.value.errorKind)
        assertTrue(engine.state.value.automaticFallbackBlocked)
    }

    @Test
    fun `audio only diagnostics never invent a video decoder`() {
        val evidence =
            YPlayerDiagnostics(
                decoder = "c2.android.aac.decoder",
                audioCodec = "audio/mp4a-latm",
                audioOutputVerified = true,
            ).toPlaybackOutputEvidence(YPlaybackPhase.Ready)

        assertEquals("", evidence.videoDecoder)
        assertEquals("c2.android.aac.decoder", evidence.audioDecoder)
    }

    @Test
    fun `Legacy UI controls are forwarded into YPlayer`() {
        val player = FakeYPlayer()
        val engine = YPlayerVideoEngineAdapter(player)

        engine.play()
        engine.seekTo(12_000L)
        engine.setSpeed(1.5f)
        engine.selectAudioTrack("audio:2")
        engine.selectSubtitleTrack("sub:3")
        engine.selectItem(4)
        assertTrue(engine.selectDiscTitle(1))
        assertTrue(engine.selectDiscChapter(3))
        assertTrue(engine.sendDiscMenuCommand(PlaybackDiscMenuCommand.ShowMenu))

        assertTrue(player.playCalled)
        assertEquals(12_000L, player.seekMs)
        assertEquals(1.5f, player.recordedSpeed)
        assertEquals(YTrackType.Audio to "audio:2", player.selectedTracks[0])
        assertEquals(YTrackType.Subtitle to "sub:3", player.selectedTracks[1])
        assertEquals(4, player.itemIndex)
        assertEquals(1, player.discTitle)
        assertEquals(3, player.discChapter)
        assertEquals(PlaybackDiscMenuCommand.ShowMenu, player.discCommand)
    }

    @Test
    fun `取消 and 本集结束 reach the Core2 router instead of being dropped`() {
        val player = FakeYPlayer()
        val engine = YPlayerVideoEngineAdapter(player)

        engine.setPauseAtEndOfCurrentItem(true)
        assertTrue(player.pauseAtEnd)

        engine.setPauseAtEndOfCurrentItem(false)
        assertFalse(player.pauseAtEnd)
    }

    @Test
    fun `handover pauses and detaches the outgoing Core2 output`() {
        val player = FakeYPlayer().also { it.playCalled = true }
        val engine = YPlayerVideoEngineAdapter(player)

        engine.prepareForHandover()

        assertFalse(player.playCalled)
        assertTrue(player.videoOutputDetached)
    }

    @Test
    fun `Core2 acknowledges supported subtitle controls and rejects audio delay`() {
        val engine = YPlayerVideoEngineAdapter(FakeYPlayer())

        assertTrue(engine.supportsSubtitleOffset)
        assertTrue(engine.supportsSubtitleScale)
        assertTrue(engine.supportsSubtitleBrightness)
        assertTrue(engine.supportsSubtitlePosition)
        assertTrue(engine.setSubtitleOffsetMs(2_000L))
        assertTrue(engine.setSubtitleScale(1.25f))
        assertTrue(engine.setSubtitleBrightness(0.6f))
        assertTrue(engine.setSubtitlePosition(0.88f))
        assertFalse(engine.supportsAudioDelay)
        assertFalse(engine.setAudioDelayMs(500L))
    }

    @Test
    fun `subtitle settings reach a route that draws its subtitles itself`() {
        val player = StyledFakeYPlayer()
        val engine = YPlayerVideoEngineAdapter(player)
        val appearance = SubtitleAppearance(textColorArgb = 0xFFFFFF00L)

        assertTrue(engine.setSubtitleOffsetMs(1_500L))
        assertTrue(engine.setSubtitleScale(1.4f))
        assertTrue(engine.setSubtitlePosition(0.8f))
        assertTrue(engine.setSubtitleAppearance(appearance))

        assertEquals(
            YNativeSubtitleStyle(offsetMs = 1_500L, scale = 1.4f, position = 0.8f, appearance = appearance),
            player.styles.last(),
        )
        assertEquals(4, player.styles.size)
    }

    @Test
    fun `a refused native subtitle style is reported instead of acknowledged`() {
        val player = StyledFakeYPlayer().apply { accept = false }
        val engine = YPlayerVideoEngineAdapter(player)

        assertFalse(engine.setSubtitleOffsetMs(1_500L))
    }

    private class StyledFakeYPlayer :
        YPlayer by FakeYPlayer(),
        YNativeSubtitleStyleTarget {
        val styles = mutableListOf<YNativeSubtitleStyle>()
        var accept = true

        override fun setNativeSubtitleStyle(style: YNativeSubtitleStyle): Boolean {
            styles += style
            return accept
        }
    }

    private class FakeYPlayer : YPlayer {
        val mutableState = MutableStateFlow(YPlayerState())
        override val state = mutableState
        var playCalled = false
        var seekMs = 0L
        var recordedSpeed = 1f
        val selectedTracks = mutableListOf<Pair<YTrackType, String>>()
        var itemIndex = 0
        var discTitle: Int? = null
        var discChapter: Int? = null
        var discCommand: PlaybackDiscMenuCommand? = null
        var videoOutputDetached = false
        var pauseAtEnd = false

        override fun setVideoOutput(output: YVideoOutput?): Boolean {
            videoOutputDetached = output == null
            return true
        }

        override fun play() {
            playCalled = true
        }

        override fun pause() {
            playCalled = false
        }

        override fun seekTo(positionMs: Long) {
            seekMs = positionMs
        }

        override fun setSpeed(speed: Float) {
            recordedSpeed = speed
        }

        override fun selectTrack(
            type: YTrackType,
            id: String,
        ) {
            selectedTracks += type to id
        }

        override fun selectItem(index: Int) {
            itemIndex = index
        }

        override fun setPauseAtEndOfCurrentItem(enabled: Boolean) {
            pauseAtEnd = enabled
        }

        override fun selectDiscTitle(index: Int): Boolean {
            discTitle = index
            return true
        }

        override fun selectDiscChapter(index: Int): Boolean {
            discChapter = index
            return true
        }

        override fun sendDiscMenuCommand(command: PlaybackDiscMenuCommand): Boolean {
            discCommand = command
            return true
        }

        override fun retry() = Unit

        override fun release() = Unit
    }
}
