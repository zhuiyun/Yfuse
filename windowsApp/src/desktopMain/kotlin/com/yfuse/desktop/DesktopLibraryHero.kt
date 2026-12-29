package com.yfuse.desktop

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.*
import com.yfuse.feature.library.LibraryHeroCaption
import com.yfuse.feature.library.LibraryHeroToolbar
import kotlinx.coroutines.delay

/** Keep native artwork loading, but render the library controls and copy with the phone UI. */
@Composable
internal fun LibraryFeature(app: DesktopController, slides: List<DesktopMediaItem>, minHeight: Dp) {
    if (slides.isEmpty()) return
    val keys = slides.map { it.key }
    var index by remember(keys) { mutableIntStateOf(0) }
    val interaction = remember { MutableInteractionSource() }
    val hover by interaction.collectIsHoveredAsState()
    val reduced = app.playing || app.accessibility.reduceMotion
    val indicators = slides.size > 1
    LaunchedEffect(keys, index, hover, reduced) {
        if (indicators && !hover && !reduced) {
            delay(8_000)
            index = (index + 1) % slides.size
        }
    }
    val active = slides[index]
    val backdrop = rememberBackdropState()
    val server = app.data.active
    Box(
        Modifier.fillMaxWidth().heightIn(min = minHeight)
            .clip(AppShapes.sheet)
            .border(1.dp, Color.White.copy(alpha = .12f), AppShapes.sheet)
            .hoverable(interaction)
            .testTag("library-hero")
            .pressable(onClickLabel = "查看详情", onClick = { app.show(active) }),
    ) {
        Box(Modifier.matchParentSize().backdropSource(backdrop)) {
            Crossfade(active, animationSpec = tween(if (reduced) 90 else 300), modifier = Modifier.fillMaxSize()) { item ->
                LibraryHeroImage(app, item, Modifier.fillMaxSize())
            }
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(
                        0f to PlayerSurfaceColors.Scrim.copy(alpha = .50f),
                        .35f to PlayerSurfaceColors.Scrim.copy(alpha = .48f),
                        .68f to PlayerSurfaceColors.Scrim.copy(alpha = .72f),
                        1f to PlayerSurfaceColors.Scrim.copy(alpha = .94f),
                    ),
                ),
            )
        }
        LibraryHeroToolbar(
            serverName = server?.name.orEmpty(),
            favorite = app.data.favorites.any { it.key == active.key },
            artworkBackdrop = backdrop,
            favoriteEnabled = server != null && active.key !in app.pending,
            onToggleFavorite = { app.toggle(active, true) },
            onToggleServerMenu = { app.navigate(DesktopTab.Servers) },
            extraAction = {
                GlassToolbarIconButton(
                    AppIcons.Refresh, "刷新媒体库", { app.refresh(); app.sync() },
                    enabled = !app.loading, standalone = true, backdrop = backdrop, tint = Color.White,
                )
            },
        )
        LibraryHeroCaption(
            type = active.type,
            year = active.year,
            runtimeMinutes = (active.durationMs / 60_000).toInt(),
            resumeSeconds = active.positionMs / 1000,
            overview = active.overview,
            artworkBackdrop = backdrop,
            onPlay = { if (active.isSeries || active.type == "Season") app.show(active) else app.play(active) },
            playEnabled = !app.playing && (active.isSeries || active.type == "Season" || app.ycore.loaded),
            title = {
                ThemeText(
                    active.title, modifier = Modifier.fillMaxWidth(.86f),
                    style = AppTypography.display.strong.copy(shadow = HeroTextShadow),
                    color = Color.White, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            },
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .padding(start = 24.dp, end = 24.dp, top = 62.dp, bottom = if (indicators) 58.dp else 14.dp),
        ) {
            active.rating?.takeIf { app.posterRatingBadge }?.let { rating ->
                ThemeText(
                    "★ " + "%.1f".format(java.util.Locale.ROOT, rating),
                    style = AppTypography.caption.strong.copy(fontFeatureSettings = "tnum"),
                    color = Color.White, modifier = Modifier.padding(top = 8.dp),
                )
            }
        }
        if (indicators) {
            CompositionLocalProvider(LocalPalette provides DarkPalette) {
                HeroPageIndicator(
                    pageCount = slides.size,
                    selectedPage = index,
                    onPageSelected = { index = it },
                    onArtwork = true,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
        }
    }
}
