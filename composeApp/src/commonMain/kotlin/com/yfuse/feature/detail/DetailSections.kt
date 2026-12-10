package com.yfuse.feature.detail

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.AppIcons
import com.yfuse.core.designsystem.AppShapes
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.Dimens
import com.yfuse.core.designsystem.FallbackImage
import com.yfuse.core.designsystem.GlassDialog
import com.yfuse.core.designsystem.GlassLift
import com.yfuse.core.designsystem.LocalOverlayEntrance
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.MediaSharedElementKey
import com.yfuse.core.designsystem.OverlayHeader
import com.yfuse.core.designsystem.Poster
import com.yfuse.core.designsystem.SectionHeader
import com.yfuse.core.designsystem.dialogControlAnchor
import com.yfuse.core.designsystem.liquidGlass
import com.yfuse.core.designsystem.motionItemsIndexed
import com.yfuse.core.designsystem.pressable
import com.yfuse.core.designsystem.railCardWidth
import com.yfuse.core.designsystem.rememberDialogControlAnchor
import com.yfuse.core.designsystem.shadow
import com.yfuse.core.designsystem.sharedMediaArtwork
import com.yfuse.core.designsystem.sharedMediaOnClick
import com.yfuse.core.designsystem.touchTarget
import com.yfuse.core.model.Person
import com.yfuse.core.network.EmbyImages
import com.yfuse.core.designsystem.ThemeIcon as Icon
import com.yfuse.core.designsystem.ThemeText as Text

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun GenreSection(
    genres: List<String>,
    modifier: Modifier = Modifier,
    /** A chip is a query: tapping 科幻 searches the libraries for it. */
    onGenreClick: ((String) -> Unit)? = null,
) {
    val palette = LocalPalette.current
    Column(modifier) {
        SectionHeader("分类")
        // Wraps: six Chinese genre names do not fit one 360dp row, and a Row clipped the rest.
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            genres.take(6).forEach { genre ->
                Text(
                    genreDisplayLabel(genre),
                    style = AppTypography.body.medium,
                    color = palette.body,
                    modifier =
                        Modifier
                            .let { base ->
                                if (onGenreClick != null) {
                                    base
                                        .pressable(
                                            onClickLabel = "按${genreDisplayLabel(genre)}筛选",
                                        ) { onGenreClick(genre) }
                                        .touchTarget()
                                } else {
                                    base
                                }
                            }.shadow(GlassLift.control, AppShapes.chip)
                            .liquidGlass(
                                shape = AppShapes.chip,
                                fill =
                                    if (palette.isDark) {
                                        Color.White.copy(alpha = 0.075f)
                                    } else {
                                        Color.White.copy(alpha = 0.42f)
                                    },
                                border = palette.border.copy(alpha = if (palette.isDark) 0.72f else 0.62f),
                                sheen = 0.7f,
                            ).padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }
    }
}

internal fun genreDisplayLabel(genre: String): String =
    when (genre.trim().lowercase()) {
        "sci-fi & fantasy", "science fiction & fantasy", "sci-fi and fantasy" -> "科幻奇幻"
        else -> genre
    }

/**
 * 艺术图 — the item's other backdrops.
 *
 * Only the first is ever used as the hero, so the rest are artwork the library holds and
 * nothing in the app has shown until now.
 */
@Composable
internal fun ArtworkSection(
    baseUrl: String,
    accessToken: String,
    itemId: String,
    tags: List<String>,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier) {
        // A 16:9 still the phone shows 232dp wide; a tablet gets a wider one rather than the
        // same strip with empty width beside it — see [railCardWidth].
        val cardWidth = railCardWidth(maxWidth, compact = 232.dp, max = 336.dp)
        val cardHeight = cardWidth * (130f / 232f)
        Column {
            SectionHeader("艺术图", Modifier.padding(horizontal = Dimens.pageHorizontal))
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(horizontal = Dimens.pageHorizontal),
            ) {
                motionItemsIndexed(tags, key = { _, tag -> tag }) { index, tag ->
                    FallbackImage(
                        urls =
                            listOf(
                                EmbyImages.backdropAt(
                                    baseUrl,
                                    itemId,
                                    index,
                                    tag,
                                    // Asked for at the size it is drawn, so a wider card on a
                                    // tablet is not served the phone's 720px still and upscaled.
                                    maxWidth = (cardWidth.value * 3f).toInt().coerceAtLeast(720),
                                    accessToken = accessToken,
                                ),
                            ),
                        contentDescription = null,
                        modifier =
                            Modifier
                                .width(cardWidth)
                                .height(cardHeight)
                                .clip(AppShapes.card),
                    )
                }
            }
        }
    }
}

