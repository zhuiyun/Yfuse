package com.yfuse.feature.detail

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.arkivanov.mvikotlin.core.store.Store
import com.yfuse.core.designsystem.AppIcons
import com.yfuse.core.designsystem.AppShapes
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.BackOverlay
import com.yfuse.core.designsystem.BackdropState
import com.yfuse.core.designsystem.Dimens
import com.yfuse.core.designsystem.EpisodeGridColors
import com.yfuse.core.designsystem.EpisodeNumberCell
import com.yfuse.core.designsystem.EpisodeNumberGrid
import com.yfuse.core.designsystem.ItemAction
import com.yfuse.core.designsystem.LiftAnchor
import com.yfuse.core.designsystem.LiftMenu
import com.yfuse.core.designsystem.LiftScrub
import com.yfuse.core.designsystem.LocalAccentColors
import com.yfuse.core.designsystem.LocalAccessibilityOptions
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.LocalPosterCaptionsVisible
import com.yfuse.core.designsystem.LocalRouteVisible
import com.yfuse.core.designsystem.Motion
import com.yfuse.core.designsystem.PageGlassMenu
import com.yfuse.core.designsystem.PlatformBackHandler
import com.yfuse.core.designsystem.Poster
import com.yfuse.core.designsystem.PosterWatchedBadge
import com.yfuse.core.designsystem.SKELETON_PHASE_STEP_MS
import com.yfuse.core.designsystem.Shadows
import com.yfuse.core.designsystem.SkeletonBlock
import com.yfuse.core.designsystem.contentHandoff
import com.yfuse.core.designsystem.disclosureRotation
import com.yfuse.core.designsystem.heroDurationLabel
import com.yfuse.core.designsystem.liftAnchor
import com.yfuse.core.designsystem.liftable
import com.yfuse.core.designsystem.liveStatus
import com.yfuse.core.designsystem.motionItemsIndexed
import com.yfuse.core.designsystem.pressable
import com.yfuse.core.designsystem.railCardWidth
import com.yfuse.core.designsystem.readableSurfaceInk
import com.yfuse.core.designsystem.rememberDisclosureProgress
import com.yfuse.core.designsystem.selectionColor
import com.yfuse.core.designsystem.shadow
import com.yfuse.core.designsystem.skeletonSweep
import com.yfuse.core.designsystem.solidGlass
import com.yfuse.core.designsystem.touchTarget
import com.yfuse.core.designsystem.waitingPulse
import com.yfuse.core.model.Episode
import com.yfuse.core.model.episodeRuntimeLabel
import com.yfuse.core.model.episodeTitle
import com.yfuse.core.model.opensOnEpisodeGrid
import com.yfuse.core.model.prefersEpisodeGrid
import com.yfuse.core.network.EmbyImages
import com.yfuse.core.offline.DownloadStatus
import com.yfuse.core.offline.OfflineDownloadSelection
import com.yfuse.core.offline.OfflineMedia
import com.yfuse.core.offline.OfflineMediaManager
import com.yfuse.core.offline.buildOfflineDownloadRequests
import com.yfuse.feature.library.playedLiftAction
import com.yfuse.core.designsystem.ThemeIcon as Icon
import com.yfuse.core.designsystem.ThemeText as Text

private val SeasonPickerMinWidth = 220.dp
private val SeasonPickerMaxWidth = 300.dp
private val SeasonPickerMaxHeight = 360.dp
private val SeasonPickerGap = 10.dp

/** An episode card's width on a phone, and the widest a rail lets it grow — see [railCardWidth]. */
private val EPISODE_CARD_WIDTH = 210.dp
private val EPISODE_CARD_MAX_WIDTH = 300.dp

/** The still's height as a share of the card's width: 108dp on the 210dp phone card. */
private const val EPISODE_STILL_RATIO = 108f / 210f

/** Scale the season list grows from; the rest of the way is the settle spring. */
private const val SEASON_PICKER_SCALE_FROM = 0.88f

/** The last season's episodes while the one just picked loads: still there, plainly not current. */
private const val STALE_EPISODES_ALPHA = 0.6f

/**
 * Season header. The season title itself is the picker's trigger — `第 1 季 ⌄` — and the list
 * opens under it, left-aligned, the way the row is read. A separate chip on the far side of the
 * header put the control away from what it changes and a second glass plate on a header that
 * already had one.
 *
 * The list is not drawn here: a lazy item cannot paint over the rows below it, and a popup
 * window cannot blur the page it floats above. The header only reports where the title sits
 * (in root coordinates) through [onPickerAnchor]; [SeasonPickerOverlay] draws the list at the
 * root of the page.
 */
