package com.yfuse.feature.search

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.AppShapes
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.Dimens
import com.yfuse.core.designsystem.LocalAccentColors
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.OrbProgress
import com.yfuse.core.designsystem.OrbProgressDefaults
import com.yfuse.core.designsystem.glass
import com.yfuse.core.designsystem.pressableTarget
import com.yfuse.core.designsystem.ThemeText as Text

@Composable
internal fun ServerLoadMore(
    group: ServerSearchGroup,
    showServer: Boolean,
    onLoadMore: () -> Unit,
) {
    if (group.canLoadMore || group.loadingMore || group.loadMoreError != null) {
        val palette = LocalPalette.current
        val accent = LocalAccentColors.current
        Row(
            Modifier
                .fillMaxWidth()
                .pressableTarget(
                    AppShapes.chip,
                    enabled = !group.loadingMore,
                    onClickLabel = if (group.loadMoreError == null) "加载更多结果" else "重试加载更多",
                    onClick = onLoadMore,
                ).glass(AppShapes.chip, palette.card2, palette.border)
                .padding(horizontal = Dimens.space.lg, vertical = 9.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (group.loadingMore) {
                OrbProgress(size = OrbProgressDefaults.Inline, contentDescription = null)
                Spacer(Modifier.width(Dimens.space.sm))
            }
            if (showServer) {
                Text(
                    group.serverName,
                    style = AppTypography.caption.medium,
                    color = palette.sub,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(end = Dimens.space.sm),
                )
            }
            Text(
                when {
                    group.loadingMore -> "正在加载更多…"
                    group.loadMoreError != null -> "加载失败，点击重试"
                    else -> "加载更多（还剩 ${(group.totalCount - group.nextStartIndex).coerceAtLeast(0)} 部）"
                },
                style = AppTypography.caption.strong,
                color = if (group.loadMoreError == null) accent.accent else palette.sub,
            )
        }
    }
}
