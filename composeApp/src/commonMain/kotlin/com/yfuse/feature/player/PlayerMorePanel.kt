package com.yfuse.feature.player

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yfuse.core.data.Anime4KMode
import com.yfuse.core.data.PlaybackPreferences
import com.yfuse.core.designsystem.AppIcons
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.LocalAccentColors
import com.yfuse.core.designsystem.Motion
import com.yfuse.core.designsystem.RollingNumber
import com.yfuse.core.designsystem.SegmentedRow
import com.yfuse.core.designsystem.floatingLightEnabled
import com.yfuse.core.designsystem.lightPool
import com.yfuse.core.designsystem.overlayAction
import com.yfuse.core.designsystem.pressable
import com.yfuse.core.handoff.HandoffController
import com.yfuse.core.model.MediaSpecBadge
import com.yfuse.core.model.ShortDramaMode
import org.koin.core.context.GlobalContext
import com.yfuse.core.designsystem.ThemeIcon as Icon
import com.yfuse.core.designsystem.ThemeText as Text

/** 更多's levels: the list of destinations, and the page behind each of them. */
internal enum class AdvancedPage(
    val title: String,
) {
    Root("更多"),
    Playback("播放设置"),
    Picture("画面设置"),
    Gestures("手势设置"),
    SleepTimer("睡眠定时"),
    Media("媒体信息"),
    Bookmarks("时间书签"),
    Handoff("设备接力"),
}

internal val AdvancedPage.parentPage: AdvancedPage
    get() =
        when (this) {
            AdvancedPage.Picture, AdvancedPage.Gestures, AdvancedPage.SleepTimer -> AdvancedPage.Playback
            else -> AdvancedPage.Root
        }

/**
 * 更多 — the [AdvancedPage.Root] list and the page behind whichever row was opened.
 *
 * [advancedPage] is the shell's, keyed on the popup kind, so the level is forgotten whenever another
 * key takes the popup over and 更多 always opens on its list.
 */
