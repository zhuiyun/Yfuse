@file:OptIn(ExperimentalLayoutApi::class)

package com.yfuse.core.designsystem

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlin.math.abs
import kotlin.math.roundToInt
import com.yfuse.core.designsystem.ThemeIcon as Icon
import com.yfuse.core.designsystem.ThemeText as Text

private val OverlayShape = AppShapes.sheet
private val OverlayMaxWidth = 560.dp

// Component sizes, not spacing: the close key, the loading orb beside a label, and the
// selected row's check badge with its glyph and ring. Gaps and insets come from [Dimens.space].
private val CloseKeySize = 32.dp
private val ButtonOrbSize = 16.dp
private val CheckBadgeSize = 20.dp
private val CheckGlyphSize = 12.dp
private val SelectionRingWidth = 1.25.dp

/** The close key's visible circle, centred in its 48dp target: the focus ring outlines what is seen. */
private object CloseKeyFocusShape : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline {
        val diameter = minOf(with(density) { CloseKeySize.toPx() }, size.width, size.height)
        val left = (size.width - diameter) / 2f
        val top = (size.height - diameter) / 2f
        return Outline.Rounded(
            RoundRect(left, top, left + diameter, top + diameter, CornerRadius(diameter / 2f)),
        )
    }
}

@Stable
class OverlayVisibility {
    /** Every open overlay, across app and dialog windows. */
    var count by mutableStateOf(0)
        private set

    /**
     * Overlays drawn inside the page's own window — a full-screen [BackOverlay], the profile's
     * page stack. They compose below the shell's floating furniture, so the dock steps aside for
     * them. A [GlassDialog] is a window of its own above everything and does not count: hiding
     * the dock for one made every dialog on a root page a two-part motion, the bar sinking as the
     * panel rose and climbing back 260ms after it had gone.
     */
    var inWindow by mutableStateOf(0)
        private set

    val any: Boolean get() = count > 0

    /** Whether something in the page's window is covering the shell's floating furniture. */
    val coversShell: Boolean get() = inWindow > 0

    internal fun enter(inWindow: Boolean = true) {
        count++
        if (inWindow) this.inWindow++
    }

    internal fun exit(inWindow: Boolean = true) {
        count = (count - 1).coerceAtLeast(0)
        if (inWindow) this.inWindow = (this.inWindow - 1).coerceAtLeast(0)
    }
}

val LocalOverlayVisibility = staticCompositionLocalOf<OverlayVisibility?> { null }

/**
 * @param inWindow false for an overlay in a window of its own, which covers the dock without the
 *   dock's help. See [OverlayVisibility.inWindow].
 */
@Composable
fun ReportOverlayVisible(
    enabled: Boolean = true,
    inWindow: Boolean = true,
) {
    val visibility = LocalOverlayVisibility.current
    if (!enabled || visibility == null) return
    DisposableEffect(visibility, inWindow) {
        visibility.enter(inWindow)
        onDispose { visibility.exit(inWindow) }
    }
}

/** What a [DialogPresence] tells the dialog inside it. */
@Immutable
internal class DialogPresenceSignal(
    val visible: Boolean,
    val onExited: () -> Unit,
)

internal val LocalDialogPresence = compositionLocalOf<DialogPresenceSignal?> { null }

/**
 * Keeps a dialog composed through its exit when its owner closes it from outside.
 *
 * A dialog behind a plain `if` leaves the way it came only when the person closes it — the
 * scrim, back, 关闭. When the owner closes it — a store that finished saving, a selection
 * applied, a request that came back — the `if` turned false and panel and scrim vanished in one
 * frame. Put the [GlassDialog] inside this instead: while [value] is null it stays composed with
 * the last value, plays its exit, and then goes. A value that returns during the exit brings the
 * dialog back instead.
 *
 * [content] must build the dialog from the value it is handed, not from the owner's state — that
 * is already empty while the exit plays.
 */
@Composable
fun <T : Any> DialogPresence(
    value: T?,
    content: @Composable (T) -> Unit,
) {
    var retained by remember { mutableStateOf(value) }
    SideEffect { if (value != null) retained = value }
    val shown = value ?: retained ?: return
    val visible = value != null
    // Content that is not a GlassDialog never reports its exit; do not keep it forever.
    if (!visible) {
        LaunchedEffect(Unit) {
            delay(PRESENCE_RELEASE_AFTER_MS)
            retained = null
        }
    }
    val signal = remember(visible) { DialogPresenceSignal(visible) { retained = null } }
    CompositionLocalProvider(LocalDialogPresence provides signal) { content(shown) }
}

