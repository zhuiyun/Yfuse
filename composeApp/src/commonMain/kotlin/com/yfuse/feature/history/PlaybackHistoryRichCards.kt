package com.yfuse.feature.history

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
import com.yfuse.core.designsystem.Motion
import com.yfuse.core.designsystem.decorationAllowed
import com.yfuse.core.designsystem.glass
import com.yfuse.core.designsystem.liftable
import com.yfuse.core.designsystem.liquidGlass
import com.yfuse.core.designsystem.pressable
import com.yfuse.core.designsystem.pressableTarget
import com.yfuse.core.designsystem.sharedMediaArtwork
import com.yfuse.core.designsystem.sharedMediaOnClick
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
        val watchedAt = row.entry.watchedAtEpochMs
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

/**
 * High-readability horizontal playback history card.
 *
 * Uses a clean composited surface with a restrained atmospheric backdrop hint on the far right,
 * keeping title, metadata, progress bar, and time readout sharp in both light and dark themes.
 */
@Composable
internal fun PlaybackHistoryRichRowCard(
    row: PlaybackHistoryRow,
    posterState: PlaybackHistoryPosterState,
    sharedKey: MediaSharedElementKey?,
    editMode: Boolean = false,
    onContinue: (() -> Unit)?,
    onDelete: (() -> Unit)? = null,
    onOpen: () -> Unit,
) {
    val palette = LocalPalette.current
    val accent = LocalAccentColors.current.accent
    val entry = row.entry
    val urls = remember(row) { playbackHistoryPosterUrls(row) }
    val posterShape = AppShapes.thumb
    val cardSurface = palette.card.compositeOver(palette.background)
    val cardBorder = palette.text.copy(alpha = if (palette.isDark) 0.12f else 0.08f)
    val progressFraction = historyProgress(row)
    val progressFillColor = if (entry.completed) palette.success else accent
    val trackColor = palette.text.copy(alpha = if (palette.isDark) 0.14f else 0.09f)
    val watchedLabel = remember(entry.watchedAtEpochMs) { historyWatchedTimeLabel(entry.watchedAtEpochMs) }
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
            .glass(AppShapes.card, palette.card, cardBorder)
            .then(
                if (rowMenu != null) {
                    Modifier.liftable(menu = rowMenu, onOpen = onOpen)
                } else {
                    Modifier
                },
            ).pressable(
                onClickLabel = "查看${row.title}的详情",
                focusShape = AppShapes.card,
                onClick = sharedMediaOnClick(sharedKey, posterShape, onOpen),
            ),
    ) {
        // Seamless alpha-masked poster echo on the right edge — avoids any hard seam over translucent glass.
        Box(
            Modifier
                .fillMaxWidth(0.46f)
                .height(110.dp)
                .align(Alignment.CenterEnd)
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithContent {
                    drawContent()
                    drawRect(
                        brush =
                            Brush.horizontalGradient(
                                0f to Color.Transparent,
                                0.36f to Color.Black.copy(alpha = if (palette.isDark) 0.12f else 0.06f),
                                1f to Color.Black.copy(alpha = if (palette.isDark) 0.34f else 0.18f),
                            ),
                        blendMode = BlendMode.DstIn,
                    )
                },
        ) {
            PlaybackHistoryPoster(urls, posterState)
        }
        Row(
            Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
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
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val subtitle =
                    listOfNotNull(
                        row.server?.serverName,
                        row.episodeLabel,
                        entry.media.year?.toString(),
                    ).joinToString(" · ")
                if (subtitle.isNotBlank()) {
                    Text(
                        subtitle,
                        style = AppTypography.caption.regular,
                        color = palette.sub,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                val progressText =
                    if (entry.completed) {
                        "已看完"
                    } else {
                        val pos = historyPositionLabel(entry.positionMs)
                        if (row.durationMs > 0L) "$pos / ${historyPositionLabel(row.durationMs)}" else pos
                    }
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                            .clip(CircleShape)
                            .background(trackColor),
                    ) {
                        if (progressFraction > 0f) {
                            Box(
                                Modifier
                                    .fillMaxHeight()
                                    .fillMaxWidth(progressFraction.coerceIn(0.03f, 1f))
                                    .clip(CircleShape)
                                    .background(progressFillColor),
                            )
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            progressText,
                            style = AppTypography.caption.medium,
                            color = if (entry.completed) palette.success else palette.sub,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (watchedLabel != null) {
                            Text(
                                watchedLabel,
                                style = AppTypography.caption.regular,
                                color = palette.sub2,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
            if (editMode && onDelete != null) {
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
                val playFill = accent.copy(alpha = if (palette.isDark) 0.28f else 0.18f)
                val playBorder = accent.copy(alpha = if (palette.isDark) 0.48f else 0.34f)
                Box(
                    Modifier
                        .pressableTarget(
                            shape = CircleShape,
                            onClickLabel = if (entry.completed) "重新播放${row.title}" else "继续播放${row.title}",
                            onClick = onContinue,
                        ).size(38.dp)
                        .liquidGlass(
                            shape = CircleShape,
                            fill = playFill,
                            border = playBorder,
                            over = cardSurface,
                            sheen = 0.48f,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(AppIcons.Play, null, tint = accent, modifier = Modifier.size(16.dp))
                }
            }
        }
    }
}

/** Compact 16:10 landscape grid tile for the Grid view mode. */
@Composable
internal fun PlaybackHistoryGridTile(
    row: PlaybackHistoryRow,
    posterState: PlaybackHistoryPosterState,
    sharedKey: MediaSharedElementKey?,
    editMode: Boolean = false,
    onContinue: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalPalette.current
    val accent = LocalAccentColors.current.accent
    val entry = row.entry
    val urls = remember(row) { playbackHistoryPosterUrls(row) }
    val shape = AppShapes.card
    val cardBorder = palette.text.copy(alpha = if (palette.isDark) 0.14f else 0.08f)
    val progressFraction = historyProgress(row)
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
            .aspectRatio(16f / 10f)
            .clip(shape)
            .background(palette.card3)
            .border(Dimens.hairline, cardBorder, shape)
            .then(
                if (tileMenu != null) {
                    Modifier.liftable(menu = tileMenu, onOpen = onOpen)
                } else {
                    Modifier
                },
            ).pressable(
                onClickLabel = "查看${row.title}的详情",
                focusShape = shape,
                onClick = sharedMediaOnClick(sharedKey, shape, onOpen),
            ),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .sharedMediaArtwork(sharedKey, shape, urls),
        ) {
            PlaybackHistoryPoster(urls, posterState)
        }
        Box(
            Modifier
                .fillMaxSize()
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
                .padding(end = if (!editMode && onContinue != null) 40.dp else 0.dp)
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                row.title,
                style = AppTypography.body.strong.copy(shadow = HeroTextShadow),
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val meta =
                listOfNotNull(
                    if (entry.completed) "已看完" else historyPositionLabel(entry.positionMs),
                    row.episodeLabel,
                ).joinToString(" · ")
            Text(
                meta,
                style = AppTypography.caption.medium.copy(shadow = HeroTextShadow),
                color = Color.White.copy(alpha = 0.90f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp)
                    .height(3.5.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.30f)),
            ) {
                if (progressFraction > 0f) {
                    Box(
                        Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(progressFraction.coerceIn(0.06f, 1f))
                            .clip(CircleShape)
                            .background(if (entry.completed) palette.success else accent),
                    )
                }
            }
        }
        if (!editMode && onContinue != null) {
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 6.dp, bottom = 8.dp)
                    .pressableTarget(
                        shape = CircleShape,
                        onClickLabel = if (entry.completed) "重新播放${row.title}" else "继续播放${row.title}",
                        onClick = onContinue,
                    ).size(34.dp)
                    .clip(CircleShape)
                    .background(HeroInk.copy(alpha = 0.84f))
                    .border(Dimens.hairline, Color.White.copy(alpha = 0.45f), CircleShape),
                contentAlignment = Alignment.Center,
            ) { Icon(AppIcons.Play, null, tint = Color.White, modifier = Modifier.size(18.dp)) }
        }
        if (editMode && onDelete != null) {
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
