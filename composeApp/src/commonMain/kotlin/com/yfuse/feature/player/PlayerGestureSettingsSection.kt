package com.yfuse.feature.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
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
    PanelPicker("快进快退步长", steps.map { "$it 秒" }, steps.indexOf(gestures.doubleTapSeekSeconds)) {
        preferences.setGestureSettings(gestures.copy(doubleTapSeekSeconds = steps[it]))
    }
    PanelPicker("双击", DOUBLE_TAP_CHOICES, if (gestures.doubleTapPausesAnywhere) 1 else 0) {
        preferences.setGestureSettings(gestures.copy(doubleTapPausesAnywhere = it == 1))
    }
    PanelPicker("画面长按", CENTER_HOLD_CHOICES, if (gestures.centerHoldSpeedBoost) 0 else 1) {
        preferences.setGestureSettings(gestures.copy(centerHoldSpeedBoost = it == 0))
    }
    if (gestures.centerHoldSpeedBoost) {
        val rates = PlayerGestureSettings.HOLD_SPEEDS
        PanelPicker("长按起始倍率", rates.map { speedBoostLabel(it) }, rates.indexOf(gestures.holdSpeed)) {
            preferences.setGestureSettings(gestures.copy(holdSpeed = rates[it]))
        }
    }
    PanelPicker("解锁方式", UNLOCK_CHOICES, if (gestures.unlockByLongPress) 1 else 0) {
        preferences.setGestureSettings(gestures.copy(unlockByLongPress = it == 1))
    }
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
