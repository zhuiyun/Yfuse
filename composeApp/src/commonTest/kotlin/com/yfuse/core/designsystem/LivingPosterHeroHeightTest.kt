package com.yfuse.core.designsystem

import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LivingPosterHeroHeightTest {
    @Test
    fun upright_phones_and_tablets_leave_room_for_the_first_shelf() {
        assertEquals(384f, livingPosterHeroHeight(640.dp, wideLayout = false).value, 0.01f)
        assertEquals(384f, livingPosterHeroHeight(560.dp, wideLayout = false).value, 0.01f)
        assertEquals(488f, livingPosterHeroHeight(915.dp, wideLayout = false).value, 0.01f)
        assertEquals(464f, livingPosterHeroHeight(800.dp, wideLayout = true).value, 0.01f)
        assertEquals(640f, livingPosterHeroHeight(1_500.dp, wideLayout = true).value, 0.01f)
    }

    @Test
    fun a_phone_on_its_side_gets_a_reel_shorter_than_its_screen() {
        // 915 × 412 and 780 × 360 are common phones held sideways; the floor used to make both 480dp.
        assertEquals(313.12f, livingPosterHeroHeight(412.dp, wideLayout = true).value, 0.01f)
        assertEquals(273.6f, livingPosterHeroHeight(360.dp, wideLayout = true).value, 0.01f)
        // A short window in portrait, such as split screen, follows the same rule.
        assertEquals(342f, livingPosterHeroHeight(450.dp, wideLayout = false).value, 0.01f)
    }

    @Test
    fun only_multiple_posters_reserve_the_indicator_touch_row() {
        val many = livingPosterHeroHeight(720.dp, wideLayout = false, hasIndicator = true)
        val single = livingPosterHeroHeight(720.dp, wideLayout = false, hasIndicator = false)
        val manyPadding = LivingPosterDefaults.captionBottom(hasIndicator = true)
        val singlePadding = LivingPosterDefaults.captionBottom(hasIndicator = false)
        assertEquals(14.dp, singlePadding)
        assertEquals(HeroPageIndicatorDefaults.compactHeight + 6.dp, manyPadding)
        assertEquals(MinTouchTarget + 6.dp, LivingPosterDefaults.captionBottom(true, expandedTouch = true))
        assertEquals(singlePadding, LivingPosterDefaults.captionBottom(false, expandedTouch = true))
        assertEquals(many - manyPadding, single - singlePadding)
    }

    @Test
    fun the_reel_never_outgrows_the_viewport_and_short_ones_keep_a_margin() {
        for (height in 240..1_600) {
            for (wide in listOf(false, true)) {
                val viewport = height.dp
                val hero = livingPosterHeroHeight(viewport, wideLayout = wide)
                assertTrue(hero <= viewport, "$height dp, wide = $wide: $hero")
                assertTrue(viewport - hero >= viewport * 0.2f - 0.01.dp, "$height dp, wide = $wide: $hero")
            }
        }
    }
}
