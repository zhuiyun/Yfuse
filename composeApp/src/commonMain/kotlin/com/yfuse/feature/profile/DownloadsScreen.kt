package com.yfuse.feature.profile

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.AppIcons
import com.yfuse.core.designsystem.AppShapes
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.Brand
import com.yfuse.core.designsystem.ConfirmDialog
import com.yfuse.core.designsystem.ContextualTip
import com.yfuse.core.designsystem.Dimens
import com.yfuse.core.designsystem.ErrorState
import com.yfuse.core.designsystem.FallbackImage
import com.yfuse.core.designsystem.GlassDialog
import com.yfuse.core.designsystem.GlassSurfaceRole
import com.yfuse.core.designsystem.ItemAction
import com.yfuse.core.designsystem.LocalAccentColors
import com.yfuse.core.designsystem.LocalAccessibilityOptions
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.MinTouchTarget
import com.yfuse.core.designsystem.Motion
import com.yfuse.core.designsystem.OverlayActionRow
import com.yfuse.core.designsystem.OverlayHeader
import com.yfuse.core.designsystem.OverlayOptionRow
import com.yfuse.core.designsystem.OverlayOptionSpacing
import com.yfuse.core.designsystem.PlatformBackHandler
import com.yfuse.core.designsystem.RollingNumber
import com.yfuse.core.designsystem.Section
import com.yfuse.core.designsystem.SelectionAction
import com.yfuse.core.designsystem.SelectionActionBar
import com.yfuse.core.designsystem.SelectionMark
import com.yfuse.core.designsystem.SettingRow
import com.yfuse.core.designsystem.SettingSegmentControl
import com.yfuse.core.designsystem.SettingTint
import com.yfuse.core.designsystem.SettingsCard
import com.yfuse.core.designsystem.SettingsDivider
import com.yfuse.core.designsystem.SwipeActionsRow
import com.yfuse.core.designsystem.SwitchRow
import com.yfuse.core.designsystem.TabBarInset
import com.yfuse.core.designsystem.Tips
import com.yfuse.core.designsystem.YfChip
import com.yfuse.core.designsystem.completionEdge
import com.yfuse.core.designsystem.controlBorder
import com.yfuse.core.designsystem.controlSurface
import com.yfuse.core.designsystem.coversAll
import com.yfuse.core.designsystem.dragSelect
import com.yfuse.core.designsystem.dragSelectRow
import com.yfuse.core.designsystem.floatingLightEnabled
import com.yfuse.core.designsystem.glass
import com.yfuse.core.designsystem.glassControlSurface
import com.yfuse.core.designsystem.glassSelection
import com.yfuse.core.designsystem.lightPool
import com.yfuse.core.designsystem.liquidGlass
import com.yfuse.core.designsystem.motionItem
import com.yfuse.core.designsystem.motionItems
import com.yfuse.core.designsystem.overlayAction
import com.yfuse.core.designsystem.pressable
import com.yfuse.core.designsystem.pressableTarget
import com.yfuse.core.designsystem.rememberDecorativePhase
import com.yfuse.core.designsystem.rememberDragSelectState
import com.yfuse.core.designsystem.rememberGlassSelectionStyle
import com.yfuse.core.designsystem.rememberThrottledValue
import com.yfuse.core.designsystem.selectingAll
import com.yfuse.core.designsystem.toggling
import com.yfuse.core.designsystem.touchTarget
import com.yfuse.core.offline.DownloadStatus
import com.yfuse.core.offline.OfflineIndexStatus
import com.yfuse.core.offline.OfflineMedia
import com.yfuse.core.offline.OfflineMediaManager
import com.yfuse.core.offline.OfflineQueueSummary
import com.yfuse.core.offline.departureIssue
import com.yfuse.core.offline.rememberDownloadNotificationAccess
import com.yfuse.core.offline.rememberOfflineStorageDirectoryPicker
import com.yfuse.core.offline.summarizeOfflineQueue
import com.yfuse.core.designsystem.ThemeIcon as Icon
import com.yfuse.core.designsystem.ThemeText as Text

/**
 * The page's own row rhythm, restated for the bars that share one lazy item.
 *
 * They cannot lean on the list's `Arrangement.spacedBy`: a collapsed reveal is zero-height but
 * still claims its share of it, so each bar owns the gap above itself and gives it back on the
 * way out.
 */
private val DownloadBarGap = 14.dp

/** What a right swipe does to a transfer: 暂停 what moves or waits, 继续 what is paused, 重试 what failed. */
internal enum class DownloadSwipe(
    val label: String,
) {
    Pause("暂停"),
    Resume("继续"),
    Retry("重试"),
}

/** Null for a finished download: there is nothing left to pause or resume. */
internal fun downloadSwipe(status: DownloadStatus): DownloadSwipe? =
    when (status) {
        DownloadStatus.Queued, DownloadStatus.WaitingForWifi, DownloadStatus.Downloading -> DownloadSwipe.Pause
        DownloadStatus.Paused -> DownloadSwipe.Resume
        DownloadStatus.Failed -> DownloadSwipe.Retry
        DownloadStatus.Completed -> null
    }

/**
 * 多选's bar for [selection], by the rule a row's own swipe follows: 暂停 takes what moves or waits,
 * 继续/重试 what is paused or failed, and each is handed only those ids; 删除 takes everything. A
 * button with nothing selected to act on stays, dimmed.
 */
internal fun downloadSelectionActions(
    selection: List<OfflineMedia>,
    onPause: (List<String>) -> Unit,
    onResume: (List<String>) -> Unit,
    onRemove: () -> Unit,
): List<SelectionAction> {
    fun ids(vararg swipes: DownloadSwipe) = selection.filter { downloadSwipe(it.status) in swipes }.map { it.id }
    val pausable = ids(DownloadSwipe.Pause)
    val resumable = ids(DownloadSwipe.Resume, DownloadSwipe.Retry)
    return listOf(
        SelectionAction(
            if (pausable.isNotEmpty()) "暂停 ${pausable.size} 项" else "暂停",
            enabled = pausable.isNotEmpty(),
            onClickLabel = "暂停所选下载",
        ) { onPause(pausable) },
        SelectionAction(
            if (resumable.isNotEmpty()) "继续/重试 ${resumable.size} 项" else "继续/重试",
            enabled = resumable.isNotEmpty(),
            onClickLabel = "继续或重试所选下载",
        ) {
            onResume(resumable)
        },
        SelectionAction(
            if (selection.isNotEmpty()) "删除 ${selection.size} 项" else "删除",
            enabled = selection.isNotEmpty(),
            destructive = true,
            onClickLabel = "删除所选下载",
            onClick = onRemove,
        ),
    )
}

