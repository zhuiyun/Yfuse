package com.yfuse.feature.player

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yfuse.core.data.DanmakuEpisode
import com.yfuse.core.data.DanmakuSearchResult
import com.yfuse.core.data.DanmakuSource
import com.yfuse.core.data.activeOr
import com.yfuse.core.designsystem.AppIcons
import com.yfuse.core.designsystem.AppShapes
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.DarkPalette
import com.yfuse.core.designsystem.GlassDialog
import com.yfuse.core.designsystem.InputLimitHint
import com.yfuse.core.designsystem.LocalAccessibilityOptions
import com.yfuse.core.designsystem.LocalOverlayEntrance
import com.yfuse.core.designsystem.Motion
import com.yfuse.core.designsystem.OrbProgress
import com.yfuse.core.designsystem.OverlayButton
import com.yfuse.core.designsystem.OverlayButtonTone
import com.yfuse.core.designsystem.OverlayHeader
import com.yfuse.core.designsystem.awaitOverlayEntered
import com.yfuse.core.designsystem.glass
import com.yfuse.core.designsystem.motionItems
import com.yfuse.core.designsystem.pressable
import com.yfuse.core.designsystem.pressableTarget
import com.yfuse.core.designsystem.ThemeIcon as Icon
import com.yfuse.core.designsystem.ThemeText as Text

/**
 * Everything the 弹幕 tab and 搜索弹幕 sheet read, in one bundle.
 *
 * One parameter instead of the fourteen this used to add to [PlayerControls]. The player's
 * signature is long because the player genuinely has that many knobs, but 弹幕 is one
 * feature and it should cost one argument.
 */
data class DanmakuPanelState(
    val sources: List<DanmakuSource> = emptyList(),
    val activeSourceId: String? = null,
    val enabled: Boolean = false,
    val count: Int = 0,
    val loading: Boolean = false,
    val error: String? = null,
    /**
     * The episode the comments on screen came from — `九门(2026) - 第4集`.
     *
     * Shown because matching is a guess. Without it, 弹幕 from the wrong episode looks
     * exactly like 弹幕 from the right one that happens to be badly timed.
     */
    val matchLabel: String? = null,
    /** True when [matchLabel] is a hand-picked match rather than the server's guess. */
    val matchPinned: Boolean = false,
    val mergeDuplicates: Boolean = true,
    /** True when this source can be written to at all — a template cannot. */
    val canSend: Boolean = false,
    /** Why the last 发送 did not go through: the server refused it, or no episode was matched yet. */
    val sendError: String? = null,
    /** A 发送 is on its way; whatever [sendError] said before it has been cleared. */
    val sending: Boolean = false,
    val areaOptions: List<Pair<String, Boolean>> = emptyList(),
    val fontOptions: List<Pair<String, Boolean>> = emptyList(),
    val speedOptions: List<Pair<String, Boolean>> = emptyList(),
    val opacityOptions: List<Pair<String, Boolean>> = emptyList(),
    val search: DanmakuSearchState = DanmakuSearchState(),
) {
    val activeSource: DanmakuSource? get() = sources.activeOr(activeSourceId)
    val configured: Boolean get() = activeSource != null

    /**
     * Whether 搜索弹幕 is worth offering — true as soon as *any* source can be searched,
     * not only the selected one. The sheet carries the source chips, so a template being
     * active is a reason to open it rather than a reason to hide the way in.
     */
    val searchable: Boolean get() = sources.any { it.supportsSearch }
}

/** The 搜索弹幕 sheet's contents: a keyword, its 作品 hits, and one of them opened. */
data class DanmakuSearchState(
    val query: String = "",
    val running: Boolean = false,
    val error: String? = null,
    val results: List<DanmakuSearchResult> = emptyList(),
    /** Non-null once a result is opened, which swaps the list for that 作品's 集. */
    val openResult: DanmakuSearchResult? = null,
    val episodes: List<DanmakuEpisode> = emptyList(),
    /** True after a search that came back with nothing, so "无结果" isn't shown before one. */
    val searched: Boolean = false,
    /** Newest first. Shown in place of the hint before anything has been typed. */
    val recent: List<String> = emptyList(),
)

