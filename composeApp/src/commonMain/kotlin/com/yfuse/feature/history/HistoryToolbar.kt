package com.yfuse.feature.history

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.AppIcons
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.Dimens
import com.yfuse.core.designsystem.GlassSegmentedPill
import com.yfuse.core.designsystem.GlassToolbarIconButton
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.MinTouchTarget
import com.yfuse.core.designsystem.drawGlassSelection
import com.yfuse.core.designsystem.rememberGlassSelectionStyle

/** SettingsPage supplies the single glass surface for all three keys. */
@Composable
internal fun HistoryToolbarActions(
    searching: Boolean,
    grid: Boolean,
    managing: Boolean,
    onSearch: () -> Unit,
    onSwitchView: () -> Unit,
    onManage: () -> Unit,
) {
    HistoryToolbarKey(
        icon = if (searching) AppIcons.Close else AppIcons.Search,
        label = if (searching) "收起搜索" else "搜索观看记录",
        state = if (searching) "搜索已展开" else "搜索已收起",
        active = searching,
        onClick = onSearch,
    )
    HistoryToolbarKey(
        icon = if (grid) AppIcons.EpisodeList else AppIcons.Grid,
        label = if (grid) "切换为沉浸列表" else "切换为宫格视图",
        state = if (grid) "宫格视图" else "沉浸列表",
        active = false,
        onClick = onSwitchView,
    )
    HistoryToolbarKey(
        icon = if (managing) AppIcons.Check else AppIcons.Edit,
        label = if (managing) "完成管理" else "管理或删除播放记录",
        state = if (managing) "管理中" else "浏览中",
        active = managing,
        onClick = onManage,
    )
}

@Composable
private fun HistoryToolbarKey(
    icon: ImageVector,
    label: String,
    state: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    val selection = rememberGlassSelectionStyle()
    GlassToolbarIconButton(
        icon = icon,
        contentDescription = label,
        onClick = onClick,
        tint = if (active) selection.contentColor else LocalPalette.current.text,
        modifier =
            Modifier
                .semantics { stateDescription = state }
                .drawBehind {
                    if (active) {
                        inset(Dimens.space.xs.toPx()) { drawGlassSelection(size, CircleShape, selection) }
                    }
                },
    )
}

internal enum class HistoryFilter(
    val label: String,
) {
    All("全部"),
    InProgress("未看完"),
    Movie("电影"),
    Series("剧集"),
}

private val historyFilterLabels = HistoryFilter.entries.map { it.label }

@Composable
internal fun HistoryFilterBar(
    filter: HistoryFilter,
    onFilterChange: (HistoryFilter) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = Dimens.pageHorizontal)) {
        val measurer = rememberTextMeasurer()
        val labelWidth =
            historyFilterLabels.maxOf {
                measurer
                    .measure(
                        it,
                        style = AppTypography.caption.strong,
                    ).size.width
            }
        // Allow for the segmented control's label padding, two end insets and three gaps.
        val cellWidth = maxOf(MinTouchTarget, with(LocalDensity.current) { labelWidth.toDp() } + 24.dp)
        val width = maxOf(maxWidth, cellWidth * historyFilterLabels.size + 12.dp)
        GlassSegmentedPill(
            options = historyFilterLabels,
            selectedIndex = filter.ordinal,
            onSelect = { onFilterChange(HistoryFilter.entries[it]) },
            modifier = Modifier.horizontalScroll(rememberScrollState()).width(width),
        )
    }
}
