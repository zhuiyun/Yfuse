package com.yfuse.core.util

import kotlinx.coroutines.CancellationException

/**
 * Cancellation-safe replacement for [runCatching] around suspending calls.
 * Always rethrows [CancellationException] so structured concurrency is preserved.
 */
inline fun <T> suspendRunCatching(block: () -> T): Result<T> =
    try {
        Result.success(block())
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Throwable) {
        Result.failure(error)
    }
