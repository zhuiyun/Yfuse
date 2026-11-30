package com.yfuse.feature.player

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import com.yfuse.core.designsystem.PlayerTokens
import com.yfuse.core.designsystem.artworkPageContrastRatio
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class VideoLabelPlateTest {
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
