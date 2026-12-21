package com.yfuse.app

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.yfuse.app.RootComponent.Tab
import com.yfuse.core.designsystem.AppIcons
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.BackdropState
import com.yfuse.core.designsystem.Dimens
import com.yfuse.core.designsystem.HapticSignal
import com.yfuse.core.designsystem.LocalAccentColors
import com.yfuse.core.designsystem.LocalAccessibilityOptions
import com.yfuse.core.designsystem.LocalHaptics
import com.yfuse.core.designsystem.LocalMotionBudget
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.LocalPulseSweepEnabled
import com.yfuse.core.designsystem.LocalRouteVisible
import com.yfuse.core.designsystem.MinTouchTarget
import com.yfuse.core.designsystem.Motion
import com.yfuse.core.designsystem.MotionAction
import com.yfuse.core.designsystem.MotionPulse
import com.yfuse.core.designsystem.SearchDockOrigin
import com.yfuse.core.designsystem.attentionSweep
import com.yfuse.core.designsystem.calmMotion
import com.yfuse.core.designsystem.drawLensIsland
import com.yfuse.core.designsystem.drawMotionSweep
import com.yfuse.core.designsystem.drawPhaseLight
import com.yfuse.core.designsystem.floatingLightEnabled
import com.yfuse.core.designsystem.lightPool
import com.yfuse.core.designsystem.liquidMotionEnabled
import com.yfuse.core.designsystem.liquidNavigationGlass
import com.yfuse.core.designsystem.liquidOutline
import com.yfuse.core.designsystem.navigationGlass
import com.yfuse.core.designsystem.pathBackdropBlurOrigin
import com.yfuse.core.designsystem.pressable
import com.yfuse.core.designsystem.rememberLiquidNavigationGlass
import com.yfuse.core.designsystem.rememberPhaseLightCount
import com.yfuse.core.designsystem.rememberRouteVisibility
import com.yfuse.core.designsystem.searchDockSource
import kotlinx.coroutines.flow.first
import kotlin.math.roundToInt
import com.yfuse.core.designsystem.ThemeIcon as Icon
import com.yfuse.core.designsystem.ThemeText as Text

/** 搜索 as the collapsed key carries it, while the search page is where the user is. */
private val searchKeyItem = TabItem(Tab.Search, "搜索", AppIcons.SearchTab)

/** The glyph box inside a tab cell, and the glyph inside it — see [LiquidGlassTabIcon]. */
private val DockIconBox = 34.dp
private val DockIconGlyph = 25.dp

/** What is left of [Dimens.tabBarHeight] around the glyph box and one caption line at 1× type. */
private val DockVerticalPadding = 3.dp

/** 静息's dock travel: the few dp its pages move, enough to say where the bar went. */
internal val CalmDockTravel = 8.dp

/**
 * The dock's height: [Dimens.tabBarHeight], or as tall as the glyph and its caption need.
 *
 * 52dp holds a 34dp glyph box and one caption line at the default font scale. Under 大号文字
 * on top of a large system font the caption line alone grows past what is left, and a fixed
 * height clipped the label. The density read here is the theme's, so both scales are in it.
 */
@Composable
private fun isDockLargeText(): Boolean =
    LocalAccessibilityOptions.current.largeText || LocalDensity.current.fontScale >= 1.3f

@Composable
internal fun dockHeight(): Dp {
    if (!isDockLargeText()) return maxOf(Dimens.tabBarHeight, MinTouchTarget)
    val captionLine =
        with(LocalDensity.current) {
            AppTypography.caption.regular.lineHeight
                .toDp()
        }
    return dockHeight(captionLine)
}

internal fun dockHeight(captionLine: Dp): Dp =
    maxOf(Dimens.tabBarHeight, DockIconBox + captionLine + DockVerticalPadding)

/**
 * The bottom furniture: the three destinations in a capsule, and 搜索 as its own round key at
 * the end of the row — one tap away wherever the row is open.
 *
 * Two shapes for one row. Expanded, the tabs fill a capsule and search is a circle at its end.
 * Collapsed, the whole row is one key carrying the icon of wherever the user is — enough to say
 * "navigation lives here" without spending a bar's worth of screen on destinations nobody is
 * looking at while reading — and tapping it brings the row back. 搜索 collapses with the tabs:
 * it is one body with them, and comes apart from it only as the row opens out.
 *
 * With the liquid on (see [DockLiquid]) every change of shape is liquid: rising onto a root page
 * or expanding, the row is one capsule that 搜索 grows out of; collapsing, 搜索 flows back into
 * the capsule before it contracts. For those frames the two panes hand their glass to the liquid
 * drawn behind the row, and take it back once it rests. Leaving is what it always was.
 */
