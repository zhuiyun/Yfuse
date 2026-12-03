package com.yfuse.feature.player

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.AppShapes
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.GlassDialog
import com.yfuse.core.designsystem.LocalAccessibilityOptions
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.OverlayHeader
import com.yfuse.core.designsystem.SettingsDivider
import com.yfuse.core.designsystem.flatGlass
import com.yfuse.core.designsystem.ThemeText as Text

@Composable
internal fun PlaybackProblemDialog(
    playback: State<PlaybackState>,
    onDismiss: () -> Unit,
) = PlayerOverlayTypography {
    val state = playback.value
    val explanation = explainPlaybackProblem(state)
    val diagnostics = state.diagnostics
    // Behind the diagnostic text the film can switch from black to white in a single frame.
    CompositionLocalProvider(
        LocalAccessibilityOptions provides LocalAccessibilityOptions.current.copy(reduceTransparency = true),
    ) {
        GlassDialog(onDismiss = onDismiss) {
            val palette = LocalPalette.current
            val readablePalette =
                remember(palette) {
                    palette.copy(body = palette.text)
                }
            CompositionLocalProvider(LocalPalette provides readablePalette) {
                OverlayHeader("播放状态", explanation.stage, onClose = onDismiss)
                Text(explanation.advice, style = AppTypography.body.regular, color = LocalPalette.current.body)
                Spacer(Modifier.height(10.dp))
                Column(
                    Modifier
                        .fillMaxWidth()
                        .flatGlass(AppShapes.card, palette.card2, palette.border)
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                ) {
                    PlaybackProblemRow("播放器", diagnostics.engine.ifBlank { "尚未创建" })
                    SettingsDivider()
                    PlaybackProblemRow("视频输出", diagnostics.videoOutput)
                    SettingsDivider()
                    PlaybackProblemRow("声音输出", diagnostics.audioOutput)
                    SettingsDivider()
                    PlaybackProblemRow("当前音轨", state.audioTracks.firstOrNull { it.selected }?.label ?: "尚未选定")
                    SettingsDivider()
                    PlaybackProblemRow("前向缓冲", "${diagnostics.bufferedDurationMs.coerceAtLeast(0) / 1000} 秒")
                    SettingsDivider()
                    PlaybackProblemRow(
                        "实时读取",
                        if (diagnostics.networkBitsPerSecond > 0) {
                            "${diagnostics.networkBitsPerSecond / 1000} Kbps"
                        } else {
                            "尚未测得有效吞吐"
                        },
                    )
                    SettingsDivider()
                    PlaybackProblemRow(
                        "网络恢复",
                        "尝试 ${diagnostics.networkRecoveryAttempts} 次 · 成功 ${diagnostics.networkRecoverySuccesses} 次",
                    )
                }
                Spacer(Modifier.height(12.dp))
                PlaybackDiagnosticExportButton()
            }
        }
    }
}

@Composable
internal expect fun PlaybackDiagnosticExportButton()

@Composable
private fun PlaybackProblemRow(
    label: String,
    value: String,
) {
    val palette = LocalPalette.current
    Column(Modifier.padding(vertical = 5.dp)) {
        Text(label, style = AppTypography.caption.medium, color = palette.sub)
        Text(value, style = AppTypography.body.regular, color = palette.text)
    }
}