/** 外部链接 — where this title lives outside the library. */
@Composable
internal fun ExternalLinksSection(
    /** Label and address pairs from [externalLinks]. */
    links: List<Pair<String, String>>,
    modifier: Modifier = Modifier,
) {
    val palette = LocalPalette.current
    val uriHandler = LocalUriHandler.current
    if (links.isEmpty()) return
    Column(modifier) {
        SectionHeader("外部链接")
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            links.forEach { (label, url) ->
                Row(
                    Modifier
                        .pressable(onClickLabel = "打开$label") { runCatching { uriHandler.openUri(url) } }
                        .touchTarget()
                        .shadow(GlassLift.control, AppShapes.chip)
                        .liquidGlass(
                            shape = AppShapes.chip,
                            fill =
                                if (palette.isDark) {
                                    Color.White.copy(alpha = 0.075f)
                                } else {
                                    Color.White.copy(alpha = 0.72f)
                                },
                            border = palette.border,
                            sheen = 0.7f,
                        ).padding(horizontal = 12.dp, vertical = 7.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        AppIcons.Cloud,
                        contentDescription = null,
                        tint = palette.sub,
                        modifier = Modifier.size(12.dp),
                    )
                    Text(label, style = AppTypography.body.strong, color = palette.body)
                }
            }
        }
    }
}

/**
 * The provider ids Emby carries that have a public page worth opening. Anything else it
 * returns (a scraper's internal key, say) has nowhere to link to and is left out.
 *
 * TMDB and TheTVDB number films, series and episodes separately, so the page depends on [type]:
 * every link used to be a film's, and a series opened whichever film shared its number, or a 404.
 * An episode's own TMDB id numbers the episode, which no TMDB page is addressed by, so its TMDB
 * link needs the series' id and is left out without one.
 */
internal fun externalLinks(
    providerIds: Map<String, String>,
    type: String? = null,
    seriesTmdbId: String? = null,
    seasonNumber: Int? = null,
    episodeNumber: Int? = null,
): List<Pair<String, String>> {
    fun id(name: String) =
        providerIds.entries
            .firstOrNull { it.key.equals(name, ignoreCase = true) }
            ?.value
            ?.takeIf { it.isNotBlank() }
    // Unknown (null) keeps the film and show pages it always had. A season's own id is not its
    // show's, and TMDB files seasons under the show, so a season gets no TMDB page of its own.
    val kind = type?.lowercase()
    val tmdb =
        when (kind) {
            "episode" ->
                seriesTmdbId?.takeIf { it.isNotBlank() }?.let { show ->
                    if (seasonNumber != null && episodeNumber != null) {
                        "https://www.themoviedb.org/tv/$show/season/$seasonNumber/episode/$episodeNumber"
                    } else {
                        "https://www.themoviedb.org/tv/$show"
                    }
                }
            "series" -> id("Tmdb")?.let { "https://www.themoviedb.org/tv/$it" }
            "boxset" -> id("Tmdb")?.let { "https://www.themoviedb.org/collection/$it" }
            "movie", "video", "trailer", null -> id("Tmdb")?.let { "https://www.themoviedb.org/movie/$it" }
            else -> null
        }
    val tvdbKind =
        when (kind) {
            "episode" -> "episode"
            "movie" -> "movie"
            "series", null -> "series"
            else -> null
        }
    return buildList {
        tmdb?.let { add("TMDB" to it) }
        id("Imdb")?.let { add("IMDb" to "https://www.imdb.com/title/$it/") }
        val tvdb = id("Tvdb")
        if (tvdbKind != null && tvdb != null) add("TheTVDB" to "https://thetvdb.com/dereferrer/$tvdbKind/$tvdb")
    }
}