/** Longer than the slowest exit of any dialog style; only a non-dialog [DialogPresence] waits this. */
private const val PRESENCE_RELEASE_AFTER_MS = 1_500L

/** Keep the requested anchor while there is room for the header and at least one action. */
internal fun popoverWindowPadding(
    requested: PaddingValues,
    viewport: Dp,
    direction: LayoutDirection,
    contentInset: Dp,
): PaddingValues {
    val spare = (viewport - (MinTouchTarget + contentInset) * 2).coerceAtLeast(0.dp)
    val bottom = requested.calculateBottomPadding().coerceAtMost(spare)
    val top = requested.calculateTopPadding().coerceAtMost(spare - bottom)
    return PaddingValues(
        start = requested.calculateStartPadding(direction),
        top = top,
        end = requested.calculateEndPadding(direction),
        bottom = bottom,
    )
}

/** The shared modal material. Content drags only scroll; pull dismissal belongs to player popups. */
@Composable
fun GlassDialog(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    scrollable: Boolean = true,
    liquidButtons: Boolean = true,
    contentPadding: Dp = Dimens.space.xl,
    alignment: Alignment = Alignment.Center,
    windowPadding: PaddingValues? = null,
    shape: Shape = OverlayShape,
    dismissEnabled: Boolean = true,
    maxWidth: Dp = OverlayMaxWidth,
    properties: DialogProperties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    /**
     * Asked before the scrim or back starts the exit. Return false to keep the dialog
     * where it is — to ask 「放弃更改？」 first, say — instead of animating out and back in.
     */
    confirmDismiss: (() -> Boolean)? = null,
    /**
     * A fixed entrance for a panel whose shape already says how it arrives — a sheet pinned to
     * the bottom edge rises from it. Null follows the person's 弹窗动画 choice.
     */
    animation: DialogAnimation? = null,
    /** Reading and entry surfaces can use a stable body with no sampled backdrop. */
    opaqueSurface: Boolean = false,
    /**
     * Skip the full-screen dim scrim, so the page's colour reaches the glass instead of being
     * greyed out under it. This is the default: a scrim is what a panel hides the page behind,
     * and a panel that does not hide the page — which is nearly all of them — was only losing
     * the refraction and saturation the material exists for. Set false for a panel that must
     * read as blocking: a confirmation whose answer cannot be deferred.
     */
    scrimless: Boolean = true,
    /**
     * Where the panel grows from, as a fraction of its own box. Null derives one from
     * [alignment]: a panel docked to a corner grows from that corner, a centred one from its
     * centre. Every 弹窗动画 style keeps its own mask, frame and content staging; the anchor only
     * decides the origin.
     */
    anchorOrigin: TransformOrigin? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val parentSystemBarStyle = rememberDialogSystemBarStyle(fallbackDarkIcons = !LocalPalette.current.isDark)
    val parentMotionHost = LocalDialogMotionHost.current
    var leaving by remember { mutableStateOf(false) }
    var afterExit by remember { mutableStateOf<(() -> Unit)?>(null) }
    var exitsCompleted by remember { mutableIntStateOf(0) }
    // Set when the exit under way is the owner's (see [DialogPresence]) rather than the person's.
    var closedByOwner by remember { mutableStateOf(false) }
    val presence = LocalDialogPresence.current
    val currentPresence by rememberUpdatedState(presence)
    val ownerClosed = presence?.visible == false
    val canDismiss by rememberUpdatedState(dismissEnabled)
    val confirm by rememberUpdatedState(confirmDismiss)
    val tryDismiss: () -> Boolean =
        remember {
            {
                if (!canDismiss || leaving || confirm?.invoke() == false) {
                    false
                } else {
                    leaving = true
                    true
                }
            }
        }
    val requestDismiss: () -> Unit = remember { { tryDismiss() } }
    val complete =
        remember {
            { action: () -> Unit ->
                if (!leaving) {
                    afterExit = action
                    leaving = true
                }
            }
        }

    LaunchedEffect(ownerClosed) {
        if (ownerClosed) {
            if (!leaving) {
                closedByOwner = true
                afterExit = null
                leaving = true
            }
        } else if (closedByOwner) {
            // The owner changed its mind mid-exit: come back from wherever the exit had got to.
            closedByOwner = false
            leaving = false
        }
    }

    Dialog(
        onDismissRequest = requestDismiss,
        properties = properties,
    ) {
        // Its own window, above the dock: it does not need the dock to step aside.
        ReportOverlayVisible(inWindow = false)
        // The panel is on its way out; a tap meant for the page should reach the page.
        DialogTouchPassThrough(enabled = leaving)
        val palette = LocalPalette.current
        val materialDark = LocalGlassAppearance.current ?: palette.isDark
        val recipePalette = if (materialDark) DarkPalette else LightPalette
        val material = LocalGlassMaterials.current.forTheme(materialDark).normalized(materialDark)
        // With no scrim behind it, the panel is the only thing separating its text from the page,
        // so it thins out — less glass over the artwork, which is the point. Both modes thin by
        // the same factor and clamp into their own band: the dark recipe is already far more
        // opaque, and a dark panel that thinned to the light band would lose its ink.
        val popoverMaterial =
            if (scrimless && !opaqueSurface) {
                material.copy(
                    opacity =
                        if (materialDark) {
                            (material.opacity * 0.88f).coerceIn(0.62f, 0.86f)
                        } else {
                            (material.opacity * 0.80f).coerceIn(0.46f, 0.76f)
                        },
                    scrim = 0f,
                )
            } else if (scrimless) {
                material.copy(scrim = 0f)
            } else {
                material
            }
        val scrimAlpha =
            when {
                scrimless -> 0f
                opaqueSurface -> maxOf(material.scrim, 0.54f)
                else -> material.scrim
            }
        val scrimColor = palette.scrim.copy(alpha = scrimAlpha)
        // The grey pane is not the page: `body` and `sub2` were measured against `background`
        // and landed at about 3:1 on the light dialog. Every dialog reads the recalibrated pair
        // from here, so the 48 call sites keep writing `palette.body` and get the right ink.
        val opaqueGlass =
            opaqueSurface || !backdropBlurAvailable()
        val dialogPalette =
            if (scrimless) {
                rememberPopupPalette(popoverMaterial, palette, materialDark, opaqueGlass)
            } else {
                remember(palette, popoverMaterial, opaqueGlass) {
                    popoverMaterial.contentPalette(recipePalette.copy(background = palette.background), opaqueGlass)
                }
            }
        val selectedAnimation = LocalDialogAnimation.current
        val chosenAnimation = remember { animation ?: selectedAnimation }
        // A panel docked somewhere grows from where it is docked: the eye is already there. Only
        // a panel that sits in the middle of the screen grows from its own centre, which is what
        // the styles already do.
        val resolvedAnchor =
            anchorOrigin ?: remember(alignment) { alignment.dialogAnchorOrigin() }
        val liquidOrigin =
            remember {
                if (chosenAnimation == DialogAnimation.Liquid &&
                    !properties.usePlatformDefaultWidth &&
                    !properties.decorFitsSystemWindows
                ) {
                    parentMotionHost.recentControlBounds ?: parentMotionHost.recentTouch?.let {
                        androidx.compose.ui.geometry
                            .Rect(it, androidx.compose.ui.geometry.Size.Zero)
                    }
                } else {
                    null
                }
            }
        val modalMotionHost =
            remember {
                DialogMotionHost().apply {
                    touch = parentMotionHost.recentTouch
                    poster = parentMotionHost.poster
                }
            }
        val progress =
            rememberOverlayTransition(
                leaving = leaving,
                animation = chosenAnimation,
                bouncy = resolvedAnchor != null,
            ) {
                val owner = currentPresence
                if (owner != null && !owner.visible) {
                    // The owner has already let go; the exit was all that was left to do — apart
                    // from an action the person chose before the owner closed it.
                    afterExit?.invoke()
                    owner.onExited()
                } else {
                    (afterExit ?: onDismiss)()
                    exitsCompleted++
                }
            }
        if (!properties.decorFitsSystemWindows && !properties.usePlatformDefaultWidth) {
            DialogSystemBars(style = parentSystemBarStyle)
        }
        val paneTitle = remember { mutableStateOf<String?>(null) }
        // The owner is expected to take the dialog out of composition in [onDismiss]. One that
        // declines — it is still loading or saving, or its request failed — used to leave the
        // panel parked at progress 0: invisible, with its window still taking every touch and
        // back press, so the page underneath was dead until the app was killed. Still composed
        // after the exit means declined, so come back rather than strand the person.
        LaunchedEffect(exitsCompleted, ownerClosed) {
            if (exitsCompleted == 0) return@LaunchedEffect
            // Under a [DialogPresence] the owner accepts by emptying its value, and the dialog
            // stays composed only so it could finish leaving: let it go now.
            if (ownerClosed) {
                currentPresence?.onExited()
                return@LaunchedEffect
            }
            delay(DISMISS_DECLINED_AFTER_MS)
            afterExit = null
            closedByOwner = false
            leaving = false
        }
        val contentMotion = remember(chosenAnimation, progress) { DialogContentMotion(chosenAnimation, progress) }
        val lightMoving by remember(progress) { derivedStateOf { progress() > 0f && progress() < 1f } }
        // The edge light rides a plate that moves as one piece; 磁吸归位 and 内容接力 move
        // their parts separately and would tear it.
        val simpleLightStyle =
            chosenAnimation == DialogAnimation.Lift ||
                chosenAnimation == DialogAnimation.Slide ||
                chosenAnimation == DialogAnimation.Touch
        val phaseLights = rememberPhaseLightCount(lightMoving && simpleLightStyle)
        CompositionLocalProvider(
            LocalGlassAppearance provides materialDark,
            LocalOverlayDismiss provides requestDismiss,
            LocalOverlayLiquidButtons provides liquidButtons,
            LocalMutedGlass provides true,
            LocalOverlayComplete provides complete,
            LocalDialogContentMotion provides contentMotion,
            LocalDialogMotionHost provides modalMotionHost,
            LocalDialogPaneTitle provides paneTitle,
            LocalOverlayEntrance provides progress,
            // A dialog opened from inside this one belongs to it, not to this one's owner.
            LocalDialogPresence provides null,
        ) {
            SurfaceContentTheme(dialogPalette) {
                BoxWithConstraints(
                    Modifier
                        .fillMaxSize()
                        .trackDialogOrigin(LocalDialogMotionHost.current)
                        .pointerInput(requestDismiss) { detectTapGestures { requestDismiss() } },
                    contentAlignment = alignment,
                ) {
                    val shortViewport = maxHeight < 480.dp
                    val effectiveContentPadding =
                        if (shortViewport && contentPadding > Dimens.space.lg) {
                            Dimens.space.lg
                        } else {
                            contentPadding
                        }
                    val effectiveWindowPadding =
                        when {
                            windowPadding != null && resolvedAnchor != null -> {
                                val insets = WindowInsets.safeDrawing.union(WindowInsets.ime).asPaddingValues()
                                val usable = maxHeight - insets.calculateTopPadding() - insets.calculateBottomPadding()
                                popoverWindowPadding(
                                    windowPadding,
                                    usable,
                                    LocalLayoutDirection.current,
                                    effectiveContentPadding,
                                )
                            }
                            windowPadding != null -> windowPadding
                            shortViewport -> PaddingValues(horizontal = Dimens.space.xl, vertical = Dimens.space.md)
                            else -> PaddingValues(horizontal = Dimens.space.xxl, vertical = Dimens.space.xl)
                        }
                    val effectiveMaxWidth =
                        if (maxWidth == OverlayMaxWidth && this.maxWidth >= WindowWidthBreakpoints.expanded) {
                            600.dp
                        } else {
                            maxWidth
                        }
                    Box(
                        Modifier
                            .fillMaxSize()
                            .drawBehind {
                                // The theme carries the user's per-mode glass scrim.
                                drawRect(scrimColor, alpha = progress().coerceIn(0f, 1f))
                            },
                    )
                    val panelScrollState = rememberScrollState()
                    // An anchored popover keeps every style's mask, frame and content staging; the
                    // anchor only decides where the panel grows from. See [Modifier.dialogMotion].
                    val panelMotionModifier =
                        Modifier.dialogMotion(
                            chosenAnimation,
                            controlBounds = liquidOrigin,
                            anchorOrigin = resolvedAnchor,
                            progress = progress,
                        )
                    val panelShadowModifier =
                        if (scrimless) {
                            Modifier.shadow(Shadows.popover, shape)
                        } else {
                            Modifier.shadow(Shadows.sheet, shape)
                        }
                    Column(
                        Modifier
                            .safeDrawingPadding()
                            // Only the padding, never [imeNestedScroll]: that one drives the keyboard
                            // from leftover scroll. Scrolling a panel with nothing to type into must
                            // never summon an empty keyboard.
                            .imePadding()
                            .padding(effectiveWindowPadding)
                            .then(modifier)
                            .widthIn(max = effectiveMaxWidth)
                            .fillMaxWidth()
                            // TalkBack announces the pane by the title its [OverlayHeader] publishes.
                            .semantics { paneTitle.value?.let { this.paneTitle = it } }
                            .then(panelMotionModifier)
                            .then(panelShadowModifier)
                            .mutedGlassPanel(
                                shape,
                                samplePage = !opaqueSurface,
                                dark = materialDark,
                                materialOverride = popoverMaterial,
                            ).dialogInteriorMotion(chosenAnimation, progress)
                            .phaseLightEdge(progress, phaseLights)
                            .pointerInput(Unit) { detectTapGestures { } }
                            .padding(effectiveContentPadding)
                            .then(
                                if (scrollable) {
                                    Modifier.verticalScroll(panelScrollState)
                                } else {
                                    Modifier
                                },
                            ),
                    ) {
                        content()
                    }
                }
            }
        }
    }
}

