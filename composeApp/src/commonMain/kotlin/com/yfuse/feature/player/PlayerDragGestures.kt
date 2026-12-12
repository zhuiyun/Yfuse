package com.yfuse.feature.player

import androidx.compose.foundation.gestures.awaitDragOrCancellation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.positionChange
import com.yfuse.core.designsystem.DragAxis
import kotlin.math.abs

/** Only the original DOWN matters: crossing the top later must not steal an app gesture. */
internal fun allowsPlayerDrag(
    originY: Float,
    systemTopPx: Float,
): Boolean = originY.isFinite() && systemTopPx.isFinite() && originY >= systemTopPx.coerceAtLeast(0f)

/**
 * The axis a drag across the picture keeps for its whole length: decided on its first move, which
 * [detectPlayerDragGestures] only reports once the finger is past touch slop, and never asked again.
 * Choosing afresh from the running totals on every move let a volume or brightness drag whose
 * thumb drifted sideways turn into a seek on release; the list rows and 跟手返回 lock the same way.
 */
internal fun lockedPlayerDragAxis(
    locked: DragAxis,
    totalX: Float,
    totalY: Float,
): DragAxis =
    when {
        locked != DragAxis.Undecided -> locked
        abs(totalX) > 1.2f * abs(totalY) -> DragAxis.Horizontal
        abs(totalY) > 1.2f * abs(totalX) -> DragAxis.Vertical
        else -> DragAxis.Undecided
    }

/**
 * Leave the complete top-origin stream untouched for Android's notification shade. Checking
 * detectDragGestures.onDragStart is too late: that position is already beyond touch slop.
 * No inset is applied to layout, no overlay is inserted, and buttons retain their own handlers.
 */
internal suspend fun PointerInputScope.detectPlayerDragGestures(
    canStart: (Offset) -> Boolean,
    onDragStart: (Offset) -> Unit,
    onDragEnd: () -> Unit,
    onDragCancel: () -> Unit,
    horizontalOnly: Boolean = false,
    onDrag: (PointerInputChange, Offset) -> Unit,
) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        if (!canStart(down.position)) return@awaitEachGesture
        var overSlop = Offset.Zero
        val start =
            awaitTouchSlopOrCancellation(down.id) { change, amount ->
                change.consume()
                overSlop = amount
            } ?: return@awaitEachGesture
        val travel = start.position - down.position
        val direction = lockedPlayerDragAxis(DragAxis.Undecided, travel.x, travel.y)
        if (horizontalOnly && direction != DragAxis.Horizontal) return@awaitEachGesture
        var released = false
        try {
            onDragStart(down.position)
            // A seek must include the distance used to recognise the drag, or
            // returning to DOWN leaves a residual seek in the opposite direction.
            // Keep the existing slop for volume, brightness and episode changes.
            onDrag(start, if (direction == DragAxis.Vertical) overSlop else travel)
            released = trackPlayerDrag(start) { change -> onDrag(change, change.positionChange()) }
        } finally {
            if (released) onDragEnd() else onDragCancel()
        }
    }
}

/** Forward movement carried by the UP event before either the rail or the picture commits. */
internal suspend fun AwaitPointerEventScope.trackPlayerDrag(
    start: PointerInputChange,
    onDrag: (PointerInputChange) -> Unit,
): Boolean {
    var pointer = start.id
    while (true) {
        val change = awaitDragOrCancellation(pointer) ?: return false
        if (change.id != pointer) return false
        if (!change.pressed) {
            if (change.position != change.previousPosition) onDrag(change)
            return true
        }
        onDrag(change)
        change.consume()
        pointer = change.id
    }
}
