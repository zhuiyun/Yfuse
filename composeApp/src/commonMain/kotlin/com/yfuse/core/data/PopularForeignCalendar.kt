package com.yfuse.core.data

import com.russhwolf.settings.Settings
import com.yfuse.core.model.AiringEpisode
import com.yfuse.core.model.CalendarDay
import com.yfuse.core.model.ShowOrigin
import com.yfuse.core.network.TMDB_BASE
import com.yfuse.core.util.currentEpochMillis
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A country and a place in TMDB's airing chart are independent of the language of the title. */
@Serializable
private data class RankedShow(
    val id: Int,
    val name: String? = null,
    @SerialName("origin_country") val countries: List<String> = emptyList(),
    @SerialName("genre_ids") val genres: List<Int> = emptyList(),
)

@Serializable
private data class AiringChartPage(
    val results: List<RankedShow>,
    @SerialName("total_pages") val totalPages: Int = 1,
)

@Serializable
private data class AiringChartSnapshot(
    val from: String,
    val to: String,
    val fetchedAt: Long,
    val titles: Map<Int, String>,
)

/** Accessed under the calendar repository's load mutex. Only the public list is shared across profiles. */
class PopularForeignCalendar(
    private val client: HttpClient,
    private val settings: Settings,
    private val now: () -> Long = ::currentEpochMillis,
) {
    private val excludedGenres = setOf(99, 10763, 10764, 10766, 10767)

    @Volatile
    private var snapshot =
        settings.getStringOrNull(KEY)?.let { raw ->
            runCatching { Json.decodeFromString(AiringChartSnapshot.serializer(), raw) }.getOrNull()
        }

    @Volatile
    internal var refreshFailed = false
        private set

    fun cached(
        from: String,
        to: String,
    ): Map<Int, String> =
        snapshot
            ?.takeIf { it.from == from && it.to == to && now() - it.fetchedAt in 0 until MAX_STALE_MS }
            ?.titles
            .orEmpty()

    suspend fun load(
        from: String,
        to: String,
        forceRefresh: Boolean,
    ): Map<Int, String> {
        val previous = snapshot
        if (!forceRefresh &&
            previous != null &&
            previous.from == from &&
            previous.to == to &&
            now() - previous.fetchedAt in 0 until REFRESH_MS
        ) {
            return previous.titles
        }
        val titles = linkedMapOf<Int, String>()
        val complete =
            calendarAttempt {
                withTimeoutOrNull(3_000L) {
                    for (number in 1..MAX_PAGES) {
                        val page =
                            client
                                .get("$TMDB_BASE/discover/tv") {
                                    expectSuccess = true
                                    parameter("language", "zh-CN")
                                    parameter("page", number)
                                    parameter("air_date.gte", from)
                                    parameter("air_date.lte", to)
                                    parameter("sort_by", "popularity.desc")
                                    parameter("without_genres", excludedGenres.joinToString(","))
                                }.body<AiringChartPage>()
                        for (show in page.results) {
                            if (show.id <= 0 ||
                                show.name.isNullOrBlank() ||
                                show.id in titles ||
                                metadataOrigin(show.countries) != ShowOrigin.Foreign ||
                                show.genres.any { it in excludedGenres }
                            ) {
                                continue
                            }
                            titles[show.id] = show.name
                            if (titles.size == TARGET_COUNT) break
                        }
                        if (titles.size == TARGET_COUNT || number >= page.totalPages || page.results.isEmpty()) break
                    }
                    true
                }
            }.getOrNull()
        refreshFailed = complete != true
        if (refreshFailed) return cached(from, to).ifEmpty { titles }
        val fresh = AiringChartSnapshot(from, to, now(), titles)
        snapshot = fresh
        runCatching { settings.putString(KEY, Json.encodeToString(AiringChartSnapshot.serializer(), fresh)) }
        return titles
    }

    private companion object {
        const val TARGET_COUNT = 20
        const val MAX_PAGES = 3
        const val KEY = "calendar.airing.foreign.chart.v1"
        const val REFRESH_MS = 6 * 60 * 60_000L
        const val MAX_STALE_MS = 3 * 24 * 60 * 60_000L
    }
}

/** Apply the same selection before showing a preview, resolving library status or writing a window. */
internal class SeriesCalendarSelection(
    private val ranked: Set<Int>,
    private val followed: Set<Int>,
) {
    fun selectDays(days: List<CalendarDay>): List<CalendarDay> =
        days.mapNotNull { day ->
            val rows =
                day.entries.mapNotNull { entry ->
                    select(entry.episode)?.let { episode ->
                        if (episode === entry.episode) entry else entry.copy(episode = episode)
                    }
                }
            if (rows.isEmpty()) null else day.copy(entries = rows)
        }

    fun select(episode: AiringEpisode): AiringEpisode? =
        when {
            episode.isMovie -> null
            episode.origin == ShowOrigin.Domestic -> episode
            episode.showTmdbId in ranked -> {
                if (episode.origin == ShowOrigin.Foreign) episode else episode.copy(origin = ShowOrigin.Foreign)
            }
            episode.origin == ShowOrigin.Foreign && episode.showTmdbId in followed -> episode
            else -> null
        }
}
