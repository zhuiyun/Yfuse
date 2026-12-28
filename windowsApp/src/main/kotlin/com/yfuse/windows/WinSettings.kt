package com.yfuse.windows

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.awt.Desktop
import java.net.URI

@Composable
internal fun Confirm(
    title: String,
    text: String,
    cancel: () -> Unit,
    ok: () -> Unit,
) {
    com.yfuse.core.designsystem.GlassDialog(onDismiss = cancel) {
        com.yfuse.core.designsystem.OverlayHeader(title = title, subtitle = text, onClose = cancel)
        com.yfuse.core.designsystem.OverlayButtonRow(
            dismissLabel = "取消",
            confirmLabel = "确认",
            onDismiss = cancel,
            onConfirm = ok,
        )
    }
}

internal fun WinServerConfig.counts() = "电影 ${movies ?: "—"}  ·  剧集 ${series ?: "—"}"

@Composable
private fun SettingsCard(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .glass()
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
    )
}

@Composable
private fun Setting(
    title: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    com.yfuse.core.designsystem.SwitchRow(title, checked, embedded = true, onChange = onChange)
}

@Composable
internal fun ServiceSettings(app: WinController) {
    val data = app.data
    val grid = rememberLazyGridState()
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.fillMaxSize()) {
            LazyVerticalGrid(
                GridCells.Adaptive(382.dp), Modifier.fillMaxSize(), state = grid,
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(end = 14.dp, bottom = 25.dp),
            ) {
                if (app.tab == Tab.Ducklog) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        SettingsCard {
                            Text("Ducklog  ·  ${data.ducklogUsername ?: "未连接"}", fontSize = 18.sp)
                            Text("使用设备码授权，同步已看、续播、收藏和待看。移除本地记录不会删除云端历史。", color = muted, fontSize = 13.sp)
                            if (data.ducklogUsername == null) {
                                if (app.pairingCode.isNotBlank()) {
                                    Text("配对码   ${app.pairingCode}", fontSize = 24.sp, color = accent)
                                    Text(ACTIVATE)
                                    Button(
                                        onClick = { app.task { Desktop.getDesktop().browse(URI(ACTIVATE)) } },
                                    ) { Text("前往 Ducklog 授权") }
                                }
                                if (app.pairing) {
                                    TextButton(onClick = app::cancelPair) { Text("取消配对") }
                                } else {
                                    Button(onClick = app::pair) { Text("获取配对码") }
                                }
                            } else {
                                Setting("自动同步", data.ducklogEnabled) { app.setSync(it) }
                                Row {
                                    Button(
                                        onClick = app::sync,
                                        enabled = data.ducklogEnabled && !app.syncing,
                                    ) { Text(if (app.syncing)"同步中…" else "立即同步") }
                                    TextButton(onClick = { app.setSync(false, true) }) { Text("断开连接") }
                                }
                            }
                        }
                    }
                } else {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        com.yfuse.core.designsystem.SettingsCard {
                            Column(
                                Modifier.fillMaxWidth().padding(18.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text("播放设置", fontSize = 18.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
                                Text(
                                    "Yfuse  ${WinBuildConfig.VERSION_NAME}   ·   YCore  ${app.ycore.architecture}",
                                    color = accent,
                                    style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                                )
                                Text(app.ycore.detail, color = muted, fontSize = 13.sp)
                            }
                            com.yfuse.core.designsystem.SettingsDivider()
                            Setting("自动跳过片头片尾", data.autoSkip) { value -> app.change { it.copy(autoSkip = value) } }
                            if (data.autoSkip) {
                                com.yfuse.core.designsystem.SettingsDivider()
                                Setting("使用 TheIntroDB / IntroDB 补充标记", data.onlineMarkers) { value ->
                                    app.change { it.copy(onlineMarkers = value) }
                                }
                            }
                        }
                    }
                }
            }
            VerticalScrollbar(rememberScrollbarAdapter(grid), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
        }
    }
}