/**
 * The deletes already handed to the manager that the list has to go on hiding. [leaving] maps each
 * id to the error its row carried when it went.
 *
 * The manager deletes on a queue of its own, a row at a time, and marks each row 已暂停 while its
 * files go, so a row stays hidden until it has left [items]: showing it again with the toast gone
 * brought a whole selection back as 已暂停, to vanish again one by one. A row still there with an
 * error it did not have is a delete that failed, and is let go so that it can say so.
 */
internal fun downloadsStillLeaving(
    leaving: Map<String, String?>,
    items: List<OfflineMedia>,
): Map<String, String?> {
    if (leaving.isEmpty()) return leaving
    val rows = items.associateBy(OfflineMedia::id)
    return leaving.filter { (id, error) ->
        val row = rows[id] ?: return@filter false
        row.error == null || row.error == error
    }
}

@Composable
internal fun DownloadsScreen(
    onBack: () -> Unit,
    onBrowse: () -> Unit,
    manager: OfflineMediaManager,
    onPlay: (OfflineMedia) -> Unit,
) {
    val palette = LocalPalette.current
    val accent = LocalAccentColors.current.accent
    val largeText = LocalDensity.current.fontScale >= 1.3f
    val personal =
        remember {
            org.koin.core.context.GlobalContext
                .get()
                .get<com.yfuse.core.personal.PersonalLibraryRepository>()
        }
    val access by personal.policy.collectAsState()
    val allItems by manager.items.collectAsState()
    val removals = com.yfuse.app.LocalRemovals.current
    val token = personal.scopeToken
    val hidden =
        removals.pending
            ?.takeIf { it.token == token }
            ?.downloads
            .orEmpty() + removals.leaving.keys
    val items =
        remember(allItems, access, hidden) {
            allItems.filter { access.allowsServer(it.serverId) && it.id !in hidden }
        }
    val wifiOnly by manager.wifiOnly.collectAsState()
    val policy by manager.policy.collectAsState()
    val autoDownloadRuleCount by manager.autoDownloadRuleCount.collectAsState()
    val operationError by manager.operationError.collectAsState()
    val indexStatus by manager.indexStatus.collectAsState()
    val notificationAccess = rememberDownloadNotificationAccess()
    val pickStorageDirectory =
        rememberOfflineStorageDirectoryPicker { treeUri, label ->
            if (personal.policy.value.canManageServers) manager.setStorageDirectory(treeUri, label)
        }
    var showSettings by remember { mutableStateOf(false) }
    var filter by rememberSaveable { mutableStateOf(DownloadFilter.All) }
    val sortMemory =
        remember {
            DownloadSortMemory(
                org.koin.core.context.GlobalContext
                    .get()
                    .get(),
            )
        }
    var sort by rememberSaveable { mutableStateOf(sortMemory.read()) }
    var sortOpen by remember { mutableStateOf(false) }
    // Its own flag rather than "anything selected": 多选 opens on an empty selection now, and
    // the mode has to survive having nothing ticked in it.
    var selecting by remember { mutableStateOf(false) }
    var selected by remember(token, filter) { mutableStateOf<Set<String>>(emptySet()) }
    // 长按拖选 (5.4), as 管理进度 has it: a finger held on a row turns 多选 on with that row ticked,
    // and moved up or down without lifting ticks every row it passes.
    val listState = rememberLazyListState()
    val sweep = rememberDragSelectState<String>()

    fun endSelection() {
        selecting = false
        selected = emptySet()
    }
    // A held finger enters 多选 without ever passing 完成, so 返回 leaves the mode before the page.
    PlatformBackHandler(enabled = selecting, onBack = ::endSelection)

    // Every delete on this page — a swipe, the action menu, the batch bar — goes through here.
    fun remove(ids: Set<String>) {
        removals.stage(personal, token, downloads = ids)
        selected = selected - ids
    }
    var confirmClearRules by remember { mutableStateOf(false) }

    val ordering = remember(items, sort) { items.map { it.orderingKey(sort) } }
    val shownIds = remember(ordering, filter, sort) { filterAndSortDownloads(items, filter, sort).map { it.id } }
    val shown =
        remember(items, shownIds) {
            val byId = items.associateBy { it.id }
            shownIds.mapNotNull(byId::get)
        }
    val selectedItems = shown.filter { it.id in selected }
    var confirmBatch by remember(token, filter) { mutableStateOf<List<OfflineMedia>>(emptyList()) }
    LaunchedEffect(shownIds) {
        selected = selected.intersect(shownIds.toSet())
        if (confirmBatch.any { it.id !in selected }) confirmBatch = emptyList()
    }

    fun removeSelected() {
        if (selectedItems.size > 1) {
            confirmBatch = selectedItems
        } else {
            remove(selectedItems.mapTo(linkedSetOf()) { it.id })
            endSelection()
        }
    }

    // The last download gone leaves nothing to select, and no 完成 on the page to leave by.
    LaunchedEffect(items.isEmpty()) { if (items.isEmpty()) endSelection() }
    val allShownSelected = selected.coversAll(shownIds)
    val summary = remember(ordering) { summarizeOfflineQueue(items) }
    val canPauseAll = summary.active > 0
    val canResumeAll = summary.paused > 0 || summary.failed > 0

    Box(Modifier.fillMaxSize()) {
        // The list over 多选's bar, which takes its height from the list's foot as it opens.
        Column(Modifier.fillMaxSize()) {
            LazyColumn(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .dragSelect(
                        state = sweep,
                        listState = listState,
                        keys = shownIds,
                        selection = selected,
                        // The sweep is also a way into 多选: the first row it ticks turns the mode on.
                        onSelectionChange = { swept ->
                            selected = swept
                            selecting = true
                        },
                        enabled = shownIds.isNotEmpty(),
                    ),
                state = listState,
                contentPadding = PaddingValues(top = SettingsHeaderTop, bottom = TabBarInset),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                motionItem {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(start = SettingsBackInset, end = Dimens.pageHorizontal),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SettingsBackButton(onBack = { if (selecting) endSelection() else onBack() })
                        Column(Modifier.padding(start = 10.dp).weight(1f)) {
                            Text("下载与离线库", style = AppTypography.section.strong, color = palette.text)
                            // One line, and only what is true. The header used to carry six counters
                            // over two wrapped lines, which on an empty queue was five zeros and a
                            // "0 B 离线文件" — the page opened by telling the reader nothing, at length.
                            Text(
                                if (selecting) {
                                    // What 多选's bar will act on, in place of the queue it acts in.
                                    "已选择 ${selectedItems.size} 项"
                                } else {
                                    when (indexStatus) {
                                        OfflineIndexStatus.Loading -> "正在读取下载记录…"
                                        OfflineIndexStatus.Failed -> "下载记录暂不可用"
                                        OfflineIndexStatus.Ready ->
                                            if (summary.total == 0) "管理本机离线内容" else downloadSummaryLine(summary)
                                    }
                                },
                                style = AppTypography.caption.medium,
                                color = palette.sub2,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        // Nothing to multi-select on an empty page.
                        AnimatedVisibility(
                            visible = items.isNotEmpty(),
                            enter = downloadRevealEnter(vertical = false),
                            exit = downloadRevealExit(vertical = false),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                // 多选 used to tick every download on the way in, so 多选 then 删除
                                // emptied the whole queue in two taps. It opens on nothing now, and
                                // ticking everything is its own step.
                                if (selecting) {
                                    Text(
                                        if (allShownSelected) "取消全选" else "全选",
                                        style = AppTypography.body.strong,
                                        color = accent,
                                        modifier =
                                            Modifier
                                                .pressable(
                                                    onClickLabel = if (allShownSelected) "取消选中" else "选中当前下载",
                                                ) {
                                                    selected = selected.selectingAll(shownIds)
                                                }.touchTarget()
                                                .padding(horizontal = 8.dp),
                                    )
                                }
                                Text(
                                    if (selecting) "完成" else "多选",
                                    style = AppTypography.body.strong,
                                    color = accent,
                                    modifier =
                                        Modifier
                                            .pressable(
                                                onClickLabel = if (selecting) "退出多选" else "进入多选",
                                            ) {
                                                selecting = !selecting
                                                selected = emptySet()
                                            }.touchTarget()
                                            .padding(horizontal = 8.dp),
                                )
                            }
                        }
                        if (!selecting) {
                            Box(
                                Modifier
                                    .size(48.dp)
                                    .glassControlSurface(GlassSurfaceRole.Clear, AppShapes.pill)
                                    .pressable(
                                        focusShape = AppShapes.pill,
                                        enabled = access.canManageServers,
                                        onClickLabel = if (showSettings) "收起下载设置" else "打开下载设置",
                                    ) { showSettings = !showSettings },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    AppIcons.Menu,
                                    contentDescription = "下载设置",
                                    tint = if (showSettings) accent else palette.sub,
                                    modifier = Modifier.size(21.dp),
                                )
                            }
                        }
                    }
                }

                operationError?.let { message ->
                    motionItem(key = "download-operation-error") {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = Dimens.pageHorizontal),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                message,
                                modifier = Modifier.weight(1f),
                                style = AppTypography.caption.medium,
                                color = palette.error,
                            )
                            Text(
                                "关闭",
                                style = AppTypography.caption.strong,
                                color = accent,
                                modifier =
                                    Modifier
                                        .pressable(
                                            onClick = manager::clearOperationError,
                                        ).touchTarget()
                                        .padding(8.dp),
                            )
                        }
                    }
                }

                if (showSettings && access.canManageServers) {
                    motionItem {
                        Section(title = "下载设置") {
                            SettingsCard {
                                SettingRow(
                                    title = "下载通知与实况通知",
                                    value = notificationAccess.label,
                                    embedded = true,
                                    onClick = notificationAccess.openSettings,
                                )
                                SettingsDivider()
                                SettingRow(
                                    title = "离线视频容量上限",
                                    value =
                                        com.yfuse.core.offline
                                            .offlineVideoBudgetLabel(policy.storageBudgetBytes),
                                    embedded = true,
                                    onClick = {
                                        val options = com.yfuse.core.offline.offlineVideoBudgetOptions
                                        val next =
                                            options[(options.indexOf(policy.storageBudgetBytes) + 1) % options.size]
                                        manager.setDownloadBudget(
                                            next,
                                            policy.autoDownloadChargingOnly,
                                            policy.windowStartMinute,
                                            policy.windowEndMinute,
                                        )
                                    },
                                )
                                SettingsDivider()
                                SwitchRow(
                                    "自动追更仅在充电时下载",
                                    policy.autoDownloadChargingOnly,
                                    embedded = true,
                                    onChange = {
                                        manager.setDownloadBudget(
                                            policy.storageBudgetBytes,
                                            it,
                                            policy.windowStartMinute,
                                            policy.windowEndMinute,
                                        )
                                    },
                                )
                                SettingsDivider()
                                SettingRow(
                                    title = "允许下载时段",
                                    value =
                                        com.yfuse.core.offline.offlineDownloadWindowLabel(
                                            policy.windowStartMinute,
                                            policy.windowEndMinute,
                                        ),
                                    embedded = true,
                                    onClick = {
                                        val options = com.yfuse.core.offline.offlineDownloadWindowOptions
                                        val window = policy.windowStartMinute to policy.windowEndMinute
                                        val next = options[(options.indexOf(window) + 1) % options.size]
                                        manager.setDownloadBudget(
                                            policy.storageBudgetBytes,
                                            policy.autoDownloadChargingOnly,
                                            next.first,
                                            next.second,
                                        )
                                    },
                                )
                                SettingsDivider()
                                SettingRow(
                                    title = "保存位置",
                                    value = policy.storageLabel ?: "应用内部存储",
                                    embedded = true,
                                    onClick = pickStorageDirectory,
                                    icon = AppIcons.Folder,
                                    iconTint = SettingTint.library,
                                )
                                if (policy.storageTreeUri != null) {
                                    SettingsDivider()
                                    SettingRow(
                                        title = "改回内部存储",
                                        value = "仅影响新下载",
                                        embedded = true,
                                        onClick = { manager.setStorageDirectory(null) },
                                    )
                                }
                                SettingsDivider()
                                SwitchRow(
                                    "仅 Wi-Fi 下载",
                                    wifiOnly,
                                    embedded = true,
                                    icon = AppIcons.Download,
                                    iconTint = SettingTint.downloads,
                                    onChange = manager::setWifiOnly,
                                )
                                SettingsDivider()
                                SwitchRow(
                                    "看完自动删除",
                                    policy.autoDeleteWatched,
                                    embedded = true,
                                    icon = AppIcons.Remove,
                                    iconTint = SettingTint.cache,
                                    onChange = manager::setAutoDeleteWatched,
                                )
                                SettingsDivider()
                                SwitchRow(
                                    "自动下载新集",
                                    policy.autoDownloadEnabled,
                                    embedded = true,
                                    icon = AppIcons.Refresh,
                                    iconTint = SettingTint.sync,
                                    onChange = manager::setAutoDownloadEnabled,
                                )
                                if (autoDownloadRuleCount > 0) {
                                    SettingsDivider()
                                    Column(
                                        Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 16.dp, vertical = 13.dp),
                                        verticalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Column {
                                            Text("追更保留数量", style = AppTypography.body.medium, color = palette.text)
                                            Text(
                                                "$autoDownloadRuleCount 条规则 · 每季最多保留",
                                                style = AppTypography.caption.regular,
                                                color = palette.sub2,
                                            )
                                        }
                                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            motionItems(listOf(1, 3, 5, 10)) { count ->
                                                YfChip(
                                                    label = count.toString(),
                                                    selected = policy.autoDownloadItemLimit == count,
                                                    onClickLabel = "每季保留 $count 集",
                                                    onClick = { manager.setAutoDownloadItemLimit(count) },
                                                )
                                            }
                                        }
                                    }
                                    SettingsDivider()
                                    SettingRow(
                                        title = "清除追更规则",
                                        value = "$autoDownloadRuleCount 条",
                                        embedded = true,
                                        onClick = { confirmClearRules = true },
                                    )
                                }
                                SettingsDivider()
                                Column(
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 13.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Column {
                                        Text("同时下载", style = AppTypography.body.medium, color = palette.text)
                                        Text("1–3 个任务", style = AppTypography.caption.regular, color = palette.sub2)
                                    }
                                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        motionItems((1..3).toList()) { count ->
                                            YfChip(
                                                label = count.toString(),
                                                selected = policy.maxConcurrentDownloads == count,
                                                onClickLabel = "同时下载 $count 个任务",
                                                onClick = { manager.setMaxConcurrentDownloads(count) },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // The two bars that exist only for part of the page's life share one lazy item, and
                // each carries its own gap inside its reveal. 多选's bar used to be a third; it is
                // under the list now (see [SelectionActionBar]), where opening it moves no row.
                //
                // They stay composed so they can collapse rather than being dropped, which is what made
                // the first download look like it shoved the page. One item rather than two because a
                // collapsed AnimatedVisibility is zero-height but still claims the list's 14dp of
                // Arrangement.spacedBy: as separate items, the commonest state of the page — every
                // download finished — would carry a permanent gap it has no row for.
                //
                // A plain item rather than a motionItem: its height is already being animated from the
                // inside, and animateItem's spring would spend every one of those frames chasing a
                // tween it cannot catch.
                item(key = "download-action-bars") {
                    Column(Modifier.fillMaxWidth()) {
                        AnimatedVisibility(
                            visible = items.isNotEmpty(),
                            enter = downloadRevealEnter(vertical = true),
                            exit = downloadRevealExit(vertical = true),
                        ) {
                            Column(
                                Modifier.fillMaxWidth().padding(horizontal = Dimens.pageHorizontal),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                DepartureCheck(items, manager, onPlay, token)
                                SettingSegmentControl(
                                    options = DownloadFilter.entries.map { it.label },
                                    selectedIndex = DownloadFilter.entries.indexOf(filter),
                                    expanded = true,
                                    onSelect = { filter = DownloadFilter.entries[it] },
                                )
                                Row(
                                    Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        "${shown.size} 项内容",
                                        style = AppTypography.caption.medium,
                                        color = palette.sub2,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Row(
                                        Modifier
                                            .pressable(onClickLabel = "更改排序，当前${sort.label}") { sortOpen = true }
                                            .touchTarget()
                                            .padding(start = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Text(sort.label, style = AppTypography.caption.medium, color = palette.sub)
                                        Icon(
                                            AppIcons.ChevronDown,
                                            null,
                                            tint = palette.sub,
                                            modifier = Modifier.size(14.dp),
                                        )
                                    }
                                }
                            }
                        }

                        if (summary.failed > 0) {
                            BatchAction(
                                "仅重试失败项（${summary.failed}）",
                                Modifier.fillMaxWidth().padding(horizontal = Dimens.pageHorizontal, vertical = 8.dp),
                            ) {
                                manager.resumeMany(items.filter { it.status == DownloadStatus.Failed }.map { it.id })
                            }
                        }
                        // Queue-wide actions, only while there is a queue to act on.
                        AnimatedVisibility(
                            visible = canPauseAll || canResumeAll,
                            enter = downloadRevealEnter(vertical = true),
                            exit = downloadRevealExit(vertical = true),
                        ) {
                            val queueActions =
                                Modifier
                                    .fillMaxWidth()
                                    .padding(
                                        top = DownloadBarGap,
                                        start = Dimens.pageHorizontal,
                                        end = Dimens.pageHorizontal,
                                    )
                            if (largeText) {
                                Column(queueActions, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    BatchAction("全部暂停", Modifier.fillMaxWidth(), enabled = canPauseAll) {
                                        manager.pauseMany(items.map { it.id })
                                    }
                                    BatchAction("全部继续/重试", Modifier.fillMaxWidth(), enabled = canResumeAll) {
                                        manager.resumeMany(items.map { it.id })
                                    }
                                }
                            } else {
                                Row(queueActions, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    BatchAction("全部暂停", Modifier.weight(1f), enabled = canPauseAll) {
                                        manager.pauseMany(items.map { it.id })
                                    }
                                    BatchAction("全部继续/重试", Modifier.weight(1f), enabled = canResumeAll) {
                                        manager.resumeMany(items.map { it.id })
                                    }
                                }
                            }
                        }
                    }
                }

                if (indexStatus == OfflineIndexStatus.Failed) {
                    // A failed read is not an empty list: say so, and offer the read again.
                    motionItem {
                        ErrorState(
                            message = "下载记录未能读取，请检查存储后重试",
                            onRetry = manager::retryIndex,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 28.dp),
                        )
                    }
                } else if (shown.isEmpty() && indexStatus == OfflineIndexStatus.Loading) {
                    motionItem {
                        com.yfuse.core.designsystem.PageLoadingSkeleton(
                            modifier = Modifier.semantics { contentDescription = "正在读取下载记录" },
                            rows = 3,
                            horizontalPadding = 0.dp,
                        )
                    }
                } else if (shown.isEmpty()) {
                    motionItem {
                        val emptyLibrary = items.isEmpty()
                        com.yfuse.core.designsystem.PageHint(
                            title =
                                when {
                                    emptyLibrary -> "暂无下载任务"
                                    else -> "当前筛选没有任务"
                                },
                            text =
                                when {
                                    emptyLibrary -> "打开影片详情，点“下载”保存到本机"
                                    else -> "重置筛选可查看全部下载任务"
                                },
                            icon = AppIcons.Download,
                            actionLabel =
                                when {
                                    emptyLibrary -> "浏览媒体库"
                                    else -> "重置筛选"
                                },
                            onAction = if (emptyLibrary) onBrowse else ({ filter = DownloadFilter.All }),
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 52.dp),
                        )
                    }
                } else {
                    motionItems(shown, key = { it.id }, contentType = { "download-task" }) { item ->
                        val removeItem = { remove(setOf(item.id)) }
                        // Right: the transfer's own next step. Left: 删除, undoable like the action menu.
                        // Selecting is its own mode, and a row being ticked does not also swipe.
                        SwipeActionsRow(
                            modifier =
                                Modifier
                                    .padding(horizontal = Dimens.pageHorizontal)
                                    .dragSelectRow(sweep, item.id),
                            tipId = Tips.SWIPE_ROW_DOWNLOADS,
                            leading =
                                downloadSwipe(item.status)?.let { swipe ->
                                    ItemAction(
                                        label = swipe.label,
                                        icon = if (swipe == DownloadSwipe.Pause) AppIcons.Pause else AppIcons.Play,
                                        id = "download.${swipe.name}",
                                    ) {
                                        when (swipe) {
                                            DownloadSwipe.Pause -> manager.pause(item.id)
                                            DownloadSwipe.Resume, DownloadSwipe.Retry -> manager.resume(item.id)
                                        }
                                    }
                                },
                            trailing =
                                ItemAction(
                                    label = "删除",
                                    icon = AppIcons.Close,
                                    destructive = true,
                                    undoable = true,
                                    id = "download.remove",
                                    onSelect = removeItem,
                                ),
                            enabled = !selecting,
                        ) { actions ->
                            DownloadTaskRow(
                                item = item,
                                selected = item.id in selected,
                                selectionMode = selecting,
                                onToggleSelected = { selected = selected.toggling(item.id) },
                                onStartSelection = {
                                    selected = selected + item.id
                                    selecting = true
                                },
                                onPlay = { onPlay(item) },
                                onPause = { manager.pause(item.id) },
                                onResume = { manager.resume(item.id) },
                                onRemove = removeItem,
                                modifier = actions,
                            )
                        }
                    }
                }
            }
            SelectionActionBar(
                visible = selecting,
                actions =
                    downloadSelectionActions(
                        selection = selectedItems,
                        onPause = manager::pauseMany,
                        onResume = manager::resumeMany,
                        onRemove = ::removeSelected,
                    ),
            )
        }

        // Once there are rows to swipe; the first swipe retires it.
        ContextualTip(
            id = Tips.SWIPE_ROW_DOWNLOADS,
            text = "左滑删除，右滑暂停或继续；长按一项后上下拖动可连续选择",
            active = shown.isNotEmpty() && !selecting,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = TabBarInset),
        )

        if (confirmBatch.isNotEmpty()) {
            val bytes = confirmBatch.sumOf { it.downloadedBytes.coerceAtLeast(0L) }
            ConfirmDialog(
                title = "删除 ${confirmBatch.size} 项下载？",
                message = "将从本机移除 ${formatDownloadBytes(bytes)}。撤销倒计时结束后需重新下载。",
                confirmLabel = "删除",
                destructive = true,
                onConfirm = {
                    val ids = confirmBatch.mapTo(linkedSetOf()) { it.id }
                    if (selectedItems.map { it.id }.toSet() == ids) remove(ids)
                    confirmBatch = emptyList()
                    endSelection()
                },
                onDismiss = { confirmBatch = emptyList() },
            )
        }
        if (sortOpen) {
            GlassDialog(onDismiss = { sortOpen = false }) {
                OverlayHeader(title = "下载排序", onClose = { sortOpen = false })
                Column(verticalArrangement = Arrangement.spacedBy(OverlayOptionSpacing)) {
                    DownloadSort.entries.forEach { option ->
                        OverlayOptionRow(
                            label = option.label,
                            selected = sort == option,
                            onClick =
                                overlayAction {
                                    sort = option
                                    sortMemory.write(option)
                                    sortOpen = false
                                },
                        )
                    }
                }
            }
        }

        if (confirmClearRules) {
            ConfirmDialog(
                title = "清除追更规则？",
                message = "$autoDownloadRuleCount 条追更规则会被清除，之后更新的剧集不再自动下载；已下载的内容会保留。",
                confirmLabel = "清除",
                destructive = true,
                onConfirm = {
                    manager.clearAutoDownloadRules()
                    confirmClearRules = false
                },
                onDismiss = { confirmClearRules = false },
            )
        }
    }
}

