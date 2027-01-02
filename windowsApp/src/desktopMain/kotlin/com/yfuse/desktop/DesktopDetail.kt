package com.yfuse.desktop

import androidx.compose.foundation.HorizontalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yfuse.core.designsystem.*
import com.yfuse.feature.detail.*

@Composable
internal fun DesktopDetail(app: DesktopController, media: DesktopMediaItem, inline: Boolean = false) {
    val item = app.library.withPlayed(media)
    val dismiss = { app.show(null) }
    val content: @Composable ColumnScope.() -> Unit = {
        val palette = LocalPalette.current
        val accent = LocalAccentColors.current.accent
        val scroll = rememberScrollState()
        val keys = detailKeys(app, item)
        Column(
            Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(scroll).testTag("detail-sheet"),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(Modifier.fillMaxWidth()) {
                Column(
                    Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (!item.isSeries || item.hasBackdrop) {
                        Box(Modifier.fillMaxWidth().height(if (item.isSeries) 88.dp else if (inline) 264.dp else 202.dp)) {
                            if (item.hasBackdrop) {
                                LibraryHeroImage(app, item, Modifier.fillMaxSize())
                                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
                                    0f to Color.Transparent, .55f to Color.Transparent, 1f to palette.background,
                                )))
                            } else {
                                FailedImagePlaceholder(item.title)
                            }
                        }
                    }
                    Text(
                        item.title,
                        Modifier.padding(horizontal = 48.dp).semantics { heading() },
                        style = AppTypography.section.strong, color = detailTitleColor(accent, palette.background),
                        textAlign = TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis,
                    )
                    mediaRatingLabel(item.rating)?.let { rating ->
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Icon(AppIcons.StarFilled, "媒体库评分", Modifier.size(12.dp), tint = palette.error)
                            Text(rating, style = AppTypography.caption.strong.copy(fontFeatureSettings = "tnum"), color = palette.body)
                        }
                    }
                    val info = listOfNotNull(
                        heroDurationLabel((item.durationMs / 60_000L).toInt()),
                        item.year?.toString(), item.episodeLabel.ifBlank { null },
                        item.genres.take(3).joinToString(" · ").ifBlank { null },
                    ).joinToString("   ")
                    if (info.isNotBlank()) {
                        Text(info, style = AppTypography.caption.medium.copy(fontFeatureSettings = "tnum"),
                            color = palette.sub, textAlign = TextAlign.Center)
                    }
                }
                GlassToolbarIconButton(
                    if (inline) AppIcons.ChevronLeft else AppIcons.Close,
                    if (inline) "返回" else "关闭", dismiss, Modifier.align(Alignment.TopStart).testTag("detail-back"), standalone = true,
                )
            }
            if (item.isSeries) {
                EpisodePicker(app, item)
                DetailActionKeyRow(keys, accent)
                DesktopOverview(item)
            } else {
                DesktopOverview(item)
                val history = app.data.history.firstOrNull { it.key == item.key }
                val position = when {
                    history?.completed == true -> 0L
                    history?.media != null -> history.media.positionMs
                    else -> item.positionMs
                }
                val resume = position > 0 || (history != null && !history.completed && history.progressPercent > 0)
                if (app.ycore.loaded && !app.playing) {
                    DetailActionDock(
                        accent = harmonizeDetailPlayButtonColor(accent, palette.background, palette.isDark),
                        label = when {
                            history?.completed == true -> "重播"
                            resume -> "继续播放"
                            else -> "播放"
                        },
                        detailLine = null,
                        resumeTimeLabel = formatResumePosition(position.coerceIn(0, Long.MAX_VALUE / 10_000L) * 10_000L),
                        resolving = false, canPlayFromStart = resume,
                        onPlay = { app.play(item) }, onPlayFromStart = { app.play(item, true) },
                        keys = keys, keyAccent = accent,
                    )
                } else {
                    GlassActionPill(if (app.playing) "正在播放" else "YCore 未就绪",
                        {}, Modifier.fillMaxWidth(), AppIcons.Play, enabled = false)
                    DetailActionKeyRow(keys, accent)
                }
            }
            val source = app.data.servers.firstOrNull { it.id == item.serverId }
            if (source != null) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    val favorite = app.data.favorites.any { it.matches(item) }
                    Text(
                        if (favorite) "${source.name} · 已收藏" else source.name,
                        modifier = Modifier.weight(1f), style = AppTypography.caption.medium, color = palette.sub,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    TextButton(onClick = { app.navigate(DesktopTab.Servers) }) { Text("查看服务器") }
                }
            }
            if (item.genres.isNotEmpty()) {
                GenreSection(item.genres, Modifier.fillMaxWidth()) { genre ->
                    app.recentSearches.requestGenre(genre)
                    app.navigate(DesktopTab.Search)
                }
            }
            if (app.status.isNotBlank()) {
                Text(app.status, Modifier.liveStatus(), color = palette.sub, style = AppTypography.caption.regular, maxLines = 2)
            }
        }
    }
    if (inline) {
        Column(Modifier.fillMaxSize().padding(vertical = 4.dp), content = content)
    } else {
        GlassDialog(onDismiss = dismiss, scrollable = false, maxWidth = 660.dp, content = content)
    }
}

