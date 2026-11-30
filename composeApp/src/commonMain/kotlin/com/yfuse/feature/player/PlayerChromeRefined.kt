package com.yfuse.feature.player

import com.yfuse.core.designsystem.liquidGlass
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import com.yfuse.core.designsystem.MinTouchTarget
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.AMBIENT_SCRIM_TINT
import com.yfuse.core.designsystem.AmbientLight
import com.yfuse.core.designsystem.AppIcons
import com.yfuse.core.designsystem.AppShapes
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.DolbyChip
import com.yfuse.core.designsystem.HapticSignal
import com.yfuse.core.designsystem.LightEffect
import com.yfuse.core.designsystem.LocalAccessibilityOptions
import com.yfuse.core.designsystem.LocalDialogMotionHost
import com.yfuse.core.designsystem.LocalHaptics
import com.yfuse.core.designsystem.LocalRouteVisible
import com.yfuse.core.designsystem.LocalTips
import com.yfuse.core.designsystem.Motion
import com.yfuse.core.designsystem.PlayerTokens
import com.yfuse.core.designsystem.RollingNumber
import com.yfuse.core.designsystem.Tips
import com.yfuse.core.designsystem.ambientSeekAccent
import com.yfuse.core.designsystem.cssLinearGradient
import com.yfuse.core.designsystem.focusBody
import com.yfuse.core.designsystem.glass
import com.yfuse.core.designsystem.lightFeedback
import com.yfuse.core.designsystem.lightOnAppear
import com.yfuse.core.designsystem.lightOnChange
import com.yfuse.core.designsystem.liveStatus
import com.yfuse.core.designsystem.pressable
import com.yfuse.core.designsystem.rememberAnimatedArtworkAccent
import com.yfuse.core.designsystem.rememberLightFeedback
import com.yfuse.core.designsystem.rememberThrottledValue
import com.yfuse.core.designsystem.rememberTouchTargetFocus
import com.yfuse.core.designsystem.touchTarget
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import com.yfuse.core.designsystem.ThemeIcon as Icon
import com.yfuse.core.designsystem.ThemeText as Text

/**
 * Player top chrome after the control hierarchy was simplified.
 *
 * Episode navigation belongs with the playback controls at the bottom. Cast and overflow are
 * session-level actions, so they live at the top where they no longer compete with subtitles,
 * audio, danmaku and episode navigation for the same narrow strip.
 */
@Composable
internal fun RefinedTopBar(
    title: String,
    subtitle: String,
    scaleMode: VideoScaleMode,
    dolbyVision: Boolean,
    dolbyAtmos: Boolean,
    onBack: () -> Unit,
    onEnterPictureInPicture: (() -> Unit)?,
    /** A tap on 画面 (false) or a held press, which asks for 拉伸填满 (true). */
    onToggleFill: (stretch: Boolean) -> Unit,
    onOpenCast: () -> Unit,
    onOpenMore: () -> Unit,
    watchConnected: Boolean,
    unreadChat: Boolean,
    onOpenChat: () -> Unit,
    modifier: Modifier = Modifier,
    /** 氛围光, read only inside the scrim's draw node; null keeps the plain black scrim. */
    ambientLight: State<AmbientLight>? = null,
    /** 旋转锁 and what holding 聊天 or 投屏 opens; the defaults leave the bar as it was. */
    extras: PlayerChromeExtras = PlayerChromeExtras(),
    /** A key is held open or toggled: keeps the chrome from hiding under the finger. */
    onKeyActivity: () -> Unit = {},
    /** A cast session is live: the key takes the same lit treatment as 弹幕 when it is on. */
    castActive: Boolean = false,
    /**
     * An upright phone window: the clock, battery, 小窗 and 画面比例 keys stay off a bar with no
     * room for them, so the title keeps its line. 小窗 remains the system's gesture away and
     * 画面比例 a pinch away.
     */
    compact: Boolean = false,
) {
    val reduceMotion = LocalAccessibilityOptions.current.reduceMotion
    val haptics = LocalHaptics.current
    // Keep the keys centred with equal safe margins; the scrim still runs edge to edge.
    val cutout = playerCutoutInsets(WindowInsetsSides.Horizontal + WindowInsetsSides.Top)
    Row(
        modifier
            .fillMaxWidth()
            .windowInsetsPadding(cutout)
            .padding(vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircleControl(
                AppIcons.Close,
                "关闭播放器",
                PlayerTopControlSize,
                PlayerTopControlIconSize,
                onClick = onBack,
            )
            Column(Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    Text(
                        title,
                        style = AppTypography.body.strong.copy(shadow = PlayerVideoTextShadow),
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier =
                            Modifier.weight(1f, fill = false)
                                .videoLabelPlate(AppShapes.thumb)
                                .padding(horizontal = 6.dp),
                    )
                    // Both badges are discovered from the stream, not from the library entry, so
                    // they land a beat after the title they sit beside. They expand out of it
                    // rather than appearing on top of it, which is also what stops the title
                    // from snapping narrower under them.
                    AnimatedVisibility(
                        visible = dolbyVision,
                        enter = barControlEnter(reduceMotion),
                        exit = barControlExit(reduceMotion),
                    ) {
                        DolbyChip("VISION", Color.White.copy(alpha = 0.88f))
                    }
                    AnimatedVisibility(
                        visible = dolbyAtmos,
                        enter = barControlEnter(reduceMotion),
                        exit = barControlExit(reduceMotion),
                    ) {
                        DolbyChip("ATMOS", Color.White.copy(alpha = 0.88f))
                    }
                }
                // The readout is assembled from engine diagnostics, so it arrives after the title
                // and goes away again whenever a source stops reporting. Growing the line rather
                // than inserting it keeps the title from hopping up and down the bar. The last
                // non-empty text is kept so the line still has something to say on its way out.
                val shownSubtitle = rememberLastPlayerChromeLine(subtitle.takeIf(String::isNotEmpty)).orEmpty()
                AnimatedVisibility(
                    visible = subtitle.isNotEmpty(),
                    enter = barLineEnter(reduceMotion),
                    exit = barLineExit(reduceMotion),
                ) {
                    Text(
                        shownSubtitle,
                        style = AppTypography.caption.regular.copy(shadow = PlayerVideoTextShadow),
                        color = Color.White.copy(alpha = 0.90f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier =
                            Modifier.padding(top = 2.dp)
                                .videoLabelPlate(AppShapes.thumb)
                                .padding(horizontal = 6.dp),
                    )
                }
            }
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (!compact) {
                PlayerClock()
                PlayerBatteryStatus()
                Spacer(Modifier.width(6.dp))
            }
            AnimatedVisibility(
                visible = watchConnected,
                enter = barControlEnter(reduceMotion),
                exit = barControlExit(reduceMotion),
            ) {
                // 有新消息 is a change of treatment on one key rather than a second key, so the
                // disc fills through a crossfade instead of being swapped for a filled one.
                // 一起看贴纸轮盘 is held on the container, not the key: a message arriving mid-hold swaps
                // the key for its unread twin, and would take the finger's gesture with it.
                AnimatedContent(
                    targetState = unreadChat,
                    modifier =
                        Modifier
                            .lightOnChange(unreadChat, LightEffect.Converge, emitWhen = unreadChat)
                            .stickerFanKey(extras, onKeyActivity),
                    contentKey = { it },
                    transitionSpec = { barSwapTransform(reduceMotion) },
                    label = "player-chat-unread",
                ) { unread ->
                    CircleControl(
                        AppIcons.Chat,
                        if (unread) "房间聊天，有新消息" else "房间聊天",
                        PlayerTopControlSize,
                        PlayerTopControlIconSize,
                        filled = unread,
                        onClick = onOpenChat,
                        modifier = Modifier.semantics { customActions = stickerKeyActions(extras, haptics) },
                    )
                }
            }
            if (!compact) {
                onEnterPictureInPicture?.let { enter ->
                    CircleControl(
                        AppIcons.PictureInPicture,
                        "小窗播放",
                        PlayerTopControlSize,
                        PlayerTopControlIconSize,
                        onClick = enter,
                    )
                }
                // One key with two readings, so the glyph dissolves into the other one inside the key,
                // which keeps its size and, once pressed, a keyboard's or a screen reader's focus. It
                // names the mode it is in: 拉伸填满 used to be read out as 填充.
                CircleControl(
                    icon = if (scaleMode == VideoScaleMode.Fit) AppIcons.AspectFit else AppIcons.AspectFill,
                    description = "画面比例：${scaleMode.label}",
                    size = PlayerTopControlSize,
                    iconSize = PlayerTopControlIconSize,
                    crossfadeIcon = true,
                    onClick = { onToggleFill(false) },
                    onLongClick = { onToggleFill(true) },
                    onLongClickLabel = if (scaleMode == VideoScaleMode.Stretch) "恢复适应" else "拉伸填满",
                )
            }
            extras.rotationLock?.let { lock ->
                // 旋转锁 changes its glyph in place the way 画面比例 beside it does.
                RotationLockKey(lock, lock.locked, onKeyActivity)
            }
            // 按住拖送: held, the key drops its recent devices underneath; tapped, it opens 投屏 as before.
            CircleControl(
                icon = AppIcons.Cast,
                // Also while connecting, so not 已连接.
                description = if (castActive) "投屏中" else "投屏",
                size = PlayerTopControlSize,
                iconSize = PlayerTopControlIconSize,
                active = castActive,
                onClick = onOpenCast,
                modifier =
                    Modifier
                        .castListKey(extras, onKeyActivity)
                        .semantics { customActions = castKeyActions(extras) },
            )
            CircleControl(
                AppIcons.More,
                "更多",
                PlayerTopControlSize,
                PlayerTopControlIconSize,
                onClick = onOpenMore,
            )
        }
    }
}

