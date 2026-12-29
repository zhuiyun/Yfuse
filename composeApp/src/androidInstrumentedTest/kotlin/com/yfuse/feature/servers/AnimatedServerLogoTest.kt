package com.yfuse.feature.servers

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.SystemClock
import android.util.Base64
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.yfuse.core.designsystem.YfuseTheme
import com.yfuse.core.model.SavedServer
import com.yfuse.launchMainActivityForInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToInt

@RunWith(AndroidJUnit4::class)
class AnimatedServerLogoTest {
    @Test
    fun serverCardDisplaysBothGifFramesInsideACircle() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val gif = File.createTempFile("server-logo-", ".gif", instrumentation.targetContext.cacheDir)
        // Two solid frames, red and green, alternating every 350 ms.
        gif.writeBytes(Base64.decode(TWO_FRAME_GIF, Base64.DEFAULT))
        val server =
            SavedServer("test", "https://example.test", "影院", "user", "用户", "", iconUrl = Uri.fromFile(gif).toString())
        val card = AtomicReference(Rect.Zero)
        val density = AtomicReference(1f)
        val seen = mutableSetOf<Int>()
        try {
            launchMainActivityForInput().use { scenario ->
                scenario.onActivity { activity ->
                    activity.setContent {
                        YfuseTheme(dark = false) {
                            density.set(LocalDensity.current.density)
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                ServerCard(
                                    server,
                                    false,
                                    null,
                                    false,
                                    null,
                                    "",
                                    false,
                                    {},
                                    remember { ServerMenuState() },
                                    Modifier.width(240.dp).onGloballyPositioned { card.set(it.boundsInWindow()) },
                                )
                            }
                        }
                    }
                }
                val deadline = SystemClock.uptimeMillis() + 15_000
                while (seen.size < 2 && SystemClock.uptimeMillis() < deadline) {
                    SystemClock.sleep(90)
                    val bounds = card.get()
                    if (bounds.isEmpty) continue
                    val bitmap = instrumentation.uiAutomation.takeScreenshot() ?: continue
                    try {
                        val scale = density.get()
                        val frame = frameBounds(bitmap, bounds)
                        if (frame.height() < 26 * scale || frame.width() < 26 * scale) continue
                        val x = frame.centerX()
                        val y = frame.centerY()
                        val color = bitmap.getPixel(x, y)
                        assertTrue("Expected a solid GIF frame", color in FRAME_COLORS)
                        val diameter = frame.width()
                        assertTrue(
                            "Badge should have a circular aspect",
                            kotlin.math.abs(diameter - frame.height()) <= 2 * scale,
                        )
                        val offset = (diameter * 0.4f).roundToInt()
                        for (dx in listOf(-offset, offset)) {
                            assertEquals(color, bitmap.getPixel(x + dx, y))
                            for (dy in listOf(-offset, offset)) assertNotEquals(color, bitmap.getPixel(x + dx, y + dy))
                        }
                        seen.add(color)
                    } finally {
                        bitmap.recycle()
                    }
                }
            }
            assertEquals("The displayed logo must advance to both frames", FRAME_COLORS, seen)
        } finally {
            gif.delete()
        }
    }

    private fun frameBounds(
        bitmap: Bitmap,
        card: Rect,
    ): android.graphics.Rect {
        val left = card.left.roundToInt().coerceIn(0, bitmap.width)
        val right = card.right.roundToInt().coerceIn(left, bitmap.width)
        val top = card.top.roundToInt().coerceIn(0, bitmap.height)
        val bottom = card.bottom.roundToInt().coerceIn(top, bitmap.height)
        val frame = android.graphics.Rect()
        if (left == right) return frame
        val row = IntArray(right - left)
        for (y in top until bottom) {
            bitmap.getPixels(row, 0, row.size, left, y, row.size, 1)
            val first = row.indexOfFirst { it in FRAME_COLORS }
            if (first >= 0) {
                val last = row.indexOfLast { it in FRAME_COLORS }
                frame.union(left + first, y, left + last + 1, y + 1)
            }
        }
        return frame
    }

    private companion object {
        val FRAME_COLORS = setOf(Color.RED, Color.GREEN)
        const val TWO_FRAME_GIF =
            "R0lGODlhAQABAIAAAP8AAAD/ACH/C05FVFNDQVBFMi4wAwEAAAAh+QQAIwAAACwAAAAAAQABAAACAkQB" +
                "ACH5BAAjAAAALAAAAAABAAEAAAICTAEAOw=="
    }
}