@Composable
internal fun HeroOverview(
    text: String,
    onRead: () -> Unit,
) {
    val anchor = rememberDialogControlAnchor()
    var truncated by remember(text) { mutableStateOf(false) }
    Column(
        Modifier
            .clip(AppShapes.thumb)
            .dialogControlAnchor(anchor)
            .pressable(enabled = truncated, onClickLabel = "展开剧情简介", onClick = { anchor.open(onRead) })
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        ArtworkOverviewText(
            text = text,
            style = AppTypography.synopsisPreview,
            maxLines = 2,
            onTextLayout = { truncated = it.hasVisualOverflow },
        )
        if (truncated) ArtworkOverviewText("展开", AppTypography.body.strong, maxLines = 1)
    }
}

@Composable
private fun ArtworkOverviewText(
    text: String,
    style: TextStyle,
    maxLines: Int,
    onTextLayout: (TextLayoutResult) -> Unit = {},
) {
    var layout by remember(text) { mutableStateOf<TextLayoutResult?>(null) }
    Text(
        text,
        style = style,
        color = Color.White,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        onTextLayout = {
            layout = it
            onTextLayout(it)
        },
        modifier =
            Modifier.drawWithCache {
                val outline = Stroke(width = 1.25.dp.toPx(), join = StrokeJoin.Round)
                val shadow = Shadow(Color.Black.copy(alpha = 0.55f), Offset(0f, 0.75.dp.toPx()), 1.5.dp.toPx())
                onDrawWithContent {
                    // The halo follows the same glyphs and ellipsis as the visible, accessible text.
                    layout?.let {
                        drawText(it, color = Color.Black.copy(alpha = 0.82f), shadow = shadow, drawStyle = outline)
                    }
                    drawContent()
                }
            },
    )
}

@Composable
internal fun DetailOverviewDialog(
    text: String,
    onDismiss: () -> Unit,
) {
    GlassDialog(onDismiss = onDismiss, growFromControl = true) {
        val entrance = LocalOverlayEntrance.current
        Column {
            OverlayHeader(title = "剧情简介", onClose = onDismiss)
            Text(
                text,
                style = AppTypography.synopsisReading,
                color = LocalPalette.current.text,
                modifier =
                    Modifier.drawWithContent {
                        val progress = (entrance?.invoke() ?: 1f).coerceIn(0f, 1f)
                        val start = 48.dp.toPx().coerceAtMost(size.height)
                        clipRect(
                            bottom = start + (size.height - start) * progress,
                        ) { this@drawWithContent.drawContent() }
                    },
            )
        }
    }
}

@Composable
internal fun CastRow(
    serverId: String? = null,
    baseUrl: String,
    accessToken: String,
    people: List<Person>,
    modifier: Modifier = Modifier,
    /** Tapping a face searches for the person; the libraries are the only filmography we have. */
    onPersonClick: ((Person) -> Unit)? = null,
) {
    val palette = LocalPalette.current
    Column(modifier) {
        SectionHeader("演职人员", Modifier.padding(horizontal = Dimens.pageHorizontal))
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(horizontal = Dimens.pageHorizontal),
        ) {
            motionItemsIndexed(
                people.take(20),
                key = { index, person -> "person-${person.id}-$index" },
            ) { _, person ->
                val sharedKey = serverId?.let { MediaSharedElementKey(it, "person:${person.id}") }
                val open = sharedMediaOnClick(sharedKey, AppShapes.thumb) { onPersonClick?.invoke(person) }
                Column(
                    Modifier
                        .width(76.dp)
                        .let { base ->
                            if (onPersonClick !=
                                null
                            ) {
                                base.pressable(onClickLabel = "查看${person.name}的资料", onClick = open)
                            } else {
                                base
                            }
                        },
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Poster(
                        url = EmbyImages.avatar(baseUrl, person, accessToken = accessToken),
                        shape = AppShapes.thumb,
                        modifier =
                            Modifier
                                .size(74.dp)
                                .sharedMediaArtwork(sharedKey, AppShapes.thumb)
                                .border(Dimens.hairline, Color.White.copy(alpha = 0.16f), AppShapes.thumb),
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        person.name,
                        style = AppTypography.caption.medium,
                        color = palette.body,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!person.role.isNullOrBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            person.role,
                            style = AppTypography.caption.regular,
                            color = palette.hint,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Loading placeholder shaped like the page it becomes.
 */
