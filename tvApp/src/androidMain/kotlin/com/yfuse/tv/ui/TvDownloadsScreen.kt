package com.yfuse.tv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.AppIcons
import com.yfuse.core.designsystem.LocalAccessibilityOptions
import com.yfuse.core.designsystem.Motion
import com.yfuse.core.offline.DownloadStatus
import com.yfuse.core.offline.MAX_CONCURRENT_OFFLINE_DOWNLOADS
import com.yfuse.core.offline.OfflineIndexStatus
import com.yfuse.core.offline.OfflineMedia
import com.yfuse.core.offline.OfflineRemovalOutcome
import com.yfuse.core.offline.offlinePlaybackUri
import com.yfuse.core.offline.rememberOfflineStorageDirectoryPicker
import com.yfuse.feature.player.PlayerLauncher
import com.yfuse.feature.player.PlayerMediaItem
import com.yfuse.feature.profile.DownloadFilter
import com.yfuse.feature.profile.DownloadSort
import com.yfuse.feature.profile.ProfileComponent
import com.yfuse.feature.profile.filterAndSortDownloads
import kotlinx.coroutines.launch

internal fun OfflineRemovalOutcome.tvRemovalNotice(title: String): TvSettingsNotice =
    when (this) {
        OfflineRemovalOutcome.Removed -> TvSettingsNotice("已删除《$title》的离线文件")
        OfflineRemovalOutcome.Missing -> TvSettingsNotice("《$title》已不在下载列表中")
        OfflineRemovalOutcome.CleanupFailed -> TvSettingsNotice("《$title》仍有文件未能删除，请重试", isError = true)
        OfflineRemovalOutcome.IndexUnavailable -> TvSettingsNotice("下载记录不可用，请重新读取后重试", isError = true)
        OfflineRemovalOutcome.StorageFailure -> TvSettingsNotice("《$title》删除未完成，请检查存储空间和目录权限", isError = true)
        OfflineRemovalOutcome.QueueStopped -> TvSettingsNotice("下载服务已停止，请重新打开应用后重试", isError = true)
    }

/**
 * Offline library management for the remote.
 *
 * The download engine, resume logic and index are the phone's; only the surface is new. A row
 * expands into its actions rather than hiding them behind a long-press, because a television
 * remote has no long-press affordance that viewers reliably discover.
 */
