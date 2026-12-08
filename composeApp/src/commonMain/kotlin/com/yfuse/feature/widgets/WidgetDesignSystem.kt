package com.yfuse.feature.widgets

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.AppIcons
import com.yfuse.core.designsystem.AppShapes
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.Dimens
import com.yfuse.core.designsystem.DisabledAlpha
import com.yfuse.core.designsystem.GlassDialog
import com.yfuse.core.designsystem.GlassSegmentedPill
import com.yfuse.core.designsystem.LocalAccentColors
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.ThemeIcon
import com.yfuse.core.designsystem.glass
import com.yfuse.core.designsystem.overlayDismiss
import com.yfuse.core.designsystem.pressable
import com.yfuse.core.designsystem.ThemeText as Text

/** Shared surface and rhythm for the custom-home workspace and plugin flows. */
@Composable
internal fun WidgetSheet(
    title: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    BoxWithConstraints {
        val limit = maxHeight * .92f
        GlassDialog(
            onDismiss = onDismiss,
            modifier = Modifier.heightIn(max = limit).then(modifier).semantics { paneTitle = title },
            scrollable = false,
            contentPadding = 16.dp,
            alignment = Alignment.BottomCenter,
            windowPadding = PaddingValues(0.dp),
            shape =
                RoundedCornerShape(
                    topStart = com.yfuse.core.designsystem.Dimens.large,
                    topEnd = com.yfuse.core.designsystem.Dimens.large,
                ),
            maxWidth = 600.dp,
        ) {
            val close = overlayDismiss(onDismiss)
            Box(Modifier.fillMaxWidth().padding(bottom = 4.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.size(32.dp, 4.dp).background(LocalPalette.current.sub2.copy(alpha = .25f), CircleShape))
            }
            Box(Modifier.fillMaxWidth().padding(bottom = 8.dp), contentAlignment = Alignment.Center) {
                Text(
                    title,
                    Modifier.padding(horizontal = 48.dp),
                    style = AppTypography.section.strong,
                    color = LocalPalette.current.text,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Box(Modifier.align(Alignment.CenterEnd)) { WidgetIconButton(AppIcons.Close, "关闭$title", close) }
            }
            content()
        }
    }
}

@Composable
internal fun WidgetGroupCaption(text: String) {
    Text(
        text,
        Modifier.padding(start = 4.dp, top = 8.dp, bottom = 8.dp).semantics { heading() },
        style = AppTypography.caption.medium,
        color = LocalPalette.current.sub2,
    )
}

@Composable
internal fun WidgetMenuRow(
    title: String,
    onClick: () -> Unit,
    icon: ImageVector? = null,
    subtitle: String? = null,
    value: String? = null,
    selected: Boolean = false,
    destructive: Boolean = false,
    enabled: Boolean = true,
) {
    val palette = LocalPalette.current
    val ink = if (destructive) palette.error else palette.text
    Row(
        Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 56.dp)
            .alpha(if (enabled) 1f else DisabledAlpha.Solid)
            .semantics {
                this.selected =
                    selected
            }.pressable(
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            ).padding(horizontal = 4.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (icon !=
            null
        ) {
            ThemeIcon(
                icon,
                null,
                tint = if (destructive) ink else LocalAccentColors.current.accent,
                modifier = Modifier.size(21.dp),
            )
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                title,
                color = ink,
                style = AppTypography.body.medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    subtitle,
                    color = palette.sub2,
                    style = AppTypography.caption.regular,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (!value.isNullOrBlank()) {
            Text(
                value,
                Modifier.widthIn(max = 132.dp),
                color = palette.sub2,
                style = AppTypography.body.regular,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.End,
            )
        }
        ThemeIcon(
            if (selected) AppIcons.Check else AppIcons.ChevronRight,
            null,
            tint = if (selected) LocalAccentColors.current.accent else palette.sub2,
            modifier = Modifier.size(17.dp),
        )
    }
}

@Composable
internal fun WidgetSegmentedControl(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    GlassSegmentedPill(options, selectedIndex, onSelect, modifier = modifier, enabled = enabled)
}

@Composable
internal fun WidgetEmptyState(
    icon: ImageVector,
    title: String,
    description: String,
    action: String? = null,
    onAction: () -> Unit = {},
) {
    com.yfuse.core.designsystem.PageHint(
        text = description,
        title = title,
        icon = icon,
        iconContainerSize = 64.dp,
        iconContainerShape = AppShapes.card,
        iconTint = LocalAccentColors.current.accent,
        modifier = Modifier.fillMaxWidth().padding(horizontal = Dimens.pageHorizontal, vertical = Dimens.space.md),
        actionContent =
            when {
                action == "重试" -> ({ WidgetRetryButton(onAction) })
                action != null -> ({ WidgetPrimaryButton(onAction) { Text(action) } })
                else -> null
            },
    )
}
