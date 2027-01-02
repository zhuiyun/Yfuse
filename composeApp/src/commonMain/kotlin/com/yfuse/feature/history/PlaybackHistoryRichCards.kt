package com.yfuse.feature.history

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yfuse.core.data.plexArtworkPath
import com.yfuse.core.designsystem.AppIcons
import com.yfuse.core.designsystem.AppShapes
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.Dimens
import com.yfuse.core.designsystem.HeroInk
import com.yfuse.core.designsystem.HeroTextShadow
import com.yfuse.core.designsystem.ItemAction
import com.yfuse.core.designsystem.LiftMenu
import com.yfuse.core.designsystem.LocalAccentColors
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.MediaSharedElementKey
import com.yfuse.core.designsystem.MinTouchTarget
import com.yfuse.core.designsystem.Motion
import com.yfuse.core.designsystem.decorationAllowed
import com.yfuse.core.designsystem.floatingLight
import com.yfuse.core.designsystem.floatingLightEnabled
import com.yfuse.core.designsystem.glass
import com.yfuse.core.designsystem.liftable
import com.yfuse.core.designsystem.lightPool
import com.yfuse.core.designsystem.pressable
import com.yfuse.core.designsystem.pressableTarget
import com.yfuse.core.designsystem.sharedMediaArtwork
import com.yfuse.core.designsystem.sharedMediaOnClick
import com.yfuse.core.model.MediaServerKind
import com.yfuse.core.network.EmbyImages
import com.yfuse.core.network.TmdbImages
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import com.yfuse.core.designsystem.ThemeIcon as Icon
import com.yfuse.core.designsystem.ThemeText as Text

internal enum class HistoryTimeBucket(
    val label: String,
) {
    Today("今天"),
    Yesterday("昨天"),
    ThisWeek("本周"),
    Earlier("更早"),
}

internal fun groupHistoryRowsByRecency(
    rows: List<PlaybackHistoryRow>,
    nowEpochMs: Long = System.currentTimeMillis(),
    zoneId: ZoneId = ZoneId.systemDefault(),
): List<Pair<HistoryTimeBucket, List<PlaybackHistoryRow>>> {
    if (rows.isEmpty()) return emptyList()
    val today = Instant.ofEpochMilli(nowEpochMs).atZone(zoneId).toLocalDate()
    val buckets = linkedMapOf<HistoryTimeBucket, MutableList<PlaybackHistoryRow>>()
    rows.forEach { row ->
        val watchedAt = row.watchedAt
        val bucket =
            if (watchedAt <= 0L) {
                HistoryTimeBucket.Earlier
            } else {
                val watchedDate = Instant.ofEpochMilli(watchedAt).atZone(zoneId).toLocalDate()
                val daysAgo = ChronoUnit.DAYS.between(watchedDate, today)
                when {
                    daysAgo <= 0L -> HistoryTimeBucket.Today
                    daysAgo == 1L -> HistoryTimeBucket.Yesterday
                    daysAgo < 7L -> HistoryTimeBucket.ThisWeek
                    else -> HistoryTimeBucket.Earlier
                }
            }
        buckets.getOrPut(bucket) { mutableListOf() }.add(row)
    }
    return buckets.entries.map { it.key to it.value }
}

internal fun historyWatchedTimeLabel(
    watchedAtEpochMs: Long,
    nowEpochMs: Long = System.currentTimeMillis(),
    zoneId: ZoneId = ZoneId.systemDefault(),
): String? {
    if (watchedAtEpochMs <= 0L) return null
    val deltaMs = (nowEpochMs - watchedAtEpochMs).coerceAtLeast(0L)
    val minutes = deltaMs / 60_000L
    if (minutes < 1L) return "刚刚"
    if (minutes < 60L) return "$minutes 分钟前"
    val nowZoned = Instant.ofEpochMilli(nowEpochMs).atZone(zoneId)
    val watchedZoned = Instant.ofEpochMilli(watchedAtEpochMs).atZone(zoneId)
    val daysAgo = ChronoUnit.DAYS.between(watchedZoned.toLocalDate(), nowZoned.toLocalDate())
    val hh = watchedZoned.hour.toString().padStart(2, '0')
    val mm = watchedZoned.minute.toString().padStart(2, '0')
    return when {
        daysAgo <= 0L -> "今天 $hh:$mm"
        daysAgo == 1L -> "昨天 $hh:$mm"
        watchedZoned.year == nowZoned.year -> "${watchedZoned.monthValue}月${watchedZoned.dayOfMonth}日"
        else -> "${watchedZoned.year}/${watchedZoned.monthValue}/${watchedZoned.dayOfMonth}"
    }
}

