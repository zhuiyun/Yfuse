package com.yfuse.feature.profile

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.dp
import com.yfuse.app.LocalWideWindow
import com.yfuse.core.data.BadgePackRepository
import com.yfuse.core.data.ThemePreferences
import com.yfuse.core.designsystem.AppIcons
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.Dimens
import com.yfuse.core.designsystem.LocalAccentColors
import com.yfuse.core.designsystem.LocalMotionBudget
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.LocalRouteVisible
import com.yfuse.core.designsystem.Motion
import com.yfuse.core.designsystem.MotionTheme
import com.yfuse.core.designsystem.Section
import com.yfuse.core.designsystem.SettingRow
import com.yfuse.core.designsystem.SettingTint
import com.yfuse.core.designsystem.SettingsCard
import com.yfuse.core.designsystem.SettingsDivider
import com.yfuse.core.designsystem.SwitchRow
import com.yfuse.core.designsystem.ThemeMode
import com.yfuse.core.designsystem.ThemeText
import com.yfuse.core.designsystem.motionItem
import com.yfuse.core.designsystem.platformAnimationsDisabled
import com.yfuse.core.model.BuiltInBadgeStyle
import com.yfuse.core.widget.widgetRepository
import com.yfuse.feature.widgets.WidgetWorkspaceScreen
import kotlinx.coroutines.flow.MutableStateFlow
import org.koin.core.context.GlobalContext

internal enum class AppearanceAction {
    Background,
    Startup,
    MotionTheme,
    LoadingAnimation,
    PlayerTransition,
    ParticleLight,
}

/** Each page keeps one purpose; all controls still write the original preference keys. */
@Composable
internal fun AppearanceSettingsScreen(
    page: ProfilePage,
    preferences: ThemePreferences,
    brandSummary: String,
    onBack: () -> Unit,
    onOpenPage: (ProfilePage) -> Unit,
    onAction: (AppearanceAction) -> Unit,
) {
    when (page) {
        ProfilePage.AppearanceLayout -> LayoutSettingsPage(preferences, onBack, onAction)
        ProfilePage.AppearanceMotion -> MotionSettingsPage(preferences, onBack, onAction)
        ProfilePage.AppearanceAccessibility -> AccessibilitySettingsPage(preferences, onBack)
        ProfilePage.AppearanceBadges ->
            BadgeCenterScreen(
                preferences = preferences,
                onBack = onBack,
                onAddPack = { onOpenPage(ProfilePage.AppearanceBadgeImport) },
            )
        else -> AppearanceOverview(preferences, brandSummary, onBack, onOpenPage, onAction)
    }
}

