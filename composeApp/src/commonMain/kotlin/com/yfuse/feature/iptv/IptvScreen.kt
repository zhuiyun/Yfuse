package com.yfuse.feature.iptv

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.AppIcons
import com.yfuse.core.designsystem.AppShapes
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.ConfirmDialog
import com.yfuse.core.designsystem.GlassDialog
import com.yfuse.core.designsystem.GlassToolbarIconButton
import com.yfuse.core.designsystem.LocalAccentColors
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.OverlayActionRow
import com.yfuse.core.designsystem.OverlayButton
import com.yfuse.core.designsystem.OverlayButtonTone
import com.yfuse.core.designsystem.OverlayHeader
import com.yfuse.core.designsystem.PageHint
import com.yfuse.core.designsystem.YfChip
import com.yfuse.core.designsystem.flatGlass
import com.yfuse.core.designsystem.liveStatus
import com.yfuse.core.iptv.IptvChannel
import com.yfuse.core.iptv.IptvRepository
import com.yfuse.core.iptv.IptvSubscription
import com.yfuse.core.iptv.rememberM3uPicker
import com.yfuse.core.playback.PlayerCustomHeaders
import com.yfuse.feature.player.PlayerLauncher
import com.yfuse.feature.player.PlayerMediaItem
import com.yfuse.feature.servers.ServerFormInput
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import com.yfuse.core.designsystem.ThemeText as Text

