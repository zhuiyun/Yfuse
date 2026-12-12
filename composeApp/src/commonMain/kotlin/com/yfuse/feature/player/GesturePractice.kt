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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.yfuse.core.data.PlayerGestureSettings
import com.yfuse.core.designsystem.AppShapes
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.ThemeText as Text

/** Local practice only. No engine, system settings or progress reporter. */
@Composable
internal fun GesturePractice(settings: PlayerGestureSettings) {
    val idle = "横滑或双击试用 · 从底部上拉精调"
    var label by remember(settings) { mutableStateOf(idle) }
    val state = remember(settings) { PlayerGestureState() }

    fun step(
        side: Int,
        point: Offset,
        single: Boolean = false,
    ) {
        if (single && !state.burstContinues(side)) return
        if (settings.doubleTapPausesAnywhere || side == 0) {
            state.resetBurst()
            label = "播放 / 暂停"
            return
        }
        val taps = if (!single && state.burstContinues(side)) 2 else 1
        state.burstSeek(side, point, taps, settings.doubleTapSeekSeconds * 1000L, 3600000L, 7200000L)
        label = state.hud ?: idle
    }
    val trial = remember(settings) { PracticeRail() }
    Box(
        Modifier
            .fillMaxWidth()
            .height(144.dp)
            .semantics {
                liveRegion = LiveRegionMode.Polite
                stateDescription = label
                customActions =
                    listOf(
                        CustomAccessibilityAction("模拟左侧双击") {
                            step(-1, Offset.Zero)
                            true
                        },
                        CustomAccessibilityAction("模拟右侧双击") {
                            step(1, Offset.Zero)
                            true
                        },
                        CustomAccessibilityAction("模拟上拉精调") {
                            label = "¼ 速精调"
                            true
                        },
                        CustomAccessibilityAction("重置") {
                            state.resetBurst()
                            label = idle
                            true
                        },
                    )
            }.background(Color.White.copy(alpha = 0.08f), AppShapes.thumb)
            .pointerInput(settings) {
                detectTapGestures(
                    onTap = { point -> step(pictureThird(point.x, size.width), point, true) },
                    onDoubleTap = { point -> step(pictureThird(point.x, size.width), point) },
                    onLongPress = {
                        state.resetBurst()
                        label =
                            if (settings.centerHoldSpeedBoost) "临时 " + speedBoostLabel(settings.holdSpeed) else "长按已关闭"
                    },
                )
            }.pointerInput(settings) {
                detectPlayerDragGestures(
                    canStart = { true },
                    onDragStart = {
                        trial.start(it.y >= size.height - 28.dp.toPx())
                        state.startDrag(it.x, 3600000L, 0.5f, 0.5f)
                    },
                    onDragEnd = {
                        if (!trial.enabled && state.returningToOrigin) label = "已取消"
                        state.cancelDrag()
                    },
                    onDragCancel = {
                        state.cancelDrag()
                        label = idle
                    },
                ) { _, d ->
                    if (trial.enabled) {
                        label = trial.update(d, density, size.width)
                        return@detectPlayerDragGestures
                    }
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
        Box(
            Modifier
                .align(
                    Alignment.BottomCenter,
                ).padding(
                    bottom = 12.dp,
                ).fillMaxWidth()
                .height(4.dp)
                .background(Color.White.copy(alpha = 0.55f), AppShapes.pill),
        )
    }
}

private class PracticeRail {
    var enabled = false
    private var lift = 0f
    private var tier = SeekScrubTier.Normal
    private var target = 3600000L
    private var residual = 0f

    fun start(rail: Boolean) {
        enabled = rail
        lift = 0f
        tier = SeekScrubTier.Normal
        target = 3600000L
        residual = 0f
    }

    fun update(
        delta: Offset,
        density: Float,
        width: Int,
    ): String {
        lift -= delta.y / density
        tier = seekScrubTierFor(lift, tier, SeekFineLift.value, SeekFilmstripLift.value, SeekTierHysteresis.value, true)
        val travel = delta.x * 7200000f / width.coerceAtLeast(1)
        val movement =
            when (tier) {
                SeekScrubTier.Normal -> travel.toLong()
                SeekScrubTier.Fine -> (travel * SEEK_FINE_SPEED).toLong()
                SeekScrubTier.Filmstrip -> {
                    residual += delta.x / density
                    val steps = (residual / SeekFilmstripStep.value).toInt()
                    residual -= steps * SeekFilmstripStep.value
                    steps * 1000L
                }
            }
        target = (target + movement).coerceIn(0L, 7200000L)
        val name =
            when (tier) {
                SeekScrubTier.Normal -> "普通"
                SeekScrubTier.Fine -> "¼ 速精调"
                SeekScrubTier.Filmstrip -> "胶片逐帧"
            }
        return name + " · " + formatTime(target)
    }
}