/**
 * The delete confirmation's title and message: how many downloads go and the space they hold.
 *
 * The space is what is on disk now — a transfer stopped halfway counts only what it has — and it
 * is left out when there is none, rather than promising to free "0 B".
 */
internal fun downloadRemovalCopy(items: List<OfflineMedia>): Pair<String, String> {
    val bytes = items.sumOf { it.downloadedBytes.coerceAtLeast(0L) }
    val single = items.singleOrNull()
    return if (single != null) {
        "删除下载？" to
            if (bytes > 0L) {
                "“${single.title}”的离线文件（${formatDownloadBytes(bytes)}）会从这台设备删除，不能撤销。"
            } else {
                "“${single.title}”的下载任务会被移除，不能撤销。"
            }
    } else {
        "删除 ${items.size} 项下载？" to
            if (bytes > 0L) {
                "选中的 ${items.size} 项下载共占用 ${formatDownloadBytes(bytes)}，删除后需要重新下载，不能撤销。"
            } else {
                "选中的 ${items.size} 项下载任务会被移除，不能撤销。"
            }
    }
}

/**
 * What the queue is doing right now, in one line and with the zeros left out.
 *
 * Counters that are zero are not information — they are five things to read before finding
 * out there is nothing to read. An idle page says so in three characters instead.
 */
