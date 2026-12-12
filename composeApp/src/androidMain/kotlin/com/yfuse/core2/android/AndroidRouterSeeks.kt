package com.yfuse.core2.android

import com.yfuse.core2.api.YPlaybackFailureCategory

/**
 * One pending seek per active queue entry. A recovery can take its target while the corresponding
 * command is still queued. The old command must not then take a newer gesture or another episode.
 */
internal class AndroidRouterSeeks {
    class Ticket(
        val itemId: String,
        var positionMs: Long,
    )

    private var pending: Ticket? = null

    @Synchronized
    fun clear() {
        pending = null
    }

    @Synchronized
    fun offer(
        itemId: String,
        positionMs: Long,
    ): Ticket? {
        val current = pending
        if (current != null && current.itemId == itemId) {
            current.positionMs = positionMs
            return null
        }
        return Ticket(itemId, positionMs).also { pending = it }
    }

    @Synchronized
    fun take(
        itemId: String,
        command: Ticket? = null,
    ): Long? {
        val current = pending ?: return null
        if (command != null && current !== command) return null
        if (current.itemId != itemId && command == null) return null
        pending = null
        return current.positionMs.takeIf { current.itemId == itemId }
    }
}

/** A timed-out direct extractor cannot be re-entered. Only an eligible clear source can change route. */
internal fun canUseEnhancedAfterSeekTimeout(
    category: YPlaybackFailureCategory?,
    recoverableNetworkFailure: Boolean,
    protectedContent: Boolean,
): Boolean =
    !protectedContent &&
        when (category) {
            YPlaybackFailureCategory.SeekTimeout -> true
            YPlaybackFailureCategory.Network -> recoverableNetworkFailure
            else -> false
        }
