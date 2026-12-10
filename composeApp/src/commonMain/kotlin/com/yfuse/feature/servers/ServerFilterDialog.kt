@file:OptIn(ExperimentalSharedTransitionApi::class)

package com.yfuse.feature.servers

import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.Dimens
import com.yfuse.core.designsystem.GlassDialog
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.OverlayOptionRow
import com.yfuse.core.model.SavedServer
import com.yfuse.core.model.ServerLayout
import com.yfuse.core.designsystem.ThemeText as Text

@Composable
internal fun ServerFilterDialog(
    servers: List<SavedServer>,
    filter: ServerListFilter,
    layout: ServerLayout,
    onLayout: (ServerLayout) -> Unit,
    onlineCount: Int,
    onSort: (ServerSortOrder) -> Unit,
    onAccount: (String?) -> Unit,
    onLatency: (ServerLatencyFilter) -> Unit,
    onDismiss: () -> Unit,
) {
    val accounts =
        remember(servers) {
            servers
                .map { it.userName }
                .filter(String::isNotBlank)
                .distinct()
                .sorted()
        }
    GlassDialog(
        growFromControl = true,
        onDismiss = onDismiss,
        alignment = Alignment.TopEnd,
        windowPadding =
            PaddingValues(
                start = 24.dp,
                top = 56.dp,
                end = Dimens.pageHorizontal,
                bottom = 24.dp,
            ),
        contentPadding = 10.dp,
        maxWidth = 236.dp,
        shape = com.yfuse.core.designsystem.AppShapes.sheet,
        anchorOrigin = TransformOrigin(1f, 0f),
    ) {
        val palette = LocalPalette.current
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("视图与筛选", style = AppTypography.caption.medium, color = palette.sub2)
            Text("$onlineCount/${servers.size} 在线", style = AppTypography.caption.regular, color = palette.sub2)
        }
        Spacer(Modifier.height(2.dp))
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            ServerLayout.entries.forEach { option ->
                OverlayOptionRow(
                    label = option.label,
                    selected = layout == option,
                    onClick = { onLayout(option) },
                )
            }
        }
        PopoverSectionLabel("排序方式")
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            ServerSortOrder.entries.forEach { value ->
                OverlayOptionRow(
                    label = value.label,
                    selected = value == filter.sort,
                    onClick = { onSort(value) },
                )
            }
        }
        PopoverSectionLabel("延迟体验")
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            ServerLatencyFilter.entries.forEach { value ->
                OverlayOptionRow(
                    label = value.label,
                    selected = value == filter.latency,
                    onClick = { onLatency(value) },
                )
            }
        }
        if (accounts.isNotEmpty()) {
            PopoverSectionLabel("账号")
            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                OverlayOptionRow(
                    label = "全部账号",
                    selected = filter.account == null,
                    onClick = { onAccount(null) },
                )
                accounts.forEach { account ->
                    OverlayOptionRow(
                        label = account,
                        selected = filter.account == account,
                        onClick = { onAccount(account) },
                    )
                }
            }
        }
    }
}

@Composable
private fun PopoverSectionLabel(text: String) {
    Text(
        text,
        style = AppTypography.caption.medium,
        color = LocalPalette.current.sub2,
        modifier = Modifier.padding(start = 10.dp, top = 10.dp, bottom = 4.dp),
    )
}
