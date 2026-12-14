package com.yfuse.feature.history

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.AppIcons
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.Dimens
import com.yfuse.core.designsystem.GlassActionPill
import com.yfuse.core.designsystem.HapticSignal

/** Both shortcuts use the same button and remain readable with large system fonts. */
@Composable
internal fun WatchingEntrySection(
    onOpenDiscovery: () -> Unit,
    onOpenCalendar: () -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = Dimens.pageHorizontal)) {
        val label = rememberTextMeasurer().measure("追剧日历", style = AppTypography.body.strong)
        val buttonWidth =
            with(LocalDensity.current) { label.size.width.toDp() } + 15.dp + Dimens.space.sm + Dimens.space.lg * 2
        val gap = Dimens.space.sm

        @Composable
        fun Entries(modifier: Modifier) {
            WatchingEntry(title = "发现", icon = AppIcons.Star, onClick = onOpenDiscovery, modifier = modifier)
            WatchingEntry(title = "追剧日历", icon = AppIcons.WatchCalendar, onClick = onOpenCalendar, modifier = modifier)
        }

        if (buttonWidth * 2 + gap > maxWidth) {
            Column(verticalArrangement = Arrangement.spacedBy(gap)) { Entries(Modifier.fillMaxWidth()) }
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                Entries(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun WatchingEntry(
    title: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier,
) {
    GlassActionPill(
        label = title,
        icon = icon,
        onClick = onClick,
        haptic = HapticSignal.Select,
        modifier = modifier,
    )
}
