package com.yfuse.core.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yfuse.core.designsystem.ThemeIcon as Icon
import com.yfuse.core.designsystem.ThemeText as Text

/**
 * Visibility configuration for corner badges drawn over [Poster] artwork.
 */
@Immutable
data class PosterBadgeConfig(
    val showRating: Boolean = true,
    val showWatched: Boolean = true,
)

/** Global poster badge preferences provided near the app root. */
val LocalPosterBadgeConfig = compositionLocalOf { PosterBadgeConfig() }

/**
 * Corner watch-status badge shared by poster tiles and episode cards.
 *
 * - When [unplayedCount] > 0 (e.g. a series or collection with remaining episodes), renders a
 *   compact capsule showing the unwatched count.
 * - Otherwise, when [played] is true, renders a circular checkmark.
 * - Renders nothing when neither condition applies.
 */
@Composable
fun PosterWatchedBadge(
    played: Boolean,
    unplayedCount: Int?,
    modifier: Modifier = Modifier,
) {
    val remaining = unplayedCount?.takeIf { it > 0 }
    when {
        remaining != null -> {
            val accent = LocalAccentColors.current
            val label = if (remaining > 999) "999+" else remaining.toString()
            Box(
                modifier =
                    modifier
                        .defaultMinSize(minWidth = 20.dp, minHeight = 20.dp)
                        .clip(AppShapes.pill)
                        .background(accent.accent.copy(alpha = 0.92f))
                        .border(Dimens.hairline, Color.White.copy(alpha = 0.24f), AppShapes.pill)
                        .padding(horizontal = 6.dp, vertical = 1.dp)
                        .clearAndSetSemantics { contentDescription = "未看 $remaining 集" },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    style =
                        AppTypography.caption.strong.copy(
                            fontSize = 10.5.sp,
                            lineHeight = 13.sp,
                        ),
                    color = accent.onAccent,
                    maxLines = 1,
                )
            }
        }

        played -> {
            Box(
                modifier =
                    modifier
                        .size(20.dp)
                        .clip(AppShapes.pill)
                        .background(Semantic.Success.copy(alpha = 0.92f))
                        .border(Dimens.hairline, Color.White.copy(alpha = 0.24f), AppShapes.pill)
                        .clearAndSetSemantics { contentDescription = "已看完" },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    AppIcons.Check,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(11.dp),
                )
            }
        }
    }
}
