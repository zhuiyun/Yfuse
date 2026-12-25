package com.yfuse.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.AppIcons
import com.yfuse.core.designsystem.AppShapes
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.Brand
import com.yfuse.core.designsystem.GlassDialog
import com.yfuse.core.designsystem.LocalAccentColors
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.MinTouchTarget
import com.yfuse.core.designsystem.OverlayActionRow
import com.yfuse.core.designsystem.OverlayHeader
import com.yfuse.core.designsystem.ServerAvatar
import com.yfuse.core.designsystem.glass
import com.yfuse.core.designsystem.overlayAction
import com.yfuse.core.designsystem.pressable
import com.yfuse.core.designsystem.selectionColor
import com.yfuse.core.model.SavedServer
import com.yfuse.core.designsystem.ThemeIcon as Icon
import com.yfuse.core.designsystem.ThemeText as Text

/**
 * 切换服务器 — a [GlassDialog], centred like every overlay outside the player.
 *
 * It started at the bottom edge, on the rule that picking one value out of a short
 * reversible list belongs within thumb reach. It was the first to be centred instead,
 * because of where it is opened from — the switcher chip sits at the top right of the
 * hero, and answering it from the bottom of a tall hero sends the eye the length of the
 * screen and back — and the rest of the app has since followed.
 *
 * What it replaces: a 180dp menu anchored under the hero's switcher chip, hand-rolled
 * out of a hard-coded `rgba(255,255,255,.95)` plate with `#151A22` text. That is exactly
 * the "hand-rolled anchored menu" [com.yfuse.core.designsystem.GlassDialog]'s docs call
 * out as the thing the overlay system exists to replace — the library was simply missed
 * in that pass. It also broke twice over: a white plate under the dark theme, and 180dp
 * of width for names that routinely need more.
 *
 * The rows carry the same identity as 「我的」's server list (colour tile + initial,
 * name, account) so the same server looks like itself in both places. Only the current
 * row gets a status dot: the old menu painted every other row with [Brand.Offline],
 * which read as "unreachable" when it only ever meant "not selected".
 */
@Composable
internal fun ServerSheet(
    servers: List<SavedServer>,
    currentId: String?,
    onSelect: (String) -> Unit,
    onOpenUnified: () -> Unit,
    onDismiss: () -> Unit,
    anchorBounds: Rect? = null,
    stats: Map<String, com.yfuse.core.data.ServerStats> = emptyMap(),
) {
    val density = LocalDensity.current
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val topPadding =
        anchorBounds?.let { bounds ->
            val anchorBottom = with(density) { bounds.bottom.toDp() }
            (anchorBottom - statusBarTop + 8.dp).coerceAtLeast(12.dp)
        } ?: 56.dp
    val startPadding =
        anchorBounds?.let { bounds ->
            with(density) { bounds.left.toDp() }.coerceIn(16.dp, 48.dp)
        } ?: 16.dp
    GlassDialog(
        onDismiss = onDismiss,
        modifier = Modifier.heightIn(max = 480.dp),
        alignment = Alignment.TopStart,
        windowPadding =
            PaddingValues(
                start = startPadding,
                top = topPadding,
                end = 16.dp,
                bottom = 24.dp,
            ),
        maxWidth = 340.dp,
        anchorOrigin = TransformOrigin(0f, 0f),
    ) {
        val palette = LocalPalette.current
        val themeAccent = LocalAccentColors.current
        OverlayHeader(
            title = "切换服务器",
            subtitle = "已登录 ${servers.size} 个 · 切换后重新载入媒体库",
            onClose = onDismiss,
        )
        // A centred panel has no edge to grow against, so a long server list scrolls inside
        // the dialog instead of running off both ends of the screen. [GlassDialog] does that
        // itself now, against the screen it is actually on rather than a fixed maximum.
        Column(
            modifier = Modifier.selectableGroup(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            servers.forEach { server ->
                val isCurrent = server.id == currentId
                Row(
                    Modifier
                        .fillMaxWidth()
                        // The 34dp avatar plus its padding came to about 34dp tall, which is under
                        // the 44dp a thumb needs; [OverlayOptionRow] holds this line for the rest.
                        .heightIn(min = MinTouchTarget)
                        .pressable(
                            enabled = !isCurrent,
                            role = Role.RadioButton,
                            onClickLabel = "切换到${server.serverName}",
                            onClick = overlayAction { onSelect(server.id) },
                        ).semantics { this.selected = isCurrent }
                        .glass(
                            shape = AppShapes.chip,
                            fill = selectionColor(if (isCurrent) themeAccent.container else palette.card2),
                            border =
                                selectionColor(
                                    if (isCurrent) themeAccent.border.copy(alpha = 0.30f) else palette.border,
                                ),
                        ).padding(horizontal = 12.dp, vertical = 11.dp),
                    horizontalArrangement = Arrangement.spacedBy(11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ServerAvatar(server, Modifier.size(34.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            server.serverName,
                            style = AppTypography.body.strong,
                            color = palette.text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(2.dp))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (isCurrent) {
                                Box(
                                    Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(Brand.Online),
                                )
                            }
                            Text(
                                if (isCurrent) "当前使用 · ${server.userName}" else server.userName,
                                style = AppTypography.caption.regular,
                                color = palette.sub,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        stats[server.id]?.let { counts ->
                            Text(
                                "电影 ${counts.movieCount} 部 · 剧集 ${counts.seriesCount} 部",
                                style = AppTypography.caption.regular,
                                color = palette.sub,
                            )
                        }
                    }
                    if (isCurrent) {
                        Icon(
                            AppIcons.Check,
                            contentDescription = "当前服务器",
                            tint = themeAccent.accent,
                            modifier = Modifier.size(13.dp),
                        )
                    } else {
                        Text("切换", style = AppTypography.caption.strong, color = themeAccent.accent)
                    }
                }
            }
        }
        // 全部服务器 had a route and a screen but nothing that led to it. It belongs beside the
        // servers it merges, and only once there is more than one.
        if (servers.size > 1) {
            Spacer(Modifier.height(12.dp))
            OverlayActionRow(
                label = "浏览全部服务器",
                description = "把 ${servers.size} 个服务器的媒体库合在一起，同一部只列一次",
                onClick = overlayAction(onOpenUnified),
            )
        }
    }
}
