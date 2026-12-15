package com.yfuse.feature.profile

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.GlassDialog
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.OverlayButtonRow
import com.yfuse.core.designsystem.OverlayHeader
import com.yfuse.core.designsystem.YfFormField
import com.yfuse.core.personal.PersonalEntry
import com.yfuse.feature.history.historyPositionLabel
import com.yfuse.feature.player.ExternalStreamUrl
import com.yfuse.feature.player.MAX_EXTERNAL_STREAM_URL_CHARS
import com.yfuse.feature.player.PlayerLauncher
import com.yfuse.feature.player.PlayerMediaItem
import com.yfuse.feature.player.isStreamLink
import com.yfuse.feature.player.parseExternalStreamUrl
import com.yfuse.feature.player.playbackItem
import com.yfuse.core.designsystem.ThemeText as Text

/**
 * 打开链接 — plays an http(s) address that belongs to no library.
 *
 * The address is checked as it is typed and handed on trimmed but otherwise as given. What plays
 * it is an entry with no server behind it (see `externalPlaybackItem`), so no account header or
 * token goes with the request, and nothing of the address is written to the diagnostic log.
 */
@Composable
internal fun OpenStreamLinkDialog(
    history: PersonalEntry? = null,
    onDismiss: () -> Unit,
) {
    val previous = history?.takeIf { it.media.isStreamLink }
    val position = previous?.takeUnless { it.completed }?.positionMs?.coerceAtLeast(0L) ?: 0L
    var pending by remember(previous?.identity) { mutableStateOf<PlayerMediaItem?>(null) }
    var launchError by remember(previous?.identity) { mutableStateOf<String?>(null) }
    val opening = pending != null
    pending?.let { item ->
        PlayerLauncher(
            items = listOf(item),
            startIndex = 0,
            startPositionMs = position,
            onLaunched = {
                pending = null
                onDismiss()
            },
            onLaunchFailure = {
                pending = null
                launchError = "播放器未能打开，请重试。"
            },
        )
    }
    var draft by remember(previous?.identity) { mutableStateOf("") }
    val verdict = remember(draft) { parseExternalStreamUrl(draft) }
    val rejection = (verdict as? ExternalStreamUrl.Rejected)?.reason?.takeIf { draft.isNotBlank() }

    // A form: a flick that lands a little too fast must not throw a long pasted address away.
    GlassDialog(onDismiss = onDismiss) {
        val palette = LocalPalette.current
        OverlayHeader(
            title = if (previous == null) "打开链接" else "重新输入链接",
            subtitle =
                if (previous == null) {
                    "粘贴 http:// 或 https:// 视频地址，直接用播放器打开。"
                } else {
                    "请确认链接指向「${previous.media.title}」同一视频。原地址未保存。"
                },
            onClose = onDismiss,
        )
        YfFormField(
            value = draft,
            onValueChange = { value ->
                // One character over the limit is kept, so an over-long paste is refused with a
                // reason rather than silently cut into a different address.
                launchError = null
                draft =
                    value
                        .replace("\r", "")
                        .replace("\n", "")
                        .take(MAX_EXTERNAL_STREAM_URL_CHARS + 1)
            },
            label = "视频链接",
            enabled = !opening,
            placeholder = "https://…/video.m3u8",
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
        )
        Spacer(Modifier.height(8.dp))
        Text(
            launchError ?: rejection ?: "只向这个地址本身取流，不附带任何服务器账号或令牌。",
            style = AppTypography.caption.regular,
            color = if (rejection != null || launchError != null) palette.error else palette.sub2,
        )
        OverlayButtonRow(
            dismissLabel = "取消",
            confirmLabel =
                if (opening) {
                    "正在打开…"
                } else if (launchError != null) {
                    "重试播放"
                } else if (previous != null) {
                    if (position > 0) "从 ${historyPositionLabel(position)} 继续" else "重新播放"
                } else {
                    "播放"
                },
            onDismiss = onDismiss,
            onConfirm = {
                pending = (verdict as? ExternalStreamUrl.Accepted)?.playbackItem(previous?.media)
            },
            confirmEnabled = !opening && verdict is ExternalStreamUrl.Accepted,
        )
    }
}
