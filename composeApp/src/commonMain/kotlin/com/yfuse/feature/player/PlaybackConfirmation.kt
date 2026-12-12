package com.yfuse.feature.player

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull

/** Acknowledgements belong to one output and one choice. Never promote a stale result. */
internal suspend fun confirmTrackChange(
    target: String,
    remote: (suspend () -> Boolean)?,
    select: (String) -> Unit,
    selected: () -> String,
    current: () -> Boolean,
): Boolean {
    if (!current()) return false
    return try {
        val applied =
            withTimeoutOrNull(if (remote != null) 6000L else 3000L) {
                if (remote != null) return@withTimeoutOrNull remote()
                if (selected() != target) select(target)
                while (current() && selected() != target) delay(50L)
                current()
            }
        applied == true && current()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        false
    }
}

/** One in flight, one conflated successor. A different target always gets its own retry budget. */
internal suspend fun deliverVolumeChanges(
    requests: ReceiveChannel<Int>,
    active: () -> Boolean,
    send: suspend (Int) -> Boolean,
) {
    var last: Int? = null
    for (first in requests) {
        var target = first
        var retry = false
        while (target != last) {
            currentCoroutineContext().ensureActive()
            if (!active()) return
            if (send(target)) {
                last = target
                break
            }
            last = null
            if (retry) break
            delay(180L)
            val next = requests.tryReceive().getOrNull()
            retry = next == null || next == target
            target = next ?: target
        }
    }
}