internal fun historyProgressText(row: PlaybackHistoryRow): String {
    if (row.entry.completed) return "已看完"
    if (row.pause != null && row.durationMs <= 0L) return "已看 ${row.pause.percent.toInt()}%"
    val position = historyPositionLabel(row.resumeMs)
    return if (row.durationMs > 0) "$position / ${historyPositionLabel(row.durationMs)}" else position
}

internal fun historySubtitle(row: PlaybackHistoryRow): String =
    listOfNotNull(
        row.episodeLabel,
        row.server?.serverName?.takeIf(String::isNotBlank) ?: "来源需重新连接".takeIf { row.entry.media.serverId != null },
    ).joinToString(" · ")

/** Draw fractional pixels at the actual position. A separate marker makes sub-pixel progress visible. */
@Composable
private fun HistoryProgressTrack(
    row: PlaybackHistoryRow,
    track: Color,
    fill: Color,
) {
    val progress = historyProgress(row)
    val lit = floatingLightEnabled()
    Canvas(
        Modifier.fillMaxWidth().height(6.dp).semantics {
            progressBarRangeInfo = ProgressBarRangeInfo(row.progress, 0f..1f)
        },
    ) {
        val height = 4.dp.toPx()
        val y = (size.height - height) / 2
        val width = size.width * progress
        val corner = CornerRadius(height / 2)
        drawRoundRect(track, Offset(0f, y), Size(size.width, height), corner)
        if (width > 0f) {
            drawRoundRect(fill, Offset(0f, y), Size(width, height), corner)
            if (lit && progress < 1f) lightPool(fill, Offset(width, center.y), height * 2f, 0.45f)
            if (width < height) drawCircle(fill, size.height / 2, Offset(width, size.height / 2))
        }
    }
}

@Composable
private fun HistoryPlayButton(
    row: PlaybackHistoryRow,
    featured: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalAccentColors.current
    val (action, label) =
        when {
            row.entry.completed -> "重新播放" to "重播"
            row.inProgress -> "继续播放" to "续播"
            else -> "播放" to "播放"
        }
    val background = if (featured) colors.accent else HeroInk.copy(alpha = 0.88f)
    val ink = if (featured) colors.onAccent else Color.White
    Box(
        modifier.heightIn(min = MinTouchTarget).pressableTarget(
            shape = AppShapes.pill,
            label = "$action${row.title}",
            onClick = onClick,
        ),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier
                .clip(AppShapes.pill)
                .background(background)
                .floatingLight(AppShapes.pill, featured, Color.White, 0.18f)
                .border(Dimens.hairline, Color.White.copy(alpha = 0.24f), AppShapes.pill)
                .padding(horizontal = 11.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                if (row.entry.completed) AppIcons.Refresh else AppIcons.Play,
                null,
                tint = ink,
                modifier = Modifier.size(16.dp),
            )
            Text(label, style = AppTypography.caption.strong, color = ink, maxLines = 1)
        }
    }
}