internal val PlayerTopControlSize = 28.dp
internal val PlayerTopControlIconSize = 20.dp

/**
 * Bottom playback chrome with a stable progress row. Auto-skip is deliberately not a child of
 * this Column, so appearing/disappearing countdown text can never move the seek bar vertically.
 */
@Composable
internal fun RefinedBottomBar(
    state: PlaybackTransportState,
    seekLocked: Boolean,
    onPlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onSeek: (Long) -> Unit,
    onStepSeek: (Long) -> Unit = onSeek,
    onScrub: () -> Unit,
    /** The finger has left the rail, whether the drag was committed or cancelled. */
    onScrubEnd: () -> Unit = {},
    trickplay: TrickplayStoryboard?,
    progressMarkers: List<PlaybackProgressMarker>,
    hasEpisodes: Boolean,
    onOpenEpisodes: () -> Unit,
    hasMultipleSources: Boolean,
    onOpenSources: () -> Unit,
    onOpenSubtitles: () -> Unit,
    onOpenAudio: () -> Unit,
    onOpenSpeed: () -> Unit,
    skipSettingsAvailable: Boolean,
    onOpenSkipSettings: () -> Unit,
    danmakuEnabled: Boolean,
    /** A tap on 弹幕: comments on or off where they are. */
    onToggleDanmaku: () -> Unit,
    /** A held 弹幕: the panel, for what shows and where it comes from. */
    onOpenDanmaku: () -> Unit,
    artworkUrl: String?,
    artworkIdentity: Any?,
    modifier: Modifier = Modifier,
    /** 氛围光; the scrim reads it per frame, the seek accent follows its mean. Null keeps both plain. */
    ambientLight: State<AmbientLight>? = null,
    /** 弹幕热度, read while the rail draws; null draws no curve. */
    danmakuHeat: () -> DanmakuHeat? = { null },
    /** 没听清 behind a held ⟲10; null keeps the key a plain rewind. */
    onSeekBackwardLongPress: (() -> Unit)? = null,
    /** See [TransportRow]: where a remote's focus lands when the controls come up. */
    playKeyModifier: Modifier = Modifier,
    /** An upright phone window: the transport and the keys stack, 选集 first. */
    compact: Boolean = false,
    speedUnavailableReason: String? = null,
    showEndsAt: Boolean = true,
) {
    // A new timeline sample arrives twice a second, and this function is called with it. Only
    // this frame stops here: everything below takes the holder and reads it from a draw or a
    // layout lambda, so a new position repaints the rail instead of recomposing the transport
    // row, the six chip keys, their three AnimatedVisibility scopes and the full-width scrim.
    val timeline = rememberUpdatedState(state)
    // The identity is usually a boxed item index. Held by value rather than by box, so the bar
    // below compares equal to last frame's even when the platform hands out a new Integer.
    val stableArtworkIdentity = remember(artworkIdentity) { artworkIdentity }
    RefinedBottomBarContent(
        timeline = timeline,
        buttons = state.buttons,
        durationMs = state.durationMs,
        speed = state.speed,
        seekLocked = seekLocked,
        onPlayPause = onPlayPause,
        onPrevious = onPrevious,
        onNext = onNext,
        onSeek = onSeek,
        onStepSeek = onStepSeek,
        onScrub = onScrub,
        onScrubEnd = onScrubEnd,
        trickplay = trickplay,
        progressMarkers = progressMarkers,
        hasEpisodes = hasEpisodes,
        onOpenEpisodes = onOpenEpisodes,
        hasMultipleSources = hasMultipleSources,
        onOpenSources = onOpenSources,
        onOpenSubtitles = onOpenSubtitles,
        onOpenAudio = onOpenAudio,
        onOpenSpeed = onOpenSpeed,
        skipSettingsAvailable = skipSettingsAvailable,
        onOpenSkipSettings = onOpenSkipSettings,
        danmakuEnabled = danmakuEnabled,
        onToggleDanmaku = onToggleDanmaku,
        onOpenDanmaku = onOpenDanmaku,
        artworkUrl = artworkUrl,
        artworkIdentity = stableArtworkIdentity,
        modifier = modifier,
        ambientLight = ambientLight,
        danmakuHeat = danmakuHeat,
        onSeekBackwardLongPress = onSeekBackwardLongPress,
        playKeyModifier = playKeyModifier,
        compact = compact,
        speedUnavailableReason = speedUnavailableReason,
        showEndsAt = showEndsAt,
    )
}

