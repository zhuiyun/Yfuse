package com.yfuse.feature.detail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.yfuse.core.data.CalendarReminderMode
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.ConfirmDialog
import com.yfuse.core.designsystem.GlassDialog
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.OrbProgress
import com.yfuse.core.designsystem.OverlayActionRow
import com.yfuse.core.designsystem.OverlayButtonRow
import com.yfuse.core.designsystem.OverlayHeader
import com.yfuse.core.designsystem.OverlayOptionRow
import com.yfuse.core.designsystem.OverlayOptionSpacing
import com.yfuse.core.designsystem.motionItems
import com.yfuse.core.designsystem.overlayAction
import com.yfuse.core.model.Episode
import com.yfuse.core.model.MediaContainer
import com.yfuse.core.model.MediaContainerKind
import com.yfuse.core.model.MediaDetail
import com.yfuse.core.model.MediaServerKind
import com.yfuse.core.model.Season
import com.yfuse.core.offline.OfflineBatchMode
import com.yfuse.core.offline.OfflineDownloadQuality
import com.yfuse.core.offline.OfflineDownloadSelection
import com.yfuse.core.offline.estimateOfflineDownloadBytes
import com.yfuse.core.offline.offlineSeasonLabel
import com.yfuse.feature.profile.formatDownloadBytes
import com.yfuse.core.designsystem.ThemeText as Text

internal fun nextReminderMode(mode: CalendarReminderMode): CalendarReminderMode =
    when (mode) {
        CalendarReminderMode.Off -> CalendarReminderMode.BeforeAndAtBroadcast
        CalendarReminderMode.BeforeAndAtBroadcast -> CalendarReminderMode.AtBroadcast
        CalendarReminderMode.AtBroadcast -> CalendarReminderMode.WhenAvailable
        CalendarReminderMode.WhenAvailable -> CalendarReminderMode.Off
    }