@Composable
private fun EpisodeHeader(
    accent: Color,
    seasonLabel: String,
    availableEpisodeCount: Int,
    seasonCount: Int,
    pickerOpen: Boolean,
    seasonLoading: Boolean,
    staleAlpha: State<Float>,
    onTogglePicker: () -> Unit,
    onPickerAnchor: (Rect) -> Unit,
    onManageProgress: () -> Unit,
    onOpenCalendar: (() -> Unit)?,
    onSeeAll: () -> Unit,
    /** The listed season is long enough for the 选集 grid, which is on show; see [EpisodeHeaderActions]. */
    showingGrid: Boolean,
    onToggleGrid: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val palette = LocalPalette.current
    val chevron = rememberDisclosureProgress(pickerOpen)
    Row(
        modifier.fillMaxWidth().padding(bottom = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (seasonCount > 1) {
            Row(
                Modifier
                    .onGloballyPositioned { onPickerAnchor(it.boundsInRoot()) }
                    .pressable(
                        onClickLabel = "切换季数",
                        focusShape = AppShapes.chip,
                        onClick = onTogglePicker,
                    ).semantics {
                        this.selected = pickerOpen
                        if (seasonLoading) stateDescription = "正在读取剧集"
                    }.touchTarget()
                    // The season just picked is named at once; this says its episodes are on the way.
                    .waitingPulse(active = seasonLoading, shape = AppShapes.chip, color = accent)
                    .padding(end = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    seasonLabel,
                    style = AppTypography.section.strong,
                    color = palette.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Icon(
                    AppIcons.ChevronDown,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(14.dp).disclosureRotation(chevron, degrees = 180f),
                )
            }
        } else {
            Text(seasonLabel, style = AppTypography.section.strong, color = palette.text)
        }
        // Both open the episodes on show, which are the last season's until the new ones land.
        // With none on show there is nothing to list or to mark.
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (onOpenCalendar != null) {
                Box(
                    Modifier.pressable(onClickLabel = "查看追剧日历", onClick = onOpenCalendar).touchTarget(),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        AppIcons.WatchCalendar,
                        contentDescription = "追剧日历",
                        tint = palette.text,
                        modifier = Modifier.size(23.dp),
                    )
                }
            }
            if (availableEpisodeCount > 0) {
                EpisodeHeaderActions(
                    accent = accent,
                    availableEpisodeCount = availableEpisodeCount,
                    seasonLoading = seasonLoading,
                    staleAlpha = staleAlpha,
                    onManageProgress = onManageProgress,
                    onSeeAll = onSeeAll,
                    showingGrid = showingGrid,
                    onToggleGrid = onToggleGrid,
                )
            }
        }
    }
}

@Composable
private fun EpisodeHeaderActions(
    accent: Color,
    availableEpisodeCount: Int,
    seasonLoading: Boolean,
    staleAlpha: State<Float>,
    onManageProgress: () -> Unit,
    onSeeAll: () -> Unit,
    showingGrid: Boolean,
    /** 集数 ⇄ 剧照: the number grid or the rail of stills; null for a season short enough for stills alone. */
    onToggleGrid: (() -> Unit)?,
) {
    val palette = LocalPalette.current
    Row(
        Modifier.graphicsLayer { alpha = staleAlpha.value },
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onToggleGrid != null) {
            Row(
                Modifier
                    .pressable(
                        enabled = !seasonLoading,
                        onClickLabel = if (showingGrid) "按剧照选集" else "按集数选集",
                        onClick = onToggleGrid,
                    ).touchTarget()
                    .padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    if (showingGrid) AppIcons.Movie else AppIcons.Grid,
                    contentDescription = null,
                    tint = palette.sub2,
                    modifier = Modifier.size(11.dp),
                )
                Text(
                    if (showingGrid) "剧照" else "集数",
                    style = AppTypography.caption.strong,
                    color = palette.body,
                )
            }
        }
        // This count comes from Emby, not the official production total.
        Row(
            Modifier
                .pressable(enabled = !seasonLoading, onClick = onSeeAll)
                .touchTarget(),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "已入库 $availableEpisodeCount 集",
                style = AppTypography.caption.strong,
                color = palette.body,
            )
            Icon(
                AppIcons.ChevronRight,
                contentDescription = "查看全部剧集",
                tint = palette.sub2,
                modifier = Modifier.size(12.dp),
            )
        }
        Row(
            Modifier
                .pressable(enabled = !seasonLoading, onClickLabel = "管理观看进度", onClick = onManageProgress)
                .touchTarget()
                .padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                AppIcons.Check,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(11.dp),
            )
            Text("管理进度", style = AppTypography.caption.strong, color = accent)
        }
    }
}

/**
 * The floating season list, drawn at the root of the detail page.
 *
 * [PageGlassMenu] samples the page underneath and diffuses it
 * before the translucent fill goes on, so the episode strip shows through as colour and light.
 * That is only possible from inside the page's own window — a `Popup` window has no access to
 * the pixels it floats over — so this is a sibling drawn after the list and the top bar, placed
 * at [anchor]: left-aligned under the season title, or above it when the title sits too close
 * to the bottom of the page.
 *
 * It scales in from the corner nearest the title with the settle spring and back out on a quick
 * tween, staying composed until the exit finishes; both cuts are instant under 减弱动态效果. A
 * tap anywhere else, the back key, or scrolling the page closes it.
 */