@Composable
private fun RefinedBottomBarContent(
    timeline: State<PlaybackTransportState>,
    buttons: PlaybackButtonState,
    durationMs: Long,
    speed: Float,
    seekLocked: Boolean,
    onPlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onSeek: (Long) -> Unit,
    onStepSeek: (Long) -> Unit,
    onScrub: () -> Unit,
    onScrubEnd: () -> Unit,
    trickplay: TrickplayStoryboard?,
    progressMarkers: List<PlaybackProgressMarker>,
    hasEpisodes: Boolean,
    onOpenEpisodes: () -> Unit,
    hasMultipleSources: Boolean,
    onOpenSources: () -> Unit,
    onOpenSubtitles: () -> Unit,
    onOpenAudio: () -> Unit,
    onOpenSpeed: () -> Unit,
    skipSettingsAvailable: Boolean,
    onOpenSkipSettings: () -> Unit,
    danmakuEnabled: Boolean,
    /** A tap on 弹幕: comments on or off where they are. */
    onToggleDanmaku: () -> Unit,
    /** A held 弹幕: the panel, for what shows and where it comes from. */
    onOpenDanmaku: () -> Unit,
    artworkUrl: String?,
    artworkIdentity: Any?,
    modifier: Modifier = Modifier,
    ambientLight: State<AmbientLight>? = null,
    danmakuHeat: () -> DanmakuHeat? = { null },
    onSeekBackwardLongPress: (() -> Unit)? = null,
    playKeyModifier: Modifier = Modifier,
    compact: Boolean = false,
    speedUnavailableReason: String? = null,
    showEndsAt: Boolean = true,
) {
    val reduceMotion = LocalAccessibilityOptions.current.reduceMotion
    val tips = LocalTips.current
    // Where the finger left the thumb. Read from derived state only, never from composition:
    // under a drag it changes sixty times a second.
    val scrubbed = remember { mutableStateOf<Float?>(null) }
    // The fraction a committed seek is still waiting for the engine to reach, and the one a
    // cancelled drag is travelling back from.
    var pendingSeek by remember { mutableStateOf<Float?>(null) }
    var cancelledFrom by remember { mutableStateOf<Float?>(null) }
    val releasing = remember { mutableStateOf<Float?>(null) }
    val scrubbing = remember { derivedStateOf { scrubbed.value != null } }
    // How finely the bar is being dragged and how far up the finger is, for the preview to follow.
    val scrubUi = remember { SeekScrubUi() }
    val shownFraction =
        remember {
            derivedStateOf {
                scrubbed.value
                    ?: releasing.value
                    ?: playbackProgressFraction(timeline.value.positionMs, timeline.value.durationMs)
            }
        }
    val bufferedFraction =
        remember {
            derivedStateOf {
                playbackProgressFraction(timeline.value.bufferedPositionMs, timeline.value.durationMs)
            }
        }
    val shownPositionMs =
        remember {
            {
                val held = scrubbed.value ?: releasing.value
                if (held != null) scrubPositionMs(held, timeline.value.durationMs) else timeline.value.positionMs
            }
        }
    // A committed seek is not reported back for about half a second. Clearing the scrubbed
    // fraction on release therefore threw the thumb back to where the film still was and then
    // forward again — twice the distance, in the wrong order. It stays where the finger left it
    // until the engine's own position arrives there, or until the seek has plainly not landed.
    LaunchedEffect(pendingSeek) {
        val target = pendingSeek ?: return@LaunchedEffect
        val targetMs = scrubPositionMs(target, timeline.value.durationMs)
        withTimeoutOrNull(SEEK_COMMIT_TIMEOUT_MS) {
            snapshotFlow { timeline.value.positionMs }
                .first { abs(it - targetMs) <= SEEK_COMMIT_EPSILON_MS }
        }
        scrubbed.value = null
        pendingSeek = null
    }
    // A cancelled drag has no seek behind it, so the thumb travels back to the playhead rather
    // than teleporting to it.
    LaunchedEffect(cancelledFrom, reduceMotion) {
        val from = cancelledFrom
        if (from == null || reduceMotion) {
            releasing.value = null
            cancelledFrom = null
            return@LaunchedEffect
        }
        releasing.value = from
        Animatable(from).animateTo(
            playbackProgressFraction(timeline.value.positionMs, timeline.value.durationMs),
            Motion.settle(),
        ) { releasing.value = value }
        releasing.value = null
        cancelledFrom = null
    }
    val artworkAccent =
        rememberAnimatedArtworkAccent(
            url = artworkUrl,
            fallback = PlayerTokens.progressAccentFallback,
            darkTheme = true,
            identity = artworkIdentity,
        )
    // Read only from the seek bar's draw nodes. The ambient transition already owns the clock.
    val progressAccent =
        remember(ambientLight, artworkAccent) {
            { ambientSeekAccent(ambientLight?.value, artworkAccent.value) }
        }

    // Match the title bar's equal safe margins for the keys and the seek rail.
    val cutout = playerCutoutInsets(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)
    Column(
        modifier
            .fillMaxWidth()
            .windowInsetsPadding(cutout)
            .padding(top = 10.dp, bottom = 16.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(Modifier.height(44.dp), contentAlignment = Alignment.Center) {
                RefinedTimeText(durationMs) { shownPositionMs().coerceAtLeast(0L) / 1_000L }
            }
            Column(Modifier.weight(1f)) {
                val preview = trickplay
                val chapters = remember(progressMarkers) { progressMarkers.chapterMarkers() }
                val filmstripFrames =
                    remember(preview, durationMs) {
                        preview
                            ?.takeIf { durationMs > 0L }
                            ?.let { SeekFilmstripFrames(it, durationMs) }
                            ?.takeIf { it.count > 1 }
                    }
                val retainedPreview = remember { mutableStateOf<TrickplayStoryboard?>(null) }
                var hoverFraction by remember { mutableStateOf<Float?>(null) }
                LaunchedEffect(preview) {
                    if (preview != null) retainedPreview.value = preview
                }
                val activeHoverFraction = hoverFraction.takeUnless { scrubbing.value }
                if (preview == null && scrubbing.value) {
                    UnavailableSeekPreview(shownPositionMs(), "timeline")
                }
                AnimatedVisibility(
                    visible = (scrubbing.value || activeHoverFraction != null) && preview != null,
                    enter =
                        if (reduceMotion) {
                            EnterTransition.None
                        } else {
                            fadeIn(tween(Motion.QUICK, easing = Motion.Curve)) +
                                scaleIn(Motion.settle(), initialScale = 0.92f) +
                                // Unclipped: the card rises with the finger, out of the room it opened.
                                expandVertically(Motion.settle(), expandFrom = Alignment.Bottom, clip = false)
                        },
                    exit =
                        if (reduceMotion) {
                            ExitTransition.None
                        } else {
                            fadeOut(tween(Motion.QUICK, easing = Motion.Curve)) +
                                scaleOut(tween(Motion.QUICK, easing = Motion.Curve), targetScale = 0.96f) +
                                shrinkVertically(
                                    tween(Motion.QUICK, easing = Motion.Curve),
                                    shrinkTowards = Alignment.Bottom,
                                    clip = false,
                                )
                        },
                ) {
                    val activePreview = preview ?: retainedPreview.value
                    if (activePreview != null) {
                        val previewHeight = trickplayPreviewHeight(activePreview, chapterLine = chapters.isNotEmpty())
                        BoxWithConstraints(
                            Modifier
                                .fillMaxWidth()
                                .height(previewHeight + 8.dp),
                        ) {
                            // The still follows the finger, so the card is placed rather than
                            // laid out again on every sample of it: sideways with the thumb, and up
                            // with the finger, which would otherwise cover it in the finer tiers.
                            val trackWidthPx = constraints.maxWidth
                            val tier = scrubUi.tier
                            val scrubFadeMs = if (reduceMotion) 0 else Motion.QUICK
                            androidx.compose.animation.AnimatedVisibility(
                                visible = tier != SeekScrubTier.Filmstrip || activeHoverFraction != null,
                                enter = fadeIn(Motion.tween(scrubFadeMs)),
                                exit = fadeOut(Motion.tween(scrubFadeMs)),
                                label = "seek-preview-card",
                            ) {
                                // Read 60fps scrub position (or desktop/tablet mouse hover fraction)
                                // only inside the preview slot.
                                val previewPositionMs =
                                    activeHoverFraction?.let { (it * durationMs).toLong().coerceIn(0L, durationMs) }
                                        ?: shownPositionMs()
                                val previewFraction = activeHoverFraction ?: shownFraction.value
                                TrickplayPreview(
                                    storyboard = activePreview,
                                    positionMs = previewPositionMs,
                                    chapter = chapterNameAt(chapters, previewPositionMs),
                                    chapterLine = chapters.isNotEmpty(),
                                    timeSuffix = SEEK_FINE_LABEL.takeIf { activeHoverFraction == null && tier == SeekScrubTier.Fine },
                                    modifier =
                                        Modifier
                                            .offset {
                                                val cardPx = RefinedTrickplayPreviewWidth.roundToPx()
                                                IntOffset(
                                                    x =
                                                        (trackWidthPx * previewFraction - cardPx / 2f)
                                                            .toInt()
                                                            .coerceIn(0, (trackWidthPx - cardPx).coerceAtLeast(0)),
                                                    y =
                                                        if (activeHoverFraction != null) {
                                                            0
                                                        } else {
                                                            -scrubUi.previewLiftPx(SeekPreviewMaxLift.toPx())
                                                        },
                                                )
                                            }.lightOnAppear(enabled = !reduceMotion),
                                )
                            }
                            // 胶片条 takes the card's place once the finger is high enough, centred
                            // on the thumb and stepping a frame at a time under it.
                            if (filmstripFrames != null) {
                                val slots =
                                    with(LocalDensity.current) {
                                        filmstripSlots(
                                            availablePx = trackWidthPx.toFloat(),
                                            framePx = SeekFilmstripFrameWidth.toPx(),
                                            gapPx = SeekFilmstripGap.toPx(),
                                            paddingPx = SeekFilmstripPadding.toPx(),
                                        )
                                    }
                                androidx.compose.animation.AnimatedVisibility(
                                    visible = tier == SeekScrubTier.Filmstrip,
                                    enter = fadeIn(Motion.tween(if (reduceMotion) 0 else Motion.QUICK)),
                                    exit = fadeOut(Motion.tween(if (reduceMotion) 0 else Motion.QUICK)),
                                    modifier = Modifier.align(Alignment.BottomStart),
                                ) {
                                    SeekFilmstrip(
                                        storyboard = activePreview,
                                        frames = filmstripFrames,
                                        selected = scrubUi.frame,
                                        slots = slots,
                                        modifier =
                                            Modifier.offset {
                                                val stripPx = filmstripWidth(slots).roundToPx()
                                                IntOffset(
                                                    x =
                                                        (trackWidthPx * shownFraction.value - stripPx / 2f)
                                                            .toInt()
                                                            .coerceIn(0, (trackWidthPx - stripPx).coerceAtLeast(0)),
                                                    y =
                                                        -scrubUi.previewLiftPx(SeekPreviewMaxLift.toPx()) -
                                                            SeekFilmstripRise.roundToPx(),
                                                )
                                            },
                                    )
                                }
                            }
                        }
                    }
                }
                StandardSeekBar(
                    fraction = shownFraction,
                    bufferedFraction = bufferedFraction,
                    bufferedRanges = { timeline.value.bufferSnapshot.ranges },
                    positionMs = shownPositionMs,
                    durationMs = durationMs,
                    progressMarkers = progressMarkers,
                    accent = progressAccent,
                    onPress = onScrub,
                    enabled = !seekLocked && durationMs > 0L,
                    showTimeBubble = trickplay == null,
                    trickplay = trickplay,
                    scrub = scrubUi,
                    onHoverFractionChanged = { hoverFraction = it },
                    heat = danmakuHeat,
                    onScrubTo = {
                        scrubbed.value = it
                        if (pendingSeek != null) pendingSeek = null
                        if (cancelledFrom != null) cancelledFrom = null
                        releasing.value = null
                        onScrub()
                    },
                    onCommit = {
                        // Stays on the committed fraction; the effect above lets go of it once
                        // the engine reports its way there.
                        scrubbed.value = it
                        pendingSeek = it
                        onSeek(scrubPositionMs(it, timeline.value.durationMs))
                        onScrubEnd()
                    },
                    onCancel = {
                        // Handed to the release animation in the same breath, so the thumb never
                        // shows the playhead's position for the frame in between.
                        releasing.value = scrubbed.value
                        cancelledFrom = scrubbed.value
                        scrubbed.value = null
                        onScrubEnd()
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Box(Modifier.height(44.dp), contentAlignment = Alignment.Center) {
                RefinedTimeText(durationMs) { durationMs.coerceAtLeast(0L) / 1_000L }
                // The changing wall-clock label must not participate in the rail's measurement.
                // Anchor its right edge to the duration's safe margin and allow it to extend left.
                if (showEndsAt) {
                    Box(Modifier.matchParentSize().offset(y = (-6).dp), contentAlignment = Alignment.TopEnd) {
                        PlaybackEndsAt(
                            positionMs = shownPositionMs,
                            durationMs = durationMs,
                            speed = speed,
                            modifier = Modifier.wrapContentWidth(Alignment.End, unbounded = true),
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(4.dp))

        val transport: @Composable () -> Unit = {
            TransportRow(
                state = buttons,
                locked = seekLocked,
                onPlayPause = onPlayPause,
                onPrevious = onPrevious,
                onNext = onNext,
                onSeekBackward = {
                    onStepSeek((timeline.value.positionMs - REFINED_SEEK_STEP_MS).coerceAtLeast(0L))
                },
                onSeekForward = {
                    val latest = timeline.value
                    val target = latest.positionMs + REFINED_SEEK_STEP_MS
                    onStepSeek(if (latest.durationMs > 0L) target.coerceAtMost(latest.durationMs) else target)
                },
                onSeekBackwardLongPress = onSeekBackwardLongPress,
                playKeyModifier = playKeyModifier,
            )
        }
        val episodesKey: @Composable RowScope.(BarKeySpec) -> Unit = { spec ->
            AnimatedVisibility(
                visible = hasEpisodes,
                enter = barControlEnter(reduceMotion),
                exit = barControlExit(reduceMotion),
            ) {
                BarKeyLabelled("选集", spec) {
                    CircleControl(
                        icon = AppIcons.EpisodeList,
                        description = "选集",
                        size = spec.ring,
                        iconSize = spec.icon,
                        onClick = onOpenEpisodes,
                    )
                }
            }
        }
        val keys: @Composable RowScope.(BarKeySpec) -> Unit = { spec ->
            // In a 短剧's upright window 选集 is the key reached for most, so it leads there.
            if (compact) episodesKey(spec)
            BarKeyLabelled("字幕", spec) {
                PlayerMenuKey(onOpenSubtitles) { bounds, open ->
                    CircleControl(AppIcons.Subtitle, "字幕", spec.ring, spec.icon, onClick = open, ringModifier = bounds)
                }
            }
            BarKeyLabelled("音轨", spec) {
                PlayerMenuKey(onOpenAudio) { bounds, open ->
                    CircleControl(
                        AppIcons.AudioTrack,
                        "音轨",
                        spec.ring,
                        spec.icon,
                        onClick = open,
                        ringModifier = bounds,
                    )
                }
            }
            // 弹幕 is switched far more often than it is set up, so a tap switches it and the
            // panel waits behind a held press. Off is struck through: the lit fill alone, a 12%
            // wash behind a small glyph, was lost against the picture, and a tap looked like nothing.
            BarKeyLabelled("弹幕", spec) {
                CircleControl(
                    icon = if (danmakuEnabled) AppIcons.Danmaku else AppIcons.DanmakuOff,
                    description = if (danmakuEnabled) "弹幕，已开启" else "弹幕，已关闭",
                    size = spec.ring,
                    iconSize = spec.icon,
                    active = danmakuEnabled,
                    crossfadeIcon = true,
                    onClick = onToggleDanmaku,
                    onLongClick = {
                        tips?.markUsed(Tips.PLAYER_DANMAKU_KEY)
                        onOpenDanmaku()
                    },
                    onLongClickLabel = "弹幕设置",
                )
            }
            BarKeyLabelled("倍速", spec) {
                PlayerMenuKey(onOpenSpeed) { bounds, open ->
                    RefinedSpeedControl(speed, open, spec.ring, speedUnavailableReason, bounds)
                }
            }
            // Which of these three exist is decided by the item, and the item changes under
            // the bar every time the queue advances: a source list resolves, a series gains
            // 片头 markers, a film has no 选集. Each one used to blink into the cluster and
            // shove its neighbours across; the row's width follows them instead.
            AnimatedVisibility(
                visible = hasMultipleSources,
                enter = barControlEnter(reduceMotion),
                exit = barControlExit(reduceMotion),
            ) {
                BarKeyLabelled("服务器", spec) {
                    CircleControl(
                        AppIcons.PlaybackSource,
                        "播放服务器",
                        spec.ring,
                        spec.icon,
                        onClick = onOpenSources,
                    )
                }
            }
            AnimatedVisibility(
                visible = skipSettingsAvailable,
                enter = barControlEnter(reduceMotion),
                exit = barControlExit(reduceMotion),
            ) {
                BarKeyLabelled("片头片尾", spec) {
                    CircleControl(
                        AppIcons.SkipMarkers,
                        "标记片头片尾",
                        spec.ring,
                        spec.icon,
                        onClick = onOpenSkipSettings,
                    )
                }
            }
            if (!compact) episodesKey(spec)
        }
        val largeText = LocalAccessibilityOptions.current.largeText || LocalDensity.current.fontScale >= 1.3f
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val spec = barKeySpec(maxWidth, compact, largeText)
            if (compact) {
                // An upright phone is about 400dp across and the landscape row needs some 600: the
                // transport takes a line of its own and the keys share the next one evenly.
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    transport()
                    Spacer(Modifier.height(6.dp))
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically,
                    ) { keys(spec) }
                }
            } else {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    transport()
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(if (spec.labels) 6.dp else 3.dp),
                        verticalAlignment = if (spec.labels) Alignment.Top else Alignment.CenterVertically,
                    ) { keys(spec) }
                }
            }
        }
    }
}

/** How big the bar's keys are drawn, and whether a short label sits under each. */
internal data class BarKeySpec(
    val ring: Dp,
    val icon: Dp,
    val labels: Boolean = false,
)

/** The most keys the row can hold: 字幕, 音轨, 弹幕, 倍速, 服务器, 片头片尾 and 选集. */
private const val BAR_KEY_COUNT = 7

/** The transport beside them: five 28 dp rings with their touch padding, 10 dp apart. */
private val BarTransportWidth = 250.dp

/**
 * Compact secondary actions: 16 dp glyphs in 28 dp rings, with a larger option under 大号文字.
 * CircleControl keeps its separate 48 dp touch target. A landscape bar with room to spare names
 * each key underneath; television chrome still applies its own minimum ring size.
 */
internal fun barKeySpec(
    width: Dp,
    compact: Boolean,
    largeText: Boolean,
): BarKeySpec {
    fun needed(ring: Dp): Dp {
        val keys = (ring + ControlTouchPadding * 2) * BAR_KEY_COUNT
        return if (compact) keys else BarTransportWidth + keys + 3.dp * (BAR_KEY_COUNT - 1)
    }
    val sizes =
        listOfNotNull(
            BarKeySpec(30.dp, 18.dp).takeIf { largeText },
            BarKeySpec(28.dp, 16.dp),
            BarKeySpec(26.dp, 14.dp),
        )
    val fitting = sizes.firstOrNull { needed(it.ring) <= width } ?: BarKeySpec(24.dp, 12.dp)
    // Labels are wider than their keys (片头片尾 is four characters): only a wide sideways bar.
    val labels = !compact && width >= needed(fitting.ring) + BarLabelAllowance
    return fitting.copy(labels = labels)
}

private val BarLabelAllowance = 220.dp

@Composable
private fun PlayerMenuKey(
    onOpen: () -> Unit,
    content: @Composable (Modifier, () -> Unit) -> Unit,
) {
    val host = LocalDialogMotionHost.current
    var coordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    content(Modifier.onGloballyPositioned { coordinates = it }) {
        coordinates?.takeIf { it.isAttached }?.boundsInWindow()?.let(host::openFromControl)
        onOpen()
    }
}

/** [key] with its [label] underneath when [spec] has room for labels; read once, by the key itself. */
@Composable
private fun BarKeyLabelled(
    label: String,
    spec: BarKeySpec,
    key: @Composable () -> Unit,
) {
    if (!spec.labels) {
        key()
        return
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        key()
        Text(
            label,
            style = AppTypography.caption.regular.copy(shadow = PlayerVideoTextShadow),
            color = Color.White.copy(alpha = 0.88f),
            maxLines = 1,
            // The key already says it; the label is for eyes only.
            modifier = Modifier.offset(y = (-4).dp).clearAndSetSemantics {},
        )
    }
}

/** Compact non-layout-affecting countdown. Tapping it cancels this one automatic skip. */
@Composable
internal fun CompactAutoSkipPill(
    label: String,
    /** The countdown's meaning without its seconds — said once, as the pill arrives. */
    announcement: String,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    /** What a tap does, as a screen reader names it: 取消 a countdown, 撤销 a skip already made. */
    clickLabel: String = "取消自动跳过",
    /** The ✕; a 撤销 that already says what it does has no use for one. */
    dismissIcon: Boolean = true,
) {
    Box(
        modifier
            .pressable(focusShape = AppShapes.pill, onClickLabel = clickLabel, onClick = onCancel)
            .touchTarget()
            // Live, but with the ticking label left out of the spoken tree: every second would
            // otherwise be read out. The live region goes before the clear, which would drop it.
            .liveStatus()
            .clearAndSetSemantics { contentDescription = announcement },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier
                .height(30.dp)
                .glass(
                    shape = AppShapes.pill,
                    fill = Color.Black.copy(alpha = 0.58f),
                    border = Color.White.copy(alpha = 0.22f),
                ).padding(horizontal = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
            label,
            style = AppTypography.caption.medium,
            color = Color.White.copy(alpha = 0.88f),
            maxLines = 1,
        )
        if (dismissIcon) {
            Icon(
                AppIcons.Close,
                contentDescription = clickLabel,
                tint = Color.White.copy(alpha = 0.68f),
                modifier = Modifier.size(10.dp),
            )
        }
        }
    }
}

/**
 * How a control that comes and goes inside one of the bars arrives and leaves.
 *
 * Expanding, not only fading: these rows are laid out horizontally with a fixed gap, so a control
 * that simply appears shoves every neighbour sideways in a single frame — the 选集 key landing
 * when a series loads used to move 字幕, 音轨 and 弹幕 with it. The row's width follows the
 * control instead. Under 减弱动态效果 the fade stays and the travel goes: chrome appearing over a
 * moving picture is harder to follow than chrome that fades, and a fade is not the kind of motion
 * that setting exists to suppress.
 */
private fun barControlEnter(reduceMotion: Boolean): EnterTransition =
    if (reduceMotion) {
        fadeIn(snap())
    } else {
        fadeIn(tween(Motion.QUICK, easing = Motion.Curve)) +
            expandHorizontally(
                tween(Motion.QUICK, easing = Motion.Curve),
                expandFrom = Alignment.Start,
            )
    }

private fun barControlExit(reduceMotion: Boolean): ExitTransition =
    if (reduceMotion) {
        fadeOut(snap())
    } else {
        fadeOut(tween(Motion.QUICK, easing = Motion.Curve)) +
            shrinkHorizontally(
                tween(Motion.QUICK, easing = Motion.Curve),
                shrinkTowards = Alignment.Start,
            )
    }

/** [barControlEnter] for a line stacked under another one rather than a key beside one. */
private fun barLineEnter(reduceMotion: Boolean): EnterTransition =
    if (reduceMotion) {
        fadeIn(snap())
    } else {
        fadeIn(tween(Motion.QUICK, easing = Motion.Curve)) +
            expandVertically(
                tween(Motion.QUICK, easing = Motion.Curve),
                expandFrom = Alignment.Top,
            )
    }

private fun barLineExit(reduceMotion: Boolean): ExitTransition =
    if (reduceMotion) {
        fadeOut(snap())
    } else {
        fadeOut(tween(Motion.QUICK, easing = Motion.Curve)) +
            shrinkVertically(
                tween(Motion.QUICK, easing = Motion.Curve),
                shrinkTowards = Alignment.Top,
            )
    }

/**
 * One control changing what it shows without changing size.
 *
 * Deliberately no size transform: these keys are fixed discs and fixed rings, and 1× handing over
 * to 1.75× must not make the key breathe. The bars' layout stays where it is.
 */
private fun AnimatedContentTransitionScope<*>.barSwapTransform(reduceMotion: Boolean): ContentTransform {
    val duration = if (reduceMotion) 0 else Motion.QUICK
    return (
        fadeIn(tween(duration, easing = Motion.Curve)) togetherWith
            fadeOut(tween(duration, easing = Motion.Curve))
    ).using(null)
}

@Composable
private fun RefinedSpeedControl(
    speed: Float,
    onClick: () -> Unit,
    ringSize: Dp,
    unavailableReason: String?,
    ringModifier: Modifier = Modifier,
) {
    val interactions = remember { MutableInteractionSource() }
    val reduceMotion = LocalAccessibilityOptions.current.reduceMotion
    val figure = if (speed % 1f == 0f) "${speed.toInt()}" else "$speed"
    val label = if (unavailableReason == null) "$figure×" else "倍速"
    // The same ring as its neighbours ([barKeySpec]), larger across a room.
    val ring = chromeKeySize(ringSize)
    val keyFocus = rememberTouchTargetFocus(CircleShape)
    Box(
        Modifier
            // Named for what it sets, with the rate as its state: read out, 「1.25×」 alone was a
            // number with nothing to say what it was the rate of.
            .pressable(
                enabled = unavailableReason == null,
                label = "播放速度",
                focusShape = keyFocus,
                interactionSource = interactions,
                lightFeedback = false,
                onClick = onClick,
            ).touchTarget()
            .semantics { stateDescription = unavailableReason ?: "$figure 倍" }
            .graphicsLayer { alpha = if (unavailableReason == null) 1f else 0.44f }
            .size(ring + ControlTouchPadding * 2),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            ringModifier
                .size(ring)
                .focusBody(keyFocus)
                .playerControlRim(interactions),
            contentAlignment = Alignment.Center,
        ) {
            androidx.compose.animation.Crossfade(
                targetState = label,
                animationSpec = Motion.tween(if (reduceMotion) 0 else Motion.QUICK),
                label = "player-speed-readout",
            ) { current ->
                Text(
                    current,
                    style = AppTypography.caption.strong,
                    color = Color.White,
                    maxLines = 1,
                    modifier = Modifier.clearAndSetSemantics {},
                )
            }
        }
    }
}

