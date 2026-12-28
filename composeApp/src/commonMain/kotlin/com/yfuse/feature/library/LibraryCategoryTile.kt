package com.yfuse.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.AppShapes
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.pressable
import com.yfuse.core.designsystem.scrim
import com.yfuse.core.designsystem.ThemeIcon as Icon
import com.yfuse.core.designsystem.ThemeText as Text

@Composable
internal fun libraryRetryLabel(): String = if (LocalDensity.current.fontScale >= 1.2f) "点击重试" else "加载失败，点击重试"

/** Same library shortcut on phones and desktops. Artwork loading stays with the platform. */
@Composable
internal fun LibraryCategoryTile(
    title: String,
    countLabel: String?,
    fallbackIcon: ImageVector?,
    onClick: () -> Unit,
    cover: (@Composable () -> Unit)? = null,
) {
    val palette = LocalPalette.current
    Box(
        Modifier
            .width(162.dp)
            .height(96.dp)
            .pressable(onClick = onClick)
            .clip(AppShapes.thumb)
            .background(
                if (cover == null && fallbackIcon != null) {
                    // A guaranteed-dark plate in both themes, for the white glyph below —
                    // `palette.card2` alone would wash out under 浅色 mode.
                    palette.reducedFill.control
                } else {
                    palette.card2
                },
            ),
    ) {
        if (cover != null) {
            cover()
        } else if (fallbackIcon != null) {
            Icon(
                imageVector = fallbackIcon,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.48f),
                modifier = Modifier.align(Alignment.Center).size(27.dp),
            )
        }
        Box(
            Modifier.fillMaxSize().background(
                // Titles and counts sit at opposite edges of potentially white artwork.
                scrim(
                    0f to Color.Black.copy(alpha = 0.76f),
                    0.26f to Color.Black.copy(alpha = 0.58f),
                    0.52f to Color.Transparent,
                    0.78f to Color.Black.copy(alpha = if (countLabel == null) 0f else 0.58f),
                    1f to Color.Black.copy(alpha = if (countLabel == null) 0f else 0.70f),
                ),
            ),
        )
        Text(
            title,
            style = AppTypography.body.strong,
            color = Color.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier =
                Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 12.dp, bottom = 10.dp, end = 12.dp),
        )
        if (countLabel != null) {
            Text(
                countLabel,
                style = AppTypography.caption.strong.copy(fontFeatureSettings = "tnum"),
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.align(Alignment.TopEnd).padding(end = 12.dp, top = 10.dp),
            )
        }
    }
}
