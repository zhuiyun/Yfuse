package com.yfuse.feature.servers

import com.yfuse.core.designsystem.DarkPalette
import com.yfuse.core.designsystem.GlassMaterialPreset
import com.yfuse.core.designsystem.LightPalette
import com.yfuse.core.designsystem.artworkPageContrastRatio
import com.yfuse.core.designsystem.resolveAccentColors
import kotlin.test.Test
import kotlin.test.assertTrue

class ServerFormOutlineTest {
    @Test
    fun server_form_outlines_contrast_with_the_resolved_dialog_surface() {
        for (theme in listOf(LightPalette, DarkPalette)) {
            val material = GlassMaterialPreset.Default.material(theme.isDark)
            for (opaque in listOf(false, true)) {
                val dialog = material.contentPalette(theme, opaque)
                val surface = dialog.background
                val accent = resolveAccentColors(theme.text, dialog.isDark, surface).accent
                val normal = serverFormOutlineColor(dialog, accent, emphasized = false, highContrast = false)
                val strong = serverFormOutlineColor(dialog, accent, emphasized = false, highContrast = true)
                // Exercise the fallback when an artwork tint matches the dialog exactly.
                val focused = serverFormOutlineColor(dialog, surface, emphasized = true, highContrast = false)
                assertTrue(artworkPageContrastRatio(normal, surface) >= 3.2f)
                assertTrue(artworkPageContrastRatio(strong, surface) >= 4.5f)
                assertTrue(artworkPageContrastRatio(focused, surface) >= 4.5f)
            }
        }
    }
}