/**
 * A clock that reads its own source.
 *
 * [seconds] is a lambda rather than a number so the position lands here instead of in the bar
 * that contains it: the readout changes once a second, and the row around it never has to.
 */
@Composable
private fun RefinedTimeText(
    durationMs: Long,
    seconds: () -> Long,
) {
    val latestSeconds by rememberUpdatedState(seconds)
    val label by remember { derivedStateOf { formatTime(latestSeconds() * 1_000L) } }
    val shownLabel = rememberThrottledValue(label)
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val style = AppTypography.caption.regular
    val reservedWidth =
        remember(durationMs, density, measurer, style) {
            // RollingNumber measures separate tabular glyphs. Reserve the entire movie's
            // clock format so crossing an hour never moves the rail beneath a held finger.
            val clock = formatTime(durationMs.coerceAtLeast(0L))
            val digitStyle = style.copy(fontFeatureSettings = "tnum")
            val pixels =
                clock.sumOf {
                    measurer
                        .measure(
                            if (it.isDigit()) "8" else it.toString(),
                            digitStyle,
                        ).size.width
                }
            with(density) { (pixels + 1).toDp() }.coerceAtLeast(44.dp)
        }
    Box(
        Modifier.videoLabelPlate(AppShapes.pill).padding(horizontal = 4.dp, vertical = 2.dp).width(reservedWidth),
        contentAlignment = Alignment.Center,
    ) {
        RollingNumber(
            text = shownLabel,
            style = style.copy(shadow = PlayerVideoTextShadow),
            color = PlayerTokens.timeTextLandscape,
        )
    }
}

