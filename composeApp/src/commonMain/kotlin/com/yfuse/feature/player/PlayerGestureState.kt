package com.yfuse.feature.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import com.yfuse.core.designsystem.DragAxis
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs

/** Each jump gets its own display interval, even at a timeline boundary. */
internal class StepSeekPreview(
    val positionMs: Long,
    input: String = "step",
    fromMs: Long? = null,
    continuedDrag: SeekPreviewTrace? = null,
) {
    val fromDrag = continuedDrag != null
    val trace = continuedDrag ?: SeekPreviewTrace(input, positionMs, fromMs)
    private val firstFrame = CompletableDeferred<Unit>()

    init {
        trace.start()
    }

    fun frameShown() {
        firstFrame.complete(Unit)
    }

    suspend fun awaitExpiry() {
        // Bound a cache miss, but give a slow successful decode its full on-screen interval.
        var reason = "interrupted"
        try {
            if (withTimeoutOrNull(if (fromDrag) 1_500L else 4_000L) { firstFrame.await() } == null) {
                reason = "frame_timeout"
                return
            }
            delay(if (fromDrag) 400L else 1_600L)
            reason = "display_complete"
        } finally {
            trace.finish(reason)
        }
    }
}

/**
 * Which way a drag across the picture goes: sideways to seek, up and down for brightness or volume.
 * Decided once, by the way the finger went to get past touch slop, and kept until it lets go
 * ([lockedPlayerDragAxis]). Re-decided from the running totals on every sample, a brightness or
 * volume drag that came back down with a little sideways drift turned into a seek on release, and a
 * scrub that went there and back into brightness or volume.
 */
internal class PictureDragAxis {
    /** The axis the drag is held to; [DragAxis.Undecided] until it has gone anywhere. */
    var axis = DragAxis.Undecided
        private set

    /** True for a seek, false for brightness or volume; null until the drag has gone anywhere. */
    val sideways: Boolean?
        get() =
            when (axis) {
                DragAxis.Horizontal -> true
                DragAxis.Vertical -> false
                DragAxis.Undecided -> null
            }

    fun reset() {
        axis = DragAxis.Undecided
    }

    /** The finger is [dx], [dy] from where it went down; the axis the drag is held to. */
    fun follow(
        dx: Float,
        dy: Float,
    ): Boolean {
        axis = lockedPlayerDragAxis(axis, dx, dy)
        return axis == DragAxis.Horizontal
    }
}

/**
 * What the picture's gestures are in the middle of, and what the HUD says about them: a run of
 * 双击 taps, 长按画面's gear, a drag across the picture, a finger on the progress rail, and
 * 捏合填充's second finger taking over from all of them.
 *
 * These were a dozen locals spread through PlayerControls. Held here and remembered once, they move
 * only through the methods below, which the pointer detectors and effects call, and PlayerControls
 * reads the holder instead. What changes on every sample — the HUD's text, where a swipe has got
 * to — is read only where it is drawn: [PlayerGestureHud] and [PictureScrubPreview].
 *
 * Snapshot state where something composes from a value, plain fields where nothing does. All of it
 * is touched on the main thread: the pointer detectors and the effects.
 */
