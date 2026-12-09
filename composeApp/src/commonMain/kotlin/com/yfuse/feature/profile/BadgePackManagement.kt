package com.yfuse.feature.profile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.yfuse.core.designsystem.Dimens
import com.yfuse.core.designsystem.OverlayButton
import com.yfuse.core.designsystem.OverlayButtonTone
import com.yfuse.core.designsystem.OverlayOptionRow
import com.yfuse.core.designsystem.SettingsDivider
import com.yfuse.core.designsystem.SwitchRow
import com.yfuse.core.model.BadgePackSummary
import com.yfuse.core.model.ImportedBadgePack

@Composable
internal fun BadgePackOptionItem(
    summary: BadgePackSummary,
    selected: Boolean,
    onSelect: () -> Unit,
) {
    val sourceKind = if (summary.sourceUrl != null) "远程链接" else "本地 JSON"
    val disabledNote =
        if (summary.disabledGroupIds.isNotEmpty()) {
            " · 已隐藏 ${summary.disabledGroupIds.size} 组"
        } else {
            ""
        }
    OverlayOptionRow(
        label = summary.name,
        selected = selected,
        description = "${summary.groupCount} 分组 · ${summary.filterCount} 条规则 · $sourceKind$disabledNote",
        onClick = onSelect,
    )
}

@Composable
internal fun ActivePackActionBar(
    pack: ImportedBadgePack,
    showGroups: Boolean,
    busy: Boolean,
    onToggleGroups: () -> Unit,
    onRefresh: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Dimens.space.xs),
    ) {
        if (pack.document.groups.isNotEmpty()) {
            OverlayButton(
                label = if (showGroups) "收起分组" else "分组 (${pack.document.groups.size})",
                onClick = onToggleGroups,
                modifier = Modifier.weight(1f),
                tone = OverlayButtonTone.Plain,
                enabled = !busy,
            )
        }
        if (pack.sourceUrl != null) {
            OverlayButton(
                label = "刷新",
                onClick = onRefresh,
                modifier = Modifier.weight(1f),
                tone = OverlayButtonTone.Plain,
                enabled = !busy,
                loading = busy,
            )
        }
        OverlayButton(
            label = "删除",
            onClick = onDelete,
            modifier = Modifier.weight(1f),
            tone = OverlayButtonTone.Destructive,
            enabled = !busy,
        )
    }
}

@Composable
internal fun BadgeGroupToggleList(
    pack: ImportedBadgePack,
    onToggle: (groupId: String, enabled: Boolean) -> Unit,
) {
    val filterCounts =
        remember(pack.id, pack.document.filters) {
            pack.document.filters
                .groupingBy { it.groupId }
                .eachCount()
        }
    Column(modifier = Modifier.fillMaxWidth()) {
        pack.document.groups.forEachIndexed { index, group ->
            if (index > 0) SettingsDivider()
            val count = filterCounts[group.id] ?: 0
            SwitchRow(
                title = group.name.ifBlank { group.id },
                checked = pack.isGroupEnabled(group.id),
                embedded = true,
                description = "$count 条规则",
                onChange = { enabled -> onToggle(group.id, enabled) },
            )
        }
    }
}
