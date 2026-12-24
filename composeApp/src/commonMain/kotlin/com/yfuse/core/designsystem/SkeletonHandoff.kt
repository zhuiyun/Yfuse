package com.yfuse.core.designsystem

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Twelve delayed rows plus the final 340 ms reveal fill one second. Independent of the poster lift. */
internal const val HANDOFF_ROW_MS = 55
private const val HANDOFF_MAX_INDEX = 12
private const val HANDOFF_ROW_REVEAL_MS = 340
private const val HANDOFF_REVEAL_MS = HANDOFF_MAX_INDEX * HANDOFF_ROW_MS + HANDOFF_ROW_REVEAL_MS

internal class SkeletonArrival(
    val progress: Animatable<Float, androidx.compose.animation.core.AnimationVector1D>,
) {
    private val order = mutableMapOf<Any, Int>()

    // All rows beyond the stagger window share the same timing. Don't retain an entire feed.
    fun index(key: Any): Int =
        order[key] ?: if (order.size >= HANDOFF_MAX_INDEX) HANDOFF_MAX_INDEX else order.size.also { order[key] = it }
}

internal val LocalSkeletonArrival = staticCompositionLocalOf<SkeletonArrival?> { null }

internal fun skeletonRowProgress(
    progress: Float,
    index: Int,
): Float {
    val delay = index.coerceIn(0, HANDOFF_MAX_INDEX) * HANDOFF_ROW_MS
    return Motion.Curve.transform(((progress * HANDOFF_REVEAL_MS - delay) / HANDOFF_ROW_REVEAL_MS).coerceIn(0f, 1f))
}

/** Shared settling clock for the first visible rows after a load. */
@Composable
internal fun SkeletonArrivalScope(
    loading: Boolean,
    content: @Composable () -> Unit,
) {
    // 静息 drops the row-by-row arrival: the skeleton's own fade out is enough.
    val moving =
        LocalRouteVisible.current &&
            LocalMotionForeground.current &&
            !LocalRouteTransitionRunning.current &&
            !LocalAccessibilityOptions.current.reduceMotion &&
            !calmMotion()
    val previous = remember { booleanArrayOf(loading) }
    val arrival =
        remember(loading, moving) {
            SkeletonArrival(Animatable(if (previous[0] && !loading && moving) 0f else 1f))
        }
    SideEffect { previous[0] = loading }
    LaunchedEffect(arrival) {
        if (arrival.progress.value < 1f) arrival.progress.animateTo(1f, tween(HANDOFF_REVEAL_MS, easing = LinearEasing))
    }
    CompositionLocalProvider(LocalSkeletonArrival provides arrival, content = content)
}

/**
 * One live content tree. Only the cheap outgoing skeleton survives the finite dissolve.
 *
 * The skeleton is earned, not shown on the first frame: a load that lands within
 * [Motion.BUSY_SHOW_AFTER] — a cache hit — goes straight to its content with no skeleton and no
 * staggered arrival, and one that does show a skeleton keeps it for [Motion.BUSY_MIN_VISIBLE]
 * rather than blinking it.
 */
@Composable
internal fun SkeletonHandoff(
    loading: Boolean,
    modifier: Modifier = Modifier,
    skeleton: @Composable BoxScope.() -> Unit,
    content: @Composable BoxScope.() -> Unit,
) {
    val reduce =
        LocalAccessibilityOptions.current.reduceMotion || !LocalRouteVisible.current || !LocalMotionForeground.current
    val showSkeleton = rememberDelayedBusy(loading)
    // The arrival only follows a skeleton that was actually seen.
    SkeletonArrivalScope(showSkeleton) {
        Box(modifier) {
            AnimatedVisibility(
                visible = showSkeleton,
                enter = fadeIn(Motion.tween(if (reduce) 0 else Motion.QUICK)),
                exit = fadeOut(Motion.tween(if (reduce) 0 else Motion.STANDARD)),
                // One leaf a screen reader can land on and that speaks when it appears. The label
                // used to sit on the container while this layer cleared everything under it.
                modifier =
                    Modifier.matchParentSize().clearAndSetSemantics {
                        contentDescription = "正在加载"
                        progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate
                        liveRegion = LiveRegionMode.Polite
                    },
            ) { Box { skeleton() } }
            if (!loading && !showSkeleton) content()
        }
    }
}

@Composable
internal fun Modifier.skeletonArrival(key: Any): Modifier {
    val arrival = LocalSkeletonArrival.current ?: return this
    val index =
        remember(arrival, key) { if (arrival.progress.value >= 1f) null else arrival.index(key) }
            ?: return this
    return graphicsLayer {
        val amount = skeletonRowProgress(arrival.progress.value, index)
        // The outgoing skeleton already dissolves. Never hide a ready, interactive row.
        translationY = 4.dp.toPx() * (1f - amount)
    }
}

/** Used only while real local/connection data is pending; no artificial loading delay. */
@Composable
internal fun PageLoadingSkeleton(
    modifier: Modifier = Modifier,
    rows: Int = 4,
    /** Lists that already pad their content pass 0.dp so the placeholder lines up with the real rows. */
    horizontalPadding: Dp = 18.dp,
) {
    Column(
        modifier.fillMaxWidth().padding(horizontal = horizontalPadding, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        SkeletonBlock(Modifier.width(120.dp).height(24.dp))
        repeat(rows.coerceIn(1, 4)) { index ->
            SkeletonBlock(Modifier.fillMaxWidth().height(76.dp), phaseMs = index * HANDOFF_ROW_MS)
        }
    }
}
