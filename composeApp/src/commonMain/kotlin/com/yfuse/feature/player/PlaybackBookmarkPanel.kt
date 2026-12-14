package com.yfuse.feature.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yfuse.core.data.PlaybackBookmark
import com.yfuse.core.designsystem.AppIcons
import com.yfuse.core.designsystem.AppShapes
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.DarkPalette
import com.yfuse.core.designsystem.InputLimitHint
import com.yfuse.core.designsystem.glass
import com.yfuse.core.designsystem.liveStatus
import com.yfuse.core.designsystem.motionAwareAnimateContentSize
import com.yfuse.core.designsystem.pressable
import com.yfuse.core.designsystem.pressableTarget
import com.yfuse.core.designsystem.returnLocator
import com.yfuse.core.designsystem.ThemeIcon as Icon
import com.yfuse.core.designsystem.ThemeText as Text

data class PlaybackBookmarkPanelState(
    val mediaIdentity: String = "",
    val items: List<PlaybackBookmark> = emptyList(),
    val available: Boolean = false,
    val error: String? = null,
    val busy: Boolean = false,
    val notice: String? = null,
    val highlightedPosition: Long? = null,
    val undoTitle: String? = null,
    val returnPositionMs: Long? = null,
)

data class PlaybackBookmarkActions(
    val onCaption: (Long, String) -> Unit = { _, _ -> },
    val onSave: (String, String) -> Unit = { _, _ -> },
    val onDelete: (Long) -> Unit = {},
    val onSeek: (Long) -> Unit = {},
    val onUndo: () -> Unit = {},
)

@Composable
internal fun PlaybackBookmarkPanel(
    state: PlaybackBookmarkPanelState,
    actions: PlaybackBookmarkActions,
) {
    var title by remember(state.mediaIdentity) { mutableStateOf("") }
    var note by remember(state.mediaIdentity) { mutableStateOf("") }
    state.returnPositionMs?.let { original ->
        OptionRow("返回跳转前 · ${formatTime(original)}", false, onClick = { actions.onSeek(original) })
    }
    GroupLabel("标记当前时间")
    Text("名称", color = Color.White.copy(alpha = 0.78f), style = AppTypography.caption.medium)
    Spacer(Modifier.height(4.dp))
    BasicTextField(
        value = title,
        onValueChange = { title = it },
        singleLine = true,
        textStyle = AppTypography.body.medium.copy(color = Color.White),
        cursorBrush = SolidColor(Color.White),
        decorationBox = { inner ->
            Box(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 46.dp)
                    .glass(
                        shape = AppShapes.control,
                        fill = Color.White.copy(alpha = 0.08f),
                        border = Color.White.copy(alpha = 0.20f),
                    ).padding(horizontal = 12.dp, vertical = 11.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (title.isEmpty()) {
                    Text("输入书签名称", style = AppTypography.body.regular, color = Color.White.copy(alpha = 0.45f))
                }
                inner()
            }
        },
        modifier = Modifier.fillMaxWidth().semantics { contentDescription = "书签名称" },
    )
    InputLimitHint(title, 80)
    Spacer(Modifier.height(10.dp))
    Text("备注（可选）", color = Color.White.copy(alpha = 0.78f), style = AppTypography.caption.medium)
    Spacer(Modifier.height(4.dp))
    BasicTextField(
        value = note,
        onValueChange = { note = it },
        maxLines = 3,
        textStyle = AppTypography.body.medium.copy(color = Color.White),
        cursorBrush = SolidColor(Color.White),
        decorationBox = { inner ->
            Box(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 46.dp)
                    .glass(
                        shape = AppShapes.control,
                        fill = Color.White.copy(alpha = 0.08f),
                        border = Color.White.copy(alpha = 0.20f),
                    ).padding(horizontal = 12.dp, vertical = 11.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (note.isEmpty()) {
                    Text("添加备注说明", style = AppTypography.body.regular, color = Color.White.copy(alpha = 0.45f))
                }
                inner()
            }
        },
        modifier = Modifier.fillMaxWidth().semantics { contentDescription = "书签备注" },
    )
    Spacer(Modifier.height(6.dp))
    if (state.available) {
        InputLimitHint(note, 240)
        OptionRow(
            "保存当前播放时间",
            selected = false,
            busy = state.busy,
            enabled = !state.busy && title.length <= 80 && note.length <= 240,
            onClick = { actions.onSave(title, note) },
        )
    }
    state.error?.let {
        Text(
            it,
            color = DarkPalette.error,
            style = AppTypography.caption.medium,
            modifier = Modifier.padding(vertical = 4.dp).liveStatus(assertive = true),
        )
    }
    if (state.error == null) {
        state.notice?.let {
            Text(
                it,
                color = DarkPalette.success,
                style = AppTypography.caption.medium,
                modifier = Modifier.padding(vertical = 4.dp).liveStatus(),
            )
        }
    }
    state.undoTitle?.let {
        OptionRow("撤销删除 · $it", false, enabled = !state.busy, onClick = actions.onUndo)
    }
    GroupLabel("本片书签")
    if (state.items.isEmpty()) {
        Text(
            "还没有时间书签",
            style = AppTypography.caption.regular,
            color = Color.White.copy(alpha = 0.72f),
            modifier = Modifier.padding(vertical = 6.dp),
        )
    }
    Column(Modifier.motionAwareAnimateContentSize()) {
        state.items.sortedBy { it.positionMs }.forEach { bookmark ->
            key(bookmark.id) {
                Column(Modifier.returnLocator(bookmark.positionMs == state.highlightedPosition)) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .pressable(
                                role = Role.Button,
                                onClickLabel = "跳转到 ${formatTime(bookmark.positionMs)} ${bookmark.title}",
                                onClick = { actions.onSeek(bookmark.positionMs) },
                            ).padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                "${formatTime(bookmark.positionMs)} · ${bookmark.title}",
                                style = AppTypography.body.medium,
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (bookmark.note.isNotBlank()) {
                                Text(
                                    bookmark.note,
                                    style = AppTypography.caption.regular,
                                    color = Color.White.copy(alpha = 0.74f),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        Box(
                            Modifier
                                .pressableTarget(
                                    CircleShape,
                                    enabled = !state.busy,
                                    role = Role.Button,
                                    onClickLabel = "删除书签 ${bookmark.title}",
                                    onClick = { actions.onDelete(bookmark.id) },
                                ).size(32.dp)
                                .glass(
                                    shape = CircleShape,
                                    fill = DarkPalette.errorContainer.copy(alpha = 0.36f),
                                    border = DarkPalette.error.copy(alpha = 0.35f),
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                AppIcons.Close,
                                contentDescription = null,
                                tint = DarkPalette.error,
                                modifier = Modifier.size(14.dp),
                            )
                        }
                    }
                    PopupDivider()
                }
            }
        }
    }
}