internal fun downloadSummaryLine(summary: OfflineQueueSummary): String {
    if (summary.total == 0) return "还没有下载任务"
    val parts =
        buildList {
            if (summary.active > 0) add("${summary.active} 进行中")
            if (summary.paused > 0) add("${summary.paused} 已暂停")
            if (summary.failed > 0) add("${summary.failed} 失败")
            if (summary.retryScheduled > 0) add("${summary.retryScheduled} 待重试")
            if (summary.completed > 0) {
                add("${summary.completed} 已完成 · ${formatDownloadBytes(summary.completedBytes)}")
            }
        }
    return parts.joinToString(" · ").ifEmpty { "${summary.total} 项" }
}

/**
 * Controls that only exist while there is something to act on.
 *
 * They used to be present or absent between two frames, so choosing a filter or the first
 * selection made the page twitch. Now the surrounding row grows or collapses around them while
 * they fade. On [Motion.DISCLOSURE], which is what every other expand and collapse in the app
 * takes, so two of them on screen at once finish together. 减弱动态效果 keeps the state change
 * and drops the movement by running the same transition in zero time, rather than leaving an
 * animation the setting exists to remove.
 */
@Composable
private fun downloadRevealEnter(vertical: Boolean): EnterTransition {
    val duration = if (LocalAccessibilityOptions.current.reduceMotion) 0 else Motion.DISCLOSURE
    val fade = fadeIn(tween(duration, easing = Motion.Curve))
    return if (vertical) {
        fade + expandVertically(tween(duration, easing = Motion.Curve))
    } else {
        fade + expandHorizontally(tween(duration, easing = Motion.Curve))
    }
}

