package com.yfuse.macos

import com.yfuse.desktop.SettingsGroup

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.*

private fun speedLabel(rate: Float) = rate.toString().removeSuffix(".0") + "×"

@Composable
internal fun PlaybackSettings(app: MacController) {
    val data = app.data
    val speed = data.playbackSpeed.takeIf { it in playbackSpeeds } ?: 1f
    val tint = SettingTint.playback
    val caps = app.ycore.displayCaps
    var choosingSpeed by remember { mutableStateOf(false) }
    val scroll = rememberScrollState()
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxWidth().verticalScroll(scroll).padding(end = 10.dp, bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            SettingsGroup("常用播放") {
                SwitchRow("自动播放下一集", data.autoNext, true, AppIcons.Next, tint) { enabled ->
                    app.change { it.copy(autoNext = enabled) }
                }
                SettingsDivider()
                SettingRow("默认倍速", speedLabel(speed), true, { choosingSpeed = true }, AppIcons.SettingsPlayback, tint)
                SettingsDivider()
                SwitchRow("自动跳过片头片尾", data.autoSkip, true, AppIcons.SkipMarkers, tint,
                    if (data.autoSkip) "使用服务器提供的片头片尾标记" else null) { value ->
                    app.change { it.copy(autoSkip = value) }
                }
                if (data.autoSkip) {
                    SettingsDivider()
                    SwitchRow("在线补充标记", data.onlineMarkers, true, AppIcons.Cloud, tint,
                        "使用 TheIntroDB / IntroDB 补充缺失的片头和片尾时间") { value ->
                        app.change { it.copy(onlineMarkers = value) }
                    }
                }
            }
            SettingsGroup("片源与画质") {
                SwitchRow("HDR 输出", data.hdrOutput, true, AppIcons.AspectFit, tint,
                    "使用系统扩展动态范围（EDR）") { value -> app.change { it.copy(hdrOutput = value) } }
                if (data.hdrOutput) {
                    SettingsDivider()
                    SwitchRow("杜比视界", data.dolbyVisionOutput, true, AppIcons.Movie, tint,
                        "优先请求 Profile 5 / 8 和 fMP4 HLS 片源") { value ->
                        app.change { it.copy(dolbyVisionOutput = value) }
                    }
                }
            }
            SettingsGroup("音频") {
                SwitchRow("空间音频与杜比全景声", data.spatialAudioOutput, true, AppIcons.AudioTrack, tint,
                    "优先请求 EAC3 或多声道片源，实际输出取决于解码器和播放设备") { value ->
                    app.change { it.copy(spatialAudioOutput = value) }
                }
            }
            SettingsGroup("本机播放能力") {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        CapabilityChip(if (caps.eligibleForHdr) "EDR %.2f×".format(caps.potentialEdrHeadroom) else "SDR 显示屏",
                            active = caps.eligibleForHdr)
                        CapabilityChip("杜比视界", active = caps.supportsDolbyVision)
                        CapabilityChip("空间音频", active = caps.supportsDolbyAtmos)
                    }
                    Text(app.ycore.detail, color = muted, style = AppTypography.caption.regular)
                }
                SettingsDivider()
                SettingRow("数据与诊断", "YCore · ${app.ycore.architecture}", true, { app.navigate(Tab.Diagnostics) },
                    AppIcons.SettingsDiagnostics, SettingTint.advanced)
            }
        }
        VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
    }
    if (choosingSpeed) {
        GlassDialog(onDismiss = { choosingSpeed = false }) {
            OverlayHeader("默认倍速", onClose = { choosingSpeed = false })
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (rate in playbackSpeeds) {
                    GlassActionPill(speedLabel(rate), {
                        app.change { it.copy(playbackSpeed = rate) }
                        choosingSpeed = false
                    }, prominent = speed == rate)
                }
            }
        }
    }
}