@Composable
private fun AppearanceOverview(
    prefs: ThemePreferences,
    brandSummary: String,
    onBack: () -> Unit,
    onOpenPage: (ProfilePage) -> Unit,
    onAction: (AppearanceAction) -> Unit,
) {
    val posterNames by prefs.posterNames.collectAsState()
    val posterRatingBadge by prefs.posterRatingBadge.collectAsState()
    val posterWatchedBadge by prefs.posterWatchedBadge.collectAsState()
    val builtInBadgeStyle by prefs.builtInBadgeStyle.collectAsState()
    val badgePackRepository =
        remember { runCatching { GlobalContext.get().getOrNull<BadgePackRepository>() }.getOrNull() }
    val activeBadgePack by remember(badgePackRepository) {
        badgePackRepository?.activePack ?: MutableStateFlow(null)
    }.collectAsState()
    val mode by prefs.mode.collectAsState()
    val background by prefs.backgroundImage.collectAsState()
    val motion by prefs.motionTheme.collectAsState()
    val modes = listOf(ThemeMode.Light, ThemeMode.System, ThemeMode.Dark)
    SettingsPage(title = "外观与交互", onBack = onBack, showBackButton = !LocalWideWindow.current) {
        motionItem(key = "appearance-theme") {
            Box(Modifier.padding(horizontal = Dimens.pageHorizontal)) {
                SettingsCard {
                    SettingSegmentRow(
                        "主题",
                        modes.map { it.label },
                        modes.indexOf(mode),
                        { prefs.setMode(modes[it]) },
                        AppIcons.Cloud,
                        SettingTint.appearance,
                    )
                }
            }
        }
        motionItem(key = "appearance-style") {
            Section("背景与图标") {
                SettingsCard {
                    SettingRow(
                        "背景图",
                        if (background == null) "未设置" else "已设置",
                        true,
                        { onAction(AppearanceAction.Background) },
                        AppIcons.AspectFit,
                        SettingTint.appearance,
                    )
                    SettingsDivider()
                    SettingRow(
                        "Logo 与开屏动画",
                        brandSummary,
                        true,
                        { onOpenPage(ProfilePage.Splash) },
                        AppIcons.StarFilled,
                        SettingTint.appearance,
                    )
                }
            }
        }
        motionItem(key = "appearance-pages") {
            Section("布局与交互") {
                SettingsCard {
                    SwitchRow(
                        POSTER_NAMES_SETTING_LABEL,
                        posterNames,
                        true,
                        icon = AppIcons.Subtitle,
                        iconTint = SettingTint.appearance,
                        description = "显示各页面海报下方的片名和附属文字",
                        onChange = prefs::setPosterNames,
                    )
                    SettingsDivider()
                    SwitchRow(
                        "显示评分角标",
                        posterRatingBadge,
                        true,
                        icon = AppIcons.StarFilled,
                        iconTint = SettingTint.appearance,
                        description = "在海报左上角显示社区评分",
                        onChange = prefs::setPosterRatingBadge,
                    )
                    SettingsDivider()
                    SwitchRow(
                        "显示已看/未看角标",
                        posterWatchedBadge,
                        true,
                        icon = AppIcons.Check,
                        iconTint = SettingTint.appearance,
                        description = "在海报右上角显示已看完标记或未看集数",
                        onChange = prefs::setPosterWatchedBadge,
                    )
                    SettingsDivider()
                    SettingRow(
                        "影音徽章",
                        activeBadgePack?.name
                            ?: when (builtInBadgeStyle) {
                                BuiltInBadgeStyle.Colorful -> "内置影院铭牌"
                                BuiltInBadgeStyle.Monochrome -> "内置极简矢量"
                            },
                        true,
                        { onOpenPage(ProfilePage.AppearanceBadges) },
                        AppIcons.Movie,
                        SettingTint.appearance,
                    )
                    SettingsDivider()
                    SettingRow(
                        "首页与导航",
                        "启动页、组件与导航栏",
                        true,
                        { onOpenPage(ProfilePage.AppearanceLayout) },
                        AppIcons.Home,
                        SettingTint.components,
                    )
                    SettingsDivider()
                    SettingRow(
                        "动画与动效",
                        motion.label,
                        true,
                        { onOpenPage(ProfilePage.AppearanceMotion) },
                        AppIcons.Movie,
                        SettingTint.components,
                    )
                    SettingsDivider()
                    SettingRow(
                        "辅助功能",
                        "文字、透明度与减少动画",
                        true,
                        { onOpenPage(ProfilePage.AppearanceAccessibility) },
                        AppIcons.Subtitle,
                        SettingTint.language,
                    )
                }
            }
        }
        motionItem(key = "appearance-glass") {
            Section("玻璃效果") {
                SettingsCard {
                    SwitchRow(
                        "玻璃效果",
                        !prefs.reduceTransparency.collectAsState().value,
                        true,
                        icon = AppIcons.AspectFill,
                        iconTint = SettingTint.components,
                        onChange = { prefs.setReduceTransparency(!it) },
                    )
                    SettingsDivider()
                    SwitchRow(
                        "动态流光",
                        prefs.glassFlow.collectAsState().value,
                        true,
                        icon = AppIcons.AspectFill,
                        iconTint = SettingTint.components,
                        onChange = prefs::setGlassFlow,
                    )
                    SettingsDivider()
                    SwitchRow(
                        "边缘折射",
                        prefs.glassRefraction.collectAsState().value,
                        true,
                        icon = AppIcons.AspectFill,
                        iconTint = SettingTint.components,
                        onChange = prefs::setGlassRefraction,
                    )
                    SettingsDivider()
                    SwitchRow(
                        "曲面轮播",
                        prefs.glassCurve.collectAsState().value,
                        true,
                        icon = AppIcons.AspectFill,
                        iconTint = SettingTint.components,
                        onChange = prefs::setGlassCurve,
                    )
                    SettingsDivider()
                    SwitchRow(
                        "低功耗玻璃",
                        prefs.glassEconomy.collectAsState().value,
                        true,
                        icon = AppIcons.AspectFill,
                        iconTint = SettingTint.components,
                        onChange = prefs::setGlassEconomy,
                    )

                    SettingsDivider()
                    SwitchRow(
                        "动态高光",
                        prefs.glassLight.collectAsState().value,
                        true,
                        icon = AppIcons.AspectFill,
                        iconTint = SettingTint.components,
                        onChange = prefs::setGlassLight,
                    )
                    SettingsDivider()
                    SwitchRow(
                        "触觉反馈",
                        prefs.glassHaptics.collectAsState().value,
                        true,
                        icon = AppIcons.AspectFill,
                        iconTint = SettingTint.components,
                        onChange = prefs::setGlassHaptics,
                    )
                    SettingsDivider()
                    SwitchRow(
                        "海报动态取色",
                        prefs.glassArtwork.collectAsState().value,
                        true,
                        icon = AppIcons.AspectFill,
                        iconTint = SettingTint.components,
                        onChange = prefs::setGlassArtwork,
                    )
                    SettingsDivider()
                    SwitchRow(
                        "增强文字对比度",
                        prefs.glassContrast.collectAsState().value,
                        true,
                        icon = AppIcons.AspectFill,
                        iconTint = SettingTint.components,
                        onChange = prefs::setGlassContrast,
                    )
                    SettingsDivider()
                    SettingSegmentRow(
                        "玻璃浓度",
                        listOf("轻", "标准", "强"),
                        prefs.glassDensity.collectAsState().value,
                        prefs::setGlassDensity,
                        AppIcons.AspectFill,
                        SettingTint.components,
                    )
                    SettingsDivider()
                    SettingSegmentRow(
                        "模糊强度",
                        listOf("轻", "标准", "强"),
                        prefs.glassBlur.collectAsState().value,
                        prefs::setGlassBlur,
                        AppIcons.AspectFill,
                        SettingTint.components,
                    )
                    SettingsDivider()
                    SettingRow(
                        "恢复玻璃默认设置",
                        embedded = true,
                        onClick = prefs::resetGlass,
                        showChevron = false,
                        supporting = "保留辅助功能中的减少透明效果与减少动画",
                    )
                }
            }
        }
    }
}

