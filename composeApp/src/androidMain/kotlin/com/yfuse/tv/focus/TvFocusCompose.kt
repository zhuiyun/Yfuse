package com.yfuse.tv.focus

import android.view.KeyEvent
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.onPreviewKeyEvent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first

/** Lifecycle-aware registry; stale lazy-list requesters are removed when their item leaves composition. */
class TvFocusRequesterRegistry {
    private val requesters = mutableMapOf<FocusTargetId, FocusRequester>()

    // Kept outside Compose state: lazy composition itself registers and unregisters targets.
    private val registrations = MutableStateFlow(0L)

    suspend fun awaitRegistration(targetId: FocusTargetId) {
        registrations.first { contains(targetId) }
    }

    @Synchronized
    fun register(
        targetId: FocusTargetId,
        requester: FocusRequester,
    ) {
        requesters[targetId] = requester
        registrations.value++
    }

    @Synchronized
    fun unregister(
        targetId: FocusTargetId,
        requester: FocusRequester,
    ) {
        if (requesters[targetId] === requester) requesters.remove(targetId)
    }

    @Synchronized
    fun contains(targetId: FocusTargetId): Boolean = targetId in requesters

    /** Returns true when the target is attached and the focus request was dispatched safely. */
    fun requestFocus(targetId: FocusTargetId): Boolean {
        val requester = synchronized(this) { requesters[targetId] } ?: return false
        return runCatching {
            requester.requestFocus()
            true
        }.getOrDefault(false)
    }

    @Synchronized
    fun size(): Int = requesters.size
}

@Composable
fun rememberTvFocusRequesterRegistry(): TvFocusRequesterRegistry = remember { TvFocusRequesterRegistry() }

/**
 * Registers a stable target, records its anchor when focused, and optionally joins a scope model.
 * Set [makeFocusable] to false when a following `clickable`/`pressable` already supplies the
 * focusable node; the requester and focus observer will then attach to that node without creating
 * a duplicate stop.
 */
@Composable
fun Modifier.tvFocusTarget(
    targetId: FocusTargetId,
    anchor: FocusAnchor,
    repository: FocusRepository,
    requesterRegistry: TvFocusRequesterRegistry,
    scopeStateMachine: FocusScopeStateMachine? = null,
    enabled: Boolean = true,
    makeFocusable: Boolean = true,
    onFocused: (FocusAnchor) -> Unit = {},
): Modifier {
    require(targetId.scopeId.isNotBlank()) { "target scope must not be blank" }
    val requester = remember(targetId) { FocusRequester() }
    val latestAnchor = rememberUpdatedState(anchor)
    val latestOnFocused = rememberUpdatedState(onFocused)

    DisposableEffect(targetId, requesterRegistry) {
        requesterRegistry.register(targetId, requester)
        onDispose { requesterRegistry.unregister(targetId, requester) }
    }

    val tracked =
        this
            .focusRequester(requester)
            .onFocusChanged { state ->
                if (state.isFocused) {
                    val focusedAnchor = latestAnchor.value
                    repository.record(focusedAnchor)
                    if (scopeStateMachine?.isActive(targetId.scopeId) == true) {
                        scopeStateMachine.recordFocused(targetId)
                    }
                    latestOnFocused.value(focusedAnchor)
                }
            }
    return if (makeFocusable) tracked.focusable(enabled) else tracked
}

/**
 * Applies a Compose focus group and optionally prevents directional focus from leaving it.
 * Back/dismiss remains an explicit remote intent handled by the dialog owner.
 */
@OptIn(ExperimentalComposeUiApi::class)
fun Modifier.tvFocusScope(trapFocus: Boolean): Modifier =
    then(
        if (trapFocus) {
            // Focus properties must precede the focus target they configure.
            Modifier.focusProperties { exit = { FocusRequester.Cancel } }
        } else {
            Modifier
        },
    ).focusGroup()

/**
 * Resolves an anchor, scrolls its lazy container, waits for attachment, then requests focus.
 */
@Composable
fun RestoreTvFocusEffect(
    request: FocusRestoreRequest,
    repository: FocusRepository,
    requesterRegistry: TvFocusRequesterRegistry,
    policy: FocusRestorePolicy = remember { FocusRestorePolicy() },
    scrollToAnchor: suspend (FocusAnchor) -> Unit = {},
    onDecision: (FocusRestoreDecision) -> Unit = {},
) {
    val latestScrollToAnchor = rememberUpdatedState(scrollToAnchor)
    val latestOnDecision = rememberUpdatedState(onDecision)
    LaunchedEffect(request, repository, requesterRegistry, policy) {
        val decision = policy.resolve(request, repository.last(request.context))
        latestOnDecision.value(decision)
        val target = decision.candidate?.targetId ?: return@LaunchedEffect
        val anchor = decision.anchor ?: return@LaunchedEffect
        latestScrollToAnchor.value(anchor)
        repeat(FOCUS_REQUEST_FRAME_ATTEMPTS) {
            withFrameNanos { }
            if (requesterRegistry.requestFocus(target)) return@LaunchedEffect
        }
    }
}

/**
 * Activates a dialog/panel scope, requests its initial target, and restores its opener on dispose.
 */
