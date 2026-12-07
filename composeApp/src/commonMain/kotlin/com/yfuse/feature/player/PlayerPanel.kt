@file:OptIn(ExperimentalLayoutApi::class)

package com.yfuse.feature.player

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.AppShapes
import com.yfuse.core.designsystem.DarkPalette
import com.yfuse.core.designsystem.DialogAnimation
import com.yfuse.core.designsystem.DialogContentMotion
import com.yfuse.core.designsystem.DialogDragHandle
import com.yfuse.core.designsystem.DialogDragHandleHeight
import com.yfuse.core.designsystem.Dimens
import com.yfuse.core.designsystem.GlassInk
import com.yfuse.core.designsystem.LocalAccessibilityOptions
import com.yfuse.core.designsystem.LocalDialogAnimation
import com.yfuse.core.designsystem.LocalDialogContentMotion
import com.yfuse.core.designsystem.LocalDialogMotionHost
import com.yfuse.core.designsystem.LocalGlassMaterials
import com.yfuse.core.designsystem.LocalMotionBudget
import com.yfuse.core.designsystem.LocalMutedGlass
import com.yfuse.core.designsystem.LocalOverlayComplete
import com.yfuse.core.designsystem.LocalOverlayDismiss
import com.yfuse.core.designsystem.LocalOverlayEntrance
import com.yfuse.core.designsystem.Motion
import com.yfuse.core.designsystem.PlatformPredictiveBackHandler
import com.yfuse.core.designsystem.Shadows
import com.yfuse.core.designsystem.SurfaceContentTheme
import com.yfuse.core.designsystem.dialogInteriorMotion
import com.yfuse.core.designsystem.dialogMotion
import com.yfuse.core.designsystem.mutedGlassPanel
import com.yfuse.core.designsystem.readableSurfaceInk
import com.yfuse.core.designsystem.rememberDialogDragState
import com.yfuse.core.designsystem.rememberOverlayTransition
import com.yfuse.core.designsystem.shadow
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs

/** Long-form typed/searchable panels keep a stable right-edge drawer geometry. */
internal val PlayerPanelWidth = 340.dp

/** Compact floating settings popover. Search, chat, and episode lists keep their drawers. */
internal val PlayerPopupWidth = 320.dp
internal val PlayerPopupBottomClearance = 66.dp

private val PlayerPopupCompactMinHeight = 124.dp

private val PlayerPopupCompactMaxHeight = 190.dp

private val PlayerPopupMinHeight = 160.dp

private val PlayerPopupMaxHeight = 252.dp

/** Rounded on the leading edge only; the panel is attached to the screen's right edge. */
internal val PlayerPanelShape = RoundedCornerShape(topStart = Dimens.large, bottomStart = Dimens.large)

private const val PLAYER_GLASS_RGB = 0x17222C
private const val PLAYER_POPUP_OPACITY = 0.72f
private const val PLAYER_DRAWER_OPACITY = 0.76f

// A white video frame plus the upper bevel is the brightest field the text can meet.
private val playerPanelPalette =
    DarkPalette.run {
        val tint = Color(PLAYER_GLASS_RGB or (0xFF shl 24))
        val brightFrame = tint.copy(alpha = PLAYER_POPUP_OPACITY).compositeOver(Color.White)
        val surface = Color.White.copy(alpha = 0.065f).compositeOver(brightFrame)
        copy(
            background = tint,
            body = readableSurfaceInk(body, surface),
            sub = readableSurfaceInk(sub, surface),
            sub2 = readableSurfaceInk(sub2, surface),
            hint = readableSurfaceInk(hint, surface),
        )
    }

@Composable
internal fun Modifier.playerPanelGlass(
    shape: Shape,
    opacity: Float,
): Modifier =
    mutedGlassPanel(
        shape,
        samplePage = false,
        dark = true,
        materialOverride =
            LocalGlassMaterials.current.dark.copy(
                tintRgb = PLAYER_GLASS_RGB,
                opacity = opacity,
                rim = 0.38f,
                rimWidth = 0.75f,
                ink = GlassInk.Light,
            ),
        translucentOverVideo = !LocalMotionBudget.current.reduced,
    )

