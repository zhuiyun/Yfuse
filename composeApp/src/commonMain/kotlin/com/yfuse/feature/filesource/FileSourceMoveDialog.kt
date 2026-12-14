package com.yfuse.feature.filesource

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.yfuse.core.designsystem.GlassDialog
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.OverlayButton
import com.yfuse.core.designsystem.OverlayButtonTone
import com.yfuse.core.designsystem.OverlayHeader
import com.yfuse.core.designsystem.liveStatus
import com.yfuse.feature.servers.ServerFormInput
import kotlinx.coroutines.CancellationException

@Composable
internal fun FileSourceMoveDialog(
    name: String,
    parent: List<String>,
    ftp: Boolean,
    onDismiss: () -> Unit,
    directories: suspend (List<String>) -> List<String>,
    onMove: (String, (Boolean) -> Unit) -> Unit,
) {
    val original = (parent + name).joinToString("/")
    var folder by remember(name, parent) { mutableStateOf(parent) }
    var fileName by remember(name) { mutableStateOf(name) }
    var manual by remember { mutableStateOf(false) }
    var typed by remember { mutableStateOf(original) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    var query by remember(folder) { mutableStateOf("") }
    var page by remember(folder, query) { mutableStateOf(0) }
    var choices by remember(folder) { mutableStateOf<List<String>?>(null) }
    var failed by remember(folder) { mutableStateOf(false) }
    var attempt by remember { mutableStateOf(0) }
    val destination = if (manual) typed else (folder + fileName).joinToString("/")
    LaunchedEffect(folder, manual, attempt) {
        if (!manual) {
            failed = false
            try {
                choices = directories(folder)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                failed = true
            }
        }
    }
    GlassDialog(onDismiss = onDismiss, dismissEnabled = !busy) {
        OverlayHeader(
            title = "重命名或移动",
            subtitle =
                if (ftp) {
                    "目标相对于来源根目录；会先检查同名项。FTP 无法阻止检查后其他设备新建同名文件，请避开同时写入的目录。"
                } else {
                    "目标相对于此来源的根目录；目标文件夹必须存在，同名项不会覆盖。"
                },
            onClose = { if (!busy) onDismiss() },
        )
        val palette = LocalPalette.current
        Text("原位置  /$original", color = palette.sub)
        Text("目标  /$destination", color = palette.text)
        if (busy) {
            Text("正在移动到 /$destination", color = palette.sub, modifier = Modifier.liveStatus())
            return@GlassDialog
        }
        if (manual) {
            ServerFormInput(label = "目标路径", value = typed, divider = false, onValueChange = { typed = it })
            OverlayButton("返回目录选择", onClick = { manual = false })
        } else {
            ServerFormInput(label = "文件名", value = fileName, divider = false, onValueChange = { fileName = it })
            if (folder.isNotEmpty()) OverlayButton("上一级目录", onClick = { folder = folder.dropLast(1) })
            if (failed) {
                OverlayButton("无法读取目录，重试", onClick = { attempt++ })
            } else {
                val matches = choices?.filter { it.contains(query, ignoreCase = true) }
                if (matches == null) Text("正在读取目录…", color = palette.sub)
                if ((choices?.size ?: 0) > 6) {
                    ServerFormInput(label = "查找目录", value = query, divider = false, onValueChange = { query = it })
                }
                if (matches != null && matches.isEmpty() && query.isNotBlank()) {
                    Text("没有匹配的文件夹", color = palette.sub)
                    OverlayButton("清除目录筛选", onClick = { query = "" })
                }
                matches?.drop(page * 6)?.take(6)?.forEach { child ->
                    OverlayButton("进入  $child", onClick = { folder = folder + child })
                }
                if (page > 0) OverlayButton("上一页", onClick = { page-- })
                if ((matches?.size ?: 0) > (page + 1) * 6) OverlayButton("下一页", onClick = { page++ })
            }
            OverlayButton("手动输入完整路径", onClick = {
                typed = destination
                manual = true
            })
        }
        if (error) Text("移动未完成，请检查同名文件、目录和写入权限后重试", color = palette.error)
        OverlayButton(
            label = "移动",
            tone = OverlayButtonTone.Primary,
            enabled =
                destination.isNotBlank() &&
                    destination != original &&
                    (manual || (fileName.isNotBlank() && '/' !in fileName)),
            onClick = {
                if (!busy) {
                    busy = true
                    onMove(destination) { moved ->
                        busy = false
                        error = !moved
                        if (moved) onDismiss()
                    }
                }
            },
        )
    }
}
