package com.yfuse.macos

import com.yfuse.core.model.PlaybackSegment
import com.yfuse.core.model.PlaybackSegmentType.Credits
import com.yfuse.core.model.PlaybackSegmentType.Intro
import com.yfuse.core.network.IntroDbApi
import com.yfuse.core.network.IntroDbQuery
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal val playbackSpeeds = listOf(.5f, .75f, 1f, 1.25f, 1.5f, 1.75f, 2f)

internal fun nextEpisode(finished: MacMediaItem, episodes: List<MacMediaItem>): MacMediaItem? {
    if (!finished.isEpisode || finished.seriesId == null) return null
    val series = episodes.filter {
        it.isEpisode && it.serverId == finished.serverId && it.seriesId == finished.seriesId
    }.distinctBy { it.id }
    val at = series.indexOfFirst { it.id == finished.id }
    return if (at < 0) null else series.getOrNull(at + 1)
}

internal fun resumeMs(
    item: MacMediaItem,
    saved: MacHistoryEntry?,
    restart: Boolean,
): Long {
    if (restart) return 0
    if (saved != null &&
        saved.updatedAtEpochMs >= item.lastPlayed &&
        (item.positionMs == 0L || item.lastPlayed > 0L || saved.serverId == item.serverId)
    ) {
        if (saved.completed) return 0
        if (item.durationMs > 0 && saved.progressPercent in 0.0..<100.0) {
            return (saved.progressPercent * item.durationMs / 100).toLong()
        }
    }
    return if (item.played) 0 else item.positionMs.coerceAtLeast(0)
}

internal fun markerList(
    item: MacMediaItem,
    online: List<PlaybackSegment>,
): List<PlaybackSegment> {
    val duration = item.durationMs
    val segments = mutableListOf<PlaybackSegment>()
    item.introEnd?.let { end ->
        val start = item.introStart ?: 0L
        if (start >= 0 && end > start && end < duration) segments.add(PlaybackSegment(Intro, start, end))
    }
    item.creditsStart?.takeIf { it in 1 until duration }?.let { segments.add(PlaybackSegment(Credits, it, null)) }
    return segments + online.filter { other -> segments.none { it.type == other.type } }
}

internal data class PlayerSample(
    val phase: Long,
    val position: Long,
    val duration: Long,
    val playing: Boolean,
    val buffering: Boolean,
    val frame: Boolean,
    val audioVerified: Boolean = false,
    val dolbyVisionVerified: Boolean = false,
    val dolbyAtmosVerified: Boolean = false,
) {
    val ended get() = phase == 3L
    val closed get() = phase == -1L
    val valid get() = frame && position > 0 && duration > 0 && phase != 4L
    val percent get() = if (ended) 100.0 else (100.0 * position / duration).coerceIn(0.0, 99.99)

    fun history(
        item: MacMediaItem,
        now: Long,
    ): MacHistoryEntry? =
        if (!valid) {
            null
        } else {
            item
                .copy(
                    lastPlayed = now,
                    played = ended,
                    playedPercentage = percent,
                    positionMs = position,
                    durationMs = duration,
                ).history()
        }
}

internal interface PlayerPort {
    fun open(
        url: String,
        title: String,
        start: Long,
    ): Boolean

    fun poll(duration: Long): PlayerSample

    fun seek(ms: Long)

    fun setPaused(paused: Boolean) = Unit

    fun setSpeed(speed: Float) = Unit

    fun setVolume(volume: Float, muted: Boolean) = Unit

    fun setHdrPreferences(hdr: AppleHdrNegotiation) = Unit

    fun lastError(): String = ""

    fun close()
}

internal object DesktopPlayer : PlayerPort {
    override fun open(
        url: String,
        title: String,
        start: Long,
    ) = MacNative.open(url, title, start)

