package com.yfuse.core.designsystem

import androidx.compose.animation.EnterExitState
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.currentCompositeKeyHashCode
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.navigation3.ui.LocalNavAnimatedContentScope
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

/** Stable identity shared by a library artwork tile and the detail hero it opens. */
data class MediaSharedElementKey(
    val serverId: String?,
    val itemId: String,
    val kind: String = "artwork",
)

/**
 * A backend can return the same media id more than once in a rail. Compose requires every key
 * in one lazy layout to be unique, so include both the rail scope and the stable occurrence.
 */
internal fun mediaLazyItemKey(
    scope: String,
    index: Int,
    itemId: String,
): String = "media:$scope:$index:$itemId"

/**
 * Starts a shared transition for a deliberate forward tap, and runs it backwards for the back
 * that returns to the same poster (一镜到底, see [onPop]).
 *
 * The active key is cleared once a morph settles. Cinema keeps the current detail's return key
 * registered at rest, so its measured hero is already available when a back transition starts.
 */
@Stable
internal class SharedMediaTransitionController {
    // One media item may appear in several rails. Pick the occurrence the user actually touched.
    private val origins = mutableStateMapOf<MediaSharedElementKey, Int>()

    private data class Contact(
        val key: MediaSharedElementKey,
        val slot: Int,
        val urls: List<String?>,
    )

    private var touched: Contact? = null
    private var contactAt: TimeSource.Monotonic.ValueTimeMark? = null

    fun contact(
        key: MediaSharedElementKey,
        slot: Int,
        urls: List<String?> = emptyList(),
    ) {
        touched = Contact(key, slot, urls)
        contactAt = TimeSource.Monotonic.markNow()
    }

    fun matches(
        key: MediaSharedElementKey,
        slot: Int,
    ): Boolean = origins[key]?.let { it == slot } ?: true

    private fun chooseSource(key: MediaSharedElementKey) {
        val hit =
            touched?.takeIf {
                it.key == key &&
                    contactAt?.let { mark -> mark.elapsedNow() < OriginClaimWindow } == true
            }
        touched = null
        contactAt = null
        if (hit == null) {
            origins.remove(key)
        } else {
            if (origins.size >= 128 && key !in origins) origins.remove(origins.keys.first())
            origins[key] = hit.slot
            // The same film can have portrait artwork in one rail and a landscape image in
            // another. A later SideEffect from the other rail must not own the first frame.
            registerArtworkUrls(key, hit.urls)
        }
    }

    var activeKey by mutableStateOf<MediaSharedElementKey?>(null)
        private set

    var returnKey by mutableStateOf<MediaSharedElementKey?>(null)
        private set

    private var returnReady by mutableStateOf(false)
    val hasPreparedReturn: Boolean get() = returnKey != null && returnReady

    fun prepareReturn(key: MediaSharedElementKey?) {
        if (returnKey != key) returnReady = false
        returnKey = key
        if (activeKey == null && key != null) artworkShape = artworkShapes[key] ?: AppShapes.card
    }

    /** A lifted card owns its entry animation; arm its hero only after the route arrives. */
    fun markReturnReady(key: MediaSharedElementKey?) {
        if (key != null && key == returnKey) returnReady = true
    }

    /** Registration must survive the idle interval between opening a detail and going back. */
    fun isArtworkRegistered(key: MediaSharedElementKey): Boolean =
        if (activeKey != null) activeKey == key && !popSuppressed else hasPreparedReturn && returnKey == key

    var artworkShape by mutableStateOf<Shape>(AppShapes.card)
        private set

    private val artworkShapes = LinkedHashMap<MediaSharedElementKey, Shape>()
    private val artworkUrls = mutableStateMapOf<MediaSharedElementKey, List<String>>()

    fun registerArtworkUrls(
        key: MediaSharedElementKey,
        urls: List<String?>,
    ) {
        val candidates = urls.filterNotNull().filter(String::isNotBlank).distinct()
        if (candidates.isEmpty() || artworkUrls[key] == candidates) return
        artworkUrls[key] = candidates
        if (artworkUrls.size > 512) artworkUrls.remove(artworkUrls.keys.first { it != key })
    }

    fun artworkUrls(key: MediaSharedElementKey): List<String> = artworkUrls[key].orEmpty()

