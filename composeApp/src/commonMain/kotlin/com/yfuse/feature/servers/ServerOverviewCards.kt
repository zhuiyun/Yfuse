@file:OptIn(ExperimentalSharedTransitionApi::class)

package com.yfuse.feature.servers

import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yfuse.core.data.LatencySeverity
import com.yfuse.core.data.ServerHealth
import com.yfuse.core.data.ServerHealthStatus
import com.yfuse.core.data.ServerStats
import com.yfuse.core.data.formatServerCount
import com.yfuse.core.designsystem.AppIcons
import com.yfuse.core.designsystem.AppShapes
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.BackdropState
import com.yfuse.core.designsystem.GlassToolbarCluster
import com.yfuse.core.designsystem.GlassToolbarIconButton
import com.yfuse.core.designsystem.LocalAccentColors
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.MinTouchTarget
import com.yfuse.core.designsystem.PrimaryToolbarPill
import com.yfuse.core.designsystem.Semantic
import com.yfuse.core.designsystem.ServerAvatar
import com.yfuse.core.designsystem.glass
import com.yfuse.core.designsystem.glassControlHighlight
import com.yfuse.core.designsystem.pressable
import com.yfuse.core.designsystem.refreshAction
import com.yfuse.core.designsystem.serverTintColor
import com.yfuse.core.designsystem.touchTarget
import com.yfuse.core.model.MediaServerKind
import com.yfuse.core.model.SavedServer
import com.yfuse.core.designsystem.ThemeIcon as Icon
import com.yfuse.core.designsystem.ThemeText as Text

/** 「3 条线路 · 2 条可用」, or the single address when there is nothing to choose between. */
internal fun routesSummary(
    server: SavedServer,
    health: ServerHealth?,
): String {
    val routes = server.effectiveRoutes
    if (routes.size <= 1) return "只有主线路，可添加备用地址"
    val reachable =
        health
            ?.routes
            ?.takeIf { it.isNotEmpty() }
            ?.let { probed -> routes.count { probed[it.id]?.reachable == true } }
    val availability = reachable?.let { "$it 条可用" } ?: "正在检查"
    return "${routes.size} 条线路 · $availability · 当前${server.activeRoute.name}"
}

@Composable
internal fun ServersHeader(
    hasServers: Boolean,
    /** Null for a profile that cannot add servers; the key is then left out. */
    onAdd: (() -> Unit)?,
    /** A refresh is under way, however it was started; the key waits for it and shows the orb. */
    refreshing: Boolean,
    onRefreshAll: () -> Unit,
    filter: ServerListFilter,
    filterOpen: Boolean = false,
    onFilter: () -> Unit,
    backdrop: BackdropState? = null,
    modifier: Modifier = Modifier,
) {
    val palette = LocalPalette.current
    val accent = LocalAccentColors.current
    Row(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "我的服务器",
            style = AppTypography.display.regular,
            color = palette.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier =
                Modifier
                    .weight(1f)
                    .refreshAction(enabled = hasServers && !refreshing, onRefresh = onRefreshAll),
        )
        if (hasServers) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GlassToolbarCluster(backdrop = backdrop) {
                    // The refresh key used to be a hand-written Box with no liquidGlassInteractive,
                    // so the two buttons in one capsule answered a press differently — one glowed,
                    // one only scaled. It also spun only for refreshingFromKey, so a pull-to-refresh
                    // left a still glyph beside the header.
                    GlassToolbarIconButton(
                        icon = AppIcons.Refresh,
                        contentDescription = "刷新全部服务器",
                        onClick = onRefreshAll,
                        enabled = !refreshing,
                        tint = palette.text,
                        loading = refreshing,
                        loadingColor = accent.accent,
                    )
                    val activeFilters = filter.activeCount()
                    GlassToolbarIconButton(
                        // 筛选, not 更多: the key opens the sort/filter sheet, and the three dots
                        // promised a menu it never showed.
                        icon = AppIcons.Filter,
                        contentDescription =
                            if (activeFilters > 0) {
                                "筛选与排序，已启用 $activeFilters 项"
                            } else {
                                "筛选与排序"
                            },
                        onClick = onFilter,
                        modifier =
                            if (filterOpen) {
                                Modifier.background(
                                    palette.text.copy(alpha = if (palette.isDark) 0.16f else 0.09f),
                                    CircleShape,
                                )
                            } else {
                                Modifier
                            },
                        tint = if (filterOpen || activeFilters > 0) accent.accent else palette.text,
                        badge = activeFilters,
                    )
                }
                if (onAdd != null) {
                    PrimaryToolbarPill(
                        icon = AppIcons.Add,
                        label = "添加",
                        contentDescription = "添加服务器",
                        onClick = onAdd,
                    )
                }
            }
        }
    }
}