@Composable
internal fun PlaybackHistoryRichRowCard(
    row: PlaybackHistoryRow,
    posterState: PlaybackHistoryPosterState,
    sharedKey: MediaSharedElementKey?,
    editMode: Boolean = false,
    selected: Boolean = false,
    featured: Boolean = false,
    onContinue: (() -> Unit)?,
    onDelete: (() -> Unit)? = null,
    onOpen: () -> Unit,
) {
    val palette = LocalPalette.current
    val accent = LocalAccentColors.current.accent
    val entry = row.entry
    val urls = remember(row) { playbackHistoryPosterUrls(row) }
    val posterShape = AppShapes.thumb
    val cardBorder = palette.text.copy(alpha = if (palette.isDark) 0.12f else 0.08f)
    val progressFillColor = if (entry.completed) palette.success else accent
    val trackColor = palette.text.copy(alpha = if (palette.isDark) 0.14f else 0.09f)
    val watchedLabel = remember(row.watchedAt) { historyWatchedTimeLabel(row.watchedAt) }
    val rowMenu =
        if (!editMode && onDelete != null) {
            {
                LiftMenu(
                    title = row.title,
                    meta = row.episodeLabel ?: row.server?.serverName,
                    onOpen = onOpen,
                    sections =
                        listOf(
                            listOfNotNull(
                                onContinue?.let {
                                    ItemAction(
                                        label = if (entry.completed) "重新播放" else "继续播放",
                                        icon = AppIcons.Play,
                                        leavesPage = true,
                                        onSelect = it,
                                    )
                                },
                                ItemAction(label = "查看详情", icon = AppIcons.ChevronRight, onSelect = onOpen),
                            ),
                            listOf(
                                ItemAction(label = "删除播放记录", icon = AppIcons.Remove, onSelect = onDelete),
                            ),
                        ),
                ).withArtwork(urls.filterNotNull())
            }
        } else {
            null
        }

    Box(
        Modifier
            .padding(horizontal = Dimens.pageHorizontal)
            .fillMaxWidth()
            .heightIn(min = 110.dp)
            .glass(
                AppShapes.card,
                palette.card,
                if (selected) {
                    accent
                } else if (featured) {
                    accent.copy(alpha = 0.36f)
                } else {
                    cardBorder
                },
            ).then(
                if (rowMenu != null) {
                    Modifier.liftable(menu = rowMenu, onOpen = onOpen)
                } else {
                    Modifier
                },
            ).pressable(
                onClickLabel =
                    when {
                        selected -> "取消选择${row.title}"
                        editMode -> "选择${row.title}"
                        else -> "查看${row.title}的详情"
                    },
                focusShape = AppShapes.card,
                onClick = if (editMode) onOpen else sharedMediaOnClick(sharedKey, posterShape, onOpen),
            ),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 12.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(width = 64.dp, height = 94.dp)
                    .sharedMediaArtwork(sharedKey, posterShape, urls)
                    .clip(posterShape)
                    .background(palette.card3)
                    .border(0.5.dp, palette.text.copy(alpha = if (palette.isDark) 0.14f else 0.08f), posterShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(AppIcons.Play, null, tint = palette.sub2, modifier = Modifier.size(20.dp))
                PlaybackHistoryPoster(urls, posterState)
            }
            Column(
                Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Text(
                    row.title,
                    style = AppTypography.body.strong,
                    color = palette.text,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val subtitle = historySubtitle(row)
                if (subtitle.isNotEmpty()) {
                    Text(
                        subtitle,
                        style = AppTypography.caption.regular,
                        color = palette.sub,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                HistoryProgressTrack(row, trackColor, progressFillColor)
                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        historyProgressText(row),
                        style = AppTypography.caption.medium,
                        color = if (entry.completed) palette.success else palette.sub,
                    )
                    if (watchedLabel != null) {
                        Text(watchedLabel, style = AppTypography.caption.regular, color = palette.sub2)
                    }
                }
            }
            if (selected) {
                Icon(AppIcons.Check, "已选", tint = accent, modifier = Modifier.size(28.dp))
            } else if (editMode && onDelete != null) {
                Box(
                    Modifier
                        .pressableTarget(
                            shape = CircleShape,
                            onClickLabel = "删除${row.title}的播放记录",
                            onClick = onDelete,
                        ).size(36.dp)
                        .clip(CircleShape)
                        .background(palette.error.copy(alpha = if (palette.isDark) 0.24f else 0.14f))
                        .border(Dimens.hairline, palette.error.copy(alpha = 0.35f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(AppIcons.Close, null, tint = palette.error, modifier = Modifier.size(15.dp))
                }
            } else if (onContinue != null) {
                HistoryPlayButton(row, featured, onContinue)
            }
        }
    }
}

/** A cropped portrait placeholder would zoom back out as soon as the library backdrop arrives. */
internal fun playbackHistoryWideUrls(row: PlaybackHistoryRow): List<String?> {
    val server = row.server
    val detail = row.metadata?.series ?: row.metadata?.item
    val backdrop =
        if (server != null &&
            detail != null &&
            (server.kind != MediaServerKind.Plex || detail.backdropTag.plexArtworkPath() != null)
        ) {
            EmbyImages.backdrop(server.baseUrl, detail, 640, server.accessToken)
        } else {
            null
        }
    val catalog = TmdbImages.backdrop(row.artwork?.backdropPath, "w780")
    val backdrops = listOfNotNull(backdrop, catalog)
    // On failure or without a server item there is no reason to delay the poster fallback.
    val itemId = row.entry.media.serverItemId
    if (server != null && !itemId.isNullOrBlank() && detail == null && !row.metadataLoaded) return backdrops
    return backdrops + playbackHistoryPosterUrls(row)
}

/** Keep the action above the text block even on a two-column phone grid. */
@Composable
internal fun PlaybackHistoryGridTile(
    row: PlaybackHistoryRow,
    posterState: PlaybackHistoryPosterState,
    sharedKey: MediaSharedElementKey?,
    editMode: Boolean = false,
    selected: Boolean = false,
    featured: Boolean = false,
    onContinue: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    wide: Boolean = false,
) {
    val palette = LocalPalette.current
    val accent = LocalAccentColors.current.accent
    val entry = row.entry
    val urls = remember(row, wide) { if (wide) playbackHistoryWideUrls(row) else playbackHistoryPosterUrls(row) }
    val shape = AppShapes.card
    val cardBorder = palette.text.copy(alpha = if (palette.isDark) 0.14f else 0.08f)
    val tileMenu =
        if (!editMode && onDelete != null) {
            {
                LiftMenu(
                    title = row.title,
                    meta = row.episodeLabel ?: row.server?.serverName,
                    onOpen = onOpen,
                    sections =
                        listOf(
                            listOf(ItemAction(label = "查看详情", icon = AppIcons.ChevronRight, onSelect = onOpen)),
                            listOf(ItemAction(label = "删除播放记录", icon = AppIcons.Remove, onSelect = onDelete)),
                        ),
                ).withArtwork(urls.filterNotNull())
            }
        } else {
            null
        }
    Box(
        modifier
            .fillMaxWidth()
            .heightIn(min = 58.dp + 84.dp * LocalDensity.current.fontScale)
            .clip(shape)
            .background(palette.card3)
            .border(if (selected) 3.dp else Dimens.hairline, if (selected || featured) accent else cardBorder, shape)
            .then(
                if (tileMenu != null) {
                    Modifier.liftable(menu = tileMenu, onOpen = onOpen)
                } else {
                    Modifier
                },
            ).pressable(
                onClickLabel =
                    when {
                        selected -> "取消选择${row.title}"
                        editMode -> "选择${row.title}"
                        else -> "查看${row.title}的详情"
                    },
                focusShape = shape,
                onClick = if (editMode) onOpen else sharedMediaOnClick(sharedKey, shape, onOpen),
            ),
    ) {
        Box(
            Modifier
                .matchParentSize()
                .sharedMediaArtwork(sharedKey, shape, urls),
        ) {
            PlaybackHistoryPoster(urls, posterState)
        }
        Box(
            Modifier
                .matchParentSize()
                .background(
                    Brush.verticalGradient(
                        0f to Color.Transparent,
                        0.28f to Color.Transparent,
                        0.58f to HeroInk.copy(alpha = 0.56f),
                        0.82f to HeroInk.copy(alpha = 0.86f),
                        1f to HeroInk.copy(alpha = 0.94f),
                    ),
                ),
        )
        Column(
            Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .padding(start = 10.dp, end = 10.dp, top = 56.dp, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                row.title,
                style = AppTypography.body.strong.copy(shadow = HeroTextShadow),
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            row.episodeLabel?.let {
                Text(
                    it,
                    style = AppTypography.caption.medium.copy(shadow = HeroTextShadow),
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                historyProgressText(row),
                style = AppTypography.caption.medium.copy(shadow = HeroTextShadow),
                color = Color.White,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            HistoryProgressTrack(row, Color.White.copy(alpha = 0.35f), if (entry.completed) palette.success else accent)
        }
        if (!editMode && onContinue != null) {
            HistoryPlayButton(
                row,
                featured,
                onContinue,
                Modifier.align(Alignment.TopEnd).padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
        if (selected) {
            Icon(
                AppIcons.Check,
                "已选",
                Modifier
                    .align(
                        Alignment.TopEnd,
                    ).padding(8.dp)
                    .background(accent, CircleShape)
                    .padding(5.dp)
                    .size(18.dp),
                tint = Color.White,
            )
        } else if (editMode && onDelete != null) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .pressableTarget(
                        shape = CircleShape,
                        onClickLabel = "删除${row.title}的播放记录",
                        onClick = onDelete,
                    ).size(28.dp)
                    .clip(CircleShape)
                    .background(HeroInk.copy(alpha = 0.72f))
                    .border(Dimens.hairline, Color.White.copy(alpha = 0.25f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(AppIcons.Close, null, tint = Color.White, modifier = Modifier.size(13.dp))
            }
        }
    }
}

@Composable
internal fun historyProgress(row: PlaybackHistoryRow): Float {
    val target = if (row.entry.completed) 1f else row.progress.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
    return androidx.compose.runtime.key(row.entry.identity) {
        animateFloatAsState(
            targetValue = target,
            animationSpec = Motion.settle(!decorationAllowed()),
            label = "historyPosition",
        ).value.coerceIn(0f, 1f)
    }
}
