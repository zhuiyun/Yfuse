package com.yfuse.feature.library

import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals

class LibraryHeroUiContractTest {
    @Test
    fun library_hero_matches_the_compact_play_first_contract() {
        for (wide in listOf(false, true)) {
            for (hasIndicator in listOf(false, true)) {
                for (height in listOf(360.dp, 640.dp, 915.dp, 1_500.dp)) {
                    assertEquals(
                        com.yfuse.core.designsystem
                            .livingPosterHeroHeight(height, wide, hasIndicator),
                        libraryHeroHeight(height, wide, hasIndicator),
                    )
                }
            }
        }
        assertEquals("播放影片", libraryHeroPresentation.playActionLabel)
    }
}
