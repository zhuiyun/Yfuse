package com.yfuse.feature.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import com.yfuse.core.cast.CastManager
import com.yfuse.core.cast.CastPlaybackStatus
import com.yfuse.core.cast.CastQueueEntry
import com.yfuse.core.cast.CastState
import com.yfuse.core.cast.endedOnItem
import com.yfuse.core.cast.shouldTrimQueue
import com.yfuse.core2.api.YPlayer

internal suspend fun loadPlaybackCastItem(
    castManager: CastManager,
    items: List<PlayerMediaItem>,
    deviceId: String,
    index: Int,
    positionMs: Long,
): Boolean {
    val item = items.getOrNull(index) ?: return false
    // A Yfuse receiver may approve the original Dolby representation. Default/unknown
    // receivers keep the established H.264/AAC fallback and never gain a Dolby badge.
    val fallbackUrl = item.transcodeUrl.ifBlank { item.fallbackTranscodeUrl }
    return castManager.play(
        deviceId = deviceId,
        mediaUrl = item.url,
        title = item.title,
        positionMs = positionMs,
        fallbackMediaUrl = fallbackUrl,
        mediaProfile = item.castMediaProfile(),
        queue =
            items.map { queued ->
                CastQueueEntry(
                    mediaUrl = queued.url,
                    title = queued.title,
                    fallbackMediaUrl =
                        queued.transcodeUrl
                            .ifBlank { queued.fallbackTranscodeUrl }
                            .takeIf(String::isNotBlank),
                    mediaProfile = queued.castMediaProfile(),
                )
            },
        queueIndex = index,
    )
}

/** Mirror receiver queue changes without recreating the binding for position ticks. */
@Composable
internal fun BindCastQueue(
    castState: CastState,
    player: YPlayer,
    items: List<PlayerMediaItem>,
    currentIndex: Int,
) {
    val latestIndex by rememberUpdatedState(currentIndex)
    val latestItems by rememberUpdatedState(items)
    LaunchedEffect(
        player,
        castState.sessionRevision,
        castState.currentQueueIndex,
        castState.queueSize,
        castState.hasActiveSession,
    ) {
        if (castState.hasActiveSession &&
            castState.queueSize > 1 &&
            castState.currentQueueIndex in latestItems.indices &&
            latestIndex != castState.currentQueueIndex
        ) {
            player.selectItem(castState.currentQueueIndex)
            player.pause()
        }
    }
}

/** Keep native Cast queues and sender-managed episode transitions on the same playback policy. */
@Composable
internal fun CastQueueCompletionEffects(
    castManager: CastManager,
    castState: CastState,
    currentIndex: Int,
    items: List<PlayerMediaItem>,
    allowAutoAdvance: Boolean,
    sleepTimer: PlayerSleepTimer,
    pauseForSleepTimer: (String) -> Unit,
    loadCastItem: suspend (String, Int, Long) -> Boolean,
) {
    // A receiver with a native queue advances before the phone receives Ended.
    // Trim only the remote tail. Manual navigation can reload the full queue at any time.
    val trimCastQueue = castState.shouldTrimQueue(allowAutoAdvance, currentIndex)
    LaunchedEffect(trimCastQueue, castState.sessionRevision, castState.currentQueueIndex) {
        if (trimCastQueue &&
            !castManager.stopAfterCurrentItem(castState.sessionRevision, castState.currentQueueIndex)
        ) {
            PlayerNotices.show("接收端未确认取消连播，请检查投屏设备")
        }
    }
    var handledEnd by remember(castState.sessionRevision, castState.currentQueueIndex) { mutableStateOf(false) }
    LaunchedEffect(
        castState.status,
        castState.sessionRevision,
        castState.currentQueueIndex,
        castState.queueSize,
        castState.hasActiveSession,
        currentIndex,
        allowAutoAdvance,
        sleepTimer.option,
        sleepTimer.endIndex,
        sleepTimer.endSessionRevision,
    ) {
        if (castState.status == CastPlaybackStatus.Playing) handledEnd = false
        if (handledEnd || !castState.endedOnItem(currentIndex)) return@LaunchedEffect
        // Consume this end even when the viewer cancelled. Changing a setting should not restart playback.
        handledEnd = true
        if (
            sleepTimer.option == SleepTimerOption.EndOfEpisode &&
            shouldCompleteCastEndOfEpisodeTimer(
                armedIndex = sleepTimer.endIndex,
                armedSessionRevision = sleepTimer.endSessionRevision,
                currentIndex = currentIndex,
                currentSessionRevision = castState.sessionRevision,
                castEnded = castState.status == CastPlaybackStatus.Ended,
            )
        ) {
            pauseForSleepTimer("本集已结束，投屏已暂停")
            return@LaunchedEffect
        }
        if (!allowAutoAdvance) return@LaunchedEffect
        val deviceId = castState.activeDeviceId ?: return@LaunchedEffect
        val next = currentIndex + 1
        if (next !in items.indices) return@LaunchedEffect
        loadCastItem(deviceId, next, 0L)
    }
}
