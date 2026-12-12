package com.yfuse.feature.home

import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals

class HomeRecommendationHeroTest {
    @Test
    fun caption_reserves_indicator_space_and_includes_each_threshold() {
        assertEquals(HeroCaptionLayout.Full, heroCaptionLayout(264.dp, 1f, hasIndicator = false))
        assertEquals(HeroCaptionLayout.Compact, heroCaptionLayout(264.dp, 1f, hasIndicator = true))
        assertEquals(HeroCaptionLayout.Full, heroCaptionLayout(284.dp, 1f, hasIndicator = true))
        assertEquals(HeroCaptionLayout.Compact, heroCaptionLayout(201.dp, 1f, hasIndicator = true))
        assertEquals(HeroCaptionLayout.Minimal, heroCaptionLayout(200.dp, 1f, hasIndicator = true))
    }

    @Test
    fun larger_text_reduces_caption_detail_with_the_same_available_height() {
        assertEquals(HeroCaptionLayout.Full, heroCaptionLayout(320.dp, 1f, hasIndicator = true))
        assertEquals(HeroCaptionLayout.Compact, heroCaptionLayout(320.dp, 1.5f, hasIndicator = true))
        assertEquals(HeroCaptionLayout.Minimal, heroCaptionLayout(320.dp, 2f, hasIndicator = true))
    }
}
