package com.yfuse.feature.detail

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import com.yfuse.core.designsystem.resolveArtworkPagePalette
import kotlin.test.Test
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class DetailStateColorsTest {
    @Test
    fun captionStaysReadableOverExtremePosters() {
        val brightest = detailCaptionShade.compositeOver(Color.White)
        for (poster in listOf(Color.White, Color.Black, Color.Red, Color.Yellow, Color.Gray, Color.Blue)) {
            val caption = detailCaptionShade.compositeOver(poster)
            val title = detailTitleColor(poster, brightest)
            assertTrue(maxOf(title.red, title.green, title.blue) - minOf(title.red, title.green, title.blue) > 0.1f)
            assertTrue(detailContrastRatio(title, caption) >= 4.5f)
            assertTrue(detailContrastRatio(Color.White, caption) >= 7f)
        }
    }

    @Test
    fun playColorFollowsWarmAndCoolArtworkOnTheSameDetailSurface() {
        val surface = Color(0xFF141824)
        val warm = harmonizeDetailPlayButtonColor(Color(0xFFE88742), surface, darkTheme = true)
        val cool = harmonizeDetailPlayButtonColor(Color(0xFF4288E8), surface, darkTheme = true)
        assertTrue(warm.red > warm.blue)
        assertTrue(cool.blue > cool.red)
        for (fill in listOf(warm, cool)) {
            assertTrue(detailContrastRatio(primaryActionContentColor(fill), fill) >= 4.5f)
        }
    }

    @Test
    fun media_info_text_uses_the_painted_card_colour_for_every_poster() {
        val observed = listOf(Color(0xFF584F41), Color(0xFF79654A), Color(0xFFB3AB9E))
        val greys = (0..255 step 5).map { Color(it, it, it) }
        for (background in observed + greys) {
            val card = mediaInfoCardPalette(resolveArtworkPagePalette(background))
            for (ink in listOf(card.text, card.sub, card.sub2, card.body)) {
                assertTrue(detailContrastRatio(ink, card.background) >= 4.5f)
            }
        }
    }

    @Test
    fun low_contrast_dynamic_accent_is_darkened_for_light_detail_background() {
        val background = Color(0xFF9E98B2)
        val accent = Color(0xFF9B9167)

        val colors = detailStateColors(accent, background, dark = false)

        assertTrue(detailContrastRatio(colors.onPage, background) >= 4.5f)
        assertTrue(detailContrastRatio(colors.foreground, colors.surface.copy(alpha = 1f)) >= 3.0f)
        assertNotEquals(accent.copy(alpha = 1f), colors.onPage)
    }

    @Test
    fun dark_detail_background_keeps_state_text_readable() {
        val background = Color(0xFF171923)
        val accent = Color(0xFF736B58)

        val colors = detailStateColors(accent, background, dark = true)

        assertTrue(detailContrastRatio(colors.onPage, background) >= 4.5f)
        assertTrue(detailContrastRatio(colors.mutedOnPage, background) >= 3.4f)
    }

    @Test
    fun terracotta_artwork_keeps_a_coloured_play_button_with_readable_text() {
        for (background in listOf(Color(0xFFC3735A), Color(0xFFCA8065))) {
            val button = harmonizeDetailPlayButtonColor(Color(0xFF87381D), background, darkTheme = false)
            assertTrue(button.luminance() < background.luminance())
            assertTrue(detailContrastRatio(button, background) >= 3f)
            assertTrue(button.red > button.blue)
            assertTrue(detailContrastRatio(primaryActionContentColor(button), button) >= 4.5f)
        }
    }

    @Test
    fun harmonized_play_button_keeps_contrast_and_tempers_garish_saturation() {
        val lightBg = Color(0xFFD8D0C5)
        val neonAccent = Color(0xFFFF00AA)
        val lightButton = harmonizeDetailPlayButtonColor(neonAccent, lightBg, darkTheme = false)
        assertTrue(detailContrastRatio(lightButton, lightBg) >= 3.0f)

        val darkBg = Color(0xFF141824)
        val darkAccent = Color(0xFF1D2230)
        val darkButton = harmonizeDetailPlayButtonColor(darkAccent, darkBg, darkTheme = true)
        assertTrue(detailContrastRatio(darkButton, darkBg) >= 3.0f)
    }
}
