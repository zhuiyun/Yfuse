package com.yfuse.feature.detail

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.AppShapes
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.GlassLift
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.SectionHeader
import com.yfuse.core.designsystem.liquidGlass
import com.yfuse.core.designsystem.pressable
import com.yfuse.core.designsystem.shadow
import com.yfuse.core.designsystem.touchTarget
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
