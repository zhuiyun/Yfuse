package com.yfuse.core.designsystem
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GlassMotionGeometryTest {
    @Test
    fun openingAndReverseStayInsideSheetAndPreserveLetterScale() {
        val target = Size(360f, 520f)
        val source = Size(40f, 32f)
        var last = glassOpening(target, source, 0f, 26f)
        assertEquals(source, last.bounds.size)
        for (frame in 1..100) {
            val x = glassOpening(target, source, frame / 100f, 26f)
            assertTrue(x.bounds.width >= last.bounds.width && x.bounds.height >= last.bounds.height)
            assertTrue(x.radius in 0f..x.bounds.size.minDimension / 2f)
            assertEquals(target.width / 2, x.bounds.center.x, 0.001f)
            last = x
        }
        assertEquals(target, last.bounds.size)
        assertEquals(26f, last.radius)
    }

    @Test
    fun largeSourceSmallWindowAndOvershootStayBounded() {
        val size = Size(24f, 16f)
        for (t in listOf(-1f, 0f, 0.5f, 1.2f, Float.NaN)) {
            val frame = glassOpening(size, Size(48f, 40f), t, 26f)
            assertEquals(size, frame.bounds.size)
            assertEquals(8f, frame.radius)
            assertTrue(openingEdgeLight(t) in 0f..1f)
        }
        assertEquals(0f, openingEdgeLight(1f))
        assertEquals(0f, openingEdgeLight(0f))
    }

    @Test
    fun highlightFollowsTheMovingEdgeWithoutLeavingPill() {
        val r = Rect(10f, 20f, 110f, 80f)
        assertEquals(60f, lensHighlightCenter(r, Float.NaN).x)
        assertEquals(36f, lensHighlightCenter(r, -3f).x)
        assertEquals(84f, lensHighlightCenter(r, 3f).x)
    }

    @Test
    fun contactRespectsOversizedTargetsAndKeyboardPresses() {
        val size = Size(100f, 100f)
        assertEquals(Offset(8f, 88f), glassContact(size, Offset(-40f, 120f)))
        assertEquals(Offset(38f, 50f), glassContact(size, Offset(38f, 50f)))
        assertEquals(Offset(50f, 35f), glassContact(size, Offset.Unspecified))
        assertEquals(Offset.Zero, glassContact(Size.Zero, Offset.Zero))
    }
}
