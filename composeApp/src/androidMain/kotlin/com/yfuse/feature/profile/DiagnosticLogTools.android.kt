package com.yfuse.feature.profile

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.yfuse.core.data.DiagnosticPreferences
import com.yfuse.core.designsystem.AppShapes
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.ConfirmDialog
import com.yfuse.core.designsystem.LocalAccentColors
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.SettingRow
import com.yfuse.core.designsystem.SwitchRow
import com.yfuse.core.designsystem.pressable
import com.yfuse.core.logging.AppLog
import com.yfuse.core.logging.DiagnosticLogStats
import com.yfuse.core.logging.DiagnosticLogStore
import com.yfuse.core.logging.exportVerifiedDiagnostics
import com.yfuse.core2.android.FfmpegNativeBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.core.context.GlobalContext
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import com.yfuse.core.designsystem.ThemeText as Text
import com.yfuse.core.designsystem.flatGlass as glass

@Composable
actual fun DiagnosticLogTools() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val palette = LocalPalette.current
    val scope = rememberCoroutineScope()
    val diagnosticPreferences =
        remember {
            GlobalContext.get().get<DiagnosticPreferences>()
        }
    val logcatEnabled by diagnosticPreferences.logcatEnabled.collectAsState()
    var revision by remember { mutableIntStateOf(0) }
    var stats by remember { mutableStateOf<DiagnosticLogStats?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var exporting by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    val yCoreDemuxAvailable = remember { FfmpegNativeBridge.available }
    val yCoreDiscAvailable = remember { FfmpegNativeBridge.discNavigationAvailable }

    fun exportTo(uri: Uri) {
        scope.launch {
            exporting = true
            val result =
                withContext(Dispatchers.IO) {
                    runCatching {
                        exportVerifiedDiagnostics(context.cacheDir, DiagnosticLogStore::export) {
                            context.contentResolver.openOutputStream(uri, "wt") ?: error("无法写入诊断包")
                        }
                    }
                }
            result
                .onSuccess {
                    status = "诊断日志已导出"
                    revision++
                }.onFailure { error ->
                    status = error.message ?: "导出失败"
                    AppLog.error(
                        category = "diagnostics",
                        event = "export_failed",
                        message = "Failed to export diagnostic package",
                        throwable = error,
                    )
                }
            exporting = false
        }
    }

    val exportFile =
        rememberLauncherForActivityResult(
            ActivityResultContracts.CreateDocument("application/zip"),
        ) { uri -> uri?.let(::exportTo) }

    LaunchedEffect(revision) {
        stats = withContext(Dispatchers.IO) { DiagnosticLogStore.stats() }
    }
    LaunchedEffect(logcatEnabled) {
        if (logcatEnabled) {
            while (true) {
                val remaining = diagnosticPreferences.logcatOutputRemainingMs()
                if (remaining <= 0L) break
                // Recompute after every wait so a manual wall-clock change cannot leave the
                // switch visually on after the persisted privacy window has expired.
                delay(remaining)
            }
            diagnosticPreferences.isLogcatEnabledNow()
        }
    }

    Column(
        Modifier
            .fillMaxWidth()
            .glass(AppShapes.card, palette.card2, palette.border),
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 13.dp)) {
            Text("本地诊断日志", style = AppTypography.body.strong, color = palette.text)
            Spacer(Modifier.height(3.dp))
            Text(
                stats?.let {
                    "${it.entryCount} 条记录 · ${formatDiagnosticBytes(it.totalBytes)} · ${it.fileCount} 个文件"
                } ?: "正在统计…",
                style = AppTypography.caption.reading,
                color = palette.sub2,
            )
        }
        DiagnosticDivider()
        DiagnosticToggleRow(
            title = "输出到 Logcat",
            subtitle = "默认关闭，开启 1 小时后自动关闭；输出仍会先脱敏",
            checked = logcatEnabled,
            onChange = { enabled ->
                diagnosticPreferences.setLogcatEnabled(enabled)
                status =
                    if (enabled) {
                        "Logcat 实时输出已开启，将在 1 小时后自动关闭"
                    } else {
                        "Logcat 实时输出已关闭"
                    }
                AppLog.info(
                    category = "diagnostics",
                    event = "logcat_output_changed",
                    message = "Live Logcat diagnostic output preference changed",
                    attributes = mapOf("enabled" to enabled.toString()),
                )
            },
        )
        DiagnosticDivider()
        DiagnosticActionRow(
            title = if (exporting) "正在导出…" else "导出诊断包",
            subtitle =
                stats?.let { "最近 7 天内 · 日志 ${formatDiagnosticBytes(it.totalBytes)} · 已脱敏，包含播放时间线与原生库校验" }
                    ?: "导出已脱敏日志、播放时间线与原生库校验",
            enabled = !exporting,
            onClick = {
                status = null
                exportFile.launch(
                    "Yfuse-diagnostics-${
                        LocalDateTime.now().format(ExportFileTime)
                    }.zip",
                )
            },
        )
        DiagnosticDivider()
        DiagnosticActionRow(
            title = "清除本地日志",
            subtitle = "日志最多保留 7 天，总占用不超过 5 MB",
            enabled = !exporting,
            destructive = true,
            onClick = { confirmClear = true },
        )
    }

    Spacer(Modifier.height(12.dp))
    Column(
        Modifier
            .fillMaxWidth()
            .glass(AppShapes.card, palette.card2, palette.border),
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 13.dp)) {
            Text("原生播放能力", style = AppTypography.body.strong, color = palette.text)
            Spacer(Modifier.height(3.dp))
            Text(
                "YCore 自研管线",
                style = AppTypography.caption.reading,
                color = palette.sub2,
            )
        }
        DiagnosticDivider()
        DiagnosticValueRow(
            title = "YCore 解封装",
            value = if (yCoreDemuxAvailable) "原生接口已加载" else "原生接口不可用",
        )
        DiagnosticDivider()
        DiagnosticValueRow(
            title = "YCore 蓝光接口",
            value = if (yCoreDiscAvailable) "原生接口已加载" else "原生接口不可用",
        )
        DiagnosticDivider()
        DiagnosticValueRow(
            title = "实际输出能力",
            value = "以当前播放会话的输出证据为准",
        )
    }

    status?.let {
        Text(
            it,
            style = AppTypography.caption.strong,
            color = LocalAccentColors.current.accent,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp)
                    .background(LocalAccentColors.current.accent.copy(alpha = 0.08f), RoundedCornerShape(10.dp))
                    .padding(horizontal = 11.dp, vertical = 8.dp),
        )
    }

    if (confirmClear) {
        ConfirmDialog(
            title = "清除诊断日志",
            message = "本机现有的诊断记录将被永久删除，已导出的诊断包不受影响。",
            confirmLabel = "清除",
            destructive = true,
            onDismiss = { confirmClear = false },
            onConfirm = {
                confirmClear = false
                scope.launch {
                    stats =
                        withContext(Dispatchers.IO) {
                            DiagnosticLogStore.clear()
                            DiagnosticLogStore.stats()
                        }
                    status = "本地诊断日志已清除"
                }
            },
        )
    }
}

