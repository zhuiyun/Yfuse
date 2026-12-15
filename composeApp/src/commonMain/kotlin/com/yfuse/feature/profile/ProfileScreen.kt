package com.yfuse.feature.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.arkivanov.decompose.extensions.compose.subscribeAsState
import com.arkivanov.mvikotlin.extensions.coroutines.states
import com.yfuse.app.LocalWideWindow
import com.yfuse.app.floatingNavigationContentInset
import com.yfuse.app.systemNavigationContentInset
import com.yfuse.backend.BackendAccess
import com.yfuse.core.account.AccountState
import com.yfuse.core.account.canUseWatchTogether
import com.yfuse.core.data.DanmakuSource
import com.yfuse.core.data.MediaVersionPreference
import com.yfuse.core.data.PortraitVideoOrientation
import com.yfuse.core.data.SourcePreheatMode
import com.yfuse.core.data.ThemePreferences
import com.yfuse.core.data.VideoCacheSize
import com.yfuse.core.data.YCoreBufferDuration
import com.yfuse.core.designsystem.ActionToast
import com.yfuse.core.designsystem.AppIconPreview
import com.yfuse.core.designsystem.AppIconVariant
import com.yfuse.core.designsystem.AppIcons
import com.yfuse.core.designsystem.AppShapes
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.BackdropState
import com.yfuse.core.designsystem.ConfirmDialog
import com.yfuse.core.designsystem.Dimens
import com.yfuse.core.designsystem.GlassDialog
import com.yfuse.core.designsystem.GlassEdge
import com.yfuse.core.designsystem.GlassProgressiveBlur
import com.yfuse.core.designsystem.GlassSearchField
import com.yfuse.core.designsystem.GlassSlider
import com.yfuse.core.designsystem.GlassSurfaceRole
import com.yfuse.core.designsystem.GlassToolbarCluster
import com.yfuse.core.designsystem.HapticSignal
import com.yfuse.core.designsystem.LocalAccentColors
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.LocalRouteVisible
import com.yfuse.core.designsystem.LocalSettingsLocator
import com.yfuse.core.designsystem.MIN_BACKGROUND_DIM
import com.yfuse.core.designsystem.MinTouchTarget
import com.yfuse.core.designsystem.MotionTheme
import com.yfuse.core.designsystem.OfficialNavDisplay
import com.yfuse.core.designsystem.OverlayHeader
import com.yfuse.core.designsystem.OverlayOptionRow
import com.yfuse.core.designsystem.OverlayOptionSpacing
import com.yfuse.core.designsystem.PageLoadingSkeleton
import com.yfuse.core.designsystem.ReportOverlayVisible
import com.yfuse.core.designsystem.ScrollToTopOnReselect
import com.yfuse.core.designsystem.Section
import com.yfuse.core.designsystem.SettingIconTile
import com.yfuse.core.designsystem.SettingRow
import com.yfuse.core.designsystem.SettingSegmentControl
import com.yfuse.core.designsystem.SettingTint
import com.yfuse.core.designsystem.SettingsCard
import com.yfuse.core.designsystem.SettingsDivider
import com.yfuse.core.designsystem.SettingsLocatorRequest
import com.yfuse.core.designsystem.SkeletonHandoff
import com.yfuse.core.designsystem.SplashAnimation
import com.yfuse.core.designsystem.SplashPreview
import com.yfuse.core.designsystem.StatusBarIconStyle
import com.yfuse.core.designsystem.SwitchRow
import com.yfuse.core.designsystem.WindowWidthTier
import com.yfuse.core.designsystem.YfChip
import com.yfuse.core.designsystem.backdropSource
import com.yfuse.core.designsystem.currentAppIconVariant
import com.yfuse.core.designsystem.glassControlSurface
import com.yfuse.core.designsystem.liquidGlass
import com.yfuse.core.designsystem.motionItem
import com.yfuse.core.designsystem.overlayAction
import com.yfuse.core.designsystem.pressable
import com.yfuse.core.designsystem.pressableTarget
import com.yfuse.core.designsystem.rememberBackdropState
import com.yfuse.core.designsystem.setAppIconVariant
import com.yfuse.core.designsystem.settingsSearchAnchor
import com.yfuse.core.designsystem.windowWidthTier
import com.yfuse.core.logging.AppLog
import com.yfuse.core.model.DecoderMode
import com.yfuse.core.model.StartupTab
import com.yfuse.core.offline.OfflineIndexStatus
import com.yfuse.core.offline.OfflineMedia
import com.yfuse.core.offline.offlinePlaybackUri
import com.yfuse.feature.player.PlayerLauncher
import com.yfuse.feature.player.PlayerMediaItem
import com.yfuse.feature.player.externalPlaybackItem
import com.yfuse.feature.player.externalStreamTitle
import com.yfuse.feature.player.speedLabel
import com.yfuse.feature.watch.WatchTogetherSettingsIntent
import kotlinx.coroutines.launch
import com.yfuse.core.designsystem.ThemeIcon as Icon
import com.yfuse.core.designsystem.ThemeText as Text

/** Which option sheet is open. Theme and glass style are answered in place on the root page. */
private enum class Sheet {
    StartupTab,
    MotionTheme,
    LoadingAnimation,
    PlayerTransition,
    ParticleLight,
    Background,
    PlaybackMode,
    MediaVersionPreference,
    Decoder,
    YCoreBufferDuration,
    DanmakuSource,
    DanmakuBlocked,
    SkipSegments,
    UserAgent,
    WatchTogether,
    WatchProfile,
    VideoCache,
    SourcePreheat,
    PortraitVideo,
    DefaultSpeed,
}

internal data class SettingsSearchDestination(
    val title: String,
    val summary: String,
    val keywords: String,
    val page: ProfilePage? = null,
    val opensServers: Boolean = false,
    val anchor: SettingsControlAnchor? = null,
    val icon: ImageVector,
    val tint: Color,
)

private val SettingsSearchDestinations =
    listOf(
        SettingsSearchDestination(
            "账号与同步",
            "登录、会话与加密同步",
            "账号 登录 会话 同步",
            ProfilePage.Account,
            icon = AppIcons.SettingsAccount,
            tint = SettingTint.account,
        ),
        SettingsSearchDestination(
            "我的片单",
            "想看、收藏与观看历史",
            "个人清单 最近观看 历史 收藏 想看",
            ProfilePage.Personal,
            icon = AppIcons.SettingsCollections,
            tint = SettingTint.library,
        ),
        SettingsSearchDestination(
            "观影统计",
            "本地观看时长、日历与回顾",
            "观影 统计 时长 天数 电影 剧集 日历 趋势 回顾",
            ProfilePage.ViewingStatistics,
            icon = AppIcons.SettingsStats,
            tint = SettingTint.general,
        ),
        SettingsSearchDestination(
            "家庭资料",
            "新建、切换与家长控制",
            "个人资料 家庭 儿童 PIN",
            ProfilePage.Family,
            icon = AppIcons.SettingsFamily,
            tint = SettingTint.account,
        ),
        SettingsSearchDestination(
            "同步状态与恢复",
            "个人内容与播放进度同步",
            "同步 状态 恢复",
            ProfilePage.Sync,
            icon = AppIcons.SettingsSync,
            tint = SettingTint.sync,
        ),
        SettingsSearchDestination(
            "设备接力",
            "在另一台设备继续观看",
            "设备 接力",
            ProfilePage.Handoff,
            icon = AppIcons.SettingsHandoff,
            tint = SettingTint.playback,
        ),
        SettingsSearchDestination(
            "Trakt",
            "播放记录、收藏与待看一键同步",
            "trakt 导入 上报 同步 收藏 待看 历史",
            ProfilePage.Trakt,
            icon = AppIcons.SettingsTrakt,
            tint = SettingTint.sync,
        ),
        SettingsSearchDestination(
            "服务器",
            "连接与切换媒体服务器",
            "服务器 emby jellyfin plex",
            opensServers = true,
            icon = AppIcons.SettingsServer,
            tint = SettingTint.servers,
        ),
        SettingsSearchDestination(
            "外观与交互",
            "主题、首页、动效与辅助功能",
            "外观 主题 背景 库页 轮播图 海报 字体 粒子 光效 动效 弹窗 动画 浮起 展开 回弹 透视 全息 扫描 空间 折叠 能量 边框 分层 悬浮 光圈 数字 重构 科幻 首页 Tab 组件 widget 布局",
            ProfilePage.Appearance,
            icon = AppIcons.SettingsAppearance,
            tint = SettingTint.appearance,
        ),
        SettingsSearchDestination(
            "播放",
            "版本偏好、画质、引擎、进度同步与跳过片头",
            "播放 版本 HDR 杜比 画质 解码 引擎 续播 进度 同步",
            ProfilePage.Playback,
            icon = AppIcons.SettingsPlayback,
            tint = SettingTint.playback,
        ),
        SettingsSearchDestination(
            "弹幕",
            "来源与屏蔽词",
            "弹幕 api 来源 屏蔽 过滤",
            ProfilePage.Danmaku,
            icon = AppIcons.SettingsDanmaku,
            tint = SettingTint.danmaku,
        ),
        SettingsSearchDestination(
            "下载",
            "下载任务与离线媒体库",
            "下载 离线 缓存",
            ProfilePage.Downloads,
            icon = AppIcons.SettingsDownload,
            tint = SettingTint.downloads,
        ),
        SettingsSearchDestination(
            "数据与诊断",
            "网络兼容、备份、缓存与诊断",
            "高级 网络 备份 缓存 诊断",
            ProfilePage.DataAndDiagnostics,
            icon = AppIcons.SettingsDiagnostics,
            tint = SettingTint.advanced,
        ),
    )

