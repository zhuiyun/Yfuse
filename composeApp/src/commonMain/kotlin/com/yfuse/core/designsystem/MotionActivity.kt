package com.yfuse.core.designsystem

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import kotlinx.coroutines.delay

internal val LocalMotionForeground = compositionLocalOf { true }

@Composable
internal fun decorationAllowed(): Boolean =
    LocalMotionForeground.current &&
        LocalRouteVisible.current &&
        !LocalRouteTransitionRunning.current &&
        !LocalAccessibilityOptions.current.reduceMotion &&
        !LocalMotionBudget.current.reduced &&
        !calmMotion()

enum class MotionAction { Poster, Back, Tab, Panel, Grid, Play, Seek, Focus }

@Composable
expect fun TrackMotion(
    action: MotionAction,
    active: Boolean,
)

@Composable
fun MotionPulse(
    action: MotionAction,
    event: Any?,
) {
    val last = remember(action) { arrayOf(event) }
    val running = remember(action) { mutableStateOf(false) }
    LaunchedEffect(action, event) {
        if (last[0] == event) return@LaunchedEffect
        last[0] = event
        running.value = true
        try {
            delay(360L)
        } finally {
            running.value = false
        }
    }
    TrackMotion(action, running.value)
}
