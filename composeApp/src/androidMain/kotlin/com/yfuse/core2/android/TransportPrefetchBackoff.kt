package com.yfuse.core2.android

import java.net.NoRouteToHostException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

internal class TransportPrefetchBackoff(
    private val rangeReadClock: () -> Long,
) {
    @Volatile private var prefetchBackoffUntilNs = 0L
    private val consecutivePrefetchHostFailures = AtomicInteger(0)

    fun isActive(): Boolean {
        val untilNs = prefetchBackoffUntilNs
        return untilNs > 0L && rangeReadClock() < untilNs
    }

    fun recordFailure() {
        val streak = consecutivePrefetchHostFailures.incrementAndGet()
        val shift = (streak - 1).coerceIn(0, 2)
        val backoffMs =
            (PREFETCH_HOST_FAILURE_BASE_BACKOFF_MS shl shift)
                .coerceAtMost(PREFETCH_HOST_FAILURE_MAX_BACKOFF_MS)
        prefetchBackoffUntilNs = rangeReadClock() + TimeUnit.MILLISECONDS.toNanos(backoffMs)
    }

    fun clear() {
        if (prefetchBackoffUntilNs != 0L || consecutivePrefetchHostFailures.get() != 0) {
            consecutivePrefetchHostFailures.set(0)
            prefetchBackoffUntilNs = 0L
        }
    }
}

private const val PREFETCH_HOST_FAILURE_BASE_BACKOFF_MS = 2_000L
private const val PREFETCH_HOST_FAILURE_MAX_BACKOFF_MS = 8_000L

/** Owner-thread admission for speculative reads cancelled by a shifting extractor window. */
internal class RetiredPrefetchBlocks(
    private val nanoTime: () -> Long,
) {
    private val retired = LinkedHashMap<Long, Long>()

    fun retire(index: Long) {
        retired.remove(index)
        if (retired.size >= 64) retired.remove(retired.keys.first())
        retired[index] = nanoTime()
    }

    // A -> B -> A can retire B+1 before B is known to be a second track. On the confirming
    // return, reserve the immediate successor first. Other probes still observe cooldown.
    fun scheduleWindow(
        desired: Set<Long>,
        otherRuns: Set<Long>,
        priority: Long?,
        schedule: (Long) -> Unit,
    ) {
        if (priority != null && priority in desired) schedule(priority)
        desired.sorted().filter(::maySchedule).forEach(schedule)
        otherRuns.sorted().filter(::maySchedule).forEach(schedule)
    }

    fun maySchedule(index: Long): Boolean {
        val at = retired[index] ?: return true
        if (nanoTime() - at < 1_000_000_000L) return false
        retired.remove(index)
        return true
    }
}

internal fun Throwable.isFastHostUnreachableFailure(): Boolean =
    generateSequence(this) { it.cause }
        .take(8)
        .any { it is UnknownHostException || it is NoRouteToHostException }