@Composable
internal fun OfflineDownloadDialog(
    detail: MediaDetail,
    episodes: List<Episode>,
    selectedVersionId: String?,
    allowedQualities: List<OfflineDownloadQuality> = OfflineDownloadQuality.entries,
    /** [episodes]' season by name — see [listedSeasonLabel]; null keeps the generic 整季. */
    seasonLabel: String? = null,
    /** The range it opens on: 下载第 2 季（10 集）… in 更多 opens it on the season. */
    initialBatchMode: OfflineBatchMode = OfflineBatchMode.Current,
    onConfirm: (OfflineDownloadSelection) -> Unit,
    onDismiss: () -> Unit,
) {
    val versions = detail.versions
    val episode = detail.seriesId != null
    val batchModes = offlineBatchModes(episode, episodes.size)
    var versionId by remember(detail.id, selectedVersionId) {
        mutableStateOf(selectedVersionId ?: versions.firstOrNull()?.id)
    }
    var quality by remember(detail.id) { mutableStateOf(OfflineDownloadQuality.Original) }
    var subtitleIndex by remember(detail.id) { mutableStateOf<Int?>(null) }
    var batchMode by remember(detail.id) {
        mutableStateOf(initialBatchMode.takeIf { it in batchModes } ?: OfflineBatchMode.Current)
    }
    var autoDownloadNewEpisodes by remember(detail.id) { mutableStateOf(false) }
    val selectedVersion = versions.firstOrNull { it.id == versionId } ?: versions.firstOrNull()
    val selectedSubtitle = selectedVersion?.subtitleTracks?.firstOrNull { it.index == subtitleIndex }
    val batchCount =
        when (batchMode) {
            OfflineBatchMode.Current -> 1
            OfflineBatchMode.Season -> episodes.size.coerceAtLeast(1)
            OfflineBatchMode.Unwatched -> episodes.count { !it.played }
        }
    val selection =
        OfflineDownloadSelection(
            batchMode = batchMode,
            mediaSourceId = selectedVersion?.id,
            quality = quality,
            subtitleStreamIndex = selectedSubtitle?.index,
            subtitleCodec = selectedSubtitle?.codec,
            subtitleLanguage = selectedSubtitle?.language,
            subtitleDefault = selectedSubtitle?.default == true,
            subtitleForced = selectedSubtitle?.forced == true,
            autoDownloadNewEpisodes = autoDownloadNewEpisodes,
        )
    val totalEstimate =
        estimateOfflineDownloadBytes(
            currentItemId = detail.id,
            currentTitle = detail.title,
            currentRuntimeMinutes = detail.runtimeMinutes,
            currentVersions = detail.versions,
            seasonEpisodes = episodes,
            selection = selection,
        )

    GlassDialog(onDismiss = onDismiss) {
        val palette = LocalPalette.current
        OverlayHeader(
            title = "智能离线",
            subtitle =
                buildString {
                    append("下载前确认版本、画质和字幕")
                    append(" · ")
                    append(totalEstimate?.let { "预计 ${formatDownloadBytes(it)}" } ?: "空间待服务器确认")
                },
            onClose = onDismiss,
        )

        Text("范围", style = AppTypography.caption.strong, color = palette.sub2)
        // Rows rather than the chips 画质 uses: 第 12 季（24 集） does not fit a chip's width.
        batchModes.forEach { mode ->
            OverlayOptionRow(
                label = offlineBatchModeLabel(mode, episode, seasonLabel),
                selected = mode == batchMode,
                onClick = { batchMode = mode },
            )
        }

        if (versions.size > 1) {
            Text("版本", style = AppTypography.caption.strong, color = palette.sub2)
            versions.forEach { version ->
                OverlayOptionRow(
                    label =
                        listOfNotNull(version.name, version.summary.takeIf(String::isNotBlank))
                            .joinToString(" · "),
                    selected = version.id == selectedVersion?.id,
                    onClick = {
                        versionId = version.id
                        subtitleIndex = null
                    },
                )
            }
        }

        Text("画质", style = AppTypography.caption.strong, color = palette.sub2)
        OfflineChoiceRow(allowedQualities, quality, { it.label }) { quality = it }
        if (allowedQualities.size == 1) {
            Text(
                "Plex 原画可直接离线；转码画质需要服务器端 Downloads 转换任务，当前不会伪装成普通文件下载。",
                style = AppTypography.caption.regular,
                color = palette.sub2,
            )
        }

        selectedVersion?.subtitleTracks?.takeIf { it.isNotEmpty() }?.let { tracks ->
            Text("字幕", style = AppTypography.caption.strong, color = palette.sub2)
            OverlayOptionRow(
                label = "不下载字幕",
                selected = subtitleIndex == null,
                onClick = { subtitleIndex = null },
            )
            tracks.forEach { track ->
                val index = track.index ?: return@forEach
                OverlayOptionRow(
                    label = track.label,
                    selected = index == subtitleIndex,
                    onClick = { subtitleIndex = index },
                )
            }
        }

        if (detail.seriesId != null) {
            Text("追更", style = AppTypography.caption.strong, color = palette.sub2)
            OverlayOptionRow(
                label = "自动下载后续新集",
                selected = autoDownloadNewEpisodes,
                onClick = { autoDownloadNewEpisodes = !autoDownloadNewEpisodes },
            )
        }

        Text(
            when (batchMode) {
                OfflineBatchMode.Current -> "将加入 1 个下载任务"
                OfflineBatchMode.Season -> "将加入 $batchCount 集；每集自动选择对应媒体源"
                OfflineBatchMode.Unwatched ->
                    if (batchCount == 0) {
                        "本季已全部看完，没有可下载的未看剧集"
                    } else {
                        "将加入 $batchCount 集，已看剧集会跳过"
                    }
            },
            style = AppTypography.caption.regular,
            color = palette.sub2,
            modifier = Modifier.padding(top = 8.dp),
        )
        OverlayButtonRow(
            dismissLabel = "取消",
            confirmLabel = "加入下载",
            onDismiss = onDismiss,
            // The owner closes this and starts the download in one step; the panel leaves first.
            onConfirm = overlayAction { onConfirm(selection) },
            confirmEnabled =
                (versions.isEmpty() || selectedVersion != null) &&
                    !(batchMode == OfflineBatchMode.Unwatched && batchCount == 0),
        )
    }
}

/**
 * The 下载 sheet for what 播放 opens, on [range]: it queues through [DetailComponent.download] and
 * says what was queued. Nothing is drawn until that target has resolved.
 */