/** The scrim's dark end: black, warmed by 30% of the light's mean while the light is on. */
private fun ambientScrim(
    light: AmbientLight?,
    alpha: Float,
): Color = lerp(Color.Black, light?.mean ?: Color.Black, AMBIENT_SCRIM_TINT).copy(alpha = alpha)

/**
 * Artwork-aware scrubber. The current still/poster supplies one restrained accent that is reused
 * for the played rail, thumb halo and semantic chapter markers. The unplayed rail stays neutral and
 * the buffer is a brighter neutral rail, keeping it visible even with a dark artwork accent.
 */
@Composable
internal fun StandardSeekBar(
    /** The played fraction as a state, so a new sample of it reaches the rail and nothing else. */
    fraction: State<Float>,
    bufferedFraction: State<Float>,
    positionMs: () -> Long,
    durationMs: Long,
    progressMarkers: List<PlaybackProgressMarker>,
    accent: () -> Color,
    onScrubTo: (Float) -> Unit,
    onCommit: (Float) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    onPress: () -> Unit = {},
    enabled: Boolean = true,
    /** Without a trickplay preview, the scrubbed time rides above the thumb instead. */
    showTimeBubble: Boolean = false,
    /**
     * The storyboard behind the filmstrip tier and Shift + arrow frame steps. Without one, moving
     * up off the rail stops at fine.
     */
    trickplay: TrickplayStoryboard? = null,
    /** Where the drag publishes its tier and lift, for a preview drawn outside the bar. */
    scrub: SeekScrubUi? = null,
    /** 弹幕热度, read while drawing; null draws no curve. */
    heat: () -> DanmakuHeat? = { null },
    bufferedRanges: () -> List<com.yfuse.core2.api.YBufferedRange> = { emptyList() },
    onHoverFractionChanged: (Float?) -> Unit = {},
) {
    val haptics = LocalHaptics.current
    val tips = LocalTips.current
    val light = rememberLightFeedback(enabled)
    val currentLight by rememberUpdatedState(light)
    val accessibility = LocalAccessibilityOptions.current
    val reduceMotion = accessibility.reduceMotion
    val magnetRadiusPx = with(LocalDensity.current) { SeekMarkerMagnetRadius.toPx() }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    var widthPx by remember { mutableIntStateOf(1) }
    var snappedMarkerIndex by remember { mutableStateOf<Int?>(null) }
    var dragDirection by remember { mutableFloatStateOf(0f) }
    var previousDragFraction by remember { mutableFloatStateOf(0f) }
    val directionDistancePx = with(LocalDensity.current) { 24.dp.toPx() }
    val markerFractions =
        remember(progressMarkers, durationMs) {
            progressMarkers.map { marker ->
                (marker.positionMs.toFloat() / durationMs.coerceAtLeast(1L)).coerceIn(0f, 1f)
            }
        }
    // 章节: where the rail is cut, and which part the finger is in while it drags.
    val chapters = remember(progressMarkers) { progressMarkers.chapterMarkers() }
    val chapterStarts =
        remember(chapters, durationMs) {
            chapters.map { (it.positionMs.toFloat() / durationMs.coerceAtLeast(1L)).coerceIn(0f, 1f) }
        }
    val chapterCuts = remember(chapters, durationMs) { chapterBoundaryFractions(chapters, durationMs) }
    var dragChapter by remember { mutableIntStateOf(-1) }
    // 精细与胶片条: how far up off the rail the finger has gone decides how finely it moves.
    val density = LocalDensity.current
    val scrubGesture =
        remember(density) {
            with(density) {
                SeekScrubGesture(
                    fineLiftPx = SeekFineLift.toPx(),
                    filmstripLiftPx = SeekFilmstripLift.toPx(),
                    hysteresisPx = SeekTierHysteresis.toPx(),
                    frameStepPx = SeekFilmstripStep.toPx(),
                )
            }
        }
    val ownScrubUi = remember { SeekScrubUi() }
    val scrubUi = scrub ?: ownScrubUi
    val filmstripFrames =
        remember(trickplay, durationMs) {
            trickplay
                ?.takeIf { durationMs > 0L }
                ?.let { SeekFilmstripFrames(it, durationMs) }
                ?.takeIf { it.count > 1 }
        }
    // Read by the drag handlers, which outlive the composition that started them: markers,
    // chapters and the storyboard can all arrive while a finger is already down.
    val latestMarkers by rememberUpdatedState(progressMarkers)
    val latestMarkerFractions by rememberUpdatedState(markerFractions)
    val latestChapters by rememberUpdatedState(chapters)
    val latestChapterStarts by rememberUpdatedState(chapterStarts)
    val latestDurationMs by rememberUpdatedState(durationMs)
    val latestFrames by rememberUpdatedState(filmstripFrames)
    val latestScrubUi by rememberUpdatedState(scrubUi)
    val latestOnScrubTo by rememberUpdatedState(onScrubTo)
    val latestOnPress by rememberUpdatedState(onPress)
    val latestOnCommit by rememberUpdatedState(onCommit)
    val latestOnCancel by rememberUpdatedState(onCancel)
    val latestPositionMs by rememberUpdatedState(positionMs)
    val latestBufferedFraction by rememberUpdatedState(bufferedFraction)
    val latestBufferedRanges by rememberUpdatedState(bufferedRanges)
    val latestOnHoverFractionChanged by rememberUpdatedState(onHoverFractionChanged)
    // Disabled mid-drag — the seek locked, the duration lost — the gesture goes with the modifier
    // that ran it and reports neither end. Say it here, or the bar stays "scrubbing" and the
    // chrome never hides again until the next tap.
    LaunchedEffect(enabled) {
        if (!enabled && dragging) {
            dragging = false
            snappedMarkerIndex = null
            scrubUi.reset()
            latestOnCancel()
        }
    }
    // Where the thumb is, read from the offset and draw lambdas below rather than from
    // composition. Under a finger this value follows the pointer — sixty samples a second — and
    // reading it here recomposed the whole bar, its markers, its halo and its bubble on every
    // one of them, to move three boxes that only ever needed placing again. The played fraction
    // now arrives as a state for the same reason: off a finger it still changes twice a second.
    val shownFraction =
        remember(fraction) {
            derivedStateOf { if (dragging) dragFraction else fraction.value.coerceIn(0f, 1f) }
        }
    val interaction =
        animateFloatAsState(
            targetValue = if (dragging) 1f else 0f,
            animationSpec = Motion.pressSpec(pressed = dragging, reduceMotion = reduceMotion),
            label = "artwork-seek-interaction",
        )
    // The same ten seconds as the ±10 keys beside the bar and a remote's arrows over hidden chrome.
    // It used to be at least 1% of the film: 72 seconds a press on two hours. The floor now only
    // matters past a day of footage; the ceiling keeps a short clip to ten presses end to end.
    val keyStep = (REFINED_SEEK_STEP_MS.toFloat() / durationMs.coerceAtLeast(1L)).coerceIn(0.0001f, 0.1f)
    val commit: (Float) -> Boolean = { target ->
        if (!enabled) {
            false
        } else {
            latestOnCommit(target.coerceIn(0f, 1f))
            currentLight.emit(LightEffect.Converge, fractionX = target)
            true
        }
    }

    /** The magnet, its reach scaled by [reach]: in fine, 14 dp of finger is 3.5 dp of rail. */
    fun magneticTarget(
        rawFraction: Float,
        reach: Float = 1f,
    ): MagneticSeekTarget =
        magneticSeekTarget(
            rawFraction = rawFraction,
            markerFractions = latestMarkerFractions,
            thresholdFraction = seekMagnetFraction(magnetRadiusPx, widthPx.toFloat(), latestChapterStarts) * reach,
        )

    fun chapterAt(fraction: Float): Int = chapterIndexAt(latestChapters, scrubPositionMs(fraction, latestDurationMs))

    fun updateDrag(
        rawFraction: Float,
        tier: SeekScrubTier = SeekScrubTier.Normal,
    ) {
        val direction = ((rawFraction - previousDragFraction) * widthPx / directionDistancePx).coerceIn(-1f, 1f)
        dragDirection = dragDirection * 0.65f + direction * 0.35f
        previousDragFraction = rawFraction
        // The filmstrip's frames are its own marks; the magnet would only pull off them.
        val target =
            when (tier) {
                SeekScrubTier.Filmstrip -> MagneticSeekTarget(rawFraction.coerceIn(0f, 1f), null)
                SeekScrubTier.Fine -> magneticTarget(rawFraction, SEEK_FINE_SPEED)
                SeekScrubTier.Normal -> magneticTarget(rawFraction)
            }
        // A chapter start answers with the chapter tick below rather than a second, heavier snap.
        val snappedChapter = target.markerIndex?.let { latestMarkers.getOrNull(it)?.chapter } == true
        if (target.markerIndex != null && target.markerIndex != snappedMarkerIndex && !snappedChapter) {
            haptics.play(HapticSignal.Select)
        }
        snappedMarkerIndex = target.markerIndex
        // Passing into another chapter is a mark passing under the finger, like a gear or a frame;
        // in the filmstrip every frame already ticks.
        val chapter = chapterAt(target.fraction)
        if (chapter != dragChapter) {
            dragChapter = chapter
            if (tier != SeekScrubTier.Filmstrip) haptics.play(HapticSignal.Tick)
        }
        dragFraction = target.fraction
        latestOnScrubTo(target.fraction)
        currentLight.emit(LightEffect.Trail, fractionX = target.fraction)
    }

    Box(
        modifier
            .height(MinTouchTarget)
            .lightFeedback(light)
            .onSizeChanged { widthPx = it.width.coerceAtLeast(1) }
            .drawWithCache {
                val outline = AppShapes.thumb.createOutline(size, layoutDirection, this)
                val stroke = Stroke(1.dp.toPx())
                onDrawBehind {
                    if (focused) drawOutline(outline, accent().copy(alpha = 0.72f), style = stroke)
                }
            }.semantics {
                stateDescription =
                    buildString {
                        append("播放进度 ${formatTime(latestPositionMs())} / ${formatTime(durationMs)}")
                        val ranges = latestBufferedRanges()
                        if (durationMs > 0L && ranges.isNotEmpty()) append(" · 已确认 ${ranges.size} 段缓冲")
                    }
                progressBarRangeInfo = ProgressBarRangeInfo(shownFraction.value, 0f..1f)
                if (enabled) setProgress { commit(it) } else disabled()
            }.onKeyEvent { event ->
                if (!enabled) return@onKeyEvent false
                val direction =
                    when (event.key) {
                        Key.DirectionLeft -> -1
                        Key.DirectionRight -> 1
                        else -> return@onKeyEvent false
                    }
                if (event.type == KeyEventType.KeyUp) return@onKeyEvent true
                if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                val frames = filmstripFrames
                // Shift walks the storyboard a frame at a time, as the filmstrip does under a finger.
                if (event.isShiftPressed && frames != null) {
                    val targetMs = filmstripStepTargetMs(frames, latestPositionMs(), direction)
                    commit((targetMs.toDouble() / durationMs.coerceAtLeast(1L)).toFloat())
                } else {
                    commit(shownFraction.value + direction * keyStep)
                }
            }.onFocusChanged { focused = it.isFocused }
            .focusable(enabled)
            .let { base ->
                if (!enabled) return@let base
                base
                    .pointerInput(enabled) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull() ?: continue
                                val pointer = change.type
                                if (pointer != androidx.compose.ui.input.pointer.PointerType.Mouse &&
                                    pointer != androidx.compose.ui.input.pointer.PointerType.Stylus
                                ) {
                                    continue
                                }
                                when (event.type) {
                                    androidx.compose.ui.input.pointer.PointerEventType.Enter,
                                    androidx.compose.ui.input.pointer.PointerEventType.Move,
                                    -> {
                                        val width = size.width.toFloat().coerceAtLeast(1f)
                                        latestOnHoverFractionChanged((change.position.x / width).coerceIn(0f, 1f))
                                    }
                                    androidx.compose.ui.input.pointer.PointerEventType.Exit -> {
                                        latestOnHoverFractionChanged(null)
                                    }
                                    else -> Unit
                                }
                            }
                        }
                    }.pointerInput(enabled) {
                        detectSeekScrubGestures(
                            onPress = { latestOnPress() },
                            onTap = { offset ->
                                val width = size.width.toFloat().coerceAtLeast(1f)
                                val target = magneticTarget((offset.x / width).coerceIn(0f, 1f))
                                if (commit(target.fraction)) haptics.play(HapticSignal.Select)
                            },
                            onDragStart = { down, start ->
                                val width = size.width.toFloat().coerceAtLeast(1f)
                                val startFraction = scrubGesture.begin(start.x, down.y, width)
                                dragDirection = 0f
                                previousDragFraction = startFraction
                                dragging = true
                                snappedMarkerIndex = null
                                latestScrubUi.reset()
                                // The chapter the drag starts in is where it is, not a crossing.
                                dragChapter = chapterAt(magneticTarget(startFraction).fraction)
                                haptics.play(HapticSignal.Select)
                                updateDrag(startFraction)
                            },
                            onDragEnd = {
                                dragging = false
                                snappedMarkerIndex = null
                                latestScrubUi.reset()
                                haptics.play(HapticSignal.Confirm)
                                latestOnCommit(dragFraction)
                                currentLight.emit(LightEffect.Converge, fractionX = dragFraction)
                            },
                            onDragCancel = {
                                dragging = false
                                snappedMarkerIndex = null
                                latestScrubUi.reset()
                                latestOnCancel()
                                currentLight.clear()
                            },
                        ) { change ->
                            val width = size.width.toFloat().coerceAtLeast(1f)
                            val before = scrubGesture.tier
                            val frameBefore = scrubGesture.frame
                            val raw =
                                scrubGesture.move(
                                    x = change.position.x,
                                    y = change.position.y,
                                    width = width,
                                    shown = dragFraction,
                                    frames = latestFrames,
                                )
                            val tier = scrubGesture.tier
                            if (tier != before) {
                                seekScrubTierHaptic(before, tier)?.let(haptics::play)
                                // Reaching a finer tier is what the tip teaches; once found, it is not taught.
                                if (tier > before) tips?.markUsed(Tips.FINE_SCRUB)
                            } else if (tier == SeekScrubTier.Filmstrip && scrubGesture.frame != frameBefore) {
                                haptics.play(HapticSignal.Tick)
                            }
                            latestScrubUi.tier = tier
                            latestScrubUi.liftPx = scrubGesture.liftPx
                            latestScrubUi.frame = scrubGesture.frame
                            updateDrag(raw, tier)
                        }
                    }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        // 弹幕热度: a thin line over the rail where the comments crowd, under everything else on
        // it. The bar is only composed while the controls are up, and so is this.
        Box(
            Modifier
                .align(Alignment.TopStart)
                .padding(top = SeekHeatTop)
                .fillMaxWidth()
                .height(SeekHeatHeight)
                .danmakuHeatCurve(heat = heat, durationMs = durationMs, emphasis = { interaction.value }),
        )
        // Both rails keep fixed geometry; progress invalidates paint, not child measurement.
        val moving = !reduceMotion && LocalRouteVisible.current
        // The rail is laid out at its pressed height and scaled down to its resting one, so the
        // press spring repaints a layer instead of re-measuring the row sixty times a second.
        // The pill's radius follows the scale, which is what keeps the ends round at both sizes.
        Box(
            Modifier
                .fillMaxWidth()
                .height(SeekTrackPressedHeight)
                .graphicsLayer {
                    scaleY = (SeekTrackRestingHeight + SeekTrackGrowth * interaction.value) / SeekTrackPressedHeight
                }.clip(AppShapes.track)
                .drawBehind {
                    // Read the engine's latest sample while drawing. Paused playback still buffers;
                    // a seek or engine change can also clear it without waiting for an animation.
                    drawSeekRail(accent(), shownFraction.value, latestBufferedRanges(), durationMs, chapterCuts)
                },
        )

        if (!reduceMotion && moving && enabled) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(SeekHaloPressedDiameter)
                    .softSeekBulge(
                        fraction = { shownFraction.value },
                        pressure = { interaction.value },
                        direction = { dragDirection },
                        accent = accent,
                        trackRestingHeight = SeekTrackRestingHeight,
                        trackGrowth = SeekTrackGrowth,
                    ),
            )
        }

        // The same list the magnet snaps to, rather than a second copy of the same arithmetic.
        // Chapter starts are cuts in the rail, drawn above, rather than ticks on it.
        progressMarkers.forEachIndexed { index, marker ->
            if (marker.chapter) return@forEachIndexed
            val markerFraction = markerFractions.getOrElse(index) { 0f }
            Box(
                Modifier
                    .width(if (marker.emphasized) 2.dp else 1.dp)
                    .height(if (marker.emphasized) 9.dp else 7.dp)
                    .offset {
                        IntOffset(
                            x =
                                (widthPx * markerFraction)
                                    .toInt()
                                    .coerceIn(0, (widthPx - 1).coerceAtLeast(0)),
                            y = 7.dp.roundToPx(),
                        )
                    }.clip(AppShapes.track)
                    .drawBehind { drawRect(if (marker.emphasized) accent() else accent().copy(alpha = 0.70f)) },
            )
        }

        // Halo and thumb are laid out at their pressed diameters and scaled about their own
        // centres, so growing under a finger never moves the boxes they sit in.
        Box(
            Modifier
                .size(SeekHaloPressedDiameter)
                .offset {
                    val haloPx = SeekHaloPressedDiameter.roundToPx()
                    IntOffset(
                        x =
                            (widthPx * shownFraction.value - haloPx / 2f)
                                .toInt()
                                .coerceIn(-haloPx / 2, (widthPx - haloPx / 2).coerceAtLeast(0)),
                        y = 0,
                    )
                }.graphicsLayer {
                    alpha = if (enabled) 0.28f + 0.18f * interaction.value else 0.10f
                    val scale =
                        (SeekHaloRestingDiameter + SeekHaloGrowth * interaction.value) / SeekHaloPressedDiameter
                    scaleX = scale
                    scaleY = scale
                }.drawBehind { drawCircle(accent()) },
        )

        Box(
            Modifier
                .size(SeekThumbPressedDiameter)
                .offset {
                    val thumbPx = SeekThumbPressedDiameter.roundToPx()
                    IntOffset(
                        x =
                            (widthPx * shownFraction.value - thumbPx / 2f)
                                .toInt()
                                .coerceIn(-thumbPx / 2, (widthPx - thumbPx / 2).coerceAtLeast(0)),
                        y = 0,
                    )
                }.graphicsLayer {
                    alpha = if (enabled) 1f else 0.45f
                    val lift = interaction.value
                    val baseScale =
                        (SeekThumbRestingDiameter + SeekThumbGrowth * lift) / SeekThumbPressedDiameter
                    scaleX = baseScale * (1f + 0.36f * lift)
                    scaleY = baseScale
                }.drawWithCache {
                    val stroke = Stroke(1.6.dp.toPx())
                    onDrawBehind {
                        val lift = interaction.value
                        val bodyAlpha = if (accessibility.reduceTransparency) 1f else (1f - 0.52f * lift)
                        drawCircle(Color.White.copy(alpha = bodyAlpha))
                        if (lift > 0.05f && !accessibility.reduceTransparency) {
                            drawCircle(
                                brush =
                                    Brush.verticalGradient(
                                        0f to Color.White.copy(alpha = 0.78f * lift),
                                        0.45f to Color.Transparent,
                                        1f to Color.White.copy(alpha = 0.36f * lift),
                                    ),
                            )
                        }
                        drawCircle(
                            lerp(accent(), Color.White, 0.35f + 0.45f * lift),
                            radius = (size.minDimension - stroke.width) / 2f,
                            style = stroke,
                        )
                    }
                },
        )

        // The storyboard usually resolves a beat into the drag, and the bubble is what the
        // preview replaces. Cutting it out with an `if` took the readout away mid-gesture; the
        // two hand over to each other instead.
        AnimatedVisibility(
            visible = showTimeBubble && dragging,
            enter = if (reduceMotion) fadeIn(snap()) else fadeIn(tween(Motion.QUICK, easing = Motion.Curve)),
            exit = if (reduceMotion) fadeOut(snap()) else fadeOut(tween(Motion.QUICK, easing = Motion.Curve)),
            label = "seek-time-bubble",
        ) {
            // Grows out of the thumb on the same spring as the track, and settles back into
            // it on release — the preview bubble's smaller sibling.
            Box(
                Modifier
                    .width(SeekTimeBubbleWidth)
                    .height(SeekTimeBubbleHeight)
                    .offset {
                        val bubblePx = SeekTimeBubbleWidth.roundToPx()
                        IntOffset(
                            x =
                                (widthPx * shownFraction.value - bubblePx / 2f)
                                    .toInt()
                                    .coerceIn(0, (widthPx - bubblePx).coerceAtLeast(0)),
                            // Up with the finger, which would otherwise sit on it in the finer tiers.
                            y = -SeekTimeBubbleRise.roundToPx() - scrubUi.previewLiftPx(SeekPreviewMaxLift.toPx()),
                        )
                    }.graphicsLayer {
                        alpha = interaction.value
                        val scale = 0.8f + 0.2f * interaction.value
                        scaleX = scale
                        scaleY = scale
                        translationY = 6.dp.toPx() * (1f - interaction.value)
                    }.liquidGlass(
                        shape = AppShapes.pill,
                        fill = Color(0xFF141824).copy(alpha = 0.78f),
                        border = Color.White.copy(alpha = 0.30f),
                        over = Color.Black,
                        sheen = 0.82f,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                val bubbleLabel by remember { derivedStateOf { formatTime(latestPositionMs()) } }
                Text(bubbleLabel, style = AppTypography.caption.medium, color = Color.White)
            }
            // 精细, said over the time it is fine-tuning for as long as the tier lasts. With a
            // storyboard the preview card says it instead, beside its own time.
            val tierFadeMs = if (reduceMotion) 0 else Motion.QUICK
            androidx.compose.animation.AnimatedVisibility(
                visible = scrubUi.tier == SeekScrubTier.Fine,
                enter = fadeIn(Motion.tween(tierFadeMs)),
                exit = fadeOut(Motion.tween(tierFadeMs)),
            ) {
                Box(
                    Modifier
                        .width(SeekTierPillWidth)
                        .height(SeekTimeBubbleHeight)
                        .offset {
                            val pillPx = SeekTierPillWidth.roundToPx()
                            IntOffset(
                                x =
                                    (widthPx * shownFraction.value - pillPx / 2f)
                                        .toInt()
                                        .coerceIn(0, (widthPx - pillPx).coerceAtLeast(0)),
                                y =
                                    -(SeekTimeBubbleRise + SeekTimeBubbleHeight + SeekTierPillGap).roundToPx() -
                                        scrubUi.previewLiftPx(SeekPreviewMaxLift.toPx()),
                            )
                        }.liquidGlass(
                            shape = AppShapes.pill,
                            fill = Color(0xFF121622).copy(alpha = 0.62f),
                            border = Color.White.copy(alpha = 0.28f),
                            over = Color.Black,
                            sheen = 0.80f,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("精细 · $SEEK_FINE_LABEL", style = AppTypography.caption.medium, color = Color.White)
                }
            }
        }
    }
}

