package com.yfuse.feature.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.yfuse.core.cast.CastManager
import com.yfuse.core.cast.CastPlaybackStatus
import com.yfuse.core.cast.CastState
import com.yfuse.core.cast.CastTrackKind
import com.yfuse.core.data.SeriesPlaybackPreference
import com.yfuse.core2.api.YPlayer
import com.yfuse.core2.api.YTrackType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@Composable
internal fun PlayerRootTabletopControls(
    player: YPlayer,
    livePlayback: State<PlaybackState>,
    stateSource: State<PlaybackState>,
    castStateSource: State<CastState>,
    castManager: CastManager,
    choices: PlayerViewerChoices,
    gestures: PlayerGestureCommands,
    sourceSwitchCoordinator: PlaybackSourceSwitchCoordinator,
    playbackGate: WatchGatedPlayback,
    sleepTimer: PlayerSleepTimer,
    currentItem: PlayerMediaItem?,
    activeItems: List<PlayerMediaItem>,
    currentTrickplay: TrickplayStoryboard?,
    scope: CoroutineScope,
    loadCastItem: suspend (String, Int, Long) -> Boolean,
    rememberSeriesPlayback: ((SeriesPlaybackPreference) -> SeriesPlaybackPreference) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier,
) {
    val state by stateSource
    val castState by castStateSource
    val controlOwner = gestures.contextKey
    val tabletopSpeedUnavailable =
        playbackSpeedUnavailableReason(
            watchLocked = playbackGate.locked,
            casting = castState.hasActiveSession || castState.status == CastPlaybackStatus.Connecting,
        )
    val selectedSubtitle = state.subtitleTracks.firstOrNull { it.selected }
    val tabletopSubtitleLabel =
        when {
            state.subtitleTracks.isEmpty() -> null
            selectedSubtitle == null -> "字幕关"
            else -> selectedSubtitle.label.take(6).ifBlank { "字幕" }
        }
    PlayerTabletopDeck(
        title = currentItem?.title.orEmpty(),
        playback = livePlayback,
        interactionKey = controlOwner to playbackGate.locked,
        canSeek = { gestures.contextKey == controlOwner && !playbackGate.locked },
        onBack = onBack,
        onPlayPause = playPause@{
            if (gestures.contextKey != controlOwner) return@playPause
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
        onSeek = { targetMs -> gestures.seek(targetMs, controlOwner) },
        onCommitSeek = { targetMs -> gestures.seek(targetMs, controlOwner, committed = true) },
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
        onPrevious = {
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
            } else {
                playbackGate.selectPrevious()
            }
        },
        onNext = {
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
            } else {
                playbackGate.selectNext()
            }
        },
        casting = castState.hasActiveSession,
        speedUnavailableReason = tabletopSpeedUnavailable,
        errorMessage = state.error,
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
        subtitleLabel = tabletopSubtitleLabel,
        trickplay = currentTrickplay,
        episodeTitles = activeItems.map { it.title },
        currentEpisodeIndex = state.currentIndex,
        onSelectEpisode = { index ->
            if (index in activeItems.indices && index != state.currentIndex) {
                gestures.invalidate()
                sourceSwitchCoordinator.invalidate()
                sleepTimer.follow(
                    index,
                    castState.sessionRevision.takeIf { castState.hasActiveSession },
                )
                val deviceId = castState.activeDeviceId
                if (castState.hasActiveSession && deviceId != null) {
                    scope.launch { loadCastItem(deviceId, index, 0L) }
                } else {
                    playbackGate.selectItem(index)
                }
            }
        },
        onCycleSubtitle =
            state.subtitleTracks.takeIf { it.isNotEmpty() }?.let { tracks ->
                {
                    choices.subtitlePeek = null
                    val currentIdx = tracks.indexOfFirst { it.selected }
                    val nextTrack =
                        when {
                            currentIdx < 0 -> tracks.first()
                            currentIdx + 1 < tracks.size -> tracks[currentIdx + 1]
                            else -> null
                        }
                    val nextId = nextTrack?.id ?: EngineTrack.OFF
                    choices.handoverItemId = currentItem?.id
                    choices.subtitleRestore = nextTrack?.let { tracks.restorePreferenceFor(it) }
                    choices.restoreSubtitlesOff = nextId == EngineTrack.OFF
                    rememberSeriesPlayback { remembered ->
                        remembered.copy(
                            primarySubtitlesOff = nextId == EngineTrack.OFF,
                            primarySubtitle = nextTrack?.toRememberedPlaybackTrack(),
                        )
                    }
                    if (castState.hasActiveSession) {
                        scope.launch {
                            castManager.selectTrack(
                                kind = CastTrackKind.Subtitle,
                                language = nextTrack?.language,
                                label = nextTrack?.label.orEmpty(),
                                enabled = nextId != EngineTrack.OFF,
                            )
                        }
                    } else {
                        player.selectTrack(YTrackType.Subtitle, nextId)
                    }
                    PlayerNotices.show(nextTrack?.let { "字幕：${it.label}" } ?: "已关闭字幕")
                }
            },
        modifier = modifier,
    )
}
