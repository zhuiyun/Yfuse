package com.yfuse.feature.profile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import com.yfuse.core.data.BadgePackRepository
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.Dimens
import com.yfuse.core.designsystem.GlassDialog
import com.yfuse.core.designsystem.LocalBadgePack
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.MediaSpecBadgeRow
import com.yfuse.core.designsystem.OverlayButton
import com.yfuse.core.designsystem.OverlayButtonTone
import com.yfuse.core.designsystem.OverlayHeader
import com.yfuse.core.designsystem.OverlayOptionRow
import com.yfuse.core.designsystem.SettingsDivider
import com.yfuse.core.designsystem.SwitchRow
import com.yfuse.core.designsystem.YfFormField
import com.yfuse.core.model.BadgePackSummary
import com.yfuse.core.model.BuiltInBadgeStyle
import com.yfuse.core.model.ImportedBadgePack
import com.yfuse.core.model.MediaSpecBadge
import kotlinx.coroutines.launch
import com.yfuse.core.designsystem.ThemeText as Text

private enum class BadgeImportMode(
    val label: String,
) {
    Url("链接导入"),
    Json("粘贴 JSON"),
}

private val PreviewSpecBadges =
    listOf(
        MediaSpecBadge.UHD_4K,
        MediaSpecBadge.DOLBY_VISION,
        MediaSpecBadge.DOLBY_ATMOS,
        MediaSpecBadge.HEVC_H265,
        MediaSpecBadge.DTS_X,
        MediaSpecBadge.CH_7_1,
    )

/**
 * Appearance sheet for selecting, importing, refreshing, toggling groups on, and deleting
 * external Fusion Filters / BetterFormatter / CapyPlayer badge packs.
 */
