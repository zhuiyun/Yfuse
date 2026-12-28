@file:OptIn(ExperimentalSharedTransitionApi::class)

package com.yfuse.feature.servers

import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.draw.drawBehind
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
import com.yfuse.core.designsystem.PrimaryToolbarPill
import com.yfuse.core.designsystem.Semantic
import com.yfuse.core.designsystem.ServerAvatar
import com.yfuse.core.designsystem.dialogControlAnchor
import com.yfuse.core.designsystem.floatingLight
import com.yfuse.core.designsystem.floatingLightEnabled
import com.yfuse.core.designsystem.glassRibbon
import com.yfuse.core.designsystem.lightPool
import com.yfuse.core.designsystem.pressable
import com.yfuse.core.designsystem.refreshAction
import com.yfuse.core.designsystem.rememberDialogControlAnchor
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
    refreshing: Boolean,
    onRefreshAll: () -> Unit,
    filter: ServerListFilter,
    filterOpen: Boolean = false,
    onFilter: () -> Unit,
    backdrop: BackdropState? = null,
    modifier: Modifier = Modifier,
) {
    val palette = LocalPalette.current
    Row(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "服务器与来源",
            style = AppTypography.section.strong,
            color = palette.text,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier =
                Modifier
                    .weight(1f)
                    .refreshAction(enabled = hasServers && !refreshing, onRefresh = onRefreshAll),
        )
        if (hasServers || onAdd != null) {
            GlassToolbarCluster(backdrop = backdrop) {
                if (hasServers) {
                    val activeFilters = filter.activeCount()
                    val filterAnchor = rememberDialogControlAnchor()
                    GlassToolbarIconButton(
                        icon = AppIcons.Filter,
                        contentDescription =
                            if (activeFilters > 0) "筛选与排序，已启用 $activeFilters 项" else "筛选与排序",
                        modifier = Modifier.dialogControlAnchor(filterAnchor),
                        onClick = { filterAnchor.open(onFilter) },
                        tint = if (filterOpen || activeFilters > 0) LocalAccentColors.current.accent else palette.text,
                        badge = activeFilters,
                    )
                }
                if (onAdd != null) {
                    GlassToolbarIconButton(icon = AppIcons.Add, contentDescription = "添加来源", onClick = onAdd)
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
    val statusText = serverStatusLabel(health, checking, signInOnClick)
    val watched = serverWatchedLabel(lastWatchedLabel)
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
    val menuAnchor = rememberDialogControlAnchor()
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
                onLongClick = { menuAnchor.open(onMore) },
                onLongClickLabel = "打开${server.serverName}操作",
                onClick = onClick,
            ).clip(AppShapes.card)
            .background(ambientBrush)
            .glassRibbon(enabled = isCurrent)
            .floatingLight(AppShapes.card, isCurrent, accent.accent, 0.20f)
            .border(borderWidth, borderColor, AppShapes.card),
    ) {
        val measured = !checking && !signInOnClick && status == ServerHealthStatus.Healthy && health?.latencyMs != null
        val ink = if (measured) latencyColor else statusColor
        Column(
            Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(end = 30.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val online = !checking && !signInOnClick && status == ServerHealthStatus.Healthy
                val halo = floatingLightEnabled()
                ServerAvatar(
                    server,
                    Modifier.size(if (gridMode) 30.dp else 38.dp).drawBehind {
                        if (online && halo) lightPool(Semantic.Success, center, size.minDimension * 0.85f, 0.46f)
                    },
                )
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        server.serverName,
                        style = AppTypography.body.strong,
                        color = palette.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val account = server.userName.ifBlank { server.activeRoute.name }
                    val subtitle =
                        listOfNotNull(
                            server.kind.name.takeUnless { gridMode && server.kind == MediaServerKind.Emby },
                            account,
                            "${server.effectiveRoutes.size} 条线路".takeIf { server.hasBackupRoutes },
                        ).joinToString(" · ")
                    Text(
                        subtitle,
                        style = AppTypography.caption.regular,
                        color = palette.sub2,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (!gridMode && isCurrent) CurrentServerBadge()
            }
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ServerConnectionMark(status, checking, ink, 5.dp)
                    Text(
                        statusText,
                        style = AppTypography.caption.medium.copy(fontFeatureSettings = "tnum"),
                        color = palette.statusText(ink),
                    )
                }
                Text(watched, style = AppTypography.caption.regular, color = palette.sub2)
            }
            if (gridMode) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 22.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ServerCount(AppIcons.TabLibrary, "总资源", totalResources, Modifier.weight(1f))
                    if (isCurrent) {
                        Text("使用中", style = AppTypography.caption.strong, color = accent.accent)
                    }
                }
                if (stats != null) {
                    androidx.compose.foundation.layout.FlowRow(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Text(
                            "电影 ${formattedCount(stats.movieCount)}",
                            style = AppTypography.caption.medium,
                            color = palette.sub,
                        )
                        Text(
                            "剧集 ${formattedCount(stats.seriesCount)}",
                            style = AppTypography.caption.medium,
                            color = palette.sub,
                        )
                    }
                }
            } else {
                androidx.compose.foundation.layout.FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    ServerCount(AppIcons.TabLibrary, "总资源", totalResources)
                    if (stats != null) {
                        Text(
                            "电影 ${formattedCount(stats.movieCount)} 部 · 剧集 ${formattedCount(stats.seriesCount)} 部",
                            style = AppTypography.caption.regular,
                            color = palette.sub2,
                        )
                    }
                }
            }
        }
        Box(
            Modifier
                .align(Alignment.TopEnd)
                .dialogControlAnchor(menuAnchor)
                .pressable(
                    focusShape = CircleShape,
                    label = "${server.serverName}更多操作",
                    onClick = { menuAnchor.open(onMore) },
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

internal fun serverWatchedLabel(age: String): String =
    when {
        age.isBlank() -> "未看过"
        age.endsWith("看过") -> age
        else -> "${age}看过"
    }

internal fun serverStatusLabel(
    health: ServerHealth?,
    checking: Boolean,
    signIn: Boolean,
): String =
    when {
        checking -> "正在检查"
        signIn -> "需重新登录"
        health == null || health.status == ServerHealthStatus.Unknown -> "尚未检查"
        health.status == ServerHealthStatus.Healthy && health.latencyMs != null -> {
            val label =
                when (health.latencySeverity) {
                    LatencySeverity.Slow, LatencySeverity.Unstable -> " · ${health.latencySeverity.label}"
                    else -> ""
                }
            "延迟 ${health.latencyMs} ms$label"
        }
        else -> connectionLabel(health)
    }

@Composable
private fun CurrentServerBadge() {
    val accent = LocalAccentColors.current
    Row(
        Modifier.clip(AppShapes.pill).background(accent.container).padding(horizontal = 6.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(5.dp).clip(CircleShape).background(Semantic.Success))
        Text("使用中", style = AppTypography.caption.strong, color = accent.accent, maxLines = 1)
    }
}

private fun formattedCount(value: Int?): String =
    if (value != null && value in 0..<1_000_000) {
        "%,d".format(java.util.Locale.ROOT, value)
    } else {
        formatServerCount(value)
    }

@Composable
private fun ServerCount(
    icon: ImageVector,
    label: String,
    value: Int?,
    modifier: Modifier = Modifier,
) {
    val palette = LocalPalette.current
    val count = remember(value) { formattedCount(value) }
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
            if (value != null && value >= 0) "$count 部" else "数量未知",
            style = AppTypography.caption.medium,
            color = if (value == null) palette.sub2 else palette.text,
        )
    }
}

internal fun serverStatusColor(status: ServerHealthStatus): Color =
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
internal fun AddServerAction(onAdd: () -> Unit) {
    PrimaryToolbarPill(
        icon = AppIcons.Add,
        label = "添加服务器",
        contentDescription = "添加服务器",
        onClick = onAdd,
    )
}
