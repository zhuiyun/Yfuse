package com.yfuse.core.data

import com.yfuse.core.logging.AppLog
import com.yfuse.core.model.AiringEpisode
import com.yfuse.core.model.AiringKind
import com.yfuse.core.model.MediaRating
import com.yfuse.core.model.RatingSource
import com.yfuse.core.model.ShowOrigin
import com.yfuse.core.model.TmdbDetail
import com.yfuse.core.model.TmdbHome
import com.yfuse.core.model.TmdbItem
import com.yfuse.core.model.TmdbPerson
import com.yfuse.core.model.TmdbPersonDetail
import com.yfuse.core.model.TmdbRow
import com.yfuse.core.model.TmdbRowTitles
import com.yfuse.core.model.featuredSlidesForDay
import com.yfuse.core.network.EmbyError
import com.yfuse.core.network.EmbyErrorException
import com.yfuse.core.network.TMDB_BASE
import com.yfuse.core.util.currentIsoDate
import com.yfuse.core.util.isoDateDaysBefore
import io.ktor.client.HttpClient
import io.ktor.client.call.NoTransformationFoundException
import io.ktor.client.call.body
import io.ktor.client.network.sockets.ConnectTimeoutException
import io.ktor.client.network.sockets.SocketTimeoutException
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.plugins.ResponseException
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.statement.HttpResponse
import io.ktor.serialization.ContentConvertException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException

@Serializable
private data class RatingIdentityDto(
    @SerialName("vote_average") val voteAverage: Double? = null,
    @SerialName("external_ids") val externalIds: RatingExternalIdsDto = RatingExternalIdsDto(),
)

@Serializable
private data class RatingExternalIdsDto(
    @SerialName("imdb_id") val imdbId: String? = null,
)

@Serializable
internal data class TmdbListDto(
    val results: List<TmdbItemDto> = emptyList(),
)

@Serializable
private data class TmdbFeedDto(
    val results: List<TmdbItemDto>,
)

@Serializable
internal data class TmdbItemDto(
    val id: Int,
    val title: String? = null,
    val name: String? = null,
    val overview: String? = null,
    @SerialName("poster_path") val posterPath: String? = null,
    @SerialName("backdrop_path") val backdropPath: String? = null,
    @SerialName("release_date") val releaseDate: String? = null,
    @SerialName("first_air_date") val firstAirDate: String? = null,
    @SerialName("media_type") val mediaType: String? = null,
    @SerialName("vote_average") val voteAverage: Double? = null,
    @SerialName("vote_count") val voteCount: Int = 0,
    val popularity: Double = 0.0,
    @SerialName("genre_ids") val genreIds: List<Int> = emptyList(),
    @SerialName("original_language") val originalLanguage: String? = null,
)

/** The two episodes `/tv/{id}` volunteers without asking for a whole season. */
@Serializable
internal data class TmdbEpisodeStubDto(
    @SerialName("air_date") val airDate: String? = null,
    @SerialName("season_number") val seasonNumber: Int? = null,
    @SerialName("episode_number") val episodeNumber: Int? = null,
    val name: String? = null,
    val overview: String? = null,
    val runtime: Int? = null,
    @SerialName("still_path") val stillPath: String? = null,
)

/** `/tv/{id}` reduced to what a broadcast calendar needs. */
@Serializable
internal data class TmdbShowScheduleDto(
    val id: Int,
    val name: String? = null,
    @SerialName("poster_path") val posterPath: String? = null,
    @SerialName("origin_country") val originCountries: List<String> = emptyList(),
    @SerialName("original_language") val originalLanguage: String? = null,
    @SerialName("number_of_seasons") val numberOfSeasons: Int? = null,
    @SerialName("next_episode_to_air") val nextEpisode: TmdbEpisodeStubDto? = null,
    @SerialName("last_episode_to_air") val lastEpisode: TmdbEpisodeStubDto? = null,
    val status: String? = null,
) {
    val ended: Boolean
        get() = nextEpisode == null && (status == "Ended" || status == "Canceled")
}

/** `/tv/{id}/season/{n}` — every episode of one season, with its broadcast date. */
@Serializable
internal data class TmdbSeasonDto(
    @SerialName("season_number") val seasonNumber: Int? = null,
    val episodes: List<TmdbEpisodeStubDto> = emptyList(),
)

private data class CalendarScheduleSeed(
    val showId: Int,
    val dto: TmdbShowScheduleDto,
    val showTitle: String,
    val posterPath: String?,
    val origin: ShowOrigin,
    val currentSeason: Int?,
)

@Serializable
internal data class TmdbGenreDto(
    val name: String,
)

@Serializable
internal data class TmdbCastDto(
    val id: Int,
    val name: String,
    val character: String? = null,
    @SerialName("profile_path") val profilePath: String? = null,
)

@Serializable
internal data class TmdbCreditsDto(
    val cast: List<TmdbCastDto> = emptyList(),
)

@Serializable
internal data class TmdbDetailDto(
    val id: Int,
    val title: String? = null,
    val name: String? = null,
    val overview: String? = null,
    @SerialName("poster_path") val posterPath: String? = null,
    @SerialName("backdrop_path") val backdropPath: String? = null,
    @SerialName("release_date") val releaseDate: String? = null,
    @SerialName("first_air_date") val firstAirDate: String? = null,
    @SerialName("vote_average") val voteAverage: Double? = null,
    val genres: List<TmdbGenreDto> = emptyList(),
    val runtime: Int? = null,
    @SerialName("episode_run_time") val episodeRunTime: List<Int> = emptyList(),
    @SerialName("number_of_seasons") val numberOfSeasons: Int? = null,
    val status: String? = null,
    val tagline: String? = null,
    val credits: TmdbCreditsDto = TmdbCreditsDto(),
    val seasons: List<com.yfuse.core.model.TmdbSeasonSummary> = emptyList(),
)

private fun TmdbItemDto.toItem(fallbackType: String): TmdbItem =
    TmdbItem(
        id = id,
        title = title ?: name ?: "",
        overview = overview?.ifBlank { null },
        posterPath = posterPath,
        backdropPath = backdropPath,
        year = (releaseDate ?: firstAirDate)?.take(4)?.ifBlank { null },
        releaseDate = (releaseDate ?: firstAirDate)?.ifBlank { null },
        mediaType = mediaType ?: fallbackType,
        rating = voteAverage?.takeIf { it > 0.0 },
        voteCount = voteCount,
        popularity = popularity,
        genreIds = genreIds,
        originalLanguage = originalLanguage,
    )