@Composable
private fun LayoutSettingsPage(
    prefs: ThemePreferences,
    onBack: () -> Unit,
    onAction: (AppearanceAction) -> Unit,
) {
    val startup by prefs.startupTab.collectAsState()
    val customHome by prefs.customHomeVisible.collectAsState()
    val carousel by prefs.libraryCarousel.collectAsState()
    val collapse by prefs.navCollapseOnScroll.collectAsState()
    var manageWidgets by remember { mutableStateOf(false) }
    if (manageWidgets) WidgetWorkspaceScreen(remember { widgetRepository() }, onClose = { manageWidgets = false })
    val dock = if (customHome) "媒体库   首页   观看   服务器   我的" else "媒体库   观看   服务器   我的"
    SettingsPage(title = "首页与导航", subtitle = dock, onBack = onBack) {
        motionItem(key = "layout-home") {
            Section("首页") {
                SettingsCard {
                    SettingRow(
                        "启动进入",
                        startup.label,
                        true,
                        { onAction(AppearanceAction.Startup) },
                        AppIcons.Home,
                        SettingTint.general,
                    )
                    SettingsDivider()
                    SwitchRow(
                        "自定义首页",
                        customHome,
                        true,
                        icon = AppIcons.Home,
                        iconTint = SettingTint.components,
                        description = "在底栏显示为「首页」。关闭后保留页面和组件",
                        onChange = prefs::setCustomHomeVisible,
                    )
                    SettingsDivider()
                    SettingRow(
                        "首页与组件管理",
                        "布局、组件与备份",
                        true,
                        { manageWidgets = true },
                        AppIcons.Grid,
                        SettingTint.components,
                    )
                    SettingsDivider()
                    WidgetCutoutSettingsRow()
                }
            }
        }
        motionItem(key = "layout-navigation") {
            Section("浏览与导航") {
                SettingsCard {
                    SwitchRow(
                        "库页轮播图",
                        carousel,
                        true,
                        icon = AppIcons.Grid,
                        iconTint = SettingTint.library,
                        onChange = prefs::setLibraryCarousel,
                    )
                    SettingsDivider()
                    SwitchRow(
                        "滚动时收起导航栏",
                        collapse,
                        true,
                        icon = AppIcons.Collapse,
                        iconTint = SettingTint.general,
                        description = "向下收起，回滑或点击展开",
                        onChange = prefs::setNavCollapseOnScroll,
                    )
                }
            }
        }
    }
}