/** Callbacks for [DanmakuPanelState], grouped for the same reason the state is. */
data class DanmakuPanelActions(
    val onToggle: () -> Unit = {},
    /**
     * The 弹幕 key's tap: [onToggle], and then a word on what it came to — off, or on with how
     * many comments matched or why none show (see [danmakuKeyToast]). The panel's own switch
     * stays [onToggle]: the panel already says all of that under it.
     */
    val onKeyToggle: () -> Unit = onToggle,
    val onSelectArea: (Int) -> Unit = {},
    val onSelectFont: (Int) -> Unit = {},
    val onSelectSpeed: (Int) -> Unit = {},
    val onSelectOpacity: (Int) -> Unit = {},
    val onSelectSource: (String) -> Unit = {},
    /** Called as the sheet opens, so the keyword can be seeded from what is playing. */
    val onOpenSearch: () -> Unit = {},
    val onQueryChange: (String) -> Unit = {},
    val onSubmitSearch: () -> Unit = {},
    val onOpenResult: (DanmakuSearchResult) -> Unit = {},
    val onBackToResults: () -> Unit = {},
    val onPickEpisode: (DanmakuEpisode) -> Unit = {},
    /** Drops a hand-picked match and goes back to whatever the server matches on its own. */
    val onClearMatch: () -> Unit = {},
    val onToggleMerge: () -> Unit = {},
    /** Re-runs the load that failed, without changing anything about the match. */
    val onRetry: () -> Unit = {},
    val onSend: (String) -> Unit = {},
)

private data class DanmakuDisplayPreset(
    val label: String,
    val summary: String,
    val areaIndex: Int,
    val fontIndex: Int,
    val speedIndex: Int,
    val opacityIndex: Int,
)

private val DanmakuDisplayPresets =
    listOf(
        DanmakuDisplayPreset("轻量", "1/4 · 小 · 慢 · 50%", 0, 0, 0, 0),
        DanmakuDisplayPreset("标准", "1/2 · 标准 · 标准 · 75%", 1, 1, 1, 1),
        DanmakuDisplayPreset("热闹", "3/4 · 大 · 快 · 100%", 2, 2, 2, 2),
    )

private fun DanmakuDisplayPreset.isSelected(state: DanmakuPanelState): Boolean =
    state.areaOptions.getOrNull(areaIndex)?.second == true &&
        state.fontOptions.getOrNull(fontIndex)?.second == true &&
        state.speedOptions.getOrNull(speedIndex)?.second == true &&
        state.opacityOptions.getOrNull(opacityIndex)?.second == true

private fun DanmakuDisplayPreset.apply(actions: DanmakuPanelActions) {
    actions.onSelectArea(areaIndex)
    actions.onSelectFont(fontIndex)
    actions.onSelectSpeed(speedIndex)
    actions.onSelectOpacity(opacityIndex)
}