@Composable
internal fun BadgePackSettingsSheet(
    repository: BadgePackRepository,
    builtInStyle: BuiltInBadgeStyle = BuiltInBadgeStyle.Colorful,
    onSelectBuiltInStyle: (BuiltInBadgeStyle) -> Unit = {},
    onDismiss: () -> Unit,
) {
    val packs by repository.packs.collectAsState()
    val activePackId by repository.activePackId.collectAsState()
    val activePack by repository.activePack.collectAsState()
    val scope = rememberCoroutineScope()

    var importMode by remember { mutableStateOf(BadgeImportMode.Url) }
    var urlDraft by remember { mutableStateOf("") }
    var nameDraft by remember { mutableStateOf("") }
    var jsonDraft by remember { mutableStateOf("") }
    var showGroups by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf<String?>(null) }
    var isError by remember { mutableStateOf(false) }

    GlassDialog(onDismiss = onDismiss) {
        val palette = LocalPalette.current
        OverlayHeader(
            title = "影音徽章包",
            subtitle = "兼容 BetterFormatter 与 CapyPlayer/Fusion JSON，支持 PNG 与 SVG 图标，未命中时自动回退内置矢量。",
            onClose = onDismiss,
        )

        OverlayOptionRow(
            label = "内置流光（彩色 · 默认）",
            selected = activePackId == null && builtInStyle == BuiltInBadgeStyle.Colorful,
            description = "Cinema Chroma 影院流光配色，26 项规格自动适配明暗主题",
            onClick = {
                repository.selectPack(null)
                onSelectBuiltInStyle(BuiltInBadgeStyle.Colorful)
                showGroups = false
                feedback = null
                isError = false
            },
        )
        CompositionLocalProvider(LocalBadgePack provides null) {
            MediaSpecBadgeRow(
                badges = PreviewSpecBadges,
                tint = palette.sub,
                style = BuiltInBadgeStyle.Colorful,
                modifier = Modifier.fillMaxWidth().padding(horizontal = Dimens.space.sm, vertical = Dimens.space.xs),
            )
        }

        Spacer(Modifier.height(Dimens.space.xs))
        OverlayOptionRow(
            label = "内置极简（单色）",
            selected = activePackId == null && builtInStyle == BuiltInBadgeStyle.Monochrome,
            description = "单色极简矢量图标，随界面文字颜色统一呈现",
            onClick = {
                repository.selectPack(null)
                onSelectBuiltInStyle(BuiltInBadgeStyle.Monochrome)
                showGroups = false
                feedback = null
                isError = false
            },
        )
        CompositionLocalProvider(LocalBadgePack provides null) {
            MediaSpecBadgeRow(
                badges = PreviewSpecBadges,
                tint = palette.sub,
                style = BuiltInBadgeStyle.Monochrome,
                modifier = Modifier.fillMaxWidth().padding(horizontal = Dimens.space.sm, vertical = Dimens.space.xs),
            )
        }

        packs.forEach { summary ->
            Spacer(Modifier.height(Dimens.space.xs))
            BadgePackOptionItem(
                summary = summary,
                selected = activePackId == summary.id,
                onSelect = {
                    repository.selectPack(summary.id)
                    showGroups = false
                    feedback = null
                    isError = false
                },
            )
        }

        val currentPack = activePack
        if (currentPack != null) {
            Spacer(Modifier.height(Dimens.space.sm))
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
                    feedback = "已删除「${currentPack.name}」并恢复内置矢量徽章"
                    isError = false
                },
            )

            if (showGroups && currentPack.document.groups.isNotEmpty()) {
                Spacer(Modifier.height(Dimens.space.sm))
                BadgeGroupToggleList(
                    pack = currentPack,
                    onToggle = { groupId, enabled ->
                        repository.setGroupEnabled(currentPack.id, groupId, enabled)
                    },
                )
            }
        }

        Spacer(Modifier.height(Dimens.space.md))
        SettingsDivider()
        Spacer(Modifier.height(Dimens.space.md))

        Text(
            text = "导入外部徽章包",
            style = AppTypography.body.strong,
            color = palette.text,
        )
        Spacer(Modifier.height(Dimens.space.xs))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Dimens.space.sm),
        ) {
            BadgeImportMode.entries.forEach { mode ->
                OverlayButton(
                    label = mode.label,
                    onClick = {
                        importMode = mode
                        feedback = null
                        isError = false
                    },
                    modifier = Modifier.weight(1f),
                    tone = if (importMode == mode) OverlayButtonTone.Primary else OverlayButtonTone.Plain,
                    enabled = !busy,
                )
            }
        }

        Spacer(Modifier.height(Dimens.space.sm))

        when (importMode) {
            BadgeImportMode.Url -> {
                YfFormField(
                    value = urlDraft,
                    onValueChange = { urlDraft = it.replace("\r", "").replace("\n", "") },
                    label = "徽章 JSON 链接",
                    placeholder = "https://.../badges.json",
                    enabled = !busy,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                )
                Spacer(Modifier.height(Dimens.space.xs))
                YfFormField(
                    value = nameDraft,
                    onValueChange = { nameDraft = it.take(48) },
                    label = "显示名称（可选）",
                    placeholder = "留空则从链接自动命名",
                    enabled = !busy,
                )
            }

            BadgeImportMode.Json -> {
                YfFormField(
                    value = nameDraft,
                    onValueChange = { nameDraft = it.take(48) },
                    label = "徽章包名称",
                    placeholder = "例如：BetterFormatter / 自定义包",
                    enabled = !busy,
                )
                Spacer(Modifier.height(Dimens.space.xs))
                YfFormField(
                    value = jsonDraft,
                    onValueChange = { jsonDraft = it },
                    label = "JSON 内容",
                    placeholder = "{\"groups\": [...], \"filters\": [...]}",
                    enabled = !busy,
                    singleLine = false,
                )
            }
        }

        if (!feedback.isNullOrBlank()) {
            Spacer(Modifier.height(Dimens.space.xs))
            Text(
                text = feedback.orEmpty(),
                style = AppTypography.caption.regular,
                color = if (isError) palette.error else palette.sub2,
            )
        }

        Spacer(Modifier.height(Dimens.space.md))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Dimens.space.sm),
        ) {
            OverlayButton(
                label = "关闭",
                onClick = onDismiss,
                modifier = Modifier.weight(1f),
                tone = OverlayButtonTone.Plain,
                enabled = !busy,
            )
            val canImport =
                when (importMode) {
                    BadgeImportMode.Url -> urlDraft.isNotBlank()
                    BadgeImportMode.Json -> jsonDraft.isNotBlank()
                }
            OverlayButton(
                label = "导入并启用",
                onClick = {
                    busy = true
                    feedback = null
                    isError = false
                    scope.launch {
                        val result =
                            when (importMode) {
                                BadgeImportMode.Url -> repository.importFromUrl(urlDraft, nameDraft)
                                BadgeImportMode.Json -> repository.importFromJson(jsonDraft, nameDraft)
                            }
                        busy = false
                        result
                            .onSuccess { summary ->
                                urlDraft = ""
                                jsonDraft = ""
                                nameDraft = ""
                                feedback = "已导入「${summary.name}」（${summary.groupCount} 分组，${summary.filterCount} 条规则）"
                                isError = false
                            }.onFailure { err ->
                                feedback = err.message ?: "导入失败，请检查链接或 JSON 格式"
                                isError = true
                            }
                    }
                },
                modifier = Modifier.weight(1f),
                tone = OverlayButtonTone.Primary,
                enabled = canImport && !busy,
                loading = busy,
            )
        }
    }
}