/**
 * The shared shell: a dismiss catcher over the picture, and the drawer itself.
 *
 * [dim] is the one deliberate difference between them. A list of choices about the picture
 * should not dim the picture it is describing, while a panel being *typed* into — 搜索弹幕,
 * 房间聊天 — has taken the screen over and says so.
 *
 * Neither the catcher nor the drawer is a control. Both used to take their taps through a
 * clickable, which made the catcher a nameless full-screen button — often the first thing a screen
 * reader landed on, one double tap from closing the panel — and merged every heading and note in
 * the drawer into a second button that did nothing. They take taps through bare gesture detection
 * now, as [com.yfuse.core.designsystem.GlassDialog] does: a tap on the picture still closes the
 * drawer, a screen reader closes it with Back or its own close key, and [paneTitle] announces it.
 */
@Composable
internal fun PlayerSidePanel(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    dim: Boolean = false,
    verticalArrangement: Arrangement.Vertical = Arrangement.Top,
    paneTitle: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val reduceMotion = LocalAccessibilityOptions.current.reduceMotion
    val panelWidth = playerPanelWidth(PlayerPanelWidth)
    val initialWidthPx = with(LocalDensity.current) { panelWidth.toPx() }
    var widthPx by remember { mutableFloatStateOf(initialWidthPx) }
    var offsetPx by remember { mutableFloatStateOf(if (reduceMotion) 0f else initialWidthPx) }
    var directlyManipulating by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val currentDismiss by rememberUpdatedState(onDismiss)
    var motionJob by remember { mutableStateOf<Job?>(null) }
    var closing by remember { mutableStateOf(false) }
    var afterExit by remember { mutableStateOf<(() -> Unit)?>(null) }
    val presence = LocalPanelPresence.current
    val currentPresence by rememberUpdatedState(presence)
    val ownerClosed = presence?.visible == false
    var closedByOwner by remember { mutableStateOf(false) }
    var dismissed by remember { mutableStateOf(false) }

    /** [velocity] is the release's, px/s: a flung drawer keeps going rather than pausing to restart. */
    suspend fun settleDrawer(
        dismiss: Boolean,
        velocity: Float,
    ) {
        if (reduceMotion) {
            offsetPx = if (dismiss) widthPx else 0f
        } else {
            Animatable(offsetPx).animateTo(
                targetValue = if (dismiss) widthPx else 0f,
                animationSpec = Motion.drawer(),
                initialVelocity = velocity,
            ) {
                offsetPx = value
            }
        }
        if (!dismiss) return
        val owner = currentPresence
        if (owner != null && !owner.visible) {
            // The owner has already let go; the way out was all that was left.
            afterExit?.invoke()
            owner.onExited()
        } else {
            (afterExit ?: currentDismiss)()
            dismissed = true
        }
    }

    fun animateDrawer(
        dismiss: Boolean,
        velocity: Float = 0f,
    ) {
        if (closing) return
        closing = dismiss
        motionJob?.cancel()
        motionJob = scope.launch { settleDrawer(dismiss, velocity) }
    }

    // As for the popups: inside a presence, the person's close goes through the owner, so a new
    // choice made while the drawer slides away reopens it instead of being shut by a late close.
    val requestDismiss = {
        if (currentPresence?.visible == true) currentDismiss() else animateDrawer(true)
    }
    val latestRequestDismiss by rememberUpdatedState(requestDismiss)
    LaunchedEffect(reduceMotion) {
        if (!directlyManipulating && !closing) animateDrawer(false)
    }
    // Closed from state — a pick applied, another panel opened — it leaves the way it would for
    // the person; reopened before it is gone, it comes back from wherever it had got to.
    LaunchedEffect(ownerClosed) {
        if (ownerClosed) {
            if (!closing) {
                closedByOwner = true
                afterExit = null
                animateDrawer(true)
            }
        } else if (closedByOwner) {
            closedByOwner = false
            closing = false
            animateDrawer(false)
        }
    }
    // Closed by the person: the owner lets go a frame later, and so can the keep-alive.
    LaunchedEffect(dismissed, ownerClosed) {
        if (dismissed && ownerClosed) currentPresence?.onExited()
    }

    PlatformPredictiveBackHandler(
        enabled = !closing,
        onProgress = { progress ->
            if (!closing) {
                motionJob?.cancel()
                directlyManipulating = true
                offsetPx = widthPx * predictiveDrawerProgress(progress)
            }
        },
        onBack = {
            directlyManipulating = false
            animateDrawer(true)
        },
        onCancel = {
            directlyManipulating = false
            animateDrawer(false)
        },
    )

    // A reader, not a value. Computed in composition it recomposed this whole shell — 房间聊天's
    // message list included — on every frame of a drag, a fling settle and a predictive back.
    // Read inside graphicsLayer and drawBehind, the same frames only re-run those two lambdas.
    val openFraction = { (1f - offsetPx / widthPx.coerceAtLeast(1f)).coerceIn(0f, 1f) }
    Box(
        Modifier
            .fillMaxSize()
            .then(
                if (dim) {
                    Modifier.drawBehind { drawRect(Color.Black, alpha = DIM_ALPHA * openFraction()) }
                } else {
                    Modifier
                },
            )
            // On its way out the drawer is no longer in the way: a tap meant for the picture reaches it.
            .then(
                if (closing) {
                    Modifier
                } else {
                    Modifier.pointerInput(Unit) { detectTapGestures { latestRequestDismiss() } }
                },
            ),
    )
    val shownPaneTitle = paneTitle
    Column(
        modifier
            .fillMaxHeight()
            .width(panelWidth)
            .onSizeChanged {
                val newWidth = it.width.toFloat().coerceAtLeast(1f)
                offsetPx = offsetPx / widthPx.coerceAtLeast(1f) * newWidth
                widthPx = newWidth
            }.graphicsLayer {
                val open = openFraction()
                translationX = offsetPx
                alpha = open
                scaleY = if (reduceMotion) 1f else 0.98f + 0.02f * open
            }.draggable(
                state =
                    rememberDraggableState { delta ->
                        if (!closing) {
                            motionJob?.cancel()
                            directlyManipulating = true
                            offsetPx = drawerDragOffset(offsetPx, delta, widthPx)
                        }
                    },
                orientation = Orientation.Horizontal,
                onDragStopped = { velocity ->
                    val dismiss = drawerShouldDismiss(offsetPx, widthPx, velocity)
                    directlyManipulating = false
                    animateDrawer(dismiss, velocity)
                },
            ).shadow(Shadows.playerSheet, PlayerPanelShape)
            .playerPanelGlass(PlayerPanelShape, opacity = PLAYER_DRAWER_OPACITY)
            .semantics { shownPaneTitle?.let { this.paneTitle = it } }
            // Taps inside the panel must not reach the catcher behind it.
            .pointerInput(Unit) { detectTapGestures { } }
            // Padding only; see [GlassDialog] for why the keyboard is not driven by scroll.
            .imePadding()
            .windowInsetsPadding(playerCutoutInsets(WindowInsetsSides.End + WindowInsetsSides.Vertical))
            .padding(horizontal = 14.dp, vertical = 16.dp),
        verticalArrangement = verticalArrangement,
        content = {
            CompositionLocalProvider(
                LocalMutedGlass provides true,
                LocalOverlayDismiss provides requestDismiss,
                LocalOverlayComplete provides { action ->
                    if (!closing) {
                        afterExit = action
                        animateDrawer(true)
                    }
                },
                LocalPanelPresence provides null,
                LocalOverlayEntrance provides openFraction,
            ) { SurfaceContentTheme(playerPanelPalette) { content() } }
        },
    )
}

