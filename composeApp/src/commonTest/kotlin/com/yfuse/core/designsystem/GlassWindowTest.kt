package com.yfuse.core.designsystem

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GlassWindowTest {
    @Test
    fun neutralGlassAndReadableFallback() {
        for (preset in GlassMaterialPreset.entries) {
            val dark = preset.material(true)
            val tint = dark.tint(true)
            assertEquals(tint.red, tint.green)
            assertEquals(tint.green, tint.blue)
            assertEquals(1f, dark.panelBody(true, true).alpha)
            val video = dark.forUnfilteredBackdrop()
            val surface = Color.White.copy(alpha = 0.055f).compositeOver(video.tint(true).compositeOver(Color.White))
            val ink = video.contentPalette(DarkPalette)
            for (color in listOf(ink.text, ink.body, ink.sub, ink.hint)) {
                assertTrue(artworkPageContrastRatio(color, surface) >= 4.5f)
            }
        }
    }

    @Test
    fun controlsDoNotOverrideAccessibility() {
        assertTrue(AccessibilityOptions(increaseContrast = true, glassEconomy = true).opaqueGlass)
        assertTrue(AccessibilityOptions(reduceTransparency = true, glassRefraction = true).opaqueGlass)
    }
}
