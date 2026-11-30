package com.yfuse.feature.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import com.yfuse.core.data.PlaybackNetworkClass
import com.yfuse.core.logging.AppLog
import com.yfuse.core.playback.PlaybackFailureKind
import com.yfuse.core.playback.PlaybackMediaProbe
import com.yfuse.core.playback.PlaybackNetworkRecoveryController
import com.yfuse.core2.api.YPlayer
import com.yfuse.core2.legacy.YPlayerVideoEngineAdapter
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeoutOrNull

/** Item/version ownership remains outside engine replacement so an in-flight recovery survives handover. */
internal class PlaybackNetworkRecoveryState {
    val controller = PlaybackNetworkRecoveryController()
    var attempts by mutableIntStateOf(0)
    var successes by mutableIntStateOf(0)
    var pending by mutableStateOf(false)
    var resumePositionMs by mutableStateOf<Long?>(null)
    var initialError: String? = null
        private set

    /** Both UI recovery entry points run on Main and must acquire this before issuing player commands. */
    fun begin(
        positionMs: Long,
        error: String?,
    ): Boolean {
        if (pending) return false
        initialError = error
        resumePositionMs = positionMs
        attempts++
        pending = true
        return true
    }

    fun finish(resumed: Boolean) {
        if (pending && resumed) {
            successes++
            controller.sourceResumed()
        }
        pending = false
        resumePositionMs = null
        initialError = null
    }
}

/** What the recovery controller reads; a change in any of them is one observation. */
private data class NetworkRecoveryInputs(
    val networkClass: PlaybackNetworkClass,
    val itemIndex: Int,
    val terminalNetworkFailure: Boolean,
    val playing: Boolean,
    val error: String?,
    val ended: Boolean,
    val remoteSource: Boolean,
    val needsRecovery: Boolean,
    val recoveryInProgress: Boolean,
)

@Composable
internal fun BindPlaybackNetworkRecovery(
    recovery: PlaybackNetworkRecoveryState,
    playbackNetworkClass: PlaybackNetworkClass,
    engine: VideoEngine,
    player: YPlayer,
    localPlayback: State<PlaybackState>,
    castAuthoritative: Boolean,
    attachedEngineLabel: String,
    probe: PlaybackMediaProbe,
) {
    val currentNetworkClass by rememberUpdatedState(playbackNetworkClass)
    val currentEngineLabel by rememberUpdatedState(attachedEngineLabel)
    val currentProbe by rememberUpdatedState(probe)
    LaunchedEffect(recovery.controller, engine, player, localPlayback, castAuthoritative) {
        if (castAuthoritative) return@LaunchedEffect

        fun inputs(): NetworkRecoveryInputs {
            val live = localPlayback.value
            val networkFailure =
                live.error != null && live.errorKind == PlaybackFailureKind.Network && !live.automaticFallbackBlocked
            return NetworkRecoveryInputs(
                networkClass = currentNetworkClass,
                itemIndex = live.currentIndex,
                terminalNetworkFailure = networkFailure && live.fallbacksExhausted,
                playing = live.playing && !live.buffering && live.error == null,
                error = live.error,
                ended = live.ended,
                remoteSource = !currentProbe.localSource,
                needsRecovery = if (live.error != null) networkFailure else live.buffering,
                recoveryInProgress = recovery.pending,
            )
        }

        fun reopen(
            observed: NetworkRecoveryInputs,
            event: String,
            attempt: Int,
        ): Boolean {
            // Recheck at the command boundary. A pause or item handover can overtake the timer.
            if (!player.playbackRequested ||
                inputs() != observed ||
                player.state.value.currentIndex != observed.itemIndex
            ) {
                return false
            }
            val positionMs = player.currentPositionMs().coerceAtLeast(0L)
            if (!recovery.begin(positionMs, observed.error)) return false
            AppLog.info(
                category = "player.network",
                event = event,
                message = "Reopening the active source at the current playback position",
                attributes =
                    mapOf(
                        "engine" to currentEngineLabel,
                        "positionMs" to positionMs.toString(),
                        "network" to observed.networkClass.name,
                        "attempt" to attempt.toString(),
                    ),
            )
            // YCore retry reads its current position atomically on the command queue.
            if (engine !is YPlayerVideoEngineAdapter) player.seekTo(positionMs)
            player.retry()
            return true
        }

        // Keep position ticks out of the timer's keys. Play intent is a StateFlow, not Compose state.
        combine(
            snapshotFlow { inputs() },
            player.state.map { it.playbackRequested }.distinctUntilChanged(),
        ) { observed, requested -> observed to requested }.collectLatest { (observed, requested) ->
            if (observed.playing && requested && observed.remoteSource && !observed.recoveryInProgress) {
                recovery.controller.sourceResumed()
            }
            val decision =
                recovery.controller.observe(
                    networkClass = observed.networkClass,
                    playbackRequested = requested,
                    positionMs = player.currentPositionMs(),
                    ended = observed.ended,
                    remoteSource = observed.remoteSource,
                    needsRecovery = observed.needsRecovery,
                    recoveryInProgress = observed.recoveryInProgress,
                )
            if (decision.retry) {
                reopen(observed, "connectivity_restored", recovery.attempts + 1)
            } else if (requested &&
                observed.remoteSource &&
                !observed.ended &&
                observed.terminalNetworkFailure &&
                !observed.recoveryInProgress
            ) {
                recovery.controller.retryOnlineSource(observed.networkClass) { attempt ->
                    reopen(observed, "source_network_retry", attempt)
                }
            }
        }
    }
    LaunchedEffect(recovery, recovery.attempts, localPlayback, player) {
        val resumePosition = recovery.resumePositionMs ?: return@LaunchedEffect
        if (!recovery.pending) return@LaunchedEffect
        val initialError = recovery.initialError
        // Keep pending through synthetic seek ticks and short-lived output that re-buffers.
        // Do not treat the old error, still visible before the queued retry starts, as its result.
        val resumed =
            withTimeoutOrNull(35_000L) {
                snapshotFlow { localPlayback.value }
                    .dropWhile { initialError != null && it.error == initialError }
                    .map { live ->
                        live.networkRecoveryOutcome(
                            resumePosition,
                            currentProbe,
                            videoSuspended = player.videoOutputSuspended,
                        )
                    }.filterNotNull()
                    .first()
            }
        AppLog.info(
            category = "player.network",
            event = "source_recovery_result",
            attributes =
                mapOf(
                    "positionMs" to resumePosition.toString(),
                    "outcome" to
                        when (resumed) {
                            true -> "resumed"
                            false -> "failed"
                            null -> "timed_out"
                        },
                ),
        )
        recovery.finish(resumed == true)
    }
}
