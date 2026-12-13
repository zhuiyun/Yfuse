package com.yfuse.feature
import androidx.compose.ui.unit.dp
import com.yfuse.feature.library.posterMinimumWidth
import com.yfuse.feature.player.fittedPanelWidth
import com.yfuse.feature.profile.settingsIndexWidth
import com.yfuse.feature.servers.serverPageInset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AdaptiveSurfaceTest {
    @Test
    fun posterDensityOnlyYieldsToVisibleText() {
        assertEquals(96.dp, posterMinimumWidth(2f, false))
        assertEquals(96.dp, posterMinimumWidth(0.85f, true))
        assertEquals(144.dp, posterMinimumWidth(2f, true))
        assertEquals(150.dp.value, posterMinimumWidth(1.2f, true, 125.dp).value, 0.001f)
    }

    @Test
    fun settingsAndServerRowsRemainReadableOnWideDisplays() {
        assertTrue(settingsIndexWidth(900.dp, 1.5f) > settingsIndexWidth(900.dp, 1f))
        assertTrue(settingsIndexWidth(700.dp, 2f) < 310.dp)
        assertEquals(16.dp, serverPageInset(360.dp, false, 16.dp))
        assertEquals(420.dp, serverPageInset(1600.dp, true, 16.dp))
        assertEquals(210.dp, serverPageInset(1600.dp, false, 16.dp))
    }

    @Test
    fun playerLeavesAnExitStripWithoutExceedingSplitWindow() {
        assertEquals(288.dp, fittedPanelWidth(320.dp, 600.dp, 340.dp, 1f))
        assertEquals(250.dp, fittedPanelWidth(250.dp, 600.dp, 340.dp, 2f))
        assertEquals(340.dp, fittedPanelWidth(800.dp, 360.dp, 340.dp, 1f))
        assertEquals(373.dp, fittedPanelWidth(900.dp, 600.dp, 340.dp, 1.5f))
    }
}