/** The 弹幕 tab of the settings panel. */
@Composable
internal fun DanmakuTab(
    state: DanmakuPanelState,
    actions: DanmakuPanelActions,
    onOpenSearch: () -> Unit,
    onOpenSend: () -> Unit,
) {
    var displaySettingsVisible by remember { mutableStateOf(false) }
    var advancedVisible by remember { mutableStateOf(false) }
    val reduceMotion = LocalAccessibilityOptions.current.reduceMotion

    AnimatedContent(
        targetState = displaySettingsVisible,
        transitionSpec = {
            val ms = if (reduceMotion) 0 else Motion.STANDARD
            val transition = fadeIn(Motion.tween(ms)) togetherWith fadeOut(Motion.tween(ms))
            transition using Motion.sizeTransform(reduceMotion)
        },
        label = "danmakuTabPage",
    ) { showDisplay ->
        Column(Modifier.fillMaxWidth()) {
            if (!showDisplay) {
                PopupToggleHeader(
                    label = "启用弹幕",
                    checked = state.enabled,
                    onToggle = actions.onToggle,
                )
                PopupDivider()
                val status =
                    when {
                        // Where to go, by the names on the way: there is no 个人中心 to look for.
                        !state.configured -> "还没有弹幕来源，请到「我的 → 弹幕设置 → 弹幕来源」添加"
                        state.loading -> "正在加载弹幕…"
                        state.error != null -> state.error
                        state.count > 0 -> "已匹配 ${state.count} 条弹幕"
                        else -> "未找到匹配，请尝试手动搜索"
                    }
                Text(
                    status,
                    style = AppTypography.body.medium,
                    color = if (state.error != null) DarkPalette.error else Color.White.copy(alpha = 0.86f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 5.dp, end = 5.dp, top = 13.dp),
                )
                Text(
                    state.matchLabel ?: if (state.searchable) "点击搜索" else "当前来源不可搜索",
                    style = AppTypography.caption.medium,
                    color = Color.White.copy(alpha = 0.72f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 5.dp),
                )
                if (state.error != null && !state.loading) {
                    OptionRow("重试", selected = false, onClick = actions.onRetry)
                }
                PopupDivider()
                PopupMenuRow(
                    icon = AppIcons.Search,
                    title = "搜索弹幕",
                    subtitle = if (state.searchable) "按影片名称手动匹配" else "当前不可搜索",
                    onClick = { if (state.searchable) onOpenSearch() },
                )
                PopupDivider()
                PopupMenuRow(
                    icon = AppIcons.Grid,
                    title = "显示设置",
                    subtitle = "区域、字号、速度与透明度",
                    onClick = { displaySettingsVisible = true },
                )
            } else {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .pressable(
                            role = androidx.compose.ui.semantics.Role.Button,
                            onClickLabel = "返回弹幕菜单",
                            onClick = { displaySettingsVisible = false },
                        ).padding(horizontal = 3.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        AppIcons.ChevronLeft,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.82f),
                        modifier = Modifier.size(18.dp),
                    )
                    Text("显示设置", style = AppTypography.body.strong, color = Color.White.copy(alpha = 0.92f))
                }
                PopupDivider()
                if (state.canSend) {
                    PopupMenuRow(
                        icon = AppIcons.Chat,
                        title = "发送弹幕",
                        subtitle = "发送一条当前时间的弹幕",
                        onClick = onOpenSend,
                    )
                    PopupDivider()
                }
                OptionRow("合并重复弹幕", state.mergeDuplicates, onClick = actions.onToggleMerge)
                if (state.matchPinned) {
                    OptionRow("取消手动匹配", selected = false, onClick = actions.onClearMatch)
                }
                GroupLabel("显示风格")
                DanmakuDisplayPresets.forEach { preset ->
                    OptionRow(
                        label = "${preset.label} · ${preset.summary}",
                        selected = preset.isSelected(state),
                        onClick = { preset.apply(actions) },
                    )
                }
                OptionRow(
                    label = if (advancedVisible) "收起高级设置" else "高级设置",
                    selected = advancedVisible,
                    onClick = { advancedVisible = !advancedVisible },
                )

                val advancedProgress =
                    com.yfuse.core.designsystem
                        .rememberDisclosureProgress(advancedVisible)
                com.yfuse.core.designsystem.DisclosureContent(
                    expanded = advancedVisible,
                    progress = advancedProgress,
                ) {
                    GroupLabel("显示区域")
                    state.areaOptions.forEachIndexed { index, (label, selected) ->
                        OptionRow(label, selected, onClick = { actions.onSelectArea(index) })
                    }
                    GroupLabel("字体大小")
                    state.fontOptions.forEachIndexed { index, (label, selected) ->
                        OptionRow(label, selected, onClick = { actions.onSelectFont(index) })
                    }
                    GroupLabel("移动速度")
                    state.speedOptions.forEachIndexed { index, (label, selected) ->
                        OptionRow(label, selected, onClick = { actions.onSelectSpeed(index) })
                    }
                    GroupLabel("透明度")
                    state.opacityOptions.forEachIndexed { index, (label, selected) ->
                        OptionRow(label, selected, onClick = { actions.onSelectOpacity(index) })
                    }
                }
            }
        }
    }
}