@Composable
internal fun BottomNavigationDock(
    active: Tab,
    collapsed: Boolean,
    onSelect: (Tab) -> Unit,
    onExpand: () -> Unit,
    onSearch: () -> Unit,
    backdrop: BackdropState,
    modifier: Modifier = Modifier,
    /** Changes to a non-null value when something arrives for the user — a 一起看 invite. */
    cueKey: Any? = null,
    activeSessionHalo: Boolean = false,
    onLongPressTab: ((Tab) -> Unit)? = null,
) {
    val height = dockHeight()
    val palette = LocalPalette.current
    val accent = LocalAccentColors.current
    val reduceMotion = LocalAccessibilityOptions.current.reduceMotion
    val calm = calmMotion()
    val lowMotionBudget = LocalMotionBudget.current.reduced
    val liquidMotion = liquidMotionEnabled()
    val tiltEnabled =
        !LocalAccessibilityOptions.current.opaqueGlass &&
            !reduceMotion &&
            !calm &&
            !lowMotionBudget &&
            !collapsed &&
            LocalRouteVisible.current
    val tiltX = rememberDockTiltX(enabled = tiltEnabled)
    var reselectTick by remember { mutableStateOf(0) }
    val reselectDip =
        remember {
            androidx.compose.animation.core
                .Animatable(0f)
        }
    LaunchedEffect(reselectTick) {
        if (reselectTick > 0 && !reduceMotion && !calm) {
            reselectDip.snapTo(1f)
            reselectDip.animateTo(
                0f,
                androidx.compose.animation.core.spring(
                    dampingRatio = 0.76f,
                    stiffness = androidx.compose.animation.core.Spring.StiffnessMedium,
                ),
            )
        }
    }
    // Composed afresh each time the dock enters, so every entrance starts as one capsule.
    val liquid =
        remember {
            DockLiquid(
                armed = if (liquidMotion && !collapsed) DockLiquidMove.Enter else null,
                collapsed = collapsed,
            )
        }
    val routeVisible = rememberRouteVisibility()
    LaunchedEffect(liquid) {
        if (liquid.clock.move != DockLiquidMove.Enter) return@LaunchedEffect
        // At launch the dock is composed behind the splash: 搜索 buds once the app is on screen —
        // unless a collapse has taken the dock over meanwhile.
        snapshotFlow { routeVisible.value }.first { it }
        if (liquid.clock.move != DockLiquidMove.Enter || liquid.clock.elapsed > 0f) return@LaunchedEffect
        liquid.clock.play(DockLiquidMove.Enter, DockLiquidMove.Enter.durationMs)
    }
    val latestLiquidMotion by rememberUpdatedState(liquidMotion)
    val wasCollapsed = remember { booleanArrayOf(collapsed) }
    LaunchedEffect(collapsed) {
        if (wasCollapsed[0] == collapsed) return@LaunchedEffect
        wasCollapsed[0] = collapsed
        val clock = liquid.clock
        val move = clock.move
        when {
            // Without the liquid the panes change shape themselves: the capsule's spring, 搜索's fade.
            !latestLiquidMotion -> {
                clock.rest()
                liquid.keyShown = collapsed
            }
            !collapsed -> {
                liquid.keyShown = false
                when (move) {
                    null -> {
                        clock.arm(DockLiquidMove.Expand)
                        clock.runTo(DockLiquidMove.Expand.durationMs.toFloat())
                    }
                    // A collapse overtaken halfway goes back the way it came: 搜索 flows out again.
                    DockLiquidMove.Collapse -> clock.runTo(0f)
                    else -> clock.runTo(move.durationMs.toFloat())
                }
            }
            move == DockLiquidMove.Expand -> {
                // An expand overtaken halfway goes back the way it came: 搜索 flows in, then the key.
                if (clock.elapsed > DOCK_GATHER_MS) clock.runTo(DOCK_GATHER_MS.toFloat(), holdLastFrame = true)
                liquid.keyShown = true
                clock.runTo(0f)
            }
            move == DockLiquidMove.Enter -> {
                // Still rising: it arrives first, then collapses from rest.
                clock.runTo(DockLiquidMove.Enter.durationMs.toFloat(), holdLastFrame = true)
                liquid.collapse()
            }
            else -> liquid.collapse(fromMs = if (move == DockLiquidMove.Collapse) clock.elapsed else 0f)
        }
    }
    val liquidDrawing = liquid.drawing
    val glass = rememberLiquidNavigationGlass(backdrop)
    val density = LocalDensity.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val dockMaxWidth = if (LocalWideWindow.current) 560.dp else 520.dp
    Row(
        modifier
            .widthIn(max = dockMaxWidth)
            .fillMaxWidth()
            .padding(horizontal = Dimens.tabBarInset)
            .padding(bottom = Dimens.tabBarInset)
            .height(height)
            .onSizeChanged {
                liquid.metrics =
                    DockLiquidMetrics(
                        width = it.width / density.density,
                        height = it.height / density.density,
                        gap = Dimens.tabBarInset.value,
                    )
            }.pathBackdropBlurOrigin(glass.blur)
            // Behind both panes while the dock shows: the capsule and 搜索 as one body.
            .drawBehind {
                val frame = liquid.frame() ?: return@drawBehind
                val metrics = liquid.metrics ?: return@drawBehind
                val segments = liquidOutline(frame.bodies(metrics), 0f, metrics.width, metrics.radius * 1.5f)
                // Laid out from the right under RTL, where the capsule is on the right.
                liquid.paths.update(
                    segments,
                    scale = if (rtl) -density.density else density.density,
                    axisY = size.height / 2f,
                    originX = if (rtl) size.width else 0f,
                )
                with(glass) { drawGlass(liquid.paths) }
            }
            // One accent sweep across the dock as the invite lands, before its sheet opens:
            // the bar is where the user is looking, and it is the surface the invite belongs to.
            .attentionSweep(cueKey)
            .graphicsLayer {
                translationY = reselectDip.value * 1.5.dp.toPx()
            },
        // The gap between the capsule and 搜索 is the same token as the margin to the screen
        // edge, so the three spaces across the row read as one rhythm.
        horizontalArrangement = Arrangement.spacedBy(Dimens.tabBarInset),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BoxWithConstraints(Modifier.weight(1f)) {
            val expandedWidth = maxWidth
            val paneWidth =
                animateDpAsState(
                    targetValue = if (collapsed) height else maxWidth,
                    // The liquid owns every change of shape, so the pane is at its new width at once.
                    animationSpec = Motion.dockWidth(reduceMotion || liquidMotion),
                    label = "navigationDockWidth",
                )
            // Under the liquid the pane spans the row and is clipped to the liquid's capsule; it
            // takes its own width back together with its glass, in the same frame.
            val dockWidth =
                remember(liquid, paneWidth, expandedWidth) {
                    derivedStateOf { if (liquid.drawing) expandedWidth else paneWidth.value }
                }
            // A single continuous lens changes width; content fades inside its clipped bounds.
            // The fixed outer slot keeps search still, including when a fling is interrupted.
            AnimatedContent(
                // Collapsing, the tabs stay up until 搜索 has flowed into the capsule — see [DockLiquid.keyShown].
                targetState = liquid.keyShown,
                modifier =
                    Modifier
                        .dockActiveSessionHalo(
                            active = activeSessionHalo && !collapsed,
                            accent = accent.accent,
                            reduceMotion = reduceMotion,
                        ).then(
                            if (liquidDrawing) {
                                Modifier.clipToLiquidCapsule(liquid, rtl)
                            } else {
                                Modifier.navigationGlass(backdrop, CircleShape)
                            },
                        ).dockGyroSpecularSheen(
                            tiltX = tiltX,
                            dark = palette.isDark,
                            enabled = tiltEnabled,
                        ).navigationDockViewport(dockWidth, expandedWidth),
                contentAlignment = Alignment.CenterStart,
                transitionSpec = {
                    val duration = if (reduceMotion) 0 else Motion.EMPHASIZED
                    val quick = if (reduceMotion) 0 else Motion.QUICK
                    val arriving =
                        fadeIn(Motion.tween(duration)) + scaleIn(Motion.tween(duration), initialScale = 0.96f)
                    val leaving =
                        fadeOut(Motion.tween(quick)) + scaleOut(Motion.tween(quick), targetScale = 0.98f)
                    (arriving togetherWith leaving).using(null)
                },
                label = "navigationDockContent",
            ) { isCollapsed ->
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
                    if (isCollapsed) {
                        CollapsedNavButton(active = active, diameter = height, onClick = onExpand)
                    } else {
                        GlassTabBar(
                            active = active,
                            onSelect = { tab ->
                                if (tab == active) reselectTick++
                                onSelect(tab)
                            },
                            backdrop = backdrop,
                            modifier =
                                Modifier
                                    .wrapContentWidth(Alignment.Start, unbounded = true)
                                    .requiredWidth(expandedWidth),
                            height = height,
                            drawShell = false,
                            dockLiquid = liquid,
                            reselectTick = reselectTick,
                            onLongPressTab = onLongPressTab,
                        )
                    }
                }
            }
        }
        // 搜索 is inside the collapsed key. The liquid takes it in and lets it out; without the
        // liquid it fades with the capsule, quickly going and at the tabs' pace coming back.
        val searchShown =
            animateFloatAsState(
                targetValue = if (collapsed) 0f else 1f,
                animationSpec =
                    when {
                        reduceMotion || liquidMotion -> snap()
                        collapsed -> Motion.tween(Motion.QUICK)
                        else -> Motion.tween(Motion.EMPHASIZED)
                    },
                label = "dockSearchShown",
            )
        SearchButton(
            selected = active == Tab.Search,
            backdrop = backdrop,
            diameter = height,
            onClick = {
                if (active == Tab.Search) reselectTick++
                onSearch()
            },
            dockLiquid = liquid,
            inKey = collapsed,
            shown = searchShown,
            tiltX = tiltX,
            onLongClick = onLongPressTab?.let { cb -> { cb(Tab.Search) } },
            reselectTick = if (active == Tab.Search) reselectTick else 0,
        )
    }
}