    override fun poll(duration: Long) =
        MacNative.state().let {
            PlayerSample(
                phase = it[0],
                position = it[1],
                duration = it[2].takeIf { n -> n > 0 } ?: duration,
                playing = it[3] == 1L,
                buffering = it[4] == 1L,
                frame = it[5] == 1L,
                audioVerified = it.size > 6 && it[6] == 1L,
                dolbyVisionVerified = it.size > 7 && it[7] == 1L,
                dolbyAtmosVerified = it.size > 8 && it[8] == 1L,
            )
        }

    override fun seek(ms: Long) = MacNative.seek(ms)

    override fun setPaused(paused: Boolean) = MacNative.setPaused(paused)

    override fun setSpeed(speed: Float) = MacNative.setSpeed(speed)

    override fun setVolume(volume: Float, muted: Boolean) = MacNative.setVolume(volume, muted)

    override fun setHdrPreferences(hdr: AppleHdrNegotiation) =
        MacNative.setHdrPreferences(hdr.hdrEnabled, hdr.dolbyVisionEnabled, hdr.spatialAudioEnabled)

    override fun lastError(): String = runCatching { MacNative.lastError() }.getOrDefault("")

    override fun close() = MacNative.close()
}

/** Direct links never go through the server client, history store or Ducklog. */
internal suspend fun playStreamLink(
    link: com.yfuse.feature.player.ExternalStreamUrl.Accepted,
    player: PlayerPort = DesktopPlayer,
    speed: Float = 1f,
    onFirstFrame: () -> Unit,
) {
    require(com.yfuse.feature.player.parseExternalStreamUrl(link.url) == link)
    try {
        check(player.open(link.url, "外部视频", 0))
        if (speed != 1f && speed in playbackSpeeds) player.setSpeed(speed)
        val started = System.nanoTime()
        var rendered = false
        while (true) {
            delay(200)
            val sample = player.poll(0)
            if (sample.closed) return
            check(sample.phase != 4L)
            if (!rendered && sample.frame) {
                rendered = true
                onFirstFrame()
            }
            if (sample.ended) {
                check(rendered)
                return
            }
            check(rendered || System.nanoTime() - started <= 25_000_000_000L)
        }
    } finally {
        player.close()
    }
}

