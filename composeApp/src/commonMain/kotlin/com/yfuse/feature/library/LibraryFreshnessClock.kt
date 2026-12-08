package com.yfuse.feature.library

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/** Cached-content age only needs a clock while its page is actually visible. */
@Composable
internal fun rememberLibraryFreshnessTime(
    active: Boolean,
    updatedAtEpochMs: Long?,
    intervalMs: Long = 60_000L,
    now: () -> Long = System::currentTimeMillis,
): State<Long> {
    val time = remember { mutableStateOf(now()) }
    val currentClock by rememberUpdatedState(now)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(active, updatedAtEpochMs, lifecycle, intervalMs) {
        if (!active) return@LaunchedEffect
        // Route visibility alone stays true when Android backgrounds the activity.
        // Cancel the delay itself, and refresh immediately when the page returns.
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (isActive) {
                time.value = currentClock()
                delay(intervalMs)
            }
        }
    }
    return time
}

private const val MINUTE_MS = 60_000L
private const val HOUR_MS = 60 * MINUTE_MS
private const val DAY_MS = 24 * HOUR_MS
private const val CLOCK_SKEW_GRACE_MS = 5 * MINUTE_MS

/**
 * Stable freshness copy with no clock or locale dependency, so boundary behavior is testable.
 * Older snapshots use an explicit UTC date rather than a device-locale string that can change
 * between recompositions.
 */
internal fun formatLibraryUpdatedAt(
    updatedAtEpochMs: Long?,
    nowEpochMs: Long,
): String {
    val updatedAt = updatedAtEpochMs?.takeIf { it > 0L } ?: return "时间未知"
    val ageMs = nowEpochMs - updatedAt
    return when {
        ageMs in -CLOCK_SKEW_GRACE_MS until MINUTE_MS -> "刚刚"
        ageMs in MINUTE_MS until HOUR_MS -> "${ageMs / MINUTE_MS} 分钟前"
        ageMs in HOUR_MS until DAY_MS -> "${ageMs / HOUR_MS} 小时前"
        else -> "${utcDate(updatedAt)} UTC"
    }
}

/** Gregorian civil date conversion for a non-negative Unix timestamp. */
private fun utcDate(epochMs: Long): String {
    var days = epochMs / DAY_MS + 719_468L
    val era = days / 146_097L
    val dayOfEra = days - era * 146_097L
    val yearOfEra =
        (
            dayOfEra - dayOfEra / 1_460L + dayOfEra / 36_524L - dayOfEra / 146_096L
        ) / 365L
    var year = yearOfEra + era * 400L
    val dayOfYear = dayOfEra - (365L * yearOfEra + yearOfEra / 4L - yearOfEra / 100L)
    val monthPrime = (5L * dayOfYear + 2L) / 153L
    val day = dayOfYear - (153L * monthPrime + 2L) / 5L + 1L
    val month = monthPrime + if (monthPrime < 10L) 3L else -9L
    if (month <= 2L) year++
    return buildString {
        append(year.toString().padStart(4, '0'))
        append('-')
        append(month.toString().padStart(2, '0'))
        append('-')
        append(day.toString().padStart(2, '0'))
    }
}