@Composable
internal fun IptvDialog(onDismiss: () -> Unit) {
    val repository =
        remember {
            org.koin.core.context.GlobalContext
                .get()
                .get<IptvRepository>()
        }
    val subscriptions by repository.subscriptions.collectAsState()
    val scope = rememberCoroutineScope()
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var confirmDiscard by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var group by rememberSaveable { mutableStateOf<String?>(null) }
    var favoritesOnly by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var launch by remember { mutableStateOf<List<PlayerMediaItem>?>(null) }
    var start by remember { mutableStateOf(0) }
    var startingChannel by remember { mutableStateOf<String?>(null) }
    var removing by remember { mutableStateOf<IptvSubscription?>(null) }
    val palette = LocalPalette.current

    fun perform(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            message = null
            try {
                block()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                message =
                    if (error is IllegalArgumentException) error.message else "操作失败，已保留原有频道。请检查网络后重试。"
            } finally {
                busy = false
            }
        }
    }
    LaunchedEffect(Unit) {
        try {
            repository.ensureLoaded()
        } catch (
            error: CancellationException,
        ) {
            throw error
        } catch (_: Exception) {
            message = "无法读取订阅，请重试"
        }
    }
    val importFile =
        rememberM3uPicker { result ->
            result.fold(onSuccess = { text ->
                perform {
                    selectedId = repository.add(name.ifBlank { "本地 M3U" }, text = text)
                    if (url.isBlank()) {
                        name = ""
                        confirmDiscard = false
                    }
                    group = null
                    favoritesOnly = false
                    message = "已导入本地频道"
                }
            }, onFailure = { message = "无法导入文件，请选择 4 MB 以内的 M3U 文本" })
        }
    val selected = subscriptions.firstOrNull { it.id == selectedId } ?: subscriptions.firstOrNull()
    var recentId by rememberSaveable(selected?.id) { mutableStateOf<String?>(null) }
    val channels =
        remember(selected, group, favoritesOnly, query, recentId) {
            selected
                ?.channels
                .orEmpty()
                .filter {
                    (group == null || it.group == group) &&
                        (!favoritesOnly || it.id in selected!!.favorites) &&
                        (query.isBlank() || it.name.contains(query.trim(), true))
                }.sortedBy { channel ->
                    when {
                        channel.id == recentId -> 0
                        channel.id in selected?.favorites.orEmpty() -> 1
                        else -> 2
                    }
                }
        }
    var showSubscriptionsTab by remember(subscriptions.isEmpty()) { mutableStateOf(subscriptions.isEmpty()) }

    fun canClose(): Boolean {
        if (name.isBlank() && url.isBlank()) return true
        confirmDiscard = true
        return false
    }
    GlassDialog(onDismiss = onDismiss, scrollable = false, confirmDismiss = ::canClose) {
        OverlayHeader(
            title = "IPTV · 电视直播",
            subtitle = "刷新失败可继续使用上次的频道列表",
            onClose = { if (canClose()) onDismiss() },
        )
        Row(
            Modifier.fillMaxWidth().padding(bottom = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            YfChip(
                label = if (selected != null) "频道 (${selected.channels.size})" else "频道",
                selected = !showSubscriptionsTab,
                onClick = { showSubscriptionsTab = false },
            )
            YfChip(
                label = "订阅管理 (${subscriptions.size})",
                selected = showSubscriptionsTab,
                onClick = { showSubscriptionsTab = true },
            )
        }
        message?.let { value ->
            Text(
                value,
                style = AppTypography.caption.medium,
                color = palette.sub,
                modifier = Modifier.padding(bottom = 8.dp).liveStatus(),
            )
        }
        LazyColumn(
            Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 580.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (showSubscriptionsTab || selected == null) {
                item(key = "iptv-sub-form") {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .flatGlass(AppShapes.card, palette.card2, palette.border)
                            .padding(vertical = 4.dp),
                    ) {
                        ServerFormInput(
                            outlined = true,
                            label = "订阅名称",
                            value = name,
                            placeholder = "如：家庭直播",
                            divider = false,
                            enabled = !busy,
                            onValueChange = { name = it },
                        )
                        ServerFormInput(
                            outlined = true,
                            label = "M3U 地址",
                            value = url,
                            divider = false,
                            enabled = !busy,
                            placeholder = "http:// 或 https://",
                            onValueChange = { url = it },
                        )
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(top = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        OverlayButton(
                            label = if (busy) "处理中…" else "添加订阅",
                            enabled = !busy && name.isNotBlank() && url.isNotBlank(),
                            tone = OverlayButtonTone.Primary,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                perform {
                                    selectedId = repository.add(name, url.trim())
                                    group = null
                                    favoritesOnly = false
                                    name = ""
                                    url = ""
                                    confirmDiscard = false
                                    message = "订阅已添加"
                                    showSubscriptionsTab = false
                                }
                            },
                        )
                        OverlayButton(
                            label = "导入 M3U 文件",
                            enabled = !busy,
                            modifier = Modifier.weight(1f),
                            onClick = importFile,
                        )
                    }
                }
                items(subscriptions, key = { "subscription:${it.id}" }) { subscription ->
                    val isSelected = subscription.id == selected?.id
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        OverlayActionRow(
                            label = subscription.name,
                            description =
                                buildString {
                                    if (isSelected) append("当前使用 · ")
                                    append("${subscription.channels.size} 个频道")
                                    if (subscription.skipped > 0) append(" · 跳过 ${subscription.skipped} 个无效项")
                                },
                            onClick = {
                                selectedId = subscription.id
                                group = null
                                query = ""
                                showSubscriptionsTab = false
                            },
                        )
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (subscription.sourceUrl != null) {
                                OverlayButton(
                                    label = "刷新",
                                    enabled = !busy,
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        perform {
                                            repository.refresh(subscription.id)
                                            message = "频道已更新"
                                        }
                                    },
                                )
                            }
                            OverlayButton(
                                label = "移除",
                                tone = OverlayButtonTone.Destructive,
                                enabled = !busy,
                                modifier = Modifier.weight(1f),
                                onClick = { removing = subscription },
                            )
                        }
                    }
                }
            } else {
                item(key = "iptv-channel-controls") {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .flatGlass(AppShapes.card, palette.card2, palette.border)
                            .padding(vertical = 4.dp),
                    ) {
                        ServerFormInput(
                            outlined = true,
                            label = "搜索频道",
                            value = query,
                            placeholder = "输入频道名称筛选",
                            divider = false,
                            onValueChange = { query = it },
                        )
                    }
                    val groups = remember(selected) { selected.channels.map { it.group }.distinct() }
                    LazyRow(
                        Modifier.fillMaxWidth().padding(top = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        item(key = "filter-fav") {
                            YfChip(
                                label = "仅收藏",
                                selected = favoritesOnly,
                                onClick = { favoritesOnly = !favoritesOnly },
                            )
                        }
                        item(key = "filter-all") {
                            YfChip(
                                label = "全部分组",
                                selected = group == null,
                                onClick = { group = null },
                            )
                        }
                        items(groups, key = { "group:$it" }) { label ->
                            YfChip(
                                label = label,
                                selected = group == label,
                                onClick = { group = if (group == label) null else label },
                            )
                        }
                    }
                }
                items(channels, key = { "channel:${it.id}" }) { channel ->
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OverlayActionRow(
                            modifier = Modifier.weight(1f),
                            label = channel.name,
                            description =
                                when (channel.id) {
                                    startingChannel -> "正在打开频道"
                                    recentId -> "最近播放 · " + channel.group
                                    else -> channel.group
                                },
                            onClick = {
                                if (launch != null) return@OverlayActionRow
                                val index = channels.indexOf(channel)
                                if (index < 0) return@OverlayActionRow
                                val first = (index - 50).coerceIn(0, (channels.size - 200).coerceAtLeast(0))
                                val queue = channels.drop(first).take(200)
                                startingChannel = channel.id
                                start = index - first
                                launch = queue.map { it.toPlayerItem(selected.id) }
                            },
                        )
                        val favorited = channel.id in selected.favorites
                        GlassToolbarIconButton(
                            icon = if (favorited) AppIcons.StarFilled else AppIcons.Star,
                            contentDescription = if (favorited) "取消收藏${channel.name}" else "收藏${channel.name}",
                            tint = if (favorited) LocalAccentColors.current.accent else palette.sub,
                            // Outside a cluster, so it paints its own disc — the key used to be a
                            // bare glyph over the row with no edge to tell it was pressable.
                            standalone = true,
                            enabled = !busy,
                            onClick = { perform { repository.toggleFavorite(selected.id, channel.id) } },
                        )
                    }
                }
                if (channels.isEmpty()) {
                    item(key = "iptv-empty") {
                        val filtered = group != null || favoritesOnly || query.isNotBlank()
                        PageHint(
                            when {
                                query.isNotBlank() -> "没有符合关键词的频道"
                                favoritesOnly -> "当前范围没有收藏的频道"
                                group != null -> "这个分组没有频道"
                                else -> "订阅中还没有频道，请刷新订阅"
                            },
                            actionLabel = if (filtered) "查看全部频道" else null,
                            onAction = {
                                query = ""
                                group = null
                                favoritesOnly = false
                            },
                        )
                    }
                }
            }
        }
    }
    if (confirmDiscard) {
        ConfirmDialog(
            title = "放弃更改？",
            message = "已填写的订阅信息还没有保存。",
            confirmLabel = "放弃",
            dismissLabel = "继续编辑",
            destructive = true,
            emphasizeDismiss = true,
            onConfirm = {
                confirmDiscard = false
                onDismiss()
            },
            onDismiss = { confirmDiscard = false },
        )
    }
    removing?.let { subscription ->
        ConfirmDialog(
            title = "移除订阅",
            message = "移除「${subscription.name}」及其收藏？",
            confirmLabel = "移除",
            destructive = true,
            onConfirm = {
                removing = null
                perform { repository.remove(subscription.id) }
            },
            onDismiss = {
                removing =
                    null
            },
        )
    }
    launch?.let { items ->
        PlayerLauncher(items = items, startIndex = start, startPositionMs = 0L, onLaunched = {
            recentId = startingChannel
            startingChannel = null
            launch = null
        })
    }
}

internal fun IptvChannel.toPlayerItem(subscriptionId: String) =
    PlayerMediaItem(
        id = "external-iptv-$subscriptionId-$id",
        url = url,
        transcodeUrl = "",
        title = name,
        customHeaders = headers.takeIf { it.isNotEmpty() }?.let(::PlayerCustomHeaders),
        mediaType = "LiveTv",
    )
