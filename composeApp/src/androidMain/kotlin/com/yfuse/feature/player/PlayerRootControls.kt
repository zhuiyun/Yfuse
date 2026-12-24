@file:kotlin.OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.yfuse.feature.player

import android.app.Activity
import androidx.annotation.OptIn
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.systemGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.media3.common.util.UnstableApi
import com.yfuse.core.cast.CastManager
import com.yfuse.core.cast.CastPlaybackStatus
import com.yfuse.core.cast.CastState
import com.yfuse.core.cast.CastTermination
import com.yfuse.core.cast.CastTrackKind
import com.yfuse.core.data.PlaybackPreferences
import com.yfuse.core.data.PlayerGestureSettings
import com.yfuse.core.data.SeriesPlaybackPreference
import com.yfuse.core.data.WatchTogetherPreferences
import com.yfuse.core.model.PlayerEngine
import com.yfuse.core.model.ShortDramaMode
import com.yfuse.core.playback.PlaybackFailureMemory
import com.yfuse.core.playback.PlaybackPerformanceMemory
import com.yfuse.core.sync.WatchTogetherClient
import com.yfuse.core.sync.WatchTogetherState
import com.yfuse.core2.android.resetYCoreLearning
import com.yfuse.core2.api.YPlayer
import com.yfuse.core2.api.YTrackType
import com.yfuse.core2.legacy.YPlayerVideoEngineAdapter
import com.yfuse.tv.player.TvPlayerChromeBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * PlayerControls wired to the player root: each callback the chrome has, answered on the engine,
 * the cast receiver or the room, and the viewer's choices it reads and remembers per series.
 *
 * Moved out of PlayerRoot's runtime content, where this one call ran to ~860 lines, so it compiles
 * to methods of its own (see proguard-rules.pro). It is composed inside the surface's
 * AnimatedVisibility and so leaves composition in 画中画: nothing here may hold state that has to
 * outlive that, and [scope] is PlayerRoot's, so work a callback launches is not cut short by it.
 * What a callback reads when it runs — the playback, cast and room state — arrives as State, read
 * through the same delegates the inline code used, so a callback still sees the live value.
 */
