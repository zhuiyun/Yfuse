package com.yfuse.feature.player

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yfuse.core.designsystem.AppShapes
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.LocalAccessibilityOptions
import com.yfuse.core.designsystem.Motion
import com.yfuse.core.designsystem.PlayerTokens
import com.yfuse.core.designsystem.calmMotion
import com.yfuse.core.designsystem.glass
import com.yfuse.core.sync.WatchReactionBurst
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import com.yfuse.core.designsystem.ThemeText as Text

/** How far a bubble travels before it is gone. */
private val RiseDistance = 180.dp

/**
 * 一起看 reactions, drifting up the right-hand edge.
 *
 * The room already had a text chat, but a chat is a conversation — it wants attention, it
 * has an unread badge, and typing during a film is its own decision. A reaction is the
 * other half: a single tap that everyone sees for two seconds and nobody has to answer.
 *
 * Rendering reuses nothing from the danmaku engine on purpose. Danmaku is a dense
 * horizontal stream with lane allocation; this is a handful of bubbles on one edge, and
 * borrowing that machinery would cost more than the twenty lines it replaces.
 */
@Composable
fun WatchReactionOverlay(
    reactions: List<WatchReactionBurst>,
    onFinished: (Long) -> Unit,
    /**
     * How far in from the right edge the bubbles rise.
     *
     * They float up the bottom-right corner, which is also where the chat panel opens — so
     * with the panel up they rose entirely behind it and a room that was reacting looked like
     * a room that had gone quiet. The caller moves them clear.
     */
    insetEnd: Dp = DefaultInsetEnd,
    modifier: Modifier = Modifier,
) {
    if (reactions.isEmpty()) return
    val stationary = LocalAccessibilityOptions.current.reduceMotion || calmMotion()
    BoxWithConstraints(modifier.fillMaxSize()) {
        val end = if (maxWidth - insetEnd >= 80.dp) insetEnd else DefaultInsetEnd
        val bottom = minOf(150.dp, maxHeight / 3f)
        val anchor = Modifier.align(Alignment.BottomEnd).padding(end = end, bottom = bottom)
        if (stationary) {
            val rowHeight = with(LocalDensity.current) { 32.sp.toDp() } + 18.dp
            val limit = ((maxHeight - bottom) / rowHeight).toInt().coerceIn(1, 3)
            // Retire overflow immediately, otherwise an old reaction can reappear as a new one expires.
            LaunchedEffect(reactions, limit) {
                reactions.dropLast(limit).forEach { onFinished(it.id) }
            }
            Column(
                modifier = anchor,
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                reactions.takeLast(limit).forEach { burst ->
                    key(burst.id) { ReactionBubble(burst, onFinished) }
                }
            }
        } else {
            reactions.forEach { burst ->
                key(burst.id) { ReactionBubble(burst, onFinished, anchor) }
            }
        }
    }
}

/** Clear of the right edge, when nothing else is in the way. */
private val DefaultInsetEnd = 26.dp

@Composable
private fun ReactionBubble(
    burst: WatchReactionBurst,
    onFinished: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val reduceMotion = LocalAccessibilityOptions.current.reduceMotion
    // 静息 keeps the fade and nothing else: no rise, no overshoot, no sway or tilt.
    val calm = calmMotion()
    val rise = remember { Animatable(0f) }
    LaunchedEffect(burst.id, reduceMotion) {
        if (reduceMotion) {
            // No travel, but still transient: it appears, it is read, it goes.
            delay(Motion.WATCH_REACTION.toLong())
        } else {
            // One bubble takes this long to cross the strip it floats up.
            rise.animateTo(1f, tween(Motion.WATCH_REACTION, easing = LinearEasing))
        }
        onFinished(burst.id)
    }

    Row(
        modifier
            .graphicsLayer {
                val progress = rise.value
                when {
                    reduceMotion -> Unit
                    calm ->
                        alpha =
                            danmakuHeldAlpha(
                                elapsedMs = (progress * Motion.WATCH_REACTION).toLong(),
                                durationMs = Motion.WATCH_REACTION.toLong(),
                                fadeMs = Motion.REDUCED_FADE.toLong(),
                            )
                    else -> {
                        val motion = reactionMotion(progress, burst.id)
                        translationY = -RiseDistance.toPx() * motion.riseFraction
                        translationX = motion.horizontalDp.dp.toPx()
                        scaleX = motion.scale
                        scaleY = motion.scale
                        rotationZ = motion.rotationDegrees
                        alpha = motion.alpha
                    }
                }
            }.glass(
                shape = AppShapes.chip,
                fill = PlayerTokens.nextUpFill,
                border = PlayerTokens.hairline,
            ).padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(burst.reaction.emoji, style = AppTypography.section.regular)
        if (burst.name.isNotBlank() && !burst.isMine) {
            Text(
                burst.name,
                style = AppTypography.caption.medium,
                color = PlayerTokens.timeText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(end = 2.dp),
            )
        }
    }
}

internal data class ReactionMotion(
    val riseFraction: Float,
    val horizontalDp: Float,
    val scale: Float,
    val rotationDegrees: Float,
    val alpha: Float,
)

/** Deterministic, recomposition-safe ballistic path for a room reaction. */
internal fun reactionMotion(
    progress: Float,
    id: Long,
): ReactionMotion {
    val t = progress.coerceIn(0f, 1f)
    val bucket = (((id % 7L) + 7L) % 7L).toInt() - 3
    val drift = bucket * REACTION_DRIFT_STEP_DP
    val swayDirection = if ((id and 1L) == 0L) 1f else -1f
    val sway = swayDirection * REACTION_SWAY_DP * sin((2f * PI * t).toFloat()) * (1f - t)
    val scale =
        1f -
            REACTION_SCALE_AMPLITUDE *
            exp((-REACTION_SCALE_DECAY * t).toDouble()).toFloat() *
            cos((REACTION_SCALE_FREQUENCY * t).toDouble()).toFloat()
    val fadeProgress = ((t - REACTION_FADE_START) / (1f - REACTION_FADE_START)).coerceIn(0f, 1f)
    return ReactionMotion(
        riseFraction = REACTION_RISE_LINEAR * t - REACTION_RISE_GRAVITY * t * t,
        horizontalDp = drift * t + sway,
        scale = scale,
        rotationDegrees = bucket * REACTION_TILT_DEGREES * sin((PI * t).toFloat()) * (1f - t),
        alpha = 1f - fadeProgress,
    )
}

private const val REACTION_DRIFT_STEP_DP = 5f
private const val REACTION_SWAY_DP = 8f
private const val REACTION_SCALE_AMPLITUDE = 0.28f
private const val REACTION_SCALE_DECAY = 7f
private const val REACTION_SCALE_FREQUENCY = 13f
private const val REACTION_FADE_START = 0.35f
private const val REACTION_RISE_LINEAR = 1.5f
private const val REACTION_RISE_GRAVITY = 0.5f
private const val REACTION_TILT_DEGREES = 2.2f
