package com.yfuse.core.designsystem

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Continuous liquid-glass capsule grouping 2+ related toolbar icon actions (e.g. cast + more,
 * search + filter, video tools) into one unified rim instead of fragmented circles.
 */
@Composable
fun GlassActionCluster(
    modifier: Modifier = Modifier,
    onArtwork: Boolean = false,
    horizontalPadding: Dp = 4.dp,
    spacing: Dp = 2.dp,
    content: @Composable RowScope.() -> Unit,
) {
    val palette = LocalPalette.current
    Row(
        modifier =
            modifier
                .shadow(GlassLift.control, CircleShape)
                .glassControlSurface(
                    role = if (onArtwork) GlassSurfaceRole.Clear else GlassSurfaceRole.Regular,
                    shape = CircleShape,
                    darkSurface = onArtwork || palette.isDark,
                ).padding(horizontal = horizontalPadding, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(spacing),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}