internal val LocalOverlayDismiss = staticCompositionLocalOf<(() -> Unit)?> { null }

/**
 * Where a panel docked to [this] edge grows from, as a fraction of its own box. [Alignment.Center]
 * has no edge to grow against, so it yields null and each style keeps the origin it was authored
 * with — a hexagon iris and a bottom sheet both want their own.
 */
private fun Alignment.dialogAnchorOrigin(): TransformOrigin? =
    when (this) {
        Alignment.TopStart -> TransformOrigin(0f, 0f)
        Alignment.TopEnd -> TransformOrigin(1f, 0f)
        Alignment.BottomStart -> TransformOrigin(0f, 1f)
        Alignment.BottomEnd -> TransformOrigin(1f, 1f)
        Alignment.TopCenter -> TransformOrigin(0.5f, 0f)
        Alignment.BottomCenter -> TransformOrigin(0.5f, 1f)
        Alignment.CenterStart -> TransformOrigin(0f, 0.5f)
        Alignment.CenterEnd -> TransformOrigin(1f, 0.5f)
        else -> null
    }

/**
 * How far the dialog or drawer this is composed in has come in, 0..1; null outside one. Content
 * that changes the layout as it arrives — a field that raises the keyboard above all — waits for
 * [awaitOverlayEntered], so the keyboard does not resize the panel while it is still moving in.
 */
