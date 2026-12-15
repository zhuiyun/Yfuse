package com.yfuse.feature.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.AppIcons
import com.yfuse.core.designsystem.AppShapes
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.DarkPalette
import com.yfuse.core.designsystem.Dimens
import com.yfuse.core.designsystem.HapticSignal
import com.yfuse.core.designsystem.LocalAccentColors
import com.yfuse.core.designsystem.LocalHaptics
import com.yfuse.core.designsystem.pressable
import com.yfuse.core.designsystem.pressableTarget
import com.yfuse.core.designsystem.solidGlass
import com.yfuse.core.designsystem.touchTarget
import com.yfuse.core.designsystem.ThemeIcon as Icon
import com.yfuse.core.designsystem.ThemeText as Text

internal enum class TabletopDeckTab(
    val label: String,
) {
    Controls("播控"),
    Trackpad("触控板"),
    Episodes("选集"),
}

/**
 * Foldable tabletop lower-half companion deck: when a book/clamshell foldable is half-opened
 * horizontally, the upper half displays unobstructed video while this deck occupies the resting
 * lower half with transport controls, a laptop-style scrub trackpad, and an unobstructed episode
 * switcher.
 */
@Composable
internal fun PlayerTabletopDeck(
    title: String,
    playback: State<PlaybackState>,
    onBack: () -> Unit,
    onPlayPause: () -> Unit,
    onSeek: (Long) -> Unit,
    onCommitSeek: (Long) -> Unit,
    onSpeed: (Float) -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    interactionKey: Any,
    canSeek: () -> Boolean,
    modifier: Modifier = Modifier,
    casting: Boolean = false,
    speedUnavailableReason: String? = null,
    errorMessage: String? = null,
    onRetry: (() -> Unit)? = null,
    subtitleLabel: String? = null,
    onCycleSubtitle: (() -> Unit)? = null,
    trickplay: TrickplayStoryboard? = null,
    episodeTitles: List<String> = emptyList(),
    currentEpisodeIndex: Int = 0,
    onSelectEpisode: ((Int) -> Unit)? = null,
) {
    val state = playback.value
    val accent = LocalAccentColors.current.accent
    val haptics = LocalHaptics.current
    val speeds = listOf(1.0f, 1.25f, 1.5f, 2.0f)
    val hasEpisodes = episodeTitles.size > 1 && onSelectEpisode != null
    val availableTabs =
        remember(hasEpisodes) {
            if (hasEpisodes) {
                listOf(TabletopDeckTab.Controls, TabletopDeckTab.Trackpad, TabletopDeckTab.Episodes)
            } else {
                listOf(TabletopDeckTab.Controls, TabletopDeckTab.Trackpad)
            }
        }
    var activeTab by remember { mutableStateOf(TabletopDeckTab.Controls) }
    LaunchedEffect(hasEpisodes) {
        if (!hasEpisodes && activeTab == TabletopDeckTab.Episodes) {
            activeTab = TabletopDeckTab.Controls
        }
    }

    Column(
        modifier
            .fillMaxSize()
            .background(Color(0xFF0A0D12))
            .navigationBarsPadding()
            .padding(horizontal = 24.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                Modifier
                    .pressableTarget(CircleShape, onClickLabel = "关闭播放", onClick = onBack)
                    .size(36.dp)
                    .solidGlass(CircleShape, Color.White.copy(alpha = 0.10f), Color.White.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    AppIcons.ChevronLeft,
                    contentDescription = "返回",
                    tint = Color.White,
                    modifier = Modifier.size(16.dp),
                )
            }
            Column(Modifier.weight(1f)) {
                Text(
                    title.ifBlank { "正在播放" },
                    style = AppTypography.body.strong,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PlayerNetworkSpeed()
                    Text(
                        if (casting) "悬停模式 · 投屏副屏" else "悬停模式 · 下屏独立控制",
                        style = AppTypography.caption.regular,
                        color = Color.White.copy(alpha = 0.56f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }
            }
            Row(
                Modifier
                    .selectableGroup()
                    .clip(AppShapes.pill)
                    .background(Color.White.copy(alpha = 0.08f))
                    .border(1.dp, Color.White.copy(alpha = 0.14f), AppShapes.pill)
                    .padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                availableTabs.forEach { tab ->
                    val selected = tab == activeTab
                    Text(
                        tab.label,
                        style = if (selected) AppTypography.caption.strong else AppTypography.caption.medium,
                        color = if (selected) Color.White else Color.White.copy(alpha = 0.62f),
                        modifier =
                            Modifier
                                .clip(AppShapes.pill)
                                .background(if (selected) accent.copy(alpha = 0.85f) else Color.Transparent)
                                .pressable(
                                    role = Role.Tab,
                                    haptic = HapticSignal.Select,
                                    focusShape = AppShapes.pill,
                                    onClick = { activeTab = tab },
                                ).semantics { this.selected = selected }
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                }
            }
            if (onCycleSubtitle != null) {
                Text(
                    subtitleLabel ?: "字幕",
                    style = AppTypography.caption.strong,
                    color = if (subtitleLabel != null && subtitleLabel != "字幕关") accent else Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier =
                        Modifier
                            .clip(AppShapes.pill)
                            .background(Color.White.copy(alpha = 0.10f))
                            .border(1.dp, Color.White.copy(alpha = 0.18f), AppShapes.pill)
                            .pressable(
                                haptic = HapticSignal.Select,
                                focusShape = AppShapes.pill,
                                onClick = onCycleSubtitle,
                            ).touchTarget()
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }
            val speedEnabled = speedUnavailableReason == null
            Text(
                speedLabel(state.speed),
                style = AppTypography.caption.strong,
                color =
                    when {
                        !speedEnabled -> Color.White.copy(alpha = 0.42f)
                        state.speed != 1f -> accent
                        else -> Color.White
                    },
                modifier =
                    Modifier
                        .clip(AppShapes.pill)
                        .background(Color.White.copy(alpha = if (!speedEnabled) 0.05f else 0.10f))
                        .border(1.dp, Color.White.copy(alpha = 0.18f), AppShapes.pill)
                        .pressable(
                            enabled = speedEnabled,
                            haptic = HapticSignal.Select,
                            focusShape = AppShapes.pill,
                            onClickLabel = "切换播放速度",
                        ) {
                            val idx = speeds.indexOfFirst { kotlin.math.abs(it - state.speed) < 0.05f }
                            onSpeed(speeds[(idx + 1) % speeds.size])
                        }.touchTarget()
                        .padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }

        if (errorMessage != null && onRetry != null) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(AppShapes.card)
                    .background(DarkPalette.error.copy(alpha = 0.20f))
                    .border(
                        Dimens.hairline,
                        DarkPalette.error.copy(alpha = 0.40f),
                        AppShapes.card,
                    ).padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    errorMessage,
                    style = AppTypography.caption.medium,
                    color = Color.White.copy(alpha = 0.92f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    "重试",
                    style = AppTypography.caption.strong,
                    color = Color.White,
                    modifier =
                        Modifier
                            .clip(AppShapes.pill)
                            .background(accent)
                            .pressable(haptic = HapticSignal.Confirm, focusShape = AppShapes.pill, onClick = onRetry)
                            .touchTarget()
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }

        when (activeTab) {
            TabletopDeckTab.Controls ->
                androidx.compose.runtime.key(interactionKey, currentEpisodeIndex) {
                    var preview by remember(trickplay, currentEpisodeIndex) { mutableStateOf<StepSeekPreview?>(null) }
                    var heldMs by remember(trickplay, currentEpisodeIndex) { mutableStateOf<Long?>(null) }

                    fun stepSeek(targetMs: Long) {
                        if (!canSeek()) return
                        preview?.trace?.finish("superseded")
                        preview = StepSeekPreview(targetMs, "tabletop_button", state.positionMs)
                        onSeek(targetMs)
                    }
                    LaunchedEffect(preview) {
                        val pending = preview ?: return@LaunchedEffect
                        pending.awaitExpiry()
                        if (preview === pending) preview = null
                    }
                    Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                        Column(
                            Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.SpaceEvenly,
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                val shownMs = heldMs ?: state.positionMs
                                Box(Modifier.fillMaxWidth()) {
                                    StandardSeekBar(
                                        fraction =
                                            rememberUpdatedState(
                                                playbackProgressFraction(shownMs, state.durationMs),
                                            ),
                                        bufferedFraction =
                                            rememberUpdatedState(
                                                playbackProgressFraction(state.bufferedPositionMs, state.durationMs),
                                            ),
                                        bufferedRanges = { playback.value.bufferSnapshot.ranges },
                                        positionMs = { shownMs },
                                        durationMs = state.durationMs,
                                        progressMarkers = emptyList(),
                                        accent = { accent },
                                        enabled = state.durationMs > 0L && canSeek(),
                                        onScrubTo = {
                                            preview = null
                                            heldMs = scrubPositionMs(it, state.durationMs)
                                        },
                                        onCommit = {
                                            heldMs = null
                                            if (canSeek()) onCommitSeek(scrubPositionMs(it, state.durationMs))
                                        },
                                        onCancel = { heldMs = null },
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    val targetMs = heldMs ?: preview?.positionMs
                                    if (targetMs != null && trickplay != null) {
                                        val height = trickplayPreviewHeight(trickplay, false)
                                        Box(
                                            Modifier.matchParentSize().wrapContentHeight(
                                                Alignment.Top,
                                                unbounded = true,
                                            ),
                                        ) {
                                            RailAnchoredPreview(
                                                targetMs,
                                                state.durationMs,
                                                Modifier.offset(y = -height),
                                            ) { placement ->
                                                TrickplayPreview(
                                                    trickplay,
                                                    targetMs,
                                                    placement,
                                                    stepSeek = preview,
                                                    input = "tabletop_rail",
                                                )
                                            }
                                        }
                                    } else if (targetMs != null) {
                                        UnavailableSeekPreview(targetMs, "tabletop_rail", step = preview)
                                        Box(
                                            Modifier.matchParentSize().wrapContentHeight(
                                                Alignment.Top,
                                                unbounded = true,
                                            ),
                                        ) {
                                            RailAnchoredPreview(
                                                targetMs,
                                                state.durationMs,
                                                Modifier.offset(y = -44.dp),
                                            ) { slot ->
                                                SeekPositionCard(targetMs, state.durationMs, null, modifier = slot)
                                            }
                                        }
                                    }
                                }
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(
                                        shownMs.asClock(),
                                        style = AppTypography.caption.medium,
                                        color = Color.White.copy(alpha = 0.72f),
                                    )
                                    Text(
                                        state.durationMs.asClock(),
                                        style = AppTypography.caption.medium,
                                        color = Color.White.copy(alpha = 0.52f),
                                    )
                                }
                            }

                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceEvenly,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                TabletopTransportKey(
                                    label = "上一集",
                                    icon = AppIcons.Previous,
                                    enabled = state.hasPrevious,
                                    onClick = {
                                        haptics.play(HapticSignal.Tap)
                                        onPrevious()
                                    },
                                )
                                TabletopTransportKey(
                                    label = "-15s",
                                    icon = AppIcons.Rewind,
                                    enabled = state.durationMs > 0L,
                                    onClick = {
                                        haptics.play(HapticSignal.Tick)
                                        stepSeek((state.positionMs - 15_000L).coerceAtLeast(0L))
                                    },
                                )
                                Box(
                                    Modifier
                                        .size(62.dp)
                                        .clip(CircleShape)
                                        .background(accent)
                                        .pressable(
                                            haptic = HapticSignal.Confirm,
                                            focusShape = CircleShape,
                                            onClick = onPlayPause,
                                        ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        if (state.playing) AppIcons.Pause else AppIcons.Play,
                                        contentDescription = if (state.playing) "暂停" else "播放",
                                        tint = Color.White,
                                        modifier = Modifier.size(26.dp),
                                    )
                                }
                                TabletopTransportKey(
                                    label = "+15s",
                                    icon = AppIcons.Forward,
                                    enabled = state.durationMs > 0L,
                                    onClick = {
                                        haptics.play(HapticSignal.Tick)
                                        stepSeek((state.positionMs + 15_000L).coerceAtMost(state.durationMs))
                                    },
                                )
                                TabletopTransportKey(
                                    label = "下一集",
                                    icon = AppIcons.Next,
                                    enabled = state.hasNext,
                                    onClick = {
                                        haptics.play(HapticSignal.Tap)
                                        onNext()
                                    },
                                )
                            }
                        }
                    }
                }

            TabletopDeckTab.Trackpad ->
                androidx.compose.runtime.key(interactionKey, currentEpisodeIndex) {
                    TabletopTrackpadSurface(
                        playback = playback,
                        trickplay = trickplay,
                        accent = accent,
                        onPlayPause = onPlayPause,
                        onSeek = onCommitSeek,
                        canSeek = canSeek,
                        modifier = Modifier.fillMaxWidth().weight(1f),
                    )
                }

            TabletopDeckTab.Episodes -> {
                if (hasEpisodes) {
                    val listState =
                        rememberLazyListState(initialFirstVisibleItemIndex = currentEpisodeIndex.coerceAtLeast(0))
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        contentPadding = PaddingValues(vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        itemsIndexed(episodeTitles) { index, episodeTitle ->
                            val current = index == currentEpisodeIndex
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(AppShapes.card)
                                    .background(
                                        if (current) accent.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.06f),
                                    ).border(
                                        1.dp,
                                        if (current) accent.copy(alpha = 0.65f) else Color.White.copy(alpha = 0.12f),
                                        AppShapes.card,
                                    ).pressable(
                                        haptic = HapticSignal.Select,
                                        focusShape = AppShapes.card,
                                        onClick = { onSelectEpisode(index) },
                                    ).padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text(
                                    "${index + 1}",
                                    style = AppTypography.caption.strong,
                                    color = if (current) accent else Color.White.copy(alpha = 0.56f),
                                )
                                Text(
                                    episodeTitle.ifBlank { "第 ${index + 1} 集" },
                                    style = if (current) AppTypography.body.strong else AppTypography.body.regular,
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                if (current) {
                                    Text(
                                        "正在播放",
                                        style = AppTypography.caption.strong,
                                        color = accent,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TabletopTrackpadSurface(
    playback: State<PlaybackState>,
    trickplay: TrickplayStoryboard?,
    accent: Color,
    onPlayPause: () -> Unit,
    onSeek: (Long) -> Unit,
    canSeek: () -> Boolean,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHaptics.current
    val latestOnPlayPause by rememberUpdatedState(onPlayPause)
    var scrubbing by remember { mutableStateOf(false) }
    var scrubOriginMs by remember { mutableLongStateOf(0L) }
    var scrubTargetMs by remember { mutableLongStateOf(0L) }

    Box(
        modifier
            .clip(AppShapes.card)
            .background(Color.White.copy(alpha = 0.06f))
            .border(
                1.dp,
                if (scrubbing) accent.copy(alpha = 0.65f) else Color.White.copy(alpha = 0.14f),
                AppShapes.card,
            ).pointerInput(Unit) {
                detectTapGestures(
                    onDoubleTap = {
                        haptics.play(HapticSignal.Confirm)
                        latestOnPlayPause()
                    },
                )
            }.pointerInput(playback) {
                var originX = 0f
                detectPlayerDragGestures(
                    horizontalOnly = true,
                    canStart = { playback.value.durationMs > 0L && canSeek() },
                    onDragStart = { down ->
                        originX = down.x
                        scrubOriginMs = playback.value.positionMs
                        scrubTargetMs = scrubOriginMs
                        scrubbing = true
                        haptics.play(HapticSignal.Tap)
                    },
                    onDragCancel = { scrubbing = false },
                    onDragEnd = {
                        scrubbing = false
                        if (scrubTargetMs != scrubOriginMs && playback.value.durationMs > 0L && canSeek()) {
                            onSeek(scrubTargetMs)
                            haptics.play(HapticSignal.Confirm)
                        }
                    },
                ) { change, _ ->
                    scrubTargetMs =
                        pictureSwipeTarget(
                            scrubOriginMs,
                            change.position.x - originX,
                            size.width,
                            playback.value.durationMs,
                        )
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        if (scrubbing) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (trickplay != null) {
                    TrickplayPreview(
                        storyboard = trickplay,
                        positionMs = scrubTargetMs,
                        input = "tabletop_pad",
                    )
                } else {
                    UnavailableSeekPreview(scrubTargetMs, "tabletop_pad")
                }
                val deltaSec = (scrubTargetMs - scrubOriginMs) / 1_000L
                val deltaText = if (deltaSec >= 0L) "+${deltaSec}s" else "${deltaSec}s"
                Text(
                    if (scrubTargetMs == scrubOriginMs) "松手取消" else "${scrubTargetMs.asClock()}  ($deltaText)",
                    style = AppTypography.section.strong,
                    color = Color.White,
                )
            }
        } else {
            val state = playback.value
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(horizontal = Dimens.pageHorizontal),
            ) {
                Text(
                    if (state.playing) "影院触控板 · 播放中" else "影院触控板 · 已暂停",
                    style = AppTypography.body.strong,
                    color = Color.White.copy(alpha = 0.88f),
                )
                Text(
                    if (state.durationMs > 0L) "左右轻滑调整进度，松手跳转 · 双击播放或暂停" else "当前无法拖动 · 双击播放或暂停",
                    style = AppTypography.caption.regular,
                    color = Color.White.copy(alpha = 0.56f),
                )
                Text(
                    if (state.durationMs >
                        0L
                    ) {
                        "${state.positionMs.asClock()} / ${state.durationMs.asClock()}"
                    } else {
                        state.positionMs.asClock()
                    },
                    style = AppTypography.caption.medium,
                    color = accent,
                )
            }
        }
    }
}

@Composable
private fun TabletopTransportKey(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = if (enabled) 0.12f else 0.04f))
                .pressable(enabled = enabled, focusShape = CircleShape, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                icon,
                contentDescription = label,
                tint = Color.White.copy(alpha = if (enabled) 0.92f else 0.30f),
                modifier = Modifier.size(20.dp),
            )
        }
        Text(
            label,
            style = AppTypography.caption.regular,
            color = Color.White.copy(alpha = if (enabled) 0.72f else 0.30f),
        )
    }
}
