package com.yfuse.feature.detail

import com.yfuse.core.designsystem.AppIcons
import com.yfuse.core.designsystem.ItemAction
import com.yfuse.core.designsystem.LiftMenu
import com.yfuse.core.model.MediaDetail
import com.yfuse.core.network.EmbyImages
import com.yfuse.core.util.PosterShareCard
import com.yfuse.feature.library.favoriteLiftAction
import com.yfuse.feature.library.playedLiftAction
import com.yfuse.feature.library.shareLiftAction

/**
 * What a finger held on 详情's 更多 can slide to: the actions people reach for without reading
 * the sheet, and 全部操作 for the rest. A tap still opens the whole 更多操作 sheet, and so does
 * letting go back on the button.
 *
 * @param onWatchTogether null when a room cannot be started from here.
 * @param seasonDownload the listed season by name, `第 2 季（10 集）` (see [listedSeasonLabel]), which
 *   [onDownloadSeason] opens the 下载 sheet on; null where there is no season to take whole.
 */
internal fun detailMoreLiftMenu(
    title: String,
    played: Boolean,
    favoriteAvailable: Boolean,
    favorite: Boolean,
    watchLater: Boolean,
    onTogglePlayed: () -> Unit,
    onToggleFavorite: () -> Unit,
    onToggleWatchLater: () -> Unit,
    onDownload: () -> Unit,
    onWatchTogether: (() -> Unit)?,
    onAllActions: () -> Unit,
    onShare: (() -> Unit)? = null,
    seasonDownload: String? = null,
    onDownloadSeason: () -> Unit = {},
    serverActions: Boolean = true,
    downloadAvailable: Boolean = true,
): LiftMenu =
    LiftMenu(
        title = title,
        onOpen = onAllActions,
        anchored = true,
        sections =
            listOf(
                if (serverActions) listOf(playedLiftAction(played) { onTogglePlayed() }) else emptyList(),
                if (serverActions) {
                    listOfNotNull(
                        if (favoriteAvailable) favoriteLiftAction(favorite) { onToggleFavorite() } else null,
                        ItemAction(
                            label = if (watchLater) "移出稍后看" else "稍后看",
                            icon = if (watchLater) AppIcons.BookmarkFilled else AppIcons.Bookmark,
                            onSelect = onToggleWatchLater,
                        ),
                    )
                } else {
                    emptyList()
                },
                listOfNotNull(
                    if (downloadAvailable) {
                        ItemAction(
                            label = "下载…",
                            icon = AppIcons.Download,
                            onSelect = onDownload,
                        )
                    } else {
                        null
                    },
                    seasonDownload?.takeIf { downloadAvailable }?.let {
                        ItemAction(label = "下载$it…", icon = AppIcons.Download, onSelect = onDownloadSeason)
                    },
                    onWatchTogether?.let {
                        ItemAction(label = "一起看…", icon = AppIcons.Chat, onSelect = it)
                    },
                    onShare?.let(::shareLiftAction),
                ),
                listOf(ItemAction(label = "全部操作…", icon = AppIcons.More, onSelect = onAllActions)),
            ).filter { it.isNotEmpty() },
    )

/** [posterShareCard] with the poster this page already shows. */
internal fun MediaDetail.shareCardAt(
    baseUrl: String,
    accessToken: String,
): PosterShareCard = posterShareCard(EmbyImages.poster(baseUrl, this, accessToken = accessToken))

/** 详情's title as a share card; the poster is read on this device only, to paint it. */
internal fun MediaDetail.posterShareCard(posterUrl: String?): PosterShareCard =
    PosterShareCard(
        title = title,
        year = year,
        rating = communityRating,
        posterUrl = posterUrl,
        tmdbId = providerIds.entries.firstOrNull { it.key.equals("Tmdb", ignoreCase = true) }?.value,
        mediaType = type,
        doubanId = providerIds.entries.firstOrNull { it.key.equals("Douban", ignoreCase = true) }?.value,
    )
