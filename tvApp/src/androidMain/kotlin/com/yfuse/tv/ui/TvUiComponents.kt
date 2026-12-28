package com.yfuse.tv.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.offset
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.yfuse.core.designsystem.AppIcons
import com.yfuse.core.designsystem.DialogPresence
import com.yfuse.core.designsystem.Dimens
import com.yfuse.core.designsystem.FallbackImage
import com.yfuse.core.designsystem.GlassDialog
import com.yfuse.core.designsystem.LiftMenu
import com.yfuse.core.designsystem.LocalAccessibilityOptions
import com.yfuse.core.designsystem.Motion
import com.yfuse.core.designsystem.PosterCaption
import com.yfuse.core.designsystem.calmMotion
import com.yfuse.core.designsystem.cinemaActivationPulse
import com.yfuse.core.designsystem.cinemaConfirmation
import com.yfuse.core.designsystem.lightPool
import com.yfuse.core.designsystem.overlayAction
import com.yfuse.core.designsystem.overlayDismiss
import com.yfuse.tv.focus.FocusAnchor
import com.yfuse.tv.focus.FocusCandidate
import com.yfuse.tv.focus.FocusContext
import com.yfuse.tv.focus.FocusRepository
import com.yfuse.tv.focus.FocusRestorePolicy
import com.yfuse.tv.focus.FocusRestoreRequest
import com.yfuse.tv.focus.FocusTargetId
import com.yfuse.tv.focus.InMemoryFocusRepository
import com.yfuse.tv.focus.TvFocusRequesterRegistry
import com.yfuse.tv.focus.requestFocusWhenAttached
import com.yfuse.tv.focus.tvFocusScope
import com.yfuse.tv.focus.tvFocusTarget
import com.yfuse.tv.focus.tvRemoteKeyHandler
import kotlinx.coroutines.launch

internal val TvSafeHorizontal = 48.dp
internal val TvSafeVertical = 27.dp
internal val TvRailWidth = 184.dp

/**
 * The room a scrolling row leaves at its ends. A lazy row clips at its edges, and without this a
 * focused first or last item lost its lift and part of its white edge there.
 */
internal val TvFocusInset = 8.dp

/**
 * Room for a focused item's lift on every side of a lazy row or grid, which clip at their edges.
 * Pad the container with [TvFocusBleedPadding] and apply this: the padding is handed back to the
 * layout around it, so the items land where they would unpadded and nothing nearby moves.
 */
internal fun Modifier.tvFocusBleed(): Modifier =
    layout { measurable, constraints ->
        val inset = TvFocusInset.roundToPx()
        val placeable = measurable.measure(constraints.offset(horizontal = inset * 2, vertical = inset * 2))
        layout(
            (placeable.width - inset * 2).coerceAtLeast(0),
            (placeable.height - inset * 2).coerceAtLeast(0),
        ) { placeable.place(-inset, -inset) }
    }

/** The padding [tvFocusBleed] hands back to the layout. */
internal val TvFocusBleedPadding = PaddingValues(TvFocusInset)

/**
 * [data] as a request that fades in on the poster clock, or cuts in under 减少动画 — which the
 * loader's own default fade (see TvApplication) cannot know about.
 */
@Composable
internal fun rememberTvImage(data: Any?): Any? {
    val context = LocalContext.current
    val reduceMotion = LocalAccessibilityOptions.current.reduceMotion
    return remember(context, data, reduceMotion) {
        data?.let {
            ImageRequest
                .Builder(context)
                .data(it)
                .crossfade(if (reduceMotion) 0 else Motion.POSTER_FADE)
                .build()
        }
    }
}

/**
 * The page a focus scope belongs to: the scope's first segment, except that every 详情 is a route
 * of its own (`detail:<itemId>`). They all share one screen, and detail A → related B → back used
 * to find B's last focus waiting where A's should have been. A detail dialog's scope (`detail:more`)
 * has no section after the id, and stays with the plain `detail` route.
 */
internal fun tvFocusRoute(scope: String): String {
    val route = scope.substringBefore(':')
    if (route != DETAIL_ROUTE) return route
    val rest = scope.substringAfter(':', missingDelimiterValue = "")
    return if (':' in rest) tvDetailRoute(rest.substringBefore(':')) else route
}

/** The focus route of one detail page — see [tvFocusRoute]. */
internal fun tvDetailRoute(itemId: String): String = "$DETAIL_ROUTE:$itemId"

private const val DETAIL_ROUTE = "detail"

/**
 * TV focus is restored by semantic identity, never by a Lazy list index. An item can move after
 * a refresh and still receive focus when the user backs out of detail.
 */
@Stable
internal class TvUiFocusMemory {
    private val anchors = mutableStateMapOf<String, String>()
    private val routeContexts = TvFocusCache<FocusContext>(64)
    val repository: FocusRepository = InMemoryFocusRepository()
    val requesterRegistry = TvFocusRequesterRegistry()
    private val rowContents = mutableMapOf<String, Any>()
    private val rowStates = TvFocusCache<LazyListState>(64) { rowContents.remove(it) }
    private val gridStates = TvFocusCache<LazyGridState>(16)
    private val anchorKeys = TvFocusCache<Unit>(128) { anchors.remove(it) }

    /**
     * Routes just entered whose saved focus has not been put back yet — see
     * [TvRestoreRouteFocusEffect] — each with the page that entered it. A page leaving under the
     * same route (a grid opening a grid, a cut back out of one) must not end the restore of the
     * page arriving in its place.
     */
    private val pendingRestores = mutableMapOf<String, Any>()