/**
 * 搜索弹幕 — a keyword, the 作品 that match it, and the 集 under the one you open.
 *
 * Automatic matching works from the filename, and filenames are not titles: a library that
 * calls a show 九门.2026.S01E04.2160p and a 弹幕 server that files it under 九门(2026) have
 * nothing in common for a matcher to work with. This is the manual override, and it is a
 * two-step list rather than a picker because the servers hold several copies of the same
 * title — a 2021 film and a 2026 series, one per platform — and only a person can say which
 * one is on screen.
 *
 * A right-edge sheet, like the episode drawer, and for the same reason: it is a list to
 * scroll while the film keeps playing behind it, not something to stop the world for.
 */
@Composable
internal fun DanmakuSearchPanel(
    state: DanmakuPanelState,
    actions: DanmakuPanelActions,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val search = state.search
    // Same drawer as 设置 and 房间聊天 — see [PlayerSidePanel]. Dimmed, because this one
    // is typed into rather than glanced at.
    PlayerSidePanel(
        onDismiss = onDismiss,
        modifier = modifier,
        dim = true,
        verticalArrangement = Arrangement.spacedBy(10.dp),
        paneTitle = "搜索弹幕",
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("搜索弹幕", style = AppTypography.body.strong, color = Color.White)
            Box(
                Modifier
                    .pressableTarget(
                        CircleShape,
                        role = androidx.compose.ui.semantics.Role.Button,
                        onClickLabel = "关闭",
                        onClick = onDismiss,
                    ).size(32.dp)
                    .glass(
                        shape = CircleShape,
                        fill = Color.White.copy(alpha = 0.10f),
                        border = Color.White.copy(alpha = 0.18f),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    AppIcons.Close,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.84f),
                    modifier = Modifier.size(16.dp),
                )
            }
        }

        PlayerSearchField(
            value = search.query,
            onValueChange = actions.onQueryChange,
            onSubmit = actions.onSubmitSearch,
            // The sheet exists to be typed into; opening it and then having to tap the
            // field is a step with exactly one possible answer.
            autoFocus = true,
        )

        // Which server answers. Only drawn with a real choice to make — one source is not
        // a set of options, it is a fact.
        if (state.sources.size > 1) {
            // Chips overflow once there are four or five sources; slide rather than clip.
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                state.sources.forEach { source ->
                    SourceChip(
                        label = source.name,
                        active = source.id == state.activeSource?.id,
                        onClick = { actions.onSelectSource(source.id) },
                    )
                }
            }
        }

        search.openResult?.let { result ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = com.yfuse.core.designsystem.MinTouchTarget)
                    .pressable(
                        role = androidx.compose.ui.semantics.Role.Button,
                        onClickLabel = "返回搜索结果",
                        onClick = actions.onBackToResults,
                    ).padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    AppIcons.ChevronLeft,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.80f),
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    result.title,
                    style = AppTypography.caption.medium,
                    color = Color.White.copy(alpha = 0.92f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        // Searching, failing, and three kinds of list all land in this one slot below the field,
        // and every step between them used to be a cut: type, and the hint is replaced by a
        // spinner replaced by a list, each arriving with no relationship to the last. Keyed on
        // the stage rather than on the state, so a keyword typed into the field does not restart
        // the transition under the results it has not changed yet.
        val reduceMotion = LocalAccessibilityOptions.current.reduceMotion
        AnimatedContent(
            targetState = search,
            contentKey = { it.stage() },
            transitionSpec = {
                val duration = if (reduceMotion) 0 else Motion.STATE_HANDOFF
                (
                    fadeIn(tween(duration, easing = Motion.Curve)) togetherWith
                        fadeOut(tween(duration, easing = Motion.Curve))
                ).using(null)
            },
            modifier = Modifier.fillMaxWidth(),
            label = "danmaku-search-stage",
        ) { current ->
            when (current.stage()) {
                DanmakuSearchStage.Running ->
                    Box(
                        Modifier.fillMaxWidth().padding(vertical = 30.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        OrbProgress(size = 22.dp, color = Color.White)
                    }

                DanmakuSearchStage.Failed -> PanelNote(current.error.orEmpty(), DarkPalette.error)

                DanmakuSearchStage.NoEpisodes ->
                    PanelNote("这个作品下没有可用的集", Color.White.copy(alpha = 0.5f))

                DanmakuSearchStage.Episodes ->
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        motionItems(current.episodes, key = { it.episodeId }) { episode ->
                            SearchRow(
                                title = episode.title,
                                subtitle = null,
                                onClick = { actions.onPickEpisode(episode) },
                            )
                        }
                    }

                DanmakuSearchStage.Results ->
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        motionItems(current.results, key = { it.animeId }) { result ->
                            SearchRow(
                                title = result.title,
                                subtitle = result.subtitle.takeIf { it.isNotBlank() },
                                onClick = { actions.onOpenResult(result) },
                            )
                        }
                    }

                DanmakuSearchStage.NoResults ->
                    PanelNote("没有搜到这个名字", Color.White.copy(alpha = 0.5f))

                DanmakuSearchStage.Recent ->
                    Column(
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        // The same show, next episode, tomorrow night. Retyping a title on a
                        // landscape keyboard is the sort of chore a list of eight strings removes.
                        Text(
                            "最近搜索",
                            style = AppTypography.caption.medium,
                            color = Color.White.copy(alpha = 0.66f),
                            modifier = Modifier.padding(vertical = 2.dp),
                        )
                        current.recent.forEach { keyword ->
                            SearchRow(
                                title = keyword,
                                subtitle = null,
                                onClick = {
                                    actions.onQueryChange(keyword)
                                    actions.onSubmitSearch()
                                },
                            )
                        }
                    }

                DanmakuSearchStage.Hint ->
                    PanelNote(
                        "输入片名后搜索，选中的集会记住，下次进入这一集直接用。",
                        Color.White.copy(alpha = 0.5f),
                    )
            }
        }
    }
}

