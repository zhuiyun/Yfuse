package com.yfuse.feature.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.AppShapes
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.ThemeText
import com.yfuse.core.designsystem.pressableTarget
import com.yfuse.core2.api.YBufferedRange
import kotlinx.coroutines.delay
import kotlin.math.min

internal class SeekOrigin(
    val position: Long,
)

internal class SeekFeedback {
    var capture by mutableIntStateOf(0)
        private set
    var undo by mutableStateOf<SeekOrigin?>(null)

    fun begin() {
        undo = null
        capture++
    }

    fun commit(
        origin: Long,
        target: Long,
    ) {
        undo = if (origin >= 0L && kotlin.math.abs(target - origin) >= 10_000L) SeekOrigin(origin) else null
    }
}

internal val LocalSeekFeedback = staticCompositionLocalOf<SeekFeedback?> { null }

@Composable
internal fun BoxScope.SeekUndoButton(
    feedback: SeekFeedback?,
    visible: Boolean,
    onUndo: (Long) -> Unit,
) {
    val undo = feedback?.undo ?: return
    LaunchedEffect(undo) {
        delay(5_000L)
        if (feedback.undo === undo) feedback.undo = null
    }
    if (!visible) return
    ThemeText(
        "回到 ${undo.position.asClock()}",
        style = AppTypography.caption.strong,
        color = Color.White,
        modifier =
            Modifier
                .align(Alignment.CenterStart)
                .padding(start = 20.dp, top = 110.dp)
                .pressableTarget(AppShapes.pill, onClickLabel = "撤销跳转") {
                    if (feedback.undo === undo) {
                        feedback.undo = null
                        onUndo(undo.position)
                    }
                }.background(Color.Black.copy(alpha = 0.82f), AppShapes.pill)
                .padding(horizontal = 14.dp, vertical = 9.dp),
    )
}

/** Keep both endpoints visible, including a solitary A waiting for B. */
internal fun DrawScope.drawLoopRange(
    start: Long,
    end: Long?,
    duration: Long,
    reveal: Float,
) {
    if (duration <= 0) return
    val left = playbackProgressFraction(start, duration) * size.width
    val tick = 2.dp.toPx().coerceAtMost(size.width)

    fun marker(x: Float) {
        drawRect(Color.White, Offset((x - tick / 2).coerceIn(0f, size.width - tick), 0f), Size(tick, size.height))
    }
    if (end != null && end > start) {
        val width = (playbackProgressFraction(end, duration) * size.width - left) * reveal.coerceIn(0f, 1f)
        drawRect(Color(0xFF79ECD0), Offset(left, 0f), Size(width.coerceAtLeast(0f), size.height))
        marker(left + width)
    }
    marker(left)
}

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