    fun remember(
        scope: String,
        stableId: String,
        serverId: String? = null,
        profileId: String? = null,
    ) {
        anchorKeys[scope] = Unit
        anchors[scope] = stableId
        val route = tvFocusRoute(scope)
        routeContexts[route] = FocusContext(route, serverId, profileId)
        // Focus is in the page now — put there by the restore, its fallback or the viewer — so
        // this entry has nothing left to put back.
        settleRestore(route)
    }

    fun anchor(scope: String): String? = anchors[scope]

    fun forgetDetail(route: String) {
        val sections = rowStates.keys + anchors.keys
        sections.filter { tvFocusRoute(it) == route }.forEach {
            rowStates.remove(it)
            rowContents.remove(it)
            anchors.remove(it)
            anchorKeys.remove(it)
        }
        routeContexts.remove(route)
        repository.snapshot().filter { it.context.route == route }.forEach { repository.remove(it.context) }
    }

    fun targetId(
        scope: String,
        stableId: String,
    ): FocusTargetId = FocusTargetId(scope, stableId)

    fun context(scope: String): FocusContext {
        val route = tvFocusRoute(scope)
        return routeContexts[route] ?: FocusContext(route = route)
    }

    fun activateContext(context: FocusContext): FocusContext {
        routeContexts[context.route] = context
        return context
    }

    fun contextForRoute(route: String): FocusContext = routeContexts[route] ?: FocusContext(route = route)

    fun lastForRoute(
        route: String,
        context: FocusContext? = null,
    ): FocusAnchor? = repository.last(context ?: contextForRoute(route))

    /** The last focus inside one [section] of a route, whatever the route has focused since. */
    fun lastInSection(
        route: String,
        section: String,
        context: FocusContext? = null,
    ): FocusAnchor? = repository.lastInSection(context ?: contextForRoute(route), section)

    fun requestLastForRoute(
        route: String,
        context: FocusContext? = null,
    ): Boolean {
        val anchor = lastForRoute(route, context) ?: return false
        return requesterRegistry.requestFocus(FocusTargetId(anchor.sectionId, anchor.itemStableId))
    }

    /** Focuses [stableId] in [scope] when it is on screen; false when it is not. */
    fun requestFocus(
        scope: String,
        stableId: String,
    ): Boolean = requesterRegistry.requestFocus(targetId(scope, stableId))

    /** A new entry into [route] by [owner]: its saved focus is put back once, not on every recomposition. */
    fun beginRestore(
        route: String,
        owner: Any = route,
    ) {
        pendingRestores[route] = owner
    }

    /** [owner] has left [route]; its restore ends with it, unless a newer entry has the route now. */
    fun endRestore(
        route: String,
        owner: Any,
    ) {
        if (pendingRestores[route] === owner) pendingRestores.remove(route)
    }

    fun restorePending(route: String): Boolean = route in pendingRestores

    /** Whether the entry [route] is waiting on is [owner]'s. */
    fun restoreOwnedBy(
        route: String,
        owner: Any,
    ): Boolean = pendingRestores[route] === owner

    /**
     * Ends [route]'s entry restore. Focus landing on anything [remember] does not see — a text
     * field, a phone control embedded in the page — has to say so here, or a restore still
     * waiting for content would later take focus away from it.
     */
    fun settleRestore(route: String) {
        pendingRestores.remove(route)
    }

    fun rowState(section: String): LazyListState = rowStates.getOrPut(section) { LazyListState() }

    /**
     * [section]'s row state while it shows [content]. Other content — another season's episodes —
     * starts the row again at [initialIndex]: the old position is kept for the way back into the
     * page, and carried onto a shorter list it opened that list at its tail.
     */
    fun rowState(
        section: String,
        content: Any,
        initialIndex: Int,
    ): LazyListState {
        val kept = rowStates[section]
        if (kept != null && rowContents[section] == content) return kept
        rowContents[section] = content
        return LazyListState(firstVisibleItemIndex = initialIndex.coerceAtLeast(0)).also { rowStates[section] = it }
    }

    fun gridState(route: String): LazyGridState = gridStates.getOrPut(route) { LazyGridState() }
}

/**
 * Scrolls [index] into view for a restore, and leaves a row that already shows it where it is. It
 * lands where focus will hold it — see [TvFocusPivot.restoreLead] — rather than at the start, from
 * where it would glide on to its place the moment it took focus.
 */
internal suspend fun LazyListState.revealForRestore(
    index: Int,
    scrollOffset: Int = 0,
) {
    val info = layoutInfo
    if (info.visibleItemsInfo.none { it.index == index }) {
        val lead = TvFocusPivot.restoreLead(info.orientation, info.viewportSize, info.beforeContentPadding)
        scrollToItem(index, scrollOffset - lead)
    }
}

/** [LazyListState.revealForRestore] for a grid. */
internal suspend fun LazyGridState.revealForRestore(
    index: Int,
    scrollOffset: Int = 0,
) {
    val info = layoutInfo
    if (info.visibleItemsInfo.none { it.index == index }) {
        val lead = TvFocusPivot.restoreLead(info.orientation, info.viewportSize, info.beforeContentPadding)
        scrollToItem(index, scrollOffset - lead)
    }
}

/** Retain recent scroll positions without holding every historical search and opened title. */
private class TvFocusCache<V>(
    private val limit: Int,
    private val evict: (String) -> Unit = {},
) : LinkedHashMap<String, V>(16, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, V>?): Boolean {
        if (size <= limit) return false
        eldest?.let { evict(it.key) }
        return true
    }
}