/** Recommendations from TMDB for the home tab. */
class TmdbRepository(
    private val client: HttpClient,
) {
    /**
     * Caps how much of the calendar's fan-out is in flight at once.
     *
     * One refresh asks for up to [CALENDAR_MAX_SHOWS] schedules and a season for each, and
     * they were all launched at once. Nothing went wrong because OkHttp's dispatcher caps
     * itself at five requests per host — but that is an engine default standing in for a
     * decision this code never made, and it stops holding the moment the engine or its
     * configuration changes. TMDB answers a burst past its limit with 429, and a rate-limited
     * calendar fails by going quietly blank rather than by reporting anything.
     *
     * The nearby note that the extra request per show "is affordable" is about the total,
     * which is still true; this is about how many of them happen at the same instant.
     */
    private val calendarRequests = Semaphore(CALENDAR_REQUEST_CONCURRENCY)

    /** Home fans out sixteen feed requests at once on a cold start; six in flight is plenty. */
    private val feedRequests = Semaphore(FEED_REQUEST_CONCURRENCY)

    /**
     * Scraping a share asks one question per title for as long as the share is large. Its own
     * permits, so a long scan never queues the home page behind it, and few enough of them that
     * TMDB's rate limit is not what ends the scan.
     */
    private val lookupRequests = Semaphore(LOOKUP_REQUEST_CONCURRENCY)

    private val people = TmdbPeopleService(client)

    /** One person's record with every credit, for 演员页's biography and 其他作品. */
    suspend fun person(
        personId: Int,
        language: String = "zh-CN",
    ): Result<TmdbPersonDetail> = people.person(personId, language)

    /** People TMDB files under [query], most relevant first. */
    suspend fun searchPeople(
        query: String,
        language: String = "zh-CN",
    ): Result<List<TmdbPerson>> = people.search(query, language)

    suspend fun home(language: String = "zh-CN"): Result<TmdbHome> = refreshHome(language).map { it.content }

    suspend fun refreshHome(language: String = "zh-CN"): Result<TmdbHomeRefresh> =
        try {
            coroutineScope {
                val today = currentIsoDate()
                val recentStart = isoDateDaysBefore(today, RECENT_RELEASE_DAYS)
                val currentYear = today.take(4).toIntOrNull() ?: 2026
                val nextYearEnd = "${currentYear + 1}-12-31"
                val requests = homeFeedRequests(today, recentStart, currentYear, nextYearEnd)
                val responses =
                    requests
                        .map { request ->
                            async {
                                request.feed to
                                    fetchResult(request.path, language, request.mediaType, request.parameters)
                            }
                        }.awaitAll()
                        .toMap()

                fun items(feed: HomeFeed): List<TmdbItem> = responses.getValue(feed).getOrDefault(emptyList())

                fun pair(
                    movies: HomeFeed,
                    shows: HomeFeed,
                ): List<TmdbItem> = interleave(items(movies), items(shows))
                val rowFeeds =
                    linkedMapOf(
                        "热门" to HomeFeed.popularFeeds,
                        "最新上线" to HomeFeed.latestFeeds,
                        "正在上映" to HomeFeed.nowPlayingFeeds,
                        "即将上映" to HomeFeed.upcomingFeeds,
                    )
                val incompleteRows =
                    rowFeeds.filterValues { feeds -> feeds.any { responses.getValue(it).isFailure } }.keys
                val failure =
                    responses.values
                        .mapNotNull { response ->
                            (response.exceptionOrNull() as? TmdbRecommendationException)?.failure
                        }.minByOrNull { it.ordinal }
                val popular =
                    integrateDomestic(
                        global = pair(HomeFeed.PopularMovies, HomeFeed.PopularShows).eligibleCatalogItems(),
                        domestic = pair(HomeFeed.CnPopularMovies, HomeFeed.CnPopularShows).trustedDomesticItems(),
                    )
                val nowPlaying =
                    integrateDomestic(
                        global =
                            pair(HomeFeed.NowMovies, HomeFeed.NowShows)
                                .eligibleCatalogItems()
                                .filter { item -> item.releaseDate?.let { it <= today } == true },
                        domestic =
                            pair(HomeFeed.CnNowMovies, HomeFeed.CnNowShows)
                                .trustedDomesticItems()
                                .filter { item -> item.releaseDate?.let { it <= today } == true },
                    )
                val upcoming =
                    integrateDomestic(
                        global = pair(HomeFeed.UpcomingMovies, HomeFeed.UpcomingShows).eligibleCatalogItems(),
                        // Unreleased titles routinely have no votes and very low popularity. Those
                        // are not signs of bad metadata here, so keep the dated Chinese catalogue.
                        domestic = pair(HomeFeed.CnUpcomingMovies, HomeFeed.CnUpcomingShows).eligibleCatalogItems(),
                    ).eligibleCatalogItems()
                        .filter { item ->
                            item.releaseDate?.let { it >= today && it <= nextYearEnd } == true
                        }
                val latest =
                    integrateDomestic(
                        global = pair(HomeFeed.LatestMovies, HomeFeed.LatestShows).eligibleCatalogItems(),
                        domestic = pair(HomeFeed.CnLatestMovies, HomeFeed.CnLatestShows).eligibleCatalogItems(),
                    ).filter { item ->
                        item.releaseDate?.let { it >= recentStart && it <= today } == true
                    }.sortedWith(
                        compareByDescending<TmdbItem> { it.releaseDate.orEmpty() }
                            .thenByDescending { it.originalLanguage == "zh" }
                            .thenByDescending { it.popularity },
                    )

                // Retain the popular pool; the daily reel mixes it with the recent-release row.
                val featured = popular.filter { !it.backdropPath.isNullOrBlank() }.take(FEATURED_POOL)
                val rows =
                    listOf(
                        TmdbRow(TmdbRowTitles.POPULAR, popular),
                        TmdbRow(TmdbRowTitles.LATEST, latest),
                        TmdbRow(TmdbRowTitles.NOW_PLAYING, nowPlaying),
                        TmdbRow(TmdbRowTitles.UPCOMING, upcoming),
                    ).filter { it.items.isNotEmpty() }
                val home = TmdbHome(featured, rows)
                val enrichedHome =
                    withTimeoutOrNull(FEATURED_ENRICHMENT_BUDGET_MS) {
                        enrichFeaturedRuntimes(home, today, language)
                    } ?: home

                // Even empty successful feeds carry freshness information: the store must
                // clear those old shelves while retaining only the groups that failed.
                val hasMixedResponses =
                    responses.values.any { it.isSuccess } && responses.values.any { it.isFailure }
                if (rows.isEmpty() && featured.isEmpty() && !hasMixedResponses) {
                    val category = failure ?: TmdbRecommendationFailure.EMPTY
                    AppLog.warning(
                        category = "tmdb",
                        event = "home_unavailable",
                        message = "TMDB home has no usable recommendations",
                        attributes = mapOf("failure" to category.name),
                    )
                    Result.failure(TmdbRecommendationException(category))
                } else {
                    Result.success(
                        TmdbHomeRefresh(
                            content = enrichedHome,
                            incompleteRows = incompleteRows,
                            failure = failure,
                        ),
                    )
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            val failure = e.toRecommendationFailure()
            AppLog.error(
                category = "tmdb",
                event = "home_failed",
                message = "TMDB home feed failed",
                attributes = e.recommendationFailureAttributes(failure),
            )
            Result.failure(TmdbRecommendationException(failure))
        }

    /**
     * TMDB's title search for one kind — `movie` or `tv` — as 文件来源 scraping asks it. [year]
     * narrows a film to its release year and a show to its first season's; nothing about the
     * query is logged, since it comes from someone's file names.
     */
    suspend fun searchTitles(
        query: String,
        mediaType: String,
        year: Int? = null,
        language: String = "zh-CN",
    ): Result<List<TmdbSearchResult>> =
        lookup("title_search_failed") {
            val yearParameter = if (mediaType == "tv") "first_air_date_year" else "primary_release_year"
            val response =
                client.get("$TMDB_BASE/search/$mediaType") {
                    parameter("query", query)
                    parameter("language", language)
                    parameter("include_adult", "false")
                    year?.let { parameter(yearParameter, it) }
                }
            response.requireSuccess()
            response.body<TmdbSearchPageDto>().results.mapNotNull { it.toSearchResult(mediaType) }
        }

    /**
     * Every other name TMDB knows a title by — romanised, regional, English. A file called
     * `Sousou no Frieren` or `The Wandering Earth` matches no Chinese title, and these are what
     * confirm that TMDB's first hit for it is the right one.
     */
    suspend fun alternativeTitles(
        mediaType: String,
        id: Int,
    ): Result<List<String>> =
        lookup("alternative_titles_failed") {
            val response = client.get("$TMDB_BASE/$mediaType/$id/alternative_titles")
            response.requireSuccess()
            response.body<TmdbAlternativeTitlesDto>().names()
        }

    /** One bounded, logged lookup; the scan it serves decides what a failure means. */
    private suspend fun <T> lookup(
        event: String,
        request: suspend () -> T,
    ): Result<T> {
        var responseStatus: Int? = null
        return try {
            val value =
                withTimeoutOrNull(FEED_TOTAL_BUDGET_MS) {
                    lookupRequests.withPermit {
                        try {
                            request()
                        } catch (e: TmdbHttpStatusException) {
                            responseStatus = e.status
                            throw TmdbRecommendationException(recommendationHttpFailure(e.status))
                        }
                    }
                } ?: throw TmdbRecommendationException(TmdbRecommendationFailure.TIMEOUT)
            Result.success(value)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            val failure = e.toRecommendationFailure()
            AppLog.warning(
                category = "tmdb",
                event = event,
                message = "TMDB title lookup failed",
                attributes = e.recommendationFailureAttributes(failure, responseStatus),
            )
            Result.failure(TmdbRecommendationException(failure))
        }
    }

    /** Mock and custom clients may not set expectSuccess; an error body is never an answer. */
    private fun HttpResponse.requireSuccess() {
        if (status.value !in 200..299) throw TmdbHttpStatusException(status.value)
    }

    private class TmdbHttpStatusException(
        val status: Int,
    ) : Exception("HTTP $status")

    /** Fetch only the score for an exact external ID; no title matching or extra credits request. */
    suspend fun rating(
        mediaType: String,
        id: Int,
    ): Result<MediaRating?> =
        try {
            require(mediaType == "movie" || mediaType == "tv")
            require(id > 0)
            val dto = client.get("$TMDB_BASE/$mediaType/$id").body<TmdbDetailDto>()
            Result.success(dto.voteAverage?.let { MediaRating(RatingSource.Tmdb, it) }?.takeIf { it.valid })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }

    /** Exact TMDB identity; external IDs are used only to fetch independently sourced scores. */
    suspend fun ratingIdentity(
        mediaType: String,
        id: Int,
    ): Pair<MediaRating?, String?> {
        require(mediaType == "movie" || mediaType == "tv")
        require(id > 0)
        val dto =
            client
                .get("$TMDB_BASE/$mediaType/$id") {
                    parameter("append_to_response", "external_ids")
                }.body<RatingIdentityDto>()
        return dto.voteAverage?.let { MediaRating(RatingSource.Tmdb, it) }?.takeIf { it.valid } to
            dto.externalIds.imdbId
    }

    suspend fun detail(
        item: TmdbItem,
        language: String = "zh-CN",
    ): Result<TmdbDetail> =
        try {
            val type = if (item.mediaType == "tv") "tv" else "movie"
            val dto =
                client
                    .get("$TMDB_BASE/$type/${item.id}") {
                        parameter("language", language)
                        parameter("append_to_response", "credits")
                    }.body<TmdbDetailDto>()
            val runtimeMinutes =
                dto.runtime?.takeIf { it > 0 }
                    ?: dto.episodeRunTime.firstOrNull { it > 0 }
            val enriched =
                item.copy(
                    title = dto.title ?: dto.name ?: item.title,
                    overview = dto.overview?.ifBlank { null } ?: item.overview,
                    posterPath = dto.posterPath ?: item.posterPath,
                    backdropPath = dto.backdropPath ?: item.backdropPath,
                    year = (dto.releaseDate ?: dto.firstAirDate)?.take(4)?.ifBlank { null } ?: item.year,
                    releaseDate = (dto.releaseDate ?: dto.firstAirDate)?.ifBlank { null } ?: item.releaseDate,
                    rating = dto.voteAverage?.takeIf { it > 0.0 } ?: item.rating,
                    runtimeMinutes = runtimeMinutes ?: item.runtimeMinutes,
                )
            Result.success(
                TmdbDetail(
                    item = enriched,
                    genres = dto.genres.map { it.name },
                    runtimeMinutes = runtimeMinutes,
                    numberOfSeasons = dto.numberOfSeasons?.takeIf { it > 0 },
                    status = dto.status?.ifBlank { null },
                    tagline = dto.tagline?.ifBlank { null },
                    seasons = dto.seasons,
                    cast =
                        dto.credits.cast
                            .filter { it.name.isNotBlank() }
                            .take(16)
                            .map {
                                TmdbPerson(
                                    id = it.id,
                                    name = it.name,
                                    role = it.character?.ifBlank { null },
                                    profilePath = it.profilePath,
                                )
                            },
                ),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            AppLog.error(
                category = "tmdb",
                event = "detail_failed",
                message = "TMDB detail failed",
                throwable = e,
                attributes = mapOf("mediaType" to item.mediaType),
            )
            Result.failure(EmbyErrorException(e.toError()))
        }

    /**
     * List endpoints do not include runtime. Enrich only the eight titles that the carousel
     * can actually show, keeping the broader recommendation pool and shelves lightweight.
     */
    private suspend fun enrichFeaturedRuntimes(
        home: TmdbHome,
        today: String,
        language: String,
    ): TmdbHome =
        coroutineScope {
            val visible = home.featuredSlidesForDay(today)
            val permits = Semaphore(4)
            val runtimes =
                visible
                    .map { item ->
                        async {
                            val runtime =
                                try {
                                    permits.withPermit { fetchRuntimeMinutes(item, language) }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Throwable) {
                                    null
                                }
                            (item.mediaType to item.id) to runtime
                        }
                    }.awaitAll()
                    .toMap()

            fun TmdbItem.withRuntime(): TmdbItem = copy(runtimeMinutes = runtimes[mediaType to id] ?: runtimeMinutes)
            home.copy(
                featured = home.featured.map { it.withRuntime() },
                rows = home.rows.map { row -> row.copy(items = row.items.map { it.withRuntime() }) },
            )
        }

    private suspend fun fetchRuntimeMinutes(
        item: TmdbItem,
        language: String,
    ): Int? {
        val type = if (item.mediaType == "tv") "tv" else "movie"
        val dto =
            client
                .get("$TMDB_BASE/$type/${item.id}") {
                    parameter("language", language)
                }.body<TmdbDetailDto>()
        return dto.runtime?.takeIf { it > 0 }
            ?: dto.episodeRunTime.firstOrNull { it > 0 }
    }

    /**
     * Shows broadcasting around now, and where each one is in its run.
     *
     * Two queries rather than one because TMDB's popularity ranking is global, and a global
     * ranking of currently-airing television returns almost no 国产剧 — the same reason
     * [home] asks for domestic content separately. `air_date` filters on *episode*
     * broadcast dates, which is what "currently airing" means; `first_air_date` would only
     * find shows that *premiered* in the window and miss every series already in its run.
     *
     * Then one `/tv/{id}` per show for its last and next episode. That is a request per
     * show, so the show list is capped — and it is two points per series, which covers a
     * weekly release but not a drama posting daily. Filling those in needs a season fetch
     * per show, which is not worth quadrupling the request count until the calendar has
     * proved itself.
     */
    private fun CalendarScheduleSeed.toAiringEpisodes(
        source: List<TmdbEpisodeStubDto>,
        fromDate: String,
        toDate: String,
    ): List<AiringEpisode> =
        source
            .mapNotNull { stub ->
                stub.toAiringEpisode(
                    showTmdbId = dto.id,
                    showTitle = showTitle,
                    posterPath = posterPath,
                    origin = origin,
                    // A season payload omits the season number on its episodes; it is the
                    // season that was requested.
                    fallbackSeason = currentSeason,
                    seriesEnded = dto.ended,
                )
            }.filter { it.airDate in fromDate..toDate }

    suspend fun airingCalendar(
        fromDate: String,
        toDate: String,
        language: String = "zh-CN",
        onPreview: (List<AiringEpisode>) -> Unit = {},
    ): Result<List<AiringEpisode>> =
        try {
            coroutineScope {
                val domestic =
                    async {
                        fetch(
                            "/discover/tv",
                            language,
                            "tv",
                            mapOf(
                                "with_origin_country" to "CN",
                                "with_original_language" to "zh",
                                "air_date.gte" to fromDate,
                                "air_date.lte" to toDate,
                                "sort_by" to "popularity.desc",
                                "without_genres" to BLOCKED_GENRES_PARAMETER,
                            ),
                            requireArtwork = false,
                        )
                    }
                val newestDomestic =
                    async {
                        fetch(
                            "/discover/tv",
                            language,
                            "tv",
                            mapOf(
                                "with_origin_country" to "CN",
                                "with_original_language" to "zh",
                                "first_air_date.gte" to fromDate,
                                "first_air_date.lte" to toDate,
                                "sort_by" to "first_air_date.desc",
                                "without_genres" to BLOCKED_GENRES_PARAMETER,
                            ),
                            requireArtwork = false,
                        )
                    }
                val foreign =
                    async {
                        fetch(
                            "/discover/tv",
                            language,
                            "tv",
                            mapOf(
                                "air_date.gte" to fromDate,
                                "air_date.lte" to toDate,
                                "sort_by" to "popularity.desc",
                                "vote_count.gte" to GLOBAL_UPCOMING_MIN_VOTES.toString(),
                                "without_genres" to BLOCKED_GENRES_PARAMETER,
                            ),
                            requireArtwork = false,
                        )
                    }
                // Films, which the calendar had none of. A release date is the same kind of
                // fact as a broadcast date and is the other half of "what's out this week";
                // leaving it out meant the page answered half the question it is opened for.
                val domesticFilms =
                    async {
                        fetch(
                            "/discover/movie",
                            language,
                            "movie",
                            mapOf(
                                "with_origin_country" to "CN",
                                "with_original_language" to "zh",
                                "primary_release_date.gte" to fromDate,
                                "primary_release_date.lte" to toDate,
                                "region" to "CN",
                                "sort_by" to "popularity.desc",
                                "without_genres" to BLOCKED_GENRES_PARAMETER,
                            ),
                            requireArtwork = false,
                        )
                    }
                val foreignFilms =
                    async {
                        fetch(
                            "/discover/movie",
                            language,
                            "movie",
                            mapOf(
                                "primary_release_date.gte" to fromDate,
                                "primary_release_date.lte" to toDate,
                                "sort_by" to "popularity.desc",
                                "vote_count.gte" to GLOBAL_UPCOMING_MIN_VOTES.toString(),
                                "without_genres" to BLOCKED_GENRES_PARAMETER,
                            ),
                            requireArtwork = false,
                        )
                    }
                // A popularity-only page can bury a brand-new drama before it has votes.
                // Premiere order gets first claim, while the currently-airing query keeps
                // established daily/weekly shows in the same discovery pool.
                val domesticShows =
                    interleave(newestDomestic.await(), domestic.await())
                // A Chinese show popular enough to chart globally comes back from both queries;
                // it is domestic, and the foreign list must not claim it a second time.
                val domesticIds = domesticShows.map { it.id }.toSet()
                val shows =
                    prioritizeCalendarShows(
                        domesticShows,
                        foreign.await().filterNot { it.id in domesticIds },
                        CALENDAR_MAX_SHOWS,
                    )

                val domesticFilmResults = domesticFilms.await()
                val domesticFilmIds = domesticFilmResults.map { it.id }.toSet()
                val films =
                    interleave(
                        domesticFilmResults,
                        foreignFilms.await().filterNot { it.id in domesticFilmIds },
                    ).take(CALENDAR_MAX_FILMS)
                        .mapNotNull { film ->
                            film.toAiringFilm(
                                origin =
                                    if (film.id in domesticFilmIds) {
                                        ShowOrigin.Domestic
                                    } else {
                                        ShowOrigin.Foreign
                                    },
                            )
                        }.filter { it.airDate in fromDate..toDate }
                        .distinctBy { it.mediaKey }

                // Fetch the cheap show-level schedule for every title first. It already carries
                // last/next episode and gives the UI a useful first paint; season expansion is a
                // second wave so daily dramas still become complete without blocking the page.
                val scheduledShows =
                    shows
                        .map { show ->
                            async {
                                calendarRequests.withPermit {
                                    val dto = schedule(show.id, language) ?: return@withPermit null
                                    val origin =
                                        if (show.id in domesticIds) {
                                            ShowOrigin.Domestic
                                        } else {
                                            ShowOrigin.Foreign
                                        }
                                    val showTitle = dto.name ?: show.title
                                    val poster = dto.posterPath ?: show.posterPath
                                    val currentSeason = (dto.nextEpisode ?: dto.lastEpisode)?.seasonNumber
                                    CalendarScheduleSeed(
                                        showId = show.id,
                                        dto = dto,
                                        showTitle = showTitle,
                                        posterPath = poster,
                                        origin = origin,
                                        currentSeason = currentSeason,
                                    )
                                }
                            }
                        }.awaitAll()
                        .filterNotNull()

                val lightweightEpisodes =
                    scheduledShows
                        .flatMap { seed ->
                            seed.toAiringEpisodes(
                                listOfNotNull(seed.dto.lastEpisode, seed.dto.nextEpisode),
                                fromDate,
                                toDate,
                            )
                        }.distinctBy { it.mediaKey }
                onPreview(
                    (lightweightEpisodes + films).sortedWith(compareBy({ it.airDate }, { it.showTitle })),
                )

                val episodes =
                    scheduledShows
                        .map { seed ->
                            async {
                                calendarRequests.withPermit {
                                    // A whole season is what a 日更 drama needs: last/next alone leaves
                                    // the days between them blank. This is deliberately the second wave.
                                    val seasonEpisodes =
                                        seed.currentSeason
                                            ?.let { season(seed.showId, it, language) }
                                            ?.episodes
                                            .orEmpty()
                                    // Some TMDB seasons contain named but undated episodes. Fall back to
                                    // the show record unless the season produced usable dated rows.
                                    seed.toAiringEpisodes(seasonEpisodes, fromDate, toDate).ifEmpty {
                                        seed.toAiringEpisodes(
                                            listOfNotNull(seed.dto.lastEpisode, seed.dto.nextEpisode),
                                            fromDate,
                                            toDate,
                                        )
                                    }
                                }
                            }
                        }.awaitAll()
                        .flatten()
                        .distinctBy { it.mediaKey }

                Result.success(
                    (episodes + films).sortedWith(compareBy({ it.airDate }, { it.showTitle })),
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            AppLog.warning(
                category = "tmdb",
                event = "calendar_request_failed",
                message = "TMDB airing calendar request failed",
                throwable = e,
            )
            Result.failure(EmbyErrorException(e.toError()))
        }

    /**
     * Exact broadcast calendar for one series opened from its detail page.
     *
     * The global calendar starts from discovery charts and deliberately caps them, so filtering
     * that result would make a valid but less popular library series appear to have no schedule.
     * This route asks for the series itself and expands only its current/adjacent airing season.
     */
    suspend fun seriesAiringCalendar(
        showId: Int,
        fallbackTitle: String,
        language: String = "zh-CN",
    ): Result<List<AiringEpisode>> =
        try {
            val show =
                client
                    .get("$TMDB_BASE/tv/$showId") { parameter("language", language) }
                    .body<TmdbShowScheduleDto>()
            val title = show.name?.takeIf(String::isNotBlank) ?: fallbackTitle.takeIf(String::isNotBlank)
            requireNotNull(title) { "TMDB series title is missing" }
            val origin = metadataOrigin(show.originCountries)
            val seasonNumbers =
                listOfNotNull(
                    show.lastEpisode?.seasonNumber,
                    show.nextEpisode?.seasonNumber,
                    show.numberOfSeasons,
                ).filter { it > 0 }
                    .distinct()
            val seasonEpisodes =
                coroutineScope {
                    seasonNumbers
                        .map { seasonNumber ->
                            async {
                                calendarRequests.withPermit {
                                    season(showId, seasonNumber, language)
                                        ?.episodes
                                        .orEmpty()
                                        .map { seasonNumber to it }
                                }
                            }
                        }.awaitAll()
                        .flatten()
                }

            fun datedEpisodes(stubs: List<Pair<Int?, TmdbEpisodeStubDto>>): List<AiringEpisode> =
                stubs.mapNotNull { (seasonNumber, stub) ->
                    stub.toAiringEpisode(
                        showTmdbId = show.id,
                        showTitle = title,
                        posterPath = show.posterPath,
                        origin = origin,
                        fallbackSeason = seasonNumber,
                        seriesEnded = show.ended,
                    )
                }

            Result.success(
                (
                    datedEpisodes(seasonEpisodes) +
                        datedEpisodes(listOfNotNull(show.lastEpisode, show.nextEpisode).map { it.seasonNumber to it })
                ).distinctBy { it.seasonNumber to it.episodeNumber }
                    .sortedWith(compareBy({ it.airDate }, { it.seasonNumber }, { it.episodeNumber })),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            AppLog.warning(
                category = "tmdb",
                event = "series_calendar_request_failed",
                message = "TMDB series calendar request failed",
                throwable = e,
                attributes = mapOf("showId" to showId.toString()),
            )
            Result.failure(EmbyErrorException(e.toError()))
        }

    private suspend fun schedule(
        showId: Int,
        language: String,
    ): TmdbShowScheduleDto? =
        try {
            client
                .get("$TMDB_BASE/tv/$showId") { parameter("language", language) }
                .body<TmdbShowScheduleDto>()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // One unreachable show costs its own rows, not the whole calendar.
            AppLog.warning(
                category = "tmdb",
                event = "show_schedule_failed",
                message = "TMDB show schedule request failed",
                throwable = e,
                attributes = mapOf("showId" to showId.toString()),
            )
            null
        }

    /** The default detail episode rail also works for titles not held by a media server. */
    suspend fun detailEpisodes(
        showId: Int,
        seasonNumber: Int,
    ): Result<List<com.yfuse.core.model.Episode>> =
        try {
            val dto =
                client
                    .get("$TMDB_BASE/tv/$showId/season/$seasonNumber") {
                        parameter("language", "zh-CN")
                    }.body<TmdbSeasonDto>()
            Result.success(
                dto.episodes.mapNotNull { episode ->
                    val number = episode.episodeNumber ?: return@mapNotNull null
                    val season = episode.seasonNumber ?: seasonNumber
                    com.yfuse.core.model.Episode(
                        id = "tmdb:$showId/s${season}e$number",
                        name = episode.name?.takeIf(String::isNotBlank) ?: "第 $number 集",
                        indexNumber = number,
                        seasonNumber = season,
                        seasonId = season.toString(),
                        overview = episode.overview,
                        runtimeMinutes = episode.runtime,
                        primaryTag =
                            com.yfuse.core.network.TmdbImages
                                .backdrop(episode.stillPath, "w780"),
                        playedPercentage = null,
                        resumePositionTicks = null,
                        premiereDate = episode.airDate,
                    )
                },
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }

    private suspend fun season(
        showId: Int,
        seasonNumber: Int,
        language: String,
    ): TmdbSeasonDto? =
        try {
            client
                .get("$TMDB_BASE/tv/$showId/season/$seasonNumber") {
                    parameter("language", language)
                }.body<TmdbSeasonDto>()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // Falls back to the show's last and next episode, which is still a calendar.
            AppLog.warning(
                category = "tmdb",
                event = "season_request_failed",
                message = "TMDB season request failed",
                throwable = e,
                attributes = mapOf("showId" to showId.toString()),
            )
            null
        }

    /** A film as a dated calendar row. Its title is the row; it has no coordinate. */
    private fun TmdbItem.toAiringFilm(origin: ShowOrigin): AiringEpisode? {
        val date = releaseDate?.takeIf { it.isNotBlank() } ?: return null
        if (title.isBlank()) return null
        return AiringEpisode(
            showTmdbId = id,
            showTitle = title,
            posterPath = posterPath,
            // Zero rather than null: the field is not optional, and no film has a
            // coordinate, so any constant reads the same. [AiringEpisode.kind] is what the
            // UI actually branches on.
            seasonNumber = 0,
            episodeNumber = 0,
            episodeTitle = null,
            airDate = date,
            origin = origin,
            kind = AiringKind.Movie,
        )
    }

    private fun TmdbEpisodeStubDto.toAiringEpisode(
        showTmdbId: Int,
        showTitle: String,
        posterPath: String?,
        origin: ShowOrigin,
        fallbackSeason: Int? = null,
        seriesEnded: Boolean = false,
    ): AiringEpisode? {
        val date = airDate?.takeIf { it.isNotBlank() } ?: return null
        val season = seasonNumber ?: fallbackSeason ?: return null
        val episode = episodeNumber ?: return null
        if (showTitle.isBlank()) return null
        return AiringEpisode(
            showTmdbId = showTmdbId,
            showTitle = showTitle,
            posterPath = posterPath,
            seasonNumber = season,
            episodeNumber = episode,
            episodeTitle = name?.takeIf { it.isNotBlank() },
            airDate = date,
            origin = origin,
            seriesEnded = seriesEnded,
        )
    }

    private suspend fun fetch(
        path: String,
        language: String,
        fallbackType: String,
        parameters: Map<String, String> = emptyMap(),
        requireArtwork: Boolean = true,
    ): List<TmdbItem> = fetchResult(path, language, fallbackType, parameters, requireArtwork).getOrDefault(emptyList())

    /** One of the sixteen feeds the home page is assembled from; rows name them, never indexes. */
    private enum class HomeFeed {
        PopularMovies,
        PopularShows,
        NowMovies,
        NowShows,
        UpcomingMovies,
        UpcomingShows,
        CnPopularMovies,
        CnPopularShows,
        CnNowMovies,
        CnNowShows,
        CnUpcomingMovies,
        CnUpcomingShows,
        LatestMovies,
        LatestShows,
        CnLatestMovies,
        CnLatestShows,
        ;

        companion object {
            val popularFeeds = listOf(PopularMovies, PopularShows, CnPopularMovies, CnPopularShows)
            val latestFeeds = listOf(LatestMovies, LatestShows, CnLatestMovies, CnLatestShows)
            val nowPlayingFeeds = listOf(NowMovies, NowShows, CnNowMovies, CnNowShows)
            val upcomingFeeds = listOf(UpcomingMovies, UpcomingShows, CnUpcomingMovies, CnUpcomingShows)
        }
    }

    private data class HomeFeedRequest(
        val feed: HomeFeed,
        val path: String,
        val mediaType: String,
        val parameters: Map<String, String> = emptyMap(),
    )

    private fun homeFeedRequests(
        today: String,
        recentStart: String,
        currentYear: Int,
        nextYearEnd: String,
    ): List<HomeFeedRequest> {
        val domestic =
            mapOf(
                "with_origin_country" to "CN",
                "with_original_language" to "zh",
                "sort_by" to "popularity.desc",
                "vote_count.gte" to DOMESTIC_MIN_VOTES.toString(),
                "without_genres" to BLOCKED_GENRES_PARAMETER,
            )
        val chineseOrigin =
            mapOf(
                "with_origin_country" to CHINESE_ORIGIN_COUNTRIES_PARAMETER,
                "with_original_language" to "zh",
            )
        val movieWindow =
            mapOf(
                "without_genres" to BLOCKED_GENRES_PARAMETER,
                "include_adult" to "false",
                "include_video" to "false",
            )
        val showWindow = mapOf("without_genres" to BLOCKED_GENRES_PARAMETER, "include_adult" to "false")
        val upcomingMovie = mapOf("primary_release_date.gte" to today, "primary_release_date.lte" to nextYearEnd)
        val upcomingShow = mapOf("first_air_date.gte" to today, "first_air_date.lte" to nextYearEnd)
        val recentMovie = mapOf("primary_release_date.gte" to recentStart, "primary_release_date.lte" to today)
        val recentShow = mapOf("first_air_date.gte" to recentStart, "first_air_date.lte" to today)
        return listOf(
            HomeFeedRequest(HomeFeed.PopularMovies, "/movie/popular", "movie"),
            HomeFeedRequest(HomeFeed.PopularShows, "/tv/popular", "tv"),
            HomeFeedRequest(HomeFeed.NowMovies, "/movie/now_playing", "movie"),
            HomeFeedRequest(HomeFeed.NowShows, "/tv/airing_today", "tv"),
            // `/movie/upcoming` is region-relative and can return dates that have already
            // passed locally. Discover gives this shelf an explicit future window instead.
            HomeFeedRequest(
                HomeFeed.UpcomingMovies,
                "/discover/movie",
                "movie",
                upcomingMovie + mapOf("sort_by" to "popularity.desc") + movieWindow,
            ),
            HomeFeedRequest(
                HomeFeed.UpcomingShows,
                "/discover/tv",
                "tv",
                upcomingShow + mapOf("sort_by" to "popularity.desc") + showWindow,
            ),
            HomeFeedRequest(HomeFeed.CnPopularMovies, "/discover/movie", "movie", domestic),
            HomeFeedRequest(HomeFeed.CnPopularShows, "/discover/tv", "tv", domestic),
            HomeFeedRequest(
                HomeFeed.CnNowMovies,
                "/discover/movie",
                "movie",
                mapOf(
                    "with_origin_country" to "CN",
                    "with_original_language" to "zh",
                    "primary_release_year" to currentYear.toString(),
                    "primary_release_date.lte" to today,
                    "region" to "CN",
                ) + domestic,
            ),
            HomeFeedRequest(
                HomeFeed.CnNowShows,
                "/discover/tv",
                "tv",
                mapOf(
                    "with_origin_country" to "CN",
                    "with_original_language" to "zh",
                    "first_air_date_year" to currentYear.toString(),
                    "first_air_date.lte" to today,
                ) + domestic,
            ),
            HomeFeedRequest(
                HomeFeed.CnUpcomingMovies,
                "/discover/movie",
                "movie",
                chineseOrigin + upcomingMovie + mapOf("sort_by" to "popularity.desc") + movieWindow,
            ),
            HomeFeedRequest(
                HomeFeed.CnUpcomingShows,
                "/discover/tv",
                "tv",
                chineseOrigin + upcomingShow + mapOf("sort_by" to "popularity.desc") + showWindow,
            ),
            HomeFeedRequest(
                HomeFeed.LatestMovies,
                "/discover/movie",
                "movie",
                recentMovie + mapOf("sort_by" to "primary_release_date.desc") + movieWindow,
            ),
            HomeFeedRequest(
                HomeFeed.LatestShows,
                "/discover/tv",
                "tv",
                recentShow + mapOf("sort_by" to "first_air_date.desc") + showWindow,
            ),
            HomeFeedRequest(
                HomeFeed.CnLatestMovies,
                "/discover/movie",
                "movie",
                chineseOrigin + recentMovie + mapOf("sort_by" to "primary_release_date.desc") + movieWindow,
            ),
            HomeFeedRequest(
                HomeFeed.CnLatestShows,
                "/discover/tv",
                "tv",
                chineseOrigin + recentShow + mapOf("sort_by" to "first_air_date.desc") + showWindow,
            ),
        )
    }

    private suspend fun fetchResult(
        path: String,
        language: String,
        fallbackType: String,
        parameters: Map<String, String> = emptyMap(),
        requireArtwork: Boolean = true,
    ): Result<List<TmdbItem>> {
        var responseStatus: Int? = null
        return try {
            // Include permit wait in the deadline so an unreachable host cannot turn
            // sixteen feeds into three consecutive full-length timeout waves.
            val response =
                withTimeoutOrNull(FEED_TOTAL_BUDGET_MS) {
                    feedRequests.withPermit {
                        val response =
                            client.get("$TMDB_BASE$path") {
                                parameter("language", language)
                                parameters.forEach { (name, value) -> parameter(name, value) }
                            }
                        // Mock/custom clients may not install expectSuccess; an error JSON is
                        // never a successful empty catalogue, regardless of that client setting.
                        val status = response.status.value
                        responseStatus = status
                        if (status !in 200..299) {
                            throw TmdbRecommendationException(recommendationHttpFailure(status))
                        }
                        response.body<TmdbFeedDto>()
                    }
                } ?: throw TmdbRecommendationException(TmdbRecommendationFailure.TIMEOUT)
            Result.success(
                response.results
                    .map { it.toItem(fallbackType) }
                    .filter { it.title.isNotBlank() }
                    .filter { !requireArtwork || it.posterPath != null || it.backdropPath != null },
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            val failure = e.toRecommendationFailure()
            AppLog.warning(
                category = "tmdb",
                event = "feed_request_failed",
                message = "TMDB feed request failed: $path",
                attributes = e.recommendationFailureAttributes(failure, responseStatus),
            )
            // Stays local to this shelf on purpose. These run as siblings under one
            // `coroutineScope`, so rethrowing here cancels every feed that *did* answer —
            // one unreachable shelf would take the whole screen down with it. Whether TMDB
            // is reachable at all is a question about the set, and `home` answers it.
            Result.failure(TmdbRecommendationException(failure))
        }
    }

    private fun Throwable.recommendationFailureAttributes(
        failure: TmdbRecommendationFailure,
        responseStatus: Int? = null,
    ): Map<String, String> {
        val types = mutableListOf<String>()
        var status = responseStatus
        var current: Throwable? = this
        repeat(8) {
            val error = current ?: return@repeat
            types += error::class.simpleName ?: "Throwable"
            if (status == null && error is ResponseException) status = error.response.status.value
            current = error.cause
        }
        return mapOf(
            "failure" to failure.name,
            "status" to (status?.toString() ?: "none"),
            "exceptionTypes" to types.joinToString(" > "),
        )
    }

    private fun recommendationHttpFailure(status: Int): TmdbRecommendationFailure =
        when (status) {
            401 -> TmdbRecommendationFailure.AUTHORIZATION
            403 -> TmdbRecommendationFailure.ACCESS_DENIED
            429 -> TmdbRecommendationFailure.RATE_LIMITED
            else -> TmdbRecommendationFailure.SERVICE
        }

    private fun Throwable.toRecommendationFailure(): TmdbRecommendationFailure {
        var current: Throwable? = this
        // Transport engines can wrap timeout/serialization exceptions. Bound the walk so
        // a vendor exception with an invalid cause chain cannot stall failure reporting.
        repeat(8) {
            val error = current ?: return TmdbRecommendationFailure.NETWORK
            when (error) {
                is TmdbRecommendationException -> return error.failure
                is ResponseException -> return recommendationHttpFailure(error.response.status.value)
                is HttpRequestTimeoutException,
                is ConnectTimeoutException,
                is SocketTimeoutException,
                -> return TmdbRecommendationFailure.TIMEOUT
                is SerializationException,
                is ContentConvertException,
                is NoTransformationFoundException,
                -> return TmdbRecommendationFailure.INVALID_RESPONSE
            }
            current = error.cause
        }
        return TmdbRecommendationFailure.NETWORK
    }

    private fun interleave(
        first: List<TmdbItem>,
        second: List<TmdbItem>,
    ): List<TmdbItem> =
        buildList {
            repeat(maxOf(first.size, second.size)) { index ->
                first.getOrNull(index)?.let(::add)
                second.getOrNull(index)?.let(::add)
            }
        }.distinctBy { "${it.mediaType}:${it.id}" }

    /** Keep the Chinese calendar useful without allowing the global popularity page to evict it. */
    private fun prioritizeCalendarShows(
        domestic: List<TmdbItem>,
        foreign: List<TmdbItem>,
        limit: Int,
    ): List<TmdbItem> {
        if (limit <= 0) return emptyList()
        val domesticBudget = (limit * 2 / 3).coerceAtLeast(1)
        val selectedDomestic = domestic.take(domesticBudget)
        val selectedForeign = foreign.take(limit - selectedDomestic.size)
        return (selectedDomestic + selectedForeign + domestic.drop(selectedDomestic.size))
            .distinctBy { "${it.mediaType}:${it.id}" }
            .take(limit)
    }

    private fun List<TmdbItem>.eligibleCatalogItems(): List<TmdbItem> =
        filter { item -> item.genreIds.none(BLOCKED_GENRE_IDS::contains) }

    private fun List<TmdbItem>.trustedDomesticItems(): List<TmdbItem> =
        eligibleCatalogItems().filter { item ->
            item.originalLanguage == "zh" &&
                item.voteCount >= DOMESTIC_MIN_VOTES &&
                item.popularity >= DOMESTIC_MIN_POPULARITY
        }

    /** Inserts one domestic title for every two global entries, then removes duplicates. */
    private fun integrateDomestic(
        global: List<TmdbItem>,
        domestic: List<TmdbItem>,
    ): List<TmdbItem> =
        buildList {
            var domesticIndex = 0
            global.forEachIndexed { index, item ->
                if (index % 2 == 0) {
                    domestic.getOrNull(domesticIndex++)?.let(::add)
                }
                add(item)
            }
            while (domesticIndex < domestic.size) {
                add(domestic[domesticIndex++])
            }
        }.distinctBy { "${it.mediaType}:${it.id}" }

    private fun Throwable.toError(): EmbyError =
        when (this) {
            is ResponseException ->
                when (response.status.value) {
                    401 -> EmbyError.Unauthorized
                    404 -> EmbyError.NotFound
                    in 500..599 -> EmbyError.Server(response.status.value)
                    else -> EmbyError.Unknown("HTTP ${response.status.value}")
                }
            else -> EmbyError.Network
        }

    private companion object {
        val BLOCKED_GENRE_IDS = setOf(99, 10763, 10764, 10767)
        val BLOCKED_GENRES_PARAMETER = BLOCKED_GENRE_IDS.joinToString(",")
        const val CHINESE_ORIGIN_COUNTRIES_PARAMETER = "CN|HK|TW"
        const val DOMESTIC_MIN_VOTES = 10
        const val DOMESTIC_MIN_POPULARITY = 3.0
        const val RECENT_RELEASE_DAYS = 30

        /** Calendar discovery still needs to bound the number of shows it expands. */
        const val GLOBAL_UPCOMING_MIN_VOTES = 3

        /** Three weeks of daily picks before one repeats. */
        const val FEATURED_POOL = 21

        /** One `/tv/{id}` request each, so the list is capped rather than unbounded. */
        const val CALENDAR_MAX_SHOWS = 24

        /**
         * Comfortably inside TMDB's published allowance while still refreshing the calendar
         * in a couple of rounds rather than one at a time.
         */
        const val CALENDAR_REQUEST_CONCURRENCY = 6
        const val FEED_REQUEST_CONCURRENCY = 6
        const val LOOKUP_REQUEST_CONCURRENCY = 4
        const val FEED_TOTAL_BUDGET_MS = 20_000L
        const val FEATURED_ENRICHMENT_BUDGET_MS = 2_000L

        /**
         * Fewer than the shows, because a film is one row and a 日更 drama is fourteen.
         * Matching the show budget would make the calendar mostly cinema listings.
         */
        const val CALENDAR_MAX_FILMS = 12
    }
}
