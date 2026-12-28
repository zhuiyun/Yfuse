package com.yfuse.feature.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.AppIcons
import com.yfuse.core.designsystem.AppShapes
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.ErrorState
import com.yfuse.core.designsystem.GlassWeight
import com.yfuse.core.designsystem.LocalAccentColors
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.MinTouchTarget
import com.yfuse.core.designsystem.PageHint
import com.yfuse.core.designsystem.PageLoadingSkeleton
import com.yfuse.core.designsystem.Section
import com.yfuse.core.designsystem.SettingRow
import com.yfuse.core.designsystem.SettingsCard
import com.yfuse.core.designsystem.SettingsDivider
import com.yfuse.core.designsystem.StatusBarIconStyle
import com.yfuse.core.designsystem.ThemeIcon
import com.yfuse.core.designsystem.ThemeText
import com.yfuse.core.designsystem.glass
import com.yfuse.core.designsystem.motionItem
import com.yfuse.core.designsystem.pressable
import com.yfuse.feature.profile.SettingsPage

/** A secondary page for the content formerly merged above the library's categories. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WatchingCenterScreen(
    component: HomeComponent,
    onBack: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenDiscovery: () -> Unit,
) {
    val hub = rememberMergedLibraryShelves(component) ?: return
    val state = hub.state.value
    val smartShelves =
        com.yfuse.feature.search
            .pinnedLibraryShelves()
    val hasVisibleContent = hub.visibleShelves.any(hub::hasContent) || smartShelves.isNotEmpty()
    StatusBarIconStyle(darkIcons = !LocalPalette.current.isDark)
    Box(Modifier.fillMaxSize()) {
        PullToRefreshBox(
            isRefreshing = state.libraryRefreshing,
            onRefresh = {
                hub.accept(HomeIntent.Refresh)
                component.refreshCalendar(forceRefresh = true)
            },
        ) {
            SettingsPage(
                title = "观看中心",
                subtitle = "汇集各服务器的观看内容",
                onBack = onBack,
                state = component.listState,
            ) {
                val resumableShelves =
                    hub.visibleShelves.filter {
                        (it == MergedLibraryShelf.Resume || it == MergedLibraryShelf.NextUp) && hub.hasContent(it)
                    }
                val otherShelves =
                    hub.visibleShelves.filter {
                        it != MergedLibraryShelf.Resume && it != MergedLibraryShelf.NextUp && hub.hasContent(it)
                    }
                if (resumableShelves.isNotEmpty()) {
                    resumableShelves.forEach { shelf ->
                        motionItem(key = "watching:$shelf") {
                            CompositionLocalProvider(
                                LocalShelfPosterCopy provides component.openedShelfPoster,
                            ) { MergedLibraryRail(hub, shelf) }
                        }
                    }
                    motionItem(key = "watching-actions-compact") {
                        androidx.compose.foundation.layout.Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = com.yfuse.core.designsystem.Dimens.pageHorizontal),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            WatchingQuickEntry(
                                label = "播放记录",
                                icon = AppIcons.Bookmark,
                                onClick = onOpenHistory,
                                modifier = Modifier.weight(1f),
                            )
                            WatchingQuickEntry(
                                label = "追剧日历",
                                icon = AppIcons.WatchCalendar,
                                onClick = component.onOpenCalendar,
                                modifier = Modifier.weight(1f),
                            )
                            WatchingQuickEntry(
                                label = "发现",
                                icon = AppIcons.Search,
                                onClick = onOpenDiscovery,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                } else {
                    motionItem(key = "watching-actions") {
                        Section(title = "观看与探索") {
                            SettingsCard {
                                SettingRow(
                                    "播放记录",
                                    "海报 · 简介 · 季集 · 进度",
                                    embedded = true,
                                    icon = AppIcons.Bookmark,
                                    onClick = onOpenHistory,
                                )
                                SettingsDivider()
                                SettingRow(
                                    "追剧日历",
                                    "查看追更与播出安排",
                                    embedded = true,
                                    icon = AppIcons.WatchCalendar,
                                    onClick = component.onOpenCalendar,
                                )
                                SettingsDivider()
                                SettingRow(
                                    "发现",
                                    "推荐与热门内容",
                                    embedded = true,
                                    icon = AppIcons.Search,
                                    onClick = onOpenDiscovery,
                                )
                            }
                        }
                    }
                }
                motionItem(key = "watching-layout") { MergedLibraryEditAction(hub) }
                otherShelves.forEach { shelf ->
                    motionItem(key = "watching:$shelf") {
                        CompositionLocalProvider(
                            LocalShelfPosterCopy provides component.openedShelfPoster,
                        ) { MergedLibraryRail(hub, shelf) }
                    }
                }
                smartShelves.forEach { (rule, query) ->
                    motionItem(key = "watching-smart:${rule.name}") {
                        CompositionLocalProvider(LocalShelfPosterCopy provides component.openedShelfPoster) {
                            SmartPlaylistLibraryShelf(
                                rule = rule,
                                query = query,
                                onClick = hub::detail,
                                liftMenu = { hub.menu(it, MergedLibraryShelf.Recent) },
                            )
                        }
                    }
                }
                if (!hasVisibleContent) {
                    motionItem(key = "watching-empty") {
                        Column(
                            Modifier.fillMaxWidth().padding(vertical = 36.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(18.dp),
                        ) {
                            when {
                                state.libraryLoading -> PageLoadingSkeleton()
                                state.libraryError != null ->
                                    ErrorState(
                                        state.libraryError,
                                        onRetry = { hub.accept(HomeIntent.Refresh) },
                                    )
                                else ->
                                    PageHint(
                                        title = "暂无观看内容",
                                        text = "在媒体库选择影片，或前往发现探索。",
                                        icon = AppIcons.TabWatching,
                                    )
                            }
                        }
                    }
                }
            }
        }
        MergedLibraryOverlays(hub)
    }
}

@Composable
private fun WatchingQuickEntry(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalPalette.current
    androidx.compose.foundation.layout.Column(
        modifier
            .heightIn(min = MinTouchTarget)
            .pressable(
                pressedScale = 0.97f,
                focusShape = AppShapes.card,
                onClickLabel = label,
                onClick = onClick,
            ).glass(
                shape = AppShapes.card,
                fill = palette.card,
                weight = GlassWeight.Strong,
                border = palette.border,
            ).padding(horizontal = 6.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        ThemeIcon(
            icon,
            contentDescription = null,
            tint = LocalAccentColors.current.accent,
        )
        ThemeText(
            label,
            style = AppTypography.caption.strong,
            color = palette.text,
            maxLines = 2,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        )
    }
}