/** The closing half of [downloadRevealEnter]. */
@Composable
private fun downloadRevealExit(vertical: Boolean): ExitTransition {
    val duration = if (LocalAccessibilityOptions.current.reduceMotion) 0 else Motion.DISCLOSURE
    val fade = fadeOut(tween(duration, easing = Motion.Curve))
    return if (vertical) {
        fade + shrinkVertically(tween(duration, easing = Motion.Curve))
    } else {
        fade + shrinkHorizontally(tween(duration, easing = Motion.Curve))
    }
}

/** A queue-wide action, drawn as [SelectionActionBar]'s buttons are. */
@Composable
private fun BatchAction(
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val palette = LocalPalette.current
    Text(
        label,
        style = AppTypography.body.strong,
        color = if (enabled) LocalAccentColors.current.accent else palette.hint,
        textAlign = TextAlign.Center,
        modifier =
            modifier
                .pressableTarget(AppShapes.chip, enabled = enabled, onClickLabel = label, onClick = onClick)
                .glassControlSurface(GlassSurfaceRole.Regular, AppShapes.chip)
                .padding(horizontal = 11.dp, vertical = 7.dp),
    )
}

@Composable
private fun DownloadTaskRow(
    item: OfflineMedia,
    selected: Boolean,
    selectionMode: Boolean,
    onToggleSelected: () -> Unit,
    onStartSelection: () -> Unit,
    onPlay: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalPalette.current
    val accent = LocalAccentColors.current.accent
    val selection = rememberGlassSelectionStyle()
    var actionsOpen by remember(item.id) { mutableStateOf(false) }
    val swipe = downloadSwipe(item.status)
    val actionLabel = if (item.playable) "播放" else swipe?.label ?: "重试"
    val actionIcon =
        when {
            item.playable -> AppIcons.Play
            swipe == DownloadSwipe.Pause -> AppIcons.Pause
            swipe == DownloadSwipe.Retry -> AppIcons.Refresh
            else -> AppIcons.Download
        }
    val primaryAction =
        when {
            item.playable -> onPlay
            swipe == DownloadSwipe.Pause -> onPause
            else -> onResume
        }
    Column(
        modifier
            .fillMaxWidth()
            .pressable(
                role = if (selectionMode) Role.Checkbox else Role.Button,
                onClickLabel =
                    when {
                        !selectionMode -> "查看${item.title}的下载操作"
                        selected -> "取消选择"
                        else -> "选择"
                    },
                onClick =
                    if (selectionMode) {
                        onToggleSelected
                    } else {
                        { actionsOpen = true }
                    },
            ).semantics {
                if (selectionMode) {
                    this.selected = selected
                    stateDescription = if (selected) "已选择" else "未选择"
                } else {
                    onLongClick(label = "进入多选") {
                        onStartSelection()
                        true
                    }
                }
            }.heightIn(min = MinTouchTarget)
            .then(
                if (selected) {
                    Modifier.glassSelection(AppShapes.card, selection)
                } else {
                    Modifier
                        .glass(AppShapes.card, palette.card, palette.border)
                },
            ).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                Modifier
                    .width(56.dp)
                    .height(82.dp)
                    .clip(AppShapes.thumb)
                    .background(palette.card3),
                contentAlignment = Alignment.Center,
            ) {
                if (item.posterUrl.isNullOrBlank()) {
                    Icon(AppIcons.Movie, null, tint = palette.sub2, modifier = Modifier.size(27.dp))
                } else {
                    FallbackImage(
                        urls = listOf(item.posterUrl),
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                        progressive = false,
                    )
                }
                if (selectionMode) {
                    Box(
                        Modifier
                            .align(Alignment.TopStart)
                            .padding(4.dp)
                            .clip(CircleShape)
                            .background(palette.card)
                            .border(Dimens.hairline, palette.border, CircleShape)
                            .padding(2.dp),
                    ) {
                        SelectionMark(selected)
                    }
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    item.title,
                    style = AppTypography.body.strong,
                    color = palette.text,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val statusColor =
                    when {
                        item.status == DownloadStatus.Failed -> palette.error
                        item.nextRetryAt > 0L -> palette.warning
                        else -> palette.sub2
                    }
                Box(
                    Modifier.completionEdge(item.id, item.status == DownloadStatus.Completed),
                ) {
                    if (item.status == DownloadStatus.Downloading && item.totalBytes > 0L) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                if (item.totalBytes > 0L) {
                                    formatDownloadBytes(item.downloadedBytes) + " / " +
                                        formatDownloadBytes(item.totalBytes) + " · "
                                } else {
                                    "已下载 " +
                                        formatDownloadBytes(item.downloadedBytes)
                                },
                                style = AppTypography.caption.medium,
                                color = statusColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            if (item.totalBytes > 0L) DownloadPercent(item.progress, color = statusColor)
                        }
                    } else {
                        Text(
                            downloadStatusText(item),
                            style = AppTypography.caption.medium,
                            color = statusColor,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                // Keep the same row height while selecting so drag selection never shifts its targets.
                Row(
                    Modifier.fillMaxWidth().heightIn(min = MinTouchTarget),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (selectionMode) {
                        Text(
                            if (selected) "已选择" else "点按选择",
                            style = AppTypography.caption.medium,
                            color = if (selected) selection.contentColor else palette.sub2,
                        )
                    } else {
                        Row(
                            Modifier
                                .pressableTarget(
                                    AppShapes.pill,
                                    onClickLabel = "$actionLabel${item.title}",
                                    onClick = primaryAction,
                                ).liquidGlass(
                                    shape = AppShapes.pill,
                                    fill = palette.controlSurface,
                                    border = palette.controlBorder,
                                    over = palette.card,
                                    sheen = 0.72f,
                                ).padding(horizontal = 12.dp, vertical = 7.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(actionIcon, null, tint = accent, modifier = Modifier.size(16.dp))
                            Text(actionLabel, style = AppTypography.caption.strong, color = accent)
                        }
                        Spacer(Modifier.width(8.dp))
                        Box(
                            Modifier
                                .size(48.dp)
                                .pressable(onClickLabel = "更多下载操作") { actionsOpen = true },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(AppIcons.More, "更多下载操作", tint = palette.sub, modifier = Modifier.size(20.dp))
                        }
                    }
                }
            }
        }
        DownloadProgressTrack(item = item, accent = accent, trackColor = palette.border)
    }
    if (actionsOpen && !selectionMode) {
        GlassDialog(onDismiss = { actionsOpen = false }) {
            OverlayHeader(title = "下载操作", subtitle = item.title, onClose = { actionsOpen = false })
            Column(verticalArrangement = Arrangement.spacedBy(OverlayOptionSpacing)) {
                OverlayActionRow(
                    label = actionLabel,
                    onClick =
                        overlayAction {
                            actionsOpen = false
                            primaryAction()
                        },
                    leadingContent = { Icon(actionIcon, null, tint = accent, modifier = Modifier.size(20.dp)) },
                )
                OverlayActionRow(
                    label = "选择此任务",
                    onClick =
                        overlayAction {
                            actionsOpen = false
                            onStartSelection()
                        },
                )
                OverlayActionRow(
                    label = "删除下载",
                    description = "移除本机文件，可在提示中撤销",
                    destructive = true,
                    onClick =
                        overlayAction {
                            actionsOpen = false
                            onRemove()
                        },
                )
            }
        }
    }
}

/**
 * The 4dp track under a transfer. While bytes are moving a highlight flows along the filled
 * part, so a stalled download and a busy one no longer look the same; the fill itself eases
 * to each new value instead of stepping. On completion the track draws in to the left and
 * leaves a single green point, then that row simply has no track — rows that were already
 * complete when the list opened never show either.
 */
@Composable
private fun DownloadProgressTrack(
    item: OfflineMedia,
    accent: Color,
    trackColor: Color,
) {
    val completed = item.status == DownloadStatus.Completed
    val initiallyCompleted = remember(item.id) { completed }
    if (initiallyCompleted && completed) return
    val reduceMotion = LocalAccessibilityOptions.current.reduceMotion
    val progress =
        animateFloatAsState(
            targetValue = if (completed) 1f else item.progress.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f,
            animationSpec = Motion.settle(reduceMotion || item.status != DownloadStatus.Downloading),
            label = "downloadProgress",
        )
    val collapse =
        animateFloatAsState(
            targetValue = if (completed) 1f else 0f,
            animationSpec = tween(if (reduceMotion) 0 else Motion.DOWNLOAD_COMPLETE, easing = Motion.Curve),
            label = "downloadComplete",
        )
    val flowing =
        item.status == DownloadStatus.Downloading &&
            !reduceMotion &&
            !com.yfuse.core.designsystem.LocalMotionBudget.current.reduced &&
            !LocalAccessibilityOptions.current.glassEconomy &&
            LocalAccessibilityOptions.current.glassFlow
    val lit = flowing && floatingLightEnabled()
    val flow =
        rememberDecorativePhase(
            enabled = flowing,
            periodMillis = Motion.DOWNLOAD_FLOW,
            label = "downloadFlow",
        )
    Box(
        Modifier.fillMaxWidth().height(4.dp).drawWithCache {
            var cachedWidth = Float.NaN
            var cachedOutline: Outline? = null
            val path = Path()
            onDrawBehind {
                val amount = collapse.value.coerceIn(0f, 1f)
                val rtl = layoutDirection == LayoutDirection.Rtl
                val geometry = downloadTrackGeometry(size.width, progress.value, amount, rtl)
                if (lit && geometry.fillWidth > 0f) {
                    val x = geometry.fillLeft + if (rtl) 0f else geometry.fillWidth
                    lightPool(
                        accent,
                        androidx.compose.ui.geometry
                            .Offset(x, center.y),
                        11.dp.toPx(),
                        0.55f,
                    )
                }
                if (geometry.trackWidth > 0f) {
                    if (cachedWidth != geometry.trackWidth) {
                        cachedWidth = geometry.trackWidth
                        val outline =
                            AppShapes.track.createOutline(
                                Size(cachedWidth, size.height),
                                layoutDirection,
                                this,
                            )
                        cachedOutline = outline
                        path.reset()
                        when (outline) {
                            is Outline.Generic -> path.addPath(outline.path)
                            is Outline.Rectangle -> path.addRect(outline.rect)
                            is Outline.Rounded -> path.addRoundRect(outline.roundRect)
                        }
                    }
                    translate(left = geometry.trackLeft) {
                        drawOutline(checkNotNull(cachedOutline), trackColor)
                        clipPath(path) {
                            val fillLeft = geometry.fillLeft - geometry.trackLeft
                            drawRect(accent, Offset(fillLeft, 0f), Size(geometry.fillWidth, size.height))
                            if (flowing && geometry.fillWidth > 0f) {
                                val band = geometry.fillWidth * 0.35f
                                val head = fillLeft - band + (geometry.fillWidth + 2f * band) * flow.value
                                clipRect(left = fillLeft, right = fillLeft + geometry.fillWidth) {
                                    drawRect(
                                        Brush.horizontalGradient(
                                            0f to Color.Transparent,
                                            0.5f to Color.White.copy(alpha = 0.38f),
                                            1f to Color.Transparent,
                                            startX = head - band,
                                            endX = head,
                                        ),
                                    )
                                }
                            }
                        }
                    }
                }
                // The original completion dot occupies the 4dp start box and scales about its centre.
                val radius = size.height / 2f
                val centerX = if (rtl) size.width - radius else radius
                if (amount > 0f) drawCircle(Brand.Online, radius * amount, Offset(centerX, radius), alpha = amount)
            }
        },
    )
}

/**
 * How far a transfer is, as a figure that rolls up. A transfer reports every chunk it writes; the
 * figure moves at most ten times a second, so each roll can be read.
 */
@Composable
private fun DownloadPercent(
    progress: Float,
    color: Color,
) {
    val percent = rememberThrottledValue(((progress.takeIf { it.isFinite() } ?: 0f) * 100f).toInt().coerceIn(0, 99))
    RollingNumber(text = "$percent%", style = AppTypography.caption.medium, color = color)
}

private fun downloadStatusText(item: OfflineMedia): String =
    when (item.status) {
        DownloadStatus.Queued -> item.error ?: if (item.nextRetryAt > 0L) "等待自动重试" else "等待下载"
        DownloadStatus.WaitingForWifi -> "等待 Wi-Fi"
        DownloadStatus.Downloading -> "${formatDownloadBytes(
            item.downloadedBytes,
        )} / ${formatDownloadBytes(item.totalBytes)}"
        DownloadStatus.Paused -> "已暂停 · ${formatDownloadBytes(item.downloadedBytes)}"
        DownloadStatus.Completed ->
            item.error?.let { "已完成 · $it" }
                ?: "已完成 · ${formatDownloadBytes(item.downloadedBytes)}"
        DownloadStatus.Failed -> item.error ?: "下载失败，可点按重试"
    }

