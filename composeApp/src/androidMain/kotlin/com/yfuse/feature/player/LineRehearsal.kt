package com.yfuse.feature.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import com.yfuse.core2.api.YPlayer
import com.yfuse.core2.subtitle.YSubtitlePayload
import kotlinx.coroutines.delay

internal class LineRehearsal(
    val text: String?,
    val looping: Boolean,
    val perform: (Int) -> Unit,
)

private data class SpokenLine(
    val start: Long,
    val end: Long,
    val text: String,
)

private data class Replaying(
    val line: SpokenLine,
    val resume: Long,
    val wasPlaying: Boolean,
    val loop: Boolean,
)

@Composable
internal fun rememberLineRehearsal(
    player: YPlayer,
    item: PlayerMediaItem?,
    gate: WatchGatedPlayback,
    bookmarks: PlaybackBookmarkActions,
    offset: Long,
    unavailable: Boolean,
): LineRehearsal {
    val key = item?.subtitleItemKey()
    var last by remember(player, key, unavailable) { mutableStateOf<SpokenLine?>(null) }
    var active by remember(player, key, unavailable) { mutableStateOf<Replaying?>(null) }
    val shift by rememberUpdatedState(offset)
    LaunchedEffect(player, key, unavailable) {
        if (unavailable || key == null) return@LaunchedEffect
        player.state.collect { state ->
            if (active == null) {
                val cue = state.subtitleCues.lastOrNull { it.payload is YSubtitlePayload.Text } ?: return@collect
                val text = (cue.payload as YSubtitlePayload.Text).plainText
                if (text.isNotBlank() && cue.endUs > cue.startUs) {
                    last = SpokenLine((cue.startUs / 1000 + shift).coerceAtLeast(0), cue.endUs / 1000 + shift, text)
                }
            }
        }
    }

    fun finish(request: Replaying) {
        active = null
        gate.seekTo(request.resume)
        if (!request.wasPlaying) gate.pause()
    }
    LaunchedEffect(active, player, key) {
        val request = active ?: return@LaunchedEffect
        val line = request.line
        while (true) {
            if (!gate.seekTo(line.start) || !gate.play()) break
            var entered = false
            var wait = 0
            while (true) {
                delay(60)
                val pos = player.currentPositionMs()
                if (pos in line.start - 300..line.end) entered = true
                if (entered && (pos < line.start - 500 || pos > line.end + 1500)) break
                if (entered && pos >= line.end - 40) {
                    if (!request.loop) {
                        finish(request)
                        return@LaunchedEffect
                    }
                    break
                }
                if ((!entered && ++wait > 80) ||
                    (entered && !player.state.value.playing && !player.state.value.buffering)
                ) {
                    active = null
                    return@LaunchedEffect
                }
            }
            if (!entered || player.currentPositionMs() !in line.start - 500..line.end + 1500) break
        }
        active = null
    }
    return LineRehearsal(last?.text?.take(80), active?.loop == true) { command ->
        last?.let { line ->
            val current = active
            when {
                command == 2 -> bookmarks.onCaption(line.start, line.text)
                current != null -> finish(current)
                else -> active = Replaying(line, player.currentPositionMs(), player.state.value.playing, command == 1)
            }
        }
    }
}
