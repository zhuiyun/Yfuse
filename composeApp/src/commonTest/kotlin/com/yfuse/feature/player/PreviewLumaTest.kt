package com.yfuse.feature.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PreviewLumaTest {
    @Test fun blackWhiteAndDarkScenes() {
        assertEquals(0, previewPeakLuma(1, 1) { _, _ -> 0xff000000.toInt() })
        assertEquals(255, previewPeakLuma(120, 68) { _, _ -> -1 })
        assertTrue(previewPeakLuma(12, 6) { x, y -> if (x == 11 && y == 5) 0x101010 else 0 } > 4)
    }
}