    fun registerArtworkShape(
        key: MediaSharedElementKey,
        shape: Shape,
    ) {
        artworkShapes[key] = shape
        if (artworkShapes.size > 512) artworkShapes.remove(artworkShapes.keys.first())
        if (activeKey == key || (activeKey == null && returnKey == key)) artworkShape = shape
    }

    // State, not a plain field: artwork that reads it has to hear when a pop starts, or a back
    // within the morph's window ran the morph in reverse before cutting to the route.
    var popSuppressed by mutableStateOf(false)
        private set

    fun begin(
        key: MediaSharedElementKey,
        shape: Shape? = null,
    ) {
        if (shape != null) registerArtworkShape(key, shape)
        artworkShape = artworkShapes[key] ?: AppShapes.card
        popSuppressed = false
        activeKey = key
        noteOrigin(key)
    }

    // The poster a route is about to be pushed from. Record taps even under reduced motion;
    // the route that immediately follows claims the origin, and stale taps are discarded.
    private var pendingOrigin: MediaSharedElementKey? = null
    private var pendingSince: TimeSource.Monotonic.ValueTimeMark? = null

    /** A poster with [key] was tapped to open something. */
    fun noteOrigin(key: MediaSharedElementKey) {
        chooseSource(key)
        pendingOrigin = key
        pendingSince = TimeSource.Monotonic.markNow()
    }

    /** The poster the route just pushed was opened from, if a tap has just named one. Claims it. */
    fun takeOrigin(): MediaSharedElementKey? {
        val key = pendingOrigin
        val fresh = pendingSince?.let { it.elapsedNow() < OriginClaimWindow } == true
        pendingOrigin = null
        pendingSince = null
        return key?.takeIf { fresh }
    }

    /** A shrinking navigation stack must not reuse the forward-only artwork morph. */
    fun suppressForPop() {
        popSuppressed = true
        prepareReturn(null)
    }

    /**
     * The stack shrank. Back runs the way in backwards: a morph still under way turns round where
     * it is — the route transition reverses beneath it, and the spring carries its speed into the
     * way back — and a page opened from a poster that is [returnTo] morphs back into it. Anything
     * else keeps the old rule and suppresses the forward morph.
     */
    fun onPop(returnTo: MediaSharedElementKey?) {
        if (activeKey != null && !popSuppressed && (returnTo == null || returnTo == activeKey)) return
        if (returnTo == null) {
            suppressForPop()
            return
        }
        popSuppressed = false
        artworkShape = artworkShapes[returnTo] ?: AppShapes.card
        activeKey = returnTo
    }

    /**
     * A lifted card is about to carry the page open itself (一镜到底, see LiftExpansion.kt). Runs
     * the poster's own [open], keeps the poster it names as the page's origin for 跟手返回, and
     * calls off that poster's artwork morph: the poster is hidden under the card, and a second
     * copy flying out of its empty cell was the double motion. Returns the key [open] named.
     */
    fun openFromCard(open: () -> Unit): MediaSharedElementKey? {
        // Only a key this open names: one left from an earlier tap is not this card's page.
        pendingOrigin = null
        pendingSince = null
        open()
        val key = pendingOrigin ?: return null
        if (activeKey == key) activeKey = null
        returnReady = false
        return key
    }

    fun finish(key: MediaSharedElementKey) {
        if (activeKey == key) {
            activeKey = null
            markReturnReady(returnKey)
            returnKey?.let { artworkShape = artworkShapes[it] ?: AppShapes.card }
        }
    }
}

/** How long after a tap its push may still claim the poster it came from. */
private val OriginClaimWindow = 1_500.milliseconds

@OptIn(ExperimentalSharedTransitionApi::class)
internal val LocalSharedTransitionScope =
    staticCompositionLocalOf<SharedTransitionScope?> { null }

internal val LocalSharedMediaTransitionController =
    staticCompositionLocalOf<SharedMediaTransitionController?> { null }

@Composable
internal fun isSharedMediaArtworkActive(key: MediaSharedElementKey?): Boolean {
    val controller = LocalSharedMediaTransitionController.current
    if (key == null || controller == null || LocalSharedTransitionScope.current == null) return false
    // 静息 keeps pages to fades; an artwork flying between them is exactly what it leaves out.
    if (LocalAccessibilityOptions.current.reduceMotion || calmMotion()) return false
    // Derived per poster: a tap changes the answer for one tile, so only that tile recomposes.
    // Comparing in composition made every visible poster recompose on every tap.
    val active by remember(controller, key) {
        derivedStateOf { controller.activeKey == key && !controller.popSuppressed }
    }
    return active
}