/**
 * Which answer the search sheet is showing.
 *
 * The crossfade below keys on this rather than on [DanmakuSearchState] itself: the state also
 * carries the keyword, which changes on every keystroke while the slot's contents do not.
 */
private enum class DanmakuSearchStage {
    Running,
    Failed,
    NoEpisodes,
    Episodes,
    Results,
    NoResults,
    Recent,
    Hint,
}

private fun DanmakuSearchState.stage(): DanmakuSearchStage =
    when {
        running -> DanmakuSearchStage.Running
        error != null -> DanmakuSearchStage.Failed
        openResult != null ->
            if (episodes.isEmpty()) DanmakuSearchStage.NoEpisodes else DanmakuSearchStage.Episodes
        results.isNotEmpty() -> DanmakuSearchStage.Results
        searched -> DanmakuSearchStage.NoResults
        recent.isNotEmpty() -> DanmakuSearchStage.Recent
        else -> DanmakuSearchStage.Hint
    }

/**
 * 发送弹幕 — one line, onto the episode the player is matched to.
 *
 * A dialog rather than a bar along the bottom of the picture: sending is occasional, the
 * bar would be permanent, and the player already treats a modal question this way (一起看
 * asks for a room code the same way). It closes once the line has gone through, because the
 * sent line appearing over the picture is the confirmation; until then it says why it has not.
 *
 * The position is taken at the moment 发送 is pressed rather than when the dialog opened —
 * the film has been playing the whole time it was being typed, and a comment that lands
 * twenty seconds early is a comment about the wrong shot.
 */