val LocalOverlayEntrance = staticCompositionLocalOf<(() -> Float)?> { null }

/** Returns once [entrance] (see [LocalOverlayEntrance]) has finished; at once outside an overlay. */
suspend fun awaitOverlayEntered(entrance: (() -> Float)?) {
    if (entrance != null) snapshotFlow { entrance() >= 1f }.first { it }
}

/** Where an [OverlayHeader] publishes its title, so the dialog can announce itself as a pane. */
internal val LocalDialogPaneTitle = staticCompositionLocalOf<MutableState<String?>?> { null }

/**
 * How long a dialog waits, after its exit, for its owner to remove it before concluding the
 * dismissal was declined and coming back. Owners remove it within a frame or two.
 */
private const val DISMISS_DECLINED_AFTER_MS = 250L

private val LocalOverlayLiquidButtons = staticCompositionLocalOf { true }
internal val LocalOverlayComplete = staticCompositionLocalOf<((() -> Unit) -> Unit)?> { null }

@Composable
fun overlayDismiss(fallback: () -> Unit): () -> Unit = LocalOverlayDismiss.current ?: fallback

/** For actions which remove the modal: finish its exit before changing the owning state. */
@Composable
fun overlayAction(action: () -> Unit): () -> Unit = rememberOverlayAction(action, beforeExit = false)

