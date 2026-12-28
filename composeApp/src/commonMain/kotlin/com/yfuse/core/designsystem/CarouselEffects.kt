package com.yfuse.core.designsystem

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp

@Composable
fun rememberCarouselCaptionProgress(selected: Boolean): State<Float> {
    val cinema = cinemaMotion()
    val reduceMotion = LocalAccessibilityOptions.current.reduceMotion
    val visible = LocalRouteVisible.current && LocalMotionForeground.current
    val calm = calmMotion()
    // A restored, already selected card starts at rest, so returning from detail never replays it.
    val progress = remember { Animatable(if (selected) 1f else 0f) }
    LaunchedEffect(selected, reduceMotion, visible, cinema, calm) {
        when {
            reduceMotion || !visible || calm -> progress.snapTo(1f)
            !selected -> progress.animateTo(0f, Motion.tween(Motion.STANDARD))
            else ->
                progress.animateTo(
                    1f,
                    tween(if (cinema) CinemaMotion.HERO else Motion.CAROUSEL_CAPTION, easing = LinearEasing),
                )
        }
    }
    return progress.asState()
}

@Composable
fun Modifier.carouselCaptionEntry(
    progress: State<Float>,
    stage: Int,
): Modifier {
    val cinema = cinemaMotion()
    return graphicsLayer {
        translationY =
            (
                if (cinema) {
                    cinemaCaptionOffset(
                        progress.value,
                        stage,
                    )
                } else {
                    carouselCaptionOffset(progress.value, stage)
                }
            ).dp.toPx()
    }
}

@Composable
fun Modifier.carouselArtworkMotion(
    offset: () -> Float,
    reduceMotion: Boolean,
): Modifier {
    val still = reduceMotion || calmMotion() || !LocalRouteVisible.current || !LocalMotionForeground.current
    val options = LocalAccessibilityOptions.current
    val curve = options.glassCurve && !options.glassEconomy && !LocalMotionBudget.current.reduced
    val lens = remember(curve, still) { if (curve && !still) CarouselLensCache() else null }
    val cinema = cinemaMotion() && !still
    return graphicsLayer {
        val distance = if (still) 0f else offset().coerceIn(-1f, 1f)
        val visual =
            if (cinema) {
                cinemaArtworkVisual(distance)
            } else if (still) {
                carouselArtworkVisual(0f, true)
            } else {
                carouselArtworkVisual(distance, false)
            }
        // The caption and hit targets stay planar. The centered poster has no render effect.
        val bend = distance * (2f - kotlin.math.abs(distance))
        rotationY = if (curve) -bend * 8f else 0f
        renderEffect = lens?.get(size.width, size.height, bend)
        cameraDistance = 18f * density
        scaleX = visual.scale
        scaleY = visual.scale
        translationX = size.width * visual.translationFraction
    }
}

/** Observe presses without consuming the pager's drag or any child control's click. */
fun Modifier.carouselTouchPause(touched: MutableState<Boolean>): Modifier =
    pointerInput(touched) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            touched.value = true
            try {
                do {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                } while (event.changes.any { it.pressed })
            } finally {
                touched.value = false
            }
        }
    }

/** The page theme uses its target once; only background draw nodes observe this frame clock. */
@Composable
fun rememberCarouselPageColor(target: Color?): State<Color> {
    val cinema = cinemaMotion()
    val reduceMotion = LocalAccessibilityOptions.current.reduceMotion
    val visible = LocalRouteVisible.current
    val palette = rememberArtworkPagePalette(target)
    val targetColor = target ?: palette.background
    val previousOutput = remember { arrayOfNulls<State<Color>>(1) }
    val transition =
        remember(targetColor, palette, reduceMotion, visible) {
            // This is a retarget-time read, not a subscription that recomposes the host each frame.
            val start = Snapshot.withoutReadObservation { previousOutput[0]?.value ?: targetColor }
            val safe = artworkPageTransitionIsSafe(start, targetColor, palette.artworkPageForegrounds())
            PageColorTransition(start, targetColor, !reduceMotion && visible && start != targetColor && safe)
        }
    // Each retarget starts at the last displayed colour, even if its predecessor snapped before
    // its effect could run. Hidden/reduced/unsafe targets are correct on their very first draw.
    val output =
        remember(transition) {
            mutableStateOf(if (transition.animate) transition.start else transition.target)
        }
    LaunchedEffect(transition) {
        if (transition.animate) {
            animate(
                0f,
                1f,
                animationSpec = tween(if (cinema) CinemaMotion.COLOR else Motion.CAROUSEL_COLOR, easing = Motion.Curve),
            ) { value, _ ->
                output.value = interpolateArtworkPageColor(transition.start, transition.target, value)
            }
            output.value = transition.target
        }
    }
    SideEffect { previousOutput[0] = output }
    return output
}

private data class PageColorTransition(
    val start: Color,
    val target: Color,
    val animate: Boolean,
)
