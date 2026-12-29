package com.yfuse.core.model

/** A cast/crew member. */
data class Person(
    val id: String,
    val name: String,
    val role: String?,
    val primaryImageTag: String?,
)

/**
 * One server's copy of an item, as shown in 跨服务器片源对比.
 * [quality] / [size] / [bitrate] are preformatted for display.
 */
data class SourceInfo(
    val quality: String,
    val size: String?,
    val bitrate: String?,
    /** How many of each the file carries — the counts the 资源 card puts under the name. */
    val audioTrackCount: Int = 0,
    val subtitleTrackCount: Int = 0,
    /** Raw bytes, kept alongside the formatted [size] so cards can be ranked. */
    val sizeBytes: Long? = null,
    /** `HDR10` / `Dolby Vision` / `SDR` — the chip, always populated. */
    val rangeLabel: String = "SDR",
    val dolbyVision: Boolean = false,
    val dolbyAtmos: Boolean = false,
    /** `60fps`, absent when the server did not report a frame rate. */
    val frameRate: String? = null,
    /** Raw picture dimensions; unlike [quality], these are safe to sort numerically. */
    val videoWidth: Int? = null,
    val videoHeight: Int? = null,
    /** Raw overall bitrate, falling back to the video-stream bitrate when needed. */
    val bitrateBps: Int? = null,
    val videoRange: String? = null,
    val videoBitDepth: Int? = null,
    /** Strongest audio stream carried by this source, for quality comparison. */
    val maxAudioChannels: Int? = null,
    val maxAudioBitrateBps: Int? = null,
    val losslessAudio: Boolean = false,
    val videoCodec: String? = null,
    val audioCodecs: List<String> = emptyList(),
    val container: String? = null,
) {
    /** `4K HDR · 42.3 GB · 68 Mbps` */
    val summary: String get() = listOfNotNull(quality, size, bitrate).joinToString(" · ")
}

/** A server's availability of a given title. */
data class ServerSource(
    val serverId: String,
    val serverName: String,
    val isCurrent: Boolean,
    /** Null when the server does not have this title. */
    val source: SourceInfo?,
    val reachable: Boolean,
    /** Concrete item on that server, used to switch the playback origin. */
    val itemId: String? = null,
)

/** Full detail for a single media item (movie or series). */
data class MediaDetail(
    val id: String,
    val title: String,
    val type: String,
    /**
     * The folder holding the item, where the player asked for it: a video outside any series —
     * a 短剧 kept as 01.mp4, 02.mp4 in a folder — is queued with the videos beside it.
     */
    val parentId: String? = null,
    /** Set for episodes; used to load the series' episode list and cast. */
    val seriesId: String?,
    /** Set for episodes, for naming the series apart from this episode's own title. */
    val seriesName: String? = null,
    /** Set for episodes: `S1 E4` is built from these, and only an episode has them. */
    val seasonNumber: Int? = null,
    val episodeNumber: Int? = null,
    val overview: String?,
    val year: Int?,
    val genres: List<String>,
    val runtimeMinutes: Int?,
    val officialRating: String?,
    val communityRating: Double?,
    val posterItemId: String,
    val posterTag: String?,
    val backdropItemId: String,
    val backdropTag: String?,
    /** Every backdrop the item has, for the 艺术图 strip. Includes [backdropTag]. */
    val backdropTags: List<String> = emptyList(),
    /** When the file was added to the library, `YYYY-MM-DD`. */
    val dateCreated: String? = null,
    val resumePositionTicks: Long?,
    val people: List<Person>,
    /** Primary media source on the server this detail came from. */
    val source: SourceInfo? = null,
    /**
     * Every file the server holds for this title, in the order it reports them. More than
     * one means the library has several cuts or encodes and the user gets to pick; the
     * first is what plays until they do.
     */
    val versions: List<MediaVersion> = emptyList(),
    val isFavorite: Boolean = false,
    val played: Boolean = false,
    /** External IDs make cross-server matching independent of translated titles. */
    val providerIds: Map<String, String> = emptyMap(),
    /** Intro and credits markers supplied by Emby chapter metadata. */
    val playbackSegments: List<PlaybackSegment> = emptyList(),
    /** The file's named chapters, which divide the player's progress bar. */
    val playbackChapters: List<PlaybackChapter> = emptyList(),
    val trickplay: TrickplayInfo? = null,
    /** Exact Emby runtime retained so the player can paint its duration before the decoder reports it. */
    val runtimeTicks: Long? = null,
    /** Scores with explicit provenance; absent providers are not fabricated. */
    val ratings: List<MediaRating> = emptyList(),
)

/** A concrete, playable target resolved from a detail item. */
data class PlayTarget(
    val itemId: String,
    val startPositionTicks: Long,
)

fun MediaDetail.displayRatings(): List<MediaRating> =
    ratings.validRatings().ifEmpty {
        communityRating
            ?.let {
                listOf(
                    MediaRating(RatingSource.Library, it),
                ).validRatings()
            }.orEmpty()
    }
