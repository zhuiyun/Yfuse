package com.yfuse.feature.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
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

    fun updateDuration(
        engineMs: Long,
        hintMs: Long,
    ) {
        if (engineMs > 0L) {
            duration = engineMs
        } else if (duration <= 0L && hintMs > 0L) {
            duration = hintMs
        }
    }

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
    val binding = remember(repository, sessionId, item.id) { mutableStateOf(repository.capture()) }
    val pendingOwner = remember(binding) { repository.pendingPlaybackOwner() }
    if (pendingOwner != null && binding.value == null) {
        LaunchedEffect(binding) { binding.value = repository.captureAfterRestore(pendingOwner) }
    }
    val ticket = binding.value ?: return
    val media =
        remember(item) {
            val series = item.seriesKey?.takeIf { it.startsWith("provider:") }?.removePrefix("provider:")
            val keys = item.matchKeys + item.watchKey
            val episode = item.episodeNumber
            val season = item.seasonNumber
            ducklogMedia(
                item.mediaType,
                item.providerIds,
                if (series != null && episode != null && season != null) keys + "$series/s${season}e$episode" else keys,
            )
        }
    val sample = remember(ticket, sessionId, item.id, media != null) { DucklogPlayback() }

    // Enrichment of this episode can arrive after playback has started. Never reuse the
    // next episode's identity when the previous sample is disposed.
    val latestMedia = androidx.compose.runtime.key(sample) { rememberUpdatedState(media) }
    val hint = rememberUpdatedState(item.durationMsHint)
    val latestPosition = rememberUpdatedState(position)
    val latestDuration = rememberUpdatedState(duration)
    val loading = rememberUpdatedState(buffering)

    fun update() {
        sample.updateDuration(latestDuration.value(), hint.value)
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
    LaunchedEffect(sample, playing, buffering, completed, item.durationMsHint) {
        update()
        sample.change(playing, buffering, completed)?.let {
            repository.report(ticket, media, it, if (completed) sample.duration else sample.position, sample.duration)
        }
    }
    DisposableEffect(sample) {
        onDispose {
            sample.leave()?.let { repository.report(ticket, latestMedia.value, it, sample.position, sample.duration) }
        }
    }
}
