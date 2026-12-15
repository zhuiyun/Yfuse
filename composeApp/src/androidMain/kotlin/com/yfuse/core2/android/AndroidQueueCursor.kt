package com.yfuse.core2.android

import com.yfuse.core2.api.YMediaItem
import kotlin.reflect.KProperty

/** A pause issued while the end notification is queued wins before the worker changes media. */
internal fun mayAdvanceEndedItem(
    autoNext: Boolean,
    pauseAtEnd: Boolean,
    requestedPlay: Boolean,
    pendingPlay: Boolean?,
): Boolean = autoNext && !pauseAtEnd && (pendingPlay ?: requestedPlay)

/** The playing media keeps its identity when an asynchronously loaded catalog inserts past episodes. */
internal class AndroidQueueCursor(
    initialItemId: String,
    private val items: () -> List<YMediaItem>,
) {
    private var itemId = initialItemId
    private var lastIndex = -1

    /** Validate the slot on every tick, even when the catalog was edited in place. */
    fun indexOrMissing(): Int {
        val queue = items()
        if (queue.getOrNull(lastIndex)?.id == itemId) return lastIndex
        lastIndex = queue.indexOfFirst { it.id == itemId }
        return lastIndex
    }

    operator fun getValue(
        owner: Any?,
        property: KProperty<*>,
    ): Int = indexOrMissing().also { check(it >= 0) { "Current media was removed from the queue" } }

    operator fun setValue(
        owner: Any?,
        property: KProperty<*>,
        index: Int,
    ) {
        itemId = items()[index].id
        lastIndex = -1
    }
}
