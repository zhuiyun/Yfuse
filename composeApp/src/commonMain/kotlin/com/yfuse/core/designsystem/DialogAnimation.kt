package com.yfuse.core.designsystem

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.dp
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** The originating control owns the anchor only while it remains attached. */
internal class DialogMotionHost {
    var origin = Offset.Zero
    var height = 0f
    var controlRadius = 0f
    var touch: Offset? = null
        set(value) {
            field = value
            controlBounds = null
            anchorNode = null
            touchedAt = value?.let { TimeSource.Monotonic.markNow() }
        }

    private var controlBounds: Rect? = null
    private var anchorNode: LayoutCoordinates? = null

    fun captureOrigin(): DialogOrigin? {
        val bounds =
            recentControlBounds ?: recentTouch?.let { point ->
                val radius = controlRadius
                Rect(point.x - radius, point.y - radius, point.x + radius, point.y + radius)
            } ?: return null
        return DialogOrigin(bounds, anchorNode)
    }

    fun captureControl(node: LayoutCoordinates?) {
        touch = null
        if (node == null || !node.isAttached) return
        val bounds = node.boundsInWindow()
        if (bounds.isEmpty) return
        openFromControl(bounds)
        anchorNode = node
    }

    /** The control a panel is answering, while the touch that opened it is still the current one. */
    val recentControlBounds: Rect? get() = controlBounds?.takeIf { recentTouch != null }

    fun openFromControl(bounds: Rect) {
        touch = bounds.center
        controlBounds = bounds
    }

    private var touchedAt: TimeMark? = null

    /**
     * The last touch, if it is recent enough to be what opened the dialog. The touch used to be
     * kept forever, so a dialog TalkBack or code opened unfolded from wherever a finger had last
     * been, however long ago.
     */
    val recentTouch: Offset?
        get() = touch?.takeIf { touchedAt?.let { mark -> mark.elapsedNow() < TouchAnchorWindow } == true }
}

internal class DialogOrigin(
    private val bounds: Rect,
    private val node: LayoutCoordinates?,
) {
    fun current(): Rect? {
        val target = node ?: return bounds
        if (!target.isAttached) return null
        return target.boundsInWindow().takeUnless { it.isEmpty }
    }
}

/** How long a touch stays the anchor a dialog unfolds from. */
private val TouchAnchorWindow = 400.milliseconds

internal val LocalDialogMotionHost = staticCompositionLocalOf { DialogMotionHost() }

/** Captures the visible bounds when a control opens its own panel, including keyboard activation. */
internal class DialogControlAnchor(
    private val host: DialogMotionHost,
) {
    var coordinates: LayoutCoordinates? = null

    fun open(action: () -> Unit) {
        host.captureControl(coordinates)
        action()
    }
}

@Composable
internal fun rememberDialogControlAnchor(): DialogControlAnchor {
    val host = LocalDialogMotionHost.current
    return remember(host) { DialogControlAnchor(host) }
}

internal fun Modifier.dialogControlAnchor(anchor: DialogControlAnchor): Modifier =
    onGloballyPositioned { anchor.coordinates = it }

/** Observe without consuming: clicks, drags and scrolling keep their existing handlers. */
internal fun Modifier.trackDialogOrigin(host: DialogMotionHost): Modifier =
    onGloballyPositioned {
        host.origin = it.positionInWindow()
        host.height = it.size.height.toFloat()
    }.onPreviewKeyEvent {
        host.touch = null
        false
    }.pointerInput(host) {
        host.controlRadius = 22.dp.toPx()
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            host.touch = host.origin + down.position
        }
    }

/**
 * How far a panel grows out of its anchor, as a fraction of its own size: 0.94 on the first frame,
 * 1 at rest. Enough that the origin reads as the origin; little enough that a 560dp form does not
 * visibly change size while it arrives.
 */
private const val ANCHORED_GROW = 0.06f

/**
 * How fast an anchored panel reaches full opacity against its entrance. The panel is growing
 * out of a control that stays on screen, so it must be readable before the growth has finished
 * — otherwise a short list spends its whole entrance invisible. 1.6 puts it there by ~62%.
 */
private const val ANCHORED_FADE_GAIN = 1.6f