/**
 * Runs the action at once and lets the dialog's exit play alongside — for an action whose
 * result takes over the screen anyway (选源 → 播放 opens the player), where waiting out a
 * 240–300ms exit first is only latency. Hold the dialog in a [DialogPresence], or the owner
 * removing it cuts the exit short.
 */
@Composable
fun overlayActionBeforeExit(action: () -> Unit): () -> Unit = rememberOverlayAction(action, beforeExit = true)

@Composable
private fun rememberOverlayAction(
    action: () -> Unit,
    beforeExit: Boolean,
): () -> Unit {
    val complete = LocalOverlayComplete.current
    val currentAction by rememberUpdatedState(action)
    return remember(complete, beforeExit) {
        {
            when {
                complete == null -> currentAction()
                beforeExit -> {
                    currentAction()
                    complete {}
                }
                else -> complete { currentAction() }
            }
        }
    }
}

@Composable
internal fun rememberOverlayTransition(
    leaving: Boolean,
    animation: DialogAnimation = LocalDialogAnimation.current,
    enterMillis: Int = animation.enterMillis,
    exitMillis: Int = animation.exitMillis,
    bouncy: Boolean = false,
    onLeft: () -> Unit,
): () -> Float {
    val reduceMotion = LocalAccessibilityOptions.current.reduceMotion
    val calm = calmMotion()
    // 静息 keeps the dialog's fade and short rise, at 60% of the length.
    val scale = if (calm) CALM_DURATION_SCALE else 1f
    val progress = remember { Animatable(if (reduceMotion) 1f else 0f) }
    val finish by rememberUpdatedState(onLeft)
    // LaunchedEffect cancels an interrupted entrance. Exit also completes when dismissed
    // before the first frame, where animateFloatAsState's finishedListener may never run.
    LaunchedEffect(leaving, reduceMotion) {
        val target = if (leaving) 0f else 1f
        if (reduceMotion) {
            progress.snapTo(target)
        } else {
            progress.animateTo(
                target,
                when {
                    leaving ->
                        tween(
                            overlayRemainingDurationMillis(scaled(exitMillis, scale), progress.value, target),
                            easing = Motion.Dialog.ExitCurve,
                        )
                    calm ->
                        tween(
                            overlayRemainingDurationMillis(scaled(enterMillis, scale), progress.value, target),
                            easing = Motion.Dialog.EnterCurve,
                        )
                    bouncy ->
                        spring(
                            dampingRatio = 0.62f,
                            stiffness = 420f,
                            visibilityThreshold = 0.001f,
                        )
                    else ->
                        spring(
                            dampingRatio = 0.68f,
                            stiffness = 400f,
                            visibilityThreshold = 0.001f,
                        )
                },
            )
        }
        if (leaving) finish()
    }
    return remember(progress) { { progress.value } }
}