@Composable
internal fun SeasonPickerOverlay(
    open: Boolean,
    anchor: Rect?,
    backdrop: BackdropState,
    accent: Color,
    seasons: List<Pair<String, String>>,
    selectedSeasonId: String?,
    onSelectSeason: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val reduceMotion = LocalAccessibilityOptions.current.reduceMotion
    val progress = remember { Animatable(0f) }
    LaunchedEffect(open, reduceMotion) {
        if (open) {
            progress.animateTo(1f, Motion.settle(reduceMotion))
        } else {
            progress.animateTo(
                0f,
                if (reduceMotion) snap() else tween(Motion.QUICK, easing = Motion.Curve),
            )
        }
    }
    // The back key belongs to the open state, not to whether the list can be drawn. The
    // [BackOverlay] below carries the predictive transform and so lives inside the panel —
    // past both early returns — which left one reachable state with no way out of it: open,
    // but with no anchor yet, so nothing below this line is composed and the key did nothing.
    // This commit-only handler covers exactly that gap and stands down as soon as the
    // overlay itself is composed.
    PlatformBackHandler(enabled = open && anchor == null, onBack = onDismiss)
    // Composed while opening, open, or still animating shut.
    if (!open && progress.value <= 0f) return
    if (anchor == null) return

    val shape = AppShapes.sheet
    val placement = remember { SeasonPickerPlacement() }
    var origin by remember { mutableStateOf(Offset.Zero) }

    Box(Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInRoot() }) {
        if (open) {
            // Everything outside the list closes it; the list consumes its own taps.
            Box(Modifier.fillMaxSize().pointerInput(onDismiss) { detectTapGestures { onDismiss() } })
        }
        // The return gesture now previews: a drag leans the list away and lets go of it, and
        // releasing it short of the commit point brings the same list back. Only the panel is
        // inside the overlay's transform — [origin] is read from the untransformed box above,
        // because a translated coordinate space would cancel itself out of the placement below.
        BackOverlay(onBack = onDismiss, enabled = open) {
            Layout(
                modifier = Modifier.fillMaxSize(),
                content = {
                    PageGlassMenu(
                        shape = shape,
                        backdrop = backdrop,
                        progress = { progress.value },
                        modifier =
                            Modifier
                                .graphicsLayer {
                                    val entered = progress.value
                                    alpha = entered
                                    val scale =
                                        SEASON_PICKER_SCALE_FROM + (1f - SEASON_PICKER_SCALE_FROM) * entered
                                    scaleX = scale
                                    scaleY = scale
                                    transformOrigin = TransformOrigin(0f, if (placement.above) 1f else 0f)
                                }.shadow(Shadows.menu, shape),
                        inside =
                            Modifier
                                .heightIn(max = SeasonPickerMaxHeight)
                                .verticalScroll(rememberScrollState())
                                .padding(10.dp),
                    ) {
                        val selectedInk = readableSurfaceInk(accent, LocalPalette.current.background)
                        seasons.forEach { (id, name) ->
                            SeasonRow(
                                name = name,
                                selected = id == selectedSeasonId,
                                accent = selectedInk,
                                onClick = { onSelectSeason(id) },
                            )
                        }
                    }
                },
            ) { measurables, constraints ->
                val pageWidth = constraints.maxWidth
                val pageHeight = constraints.maxHeight
                val width =
                    (pageWidth * SEASON_PICKER_WIDTH_FRACTION)
                        .toInt()
                        .coerceIn(SeasonPickerMinWidth.roundToPx(), SeasonPickerMaxWidth.roundToPx())
                        .coerceAtMost(pageWidth)
                val panel =
                    measurables.first().measure(
                        constraints.copy(minWidth = width, maxWidth = width, minHeight = 0),
                    )
                val gap = SeasonPickerGap.roundToPx()
                val margin = Dimens.pageHorizontal.roundToPx()
                val anchorLeft = (anchor.left - origin.x).toInt()
                val anchorTop = (anchor.top - origin.y).toInt()
                val anchorBottom = (anchor.bottom - origin.y).toInt()
                // Never off the page, and never inside the page margin while there is room to respect it.
                val maxX = (pageWidth - width - margin).coerceAtLeast(0)
                val x = anchorLeft.coerceIn(margin.coerceAtMost(maxX), maxX)
                val below = anchorBottom + gap
                val fitsBelow = below + panel.height <= pageHeight
                placement.above = !fitsBelow
                val y = if (fitsBelow) below else (anchorTop - gap - panel.height).coerceAtLeast(0)
                layout(pageWidth, pageHeight) { panel.place(x, y) }
            }
        }
    }
}

/** Share of the page width the list takes; wide enough for "第 12 季 · 特别篇" without wrapping. */
private const val SEASON_PICKER_WIDTH_FRACTION = 0.58f

/**
 * Which side of the title the list opened on, written by the layout pass and read by the draw
 * pass of the same frame. A plain field rather than snapshot state: the layout must not
 * invalidate the draw that follows it.
 */
private class SeasonPickerPlacement {
    var above = false
}

/**
 * Where the season title sits, in root coordinates. A plain field rather than snapshot state:
 * the title reports itself on every layout pass while the page scrolls, and as state each report
 * recomposed the page's overlay layer. Only the composition that opens the list reads it.
 */
internal class SeasonPickerAnchor {
    var bounds: Rect? = null
}