@Composable
internal fun DanmakuSendDialog(
    matchLabel: String?,
    sending: Boolean,
    error: String?,
    onSend: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var draft by remember(matchLabel) { mutableStateOf("") }
    val canSend = !sending && draft.isNotBlank() && draft.length <= 120
    val submit: () -> Unit = { if (canSend) onSend(draft.trim()) }
    GlassDialog(onDismiss = onDismiss) {
        OverlayHeader(
            title = "发送弹幕",
            subtitle = matchLabel?.takeIf { it.isNotBlank() }?.let { "发送至 $it · 当前播放位置" } ?: "发送至当前匹配的剧集 · 当前播放位置",
            onClose = onDismiss,
        )
        PlayerSearchField(
            value = draft,
            onValueChange = { draft = it },
            onSubmit = submit,
            autoFocus = true,
            placeholder = "说点什么",
            action = null,
            sendingMessage = true,
        )
        InputLimitHint(draft, 120)
        if (error != null) {
            Spacer(Modifier.height(8.dp))
            Text(error, style = AppTypography.caption.medium, color = DarkPalette.error)
        }
        Row(
            Modifier.fillMaxWidth().padding(top = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            OverlayButton("取消", onDismiss, Modifier.weight(1f))
            OverlayButton(
                label = if (sending) "发送中…" else "发送",
                onClick = submit,
                modifier = Modifier.weight(1f),
                tone = OverlayButtonTone.Primary,
                enabled = canSend,
            )
        }
    }
}

@Composable
internal fun PlayerSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    onSubmit: () -> Unit,
    autoFocus: Boolean = false,
    placeholder: String = "片名",
    /** The trailing icon. Null leaves the field bare, for a form with its own buttons. */
    action: ImageVector? = AppIcons.Search,
    sendingMessage: Boolean = false,
) {
    val focusRequester = remember { FocusRequester() }
    val entrance = LocalOverlayEntrance.current
    if (autoFocus) {
        LaunchedEffect(Unit) {
            // Once the drawer or dialog has arrived: a keyboard raised on the first frame resizes
            // the panel while its entrance is still playing, and the two animate against each other.
            awaitOverlayEntered(entrance)
            runCatching { focusRequester.requestFocus() }
        }
    }
    Row(
        Modifier
            .fillMaxWidth()
            .glass(
                shape = AppShapes.control,
                fill = Color.White.copy(alpha = 0.08f),
                border = Color.White.copy(alpha = 0.20f),
            ).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (value.isEmpty()) {
                Text(
                    placeholder,
                    style = AppTypography.body.medium,
                    color = Color.White.copy(alpha = 0.66f),
                    maxLines = 1,
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = AppTypography.body.medium.copy(color = Color.White),
                cursorBrush = SolidColor(Color.White),
                keyboardOptions = KeyboardOptions(imeAction = if (sendingMessage) ImeAction.Send else ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onSubmit() }, onSend = { onSubmit() }),
                modifier =
                    Modifier.fillMaxWidth().focusRequester(focusRequester).semantics {
                        contentDescription = if (sendingMessage) "弹幕内容" else placeholder
                    },
            )
        }
        action?.let { icon ->
            Box(
                Modifier
                    .pressableTarget(
                        CircleShape,
                        role = androidx.compose.ui.semantics.Role.Button,
                        onClickLabel = "搜索",
                        onClick = onSubmit,
                    ).size(32.dp),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    icon,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.90f),
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
private fun SourceChip(
    label: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    Text(
        label,
        style = if (active) AppTypography.caption.strong else AppTypography.caption.medium,
        color = if (active) Color.White else Color.White.copy(alpha = 0.76f),
        maxLines = 1,
        modifier =
            Modifier
                .pressableTarget(
                    CircleShape,
                    role = androidx.compose.ui.semantics.Role.RadioButton,
                    onClickLabel = label,
                    onClick = onClick,
                ).semantics { selected = active }
                .glass(
                    shape = CircleShape,
                    fill = if (active) Color.White.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.08f),
                    border = Color.White.copy(alpha = if (active) 0.36f else 0.16f),
                ).padding(horizontal = 14.dp, vertical = 8.dp),
    )
}

@Composable
private fun SearchRow(
    title: String,
    subtitle: String?,
    onClick: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .pressable(role = androidx.compose.ui.semantics.Role.Button, onClick = onClick)
            .glass(
                shape = AppShapes.thumb,
                fill = Color.White.copy(alpha = 0.06f),
                border = Color.White.copy(alpha = 0.14f),
            ).padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Text(
            title,
            style = AppTypography.caption.medium,
            color = Color.White.copy(alpha = 0.94f),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        subtitle?.let {
            Spacer(Modifier.height(3.dp))
            Text(it, style = AppTypography.caption.regular, color = Color.White.copy(alpha = 0.72f), maxLines = 1)
        }
    }
}

@Composable
private fun PanelNote(
    text: String,
    color: Color,
) {
    Text(
        text,
        style = AppTypography.caption.medium,
        color = color,
        modifier = Modifier.padding(horizontal = 2.dp, vertical = 8.dp),
    )
}