private fun scaled(
    millis: Int,
    scale: Float,
): Int = (millis * scale).roundToInt()

internal fun overlayRemainingDurationMillis(
    duration: Int,
    current: Float,
    target: Float,
): Int = (duration * abs(target - current).coerceIn(0f, 1f)).roundToInt().coerceAtLeast(1)

internal fun overlayDurationMillis(
    leaving: Boolean,
    reduceMotion: Boolean,
    animation: DialogAnimation = DialogAnimation.Lift,
): Int =
    when {
        reduceMotion -> 0
        leaving -> animation.exitMillis
        else -> animation.enterMillis
    }

@Composable
fun OverlayHeader(
    title: String,
    subtitle: String? = null,
    onClose: (() -> Unit)? = null,
) {
    val palette = LocalPalette.current
    val paneTitle = LocalDialogPaneTitle.current
    if (paneTitle != null) SideEffect { paneTitle.value = title }
    Row(
        Modifier.fillMaxWidth().dialogHeaderMotion().padding(bottom = Dimens.cardGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = AppTypography.section.strong,
                color = palette.text,
                maxLines = 1,
                modifier = Modifier.semantics { heading() },
            )
            if (subtitle != null) {
                Spacer(Modifier.height(Dimens.space.xs))
                Text(
                    subtitle,
                    style = AppTypography.caption.regular,
                    color = palette.sub2,
                )
            }
        }
        if (onClose != null) {
            val close = overlayDismiss(onClose)
            Icon(
                AppIcons.Close,
                contentDescription = "关闭",
                tint = palette.sub2,
                modifier =
                    Modifier
                        .pressable(focusShape = CloseKeyFocusShape, onClick = close)
                        .touchTarget()
                        .size(CloseKeySize)
                        .then(
                            if (LocalOverlayLiquidButtons.current) {
                                Modifier.liquidGlass(
                                    shape = CircleShape,
                                    fill = palette.card2,
                                    border = palette.border,
                                    over = palette.background,
                                    sheen = 0.62f,
                                )
                            } else {
                                Modifier.flatGlass(CircleShape, palette.card2, palette.border)
                            },
                        ).padding(6.dp),
            )
        }
    }
}

