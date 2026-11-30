package com.yfuse.core.designsystem

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.ThemeIcon as Icon
import com.yfuse.core.designsystem.ThemeText as Text

/**
 * Shared floating Liquid Glass toolbar aligned with `liquid-glass-compose`'s `GlassToolbar`:
 * groups related icon buttons into a single refracting capsule (1 GPU surface per cluster instead
 * of stacking glass-on-glass).
 */
@Composable
fun GlassToolbarCluster(
    modifier: Modifier = Modifier,
    backdrop: BackdropState? = null,
    darkSurface: Boolean = LocalPalette.current.isDark,
    clear: Boolean = false,
    shape: Shape = AppShapes.pill,
    content: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier
            .heightIn(min = 44.dp)
            .shadow(GlassLift.control, shape)
            .glassControlSurface(
                role = if (clear) GlassSurfaceRole.Clear else GlassSurfaceRole.Regular,
                shape = shape,
                backdrop = backdrop,
                darkSurface = darkSurface,
            ).padding(horizontal = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

/**
 * Borderless icon button designed to live inside a [GlassToolbarCluster] without glass-on-glass
 * stacking, with elastic press & touch glow feedback.
 */
@Composable
fun GlassToolbarIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = LocalPalette.current.text,
    enabled: Boolean = true,
    iconSize: Dp = 20.dp,
) {
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier
            .size(MinTouchTarget)
            .clip(CircleShape)
            .liquidGlassInteractive(CircleShape, interactionSource, enabled = enabled)
            .pressable(
                enabled = enabled,
                pressedScale = 1f,
                role = Role.Button,
                focusShape = CircleShape,
                onClickLabel = contentDescription,
                interactionSource = interactionSource,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            contentDescription = contentDescription,
            tint = if (enabled) tint else tint.copy(alpha = 0.42f),
            modifier = Modifier.size(iconSize),
        )
    }
}

/**
 * Floating Liquid Glass segmented control with a sliding optical lens indicator (`GlassTabBar`
 * label-only pattern). Suitable for Calendar, History view switch, and floating filter bars.
 */
@Composable
fun GlassSegmentedPill(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    backdrop: BackdropState? = null,
) {
    val palette = LocalPalette.current
    val selection = rememberGlassSelectionStyle()
    val inset = 3.dp
    val indicator =
        rememberSegmentIndicator(
            selectedIndex = selectedIndex,
            fill = Color.Transparent,
            shape = AppShapes.pill,
            selectionStyle = selection,
        )
    Row(
        modifier
            .selectableGroup()
            .shadow(GlassLift.control, AppShapes.pill)
            .glassControlSurface(
                role = GlassSurfaceRole.Regular,
                shape = AppShapes.pill,
                backdrop = backdrop,
            ).padding(inset)
            .then(indicator.container),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        options.forEachIndexed { index, label ->
            val active = index == selectedIndex
            Box(
                Modifier
                    .weight(1f)
                    .heightIn(min = MinTouchTarget)
                    .then(indicator.item(index))
                    .pressable(
                        pressedScale = 0.97f,
                        haptic = HapticSignal.Select,
                        role = Role.Tab,
                        focusShape = AppShapes.pill,
                        onClickLabel = label,
                        onClick = { onSelect(index) },
                    ).semantics { selected = active }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    style = if (active) AppTypography.caption.strong else AppTypography.caption.medium,
                    color = selectionColor(if (active) selection.contentColor else palette.sub2),
                    maxLines = 1,
                    textAlign = TextAlign.Center,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