internal fun drawerDragOffset(
    currentOffsetPx: Float,
    deltaPx: Float,
    widthPx: Float,
): Float {
    val candidate = currentOffsetPx + deltaPx
    return if (candidate < 0f) {
        candidate * DRAWER_WRONG_WAY_RESISTANCE
    } else {
        candidate.coerceAtMost(widthPx.coerceAtLeast(1f) * DRAWER_MAX_TRAVEL)
    }
}

internal fun drawerShouldDismiss(
    offsetPx: Float,
    widthPx: Float,
    velocityPxPerSecond: Float,
): Boolean =
    velocityPxPerSecond > DRAWER_DISMISS_VELOCITY ||
        (
            abs(velocityPxPerSecond) < DRAWER_DISMISS_VELOCITY &&
                offsetPx > widthPx * DRAWER_DISMISS_FRACTION
        )

internal fun predictiveDrawerProgress(progress: Float): Float {
    val clamped = progress.coerceIn(0f, 1f)
    return 1f - (1f - clamped) * (1f - clamped)
}

/** A panel being typed into has taken the screen over; the picture behind it says so. */
private const val DIM_ALPHA = 0.4f

private const val DRAWER_WRONG_WAY_RESISTANCE = 0.18f
private const val DRAWER_MAX_TRAVEL = 1.08f
private const val DRAWER_DISMISS_FRACTION = 0.42f
private const val DRAWER_DISMISS_VELOCITY = 850f

