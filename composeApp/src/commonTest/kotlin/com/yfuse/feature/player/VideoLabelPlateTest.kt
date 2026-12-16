package com.yfuse.feature.player

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import com.yfuse.core.designsystem.DarkPalette
import com.yfuse.core.designsystem.GlassMaterialPreset
import com.yfuse.core.designsystem.PlayerTokens
import com.yfuse.core.designsystem.artworkPageContrastRatio
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class VideoLabelPlateTest {
    @Test
    fun playerPanelsAndLabelsShareTheCrystalTintWithoutFrameCapture() {
        val crystal = GlassMaterialPreset.Crystal.material(dark = true)
        assertEquals(crystal.forUnfilteredBackdrop(), PlayerVideoMaterial)
        assertEquals(crystal.preset.panelShape, PlayerPopupShape)
        val body = videoControlBody(opaque = false)
        assertTrue(body.alpha > crystal.opacity && body.alpha < 1f)
        assertEquals(crystal.tint(dark = true).copy(alpha = 1f), videoControlBody(opaque = true))
    }

    @Test
    fun playerPanelCopyRemainsReadableOverABrightScene() {
        for (opaque in listOf(false, true)) {
            val palette = PlayerVideoMaterial.contentPalette(DarkPalette, opaque)
            val bright = videoControlBody(opaque).compositeOver(Color.White)
            val surface = if (opaque) bright else Color.White.copy(alpha = 0.025f).compositeOver(bright)
            assertTrue(palette.isDark)
            for (ink in listOf(palette.text, palette.body, palette.sub, palette.sub2, palette.hint)) {
                assertTrue(artworkPageContrastRatio(ink, surface) >= 4.5f, "ink $ink on $surface")
            }
        }
    }

    @Test
    fun timeLabelsRemainReadableAcrossFrameChanges() {
        for (frame in listOf(Color.Black, Color.White, Color(0xFF777777), Color.Yellow)) {
            val plate = videoControlBody(opaque = false).compositeOver(frame)
            val ink = PlayerTokens.timeTextLandscape.compositeOver(plate)
            assertTrue(artworkPageContrastRatio(ink, plate) >= 4.5f, "time label on $frame")
        }
    }

    @Test
    fun opaquePlateDoesNotDependOnTheVideoFrame() {
        val plate = videoControlBody(opaque = true)
        assertEquals(plate, plate.compositeOver(Color.White))
        assertEquals(plate, plate.compositeOver(Color.Black))
    }
}
