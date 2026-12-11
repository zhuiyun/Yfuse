package com.yfuse.core.network

import com.yfuse.core.model.MediaItem
import com.yfuse.core.model.TmdbItem

/** Stable server renditions reuse cached images across nearby frame sizes. */
private val artworkEdges = intArrayOf(300, 450, 600, 780, 1080, 1170, 1280, 1440, 1920, 2560, 3840)

internal fun artworkEdge(pixels: Float): Int = artworkEdges.firstOrNull { it >= pixels } ?: artworkEdges.last()

internal data class HeroArtworkRequest(
    val portrait: Boolean,
    val posterHeight: Int,
    val backdropWidth: Int,
) {
    fun urls(
        poster: String?,
        backdrop: String?,
    ): List<String?> = if (portrait) listOf(poster, backdrop) else listOf(backdrop, poster)

    fun urls(
        baseUrl: String,
        item: MediaItem,
        accessToken: String?,
    ): List<String?> =
        urls(
            EmbyImages.poster(baseUrl, item, posterHeight, accessToken),
            EmbyImages.backdrop(baseUrl, item, backdropWidth, accessToken),
        )

    fun urls(item: TmdbItem?): List<String?> {
        if (item == null) return emptyList()
        val posterSize = if (posterHeight <= 1170) "w780" else "original"
        val backdropSize = if (backdropWidth <= 1280) "w1280" else "original"
        val posters =
            listOf(TmdbImages.poster(item.posterPath, posterSize), TmdbImages.media(item.posterPath, posterSize))
        val backdrops =
            listOf(
                TmdbImages.backdrop(item.backdropPath, backdropSize),
                TmdbImages.media(item.backdropPath, backdropSize),
            )
        return if (portrait) posters + backdrops else backdrops + posters
    }

    companion object {
        fun forFrame(
            widthPx: Float,
            heightPx: Float,
        ): HeroArtworkRequest {
            val portrait = widthPx < heightPx
            // A matching image covers its frame. The opposite orientation is fitted whole.
            val posterHeight = if (portrait) maxOf(heightPx, widthPx * 1.5f) else heightPx
            val backdropWidth = if (portrait) widthPx else maxOf(widthPx, heightPx * 16f / 9f)
            return HeroArtworkRequest(portrait, artworkEdge(posterHeight), artworkEdge(backdropWidth))
        }
    }
}