/** Layout stays fixed; only the material layer moves. No panel/text opacity animation. */
@Composable
internal fun Modifier.dialogMotion(
    drag: DialogDragState? = null,
    /**
     * Where the panel grows from, as a fraction of its own box. Null derives one from the touch
     * that opened it, and a panel nothing touched grows from its centre.
     */
    anchorOrigin: TransformOrigin? = null,
    /**
     * A control the panel is answering, in window coordinates. While the panel arrives it is
     * drawn over that control, so the eye never has to leave it to find the panel.
     */
    controlBounds: Rect? = null,
    morphControlSize: Boolean = false,
    controlInRoot: Boolean = false,
    progress: () -> Float,
): Modifier {
    val host = LocalDialogMotionHost.current
    val anchor = remember { host.recentTouch.takeIf { controlBounds != null } }
    val position = remember { DialogPanelPosition() }
    val inFlight by remember(progress) { derivedStateOf { progress() > 0f && progress() < 1f } }
    TrackMotion(MotionAction.Panel, inFlight)
    val clipShape = remember { Path() }
    val edgeLight =
        !LocalAccessibilityOptions.current.opaqueGlass &&
            !LocalAccessibilityOptions.current.reduceMotion &&
            !LocalMotionBudget.current.reduced &&
            !calmMotion()
    return onGloballyPositioned { position.origin = if (controlInRoot) it.positionInRoot() else it.positionInWindow() }
        .graphicsLayer {
            val raw = progress()
            val entered = raw.coerceIn(0f, 1f)
            val overshoot = (raw - 1f).coerceIn(-0.04f, 0.14f)
            val flung = drag != null && drag.dismissedByDrag
            val hidden = 1f - entered
            translationX = 0f
            translationY = 0f
            // A panel on its way out under the finger fades as it leaves; every other frame is
            // the anchored fade, which is opaque from ~62% of the way in.
            alpha =
                when {
                    flung -> entered
                    entered <= 0f -> 0f
                    else -> (entered * ANCHORED_FADE_GAIN).coerceIn(0f, 1f)
                }
            transformOrigin =
                anchorOrigin
                    ?: anchor?.let {
                        TransformOrigin(
                            ((it.x - position.origin.x) / size.width.coerceAtLeast(1f)).coerceIn(0f, 1f),
                            ((it.y - position.origin.y) / size.height.coerceAtLeast(1f)).coerceIn(0f, 1f),
                        )
                    }
                    ?: TransformOrigin.Center
            val fadeOnly = flung || (controlBounds == null && anchorOrigin == null)
            val grow = if (fadeOnly) 0f else ANCHORED_GROW * hidden
            val bounce = if (fadeOnly) 0f else overshoot * 0.35f
            scaleX = 1f - grow + bounce
            scaleY = 1f - grow + bounce
            if (controlBounds != null && !flung && entered < 1f && size.width > 0f && size.height > 0f) {
                if (morphControlSize) {
                    transformOrigin = TransformOrigin.Center
                    scaleX = 1f
                    scaleY = 1f
                }
                val centre = controlBounds.center - position.origin - Offset(size.width / 2f, size.height / 2f)
                translationX = centre.x * hidden
                translationY = centre.y * hidden
            }
            if (drag != null) {
                translationY += drag.offset
                if (drag.dismissedByDrag) {
                    translationY +=
                        when {
                            // Flying on at the finger's speed, the panel's offset is its way out.
                            flung && drag.flying -> 0f
                            flung -> size.height * 0.3f * (1f - entered)
                            else -> (host.height + size.height) * (1f - entered)
                        }
                }
                // The stretch is the pull's resistance; flying off, the panel keeps the one it had.
                val pulled = if (drag.flying) drag.flightStart else drag.offset
                val stretch = (pulled / size.height.coerceAtLeast(1f)).coerceIn(0f, 1f)
                scaleX *= 1f - 0.035f * stretch
                scaleY *= 1f + 0.015f * stretch
            }
        }.drawWithContent {
            val part = progress().coerceIn(0f, 1f)
            if (!morphControlSize || controlBounds == null || part >= 1f || drag?.dismissedByDrag == true) {
                drawContent()
            } else {
                // Clip a full-size panel so letters, icons and subtitles keep their aspect ratio.
                val opening = glassOpening(size, controlBounds.size, part, AppShapes.sheet.radius.toPx())
                val aperture = opening.bounds
                clipShape.reset()
                clipShape.addRoundRect(RoundRect(aperture, CornerRadius(opening.radius)))
                clipPath(clipShape) {
                    this@drawWithContent.drawContent()
                    if (edgeLight) {
                        drawPath(
                            clipShape,
                            Color.White.copy(alpha = 0.32f * openingEdgeLight(part)),
                            style = Stroke(1.6.dp.toPx()),
                        )
                    }
                }
            }
        }
}

private class DialogPanelPosition {
    var origin = Offset.Zero
}
