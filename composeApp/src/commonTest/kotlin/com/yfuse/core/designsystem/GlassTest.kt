package com.yfuse.core.designsystem

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GlassTest {
    @Test
    fun popupInkIsMeasuredAgainstTheSameUndimmedSurfaceThatIsPainted() {
        for (page in listOf(LightPalette, DarkPalette)) {
            val glass = glassMaterialsFor(page.isDark).copy(scrim = 0f)
            val expected = glass.panelBody(page.isDark, false).compositeOver(page.background)
            assertEquals(expected, glass.perceivedSurface(page, false))
            val ink = glass.contentPalette(page).body
            assertTrue(artworkPageContrastRatio(ink, expected) >= GlassMaterial.MIN_TEXT_CONTRAST)
        }
    }

    @Test
    fun floating_controls_keep_their_ink_readable_over_extreme_artwork() {
        for (dark in listOf(false, true)) {
            val backdrop = if (dark) Color.White else Color.Black
            val ink = if (dark) DarkPalette.text else LightPalette.text
            val clear = glassControlFill(GlassSurfaceRole.Clear, dark, live = true, opaque = false)
            val regular = glassControlFill(GlassSurfaceRole.Regular, dark, live = true, opaque = false)
            assertTrue(clear.alpha < regular.alpha)
            for (role in GlassSurfaceRole.entries) {
                for (live in listOf(false, true)) {
                    val fill = glassControlFill(role, dark, live, opaque = false)
                    assertTrue(artworkPageContrastRatio(ink, fill.compositeOver(backdrop)) >= 4.5f)
                    assertEquals(1f, glassControlFill(role, dark, live, opaque = true).alpha)
                }
            }
        }
    }

    @Test
    fun opaque_composite_removes_transparency_without_discarding_semantic_colour() {
        val background = Color(0xFFF3F5F8)
        val accent = Color(0xFF3D64C9).copy(alpha = 0.72f)

        val resolved = opaqueComposite(accent, background)

        assertEquals(1f, resolved.alpha)
        assertNotEquals(background, resolved)
        assertNotEquals(Color.White, resolved)
    }

    @Test
    fun semantic_selection_borders_are_preserved() {
        val darkAccent = Color(0xFF244A9A)
        val error = Color(0xFFB4232E)

        assertEquals(darkAccent, resolveGlassMaterialBorder(darkAccent, LightPalette))
        assertEquals(error, resolveGlassMaterialBorder(error, DarkPalette))
    }

    @Test
    fun luminous_material_edge_keeps_its_requested_strength() {
        val subtleHighlight = Color.White.copy(alpha = 0.16f)

        assertEquals(subtleHighlight, resolveGlassMaterialBorder(subtleHighlight, LightPalette))
        assertEquals(DarkPalette.border, resolveGlassMaterialBorder(DarkPalette.border, DarkPalette))
    }

    @Test
    fun absent_material_border_stays_absent() {
        assertNull(resolveGlassMaterialBorder(null, LightPalette))
        assertNull(resolveGlassMaterialBorder(null, DarkPalette))
    }

    @Test
    fun frosted_material_has_diffused_light_and_depth_in_both_themes() {
        listOf(LightPalette.card2 to LightPalette, DarkPalette.card2 to DarkPalette).forEach { (fill, palette) ->
            val tones = resolveFrostedMaterialTones(fill, palette)

            assertNotEquals(tones.top, tones.body)
            assertNotEquals(tones.bottom, tones.body)
            assertTrue(tones.top.alpha > tones.body.alpha)
            assertTrue(tones.body.alpha >= fill.alpha)
        }
    }

    @Test
    fun stronger_frosted_surfaces_have_more_body_than_quiet_ones() {
        val quiet = resolveFrostedMaterialTones(LightPalette.card2, LightPalette, density = 0.88f)
        val strong = resolveFrostedMaterialTones(LightPalette.card2, LightPalette, density = 1.10f)

        assertTrue(strong.body.alpha > quiet.body.alpha)
        assertNotEquals(strong.body, quiet.body)
    }

    @Test
    fun transparent_controls_stay_transparent_in_frosted_mode() {
        val tones = resolveFrostedMaterialTones(Color.Transparent, LightPalette)

        assertEquals(0f, tones.top.alpha)
        assertEquals(0f, tones.body.alpha)
        assertEquals(0f, tones.bottom.alpha)
    }

    @Test
    fun light_frosted_cards_do_not_become_opaque_white_plates() {
        val tones = resolveFrostedMaterialTones(LightPalette.card2, LightPalette)

        assertTrue(tones.body.alpha < 0.60f)
        assertNotEquals(Color.White, tones.body)
    }
}
