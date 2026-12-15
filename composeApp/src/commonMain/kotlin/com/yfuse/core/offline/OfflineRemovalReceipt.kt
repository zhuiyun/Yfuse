package com.yfuse.core.offline

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

enum class OfflineRemovalOutcome { Removed, Missing, CleanupFailed, IndexUnavailable, StorageFailure, QueueStopped }

data class OfflineRemovalReceipt(
    val id: String,
    val outcome: OfflineRemovalOutcome,
)

/**
 * Each caller awaits its own FIFO command. Capture disk errors inside that command so they do
 * not replace unrelated errors on the shared operationError flow. A cancelled UI stops waiting
 * without cancelling a deletion that has already entered the queue.
 */
internal suspend fun OfflineCommandQueue.removeWithReceipt(
    id: String,
    remove: (String) -> OfflineRemovalOutcome,
): OfflineRemovalReceipt {
    var outcome = OfflineRemovalOutcome.QueueStopped
    try {
        execute {
            outcome =
                try {
                    remove(id)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    OfflineRemovalOutcome.StorageFailure
                }
        }
    } catch (_: CancellationException) {
        currentCoroutineContext().ensureActive()
    }
    return OfflineRemovalReceipt(id, outcome)
}
