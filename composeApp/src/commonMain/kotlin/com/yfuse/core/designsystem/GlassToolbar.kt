package com.yfuse.core.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.ThemeIcon as Icon
import com.yfuse.core.designsystem.ThemeText as Text

/**
 * Slim floating Liquid Glass toolbar for secondary page actions: groups related icon buttons into
 * a capsule with independently sized touch targets and a restrained shadow.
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
    val palette = LocalPalette.current
    val borderColor = palette.text.copy(alpha = if (darkSurface) 0.14f else 0.08f)
    Row(
        modifier
            .shadow(GlassLift.toolbar, shape)
            .glassControlSurface(
                role = if (clear) GlassSurfaceRole.Clear else GlassSurfaceRole.Regular,
                shape = shape,
                backdrop = backdrop,
                darkSurface = darkSurface,
            ).border(Dimens.hairline, borderColor, shape)
            // A capsule that must be exactly MinTouchTarget tall, holding MinTouchTarget children,
            // has no room for a vertical inset: 48 + 2×2 was 52dp, 4dp taller than the
            // PrimaryToolbarPill beside it, so the two controls in one header row never lined up
            // top or bottom. The children are borderless circles that paint nothing at rest, so
            // the capsule rim can sit flush on them; the horizontal inset stays for the glass.
            .padding(horizontal = Dimens.space.xs)
            .heightIn(min = MinTouchTarget),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

/**
 * Compact accent-highlighted primary action pill paired beside a secondary [GlassToolbarCluster]
 * (Option A hierarchy: primary CTA stands out cleanly while secondary icons stay light and quiet).
 */
@Composable
fun PrimaryToolbarPill(
    icon: ImageVector,
    label: String,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val accent = LocalAccentColors.current
    val fill = if (enabled) accent.accent else accent.accent.copy(alpha = DisabledAlpha.SOLID)
    val contentTint = if (enabled) accent.onAccent else accent.onAccent.copy(alpha = 0.72f)
    Row(
        modifier =
            modifier
                .heightIn(min = MinTouchTarget)
                .then(if (enabled) Modifier.shadow(GlassLift.control, AppShapes.pill) else Modifier)
                .clip(AppShapes.pill)
                .background(fill)
                .pressable(
                    enabled = enabled,
                    haptic = HapticSignal.Select,
                    role = Role.Button,
                    focusShape = AppShapes.pill,
                    onClickLabel = contentDescription,
                    onClick = onClick,
                ).padding(horizontal = Dimens.space.md, vertical = Dimens.space.sm),
        horizontalArrangement = Arrangement.spacedBy(Dimens.space.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = contentTint,
            modifier = Modifier.size(15.dp),
        )
        Text(
            label,
            style = AppTypography.caption.strong,
            color = contentTint,
            maxLines = 1,
        )
    }
}

/**
 * A glass capsule that carries one action's label — the "action pill" the detail page, the
 * handoff banner and the playback error surface each used to write for themselves.
 *
 * The three private copies disagreed on the details that matter: one used `CircleShape` with no
 * lift, another `AppShapes.pill` (the same circle) with a different type role, and a third
 * capped the label at caption size while the first let it run to body. They now share one
 * definition; [prominent] picks the accent treatment and [icon] is optional.
 */
