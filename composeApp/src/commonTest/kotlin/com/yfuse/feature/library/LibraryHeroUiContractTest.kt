package com.yfuse.feature.library

import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals

class LibraryHeroUiContractTest {
    @Test
    fun libraryHeroGrowsWithinTheViewport() {
        for (height in listOf(360.dp, 640.dp, 915.dp, 1_500.dp)) {
            assertEquals(height * 0.75f, libraryHeroHeight(height))
        }
        assertEquals("播放影片", libraryHeroPresentation.playActionLabel)
    }
}
