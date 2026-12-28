package com.yfuse.macos

import com.yfuse.core.designsystem.pressable
import com.yfuse.core.designsystem.LocalAccessibilityOptions
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yfuse.core.designsystem.AppIcons
import com.yfuse.core.designsystem.Brand
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.PlayerSurfaceColors
import com.yfuse.core.designsystem.flatGlass
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import java.time.Instant
import java.time.ZoneId

@Composable
internal fun Modifier.glass(radius: Int = 20, highlighted: Boolean = false): Modifier {
    val palette = LocalPalette.current
    val shape = RoundedCornerShape(radius.dp)
    val rim = if (highlighted) {
        Brush.verticalGradient(
            listOf(
                Color.White.copy(alpha = 0.36f),
                accent.copy(alpha = 0.28f),
                palette.border,
            ),
        )
    } else {
        Brush.verticalGradient(
            listOf(
                Color.White.copy(alpha = if (palette.text.red > 0.5f) 0.16f else 0.45f),
                palette.border,
            ),
        )
    }
    return flatGlass(shape, palette.card, palette.border)
        .clip(shape)
        .border(if (highlighted) 1.25.dp else 1.dp, rim, shape)
}

@Composable
internal fun CinemaProgressBar(
    progress: Float,
    modifier: Modifier = Modifier,
    trackColor: Color = Color.White.copy(alpha = 0.22f),
) {
    val clamped = progress.coerceIn(0f, 1f)
    Box(
        modifier
            .fillMaxWidth()
            .height(3.5.dp)
            .clip(CircleShape)
            .background(trackColor),
    ) {
        if (clamped > 0f) {
            Box(
                Modifier
                    .fillMaxWidth(clamped)
                    .fillMaxHeight()
                    .clip(CircleShape)
                    .background(Brush.horizontalGradient(listOf(Brand.PrimaryGradBottom, Brand.PrimaryGradTop))),
            )
        }
    }
}

@Composable
internal fun StatusBadgePill(
    label: String,
    dotColor: Color,
    modifier: Modifier = Modifier,
) {
    val palette = LocalPalette.current
    Row(
        modifier
            .clip(CircleShape)
            .background(dotColor.copy(alpha = 0.14f))
            .border(1.dp, dotColor.copy(alpha = 0.34f), CircleShape)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(6.5.dp).clip(CircleShape).background(dotColor))
        Text(
            label,
            color = palette.text,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
            maxLines = 1,
        )
    }
}

@Composable
internal fun CapabilityChip(
    label: String,
    active: Boolean,
    modifier: Modifier = Modifier,
) {
    val dot = if (active) Brand.Online else muted.copy(alpha = 0.45f)
    StatusBadgePill(label = label, dotColor = dot, modifier = modifier)
}

