package com.yfuse.tv.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.AppIcons
import com.yfuse.core.designsystem.DarkPalette
import com.yfuse.core.designsystem.GlassDialog
import com.yfuse.core.designsystem.overlayDismiss
import com.yfuse.tv.focus.requestFocusWhenAttached
import com.yfuse.tv.focus.tvFocusScope

/**
 * The settings sub-pages a television viewer can reach.
 *
 * The phone keeps the same list as `ProfilePage`, a Decompose stack in `ProfileComponent` that pushes
 * whole pages; here the navigation rail stays while a sub-page is open (see [TvSettingsScreen]), so
 * the television swaps its own pages in place instead. These pages therefore mirror that structure
 * and share the phone's stores and preference objects instead of its composables, which are built
 * for touch.
 */
internal enum class TvSettingsPage(
    val title: String,
    val subtitle: String,
) {
    Root("设置", ""),
    Personal("个人中心", "想看、收藏与观看历史"),
    ViewingStatistics("观影统计", "本机观看时长、日历、趋势与观影回顾"),
    Family("家庭资料", "新建资料、家长 PIN 与关联服务器用户"),
    SyncStatus("同步状态", "个人数据合并、播放进度与冲突恢复"),
    Handoff("设备接力", "把当前观看转到另一台在线设备"),
    PhoneRemote("手机遥控", "用同一账号的手机遥控这台电视"),
    Ducklog("Ducklog", "电视配对、自动同步片单、观看记录和续播进度"),
    Trakt("Trakt", "播放记录、收藏与待看一键同步"),
    Account("账号与同步", "登录、加密同步与云端数据"),
    AccountSessions("设备会话", "在其他设备上的登录状态"),
    Playback("播放", "播放行为、进度与片头片尾"),
    AdvancedPlayback("高级播放", "内核、解码与设备输出"),
    Danmaku("弹幕", "开关、显示与过滤"),
    WatchTogether("一起看", "房间资料与聊天显示"),
    Appearance("外观与辅助", "动效、启动位置与辅助显示"),
    Downloads("下载与离线库", "离线内容、队列与存储位置"),
    ServerBackup("服务器备份与迁移", "导出、导入与换机搬迁"),
    PermissionHealth("权限检查", "影响播放与发现的系统权限"),
    DataAndDiagnostics("数据与诊断", "日志、缓存与导出"),
}

internal val TvSettingsPage.parentPage: TvSettingsPage
    get() = if (this == TvSettingsPage.AccountSessions) TvSettingsPage.Account else TvSettingsPage.Root

internal data class TvSettingsNotice(
    val message: String,
    val isError: Boolean = false,
)

/**
 * Shared page chrome. The navigation rail stays visible on a sub-page, so the header carries the
 * page name rather than a back button; Back and D-pad left both return to the settings root.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun TvSettingsPageScaffold(
    page: TvSettingsPage,
    status: TvSettingsNotice? = null,
    state: LazyListState = rememberLazyListState(),
    content: LazyListScope.() -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalBringIntoViewSpec provides TvSettingsBringIntoViewSpec) {
            LazyColumn(
                state = state,
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(top = TvSafeVertical, bottom = TvSafeVertical),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item(key = "page-header:${page.name}") {
                    Column {
                        Text(
                            page.title,
                            modifier = Modifier.semantics { heading() },
                            color = TvOnSurface,
                            fontSize = TvType.display,
                            fontWeight = FontWeight.ExtraBold,
                        )
                        if (page.subtitle.isNotEmpty()) {
                            Text(
                                page.subtitle,
                                modifier = Modifier.padding(top = 4.dp),
                                color = TvOnSurfaceMuted,
                                fontSize = TvType.caption,
                                lineHeight = TvType.readingLineHeight,
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                    }
                }
                content()
            }
        }
        if (status != null) {
            val tint = if (status.isError) TvDanger else DarkPalette.success
            Row(
                Modifier.fillMaxWidth().padding(bottom = TvSafeVertical).semantics(mergeDescendants = true) {
                    liveRegion = if (status.isError) LiveRegionMode.Assertive else LiveRegionMode.Polite
                },
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(if (status.isError) AppIcons.Info else AppIcons.Check, null, Modifier.size(22.dp), tint)
                Text(
                    status.message,
                    color = tint,
                    fontSize = TvType.caption,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** A section heading inside a settings page. */
