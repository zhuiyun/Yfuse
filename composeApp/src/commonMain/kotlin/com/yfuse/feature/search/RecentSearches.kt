package com.yfuse.feature.search

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.AppIcons
import com.yfuse.core.designsystem.AppShapes
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.ConfirmDialog
import com.yfuse.core.designsystem.Dimens
import com.yfuse.core.designsystem.LocalAccentColors
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.glass
import com.yfuse.core.designsystem.glassControlHighlight
import com.yfuse.core.designsystem.pressable
import com.yfuse.core.designsystem.pressableTarget
import com.yfuse.core.designsystem.rememberTouchTargetFocus
import com.yfuse.core.designsystem.touchTarget
import com.yfuse.core.designsystem.ThemeIcon as Icon
import com.yfuse.core.designsystem.ThemeText as Text

/**
 * 搜索记录 chips, plus the suggestions shown before there is any history.
 *
 * Removing one term used to be a long-press with nothing on screen to suggest it. 编辑
 * turns the row into chips that each carry a ×, so the action is visible and still costs
 * the row no space while it is not being used. The long-press is kept for anyone who
 * already knows it.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun RecentSearches(
    title: String,
    terms: List<String>,
    canEdit: Boolean,
    onSelect: (String) -> Unit,
    onForget: (String) -> Unit,
    onClearAll: () -> Unit,
) {
    val palette = LocalPalette.current
    var editing by remember { mutableStateOf(false) }
    // 清空 sits one chip away from 编辑 and wipes every term at once, with no way back.
    var confirmClear by remember { mutableStateOf(false) }
    // History emptied while the row was in edit mode has nothing left to edit.
    LaunchedEffect(canEdit) { if (!canEdit) editing = false }
    Column(Modifier.padding(horizontal = Dimens.pageHorizontal)) {
        Row(
            Modifier.fillMaxWidth().padding(bottom = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, style = AppTypography.body.strong, color = palette.text)
            if (canEdit) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    HistoryAction(
                        label = if (editing) "完成" else "编辑",
                        accent = editing,
                        onClick = { editing = !editing },
                    )
                    HistoryAction(label = "清空", accent = false, onClick = { confirmClear = true })
                }
            }
        }
        if (confirmClear) {
            ConfirmDialog(
                title = "清空搜索记录？",
                message = "将删除全部 ${terms.size} 条搜索记录，删除后不能恢复。",
                confirmLabel = "确认清空",
                destructive = true,
                onConfirm = {
                    confirmClear = false
                    onClearAll()
                },
                onDismiss = { confirmClear = false },
            )
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            terms.forEach { term ->
                val actionFocus = rememberTouchTargetFocus(AppShapes.chip)
                Row(
                    Modifier
                        .pressable(
                            focusShape = actionFocus,
                            onClickLabel = if (editing) "删除搜索记录" else "搜索",
                            onLongClick = { if (canEdit) onForget(term) },
                            onLongClickLabel = if (canEdit) "删除搜索记录" else null,
                            onClick = { if (editing) onForget(term) else onSelect(term) },
                        ).touchTarget(focus = actionFocus)
                        .glass(AppShapes.chip, palette.card2)
                        .padding(horizontal = 13.dp, vertical = 7.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        term,
                        style = AppTypography.caption.medium,
                        color = palette.body,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (editing) {
                        Icon(
                            AppIcons.Close,
                            contentDescription = "删除「$term」",
                            tint = palette.sub2,
                            modifier = Modifier.size(10.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HistoryAction(
    label: String,
    accent: Boolean,
    onClick: () -> Unit,
) {
    val palette = LocalPalette.current
    val accentColors = LocalAccentColors.current
    Text(
        label,
        style = AppTypography.caption.strong,
        color = if (accent) accentColors.accent else palette.sub2,
        modifier =
            Modifier
                .pressableTarget(AppShapes.chip, onClick = onClick)
                .glass(
                    shape = AppShapes.chip,
                    fill = if (accent) accentColors.container else palette.card2,
                    border = if (accent) glassControlHighlight(accentColors, palette.isDark) else palette.border,
                ).padding(horizontal = 11.dp, vertical = 6.dp),
    )
}