@Composable
internal fun refreshResultColor(result: ServerRefreshResult): Color =
    when (result) {
        ServerRefreshResult.Success -> Semantic.Success
        ServerRefreshResult.PartialFailure -> Semantic.Warning
        ServerRefreshResult.Failure -> Semantic.Error
        ServerRefreshResult.Cancelled, ServerRefreshResult.Empty -> LocalPalette.current.sub2
    }

@Composable
internal fun ServerCard(
    server: SavedServer,
    isCurrent: Boolean,
    health: ServerHealth?,
    checking: Boolean,
    stats: ServerStats?,
    lastWatchedLabel: String,
    /** The server wants a new sign-in, and [onClick] opens that form instead of 库. */
    signInOnClick: Boolean,
    onClick: () -> Unit,
    onMore: () -> Unit,
    modifier: Modifier = Modifier,
    gridMode: Boolean = true,
) {
    val palette = LocalPalette.current
    val accent = LocalAccentColors.current
    val status = health?.status ?: ServerHealthStatus.Unknown
    val statusColor = serverStatusColor(status)
    val badgeColor = serverTintColor(server.id, server.iconTint)
    val latencySeverity = health?.latencySeverity ?: LatencySeverity.Unknown
    val latencyColor = latencySeverityColor(latencySeverity)
    val totalResources = stats?.let { it.movieCount + it.seriesCount }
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

    Box(
        modifier
            .fillMaxWidth()
            .semantics { selected = isCurrent }
            .pressable(
                onClickLabel =
                    when {
                        signInOnClick -> "重新登录${server.serverName}"
                        isCurrent -> "打开${server.serverName}媒体库"
                        else -> "切换到${server.serverName}"
                    },
                onLongClick = onMore,
                onLongClickLabel = "打开${server.serverName}操作",
                onClick = onClick,
            ).clip(AppShapes.card)
            .background(ambientBrush)
            .border(borderWidth, borderColor, AppShapes.card),
    ) {
        if (gridMode) {
            Column(
                Modifier.fillMaxWidth().heightIn(min = 116.dp).padding(12.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ServerAvatar(server, Modifier.size(30.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            server.serverName,
                            style = AppTypography.body.strong,
                            color = palette.text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(end = 22.dp),
                        )
                        val routeOrAccount =
                            when {
                                server.hasBackupRoutes -> "${server.effectiveRoutes.size} 条线路"
                                server.userName.isNotBlank() -> server.userName
                                else -> server.activeRoute.name
                            }
                        val subtitle =
                            if (server.kind != MediaServerKind.Emby) {
                                "${server.kind.name} · $routeOrAccount"
                            } else {
                                routeOrAccount
                            }
                        Text(
                            subtitle,
                            style = AppTypography.caption.regular,
                            color = palette.sub2,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                val hasLatency = health?.latencyMs != null && status == ServerHealthStatus.Healthy
                val ink = if (hasLatency) latencyColor else statusColor
                val showWatched = lastWatchedLabel.isNotBlank() && lastWatchedLabel != "未看过"
                Row(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ServerConnectionMark(status, checking, ink, 5.dp)
                    Text(
                        if (hasLatency) "${health?.latencyMs} ms" else connectionLabel(health),
                        style = AppTypography.caption.medium,
                        color = palette.statusText(ink),
                        maxLines = 1,
                    )
                    if (showWatched) {
                        Text(
                            "· $lastWatchedLabel",
                            style = AppTypography.caption.regular,
                            color = palette.sub2,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ServerCount(AppIcons.TabLibrary, "总资源", totalResources)
                    if (isCurrent) {
                        Row(
                            Modifier
                                .clip(AppShapes.pill)
                                .background(accent.container.copy(alpha = if (palette.isDark) 0.55f else 0.85f))
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.size(5.dp).clip(CircleShape).background(Semantic.Success))
                            Text(
                                "使用中",
                                style = AppTypography.caption.strong,
                                color = accent.accent,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        } else {
            Row(
                Modifier.fillMaxWidth().padding(start = 13.dp, end = 40.dp, top = 12.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ServerAvatar(server, Modifier.size(42.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            server.serverName,
                            style = AppTypography.body.strong,
                            color = palette.text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (isCurrent) {
                            Icon(
                                AppIcons.Check,
                                contentDescription = "当前服务器",
                                tint = accent.accent,
                                modifier = Modifier.size(12.dp),
                            )
                        }
                    }
                    Text(
                        buildList {
                            add(server.kind.name)
                            totalResources?.takeIf { it > 0 }?.let { add("共 ${formatServerCount(it)} 部") }
                            stats?.movieCount?.takeIf { it > 0 }?.let { add("电影 ${formatServerCount(it)}") }
                            stats?.seriesCount?.takeIf { it > 0 }?.let { add("剧集 ${formatServerCount(it)}") }
                            if (server.hasBackupRoutes) add("${server.effectiveRoutes.size} 条线路")
                        }.joinToString(" · "),
                        style = AppTypography.caption.regular,
                        color = palette.sub2,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    val pillColor = if (health?.latencyMs != null) latencyColor else statusColor
                    Row(
                        Modifier
                            .clip(AppShapes.pill)
                            .background(pillColor.copy(alpha = 0.14f))
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        ServerConnectionMark(status, checking, pillColor, 5.dp)
                        Text(
                            health?.latencyMs?.let { "${it}ms" } ?: connectionLabel(health),
                            style = AppTypography.caption.strong,
                            color = palette.statusText(pillColor),
                            maxLines = 1,
                        )
                    }
                    Text(
                        lastWatchedLabel,
                        style = AppTypography.caption.regular,
                        color = palette.sub2,
                        maxLines = 1,
                    )
                }
            }
        }
        Box(
            Modifier
                .align(Alignment.TopEnd)
                .pressable(
                    focusShape = CircleShape,
                    label = "${server.serverName}更多操作",
                    onClick = onMore,
                ).touchTarget()
                .padding(10.dp),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                AppIcons.More,
                contentDescription = null,
                tint = palette.sub2,
                modifier = Modifier.size(15.dp),
            )
        }
    }
}

@Composable
private fun ServerCount(
    icon: ImageVector,
    label: String,
    value: Int?,
    modifier: Modifier = Modifier,
) {
    val palette = LocalPalette.current
    val count =
        remember(value) {
            if (value != null &&
                value in 0..<1_000_000
            ) {
                "%,d".format(java.util.Locale.ROOT, value)
            } else {
                formatServerCount(value)
            }
        }
    Row(
        modifier,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            icon,
            contentDescription = label,
            tint = palette.sub2,
            modifier = Modifier.size(13.dp),
        )
        Text(
            count,
            style = AppTypography.caption.medium,
            color = if (value == null) palette.sub2 else palette.text,
        )
    }
}

private fun serverStatusColor(status: ServerHealthStatus): Color =
    when (status) {
        ServerHealthStatus.Healthy -> Semantic.Success
        ServerHealthStatus.Degraded -> Semantic.Warning
        ServerHealthStatus.AuthRequired -> Semantic.Error
        else -> Semantic.Offline
    }

internal fun latencySeverityColor(severity: LatencySeverity): Color =
    when (severity) {
        LatencySeverity.Stable -> Semantic.Success
        LatencySeverity.Slow -> Semantic.Warning
        LatencySeverity.Unstable -> Semantic.Error
        LatencySeverity.Unknown -> Semantic.Offline
    }

internal fun connectionLabel(health: ServerHealth?): String =
    when (health?.status) {
        ServerHealthStatus.Healthy -> "在线"
        ServerHealthStatus.Degraded -> "服务异常"
        ServerHealthStatus.Offline -> "无法连接"
        ServerHealthStatus.AuthRequired -> "需重新登录"
        else -> "正在检查"
    }

/**
 * The number when there is one, and the reason when there is not.
 *
 * [ServerHealth.summary] already says both, but it leads with 在线 — the word the coloured
 * dot beside it has just said — and buries the milliseconds behind a separator.
 */
internal fun latencyLabel(health: ServerHealth?): String =
    health?.latencyMs?.let { "${health.latencySeverity.label} · $it ms" } ?: "延迟 · 未测速"

@Composable
internal fun EmptyServers(onAdd: () -> Unit) {
    val palette = LocalPalette.current
    val accent = LocalAccentColors.current
    Column(
        Modifier
            .fillMaxWidth()
            .glass(AppShapes.card, palette.card2, palette.border)
            .padding(horizontal = 18.dp, vertical = 26.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(AppIcons.Server, null, tint = palette.sub2, modifier = Modifier.size(28.dp))
        Spacer(Modifier.height(12.dp))
        Text("连接 Emby、Jellyfin 或 Plex 服务器", style = AppTypography.body.strong, color = palette.text)
        Spacer(Modifier.height(4.dp))
        Text(
            "填入地址和账号即可，之后可以随时在这里切换",
            style = AppTypography.caption.regular,
            color = palette.sub2,
        )
        Spacer(Modifier.height(16.dp))
        Text(
            "添加服务器",
            style = AppTypography.body.strong,
            color = accent.onAccent,
            modifier =
                Modifier
                    .pressable(onClick = onAdd)
                    .heightIn(min = MinTouchTarget)
                    .glass(AppShapes.chip, accent.accent, glassControlHighlight(accent, palette.isDark))
                    .padding(horizontal = 22.dp, vertical = 13.dp),
        )
    }
}