@Composable
internal fun TvDownloadsPage(
    component: ProfileComponent,
    focusMemory: TvUiFocusMemory,
    navigationRequester: FocusRequester,
    firstRowRequester: FocusRequester,
) {
    val focusScope = "settings:downloads"
    val manager = component.offlineMedia
    val scope = rememberCoroutineScope()
    val access by component.personal.policy.collectAsState()
    val allItems by manager.items.collectAsState()
    val operationError by manager.operationError.collectAsState()
    val indexStatus by manager.indexStatus.collectAsState()
    var removing by remember(access) { mutableStateOf<OfflineMedia?>(null) }
    val items = remember(allItems, access) { allItems.filter { access.allowsServer(it.serverId) } }
    var showSettings by remember { mutableStateOf(false) }
    val policy by manager.policy.collectAsState()
    var filter by remember { mutableStateOf(DownloadFilter.All) }
    var expandedId by remember { mutableStateOf<String?>(null) }
    var offlineToPlay by remember { mutableStateOf<OfflineMedia?>(null) }
    var pendingRemoval by remember(access) { mutableStateOf<OfflineMedia?>(null) }
    var status by remember(access) { mutableStateOf<TvSettingsNotice?>(null) }

    val shown = remember(items, filter) { filterAndSortDownloads(items, filter, DownloadSort.Added) }

    // A retry leaves Failed immediately. Completion likewise removes the row from Active.
    val openIndex = shown.indexOfFirst { it.id == expandedId }
    var previousIndex by remember { mutableStateOf(0) }
    LaunchedEffect(expandedId, openIndex) {
        val expanded = expandedId ?: return@LaunchedEffect
        if (openIndex >= 0) {
            previousIndex = openIndex
        } else {
            withFrameNanos { }
            val previous = focusMemory.anchor(focusScope)
            if (previous == "downloads:action:$expanded" ||
                previous == "downloads:remove:$expanded" ||
                previous == "downloads:item:$expanded"
            ) {
                val next = shown.getOrNull(previousIndex.coerceAtMost(shown.lastIndex))
                if (next == null || !focusMemory.requestFocus(focusScope, "downloads:item:${next.id}")) {
                    if (!focusMemory.requestFocus(focusScope, "downloads:filter:${filter.name}")) {
                        runCatching { firstRowRequester.requestFocus() }.getOrNull()
                    }
                }
            }
            expandedId = null
        }
    }
    val activeCount =
        items.count {
            it.status == DownloadStatus.Downloading ||
                it.status == DownloadStatus.Queued ||
                it.status == DownloadStatus.WaitingForWifi
        }
    val completedBytes = items.filter { it.playable }.sumOf { it.totalBytes }

    val pickStorageDirectory =
        rememberOfflineStorageDirectoryPicker { treeUri, label ->
            if (component.personal.policy.value.canManageServers) {
                manager.setStorageDirectory(treeUri, label)
                status = TvSettingsNotice("下载位置已改为 $label")
            }
        }

    val motionDuration = if (LocalAccessibilityOptions.current.reduceMotion) 0 else Motion.QUICK
    BackHandler(enabled = shown.any { it.id == expandedId } && pendingRemoval == null) {
        expandedId?.let { focusMemory.requestFocus(focusScope, "downloads:item:$it") }
        expandedId = null
    }
    val notice = removing?.let { TvSettingsNotice("正在删除《${it.title}》…") } ?: status
    TvSettingsPageScaffold(page = TvSettingsPage.Downloads, status = notice) {
        if (indexStatus == OfflineIndexStatus.Failed || operationError != null) {
            item(key = "downloads-error") {
                operationError?.let { TvSettingsNote(it, tone = TvDanger) }
                TvActionButton(
                    label = if (indexStatus == OfflineIndexStatus.Failed) "重试读取下载记录" else "关闭错误提示",
                    stableId = "downloads:error",
                    focusScope = focusScope,
                    focusMemory = focusMemory,
                    onClick = {
                        manager.clearOperationError()
                        if (indexStatus == OfflineIndexStatus.Failed) manager.retryIndex()
                    },
                )
            }
        }
        item(key = "downloads-summary") {
            TvSettingsNote(
                if (indexStatus == OfflineIndexStatus.Loading) {
                    "正在读取下载记录…"
                } else if (indexStatus == OfflineIndexStatus.Failed) {
                    "下载记录读取失败，请检查存储并重试。"
                } else if (items.isEmpty()) {
                    "还没有离线内容。在剧集或影片详情页选择「下载」即可加入队列。"
                } else {
                    "共 ${items.size} 项，进行中 $activeCount 项，已完成占用 ${formatBytes(completedBytes)}"
                },
            )
        }

        item(key = "downloads-filters") {
            Row(
                Modifier.fillMaxWidth().padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                DownloadFilter.entries.forEachIndexed { index, entry ->
                    TvActionButton(
                        label = entry.label,
                        stableId = "downloads:filter:${entry.name}",
                        focusScope = focusScope,
                        focusMemory = focusMemory,
                        onClick = {
                            expandedId = null
                            filter = entry
                        },
                        selected = entry == filter,
                        selectable = true,
                        focusRequester = if (index == 0) firstRowRequester else null,
                        navigationRequester = navigationRequester,
                        returnToNavigationOnLeft = index == 0,
                    )
                }
            }
        }

        if (shown.isEmpty() && items.isNotEmpty()) {
            item(key = "downloads-filter-empty") {
                TvSettingsNote("这个筛选下没有内容。")
            }
        }

        shown.forEach { media ->
            item(key = "download:${media.id}") {
                Column {
                    TvSettingRow(
                        title = media.title,
                        value = media.statusLabel(),
                        stableId = "downloads:item:${media.id}",
                        focusMemory = focusMemory,
                        onClick = { expandedId = if (expandedId == media.id) null else media.id },
                        icon = media.statusIcon(),
                        focusScope = focusScope,
                        subtitle = media.progressLabel(),
                        selected = expandedId == media.id,
                        navigationRequester = navigationRequester,
                    )
                    AnimatedVisibility(
                        visible = expandedId == media.id,
                        enter = expandVertically(Motion.tween(motionDuration)) + fadeIn(Motion.tween(motionDuration)),
                        exit = shrinkVertically(Motion.tween(motionDuration)) + fadeOut(Motion.tween(motionDuration)),
                    ) {
                        LaunchedEffect(expandedId) {
                            if (expandedId == media.id) {
                                withFrameNanos { }
                                if (!focusMemory.requestFocus(focusScope, "downloads:action:${media.id}")) {
                                    focusMemory.requestFocus(focusScope, "downloads:remove:${media.id}")
                                }
                            }
                        }
                        Row(
                            Modifier.fillMaxWidth().padding(start = 56.dp, top = 8.dp, bottom = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            // One button in one place whose words follow the state. 暂停 and 继续 were
                            // two buttons, so pressing one removed the node that had focus and left
                            // the remote pointing at nothing; so did a download finishing under 暂停,
                            // when 播放 arrived as a button of its own. It reads 播放 once the file is in.
                            val stopped = media.status == DownloadStatus.Paused || media.status == DownloadStatus.Failed
                            val action =
                                when (media.status) {
                                    DownloadStatus.Downloading,
                                    DownloadStatus.Queued,
                                    DownloadStatus.WaitingForWifi,
                                    -> "暂停"
                                    DownloadStatus.Paused -> "继续"
                                    DownloadStatus.Failed -> "重试"
                                    DownloadStatus.Completed -> if (media.playable) "播放" else null
                                }
                            if (action != null) {
                                TvActionButton(
                                    label = action,
                                    stableId = "downloads:action:${media.id}",
                                    enabled = expandedId == media.id,
                                    focusScope = focusScope,
                                    focusMemory = focusMemory,
                                    onClick = {
                                        when {
                                            media.playable -> offlineToPlay = media
                                            stopped -> manager.resume(media.id)
                                            else -> manager.pause(media.id)
                                        }
                                    },
                                    primary = media.playable,
                                    navigationRequester = navigationRequester,
                                )
                            }
                            TvActionButton(
                                label = "删除",
                                stableId = "downloads:remove:${media.id}",
                                enabled = expandedId == media.id && removing == null,
                                focusScope = focusScope,
                                focusMemory = focusMemory,
                                // A file that took an evening to fetch went at one press of OK.
                                onClick = { pendingRemoval = media },
                                navigationRequester = navigationRequester,
                            )
                        }
                    }
                    media.error?.let { message ->
                        TvSettingsNote(message, tone = TvDanger, modifier = Modifier.padding(start = 56.dp))
                    }
                }
            }
        }

        if (activeCount > 0) {
            item(key = "downloads-queue-controls") { TvSettingsSectionTitle("队列") }
            item(key = "downloads-pause-all") {
                TvSettingRow(
                    title = "全部暂停",
                    value = "",
                    stableId = "downloads:pause-all",
                    focusMemory = focusMemory,
                    onClick = {
                        // With nothing left running this row goes; focus moves to the last download.
                        shown.lastOrNull()?.let { focusMemory.requestFocus(focusScope, "downloads:item:${it.id}") }
                        manager.pauseMany(items.map { it.id })
                        status = TvSettingsNotice("已暂停全部下载")
                    },
                    icon = AppIcons.Pause,
                    focusScope = focusScope,
                    navigationRequester = navigationRequester,
                )
            }
        }
        if (items.any { it.status == DownloadStatus.Paused || it.status == DownloadStatus.Failed }) {
            item(key = "downloads-resume-all") {
                TvSettingRow(
                    title = "全部继续",
                    value = "",
                    stableId = "downloads:resume-all",
                    focusMemory = focusMemory,
                    onClick = {
                        // With nothing left stopped this row goes; focus moves to the last download.
                        shown.lastOrNull()?.let { focusMemory.requestFocus(focusScope, "downloads:item:${it.id}") }
                        manager.resumeMany(items.map { it.id })
                        status = TvSettingsNotice("已继续全部下载")
                    },
                    icon = AppIcons.Play,
                    focusScope = focusScope,
                    navigationRequester = navigationRequester,
                )
            }
        }

        item(key = "downloads-settings-toggle") {
            TvSettingRow(
                title = if (showSettings) "收起下载设置" else "下载设置",
                value = if (access.canManageServers) "Wi-Fi、容量与自动追更" else "请切换至家长资料管理",
                stableId = "downloads:settings-toggle",
                enabled = access.canManageServers,
                focusMemory = focusMemory,
                onClick = { if (access.canManageServers) showSettings = !showSettings },
                icon = AppIcons.Download,
                focusScope = focusScope,
                navigationRequester = navigationRequester,
            )
        }
        if (showSettings && access.canManageServers) {
            item(key = "downloads-section-settings") { TvSettingsSectionTitle("下载设置") }
            item(key = "downloads-budget") {
                TvSettingRow(
                    title = "离线视频容量上限",
                    value =
                        com.yfuse.core.offline
                            .offlineVideoBudgetLabel(policy.storageBudgetBytes),
                    stableId = "downloads:budget",
                    icon = AppIcons.Download,
                    focusMemory = focusMemory,
                    focusScope = focusScope,
                    navigationRequester = navigationRequester,
                    onClick = {
                        val options = com.yfuse.core.offline.offlineVideoBudgetOptions
                        val next = options[(options.indexOf(policy.storageBudgetBytes) + 1) % options.size]
                        manager.setDownloadBudget(
                            next,
                            policy.autoDownloadChargingOnly,
                            policy.windowStartMinute,
                            policy.windowEndMinute,
                        )
                    },
                )
            }
            item(key = "downloads-charging") {
                TvToggleRow(
                    title = "自动追更仅在充电时下载",
                    checked = policy.autoDownloadChargingOnly,
                    stableId = "downloads:charging",
                    icon = AppIcons.Download,
                    focusMemory = focusMemory,
                    focusScope = focusScope,
                    navigationRequester = navigationRequester,
                    onToggle = {
                        manager.setDownloadBudget(
                            policy.storageBudgetBytes,
                            it,
                            policy.windowStartMinute,
                            policy.windowEndMinute,
                        )
                    },
                )
            }
            item(key = "downloads-window") {
                TvSettingRow(
                    title = "允许下载时段",
                    value =
                        com.yfuse.core.offline.offlineDownloadWindowLabel(
                            policy.windowStartMinute,
                            policy.windowEndMinute,
                        ),
                    stableId = "downloads:window",
                    icon = AppIcons.Download,
                    focusMemory = focusMemory,
                    focusScope = focusScope,
                    navigationRequester = navigationRequester,
                    onClick = {
                        val options = com.yfuse.core.offline.offlineDownloadWindowOptions
                        val next =
                            options[
                                (options.indexOf(policy.windowStartMinute to policy.windowEndMinute) + 1) %
                                    options.size,
                            ]
                        manager.setDownloadBudget(
                            policy.storageBudgetBytes,
                            policy.autoDownloadChargingOnly,
                            next.first,
                            next.second,
                        )
                    },
                )
            }
            item(key = "downloads-wifi-only") {
                TvToggleRow(
                    title = "仅在 Wi-Fi 下下载",
                    checked = policy.wifiOnly,
                    stableId = "downloads:wifi-only",
                    focusMemory = focusMemory,
                    onToggle = manager::setWifiOnly,
                    icon = AppIcons.Cloud,
                    focusScope = focusScope,
                    subtitle = "有线连接的电视始终视为非计费网络",
                    navigationRequester = navigationRequester,
                )
            }
            item(key = "downloads-concurrent") {
                TvChoiceRow(
                    title = "同时下载数",
                    options = (1..MAX_CONCURRENT_OFFLINE_DOWNLOADS).toList(),
                    selected = policy.maxConcurrentDownloads.coerceIn(1, MAX_CONCURRENT_OFFLINE_DOWNLOADS),
                    label = { "$it 个" },
                    stableId = "downloads:concurrent",
                    focusMemory = focusMemory,
                    onSelect = manager::setMaxConcurrentDownloads,
                    icon = AppIcons.Collapse,
                    focusScope = focusScope,
                    navigationRequester = navigationRequester,
                )
            }
            item(key = "downloads-auto-delete") {
                TvToggleRow(
                    title = "看完后自动删除",
                    checked = policy.autoDeleteWatched,
                    stableId = "downloads:auto-delete",
                    focusMemory = focusMemory,
                    onToggle = manager::setAutoDeleteWatched,
                    icon = AppIcons.Close,
                    focusScope = focusScope,
                    subtitle = "播放到结尾后释放这一集占用的空间",
                    navigationRequester = navigationRequester,
                )
            }
            item(key = "downloads-auto-download") {
                TvToggleRow(
                    title = "自动下载新剧集",
                    checked = policy.autoDownloadEnabled,
                    stableId = "downloads:auto-download",
                    focusMemory = focusMemory,
                    onToggle = manager::setAutoDownloadEnabled,
                    icon = AppIcons.Series,
                    focusScope = focusScope,
                    subtitle = "已订阅的剧集更新后自动排入队列",
                    navigationRequester = navigationRequester,
                )
            }
            item(key = "downloads-storage") {
                TvSettingRow(
                    title = "下载位置",
                    value = policy.storageLabel ?: "应用私有空间",
                    stableId = "downloads:storage",
                    focusMemory = focusMemory,
                    onClick = {
                        // A television often has no document provider at all, so the picker can be
                        // absent rather than merely cancelled. Say so instead of failing silently.
                        runCatching { pickStorageDirectory() }
                            .onFailure { status = TvSettingsNotice("这台设备没有可用的文件选择器，将继续使用应用私有空间。", isError = true) }
                    },
                    icon = AppIcons.Server,
                    focusScope = focusScope,
                    subtitle = "选择 U 盘或外置硬盘上的目录，容量比机身空间大得多",
                    navigationRequester = navigationRequester,
                )
            }
            if (policy.storageTreeUri != null) {
                item(key = "downloads-storage-reset") {
                    TvSettingRow(
                        title = "恢复到应用私有空间",
                        value = "",
                        stableId = "downloads:storage-reset",
                        focusMemory = focusMemory,
                        onClick = {
                            manager.setStorageDirectory(null, null)
                            status = TvSettingsNotice("新的下载会写入应用私有空间")
                        },
                        icon = AppIcons.Refresh,
                        focusScope = focusScope,
                        subtitle = "已经下载到外置目录的文件不会移动",
                        navigationRequester = navigationRequester,
                    )
                }
            }
        }
    }

    pendingRemoval?.let { requested ->
        // The live entry, so a download that finishes while this is open is described as it now is.
        val media = items.firstOrNull { it.id == requested.id } ?: requested
        TvConfirmDialog(
            title = "删除离线内容？",
            message =
                when {
                    media.playable ->
                        "《${media.title}》占用的 ${formatBytes(media.totalBytes)} 会从这台电视上删除，之后要离线观看需重新下载。"
                    media.downloadedBytes > 0L ->
                        "《${media.title}》的下载会停止，已下载的 ${formatBytes(media.downloadedBytes)} 一并删除。"
                    else -> "《${media.title}》会移出下载队列。"
                },
            confirmLabel = "删除",
            focusScope = "downloads-remove",
            focusMemory = focusMemory,
            onConfirm = {
                pendingRemoval = null
                // The row goes with its buttons; hand focus to the row beside it first — below,
                // else above — or back to the filters.
                val index = shown.indexOfFirst { it.id == media.id }
                val moved =
                    listOfNotNull(shown.getOrNull(index + 1), shown.getOrNull(index - 1))
                        .any { focusMemory.requestFocus(focusScope, "downloads:item:${it.id}") }
                if (!moved) runCatching { firstRowRequester.requestFocus() }
                expandedId = null
                if (removing == null && component.personal.canAccessServer(media.serverId)) {
                    removing = media
                    scope.launch {
                        try {
                            val receipt = manager.removeWithReceipt(media.id)
                            if (receipt.id == media.id && component.personal.canAccessServer(media.serverId)) {
                                status = receipt.outcome.tvRemovalNotice(media.title)
                            }
                        } finally {
                            removing = null
                        }
                    }
                }
            },
            onDismiss = { pendingRemoval = null },
        )
    }

    offlineToPlay?.takeIf { it.playable && component.personal.canAccessServer(it.serverId) }?.let { offline ->
        val path = offline.localPath
        if (path != null) {
            PlayerLauncher(
                items =
                    listOf(
                        PlayerMediaItem(
                            id = offline.itemId,
                            url = offlinePlaybackUri(path),
                            transcodeUrl = offlinePlaybackUri(path),
                            title = offline.title,
                            serverId = offline.serverId,
                            externalSubtitleUri = offline.subtitlePath?.let(::offlinePlaybackUri),
                            externalSubtitleLanguage = offline.subtitleLanguage,
                        ),
                    ),
                startIndex = 0,
                startPositionMs = 0L,
                onLaunched = { offlineToPlay = null },
            )
        }
    }
}

private fun OfflineMedia.statusLabel(): String =
    when (status) {
        DownloadStatus.Queued -> "排队中"
        DownloadStatus.WaitingForWifi -> "等待 Wi-Fi"
        DownloadStatus.Downloading -> "下载中"
        DownloadStatus.Paused -> "已暂停"
        DownloadStatus.Completed -> "已完成"
        DownloadStatus.Failed -> "失败"
    }

private fun OfflineMedia.statusIcon() =
    when (status) {
        DownloadStatus.Completed -> AppIcons.Check
        DownloadStatus.Failed -> AppIcons.Info
        DownloadStatus.Paused -> AppIcons.Pause
        else -> AppIcons.Download
    }

private fun OfflineMedia.progressLabel(): String =
    when {
        status == DownloadStatus.Completed -> formatBytes(totalBytes)
        totalBytes > 0L -> {
            val percent = (downloadedBytes * 100 / totalBytes).coerceIn(0, 100)
            "$percent% · ${formatBytes(downloadedBytes)} / ${formatBytes(totalBytes)}"
        }
        downloadedBytes > 0L -> formatBytes(downloadedBytes)
        else -> "等待开始"
    }
