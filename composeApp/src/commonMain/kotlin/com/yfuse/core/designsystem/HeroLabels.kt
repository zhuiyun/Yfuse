package com.yfuse.core.designsystem

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow

/**
 * Legibility for hero copy that no longer sits on a scrim.
 *
 * A carousel that ends in the page's own colour cannot also be darkened at the bottom: the
 * two meet as a band of grey, with the picture ghosting through it, and no curve makes that
 * look deliberate. The dark band is gone — so the white title, which used to lean on it,
 * carries its own shadow instead. It costs nothing where the artwork is already dark and
 * saves the one case that used to be unreadable: a bright sky behind a white headline.
 */
val HeroTextShadow: Shadow =
    Shadow(
        color = Color(0xFF05070D).copy(alpha = 0.58f),
        offset = Offset(0f, 1.5f),
        blurRadius = 12f,
    )

/** Compact carousel metadata shared by TMDB and Emby-backed titles. */
fun heroDurationLabel(minutes: Int?): String? =
    minutes
        ?.takeIf { it > 0 }
        ?.let {
            val hours = it / 60
            val remainder = it % 60
            when {
                hours == 0 -> "$remainder 分钟"
                remainder == 0 -> "$hours 小时"
                else -> "$hours 小时 $remainder 分钟"
            }
        }

fun heroMediaTypeLabel(type: String): String =
    when (type.lowercase()) {
        "movie" -> "电影"
        "tv", "series" -> "剧集"
        "episode" -> "单集"
        "video" -> "视频"
        "musicvideo" -> "音乐视频"
        else -> "视频"
    }