@Stable
internal class PlayerGestureState(
    private val burst: DoubleTapSeekBurst = DoubleTapSeekBurst(),
) {
    /** What the gesture HUD says — 快进 30 秒, 音量 40%, where a scrub will land — or null when it is clear. */
    var reading: GestureHudReading? by mutableStateOf(null)
        private set

    /** The HUD's text alone. */
    val hud: String? get() = reading?.text

    /** Puts [message] on the HUD as a reading of [kind]; null clears it. */
    fun say(
        message: String?,
        kind: GestureHudKind = GestureHudKind.Message,
    ) {
        reading = message?.let { GestureHudReading(it, kind) }
    }

    /** A reading a drag rewrites on every move; [settleHud] marks its last one final. */
    private fun follow(
        message: String,
        kind: GestureHudKind,
    ) {
        reading = GestureHudReading(message, kind, settled = false)
    }

    private fun settleHud() {
        reading = reading?.let { if (it.settled) it else it.copy(settled = true) }
    }

    // -------------------------------------------------------- 双击快进快退

    /** Bumped by every burst step for [SeekBurstFeedback]'s pulse; PlayerControls counts it from each item's start. */
    var pulseRevision by mutableIntStateOf(0)
        private set

    /** Where the latest step's taps landed, for its pulse. */
    var pulsePosition by mutableStateOf(Offset.Zero)
        private set

    /** Whether a tap going [direction] now adds to the running burst. */
    fun burstContinues(direction: Int): Boolean = burst.continues(direction)

    var stepSeekPreview: StepSeekPreview? by mutableStateOf(null)
        private set

    fun previewStepSeek(
        positionMs: Long,
        input: String,
        fromMs: Long,
    ) {
        stepSeekPreview?.trace?.finish("superseded")
        stepSeekPreview = StepSeekPreview(positionMs, input, fromMs)
    }

    fun clearStepSeekPreview() {
        stepSeekPreview?.trace?.finish("interrupted")
        stepSeekPreview = null
    }

    private var burstTargetMs: Long? = null

    fun resetBurst() {
        burst.reset()
        burstTargetMs = null
        clearStepSeekPreview()
        reading = null
    }

    /**
     * [taps] more taps going [direction], at [at], each worth [stepMs]. Taps in quick succession on
     * the same side add up, and the HUD reports the running total rather than "10 秒" each time.
     * Returns where to seek: [positionMs] moved by these taps, inside the item. Null while the
     * duration is unknown ([doubleTapSeekTarget]): then nothing is counted and nothing is said.
     */
    fun burstSeek(
        direction: Int,
        at: Offset,
        taps: Int,
        stepMs: Long,
        positionMs: Long,
        durationMs: Long,
    ): Long? {
        if (doubleTapSeekTarget(positionMs, durationMs, 0L) == null) return null
        // A receiver may not have reported the previous seek yet. Keep the target advancing;
        // once playback passes that target, include its natural progress in the next step.
        val previous = burstTargetMs.takeIf { burst.continues(burst.direction) }
        val base =
            when {
                previous == null -> positionMs
                burst.direction < 0 -> minOf(positionMs, previous)
                else -> maxOf(positionMs, previous)
            }.coerceIn(0L, durationMs)
        val available = if (direction < 0) base else durationMs - base
        if (available == 0L) return null
        val moved = burst.add(direction, stepMs, taps, available)
        pulsePosition = at
        pulseRevision++
        val seconds = if (burst.totalMs < 1000L) "不足 1" else (burst.totalMs / 1000L).toString()
        say("${if (direction < 0) "快退" else "快进"} $seconds 秒")
        return doubleTapSeekTarget(base, durationMs, direction * moved).also { burstTargetMs = it }
    }

    // -------------------------------------------------------- 长按画面

    /** The gear while the picture is held, null otherwise. */
    var boostGear: Int? by mutableStateOf(null)
        private set

    val boosting: Boolean
        get() = boostGear != null

    // Where the finger was when the hold took; the gears are counted from there.
    var boostOrigin = Offset.Zero
        private set

    private var initialGear = SPEED_BOOST_DEFAULT_GEAR
    private var boostWidth = Float.POSITIVE_INFINITY
    private var gearStep = 0
    private var startRate = 2f
    var activeRate by mutableStateOf(2f)
        private set

    /** A hold may increase speed, never lower it until the viewer explicitly shifts. */
    fun startBoost(
        x: Float,
        y: Float = 0f,
        width: Float = Float.POSITIVE_INFINITY,
        currentSpeed: Float = 1f,
        preferredSpeed: Float = 2f,
    ): Float {
        resetBurst()
        boostWidth = width
        gearStep = 0
        startRate = maxOf(preferredSpeed, currentSpeed)
        activeRate = startRate
        initialGear = SPEED_BOOST_GEARS.indexOfLast { it <= startRate }.coerceAtLeast(0)
        boostOrigin = Offset(x, y)
        boostGear = initialGear
        return activeRate
    }

    /** The finger holding the picture is at [x]: the new rate when a slide shifted gear, null otherwise. */
    fun followBoost(
        x: Float,
        stepPx: Float,
    ): Float? {
        if (!boosting || stepPx <= 0f || !x.isFinite()) return null
        val left = boostOrigin.x
        val right = boostWidth - left
        val last = SPEED_BOOST_GEARS.lastIndex
        val edge = minOf(left, right) < stepPx * last
        val step = if (edge) minOf(stepPx, maxOf(left, right) / (last + 1)) else stepPx
        if (step <= 0f) return null
        val distance = (x - left) * if (edge && left > right) -1f else 1f
        val steps = (distance / step).coerceIn(if (edge) 0f else -last.toFloat(), last.toFloat())
        val next =
            when {
                gearStep > 0 && steps in (gearStep - 0.2f)..gearStep.toFloat() -> gearStep
                gearStep < 0 && steps in gearStep.toFloat()..(gearStep + 0.2f) -> gearStep
                else -> steps.toInt()
            }
        if (next == gearStep) return null
        gearStep = next
        // At a screen edge the two remaining gears are both on the reachable side.
        val gear =
            if (edge && next > 0) {
                val ordered = if (left > right) last downTo 0 else 0..last
                ordered.filter { it != initialGear }[next - 1]
            } else {
                (initialGear + next).coerceIn(0, last)
            }
        val rate = if (next == 0) startRate else SPEED_BOOST_GEARS[gear]
        if (rate == activeRate) return null
        boostGear = gear
        activeRate = rate
        return rate
    }

    /** Lets go of 长按画面. True when it was held, and the caller puts the rate back. */
    fun endBoost(): Boolean {
        if (boostGear == null) return false
        boostGear = null
        return true
    }

    // -------------------------------------------------------- 横滑定位 · 竖滑亮度与音量

    /** Where a sideways swipe across the picture would land, for the card over the HUD; null otherwise. */
    var pictureTrace: SeekPreviewTrace? by mutableStateOf(null)
        private set

    private fun finishPicture(reason: String) {
        pictureTrace?.finish(reason)
        pictureTrace = null
        pictureScrubMs = null
    }

    var pictureScrubMs: Long? by mutableStateOf(null)
        private set

    /**
     * Decided on the first move and kept until the finger lifts: only a drag that began sideways
     * ever seeks, however far a volume drag's thumb wanders. A plain field: only the release reads it.
     */
    private val axis = PictureDragAxis()

    val dragAxis: DragAxis
        get() = axis.axis

    private var dragStartX = 0f
    private var previousLevel: PictureLevel? = null
    private var blockedDrag = false
    val returningToOrigin: Boolean get() = pictureScrubMs == dragOriginMs
    private var dragTotalX = 0f
    private var dragTotalY = 0f
    private var dragSeekMs = 0L
    private var dragOriginMs = 0L
    private var volumeAtDragStart = 0f
    private var brightnessAtDragStart = 0f

    // Down the middle of an upright 短剧, an upright drag changes episode instead of brightness or
    // volume. Plain fields: the release and the haptic tick read them, nothing composes from them.
    private var changesEpisode = false

    /** Which episode an upright drag down a 短剧's middle would open if let go now. */
    var episodeArmed = EpisodeSwipe.None
        private set

    /**
     * A drag across the picture set out from [x], with the playhead, volume and brightness where they
     * are. [changesEpisode]: it started down the middle of an upright 短剧, where up and down change
     * episode.
     */
    fun startDrag(
        x: Float,
        positionMs: Long,
        volume: Float,
        brightness: Float,
        changesEpisode: Boolean = false,
    ) {
        blockedDrag = false
        previousLevel = null
        dragStartX = x
        dragTotalX = 0f
        dragTotalY = 0f
        axis.reset()
        resetBurst()
        finishPicture("superseded")
        dragSeekMs = positionMs
        dragOriginMs = positionMs
        volumeAtDragStart = volume
        brightnessAtDragStart = brightness
        this.changesEpisode = changesEpisode
        episodeArmed = EpisodeSwipe.None
    }

    /**
     * One move of the drag: [dx], [dy] since the last, [dtMs] after it, on a picture [width] × [height]
     * px. Sideways moves where the swipe would land; upright answers with the brightness or volume
     * to set, [swapBrightnessVolume] deciding which half is which — or, down a 短剧's middle, arms
     * the episode before or after ([hasPrevious], [hasNext]) in [episodeArmed]. Each says so on the HUD.
     */
    fun drag(
        dx: Float,
        dy: Float,
        dtMs: Long,
        width: Int,
        height: Int,
        density: Float,
        positionMs: Long,
        durationMs: Long,
        watchGuest: Boolean,
        swapBrightnessVolume: Boolean,
        hasNext: Boolean = false,
        hasPrevious: Boolean = false,
        volumeEnabled: Boolean = true,
        brightnessEnabled: Boolean = true,
    ): PictureLevel? {
        if (boosting || blockedDrag || width <= 0 || height <= 0) return null
        dragTotalX += dx
        dragTotalY += dy
        axis.follow(dragTotalX, dragTotalY)
        return when (dragAxis) {
            DragAxis.Horizontal -> {
                // Brightness/volume drags stay available to guests; only the
                // horizontal scrub is the host's to make.
                val trace =
                    pictureTrace ?: SeekPreviewTrace("picture", dragOriginMs, dragOriginMs).also {
                        pictureTrace = it
                        it.start()
                    }
                if (watchGuest) {
                    trace.blocked(dragOriginMs, "watch_guest")
                    say("房主控制播放")
                    return null
                }
                // Nothing to scrub along before the duration is known, and the release
                // would not seek: no target to show either.
                if (durationMs <= 0L) {
                    trace.blocked(dragOriginMs, "unknown_duration")
                    return null
                }
                val span = durationMs.coerceAtLeast(1L)
                dragSeekMs = pictureSwipeTarget(dragOriginMs, dragTotalX, width, span)
                val delta = dragSeekMs - dragOriginMs
                val sign = if (delta < 0L) "-" else "+"
                val time = "${dragSeekMs.asClock()} / ${span.asClock()}"
                val label = if (delta == 0L) "松手取消" else "$sign${abs(delta).asClock()} · $time"
                follow(label, GestureHudKind.Seek)
                pictureScrubMs = dragSeekMs
                null
            }
            DragAxis.Vertical -> {
                pictureScrubMs = null
                if (changesEpisode) {
                    armEpisode(height, watchGuest, hasNext, hasPrevious)
                    return null
                }
                val delta = -dragTotalY / height
                // 亮度与音量左右互换 flips which half answers with which.
                if ((dragStartX < width / 2f) != swapBrightnessVolume) {
                    if (!brightnessEnabled) return null
                    val target = (brightnessAtDragStart + delta).coerceIn(0.02f, 1f)
                    follow("亮度 ${(target * 100).toInt()}%", GestureHudKind.Brightness)
                    PictureLevel.Brightness(target)
                } else {
                    if (!volumeEnabled) return null
                    val target = (volumeAtDragStart + delta).coerceIn(0f, 1f)
                    follow("音量 ${(target * 100).toInt()}%", GestureHudKind.Volume)
                    PictureLevel.Volume(target)
                }
            }
            DragAxis.Undecided -> null
        }?.takeUnless { it == previousLevel }?.also { previousLevel = it }
    }

    /** An upright drag down a 短剧's middle: which episode it reaches for, said on the HUD. */
    private fun armEpisode(
        height: Int,
        watchGuest: Boolean,
        hasNext: Boolean,
        hasPrevious: Boolean,
    ) {
        if (watchGuest) {
            episodeArmed = EpisodeSwipe.None
            say("房主控制播放")
            return
        }
        episodeArmed = armedEpisode(height, hasNext, hasPrevious)
        say(
            when {
                episodeArmed == EpisodeSwipe.Next -> "松手播放下一集"
                episodeArmed == EpisodeSwipe.Previous -> "松手回到上一集"
                dragTotalY < 0f && !hasNext -> "已是最后一集"
                dragTotalY > 0f && !hasPrevious -> "已是第一集"
                else -> null
            },
        )
    }

    /**
     * Where an upright drag down a 短剧's middle lands as it lets go, judged against the queue as it is
     * now; null for every other drag. Clears the HUD it was talking on. Ask before [endDrag].
     */
    fun endEpisodeDrag(
        height: Int,
        hasNext: Boolean,
        hasPrevious: Boolean,
    ): EpisodeSwipe? {
        if (!changesEpisode || dragAxis != DragAxis.Vertical) return null
        reading = null
        return if (blockedDrag) EpisodeSwipe.None else armedEpisode(height, hasNext, hasPrevious)
    }

    private fun armedEpisode(
        height: Int,
        hasNext: Boolean,
        hasPrevious: Boolean,
    ): EpisodeSwipe {
        val threshold = height * 0.09f
        if (episodeArmed == EpisodeSwipe.Next && hasNext && dragTotalY < -threshold) return EpisodeSwipe.Next
        if (episodeArmed == EpisodeSwipe.Previous && hasPrevious && dragTotalY > threshold) return EpisodeSwipe.Previous
        return episodeSwipe(dragTotalY, height.toFloat(), hasNext, hasPrevious)
    }

    /**
     * A committed drag keeps its preview briefly while the final sample decodes. Returns the target, or null: not
     * for an upright drag, with nothing to seek in, or for a guest of the room.
     */
    fun endDrag(
        durationMs: Long,
        watchGuest: Boolean,
    ): Long? {
        val target =
            dragSeekMs
                .takeIf {
                    !blockedDrag &&
                        dragAxis == DragAxis.Horizontal &&
                        durationMs > 0 &&
                        !watchGuest &&
                        it != dragOriginMs
                }?.coerceIn(0L, durationMs)
        val trace = pictureTrace
        if (target != null && trace != null) {
            trace.released(target)
            stepSeekPreview = StepSeekPreview(target, continuedDrag = trace)
            pictureTrace = null
            pictureScrubMs = null
        } else {
            if (pictureScrubMs != null) reading = null
            finishPicture("finger_released")
        }
        settleHud()
        return target
    }

    /** The drag was taken away rather than let go: nothing lands, and the HUD clears. */
    fun cancelDrag() {
        blockedDrag = true
        reading = null
        finishPicture("gesture_cancelled")
    }

    /** The current target of a swipe across the picture. */
    val previewMs: Long?
        get() = pictureScrubMs

    // -------------------------------------------------------- 进度条

    /**
     * A finger on the progress rail. Held still over a preview it sends no samples, and the timer
     * used to hide the bar out from under it — cancelling the drag it was about to commit.
     */
    var scrubbing by mutableStateOf(false)
        private set

    /** 精细定位 is taught once the rail has been dragged, while the controls are still up to read it. */
    var fineScrubArmed by mutableStateOf(false)
        private set

    /** A sample from the rail. True for a drag's first, the one interaction a whole drag counts as. */
    fun scrub(): Boolean {
        fineScrubArmed = true
        if (scrubbing) return false
        resetBurst()
        scrubbing = true
        return true
    }

    /** The rail let go — or was taken away mid-drag, which reports no end of its own. */
    fun endScrub() {
        scrubbing = false
    }

    // -------------------------------------------------------- 捏合填充

    /**
     * A second finger takes over: 长按画面 lets go, a swipe's preview goes with the drag it belonged
     * to, and the HUD clears. True when that let go of 长按画面, and the caller puts the rate back.
     */
    fun secondFinger(): Boolean {
        val boostEnded = endBoost()
        blockedDrag = true
        resetBurst()
        finishPicture("second_pointer")
        reading = null
        return boostEnded
    }
}

/** What an upright drag on the picture sets; see [PlayerGestureState.drag]. */
internal sealed interface PictureLevel {
    val level: Float

    data class Brightness(
        override val level: Float,
    ) : PictureLevel

    data class Volume(
        override val level: Float,
    ) : PictureLevel
}

/** The picture's gestures for the life of the controls: remembered once, never keyed. */
@Composable
internal fun rememberPlayerGestureState(): PlayerGestureState = remember { PlayerGestureState() }
