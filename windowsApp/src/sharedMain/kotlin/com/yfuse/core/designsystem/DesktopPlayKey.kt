package com.yfuse.core.designsystem

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp

/** Desktop playback opens a native window. Keep the key's feedback in the Compose window. */
@Composable
internal fun Modifier.playerHandoffKey(corner: Dp, tint: Color, ink: Color): Modifier {
    if (!cinemaMotion()) return this
    var press by remember { mutableIntStateOf(0) }
    val pulse = if (tint.alpha > 0f) tint else ink
    return clip(RoundedCornerShape(corner))
        .cinemaActivationPulse(press, pulse)
        .pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                press++
            }
        }
}
