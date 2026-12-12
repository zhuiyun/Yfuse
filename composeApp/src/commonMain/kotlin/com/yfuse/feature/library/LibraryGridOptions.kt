package com.yfuse.feature.library

import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation3.ui.LocalNavAnimatedContentScope
import com.yfuse.app.LocalWideWindow
import com.yfuse.core.designsystem.AppIcons
import com.yfuse.core.designsystem.AppShapes
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.Dimens
import com.yfuse.core.designsystem.GlassDialog
import com.yfuse.core.designsystem.GlassToolbarIconButton
import com.yfuse.core.designsystem.LocalAccentColors
import com.yfuse.core.designsystem.LocalAccessibilityOptions
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.LocalSharedTransitionScope
import com.yfuse.core.designsystem.OverlayActionRow
import com.yfuse.core.designsystem.OverlayHeader
import com.yfuse.core.designsystem.OverlayOptionRow
import com.yfuse.core.designsystem.YfChip
import com.yfuse.core.designsystem.calmMotion
import com.yfuse.core.designsystem.pressableTarget
import com.yfuse.core.designsystem.waitingPulse
import com.yfuse.core.model.LibraryResolution
import com.yfuse.core.model.LibrarySort
import com.yfuse.core.model.MediaContainerKind
import com.yfuse.feature.profile.SettingsBackButton
import com.yfuse.core.designsystem.ThemeIcon as Icon
import com.yfuse.core.designsystem.ThemeText as Text

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
internal fun Modifier.libraryHeading(
    serverId: String?,
    libraryId: String?,
): Modifier {
    val scope = LocalSharedTransitionScope.current ?: return this
    if (serverId == null ||
        libraryId == null ||
        LocalWideWindow.current ||
        LocalAccessibilityOptions.current.reduceMotion ||
        calmMotion()
    ) {
        return this
    }
    val visibility = LocalNavAnimatedContentScope.current
    return with(scope) {
        this@libraryHeading.sharedElement(
            sharedContentState = rememberSharedContentState(listOf("library-heading", serverId, libraryId)),
            animatedVisibilityScope = visibility,
        )
    }
}

@Composable
internal fun LibraryPageHeader(
    title: String,
    onBack: () -> Unit,
    titleModifier: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Dimens.pageHorizontal, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SettingsBackButton(onBack)
        Text(
            title,
            style = AppTypography.section.strong,
            color = LocalPalette.current.text,
            modifier = Modifier.weight(1f).then(titleModifier),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        actions()
    }
}