@Composable
private fun DiagnosticToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    SwitchRow(
        title = title,
        checked = checked,
        embedded = true,
        description = subtitle,
        onChange = onChange,
    )
}

@Composable
private fun DiagnosticActionRow(
    title: String,
    subtitle: String,
    enabled: Boolean,
    destructive: Boolean = false,
    onClick: () -> Unit,
) {
    val palette = LocalPalette.current
    Row(
        Modifier
            .fillMaxWidth()
            .pressable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = AppTypography.body.strong,
                color =
                    when {
                        !enabled -> palette.sub2
                        destructive -> LocalPalette.current.error
                        else -> palette.text
                    },
            )
            Spacer(Modifier.height(2.dp))
            Text(subtitle, style = AppTypography.caption.reading, color = palette.sub2)
        }
        Text("›", style = AppTypography.section.medium, color = palette.sub2)
    }
}

@Composable
private fun DiagnosticValueRow(
    title: String,
    value: String,
) {
    SettingRow(
        title = title,
        value = value,
        embedded = true,
        showChevron = false,
    )
}

@Composable
private fun DiagnosticDivider() {
    val palette = LocalPalette.current
    androidx.compose.foundation.layout.Box(
        Modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(palette.border.copy(alpha = if (palette.isDark) 0.24f else 0.48f)),
    )
}

private fun formatDiagnosticBytes(bytes: Long): String =
    when {
        bytes >= 1024L * 1024L -> "%.1f MB".format(bytes / (1024.0 * 1024.0))
        bytes >= 1024L -> "%.1f KB".format(bytes / 1024.0)
        else -> "$bytes B"
    }

private val ExportFileTime = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
