package com.yfuse.feature.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.CaptionedPoster
import com.yfuse.core.designsystem.Dimens
import com.yfuse.core.designsystem.LiftMenu
import com.yfuse.core.designsystem.LocalRouteVisible
import com.yfuse.core.designsystem.MediaSharedElementKey
import com.yfuse.core.designsystem.SectionHeader
import com.yfuse.core.designsystem.SkeletonRail
import com.yfuse.core.designsystem.motionItems
import com.yfuse.core.model.MediaItem
import com.yfuse.core.network.EmbyImages
import com.yfuse.feature.history.HistoryDateHeader
import com.yfuse.feature.history.PlaybackHistoryGridTile
import com.yfuse.feature.history.PlaybackHistoryRow
import com.yfuse.feature.history.groupHistoryRowsByRecency
import com.yfuse.feature.history.playbackHistoryLoadWindow
import com.yfuse.feature.history.rememberHistoryArtwork
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * Loading skeleton: a title bar then three poster-and-caption placeholders, sized to the
 * rail it becomes ([PosterWidth]) so the content does not jump a few dp sideways once
 * the real rows arrive.
 */
@Composable
internal fun SkeletonRow() {
    SkeletonRail(
        modifier = Modifier.padding(horizontal = Dimens.pageHorizontal),
        posterWidth = PosterWidth,
    )
}

/** Shared poster tile with title/year below, reused by the library grid. */
@Composable
internal fun PosterCard(
    baseUrl: String,
    accessToken: String,
    serverId: String?,
    item: MediaItem,
    showProgress: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    /** The poster's 浮起菜单; see [com.yfuse.core.designsystem.liftable]. */
    liftMenu: (() -> LiftMenu)? = null,
) {
    CaptionedPoster(
        url = EmbyImages.poster(baseUrl, item, accessToken = accessToken),
        blurHash = item.posterBlurHash,
        liftMenu = liftMenu,
        title = item.title,
        rating = item.communityRating,
        year = item.year?.toString(),
        progress = if (showProgress) item.playedPercentage?.let { (it / 100.0).toFloat() } else null,
        played = item.played,
        unplayedCount = item.unplayedCount,
        onClick = onClick,
        sharedTransitionKey = MediaSharedElementKey(serverId, item.id),
        modifier = modifier.fillMaxWidth(),
    )
}

internal fun recentLibraryHistory(rows: List<PlaybackHistoryRow>): List<PlaybackHistoryRow> = rows.take(12)

@Composable
internal fun RecentHistoryShelf(
    component: LibraryHomeComponent,
    rows: List<PlaybackHistoryRow>,
) {
    val history = component.history
    val visible = LocalRouteVisible.current
    val grouped = groupHistoryRowsByRecency(rows)
    val states = grouped.map { (bucket, _) -> key(bucket) { rememberLazyListState() } }
    DisposableEffect(history) {
        onDispose { history.updateVisibleRows(emptyList()) }
    }
    LaunchedEffect(history, rows, visible, states) {
        if (visible) {
            snapshotFlow {
                states.flatMap { state -> state.layoutInfo.visibleItemsInfo.mapNotNull { it.key as? String } }
            }.distinctUntilChanged()
                .collect { history.updateVisibleRows(playbackHistoryLoadWindow(rows, it)) }
        } else {
            history.updateVisibleRows(emptyList())
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.space.sm)) {
        SectionHeader("观看记录", Modifier.padding(horizontal = Dimens.pageHorizontal), "全部", component.onOpenHistory)
        grouped.forEachIndexed { index, (bucket, entries) ->
            HistoryDateHeader(bucket, entries.size, first = index == 0)
            LazyRow(
                state = states[index],
                contentPadding = PaddingValues(horizontal = Dimens.pageHorizontal),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                motionItems(entries, key = { it.entry.identity }) { row ->
                    PlaybackHistoryGridTile(
                        row = rememberHistoryArtwork(history, row),
                        posterState = history.posterState(row),
                        sharedKey = null,
                        onContinue =
                            if (history.canContinue(row)) {
                                { if (!history.continuePlayback(row)) component.onOpenHistory() }
                            } else {
                                null
                            },
                        onOpen = { if (!history.open(row)) component.onOpenHistory() },
                        modifier = Modifier.width(212.dp),
                        wide = true,
                    )
                }
            }
        }
    }
}