/** The heat curve's strip: from just under the bar's top edge down to just above the rail. */
private val SeekHeatTop = 4.dp
private val SeekHeatHeight = 14.dp

private val SeekTimeBubbleWidth = 60.dp
private val SeekTierPillWidth = 80.dp
private val SeekTierPillGap = 4.dp
private val SeekTimeBubbleHeight = 22.dp
private val SeekTimeBubbleRise = 26.dp

/** Rail and thumb geometry: laid out at pressed size and scaled to resting size so press springs never re-measure. */
private val SeekTrackRestingHeight = 3.5.dp
private val SeekTrackGrowth = 2.5.dp
private val SeekTrackPressedHeight = SeekTrackRestingHeight + SeekTrackGrowth
private val SeekThumbRestingDiameter = 10.dp
private val SeekThumbGrowth = 3.dp
private val SeekThumbPressedDiameter = SeekThumbRestingDiameter + SeekThumbGrowth
private val SeekHaloRestingDiameter = 20.dp
private val SeekHaloGrowth = 8.dp
private val SeekHaloPressedDiameter = SeekHaloRestingDiameter + SeekHaloGrowth

/** How close the engine has to land for a committed seek to hand the thumb back, and how long. */
private const val SEEK_COMMIT_EPSILON_MS = 1_000L
private const val SEEK_COMMIT_TIMEOUT_MS = 1_500L

internal data class MagneticSeekTarget(
    val fraction: Float,
    val markerIndex: Int?,
)

internal fun magneticSeekTarget(
    rawFraction: Float,
    markerFractions: List<Float>,
    thresholdFraction: Float,
): MagneticSeekTarget {
    val raw = rawFraction.coerceIn(0f, 1f)
    val nearest = markerFractions.indices.minByOrNull { index -> abs(markerFractions[index] - raw) }
    val snapped = nearest != null && abs(markerFractions[nearest] - raw) <= thresholdFraction.coerceAtLeast(0f)
    return if (snapped) {
        MagneticSeekTarget(markerFractions[nearest].coerceIn(0f, 1f), nearest)
    } else {
        MagneticSeekTarget(raw, null)
    }
}

private val RefinedTrickplayPreviewWidth = 160.dp

/** The filmstrip sits as high over the rail as the card's own bottom edge. */
private val SeekFilmstripRise = 8.dp
private val SeekMarkerMagnetRadius = 14.dp
private const val REFINED_SEEK_STEP_MS = 10_000L
