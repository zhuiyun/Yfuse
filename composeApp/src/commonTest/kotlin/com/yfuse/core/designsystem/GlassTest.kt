package com.yfuse.core.designsystem

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GlassTest {
    @Test
    fun crystal_is_clearer_and_more_refractive_but_small_controls_limit_the_bend() {
        val crystal = GlassMaterialPreset.Crystal.material(false)
        val frost = GlassMaterialPreset.Frosted.material(false)
        assertTrue(crystal.blur < frost.blur)
        assertTrue(crystal.rim > frost.rim)
        assertTrue(crystal.opacity < frost.opacity)
        assertTrue(crystal.saturation > frost.saturation && frost.saturation > 1f)
        assertTrue(crystal.scaledBlur(18.dp) < frost.scaledBlur(18.dp))
        assertEquals(2.6f.dp, crystal.scaledRefraction(0.2f, 0.3f, 6.dp)?.strength)
        assertEquals(2.dp, frost.scaledRefraction(0.2f, 0.3f, 6.dp)?.strength)
    }

    @Test
    fun crystal_keeps_light_ink_in_daylight_and_without_a_shader() {
        for (page in listOf(LightPalette, DarkPalette)) {
            val live = GlassMaterialPreset.Crystal.material(page.isDark).copy(scrim = 0f)
            val fallback = live.forUnfilteredBackdrop()
            assertTrue(fallback.opacity > live.opacity)
            assertEquals(1f, fallback.backdropLimit)
            assertEquals(fallback, fallback.forUnfilteredBackdrop())
            for (material in listOf(live, fallback)) {
                val opaque = material.panelBody(page.isDark, true)
                assertEquals(Color(0xFF171717), opaque)
                assertTrue(material.contentPalette(page, opaque = true).isDark)
                val ink = material.contentPalette(page)
                assertTrue(ink.isDark)
                val peak = material.backdropLimit
                for (backing in listOf(Color.Black, Color(peak, peak, peak))) {
                    val fill = material.panelBody(page.isDark, false).compositeOver(backing)
                    val highlight = Color.White.copy(alpha = if (page.isDark) 0.055f else 0.09f).compositeOver(fill)
                    for (color in listOf(ink.text, ink.body, ink.sub, ink.sub2, ink.hint, ink.error)) {
                        assertTrue(artworkPageContrastRatio(color, highlight) >= GlassMaterial.MIN_TEXT_CONTRAST)
                    }
                }
            }
        }
    }

    @Test
    fun frosted_panels_follow_the_theme_with_or_without_live_blur() {
        for (page in listOf(LightPalette, DarkPalette)) {
            val material = GlassMaterialPreset.Frosted.material(page.isDark)
            assertEquals(material, material.forUnfilteredBackdrop())
            assertEquals(page.isDark, material.contentPalette(page).isDark)
            assertEquals(page.isDark, material.contentPalette(page, opaque = true).isDark)
            assertEquals(1f, material.panelBody(page.isDark, opaque = true).alpha)
        }
    }

    @Test
    fun popupInkIsMeasuredAgainstTheSameUndimmedSurfaceThatIsPainted() {
        for (page in listOf(LightPalette, DarkPalette)) {
            val glass = GlassMaterialPreset.Frosted.material(page.isDark).copy(scrim = 0f)
            val expected = glass.panelBody(page.isDark, false).compositeOver(page.background)
            assertEquals(expected, glass.perceivedSurface(page, false))
            val ink = glass.contentPalette(page).body
            assertTrue(artworkPageContrastRatio(ink, expected) >= GlassMaterial.MIN_TEXT_CONTRAST)
        }
    }

    @Test
    fun floating_controls_keep_their_ink_readable_over_extreme_artwork() {
        for (preset in GlassMaterialPreset.entries) {
            for (dark in listOf(false, true)) {
                val material = preset.material(dark)
                assertControlContrast(material, dark, live = true)
                assertControlContrast(material.forUnfilteredBackdrop(), dark, live = false)
                assertControlContrast(material.forUnfilteredBackdrop(), dark, live = true)
            }
        }
    }

    private fun assertControlContrast(
        material: GlassMaterial,
        dark: Boolean,
        live: Boolean,
    ) {
        val limit = if (dark) material.backdropLimit else 0f
        val backdrop = Color(limit, limit, limit)
        val ink = if (dark) DarkPalette.text else LightPalette.text
        if (live) {
            val clear = glassControlFill(material, GlassSurfaceRole.Clear, dark, live, opaque = false)
            val regular = glassControlFill(material, GlassSurfaceRole.Regular, dark, live, opaque = false)
            assertTrue(clear.alpha < regular.alpha)
        }
        for (role in GlassSurfaceRole.entries) {
            val fill = glassControlFill(material, role, dark, live, opaque = false)
            assertTrue(artworkPageContrastRatio(ink, fill.compositeOver(backdrop)) >= 4.5f, "$material / $role")
            assertEquals(1f, glassControlFill(material, role, dark, live, opaque = true).alpha)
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