@Composable
fun GlassActionPill(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    prominent: Boolean = false,
    enabled: Boolean = true,
    haptic: HapticSignal? = null,
    compact: Boolean = false,
) {
    val palette = LocalPalette.current
    val accent = LocalAccentColors.current
    val fill = if (prominent) accent.container else palette.card2
    val border = if (prominent) glassControlHighlight(accent, palette.isDark) else palette.border
    val ink = if (prominent) accent.accent else palette.text
    Row(
        modifier
            .heightIn(min = if (compact) 38.dp else MinTouchTarget)
            .pressableTarget(
                AppShapes.pill,
                enabled = enabled,
                haptic = haptic,
                onClickLabel = label,
                onClick = onClick,
            ).liquidGlass(
                shape = AppShapes.pill,
                fill = fill,
                border = border,
                over = palette.background,
                sheen = if (prominent) 0.45f else 0.32f,
            ).padding(
                horizontal = if (compact) Dimens.space.md else Dimens.space.lg,
                vertical = if (compact) Dimens.space.sm else 10.dp,
            ).graphicsLayer { alpha = if (enabled) 1f else DisabledAlpha.SOLID },
        horizontalArrangement = Arrangement.spacedBy(Dimens.space.sm, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(15.dp))
        }
        Text(
            label,
            style = if (compact) AppTypography.caption.strong else AppTypography.body.strong,
            color = ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Icon button for the toolbar, with elastic press & touch glow feedback.
 *
 * Borderless by default, because inside a [GlassToolbarCluster] the capsule already supplies the
 * surface and a second one would stack glass on glass. Pass [standalone] where the button sits
 * outside a cluster — a list row, a card corner — and it paints its own glass disc, so the
 * control keeps a visible edge instead of floating as a bare glyph over the row.
 *
 * [loading] swaps the glyph for the busy orb, and [badge] draws a count on the corner. Both exist
 * because the states they carry used to be signalled by tint alone, which a 3dp mark in a 48dp
 * slot cannot do.
 *
 * [backdrop] is the page's sampled backdrop, for a [standalone] key that sits over artwork. A
 * [GlassToolbarCluster] takes it for the capsule; a lone key outside one has to be told.
 */
@Composable
fun GlassToolbarIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = LocalPalette.current.text,
    enabled: Boolean = true,
    iconSize: Dp = Dimens.iconToolbar,
    standalone: Boolean = false,
    backdrop: BackdropState? = null,
    loading: Boolean = false,
    loadingColor: Color = LocalAccentColors.current.accent,
    badge: Int = 0,
) {
    val palette = LocalPalette.current
    val accent = LocalAccentColors.current
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier
            .size(MinTouchTarget)
            .clip(CircleShape)
            .then(
                if (standalone) {
                    Modifier.glassControlSurface(
                        role = GlassSurfaceRole.Regular,
                        shape = CircleShape,
                        backdrop = backdrop,
                        darkSurface = palette.isDark,
                    )
                } else {
                    Modifier
                },
            ).liquidGlassInteractive(CircleShape, interactionSource, enabled = enabled)
            .pressable(
                enabled = enabled,
                pressedScale = 1f,
                role = Role.Button,
                focusShape = CircleShape,
                onClickLabel = contentDescription,
                interactionSource = interactionSource,
                onClick = onClick,
            ).semantics { if (loading) stateDescription = "正在刷新" },
        contentAlignment = Alignment.Center,
    ) {
        InlineLoadingContent(loading = loading, slotSize = iconSize, color = loadingColor) {
            Icon(
                icon,
                contentDescription = contentDescription,
                tint = if (enabled) tint else tint.copy(alpha = 0.42f),
                modifier = Modifier.size(iconSize),
            )
        }
        if (badge > 0) {
            ToolbarCountBadge(badge, Modifier.align(Alignment.TopEnd))
        }
    }
}

/**
 * The count on a toolbar key's corner — a filled accent disc with a numeral, so an applied filter
 * reads as a number and not only as a colour.
 */
@Composable
private fun ToolbarCountBadge(
    count: Int,
    modifier: Modifier = Modifier,
) {
    val accent = LocalAccentColors.current
    Box(
        modifier
            .offset(x = (-4).dp, y = 4.dp)
            .defaultMinSize(minWidth = 16.dp, minHeight = 16.dp)
            .clip(CircleShape)
            .background(accent.accent)
            .border(Dimens.hairline, accent.onAccent, CircleShape)
            .padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            if (count > 9) "9+" else "$count",
            style = AppTypography.caption.strong,
            color = accent.onAccent,
            maxLines = 1,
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
    enabled: Boolean = true,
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
            .alpha(if (enabled) 1f else DisabledAlpha.SOLID)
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
                        enabled = enabled,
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
