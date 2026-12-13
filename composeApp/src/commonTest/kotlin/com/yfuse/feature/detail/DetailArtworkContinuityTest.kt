package com.yfuse.feature.detail

import com.yfuse.core.designsystem.MediaSharedElementKey
import com.yfuse.core.designsystem.MotionTheme
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DetailArtworkContinuityTest {
    @Test
    fun onlyAValidPosterCanOptTheClassicLayoutIntoAnEarlyHero() {
        val tapped = MediaSharedElementKey("A", "film")
        assertTrue(retainDetailArtwork(MotionTheme.Classic, tapped, "A", "film"))
        assertFalse(retainDetailArtwork(MotionTheme.Classic, tapped, "B", "film"))
        assertFalse(retainDetailArtwork(MotionTheme.Classic, tapped, "A", "other"))
        assertFalse(retainDetailArtwork(MotionTheme.Classic, null, "A", "film"))
        assertFalse(retainDetailArtwork(MotionTheme.Calm, tapped, "A", "film"))
        assertTrue(retainDetailArtwork(MotionTheme.Cinema, null, "A", "film"))
    }
}