@Composable
internal fun DetailDownloadSheet(
    component: DetailComponent,
    state: DetailState,
    range: OfflineBatchMode,
    onClose: () -> Unit,
) {
    val target = state.playTarget
    if (target == null || state.selectionLoading || state.playServer == null || target.versions.isEmpty()) {
        val waiting = state.loading || state.selectionLoading || state.sourcesLoading || state.episodesLoading
        GlassDialog(onDismiss = onClose) {
            OverlayHeader(
                title = if (range == OfflineBatchMode.Season) "下载本季" else "下载选项",
                onClose = onClose,
            )
            Text(
                if (waiting) "正在确认版本和文件，准备好后可选择画质与字幕" else "当前没有可下载的文件，请返回详情切换版本或片源。",
                color = LocalPalette.current.sub,
            )
            com.yfuse.core.designsystem
                .OverlayButton(if (waiting) "取消" else "返回详情", onClose, Modifier.fillMaxWidth())
        }
        return
    }
    var batchResult by remember(target.id) { mutableStateOf<OfflineEnqueueResult?>(null) }
    batchResult?.let { result ->
        GlassDialog(onDismiss = onClose, scrollable = false) {
            LazyColumn(
                Modifier.fillMaxWidth().weight(1f, fill = false),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item { OverlayHeader("逐项下载结果", subtitle = offlineEnqueueMessage(result, target.seriesId != null)) }
                motionItems(result.entries, key = { it.itemId }) { entry ->
                    androidx.compose.foundation.layout.Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                        Text(entry.title, style = AppTypography.body.strong)
                        Text(entry.message, style = AppTypography.caption.medium, color = LocalPalette.current.sub2)
                    }
                }
                item {
                    com.yfuse.core.designsystem
                        .OverlayButton("完成", onClose, Modifier.fillMaxWidth())
                }
            }
        }
        return
    }
    OfflineDownloadDialog(
        detail = target,
        episodes = state.episodesForDownload,
        selectedVersionId = state.selectedVersionId,
        allowedQualities =
            if (state.playServer?.kind == MediaServerKind.Plex) {
                listOf(OfflineDownloadQuality.Original)
            } else {
                OfflineDownloadQuality.entries
            },
        seasonLabel = listedSeasonLabel(state.episodes, state.seasons),
        initialBatchMode = range,
        onConfirm = { selection ->
            component.download(selection)?.let { result ->
                val message = offlineEnqueueMessage(result, episode = target.seriesId != null)
                component.store.accept(DetailIntent.ShowMessage(message))
                if (result.entries.size > 1 || result.skipped > 0) batchResult = result else onClose()
            } ?: onClose()
        },
        onDismiss = onClose,
    )
}

/**
 * 整部剧标记为已看 / 未看 — every episode's history and resume point in one tap, so it is asked
 * first, whether it came from the key under 播放 or from 更多.
 */
