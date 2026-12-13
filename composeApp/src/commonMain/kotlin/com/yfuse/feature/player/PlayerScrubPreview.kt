package com.yfuse.feature.player

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.LocalAccessibilityOptions
import com.yfuse.core.designsystem.LocalMotionForeground
import com.yfuse.core.designsystem.MinTouchTarget
import com.yfuse.core.designsystem.Motion
import com.yfuse.core.designsystem.MotionAction
import com.yfuse.core.designsystem.TrackMotion
import com.yfuse.core.designsystem.calmMotion
import com.yfuse.core.logging.AppLog
import com.yfuse.core.model.PlaybackChapter
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/**
 * The preview over the picture during a swipe or step. [positionMs] is read here so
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
    TrackMotion(MotionAction.Seek, scrubPosition != null || stepSeek != null)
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
    val visible = position != null && !overlayOpen
    val retainedPosition = androidx.compose.runtime.remember { longArrayOf(0L) }
    val retainedStep = androidx.compose.runtime.remember { arrayOfNulls<StepSeekPreview>(1) }
    if (visible) {
        retainedPosition[0] = position
        retainedStep[0] = activeStep
    }
    val reduceMotion = LocalAccessibilityOptions.current.reduceMotion || calmMotion() || !LocalMotionForeground.current
    val enterMs = if (reduceMotion) 0 else com.yfuse.core.designsystem.Motion.QUICK
    val exitMs = if (reduceMotion) 0 else com.yfuse.core.designsystem.Motion.QUICK
    val reveal =
        androidx.compose.animation.core.animateFloatAsState(
            if (visible) 1f else 0f,
            Motion.tween(if (visible) enterMs else exitMs),
            label = "seek-preview-from-thumb",
        )
    androidx.compose.animation.AnimatedVisibility(
        visible = visible,
        enter =
            androidx.compose.animation.fadeIn(
                androidx.compose.animation.core
                    .tween(enterMs, easing = com.yfuse.core.designsystem.Motion.Curve),
            ),
        exit =
            androidx.compose.animation.fadeOut(
                androidx.compose.animation.core
                    .tween(exitMs, easing = com.yfuse.core.designsystem.Motion.Curve),
            ),
    ) {
        val board = storyboard
        val shownPosition = if (visible) position else retainedPosition[0]
        val shownStep = if (visible) activeStep else retainedStep[0]
        RailAnchoredPreview(shownPosition, durationMs, modifier) { placement ->
            if (board == null) {
                SeekPositionCard(
                    shownPosition,
                    durationMs,
                    fileChapterNameAt(chapters, shownPosition),
                    chapterLine = chapters.isNotEmpty(),
                    modifier = placement,
                )
                return@RailAnchoredPreview
            }
            TrickplayPreview(
                board,
                shownPosition,
                modifier =
                    placement.graphicsLayer {
                        val scale = 0.94f + 0.06f * reveal.value
                        scaleX = scale
                        scaleY = scale
                        transformOrigin =
                            androidx.compose.ui.graphics
                                .TransformOrigin(0.5f, 1f)
                    },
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
        content(Modifier.previewAnchor(trackWidth, TrickplayPreviewWidth, fraction))
    }
}

/** The card stops short of the edge. Its pointer keeps following the logical rail position. */
internal fun Modifier.previewAnchor(
    track: Int,
    width: Dp,
    fraction: Float,
): Modifier =
    offset {
        val anchor = previewPlacement(track, width.roundToPx(), fraction, 6.dp.roundToPx())
        IntOffset(anchor.left, RailPreviewOffset.roundToPx())
    }.widthIn(max = width).drawWithContent {
        drawContent()
        val anchor = previewPlacement(track, size.width.roundToInt(), fraction, 6.dp.roundToPx())
        val tip = if (layoutDirection == LayoutDirection.Rtl) size.width - anchor.tip else anchor.tip
        val half = 5.dp.toPx().coerceAtMost(size.width / 2f)
        val base = tip.coerceIn(half, size.width - half)
        val y = size.height
        val pointer =
            Path().apply {
                moveTo(base - half, y - 1f)
                lineTo(tip, y + 5.dp.toPx())
                lineTo(base + half, y - 1f)
                close()
            }
        drawPath(pointer, Color.White.copy(alpha = 0.85f))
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

/** Crossfade only the first exact frame of the gesture. Subsequent targets render immediately. */
@Composable
internal fun ScrubPreviewPicture(
    sample: ScrubPreviewImage?,
    time: String,
) {
    val reduced = LocalAccessibilityOptions.current.reduceMotion
    val firstReveal = remember { Animatable(0.2f) }
    var revealStarted by remember { mutableStateOf(false) }
    var revealed by remember { mutableStateOf(false) }
    val firstExact = sample?.exact == true
    SideEffect {
        if (firstExact) revealStarted = true
    }
    LaunchedEffect(revealStarted, reduced) {
        if (!revealStarted || revealed) return@LaunchedEffect
        if (!reduced) firstReveal.animateTo(1f, Motion.tween(SCRUB_FIRST_FRAME_FADE_MS))
        revealed = true
    }
    if (sample == null) return
    Image(
        sample.bitmap,
        "$time 预览",
        Modifier.fillMaxSize().graphicsLayer {
            alpha = if (firstExact && !revealed && !reduced) firstReveal.value else 1f
        },
        contentScale = ContentScale.Crop,
    )
}

private const val SCRUB_FIRST_FRAME_FADE_MS = 100