private fun detailKeys(app: DesktopController, item: DesktopMediaItem): List<DetailActionKey> {
    val favorite = app.data.favorites.any { it.matches(item) }
    val later = app.data.watchlist.any { it.matches(item) }
    val busy = item.key in app.pending
    val played = app.data.history.firstOrNull { it.key == item.key }?.completed ?: item.played
    return listOfNotNull(
        DetailActionKey(DetailActionKeyIds.FAVORITE, AppIcons.Heart, "收藏", { app.toggle(item, true) },
            checked = favorite, checkedIcon = AppIcons.HeartFilled, busy = busy,
            stateDescription = if (favorite) "已收藏" else "未收藏"),
        DetailActionKey(DetailActionKeyIds.WATCH_LATER, AppIcons.Bookmark, "稍后看", { app.toggle(item, false) },
            checked = later, checkedIcon = AppIcons.BookmarkFilled, busy = busy,
            stateDescription = if (later) "已加入稍后观看" else "未加入稍后观看"),
        app.playedServer(item)?.let {
            DetailActionKey(DetailActionKeyIds.PLAYED, AppIcons.Eye, "已看", { app.setPlayed(item, !played) },
                checked = played, checkedIcon = AppIcons.Check, busy = busy, enabled = !app.playing,
                stateDescription = if (played) "已看过" else "未看过")
        },
    )
}

@Composable
private fun DesktopOverview(item: DesktopMediaItem) {
    if (item.overview.isBlank()) return
    var expanded by remember(item.key) { mutableStateOf(false) }
    var overflow by remember(item.overview) { mutableStateOf(false) }
    Text(
        item.overview, Modifier.fillMaxWidth().motionAwareAnimateContentSize(),
        style = AppTypography.body.regular.copy(lineHeight = 21.sp), color = LocalPalette.current.body,
        textAlign = if (expanded) TextAlign.Start else TextAlign.Center,
        maxLines = if (expanded) Int.MAX_VALUE else 3,
        overflow = TextOverflow.Ellipsis, onTextLayout = { if (!expanded) overflow = it.hasVisualOverflow },
    )
    if (expanded || overflow) {
        TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) "收起简介" else "完整简介") }
    }
}

internal fun lastWatchedEpisode(episodes: List<DesktopMediaItem>, history: List<DesktopHistoryEntry>): DesktopMediaItem? {
    val byKey = episodes.associateBy { it.key }
    val local = history.asSequence().mapNotNull { entry ->
        val episode = byKey[entry.key] ?: if (entry.serverId == "ducklog") {
            episodes.firstOrNull { it.matches(entry.item()) }
        } else null
        episode?.let { it to entry.updatedAtEpochMs }
    }.maxByOrNull { it.second }
    val remote = episodes.filter { it.lastPlayed > 0 || it.positionMs > 0 }.maxByOrNull { it.lastPlayed }
    return if (local != null && local.second >= (remote?.lastPlayed ?: 0L)) local.first else remote
}

@Composable
private fun EpisodePicker(app: DesktopController, item: DesktopMediaItem) {
    val choices = remember(app.episodes) { app.episodes.groupBy { it.season ?: 0 }.toSortedMap() }
    val target = remember(app.episodes, app.data.history) { lastWatchedEpisode(app.episodes, app.data.history) }
    key(item.key, target?.key, choices.keys.toList()) {
        EpisodeList(app, item, choices, target)
    }
}

@Composable
private fun EpisodeList(
    app: DesktopController,
    item: DesktopMediaItem,
    choices: Map<Int, List<DesktopMediaItem>>,
    target: DesktopMediaItem?,
) {
    var season by remember { mutableStateOf(target?.let { it.season ?: 0 } ?: choices.keys.firstOrNull() ?: 1) }
    val accent = LocalAccentColors.current.accent
    val muted = LocalPalette.current.sub
    val seasons = rememberLazyListState(choices.keys.indexOf(season).coerceAtLeast(0))
    LazyRow(state = seasons, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items(choices.keys.toList()) { s ->
            FilterChip(season == s, { season = s }, {
                Text(if (s == 0) "特别篇" else "第 $s 季")
            })
        }
    }
    HorizontalScrollbar(rememberScrollbarAdapter(seasons), Modifier.fillMaxWidth().height(8.dp))
    val episodes = key(season) {
        rememberLazyListState(choices[season].orEmpty().indexOfFirst { it.key == target?.key }.coerceAtLeast(0))
    }
    LazyColumn(
        modifier = Modifier.fillMaxWidth().heightIn(max = 215.dp),
        state = episodes,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        items(choices[season].orEmpty(), key = { it.key }) { ep ->
            val epEnabled = !app.playing && app.ycore.loaded
            Row(
                Modifier
                    .fillMaxWidth()
                    .testTag("episode-${ep.key}")
                    .glass(AppShapes.control, border = if (ep.key == target?.key) accent else null)
                    .clickable(enabled = epEnabled) { app.play(ep) }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    Modifier
                        .background(accent.copy(alpha = 0.16f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                ) {
                    Text(ep.episodeLabel.ifBlank { "EP" }, color = accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
                Text(
                    ep.title.removePrefix(item.title).trim(' ', '·'),
                    Modifier.weight(1f),
                    fontSize = 13.5.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Icon(
                    AppIcons.Play,
                    null,
                    Modifier.size(15.dp),
                    tint = if (epEnabled) accent else muted.copy(alpha = 0.4f),
                )
            }
        }
    }
}