internal class MacPlayback(
    private val emby: MacEmbyClient,
    private val ducklog: MacDucklog,
    private val player: PlayerPort = DesktopPlayer,
) : AutoCloseable {
    private val anonymous = httpClient()
    private val intro = IntroDbApi(anonymous)

    private suspend fun online(item: MacMediaItem): List<PlaybackSegment> {
        if (item.ids.isEmpty() ||
            item.isSeries ||
            (item.isEpisode && (item.season == null || item.episode == null))
        ) {
            return emptyList()
        }
        return intro
            .markers(
                IntroDbQuery(
                    item.ids["tmdb"]?.toLongOrNull(),
                    item.ids["tvdb"]?.toLongOrNull(),
                    item.ids["imdb"],
                    if (item.isEpisode) item.season else null,
                    if (item.isEpisode) item.episode else null,
                    item.durationMs,
                ),
            ).keys
            .toList()
    }

    suspend fun run(
        server: MacServerConfig,
        item: MacMediaItem,
        start: Long,
        skip: Boolean,
        lookup: Boolean,
        duckActive: () -> Boolean,
        record: (MacHistoryEntry) -> Unit,
        message: (String) -> Unit,
        observe: (PlayerSample, Long, Long) -> Unit = { _, _, _ -> },
        hdr: AppleHdrNegotiation = AppleHdrNegotiation(),
        speed: Float = 1f,
    ): Boolean = coroutineScope {
        require(item.serverId == server.id && !item.isSeries)
        player.setHdrPreferences(hdr)
        var markers = markerList(item, emptyList())
        val query =
            launch {
                if (skip && lookup) markers = markerList(item, withTimeoutOrNull(6000) { online(item) }.orEmpty())
            }
        var stream = emby.stream(server, item, false, hdr)
        var previous: PlayerSample? = null
        val events = Channel<Pair<String, PlayerSample>>(Channel.UNLIMITED)

        suspend fun send(
            event: String,
            sample: PlayerSample,
        ) {
            val path =
                when (event) {
                    "open" -> ""
                    "stop" -> "/Stopped"
                    else -> "/Progress"
                }
            try {
                emby.report(server, item, stream, path, sample.position, event == "pause")
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                message("播放进度仅保存在本机 · ${e.description()}")
            }
            if (duckActive()) {
                try {
                    ducklog.report(item, if (event == "open") "start" else event, sample.percent)
                } catch (e: Exception) {
                    currentCoroutineContext().ensureActive()
                    message("Ducklog 上报失败 · ${e.description()}")
                }
            }
        }
        val reporter = launch { for ((event, sample) in events) send(event, sample) }
        try {
            val skipped = mutableSetOf<com.yfuse.core.model.PlaybackSegmentType>()
            var lastReport = 0L

            fun open() {
                check(player.open(stream.url, item.title, start)) { "播放器无法打开片源" }
                if (speed != 1f && speed in playbackSpeeds) player.setSpeed(speed)
            }
            open()
            var opened = System.nanoTime()
            while (isActive) {
                delay(300)
                val sample = player.poll(item.durationMs)
                observe(sample, System.nanoTime() / 1_000_000L, System.currentTimeMillis())
                if (sample.closed) {
                    if (previous != null && sample.valid) previous = sample
                    break
                }
                if (sample.phase == 4L || (!sample.frame && System.nanoTime() - opened > 25_000_000_000L)) {
                    if (previous == null && !stream.transcode && stream.canTranscode) {
                        player.close()
                        message("正在切换到服务器转码")
                        stream = emby.stream(server, item, true, hdr)
                        open()
                        opened = System.nanoTime()
                        continue
                    }
                    val detail = player.lastError().trim().take(90)
                    val msg =
                        when {
                            detail.isNotEmpty() && !detail.contains("://") -> "播放失败：$detail"
                            !stream.canTranscode -> "直链播放失败，当前服务器未开启转码"
                            else -> "播放失败，请检查媒体格式与服务器转码权限"
                        }
                    error(msg)
                }
                if (!sample.valid || sample.buffering) {
                    if (sample.ended) break
                    continue
                }
                val before = previous
                val event =
                    when {
                        before == null && sample.playing -> "open"
                        before == null -> continue
                        sample.ended -> "stop"
                        before.playing != sample.playing -> if (sample.playing) "start" else "pause"
                        sample.playing &&
                            (
                                System.currentTimeMillis() - lastReport >= 15_000 ||
                                    kotlin.math.abs(before.position - sample.position) > 5000
                            ) -> "start"
                        else -> null
                    }
                previous = sample
                if (sample.ended) break
                if (event != null) {
                    lastReport = System.currentTimeMillis()
                    sample.history(item, lastReport)?.let(record)
                    events.trySend(event to sample)
                    if (event == "open") message("正在播放 · ${item.title}")
                }
                if (skip && sample.playing) {
                    markers.firstOrNull { it.type !in skipped && it.contains(sample.position, sample.duration) }?.let {
                        skipped.add(it.type)
                        player.seek(it.endMs ?: sample.duration)
                    }
                }
            }
        } finally {
            query.cancel()
            player.close()
            previous?.let {
                it.history(item, System.currentTimeMillis())?.let(record)
                events.trySend("stop" to it)
            }
            events.close()
            withContext(NonCancellable) {
                if (!reporter.isCancelled) {
                    withTimeoutOrNull(6000) { reporter.join() }
                    reporter.cancel()
                } else {
                    previous?.let { withTimeoutOrNull(3000) { send("stop", it) } }
                }
            }
        }
        previous?.ended == true
    }

    override fun close() = anonymous.close()
}