enum class OverlayButtonTone { Primary, Plain, Destructive }

/**
 * Overlay actions always keep a neutral glass body. Primary/destructive meaning is carried by
 * border and ink, never by a solid blue/red fill.
 */
@Composable
fun OverlayButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tone: OverlayButtonTone = OverlayButtonTone.Plain,
    enabled: Boolean = true,
    loading: Boolean = false,
) {
    val palette = LocalPalette.current
    val accent = LocalAccentColors.current
    val emphasis =
        when (tone) {
            OverlayButtonTone.Primary -> GlassButtonEmphasis.Primary
            OverlayButtonTone.Destructive -> GlassButtonEmphasis.Destructive
            OverlayButtonTone.Plain -> GlassButtonEmphasis.Neutral
        }
    val visuals = resolveGlassButtonVisuals(emphasis, palette, accent)
    Row(
        modifier
            .dialogElementMotion(DialogElementRole.Action)
            .defaultMinSize(minHeight = MinTouchTarget)
            .graphicsLayer { alpha = glassButtonAlpha(enabled) }
            .pressable(
                enabled = enabled && !loading,
                // A tap, not Confirm: the press is not the outcome, and 登录 or 删除 that then
                // fails had already buzzed 「成功」.
                haptic = if (tone == OverlayButtonTone.Plain) null else HapticSignal.Tap,
                focusShape = AppShapes.control,
                onClickLabel = label,
                onClick = onClick,
            ).shadow(glassButtonLift(palette), AppShapes.control)
            .liquidGlass(
                shape = AppShapes.control,
                fill = visuals.fill,
                border = visuals.border,
                over = palette.background,
                sheen = visuals.sheen,
            ).waitingPulse(
                active = loading,
                shape = AppShapes.control,
                color = if (emphasis == GlassButtonEmphasis.Neutral) accent.accent else visuals.content,
            ).padding(horizontal = Dimens.space.lg, vertical = Dimens.space.md)
            .semantics {
                if (loading) stateDescription = "处理中"
            },
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (loading) {
            OrbProgress(size = ButtonOrbSize, color = visuals.content)
            Spacer(Modifier.width(Dimens.space.sm))
        }
        Text(
            label,
            style = AppTypography.body.strong,
            color = visuals.content,
            maxLines = 1,
        )
    }
}

@Composable
fun OverlayButtonRow(
    dismissLabel: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    confirmTone: OverlayButtonTone = OverlayButtonTone.Primary,
    confirmEnabled: Boolean = true,
    confirming: Boolean = false,
) {
    Row(
        Modifier.fillMaxWidth().padding(top = Dimens.space.lg),
        horizontalArrangement = Arrangement.spacedBy(Dimens.space.md),
    ) {
        OverlayButton(dismissLabel, overlayDismiss(onDismiss), Modifier.weight(1f))
        OverlayButton(
            label = confirmLabel,
            onClick = onConfirm,
            modifier = Modifier.weight(1f),
            tone = confirmTone,
            enabled = confirmEnabled,
            loading = confirming,
        )
    }
}

@Composable
fun ConfirmDialog(
    title: String,
    message: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    dismissLabel: String = "取消",
    destructive: Boolean = false,
    liquidButtons: Boolean = true,
) {
    GlassDialog(onDismiss = onDismiss, liquidButtons = liquidButtons) {
        val palette = LocalPalette.current
        // Named for TalkBack the way [OverlayHeader] names its dialog; confirmations opened untitled.
        val paneTitle = LocalDialogPaneTitle.current
        if (paneTitle != null) SideEffect { paneTitle.value = title }
        Text(title, style = AppTypography.section.strong, color = palette.text)
        Spacer(Modifier.height(Dimens.space.sm))
        Text(
            message,
            style = AppTypography.body.regular.copy(lineHeight = 21.sp),
            color = palette.body,
        )
        OverlayButtonRow(
            dismissLabel = dismissLabel,
            confirmLabel = confirmLabel,
            onDismiss = onDismiss,
            onConfirm = overlayAction(onConfirm),
            confirmTone =
                if (destructive) {
                    OverlayButtonTone.Destructive
                } else {
                    OverlayButtonTone.Primary
                },
        )
    }
}