@Composable
private fun SeasonRow(
    name: String,
    selected: Boolean,
    accent: Color,
    onClick: () -> Unit,
) {
    val palette = LocalPalette.current
    // The highlight fades between the two rows rather than jumping across the list. The
    // unselected fill is the same accent at zero alpha rather than Color.Transparent, so the
    // interpolation only moves the alpha and never drifts towards black on the way out.
    Row(
        Modifier
            .fillMaxWidth()
            .semantics { this.selected = selected }
            .pressable(
                role = Role.RadioButton,
                focusShape = AppShapes.chip,
                onClick = onClick,
            ).background(
                selectionColor(accent.copy(alpha = if (selected) 0.12f else 0f)),
                AppShapes.chip,
            ).detailSelectionOutline(selected, accent, AppShapes.chip)
            .heightIn(min = 52.dp)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            name,
            style = if (selected) AppTypography.body.strong else AppTypography.body.medium,
            color = selectionColor(if (selected) accent else palette.text),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (selected) {
            Spacer(Modifier.width(10.dp))
            Box(
                Modifier
                    .size(22.dp)
                    .background(accent, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    AppIcons.Check,
                    contentDescription = "当前季",
                    tint = Color.White,
                    modifier = Modifier.size(12.dp),
                )
            }
        }
    }
}

