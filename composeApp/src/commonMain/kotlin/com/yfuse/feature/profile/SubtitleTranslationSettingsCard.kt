package com.yfuse.feature.profile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.AppIcons
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.GlassDialog
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.OverlayButton
import com.yfuse.core.designsystem.OverlayButtonRow
import com.yfuse.core.designsystem.OverlayButtonTone
import com.yfuse.core.designsystem.OverlayHeader
import com.yfuse.core.designsystem.SettingRow
import com.yfuse.core.designsystem.SettingTint
import com.yfuse.core.designsystem.YfFormField
import com.yfuse.core.subtitletranslation.SubtitleTranslationSettings
import com.yfuse.core.subtitletranslation.createSubtitleTranslationSettingsStore
import com.yfuse.core.designsystem.ThemeText as Text

@Composable
internal fun SubtitleTranslationSettingsCard() {
    val palette = LocalPalette.current
    val store = remember { createSubtitleTranslationSettingsStore() }
    var open by remember { mutableStateOf(false) }
    var settings by remember { mutableStateOf(SubtitleTranslationSettings()) }
    var message by remember { mutableStateOf<String?>(null) }
    SettingRow(
        title = "字幕翻译",
        value = "OpenAI 兼容接口",
        embedded = true,
        icon = AppIcons.Subtitle,
        iconTint = SettingTint.language,
        onClick = {
            try {
                settings = store.load()
                message = null
                open = true
            } catch (_: Exception) {
                message = "翻译设置暂时无法读取"
            }
        },
    )
    message?.let {
        Text(
            it,
            style = AppTypography.caption.regular,
            color = palette.sub,
        )
    }
    if (open) {
        GlassDialog(onDismiss = { open = false }) {
            OverlayHeader("字幕翻译设置", onClose = { open = false })
            Spacer(Modifier.height(12.dp))
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "播放中打开字幕面板，选择“翻译字幕文件”。仅在确认翻译后发送字幕文字到此地址，可能产生服务费用。HTTP 地址可用。",
                    style = AppTypography.caption.regular,
                    color = palette.sub,
                )
                YfFormField(
                    value = settings.endpoint,
                    onValueChange = { settings = settings.copy(endpoint = it) },
                    label = "接口地址（如 https://服务地址/v1）",
                )
                YfFormField(
                    value = settings.model,
                    onValueChange = { settings = settings.copy(model = it) },
                    label = "模型",
                )
                YfFormField(
                    value = settings.apiKey,
                    onValueChange = { settings = settings.copy(apiKey = it) },
                    label = "API 密钥（加密保存）",
                    visualTransformation = PasswordVisualTransformation(),
                )
                YfFormField(
                    value = settings.targetLanguage,
                    onValueChange = { settings = settings.copy(targetLanguage = it) },
                    label = "目标语言",
                )
                message?.let {
                    Text(it, style = AppTypography.caption.medium, color = palette.error)
                }
            }
            OverlayButtonRow(
                dismissLabel = "清除配置",
                confirmLabel = "保存",
                onDismiss = {
                    try {
                        store.clear()
                        settings = SubtitleTranslationSettings()
                        open = false
                        message = "已清除翻译设置和密钥"
                    } catch (_: Exception) {
                        message = "清除失败，请稍后重试"
                    }
                },
                onConfirm = {
                    try {
                        store.save(settings.copy(endpoint = settings.endpoint.trim(), model = settings.model.trim()))
                        open = false
                        message = "翻译设置已保存"
                    } catch (_: Exception) {
                        message = "无法保存，请检查 HTTP/HTTPS 地址、模型和目标语言，地址不能含账号或查询参数"
                    }
                },
            )
        }
    }
}