@Composable
fun TvFocusScopeEffect(
    scopeId: String,
    kind: FocusScopeKind,
    stateMachine: FocusScopeStateMachine,
    requesterRegistry: TvFocusRequesterRegistry,
    openerTargetId: FocusTargetId? = null,
    initialTargetId: FocusTargetId? = null,
    trapFocus: Boolean = kind == FocusScopeKind.Dialog || kind == FocusScopeKind.Panel,
) {
    DisposableEffect(
        scopeId,
        kind,
        stateMachine,
        requesterRegistry,
        openerTargetId,
        initialTargetId,
        trapFocus,
    ) {
        stateMachine.activate(
            id = scopeId,
            kind = kind,
            trapFocus = trapFocus,
            openerTargetId = openerTargetId,
            initialTargetId = initialTargetId,
        )
        onDispose {
            // A parent scope can remove transient descendants before their effects dispose.
            val returnTarget = stateMachine.deactivateIfActive(scopeId)?.targetId
            if (returnTarget != null) requesterRegistry.requestFocus(returnTarget)
        }
    }

    LaunchedEffect(scopeId, initialTargetId, requesterRegistry) {
        val target = initialTargetId ?: return@LaunchedEffect
        repeat(FOCUS_REQUEST_FRAME_ATTEMPTS) {
            withFrameNanos { }
            if (requesterRegistry.requestFocus(target)) return@LaunchedEffect
        }
    }
}

/**
 * Maps Android TV, Google TV, keyboard, and gamepad keys to semantic intents.
 *
 * A handled key-down is remembered so its matching key-up is consumed too, preventing an
 * underlying clickable from firing a second activation. A long press is 确定 held for
 * [REMOTE_LONG_PRESS_MILLIS], timed by [RemoteLongPressClock] rather than the platform's flag.
 */
@Composable
fun Modifier.tvRemoteKeyHandler(onIntent: (RemoteIntent) -> Boolean): Modifier {
    val latestHandler = rememberUpdatedState(onIntent)
    val consumedDownKeys = remember { mutableSetOf<Int>() }
    val longPressClock = remember { RemoteLongPressClock() }
    return onPreviewKeyEvent { composeEvent ->
        val event = composeEvent.nativeKeyEvent
        val longPress =
            when (event.action) {
                KeyEvent.ACTION_DOWN -> longPressClock.onDown(event.keyCode, event.repeatCount, event.eventTime)
                KeyEvent.ACTION_UP -> {
                    longPressClock.onUp(event.keyCode)
                    false
                }
                else -> false
            }
        if (event.action == KeyEvent.ACTION_UP && consumedDownKeys.remove(event.keyCode)) {
            return@onPreviewKeyEvent true
        }
        // A fresh press is a new gesture. A long press that opened a panel handed focus away
        // before its release, which went to the panel; still remembered here, it swallowed the
        // next press's release and the card's next click did nothing.
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            consumedDownKeys.remove(event.keyCode)
        }
        val intent =
            AndroidRemoteKeyMapper.intent(
                keyCode = event.keyCode,
                action = event.action,
                repeatCount = event.repeatCount,
                isLongPress = longPress,
            ) ?: return@onPreviewKeyEvent false
        val consumed = latestHandler.value(intent)
        if (consumed && event.action == KeyEvent.ACTION_DOWN) {
            consumedDownKeys += event.keyCode
        }
        consumed
    }
}

/**
 * For a panel opened by holding 确定: the rest of that hold — its repeats and its release — stops
 * here instead of reaching the row that has just taken focus. See [RemoteHoldCarryOver].
 */
@Composable
fun Modifier.tvIgnoreOpeningHold(): Modifier {
    val carryOver = remember { RemoteHoldCarryOver() }
    return onPreviewKeyEvent { composeEvent ->
        val event = composeEvent.nativeKeyEvent
        val activate = AndroidRemoteKeyMapper.physicalKey(event.keyCode) == RemotePhysicalKey.Activate
        val phase = event.action == KeyEvent.ACTION_DOWN || event.action == KeyEvent.ACTION_UP
        activate &&
            phase &&
            carryOver.swallow(
                keyCode = event.keyCode,
                down = event.action == KeyEvent.ACTION_DOWN,
                repeatCount = event.repeatCount,
            )
    }
}

private const val FOCUS_REQUEST_FRAME_ATTEMPTS = 3

/** How many more frames [requestFocusWhenAttached] keeps asking for a node still not placed. */
private const val FOCUS_ATTACH_WAIT_FRAMES = 30

/**
 * Requests focus once the requester's node has been placed.
 *
 * A bare `requestFocus()` in a `LaunchedEffect(Unit)` races the first layout pass and finds no
 * node yet — most likely on a cold start or the first frames of a dialog, whose window a slow
 * television can take several frames to lay out. One request after a couple of frames left such a
 * dialog open with nothing focused, and the first 确定 went nowhere. So after [frames] it asks
 * again on every frame until the request lands, for at most [FOCUS_ATTACH_WAIT_FRAMES] more; the
 * `runCatching` covers a node that never appeared.
 */
suspend fun FocusRequester.requestFocusWhenAttached(frames: Int = 2) {
    repeat(frames.coerceAtLeast(1)) { withFrameNanos { } }
    repeat(FOCUS_ATTACH_WAIT_FRAMES) {
        if (runCatching { requestFocus() }.getOrDefault(false)) return
        withFrameNanos { }
    }
}
