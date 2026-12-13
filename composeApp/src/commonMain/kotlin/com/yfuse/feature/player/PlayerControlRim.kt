package com.yfuse.feature.player

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.LocalAccessibilityOptions
import com.yfuse.core.designsystem.LocalMotionBudget
import com.yfuse.core.designsystem.MinTouchTarget
import com.yfuse.core.designsystem.Motion
import com.yfuse.core.designsystem.calmMotion
import com.yfuse.core.designsystem.collectVisiblePressAsState
import com.yfuse.core.designsystem.frostedGlass
import com.yfuse.core.designsystem.liquidGlass
import kotlin.math.PI
import kotlin.math.atan2

/** Shared crisp drop shadow so scrim-free player text stays legible over bright video frames. */
internal val PlayerVideoTextShadow =
    Shadow(
        color = Color.Black.copy(alpha = 0.78f),
        offset = Offset(0f, 1f),
        blurRadius = 4f,
    )

/** A video SurfaceView is composited outside Compose. Bound the label contrast locally. */
internal fun videoControlBody(opaque: Boolean): Color =
    com.yfuse.core.designsystem.PlayerSurfaceColors.DarkBase
        .copy(alpha = if (opaque) 1f else 0.74f)

@Composable
internal fun Modifier.videoLabelPlate(shape: Shape): Modifier =
    background(videoControlBody(LocalAccessibilityOptions.current.opaqueGlass), shape)

/** The touch target includes padding around the visible ring. Light the rim nearest the finger. */
@Composable
internal fun Modifier.playerControlRim(source: InteractionSource): Modifier {
    val options = LocalAccessibilityOptions.current
    val body = videoControlBody(options.opaqueGlass)
    if (options.opaqueGlass) {
        return background(body, CircleShape).border(1.dp, Color.White.copy(alpha = 0.8f), CircleShape)
    }
    val rim =
        liquidGlass(
            shape = CircleShape,
            fill = body,
            border = Color.White.copy(alpha = if (options.increaseContrast) 0.82f else 0.31f),
            over = Color.Black,
            sheen = 0.72f,
        )
    if (options.reduceMotion || calmMotion() || LocalMotionBudget.current.reduced || frostedGlass()) return rim
    val contact = remember(source) { mutableStateOf(Offset.Unspecified) }
    val pressed by source.collectVisiblePressAsState(contact)
    val light = animateFloatAsState(if (pressed) 1f else 0f, Motion.pressSpec(pressed, false), label = "player-rim")
    return rim.drawWithContent {
        drawContent()
        val strength = light.value.coerceIn(0f, 1f)
        if (strength <= 0.001f) return@drawWithContent
        val point = contact.value
        val inset = maxOf(ControlTouchPadding.toPx(), (MinTouchTarget.toPx() - size.width) / 2f)
        val delta =
            if (point.isSpecified) {
                point - center -
                    Offset(inset, inset)
            } else {
                Offset.Zero
            }
        val angle = if (delta.getDistance() < 1.dp.toPx()) -90f else (atan2(delta.y, delta.x) * 180f / PI.toFloat())
        val stroke = 1.dp.toPx()
        drawArc(
            Color.White.copy(alpha = strength * 0.86f),
            angle - 36f * strength,
            72f * strength,
            false,
            Offset(stroke / 2f, stroke / 2f),
            Size((size.width - stroke).coerceAtLeast(0f), (size.height - stroke).coerceAtLeast(0f)),
            style = Stroke(stroke),
        )
    }
}
