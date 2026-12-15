package com.yfuse.feature.localimport

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.ConfirmDialog
import com.yfuse.core.designsystem.GlassDialog
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.OverlayActionRow
import com.yfuse.core.designsystem.OverlayButton
import com.yfuse.core.designsystem.OverlayButtonTone
import com.yfuse.core.designsystem.OverlayHeader
import com.yfuse.core.localimport.WifiImportedFile
import com.yfuse.core.localimport.createWifiImportService
import com.yfuse.core.network.localNetworkConnectionsRestricted
import com.yfuse.core.network.localNetworkPermissionGranted
import com.yfuse.core.network.rememberLocalNetworkPermissionRequest
import com.yfuse.feature.filesource.formatFileSize
import com.yfuse.feature.player.PlayerLauncher
import com.yfuse.feature.player.PlayerMediaItem
import com.yfuse.feature.player.externalPlaybackItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.yfuse.core.designsystem.ThemeText as Text

@Composable
internal fun WifiImportDialog(onDismiss: () -> Unit) {
    val service = remember { createWifiImportService() }
    val state by service.state.collectAsState()
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var error by remember { mutableStateOf<String?>(null) }
    var playbackBlocked by remember(state.receiving) { mutableStateOf(false) }
    var launch by remember { mutableStateOf<PlayerMediaItem?>(null) }
    var removing by remember { mutableStateOf<WifiImportedFile?>(null) }
    val palette = LocalPalette.current
    val share =
        com.yfuse.core.util
            .rememberShareHandler()
    var copiedMessage by remember(state.running, state.address, state.pairingCode) { mutableStateOf<String?>(null) }
    LaunchedEffect(copiedMessage, state.running, state.address, state.pairingCode) {
        if (copiedMessage != null) {
            delay(1500)
            copiedMessage = null
        }
    }

    fun start() {
        scope.launch {
            try {
                service.start()
                error = null
            } catch (
                cancel: CancellationException,
            ) {
                throw cancel
            } catch (_: Exception) {
                error = "无法开启接收，请连接 Wi-Fi 并允许本地网络访问"
            }
        }
    }
    val requestPermission =
        rememberLocalNetworkPermissionRequest(onGranted = { start() }, onDenied = {
            error =
                "需要本地网络权限才能接收文件"
        })
    LaunchedEffect(Unit) {
        try {
            service.load()
        } catch (
            cancel: CancellationException,
        ) {
            throw cancel
        } catch (_: Exception) {
            error = "无法读取本机导入列表"
        }
    }
    DisposableEffect(lifecycle, service) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) service.stop() }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            service.stop()
        }
    }
    var confirmStop by remember { mutableStateOf(false) }
    val close = { if (state.receiving) confirmStop = true else onDismiss() }
    GlassDialog(
        onDismiss = onDismiss,
        scrollable = false,
        confirmDismiss = {
            if (state.receiving) confirmStop = true
            !state.receiving
        },
    ) {
        OverlayHeader(title = "Wi-Fi 导入视频", subtitle = "开启后，在同一局域网的浏览器访问地址并输入配对码。离开页面或进入后台会关闭接收。", onClose = close)
        LazyColumn(
            Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 600.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                if (state.running) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            if (state.receiving) "正在接收视频" else "等待接收",
                            style = AppTypography.body.strong,
                            color = palette.text,
                        )
                        state.address?.let { WifiAddressCode(it) }
                        Text(state.address.orEmpty(), style = AppTypography.body.medium, color = palette.sub)
                        Text("配对码：${state.pairingCode}", style = AppTypography.section.strong, color = palette.text)
                        FlowRow(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            state.address?.takeIf { it.isNotBlank() }?.let { address ->
                                OverlayButton(
                                    label = "复制地址",
                                    onClick = {
                                        share.copyText(address)
                                        copiedMessage = "已复制接收地址"
                                    },
                                )
                            }
                            state.pairingCode?.takeIf { it.isNotBlank() }?.let { code ->
                                OverlayButton(
                                    label = "复制配对码",
                                    onClick = {
                                        share.copyText(code)
                                        copiedMessage = "已复制配对码"
                                    },
                                )
                            }
                        }
                        copiedMessage?.let { Text(it, style = AppTypography.caption.medium, color = palette.sub) }
                        OverlayButton(
                            label = "停止接收",
                            onClick = { if (state.receiving) confirmStop = true else service.stop() },
                        )
                    }
                } else {
                    OverlayButton(
                        label = "开启临时接收",
                        tone = OverlayButtonTone.Primary,
                        onClick = {
                            if (localNetworkConnectionsRestricted() && !localNetworkPermissionGranted()) {
                                requestPermission()
                            } else {
                                start()
                            }
                        },
                    )
                }
                Text(
                    "单文件 2 GiB · 本次 4 GiB · 本机总计 8 GiB / 200 个文件",
                    style = AppTypography.caption.regular,
                    color = palette.sub2,
                )
                val notice = if (playbackBlocked) "正在接收文件，请在接收完成后播放" else error ?: state.message
                notice?.let { Text(it, style = AppTypography.caption.regular, color = palette.sub2) }
            }
            items(state.files, key = { it.id }) { file ->
                Row(Modifier.fillMaxWidth()) {
                    OverlayActionRow(
                        label = file.name,
                        description =
                            "${formatFileSize(file.sizeBytes)} · " +
                                if (state.receiving) "接收完成后可播放" else "已存入本机",
                        modifier =
                            Modifier
                                .weight(
                                    1f,
                                ),
                        onClick = {
                            if (service.state.value.receiving) {
                                playbackBlocked = true
                            } else {
                                service.stop()
                                launch = externalPlaybackItem(file.uri, file.name)
                            }
                        },
                    )
                    TextButton(enabled = !state.receiving, onClick = { removing = file }) { Text("移除") }
                }
            }
            if (state.files.isEmpty()) item { Text("尚未接收视频", color = palette.sub2) }
        }
    }
    removing?.let { file ->
        ConfirmDialog(
            title = "移除本地视频",
            message = "删除接收到的「${file.name}」？",
            confirmLabel = "删除",
            destructive = true,
            onConfirm = {
                removing = null
                scope.launch {
                    try {
                        service.remove(file.id)
                    } catch (_: Exception) {
                        error =
                            "无法移除文件"
                    }
                }
            },
            onDismiss = { removing = null },
        )
    }
    launch?.let { item ->
        PlayerLauncher(items = listOf(item), startIndex = 0, startPositionMs = 0, onLaunched = {
            launch =
                null
        })
    }
    if (confirmStop) {
        ConfirmDialog(
            title = "停止接收并退出？",
            message = "正在传输的视频需要重新上传。已保存的文件不受影响。",
            confirmLabel = "停止并退出",
            dismissLabel = "继续接收",
            destructive = true,
            onConfirm = {
                service.stop()
                onDismiss()
            },
            onDismiss = { confirmStop = false },
        )
    }
}

@Composable
internal expect fun WifiAddressCode(address: String)
