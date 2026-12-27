package com.yfuse.core.designsystem

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.ThemeIcon as Icon
import com.yfuse.core.designsystem.ThemeText as Text

/**
 * A selectable pill — a filter, a category, a preset. One click toggles it on or off.
 *
 * Consolidates five near-identical private implementations that had drifted apart (搜索的
 * TypeChip、媒体库的 GenreChip、下载页的 DownloadChip、剧集批处理的 PresetChip——此前只有
 * `heightIn(44.dp)`，未达到 48dp 的最小触控目标——以及日历的筛选 chip)。
 *
 * @param leadingIcon optional glyph before the label, tinted to match the label colour.
 * @param role what the chip is to a screen reader. [Role.Tab] — one of a set that switches a
 *   view — is the default; a filter that can be combined with others is a [Role.Checkbox] and
 *   is announced as checked or not rather than selected, and one choice of several that
 *   exclude each other is a [Role.RadioButton].
 */
@Composable
fun YfChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: ImageVector? = null,
    enabled: Boolean = true,
    onClickLabel: String? = null,
    role: Role = Role.Tab,
    horizontalAlignment: Alignment.Horizontal = Alignment.Start,
) {
    val palette = LocalPalette.current
    val selection = rememberGlassSelectionStyle()
    val ink = selectionColor(if (selected) selection.contentColor else palette.body)
    // The pill is about 34dp tall in a 48dp slot: the press and the focus ring follow the pill.
    val focusShape = remember { TouchTargetFocusShape(AppShapes.pill) }
    Row(
        modifier =
            modifier
                .pressable(
                    enabled = enabled,
                    haptic = HapticSignal.Select,
                    role = role,
                    focusShape = focusShape,
                    onClickLabel = onClickLabel,
                    onClick = onClick,
                ).semantics {
                    if (role == Role.Checkbox || role == Role.Switch) {
                        toggleableState = ToggleableState(selected)
                    } else {
                        this.selected = selected
                    }
                }.touchTarget(focus = focusShape)
                .then(
                    if (selected) {
                        Modifier.glassSelection(shape = AppShapes.pill, style = selection)
                    } else {
                        Modifier.glass(AppShapes.pill, palette.controlSurface, palette.controlBorder)
                    },
                ).alpha(if (enabled) 1f else DisabledAlpha.CONTENT)
                .padding(horizontal = Dimens.space.md, vertical = Dimens.space.sm),
        horizontalArrangement = Arrangement.spacedBy(Dimens.space.xs, horizontalAlignment),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leadingIcon != null) {
            Icon(leadingIcon, contentDescription = null, tint = ink, modifier = Modifier.size(14.dp))
        }
        Text(
            label,
            style = if (selected) AppTypography.body.strong else AppTypography.body.medium,
            color = ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
