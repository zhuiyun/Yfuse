package com.yfuse.feature.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yfuse.core.data.BadgePackRepository
import com.yfuse.core.data.ThemePreferences
import com.yfuse.core.designsystem.AppIcons
import com.yfuse.core.designsystem.AppShapes
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.DarkPalette
import com.yfuse.core.designsystem.Dimens
import com.yfuse.core.designsystem.GlassToolbarIconButton
import com.yfuse.core.designsystem.LightPalette
import com.yfuse.core.designsystem.LocalAccentColors
import com.yfuse.core.designsystem.LocalBadgePack
import com.yfuse.core.designsystem.LocalBuiltInBadgeStyle
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.MediaSpecBadgeRow
import com.yfuse.core.designsystem.OverlayOptionRow
import com.yfuse.core.designsystem.PosterWatchedBadge
import com.yfuse.core.designsystem.ResolvedMediaSpecBadgeIcon
import com.yfuse.core.designsystem.Section
import com.yfuse.core.designsystem.SettingTint
import com.yfuse.core.designsystem.SettingsCard
import com.yfuse.core.designsystem.SettingsDivider
import com.yfuse.core.designsystem.SwitchRow
import com.yfuse.core.designsystem.YfChip
import com.yfuse.core.designsystem.accessibilityLabel
import com.yfuse.core.designsystem.motionItem
import com.yfuse.core.model.BadgePackMatcher
import com.yfuse.core.model.BuiltInBadgeStyle
import com.yfuse.core.model.MediaSpecBadge
import com.yfuse.core.model.ResolvedSpecBadge
import com.yfuse.core.model.toBadgeMatchInput
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.koin.core.context.GlobalContext
import com.yfuse.core.designsystem.ThemeIcon as Icon
import com.yfuse.core.designsystem.ThemeText as Text

private enum class BadgePreviewBackdrop(
    val label: String,
) {
    FollowTheme("跟随主题"),
    Dark("深色底衬"),
    Light("浅色底衬"),
}

private data class PreviewSourceScenario(
    val serverName: String,
    val sourceTag: String,
    val recommended: Boolean,
    val badges: List<MediaSpecBadge>,
    val rawHint: String,
    val footer: String,
)

private data class BadgeGalleryGroup(
    val title: String,
    val badges: List<MediaSpecBadge>,
)

private val PreviewScenarios =
    listOf(
        PreviewSourceScenario(
            serverName = "alphatv",
            sourceTag = "4K 原盘",
            recommended = true,
            badges =
                listOf(
                    MediaSpecBadge.UHD_4K,
                    MediaSpecBadge.DOLBY_VISION,
                    MediaSpecBadge.HEVC_H265,
                    MediaSpecBadge.DOLBY_ATMOS,
                    MediaSpecBadge.DOLBY_TRUEHD,
                    MediaSpecBadge.CH_7_1,
                    MediaSpecBadge.BIT_10,
                ),
            rawHint = "Movie.2025.2160p.UHD.BluRay.REMUX.DV.HEVC.TrueHD.Atmos.7.1.10bit.mkv",
            footer = "68.4 GB · 82.6 Mbps",
        ),
        PreviewSourceScenario(
            serverName = "墨云阁",
            sourceTag = "WEB-DL",
            recommended = false,
            badges =
                listOf(
                    MediaSpecBadge.UHD_4K,
                    MediaSpecBadge.SDR,
                    MediaSpecBadge.HEVC_H265,
                    MediaSpecBadge.DOLBY_DIGITAL_PLUS,
                    MediaSpecBadge.CH_5_1,
                    MediaSpecBadge.FPS_60,
                ),
            rawHint = "Show.S01E01.2160p.WEB-DL.SDR.H265.DDP5.1.60fps.mp4",
            footer = "4.2 GB · 16.8 Mbps",
        ),
    )