@Composable
internal fun EpisodeSection(
    baseUrl: String,
    accessToken: String,
    episodes: List<Episode>,
    seriesPosterUrl: String?,
    selectedEpisodeId: String?,
    accent: Color,
    seasonLabel: String,
    availableEpisodeCount: Int,
    seasonCount: Int,
    /** A newly picked season is on its way; [episodes] still belong to the last one. */
    seasonLoading: Boolean,
    /** The season [episodes] belong to. The rail hands over when it changes. */
    listedSeasonId: String?,
    pickerOpen: Boolean,
    onTogglePicker: () -> Unit,
    onPickerAnchor: (Rect) -> Unit,
    onManageProgress: () -> Unit,
    onPlayEpisode: (Episode) -> Unit,
    onSeeAll: () -> Unit,
    onOpenCalendar: (() -> Unit)? = null,
    /** The 浮起菜单's actions and each episode's download; null leaves the cards with their tap alone. */
    rowActions: EpisodeRowActions? = null,
    error: String? = null,
    onRetry: () -> Unit = {},
) {
    val reduceMotion = LocalAccessibilityOptions.current.reduceMotion
    val routeVisible = LocalRouteVisible.current
    // Held back for the busy threshold, so a season answered from cache never dims at all.
    val staleDelay = if (seasonLoading) Motion.BUSY_SHOW_AFTER else 0
    val staleAlpha =
        animateFloatAsState(
            targetValue = if (seasonLoading) STALE_EPISODES_ALPHA else 1f,
            animationSpec =
                if (reduceMotion) {
                    snap(delayMillis = staleDelay)
                } else {
                    Motion.tween(Motion.STANDARD, delayMillis = staleDelay)
                },
            label = "staleEpisodes",
        )
    val focusedEpisodeIndex =
        remember(episodes, selectedEpisodeId) {
            episodeFocusIndex(episodes, selectedEpisodeId)
        }
    // The selector now lives outside this section. Scope initial placement to the displayed
    // episode group without referencing the removed selectedSeasonId parameter. Episode identity
    // also separates groups with identical season labels and stays stable across progress updates.
    val firstEpisodeId = episodes.firstOrNull()?.id
    // A season past thirty episodes can be picked by number; one of short episodes — a 短剧 —
    // opens that way. Asked again for each season the rail hands over to.
    val gridFits = prefersEpisodeGrid(episodes.size)
    var showGrid by rememberSaveable(listedSeasonId, gridFits) {
        mutableStateOf(gridFits && opensOnEpisodeGrid(episodes.map { it.runtimeMs() }))
    }

    Column(Modifier.padding(top = Dimens.sectionGap)) {
        EpisodeHeader(
            accent = LocalAccentColors.current.accent,
            onSeeAll = onSeeAll,
            seasonLabel = seasonLabel,
            availableEpisodeCount = availableEpisodeCount,
            seasonCount = seasonCount,
            pickerOpen = pickerOpen,
            seasonLoading = seasonLoading,
            staleAlpha = staleAlpha,
            onTogglePicker = onTogglePicker,
            onPickerAnchor = onPickerAnchor,
            onManageProgress = onManageProgress,
            onOpenCalendar = onOpenCalendar,
            showingGrid = showGrid,
            onToggleGrid = if (gridFits) ({ showGrid = !showGrid }) else null,
            modifier = Modifier.padding(horizontal = Dimens.pageHorizontal),
        )
        if (episodes.isEmpty() && seasonLoading) {
            EpisodeSkeletonRail()
            return@Column
        }
        if (error != null || episodes.isEmpty()) {
            Text(
                when {
                    seasonLoading -> "正在读取剧集…"
                    error != null -> "$error，点击重试"
                    else -> "本季暂无已入库剧集"
                },
                style = AppTypography.body.regular,
                color = LocalPalette.current.sub,
                modifier =
                    Modifier
                        .padding(horizontal = Dimens.pageHorizontal)
                        .pressable(enabled = error != null, onClick = onRetry)
                        .liveStatus(),
            )
        }
        if (episodes.isEmpty()) {
            return@Column
        }
        if (showGrid) {
            val downloaded =
                rowActions
                    ?.downloads
                    ?.filterValues { it.status == DownloadStatus.Completed }
                    ?.keys
                    .orEmpty()
            EpisodeNumberGrid(
                cells =
                    remember(episodes, selectedEpisodeId, downloaded) {
                        episodes.toNumberCells(selectedEpisodeId, downloaded)
                    },
                // A number says nothing to look over first, so it plays at once, as 播放 in the
                // 浮起菜单 does.
                onPick = pick@{ position ->
                    if (seasonLoading) return@pick
                    val episode = episodes.getOrNull(position) ?: return@pick
                    rowActions?.play(episode, onPlayEpisode) ?: onPlayEpisode(episode)
                },
                colors = EpisodeGridColors.themed(),
                selectionBorder = detailSelectionHighlight(accent),
                modifier =
                    Modifier
                        .contentHandoff(listedSeasonId.orEmpty())
                        .graphicsLayer { alpha = staleAlpha.value }
                        .padding(horizontal = Dimens.pageHorizontal),
            )
            return@Column
        }
        val collection = Triple(baseUrl, listedSeasonId, firstEpisodeId)
        BoxWithConstraints(Modifier.fillMaxWidth().contentHandoff(collection)) {
            val density = LocalDensity.current
            // One width for the card, its skeleton and the offset that centres it, so the rail
            // stays a rail on a tablet instead of a phone-sized strip in a wide page.
            val cardWidth = railCardWidth(maxWidth, compact = EPISODE_CARD_WIDTH, max = EPISODE_CARD_MAX_WIDTH)
            val centeredOffset =
                with(density) {
                    -((maxWidth - cardWidth) / 2f).coerceAtLeast(0.dp).roundToPx()
                }
            // animateItem retains departing graphics layers. A different source/season is a
            // replacement rail, so dispose its animator instead of painting both collections.
            key(collection) {
                val listState = rememberLazyListState()
                var initiallyPositioned by remember { mutableStateOf(false) }
                LaunchedEffect(
                    baseUrl,
                    seasonLabel,
                    firstEpisodeId,
                    selectedEpisodeId,
                    focusedEpisodeIndex,
                    reduceMotion,
                    routeVisible,
                    centeredOffset,
                ) {
                    if (!routeVisible || focusedEpisodeIndex < 0) return@LaunchedEffect
                    if (!initiallyPositioned || reduceMotion) {
                        listState.scrollToItem(focusedEpisodeIndex, centeredOffset)
                        initiallyPositioned = true
                    } else {
                        listState.animateScrollToItem(focusedEpisodeIndex, centeredOffset)
                    }
                }
                LazyRow(
                    state = listState,
                    // The last season's cards stay where they are, dimmed and inert, until the new
                    // season's land and take their place.
                    modifier =
                        Modifier
                            .graphicsLayer { alpha = staleAlpha.value },
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.Bottom,
                    contentPadding =
                        PaddingValues(
                            start = Dimens.pageHorizontal,
                            top = 10.dp,
                            end = Dimens.pageHorizontal,
                            bottom = 0.dp,
                        ),
                ) {
                    motionItemsIndexed(
                        episodes,
                        key = { index, episode -> "ep-${episode.id}-$index" },
                    ) { _, episode ->
                        EpisodeCard(
                            baseUrl = baseUrl,
                            accessToken = accessToken,
                            episode = episode,
                            seriesPosterUrl = seriesPosterUrl,
                            accent = accent,
                            selected = episode.id == selectedEpisodeId,
                            enabled = !seasonLoading,
                            onPlay = { onPlayEpisode(episode) },
                            download = rowActions?.downloads?.get(episode.id),
                            width = cardWidth,
                            // A press held on a card lifts it into the 单集 menu (5.1). The rail scrolls
                            // sideways, so the card has no swipe of its own; 从这里开始多选 opens the
                            // 管理进度 sheet, whose rows swipe and sweep. The sideways look through the
                            // episode (按住拖看) happens on the lifted card instead, once the rail can no
                            // longer take the finger.
                            liftMenu =
                                rowActions?.takeIf { !seasonLoading }?.let { actions ->
                                    {
                                        episodeLiftMenu(
                                            episode = episode,
                                            episodes = episodes,
                                            artworkUrl = episodeStillUrl(baseUrl, accessToken, episode),
                                            downloaded = actions.downloads.containsKey(episode.id),
                                            onOpen = { onPlayEpisode(episode) },
                                            onPlay = { actions.play(episode, onPlayEpisode) },
                                            onMark = actions::mark,
                                            onDownload = { actions.download(listOf(episode)) },
                                            onSelectFrom = { actions.startSelection(episode) },
                                            scrub = actions.scrub(episode),
                                        )
                                    }
                                },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EpisodeSkeletonRail() {
    val palette = LocalPalette.current
    BoxWithConstraints(Modifier.fillMaxWidth().skeletonSweep()) {
        val cardWidth = railCardWidth(maxWidth, compact = EPISODE_CARD_WIDTH, max = EPISODE_CARD_MAX_WIDTH)
        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding =
                PaddingValues(
                    start = Dimens.pageHorizontal,
                    top = 10.dp,
                    end = Dimens.pageHorizontal,
                    bottom = 0.dp,
                ),
            userScrollEnabled = false,
        ) {
            items(3) { index ->
                val phase = SKELETON_PHASE_STEP_MS * (index + 1)
                Column(
                    Modifier
                        .width(cardWidth)
                        .solidGlass(
                            shape = AppShapes.card,
                            fill =
                                if (palette.isDark) {
                                    palette.card
                                } else {
                                    Color.White.copy(alpha = 0.24f)
                                },
                            border = Color.Transparent,
                        ).padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    SkeletonBlock(
                        Modifier.fillMaxWidth().height(cardWidth * EPISODE_STILL_RATIO),
                        shape = AppShapes.thumb,
                        phaseMs = phase,
                    )
                    SkeletonBlock(
                        Modifier.fillMaxWidth(0.72f).height(13.dp),
                        shape = AppShapes.thumb,
                        phaseMs = phase + SKELETON_PHASE_STEP_MS,
                    )
                    SkeletonBlock(
                        Modifier.fillMaxWidth(0.48f).height(10.dp),
                        shape = AppShapes.thumb,
                        phaseMs = phase + SKELETON_PHASE_STEP_MS * 2,
                    )
                }
            }
        }
    }
}

@Composable
private fun EpisodeCard(
    baseUrl: String,
    accessToken: String,
    episode: Episode,
    seriesPosterUrl: String?,
    accent: Color,
    selected: Boolean,
    enabled: Boolean,
    onPlay: () -> Unit,
    /** This episode's offline copy, finished or on its way. */
    download: OfflineMedia? = null,
    liftMenu: (() -> LiftMenu)? = null,
    /** The card's width, from the window it is in — see [railCardWidth]. */
    width: Dp = EPISODE_CARD_WIDTH,
) {
    val showName = LocalPosterCaptionsVisible.current
    val fullTitle = episodeTitle(episode.indexNumber, episode.name)
    val caption = if (showName) fullTitle else episodeTitle(episode.indexNumber, null)
    val palette = LocalPalette.current
    val stateColors = detailStateColors(accent, palette.background, palette.isDark)
    val selectedHighlight = detailSelectionHighlight(accent)
    val watching = (episode.playedPercentage ?: 0.0) > 0.0
    val still = remember { LiftAnchor() }
    val reduceMotion = LocalAccessibilityOptions.current.reduceMotion
    val selectedScale =
        animateFloatAsState(
            targetValue = if (selected) 1.04f else 1f,
            animationSpec = Motion.settle(reduceMotion),
            label = "episodeCardSelectionScale",
        )
    Column(
        Modifier
            .width(width)
            .graphicsLayer {
                val scale = selectedScale.value
                scaleX = scale
                scaleY = scale
                transformOrigin = TransformOrigin(0.5f, 1f)
            }.liftable(menu = liftMenu, anchor = still)
            .pressable(enabled = enabled, onClick = onPlay)
            .semantics { this.selected = selected }
            .solidGlass(
                shape = AppShapes.thumb,
                fill =
                    if (selected) {
                        selectedHighlight.copy(alpha = if (palette.isDark) 0.22f else 0.28f)
                    } else if (palette.isDark) {
                        Color.White.copy(alpha = 0.055f)
                    } else {
                        Color.White.copy(alpha = 0.20f)
                    },
                border = Color.White.copy(alpha = if (palette.isDark) 0.10f else 0.22f),
            ).then(
                if (selected) {
                    Modifier.detailSelectionOutline(
                        selected = true,
                        accent = accent,
                        shape = AppShapes.thumb,
                        width = DetailCardSelectionBorderWidth,
                    )
                } else {
                    Modifier
                },
            ).padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Box(Modifier.fillMaxWidth().height(width * EPISODE_STILL_RATIO).liftAnchor(still)) {
            Poster(
                url = episodeStillUrl(baseUrl, accessToken, episode),
                contentDescription = fullTitle.takeUnless { showName },
                fallbackUrls = listOfNotNull(seriesPosterUrl),
                shape = AppShapes.thumb,
                progress = episode.playedPercentage?.let { (it / 100.0).toFloat() },
                modifier = Modifier.fillMaxSize(),
                // An upright still, or the series poster standing in for one, is shown whole.
                fitNarrow = true,
            )
            if (episode.played) {
                PosterWatchedBadge(
                    played = true,
                    unplayedCount = null,
                    modifier =
                        Modifier
                            .align(Alignment.TopEnd)
                            .padding(6.dp),
                )
            }
        }
        Column {
            if (caption.isNotBlank()) {
                Text(
                    caption,
                    style = AppTypography.body.strong,
                    color = palette.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (showName && !episode.overview.isNullOrBlank()) {
                Spacer(Modifier.height(3.dp))
                Text(
                    episode.overview,
                    style = AppTypography.caption.reading,
                    color = palette.sub2,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                buildString {
                    if (selected) {
                        append("当前剧集 · 点击播放")
                    } else if (watching) {
                        append("正在观看")
                    }
                    val runtime = episodeRuntimeLabel(episode.runtimeTicks, episode.runtimeMinutes)
                    if ((selected || watching) && runtime != null) append(" · ")
                    if (runtime != null) append(runtime)
                    episodeDownloadLabel(download?.status)?.let { label ->
                        if (isNotEmpty()) append(" · ")
                        append(label)
                    }
                },
                style = AppTypography.caption.medium,
                color =
                    when {
                        selected -> stateColors.onPage
                        watching -> stateColors.mutedOnPage
                        else -> palette.sub2
                    },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * The episode's own still, as the rail and the 管理进度 sheet draw it. The rail's still is 108dp
 * tall on a phone, 324px on a 3x screen, and 154dp on the widest card a tablet rail grows to —
 * 240px came back blurred once scaled up to it, so the ceiling covers both.
 */
internal fun episodeStillUrl(
    baseUrl: String,
    accessToken: String,
    episode: Episode,
): String? = EmbyImages.primary(baseUrl, episode.id, episode.primaryTag, maxHeight = 480, accessToken = accessToken)

/**
 * What an episode can have done to it beyond the tap that picks it: 标记已看 from a swipe or the
 * 浮起菜单, 下载 and 删除下载, 从这里开始多选 and the sweep of 长按拖选. Built from the detail page's
 * store and the offline manager, so the rail and the 管理进度 sheet offer the same things.
 */
@Stable
internal class EpisodeRowActions(
    private val store: Store<DetailIntent, DetailState, DetailLabel>,
    private val offline: OfflineMediaManager,
    /** The listed season's episodes on this device or on their way, by item id. */
    val downloads: Map<String, OfflineMedia>,
    /** 按住拖看's frames, fetched as cards lift; null leaves a lifted card as it is. */
    private val trickplay: EpisodeTrickplay? = null,
    /** The server the listed season is on, which the frames are fetched from. */
    private val serverId: String? = null,
) {
    /** 按住拖看: what [episode]'s lifted card scrubs through, once its frames arrive. */
    fun scrub(episode: Episode): LiftScrub? {
        val server = serverId ?: return null
        return trickplay?.scrub(server, episode)
    }

    fun mark(
        episodeIds: Set<String>,
        played: Boolean,
    ) {
        store.accept(DetailIntent.MarkEpisodes(episodeIds, played))
    }

    /** 播放: [select] is the rail's own tap, which picks the episode; it then plays once resolved. */
    fun play(
        episode: Episode,
        select: (Episode) -> Unit,
    ) {
        // Tapping the episode already picked plays it; any other is picked first, and 播放 waits.
        val picked = store.state.selectedEpisodeId == episode.id
        select(episode)
        if (!picked) store.accept(DetailIntent.Play)
    }

    /** 从这里开始多选: the sheet opens with [episode] already selected, to sweep on from. */
    fun startSelection(episode: Episode) {
        store.accept(DetailIntent.OpenProgressManager)
        store.accept(DetailIntent.ToggleProgressEpisode(episode.id))
    }

    /** Makes the sheet's selection [episodeIds] — what a 长按拖选 sweep hands over — a toggle per change. */
    fun select(episodeIds: Set<String>) {
        val current = store.state.progressSelection
        ((current - episodeIds) + (episodeIds - current)).forEach {
            store.accept(DetailIntent.ToggleProgressEpisode(it))
        }
    }

    /**
     * 下载 with nothing asked: each episode's first file in 原画, as the 下载 sheet would start it.
     * The sheet is still where versions, subtitles and a whole season are chosen.
     */
    fun download(episodes: List<Episode>) {
        val state = store.state
        val server = state.playServer ?: return
        val requests =
            episodes
                .filter { it.id !in downloads }
                .flatMap { episode ->
                    buildOfflineDownloadRequests(
                        serverId = server.id,
                        currentItemId = episode.id,
                        currentTitle = episode.name,
                        currentRuntimeMinutes = episode.runtimeMinutes,
                        currentVersions = episode.versions,
                        seasonEpisodes = state.episodes,
                        selection = OfflineDownloadSelection(),
                        currentSeriesId = state.playTarget?.seriesId,
                        currentSeasonId = episode.seasonId,
                    )
                }
        if (requests.isNotEmpty()) offline.enqueueAll(requests)
    }

    fun removeDownload(download: OfflineMedia) {
        offline.remove(download.id)
    }
}

/** [EpisodeRowActions] for the detail page, with the downloads of [serverId], the server playing the season. */
@Composable
internal fun rememberEpisodeRowActions(
    component: DetailComponent,
    serverId: String?,
): EpisodeRowActions {
    val offline = component.dependencies.offlineMediaManager
    val items by offline.items.collectAsState()
    return remember(component, items, serverId) {
        EpisodeRowActions(
            store = component.store,
            offline = offline,
            downloads = items.filter { it.serverId == serverId }.associateBy { it.itemId },
            trickplay = component.episodeTrickplay,
            serverId = serverId,
        )
    }
}

/**
 * The 浮起菜单 for one episode (5.1 单集): 播放 │ 标记为已看 or 未看, 标记此前全部已看 │ 下载,
 * 从这里开始多选. A row with nothing to do is left out — nothing unwatched before the episode, a
 * copy already downloaded. With [scrub], the lifted card previews the episode under a finger
 * sliding across it (按住拖看).
 */
internal fun episodeLiftMenu(
    episode: Episode,
    episodes: List<Episode>,
    artworkUrl: String?,
    downloaded: Boolean,
    onOpen: () -> Unit,
    onPlay: () -> Unit,
    onMark: (Set<String>, Boolean) -> Unit,
    onDownload: () -> Unit,
    onSelectFrom: () -> Unit,
    scrub: LiftScrub? = null,
): LiftMenu {
    val earlier = unwatchedBefore(episodes, episode.id)
    return LiftMenu(
        title = episodeTitle(episode.indexNumber, episode.name),
        meta = episodeLiftMeta(episode),
        artworkUrls = listOfNotNull(artworkUrl),
        backdropUrls = listOfNotNull(artworkUrl),
        progress = episodeLiftProgress(episode),
        progressLabel = if (episode.played) "已看完" else null,
        onOpen = onOpen,
        sections =
            listOf(
                listOf(
                    ItemAction(
                        label = "播放",
                        icon = AppIcons.Play,
                        leavesPage = true,
                        id = "episode.play",
                        onSelect = onPlay,
                    ),
                ),
                listOfNotNull(
                    playedLiftAction(episode.played) { played -> onMark(setOf(episode.id), played) },
                    earlier.takeIf { it.isNotEmpty() }?.let { ids ->
                        ItemAction(
                            label = "标记此前全部已看",
                            icon = AppIcons.EpisodeList,
                            detail = "${ids.size} 集",
                            id = "episode.markEarlier",
                        ) { onMark(ids, true) }
                    },
                ),
                listOfNotNull(
                    if (downloaded) {
                        null
                    } else {
                        ItemAction(
                            label = "下载",
                            icon = AppIcons.Download,
                            id = "episode.download",
                            onSelect = onDownload,
                        )
                    },
                    ItemAction(
                        label = "从这里开始多选",
                        icon = AppIcons.Edit,
                        leavesPage = true,
                        id = "episode.selectFrom",
                        onSelect = onSelectFrom,
                    ),
                ),
            ),
        scrub = scrub,
    )
}

/** "45分钟 · 2026-07-30": what the card knows besides the title. */
private fun episodeLiftMeta(episode: Episode): String? =
    listOfNotNull(heroDurationLabel(episode.runtimeMinutes), episode.premiereDate)
        .joinToString(" · ")
        .ifBlank { null }

/** Watched is a full bar; part-watched its share; unstarted draws none. */
private fun episodeLiftProgress(episode: Episode): Float? {
    if (episode.played) return 1f
    val percent = episode.playedPercentage?.takeIf { it > 0.0 } ?: return null
    return (percent / 100.0).toFloat().coerceIn(0f, 1f)
}

/** 标记此前全部已看: the unwatched episodes listed before [episodeId]; none when it is first or not listed. */
internal fun unwatchedBefore(
    episodes: List<Episode>,
    episodeId: String,
): Set<String> {
    val index = episodes.indexOfFirst { it.id == episodeId }
    if (index <= 0) return emptySet()
    return episodes.subList(0, index).filter { !it.played }.mapTo(linkedSetOf()) { it.id }
}

/** The episode's length in milliseconds, to the second where the server gives ticks. */
private fun Episode.runtimeMs(): Long? =
    runtimeTicks?.takeIf { it > 0L }?.div(TICKS_PER_MILLISECOND)
        ?: runtimeMinutes?.takeIf { it > 0 }?.let { it * 60_000L }

private const val TICKS_PER_MILLISECOND = 10_000L

/** The 选集 grid's cells for a season: numbered as the server numbers them, in list order. */
internal fun List<Episode>.toNumberCells(
    selectedEpisodeId: String?,
    downloaded: Set<String> = emptySet(),
): List<EpisodeNumberCell> =
    mapIndexed { index, episode ->
        EpisodeNumberCell(
            key = episode.id,
            number = episode.indexNumber ?: (index + 1),
            watched = episode.played,
            progress =
                episode.playedPercentage
                    ?.takeIf { !episode.played && it > 0.0 }
                    ?.let { (it / 100.0).toFloat() },
            current = episode.id == selectedEpisodeId,
            downloaded = episode.id in downloaded,
        )
    }

/** How far an episode's offline copy has got, in a word or two; null when there is none. */
internal fun episodeDownloadLabel(status: DownloadStatus?): String? =
    when (status) {
        null -> null
        DownloadStatus.Completed -> "已下载"
        DownloadStatus.Failed -> "下载失败"
        DownloadStatus.Paused -> "下载已暂停"
        DownloadStatus.Queued, DownloadStatus.WaitingForWifi, DownloadStatus.Downloading -> "下载中"
    }

/** 主演 — `gap:14px`; 52px round avatars with `500 10px Manrope` names 6px below. */
