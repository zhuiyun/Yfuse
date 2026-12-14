package com.yfuse.feature.library

import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals

class LibraryHeroUiContractTest {
    @Test
    fun libraryHeroGrowsWithinTheViewport() {
        assertEquals(360.dp * 0.68f, libraryHeroHeight(360.dp))
        for (height in listOf(500.dp, 640.dp, 915.dp, 1_500.dp)) {
            assertEquals(height * 0.60f, libraryHeroHeight(height))
        }
        kotlin.test.assertTrue(kotlin.math.abs(libraryHeroHeight(499.dp).value - libraryHeroHeight(500.dp).value) < 1f)
        assertEquals("播放影片", libraryHeroPresentation.playActionLabel)
    }
}
