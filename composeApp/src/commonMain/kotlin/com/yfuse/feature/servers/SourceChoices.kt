package com.yfuse.feature.servers

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.AppShapes
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.Dimens
import com.yfuse.core.designsystem.GlassDialog
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.MinTouchTarget
import com.yfuse.core.designsystem.OverlayActionRow
import com.yfuse.core.designsystem.OverlayHeader
import com.yfuse.core.designsystem.flatGlass
import com.yfuse.core.designsystem.pressableTarget
import com.yfuse.core.iptv.IptvRepository
import com.yfuse.core.localimport.createWifiImportService
import com.yfuse.feature.iptv.IptvDialog
import com.yfuse.feature.localimport.WifiImportDialog
import kotlinx.coroutines.CancellationException
import org.koin.core.context.GlobalContext
import com.yfuse.core.designsystem.ThemeText as Text

internal enum class SourcePanel { Add, Iptv, Wifi }

internal enum class SourceChoice(
    val title: String,
    val detail: String,
    val shortcut: String? = null,
) {
    Server("添加服务器", "连接 Emby、Jellyfin 或 Plex"),
    Iptv("IPTV · 电视直播", "M3U 订阅、频道分组和收藏", "IPTV"),
    Wifi("Wi-Fi 导入视频", "从同一局域网的浏览器传到本机", "Wi-Fi 导入"),
    Share("添加文件来源", "通过 WebDAV、SMB、FTP、Alist / OpenList 或云盘接入", "NAS / 网盘"),
}

/** Called for adult profiles with no saved servers or shares. Read local state only. */
@Composable
internal fun needsSourceGuide(panel: SourcePanel?): Boolean {
    val repository = remember { GlobalContext.get().get<IptvRepository>() }
    val subscriptions by repository.subscriptions.collectAsState()
    val empty by produceState(false, repository, panel == SourcePanel.Wifi) {
        if (panel == SourcePanel.Wifi) return@produceState
        value =
            try {
                repository.ensureLoaded()
                !createWifiImportService().hasImportedFiles()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // On a read failure, keep every shortcut available without claiming the library is empty.
                false
            }
    }
    return empty && subscriptions.isEmpty()
}

@Composable
internal fun SourceShortcuts(choose: (SourceChoice) -> Unit) {
    val palette = LocalPalette.current
    Row(
        Modifier.fillMaxWidth().height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(Dimens.space.sm),
    ) {
        SourceChoice.entries.forEach { option ->
            val label = option.shortcut ?: return@forEach
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .heightIn(min = MinTouchTarget)
                    .pressableTarget(AppShapes.pill, onClickLabel = option.title, onClick = { choose(option) })
                    .flatGlass(AppShapes.pill, palette.card2, palette.border)
                    .padding(horizontal = 4.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(label, style = AppTypography.caption.strong, color = palette.text, textAlign = TextAlign.Center)
            }
        }
    }
}

@Composable
internal fun SourceOptions(
    choose: (SourceChoice) -> Unit,
    wide: Boolean = false,
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Dimens.space.sm)) {
        SourceChoice.entries.chunked(if (wide) 2 else 1).forEach { options ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Dimens.space.sm)) {
                options.forEach { option ->
                    OverlayActionRow(
                        label = option.title,
                        description = option.detail,
                        modifier = Modifier.weight(1f),
                        onClick = { choose(option) },
                    )
                }
            }
        }
    }
}

@Composable
internal fun SourceDialog(
    panel: SourcePanel?,
    choose: (SourceChoice) -> Unit,
    dismiss: () -> Unit,
) {
    when (panel) {
        SourcePanel.Add ->
            GlassDialog(onDismiss = dismiss) {
                OverlayHeader(title = "添加来源", onClose = dismiss)
                SourceOptions(choose)
            }
        SourcePanel.Iptv -> IptvDialog(onDismiss = dismiss)
        SourcePanel.Wifi -> WifiImportDialog(onDismiss = dismiss)
        null -> Unit
    }
}