internal enum class TvArtworkShape(
    val ratio: Float,
) {
    Poster(2f / 3f),
    Landscape(16f / 9f),
}

internal data class TvMediaCardModel(
    val stableId: String,
    val title: String,
    val subtitle: String? = null,
    val imageUrl: String? = null,
    /**
     * Tried in order when [imageUrl] fails: a backdrop URL is built whether or not the item has
     * one, so a series without a backdrop left the card blank where its still or poster would do.
     */
    val imageFallbackUrls: List<String?> = emptyList(),
    val serverId: String? = null,
    val profileId: String? = null,
    val progress: Float? = null,
    val badge: String? = null,
    val artworkShape: TvArtworkShape = TvArtworkShape.Poster,
    val selected: Boolean = false,
    /** Whether the card is one choice among its row's — see [TvFocusableSurface]'s `selectable`. */
    val selectable: Boolean = false,
    /**
     * What holding 确定 on the card offers — the title's [com.yfuse.core.designsystem.ItemAction]s,
     * the same the phone's 浮起菜单 lists. Built when the hold lands, not for every card on every
     * pass; null keeps the card without a long press.
     */
    val quickActions: (() -> LiftMenu)? = null,
    val onClick: () -> Unit,
)

/**
 * How far the enclosing [TvFocusableSurface] has come into focus, 0 to 1, on the clock its scale
 * and edge run on. Read it only while drawing: a fill or an ink that follows it moves with the
 * lift, where one chosen at composition cut over the moment focus arrived.
 */
internal val LocalTvFocusAmount = staticCompositionLocalOf<State<Float>> { mutableFloatStateOf(0f) }

@Composable
internal fun TvFocusableSurface(
    stableId: String,
    focusScope: String,
    focusMemory: TvUiFocusMemory,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester? = null,
    navigationRequester: FocusRequester? = null,
    returnToNavigationOnLeft: Boolean = false,
    /** Drawn as a fifth of the accent over the plate with a 2dp accent edge — see [TvSelectedPlate]. */
    selected: Boolean = false,
    /**
     * Whether [selected] is a choice a screen reader should announce — a filter, a season, a tab.
     * A toggle or a state that only borrows the look (已收藏, 已授权) says itself in its label;
     * announcing every surface as selectable had every card and button read as 「未选择」.
     */
    selectable: Boolean = false,
    /** A disabled surface keeps its focus stop, so the remote is never stranded, but does not act. */
    enabled: Boolean = true,
    scaleWhenFocused: Float = TvFocusMotion.CARD_SCALE,
    shape: RoundedCornerShape = RoundedCornerShape(14.dp),
    onFocused: (() -> Unit)? = null,
    onContextMenu: (() -> Unit)? = null,
    fallbackIndex: Int = 0,
    scrollOffset: Int = 0,
    serverId: String? = null,
    profileId: String? = null,
    /** What a screen reader says for this surface; the stable id is an internal key, not a name. */
    contentDescription: String? = null,
    /** 焦点视差 as focus arrives — for a card, not for a button, a row or the rail. */
    parallax: Boolean = false,
    content: @Composable (focused: Boolean) -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val reduceMotion = LocalAccessibilityOptions.current.reduceMotion
    // 静息 and 减少动态效果 keep the lift and the white edge, and nothing else. The parallax
    // itself decides that — see [rememberTvFocusParallax].
    val parallaxCard = if (parallax) rememberTvFocusParallax() else null
    val focusTravel = LocalTvFocusTravel.current
    // One clock, read only in the layer and draw phases: scale, edge and plate move together
    // and a focus change recomposes nothing. See [TvFocusMotion].
    val focusAmount =
        animateFloatAsState(
            targetValue = if (focused) 1f else 0f,
            animationSpec = TvFocusMotion.spec(reduceMotion),
            label = "tv-focus",
        )
    val focusScale = TvFocusMotion.scale(scaleWhenFocused, reduceMotion || calmMotion())
    // A 1dp accent edge alone was the selected state, and could not be told from the rest across
    // a room: selection now tints the plate too and draws the edge twice as wide.
    val opaquePlate = LocalAccessibilityOptions.current.reduceTransparency
    val restPlate = if (selected) TvSelectedPlate else TvSurface
    val restEdge = if (selected) TvAccent.copy(alpha = 0.88f) else TvHairline
    val restEdgeWidth = if (selected) TvFocusMotion.selectedBorder else TvFocusMotion.restBorder
    val requesterModifier =
        if (focusRequester == null) Modifier else Modifier.focusRequester(focusRequester)
    val targetId = remember(focusScope, stableId) { focusMemory.targetId(focusScope, stableId) }

    Box(
        modifier
            .graphicsLayer {
                val scale = 1f + (focusScale - 1f) * focusAmount.value
                scaleX = scale
                scaleY = scale
                if (parallaxCard != null) {
                    cameraDistance = TvFocusMotion.PARALLAX_CAMERA_DISTANCE * density
                    rotationY = parallaxCard.tilt.value
                }
            }.then(requesterModifier)
            .tvFocusTarget(
                targetId = targetId,
                anchor =
                    FocusAnchor(
                        route = tvFocusRoute(focusScope),
                        serverId = serverId,
                        profileId = profileId,
                        sectionId = focusScope,
                        itemStableId = stableId,
                        fallbackIndex = fallbackIndex,
                        scrollOffset = scrollOffset.coerceAtLeast(0),
                    ),
                repository = focusMemory.repository,
                requesterRegistry = focusMemory.requesterRegistry,
                makeFocusable = false,
            ).onFocusChanged { state ->
                focused = state.isFocused
                if (state.isFocused) {
                    focusMemory.remember(focusScope, stableId, serverId, profileId)
                    onFocused?.invoke()
                    parallaxCard?.arriveBy(focusTravel)
                }
            }.onPreviewKeyEvent { event ->
                if (
                    returnToNavigationOnLeft &&
                    event.type == KeyEventType.KeyDown &&
                    event.key == Key.DirectionLeft
                ) {
                    navigationRequester?.requestFocus()
                    true
                } else {
                    false
                }
            }.tvRemoteKeyHandler { intent ->
                // Holding 确定, or 菜单 — see [opensTvQuickActions].
                if (intent.opensTvQuickActions() && onContextMenu != null) {
                    onContextMenu()
                    true
                } else {
                    false
                }
            }.clip(shape)
            .drawWithCache {
                val outline = shape.createOutline(size, layoutDirection, this)
                val sweep = parallaxCard?.let { TvFocusSweep(size) }
                val reflection =
                    Brush.linearGradient(
                        listOf(Color.White.copy(alpha = 0.19f), Color.Transparent, TvHairline),
                    )
                onDrawWithContent {
                    val amount = focusAmount.value.coerceIn(0f, 1f)
                    val plate = lerp(restPlate, TvSurfaceFocused, amount)
                    drawOutline(outline, if (opaquePlate) plate else plate.copy(alpha = 0.82f))
                    if (!opaquePlate) drawOutline(outline, brush = reflection, style = Stroke(2.dp.toPx()))
                    drawContent()
                    // Over the artwork and under the edge, inside the clip.
                    if (parallaxCard != null && sweep != null) drawTvFocusSweep(sweep, parallaxCard.sweep.value)
                    if (!opaquePlate && amount > 0f) {
                        lightPool(
                            TvAccent,
                            androidx.compose.ui.geometry
                                .Offset(center.x, size.height),
                            size.width * 0.54f,
                            amount * 0.3f,
                            0.42f,
                        )
                    }
                    // The clip removes the outer half of a centred stroke, so twice the width
                    // leaves exactly the token inside the shape — what `border` used to draw.
                    val edge = lerp(restEdgeWidth, TvFocusMotion.focusBorder, amount).toPx()
                    // A white focus ring can disappear against a pale poster. Its dark
                    // inner edge and the selected accent remain visible over the artwork.
                    if (amount > 0f) {
                        if (selected) {
                            drawOutline(
                                outline,
                                TvAccent.copy(alpha = amount),
                                style = Stroke((edge + 3.dp.toPx()) * 2f),
                            )
                        }
                        drawOutline(
                            outline,
                            Color.Black.copy(alpha = amount),
                            style = Stroke((edge + 1.dp.toPx()) * 2f),
                        )
                    }
                    drawOutline(outline, lerp(restEdge, Color.White, amount), style = Stroke(edge * 2f))
                }
            }
            // No ripple: the lift, the edge and the plate already say focus and press on a
            // television, and Material's ripple would add a grey wash and a focus overlay on top.
            .clickable(enabled = enabled, interactionSource = null, indication = null, onClick = onClick)
            .testTag(stableId)
            .semantics {
                role = Role.Button
                if (selectable) this.selected = selected
                if (!enabled) disabled()
                contentDescription?.let { this.contentDescription = it }
            },
    ) {
        CompositionLocalProvider(LocalTvFocusAmount provides focusAmount) {
            content(focused)
        }
    }
}