private val FullBadgeGalleryGroups =
    listOf(
        BadgeGalleryGroup(
            title = "分辨率",
            badges =
                listOf(
                    MediaSpecBadge.UHD_4K,
                    MediaSpecBadge.HD_1080P,
                    MediaSpecBadge.HD_720P,
                    MediaSpecBadge.SD,
                ),
        ),
        BadgeGalleryGroup(
            title = "动态范围",
            badges =
                listOf(
                    MediaSpecBadge.DOLBY_VISION,
                    MediaSpecBadge.HDR10_PLUS,
                    MediaSpecBadge.HDR10,
                    MediaSpecBadge.HLG,
                    MediaSpecBadge.SDR,
                ),
        ),
        BadgeGalleryGroup(
            title = "视频编码",
            badges =
                listOf(
                    MediaSpecBadge.HEVC_H265,
                    MediaSpecBadge.AVC_H264,
                    MediaSpecBadge.AV1,
                    MediaSpecBadge.VP9,
                ),
        ),
        BadgeGalleryGroup(
            title = "音频格式",
            badges =
                listOf(
                    MediaSpecBadge.DOLBY_ATMOS,
                    MediaSpecBadge.DOLBY_TRUEHD,
                    MediaSpecBadge.DOLBY_DIGITAL_PLUS,
                    MediaSpecBadge.DOLBY_DIGITAL,
                    MediaSpecBadge.DTS_X,
                    MediaSpecBadge.DTS_HD,
                    MediaSpecBadge.DTS,
                    MediaSpecBadge.FLAC,
                    MediaSpecBadge.AAC,
                ),
        ),
        BadgeGalleryGroup(
            title = "声道、色深与帧率",
            badges =
                listOf(
                    MediaSpecBadge.CH_7_1,
                    MediaSpecBadge.CH_5_1,
                    MediaSpecBadge.BIT_10,
                    MediaSpecBadge.FPS_60,
                ),
        ),
    )

/**
 * Dedicated full-screen settings & live preview center for Yfuse's media spec badges,
 * external badge packs (BetterFormatter / CapyPlayer Fusion JSON), and poster corner badges.
 */