@Composable
fun ProfileScreen(component: ProfileComponent) {
    val focusManager = LocalFocusManager.current
    val state by component.store.states.collectAsState(component.store.state)
    val prefs = component.themePreferences
    val motionTheme by prefs.motionTheme.collectAsState()
    val particleLight by prefs.particleLight.collectAsState()
    val decoder by prefs.decoder.collectAsState()
    val autoNext by prefs.autoNext.collectAsState()
    val splashAnimation by prefs.splashAnimation.collectAsState()
    val startupTab by prefs.startupTab.collectAsState()
    val loadingAnimation by prefs.loadingAnimation.collectAsState()
    val playerTransition by prefs.playerTransition.collectAsState()
    val backgroundImage by prefs.backgroundImage.collectAsState()
    val backgroundDim by prefs.backgroundDim.collectAsState()
    var appIcon by remember { mutableStateOf(currentAppIconVariant()) }
    val videoCacheSize by component.playbackPreferences.videoCacheSize.collectAsState()
    val sourcePreheat by component.playbackPreferences.sourcePreheat.collectAsState()
    val portraitVideo by component.playbackPreferences.portraitVideoOrientation.collectAsState()
    val defaultSpeed by component.playbackPreferences.defaultSpeed.collectAsState()
    val yCoreBufferDuration by component.playbackPreferences.yCoreBufferDuration.collectAsState()
    val optimizationMode by component.playbackPreferences.optimizationMode.collectAsState()
    val mediaVersionPreference by component.playbackPreferences.mediaVersionPreference.collectAsState()
    val smartCrossServerSource by component.playbackPreferences.smartCrossServerSource.collectAsState()
    val detailThemeSong by component.playbackPreferences.detailThemeSong.collectAsState()
    val confirmBackExit by component.playbackPreferences.confirmBackExit.collectAsState()
    val backgroundAudio by component.playbackPreferences.backgroundAudio.collectAsState()
    val anonymousQoeSharing by component.playbackPreferences.anonymousQoeSharing.collectAsState()
    val progressSyncEnabled by component.dependencies.serverSyncManager.syncProgress
        .collectAsState()
    // The root's 一起看 row; the page and its two dialogs read the page's own store.
    val watchState by component.watchTogether.state.collectAsState()
    val watchNickname by component.watchTogetherPreferences.nickname.collectAsState()
    val danmakuSources by component.danmakuPreferences.sources.collectAsState()
    val danmakuActiveSourceId by component.danmakuPreferences.activeSourceId.collectAsState()
    val danmakuBlocked by component.danmakuPreferences.blockedWords.collectAsState()
    val skipTimesBySeries by component.skipSegmentPreferences.bySeries.collectAsState()
    val skipMode by component.skipSegmentPreferences.skipMode.collectAsState()
    val customUserAgent by component.userAgentPreferences.customValue.collectAsState()
    val offlineItems by component.offlineMedia.items.collectAsState()
    val offlineIndexStatus by component.offlineMedia.indexStatus.collectAsState()
    val accountState by component.account.state.collectAsState()
    val watchAvailable = accountState.canUseWatchTogether()
    // A child profile plays only what its servers allow. The player refuses an outside address
    // for it anyway; 打开链接 says so up front instead.
    val personalPolicy by component.personal.policy.collectAsState()

    var sheet by remember { mutableStateOf<Sheet?>(null) }
    var confirmClearCache by remember { mutableStateOf(false) }
    var confirmClearVideoCache by remember { mutableStateOf(false) }
    // Clearing a cache leaves nothing behind to look at — the row it was started from just
    // reads "0 B" afterwards, which is indistinguishable from a tap that did nothing. The
    // cache work has no store of its own, so the toast is posted where the work finishes.
    var notice by remember { mutableStateOf<String?>(null) }
    var imageCacheUsageBytes by remember { mutableStateOf<Long?>(null) }
    var videoCacheUsageBytes by remember { mutableStateOf<Long?>(null) }
    val pages by component.pages.subscribeAsState()
    var settingsQuery by rememberSaveable { mutableStateOf("") }
    var watchSignIn by rememberSaveable { mutableStateOf(false) }
    var settingsLocator by remember { mutableStateOf<SettingsLocatorRequest?>(null) }
    var settingsLocatorPage by remember { mutableStateOf<ProfilePage?>(null) }
    var offlineToPlay by remember { mutableStateOf<OfflineMedia?>(null) }
    val requestedDownload by component.requestedDownload.collectAsState()
    androidx.compose.runtime.LaunchedEffect(requestedDownload, offlineItems, offlineIndexStatus) {
        val id = requestedDownload ?: return@LaunchedEffect
        if (offlineIndexStatus == OfflineIndexStatus.Loading) return@LaunchedEffect
        component.requestedDownload.value = null
        val personal =
            org.koin.core.context.GlobalContext
                .get()
                .get<com.yfuse.core.personal.PersonalLibraryRepository>()
        offlineToPlay = offlineItems.firstOrNull { it.id == id && it.playable && personal.canAccessServer(it.serverId) }
    }
    var openLinkDialog by remember { mutableStateOf(false) }
    var linkLaunchError by remember { mutableStateOf<String?>(null) }
    var linkToPlay by remember { mutableStateOf<PlayerMediaItem?>(null) }
    val palette = LocalPalette.current
    val mainListState = rememberLazyListState()
    val rootBottomContentInset = floatingNavigationContentInset()
    ScrollToTopOnReselect(mainListState)
    val screenScope = rememberCoroutineScope()
    val frontPage = pages.active.configuration

    StatusBarIconStyle(darkIcons = !palette.isDark)
    val wide = LocalWideWindow.current
    ReportOverlayVisible(enabled = !wide && frontPage != ProfilePage.Root)

    LaunchedEffect(watchAvailable) {
        if (!watchAvailable) {
            if (sheet == Sheet.WatchTogether || sheet == Sheet.WatchProfile) sheet = null
            component.closeWatchTogetherPage()
        }
    }

    LaunchedEffect(frontPage, videoCacheSize) {
        if (frontPage == ProfilePage.DataAndDiagnostics) {
            imageCacheUsageBytes = component.imageCacheUsageBytes()
            videoCacheUsageBytes = component.videoCacheUsageBytes()
        }
    }

    val selectCategory: (ProfilePage) -> Unit = { page ->
        if (wide) component.selectCategory(page) else component.openPage(page)
    }
    LaunchedEffect(frontPage, watchAvailable, watchSignIn) {
        if (watchSignIn && frontPage == ProfilePage.Account && watchAvailable) {
            watchSignIn = false
            component.selectCategory(ProfilePage.WatchTogether)
        } else if (frontPage != ProfilePage.Account) {
            watchSignIn = false
        }
    }
    val settingsIndex: @Composable () -> Unit = {
        val indexPalette = LocalPalette.current
        val indexStatusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
        Box(Modifier.fillMaxSize()) {
            SkeletonHandoff(
                loading = !state.initialized,
                modifier = Modifier.fillMaxSize(),
                skeleton = { PageLoadingSkeleton() },
            ) {
                LazyColumn(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .imePadding()
                            .padding(top = indexStatusTop)
                            .clipToBounds(),
                    state = mainListState,
                    contentPadding =
                        PaddingValues(
                            top = Dimens.contentTop,
                            bottom = rootBottomContentInset,
                        ),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    // Every root item carries a stable key: the search results item above the
                    // sections comes and goes, and index keys would shift every section after it,
                    // dropping their state and replaying animateItem and skeleton arrival.
                    motionItem(key = "settings-search", contentType = "settings-search") {
                        Column(
                            Modifier.fillMaxWidth().padding(horizontal = Dimens.pageHorizontal),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text(
                                "设置",
                                style = AppTypography.display.medium,
                                color = LocalPalette.current.text,
                                modifier = Modifier.semantics { heading() },
                            )
                            SettingsSearchField(
                                value = settingsQuery,
                                onValueChange = { settingsQuery = it.take(60) },
                            )
                        }
                    }
                    if (settingsQuery.isNotBlank()) {
                        motionItem(
                            key = "settings-search-results",
                            contentType = "settings-search-results",
                        ) {
                            SettingsSearchResults(
                                query = settingsQuery,
                                onOpen = { page, anchor ->
                                    focusManager.clearFocus()
                                    settingsLocatorPage = page
                                    settingsLocator =
                                        anchor?.let {
                                            SettingsLocatorRequest(
                                                it.pageTitle,
                                                it.itemIndex,
                                                it.label,
                                            )
                                        }
                                    selectCategory(page)
                                },
                                onOpenServers = {
                                    focusManager.clearFocus()
                                    component.onOpenServers()
                                },
                            )
                        }
                    }
                    if (settingsQuery.isBlank()) {
                        motionItem(key = "appearance", contentType = "settings-section") {
                            SettingsMaterialEntry(
                                subtitle = if (palette.isDark) "深色外观" else "浅色外观",
                                onClick = { selectCategory(ProfilePage.Appearance) },
                            )
                        }

                        motionItem(key = "servers-and-account", contentType = "settings-section") {
                            Section(title = "服务器与账号") {
                                SettingsCard {
                                    if (BackendAccess.Default.enabled) {
                                        SettingRow(
                                            icon = AppIcons.SettingsAccount,
                                            iconTint = SettingTint.account,
                                            title = "账号与同步",
                                            value =
                                                when (val account = accountState) {
                                                    AccountState.Restoring -> "正在恢复"
                                                    is AccountState.RestoreFailed -> "连接失败 · 点此重试"
                                                    AccountState.SignedOut -> "未登录"
                                                    is AccountState.SignedIn -> account.session.user.nickname
                                                },
                                            embedded = true,
                                            onClick = { selectCategory(ProfilePage.Account) },
                                        )
                                        SettingsDivider()
                                    }
                                    SettingRow(
                                        icon = AppIcons.SettingsServer,
                                        iconTint = SettingTint.servers,
                                        title = "服务器",
                                        value =
                                            if (state.servers.isEmpty()) {
                                                "尚未连接"
                                            } else {
                                                val current = state.currentServer?.serverName
                                                "${state.servers.size} 台 · ${current ?: "未选择"}"
                                            },
                                        embedded = true,
                                        onClick = component.onOpenServers,
                                    )
                                }
                            }
                        }

                        motionItem(key = "personal-settings", contentType = "personal-settings") {
                            PersonalSettingsSection(
                                personal = component.personal,
                                onOpenContent = { selectCategory(ProfilePage.Personal) },
                                onOpenStatistics = { selectCategory(ProfilePage.ViewingStatistics) },
                                onOpenFamily = { selectCategory(ProfilePage.Family) },
                                onOpenHandoff = { selectCategory(ProfilePage.Handoff) },
                                onOpenTrakt = { selectCategory(ProfilePage.Trakt) },
                            )
                        }

                        motionItem(key = "playback", contentType = "settings-section") {
                            Section(title = "播放") {
                                SettingsCard {
                                    SettingRow(
                                        "播放设置",
                                        "${playbackSettingsSummary(optimizationMode, decoder)}",
                                        embedded = true,
                                        onClick = { selectCategory(ProfilePage.Playback) },
                                        icon = AppIcons.SettingsPlayback,
                                        iconTint = SettingTint.playback,
                                    )
                                    if (BackendAccess.Default.enabled) {
                                        SettingsDivider()
                                        SettingRow(
                                            "一起看",
                                            when {
                                                !watchAvailable -> "登录后使用"
                                                watchState.connected ->
                                                    "房间 ${watchState.roomCode.orEmpty()}"
                                                else -> "$watchNickname"
                                            },
                                            embedded = true,
                                            onClick = {
                                                watchSignIn = !watchAvailable
                                                selectCategory(
                                                    if (watchAvailable) {
                                                        ProfilePage.WatchTogether
                                                    } else {
                                                        ProfilePage.Account
                                                    },
                                                )
                                            },
                                            icon = AppIcons.SettingsWatchTogether,
                                            iconTint = SettingTint.watchTogether,
                                        )
                                    }
                                    SettingsDivider()
                                    SettingRow(
                                        "打开链接",
                                        if (personalPolicy.child) "儿童资料不可用" else "",
                                        embedded = true,
                                        onClick = {
                                            linkLaunchError = null
                                            openLinkDialog = true
                                        },
                                        icon = AppIcons.SettingsLink,
                                        iconTint = SettingTint.subtitle,
                                        enabled = !personalPolicy.child,
                                    )
                                    SettingsDivider()
                                    SettingRow(
                                        "弹幕设置",
                                        when (danmakuSources.size) {
                                            0 -> "未添加来源"
                                            else -> "${danmakuSources.size} 个来源"
                                        },
                                        embedded = true,
                                        onClick = { selectCategory(ProfilePage.Danmaku) },
                                        icon = AppIcons.SettingsDanmaku,
                                        iconTint = SettingTint.danmaku,
                                    )
                                    SettingsDivider()
                                    DownloadRow(
                                        value =
                                            when (offlineIndexStatus) {
                                                OfflineIndexStatus.Loading -> "正在读取…"
                                                OfflineIndexStatus.Failed -> "暂不可用"
                                                OfflineIndexStatus.Ready -> "${offlineItems.size} 项"
                                            },
                                        embedded = true,
                                        onClick = { selectCategory(ProfilePage.Downloads) },
                                    )
                                }
                            }
                        }

                        motionItem(key = "sync-and-data", contentType = "settings-section") {
                            Section(title = "同步与数据") {
                                SettingsCard {
                                    SettingRow("同步状态与恢复", embedded = true, onClick = {
                                        selectCategory(ProfilePage.Sync)
                                    }, icon = AppIcons.SettingsSync, iconTint = SettingTint.sync)
                                    SettingsDivider()
                                    SettingRow(
                                        "数据与诊断",
                                        embedded = true,
                                        onClick = { selectCategory(ProfilePage.DataAndDiagnostics) },
                                        icon = AppIcons.SettingsDiagnostics,
                                        iconTint = SettingTint.advanced,
                                    )
                                }
                            }
                        }

                        motionItem(key = "about", contentType = "settings-about") {
                            Section(title = "关于") {
                                AppUpdateTools()
                                AppVersionFooter()
                            }
                        }
                    }
                }
            }
            GlassProgressiveBlur(
                edge = GlassEdge.Top,
                backdrop = null,
                modifier = Modifier.align(Alignment.TopCenter),
                size = indexStatusTop + 14.dp,
                scrimColor = indexPalette.background,
            )
            GlassProgressiveBlur(
                edge = GlassEdge.Bottom,
                backdrop = null,
                modifier = Modifier.align(Alignment.BottomCenter),
                size = rootBottomContentInset,
                scrimColor = indexPalette.background,
            )
        }
    }

    Box(Modifier.fillMaxSize()) {
        SettingsPanes(wide = wide, index = settingsIndex) {
            OfficialNavDisplay(
                backStack = pages.items,
                onBack = component::closePage,
                contentKey = { it.configuration.name },
                modifier = Modifier.fillMaxSize(),
            ) { entry ->
                CompositionLocalProvider(
                    LocalSettingsLocator provides
                        settingsLocator?.takeIf {
                            entry.configuration == settingsLocatorPage
                        },
                ) {
                    val defaultDetail = wide && entry.configuration == ProfilePage.Root
                    when (val activePage = if (defaultDetail) ProfilePage.Appearance else entry.configuration) {
                        ProfilePage.Account ->
                            AccountSettingsScreen(
                                account = component.account,
                                forWatchTogether = watchSignIn,
                                onBack = component::closePage,
                                onOpenSessions = { component.openPage(ProfilePage.AccountSessions) },
                            )

                        ProfilePage.AccountSessions ->
                            AccountSessionsScreen(
                                account = component.account,
                                onBack = component::closePage,
                            )

                        ProfilePage.Playback ->
                            PlaybackSettingsScreen(
                                onBack = component::closePage,
                                optimizationMode = optimizationMode,
                                mediaVersionPreference = mediaVersionPreference,
                                autoNext = autoNext,
                                detailThemeSong = detailThemeSong,
                                confirmBackExit = confirmBackExit,
                                onConfirmBackExit = component.playbackPreferences::setConfirmBackExit,
                                backgroundAudio = backgroundAudio,
                                smartCrossServerSource = smartCrossServerSource,
                                progressSyncEnabled = progressSyncEnabled,
                                anonymousQoeSharing = anonymousQoeSharing,
                                videoCacheSize = videoCacheSize,
                                sourcePreheat = sourcePreheat,
                                skipSegments =
                                    if (skipTimesBySeries.isEmpty()) {
                                        "${skipMode.label} · 跟随服务器"
                                    } else {
                                        skipMode.label
                                    },
                                onPlaybackMode = { sheet = Sheet.PlaybackMode },
                                onMediaVersionPreference = { sheet = Sheet.MediaVersionPreference },
                                onOpenAdvanced = { component.openPage(ProfilePage.AdvancedPlayback) },
                                onAutoNext = prefs::setAutoNext,
                                onDetailThemeSong = component.playbackPreferences::setDetailThemeSong,
                                onBackgroundAudio = component.playbackPreferences::setBackgroundAudio,
                                onSmartCrossServerSource = component.playbackPreferences::setSmartCrossServerSource,
                                onProgressSync = component.dependencies.serverSyncManager::setProgress,
                                onAnonymousQoeSharing = component.playbackPreferences::setAnonymousQoeSharing,
                                onVideoCache = { sheet = Sheet.VideoCache },
                                onSourcePreheat = { sheet = Sheet.SourcePreheat },
                                onSkipSegments = { sheet = Sheet.SkipSegments },
                                portraitVideo = portraitVideo,
                                onPortraitVideo = { sheet = Sheet.PortraitVideo },
                                defaultSpeed = defaultSpeed,
                                onDefaultSpeed = { sheet = Sheet.DefaultSpeed },
                            )

                        ProfilePage.AdvancedPlayback ->
                            AdvancedPlaybackSettingsScreen(
                                outputPreferences = component.playbackPreferences,
                                onBack = component::closePage,
                                decoder = decoder,
                                yCoreBufferDuration = yCoreBufferDuration,
                                onDecoder = { sheet = Sheet.Decoder },
                                onYCoreBufferDuration = { sheet = Sheet.YCoreBufferDuration },
                            )

                        ProfilePage.Danmaku ->
                            DanmakuSettingsScreen(
                                preferences = component.danmakuPreferences,
                                onBack = component::closePage,
                                onSources = { sheet = Sheet.DanmakuSource },
                                onBlockedWords = { sheet = Sheet.DanmakuBlocked },
                            )

                        ProfilePage.WatchTogether ->
                            if (watchAvailable) {
                                (entry.instance as? ProfileComponent.Child.WatchTogether)?.let { watchPage ->
                                    val watch by watchPage.store.states.collectAsState(watchPage.store.state)
                                    WatchTogetherSettingsScreen(
                                        onBack = component::closePage,
                                        connected = watch.connected,
                                        roomCode = watch.roomCode,
                                        nickname = watch.nickname,
                                        chatDanmaku = watch.chatDanmaku,
                                        chatPreview = watch.chatPreview,
                                        onJoin = { sheet = Sheet.WatchTogether },
                                        onProfile = { sheet = Sheet.WatchProfile },
                                        onChatDanmaku = { enabled ->
                                            watchPage.store.accept(WatchTogetherSettingsIntent.SetChatDanmaku(enabled))
                                        },
                                        onChatPreview = { enabled ->
                                            watchPage.store.accept(WatchTogetherSettingsIntent.SetChatPreview(enabled))
                                        },
                                    )
                                }
                            } else {
                                AccountSettingsScreen(
                                    account = component.account,
                                    onBack = component::closePage,
                                    onOpenSessions = { component.openPage(ProfilePage.AccountSessions) },
                                )
                            }

                        ProfilePage.Appearance,
                        ProfilePage.AppearanceLayout,
                        ProfilePage.AppearanceMotion,
                        ProfilePage.AppearanceAccessibility,
                        ProfilePage.AppearanceBadges,
                        ->
                            AppearanceSettingsScreen(
                                page = activePage,
                                preferences = prefs,
                                brandSummary = "${appIcon.label} · ${if (splashAnimation) "开屏已开启" else "开屏已关闭"}",
                                onBack = component::closePage,
                                onOpenPage = component::openPage,
                                onAction = { action ->
                                    sheet =
                                        when (action) {
                                            AppearanceAction.Background -> Sheet.Background
                                            AppearanceAction.Startup -> Sheet.StartupTab
                                            AppearanceAction.MotionTheme -> Sheet.MotionTheme
                                            AppearanceAction.LoadingAnimation -> Sheet.LoadingAnimation
                                            AppearanceAction.PlayerTransition -> Sheet.PlayerTransition
                                            AppearanceAction.ParticleLight -> Sheet.ParticleLight
                                        }
                                },
                            )

                        ProfilePage.AppearanceBadgeImport ->
                            BadgePackImportScreen(
                                onBack = component::closePage,
                                onAdded = {
                                    component.closePage()
                                    notice = it
                                },
                            )

                        ProfilePage.DataAndDiagnostics ->
                            DataAndDiagnosticsScreen(
                                onBack = component::closePage,
                                serverCount = state.servers.size,
                                customUserAgent = customUserAgent,
                                onExport = component::exportServers,
                                onImport = component::importServers,
                                onExportRelay = component::exportRelayServers,
                                onInspectRelay = component::inspectRelayServers,
                                onIsRelay = component::isRelayServers,
                                onImportRelay = component::importRelayServers,
                                imageCacheUsageBytes = imageCacheUsageBytes,
                                videoCacheUsageBytes = videoCacheUsageBytes,
                                videoCacheSize = videoCacheSize,
                                onUserAgent = { sheet = Sheet.UserAgent },
                                onClearCache = { confirmClearCache = true },
                                onClearVideoCache = { confirmClearVideoCache = true },
                            )

                        ProfilePage.Downloads ->
                            DownloadsScreen(
                                onBack = component::closePage,
                                manager = component.offlineMedia,
                                onPlay = { offlineToPlay = it },
                            )

                        ProfilePage.Splash ->
                            BrandAndSplashScreen(
                                onBack = component::closePage,
                                prefs = prefs,
                                appIcon = appIcon,
                                onAppIcon = { chosen ->
                                    setAppIconVariant(chosen)
                                    appIcon = chosen
                                },
                            )

                        ProfilePage.Personal, ProfilePage.Family, ProfilePage.Sync ->
                            (entry.instance as? ProfileComponent.Child.Personal)?.let { personalPage ->
                                com.yfuse.feature.personal.PersonalCenterScreen(
                                    store = personalPage.store,
                                    servers = component.familyServers(),
                                    onBack = component::closePage,
                                    onOpenMedia = component.onOpenPersonalMedia,
                                    initialTab =
                                        when (activePage) {
                                            ProfilePage.Family -> com.yfuse.feature.personal.PersonalCenterTab.Profiles
                                            ProfilePage.Sync -> com.yfuse.feature.personal.PersonalCenterTab.Sync
                                            else -> com.yfuse.feature.personal.PersonalCenterTab.WatchLater
                                        },
                                )
                            }

                        ProfilePage.ViewingStatistics ->
                            com.yfuse.feature.personal.ViewingStatisticsScreen(
                                store = component.viewing,
                                onBack = component::closePage,
                                onOpenMedia = component.onOpenPersonalMedia,
                            )

                        ProfilePage.Handoff ->
                            (entry.instance as? ProfileComponent.Child.Handoff)?.let { handoffPage ->
                                com.yfuse.feature.handoff
                                    .DeviceHandoffScreen(
                                        handoffPage.store,
                                        onBack = component::closePage,
                                        onOpenAccount = { component.openPage(ProfilePage.Account) },
                                    )
                            }

                        ProfilePage.Trakt ->
                            (entry.instance as? ProfileComponent.Child.Trakt)?.let { traktPage ->
                                com.yfuse.feature.trakt
                                    .TraktSettingsScreen(traktPage.store, component::closePage)
                            }

                        ProfilePage.Root -> settingsIndex()
                    }
                }
            }
        }

        offlineToPlay?.takeIf { it.playable }?.let { offline ->
            val path = offline.localPath ?: return@let
            // It opened at 00:00 however far the title had got. A download is what plays without
            // the server, so the point comes from this device's own progress records instead; read
            // once per launch, so a recomposition cannot restart the launch at another position.
            val startPositionMs =
                remember(offline) {
                    runCatching {
                        val states =
                            org.koin.core.context.GlobalContext
                                .get()
                                .get<com.yfuse.core.sync.playback.PlaybackSyncStore>()
                                .statesForServer(offline.serverId)
                        com.yfuse.core.offline
                            .offlineStartPositionMs(offline, states)
                    }.getOrElse { failure ->
                        // The server's progress is already in these records (the startup pull seeds
                        // it into this store), and every other view of it, the repository's details
                        // and the sync manager's start position included, reads the same store. So
                        // there is nothing else to fall back to without the network; start from the
                        // beginning as before, but no longer silently.
                        AppLog.warning(
                            category = "offline",
                            event = "resume_position_unavailable",
                            message = "Resume point for a download could not be read; starting from the beginning",
                            throwable = failure,
                            attributes = mapOf("itemId" to offline.itemId),
                        )
                        0L
                    }
                }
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
                startPositionMs = startPositionMs,
                onLaunched = { offlineToPlay = null },
            )
        }

        // 打开链接: the entry has no server behind it, so nothing library-side is added to the
        // request. A failed launch leaves it set; the next address replaces it and launches again.
        linkToPlay?.let { item ->
            PlayerLauncher(
                items = listOf(item),
                startIndex = 0,
                startPositionMs = 0L,
                onLaunched = {
                    linkToPlay = null
                    openLinkDialog = false
                },
                onLaunchFailure = {
                    linkToPlay = null
                    linkLaunchError = "播放器未能打开，请重试。"
                },
            )
        }
        if (openLinkDialog) {
            OpenStreamLinkDialog(
                opening = linkToPlay != null,
                launchError = linkLaunchError,
                clearError = { linkLaunchError = null },
                onOpen = { url ->
                    linkLaunchError = null
                    linkToPlay = externalPlaybackItem(url = url, title = externalStreamTitle(url))
                },
                onDismiss = {
                    linkToPlay = null
                    openLinkDialog = false
                },
            )
        }

        // 一起看's two dialogs open from its page and work through that page's store.
        val watchPage = pages.items.firstNotNullOfOrNull { it.instance as? ProfileComponent.Child.WatchTogether }
        when (sheet) {
            Sheet.MotionTheme ->
                OptionSheet(
                    title = "动效主题",
                    subtitle = "一处选择整套动效；开启“减少动画”时，两种主题都只保留瞬时切换",
                    options = MotionTheme.entries.map { it.label to (it == motionTheme) },
                    descriptions = MotionTheme.entries.map { it.description },
                    onSelect = { index ->
                        prefs.setMotionTheme(MotionTheme.entries[index])
                        sheet = null
                    },
                    onDismiss = { sheet = null },
                )

            Sheet.LoadingAnimation ->
                LoadingAnimationSheet(
                    selected = loadingAnimation,
                    onSelect = prefs::setLoadingAnimation,
                    onDismiss = { sheet = null },
                )

            Sheet.PlayerTransition ->
                PlayerTransitionSheet(
                    selected = playerTransition,
                    onSelect = prefs::setPlayerTransition,
                    onDismiss = { sheet = null },
                )

            Sheet.ParticleLight ->
                ParticleLightSheet(
                    selected = particleLight,
                    onSelect = prefs::setParticleLight,
                    onDismiss = { sheet = null },
                )

            Sheet.Background ->
                BackgroundImageSheet(
                    current = backgroundImage,
                    dim = backgroundDim,
                    onPick = prefs::setBackgroundImage,
                    onDim = prefs::setBackgroundDim,
                    onDismiss = { sheet = null },
                )

            Sheet.StartupTab ->
                OptionSheet(
                    title = "启动进入",
                    subtitle = "下次冷启动时打开的页面",
                    options = StartupTab.selectable.map { it.label to (it == startupTab) },
                    descriptions = StartupTab.selectable.map { it.description },
                    onSelect = { index ->
                        prefs.setStartupTab(StartupTab.selectable[index])
                        sheet = null
                    },
                    onDismiss = { sheet = null },
                )

            Sheet.PlaybackMode ->
                OptionSheet(
                    title = "播放模式",
                    subtitle = "自动模式会根据片源和设备选择合适的播放方式",
                    options =
                        simplePlaybackModes.map {
                            it.simplePlaybackLabel() to (it == optimizationMode)
                        },
                    descriptions =
                        simplePlaybackModes.map {
                            it.playbackOptionCopy().description
                        },
                    onSelect = { index ->
                        component.playbackPreferences.setOptimizationMode(
                            simplePlaybackModes[index],
                        )
                        sheet = null
                    },
                    onDismiss = { sheet = null },
                )

            Sheet.MediaVersionPreference ->
                OptionSheet(
                    title = "视频版本偏好",
                    subtitle = "同一集有多个文件时按此顺序自动选择，不受入库顺序影响",
                    options =
                        MediaVersionPreference.entries.map {
                            it.playbackOptionCopy().label to (it == mediaVersionPreference)
                        },
                    descriptions = MediaVersionPreference.entries.map { it.playbackOptionCopy().description },
                    onSelect = { index ->
                        component.playbackPreferences.setMediaVersionPreference(
                            MediaVersionPreference.entries[index],
                        )
                        sheet = null
                    },
                    onDismiss = { sheet = null },
                )

            Sheet.Decoder ->
                OptionSheet(
                    title = "解码方式",
                    subtitle = "解码选择会同时影响兼容性、性能与耗电",
                    options = DecoderMode.entries.map { it.playbackOptionCopy().label to (it == decoder) },
                    descriptions = DecoderMode.entries.map { it.playbackOptionCopy().description },
                    onSelect = { index ->
                        prefs.setDecoder(DecoderMode.entries[index])
                        sheet = null
                    },
                    onDismiss = { sheet = null },
                )

            Sheet.YCoreBufferDuration ->
                OptionSheet(
                    title = "YCore 前向缓存时长",
                    subtitle = "边播放边缓存，长时缓存受视频缓存容量限制；无需缓存满才起播。关闭视频缓存时仅保留内存缓冲",
                    options =
                        YCoreBufferDuration.entries.map {
                            it.label to (it == yCoreBufferDuration)
                        },
                    onSelect = { index ->
                        component.playbackPreferences.setYCoreBufferDuration(
                            YCoreBufferDuration.entries[index],
                        )
                        sheet = null
                    },
                    onDismiss = { sheet = null },
                )

            Sheet.VideoCache ->
                OptionSheet(
                    title = "视频缓存大小",
                    subtitle = "缓存已播放的数据，减少回看与网络抖动造成的卡顿",
                    options = VideoCacheSize.entries.map { it.label to (it == videoCacheSize) },
                    onSelect = { index ->
                        component.playbackPreferences.setVideoCacheSize(VideoCacheSize.entries[index])
                        sheet = null
                    },
                    onDismiss = { sheet = null },
                )

            Sheet.PortraitVideo ->
                OptionSheet(
                    title = "竖屏视频",
                    subtitle = "手机上播放竖屏拍摄的视频时的方向；平板和电视不受影响",
                    options = PortraitVideoOrientation.entries.map { it.label to (it == portraitVideo) },
                    descriptions = PortraitVideoOrientation.entries.map { it.description },
                    onSelect = { index ->
                        component.playbackPreferences.setPortraitVideoOrientation(
                            PortraitVideoOrientation.entries[index],
                        )
                        sheet = null
                    },
                    onDismiss = { sheet = null },
                )

            Sheet.DefaultSpeed ->
                OptionSheet(
                    title = "默认倍速",
                    subtitle = "已单独设置倍速的剧集仍使用原设置",
                    speedGrid = true,
                    options = DEFAULT_SPEED_CHOICES.map { speedLabel(it) to (it == defaultSpeed) },
                    onSelect = { index ->
                        component.playbackPreferences.setDefaultSpeed(DEFAULT_SPEED_CHOICES[index])
                        sheet = null
                    },
                    onDismiss = { sheet = null },
                )

            Sheet.SourcePreheat ->
                OptionSheet(
                    title = "起播预热",
                    subtitle = "在详情页提前读取片头与索引，点击播放后直接起播；系统省流量或省电模式下不预热",
                    options = SourcePreheatMode.entries.map { it.label to (it == sourcePreheat) },
                    descriptions = SourcePreheatMode.entries.map { it.description },
                    onSelect = { index ->
                        component.playbackPreferences.setSourcePreheat(SourcePreheatMode.entries[index])
                        sheet = null
                    },
                    onDismiss = { sheet = null },
                )

            Sheet.DanmakuSource ->
                DanmakuSourceDialog(
                    sources = danmakuSources,
                    activeSourceId = danmakuActiveSourceId,
                    onSelect = { component.danmakuPreferences.selectSource(it) },
                    onAdd = { name, url -> component.danmakuPreferences.addSource(name, url) },
                    onUpdate = component.danmakuPreferences::updateSource,
                    onRemove = component.danmakuPreferences::removeSource,
                    onDismiss = { sheet = null },
                )

            Sheet.DanmakuBlocked ->
                DanmakuBlockedDialog(
                    words = danmakuBlocked,
                    onAdd = component.danmakuPreferences::addBlockedWord,
                    onRemove = component.danmakuPreferences::removeBlockedWord,
                    onDismiss = { sheet = null },
                )

            Sheet.SkipSegments ->
                SkipSegmentDialog(
                    skipMode = skipMode,
                    onSelectSkipMode = component.skipSegmentPreferences::setSkipMode,
                    onDismiss = { sheet = null },
                )

            Sheet.UserAgent ->
                UserAgentDialog(
                    current = customUserAgent,
                    onSave = {
                        component.userAgentPreferences.setUserAgent(it)
                        sheet = null
                    },
                    onClear = {
                        component.userAgentPreferences.setUserAgent("")
                        sheet = null
                    },
                    onDismiss = { sheet = null },
                )

            Sheet.WatchTogether ->
                watchPage?.let { page ->
                    val watch by page.store.states.collectAsState(page.store.state)
                    var confirmLeaveRoom by remember { mutableStateOf(false) }
                    WatchJoinDialog(
                        connected = watch.connected,
                        connecting = watch.connecting,
                        roomCode = watch.roomCode,
                        participantCount = watch.participantCount,
                        error = watch.problem,
                        onJoin = { code -> page.store.accept(WatchTogetherSettingsIntent.Join(code)) },
                        onEnter = component.onEnterWatchRoom,
                        onLeave = { confirmLeaveRoom = true },
                        onDismiss = { sheet = null },
                    )
                    // Leaving cannot be taken back from here, and a host leaves a room others are in:
                    // the relay keeps it for them and hands the host role to one of them shortly after.
                    if (confirmLeaveRoom) {
                        ConfirmDialog(
                            title = "退出一起看房间？",
                            message =
                                if (watch.isHost) {
                                    "其他成员会留在房间里，房主身份稍后交给其中一人。你之后要用房间码重新加入。"
                                } else {
                                    "退出后不再同步播放，之后仍可以用房间码重新加入。"
                                },
                            confirmLabel = "退出房间",
                            dismissLabel = "留在房间",
                            destructive = true,
                            onConfirm = {
                                confirmLeaveRoom = false
                                page.store.accept(WatchTogetherSettingsIntent.Leave)
                                sheet = null
                            },
                            onDismiss = { confirmLeaveRoom = false },
                        )
                    }
                }

            Sheet.WatchProfile ->
                watchPage?.let { page ->
                    val watch by page.store.states.collectAsState(page.store.state)
                    WatchProfileDialog(
                        currentName = watch.nickname,
                        currentAvatarId = watch.avatarId,
                        onSave = { name, avatarId ->
                            page.store.accept(WatchTogetherSettingsIntent.SaveProfile(name, avatarId))
                            sheet = null
                        },
                        onDismiss = { sheet = null },
                    )
                }

            null -> Unit
        }

        if (confirmClearCache) {
            ConfirmDialog(
                title = "清除图片缓存",
                message = "将清除图片和海报抠图缓存。再次浏览会重新下载图片，重新生成抠图会消耗 Poof 额度。离线下载的影片保留。",
                confirmLabel = "清除",
                destructive = true,
                onConfirm = {
                    confirmClearCache = false
                    screenScope.launch {
                        component.onClearCache()
                        imageCacheUsageBytes = component.imageCacheUsageBytes()
                        notice = "图片缓存已清除"
                    }
                },
                onDismiss = { confirmClearCache = false },
            )
        }

        if (confirmClearVideoCache) {
            ConfirmDialog(
                title = "清除视频缓存",
                message = "将清除已播放视频的临时缓存；不会删除离线下载。正在播放的数据可能会重新从服务器读取。",
                confirmLabel = "清除",
                destructive = true,
                onConfirm = {
                    confirmClearVideoCache = false
                    screenScope.launch {
                        component.onClearVideoCache()
                        videoCacheUsageBytes = component.videoCacheUsageBytes()
                        notice = "视频缓存已清除"
                    }
                },
                onDismiss = { confirmClearVideoCache = false },
            )
        }

        // Both cache actions live on a settings sub-page, where the floating tab bar is gone;
        // the toast clears the system navigation by itself.
        ActionToast(
            message = notice,
            onDismiss = { notice = null },
        )
    }
}

