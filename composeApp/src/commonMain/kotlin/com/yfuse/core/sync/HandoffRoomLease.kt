package com.yfuse.core.sync

/**
 * Only an automatically opened room with no guest ever seen can expire. Reconnecting to
 * that room keeps its deadline. All access is serialized by WatchTogetherClient.
 */
internal class HandoffRoomLease {
    private var pending: Long? = null

    fun start(generation: Long) {
        pending = generation
    }

    fun observe(
        generation: Long,
        participants: Int,
        host: Boolean?,
    ) {
        if (awaiting(generation) && (participants > 1 || host == false)) clear()
    }

    fun awaiting(generation: Long): Boolean = pending == generation

    fun clear() {
        pending = null
    }

    companion object {
        // Allow the 25 s request plus 15 s join window and two heartbeat intervals.
        const val TIMEOUT_MS = 60_000L
    }
}
