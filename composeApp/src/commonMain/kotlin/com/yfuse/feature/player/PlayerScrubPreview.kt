package com.yfuse.feature.player

import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.yfuse.core.model.PlaybackChapter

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
    TrickplayPreview(
        storyboard,
        position,
        modifier =
            modifier.offset(
                y =
                    -(
                        trickplayPreviewHeight(storyboard, chapters.isNotEmpty()) / 2 +
                            PictureScrubPreviewClearance
                    ),
            ),
        chapter = fileChapterNameAt(chapters, position),
        chapterLine = chapters.isNotEmpty(),
        stepSeek = activeStep,
        input = "picture",
        gestureTrace = gestureTrace,
    )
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

private val PictureScrubPreviewClearance = 32.dp
