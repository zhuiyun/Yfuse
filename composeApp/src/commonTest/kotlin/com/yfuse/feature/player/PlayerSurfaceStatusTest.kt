package com.yfuse.feature.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PlayerSurfaceStatusTest {
    @Test
    fun a_transition_lands_in_the_fitted_picture_only_when_its_size_is_known() {
        val sized = PlaybackState(videoHeight = 1_080, diagnostics = PlaybackDiagnostics(videoWidth = 1_920))
        assertEquals(1_920f / 1_080f, transitionAspectRatio(VideoScaleMode.Fit, sized))
        assertNull(transitionAspectRatio(VideoScaleMode.Fill, sized))
        assertNull(transitionAspectRatio(VideoScaleMode.Fit, PlaybackState()))
    }
}