/** An icon whose tint follows [LocalTvFocusAmount] from [rest] to [focused] while drawing. */
@Composable
internal fun TvFocusIcon(
    icon: ImageVector,
    rest: Color,
    focused: Color,
    modifier: Modifier = Modifier,
) {
    val focus = LocalTvFocusAmount.current
    val painter = rememberVectorPainter(icon)
    Canvas(modifier) {
        with(painter) {
            draw(size, colorFilter = ColorFilter.tint(lerp(rest, focused, focus.value.coerceIn(0f, 1f))))
        }
    }
}

/** One line of label whose ink follows [LocalTvFocusAmount] from [rest] to [focused] while drawing. */
@Composable
internal fun TvFocusText(
    text: String,
    rest: Color,
    focused: Color,
    fontSize: TextUnit,
    fontWeight: FontWeight,
    modifier: Modifier = Modifier,
    /**
     * Steps the size down, to four fifths at most, before an ellipsis: for a label with a fixed
     * home — 我的与设置 in the rail had 71dp, and wrapped or lost its last characters.
     */
    shrinkToFit: Boolean = false,
) {
    val focus = LocalTvFocusAmount.current
    BasicText(
        text = text,
        modifier = modifier,
        style = LocalTextStyle.current.copy(fontSize = fontSize, fontWeight = fontWeight),
        overflow = TextOverflow.Ellipsis,
        maxLines = 1,
        color = { lerp(rest, focused, focus.value.coerceIn(0f, 1f)) },
        autoSize =
            if (shrinkToFit) {
                TextAutoSize.StepBased(
                    minFontSize = if (fontSize == TvType.body) TvType.caption else fontSize * 0.8f,
                    maxFontSize = fontSize,
                )
            } else {
                null
            },
    )
}

/**
 * A remote-sized button. It takes the width its label needs unless the caller fixes one, and a
 * label that still does not fit ends in an ellipsis: a Row of fixed widths is how 更多 was
 * measured to 0dp and left unreachable, and a clipped 服务器已收藏 read as 服务器.
 */