val OverlayOptionSpacing: Dp = Dimens.space.sm

/** Selected rows lift into a glass pane; explicit detail-page outlines retain their own appearance. */
@Composable
fun OverlayOptionRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    description: String? = null,
    destructive: Boolean = false,
    leadingContent: (@Composable () -> Unit)? = null,
    /**
     * [Role.RadioButton] for a choice among options. A row that *does* something — 关闭, 保存,
     * 刷新 — is a [Role.Button]; see [OverlayActionRow]. Announcing those as radio buttons made
     * TalkBack read 「关闭，单选按钮，未选中」.
     */
    role: Role = Role.RadioButton,
    selectionBorderColor: Color? = null,
    selectionBorderWidth: Dp = SelectionRingWidth,
) {
    val palette = LocalPalette.current
    val accent = LocalAccentColors.current
    val choice = role != Role.Button
    val selection =
        if (selected && !destructive && selectionBorderColor == null) rememberGlassSelectionStyle() else null
    val fill =
        when {
            destructive -> palette.errorContainer.copy(alpha = 0.52f)
            selected -> accent.container
            else -> palette.card2
        }
    val materialBorder = if (selected || destructive) null else palette.border
    val ink =
        when {
            destructive -> palette.error
            selection != null -> selection.contentColor
            selected -> accent.accent
            else -> palette.text
        }
    Row(
        modifier
            .dialogElementMotion(DialogElementRole.Option)
            .fillMaxWidth()
            .pressable(
                haptic = if (destructive) HapticSignal.Tap else HapticSignal.Select,
                role = role,
                focusShape = AppShapes.chip,
                onClick = onClick,
            ).then(if (choice) Modifier.semantics { this.selected = selected } else Modifier)
            .heightIn(min = MinTouchTarget)
            .then(
                if (selection != null) {
                    Modifier.glassSelection(style = selection)
                } else if (LocalOverlayLiquidButtons.current) {
                    Modifier.liquidGlass(
                        shape = AppShapes.chip,
                        fill = fill,
                        border = materialBorder,
                        over = palette.background,
                        sheen = if (selected || destructive) 0.72f else 0.62f,
                    )
                } else {
                    Modifier.flatGlass(AppShapes.chip, fill, materialBorder)
                },
            ).then(
                if (selected && selection == null) {
                    Modifier.border(
                        selectionBorderWidth,
                        selectionBorderColor ?: glassControlHighlight(accent, palette.isDark),
                        AppShapes.chip,
                    )
                } else {
                    Modifier
                },
            ).padding(horizontal = Dimens.cardGap, vertical = Dimens.space.md),
        horizontalArrangement = Arrangement.spacedBy(Dimens.space.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leadingContent?.invoke()
        Column(Modifier.weight(1f)) {
            Text(
                label,
                style =
                    if (selected || destructive) {
                        AppTypography.body.strong
                    } else {
                        AppTypography.body.medium
                    },
                color = ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (description != null) {
                Spacer(Modifier.height(Dimens.space.xs))
                Text(
                    description,
                    style = AppTypography.caption.regular,
                    color = selection?.contentColor ?: palette.sub2,
                )
            }
        }
        Box(
            Modifier
                .size(CheckBadgeSize)
                .lightOnChange(selected, LightEffect.Converge, emitWhen = selected && !destructive),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) {
                Box(
                    Modifier.size(CheckBadgeSize).then(
                        if (selection != null) {
                            Modifier.border(0.75.dp, selection.rimTop, CircleShape)
                        } else {
                            Modifier.clip(CircleShape).background(accent.accent)
                        },
                    ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        AppIcons.Check,
                        contentDescription = null,
                        tint = selection?.contentColor ?: accent.onAccent,
                        modifier = Modifier.size(CheckGlyphSize),
                    )
                }
            }
        }
    }
}

/**
 * A row that does something rather than choosing something — 关闭, 保存, 刷新元数据. Same body
 * as [OverlayOptionRow]; announced as a button and never as 「未选中」.
 */
@Composable
fun OverlayActionRow(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    description: String? = null,
    destructive: Boolean = false,
    leadingContent: (@Composable () -> Unit)? = null,
) {
    OverlayOptionRow(
        label = label,
        selected = false,
        onClick = onClick,
        modifier = modifier,
        description = description,
        destructive = destructive,
        leadingContent = leadingContent,
        role = Role.Button,
    )
}
