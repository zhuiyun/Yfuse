package com.yfuse.windows

import androidx.compose.foundation.background
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.PlayerSurfaceColors
import com.yfuse.core.designsystem.flatGlass
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.time.Instant
import java.time.ZoneId

@Composable
internal fun Modifier.glass(radius: Int = 20): Modifier {
    val palette = LocalPalette.current
    return flatGlass(RoundedCornerShape(radius.dp), palette.card, palette.border)
}

internal enum class Artwork(val path: String, val width: Int) {
    Poster("Primary", 360),
    Card("Backdrop/0", 600),
    Feature("Backdrop/0", 1440),
}

// Decode before accepting a backdrop. A server can return an HTML error page with status 200.
internal suspend fun <T> loadArtwork(kind: Artwork, decode: suspend (Artwork) -> T): T =
    try {
        decode(kind)
    } catch (error: Exception) {
        currentCoroutineContext().ensureActive()
        if (kind == Artwork.Poster || error is kotlinx.coroutines.CancellationException) throw error
        decode(Artwork.Poster)
    }

internal fun WinHistoryEntry.day(zone: ZoneId = ZoneId.systemDefault()): String =
    if (updatedAtEpochMs <= 0) "更早" else Instant.ofEpochMilli(updatedAtEpochMs).atZone(zone).toLocalDate().toString()

internal fun WinMediaItem.facts() =
    listOfNotNull(
        year?.toString(),
        when {
            isEpisode -> episodeLabel
            isSeries -> "剧集"
            else -> "电影"
        },
        (durationMs / 60000).takeIf { it > 0 && !isSeries }?.let { "$it 分钟" },
    ).joinToString("  ·  ")

@Composable
internal fun Feature(app: WinController, slides: List<WinMediaItem>) {
    var index by remember(slides.map { it.key }) { mutableStateOf(0) }
    val item = slides[index]
    Box(
        Modifier.fillMaxWidth().aspectRatio(3.2f).glass(24),
    ) {
        Poster(app, item, Modifier.fillMaxSize(), Artwork.Feature)
        Box(
            Modifier.fillMaxSize().background(
                Brush.horizontalGradient(listOf(PlayerSurfaceColors.Scrim.copy(alpha = 0.94f), PlayerSurfaceColors.Scrim.copy(alpha = 0.6f), Color.Transparent)),
            ).background(Brush.verticalGradient(listOf(Color.Transparent, PlayerSurfaceColors.Scrim.copy(alpha = 0.6f)))),
        )
        Column(
            Modifier.align(Alignment.BottomStart).fillMaxWidth(.69f).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(item.facts(), color = Color.White, fontSize = 13.sp)
            Text(item.title, color = Color.White, fontSize = 31.sp, lineHeight = 38.sp, fontWeight = FontWeight.Bold,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (item.overview.isNotBlank()) {
                Text(item.overview, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 14.sp, lineHeight = 20.sp)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = { app.play(item) }, enabled = !app.playing && (item.isSeries || app.ycore.loaded)) {
                    Text(if (item.isSeries) "选集" else if (item.positionMs > 0) "▶  继续播放" else "▶  播放影片")
                }
                TextButton(onClick = { app.show(item) }) { Text("查看详情", color = Color.White) }
            }
        }
        if (slides.size > 1) {
            Row(
                Modifier.align(Alignment.BottomEnd).padding(20.dp).background(PlayerSurfaceColors.Scrim.copy(alpha = 0.72f), RoundedCornerShape(50)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = { index = (index + slides.lastIndex) % slides.size }) { Text("上一部", color = Color.White) }
                Text("${index + 1} / ${slides.size}", color = Color.White, fontSize = 12.sp)
                TextButton(onClick = { index = (index + 1) % slides.size }) { Text("下一部", color = Color.White) }
            }
        }
    }
}

@Composable
internal fun RecentCard(app: WinController, entry: WinHistoryEntry) {
    val item = entry.item()
    Box(Modifier.width(254.dp).height(143.dp).glass(16).clickable(enabled = !app.playing) { if (app.ycore.loaded) app.play(item) else app.show(item) }) {
        Poster(app, item, Modifier.fillMaxSize(), Artwork.Card)
        Column(
            Modifier.fillMaxWidth().align(Alignment.BottomCenter)
                .background(Brush.verticalGradient(listOf(Color.Transparent, PlayerSurfaceColors.Scrim.copy(alpha = 0.96f))))
                .padding(start = 14.dp, end = 14.dp, top = 34.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(entry.title, color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("▶  ${entry.label()}   ${item.episodeLabel}", fontSize = 13.sp, color = Color.White)
            Progress(entry)
        }
    }
}

@Composable
internal fun MediaTile(app: WinController, item: WinMediaItem, remove: (() -> Unit)? = null) {
    Column(Modifier.clip(RoundedCornerShape(14.dp)).clickable { app.show(item) }) {
        Box {
            Poster(app, item, Modifier.fillMaxWidth().aspectRatio(2f / 3f))
            if (item.played) {
                Text("已看", Modifier.align(Alignment.TopEnd).padding(8.dp)
                    .background(PlayerSurfaceColors.Scrim.copy(alpha = 0.8f), RoundedCornerShape(50)).padding(8.dp, 3.dp), color = Color.White, fontSize = 12.sp)
            }
        }
        Text(item.title, Modifier.padding(top = 8.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
            fontWeight = FontWeight.SemiBold)
        Text(item.facts(), color = muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (remove != null) {
            TextButton(onClick = remove, enabled = item.key !in app.pending) { Text("移除") }
        }
    }
}
