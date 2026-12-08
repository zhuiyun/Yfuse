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
    val position = scrubPosition ?: stepSeek?.positionMs
    val activeStep = stepSeek.takeIf { scrubPosition == null }
    if (position != null && (overlayOpen || storyboard == null)) {
        UnavailableSeekPreview(
            position,
            "picture",
            if (overlayOpen) "overlay_open" else "no_storyboard",
            activeStep,
            gestureTrace,
        )
    }
    val visible = position != null && !overlayOpen && storyboard != null
    val retainedPosition = androidx.compose.runtime.remember { longArrayOf(0L) }
    val retainedStep = androidx.compose.runtime.remember { arrayOfNulls<StepSeekPreview>(1) }
    if (visible && position != null) {
        retainedPosition[0] = position
        retainedStep[0] = activeStep
    }
    val reduceMotion = com.yfuse.core.designsystem.LocalAccessibilityOptions.current.reduceMotion
    val enterMs = if (reduceMotion) 0 else com.yfuse.core.designsystem.Motion.QUICK
    val exitMs = if (reduceMotion) 0 else com.yfuse.core.designsystem.Motion.QUICK
    androidx.compose.animation.AnimatedVisibility(
        visible = visible,
        enter =
            androidx.compose.animation.fadeIn(
                androidx.compose.animation.core
                    .tween(enterMs, easing = com.yfuse.core.designsystem.Motion.Curve),
            ) +
                androidx.compose.animation.scaleIn(
                    androidx.compose.animation.core
                        .tween(enterMs, easing = com.yfuse.core.designsystem.Motion.Curve),
                    initialScale = 0.94f,
                ),
        exit =
            androidx.compose.animation.fadeOut(
                androidx.compose.animation.core
                    .tween(exitMs, easing = com.yfuse.core.designsystem.Motion.Curve),
            ) +
                androidx.compose.animation.scaleOut(
                    androidx.compose.animation.core
                        .tween(exitMs, easing = com.yfuse.core.designsystem.Motion.Curve),
                    targetScale = 0.96f,
                ),
    ) {
        val board = storyboard ?: return@AnimatedVisibility
        val shownPosition = if (visible && position != null) position else retainedPosition[0]
        val shownStep = if (visible) activeStep else retainedStep[0]
        RailAnchoredPreview(shownPosition, durationMs, modifier) { placement ->
            TrickplayPreview(
                board,
                shownPosition,
                modifier = placement,
                chapter = fileChapterNameAt(chapters, shownPosition),
                chapterLine = chapters.isNotEmpty(),
                stepSeek = shownStep,
                input = "picture",
                gestureTrace = gestureTrace,
            )
        }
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
