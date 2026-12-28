package com.yfuse.feature.servers

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.AppIcons
import com.yfuse.core.designsystem.AppShapes
import com.yfuse.core.designsystem.LocalAccentColors
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.PrimaryToolbarPill
import com.yfuse.core.designsystem.floatingLight
import com.yfuse.core.designsystem.glassRibbon

@Composable
internal fun Modifier.serverOverviewSurface(
    isCurrent: Boolean,
    badgeColor: Color,
): Modifier {
    val palette = LocalPalette.current
    val accent = LocalAccentColors.current
    val ambientTint = if (isCurrent) accent.accent else badgeColor
    val ambientBrush =
        Brush.horizontalGradient(
            listOf(
                if (isCurrent) {
                    lerp(
                        palette.card,
                        accent.accent,
                        if (palette.isDark) 0.10f else 0.05f,
                    )
                } else {
                    palette.card
                },
                lerp(palette.card, ambientTint, if (palette.isDark) 0.16f else 0.11f),
            ),
        )
    val borderColor =
        if (isCurrent) {
            accent.accent.copy(alpha = if (palette.isDark) 0.55f else 0.48f)
        } else {
            palette.border.copy(alpha = if (palette.isDark) 0.65f else 0.90f)
        }
    val borderWidth = if (isCurrent) 1.5.dp else 1.dp
    return this
        .clip(AppShapes.card)
        .background(ambientBrush)
        .glassRibbon(enabled = isCurrent)
        .floatingLight(AppShapes.card, isCurrent, accent.accent, 0.20f)
        .border(borderWidth, borderColor, AppShapes.card)
}

@Composable
internal fun AddServerAction(onAdd: () -> Unit) {
    PrimaryToolbarPill(
        icon = AppIcons.Add,
        label = "添加服务器",
        contentDescription = "添加服务器",
        onClick = onAdd,
    )
}