@Composable
internal fun TvActionButton(
    label: String,
    stableId: String,
    focusScope: String,
    focusMemory: TvUiFocusMemory,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    primary: Boolean = false,
    selected: Boolean = false,
    selectable: Boolean = false,
    enabled: Boolean = true,
    focusRequester: FocusRequester? = null,
    navigationRequester: FocusRequester? = null,
    returnToNavigationOnLeft: Boolean = false,
    serverId: String? = null,
    profileId: String? = null,
) {
    var playGeneration by remember { mutableIntStateOf(0) }
    val playAction = icon == AppIcons.Play
    TvFocusableSurface(
        stableId = stableId,
        focusScope = focusScope,
        focusMemory = focusMemory,
        onClick = {
            if (playAction) playGeneration++
            onClick()
        },
        contentDescription = label,
        modifier =
            modifier
                .height(
                    52.dp,
                ).width(IntrinsicSize.Max)
                .cinemaActivationPulse(playGeneration, TvAccent, enabled = playAction),
        focusRequester = focusRequester,
        navigationRequester = navigationRequester,
        returnToNavigationOnLeft = returnToNavigationOnLeft,
        selected = selected,
        selectable = selectable,
        enabled = enabled,
        serverId = serverId,
        profileId = profileId,
        shape = RoundedCornerShape(12.dp),
        scaleWhenFocused = TvFocusMotion.BUTTON_SCALE,
    ) {
        // Fill and ink follow the focus clock while drawing, so the white plate and the black
        // label arrive with the lift instead of cutting over at composition.
        val focus = LocalTvFocusAmount.current
        val restFill = if (primary) TvAccent.copy(alpha = 0.9f) else Color.Transparent
        val restInk =
            when {
                !enabled -> TvOnSurface.copy(alpha = 0.45f)
                primary -> Color.Black
                else -> TvOnSurface
            }
        val focusInk = if (enabled) Color.Black else Color.Black.copy(alpha = 0.45f)
        Row(
            modifier =
                Modifier
                    .fillMaxSize()
                    .drawBehind { drawRect(lerp(restFill, Color.White, focus.value.coerceIn(0f, 1f))) }
                    .padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            if (icon != null) {
                TvFocusIcon(
                    icon = icon,
                    rest = restInk,
                    focused = focusInk,
                    modifier =
                        Modifier.size(22.dp).cinemaConfirmation(
                            selected && !selectable,
                            TvAccent,
                        ),
                )
                Spacer(Modifier.width(10.dp))
            }
            TvFocusText(
                text = label,
                rest = restInk,
                focused = focusInk,
                fontSize = TvType.body,
                fontWeight = FontWeight.SemiBold,
                shrinkToFit = true,
            )
        }
    }
}

/** Keep the entire hero in view as focus moves between its actions. */
internal fun Modifier.tvHeroSurface(height: Dp): Modifier =
    tvKeepWholeInView()
        .fillMaxWidth()
        .height(height)
        .padding(horizontal = 8.dp)
        .clip(RoundedCornerShape(18.dp))
        .background(TvPlaceholder)

