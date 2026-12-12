package com.yfuse.feature.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.yfuse.core.data.PlayerGestureSettings
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.GlassDialog
import com.yfuse.core.designsystem.LocalAccessibilityOptions
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.OverlayHeader
import com.yfuse.core.designsystem.ThemeText as Text

/**
 * 画面手势's rows, true to the current 手势 settings and to what the picture really does: the step
 * a double tap takes and that further taps add to it, whether holding the picture changes speed,
 * which side adjusts what, and how far a swipe moves.
 */
internal fun pictureGestureHelpRows(gestures: PlayerGestureSettings): List<Pair<String, String>> {
    val brightness = if (!gestures.brightnessEnabled) "亮度手势已关闭" else "调节亮度；也可使用系统亮度设置"
    val volume = if (!gestures.volumeEnabled) "音量手势已关闭" else "调节音量；也可使用音量键或音量滑杆"
    return buildList {
        add("单击画面" to "显示或隐藏控制层；连续快进期间，同侧点按继续累计")
        add("单击弹幕" to "控制层显示时点中一条弹幕：复制、屏蔽此词或屏蔽同类")
        if (gestures.doubleTapPausesAnywhere) {
            add("双击画面" to "播放或暂停；也可使用底部播放按钮")
        } else {
            add(
                "双击左侧 / 右侧" to
                    "快退 / 快进 ${gestures.doubleTapSeekMs / 1_000L} 秒，随后同侧每点一下再加一步；也可拖动进度条",
            )
            add("双击中间" to "播放或暂停；也可使用底部播放按钮")
        }
        if (gestures.centerHoldSpeedBoost) {
            val rate = gestures.holdSpeed.toString().removeSuffix(".0")
            add("长按画面任意位置" to "临时 $rate 倍速，保留更高的原速。左右滑动换挡，靠边时向内滑，松手恢复")
        }
        add(
            "左侧锁键" to
                if (gestures.unlockByLongPress) "锁定屏幕；锁定后长按锁键解锁" else "锁定屏幕；锁定后点按画面再点锁键解锁",
        )
        add("横向滑动" to "短滑微调，滑得越远跳得越多。长视频滑过四分之一屏约 45 秒，拖回起点松手取消。也可拖动进度条")
        add("进度条" to "按住滑块向上拉可精调，有分镜时继续上拉展开胶片")
        add("双指捏合" to "张开裁剪填满，捏合恢复适应；也可使用顶部画面按钮")
        add("左半屏上下滑" to if (gestures.swapBrightnessVolume) volume else brightness)
        add("右半屏上下滑" to if (gestures.swapBrightnessVolume) brightness else volume)
    }
}

/** 键盘快捷键, for a tablet or Chromebook with a keyboard; J / L share the double-tap step. */
internal fun keyboardHelpRows(gestures: PlayerGestureSettings): List<Pair<String, String>> =
    listOf(
        "空格 / K" to "播放或暂停",
        "J / L" to "快退 / 快进 ${gestures.doubleTapSeekMs / 1_000L} 秒，与双击步长相同",
        "← / →" to "快退 / 快进 5 秒；焦点在进度条上时按进度条的步长",
        "F" to "在适应和裁剪填满之间切换",
        "M" to "静音，再按一次恢复音量",
        ", / ." to "暂停时按缩略图逐格前后查看",
    )

/** What the player's keys do when held, or tapped where a tap is not the obvious thing. */
internal fun keyHelpRows(): List<Pair<String, String>> =
    listOf(
        "长按后退 10 秒" to "没听清：倒回 10 秒并临时打开字幕，播回原处后恢复",
        "点按 / 长按弹幕键" to "开关弹幕 / 打开弹幕设置",
        "点按 / 长按画面键" to "在适应和裁剪填满之间切换 / 拉伸填满，再次长按恢复适应",
        "按住投屏键" to "展开最近的设备，滑到一台上松手即投屏",
        "按住聊天键" to "一起看时展开贴纸轮盘",
        "键盘方向键" to "聚焦进度条或音量滑杆后逐级调节",
        "返回键" to "先关闭当前面板，再退出播放器",
    )

/** A permanent, accessible explanation of the picture-level gestures and their alternatives. */
@Composable
internal fun PlayerGestureHelpOverlay(
    onDismiss: () -> Unit,
    gestures: PlayerGestureSettings = PlayerGestureSettings(),
) {
    // Long instructions need a stable reading surface over arbitrary video frames.
    // Reuse the dialog's opaque material and matching text palette without changing
    // the user's transparency preference elsewhere or their motion settings.
    CompositionLocalProvider(
        LocalAccessibilityOptions provides LocalAccessibilityOptions.current.copy(reduceTransparency = true),
    ) {
        GlassDialog(
            onDismiss = onDismiss,
            modifier = Modifier.semantics { paneTitle = "播放器手势与快捷键" },
        ) {
            OverlayHeader(
                title = "手势与快捷键",
                subtitle = "不使用手势也能完成所有常用播放操作",
                onClose = onDismiss,
            )
            GestureHelpSection(
                title = "画面手势",
                rows = pictureGestureHelpRows(gestures),
            )
            GestureHelpSection(
                title = "按键与辅助操作",
                rows = keyHelpRows(),
            )
            GestureHelpSection(
                title = "键盘快捷键",
                rows = keyboardHelpRows(gestures),
            )
        }
    }
}

@Composable
private fun GestureHelpSection(
    title: String,
    rows: List<Pair<String, String>>,
) {
    val palette = LocalPalette.current
    Text(
        title,
        style = AppTypography.body.strong,
        color = palette.text,
        modifier =
            Modifier
                .padding(top = 8.dp, bottom = 6.dp)
                .semantics { heading() },
    )
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        rows.forEach { (gesture, result) ->
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Text(
                    gesture,
                    style = AppTypography.caption.strong,
                    color = palette.text,
                    modifier = Modifier.weight(0.36f),
                )
                Text(
                    result,
                    style = AppTypography.caption.regular,
                    color = palette.sub2,
                    modifier = Modifier.weight(0.64f),
                )
            }
        }
    }
}