@Composable
internal fun TvSettingsSectionTitle(
    title: String,
    modifier: Modifier = Modifier,
) {
    Text(
        title,
        color = TvOnSurface,
        fontSize = TvType.section,
        fontWeight = FontWeight.Bold,
        modifier = modifier.padding(top = 16.dp).semantics { heading() },
    )
}

/** Explanatory copy that is read but never focused, so the remote never stops on it. */
@Composable
internal fun TvSettingsNote(
    text: String,
    modifier: Modifier = Modifier,
    tone: Color = TvOnSurfaceMuted,
) {
    Text(
        text,
        color = tone,
        fontSize = TvType.caption,
        lineHeight = TvType.readingLineHeight,
        modifier = modifier.padding(vertical = 4.dp),
    )
}

/**
 * One focusable settings row.
 *
 * `focusScope` is a parameter rather than a constant because every sub-page needs its own scope;
 * sharing one scope would make focus memory restore the wrong row after a page change.
 */
@Composable
internal fun TvSettingRow(
    title: String,
    value: String,
    stableId: String,
    focusMemory: TvUiFocusMemory,
    onClick: () -> Unit,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    focusScope: String = "settings",
    subtitle: String? = null,
    enabled: Boolean = true,
    selected: Boolean = false,
    focusRequester: FocusRequester? = null,
    navigationRequester: FocusRequester? = null,
    /** True for a row that is one choice among others — see [TvFocusableSurface]. */
    selectable: Boolean = false,
) {
    val details = listOfNotNull(subtitle, value.takeIf { it.isNotBlank() }).joinToString("\n")
    var showDetails by remember(stableId) { mutableStateOf(false) }
    var clippedSubtitle by remember(subtitle) { mutableStateOf(false) }
    var clippedValue by remember(value) { mutableStateOf(false) }
    val clipped = clippedSubtitle || clippedValue
    if (showDetails) {
        val close = remember { FocusRequester() }
        LaunchedEffect(Unit) { close.requestFocusWhenAttached() }
        GlassDialog(onDismiss = { showDetails = false }, maxWidth = 640.dp) {
            val dismiss = overlayDismiss { showDetails = false }
            Column(
                Modifier.fillMaxWidth().tvFocusScope(trapFocus = true),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(title, color = TvOnSurface, fontSize = TvType.section)
                Text(details, color = TvOnSurfaceMuted, fontSize = TvType.body)
                TvActionButton(
                    label = "返回",
                    stableId = "details:close",
                    focusScope = "$focusScope:details",
                    focusMemory = focusMemory,
                    onClick = dismiss,
                    focusRequester = close,
                )
            }
        }
    }
    TvFocusableSurface(
        stableId = stableId,
        focusScope = focusScope,
        focusMemory = focusMemory,
        onClick = onClick,
        contentDescription = listOf(title, details).filter { it.isNotBlank() }.joinToString("，"),
        onContextMenu = if (clipped) ({ showDetails = true }) else null,
        modifier = modifier.fillMaxWidth(),
        selected = selected,
        selectable = selectable,
        // Read as 已停用 and inert, but still a focus stop: a row that turns disabled under the
        // remote — 添加 once its word is added — must not strand it.
        enabled = enabled,
        focusRequester = focusRequester,
        navigationRequester = navigationRequester,
        returnToNavigationOnLeft = true,
        scaleWhenFocused = TvFocusMotion.ROW_SCALE,
    ) { rowFocused ->
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = if (subtitle == null) 72.dp else 88.dp)
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val restTint = if (enabled) TvAccent else TvOnSurfaceMuted.copy(alpha = 0.45f)
            TvFocusIcon(
                icon = icon,
                rest = restTint,
                focused = if (enabled) Color.White else restTint,
                modifier = Modifier.size(24.dp),
            )
            Spacer(Modifier.width(17.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    title,
                    color = if (enabled) TvOnSurface else TvOnSurface.copy(alpha = 0.45f),
                    fontSize = TvType.body,
                    fontWeight = FontWeight.SemiBold,
                )
                if (subtitle != null) {
                    Text(
                        subtitle,
                        modifier = Modifier.padding(top = 4.dp),
                        lineHeight = TvType.readingLineHeight,
                        color = TvOnSurfaceMuted,
                        fontSize = TvType.caption,
                        maxLines = 2,
                        onTextLayout = { clippedSubtitle = it.hasVisualOverflow },
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (clipped) {
                    Text("长按确认键查看全文", color = if (rowFocused) TvAccent else TvOnSurfaceMuted, fontSize = TvType.caption)
                }
            }
            if (value.isNotBlank()) {
                Spacer(Modifier.width(12.dp))
                Text(
                    value,
                    modifier = Modifier.weight(0.65f),
                    textAlign = TextAlign.End,
                    maxLines = 2,
                    onTextLayout = { clippedValue = it.hasVisualOverflow },
                    overflow = TextOverflow.Ellipsis,
                    color =
                        if (rowFocused &&
                            enabled
                        ) {
                            TvAccent
                        } else if (enabled) {
                            TvOnSurfaceMuted
                        } else {
                            TvOnSurfaceMuted.copy(alpha = 0.45f)
                        },
                    fontSize = TvType.caption,
                )
            }
            Spacer(Modifier.width(12.dp))
            Icon(
                AppIcons.ChevronRight,
                contentDescription = null,
                tint = TvOnSurfaceMuted,
            )
        }
    }
}

