package com.yfuse.feature.player

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.AppShapes
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.LocalAccessibilityOptions
import com.yfuse.core.designsystem.liquidGlass
import com.yfuse.core.designsystem.ThemeText as Text

/** The same target feeds the label and the pointer, including when the source has no storyboard. */
internal fun seekCardTarget(
    positionMs: Long,
    durationMs: Long,
): Long = positionMs.coerceIn(0L, durationMs.takeIf { it > 0L } ?: Long.MAX_VALUE)

@Composable
internal fun SeekPositionCard(
    positionMs: Long,
    durationMs: Long,
    chapter: String?,
    chapterLine: Boolean = !chapter.isNullOrBlank(),
    fine: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val time = formatTime(seekCardTarget(positionMs, durationMs))
    Column(
        modifier
            .fillMaxWidth()
            .liquidGlass(
                shape = AppShapes.control,
                fill = videoControlBody(LocalAccessibilityOptions.current.opaqueGlass),
                border = Color.White.copy(alpha = 0.32f),
                over = Color.Black,
                sheen = 0.55f,
            ).padding(horizontal = 9.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (chapterLine) {
            Text(
                chapter?.takeUnless { it.isBlank() } ?: " ",
                color = Color.White.copy(alpha = 0.86f),
                style = AppTypography.caption.medium,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        // A drag can cross hundreds of seconds per frame. Never queue digit animations here.
        Text(
            if (fine) "$time  ·  $SEEK_FINE_LABEL" else time,
            color = Color.White,
            style = AppTypography.body.strong.copy(fontFeatureSettings = "tnum"),
            maxLines = 1,
            softWrap = false,
        )
    }
}
