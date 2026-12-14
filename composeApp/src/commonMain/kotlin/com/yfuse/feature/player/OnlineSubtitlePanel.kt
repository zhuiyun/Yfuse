package com.yfuse.feature.player

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.AppIcons
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.liveStatus
import com.yfuse.core.designsystem.pressable
import com.yfuse.core.designsystem.rememberAccentColorsForSurface
import com.yfuse.core.designsystem.touchTarget
import kotlinx.coroutines.delay
import com.yfuse.core.designsystem.ThemeText as Text

@Composable
internal fun OnlineSubtitlePanel(
    state: OnlineSubtitleState,
    actions: OnlineSubtitleActions,
    reduceMotion: Boolean,
    onApplied: () -> Unit,
    onTranslate: (String) -> Unit,
) {
    val focus = LocalFocusManager.current
    var requested by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(state.appliedId) {
        if (state.appliedId != null && requested == state.appliedId) {
            if (!reduceMotion) delay(350L)
            actions.onApplied()
            onApplied()
        }
    }
    Spacer(Modifier.height(8.dp))
    PlayerSearchField(
        value = state.query,
        onValueChange = actions.onQuery,
        onSubmit = {
            focus.clearFocus()
            if (!state.busy) actions.onSearch()
        },
        placeholder = "片名或剧名 S01E01",
        action = if (state.busy) null else AppIcons.Search,
    )
    Spacer(Modifier.height(6.dp))
    if (state.searching) {
        OptionRow("正在搜索迅雷字幕…", false, onClick = {}, busy = true)
    } else if (state.results.isNotEmpty()) {
        CompactChoiceGrid(
            options = OnlineSubtitleFilter.entries.map { it.label },
            selectedIndex = state.filter.ordinal,
            columns = 4,
            onSelect = { actions.onFilter(OnlineSubtitleFilter.entries[it]) },
        )
    }
    val matches = state.results.filter { state.filter == OnlineSubtitleFilter.All || state.filter in it.filters }
    val note =
        when {
            state.message != null -> state.message
            state.activating -> "正在启用字幕…"
            state.loadingId != null -> "正在下载并校验字幕…"
            state.searching -> null
            state.results.isEmpty() -> "点搜索后仅将上方关键词发送给迅雷。字幕保存在本机，无需登录。"
            matches.isEmpty() -> "没有符合筛选条件的字幕，可切换到「全部」。"
            else -> "找到 ${matches.size} 条字幕，点选即可在当前影片中使用。"
        }
    if (note != null) {
        Spacer(Modifier.height(6.dp))
        Text(
            note,
            style = AppTypography.caption.medium,
            color = Color.White.copy(alpha = 0.74f),
            modifier = Modifier.liveStatus(),
        )
    }
    if (state.busy && !state.activating) {
        OptionRow("取消", false, onClick = actions.onCancel)
    }
    matches.forEach { result ->
        val applied = result.id == state.appliedId
        Row(verticalAlignment = Alignment.CenterVertically) {
            OptionRow(
                modifier = Modifier.weight(1f),
                label =
                    listOfNotNull(
                        if (applied) "已启用" else result.hint,
                        result.language,
                        result.format,
                        result.durationMs.takeIf { it > 0 }?.let(::formatTime),
                    ).joinToString(" · "),
                detailLabel = result.name,
                selectionKey = result.id,
                busy = result.id == state.loadingId,
                selected = applied,
                enabled = !state.busy,
                onClick = {
                    focus.clearFocus()
                    requested = result.id
                    actions.onLoad(result.id)
                },
            )
            Text(
                "翻译",
                color = rememberAccentColorsForSurface(dark = true).accent,
                style = AppTypography.caption.strong,
                modifier =
                    Modifier
                        .pressable(enabled = !state.busy, onClickLabel = "翻译此字幕", onClick = {
                            focus.clearFocus()
                            onTranslate(result.id)
                        })
                        .touchTarget()
                        .padding(horizontal = 8.dp),
            )
        }
    }
}
