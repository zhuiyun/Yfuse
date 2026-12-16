package com.yfuse.core.designsystem

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yfuse.core.model.MediaRating
import com.yfuse.core.model.RatingSource
import com.yfuse.core.model.validRatings

/**
 * Local source marks stay visible offline; numbers always carry their original scale.
 * Each rating platform renders its recognizable brand badge/icon alongside the score.
 */
@Composable
fun RatingBadges(
    ratings: List<MediaRating>,
    modifier: Modifier = Modifier,
    onArtwork: Boolean = false,
    large: Boolean = false,
    centered: Boolean = false,
    contentColor: Color? = null,
) {
    val palette = LocalPalette.current
    val ink = contentColor ?: if (onArtwork) Color.White else palette.text
    val shadow = if (onArtwork) Shadow(Color.Black.copy(alpha = 0.72f), Offset(0f, 1f), 4f) else null
    val valid = ratings.validRatings()
    if (valid.isEmpty()) return
    FlowRow(
        modifier,
        horizontalArrangement =
            if (centered) {
                Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally)
            } else {
                Arrangement.spacedBy(12.dp)
            },
        verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
    ) {
        valid.forEach { rating ->
            Row(
                Modifier
                    .clearAndSetSemantics {
                        contentDescription =
                            "${rating.source.label} ${rating.display}，满分 ${rating.source.maximum}"
                    }.padding(vertical = 1.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RatingSourceLogo(rating.source, large = large, ink = ink)
                ThemeText(
                    text = rating.display,
                    style =
                        AppTypography.caption.strong.copy(
                            fontSize = if (large) 15.sp else 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            shadow = shadow,
                        ),
                    color = ink,
                )
            }
        }
    }
}

@Composable
private fun RatingSourceLogo(
    source: RatingSource,
    large: Boolean,
    ink: Color,
) {
    val iconSize = if (large) 18.dp else 15.dp
    when (source) {
        RatingSource.Tmdb -> {
            // Classic TMDB teal-green badge
            Box(
                Modifier
                    .clip(RoundedCornerShape(3.dp))
                    .background(
                        Brush.horizontalGradient(
                            listOf(Color(0xFF01B4E4), Color(0xFF90CEA1)),
                        ),
                    ).padding(horizontal = if (large) 5.dp else 4.dp, vertical = 1.dp),
                contentAlignment = Alignment.Center,
            ) {
                ThemeText(
                    text = "TMDB",
                    style =
                        AppTypography.caption.strong.copy(
                            fontSize = if (large) 9.5.sp else 8.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = (-0.2).sp,
                        ),
                    color = Color(0xFF032541),
                )
            }
        }

        RatingSource.Imdb -> {
            // Iconic IMDb yellow pill with bold black wordmark
            Box(
                Modifier
                    .clip(RoundedCornerShape(3.dp))
                    .background(Color(0xFFF5C518))
                    .padding(horizontal = if (large) 5.dp else 4.dp, vertical = 1.dp),
                contentAlignment = Alignment.Center,
            ) {
                ThemeText(
                    text = "IMDb",
                    style =
                        AppTypography.caption.strong.copy(
                            fontSize = if (large) 10.sp else 8.5.sp,
                            fontWeight = FontWeight.Black,
                            letterSpacing = (-0.3).sp,
                        ),
                    color = Color(0xFF111111),
                )
            }
        }

        RatingSource.RottenTomatoes -> {
            // Crisp Rotten Tomatoes red tomato with green calyx leaves
            Canvas(Modifier.size(iconSize)) {
                val w = size.width
                val h = size.height
                drawCircle(
                    color = Color(0xFFFA320A),
                    radius = w * 0.42f,
                    center = Offset(w * 0.50f, h * 0.57f),
                )
                // Gloss highlight
                drawCircle(
                    color = Color.White.copy(alpha = 0.28f),
                    radius = w * 0.11f,
                    center = Offset(w * 0.36f, h * 0.44f),
                )
                // Green stem & leaves
                val leaves =
                    Path().apply {
                        moveTo(w * 0.50f, h * 0.20f)
                        lineTo(w * 0.32f, h * 0.12f)
                        lineTo(w * 0.44f, h * 0.27f)
                        lineTo(w * 0.50f, h * 0.08f)
                        lineTo(w * 0.56f, h * 0.27f)
                        lineTo(w * 0.68f, h * 0.12f)
                        close()
                    }
                drawPath(leaves, color = Color(0xFF2ECC71))
            }
        }

        RatingSource.RottenTomatoesAudience -> {
            // Crisp Rotten Tomatoes popcorn bucket (red/white stripes + golden popcorn puffs)
            Canvas(Modifier.size(iconSize)) {
                val w = size.width
                val h = size.height
                // Popcorn puffs
                drawCircle(Color(0xFFFFD23F), radius = w * 0.16f, center = Offset(w * 0.34f, h * 0.28f))
                drawCircle(Color(0xFFFFE57F), radius = w * 0.17f, center = Offset(w * 0.50f, h * 0.22f))
                drawCircle(Color(0xFFFFD23F), radius = w * 0.16f, center = Offset(w * 0.66f, h * 0.28f))
                // Bucket body
                val bucket =
                    Path().apply {
                        moveTo(w * 0.22f, h * 0.36f)
                        lineTo(w * 0.78f, h * 0.36f)
                        lineTo(w * 0.69f, h * 0.90f)
                        lineTo(w * 0.31f, h * 0.90f)
                        close()
                    }
                drawPath(bucket, color = Color(0xFFE53935))
                // White center stripe
                drawLine(
                    color = Color.White,
                    start = Offset(w * 0.50f, h * 0.38f),
                    end = Offset(w * 0.50f, h * 0.88f),
                    strokeWidth = w * 0.14f,
                    cap = StrokeCap.Butt,
                )
            }
        }

        RatingSource.Douban -> {
            // Iconic Douban green rounded-square with crisp white 豆
            Box(
                Modifier
                    .size(iconSize)
                    .clip(RoundedCornerShape(3.5.dp))
                    .background(Color(0xFF00B51D)),
                contentAlignment = Alignment.Center,
            ) {
                ThemeText(
                    text = "豆",
                    style =
                        AppTypography.caption.strong.copy(
                            fontSize = if (large) 10.sp else 9.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                    color = Color.White,
                )
            }
        }

        RatingSource.Metacritic -> {
            // Metacritic navy circle with gold ring and bold white m
            Box(
                Modifier
                    .size(iconSize)
                    .clip(CircleShape)
                    .background(Color(0xFF1D3557))
                    .border(1.2.dp, Color(0xFFFFCC34), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                ThemeText(
                    text = "m",
                    style =
                        AppTypography.caption.strong.copy(
                            fontSize = if (large) 10.sp else 9.sp,
                            fontWeight = FontWeight.Black,
                        ),
                    color = Color.White,
                )
            }
        }

        RatingSource.LibraryCritics -> {
            ThemeText("评", color = ink, style = AppTypography.caption.strong)
        }
        RatingSource.Library -> {
            // Warm coral-gold star matching cinema hero reference
            ThemeIcon(
                AppIcons.StarFilled,
                contentDescription = null,
                tint = Color(0xFFFF6B6B),
                modifier = Modifier.size(if (large) 16.dp else 13.5.dp),
            )
        }
    }
}