internal fun formatDownloadBytes(value: Long): String =
    when {
        value >= 1024L * 1024L * 1024L -> "${(value / 1024.0 / 1024.0 / 1024.0 * 10).toInt() / 10.0} GB"
        value >= 1024L * 1024L -> "${value / 1024L / 1024L} MB"
        value >= 1024L -> "${value / 1024L} KB"
        else -> "$value B"
    }

@Composable
private fun DepartureCheck(
    items: List<OfflineMedia>,
    manager: OfflineMediaManager,
    play: (OfflineMedia) -> Unit,
    token: Any?,
) {
    var open by remember(token) { mutableStateOf(false) }
    val signature = items.map { listOf(it.id, it.downloadRevision, it.status, it.localPath, it.subtitlePath) }
    var checked by remember(token, open, signature) { mutableStateOf<Map<String, String?>?>(null) }
    androidx.compose.material3.TextButton(onClick = { open = !open }) {
        Text(if (open) "收起检查" else "出门前检查", color = LocalAccentColors.current.accent)
    }
    if (!open) return
    androidx.compose.runtime.LaunchedEffect(token, signature) {
        checked =
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                items.associate { it.id to manager.departureIssue(it) }
            }
    }
    val gaps =
        remember(signature) {
            com.yfuse.core.offline
                .downloadGaps(items)
        }
    val results = checked
    val palette = LocalPalette.current
    Text(
        if (results == null) {
            "正在检查本机文件…"
        } else {
            "${results.values.count { it == null }} / ${items.size} 项文件可读 · 仅检查已加入队列的内容。授权有效期及解码需断网试播确认。"
        },
        style = AppTypography.caption.reading,
        color = palette.sub,
    )
    if (results != null) {
        androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxWidth().height(192.dp)) {
            items(items.size) { index ->
                val item = items[index]
                val issue = results[item.id]
                androidx.compose.material3.TextButton(enabled = issue == null, onClick = { play(item) }) {
                    Text(
                        "${item.title} · ${issue ?: "文件可读，点此试播"}" + gaps[item.id]?.let { " · $it" }.orEmpty(),
                        color = if (issue == null) LocalAccentColors.current.accent else LocalPalette.current.sub,
                        style = AppTypography.caption.medium,
                    )
                }
            }
        }
    }
}