@Composable
private fun MotionSettingsPage(
    prefs: ThemePreferences,
    onBack: () -> Unit,
    onAction: (AppearanceAction) -> Unit,
) {
    val theme by prefs.motionTheme.collectAsState()
    val reduced by prefs.reduceMotion.collectAsState()
    val systemOff = platformAnimationsDisabled()
    val budget = LocalMotionBudget.current
    val effective =
        when {
            systemOff -> "系统已关闭动画"
            reduced -> "已启用减少动画"
            budget.powerSave -> "省电模式 · 静息"
            budget.lowRam -> "低内存设备 · 静息"
            else -> "当前生效 · ${theme.label}"
        }
    val limited = reduced || systemOff || budget.reduced
    SettingsPage(title = "动画与动效", subtitle = effective, onBack = onBack) {
        motionItem(key = "motion-theme") {
            Section("整体风格") {
                SettingsCard {
                    SettingRow(
                        "动效主题",
                        theme.label,
                        true,
                        { onAction(AppearanceAction.MotionTheme) },
                        AppIcons.Movie,
                        SettingTint.components,
                        supporting = if (limited) "已保存所选风格，限制解除后生效" else theme.description,
                        trailingLabel = theme.label,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 11.dp),
                    )
                    ThemeMotionPreview(theme, limited)
                }
            }
        }
        motionItem(key = "motion-details") {
            Section("单项动效") { MotionDetailRows(prefs, theme, limited, onAction) }
        }
    }
}

@Composable
private fun ThemeMotionPreview(
    theme: MotionTheme,
    reduced: Boolean,
) {
    val amount = remember { Animatable(1f) }
    val ink = LocalAccentColors.current.accent
    val rail = LocalPalette.current.card3
    var replay by remember { mutableStateOf(0) }
    val visible = LocalRouteVisible.current
    LaunchedEffect(theme, reduced, replay, visible) {
        if (reduced || !visible) {
            amount.snapTo(1f)
        } else {
            amount.snapTo(0f)
            amount.animateTo(1f, Motion.tween(Motion.PUSH))
        }
    }
    if (!reduced) {
        TextButton(onClick = { replay++ }, modifier = Modifier.padding(horizontal = 8.dp)) {
            ThemeText("重播当前动效", style = AppTypography.caption.medium, color = ink)
        }
    }
    Canvas(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).height(24.dp)) {
        val radius = CornerRadius(size.height / 2f)
        drawRoundRect(rail, cornerRadius = radius)
        val p = amount.value
        val width = size.height * (1f + if (theme == MotionTheme.Cinema) 1.5f * p else 0f)
        val position = if (theme == MotionTheme.Calm) 1f else p
        drawRoundRect(
            ink.copy(alpha = if (theme == MotionTheme.Calm) p else 1f),
            topLeft = Offset((size.width - width).coerceAtLeast(0f) * position, 0f),
            size = Size(width, size.height),
            cornerRadius = radius,
        )
    }
}