@Composable
internal fun LibraryGridHeader(
    title: String,
    state: GridState,
    titleModifier: Modifier = Modifier,
    hasOptions: Boolean,
    filterCount: Int,
    pending: Boolean,
    onBack: () -> Unit,
    onPick: () -> Unit,
    onSort: () -> Unit,
    onOptions: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalPalette.current
    val accent = LocalAccentColors.current
    Column(modifier.fillMaxWidth().background(palette.background).statusBarsPadding()) {
        LibraryPageHeader(title, onBack, titleModifier) {
            if (hasOptions) {
                // A capsule around a single key is 56×48dp of glass holding one 18dp glyph. The key
                // stands alone, so it paints its own disc. It is also 筛选 rather than 更多 — the
                // sheet it opens sorts and narrows the list, and the applied count is on the badge
                // instead of only in the tint.
                GlassToolbarIconButton(
                    AppIcons.Filter,
                    if (filterCount > 0) "打开列表选项，已选 $filterCount 项筛选" else "打开列表选项",
                    onOptions,
                    tint = if (filterCount > 0) accent.accent else palette.text,
                    modifier = Modifier.waitingPulse(active = pending, shape = AppShapes.pill),
                    standalone = true,
                    badge = filterCount,
                )
            }
            if (state.items.size >= 2 && state.directoryKind == null) {
                com.yfuse.core.designsystem.PrimaryToolbarPill(
                    icon = AppIcons.Shuffle,
                    label = "抽片",
                    contentDescription = "片荒抽卡，随机推荐一部",
                    onClick = onPick,
                )
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(start = Dimens.pageHorizontal, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val count = state.totalCount.coerceAtLeast(state.loadedCount)
            val countText =
                when {
                    state.loading && count == 0 -> "加载中…"
                    state.error != null && count == 0 -> "加载失败"
                    else -> "共 ${"%,d".format(
                        java.util.Locale.ROOT,
                        count,
                    )} ${if (state.directoryKind == null) "部" else "个"}"
                }
            Text(
                if (filterCount > 0) "$countText · $filterCount 项筛选" else countText,
                modifier = Modifier.weight(1f).padding(vertical = 7.dp),
                style = AppTypography.caption.medium,
                color = palette.sub2,
            )
            if (state.sortable) {
                Row(
                    Modifier
                        .pressableTarget(AppShapes.chip, onClickLabel = "更改排序", onClick = onSort)
                        .padding(horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        if (state.sort == LibrarySort.RecentlyAdded) "默认排序" else gridSortLabel(state.sort),
                        style = AppTypography.caption.medium,
                        color = palette.sub,
                    )
                    Icon(AppIcons.ChevronDown, null, tint = palette.sub2, modifier = Modifier.size(12.dp))
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(palette.border))
    }
}

@Composable
internal fun LibraryGridSortDialog(
    selected: LibrarySort,
    onSelect: (LibrarySort) -> Unit,
    onDismiss: () -> Unit,
) {
    GlassDialog(
        onDismiss = onDismiss,
        alignment = Alignment.TopEnd,
        windowPadding =
            androidx.compose.foundation.layout.PaddingValues(
                start = 24.dp,
                top = 86.dp,
                end = Dimens.pageHorizontal,
                bottom = 24.dp,
            ),
        contentPadding = 12.dp,
        maxWidth = 248.dp,
        shape = AppShapes.sheet,
        anchorOrigin =
            androidx.compose.ui.graphics
                .TransformOrigin(1f, 0f),
    ) {
        OverlayHeader(title = "排序", onClose = onDismiss)
        LibrarySort.entries.forEach { option ->
            OverlayOptionRow(
                label = gridSortLabel(option) + if (option == LibrarySort.RecentlyAdded) " · 默认" else "",
                selected = selected == option,
                onClick = { onSelect(option) },
            )
        }
    }
}

@Composable
internal fun LibraryGridOptionsDialog(
    state: GridState,
    gridDensity: GridDensityState,
    onIntent: (GridIntent) -> Unit,
    onDismiss: () -> Unit,
) {
    GlassDialog(
        onDismiss = onDismiss,
        alignment = Alignment.TopEnd,
        windowPadding =
            androidx.compose.foundation.layout.PaddingValues(
                start = 24.dp,
                top = 56.dp,
                end = Dimens.pageHorizontal,
                bottom = 24.dp,
            ),
        contentPadding = 14.dp,
        maxWidth = 300.dp,
        shape = AppShapes.sheet,
        anchorOrigin =
            androidx.compose.ui.graphics
                .TransformOrigin(1f, 0f),
    ) {
        OverlayHeader(title = "列表选项", onClose = onDismiss)
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (state.sortable) {
                LibraryGridOptionGroup("排序") {
                    items(LibrarySort.entries, key = { it.name }) { option ->
                        YfChip(
                            label = gridSortLabel(option) + if (option == LibrarySort.RecentlyAdded) " · 默认" else "",
                            selected = state.sort == option,
                            onClick = { onIntent(GridIntent.SetSort(option)) },
                            role = Role.RadioButton,
                        )
                    }
                }
            } else if (state.containerKind == MediaContainerKind.Playlist) {
                Text(
                    "按服务器中的手工顺序显示",
                    style = AppTypography.caption.medium,
                    color = LocalPalette.current.sub2,
                )
            }
            if (state.genres.isNotEmpty() || state.tags.isNotEmpty()) {
                LibraryGridOptionGroup("分类") {
                    item(key = "all") {
                        YfChip(
                            label = "全部",
                            selected = state.genre == null && state.tag == null,
                            onClick = { onIntent(GridIntent.SetGenre(null)) },
                            onClickLabel = "选择分类 全部",
                            role = Role.RadioButton,
                        )
                    }
                    items(state.genres, key = { "genre:$it" }) { genre ->
                        YfChip(
                            label = genre,
                            selected = state.genre == genre,
                            onClick = { onIntent(GridIntent.SetGenre(genre)) },
                            onClickLabel = "选择分类 $genre",
                            role = Role.RadioButton,
                        )
                    }
                    items(state.tags, key = { "tag:$it" }) { tag ->
                        YfChip(
                            label = "#$tag",
                            selected = state.tag == tag,
                            onClick = { onIntent(GridIntent.SetTag(tag)) },
                            onClickLabel = "选择标签 $tag",
                            role = Role.RadioButton,
                        )
                    }
                }
            } else if (state.genresLoading) {
                Text("正在加载分类…", style = AppTypography.caption.medium, color = LocalPalette.current.sub2)
            }
            state.genreLoadError?.let { message ->
                OverlayActionRow("重试分类", { onIntent(GridIntent.RetryGenres) }, description = message)
            }
            if (state.resolutionFilterable) {
                LibraryGridOptionGroup("规格") {
                    items(LibraryResolution.entries, key = { it.name }) { resolution ->
                        YfChip(
                            label = resolution.label,
                            selected = state.resolution == resolution,
                            onClick = { onIntent(GridIntent.SetResolution(resolution)) },
                            onClickLabel = "选择规格 ${resolution.label}",
                            role = Role.RadioButton,
                        )
                    }
                }
            }
            if (state.unplayedFilterable) {
                YfChip(
                    label = "只看未看",
                    selected = state.unplayedOnly,
                    onClick = { onIntent(GridIntent.SetUnplayedOnly(!state.unplayedOnly)) },
                    role = Role.Checkbox,
                )
            }
            if (state.loadedCount > 0) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "海报大小 · 每行 ${gridDensity.shownColumns} 张",
                        modifier = Modifier.weight(1f),
                        style = AppTypography.body.strong,
                        color = LocalPalette.current.text,
                    )
                    GridDensityButtons(gridDensity)
                }
            }
        }
    }
}

@Composable
private fun LibraryGridOptionGroup(
    title: String,
    choices: LazyListScope.() -> Unit,
) {
    Column {
        Text(title, style = AppTypography.body.strong, color = LocalPalette.current.text)
        LazyRow(
            modifier = Modifier.fillMaxWidth().selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            content = choices,
        )
    }
}

private fun gridSortLabel(sort: LibrarySort): String =
    when (sort) {
        LibrarySort.RecentlyAdded -> "最近添加"
        LibrarySort.Name -> "名称"
        LibrarySort.Year -> "年份"
        LibrarySort.Rating -> "评分"
    }