@Composable
internal fun BadgePackOptionItem(
    summary: BadgePackSummary,
    selected: Boolean,
    onSelect: () -> Unit,
) {
    val sourceKind = if (summary.sourceUrl != null) "远程链接" else "本地 JSON"
    val disabledNote =
        if (summary.disabledGroupIds.isNotEmpty()) {
            " · 已隐藏 ${summary.disabledGroupIds.size} 组"
        } else {
            ""
        }
    OverlayOptionRow(
        label = summary.name,
        selected = selected,
        description = "${summary.groupCount} 分组 · ${summary.filterCount} 条规则 · $sourceKind$disabledNote",
        onClick = onSelect,
    )
}

@Composable
internal fun ActivePackActionBar(
    pack: ImportedBadgePack,
    showGroups: Boolean,
    busy: Boolean,
    onToggleGroups: () -> Unit,
    onRefresh: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Dimens.space.xs),
    ) {
        if (pack.document.groups.isNotEmpty()) {
            OverlayButton(
                label = if (showGroups) "收起分组" else "分组 (${pack.document.groups.size})",
                onClick = onToggleGroups,
                modifier = Modifier.weight(1f),
                tone = OverlayButtonTone.Plain,
                enabled = !busy,
            )
        }
        if (pack.sourceUrl != null) {
            OverlayButton(
                label = "刷新",
                onClick = onRefresh,
                modifier = Modifier.weight(1f),
                tone = OverlayButtonTone.Plain,
                enabled = !busy,
                loading = busy,
            )
        }
        OverlayButton(
            label = "删除",
            onClick = onDelete,
            modifier = Modifier.weight(1f),
            tone = OverlayButtonTone.Destructive,
            enabled = !busy,
        )
    }
}

@Composable
internal fun BadgeGroupToggleList(
    pack: ImportedBadgePack,
    onToggle: (groupId: String, enabled: Boolean) -> Unit,
) {
    val filterCounts =
        remember(pack.id, pack.document.filters) {
            pack.document.filters
                .groupingBy { it.groupId }
                .eachCount()
        }
    Column(modifier = Modifier.fillMaxWidth()) {
        pack.document.groups.forEachIndexed { index, group ->
            if (index > 0) SettingsDivider()
            val count = filterCounts[group.id] ?: 0
            SwitchRow(
                title = group.name.ifBlank { group.id },
                checked = pack.isGroupEnabled(group.id),
                embedded = true,
                description = "$count 条规则",
                onChange = { enabled -> onToggle(group.id, enabled) },
            )
        }
    }
}