@Composable
internal fun MorePanel(
    onBack: () -> Unit,
    advancedPage: AdvancedPage,
    onAdvancedPage: (AdvancedPage) -> Unit,
    reduceMotion: Boolean,
    state: PlaybackState,
    /** The live timeline, read by 媒体信息 alone; see [SettingsPanel]. */
    playback: State<PlaybackState>,
    /** Bumped by the native disc session; 播放设置 reads it so its disc rows follow that session. */
    discNavigationRevision: State<Long>,
    containerLabel: String?,
    transcodeLabel: String?,
    transcodeActive: Boolean,
    onTranscode: () -> Unit,
    onResetAdaptiveLearning: () -> Unit,
    /** 播放问题说明与诊断导出; the dialog belongs to the shell, which outlives this page. */
    onOpenProblem: () -> Unit,
    onNextDiscTitle: () -> Unit,
    onNextDiscChapter: () -> Unit,
    onShowDiscMenu: () -> Unit,
    onExternalPlayer: (() -> Unit)?,
    onLock: () -> Unit,
    onOpenGestureHelp: () -> Unit,
    watch: WatchRoomState,
    onOpenWatchTogether: () -> Unit,
    versions: List<Pair<String, String>>,
    versionBadges: Map<String, List<MediaSpecBadge>> = emptyMap(),
    selectedVersionId: String?,
    onSelectVersion: (String) -> Unit,
    sleepTimer: SleepTimerState,
    sleepTimerActions: SleepTimerActions,
    ambientLightEnabled: Boolean,
    onToggleAmbientLight: () -> Unit,
    autoNextEnabled: Boolean,
    onToggleAutoNext: () -> Unit,
    /** This series' 短剧模式, or null outside a series. */
    shortDramaMode: ShortDramaMode?,
    onSelectShortDramaMode: (ShortDramaMode) -> Unit,
    bookmarks: PlaybackBookmarkPanelState,
    bookmarkActions: PlaybackBookmarkActions,
) {
    // Going a level deeper and coming back is this panel's own transition. The travel is
    // resolved to pixels up here because a transition spec is not a composable and cannot
    // read the density itself.
    val density = LocalDensity.current
    val pushTravelPx = with(density) { Motion.pushOffset.roundToPx() }
    val popTravelPx = with(density) { Motion.popOffset.roundToPx() }
    val diagnostics = state.diagnostics
    AdvancedPageHost(
        page = advancedPage,
        reduceMotion = reduceMotion,
        pushTravelPx = pushTravelPx,
        popTravelPx = popTravelPx,
        header = { page ->
            if (page == AdvancedPage.Root) {
                PanelHeading(page.title)
            } else {
                PopupBackLabel(
                    title = page.title,
                ) { onBack() }
            }
        },
    ) { page ->
        when (page) {
            AdvancedPage.Bookmarks -> {
                PlaybackBookmarkPanel(bookmarks, bookmarkActions)
            }
            AdvancedPage.Handoff -> {
                PlayerDeviceHandoffPanel(watch.connected)
            }
            AdvancedPage.Root -> {
                val television = LocalTelevisionChrome.current
                val entries =
                    buildList<Triple<String, ImageVector, () -> Unit>> {
                        add(Triple("设备接力", AppIcons.Cast) { onAdvancedPage(AdvancedPage.Handoff) })
                        add(Triple("时间书签", AppIcons.Bookmark) { onAdvancedPage(AdvancedPage.Bookmarks) })
                        add(Triple("媒体信息", AppIcons.Info) { onAdvancedPage(AdvancedPage.Media) })
                        add(Triple("播放设置", AppIcons.Grid) { onAdvancedPage(AdvancedPage.Playback) })
                        if (!television) {
                            add(Triple("手势与快捷键", AppIcons.Gesture) { onAdvancedPage(AdvancedPage.Gestures) })
                        }
                        add(Triple("画面设置", AppIcons.Movie) { onAdvancedPage(AdvancedPage.Picture) })
                        add(Triple("睡眠定时", AppIcons.Pause) { onAdvancedPage(AdvancedPage.SleepTimer) })
                        add(Triple("问题诊断", AppIcons.Info, onOpenProblem))
                    }
                entries.chunked(2).forEach { pair ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        pair.forEach { (label, image, choose) ->
                            Row(
                                Modifier
                                    .weight(
                                        1f,
                                    ).playerChoiceFeedback(
                                        false,
                                        onClick = choose,
                                    ).padding(horizontal = 6.dp, vertical = 5.dp),
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(image, null, tint = PlayerChoiceMint, modifier = Modifier.size(15.dp))
                                Text(
                                    label,
                                    style = AppTypography.caption.medium,
                                    color = Color.White,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
                if (transcodeLabel != null) OptionRow(transcodeLabel, transcodeActive, onClick = onTranscode)
            }

            AdvancedPage.Playback -> {
                // Native HDMV provides menu and angle information in addition to chapters:
                // it owns menu/angle state and is pushed from libbluray callbacks.
                // Observing the revision the shell collects makes menu availability and
                // activation visible immediately without polling the native session.
                @Suppress("UNUSED_VARIABLE")
                val observedDiscNavigationRevision = discNavigationRevision.value
                val activeDisc = ActiveDiscNavigation.navigation
                val disc =
                    if (ActiveDiscNavigation.isBound && activeDisc.available) {
                        activeDisc
                    } else {
                        state.discNavigation
                    }
                if (disc.available) {
                    GroupLabel("${disc.kind.label}导航")
                    if (disc.effectiveTitleCount > 1) {
                        if (ActiveDiscNavigation.isBound) {
                            GroupLabel("标题 / Playlist")
                            disc.titleOptions.forEach { title ->
                                val authored = title.title?.trim()?.takeIf(String::isNotEmpty)
                                val playlist = title.playlistLabel
                                val authoredIsPlaylist =
                                    authored?.contains(".mpls", ignoreCase = true) == true ||
                                        authored?.contains("mpls/", ignoreCase = true) == true ||
                                        authored?.contains("mpls\\", ignoreCase = true) == true
                                val label =
                                    listOfNotNull(
                                        authored?.takeUnless { authoredIsPlaylist }
                                            ?: playlist
                                            ?: "标题 ${title.index + 1}",
                                        playlist?.takeUnless {
                                            authoredIsPlaylist ||
                                                it == authored
                                        },
                                        "默认".takeIf { title.isDefault },
                                    ).joinToString(" · ")
                                OptionRow(
                                    label = label,
                                    selected = title.index == disc.selectedTitleIndex,
                                    onClick = { ActiveDiscNavigation.selectTitle(title.index) },
                                )
                            }
                        } else {
                            OptionRow(
                                listOfNotNull(
                                    disc.selectedTitle?.label,
                                    "${disc.selectedTitleIndex + 1} / ${disc.effectiveTitleCount}",
                                ).joinToString(" · "),
                                false,
                                onClick = onNextDiscTitle,
                            )
                        }
                    }
                    if (disc.effectiveChapterCount > 1) {
                        if (ActiveDiscNavigation.isBound) {
                            GroupLabel("章节")
                            disc.chapterOptions.forEach { chapter ->
                                OptionRow(
                                    label =
                                        listOfNotNull(chapter.timeLabel, chapter.label)
                                            .joinToString(" · "),
                                    selected = chapter.index == disc.selectedChapterIndex,
                                    onClick = { ActiveDiscNavigation.selectChapter(chapter.index) },
                                )
                            }
                        } else {
                            val chapterPosition =
                                "${disc.selectedChapterIndex + 1} / " +
                                    "${disc.effectiveChapterCount}"
                            OptionRow(
                                listOfNotNull(
                                    disc.selectedChapter?.timeLabel,
                                    disc.selectedChapter?.label,
                                    chapterPosition,
                                ).joinToString(" · "),
                                false,
                                onClick = onNextDiscChapter,
                            )
                        }
                    }
                    if (disc.effectiveAngleCount > 1 && ActiveDiscNavigation.isBound) {
                        GroupLabel("多视角")
                        disc.angleOptions.forEach { angle ->
                            OptionRow(
                                label = angle.label,
                                selected = angle.index == disc.selectedAngleIndex,
                                onClick = { ActiveDiscNavigation.selectAngle(angle.index) },
                            )
                        }
                    }
                    if (disc.menuSupported) {
                        val menuSlow by ActiveDiscNavigation.menuSlow.collectAsState()
                        OptionRow(
                            if (menuSlow) "光盘菜单读取中…" else "打开光盘菜单",
                            disc.menuActive,
                            onClick = {
                                if (
                                    !ActiveDiscNavigation.sendMenuCommand(
                                        com.yfuse.core.playback.PlaybackDiscMenuCommand.ShowMenu,
                                    )
                                ) {
                                    onShowDiscMenu()
                                }
                            },
                        )
                    }
                }
                val animePreferences = remember { GlobalContext.get().get<PlaybackPreferences>() }
                // The same switch as 设置 → 播放; the episode playing follows it at once.
                PopupToggleHeader(
                    label = "自动播放下一集 · 全局",
                    checked = autoNextEnabled,
                    onToggle = onToggleAutoNext,
                )
                // The same switch as 设置 → 播放 as well; it decides what the next screen-off does.
                val backgroundAudio by animePreferences.backgroundAudio.collectAsState()
                PopupToggleHeader(
                    label = "熄屏继续播放声音",
                    checked = backgroundAudio,
                    onToggle = { animePreferences.setBackgroundAudio(!backgroundAudio) },
                )
                LocalPlayerAbLoop.current?.let { abLoop ->
                    AbLoopPanelSection(abLoop) { playback.value.positionMs }
                }
                shortDramaMode?.let { mode ->
                    GroupLabel("短剧模式")
                    SegmentedRow(
                        options = ShortDramaMode.entries.map(ShortDramaMode::label),
                        selectedIndex = mode.ordinal,
                        onSelect = { onSelectShortDramaMode(ShortDramaMode.entries[it]) },
                    )
                    Text(
                        "只对本剧生效，同一文件夹里的视频算作一部。自动：竖版画面竖屏播放；" +
                            "短剧：始终竖屏，在画面中间上下滑切集；普通剧集：始终横屏。",
                        style = AppTypography.caption.regular,
                        color = Color.White.copy(alpha = 0.6f),
                    )
                }
                // A remote has no touches to lock out.
                if (!LocalTelevisionChrome.current) {
                    OptionRow("锁定控制", false, onClick = overlayAction(onLock))
                }
                onExternalPlayer?.let { open ->
                    OptionRow("使用外部播放器", false, onClick = overlayAction(open))
                }
                if (watch.available || watch.connected) {
                    OptionRow(
                        if (watch.connected) {
                            "一起看 · ${watch.roomCode.orEmpty()}"
                        } else {
                            "一起看"
                        },
                        watch.connected,
                        onClick = overlayAction(onOpenWatchTogether),
                    )
                }
                if (versions.size > 1) {
                    var versionsOpen by remember { mutableStateOf(false) }
                    PanelLink("播放版本", versions.firstOrNull { it.first == selectedVersionId }?.second.orEmpty()) {
                        versionsOpen =
                            !versionsOpen
                    }
                    if (versionsOpen) {
                        versions.forEach { (id, label) ->
                            OptionRow(
                                label,
                                id == selectedVersionId,
                                onClick = overlayAction { onSelectVersion(id) },
                                specBadges = versionBadges[id].orEmpty(),
                            )
                        }
                    }
                }
                PopupDivider()
                PopupMenuRow(
                    icon = AppIcons.Movie,
                    title = "画面设置",
                    subtitle = "画质增强、帧率与氛围光",
                    onClick = { onAdvancedPage(AdvancedPage.Picture) },
                )
                PopupMenuRow(
                    icon = AppIcons.Pause,
                    title = "睡眠定时",
                    subtitle = sleepTimer.displayLabel,
                    onClick = { onAdvancedPage(AdvancedPage.SleepTimer) },
                )
                if (!LocalTelevisionChrome.current) {
                    PopupMenuRow(
                        icon = AppIcons.Gesture,
                        title = "手势设置",
                        onClick = { onAdvancedPage(AdvancedPage.Gestures) },
                    )
                }
            }

            AdvancedPage.Picture -> {
                val animePreferences = remember { GlobalContext.get().get<PlaybackPreferences>() }
                val animeMode by animePreferences.anime4KMode.collectAsState()
                val showFrameRate by animePreferences.showFrameRate.collectAsState()
                if (!diagnostics.remoteCast) {
                    PanelPicker(
                        "画质增强",
                        Anime4KMode.entries.map {
                            it.label
                        },
                        animeMode.ordinal,
                    ) { animePreferences.setAnime4KMode(Anime4KMode.entries[it]) }
                    Text(
                        "下次播放生效，HDR 与杜比视界保留原始输出",
                        style = AppTypography.caption.regular,
                        color = PlayerVideoPalette.sub,
                    )
                }
                GroupLabel("画面")
                PopupToggleHeader(
                    label = "显示帧率",
                    checked = showFrameRate,
                    onToggle = { animePreferences.setShowFrameRate(!showFrameRate) },
                )
                Text(
                    "显示页面绘制帧率及视频帧率",
                    style = AppTypography.caption.regular,
                    color = Color.White.copy(alpha = 0.6f),
                )
                // Stays open: the light is judged against the picture behind the panel.
                PopupToggleHeader(
                    label = "氛围光",
                    checked = ambientLightEnabled,
                    onToggle = onToggleAmbientLight,
                )
            }
            AdvancedPage.Gestures -> {
                val preferences = remember { GlobalContext.get().get<PlaybackPreferences>() }
                OptionRow("查看手势与快捷键说明", false, onClick = overlayAction(onOpenGestureHelp))
                PlayerGestureSettingsSection(preferences)
            }
            AdvancedPage.SleepTimer -> {
                val total = sleepTimer.selected.durationMs
                val remaining = sleepTimer.remainingMinutes
                if (total != null && remaining != null) {
                    val ratio = (remaining * 60000f / total.toFloat()).coerceIn(0f, 1f)
                    val tint = LocalAccentColors.current.accent
                    val lit = floatingLightEnabled()
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Canvas(Modifier.size(42.dp)) {
                            val stroke =
                                androidx.compose.ui.graphics.drawscope
                                    .Stroke(3.dp.toPx())
                            drawCircle(tint.copy(alpha = 0.2f), style = stroke)
                            drawArc(tint, -90f, 360f * ratio, false, style = stroke)
                            if (lit && ratio > 0f) {
                                val angle = (ratio * 2.0 - 0.5) * kotlin.math.PI
                                val point =
                                    androidx.compose.ui.geometry
                                        .Offset(kotlin.math.cos(angle).toFloat(), kotlin.math.sin(angle).toFloat())
                                lightPool(tint, center + point * (size.width / 2f), 9.dp.toPx(), 0.75f)
                            }
                        }
                        RollingNumber(sleepTimer.displayLabel, AppTypography.body.strong, color = tint)
                    }
                }
                if (watch.connected) {
                    GroupLabel(if (watch.isHost) "定时结束时暂停整个房间" else "定时结束时退出一起看并暂停本机")
                }
                CompactChoiceGrid(
                    SleepTimerOption.entries.map { it.label },
                    sleepTimer.selected.ordinal,
                    3,
                    highlighted = true,
                ) {
                    sleepTimerActions.onSelect(SleepTimerOption.entries[it])
                }
            }

            AdvancedPage.Media -> {
                // The one page in this panel that is a live readout:
                // it takes the timeline itself so the four that are not
                // stay off it.
                val liveDiagnostics = playback.value.diagnostics
                val ycoreDiagnostics = liveDiagnostics.engine.contains("YCore", ignoreCase = true)
                PopupMenuRow(
                    icon = AppIcons.Info,
                    title = "播放问题说明与诊断导出",
                    onClick = onOpenProblem,
                )
                containerLabel?.takeIf(String::isNotBlank)?.let { DiagnosticRow("容器", it) }
                if (ycoreDiagnostics) {
                    DiagnosticRow(
                        "YCore 管线",
                        liveDiagnostics.plannedRenderPath.ifBlank { "等待规划" },
                    )
                }
                DiagnosticRow("运行健康", liveDiagnostics.playbackHealth)
                DiagnosticRow(
                    "A/V 同步",
                    liveDiagnostics.avSyncOffsetMs?.let { offset ->
                        val signed = if (offset > 0L) "+$offset" else offset.toString()
                        "$signed ms · ${liveDiagnostics.avSyncMeasurement}"
                    } ?: liveDiagnostics.avSyncMeasurement,
                )
                DiagnosticRow("功耗估计", liveDiagnostics.powerProfile)
                DiagnosticRow("资源压力", liveDiagnostics.resourcePressure)
                DiagnosticRow("媒体探测", liveDiagnostics.mediaProbe)
                DiagnosticRow("历史基线", liveDiagnostics.performanceBaseline)
                DiagnosticRow(
                    "分辨率",
                    when {
                        liveDiagnostics.videoWidth > 0 && state.videoHeight > 0 ->
                            "${liveDiagnostics.videoWidth} × ${state.videoHeight}"
                        state.videoHeight > 0 -> "${state.videoHeight}P"
                        else -> "未知"
                    },
                )
                val videoFacts =
                    listOfNotNull(
                        liveDiagnostics.videoCodec.takeIf { it.isNotBlank() && it != "未知" }?.let(::codecReadoutLabel),
                        playback.value.dolbyVisionReadoutLabel()
                            ?: liveDiagnostics.dynamicRange.takeIf(String::isNotBlank)?.uppercase(),
                    )
                if (videoFacts.isNotEmpty()) DiagnosticRow("视频", videoFacts.joinToString(" · "))
                DiagnosticRow("码率", liveDiagnostics.bitrateBitsPerSecond.asBitrate())
                DiagnosticRow("实时网络", liveDiagnostics.networkBitsPerSecond.asBitrate())
                DiagnosticRow(
                    "前向缓冲",
                    maxOf(
                        liveDiagnostics.bufferedDurationMs,
                        liveDiagnostics.sourceBufferedMs,
                    ).asSeconds(),
                )
                DiagnosticRow("帧率", liveDiagnostics.frameRate.asFrameRate())
                DiagnosticRow(
                    "音频",
                    state.audioTracks.firstOrNull { it.selected }?.label
                        ?: liveDiagnostics.audioFormat.ifBlank { "未知" },
                )
                DiagnosticRow(
                    "字幕",
                    state.subtitleTracks.firstOrNull { it.selected }?.label ?: "未加载",
                )
                DiagnosticRow(
                    "播放内核",
                    listOf(
                        liveDiagnostics.engine,
                        liveDiagnostics.decoder.takeUnless { it.equals("no", ignoreCase = true) }.orEmpty(),
                    ).filter(String::isNotBlank).joinToString(" · "),
                )
                PopupDivider()
                Text(
                    "●  ${playback.value.playbackMethodReadoutLabel() ?: "实时播放"}",
                    style = AppTypography.caption.medium,
                    color = Color.White.copy(alpha = 0.58f),
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
                )
                liveDiagnostics.fallbackReason?.takeIf(String::isNotBlank)?.let { reason ->
                    DiagnosticRow("降级原因", reason)
                }
                liveDiagnostics.planningReason?.takeIf(String::isNotBlank)?.let { reason ->
                    DiagnosticRow("规划原因", reason)
                }
                if (ycoreDiagnostics) {
                    PopupDivider()
                    PopupMenuRow(
                        icon = AppIcons.Refresh,
                        title = "重置 YCore 学习数据",
                        subtitle = "清除本机故障记忆与性能基线",
                        onClick = onResetAdaptiveLearning,
                    )
                }
            }
        }
    }
}

/** Keeps the source Activity mounted while the user chooses a receiver. */
@Composable
private fun PlayerDeviceHandoffPanel(inWatchRoom: Boolean) {
    if (inWatchRoom) {
        DiagnosticRow("设备接力", "请先离开一起看房间，再接力个人播放")
        return
    }
    val controller = remember { runCatching { GlobalContext.get().getOrNull<HandoffController>() }.getOrNull() }
    if (controller == null) {
        DiagnosticRow("设备接力", "此播放环境暂未启用账号接力服务")
        return
    }
    val state by controller.state.collectAsState()
    if (state.devices.isEmpty()) DiagnosticRow("接力规则", "接收设备就绪后本机才会暂停")
    if (!state.online) DiagnosticRow("连接", state.connectionLabel)
    if (state.busy) {
        state.message?.let { DiagnosticRow("进度", it) }
        OptionRow("取消接力", selected = false, onClick = controller::cancelTransfer)
    } else {
        if (state.online && state.devices.isEmpty()) DiagnosticRow("在线设备", "暂未发现可接收的设备")
        state.devices.forEach { device ->
            PopupMenuRow(
                icon = AppIcons.Cast,
                title = device.name,
                detail = "接力 · ${device.platform}",
                onClick = { controller.send(device.sessionId) },
            )
        }
        state.message?.let { DiagnosticRow("结果", it) }
    }
    state.connectionError?.let { DiagnosticRow("连接提示", it) }
    state.error?.let { DiagnosticRow("接力提示", it) }
}

/**
 * 更多's two levels: the list of destinations, and the page behind one of them.
 *
 * The same gesture as a detail page opening, at panel scale — [Motion.PUSH] and [Motion.pushOffset]
 * going deeper, [Motion.POP] and [Motion.popOffset] coming back — so 返回 inside this panel reads
 * as 返回 everywhere else in the app rather than as the contents being replaced.
 */
@Composable
private fun AdvancedPageHost(
    page: AdvancedPage,
    reduceMotion: Boolean,
    pushTravelPx: Int,
    popTravelPx: Int,
    header: @Composable (AdvancedPage) -> Unit,
    content: @Composable ColumnScope.(AdvancedPage) -> Unit,
) {
    AnimatedContent(
        targetState = page,
        contentKey = { it },
        transitionSpec = {
            advancedPageTransform(
                popping = targetState == initialState.parentPage,
                reduceMotion = reduceMotion,
                pushTravelPx = pushTravelPx,
                popTravelPx = popTravelPx,
            )
        },
        modifier = Modifier.fillMaxWidth(),
        label = "player-advanced-page",
    ) { current ->
        Column(
            Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            header(current)
            Column(
                Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                content(current)
            }
        }
    }
}

private fun AnimatedContentTransitionScope<*>.advancedPageTransform(
    popping: Boolean,
    reduceMotion: Boolean,
    pushTravelPx: Int,
    popTravelPx: Int,
): ContentTransform {
    if (reduceMotion) {
        return (fadeIn(snap()) togetherWith fadeOut(snap())).using(null)
    }
    val transform =
        if (popping) {
            (
                fadeIn(tween(Motion.POP, easing = Motion.Curve)) +
                    slideInHorizontally(tween(Motion.POP, easing = Motion.Curve)) { -popTravelPx }
            ) togetherWith
                (
                    fadeOut(tween(Motion.POP, easing = Motion.Curve)) +
                        slideOutHorizontally(tween(Motion.POP, easing = Motion.Curve)) { popTravelPx }
                )
        } else {
            (
                fadeIn(tween(Motion.PUSH, easing = Motion.Curve)) +
                    slideInHorizontally(tween(Motion.PUSH, easing = Motion.Curve)) { pushTravelPx }
            ) togetherWith
                (
                    // One duration for the whole push, as the pop already does: the outgoing
                    // page used to finish fading a page-length before it finished moving.
                    fadeOut(tween(Motion.PUSH, easing = Motion.Curve)) +
                        slideOutHorizontally(tween(Motion.PUSH, easing = Motion.Curve)) { -pushTravelPx / 2 }
                )
        }
    // The two levels are nowhere near the same height, so the surface travels between them
    // instead of cutting — otherwise it changes shape under a page that is still arriving.
    return transform.using(SizeTransform(clip = true) { _, _ -> Motion.settle() })
}

@Composable
private fun PopupBackLabel(
    title: String,
    trailing: String? = null,
    onBack: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 32.dp)
            .pressable(onClick = onBack)
            .padding(horizontal = 3.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "‹  $title",
            style = AppTypography.body.strong,
            color = Color.White.copy(alpha = 0.90f),
        )
        trailing?.let {
            Text(
                it,
                style = AppTypography.caption.medium,
                color = Color.White.copy(alpha = 0.48f),
            )
        }
    }
}
