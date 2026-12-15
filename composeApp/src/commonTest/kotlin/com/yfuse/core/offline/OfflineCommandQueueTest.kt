package com.yfuse.core.offline

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OfflineCommandQueueTest {
    @Test
    fun concurrent_deletions_receive_only_their_own_result_and_leave_shared_errors_alone() =
        runTest {
            val errors = mutableListOf<Throwable>()
            val queue = OfflineCommandQueue(backgroundScope, onFailure = errors::add)
            val applied = mutableListOf<String>()
            val receipts =
                listOf("video", "partial", "full", "absent", "index", "video").mapIndexed { index, id ->
                    async {
                        queue.removeWithReceipt(id) { item ->
                            applied += item
                            when (item) {
                                "partial" -> OfflineRemovalOutcome.CleanupFailed
                                "full" -> error("disk full")
                                "index" -> OfflineRemovalOutcome.IndexUnavailable
                                "absent" -> OfflineRemovalOutcome.Missing
                                else -> if (index == 0) OfflineRemovalOutcome.Removed else OfflineRemovalOutcome.Missing
                            }
                        }
                    }
                }
            queue.submit { error("unrelated pause failed") }
            assertTrue(applied.isEmpty())
            val completed = receipts.map { it.await() }
            assertEquals(listOf("video", "partial", "full", "absent", "index", "video"), applied)
            assertEquals(applied, completed.map { it.id })
            assertEquals(
                listOf(
                    OfflineRemovalOutcome.Removed,
                    OfflineRemovalOutcome.CleanupFailed,
                    OfflineRemovalOutcome.StorageFailure,
                    OfflineRemovalOutcome.Missing,
                    OfflineRemovalOutcome.IndexUnavailable,
                    OfflineRemovalOutcome.Missing,
                ),
                completed.map { it.outcome },
            )
            assertEquals("unrelated pause failed", errors.single().message)
        }

    @Test
    fun stopping_the_consumer_completes_pending_delete_receipts() =
        runTest {
            val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
            val queue = OfflineCommandQueue(scope) { throw AssertionError(it) }
            val pending = async { queue.removeWithReceipt("a") { OfflineRemovalOutcome.Removed } }
            scope.cancel()
            assertEquals(OfflineRemovalReceipt("a", OfflineRemovalOutcome.QueueStopped), pending.await())
        }

    @Test
    fun cancelling_the_ui_waiter_does_not_cancel_an_accepted_delete() =
        runTest {
            val queue = OfflineCommandQueue(backgroundScope) { throw AssertionError(it) }
            val applied = mutableListOf<String>()
            val pending =
                async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                    queue.removeWithReceipt("a") {
                        applied += it
                        OfflineRemovalOutcome.Removed
                    }
                }
            pending.cancel()
            queue.awaitPending()
            assertFailsWith<CancellationException> { pending.await() }
            assertEquals(listOf("a"), applied)
        }

    @Test fun batch_reports_one_receipt_and_keeps_processing_after_item_failures() =
        runTest {
            val errors = mutableListOf<Throwable>()
            val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
            try {
                val queue = OfflineCommandQueue(scope, onFailure = errors::add)
                val applied = mutableListOf<Int>()
                queue.submitBatch(listOf(1, 2, 2, 3, 4)) {
                    if (it == 2 || it == 3) error("full")
                    applied += it
                }
                queue.awaitPending()
                assertEquals(listOf(1, 4), applied)
                val receipt = errors.single() as OfflineBatchCommandException
                assertEquals(2, receipt.completedCount)
                assertEquals(2, receipt.failedCount)
                assertEquals("full", receipt.cause?.message)
                queue.submit { applied += 5 }
                queue.awaitPending()
                assertEquals(listOf(1, 4, 5), applied)
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun accepted_ui_commands_run_later_in_order_and_a_worker_waits_for_them() =
        runTest {
            val events = mutableListOf<String>()
            val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
            try {
                val queue = OfflineCommandQueue(scope) { throw AssertionError(it) }
                assertTrue(queue.submit { events += "initialize" })
                assertTrue(queue.submit { events += "enqueue season" })
                assertTrue(queue.submit { events += "pause" })
                assertTrue(events.isEmpty(), "Submission must never execute disk work on the caller")
                queue.awaitPending()
                events += "worker reads index"
                assertEquals(listOf("initialize", "enqueue season", "pause", "worker reads index"), events)
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun one_failed_write_is_reported_without_losing_following_commands() =
        runTest {
            val errors = mutableListOf<Throwable>()
            val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
            try {
                val queue = OfflineCommandQueue(scope, onFailure = errors::add)
                var applied = false
                queue.submit { error("disk full") }
                queue.submit { applied = true }
                queue.awaitPending()
                assertTrue(applied)
                assertEquals("disk full", errors.single().message)
                assertFailsWith<IllegalStateException> { queue.execute { error("worker write failed") } }
                queue.awaitPending()
                assertEquals(2, errors.size)
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun a_full_queue_rejects_with_feedback_instead_of_growing_or_running_on_the_caller() =
        runTest {
            val errors = mutableListOf<Throwable>()
            val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
            try {
                val queue = OfflineCommandQueue(scope, capacity = 2, onFailure = errors::add)
                val applied = mutableListOf<Int>()
                assertTrue(queue.submit { applied += 1 })
                assertTrue(queue.submit { applied += 2 })
                assertFalse(queue.submit { applied += 3 })
                assertTrue(applied.isEmpty())
                assertEquals(1, errors.size)
                queue.awaitPending()
                assertEquals(listOf(1, 2), applied)
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun cancelled_consumer_does_not_leave_worker_acknowledgements_hanging() =
        runTest {
            val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
            val queue = OfflineCommandQueue(scope) {}
            val pending = async { queue.awaitPending() }
            scope.cancel()
            assertFailsWith<CancellationException> { pending.await() }
            assertFalse(queue.submit {})
        }
}
