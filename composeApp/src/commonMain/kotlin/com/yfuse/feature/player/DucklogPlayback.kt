package com.yfuse.feature.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import com.yfuse.core.ducklog.DucklogRepository
import com.yfuse.core.ducklog.PlaybackEvent
import com.yfuse.core.ducklog.ducklogMedia
import kotlinx.coroutines.delay

internal class DucklogPlayback {
    var position = 0L
    var duration = 0L
    private var started = false
    private var playing = false
    private var ended = false
    private var elapsed = 0
    private var lastPosition = 0L

    /** One sample per second. Refresh now-playing periodically and after a seek. */
    fun tick(buffering: Boolean): Boolean {
        val jump = kotlin.math.abs(position - lastPosition) >= 10_000L
        lastPosition = position
        if (!playing || ended || buffering || duration <= 0L) return false
        elapsed++
        if (elapsed < 30 && (!jump || elapsed < 2)) return false
        elapsed = 0
        return true
    }

    fun change(
        active: Boolean,
        buffering: Boolean,
        complete: Boolean,
    ): PlaybackEvent? {
        if (ended) return null
        if (complete) return leave()
        if (buffering || playing == active) return null
        playing = active
        elapsed = 0
        lastPosition = position
        if (active) started = true
        return if (active) PlaybackEvent.Start else PlaybackEvent.Pause
    }

    fun leave(): PlaybackEvent? {
        if (!started || ended) return null
        ended = true
        return PlaybackEvent.Stop
    }
}

@Composable
internal fun DucklogPlaybackEffect(
    repository: DucklogRepository,
    item: PlayerMediaItem,
    sessionId: String,
    playing: Boolean,
    buffering: Boolean,
    completed: Boolean,
    position: () -> Long,
    duration: () -> Long,
) {
    if (item.isTrailerPlayback) return
    val ticket = remember(repository, sessionId, item.id) { repository.capture() } ?: return
    val media =
        remember(item.mediaType, item.providerIds, item.watchKey, item.matchKeys) {
            ducklogMedia(item.mediaType, item.providerIds, item.matchKeys + item.watchKey)
        }
    val sample = remember(ticket, sessionId, item.id) { DucklogPlayback() }

    val latestPosition = rememberUpdatedState(position)
    val latestDuration = rememberUpdatedState(duration)
    val loading = rememberUpdatedState(buffering)

    fun update() {
        val total = latestDuration.value()
        if (total > 0) sample.duration = total
        sample.position = latestPosition.value().coerceAtLeast(0)
    }
    LaunchedEffect(sample, media) {
        while (true) {
            delay(1_000)
            update()
            if (media != null && sample.tick(loading.value)) {
                repository.report(ticket, media, PlaybackEvent.Start, sample.position, sample.duration)
            }
        }
    }
    LaunchedEffect(sample, playing, buffering, completed) {
        update()
        sample.change(playing, buffering, completed)?.let {
            repository.report(ticket, media, it, if (completed) sample.duration else sample.position, sample.duration)
        }
    }
    DisposableEffect(sample) {
        onDispose {
            sample.leave()?.let { repository.report(ticket, media, it, sample.position, sample.duration) }
        }
    }
}
