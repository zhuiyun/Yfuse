package com.yfuse.feature.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.yfuse.core.data.BadgePackDraft
import com.yfuse.core.data.BadgePackRepository
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.DarkPalette
import com.yfuse.core.designsystem.Dimens
import com.yfuse.core.designsystem.InputLimitHint
import com.yfuse.core.designsystem.LightPalette
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.OverlayButton
import com.yfuse.core.designsystem.OverlayButtonTone
import com.yfuse.core.designsystem.PlatformBackHandler
import com.yfuse.core.designsystem.Section
import com.yfuse.core.designsystem.SettingsCard
import com.yfuse.core.designsystem.SettingsDivider
import com.yfuse.core.designsystem.YfChip
import com.yfuse.core.designsystem.YfFormField
import com.yfuse.core.designsystem.motionItem
import com.yfuse.core.model.MediaSpecBadge
import com.yfuse.core.model.toBadgeMatchInput
import com.yfuse.feature.detail.resolveDetailHeroBadges
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.core.context.GlobalContext
import com.yfuse.core.designsystem.ThemeText as Text

private enum class BadgeImportMode(
    val label: String,
) {
    Url("链接"),
    Json("JSON"),
}

private val BadgeImportSample =
    listOf(
        MediaSpecBadge.UHD_4K,
        MediaSpecBadge.DOLBY_VISION,
        MediaSpecBadge.HEVC_H265,
    ).toBadgeMatchInput("Sample.S01E01.2160p.WEB-DL.DV.HEVC.mkv")

@Composable
internal fun BadgePackImportScreen(
    onBack: () -> Unit,
    onAdded: (String) -> Unit,
) {
    val repository = remember { GlobalContext.get().getOrNull<BadgePackRepository>() }
    val palette = LocalPalette.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val focusManager = LocalFocusManager.current
    var mode by rememberSaveable { mutableStateOf(BadgeImportMode.Url) }
    var url by rememberSaveable { mutableStateOf("") }
    // A pasted document may be several megabytes, so keep it out of Android's saved-state Bundle.
    var json by remember { mutableStateOf("") }
    var draft by remember { mutableStateOf<BadgePackDraft?>(null) }
    var name by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val prepared = draft

    fun editSource() {
        draft = null
        error = null
    }

    fun save(activate: Boolean) {
        val currentDraft = draft ?: return
        if (busy || repository == null || name.ifBlank { currentDraft.pack.name }.length > 48) return
        busy = true
        repository
            .saveDraft(currentDraft, name.ifBlank { currentDraft.pack.name }, activate)
            .onSuccess { summary ->
                focusManager.clearFocus()
                val action =
                    when {
                        activate -> "已启用"
                        currentDraft.updatesExisting -> "已更新"
                        else -> "已添加"
                    }
                onAdded("$action「${summary.name}」")
            }.onFailure {
                busy = false
                error = "无法保存徽章包，请重试"
            }
    }

    PlatformBackHandler(enabled = prepared != null, onBack = ::editSource)
    Column(Modifier.fillMaxSize().imePadding()) {
        SettingsPage(
            title = "添加徽章包",
            onBack = if (prepared == null) onBack else ::editSource,
            modifier = Modifier.weight(1f),
            bottomContentInset = Dimens.space.md,
        ) {
            when {
                repository == null ->
                    motionItem(key = "badge-import-unavailable") {
                        Section("暂时无法添加徽章包") {
                            Text("徽章服务尚未就绪，请返回徽章管理后重试。", color = palette.sub)
                            OverlayButton("返回徽章管理", onClick = onBack)
                        }
                    }
                prepared == null ->
                    motionItem(key = "badge-import-source") {
                        Section("导入来源") {
                            Column(verticalArrangement = Arrangement.spacedBy(Dimens.space.md)) {
                                Row(horizontalArrangement = Arrangement.spacedBy(Dimens.space.xs)) {
                                    BadgeImportMode.entries.forEach { option ->
                                        YfChip(
                                            label = option.label,
                                            selected = mode == option,
                                            enabled = !busy,
                                            onClick = {
                                                mode = option
                                                error = null
                                            },
                                        )
                                    }
                                }
                                when (mode) {
                                    BadgeImportMode.Url ->
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(Dimens.space.xs),
                                        ) {
                                            YfFormField(
                                                value = url,
                                                onValueChange = {
                                                    url = it.replace("\r", "").replace("\n", "")
                                                    error = null
                                                },
                                                label = "徽章包链接",
                                                placeholder = "https://…/badges.json",
                                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                                                enabled = !busy,
                                                modifier = Modifier.weight(1f),
                                            )
                                            OverlayButton(
                                                label = "粘贴",
                                                onClick = {
                                                    val text = clipboard.getText()?.text.orEmpty()
                                                    val pasted = text.trim().replace("\r", "").replace("\n", "")
                                                    if (pasted.isNotBlank()) url = pasted
                                                    error = if (pasted.isBlank()) "剪贴板中没有链接" else null
                                                },
                                                tone = OverlayButtonTone.Plain,
                                                enabled = !busy,
                                            )
                                        }
                                    BadgeImportMode.Json ->
                                        YfFormField(
                                            value = json,
                                            onValueChange = {
                                                json = it
                                                error = null
                                            },
                                            label = "JSON 内容",
                                            placeholder = "{\"groups\": […], \"filters\": […]}",
                                            singleLine = false,
                                            enabled = !busy,
                                            modifier = Modifier.heightIn(min = 156.dp, max = 260.dp),
                                        )
                                }
                                Text(
                                    "支持 BetterFormatter 和 CapyPlayer/Fusion 徽章包",
                                    style = AppTypography.caption.regular,
                                    color = palette.sub2,
                                )
                                BadgeImportError(error)
                            }
                        }
                    }
                else ->
                    motionItem(key = "badge-import-preview") {
                        Section("导入预览") {
                            Column(verticalArrangement = Arrangement.spacedBy(Dimens.space.md)) {
                                YfFormField(
                                    value = name,
                                    onValueChange = { name = it },
                                    label = "显示名称",
                                    placeholder = prepared.pack.name,
                                )
                                InputLimitHint(name.ifBlank { prepared.pack.name }, 48)
                                val summary = prepared.pack.summary
                                Text(
                                    "${summary.filterCount} 条规则 · ${summary.groupCount} 个分组",
                                    style = AppTypography.caption.medium,
                                    color = palette.sub,
                                )
                                if (prepared.updatesExisting) {
                                    Text(
                                        "此链接已添加，保存时更新原方案并保留分组设置",
                                        style = AppTypography.caption.regular,
                                        color = palette.sub2,
                                    )
                                }
                                BadgeImportPreview(prepared)
                                BadgeImportError(error)
                            }
                        }
                    }
            }
        }
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .background(palette.background)
                    .navigationBarsPadding()
                    .padding(horizontal = Dimens.pageHorizontal, vertical = Dimens.space.sm),
            verticalArrangement = Arrangement.spacedBy(Dimens.space.xs),
        ) {
            SettingsDivider()
            if (prepared == null) {
                val source = if (mode == BadgeImportMode.Url) url else json
                OverlayButton(
                    label = if (busy) "正在解析…" else "解析并预览",
                    onClick = {
                        if (repository != null && !busy) {
                            focusManager.clearFocus()
                            busy = true
                            error = null
                            val importMode = mode
                            scope.launch {
                                val result =
                                    withContext(Dispatchers.Default) {
                                        when (importMode) {
                                            BadgeImportMode.Url -> repository.previewFromUrl(source)
                                            BadgeImportMode.Json -> repository.previewFromJson(source)
                                        }
                                    }
                                busy = false
                                result
                                    .onSuccess {
                                        draft = it
                                        name = it.pack.name
                                    }.onFailure {
                                        error = it.message ?: "无法读取徽章包，请重试"
                                    }
                            }
                        }
                    },
                    tone = OverlayButtonTone.Primary,
                    enabled = repository != null && source.isNotBlank() && !busy,
                    loading = busy,
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(Dimens.space.xs)) {
                    OverlayButton(
                        label = if (prepared.updatesExisting) "仅更新" else "仅添加",
                        onClick = { save(activate = false) },
                        enabled = !busy && name.ifBlank { prepared.pack.name }.length <= 48,
                        modifier = Modifier.weight(1f),
                        tone = OverlayButtonTone.Plain,
                    )
                    OverlayButton(
                        label = if (prepared.updatesExisting) "更新并启用" else "添加并启用",
                        onClick = { save(activate = true) },
                        enabled = !busy && name.ifBlank { prepared.pack.name }.length <= 48,
                        modifier = Modifier.weight(1.45f),
                        tone = OverlayButtonTone.Primary,
                    )
                }
            }
        }
    }
}

