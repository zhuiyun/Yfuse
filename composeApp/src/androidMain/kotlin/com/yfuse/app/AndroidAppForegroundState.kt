package com.yfuse.app

import android.app.Activity
import com.yfuse.core.sync.playback.PlaybackSyncManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Collections
import java.util.IdentityHashMap

/**
 * Pure process-level foreground tracker keyed by started Activity instances.
 *
 * Watching only `MainActivity`'s lifecycle marked the whole app as backgrounded whenever
 * `PlayerActivity` covered `MainActivity`. Tracking started activities across the entire
 * `Application` keeps foreground true across intra-app Activity transitions and configuration
 * changes, flipping false only once the last started Activity stops without recreating.
 */
internal class AppForegroundActivityTracker {
    private val startedActivities: MutableSet<Any> = Collections.newSetFromMap(IdentityHashMap())
    var foreground: Boolean = false
        private set

    fun onActivityStarted(activity: Any): Boolean {
        startedActivities.add(activity)
        foreground = true
        return foreground
    }

    fun onActivityStopped(
        activity: Any,
        changingConfigurations: Boolean,
    ): Boolean {
        startedActivities.remove(activity)
        if (startedActivities.isEmpty() && !changingConfigurations) {
            foreground = false
        }
        return foreground
    }

    fun onActivityDestroyed(
        activity: Any,
        changingConfigurations: Boolean = false,
    ): Boolean {
        startedActivities.remove(activity)
        if (startedActivities.isEmpty() && !changingConfigurations) {
            foreground = false
        }
        return foreground
    }
}

internal object AndroidAppForegroundState {
    private val lock = Any()
    private val tracker = AppForegroundActivityTracker()
    private val mutableForeground = MutableStateFlow(false)
    val foreground: StateFlow<Boolean> = mutableForeground.asStateFlow()

    private var boundSession: ProductSession? = null
    private var boundSync: PlaybackSyncManager? = null

    fun bind(
        session: ProductSession,
        sync: PlaybackSyncManager,
    ) {
        val current =
            synchronized(lock) {
                boundSession = session
                boundSync = sync
                tracker.foreground
            }
        propagate(current, session, sync)
    }

    fun onActivityStarted(activity: Activity) {
        update { tracker.onActivityStarted(activity) }
    }

    fun onActivityStopped(activity: Activity) {
        update { tracker.onActivityStopped(activity, activity.isChangingConfigurations) }
    }

    fun onActivityDestroyed(activity: Activity) {
        update { tracker.onActivityDestroyed(activity, activity.isChangingConfigurations) }
    }

    private inline fun update(transition: () -> Boolean) {
        val (value, session, sync) =
            synchronized(lock) {
                val next = transition()
                mutableForeground.value = next
                Triple(next, boundSession, boundSync)
            }
        propagate(value, session, sync)
    }

    private fun propagate(
        value: Boolean,
        session: ProductSession?,
        sync: PlaybackSyncManager?,
    ) {
        session?.foreground?.value = value
        sync?.setAppForeground(value)
    }
}