/** Content inside the capsule stays inside it, wherever the liquid has the capsule's right edge this frame. */
private fun Modifier.clipToLiquidCapsule(
    liquid: DockLiquid,
    rtl: Boolean,
): Modifier =
    drawWithContent {
        val right = liquid.frame()?.capsuleRight?.times(density)
        if (right == null) {
            drawContent()
        } else if (rtl) {
            clipRect(left = size.width - right) { this@drawWithContent.drawContent() }
        } else {
            clipRect(right = right) { this@drawWithContent.drawContent() }
        }
    }

/** Measure tab content once at its resting width; animation only changes the surrounding clipped viewport. */
internal fun Modifier.navigationDockViewport(
    animatedWidth: State<Dp>,
    expandedWidth: Dp,
): Modifier =
    layout { measurable, constraints ->
        val fullWidth = expandedWidth.roundToPx().coerceIn(constraints.minWidth, constraints.maxWidth)
        val content = measurable.measure(constraints.copy(minWidth = fullWidth, maxWidth = fullWidth))
        // The width clock is deliberately read during layout, never while composing the tab buttons.
        val visibleWidth = animatedWidth.value.roundToPx().coerceIn(constraints.minWidth, fullWidth)
        layout(visibleWidth, content.height) { content.placeRelative(0, 0) }
    }

