package com.yfuse.core.model

import kotlinx.serialization.Serializable

/** A recommendation entry from TMDB. Serializable so it can ride in nav configs. */
@Serializable
data class TmdbItem(
    val id: Int,
    val title: String,
    val overview: String?,
    val posterPath: String?,
    val backdropPath: String?,
    val year: String?,
    val mediaType: String,
    val rating: Double?,
    val releaseDate: String? = null,
    val voteCount: Int = 0,
    val popularity: Double = 0.0,
    val genreIds: List<Int> = emptyList(),
    val originalLanguage: String? = null,
    /** Runtime used by the home carousel; populated from the TMDB detail endpoint. */
    val runtimeMinutes: Int? = null,
)

data class TmdbPerson(
    val id: Int,
    val name: String,
    val role: String?,
    val profilePath: String?,
)

/** Full TMDB metadata used even when the title is absent from Emby. */
data class TmdbDetail(
    val item: TmdbItem,
    val genres: List<String> = emptyList(),
    val runtimeMinutes: Int? = null,
    val numberOfSeasons: Int? = null,
    val status: String? = null,
    val tagline: String? = null,
    val cast: List<TmdbPerson> = emptyList(),
    val seasons: List<TmdbSeasonSummary> = emptyList(),
)

/**
 * A person's TMDB record, for 演员页: who they are, and the titles TMDB credits them on.
 *
 * [names] is every name TMDB files them under — the primary one, the translations and the aliases
 * — because a library names a person in whichever script its scraper chose, and matching one of
 * those against the primary name alone would miss most Chinese libraries.
 */
data class TmdbPersonDetail(
    val person: TmdbPerson,
    val names: List<String> = listOf(person.name),
    val knownForDepartment: String? = null,
    val biography: String? = null,
    val birthday: String? = null,
    val deathday: String? = null,
    val placeOfBirth: String? = null,
    /** Films and shows they act in; for someone known for directing or writing, those too. */
    val credits: List<TmdbItem> = emptyList(),
)

@Serializable
data class TmdbRow(
    val title: String,
    val items: List<TmdbItem>,
    val shelfKey: String = TmdbRowTitles.key(title),
)

/** Persist the first-generation keys even when a display name changes. */
object TmdbRowTitles {
    private val labels get() = mapOf("热门" to POPULAR, "最新上线" to LATEST, "正在上映" to NOW_PLAYING, "即将上映" to UPCOMING)

    fun key(label: String): String = labels.entries.firstOrNull { it.value == label }?.key ?: label

    fun label(key: String): String = labels[key] ?: key

    const val POPULAR = "热门"
    const val LATEST = "最新上线"
    const val NOW_PLAYING = "正在上映"
    const val UPCOMING = "即将上映"
}

/** Shelves whose cards lead with a date: what is about to open, or has only just opened. */
val TmdbRow.showsReleaseDate: Boolean
    get() = shelfKey == TmdbRowTitles.key(TmdbRowTitles.LATEST) || shelfKey == TmdbRowTitles.key(TmdbRowTitles.UPCOMING)

/** Aggregated TMDB content for the home tab. */
@Serializable
data class TmdbHome(
    val featured: List<TmdbItem> = emptyList(),
    val rows: List<TmdbRow> = emptyList(),
) {
    val isEmpty: Boolean get() = featured.isEmpty() && rows.isEmpty()
}

/** Actual seasons reported by TMDB, including specials when present. */
@Serializable
data class TmdbSeasonSummary(
    @kotlinx.serialization.SerialName("season_number") val number: Int,
    val name: String = "",
)