@Composable
internal fun CinemaActionPill(
    label: String,
    icon: ImageVector? = null,
    primary: Boolean = true,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val reduced = LocalAccessibilityOptions.current.reduceMotion
    val scale by animateFloatAsState(if (hovered && enabled && !reduced) 1.024f else 1f, tween(if (reduced) 0 else 135))
    val shape = CircleShape
    val bgModifier = if (primary) {
        Modifier.background(
            Brush.horizontalGradient(listOf(Brand.Primary, Brand.PrimaryGradBottom)),
            shape,
        )
    } else {
        Modifier
            .background(Color.White.copy(alpha = if (hovered) 0.22f else 0.14f), shape)
            .border(1.dp, Color.White.copy(alpha = if (hovered) 0.36f else 0.22f), shape)
    }
    // Optical alignment (better-ui): 2dp tighter padding on the leading-icon side.
    val padStart = if (icon != null) 15.dp else 18.dp
    Row(
        Modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .alpha(if (enabled) 1f else 0.45f)
            .clip(shape)
            .then(bgModifier)
            .hoverable(interaction)
            .pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
            .pressable(enabled = enabled, focusShape = shape, onClickLabel = label, onClick = onClick)
            .padding(start = padStart, end = 18.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        if (icon != null) {
            Icon(icon, null, Modifier.size(16.dp), tint = Color.White)
        }
        Text(label, color = Color.White, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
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

internal fun MacHistoryEntry.day(zone: ZoneId = ZoneId.systemDefault()): String =
    if (updatedAtEpochMs <= 0) "更早" else Instant.ofEpochMilli(updatedAtEpochMs).atZone(zone).toLocalDate().toString()

internal fun MacMediaItem.facts() =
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
internal fun Feature(app: MacController, slides: List<MacMediaItem>) {
    if (slides.isEmpty()) return
    var index by remember(slides.map { it.key }) { mutableStateOf(0) }
    val heroInteraction = remember { MutableInteractionSource() }
    val heroHovered by heroInteraction.collectIsHoveredAsState()
    val reducedMotion = app.playing || app.accessibility.reduceMotion

    LaunchedEffect(slides.map { it.key }, heroHovered, reducedMotion) {
        if (slides.size > 1 && !heroHovered && !reducedMotion) {
            while (true) {
                delay(8000)
                index = (index + 1) % slides.size
            }
        }
    }

    val safeIndex = index.coerceIn(0, slides.lastIndex)
    val item = slides[safeIndex]
    Box(
        Modifier
            .fillMaxWidth()
            .height(if (app.tab == Tab.Library) 254.dp else 324.dp)
            .glass(26, highlighted = heroHovered)
            .hoverable(heroInteraction),
    ) {
        Crossfade(
            // Reduced motion (emilkowalski/skills): gentler short opacity fade rather than harsh 0ms pop.
            targetState = item,
            animationSpec = tween(if (reducedMotion) 110 else 360),
            modifier = Modifier.fillMaxSize(),
        ) { slide ->
            Box(Modifier.fillMaxSize()) {
                Poster(app, slide, Modifier.fillMaxSize(), Artwork.Feature, radius = 0)
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(
                            Brush.horizontalGradient(
                                0.0f to PlayerSurfaceColors.Scrim.copy(alpha = 0.94f),
                                0.45f to PlayerSurfaceColors.Scrim.copy(alpha = 0.62f),
                                0.80f to PlayerSurfaceColors.Scrim.copy(alpha = 0.16f),
                                1.0f to Color.Transparent,
                            ),
                        )
                        .background(
                            Brush.verticalGradient(
                                0.0f to Color.Black.copy(alpha = 0.14f),
                                0.55f to Color.Transparent,
                                1.0f to PlayerSurfaceColors.Scrim.copy(alpha = 0.82f),
                            ),
                        ),
                )
                Column(
                    Modifier.align(Alignment.BottomStart).fillMaxWidth(0.66f).padding(28.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    val facts = slide.facts()
                    if (facts.isNotBlank()) {
                        Text(
                            facts,
                            color = Color.White.copy(alpha = 0.90f),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.14f))
                                .border(1.dp, Color.White.copy(alpha = 0.22f), CircleShape)
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                    Text(
                        slide.title,
                        color = Color.White,
                        fontSize = 32.sp,
                        lineHeight = 38.sp,
                        letterSpacing = (-0.5).sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (slide.overview.isNotBlank()) {
                        Text(
                            slide.overview,
                            color = Color.White.copy(alpha = 0.84f),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                        )
                    }
                    Row(
                        modifier = Modifier.padding(top = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        CinemaActionPill(
                            label = if (slide.isSeries) "选集" else if (slide.positionMs > 0) "继续播放" else "播放影片",
                            icon = AppIcons.Play,
                            primary = true,
                            enabled = !app.playing && (slide.isSeries || app.ycore.loaded),
                            onClick = { app.play(slide) },
                        )
                        CinemaActionPill(
                            label = "查看详情",
                            icon = AppIcons.Info,
                            primary = false,
                            onClick = { app.show(slide) },
                        )
                    }
                }
            }
        }
        if (slides.size > 1) {
            Row(
                Modifier
                    .align(Alignment.BottomEnd)
                    .padding(22.dp)
                    .clip(CircleShape)
                    .background(PlayerSurfaceColors.Scrim.copy(alpha = 0.68f))
                    .border(1.dp, Color.White.copy(alpha = 0.20f), CircleShape)
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                IconButton(
                    onClick = { index = (safeIndex + slides.lastIndex) % slides.size },
                    modifier = Modifier.size(30.dp).pointerHoverIcon(PointerIcon.Hand),
                ) {
                    Icon(AppIcons.ChevronLeft, "上一部", Modifier.size(16.dp), tint = Color.White)
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 4.dp),
                ) {
                    slides.indices.forEach { dotIndex ->
                        val active = dotIndex == safeIndex
                        val dotWidth by animateDpAsState(if (active) 18.dp else 6.dp, tween(if (reducedMotion) 80 else 180))
                        Box(
                            Modifier
                                .height(6.dp)
                                .width(dotWidth)
                                .clip(CircleShape)
                                .background(if (active) Color.White else Color.White.copy(alpha = 0.36f))
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable { index = dotIndex },
                        )
                    }
                }
                IconButton(
                    onClick = { index = (safeIndex + 1) % slides.size },
                    modifier = Modifier.size(30.dp).pointerHoverIcon(PointerIcon.Hand),
                ) {
                    Icon(AppIcons.ChevronRight, "下一部", Modifier.size(16.dp), tint = Color.White)
                }
            }
        }
    }
}

@Composable
internal fun RecentCard(app: MacController, entry: MacHistoryEntry) {
    val item = entry.item()
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val reduced = app.accessibility.reduceMotion
    val scale by animateFloatAsState(if (hovered && !reduced) 1.025f else 1f, tween(140))
    val playAlpha by animateFloatAsState(if (hovered) 1f else 0f, tween(if (reduced) 90 else 140))

    Box(
        Modifier
            .width(262.dp)
            .height(148.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .glass(18, highlighted = hovered)
            .hoverable(interaction)
            .pointerHoverIcon(PointerIcon.Hand)
            .pressable(
                enabled = !app.playing,
                focusShape = RoundedCornerShape(18.dp),
                onClickLabel = if (app.ycore.loaded) entry.label() else "查看详情",
            ) { if (app.ycore.loaded) app.play(item) else app.show(item) },
    ) {
        Poster(app, item, Modifier.fillMaxSize(), Artwork.Card, radius = 0)
        Box(
            Modifier
                .align(Alignment.Center)
                .alpha(playAlpha)
                .size(44.dp)
                .clip(CircleShape)
                .background(PlayerSurfaceColors.Scrim.copy(alpha = 0.64f))
                .border(1.dp, Color.White.copy(alpha = 0.35f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            // Optical alignment (better-ui): nudge play triangle +1.5dp toward its point.
            Icon(AppIcons.Play, null, Modifier.size(20.dp).offset(x = 1.5.dp), tint = Color.White)
        }
        Column(
            Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .background(
                    Brush.verticalGradient(
                        0.0f to Color.Transparent,
                        0.45f to PlayerSurfaceColors.Scrim.copy(alpha = 0.72f),
                        1.0f to PlayerSurfaceColors.Scrim.copy(alpha = 0.96f),
                    ),
                )
                .padding(start = 14.dp, end = 14.dp, top = 36.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Text(
                entry.title,
                color = Color.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val ep = item.episodeLabel
            Text(
                if (ep.isNotBlank()) "${entry.label()}  ·  $ep" else entry.label(),
                fontSize = 12.sp,
                color = Color.White.copy(alpha = 0.82f),
                style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                maxLines = 1,
            )
            Progress(entry)
        }
    }
}

@Composable
internal fun MediaTile(app: MacController, item: MacMediaItem, remove: (() -> Unit)? = null) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val reduced = app.accessibility.reduceMotion
    val palette = LocalPalette.current
    val dark = palette.text.red > 0.5f
    val scale by animateFloatAsState(if (hovered && !reduced) 1.028f else 1f, tween(140))
    val overlayAlpha by animateFloatAsState(if (hovered) 1f else 0f, tween(if (reduced) 90 else 140))
    // Neutral image outline (better-ui): pure white on dark, pure black on light — zero accent fringe.
    val neutralOutline = if (dark) {
        Color.White.copy(alpha = if (hovered) 0.42f else 0.12f)
    } else {
        Color.Black.copy(alpha = if (hovered) 0.24f else 0.10f)
    }

    Column(
        Modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(RoundedCornerShape(14.dp))
            .hoverable(interaction)
            .pointerHoverIcon(PointerIcon.Hand)
            .pressable(focusShape = RoundedCornerShape(14.dp), onClickLabel = "查看 ${item.title} 的详情") { app.show(item) },
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
                .clip(RoundedCornerShape(12.dp))
                .border(1.dp, neutralOutline, RoundedCornerShape(12.dp)),
        ) {
            Poster(app, item, Modifier.fillMaxSize(), radius = 12)
            if (overlayAlpha > 0.01f) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .alpha(overlayAlpha)
                        .background(Brush.verticalGradient(listOf(Color.Transparent, PlayerSurfaceColors.Scrim.copy(alpha = 0.45f)))),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier
                            .size(42.dp)
                            .clip(CircleShape)
                            .background(PlayerSurfaceColors.Scrim.copy(alpha = 0.66f))
                            .border(1.dp, Color.White.copy(alpha = 0.38f), CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(AppIcons.Play, null, Modifier.size(18.dp).offset(x = 1.5.dp), tint = Color.White)
                    }
                }
            }
            if (app.posterRatingBadge && item.rating != null) {
                Text(
                    "%.1f".format(java.util.Locale.ROOT, item.rating),
                    modifier = Modifier.align(Alignment.TopStart).padding(8.dp)
                        .clip(CircleShape).background(PlayerSurfaceColors.Scrim.copy(alpha = 0.82f))
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                    style = com.yfuse.core.designsystem.AppTypography.caption.strong.copy(fontFeatureSettings = "tnum"),
                    color = Color.White,
                )
            }
            if (app.posterWatchedBadge && (item.played || item.unplayed != null)) {
                Row(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                        .clip(CircleShape)
                        .background(PlayerSurfaceColors.Scrim.copy(alpha = 0.78f))
                        .border(1.dp, Color.White.copy(alpha = 0.18f), CircleShape)
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (item.played) Icon(AppIcons.Check, null, Modifier.size(11.dp), tint = Brand.Online)
                    Text(
                        if (item.played) "已看" else item.unplayed.toString(),
                        color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Medium,
                        style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                    )
                }
            }
        }
        if (app.posterNames) {
            Text(
                item.title,
                Modifier.padding(top = 8.dp, start = 2.dp, end = 2.dp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                item.facts(),
                Modifier.padding(horizontal = 2.dp),
                color = muted,
                fontSize = 12.sp,
                style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (remove != null) {
            TextButton(onClick = remove, enabled = item.key !in app.pending) { Text("移除") }
        }
    }
}