/**
 * The bar contracted to one key — the glyph of wherever the user is, 搜索 included now that it
 * collapses with the tabs, and a way back to the rest.
 */
@Composable
private fun CollapsedNavButton(
    active: Tab,
    diameter: Dp,
    onClick: () -> Unit,
) {
    val accent = LocalAccentColors.current
    val tabs = LocalNavigationTabs.current
    val item = tabs.firstOrNull { it.tab == active } ?: searchKeyItem.takeIf { active == Tab.Search } ?: tabs.first()
    Box(
        Modifier
            .size(diameter)
            .pressable(
                pressedScale = 0.96f,
                haptic = HapticSignal.Select,
                onClickLabel = "展开导航栏",
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        LiquidGlassTabIcon(item = item, tint = accent.accent, description = item.label)
    }
}

/**
 * 搜索 — a circle of the same material at the end of the row.
 *
 * Round where the tabs are a capsule, because it is not one of them: it does not hold a
 * position in the app, it takes you out of wherever you are and hands you back somewhere
 * else. It is as tall as the capsule beside it — see [dockHeight].
 *
 * Its resting state is the same ink as the tabs, at full size. It used to be grey and
 * shrunk like an unselected tab, which is the language of "not where you are" — but
 * search is not a place, it is an action that is always available, and it should look it.
 * Only while the search page is open does it take the accent and an island of its own.
 *
 * While the dock moves as liquid its pane is the drop growing out of the capsule or flowing
 * back into it: the key stays where it is to be tapped, and the island and magnifier ride the
 * drop, the magnifier coming into focus as the drop lands and going first as it leaves.
 *
 * [inKey]: the dock has collapsed into one key and 搜索 is inside it — out of sight, out of
 * reach and out of TalkBack's order until the row opens out again. [shown] is how much of it
 * there is while the liquid is not drawing it.
 */
@Composable
private fun SearchButton(
    selected: Boolean,
    backdrop: BackdropState,
    diameter: Dp,
    onClick: () -> Unit,
    dockLiquid: DockLiquid? = null,
    inKey: Boolean = false,
    shown: State<Float>? = null,
    tiltX: State<Float>? = null,
    onLongClick: (() -> Unit)? = null,
    reselectTick: Int = 0,
) {
    val palette = LocalPalette.current
    val accent = LocalAccentColors.current
    val reduceMotion = LocalAccessibilityOptions.current.reduceMotion
    val liquid = liquidNavigationGlass()
    val navigationGlass = navigationGlassVisuals(palette, accent)
    val drawShell = dockLiquid?.drawing != true
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val tint by animateColorAsState(
        targetValue = if (selected) accent.accent else palette.text,
        animationSpec = Motion.settle<Color>(reduceMotion),
        label = "searchTint",
    )
    val searchLit = floatingLightEnabled()
    val islandAlphaState =
        animateFloatAsState(
            targetValue = if (selected) 1f else 0f,
            animationSpec = Motion.settle<Float>(reduceMotion),
            label = "searchIsland",
        )
    val calm = calmMotion()
    val lowMotionBudget = LocalMotionBudget.current.reduced
    val searchMotionEnabled = !reduceMotion && !calm && !lowMotionBudget && LocalRouteVisible.current
    // Expressive magnifier wiggle on select / reselect.
    val wiggle =
        remember {
            androidx.compose.animation.core
                .Animatable(0f)
        }
    LaunchedEffect(selected, reselectTick, searchMotionEnabled) {
        if ((selected || reselectTick > 0) && searchMotionEnabled) {
            try {
                wiggle.snapTo(0f)
                wiggle.animateTo(-8f, Motion.tween(Motion.SEARCH_WIGGLE_OUT))
                wiggle.animateTo(
                    0f,
                    androidx.compose.animation.core.spring(
                        dampingRatio = 0.74f,
                        stiffness = androidx.compose.animation.core.Spring.StiffnessMedium,
                    ),
                )
            } finally {
                if (wiggle.value != 0f) wiggle.snapTo(0f)
            }
        } else if (wiggle.value != 0f) {
            wiggle.snapTo(0f)
        }
    }
    Box(
        Modifier
            .size(diameter)
            .graphicsLayer { alpha = if (dockLiquid?.drawing == true) 1f else (shown?.value ?: 1f) }
            .then(if (inKey) Modifier.clearAndSetSemantics {} else Modifier)
            .searchDockSource()
            // Inside the key it has no press node at all, not a disabled one: that still took the
            // finger, and the dock is over the page, so a tap or a drag that began where 搜索 had
            // been never reached the page. It stays laid out, since the row and the liquid are
            // measured against it.
            .then(
                if (inKey) {
                    Modifier
                } else {
                    Modifier.pressable(
                        pressedScale = 0.96f,
                        haptic = HapticSignal.Select,
                        role = Role.Tab,
                        onClickLabel = "搜索",
                        onLongClickLabel = "搜索快捷操作",
                        onLongClick = onLongClick,
                        onClick = {
                            if (!selected) SearchDockOrigin.begin()
                            onClick()
                        },
                    )
                },
            ).semantics(mergeDescendants = true) { this.selected = selected }
            .then(if (drawShell) Modifier.navigationGlass(backdrop, CircleShape) else Modifier)
            .then(
                if (tiltX != null && !inKey) {
                    Modifier.dockGyroSpecularSheen(tiltX = tiltX, dark = palette.isDark, enabled = searchMotionEnabled)
                } else {
                    Modifier
                },
            ).dockReselectRipple(reselectTick = reselectTick, accent = accent.accent, reduceMotion = reduceMotion)
            .graphicsLayer {
                val frame = dockLiquid?.frame() ?: return@graphicsLayer
                translationX = frame.dropShift * density * if (rtl) -1f else 1f
                scaleX = frame.dropScale
                scaleY = frame.dropScale
            }.drawBehind {
                val shown = islandAlphaState.value * (dockLiquid?.frame()?.glyph ?: 1f)
                if (shown <= 0f) return@drawBehind
                // The island sits just inside the rim, as the tab pill sits inside the bar.
                val inset = SEARCH_ISLAND_INSET.toPx()
                val rect = Rect(inset, inset, size.width - inset, size.height - inset)
                if (searchLit) lightPool(accent.accent, rect.center, rect.width * 0.58f, 0.32f * shown)
                if (liquid) {
                    drawLensIsland(rect, dark = palette.isDark, accent = accent.accent, alpha = shown)
                } else {
                    val selection = navigationGlass.selection
                    drawRoundRect(
                        color = selection.copy(alpha = selection.alpha * shown),
                        topLeft = rect.topLeft,
                        size = rect.size,
                        cornerRadius = CornerRadius(rect.height / 2f),
                    )
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            AppIcons.SearchTab,
            contentDescription = "搜索",
            tint = tint,
            modifier =
                Modifier.size(26.dp).graphicsLayer {
                    rotationZ = wiggle.value
                    // Shape first, content after: smooth scale + alpha focus avoids per-frame
                    // RenderEffect BlurEffect recompilation on mid-range GPUs.
                    val frame = dockLiquid?.frame() ?: return@graphicsLayer
                    alpha = frame.glyph * (0.35f + 0.65f * frame.glyphFocus)
                    scaleX = SEARCH_GLYPH_FOCUS_FROM + (1f - SEARCH_GLYPH_FOCUS_FROM) * frame.glyphFocus
                    scaleY = scaleX
                },
        )
    }
}

/**
 * `.tabbar` — 浮层: left/right 14, bottom 14, [dockHeight] tall, a full capsule, items spaced
 * `space-around`. The material is the navigation lens — see `Modifier.navigationGlass`.
 *
 * §3 fixes the bottom stack as 内容 → 迷你播放器 → tab bar, with the mini player sharing
 * the horizontal inset so the two read as one continuous overlay.
 */
@Composable
internal fun GlassTabBar(
    active: Tab,
    onSelect: (Tab) -> Unit,
    backdrop: BackdropState,
    modifier: Modifier = Modifier,
    height: Dp = dockHeight(),
    /** False inside the dock, whose viewport or liquid draws the pane instead. */
    drawShell: Boolean = true,
    /** While the dock shows as liquid, the destination cells follow the capsule's right edge. */
    dockLiquid: DockLiquid? = null,
    reselectTick: Int = 0,
    onLongPressTab: ((Tab) -> Unit)? = null,
) {
    val palette = LocalPalette.current
    val accent = LocalAccentColors.current
    // 静息: the pill takes its new place without travelling or stretching.
    val reduceMotion = LocalAccessibilityOptions.current.reduceMotion || calmMotion()
    val liquid = liquidNavigationGlass()
    val navigationGlass = navigationGlassVisuals(palette, accent)
    // -1 while 搜索 is open: it is not one of the cells any more, so the pill has nowhere to
    // be and is not drawn rather than parking under 首页 and claiming the user is there.
    val tabs = LocalNavigationTabs.current
    MotionPulse(MotionAction.Tab, active)
    val selectedIndex = tabs.indexOfFirst { it.tab == active }
    val illuminated = floatingLightEnabled()
    val hasSelection = selectedIndex >= 0
    val enhanced = LocalPulseSweepEnabled.current && !reduceMotion
    val highlights = !LocalAccessibilityOptions.current.opaqueGlass && !reduceMotion
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val liquidMotion =
        if (enhanced) {
            rememberLiquidTabMotion(selectedIndex, tabs.size, reduceMotion) { onSelect(tabs[it].tab) }
        } else {
            null
        }
    val haptics = LocalHaptics.current
    val lensCenterIndex =
        remember(liquidMotion) {
            derivedStateOf {
                if (liquidMotion == null) {
                    selectedIndex.toFloat()
                } else {
                    (liquidMotion.left.value + liquidMotion.right.value) / 2f - 0.5f
                }
            }
        }
    val hoveredDragCell by remember(liquidMotion) {
        derivedStateOf {
            if (liquidMotion?.dragging ==
                true
            ) {
                lensCenterIndex.value.roundToInt().coerceIn(0, (tabs.size - 1).coerceAtLeast(0))
            } else {
                -1
            }
        }
    }
    LaunchedEffect(hoveredDragCell) {
        if (hoveredDragCell >= 0) haptics.play(HapticSignal.Tick)
    }
    // Keep the resting selection round; only the liquid lens stretches in transit.
    val defaultMotion = if (enhanced) null else rememberDefaultTabMotion(selectedIndex, reduceMotion)
    val phaseMoving by remember(liquidMotion?.sweep, liquidMotion?.dragging) {
        derivedStateOf { liquidMotion?.dragging == true || (liquidMotion?.sweep?.value ?: 1f) < 1f }
    }
    val phaseLights = rememberPhaseLightCount(!liquid && phaseMoving)
    val indicatorAlpha =
        animateFloatAsState(
            targetValue = if (hasSelection) 1f else 0f,
            animationSpec =
                if (reduceMotion) {
                    snap()
                } else {
                    tween(Motion.QUICK, easing = Motion.Curve)
                },
            label = "tabIndicatorAlpha",
        )
    Row(
        modifier
            .fillMaxWidth()
            // One selectable group lets screen readers announce each cell's position.
            .selectableGroup()
            .then(liquidMotion?.gestures ?: Modifier)
            .height(height)
            // A true capsule rather than a rounded rectangle, so the shell stays soft at the
            // taller bar height.
            .then(if (drawShell) Modifier.navigationGlass(backdrop, CircleShape) else Modifier)
            // After the material and before the buttons: the island belongs to the glass, not
            // over the icons.
            .drawBehind {
                if (indicatorAlpha.value <= 0f) return@drawBehind
                // While the dock shows as liquid, the cells follow the capsule's right edge.
                val span = dockLiquid?.frame()?.tabSpan?.times(density) ?: size.width
                val cell = span / tabs.size
                // The springs report logical cell edges; draw the lens in physical pixels.
                val bounds =
                    tabIndicatorBounds(
                        rawLeft = liquidMotion?.left?.value ?: checkNotNull(defaultMotion).left.value,
                        rawRight = liquidMotion?.right?.value ?: checkNotNull(defaultMotion).right.value,
                        tabCount = tabs.size,
                        maxScale = if (enhanced) 1.8f else TAB_PILL_MAX_SCALE,
                    )
                val diameter = minOf(size.height - 8.dp.toPx(), cell * TAB_PILL_WIDTH_FRACTION).coerceAtLeast(0f)
                if (diameter <= 0f) return@drawBehind
                val stretch = liquidLensStretch(bounds.width, liquid && highlights && liquidMotion != null)
                val pillWidth = (diameter * stretch).coerceAtMost(size.width)
                val pillHeight = diameter
                val logicalCenter = cell * (bounds.left + bounds.width / 2f)
                val center = if (rtl) size.width - logicalCenter else logicalCenter
                val left = (center - pillWidth / 2f).coerceIn(0f, (size.width - pillWidth).coerceAtLeast(0f))
                val top = (size.height - pillHeight) / 2f
                val alpha = indicatorAlpha.value.coerceIn(0f, 1f)
                if (illuminated) {
                    lightPool(
                        accent.accent,
                        androidx.compose.ui.geometry
                            .Offset(center, top + pillHeight * 0.78f),
                        pillWidth * 0.64f,
                        alpha * 0.38f,
                        pillHeight / pillWidth.coerceAtLeast(1f) * 0.7f,
                    )
                }
                if (liquid) {
                    drawLensIsland(
                        rect = Rect(left, top, left + pillWidth, top + pillHeight),
                        dark = palette.isDark,
                        accent = accent.accent,
                        alpha = alpha,
                        edgeLight =
                            if (liquidMotion != null && highlights) {
                                val light =
                                    if (liquidMotion.dragging) {
                                        (stretch - 1f) * 12f
                                    } else {
                                        1f -
                                            liquidMotion.sweep.value
                                    }
                                if (liquidMotion.leadingRight) light else -light
                            } else {
                                0f
                            },
                    )
                } else {
                    val selection = navigationGlass.selection
                    drawRoundRect(
                        color = selection.copy(alpha = selection.alpha * alpha),
                        topLeft = Offset(left, top),
                        size =
                            androidx.compose.ui.geometry
                                .Size(pillWidth, pillHeight),
                        cornerRadius = CornerRadius(pillHeight / 2f),
                    )
                }
                if (liquidMotion != null && highlights && !liquid) {
                    drawMotionSweep(
                        Rect(left, top, left + pillWidth, top + pillHeight),
                        accent.accent,
                        liquidMotion.sweep.value,
                        alpha,
                    )
                    drawPhaseLight(
                        Rect(left, top, left + pillWidth, top + pillHeight),
                        if (liquidMotion.dragging) 0.5f else liquidMotion.sweep.value,
                        phaseLights,
                        palette.text,
                        trail = true,
                    )
                }
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        tabs.forEachIndexed { index, item ->
            val isSelected = active == item.tab
            val hoverScaleProvider =
                remember(index, reduceMotion, lensCenterIndex, liquidMotion) {
                    {
                        if (reduceMotion) {
                            1f
                        } else {
                            dockLensHoverScale(
                                tabIndex = index,
                                lensCenterIndex = lensCenterIndex.value,
                                dragging = liquidMotion?.dragging == true,
                            )
                        }
                    }
                }
            TabButton(
                item = item,
                selected = isSelected,
                onClick = { onSelect(item.tab) },
                onLongClick =
                    onLongPressTab
                        ?.takeIf { item.tab == Tab.Servers || item.tab == Tab.Watching }
                        ?.let { cb -> { cb(item.tab) } },
                reselectTick = if (isSelected) reselectTick else 0,
                hoverScale = hoverScaleProvider,
                // Where the liquid capsule has this tab's cell this frame: from a quarter of the
                // whole row, closing up behind the capsule's retreating edge.
                modifier =
                    if (dockLiquid == null) {
                        Modifier
                    } else {
                        Modifier.graphicsLayer {
                            val span = dockLiquid.frame()?.tabSpan ?: return@graphicsLayer
                            val shift = (index + 0.5f) * (span * density / tabs.size - size.width)
                            translationX = if (rtl) -shift else shift
                        }
                    },
            )
        }
    }
}

/** Each icon tab owns its complete touch target and an accessible name. */
@Composable
private fun RowScope.TabButton(
    item: TabItem,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    reselectTick: Int = 0,
    hoverScale: () -> Float = { 1f },
) {
    val palette = LocalPalette.current
    val accent = LocalAccentColors.current
    val reduceMotion = LocalAccessibilityOptions.current.reduceMotion
    // Unselected tabs are the page's ink, not a grey: the glyphs are silhouettes now and
    // have to hold their own over artwork. Crossfading the tint puts it on the same spring
    // as the island sliding underneath, so the two halves of one transition stay together.
    val tint by animateColorAsState(
        targetValue = if (selected) accent.accent else palette.text,
        animationSpec = Motion.settle<Color>(reduceMotion),
        label = "tabTint",
    )

    val largeLabel = isDockLargeText() && selected
    val tabShape = if (largeLabel) RoundedCornerShape(10.dp) else CircleShape
    Column(
        modifier =
            Modifier
                .weight(1f)
                .then(modifier)
                .fillMaxHeight()
                .heightIn(min = MinTouchTarget)
                .clip(tabShape)
                .dockReselectRipple(reselectTick = reselectTick, accent = accent.accent, reduceMotion = reduceMotion)
                // This was `clickable(indication = null)` with nothing put back, so the one
                // control every session touches most had no press feedback at all.
                .pressable(
                    focusShape = tabShape,
                    pressedScale = 0.96f,
                    haptic = HapticSignal.Select,
                    // Without this every tab was announced as an unlabelled clickable region.
                    role = Role.Tab,
                    onLongClickLabel = "${item.label}快捷操作",
                    onLongClick = onLongClick,
                    onClick = onClick,
                ).semantics(mergeDescendants = true) {
                    this.selected = selected
                    contentDescription = item.label
                },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        LiquidGlassTabIcon(
            item = item,
            tint = tint,
            selected = selected,
            reselectTick = reselectTick,
            hoverScale = hoverScale,
            captioned = largeLabel,
        )
        if (largeLabel) {
            BoxWithConstraints {
                val style = AppTypography.caption.strong
                val available =
                    with(LocalDensity.current) {
                        ((maxWidth - 4.dp).coerceAtLeast(1.dp) / item.label.length.coerceAtLeast(1)).toSp()
                    }
                Text(
                    item.label,
                    style =
                        style.copy(
                            fontSize =
                                if (style.fontSize.value <=
                                    available.value
                                ) {
                                    style.fontSize
                                } else {
                                    available
                                },
                        ),
                    color = tint,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * A tab glyph in its optical box.
 *
 * The glyphs are silhouettes, so there is nothing for the material to do here beyond the
 * tint: the holes cut through them show the lens underneath. Inactive glyphs keep their
 * full optical size; selection adds a restrained spring scale, one-dp lift, and per-tab
 * micro-narrative motion (clock rewind spin, server rack pulse, home/library bounce).
 */
@Composable
private fun LiquidGlassTabIcon(
    item: TabItem,
    tint: Color,
    selected: Boolean = false,
    /** Only where no caption names the glyph — the collapsed key. */
    description: String? = null,
    reselectTick: Int = 0,
    hoverScale: () -> Float = { 1f },
    captioned: Boolean = false,
) {
    // No lift-and-settle on the selected glyph under 静息 either.
    val reduceMotion = LocalAccessibilityOptions.current.reduceMotion || calmMotion()
    val emphasisState =
        animateFloatAsState(
            targetValue = if (selected) 1f else 0f,
            animationSpec = Motion.tabIcon(reduceMotion),
            label = "tabSelectionScale",
        )
    val microRotation =
        remember {
            androidx.compose.animation.core
                .Animatable(0f)
        }
    val microBounce =
        remember {
            androidx.compose.animation.core
                .Animatable(0f)
        }
    LaunchedEffect(selected, reselectTick, reduceMotion) {
        if (!selected || reduceMotion) {
            if (microRotation.value != 0f) microRotation.snapTo(0f)
            if (microBounce.value != 0f) microBounce.snapTo(0f)
            return@LaunchedEffect
        }
        try {
            when (item.tab) {
                Tab.Watching -> {
                    microRotation.snapTo(0f)
                    microRotation.animateTo(-18f, Motion.tween(Motion.TAB_BOUNCE_SELECT))
                    microRotation.animateTo(
                        0f,
                        androidx.compose.animation.core.spring(
                            dampingRatio = 0.74f,
                            stiffness = androidx.compose.animation.core.Spring.StiffnessMedium,
                        ),
                    )
                }
                Tab.Servers -> {
                    microBounce.snapTo(0f)
                    microBounce.animateTo(1f, Motion.tween(Motion.TAB_BOUNCE_SELECT))
                    microBounce.animateTo(
                        0f,
                        androidx.compose.animation.core.spring(
                            dampingRatio = 0.74f,
                            stiffness = androidx.compose.animation.core.Spring.StiffnessMedium,
                        ),
                    )
                }
                else -> {
                    microBounce.snapTo(0f)
                    microBounce.animateTo(1f, Motion.tween(Motion.TAB_BOUNCE_RESELECT))
                    microBounce.animateTo(
                        0f,
                        androidx.compose.animation.core.spring(
                            dampingRatio = 0.76f,
                            stiffness = androidx.compose.animation.core.Spring.StiffnessMedium,
                        ),
                    )
                }
            }
        } finally {
            if (microRotation.value != 0f) microRotation.snapTo(0f)
            if (microBounce.value != 0f) microBounce.snapTo(0f)
        }
    }
    Box(
        Modifier.size(if (captioned) 24.dp else DockIconBox).graphicsLayer {
            val emphasis = emphasisState.value
            val bounceScale = if (item.tab == Tab.Servers) 0.06f * microBounce.value else 0.05f * microBounce.value
            val totalScale = (1f + 0.07f * emphasis + bounceScale) * hoverScale()
            scaleX = totalScale
            scaleY = totalScale
            rotationZ = microRotation.value
            val liftDp = if (item.tab == Tab.Servers) 0f else 1.5.dp.toPx() * microBounce.value
            translationY = if (reduceMotion) 0f else (-1.dp.toPx() * emphasis - liftDp)
        },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            item.icon,
            // The parent tab supplies its accessible name.
            contentDescription = description,
            tint = tint,
            modifier = Modifier.size(if (captioned) 20.dp else DockIconGlyph),
        )
    }
}

/** How far 搜索's island sits inside its rim, as the tab island sits inside the bar. */
private val SEARCH_ISLAND_INSET = 3.dp

/** 搜索's magnifier comes into focus from this scale and this blur as its drop lands. */
private const val SEARCH_GLYPH_FOCUS_FROM = 0.75f
private val SEARCH_GLYPH_BLUR = 5.dp
