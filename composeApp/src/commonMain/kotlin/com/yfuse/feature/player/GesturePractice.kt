package com.yfuse.feature.player

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.yfuse.core.data.PlayerGestureSettings
import com.yfuse.core.designsystem.AppShapes
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.ThemeText as Text

/** Local practice only. No engine, system settings or progress reporter. */
@Composable
internal fun GesturePractice(settings: PlayerGestureSettings) {
    val idle = "试一试 · 横滑、双击或长按，不影响播放"
    var label by remember(settings) { mutableStateOf(idle) }
    val state = remember(settings) { PlayerGestureState() }
    Box(
        Modifier
            .fillMaxWidth()
            .height(84.dp)
            .background(Color.White.copy(alpha = 0.08f), AppShapes.thumb)
            .pointerInput(settings) {
                detectTapGestures(
                    onDoubleTap = { p ->
                        val side = pictureThird(p.x, size.width)
                        label =
                            if (settings.doubleTapPausesAnywhere || side == 0) {
                                "播放 / 暂停"
                            } else {
                                (if (side > 0) "快进 " else "快退 ") + settings.doubleTapSeekSeconds + " 秒"
                            }
                    },
                    onLongPress = {
                        label =
                            if (settings.centerHoldSpeedBoost) "临时 " + speedBoostLabel(settings.holdSpeed) else "长按已关闭"
                    },
                )
            }.pointerInput(settings) {
                detectPlayerDragGestures(
                    canStart = { true },
                    onDragStart = { state.startDrag(it.x, 3600000L, 0.5f, 0.5f) },
                    onDragEnd = { if (state.returningToOrigin) label = "已取消" },
                    onDragCancel = { label = idle },
                ) { _, d ->
                    state.drag(
                        d.x,
                        d.y,
                        0L,
                        size.width,
                        size.height,
                        density,
                        3600000L,
                        7200000L,
                        false,
                        settings.swapBrightnessVolume,
                        volumeEnabled = settings.volumeEnabled,
                        brightnessEnabled = settings.brightnessEnabled,
                    )
                    label = state.hud ?: idle
                }
            }.padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = AppTypography.caption.regular, color = Color.White)
    }
}
