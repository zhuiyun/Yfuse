package com.yfuse.feature.player
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PreviewPlacementTest {
    @Test fun tracksEveryPositionWhileKeepingTheCardWithinTheRail() {
        for (width in listOf(0, 1, 89, 160, 171, 320, 780, 2048)) {
            for (card in listOf(160, 484)) {
                for (index in 0..1000) {
                    val fraction = index / 1000f
                    val at = previewPlacement(width, card, fraction, 6)
                    assertTrue(at.left >= 0 && at.left + minOf(width, card) <= width)
                    assertEquals(width * fraction, at.left + at.tip, 0.001f)
                }
            }
        }
    }

    @Test fun invalidAndOverflowTargetsStayVisible() {
        assertEquals(PreviewPlacement(6, -6f), previewPlacement(320, 160, Float.NaN, 6))
        assertEquals(PreviewPlacement(154, 166f), previewPlacement(320, 160, 2f, 6))
    }
}
