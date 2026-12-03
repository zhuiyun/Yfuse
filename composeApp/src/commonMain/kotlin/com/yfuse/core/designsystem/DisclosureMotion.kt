package com.yfuse.core.designsystem

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.constrainHeight
import kotlin.math.roundToInt

/** One reversible clock drives the body height and its disclosure arrow. */
@Composable
internal fun rememberDisclosureProgress(expanded: Boolean): State<Float> {
    val moving = LocalRouteVisible.current && !LocalAccessibilityOptions.current.reduceMotion
    val target = if (expanded) 1f else 0f
    // Policy changes discard an unfinished animation, including when returning to the page.
    val progress = remember(moving) { Animatable(target) }
    LaunchedEffect(expanded, moving) {
        if (moving) {
            val remaining = kotlin.math.abs(target - progress.value).coerceIn(0.15f, 1f)
            val durationMs = (Motion.DISCLOSURE * remaining).roundToInt().coerceAtLeast(40)
            progress.animateTo(target, Motion.tween(durationMs))
        } else {
            progress.snapTo(target)
        }
    }
    return progress.asState()
}

/** Keeps only one body, removes it after collapse, and reads motion during layout. */
@Composable
internal fun DisclosureContent(
    expanded: Boolean,
    progress: State<Float>,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val keepContent by remember(expanded, progress) { derivedStateOf { expanded || progress.value > 0f } }
    if (keepContent) {
        Column(
            modifier
                .fillMaxWidth()
                .clipToBounds()
                .layout { measurable, constraints ->
                    val placeable = measurable.measure(constraints.copy(minHeight = 0))
                    val height = (placeable.height * progress.value.coerceIn(0f, 1f)).roundToInt()
                    layout(placeable.width, constraints.constrainHeight(height)) {
                        placeable.placeRelative(0, 0)
                    }
                },
            content = content,
        )
    }
}

/**
 * Turns a disclosure arrow with its body, on the same clock.
 *
 * Four expanders each spun their chevron their own way — a tween, two different springs, and
 * one that did not move at all. Put this on the arrow and drive both from
 * [rememberDisclosureProgress]; [degrees] is 90 for a chevron pointing right, 180 for one that
 * flips from down to up.
 */
fun Modifier.disclosureRotation(
    progress: State<Float>,
    degrees: Float = 90f,
): Modifier = graphicsLayer { rotationZ = degrees * progress.value }
