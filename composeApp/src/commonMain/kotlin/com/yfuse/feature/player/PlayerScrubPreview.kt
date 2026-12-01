package com.yfuse.feature.player

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.MinTouchTarget
import com.yfuse.core.logging.AppLog
import com.yfuse.core.model.PlaybackChapter
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/**
 * The preview over the picture during a held seek, swipe, or step. [positionMs] is read here so
 * continuous gesture samples update this card without recomposing the chrome.
 */
@Composable
internal fun PictureScrubPreview(
    storyboard: TrickplayStoryboard?,
    positionMs: () -> Long?,
    stepSeek: StepSeekPreview?,
    chapters: List<PlaybackChapter>,
    modifier: Modifier = Modifier,
    overlayOpen: Boolean = false,
    gestureTrace: SeekPreviewTrace? = null,
    durationMs: Long = 0L,
) {
    val scrubPosition = positionMs()
    val position = scrubPosition ?: stepSeek?.positionMs ?: return
    val activeStep = stepSeek.takeIf { scrubPosition == null }
    if (overlayOpen || storyboard == null) {
        UnavailableSeekPreview(
            position,
            "picture",
            if (overlayOpen) "overlay_open" else "no_storyboard",
            activeStep,
            gestureTrace,
        )
        return
    }
    RailAnchoredPreview(position, durationMs, modifier) { placement ->
        TrickplayPreview(
            storyboard,
            position,
            modifier = placement,
            chapter = fileChapterNameAt(chapters, position),
            chapterLine = chapters.isNotEmpty(),
            stepSeek = activeStep,
            input = "picture",
            gestureTrace = gestureTrace,
        )
    }
}

@Composable
internal fun UnavailableSeekPreview(
    positionMs: Long,
    input: String,
    reason: String = "no_storyboard",
    step: StepSeekPreview? = null,
    gestureTrace: SeekPreviewTrace? = null,
) {
    val trace = step?.trace ?: gestureTrace ?: remember(input) { SeekPreviewTrace(input, positionMs) }
    DisposableEffect(trace) {
        onDispose { if (step == null && gestureTrace == null) trace.finish("interaction_ended") }
    }
    SideEffect { trace.blocked(positionMs, reason) }
}

// The track is centered in its touch target. Leave 8 dp between the card tip and the rail center.
internal val RailPreviewOffset = MinTouchTarget / 2 - 8.dp

@Composable
internal fun RailAnchoredPreview(
    positionMs: Long,
    durationMs: Long,
    modifier: Modifier = Modifier,
    content: @Composable (Modifier) -> Unit,
) {
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val trackWidth = constraints.maxWidth
        val fraction = playbackProgressFraction(positionMs, durationMs)
        content(
            Modifier.offset {
                val cardWidth = TrickplayPreviewWidth.roundToPx().coerceAtMost(trackWidth)
                val left = (trackWidth * fraction - cardWidth / 2f).roundToInt().coerceIn(0, trackWidth - cardWidth)
                IntOffset(left, RailPreviewOffset.roundToPx())
            },
        )
    }
}

/** Record the actual drawn rail once its window coordinates settle, including after rotation. */
@Composable
internal fun Modifier.traceSeekRail(): Modifier {
    var bounds by remember { mutableStateOf<Rect?>(null) }
    LaunchedEffect(bounds) {
        val rail = bounds ?: return@LaunchedEffect
        if (rail.isEmpty) return@LaunchedEffect
        delay(80L)
        AppLog.info(
            "player.seek_preview",
            "rail_layout",
            attributes =
                mapOf(
                    "leftPx" to rail.left.roundToInt().toString(),
                    "rightPx" to rail.right.roundToInt().toString(),
                    "centerYPx" to
                        rail.center.y
                            .roundToInt()
                            .toString(),
                ),
        )
    }
    return onGloballyPositioned { bounds = it.boundsInWindow() }
}