@Composable
private fun SettingsSearchField(
    value: String,
    onValueChange: (String) -> Unit,
) {
    GlassSearchField(value, onValueChange, label = "搜索设置")
}

@Composable
internal fun SettingsPage(
    title: String,
    subtitle: String? = null,
    onBack: () -> Unit,
    state: LazyListState = rememberLazyListState(),
    showBackButton: Boolean = true,
    bottomContentInset: Dp? = null,
    bottomBlur: Boolean = false,
    headerActions: (@Composable RowScope.() -> Unit)? = null,
    headerPrimaryAction: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier,
    itemSpacing: Dp = 18.dp,
    content: LazyListScope.() -> Unit,
) {
    val palette = LocalPalette.current
    val effectiveBottomInset = bottomContentInset ?: systemNavigationContentInset()
    val locator = LocalSettingsLocator.current
    val visible = LocalRouteVisible.current
    LaunchedEffect(locator, title, visible) {
        if (locator != null && visible && locator.pageTitle == title && !locator.ready && !locator.consumed) {
            withFrameNanos { }
            state.scrollToItem(locator.itemIndex)
            withFrameNanos { }
            locator.ready = true
        }
    }
    val settingsBackdrop = rememberBackdropState()
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val effectiveShowBack = showBackButton && LocalSettingsShowBackButton.current
    val defaultHeaderReserve = if (subtitle != null) 78.dp else 66.dp
    var measuredHeaderHeightPx by remember { mutableStateOf(0) }
    val density = androidx.compose.ui.platform.LocalDensity.current
    val headerReserve =
        if (measuredHeaderHeightPx > 0) {
            with(density) { measuredHeaderHeightPx.toDp() } + SettingsHeaderTop + 10.dp
        } else {
            defaultHeaderReserve
        }
    Box(
        modifier = modifier.fillMaxSize().imePadding(),
    ) {
        Box(Modifier.fillMaxSize().backdropSource(settingsBackdrop)) {
            LazyColumn(
                // Keep list rows out of the fixed title even when the device disables backdrop blur.
                modifier =
                    Modifier
                        .fillMaxSize()
                        .padding(top = statusTop + headerReserve - 10.dp)
                        .clipToBounds(),
                state = state,
                contentPadding =
                    PaddingValues(
                        top = 10.dp,
                        bottom = effectiveBottomInset,
                    ),
                verticalArrangement = Arrangement.spacedBy(itemSpacing),
            ) {
                // Keep settings-search item indexes stable while the Back control
                // and page identity remain visible above the scrolling content.
                item(key = "settings-content-origin") { }
                content()
            }
        }
        GlassProgressiveBlur(
            edge = GlassEdge.Top,
            backdrop = settingsBackdrop,
            modifier = Modifier.align(Alignment.TopCenter),
            size = statusTop + headerReserve + 10.dp,
            blur = 16.dp,
        )
        if (bottomBlur) {
            GlassProgressiveBlur(
                edge = GlassEdge.Bottom,
                backdrop = null,
                modifier = Modifier.align(Alignment.BottomCenter),
                size = effectiveBottomInset,
                scrimColor = palette.background,
            )
        }
        SettingsPageHeader(
            title = title,
            subtitle = subtitle,
            onBack = onBack,
            showBackButton = effectiveShowBack,
            backdrop = settingsBackdrop,
            actions = headerActions,
            primaryAction = headerPrimaryAction,
            modifier =
                Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = SettingsHeaderTop)
                    .onSizeChanged { measuredHeaderHeightPx = it.height },
        )
    }
}

