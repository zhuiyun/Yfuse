package com.yfuse.feature.player

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.yfuse.core.data.PlaybackPreferences
import com.yfuse.core.data.PlayerGestureSettings
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.ThemeText as Text

/** Temporary speed boost options, in the order the panel lists them. */
internal val CENTER_HOLD_CHOICES = listOf("临时倍速", "关闭")

/** 双击's two readings of the picture: thirds, or one big play/pause key. */
internal val DOUBLE_TAP_CHOICES = listOf("两侧快进快退", "全屏暂停")

/** 解锁方式: a tap on the lock key, or a held press for a child or a pocket. */
internal val UNLOCK_CHOICES = listOf("单击", "长按")

/**
 * 手势 in 播放设置: 双击步长, what holding the picture does, and which edge adjusts what.
 *
 * Written straight to [preferences], which the controls read back through the player, so a change
 * applies to the next gesture without leaving the panel — the picture behind it is where to try it.
 */
@Composable
internal fun PlayerGestureSettingsSection(preferences: PlaybackPreferences) {
    val gestures by preferences.gestureSettings.collectAsState()
    val steps = PlayerGestureSettings.DOUBLE_TAP_SEEK_CHOICES
    GroupLabel("手势")
    GestureSettingCaption("快进快退步长 · 双击和键盘 J / L")
    CompactChoiceGrid(
        options = steps.map { "$it 秒" },
        selectedIndex = steps.indexOf(gestures.doubleTapSeekSeconds),
        columns = steps.size,
        onSelect = { index ->
            preferences.setGestureSettings(gestures.copy(doubleTapSeekSeconds = steps[index]))
        },
    )
    GestureSettingCaption("双击")
    CompactChoiceGrid(
        options = DOUBLE_TAP_CHOICES,
        selectedIndex = if (gestures.doubleTapPausesAnywhere) 1 else 0,
        columns = DOUBLE_TAP_CHOICES.size,
        onSelect = { index ->
            preferences.setGestureSettings(gestures.copy(doubleTapPausesAnywhere = index == 1))
        },
    )
    GestureSettingCaption("画面长按")
    CompactChoiceGrid(
        options = CENTER_HOLD_CHOICES,
        selectedIndex = if (gestures.centerHoldSpeedBoost) 0 else 1,
        columns = CENTER_HOLD_CHOICES.size,
        onSelect = { index ->
            preferences.setGestureSettings(gestures.copy(centerHoldSpeedBoost = index == 0))
        },
    )
    if (gestures.centerHoldSpeedBoost) {
        val rates = PlayerGestureSettings.HOLD_SPEEDS
        GestureSettingCaption("长按起始倍率 · 不低于当前播放速度")
        CompactChoiceGrid(
            options = rates.map { speedBoostLabel(it) },
            selectedIndex = rates.indexOf(gestures.holdSpeed).coerceAtLeast(0),
            columns = rates.size,
            onSelect = { preferences.setGestureSettings(gestures.copy(holdSpeed = rates[it])) },
        )
    }
    GestureSettingCaption("解锁方式 · 锁定后点按左侧锁键")
    CompactChoiceGrid(
        options = UNLOCK_CHOICES,
        selectedIndex = if (gestures.unlockByLongPress) 1 else 0,
        columns = UNLOCK_CHOICES.size,
        onSelect = { index ->
            preferences.setGestureSettings(gestures.copy(unlockByLongPress = index == 1))
        },
    )
    PopupToggleHeader(
        label = "亮度与音量左右互换",
        checked = gestures.swapBrightnessVolume,
        onToggle = {
            preferences.setGestureSettings(gestures.copy(swapBrightnessVolume = !gestures.swapBrightnessVolume))
        },
    )
    PopupToggleHeader(
        label = "上下滑调亮度",
        checked = gestures.brightnessEnabled,
        onToggle = { preferences.setGestureSettings(gestures.copy(brightnessEnabled = !gestures.brightnessEnabled)) },
    )
    PopupToggleHeader(
        label = "上下滑调音量",
        checked = gestures.volumeEnabled,
        onToggle = { preferences.setGestureSettings(gestures.copy(volumeEnabled = !gestures.volumeEnabled)) },
    )
    GesturePractice(gestures)
    if (gestures.volumeEnabled && gestures.brightnessEnabled) {
        Text(
            if (gestures.swapBrightnessVolume) "左侧上下滑调音量，右侧调亮度" else "左侧上下滑调亮度，右侧调音量",
            style = AppTypography.caption.regular,
            color = Color.White.copy(alpha = 0.6f),
        )
    }
}

@Composable
private fun GestureSettingCaption(text: String) {
    Text(
        text,
        style = AppTypography.caption.regular,
        color = Color.White.copy(alpha = 0.6f),
        modifier = Modifier.padding(top = 4.dp, bottom = 6.dp),
    )
}
