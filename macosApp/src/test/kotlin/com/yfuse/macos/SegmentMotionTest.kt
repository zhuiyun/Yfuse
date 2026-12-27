package com.yfuse.macos

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.AccessibilityOptions
import com.yfuse.core.designsystem.LocalAccessibilityOptions
import com.yfuse.core.designsystem.LocalMotionTheme
import com.yfuse.core.designsystem.LocalRouteVisible
import com.yfuse.core.designsystem.MotionTheme
import com.yfuse.core.designsystem.rememberSegmentIndicator
import java.io.ByteArrayInputStream
import javax.imageio.ImageIO
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.swing.Swing
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class)
class SegmentMotionTest {
    @Test
    fun onlyVisibleClassicSelectionMovesAndResizeSnaps(): Unit = runBlocking(Dispatchers.Swing) {
        for (mode in listOf("classic", "calm", "reduced", "hidden")) {
            val selected = mutableIntStateOf(0)
            val width = mutableIntStateOf(100)
            val scene = ImageComposeScene(260, 48) {
                CompositionLocalProvider(
                    LocalMotionTheme provides if (mode == "calm") MotionTheme.Calm else MotionTheme.Classic,
                    LocalAccessibilityOptions provides AccessibilityOptions(reduceMotion = mode == "reduced"),
                    LocalRouteVisible provides (mode != "hidden"),
                ) {
                    val indicator = rememberSegmentIndicator(selected.intValue, Color.Red, RectangleShape)
                    Row(indicator.container) {
                        repeat(2) { index ->
                            Box(Modifier.size(width.intValue.dp, 48.dp).then(indicator.item(index)))
                        }
                    }
                }
            }
            try {
                var time = 0L
                fun leftEdge(frames: Int): Int {
                    repeat(frames) {
                        Snapshot.sendApplyNotifications()
                        time += 16_000_000L
                        scene.render(time).close()
                    }
                    val pixels = scene.render(time).use {
                        ImageIO.read(ByteArrayInputStream(checkNotNull(it.encodeToData()).bytes))
                    }
                    return (0 until pixels.width).first { x -> (pixels.getRGB(x, 24) ushr 24) > 200 }
                }
                assertEquals(0, leftEdge(5), mode)
                selected.intValue = 1
                val moving = leftEdge(5)
                if (mode == "classic") {
                    assertTrue(moving in 1..99, "Expected an intermediate edge, found $moving")
                } else {
                    assertEquals(100, moving, mode)
                }
                assertEquals(100, leftEdge(90), mode)
                width.intValue = 120
                assertEquals(120, leftEdge(4), "Resize in $mode")
            } finally {
                scene.close()
            }
        }
    }
}