@Composable
private fun SettingsPageHeader(
    title: String,
    subtitle: String?,
    onBack: () -> Unit,
    showBackButton: Boolean,
    backdrop: BackdropState? = null,
    actions: (@Composable RowScope.() -> Unit)? = null,
    primaryAction: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val palette = LocalPalette.current
    Row(
        modifier.fillMaxWidth().padding(horizontal = Dimens.pageHorizontal),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (showBackButton) {
            SettingsBackButton(onBack)
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = AppTypography.section.strong, color = palette.text)
            subtitle?.let { Text(it, style = AppTypography.caption.regular, color = palette.sub2) }
        }
        if (actions != null) {
            GlassToolbarCluster(backdrop = backdrop) {
                actions()
            }
        }
        primaryAction?.invoke()
    }
}

@Composable
internal fun SettingsBackButton(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalPalette.current
    val dark = palette.isDark
    val borderColor = palette.text.copy(alpha = if (dark) 0.14f else 0.08f)
    Box(
        modifier
            .pressableTarget(CircleShape, onClickLabel = "返回", onClick = onBack)
            .size(38.dp)
            .let { base ->
                if (dark) {
                    base
                } else {
                    base.then(
                        Modifier.glassControlSurface(GlassSurfaceRole.Regular, CircleShape),
                    )
                }
            }.let { base ->
                if (dark) base.glassControlSurface(GlassSurfaceRole.Regular, CircleShape) else base
            }.border(Dimens.hairline, borderColor, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(AppIcons.ChevronLeft, "返回", tint = palette.text, modifier = Modifier.size(18.dp))
    }
}

internal val SettingsBackInset = 6.dp
internal val SettingsHeaderTop = 8.dp

@Composable
private fun SettingsSearchResults(
    query: String,
    onOpen: (ProfilePage, SettingsControlAnchor?) -> Unit,
    onOpenServers: () -> Unit,
) {
    val palette = LocalPalette.current
    val needle = query.trim().lowercase()
    val results =
        remember(needle) {
            (SettingsSearchDestinations + settingsControlDestinations())
                .filter { it.page?.availableInCurrentBuild() != false }
                .filter { destination ->
                    listOf(destination.title, destination.summary, destination.keywords)
                        .any { needle in it.lowercase() }
                }
        }
    Section(title = if (results.isEmpty()) "搜索结果" else "搜索结果 · ${results.size} 项") {
        SettingsCard {
            if (results.isEmpty()) {
                Text(
                    "没有匹配的设置项",
                    style = AppTypography.body.regular,
                    color = palette.sub2,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 18.dp),
                )
            } else {
                results.forEachIndexed { index, destination ->
                    SettingRow(
                        title = destination.title,
                        supporting =
                            destination.anchor?.let { "我的 › ${it.pageTitle} › ${it.label}" } ?: destination.summary,
                        embedded = true,
                        onClick = {
                            if (destination.opensServers) {
                                onOpenServers()
                            } else {
                                destination.page?.let { onOpen(it, destination.anchor) }
                            }
                        },
                        icon = destination.icon,
                        iconTint = destination.tint,
                    )
                    if (index < results.lastIndex) SettingsDivider()
                }
            }
        }
    }
}

