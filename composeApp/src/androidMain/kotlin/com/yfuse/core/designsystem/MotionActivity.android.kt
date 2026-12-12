package com.yfuse.core.designsystem

import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.metrics.performance.PerformanceMetricsState
import java.util.WeakHashMap

// Main thread only. Outgoing and incoming pages can own the same state simultaneously.
private val windows = WeakHashMap<View, MutableMap<MotionAction, Int>>()

@Composable
actual fun TrackMotion(
    action: MotionAction,
    active: Boolean,
) {
    if (!active) return
    val window = LocalView.current.rootView
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(window, lifecycle, action) {
        val holder = PerformanceMetricsState.getHolderForHierarchy(window)
        val key = "motion_" + action.name.lowercase()
        var owned = false

        fun update(show: Boolean) {
            if (show == owned) return
            owned = show
            val owners = windows.getOrPut(window) { mutableMapOf() }
            val count = owners[action] ?: 0
            when {
                show -> {
                    owners[action] = count + 1
                    if (count == 0) holder.state?.putState(key, "active")
                }
                count > 1 -> owners[action] = count - 1
                else -> {
                    owners.remove(action)
                    holder.state?.removeState(key)
                    if (owners.isEmpty()) windows.remove(window)
                }
            }
        }
        val observer =
            LifecycleEventObserver {
                    _,
                    _,
                ->
                update(lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
            }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            update(false)
        }
    }
}
