package com.yfuse.desktop

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.*
import com.yfuse.feature.profile.SettingSegmentRow

internal val posterSizes = listOf(125, 151, 188)

// Retain persisted desktop size choices as a scale around the shared standard size.
internal val DesktopController.posterRailWidth
    get() = com.yfuse.core.designsystem.MediaSizing.posterRailWidth * (posterWidth / posterSizes[1].toFloat())

@Composable
internal fun DesktopController.gridPosterWidth(): androidx.compose.ui.unit.Dp {
    val fontScale = androidx.compose.ui.platform.LocalDensity.current.fontScale
    val captions = if (posterNames) fontScale.coerceIn(1f, 1.5f) else 1f
    return com.yfuse.core.designsystem.MediaSizing.posterGridMinimumWidth * (posterWidth / posterSizes[1].toFloat()) * captions
}

@Composable
internal fun DesktopAppearancePane(app: DesktopController) {
    val scroll = rememberScrollState()
    val options = app.accessibility
    val modes = listOf(ThemeMode.Light, ThemeMode.System, ThemeMode.Dark)
    val tint = SettingTint.appearance
    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(scroll).padding(end = 10.dp, bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            SettingsCard {
                SettingSegmentRow("主题", modes.map { it.label }, modes.indexOf(app.themeMode),
                    { app.themeMode = modes[it] }, AppIcons.Cloud, tint)
            }
            SettingsGroup("背景与动效") {
                val wallpaper = app.data.appearance.wallpaper
                SettingRow("背景图", if (wallpaper == null) "未设置" else "已设置", true,
                    { app.chooseWallpaper() }, AppIcons.AspectFit, tint)
                if (wallpaper != null) {
                    SettingsDivider()
                    SettingRow("移除背景图", embedded = true, onClick = {
                        app.change { it.copy(appearance = it.appearance.copy(wallpaper = null)) }
                    }, icon = AppIcons.Close, iconTint = tint)
                }
                SettingsDivider()
                val themes = MotionTheme.entries
                SettingSegmentRow("动效主题", themes.map { it.label },
                    themes.indexOfFirst { it.name == app.data.appearance.motionTheme }.coerceAtLeast(0),
                    { index -> app.change { it.copy(appearance = it.appearance.copy(motionTheme = themes[index].name)) } },
                    AppIcons.StarFilled, tint)
            }
            SettingsGroup("布局与交互") {
                SwitchRow("海报下显示片名", app.posterNames, true, AppIcons.Subtitle, tint,
                    "显示各页面海报下方的片名和附属文字") { app.posterNames = it }
                SettingsDivider()
                SwitchRow("显示评分角标", app.posterRatingBadge, true, AppIcons.StarFilled, tint,
                    "在海报左上角显示社区评分") { app.posterRatingBadge = it }
                SettingsDivider()
                SwitchRow("显示已看/未看角标", app.posterWatchedBadge, true, AppIcons.Check, tint,
                    "在海报右上角显示已看标记或未看集数") { app.posterWatchedBadge = it }
                SettingsDivider()
                SettingSegmentRow("海报大小", listOf("紧凑", "标准", "宽松"), posterSizes.indexOf(app.posterWidth),
                    { app.posterWidth = posterSizes[it] }, AppIcons.TabLibrary, tint)
                SettingsDivider()
                SwitchRow("显示焦点图", app.showFeature, true, AppIcons.TabHome, tint) { app.showFeature = it }
            }
            SettingsGroup("材质与辅助功能") {
                SettingSegmentRow("玻璃材质", GlassStyle.entries.map { it.label }, app.glassStyle.ordinal,
                    { app.glassStyle = GlassStyle.entries[it] }, AppIcons.SettingsAppearance, tint)
                SettingsDivider()
                SwitchRow("降低透明度", options.reduceTransparency, true, AppIcons.Eye, tint) {
                    app.accessibility = options.copy(reduceTransparency = it)
                }
                SettingsDivider()
                SwitchRow("减弱动态效果", options.reduceMotion, true, AppIcons.SettingsPlayback, tint) {
                    app.accessibility = options.copy(reduceMotion = it, reduceMotionByUser = it)
                }
                SettingsDivider()
                SwitchRow("大号文字", options.largeText, true, AppIcons.Subtitle, tint) {
                    app.accessibility = options.copy(largeText = it)
                }
            }
        }
        VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
    }
}

private fun DesktopController.chooseWallpaper() {
    val picker = java.awt.FileDialog(java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().activeWindow as? java.awt.Frame,
        "选择背景图", java.awt.FileDialog.LOAD)
    val selected = try {
        picker.setFilenameFilter { _, name -> name.substringAfterLast('.').lowercase() in setOf("jpg", "jpeg", "png", "webp") }
        picker.isVisible = true
        picker.files.firstOrNull()
    } finally {
        picker.dispose()
    } ?: return
    task {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            require(selected.isFile && selected.length() in 1..16_777_216) { "请选择不超过 16 MB 的图片" }
            val readable = runCatching {
                org.jetbrains.skia.Image.makeFromEncoded(selected.readBytes()).use { image ->
                    image.width.toLong() * image.height in 1..32_000_000
                }
            }.getOrDefault(false)
            require(readable) { "图片无法读取或分辨率过高" }
        }
        change { it.copy(appearance = it.appearance.copy(wallpaper = selected.absolutePath)) }
    }
}

@Composable
internal fun SettingsGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = AppTypography.body.medium, color = LocalPalette.current.sub, modifier = Modifier.semantics { heading() })
        SettingsCard(content)
    }
}