@Composable
private fun DownloadRow(
    value: String,
    embedded: Boolean = false,
    onClick: () -> Unit,
) {
    SettingRow(
        title = "下载与离线库",
        value = value,
        embedded = embedded,
        onClick = onClick,
        icon = AppIcons.SettingsDownload,
        iconTint = SettingTint.downloads,
    )
}

@Composable
private fun BrandAndSplashScreen(
    onBack: () -> Unit,
    prefs: ThemePreferences,
    appIcon: AppIconVariant,
    onAppIcon: (AppIconVariant) -> Unit,
) {
    val palette = LocalPalette.current
    val enabled by prefs.splashAnimation.collectAsState()
    val preferred by prefs.splashVariant.collectAsState()
    val variant = SplashAnimation.forMark(appIcon.splashMark, preferred)
    var replay by remember { mutableStateOf(0) }
    val pageState = rememberLazyListState()
    val animations =
        remember(appIcon.splashMark) { SplashAnimation.selectable.filter { it.mark == appIcon.splashMark } }

    SettingsPage(
        title = "Logo 与开屏动画",
        subtitle = "图标和开屏可独立设置。更换图标后桌面可能需要几秒刷新",
        onBack = onBack,
        state = pageState,
    ) {
        motionItem {
            Section(title = "桌面图标") {
                SettingsCard {
                    AppIconVariant.selectable.forEachIndexed { index, variant ->
                        if (index > 0) SettingsDivider()
                        AppIconRow(variant = variant, selected = variant == appIcon, onClick = { onAppIcon(variant) })
                    }
                }
            }
        }
        motionItem {
            Section(title = "开屏动画") {
                SettingsCard { SwitchRow("启动时播放", enabled, true) { prefs.setSplashAnimation(it) } }
            }
        }
        if (enabled) {
            motionItem {
                Section(title = "选择动画") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "左右滑动卡片，点击切换并立即保存",
                            style = AppTypography.caption.regular,
                            color = palette.sub,
                        )
                        key(appIcon.splashMark) {
                            AnimationCardList(
                                options = animations,
                                selected = variant,
                                key = { "splash-animation-${it.name}" },
                                label = { it.label },
                                description = { it.description },
                                category = { it.mark.label },
                                onSelect = { choice ->
                                    prefs.setSplashVariant(choice)
                                    replay++
                                },
                            ) { choice, active ->
                                key(choice, replay) {
                                    SplashPreview(
                                        variant = choice,
                                        playing = active,
                                        modifier = Modifier.fillMaxHeight().aspectRatio(0.67f).clip(AppShapes.thumb),
                                    )
                                }
                            }
                        }
                    }
                }
            }
            motionItem {
                Column(
                    Modifier
                        .padding(horizontal = Dimens.pageHorizontal)
                        .fillMaxWidth()
                        .liquidGlass(
                            shape = AppShapes.card,
                            fill = palette.card2,
                            border = palette.border,
                            over = palette.background,
                            sheen = 0.54f,
                        ).padding(horizontal = 14.dp, vertical = 14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    key(variant, replay) {
                        SplashPreview(
                            variant = variant,
                            playing = true,
                            modifier = Modifier.fillMaxWidth(0.86f).aspectRatio(0.67f).clip(AppShapes.card),
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            variant.label,
                            style = AppTypography.body.strong,
                            color = palette.text,
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        variant.description,
                        style = AppTypography.body.regular,
                        color = palette.sub2,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "配${variant.mark.label}",
                        style = AppTypography.caption.regular,
                        color = palette.hint,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        "重播预览",
                        style = AppTypography.body.strong,
                        color = LocalAccentColors.current.accent,
                        modifier =
                            Modifier
                                .pressable(role = Role.Button, onClick = { replay++ })
                                .heightIn(min = MinTouchTarget)
                                .padding(horizontal = 20.dp, vertical = 12.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun AppIconRow(
    variant: AppIconVariant,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val palette = LocalPalette.current
    val accent = LocalAccentColors.current
    Row(
        Modifier
            .fillMaxWidth()
            .pressable(
                haptic = HapticSignal.Select,
                role = Role.RadioButton,
                onClickLabel = variant.label,
                onClick = onClick,
            ).semantics { this.selected = selected }
            .heightIn(min = MinTouchTarget)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppIconPreview(variant, Modifier.size(46.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                variant.label,
                style = if (selected) AppTypography.body.strong else AppTypography.body.medium,
                color = if (selected) accent.accent else palette.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                variant.description,
                style = AppTypography.caption.regular,
                color = palette.sub2,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (selected) {
            Box(Modifier.size(22.dp).clip(CircleShape).background(accent.accent), contentAlignment = Alignment.Center) {
                Icon(AppIcons.Check, contentDescription = null, tint = accent.onAccent, modifier = Modifier.size(13.dp))
            }
        }
    }
}

@Composable
private fun BackgroundImageSheet(
    current: String?,
    dim: Float,
    onPick: (String?) -> Unit,
    onDim: (Float) -> Unit,
    onDismiss: () -> Unit,
) {
    val pick =
        rememberBackgroundImagePicker { uri ->
            if (uri != null) {
                current?.takeIf { it != uri }?.let(::releaseBackgroundImage)
                onPick(uri)
            }
        }
    GlassDialog(onDismiss = onDismiss) {
        val palette = LocalPalette.current
        OverlayHeader(title = "背景图", subtitle = "整个应用的背景；正文仍然画在主题自己的底色上", onClose = onDismiss)
        Column(verticalArrangement = Arrangement.spacedBy(OverlayOptionSpacing)) {
            OverlayOptionRow(
                label = if (current == null) "选择图片" else "更换图片",
                description = if (current == null) "从相册或文件中选择" else current,
                selected = false,
                onClick = pick,
            )
            if (current != null) {
                OverlayOptionRow(
                    label = "移除背景图",
                    description = "回到主题自己的底色",
                    selected = false,
                    destructive = true,
                    onClick = {
                        releaseBackgroundImage(current)
                        onPick(null)
                    },
                )
            }
        }
        if (current != null) {
            Spacer(Modifier.height(16.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("遮罩", style = AppTypography.caption.strong, color = palette.sub2)
                Text(
                    "${(dim.coerceIn(MIN_BACKGROUND_DIM, 1f) * 100).toInt()}%",
                    style = AppTypography.caption.medium,
                    color = palette.text,
                    modifier = Modifier.weight(1f),
                    textAlign = TextAlign.End,
                )
            }
            Spacer(Modifier.height(6.dp))
            GlassSlider(
                value = dim.coerceIn(MIN_BACKGROUND_DIM, 1f),
                onValueChange = onDim,
                valueRange = MIN_BACKGROUND_DIM..1f,
                modifier = Modifier.semantics { contentDescription = "背景图遮罩" },
            )
            Text("保留安全遮罩，保证深浅壁纸上的文字都清晰", style = AppTypography.caption.regular, color = palette.sub2)
        }
    }
}

@Composable
internal fun SettingSegmentRow(
    title: String,
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    icon: ImageVector? = null,
    iconTint: Color = Color.Unspecified,
) {
    val palette = LocalPalette.current
    val fontScale = LocalDensity.current.fontScale
    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .settingsSearchAnchor(title)
            .heightIn(min = MinTouchTarget)
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        val stacked = fontScale >= 1.3f || windowWidthTier(maxWidth) == WindowWidthTier.Compact
        if (stacked) {
            Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (icon != null) SettingIconTile(icon, iconTint)
                    Text(
                        title,
                        modifier = Modifier.weight(1f),
                        style = AppTypography.body.medium,
                        color = palette.text,
                    )
                }
                SettingSegmentControl(
                    options = options,
                    selectedIndex = selectedIndex,
                    expanded = true,
                    onSelect = onSelect,
                )
            }
        } else {
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (icon != null) SettingIconTile(icon, iconTint)
                Text(
                    title,
                    style = AppTypography.body.medium,
                    color = palette.text,
                    modifier = Modifier.weight(1f),
                )
                SettingSegmentControl(
                    options = options,
                    selectedIndex = selectedIndex,
                    expanded = false,
                    onSelect = onSelect,
                )
            }
        }
    }
}

@Composable
private fun OptionSheet(
    title: String,
    options: List<Pair<String, Boolean>>,
    onSelect: (Int) -> Unit,
    onDismiss: () -> Unit,
    subtitle: String? = null,
    descriptions: List<String> = emptyList(),
    speedGrid: Boolean = false,
) {
    GlassDialog(onDismiss = onDismiss, dimBackground = speedGrid) {
        OverlayHeader(title = title, subtitle = subtitle, onClose = onDismiss)
        BoxWithConstraints {
            val grid = speedGrid && maxWidth >= 292.dp && LocalDensity.current.fontScale < 1.3f
            Column(verticalArrangement = Arrangement.spacedBy(OverlayOptionSpacing)) {
                if (grid) {
                    options.indices.chunked(3).forEach { indices ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            indices.forEach { index ->
                                val (label, selected) = options[index]
                                YfChip(
                                    label = label,
                                    selected = selected,
                                    modifier = Modifier.weight(1f),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    role = Role.RadioButton,
                                    leadingIcon = AppIcons.Check.takeIf { selected },
                                    onClick = overlayAction { onSelect(index) },
                                )
                            }
                        }
                    }
                } else {
                    options.forEachIndexed { index, (label, selected) ->
                        OverlayOptionRow(
                            label = label,
                            selected = selected,
                            description = descriptions.getOrNull(index),
                            onClick = overlayAction { onSelect(index) },
                        )
                    }
                }
            }
        }
    }
}
