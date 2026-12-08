package com.yfuse.core.designsystem

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class DialogMotionPolishTest {
    @Test
    fun shortPopoversKeepTheirAnchorUntilItWouldHideTheActions() {
        val requested = PaddingValues(start = 32.dp, top = 86.dp, end = 16.dp, bottom = 24.dp)
        for (direction in LayoutDirection.entries) {
            val landscape = popoverWindowPadding(requested, 320.dp, direction, 16.dp)
            assertEquals(requested, landscape)
            val split = popoverWindowPadding(requested, 180.dp, direction, 16.dp)
            assertEquals(28.dp, split.calculateTopPadding())
            assertEquals(32.dp, split.calculateStartPadding(direction))
            val keyboard = popoverWindowPadding(requested, 100.dp, direction, 16.dp)
            assertEquals(0.dp, keyboard.calculateTopPadding())
            assertEquals(0.dp, keyboard.calculateBottomPadding())
        }
    }

    @Test
    fun playerPopupScrollHandsOffToPullOnlyAtTheTopAndDismissesOnce() =
        runTest {
            var dismissals = 0
            val drag = DialogDragState(this, { true }, { dismissals++ }, 96f)
            val input = NestedScrollSource.UserInput
            assertEquals(Offset.Zero, drag.onPostScroll(Offset(0f, 50f), Offset.Zero, input))
            assertEquals(0f, drag.offset)
            assertEquals(Offset(0f, 30f), drag.onPostScroll(Offset.Zero, Offset(0f, 30f), input))
            assertEquals(0, dismissals)
            assertEquals(Offset(0f, -30f), drag.onPreScroll(Offset(0f, -30f), input))
            assertEquals(0f, drag.offset)

            drag.onPostScroll(Offset.Zero, Offset(0f, 150f), input)
            assertEquals(Velocity(0f, 1200f), drag.onPreFling(Velocity(0f, 1200f)))
            drag.onPreFling(Velocity(0f, 1200f))
            assertEquals(1, dismissals)
            assertTrue(drag.dismissedByDrag)
            drag.reset()
            advanceUntilIdle()
        }

    @Test
    fun capsule_expands_monotonically_in_portrait_landscape_and_tiny_panels() {
        for ((width, height) in listOf(320f to 540f, 561f to 201f, 1f to 1f)) {
            var previous = capsuleDialogBounds(width, height, 0f)
            assertEquals(0f, previous.width)
            assertEquals(0f, previous.height)
            for (step in 1..100) {
                val bounds = capsuleDialogBounds(width, height, step / 100f)
                assertTrue(bounds.width >= previous.width && bounds.height >= previous.height)
                assertTrue(bounds.left >= 0f && bounds.top >= 0f && bounds.right <= width && bounds.bottom <= height)
                previous = bounds
            }
            assertEquals(Rect(0f, 0f, width, height), previous)
        }
    }

    @Test
    fun poster_morph_preserves_both_endpoints_and_reverses_without_position_jump() {
        val source = Rect(-120f, 500f, 30f, 720f)
        val target = Rect(0f, 0f, 560f, 300f)
        assertEquals(source, posterDialogBounds(source, target, 0f))
        assertEquals(target, posterDialogBounds(source, target, 1f))
        for (step in 0..100) {
            val p = step / 100f
            val forward = posterDialogBounds(source, target, p)
            val reverse = posterDialogBounds(target, source, 1f - p)
            assertEquals(forward.left, reverse.left, 0.001f)
            assertEquals(forward.bottom, reverse.bottom, 0.001f)
            assertTrue(forward.width > 0f && forward.height > 0f)
        }
    }

    @Test
    fun early_dismissal_does_not_wait_for_a_full_exit() {
        assertEquals(1, overlayRemainingDurationMillis(280, 0f, 0f))
        assertEquals(28, overlayRemainingDurationMillis(280, 0.1f, 0f))
        assertEquals(280, overlayRemainingDurationMillis(280, 1f, 0f))
    }

    @Test
    fun drag_uses_distance_and_direction_and_rejects_accidental_flicks() {
        assertFalse(shouldDismissDialogDrag(2f, 2000f, 96f))
        assertFalse(shouldDismissDialogDrag(120f, -900f, 96f))
        assertFalse(shouldDismissDialogDrag(30f, 0f, 96f))
        assertTrue(shouldDismissDialogDrag(100f, 0f, 96f))
        assertTrue(shouldDismissDialogDrag(30f, 1000f, 96f))
    }

    @Test
    fun past_the_commit_point_the_panel_stretches_instead_of_hitting_a_wall() {
        assertEquals(50f, dialogDragResistance(50f, 96f))
        assertEquals(96f, dialogDragResistance(96f, 96f))
        val near = dialogDragResistance(150f, 96f)
        val far = dialogDragResistance(600f, 96f)
        assertTrue(near > 96f && near < 150f, "it keeps moving, but less than the finger")
        assertTrue(far > near && far < 96f * 3f, "it never reaches three thresholds")
        assertEquals(400f, dialogDragTravel(dialogDragResistance(400f, 96f), 96f), 0.5f)
    }

    @Test
    fun drag_dismisses_once_and_respects_disabled_dismissal() =
        runTest {
            var enabled = false
            var dismissals = 0
            val state = DialogDragState(this, { enabled }, { dismissals++ }, 96f)
            assertEquals(0f, state.move(150f))
            enabled = true
            state.move(150f)
            state.release(0f)
            state.release(0f)
            assertEquals(1, dismissals)
            assertTrue(state.dismissedByDrag)
            assertEquals(0f, state.move(50f))
            state.reset()
            advanceUntilIdle()
            assertEquals(0f, state.offset)
            assertFalse(state.dismissedByDrag)
        }
}