@Composable
internal fun TvMediaCard(
    model: TvMediaCardModel,
    focusScope: String,
    focusMemory: TvUiFocusMemory,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester? = null,
    navigationRequester: FocusRequester? = null,
    returnToNavigationOnLeft: Boolean = false,
    onFocused: (() -> Unit)? = null,
    onContextMenu: (() -> Unit)? = null,
    fallbackIndex: Int = 0,
) {
    val width = if (model.artworkShape == TvArtworkShape.Poster) 142.dp else 232.dp
    val route = tvFocusRoute(focusScope)
    // 长按面板 — see [TvQuickActionsPanel]. The card keeps focus in its own window while the panel
    // is up, so closing it puts the remote back on this card with nothing to restore.
    var quickActions by remember { mutableStateOf<LiftMenu?>(null) }
    val openQuickActions = model.quickActions?.let { build -> { quickActions = build() } }
    // The restore the panel leaves pending in case its change takes this card off its shelf.
    val restoreOwner = remember { Any() }
    val cardScope = rememberCoroutineScope()
    DialogPresence(quickActions) { menu ->
        TvQuickActionsPanel(
            menu = menu,
            focusMemory = focusMemory,
            route = route,
            restoreOwner = restoreOwner,
            onDismiss = { quickActions = null },
        )
    }
    TvFocusableSurface(
        stableId = model.stableId,
        // One sentence for the whole card. The artwork below stays silent: it carried the title
        // as well, and the card was read with its title twice.
        contentDescription =
            listOfNotNull(model.title, model.subtitle?.takeIf(String::isNotBlank), model.badge)
                .joinToString("，"),
        focusScope = focusScope,
        focusMemory = focusMemory,
        onClick = model.onClick,
        modifier =
            modifier.width(width).cinemaSpotlightTarget(model.imageUrl).onFocusChanged { focus ->
                // Focus moved on — to the rail, say — and the card stayed: that restore has nothing
                // left to do, and left pending it pulled focus back here the next time the page
                // restored. It ends a frame later, and only while the card is still on screen: a
                // card taken off its shelf loses focus as it goes, and its restore has to stand.
                if (!focus.isFocused && focusMemory.restoreOwnedBy(route, restoreOwner)) {
                    cardScope.launch {
                        withFrameNanos { }
                        if (focusMemory.requesterRegistry.contains(focusMemory.targetId(focusScope, model.stableId))) {
                            focusMemory.endRestore(route, restoreOwner)
                        }
                    }
                }
            },
        focusRequester = focusRequester,
        navigationRequester = navigationRequester,
        returnToNavigationOnLeft = returnToNavigationOnLeft,
        selected = model.selected,
        selectable = model.selectable,
        onFocused = onFocused,
        onContextMenu = onContextMenu ?: openQuickActions,
        fallbackIndex = fallbackIndex,
        serverId = model.serverId,
        profileId = model.profileId,
        parallax = true,
    ) { focused ->
        Column {
            Box(
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(model.artworkShape.ratio)
                    .background(TvPlaceholder),
            ) {
                // Silent, as the card already says its title once; an upright picture much narrower
                // than the card — a 短剧 still or poster — is shown whole rather than cut to a band.
                FallbackImage(
                    urls = listOf(model.imageUrl) + model.imageFallbackUrls,
                    contentDescription = model.title,
                    modifier = Modifier.fillMaxSize().clearAndSetSemantics { },
                    fitNarrow = true,
                )
                Box(
                    Modifier
                        .fillMaxSize()
                        .drawWithContent {
                            drawContent()
                            drawRect(
                                Brush.verticalGradient(
                                    0.56f to Color.Transparent,
                                    1f to Color.Black.copy(alpha = 0.76f),
                                ),
                            )
                        },
                )
                model.badge?.let { badge ->
                    Text(
                        text = badge,
                        color = Color.White,
                        fontSize = TvType.caption,
                        fontWeight = FontWeight.Bold,
                        modifier =
                            Modifier
                                .align(Alignment.TopStart)
                                .padding(8.dp)
                                .clip(RoundedCornerShape(5.dp))
                                .background(Color.Black.copy(alpha = 0.66f))
                                .padding(horizontal = 7.dp, vertical = 3.dp),
                    )
                }
                model.progress?.coerceIn(0f, 1f)?.let { progress ->
                    Box(
                        Modifier
                            .align(Alignment.BottomStart)
                            .fillMaxWidth()
                            .height(5.dp)
                            .background(Color.White.copy(alpha = 0.22f)),
                    ) {
                        Box(
                            Modifier
                                .fillMaxWidth(progress)
                                .height(5.dp)
                                .background(if (focused) Color.Black else TvAccent),
                        )
                    }
                }
            }
            PosterCaption {
                Column(Modifier.padding(horizontal = 10.dp, vertical = 9.dp)) {
                    Text(
                        text = model.title,
                        color = TvOnSurface,
                        fontSize = TvType.caption,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    model.subtitle?.takeIf(String::isNotBlank)?.let { subtitle ->
                        Text(
                            text = subtitle,
                            color = TvOnSurfaceMuted,
                            fontSize = TvType.caption,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Puts focus back where the viewer left this page — once, when the page is entered.
 *
 * It used to rebuild its request from the last focus on every recomposition, and every new
 * request scrolled and refocused again: a row that recomposed for an unrelated reason — the next
 * grid page arriving, the home reel turning, a download ticking — jumped to put the focused card
 * first, and a page whose saved card had gone pulled focus off the navigation rail on each turn
 * of the reel. An entry now lasts only until something in the route has focus: this restore, its
 * [fallback] or the viewer. [contentGeneration] lets an entry that is still waiting try again
 * when the content it needs arrives, and does nothing after that.
 *
 * The saved context includes server/profile, so a card from another household profile cannot
 * receive focus after an account switch. [section] restores that section's own last focus rather
 * than the route's: 设置's root shares its route with every sub-page it opens.
 *
 * Focus left on [exitStableId], the page's own 返回, is not put back: the page was left through
 * it, and one more 确定 on the way back in left again. The entry starts on [fallback] instead.
 */
@Composable
internal fun TvRestoreRouteFocusEffect(
    route: String,
    focusMemory: TvUiFocusMemory,
    fallback: FocusRequester? = null,
    contentGeneration: Any? = Unit,
    context: FocusContext? = null,
    candidates: List<FocusCandidate> = emptyList(),
    scrollToAnchor: suspend (FocusAnchor) -> Unit = {},
    section: String? = null,
    exitStableId: String? = null,
    lazyFallback: FocusTargetId? = null,
) {
    // This page's own entry: the page it replaces may still be leaving under the same route.
    val entry = remember { Any() }
    DisposableEffect(focusMemory, route) {
        focusMemory.beginRestore(route, entry)
        onDispose { focusMemory.endRestore(route, entry) }
    }
    val restoreContext = context?.let(focusMemory::activateContext) ?: focusMemory.contextForRoute(route)
    val lastFocus =
        if (section == null) {
            focusMemory.lastForRoute(route, restoreContext)
        } else {
            focusMemory.lastInSection(route, section, restoreContext)
        }
    val saved = lastFocus?.takeUnless { it.itemStableId == exitStableId }
    TvPendingFocusRestore(
        route = route,
        focusMemory = focusMemory,
        saved = saved,
        candidates = candidates,
        fallback = fallback,
        lazyFallback = lazyFallback,
        contentGeneration = contentGeneration,
        scrollToAnchor = scrollToAnchor,
    )
}

/**
 * A scrolling row's part in its page's restore: while the page's entry is still waiting and the
 * saved card is in this row, bring the card into view — only when it is out of view — and focus
 * it, or its nearest neighbour when it has gone. It begins no entry of its own.
 */
@Composable
internal fun TvRestoreSectionFocusEffect(
    route: String,
    focusMemory: TvUiFocusMemory,
    saved: FocusAnchor,
    candidates: List<FocusCandidate>,
    contentGeneration: Any?,
    scrollToAnchor: suspend (FocusAnchor) -> Unit,
) {
    TvPendingFocusRestore(
        route = route,
        focusMemory = focusMemory,
        saved = saved,
        candidates = candidates,
        fallback = null,
        contentGeneration = contentGeneration,
        scrollToAnchor = scrollToAnchor,
    )
}

@Composable
private fun TvPendingFocusRestore(
    route: String,
    focusMemory: TvUiFocusMemory,
    saved: FocusAnchor?,
    candidates: List<FocusCandidate>,
    fallback: FocusRequester?,
    contentGeneration: Any?,
    scrollToAnchor: suspend (FocusAnchor) -> Unit,
    lazyFallback: FocusTargetId? = null,
) {
    val latestSaved by rememberUpdatedState(saved)
    val latestCandidates by rememberUpdatedState(candidates)
    val latestFallback by rememberUpdatedState(fallback)
    val latestScrollToAnchor by rememberUpdatedState(scrollToAnchor)
    val policy = remember { FocusRestorePolicy() }
    LaunchedEffect(focusMemory, route, contentGeneration, lazyFallback) {
        if (!focusMemory.restorePending(route)) return@LaunchedEffect
        val anchor = latestSaved
        val decision =
            anchor?.let {
                val target = FocusTargetId(it.sectionId, it.itemStableId)
                policy.resolve(
                    FocusRestoreRequest(
                        context = it.context,
                        candidates =
                            latestCandidates.ifEmpty {
                                listOf(FocusCandidate(target, it.sectionId, it.itemStableId, it.fallbackIndex))
                            },
                        preferredTargetId = target,
                    ),
                    it,
                )
            }
        val candidate = decision?.candidate
        val resolved = decision?.anchor
        if (candidate != null && resolved != null) latestScrollToAnchor(resolved)
        // The saved card gets these frames to attach; the fallback only comes after them, which
        // also lets the shell's own first focus on the rail land before a page takes it.
        repeat(RESTORE_ATTEMPT_FRAMES) {
            withFrameNanos { }
            if (!focusMemory.restorePending(route)) return@LaunchedEffect
            if (candidate != null && focusMemory.requesterRegistry.requestFocus(candidate.targetId)) {
                return@LaunchedEffect
            }
        }
        // Lazy items register on composition, which may happen after the route transition.
        // Never pull focus back once the viewer has already picked a control.
        if (lazyFallback != null) {
            focusMemory.requesterRegistry.awaitRegistration(lazyFallback)
            withFrameNanos { }
            if (focusMemory.restorePending(route)) focusMemory.requesterRegistry.requestFocus(lazyFallback)
            return@LaunchedEffect
        }
        val fallbackRequester = latestFallback ?: return@LaunchedEffect
        runCatching { fallbackRequester.requestFocus() }
    }
}

private const val RESTORE_ATTEMPT_FRAMES = 4

@Composable
internal fun TvMediaRow(
    title: String,
    sectionKey: String,
    items: List<TvMediaCardModel>,
    focusMemory: TvUiFocusMemory,
    navigationRequester: FocusRequester,
    modifier: Modifier = Modifier,
    firstFocusRequester: FocusRequester? = null,
    onSeeAll: (() -> Unit)? = null,
) {
    if (items.isEmpty()) return
    // A server can list one title twice in a row — a playlist such as 稍后观看 holds whatever it
    // is given — and a lazy row throws on a repeated key. The card's id is its focus identity as
    // well, so the repeat is left out rather than given an id of its own.
    val cards = items.distinctBy(TvMediaCardModel::stableId)
    val rowState = focusMemory.rowState(sectionKey)
    val route = tvFocusRoute(sectionKey)
    val saved = focusMemory.lastForRoute(route)
    if (saved != null && saved.sectionId == sectionKey) {
        val candidates =
            cards.mapIndexed { index, item ->
                FocusCandidate(
                    targetId = focusMemory.targetId(sectionKey, item.stableId),
                    sectionId = sectionKey,
                    itemStableId = item.stableId,
                    index = index,
                )
            } +
                listOfNotNull(
                    onSeeAll?.let {
                        val stableId = "$sectionKey:see-all"
                        FocusCandidate(
                            targetId = focusMemory.targetId(sectionKey, stableId),
                            sectionId = sectionKey,
                            itemStableId = stableId,
                            index = cards.size,
                        )
                    },
                )
        TvRestoreSectionFocusEffect(
            route = route,
            focusMemory = focusMemory,
            saved = saved,
            candidates = candidates,
            contentGeneration = cards.map(TvMediaCardModel::stableId),
            scrollToAnchor = { anchor ->
                if (anchor.sectionId == sectionKey) {
                    rowState.revealForRestore(
                        anchor.fallbackIndex.coerceIn(0, candidates.lastIndex),
                        anchor.scrollOffset,
                    )
                }
            },
        )
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = title,
                modifier = Modifier.weight(1f).padding(end = 12.dp).semantics { heading() },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                color = TvOnSurface,
                fontSize = TvType.section,
                fontWeight = FontWeight.Bold,
            )
            if (onSeeAll != null) {
                Text(
                    text = "查看全部",
                    color = TvOnSurfaceMuted,
                    fontSize = TvType.caption,
                    modifier = Modifier.padding(end = 8.dp),
                )
            }
        }
        // The focused card rests a third of the way in while the row slides — see TvFocusPivot.
        ProvideTvRowPivot {
            LazyRow(
                state = rowState,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 9.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                itemsIndexed(cards, key = { _, item -> "$sectionKey:${item.stableId}" }) { index, item ->
                    TvMediaCard(
                        model = item,
                        focusScope = sectionKey,
                        focusMemory = focusMemory,
                        focusRequester = if (index == 0) firstFocusRequester else null,
                        navigationRequester = navigationRequester,
                        returnToNavigationOnLeft = index == 0,
                        fallbackIndex = index,
                    )
                }
                if (onSeeAll != null) {
                    item(key = "$sectionKey:see-all") {
                        TvFocusableSurface(
                            stableId = "$sectionKey:see-all",
                            focusScope = sectionKey,
                            focusMemory = focusMemory,
                            onClick = onSeeAll,
                            modifier = Modifier.width(116.dp).height(180.dp),
                            parallax = true,
                        ) {
                            Column(
                                Modifier.fillMaxSize(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                            ) {
                                Text("›", color = TvOnSurface, fontSize = TvType.display)
                                Text("查看全部", color = TvOnSurfaceMuted, fontSize = TvType.caption)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun TvEmptyState(
    title: String,
    description: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    focusScope: String,
    focusMemory: TvUiFocusMemory,
    focusRequester: FocusRequester? = null,
    navigationRequester: FocusRequester? = null,
) {
    Column(
        Modifier.fillMaxSize().padding(horizontal = TvSafeHorizontal, vertical = TvSafeVertical),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            title,
            modifier = Modifier.semantics { heading() },
            textAlign = TextAlign.Center,
            color = TvOnSurface,
            fontSize = TvType.section,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(12.dp))
        Text(
            description,
            modifier = Modifier.widthIn(max = 560.dp),
            textAlign = TextAlign.Center,
            color = TvOnSurfaceMuted,
            fontSize = TvType.body,
            lineHeight = TvType.readingLineHeight,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis,
        )
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(22.dp))
            TvActionButton(
                label = actionLabel,
                stableId = "$focusScope:empty-action",
                focusScope = focusScope,
                focusMemory = focusMemory,
                onClick = onAction,
                modifier = Modifier.widthIn(min = 180.dp),
                primary = true,
                focusRequester = focusRequester,
                navigationRequester = navigationRequester,
                returnToNavigationOnLeft = true,
            )
        }
    }
}

/**
 * A remote-sized 「确定吗？」 before a step that loses something: typed-in details, an offline file.
 *
 * The design system's ConfirmDialog is set in phone type and leaves focus unplaced, so a remote would
 * first have to find its buttons. Focus starts on [dismissLabel]: the press that raised this is
 * easily repeated out of habit, and a repeat must not confirm.
 */
@Composable
internal fun TvConfirmDialog(
    title: String,
    message: String,
    confirmLabel: String,
    focusScope: String,
    focusMemory: TvUiFocusMemory,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    dismissLabel: String = "取消",
) {
    val dismissRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { dismissRequester.requestFocusWhenAttached() }
    GlassDialog(onDismiss = onDismiss, maxWidth = 640.dp, contentPadding = Dimens.space.xxl) {
        // Both buttons let the panel finish leaving before the owner acts, as Back already does.
        val confirm = overlayAction(onConfirm)
        val dismiss = overlayDismiss(onDismiss)
        Column(
            Modifier.fillMaxWidth().tvFocusScope(trapFocus = true),
            verticalArrangement = Arrangement.spacedBy(Dimens.space.md),
        ) {
            Text(title, color = TvOnSurface, fontSize = TvType.section, fontWeight = FontWeight.ExtraBold)
            Text(message, color = TvOnSurfaceMuted, fontSize = TvType.body)
            Row(
                Modifier.fillMaxWidth().padding(top = Dimens.space.sm),
                horizontalArrangement = Arrangement.spacedBy(Dimens.space.md, Alignment.End),
            ) {
                TvActionButton(
                    label = dismissLabel,
                    stableId = "$focusScope:dismiss",
                    focusScope = focusScope,
                    focusMemory = focusMemory,
                    onClick = dismiss,
                    focusRequester = dismissRequester,
                )
                TvActionButton(
                    label = confirmLabel,
                    stableId = "$focusScope:confirm",
                    focusScope = focusScope,
                    focusMemory = focusMemory,
                    onClick = confirm,
                )
            }
        }
    }
}

@Composable
internal fun TvLoadingState(label: String = "正在加载") {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            TvLoadingDot()
            Spacer(Modifier.height(12.dp))
            Text(label, color = TvOnSurfaceMuted, fontSize = TvType.body)
        }
    }
}

/**
 * The dot of a wait. It breathes — see [TvLoadingMotion] — in place, which 静息 keeps, and holds
 * still under 减少动态效果. The breath is read only while drawing, so the wait costs a redraw of one
 * small circle a frame and no recomposition.
 */
@Composable
internal fun TvLoadingDot(modifier: Modifier = Modifier) {
    val breath =
        if (LocalAccessibilityOptions.current.reduceMotion) {
            null
        } else {
            rememberInfiniteTransition(label = "tv-loading").animateFloat(
                initialValue = 1f,
                targetValue = TvLoadingMotion.DIM,
                animationSpec =
                    infiniteRepeatable(
                        animation = Motion.tween(TvLoadingMotion.BREATH_MILLIS / 2),
                        repeatMode = RepeatMode.Reverse,
                    ),
                label = "tv-loading-breath",
            )
        }
    Box(
        modifier
            .size(12.dp)
            .graphicsLayer { alpha = breath?.value ?: 1f }
            .clip(CircleShape)
            .background(TvAccent),
    )
}