/** A row whose click flips a boolean. The value column states the resulting condition, not a verb. */
@Composable
internal fun TvToggleRow(
    title: String,
    checked: Boolean,
    stableId: String,
    focusMemory: TvUiFocusMemory,
    onToggle: (Boolean) -> Unit,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    focusScope: String = "settings",
    subtitle: String? = null,
    enabled: Boolean = true,
    focusRequester: FocusRequester? = null,
    navigationRequester: FocusRequester? = null,
) {
    TvSettingRow(
        title = title,
        value = if (checked) "已开启" else "已关闭",
        stableId = stableId,
        focusMemory = focusMemory,
        onClick = { onToggle(!checked) },
        icon = icon,
        modifier = modifier,
        focusScope = focusScope,
        subtitle = subtitle,
        enabled = enabled,
        selected = checked,
        focusRequester = focusRequester,
        navigationRequester = navigationRequester,
    )
}

/**
 * A row that steps through a fixed list of options.
 *
 * A remote has no room for a dropdown on every setting, so select advances to the next option and
 * wraps. The current option is always shown, so one press is always reversible by cycling round.
 */
@Composable
internal fun <T> TvChoiceRow(
    title: String,
    options: List<T>,
    selected: T,
    label: (T) -> String,
    stableId: String,
    focusMemory: TvUiFocusMemory,
    onSelect: (T) -> Unit,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    focusScope: String = "settings",
    subtitle: String? = null,
    enabled: Boolean = true,
    focusRequester: FocusRequester? = null,
    navigationRequester: FocusRequester? = null,
) {
    TvSettingRow(
        title = title,
        value = label(selected),
        stableId = stableId,
        focusMemory = focusMemory,
        onClick = {
            if (options.isNotEmpty()) {
                val index = options.indexOf(selected)
                onSelect(options[(index + 1).mod(options.size)])
            }
        },
        icon = icon,
        modifier = modifier,
        focusScope = focusScope,
        subtitle = subtitle,
        enabled = enabled,
        focusRequester = focusRequester,
        navigationRequester = navigationRequester,
    )
}
