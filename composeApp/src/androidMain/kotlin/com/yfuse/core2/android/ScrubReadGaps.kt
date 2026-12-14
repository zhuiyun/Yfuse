package com.yfuse.core2.android

/**
 * Packet holes belong to one timestamp. Only a repeated missing container read near the
 * ends can suppress reopening the same index for a different timestamp. Each check uses
 * a fresh local cursor so an arriving playback block immediately releases the hold.
 */
internal class ScrubReadGaps {
    private val packets = linkedMapOf<Long, Long>()
    private var previousIndex: Long? = null
    private var sharedIndex: Long? = null

    fun record(
        timeUs: Long,
        offset: Long,
        size: Long,
        metadata: Boolean,
    ) {
        if (offset !in 0 until size) return
        if (metadata && (offset < 512 * 1024 || size - offset <= 16L * 1024 * 1024)) {
            if (previousIndex == offset) sharedIndex = offset
            previousIndex = offset
        }
        packets[timeUs] = offset
        if (packets.size > 16) packets.remove(packets.keys.first())
    }

    fun blockedAt(
        timeUs: Long,
        readable: (Long) -> Boolean,
    ): Long? {
        val offset = sharedIndex ?: packets[timeUs] ?: return null
        if (!readable(offset)) return offset
        if (sharedIndex == offset) sharedIndex = null
        if (previousIndex == offset) previousIndex = null
        packets.values.removeAll { it == offset }
        return null
    }
}