@Composable
private fun MotionDetailRows(
    prefs: ThemePreferences,
    theme: MotionTheme,
    reduced: Boolean,
    onAction: (AppearanceAction) -> Unit,
) {
    val pulse by prefs.pulseSweep.collectAsState()
    val particles by prefs.particleLight.collectAsState()
    val loading by prefs.loadingAnimation.collectAsState()
    val transition by prefs.playerTransition.collectAsState()
    val enabled = !reduced && theme != MotionTheme.Calm
    val reason =
        when {
            reduced -> "减少动画已生效"
            theme == MotionTheme.Calm -> "跟随静息主题"
            else -> null
        }
    SettingsCard {
        SwitchRow(
            "搜索与导航动效",
            pulse,
            true,
            icon = AppIcons.SearchTab,
            iconTint = SettingTint.components,
            enabled = enabled,
            description = reason,
            onChange = prefs::setPulseSweep,
        )
        SettingsDivider()
        SettingRow(
            "粒子光效",
            reason ?: particles.label,
            true,
            { onAction(AppearanceAction.ParticleLight) },
            AppIcons.StarFilled,
            SettingTint.components,
            enabled = enabled,
        )
        SettingsDivider()
        SettingRow(
            "加载动画",
            reason ?: loading.label,
            true,
            { onAction(AppearanceAction.LoadingAnimation) },
            AppIcons.Refresh,
            SettingTint.components,
            enabled = enabled,
        )
        SettingsDivider()
        SettingRow(
            "播放器进出场",
            reason ?: if (theme == MotionTheme.Cinema) "跟随影院主题" else transition.label,
            true,
            { onAction(AppearanceAction.PlayerTransition) },
            AppIcons.Play,
            SettingTint.components,
            enabled = enabled && theme == MotionTheme.Classic,
        )
    }
}

@Composable
private fun AccessibilitySettingsPage(
    prefs: ThemePreferences,
    onBack: () -> Unit,
) {
    val transparency by prefs.reduceTransparency.collectAsState()
    val largeText by prefs.largeText.collectAsState()
    val reduced by prefs.reduceMotion.collectAsState()
    val systemOff = platformAnimationsDisabled()
    val budget = LocalMotionBudget.current
    val active =
        listOfNotNull(
            "系统已关闭动画".takeIf { systemOff },
            "减少动画".takeIf { reduced && !systemOff },
            "省电模式".takeIf { budget.powerSave },
            "低内存设备".takeIf { budget.lowRam },
            "减少透明效果".takeIf { transparency },
            "大号文字".takeIf { largeText },
        )
    SettingsPage(title = "辅助功能", subtitle = active.joinToString(" · ").ifEmpty { "使用标准显示" }, onBack = onBack) {
        motionItem(key = "accessibility-display") {
            Section("显示") {
                SettingsCard {
                    SwitchRow(
                        "大号文字",
                        largeText,
                        true,
                        icon = AppIcons.Subtitle,
                        iconTint = SettingTint.language,
                        onChange = prefs::setLargeText,
                    )
                    SettingsDivider()
                    SwitchRow(
                        "减少透明效果",
                        transparency,
                        true,
                        icon = AppIcons.AspectFill,
                        iconTint = SettingTint.components,
                        onChange = prefs::setReduceTransparency,
                    )
                }
            }
        }
        motionItem(key = "accessibility-motion") {
            Section("动画") {
                SettingsCard {
                    SwitchRow(
                        "减少动画",
                        reduced,
                        true,
                        icon = AppIcons.Pause,
                        iconTint = SettingTint.advanced,
                        description = if (systemOff) "系统已关闭动画，应用自动遵循" else "保留必要反馈，减少页面与装饰动画",
                        onChange = prefs::setReduceMotion,
                    )
                }
            }
        }
    }
}
