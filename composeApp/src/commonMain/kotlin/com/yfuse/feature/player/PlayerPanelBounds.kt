package com.yfuse.feature.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot

// Overlapping entry/exit animations can have two live sheets. Keep one exclusion per sheet.
internal class PlayerPanelBounds {
    val areas = mutableStateMapOf<Any, Rect>()
}

internal val LocalPlayerPanelBounds = staticCompositionLocalOf<PlayerPanelBounds?> { null }

@Composable
internal fun Modifier.excludePlayerComments(): Modifier {
    val panels = LocalPlayerPanelBounds.current ?: return this
    val token = remember { Any() }
    DisposableEffect(panels, token) {
        onDispose { panels.areas.remove(token) }
    }
    return onGloballyPositioned { panels.areas[token] = it.boundsInRoot() }
}

@Composable
internal fun Modifier.outsidePlayerPanels(panels: PlayerPanelBounds): Modifier {
    val origin = remember { androidx.compose.runtime.mutableStateOf(Offset.Zero) }
    return onGloballyPositioned { origin.value = it.positionInRoot() }.drawWithContent {
        if (panels.areas.isEmpty()) {
            drawContent()
        } else {
            val canvas = drawContext.canvas
            val offset = origin.value
            canvas.save()
            try {
                panels.areas.values.forEach {
                    canvas.clipRect(
                        it.left - offset.x,
                        it.top - offset.y,
                        it.right - offset.x,
                        it.bottom - offset.y,
                        ClipOp.Difference,
                    )
                }
                drawContent()
            } finally {
                canvas.restore()
            }
        }
    }
}
