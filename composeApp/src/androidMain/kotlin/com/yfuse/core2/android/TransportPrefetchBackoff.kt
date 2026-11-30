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

internal fun Throwable.isFastHostUnreachableFailure(): Boolean =
    generateSequence(this) { it.cause }
        .take(8)
        .any { it is UnknownHostException || it is NoRouteToHostException }
