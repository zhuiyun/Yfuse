package com.yfuse.feature.player

import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.Composable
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
) {
    if (storyboard == null) return
    val scrubPosition = positionMs()
    val position = scrubPosition ?: stepSeek?.positionMs ?: return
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
        stepSeek = stepSeek.takeIf { scrubPosition == null },
    )
}

private val PictureScrubPreviewClearance = 32.dp