@OptIn(UnstableApi::class)
@Composable
internal fun PlayerRootControls(
    ambient: PlayerAmbientBinding,
    engine: VideoEngine,
    player: YPlayer,
    backendExtensions: PlayerBackendExtensions,
    build: PlayerEngineBuild,
    choices: PlayerViewerChoices,
    sleepTimer: PlayerSleepTimer,
    gestures: PlayerGestureCommands,
    livePlayback: State<PlaybackState>,
    stateSource: State<PlaybackState>,
    liveLocalState: State<PlaybackState>,
    castStateSource: State<CastState>,
    liveCastState: State<CastState>,
    watchStateSource: State<WatchTogetherState>,
    watchAvailable: Boolean,
    watchEndpoint: String,
    watchChatPreview: Boolean,
    watchChatDanmaku: State<Boolean>,
    activeItems: List<PlayerMediaItem>,
    currentItem: PlayerMediaItem?,
    currentTrickplay: TrickplayStoryboard?,
    bookmarkBinding: Pair<PlaybackBookmarkPanelState, PlaybackBookmarkActions>,
    remoteSubtitles: RemoteSubtitlePanelState,
    remoteSubtitleActions: RemoteSubtitleActions,
    danmaku: PlayerDanmakuController,
    danmakuPicker: DanmakuPicker,
    skip: PlayerSkipController,
    quickCast: PlayerQuickCast,
    chromeExtras: PlayerChromeExtras,
    serverNames: Map<String, String>,
    sourceOptions: List<Pair<String, String>>,
    initialResumeNoticeMs: Long?,
    core2NativeOnlyActive: Boolean,
    /** 自动播放下一集 as it stands now; the player's own switch in 更多 changes it. */
    autoNext: Boolean,
    onToggleAutoNext: () -> Unit,
    /** This series' 短剧模式, where choosing one changes something; null elsewhere. */
    shortDramaMode: ShortDramaMode?,
    onSelectShortDramaMode: (ShortDramaMode) -> Unit,
    customUserAgent: String,
    gestureSettings: PlayerGestureSettings,
    volumeLevel: State<Float>,
    setVolume: (Float) -> Unit,
    brightnessLevel: State<Float>,
    setBrightness: (Float) -> Unit,
    volumeKeyPresses: StateFlow<Long>,
    controlsWakeRequests: Int,
    creditsTakeover: MutableState<Boolean>,
    transition: PlayerTransitionState?,
    remoteChrome: TvPlayerChromeBridge?,
    playbackPreferences: PlaybackPreferences,
    audioOutputDelayPreferences: AudioOutputDelayPreferences,
    failureMemory: PlaybackFailureMemory,
    performanceMemory: PlaybackPerformanceMemory,
    castManager: CastManager,
    playbackGate: WatchGatedPlayback,
    watchTogether: WatchTogetherClient,
    watchTogetherPreferences: WatchTogetherPreferences,
    sourceSwitchCoordinator: PlaybackSourceSwitchCoordinator,
    scope: CoroutineScope,
    requestCastDiscovery: () -> Unit,
    loadCastItem: suspend (String, Int, Long) -> Boolean,
    rememberSeriesPlayback: ((SeriesPlaybackPreference) -> SeriesPlaybackPreference) -> Unit,
    applySubtitlePair: (EngineTrack, EngineTrack) -> Unit,
    switchEngine: (PlayerEngine) -> Unit,
    selectServer: (String) -> Unit,
    selectVersion: (String) -> Unit,
    onDismissNextUp: () -> Unit,
    onBack: () -> Unit,
    onEnterPictureInPicture: (() -> Unit)?,
    onRefreshEpisodes: () -> Unit,
) {
    val context = LocalContext.current
    val openExternal = rememberExternalPlayerOpener(context) { PlayerNotices.show("未找到可处理此视频的外部播放器") }
    val state by stateSource
    val castState by castStateSource
    val watchState by watchStateSource
    val controlOwner = gestures.contextKey
    val revision = castState.sessionRevision
    val volumes =
        remember(castManager, revision, castState.activeDeviceId, controlOwner, castState.hasActiveSession) {
            Channel<Int>(Channel.CONFLATED)
        }
    LaunchedEffect(volumes, castState.hasActiveSession) {
        if (!castState.hasActiveSession) return@LaunchedEffect
        val device = castState.activeDeviceId
        deliverVolumeChanges(volumes, active = {
            val active = castManager.state.value
            active.hasActiveSession &&
                active.sessionRevision == revision &&
                active.activeDeviceId == device &&
                gestures.contextKey == controlOwner
        }, send = { castManager.setVolume(it / 100f) })
    }

    fun pickTrack(
        audio: Boolean,
        id: String,
        confirmed: () -> Unit,
    ) {
        val tracks = if (audio) state.audioTracks else state.subtitleTracks
        val track = tracks.firstOrNull { it.id == id }
        if (track == null && (audio || id != EngineTrack.OFF)) return
        val remote = castState.hasActiveSession
        val original = tracks.firstOrNull { it.selected }?.id ?: EngineTrack.OFF
        val token = Any()
        if (audio) choices.audioRequest = token else choices.subtitleRequest = token
        val kind = if (audio) YTrackType.Audio else YTrackType.Subtitle

        fun current(): Boolean =
            (if (audio) choices.audioRequest else choices.subtitleRequest) === token &&
                gestures.contextKey == controlOwner &&
                castManager.state.value.sessionRevision == revision &&
                castManager.state.value.hasActiveSession == remote
        scope.launch {
            try {
                if (!current()) return@launch
                val ok =
                    confirmTrackChange(
                        id,
                        remote =
                            if (remote) {
                                {
                                    castManager.selectTrack(
                                        kind = if (audio) CastTrackKind.Audio else CastTrackKind.Subtitle,
                                        language = track?.language,
                                        label = track?.label.orEmpty(),
                                        enabled = id != EngineTrack.OFF,
                                    )
                                }
                            } else {
                                null
                            },
                        select = { player.selectTrack(kind, it) },
                        selected = {
                            val local = liveLocalState.value
                            val candidates = if (audio) local.audioTracks else local.subtitleTracks
                            candidates.firstOrNull { it.selected }?.id ?: EngineTrack.OFF
                        },
                        current = ::current,
                    )
                if (!current()) return@launch
                val name = if (audio) "音轨" else "字幕"
                if (ok) {
                    confirmed()
                    PlayerNotices.show(name + " · " + trackLabel(tracks, id))
                } else {
                    if (!remote && (!audio || original != EngineTrack.OFF)) player.selectTrack(kind, original)
                    PlayerNotices.show(name + "切换未确认，已保留原设置")
                }
            } finally {
                if (audio && choices.audioRequest === token) choices.audioRequest = null
                if (!audio && choices.subtitleRequest === token) choices.subtitleRequest = null
            }
        }
    }
    val playbackComponentsStuck by AndroidPlaybackEngineRetirements.registry.stuck.collectAsState()
    PlayerControls(
        playback = livePlayback,
        transport =
            PlayerTransportState(
                episodes = remember(activeItems) { activeItems.toEpisodeCards() },
                resumedFromMs = initialResumeNoticeMs,
                autoNext = autoNext,
                automaticAdvanceAllowed = canAutomaticallyAdvance(autoNext, sleepTimer.option, dismissed = false),
                trickplay = currentTrickplay,
                chapters = currentItem?.chapters.orEmpty().ifEmpty { state.chapters },
                skip = skip.state,
                interactionKey = controlOwner,
                speedUnavailableReason =
                    playbackSpeedUnavailableReason(
                        watchLocked = playbackGate.locked,
                        casting = castState.hasActiveSession || castState.status == CastPlaybackStatus.Connecting,
                    ),
            ),
        transportActions =
            PlayerTransportActions(
                onPlayPause = {
                    if (castState.hasActiveSession) {
                        scope.launch {
                            if (
                                castState.status == CastPlaybackStatus.Playing ||
                                castState.status == CastPlaybackStatus.Buffering ||
                                (
                                    castState.status == CastPlaybackStatus.Error &&
                                        castState.lastRemoteWasPlaying
                                )
                            ) {
                                castManager.pause()
                            } else {
                                castManager.resume()
                            }
                        }
                    } else {
                        playbackGate.togglePlayPause()
                    }
                },
                onRetry = {
                    gestures.invalidate()
                    sourceSwitchCoordinator.invalidate()
                    val deviceId = castState.activeDeviceId
                    if (castState.hasActiveSession && deviceId != null) {
                        scope.launch {
                            loadCastItem(deviceId, state.currentIndex, livePlayback.value.positionMs)
                        }
                    } else {
                        playbackGate.retry()
                    }
                },
                onSeek = { positionMs -> gestures.seek(positionMs, controlOwner) },
                onCancelPendingSeek = { gestures.cancelPendingSeek(controlOwner) },
                onCommitSeek = { positionMs -> gestures.seek(positionMs, controlOwner, committed = true) },
                onSelectItem = { index ->
                    gestures.invalidate()
                    sourceSwitchCoordinator.invalidate()
                    sleepTimer.follow(index, castState.sessionRevision.takeIf { castState.hasActiveSession })
                    val targetResumeMs =
                        activeItems
                            .getOrNull(index)
                            ?.takeIf { index != state.currentIndex }
                            ?.let { target ->
                                runCatching {
                                    org.koin.core.context.GlobalContext
                                        .get()
                                        .get<com.yfuse.core.sync.playback.PlaybackSyncManager>()
                                }.getOrNull()
                                    ?.startPositionMs(
                                        mediaKey = target.watchKey,
                                        aliases = target.matchKeys,
                                        serverId = target.serverId,
                                        serverItemId = target.id,
                                        mediaType = target.mediaType,
                                        durationMs = target.durationMsHint,
                                        serverPositionMs = target.resumePositionMs,
                                    )
                                    ?: target.resumePositionMs
                            }?.coerceAtLeast(0L)
                            ?: 0L
                    val deviceId = castState.activeDeviceId
                    if (castState.hasActiveSession && deviceId != null) {
                        scope.launch { loadCastItem(deviceId, index, targetResumeMs) }
                    } else {
                        playbackGate.selectItem(index, startPositionMs = targetResumeMs)
                    }
                },
                onPreviousItem = {
                    gestures.invalidate()
                    sourceSwitchCoordinator.invalidate()
                    val previous = state.currentIndex - 1
                    if (previous in activeItems.indices) {
                        sleepTimer.follow(
                            previous,
                            castState.sessionRevision.takeIf { castState.hasActiveSession },
                        )
                    }
                    val deviceId = castState.activeDeviceId
                    if (castState.hasActiveSession && deviceId != null && previous in activeItems.indices) {
                        scope.launch {
                            if (!castManager.queuePrevious()) loadCastItem(deviceId, previous, 0L)
                        }
                        true
                    } else {
                        playbackGate.selectPrevious()
                    }
                },
                onNextItem = {
                    gestures.invalidate()
                    sourceSwitchCoordinator.invalidate()
                    val next = state.currentIndex + 1
                    if (next in activeItems.indices) {
                        sleepTimer.follow(next, castState.sessionRevision.takeIf { castState.hasActiveSession })
                    }
                    val deviceId = castState.activeDeviceId
                    if (castState.hasActiveSession && deviceId != null && next in activeItems.indices) {
                        scope.launch {
                            if (!castManager.queueNext()) loadCastItem(deviceId, next, 0L)
                        }
                        true
                    } else {
                        playbackGate.selectNext()
                    }
                },
                onDismissNextUp = onDismissNextUp,
                onCreditsTakeover = { creditsTakeover.value = it },
                onToggleAutoNext = onToggleAutoNext,
                onRefreshEpisodes = onRefreshEpisodes,
                onSpeed = { newSpeed ->
                    val cast = castManager.state.value
                    val refusal =
                        playbackSpeedUnavailableReason(
                            watchLocked = playbackGate.locked,
                            casting = cast.hasActiveSession || cast.status == CastPlaybackStatus.Connecting,
                        )
                    if (refusal != null) {
                        PlayerNotices.show(refusal)
                    }
                    applyRememberedPlaybackSpeed(
                        speed = newSpeed,
                        canChange = { refusal == null },
                        applySpeed = playbackGate::setSpeed,
                        rememberSpeed = { accepted ->
                            choices.requestedPlaybackSpeed = accepted
                            rememberSeriesPlayback { remembered -> remembered.copy(speed = accepted) }
                        },
                    )
                },
                onSpeedBoost = { boost ->
                    gestures.holdBoost(
                        rate = boost,
                        playbackRequested = { player.playbackRequested },
                        play = playbackGate::play,
                        pause = { playbackGate.pause() },
                        locked = { playbackGate.locked },
                    )
                },
                skip = skip.actions,
            ),
        picture =
            PlayerPictureState(
                scaleMode = choices.scaleMode,
                gestures = gestureSettings,
                systemGestureTopPx =
                    maxOf(
                        WindowInsets.statusBarsIgnoringVisibility.getTop(LocalDensity.current),
                        WindowInsets.systemGestures.getTop(LocalDensity.current),
                    ).toFloat(),
                // Readers, not values: read here, every step of a volume or brightness drag
                // recomposed the whole control surface.
                volume = { castState.volume?.takeIf { castState.hasActiveSession } ?: volumeLevel.value },
                volumeKeyPresses = volumeKeyPresses.collectAsState().value,
                brightness = { brightnessLevel.value },
                ambientLight = ambient.light.takeIf { ambient.enabled },
                ambientLightEnabled = ambient.enabled,
            ),
        pictureActions =
            PlayerPictureActions(
                onToggleFill = { stretch ->
                    val nextMode = choices.scaleMode.toggled(stretch)
                    if (backendExtensions.setVideoScaleMode(nextMode)) {
                        choices.scaleMode = nextMode
                        rememberSeriesPlayback { remembered -> remembered.copy(aspectMode = nextMode.name) }
                        PlayerNotices.show("画面：${nextMode.label}")
                    } else {
                        PlayerNotices.show("当前内核不支持此画面比例")
                    }
                },
                // 捏合填充 and F: the same state and series memory as the 画面 button, set to a mode
                // rather than cycled. The controls' HUD says which, so no toast.
                onSetFill = { fill ->
                    val mode = if (fill) VideoScaleMode.Fill else VideoScaleMode.Fit
                    if (choices.scaleMode != mode && backendExtensions.setVideoScaleMode(mode)) {
                        choices.scaleMode = mode
                        rememberSeriesPlayback { remembered ->
                            remembered.copy(aspectMode = mode.name)
                        }
                    }
                },
                onVolume = { requestedVolume ->
                    if (castState.hasActiveSession) {
                        volumes.trySend((requestedVolume.coerceIn(0f, 1f) * 100f).roundToInt())
                    } else {
                        setVolume(requestedVolume)
                    }
                },
                onBrightness = { setBrightness(it) },
                onToggleAmbientLight = { playbackPreferences.setAmbientLight(!ambient.enabled) },
                onAmbientChromeVisibleChange = ambient.onChromeVisible,
            ),
        tracks =
            PlayerTrackState(
                audio =
                    choices.audioControls.copy(
                        measuredAvOffsetMs = state.diagnostics.avSyncOffsetMs,
                        available =
                            backendExtensions.supportsAudioDelay,
                        enhancementAvailable =
                            backendExtensions.supportsAudioEnhancement,
                        unavailableReason = "当前播放管线不支持此项音频调节。",
                    ),
                subtitles =
                    choices.subtitleControls.copy(
                        secondaryTrackId = choices.secondarySubtitleTrackId,
                        independentScaleAvailable =
                            engine is YPlayerVideoEngineAdapter,
                        secondarySupported = backendExtensions.supportsSecondarySubtitleTrack,
                        secondaryOffsetAvailable = backendExtensions.supportsSecondarySubtitleOffset,
                        secondaryUnavailableReason =
                            if (backendExtensions.supportsSecondarySubtitleTrack) {
                                null
                            } else {
                                "当前播放管线不支持副字幕。"
                            },
                        offsetAvailable =
                            backendExtensions.supportsSubtitleOffset,
                        scaleAvailable =
                            backendExtensions.supportsSubtitleScale,
                        brightnessAvailable =
                            backendExtensions.supportsSubtitleBrightness,
                        positionAvailable =
                            backendExtensions.supportsSubtitlePosition,
                        appearanceAvailable =
                            backendExtensions.supportsSubtitleAppearance,
                        unavailableReason = "当前播放管线不支持此项字幕调节。",
                    ),
                remoteSubtitles = remoteSubtitles,
            ),
        trackActions =
            PlayerTrackActions(
                onSelectAudio = { id ->
                    val list = state.audioTracks
                    val selected = list.firstOrNull { it.id == id }
                    if (selected != null) {
                        pickTrack(true, id) {
                            choices.handoverItemId = currentItem?.id
                            choices.audioRestore = list.restorePreferenceFor(selected)
                            rememberSeriesPlayback { it.copy(audio = selected.toRememberedPlaybackTrack()) }
                        }
                    }
                },
                audio =
                    AudioControlActions(
                        onDelay = {
                            choices.audioControls = choices.audioControls.copy(delayMs = it)
                            audioOutputDelayPreferences.write(choices.lastVerifiedAudioRoute, it)
                            rememberSeriesPlayback { remembered -> remembered.copy(audioDelayMs = it) }
                        },
                        onAutoSync = {
                            livePlayback.value.diagnostics.avSyncOffsetMs?.let { measured ->
                                val corrected =
                                    calibratedAudioDelayMs(choices.audioControls.delayMs, measured)
                                choices.audioControls = choices.audioControls.copy(delayMs = corrected)
                                audioOutputDelayPreferences.write(choices.lastVerifiedAudioRoute, corrected)
                                rememberSeriesPlayback { remembered ->
                                    remembered.copy(audioDelayMs = corrected)
                                }
                                PlayerNotices.show("已校准音画同步：$corrected ms")
                            }
                        },
                        onEnhancement = {
                            choices.audioControls = choices.audioControls.copy(enhancement = it)
                            rememberSeriesPlayback { remembered ->
                                remembered.copy(audioEnhancement = it.name)
                            }
                        },
                    ),
                onSelectSubtitle = { id ->
                    choices.subtitlePeek = null
                    val list = state.subtitleTracks
                    val track = list.firstOrNull { it.id == id }
                    pickTrack(false, id) {
                        choices.handoverItemId = currentItem?.id
                        choices.subtitleRestore = track?.let { list.restorePreferenceFor(it) }
                        choices.restoreSubtitlesOff = id == EngineTrack.OFF
                        if (track != null && choices.secondarySubtitleTrackId == id) {
                            backendExtensions.selectSecondarySubtitleTrack(EngineTrack.OFF)
                            choices.secondarySubtitleTrackId = null
                            choices.secondarySubtitleRestore = null
                        }
                        rememberSeriesPlayback { remembered ->
                            val selected = track?.toRememberedPlaybackTrack()
                            remembered.copy(
                                primarySubtitlesOff = id == EngineTrack.OFF,
                                primarySubtitle = selected,
                                secondarySubtitle = remembered.secondarySubtitle.takeUnless { it == selected },
                            )
                        }
                    }
                },
                // 没听清: straight to the engine and nowhere else — no series memory, no preference
                // and no restore state, which is what the handover and the next item read.
                onPeekSubtitle = { peek ->
                    if (!castState.hasActiveSession) {
                        choices.subtitlePeek = peek
                        player.selectTrack(YTrackType.Subtitle, peek.trackId)
                    }
                },
                onEndSubtitlePeek = { restoreTrackId ->
                    // A handover since the peek began has already carried the viewer's choice
                    // across; the old engine's track ids mean nothing to the new one.
                    val peeking = choices.subtitlePeek != null
                    choices.subtitlePeek = null
                    if (peeking && restoreTrackId != null && !castState.hasActiveSession) {
                        player.selectTrack(YTrackType.Subtitle, restoreTrackId)
                    }
                },
                subtitles =
                    SubtitleControlActions(
                        onSecondaryScale = { value ->
                            choices.subtitleControls =
                                choices.subtitleControls.copy(secondaryScale = value.coerceIn(0.6f, 1.8f))
                            rememberSeriesPlayback {
                                it.copy(
                                    secondarySubtitleScale = choices.subtitleControls.secondaryScale,
                                )
                            }
                        },
                        onSwap = {
                            val primary = state.subtitleTracks.firstOrNull { it.selected }
                            val secondary =
                                state.subtitleTracks.firstOrNull { it.id == choices.secondarySubtitleTrackId }
                            if (primary != null && secondary != null) applySubtitlePair(secondary, primary)
                        },
                        onLanguagePair = { pair ->
                            val selected = selectDualSubtitleLanguagePair(state.subtitleTracks, pair)
                            if (selected == null) {
                                PlayerNotices.show("当前视频缺少该语言组合的字幕")
                            } else {
                                applySubtitlePair(selected.first, selected.second)
                            }
                        },
                        onOffset = {
                            choices.subtitleControls = choices.subtitleControls.copy(offsetMs = it)
                            rememberSeriesPlayback { remembered ->
                                remembered.copy(subtitleOffsetMs = it)
                            }
                        },
                        onScale = {
                            choices.subtitleControls =
                                choices.subtitleControls.copy(
                                    scale = it,
                                    stylePreset = SubtitleStylePreset.Custom,
                                )
                            rememberSeriesPlayback { remembered ->
                                remembered.copy(
                                    subtitleScale = it,
                                    subtitleStylePreset = SubtitleStylePreset.Custom.name,
                                )
                            }
                        },
                        onBrightness = {
                            choices.subtitleControls =
                                choices.subtitleControls.copy(
                                    brightness = it,
                                    stylePreset = SubtitleStylePreset.Custom,
                                )
                            rememberSeriesPlayback { remembered ->
                                remembered.copy(
                                    subtitleBrightness = it,
                                    subtitleStylePreset = SubtitleStylePreset.Custom.name,
                                )
                            }
                        },
                        onPosition = {
                            choices.subtitleControls =
                                choices.subtitleControls.copy(
                                    position = it,
                                    stylePreset = SubtitleStylePreset.Custom,
                                )
                            rememberSeriesPlayback { remembered ->
                                remembered.copy(
                                    subtitlePosition = it,
                                    subtitleStylePreset = SubtitleStylePreset.Custom.name,
                                )
                            }
                        },
                        onRegion = { region ->
                            choices.subtitleControls = choices.subtitleControls.copy(region = region)
                            rememberSeriesPlayback {
                                it.copy(
                                    subtitlePreferBlackBars =
                                        region == SubtitleRegion.PreferBlackBars,
                                )
                            }
                        },
                        onStylePreset = { preset ->
                            choices.subtitleControls =
                                choices.subtitleControls.copy(
                                    scale = preset.scale,
                                    brightness = preset.brightness,
                                    position = preset.position,
                                    appearance = preset.appearance,
                                    stylePreset = preset,
                                )
                            rememberSeriesPlayback { remembered ->
                                remembered.copy(
                                    subtitleScale = preset.scale,
                                    subtitleBrightness = preset.brightness,
                                    subtitlePosition = preset.position,
                                    subtitleTextColorArgb = preset.appearance.textColorArgb,
                                    subtitleBackgroundColorArgb = preset.appearance.backgroundColorArgb,
                                    subtitleOutlineColorArgb = preset.appearance.outlineColorArgb,
                                    subtitleOutlineWidth = preset.appearance.outlineWidth,
                                    subtitleStylePreset = preset.name,
                                )
                            }
                        },
                        onTextColor = { color ->
                            val appearance = choices.subtitleControls.appearance.copy(textColorArgb = color)
                            choices.subtitleControls =
                                choices.subtitleControls.copy(
                                    appearance = appearance,
                                    stylePreset = SubtitleStylePreset.Custom,
                                )
                            rememberSeriesPlayback { remembered ->
                                remembered.copy(
                                    subtitleTextColorArgb = color,
                                    subtitleStylePreset = SubtitleStylePreset.Custom.name,
                                )
                            }
                        },
                        onBackgroundColor = { color ->
                            val appearance =
                                choices.subtitleControls.appearance.copy(
                                    backgroundColorArgb = color,
                                )
                            choices.subtitleControls =
                                choices.subtitleControls.copy(
                                    appearance = appearance,
                                    stylePreset = SubtitleStylePreset.Custom,
                                )
                            rememberSeriesPlayback { remembered ->
                                remembered.copy(
                                    subtitleBackgroundColorArgb = color,
                                    subtitleStylePreset = SubtitleStylePreset.Custom.name,
                                )
                            }
                        },
                        onOutlineColor = { color ->
                            val appearance = choices.subtitleControls.appearance.copy(outlineColorArgb = color)
                            choices.subtitleControls =
                                choices.subtitleControls.copy(
                                    appearance = appearance,
                                    stylePreset = SubtitleStylePreset.Custom,
                                )
                            rememberSeriesPlayback { remembered ->
                                remembered.copy(
                                    subtitleOutlineColorArgb = color,
                                    subtitleStylePreset = SubtitleStylePreset.Custom.name,
                                )
                            }
                        },
                        onOutlineWidth = { width ->
                            val appearance = choices.subtitleControls.appearance.copy(outlineWidth = width)
                            choices.subtitleControls =
                                choices.subtitleControls.copy(
                                    appearance = appearance,
                                    stylePreset = SubtitleStylePreset.Custom,
                                )
                            rememberSeriesPlayback { remembered ->
                                remembered.copy(
                                    subtitleOutlineWidth = width,
                                    subtitleStylePreset = SubtitleStylePreset.Custom.name,
                                )
                            }
                        },
                        onSecondaryOffset = { offset ->
                            if (backendExtensions.setSecondarySubtitleOffsetMs(offset)) {
                                choices.subtitleControls =
                                    choices.subtitleControls.copy(secondaryOffsetMs = offset)
                                rememberSeriesPlayback { it.copy(secondarySubtitleOffsetMs = offset) }
                            }
                        },
                        onSecondaryTrack = secondary@{ id ->
                            if (id == EngineTrack.OFF) {
                                backendExtensions.selectSecondarySubtitleTrack(EngineTrack.OFF)
                                choices.secondarySubtitleTrackId = null
                                choices.secondarySubtitleRestore = null
                                rememberSeriesPlayback { remembered ->
                                    remembered.copy(secondarySubtitle = null)
                                }
                                return@secondary
                            }
                            val track =
                                state.subtitleTracks.firstOrNull { it.id == id }
                                    ?: return@secondary
                            if (track.selected) {
                                PlayerNotices.show("主字幕和副字幕不能选择同一轨")
                                return@secondary
                            }
                            if (!backendExtensions.selectSecondarySubtitleTrack(id)) {
                                PlayerNotices.show("当前播放器内核不支持副字幕")
                                return@secondary
                            }
                            choices.handoverItemId = currentItem?.id
                            choices.secondarySubtitleTrackId = id
                            choices.secondarySubtitleRestore = state.subtitleTracks.restorePreferenceFor(track)
                            rememberSeriesPlayback { remembered ->
                                remembered.copy(secondarySubtitle = track.toRememberedPlaybackTrack())
                            }
                        },
                    ),
                remoteSubtitles = remoteSubtitleActions,
            ),
        source =
            PlayerSourceState(
                // Only worth naming when there is more than one server to be on. On a
                // single-server install it is a constant, and a constant on a line meant
                // for live facts is noise.
                sourceLabel =
                    currentItem
                        ?.serverId
                        ?.takeIf { serverNames.size > 1 }
                        ?.let(serverNames::get),
                sourceOptions = sourceOptions,
                selectedSourceId = currentItem?.serverId,
                containerLabel = currentItem?.activeVersion?.container,
                dolbyVision =
                    !state.transcoding &&
                        state.diagnostics.hasActiveDolbyVisionOutput(),
                dolbyAtmos =
                    !state.transcoding &&
                        state.diagnostics.hasActiveDolbyAtmosOutput(),
                versions =
                    currentItem?.versions.orEmpty().map { version ->
                        version.id to
                            listOfNotNull(
                                version.label,
                                version.detail.takeIf { it.isNotBlank() },
                            ).joinToString(" · ")
                    },
                versionBadges =
                    currentItem?.versions.orEmpty().associate { version ->
                        version.id to version.toSpecBadges()
                    },
                selectedVersionId = currentItem?.versionId,
                // Manual escape hatch when the picture is black but audio plays. Offered on
                // every engine when a server transcode is available.
                transcodeLabel =
                    "转码播放".takeIf {
                        !core2NativeOnlyActive &&
                            currentItem?.let { item ->
                                item.transcodeUrl.isNotBlank() || item.fallbackTranscodeUrl.isNotBlank()
                            } == true
                    },
                transcodeActive = state.transcoding,
                playbackComponentsStuck = playbackComponentsStuck,
            ),
        sourceActions =
            PlayerSourceActions(
                onRestartPlaybackComponents = { (context as? Activity)?.let(::restartPlaybackComponents) },
                onSelectSource = { serverId ->
                    gestures.invalidate()
                    selectServer(serverId)
                },
                onSelectVersion = { versionId ->
                    gestures.invalidate()
                    selectVersion(versionId)
                },
                onTranscode = {
                    if (!core2NativeOnlyActive && !state.transcoding) {
                        gestures.invalidate()
                        backendExtensions.switchToTranscode(VIEWER_TRANSCODE_REASON, viewerRequested = true)
                    }
                },
                onResetAdaptiveLearning = {
                    failureMemory.clear()
                    performanceMemory.clear()
                    resetYCoreLearning(context)
                    PlayerNotices.show("原生内核学习数据已重置")
                },
                // A disc jump changes nothing the eye can read — the picture keeps playing and
                // the settings row is behind the finger. Name the destination the way the
                // aspect-ratio toggle names its mode, so the press is answered at all.
                onNextDiscTitle = {
                    val disc = state.discNavigation
                    if (disc.titleCount > 1) {
                        val next = (disc.selectedTitleIndex + 1) % disc.titleCount
                        if (backendExtensions.selectDiscTitle(next)) {
                            PlayerNotices.show(discTitleToast(disc, next))
                        }
                    }
                },
                onNextDiscChapter = {
                    val disc = state.discNavigation
                    if (disc.chapterCount > 1) {
                        val next = (disc.selectedChapterIndex + 1) % disc.chapterCount
                        if (backendExtensions.selectDiscChapter(next)) {
                            PlayerNotices.show(discChapterToast(disc, next))
                        }
                    }
                },
                onShowDiscMenu = {
                    backendExtensions.showDiscMenu()
                },
                onExternalPlayer =
                    currentItem?.takeUnless { core2NativeOnlyActive }?.let { item ->
                        {
                            val mediaUrl =
                                if (state.transcoding) {
                                    item.transcodeUrl.ifBlank { item.fallbackTranscodeUrl }
                                } else {
                                    item.url
                                }
                            val handoverHeaders =
                                customUserAgent
                                    .takeIf { it.isNotBlank() }
                                    ?.let {
                                        mapOf(
                                            "User-Agent" to it,
                                        )
                                    }.orEmpty()
                            openExternal(
                                ExternalPlayerRequest(
                                    mediaUrl,
                                    item.title,
                                    livePlayback.value.positionMs,
                                    handoverHeaders,
                                ),
                            )
                        }
                    },
            ),
        panels =
            PlayerPanelState(
                bookmarks = bookmarkBinding.first,
                sleepTimer = SleepTimerState(sleepTimer.option, sleepTimer.remainingMinutes),
                shortDramaMode = shortDramaMode,
            ),
        panelActions =
            PlayerPanelActions(
                bookmarks = bookmarkBinding.second,
                onSelectShortDramaMode = onSelectShortDramaMode,
                sleepTimer =
                    SleepTimerActions(
                        onSelect = { option ->
                            sleepTimer.select(
                                option = option,
                                currentIndex = state.currentIndex,
                                castSessionRevision =
                                    castState.sessionRevision.takeIf { castState.hasActiveSession },
                            )
                        },
                    ),
            ),
        cast =
            PlayerCastState(
                devices = castState.devices.map { it.id to it.name },
                deviceId = castState.activeDeviceId,
                discovering = castState.discovering,
                connection = cinemaCastConnection(castState),
                error = castState.error,
                status =
                    castState.activeDevice?.let {
                        "${it.name} · ${castState.status.label}"
                    },
                // Connecting or live, as the app's status capsule counts it. A first load that failed
                // keeps its device with an error and no termination; that is not a cast in progress.
                active = castState.hasActiveSession || castState.status == CastPlaybackStatus.Connecting,
                positionSource = { castPositionLabel(liveCastState.value) },
                capabilities = castCapabilitiesLabel(castState),
                transport =
                    castState.activeDevice
                        ?.takeIf { castState.relayed }
                        ?.let { "经本机转发：投屏期间请保持手机连接同一 Wi-Fi" },
            ),
        castActions =
            PlayerCastActions(
                onDiscover = requestCastDiscovery,
                onCastTo = castTo@{ deviceId ->
                    val index = state.currentIndex
                    if (activeItems.getOrNull(index) == null ||
                        castState.status == CastPlaybackStatus.Connecting
                    ) {
                        return@castTo
                    }
                    val localOwner = gestures.localContextKey
                    scope.launch {
                        val loaded = loadCastItem(deviceId, index, livePlayback.value.positionMs)
                        if (localOwner != gestures.localContextKey || state.currentIndex != index) return@launch
                        val output = castManager.state.value
                        if (loaded && output.activeDeviceId == deviceId && output.hasActiveSession) {
                            quickCast.noteCast(deviceId)
                        } else if (!loaded && !output.hasActiveSession) {
                            PlayerNotices.show("投屏未连接，保留本机播放")
                        }
                    }
                },
                onStop = {
                    gestures.invalidate()
                    val owner = gestures.localContextKey
                    val cast = castManager.state.value
                    scope.launch {
                        val handoffPosition =
                            if (cast.positionConfirmed) {
                                cast.positionMs
                            } else {
                                liveLocalState.value.positionMs
                            }
                        val resumeLocally = cast.lastRemoteWasPlaying
                        if (
                            castManager.stop() &&
                            owner == gestures.localContextKey &&
                            castManager.state.value.let {
                                it.sessionRevision == cast.sessionRevision &&
                                    !it.hasActiveSession &&
                                    it.termination == CastTermination.UserStop
                            }
                        ) {
                            playbackGate.restoreLocalPlayback(handoffPosition, resumeLocally)
                        }
                    }
                },
            ),
        danmaku =
            PlayerDanmakuState(
                panel = danmaku.panelState,
                heat = danmaku.heat,
            ),
        danmakuActions = danmaku.actions,
        watch =
            WatchRoomState(
                available = watchAvailable,
                endpoint = watchEndpoint,
                connecting = watchState.connecting,
                connected = watchState.connected,
                reconnecting = watchState.reconnecting,
                alignment = watchState.alignment,
                roomCode = watchState.roomCode,
                isHost = watchState.isHost,
                canControl = watchState.canControl,
                controlMode = watchState.controlMode,
                participantCount = watchState.participantCount,
                participants = watchState.participants,
                chatMessages = watchState.chatMessages,
                chatError = watchState.chatError,
                reactions = watchState.reactions,
                chatPreviewEnabled = watchChatPreview,
                chatDanmakuEnabled = watchChatDanmaku.value,
                error = watchState.error ?: watchState.syncWarning,
                controlRequested = watchState.controlRequested,
                controlRequesterName = watchState.controlRequest?.name,
            ),
        watchActions =
            WatchRoomActions(
                onCreate = { endpoint ->
                    currentItem?.let { item ->
                        watchTogether.createRoom(endpoint, item.watchKey)
                    }
                },
                onJoin = { endpoint, roomCode ->
                    currentItem?.let { item ->
                        watchTogether.joinRoom(endpoint, roomCode, item.watchKey)
                    }
                },
                onLeave = watchTogether::leave,
                onRequestControl = watchTogether::requestControl,
                onGrantControl = {
                    watchState.controlRequest?.let { watchTogether.grantControl(it.clientId) }
                },
                onDenyControl = {
                    watchState.controlRequest?.let { watchTogether.denyControl(it.clientId) }
                },
                onSendChat = watchTogether::sendChat,
                onRetryChat = watchTogether::retryChat,
                onClearChatError = watchTogether::clearChatError,
                onSetControlMode = watchTogether::setControlMode,
                onSetModerator = watchTogether::setModerator,
                onKickParticipant = watchTogether::kickParticipant,
                onToggleChatDanmaku = {
                    watchTogetherPreferences.setChatDanmakuEnabled(!watchChatDanmaku.value)
                },
                onReact = { watchTogether.sendReaction(it) },
                onReactionFinished = watchTogether::clearReaction,
            ),
        host =
            PlayerChromeHost(
                onBack = {
                    gestures.invalidate()
                    onBack()
                },
                onEnterPictureInPicture = onEnterPictureInPicture,
                remoteChrome = remoteChrome,
                hardwareKeyboard = hardwareKeyboardAttached(),
                extras = chromeExtras,
                wakeRequests = controlsWakeRequests,
            ),
        // Held back while a transition carries the picture in, and gone first on the way out.
        modifier =
            Modifier
                .graphicsLayer { alpha = transition?.chromeAlpha() ?: 1f }
                .danmakuPressWatch(danmakuPicker),
    )
}