/**
 * The function-menu shell used by playback, tracks, picture, danmaku, cast, and advanced.
 *
 * It deliberately does not fill the right edge. These are short, reversible choices, so a
 * compact floating surface keeps the picture readable and makes the relationship to the
 * bottom controls clearer. Long-form search/chat panels continue to use [PlayerSidePanel].
 */
@Composable
internal fun PlayerPopupPanel(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    /** What a screen reader announces the popup as; see [PlayerSidePanel] for why it needs one. */
    paneTitle: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    var leaving by remember { mutableStateOf(false) }
    var afterExit by remember { mutableStateOf<(() -> Unit)?>(null) }
    val presence = LocalPanelPresence.current
    val currentPresence by rememberUpdatedState(presence)
    val ownerClosed = presence?.visible == false
    var closedByOwner by remember { mutableStateOf(false) }
    var dismissed by remember { mutableStateOf(false) }
    val selectedAnimation = LocalDialogAnimation.current
    val animation = remember { selectedAnimation }
    val host = LocalDialogMotionHost.current
    val fromKey = animation == DialogAnimation.Touch || animation == DialogAnimation.Liquid
    val origin = remember(paneTitle, host) { host.recentControlBounds.takeIf { fromKey } }
    val progress =
        rememberOverlayTransition(
            leaving,
            animation,
            enterMillis = if (origin == null) animation.enterMillis else 220,
            exitMillis = if (origin == null) animation.exitMillis else 160,
        ) {
            val owner = currentPresence
            if (owner != null && !owner.visible) {
                // The owner has already let go; the way out was all that was left.
                afterExit?.invoke()
                owner.onExited()
            } else {
                (afterExit ?: onDismiss)()
                dismissed = true
            }
        }
    // Closed from state — a pick applied, another panel opened — it leaves the way it would for
    // the person; reopened before it is gone, it comes back from wherever it had got to.
    LaunchedEffect(ownerClosed) {
        if (ownerClosed) {
            if (!leaving) {
                closedByOwner = true
                afterExit = null
                leaving = true
            }
        } else if (closedByOwner) {
            closedByOwner = false
            leaving = false
        }
    }
    // Closed by the person: the owner lets go a frame later, and so can the keep-alive.
    LaunchedEffect(dismissed, ownerClosed) {
        if (dismissed && ownerClosed) currentPresence?.onExited()
    }
    val reduceMotion = LocalAccessibilityOptions.current.reduceMotion
    var backProgress by remember { mutableFloatStateOf(0f) }
    val backOffset by animateFloatAsState(
        targetValue = backProgress,
        animationSpec = Motion.settle(reduceMotion),
        label = "popupPredictiveBack",
    )
    // The system animator scale is a statement about animation, not about gestures. Taking it as
    // a reason to refuse the drag left a device with animations off unable to push the popup away
    // at all; only the user's own 减弱动态效果 switch retires the gesture.
    val reduceMotionByUser = LocalAccessibilityOptions.current.reduceMotionByUser
    val latestOnDismiss by rememberUpdatedState(onDismiss)
    // Inside a presence the person's close goes through the owner, like a pick does. Closed
    // locally, the owner only heard at the end of the fade — so 音轨 tapped on the bar while
    // 字幕 faded reopened this popup with the new page, and the late close then shut that too.
    val requestDismiss =
        remember {
            {
                if (currentPresence?.visible == true) latestOnDismiss() else leaving = true
            }
        }
    val drag =
        rememberDialogDragState(
            // Pushing the popup away is a gesture every style gets; 磁吸归位 only keeps its handle.
            enabled = {
                !reduceMotionByUser &&
                    !leaving &&
                    backProgress == 0f &&
                    progress() >= 1f
            },
            dismiss = requestDismiss,
        )
    LaunchedEffect(reduceMotionByUser, leaving) {
        if (reduceMotionByUser) {
            drag.reset()
        } else if (leaving) {
            drag.stopSettling()
        }
    }
    val contentMotion = remember(animation, progress) { DialogContentMotion(animation, progress) }
    val handleHeight = if (animation == DialogAnimation.MagneticDrag) DialogDragHandleHeight else 0.dp
    PlatformPredictiveBackHandler(
        enabled = !leaving,
        onProgress = { if (!leaving && !reduceMotion) backProgress = it.coerceIn(0f, 1f) },
        onBack = requestDismiss,
        onCancel = { backProgress = 0f },
    )
    // On its way out the popup is no longer in the way: a tap meant for the picture reaches it.
    if (!leaving) {
        Box(
            Modifier
                .fillMaxSize()
                .padding(bottom = PlayerPopupBottomClearance)
                .pointerInput(requestDismiss) { detectTapGestures { requestDismiss() } },
        )
    }
    val shownPaneTitle = paneTitle
    Column(
        modifier
            .width(playerPanelWidth(PlayerPopupWidth))
            .dialogMotion(animation, drag.takeIf { !reduceMotionByUser }, controlBounds = origin) {
                progress() * (1f - backOffset * 0.25f)
            }.heightIn(
                min = (if (compact) PlayerPopupCompactMinHeight else PlayerPopupMinHeight) + handleHeight,
                max = (if (compact) PlayerPopupCompactMaxHeight else PlayerPopupMaxHeight) + handleHeight,
            ).shadow(Shadows.playerSheet, AppShapes.sheet)
            .playerPanelGlass(AppShapes.sheet, opacity = PLAYER_POPUP_OPACITY)
            .dialogInteriorMotion(animation, progress)
            .graphicsLayer {
                if (origin != null &&
                    !reduceMotion &&
                    animation != DialogAnimation.Liquid
                ) {
                    alpha = ((progress() - 0.5f) * 2f).coerceIn(0f, 1f)
                }
            }.semantics { shownPaneTitle?.let { this.paneTitle = it } }
            // Taps inside the popup must not reach the dismiss catcher behind it.
            .pointerInput(Unit) { detectTapGestures { } }
            // Padding only; see [GlassDialog] for why the keyboard is not driven by scroll.
            .imePadding()
            .then(if (reduceMotionByUser) Modifier else Modifier.nestedScroll(drag))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.Top,
        content = {
            CompositionLocalProvider(
                LocalMutedGlass provides true,
                LocalDialogContentMotion provides contentMotion,
                LocalOverlayDismiss provides requestDismiss,
                LocalOverlayComplete provides { action ->
                    if (!leaving) {
                        afterExit = action
                        leaving = true
                    }
                },
                LocalPanelPresence provides null,
            ) {
                SurfaceContentTheme(playerPanelPalette) {
                    if (animation ==
                        DialogAnimation.MagneticDrag
                    ) {
                        DialogDragHandle(drag, !reduceMotionByUser && !leaving)
                    }
                    content()
                }
            }
        },
    )
}
