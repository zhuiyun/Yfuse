package com.yfuse.core.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import com.yfuse.core.designsystem.ThemeIcon as Icon
import com.yfuse.core.designsystem.ThemeText as Text

/** A large aspect mismatch would crop away most of the subject or the printed title. */
private const val NARROW_ARTWORK_FIT_FACTOR = 1.15f

internal fun fitsNarrowArtwork(
    imageAspect: Float,
    frameAspect: Float,
): Boolean {
    if (imageAspect <= 0f || frameAspect <= 0f) return false
    return if (imageAspect < 1f) {
        imageAspect * NARROW_ARTWORK_FIT_FACTOR < frameAspect
    } else {
        frameAspect < 1f && imageAspect > frameAspect * NARROW_ARTWORK_FIT_FACTOR
    }
}

/**
 * The soft fill behind a fitted picture is the picture itself decoded this small and stretched:
 * the filtering blurs it for free, where a blur effect per tile would cost every frame of a
 * scrolling grid.
 */
internal const val SOFT_FILL_PX = 24
internal val SoftFillScrim = Color.Black.copy(alpha = 0.28f)

/** How much denser the placeholder is at the foot of a tile than at its head. */
private const val PLACEHOLDER_FALL = 1.35f

@Composable
internal fun posterPlaceholderBrush(): Brush {
    val placeholder = skeletonFill()
    return remember(placeholder) {
        Brush.verticalGradient(
            listOf(placeholder, placeholder.copy(alpha = (placeholder.alpha * PLACEHOLDER_FALL).coerceAtMost(1f))),
        )
    }
}

@Composable
internal fun BoxScope.FailedImagePlaceholder(description: String?) {
    val palette = LocalPalette.current
    Box(
        Modifier
            .fillMaxSize()
            .background(palette.card2.copy(alpha = 0.42f))
            .then(
                if (description == null) {
                    Modifier
                } else {
                    Modifier.semantics {
                        contentDescription = "$description，图片无法加载"
                    }
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = imageFallbackMonogram(description),
            style = AppTypography.section.strong,
            color = palette.hint,
            modifier = Modifier.clearAndSetSemantics { },
        )
    }
}

internal fun imageFallbackMonogram(description: String?): String =
    description
        ?.trim()
        ?.firstOrNull()
        ?.uppercaseChar()
        ?.toString() ?: "—"

/** Stable one-decimal score label; invalid and absent ratings do not reserve badge space. */
internal fun mediaRatingLabel(rating: Double?): String? {
    val value = rating?.takeIf { it.isFinite() && it > 0.0 } ?: return null
    return ((value.coerceAtMost(10.0) * 10.0).roundToInt() / 10.0).toString()
}

@Composable
internal fun BoxScope.PosterOverlay(
    badgeConfig: PosterBadgeConfig,
    rating: Double?,
    played: Boolean,
    unplayedCount: Int?,
) {
    if (badgeConfig.showRating) {
        mediaRatingLabel(rating)?.let { label ->
            Row(
                Modifier
                    .align(Alignment.TopStart)
                    .padding(vertical = 10.dp)
                    // Preserve the usual inset when it fits. Dense tiles give that space
                    // back to the score before any text is clipped or its font is reduced.
                    .layout { measurable, constraints ->
                        val placeable = measurable.measure(constraints.copy(minWidth = 0))
                        val inset =
                            minOf(
                                9.dp.roundToPx(),
                                (constraints.maxWidth - placeable.width).coerceAtLeast(0) / 2,
                            )
                        layout(placeable.width + inset * 2, placeable.height) {
                            placeable.placeRelative(inset, 0)
                        }
                    }.clip(AppShapes.pill)
                    .background(Color(0xFF0A0E16).copy(alpha = 0.62f))
                    .padding(vertical = 2.dp)
                    .semantics { this.contentDescription = "评分 $label，满分 10" },
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(12.dp)) {
                    Icon(
                        AppIcons.StarFilled,
                        contentDescription = null,
                        tint = Color.Black.copy(alpha = 0.85f),
                        modifier = Modifier.size(12.dp).graphicsLayer { translationY = 0.5.dp.toPx() },
                    )
                    Icon(AppIcons.StarFilled, null, tint = Color.White, modifier = Modifier.size(12.dp))
                }
                Text(
                    label,
                    style =
                        AppTypography.caption.strong.copy(
                            shadow = Shadow(Color.Black.copy(alpha = 0.94f), Offset(0f, 1f), 6f),
                        ),
                    color = Color.White,
                    maxLines = 1,
                )
            }
        }
    }

    if (badgeConfig.showWatched && (played || (unplayedCount ?: 0) > 0)) {
        PosterWatchedBadge(
            played = played,
            unplayedCount = unplayedCount,
            modifier = Modifier.align(Alignment.TopEnd).padding(top = 8.dp, end = 8.dp),
        )
    }
}
