package com.yfuse.feature.library

import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.livingPosterHeroHeight
import kotlin.test.Test
import kotlin.test.assertEquals

class LibraryHeroUiContractTest {
    @Test
    fun libraryHeroGrowsWithinTheViewport() {
        for (wide in listOf(false, true)) {
            for (hasIndicator in listOf(false, true)) {
                for (height in listOf(360.dp, 640.dp, 915.dp, 1_500.dp)) {
                    assertEquals(
                        livingPosterHeroHeight(height, wide, hasIndicator) + (height * 0.06f).coerceAtMost(48.dp),
                        libraryHeroHeight(height, wide, hasIndicator),
                    )
                }
            }
        }
        assertEquals("播放影片", libraryHeroPresentation.playActionLabel)
    }
}
