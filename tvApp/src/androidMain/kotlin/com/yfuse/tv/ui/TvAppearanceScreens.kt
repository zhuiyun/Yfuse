package com.yfuse.tv.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import com.yfuse.core.designsystem.AppIcons
import com.yfuse.core.designsystem.LoadingAnimation
import com.yfuse.core.designsystem.MotionTheme
import com.yfuse.core.designsystem.platformAnimationsDisabled
import com.yfuse.core.model.StartupTab
import com.yfuse.feature.profile.ProfileComponent
import com.yfuse.feature.profile.releaseBackgroundImage

@Composable
internal fun TvAppearanceSettingsPage(
    component: ProfileComponent,
    focusMemory: TvUiFocusMemory,
    navigationRequester: FocusRequester,
    firstRowRequester: FocusRequester,
) {
    val focusScope = "settings:appearance"
    val prefs = component.themePreferences
    val dialogAnimation by prefs.dialogAnimation.collectAsState()
    val loadingAnimation by prefs.loadingAnimation.collectAsState()
    val reduceTransparency by prefs.reduceTransparency.collectAsState()
    val largeText by prefs.largeText.collectAsState()
    val posterNames by prefs.posterNames.collectAsState()
    val reduceMotion by prefs.reduceMotion.collectAsState()
    val startupTab by prefs.startupTab.collectAsState()
    val backgroundImage by prefs.backgroundImage.collectAsState()
    val motionTheme by prefs.motionTheme.collectAsState()
    // 静息 brings its own dialog entrance and loading study — see [YfuseTheme] — over the two below.
    val calm = motionTheme == MotionTheme.Calm
    var status by remember { mutableStateOf<TvSettingsNotice?>(null) }

    TvSettingsPageScaffold(page = TvSettingsPage.Appearance, status = status) {
        // The television is always dark — see [TvApp] — so there is no 界面模式 to choose. Nor are
        // there the phone's 玻璃质感, 玻璃材质 or 服务器列表布局: every surface here is an opaque plate
        // (TvTokens), with the design's own glass kept for the few shared panels (TvApp), and the
        // server page is always three columns. The note says so, rather than leave a viewer
        // looking for them.
        item(key = "appearance-section-motion") { TvSettingsSectionTitle("动效") }
        item(key = "appearance-opaque-note") {
            TvSettingsNote("电视界面一律使用不透明面板，服务器页固定三列，因此没有玻璃材质与服务器列表布局选项。")
        }
        item(key = "appearance-motion-theme") {
            // The television has followed this choice since the phone could make it, and had no
            // row of its own to make it here.
            TvChoiceRow(
                title = "动效主题",
                options = MotionTheme.entries,
                selected = motionTheme,
                label = { it.label },
                stableId = "appearance:motion-theme",
                focusMemory = focusMemory,
                onSelect = prefs::setMotionTheme,
                icon = AppIcons.Movie,
                focusScope = focusScope,
                subtitle = motionTheme.description,
                focusRequester = firstRowRequester,
                navigationRequester = navigationRequester,
            )
        }
        item(key = "appearance-dialog-animation") {
            // Only the calm entrances — see [TvDialogAnimations]; forty-odd styles were offered
            // here, most of them work a set-top box does every frame of every dialog.
            val shown = dialogAnimation.onTv()
            TvChoiceRow(
                title = "弹窗动画",
                options = TvDialogAnimations,
                selected = shown,
                label = { it.label },
                stableId = "appearance:dialog-animation",
                focusMemory = focusMemory,
                onSelect = prefs::setDialogAnimation,
                icon = AppIcons.Refresh,
                focusScope = focusScope,
                subtitle = if (calm) "静息主题下不生效" else shown.description,
                navigationRequester = navigationRequester,
            )
        }
        item(key = "appearance-loading-animation") {
            // The television's own pages wait with a breathing dot; this choice reaches only the
            // player's preparation screen, so the row says so rather than seeming to do nothing.
            TvChoiceRow(
                title = "播放器加载动画",
                options = LoadingAnimation.entries,
                selected = loadingAnimation,
                label = { it.label },
                stableId = "appearance:loading-animation",
                focusMemory = focusMemory,
                onSelect = prefs::setLoadingAnimation,
                icon = AppIcons.Refresh,
                focusScope = focusScope,
                subtitle = if (calm) "播放器准备画面里的等待动画，静息主题下不生效" else "播放器准备画面里的等待动画",
                navigationRequester = navigationRequester,
            )
        }

        // No 背景图 to pick: the television paints its own background behind every page, so a
        // chosen image never showed. One set before can still be removed, with its read grant.
        if (backgroundImage != null) {
            item(key = "appearance-section-background") { TvSettingsSectionTitle("背景") }
            item(key = "appearance-background-clear") {
                TvSettingRow(
                    title = "移除背景图",
                    value = "",
                    stableId = "appearance:background-clear",
                    focusMemory = focusMemory,
                    onClick = {
                        // The row goes with the image; focus moves on to the next setting first.
                        focusMemory.requestFocus(focusScope, "appearance:startup-tab")
                        backgroundImage?.let(::releaseBackgroundImage)
                        prefs.setBackgroundImage(null)
                        status = TvSettingsNotice("背景图已移除")
                    },
                    icon = AppIcons.Close,
                    focusScope = focusScope,
                    subtitle = "同时释放对这张图片的长期读取授权",
                    navigationRequester = navigationRequester,
                )
            }
        }

        item(key = "appearance-section-startup") { TvSettingsSectionTitle("启动") }
        item(key = "appearance-startup-tab") {
            TvChoiceRow(
                title = "启动进入",
                options = StartupTab.entries,
                selected = startupTab,
                label = { it.label },
                stableId = "appearance:startup-tab",
                focusMemory = focusMemory,
                onSelect = prefs::setStartupTab,
                icon = AppIcons.Home,
                focusScope = focusScope,
                subtitle = startupTab.description,
                navigationRequester = navigationRequester,
            )
        }

        item(key = "appearance-section-a11y") { TvSettingsSectionTitle("辅助功能") }
        item(key = "appearance-poster-names") {
            TvToggleRow(
                title = "显示海报名",
                checked = posterNames,
                stableId = "appearance:poster-names",
                focusMemory = focusMemory,
                onToggle = prefs::setPosterNames,
                icon = AppIcons.Info,
                focusScope = focusScope,
                subtitle = "显示各页面海报下方的片名和附属文字",
                navigationRequester = navigationRequester,
            )
        }
        item(key = "appearance-large-text") {
            TvToggleRow(
                title = "大号文字",
                checked = largeText,
                stableId = "appearance:large-text",
                focusMemory = focusMemory,
                onToggle = prefs::setLargeText,
                icon = AppIcons.Info,
                focusScope = focusScope,
                subtitle = "把界面文字整体放大，便于远距离阅读",
                navigationRequester = navigationRequester,
            )
        }
        item(key = "appearance-reduce-motion") {
            // The switch shows the person's own choice; a system that has removed animations
            // already has them reduced here, and says so rather than looking switched off.
            val systemMotionOff = platformAnimationsDisabled()
            TvToggleRow(
                title = "减少动画",
                checked = reduceMotion,
                stableId = "appearance:reduce-motion",
                focusMemory = focusMemory,
                onToggle = prefs::setReduceMotion,
                icon = AppIcons.SkipMarkers,
                focusScope = focusScope,
                subtitle =
                    if (systemMotionOff && !reduceMotion) {
                        "系统已关闭动画，应用已自动减少"
                    } else {
                        "关闭首页大图轮播与焦点缩放动画"
                    },
                navigationRequester = navigationRequester,
            )
        }
        item(key = "appearance-reduce-transparency") {
            TvToggleRow(
                title = "减少透明度",
                checked = reduceTransparency,
                stableId = "appearance:reduce-transparency",
                focusMemory = focusMemory,
                onToggle = prefs::setReduceTransparency,
                icon = AppIcons.Eye,
                focusScope = focusScope,
                subtitle = "面板改用实心底色，文字对比度更高",
                navigationRequester = navigationRequester,
            )
        }
    }
}