@Composable
internal fun BadgeCenterScreen(
    preferences: ThemePreferences,
    onBack: () -> Unit,
    onAddPack: () -> Unit,
) {
    val builtInStyle by preferences.builtInBadgeStyle.collectAsState()
    val mediaSpecBadges by preferences.mediaSpecBadges.collectAsState()
    val posterRatingBadge by preferences.posterRatingBadge.collectAsState()
    val posterWatchedBadge by preferences.posterWatchedBadge.collectAsState()
    val repository =
        remember { runCatching { GlobalContext.get().getOrNull<BadgePackRepository>() }.getOrNull() }
    val packs by remember(repository) { repository?.packs ?: MutableStateFlow(emptyList()) }.collectAsState()
    val activePackId by remember(repository) { repository?.activePackId ?: MutableStateFlow(null) }.collectAsState()
    val activePack by remember(repository) { repository?.activePack ?: MutableStateFlow(null) }.collectAsState()

    val scope = rememberCoroutineScope()
    val appPalette = LocalPalette.current

    var backdropMode by remember { mutableStateOf(BadgePreviewBackdrop.FollowTheme) }
    var showGroups by remember { mutableStateOf(false) }
    var galleryExpanded by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf<String?>(null) }
    var isError by remember { mutableStateOf(false) }

    val previewPalette =
        when (backdropMode) {
            BadgePreviewBackdrop.FollowTheme -> appPalette
            BadgePreviewBackdrop.Dark -> DarkPalette
            BadgePreviewBackdrop.Light -> LightPalette
        }

    val currentScheme =
        activePack?.name
            ?: when (builtInStyle) {
                BuiltInBadgeStyle.Colorful -> "内置影院铭牌"
                BuiltInBadgeStyle.Monochrome -> "内置极简矢量"
            }

    SettingsPage(
        title = "影音徽章",
        subtitle =
            when {
                !mediaSpecBadges && !posterRatingBadge && !posterWatchedBadge -> "外观设置已隐藏全部徽章"
                !mediaSpecBadges -> "$currentScheme · 已隐藏影音规格"
                else -> "当前方案 · $currentScheme"
            },
        onBack = onBack,
        headerActions = {
            GlassToolbarIconButton(
                icon = AppIcons.Add,
                contentDescription = "添加徽章包",
                onClick = onAddPack,
                enabled = repository != null,
            )
        },
    ) {
        motionItem(key = "badge-center-preview") {
            Section("场景实时预览") {
                Column(verticalArrangement = Arrangement.spacedBy(Dimens.space.sm)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(Dimens.space.xs),
                    ) {
                        BadgePreviewBackdrop.entries.forEach { mode ->
                            YfChip(
                                mode.label,
                                selected = backdropMode == mode,
                                onClick = { backdropMode = mode },
                            )
                        }
                    }

                    CompositionLocalProvider(
                        LocalPalette provides previewPalette,
                        LocalBadgePack provides activePack,
                        LocalBuiltInBadgeStyle provides builtInStyle,
                    ) {
                        Column(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .clip(AppShapes.card)
                                    .background(previewPalette.background)
                                    .border(Dimens.hairline, previewPalette.border, AppShapes.card)
                                    .padding(Dimens.space.sm),
                            verticalArrangement = Arrangement.spacedBy(Dimens.space.sm),
                        ) {
                            PreviewScenarios.forEach { scenario ->
                                PreviewSourceCard(scenario = scenario)
                            }
                            Text(
                                text = "提示：左右滑动卡片中的徽章条可预览溢出渐隐效果",
                                style = AppTypography.caption.regular,
                                color = previewPalette.sub2,
                                modifier = Modifier.padding(horizontal = Dimens.space.xs),
                            )
                        }
                    }
                }
            }
        }

        motionItem(key = "badge-center-scheme") {
            Section("徽章方案与外部包") {
                SettingsCard {
                    SwitchRow(
                        "显示影音徽章",
                        mediaSpecBadges,
                        true,
                        icon = AppIcons.Movie,
                        iconTint = SettingTint.appearance,
                        description = "显示杜比、分辨率和影音编码等规格",
                        onChange = preferences::setMediaSpecBadges,
                    )
                    SettingsDivider()
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(Dimens.space.sm),
                        verticalArrangement = Arrangement.spacedBy(Dimens.space.xs),
                    ) {
                        OverlayOptionRow(
                            label = "内置影院铭牌（彩色 · 默认）",
                            selected = activePackId == null && builtInStyle == BuiltInBadgeStyle.Colorful,
                            description = "26 枚 Cinema Emblem 矢量硬件铭牌，自动适配明暗主题",
                            onClick = {
                                repository?.selectPack(null)
                                preferences.setBuiltInBadgeStyle(BuiltInBadgeStyle.Colorful)
                                showGroups = false
                                feedback = null
                                isError = false
                            },
                        )
                        OverlayOptionRow(
                            label = "内置极简矢量（单色）",
                            selected = activePackId == null && builtInStyle == BuiltInBadgeStyle.Monochrome,
                            description = "极简单色矢量图标，随界面文字颜色统一呈现",
                            onClick = {
                                repository?.selectPack(null)
                                preferences.setBuiltInBadgeStyle(BuiltInBadgeStyle.Monochrome)
                                showGroups = false
                                feedback = null
                                isError = false
                            },
                        )

                        packs.forEach { summary ->
                            BadgePackOptionItem(
                                summary = summary,
                                selected = activePackId == summary.id,
                                onSelect = {
                                    repository?.selectPack(summary.id)
                                    showGroups = false
                                    feedback = null
                                    isError = false
                                },
                            )
                        }

                        val currentPack = activePack
                        if (currentPack != null && repository != null) {
                            Spacer(Modifier.height(Dimens.space.xs))
                            ActivePackActionBar(
                                pack = currentPack,
                                showGroups = showGroups,
                                busy = busy,
                                onToggleGroups = { showGroups = !showGroups },
                                onRefresh = {
                                    busy = true
                                    feedback = null
                                    isError = false
                                    scope.launch {
                                        val result = repository.refreshPack(currentPack.id)
                                        busy = false
                                        result
                                            .onSuccess { updated ->
                                                feedback = "已刷新「${updated.name}」（${updated.filterCount} 条规则）"
                                                isError = false
                                            }.onFailure { err ->
                                                feedback = err.message ?: "刷新失败"
                                                isError = true
                                            }
                                    }
                                },
                                onDelete = {
                                    repository.deletePack(currentPack.id)
                                    showGroups = false
                                    feedback = "已删除「${currentPack.name}」并恢复内置徽章"
                                    isError = false
                                },
                            )

                            if (showGroups && currentPack.document.groups.isNotEmpty()) {
                                Spacer(Modifier.height(Dimens.space.xs))
                                BadgeGroupToggleList(
                                    pack = currentPack,
                                    onToggle = { groupId, enabled ->
                                        repository.setGroupEnabled(currentPack.id, groupId, enabled)
                                    },
                                )
                            }
                        }

                        if (!feedback.isNullOrBlank()) {
                            Text(
                                text = feedback.orEmpty(),
                                style = AppTypography.caption.regular,
                                color = if (isError) appPalette.error else appPalette.sub2,
                                modifier = Modifier.padding(horizontal = Dimens.space.xs),
                            )
                        }
                    }
                }
            }
        }

        motionItem(key = "badge-center-gallery") {
            Section("徽章图谱（${FullBadgeGalleryGroups.sumOf { it.badges.size }} 项）") {
                Column(verticalArrangement = Arrangement.spacedBy(Dimens.space.xs)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text =
                                if (activePack != null) "逐项预览外部与内置徽章" else "预览内置徽章",
                            style = AppTypography.caption.medium,
                            color = appPalette.sub2,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        YfChip(
                            if (galleryExpanded) "收起图谱" else "展开图谱",
                            selected = galleryExpanded,
                            onClick = { galleryExpanded = !galleryExpanded },
                        )
                    }

                    if (galleryExpanded) {
                        CompositionLocalProvider(
                            LocalPalette provides previewPalette,
                            LocalBadgePack provides activePack,
                            LocalBuiltInBadgeStyle provides builtInStyle,
                        ) {
                            Column(
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(AppShapes.card)
                                        .background(previewPalette.card)
                                        .border(Dimens.hairline, previewPalette.border, AppShapes.card)
                                        .padding(Dimens.space.md),
                                verticalArrangement = Arrangement.spacedBy(Dimens.space.md),
                            ) {
                                FullBadgeGalleryGroups.forEachIndexed { index, group ->
                                    if (index > 0) SettingsDivider()
                                    Column(verticalArrangement = Arrangement.spacedBy(Dimens.space.xs)) {
                                        Text(
                                            text = group.title,
                                            style = AppTypography.caption.strong,
                                            color = previewPalette.sub,
                                        )
                                        FlowRow(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(Dimens.space.sm),
                                            verticalArrangement = Arrangement.spacedBy(Dimens.space.sm),
                                        ) {
                                            group.badges.forEach { spec ->
                                                val item =
                                                    remember(activePack, spec) {
                                                        val input = listOf(spec).toBadgeMatchInput()
                                                        BadgePackMatcher
                                                            .resolve(
                                                                pack = activePack,
                                                                input = input,
                                                                maxBadges = 1,
                                                            ).first()
                                                    }
                                                BadgePreviewTile(item = item, label = spec.accessibilityLabel())
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        motionItem(key = "badge-center-poster-badges") {
            Section("海报角标") {
                SettingsCard {
                    PosterCornerBadgePreviewRow(
                        showRating = posterRatingBadge,
                        showWatched = posterWatchedBadge,
                    )
                    SettingsDivider()
                    SwitchRow(
                        "显示评分角标",
                        posterRatingBadge,
                        true,
                        icon = AppIcons.StarFilled,
                        iconTint = SettingTint.appearance,
                        description = "在海报左上角显示社区评分",
                        onChange = preferences::setPosterRatingBadge,
                    )
                    SettingsDivider()
                    SwitchRow(
                        "显示已看/未看角标",
                        posterWatchedBadge,
                        true,
                        icon = AppIcons.Check,
                        iconTint = SettingTint.appearance,
                        description = "在海报右上角显示已看完标记或未看集数",
                        onChange = preferences::setPosterWatchedBadge,
                    )
                }
            }
        }
    }
}

@Composable
internal fun BadgePreviewTile(
    item: ResolvedSpecBadge,
    label: String? = null,
) {
    val palette = LocalPalette.current
    var imageFailed by remember(item) { mutableStateOf(false) }
    val builtIn = item as? ResolvedSpecBadge.BuiltIn
    val image = item as? ResolvedSpecBadge.ExternalImage
    val fallback = imageFailed && (image?.fallbackBadge != null || !image?.coveredBadges.isNullOrEmpty())
    val badgeLabel = label ?: builtIn?.badge?.accessibilityLabel() ?: item.accessibilityLabel
    Column(
        modifier = Modifier.widthIn(min = 74.dp, max = 140.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Box(
            modifier = Modifier.heightIn(min = 36.dp),
            contentAlignment = Alignment.Center,
        ) {
            ResolvedMediaSpecBadgeIcon(item, palette.text, onImageError = { imageFailed = true })
        }
        Text(badgeLabel, style = AppTypography.caption.strong, color = palette.text)
        Text(
            when {
                fallback -> "内置回退"
                imageFailed -> "图标不可用"
                builtIn != null -> "内置"
                else -> "外部徽章"
            },
            style = AppTypography.caption.regular,
            color = palette.sub2,
        )
    }
}

@Composable
private fun PreviewSourceCard(scenario: PreviewSourceScenario) {
    val palette = LocalPalette.current
    val accent = LocalAccentColors.current
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(AppShapes.card)
                .background(palette.card)
                .border(Dimens.hairline, palette.border, AppShapes.card)
                .padding(horizontal = Dimens.space.md, vertical = Dimens.space.sm),
        verticalArrangement = Arrangement.spacedBy(Dimens.space.xs),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Dimens.space.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                AppIcons.Server,
                contentDescription = null,
                tint = palette.sub,
                modifier = Modifier.size(14.dp),
            )
            Text(
                text = "${scenario.serverName} · ${scenario.sourceTag}",
                style = AppTypography.body.strong,
                color = palette.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (scenario.recommended) {
                Text(
                    text = "推荐",
                    style = AppTypography.caption.strong,
                    color = accent.accent,
                    modifier =
                        Modifier
                            .clip(AppShapes.pill)
                            .background(accent.container)
                            .padding(horizontal = 7.dp, vertical = 2.dp),
                )
            }
        }

        MediaSpecBadgeRow(
            badges = scenario.badges,
            tint = palette.text,
            rawHint = scenario.rawHint,
            modifier = Modifier.fillMaxWidth(),
        )

        Text(
            text = scenario.footer,
            style = AppTypography.caption.regular,
            color = palette.sub2,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun PosterCornerBadgePreviewRow(
    showRating: Boolean,
    showWatched: Boolean,
) {
    val palette = LocalPalette.current
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = Dimens.space.md, vertical = Dimens.space.sm),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "角标预览",
            style = AppTypography.caption.medium,
            color = palette.sub,
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(Dimens.space.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (showRating) {
                Row(
                    modifier =
                        Modifier
                            .clip(AppShapes.pill)
                            .background(Color.Black.copy(alpha = 0.68f))
                            .padding(horizontal = 7.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        AppIcons.StarFilled,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(11.dp),
                    )
                    Text(
                        text = "8.9",
                        style = AppTypography.caption.strong,
                        color = Color.White,
                    )
                }
            }
            if (showWatched) {
                PosterWatchedBadge(played = false, unplayedCount = 12)
                PosterWatchedBadge(played = true, unplayedCount = null)
            }
            if (!showRating && !showWatched) {
                Text(
                    text = "已隐藏全部海报角标",
                    style = AppTypography.caption.regular,
                    color = palette.sub2,
                )
            }
        }
    }
}