/** Wrap a navigation click so matching artwork is registered before the route is pushed. */
@Composable
internal fun sharedMediaOnClick(
    key: MediaSharedElementKey?,
    sourceShape: Shape? = null,
    onClick: () -> Unit,
): () -> Unit {
    val skipShared = LocalAccessibilityOptions.current.reduceMotion || calmMotion()
    val controller = LocalSharedMediaTransitionController.current
    val latestClick by androidx.compose.runtime.rememberUpdatedState(onClick)
    return remember(key, sourceShape, skipShared, controller) {
        {
            if (key != null) {
                if (skipShared) controller?.noteOrigin(key) else controller?.begin(key, sourceShape)
            }
            latestClick()
        }
    }
}

/**
 * Keep the active pair and Cinema's resting detail registered. Removing the hero modifier when
 * the forward flight finished lost its measured bounds before the reverse transition began.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
internal fun Modifier.sharedMediaArtwork(
    key: MediaSharedElementKey?,
    sourceShape: Shape? = null,
    sourceUrls: List<String?> = emptyList(),
): Modifier {
    val controller = LocalSharedMediaTransitionController.current
    val slot = currentCompositeKeyHashCode.hashCode()
    val matches by remember(controller, key, slot, sourceShape) {
        derivedStateOf { key == null || sourceShape == null || controller == null || controller.matches(key, slot) }
    }
    val tracked =
        if (key != null && controller != null && sourceShape != null) {
            if (matches) {
                SideEffect {
                    controller.registerArtworkShape(key, sourceShape)
                    controller.registerArtworkUrls(key, sourceUrls)
                }
            }
            val currentUrls by rememberUpdatedState(sourceUrls)
            pointerInput(key, slot, controller) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    controller.contact(key, slot, currentUrls)
                }
            }
        } else {
            this
        }
    if (!matches) return tracked
    val base = tracked.zoomBackSource(key)
    if (key == null || controller == null || LocalAccessibilityOptions.current.reduceMotion || calmMotion()) return base
    val registered by remember(controller, key) { derivedStateOf { controller.isArtworkRegistered(key) } }
    if (!registered) return base
    val sharedScope = LocalSharedTransitionScope.current ?: return base
    val visibilityScope = LocalNavAnimatedContentScope.current
    val shape = controller.artworkShape
    val overlayShape =
        sourceShape ?: run {
            val rounding =
                visibilityScope.transition.animateFloat(
                    transitionSpec = { Motion.oneTakeFade() },
                    label = "sharedArtworkCorners",
                ) { state ->
                    if (state == EnterExitState.Visible) 0f else 1f
                }
            // Read progress while drawing the overlay, so rounding never recomposes the page each frame.
            remember(shape, rounding) { SharedArtworkClipShape(shape) { rounding.value } }
        }
    return with(sharedScope) {
        base
            .sharedBounds(
                sharedContentState = rememberSharedContentState(key),
                animatedVisibilityScope = visibilityScope,
                // The poster's picture gives way to the page's on the bounds' own clock, so the two
                // arrive together; the default fades ran on a softer spring of their own.
                enter = fadeIn(Motion.oneTakeFade()),
                exit = fadeOut(Motion.oneTakeFade()),
                // 一镜到底's spring, not the route's 280 ms tween: a back pressed mid-morph turns it
                // round from where it is, at the speed it has, where a tween restarted from the far end.
                boundsTransform = { _, _ -> Motion.oneTake(MorphLandingThreshold) },
                resizeMode = SharedTransitionScope.ResizeMode.scaleToBounds(ContentScale.Crop),
                // The incoming poster keeps its exact corners from its first overlay frame. The hero
                // rounds towards them, without baking a second mask into its scaled image texture.
                clipInOverlayDuringTransition = OverlayClip(overlayShape),
            )
    }
}

/**
 * Where the morph may stop: half a pixel from its bounds. The default hundredth of a pixel kept
 * the transition — and the gestures that wait for it — running for a quarter second longer.
 */
private val MorphLandingThreshold = Rect(0.5f, 0.5f, 0.5f, 0.5f)