@Composable
private fun BadgeImportPreview(draft: BadgePackDraft) {
    var dark by rememberSaveable { mutableStateOf(true) }
    var showGroups by rememberSaveable { mutableStateOf(false) }
    val palette = LocalPalette.current
    val pack = draft.pack
    val resolved = remember(pack) { resolveDetailHeroBadges(pack, BadgeImportSample) }
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.space.sm)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Dimens.space.xs),
        ) {
            Text("详情页效果", modifier = Modifier.weight(1f), style = AppTypography.body.strong, color = palette.text)
            YfChip("深色", selected = dark, onClick = { dark = true })
            YfChip("浅色", selected = !dark, onClick = { dark = false })
        }
        CompositionLocalProvider(LocalPalette provides if (dark) DarkPalette else LightPalette) {
            SettingsCard {
                FlowRow(
                    modifier = Modifier.fillMaxWidth().padding(Dimens.space.md),
                    horizontalArrangement = Arrangement.spacedBy(Dimens.space.sm),
                    verticalArrangement = Arrangement.spacedBy(Dimens.space.sm),
                ) {
                    resolved.forEach { item ->
                        BadgePreviewTile(item = item)
                    }
                }
            }
        }
        if (pack.document.groups.isNotEmpty()) {
            OverlayButton(
                label = if (showGroups) "收起分组" else "查看分组",
                onClick = { showGroups = !showGroups },
                tone = OverlayButtonTone.Plain,
                modifier = Modifier.fillMaxWidth(),
            )
            if (showGroups) {
                val filters = pack.document.filters
                val counts = remember(filters) { filters.groupingBy { it.groupId }.eachCount() }
                SettingsCard {
                    pack.document.groups.forEachIndexed { index, group ->
                        if (index > 0) SettingsDivider()
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(Dimens.space.sm),
                            horizontalArrangement = Arrangement.spacedBy(Dimens.space.sm),
                        ) {
                            Text(
                                group.name.ifBlank { group.id },
                                modifier = Modifier.weight(1f),
                                style = AppTypography.body.medium,
                                color = palette.text,
                            )
                            val status = if (pack.isGroupEnabled(group.id)) "${counts[group.id] ?: 0} 条规则" else "已关闭"
                            Text(status, style = AppTypography.caption.regular, color = palette.sub2)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BadgeImportError(error: String?) {
    if (error != null) {
        Text(
            text = error,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            style = AppTypography.caption.medium,
            color = LocalPalette.current.error,
        )
    }
}