@Composable
internal fun SeriesPlayedConfirmDialog(
    detail: MediaDetail,
    seasonCount: Int,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val markPlayed = !detail.played
    ConfirmDialog(
        title = if (markPlayed) "整部剧标记为已看？" else "整部剧标记为未看？",
        message = seriesProgressConfirmMessage(detail.title, seasonCount, markPlayed),
        confirmLabel = if (markPlayed) "标记已看" else "标记未看",
        destructive = true,
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}

/** Only an episode has a season to widen to; a film is offered 本片 and nothing else. */
internal fun offlineBatchModes(
    episode: Boolean,
    seasonEpisodes: Int,
): List<OfflineBatchMode> =
    if (episode && seasonEpisodes > 0) {
        OfflineBatchMode.entries
    } else {
        listOf(OfflineBatchMode.Current)
    }

internal fun offlineBatchModeLabel(
    mode: OfflineBatchMode,
    episode: Boolean,
    /** What 整季 takes, by name; see [listedSeasonLabel]. */
    seasonLabel: String? = null,
): String =
    when {
        mode == OfflineBatchMode.Season -> seasonLabel ?: mode.label
        mode != OfflineBatchMode.Current -> mode.label
        episode -> "本集"
        else -> "本片"
    }

/**
 * The season a whole-season download takes, named from the episodes it would take — while a newly
 * picked season loads, the list is still the last one's — with the server's name for that season to
 * fall back on. Null when nothing is listed, and so there is no season to take.
 */
internal fun listedSeasonLabel(
    episodes: List<Episode>,
    seasons: List<Season>,
): String? {
    val first = episodes.firstOrNull() ?: return null
    val season = seasons.firstOrNull { it.id == first.seasonId }
    return offlineSeasonLabel(
        seasonNumber = first.seasonNumber ?: season?.indexNumber,
        episodeCount = episodes.size,
        seasonName = season?.name,
    )
}

/** What one 加入下载 queued. [skipped] episodes had no file resembling the chosen version. */
data class OfflineEnqueueResult(
    val queued: Int,
    val skipped: Int,
    /** 仅 Wi-Fi 下载 is on and this device is not on Wi-Fi, so nothing starts yet. */
    val waitingForWifi: Boolean,
    /** Already downloaded as the chosen version: kept as they are, not counted in [queued]. */
    val alreadyDownloaded: Int = 0,
    val entries: List<OfflineEnqueueEntry> = emptyList(),
)

data class OfflineEnqueueEntry(
    val itemId: String,
    val title: String,
    val message: String,
)

/**
 * What 加入下载 says it did. The dialog closing used to be the only answer, so a download waiting
 * for Wi-Fi looked like a tap that had not landed, and people tapped again.
 */
internal fun offlineEnqueueMessage(
    result: OfflineEnqueueResult,
    episode: Boolean,
): String {
    if (result.queued == 0) {
        return when {
            result.alreadyDownloaded > 1 -> "所选的 ${result.alreadyDownloaded} 集都已下载"
            result.alreadyDownloaded == 1 -> "已经下载过了"
            else -> "没有加入下载：其他集里没有与所选版本相符的文件"
        }
    }
    return buildString {
        append(if (episode) "已加入 ${result.queued} 集下载" else "已加入下载")
        if (result.alreadyDownloaded > 0) append("，${result.alreadyDownloaded} 集已下载过")
        if (result.skipped > 0) append("，${result.skipped} 集没有相符的版本，已跳过")
        if (result.waitingForWifi) append(" · 连上 Wi-Fi 后开始")
    }
}

@Composable
private fun <T> OfflineChoiceRow(
    values: List<T>,
    selected: T,
    label: (T) -> String,
    onSelect: (T) -> Unit,
) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        motionItems(values) { value ->
            com.yfuse.core.designsystem.YfChip(
                label = label(value),
                selected = value == selected,
                onClick = { onSelect(value) },
            )
        }
    }
}

@Composable
internal fun OrganizationContainerDialog(
    containers: List<MediaContainer>,
    loading: Boolean,
    error: String?,
    addingIds: Set<String>,
    addedIds: Set<String>,
    onRetry: () -> Unit,
    onAdd: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    GlassDialog(onDismiss = onDismiss, scrollable = false) {
        val palette = LocalPalette.current
        OverlayHeader(
            title = "加入合集或播放列表",
            subtitle = "保存到当前服务器已有的合集或播放列表",
            onClose = onDismiss,
        )
        when {
            loading && containers.isEmpty() ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OrbProgress(size = 22.dp)
                    Text("正在读取服务器容器…", style = AppTypography.body.regular, color = palette.sub)
                }

            error != null && containers.isEmpty() -> {
                Text(
                    text = error,
                    style = AppTypography.body.regular,
                    color = palette.error,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                )
                OverlayActionRow(label = "重试", onClick = onRetry)
            }

            containers.isEmpty() ->
                Text(
                    text = "此服务器没有可用的合集或播放列表。Yfuse 不会偷偷创建替代片单。",
                    style = AppTypography.body.regular,
                    color = palette.sub,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 16.dp),
                )

            else -> {
                if (error != null) {
                    Text(
                        text = error,
                        style = AppTypography.caption.medium,
                        color = palette.error,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                    )
                }
                LazyColumn(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false),
                    verticalArrangement = Arrangement.spacedBy(OverlayOptionSpacing),
                ) {
                    motionItems(
                        items = containers,
                        key = { "${it.serverId}-${it.kind}-${it.id}" },
                    ) { container ->
                        val added = container.id in addedIds
                        val adding = container.id in addingIds
                        val editable = container.editable
                        val kind =
                            if (container.kind == MediaContainerKind.BoxSet) {
                                "合集"
                            } else {
                                "播放列表"
                            }
                        OverlayOptionRow(
                            label =
                                buildString {
                                    append(kind)
                                    append(" · ")
                                    append(container.title)
                                    if (adding) append(" · 正在加入…")
                                    if (!editable) append(" · 智能规则，只读")
                                },
                            selected = added,
                            onClick = {
                                if (editable && !adding && !added) onAdd(container.id)
                            },
                        )
                    }
                }
            }
        }
    }
}
