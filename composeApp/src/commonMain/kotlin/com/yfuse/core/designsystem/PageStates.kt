package com.yfuse.core.designsystem

import androidx.compose.animation.core.withInfiniteAnimationFrameMillis
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.first
import kotlin.math.PI
import kotlin.math.cos
import com.yfuse.core.designsystem.ThemeIcon as Icon
import com.yfuse.core.designsystem.ThemeText as Text

/** A constrained landscape pane can scroll to the action. Lazy parents own unbounded scrolling. */
@Composable
private fun PageStateBody(
    modifier: Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val compact = maxWidth < 340.dp || maxHeight < 260.dp * LocalDensity.current.fontScale
        val scrolling = if (constraints.hasBoundedHeight) Modifier.verticalScroll(rememberScrollState()) else Modifier
        Column(
            scrolling.padding(if (compact) Dimens.space.md else Dimens.space.xxl),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(if (compact) Dimens.space.sm else Dimens.space.md),
            content = content,
        )
    }
}

@Composable
fun ErrorState(
    message: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    retryLabel: String = "重试",
    /** Off when the caller already hands the page over (a search or calendar state swap). */
    animateEntrance: Boolean = false,
) {
    val palette = LocalPalette.current
    val entrance = rememberEntranceReveal(animateEntrance)
    PageStateBody(modifier) {
        Box(
            Modifier
                .size(56.dp)
                .then(entrance.item(0))
                .glass(AppShapes.pill, palette.errorContainer.copy(alpha = 0.72f), palette.error.copy(alpha = 0.35f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                AppIcons.Info,
                contentDescription = null,
                tint = palette.error,
                modifier = Modifier.size(26.dp),
            )
        }
        Text(
            message,
            style = AppTypography.body.reading,
            color = palette.error,
            textAlign = TextAlign.Center,
            // A failure stops what the person was doing, so a screen reader says it at once.
            modifier = entrance.item(1).widthIn(max = 480.dp).liveStatus(assertive = true),
        )
        Box(entrance.item(2)) {
            AccentChipButton(label = retryLabel, onClick = onRetry)
        }
    }
}

@Composable
fun PageHint(
    text: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    icon: ImageVector? = AppIcons.Info,
    /** Off when the caller already hands the page over (a search or calendar state swap). */
    animateEntrance: Boolean = false,
    title: String? = null,
    iconContainerSize: androidx.compose.ui.unit.Dp = 56.dp,
    iconContainerShape: androidx.compose.ui.graphics.Shape = AppShapes.pill,
    iconTint: Color? = null,
    actionContent: (@Composable () -> Unit)? = null,
) {
    val palette = LocalPalette.current
    val entrance = rememberEntranceReveal(animateEntrance)
    PageStateBody(modifier) {
        if (icon != null) {
            Box(
                Modifier
                    .size(iconContainerSize)
                    .then(entrance.item(0))
                    .background(LocalAccentColors.current.container.copy(alpha = 0.52f), iconContainerShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    icon,
                    contentDescription = null,
                    tint = iconTint ?: LocalAccentColors.current.accent,
                    modifier = Modifier.size(26.dp),
                )
            }
        }
        if (!title.isNullOrBlank()) {
            Text(
                title,
                style = AppTypography.section.strong,
                color = palette.text,
                textAlign = TextAlign.Center,
                modifier = entrance.item(1).widthIn(max = 480.dp).semantics { heading() },
            )
        }
        if (text.isNotBlank()) {
            Text(
                text,
                style = AppTypography.body.reading,
                color = if (title.isNullOrBlank()) palette.text else palette.sub,
                textAlign = TextAlign.Center,
                modifier = entrance.item(if (title.isNullOrBlank()) 1 else 2).widthIn(max = 480.dp).liveStatus(),
            )
        }
        if (actionContent != null) {
            Box(entrance.item(if (title.isNullOrBlank()) 2 else 3)) {
                actionContent()
            }
        } else if (actionLabel != null && onAction != null) {
            Box(entrance.item(if (title.isNullOrBlank()) 2 else 3)) {
                AccentChipButton(label = actionLabel, onClick = onAction)
            }
        }
    }
}

@Composable
private fun AccentChipButton(
    label: String,
    onClick: () -> Unit,
) {
    val palette = LocalPalette.current
    val accent = LocalAccentColors.current
    val fill = accent.container.copy(alpha = 0.72f)
    val ink = readableGlassButtonInk(accent.accent, fill, palette)
    Text(
        label,
        style = AppTypography.body.strong,
        color = ink,
        textAlign = TextAlign.Center,
        modifier =
            Modifier
                .pressableTarget(AppShapes.pill, onClick = onClick)
                .liquidGlass(
                    shape = AppShapes.pill,
                    fill = fill,
                    border = glassControlHighlight(accent, palette.isDark),
                    over = palette.background,
                    sheen = 0.50f,
                ).padding(horizontal = 20.dp, vertical = 10.dp),
    )
}

@Composable
fun skeletonFill(): Color = LocalPalette.current.skeleton

private const val SKELETON_PULSE_FLOOR = 0.45f

/** One sweep crosses this much of [Motion.SKELETON_SWEEP], then rests for the remainder. */
private const val SKELETON_SWEEP_ACTIVE = 0.7f

@Stable
private class SkeletonPulseClock {
    var consumerCount by mutableIntStateOf(0)
        private set

    val alpha = mutableFloatStateOf(1f)

    /** Frame time while running, so blocks can breathe at their own phase; -1 at rest. */
    val millis = mutableLongStateOf(-1L)

    fun registerConsumer() {
        consumerCount += 1
    }

    fun unregisterConsumer() {
        consumerCount = (consumerCount - 1).coerceAtLeast(0)
    }
}

private val LocalSkeletonPulseClock = staticCompositionLocalOf<SkeletonPulseClock?> { null }

internal fun skeletonPulseAt(
    millis: Long,
    phaseMs: Int = 0,
): Float {
    val shifted = (millis + phaseMs).coerceAtLeast(0L)
    val phase = (shifted % Motion.SKELETON_PULSE) / Motion.SKELETON_PULSE.toFloat()
    val wave = (1f - cos(phase * 2f * PI.toFloat())) / 2f
    return SKELETON_PULSE_FLOOR + (1f - SKELETON_PULSE_FLOOR) * wave
}

/**
 * Where the page sweep is: 0 → 1 as the band crosses, or -1 while it rests between passes.
 * The rest is what makes it read as a periodic sweep rather than a permanently moving sheen.
 */
internal fun skeletonSweepAt(millis: Long): Float {
    if (millis < 0L) return -1f
    val phase = (millis % Motion.SKELETON_SWEEP) / Motion.SKELETON_SWEEP.toFloat()
    return if (phase < SKELETON_SWEEP_ACTIVE) phase / SKELETON_SWEEP_ACTIVE else -1f
}

@Composable
fun SkeletonPulseProvider(content: @Composable () -> Unit) {
    val reduceMotion =
        LocalAccessibilityOptions.current.reduceMotion || calmMotion() || LocalMotionBudget.current.reduced
    val visible = LocalRouteVisible.current && LocalMotionForeground.current
    val clock = remember { SkeletonPulseClock() }
    val hasConsumers = clock.consumerCount > 0

    LaunchedEffect(clock, reduceMotion, hasConsumers, visible) {
        if (reduceMotion || !hasConsumers || !visible) {
            clock.alpha.floatValue = 1f
            clock.millis.longValue = -1L
            return@LaunchedEffect
        }
        val durationScale = coroutineContext[MotionDurationScale]
        while (true) {
            if (durationScale?.scaleFactor == 0f) {
                clock.alpha.floatValue = 1f
                clock.millis.longValue = -1L
                snapshotFlow { durationScale.scaleFactor }.first { it > 0f }
            }
            withInfiniteAnimationFrameMillis { millis ->
                clock.alpha.floatValue = skeletonPulseAt(millis)
                clock.millis.longValue = millis
            }
        }
    }

    CompositionLocalProvider(LocalSkeletonPulseClock provides clock, content = content)
}

/**
 * One placeholder block on the shared pulse. [phaseMs] shifts its breath so neighbouring
 * blocks can form a wave instead of blinking in unison; a grid passes `(row + col) × 110`.
 */
@Composable
fun SkeletonBlock(
    modifier: Modifier,
    shape: Shape = AppShapes.micro,
    phaseMs: Int = 0,
) {
    val clock = LocalSkeletonPulseClock.current
    val visible = LocalRouteVisible.current && LocalMotionForeground.current
    DisposableEffect(clock, visible) {
        if (visible) clock?.registerConsumer()
        onDispose { if (visible) clock?.unregisterConsumer() }
    }
    Box(
        modifier
            .clip(shape)
            .graphicsLayer {
                val pulse = clock
                alpha =
                    when {
                        !visible || pulse == null -> 1f
                        pulse.millis.longValue < 0L || phaseMs == 0 -> pulse.alpha.floatValue
                        else -> skeletonPulseAt(pulse.millis.longValue, phaseMs)
                    }
            }.background(skeletonFill()),
    )
}

/**
 * A soft diagonal band of light crossing the skeleton every [Motion.SKELETON_SWEEP]: the
 * "something is happening" half of the loading language, beside the blocks' "we are
 * waiting" breath. Apply it to the container that holds the blocks; it draws over them
 * and over nothing else, and stops with the shared clock.
 */
@Composable
fun Modifier.skeletonSweep(enabled: Boolean = true): Modifier {
    if (!enabled) return this
    val clock = LocalSkeletonPulseClock.current ?: return this
    val visible = LocalRouteVisible.current && LocalMotionForeground.current
    DisposableEffect(clock, visible) {
        if (visible) clock.registerConsumer()
        onDispose { if (visible) clock.unregisterConsumer() }
    }
    val band = skeletonSweepBand()
    return drawWithContent {
        drawContent()
        if (!visible) return@drawWithContent
        val progress = skeletonSweepAt(clock.millis.longValue)
        if (progress < 0f) return@drawWithContent
        // The band travels the diagonal, 120° like the page-level sweep in the design:
        // enter past the top-left corner, leave past the bottom-right.
        drawDiagonalSweep(band, progress)
    }
}

/** The colour of the page band, for a handoff that carries the same band on after the skeleton. */
@Composable
internal fun skeletonSweepBand(): Color {
    val palette = LocalPalette.current
    val accent = LocalAccentColors.current.accent
    return if (palette.isDark) Color.White.copy(alpha = SWEEP_ALPHA_DARK) else accent.copy(alpha = SWEEP_ALPHA_LIGHT)
}

/**
 * Reads where the page band is at the moment of the call: 0 → 1 mid-crossing, or -1 at rest.
 * The read is unobserved, so a composition may take the value without following every frame.
 */
@Composable
internal fun rememberSkeletonSweepReader(): () -> Float {
    val clock = LocalSkeletonPulseClock.current
    return remember(clock) {
        {
            if (clock == null) -1f else Snapshot.withoutReadObservation { skeletonSweepAt(clock.millis.longValue) }
        }
    }
}

@Composable
fun SkeletonPosterTile(
    modifier: Modifier = Modifier,
    posterHeight: Dp = 150.dp,
    phaseMs: Int = 0,
) {
    Column(modifier) {
        SkeletonBlock(
            Modifier.fillMaxWidth().height(posterHeight),
            shape = AppShapes.thumb,
            phaseMs = phaseMs,
        )
        PosterCaption {
            Spacer(Modifier.height(7.dp))
            SkeletonBlock(Modifier.fillMaxWidth().height(12.dp), shape = AppShapes.micro, phaseMs = phaseMs)
            Spacer(Modifier.height(5.dp))
            SkeletonBlock(Modifier.width(42.dp).height(9.dp), shape = AppShapes.micro, phaseMs = phaseMs)
        }
    }
}

/**
 * A shelf of poster placeholders, sized like the shelf it stands in for — 2:3 posters 12dp apart
 * — so the real rail lands where the skeleton was instead of nudging every row below it.
 */
@Composable
fun SkeletonRail(
    modifier: Modifier = Modifier,
    posterWidth: Dp = 104.dp,
    posterHeight: Dp = posterWidth * 1.5f,
    count: Int = 3,
    phaseMs: Int = 0,
) {
    // No sweep of its own: the page that holds the rail draws one band across everything,
    // so two shelves loading together share one pass of light instead of each flashing.
    Column(
        modifier.clearAndSetSemantics {
            contentDescription = "正在加载"
            progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate
        },
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SkeletonBlock(Modifier.width(90.dp).height(16.dp), phaseMs = phaseMs)
        Row(horizontalArrangement = Arrangement.spacedBy(SkeletonRailGap)) {
            repeat(count) { index ->
                SkeletonPosterTile(
                    Modifier.width(posterWidth),
                    posterHeight = posterHeight,
                    phaseMs = phaseMs + index * SKELETON_PHASE_STEP_MS,
                )
            }
        }
    }
}

/** Phase between neighbouring placeholders in a row or along a grid diagonal. */
const val SKELETON_PHASE_STEP_MS = Motion.SKELETON_PHASE_STEP

/** The gap between posters on a real shelf. */
private val SkeletonRailGap = 12.dp
private const val SWEEP_ALPHA_DARK = 0.07f
private const val SWEEP_ALPHA_LIGHT = 0.09f
