package com.yfuse.feature.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.AppShapes
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.ConfirmDialog
import com.yfuse.core.designsystem.liveStatus
import com.yfuse.core.designsystem.rememberAccentColorsForSurface
import com.yfuse.feature.profile.SubtitleTranslationSettingsCard
import com.yfuse.core.designsystem.ThemeText as Text

@Composable
internal fun AiSubtitlePanel(
    state: TranslationPanelState,
    actions: TranslationPanelActions,
) {
    val accent = rememberAccentColorsForSurface(dark = true).accent
    var clearing by remember { mutableStateOf(false) }
    GroupLabel("AI 字幕翻译")
    CompactChoiceGrid(
        TranslationMode.entries.map { it.label },
        state.mode.ordinal,
        2,
    ) { actions.onMode(TranslationMode.entries[it]) }
    TranslationNote(
        if (state.mode == TranslationMode.Following) {
            "优先翻译当前和接下来 5 分钟的字幕，拖动进度后会跟随新位置。"
        } else {
            "从正在观看的位置开始，完成后补齐前面的字幕。"
        },
    )
    if (state.source != null) {
        Text(state.source, style = AppTypography.body.medium, color = Color.White, maxLines = 2)
        TranslationNote("${state.model} · ${state.target}")
    }
    if (state.total > 0) {
        val progress = state.completed.toFloat() / state.total
        Box(Modifier.fillMaxWidth().height(4.dp).background(Color.White.copy(alpha = 0.14f), AppShapes.pill)) {
            Box(Modifier.fillMaxWidth(progress).height(4.dp).background(accent, AppShapes.pill))
        }
        val status =
            when {
                state.complete -> "已完成"
                state.ready -> "当前片段已就绪"
                state.running -> "正在翻译"
                else -> "已暂停"
            }
        Text(
            "$status · ${state.completed} / ${state.total}",
            style = AppTypography.caption.strong,
            color = accent,
            modifier = Modifier.liveStatus(),
        )
    }
    state.message?.let { TranslationNote(it) }
    if (state.total > 0) TranslationNote("本次提交约 ${state.sent} 字 · 未译 ${state.remaining} 字（按文本长度估算）")
    if (state.running) {
        OptionRow("暂停翻译", false, onClick = actions.onPause)
    } else if (state.source != null && !state.complete) {
        OptionRow("继续翻译", false, onClick = actions.onResume, detailLabel = "复用已翻译的字幕")
    }
    GroupLabel("显示方式")
    CompactChoiceGrid(
        TranslationDisplay.entries.map { it.label },
        state.display.ordinal,
        3,
    ) { actions.onDisplay(TranslationDisplay.entries[it]) }
    if (state.display == TranslationDisplay.Bilingual) {
        OptionRow(
            if (state.reverse) "译文在上 · 原文在下" else "原文在上 · 译文在下",
            false,
            onClick = actions.onReverse,
            detailLabel = "互换",
        )
    }
    if (state.total > 0) {
        if (state.visible) {
            OptionRow("恢复播放器字幕", false, onClick = actions.onHide, detailLabel = "同时暂停翻译")
        } else {
            OptionRow("显示 AI 字幕", false, onClick = { actions.onDisplay(state.display) })
        }
        GroupLabel("导出 SRT")
        SubtitleExport.entries.filter { it == SubtitleExport.Source || state.complete }.forEach { type ->
            OptionRow("导出${type.label}", false, enabled = !state.exporting, onClick = { actions.onExport(type) })
        }
        if (!state.complete) TranslationNote("译完整片后可导出纯译文或双语 SRT。")
    }
    GroupLabel("选择原文字幕")
    state.sources.forEach { source ->
        OptionRow(
            source.label,
            false,
            onClick = { actions.onSource(source.index) },
            detailLabel = if (source.selected) "当前轨道" else "翻译",
        )
    }
    OptionRow("翻译本地字幕文件", false, onClick = actions.onFile, detailLabel = "SRT / ASS / SSA / VTT")
    TranslationNote("也可在「搜索」中点选迅雷结果旁的「翻译」。暂不支持内嵌轨道和图片字幕。")
    com.yfuse.core.designsystem.YfFormField(
        value = state.glossary,
        onValueChange = actions.onGlossary,
        label = "本剧固定译名 · 如 Luna=露娜",
    )
    com.yfuse.core.designsystem.YfFormField(
        value = state.limit,
        onValueChange = actions.onLimit,
        label = "单次翻译输入上限（字，留空或 0 不限）",
    )
    TranslationNote("译名随字幕发给服务方。修改后暂停，重新确认将开启新的额度。")
    SubtitleTranslationSettingsCard { if (state.running) actions.onPause() }
    OptionRow("清除本片翻译缓存", false, onClick = { clearing = true })
    if (clearing) {
        ConfirmDialog(
            title = "清除翻译缓存？",
            message = "将停止当前翻译并清除本版本的断点和缓存。保留原字幕、完整字幕轨道和导出的文件。",
            confirmLabel = "清除缓存",
            destructive = true,
            onDismiss = { clearing = false },
            onConfirm = {
                clearing = false
                actions.onClear()
            },
        )
    }
}

@Composable
private fun TranslationNote(message: String) {
    Text(message, style = AppTypography.caption.medium, color = Color.White.copy(alpha = 0.74f))
}
