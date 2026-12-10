package com.yfuse.feature.player

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import com.yfuse.core2.api.YBufferedRange
import kotlin.math.min

/** Paint the base, buffered intervals, and played gradient with shared chapter gaps. */
internal fun DrawScope.drawSeekRail(
    color: Color,
    played: Float,
    cachedRanges: List<YBufferedRange>,
    durationMs: Long,
    chapterCuts: List<Float>,
    scrubEmphasis: Float = 0f,
) {
    val playedWidth = size.width * played
    val chapterGap = SeekChapterGap.toPx()
    val bufferColor = Color.White.copy(alpha = 0.60f)
    // One brush across every part, so the played gradient runs on through the cuts.
    val playedBrush =
        Brush.horizontalGradient(
            listOf(lerp(color, Color.Black, 0.14f), lerp(color, Color.White, 0.24f)),
            endX = playedWidth.coerceAtLeast(1f),
        )
    // Without chapters this is one part from end to end: the rail as it always was.
    forEachRailPart(size.width, chapterCuts, chapterGap, playedWidth, scrubEmphasis, 24.dp.toPx()) { left, right ->
        // Dark underlay keeps the unplayed rail visible over pure white frames without a full-screen scrim.
        drawRect(
            Color.Black.copy(alpha = 0.28f),
            topLeft = Offset(left, 0f),
            size = Size(right - left, size.height),
        )
        drawRect(
            Color.White.copy(alpha = 0.22f),
            topLeft = Offset(left, 0f),
            size = Size(right - left, size.height),
        )
        val minVisibleBufferWidth = MinVisibleBufferWidth.toPx()
        for (range in cachedRanges) {
            val cachedLeft =
                maxOf(
                    left,
                    size.width * playbackProgressFraction(range.startMs, durationMs),
                )
            val rawCachedRight =
                min(
                    right,
                    size.width * playbackProgressFraction(range.endMs, durationMs),
                )
            if (rawCachedRight > cachedLeft) {
                val cachedRight = min(right, maxOf(rawCachedRight, cachedLeft + minVisibleBufferWidth))
                drawRect(
                    bufferColor,
                    topLeft = Offset(cachedLeft, 0f),
                    size = Size(cachedRight - cachedLeft, size.height),
                )
            }
        }
        val playedRight = min(right, playedWidth)
        if (playedRight > left) {
            drawRect(
                playedBrush,
                topLeft = Offset(left, 0f),
                size = Size(playedRight - left, size.height),
            )
        }
    }
}

/**
 * Calls [part] for each stretch of a [width]-wide rail between the chapter [cuts] (sorted
 * fractions), leaving [gap] pixels open at every cut. No cuts is a single part, end to end.
 */
private inline fun forEachRailPart(
    width: Float,
    cuts: List<Float>,
    gap: Float,
    playhead: Float,
    emphasis: Float,
    reach: Float,
    part: (left: Float, right: Float) -> Unit,
) {
    var left = 0f
    for (cut in cuts) {
        val at = width * cut
        val proximity = (1f - kotlin.math.abs(at - playhead) / reach).coerceIn(0f, 1f)
        val halfGap = gap * (1f + proximity * emphasis.coerceIn(0f, 1f)) / 2f
        if (at - halfGap > left) part(left, at - halfGap)
        left = maxOf(left, at + halfGap)
    }
    if (width > left) part(left, width)
}

/** The opening between two chapters on the rail: wide enough to read, too narrow to aim at. */
private val SeekChapterGap = 2.dp

/** Keeps a confirmed short forward buffer on a long feature visible ahead of the playhead. */
private val MinVisibleBufferWidth = 2.dp
