package com.yfuse.core.playback

import com.yfuse.core.data.PlaybackNetworkClass
import kotlinx.coroutines.delay

data class PlaybackNetworkRecoveryDecision(
    val retry: Boolean = false,
    val resumePositionMs: Long = 0L,
)

/**
 * Converts noisy connectivity callbacks into one resume attempt for each real outage.
 * Unknown is deliberately neutral: lack of platform evidence is not proof of either state.
 */
class PlaybackNetworkRecoveryController {
    private var offline = false
    private var sourceAttempts = 0
    private var hadOutput = false

    /** An upstream DNS outage can start and end without Android changing its default network.
     * The caller cancels the wait whenever the item, play intent or failure state changes.
     */
    internal suspend fun retryOnlineSource(
        networkClass: PlaybackNetworkClass,
        retry: (attempt: Int) -> Boolean,
    ) {
        if (networkClass != PlaybackNetworkClass.Metered && networkClass != PlaybackNetworkClass.Unmetered) return
        // A title that was already playing may outlast the initial backoff during a DNS outage.
        // Keep a slow retry for that session; a source that never opened has a finite startup budget.
        val waitMs =
            sourceRetryDelaysMs.getOrNull(sourceAttempts) ?: if (hadOutput) sourceRetryDelaysMs.last() else return
        delay(waitMs)
        if (retry(sourceAttempts + 1)) sourceAttempts++
    }

    internal fun sourceResumed() {
        hadOutput = true
        sourceAttempts = 0
    }

    fun observe(
        networkClass: PlaybackNetworkClass,
        playbackRequested: Boolean,
        positionMs: Long,
        ended: Boolean,
        remoteSource: Boolean = true,
        needsRecovery: Boolean = true,
        recoveryInProgress: Boolean = false,
    ): PlaybackNetworkRecoveryDecision {
        if (ended || !remoteSource || !playbackRequested) {
            reset()
            return PlaybackNetworkRecoveryDecision()
        }
        when (networkClass) {
            PlaybackNetworkClass.Offline -> {
                offline = true
                return PlaybackNetworkRecoveryDecision()
            }

            PlaybackNetworkClass.Unknown -> return PlaybackNetworkRecoveryDecision()
            PlaybackNetworkClass.Metered,
            PlaybackNetworkClass.Unmetered,
            -> {
                if (!offline) return PlaybackNetworkRecoveryDecision()
                offline = false
                val shouldRetry = needsRecovery && !recoveryInProgress
                return PlaybackNetworkRecoveryDecision(
                    retry = shouldRetry,
                    // Cached playback may have advanced during the outage. Never rewind it.
                    resumePositionMs = positionMs.coerceAtLeast(0L),
                )
            }
        }
    }

    fun reset() {
        offline = false
        hadOutput = false
        sourceAttempts = 0
    }
}

private val sourceRetryDelaysMs = longArrayOf(5_000L, 15_000L, 30_000L, 60_000L)
