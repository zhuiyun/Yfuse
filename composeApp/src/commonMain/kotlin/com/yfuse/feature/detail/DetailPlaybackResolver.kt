package com.yfuse.feature.detail

import com.yfuse.core.data.EmbyRepository
import com.yfuse.core.model.Episode
import com.yfuse.core.model.MediaDetail
import com.yfuse.core.model.MediaServerKind
import com.yfuse.core.model.SavedServer
import com.yfuse.core.model.Season
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull

internal class DetailPlaybackResolver(
    private val repo: EmbyRepository,
) {
    private val seriesCatalogLoader = SeriesCatalogLoader(repo)

    // Keep the history target scoped to this detail page, never to the shared repository.
    private var historyEpisode: Pair<SavedServer, MediaDetail>? = null

    suspend fun historyDetailId(
        server: SavedServer,
        itemId: String,
    ): String {
        historyEpisode = null

        suspend fun lookup(id: String) =
            repo.cachedItemDetail(server, id)
                ?: repo.itemDetail(server, id, false, false).getOrNull()

        val episode = lookup(itemId)?.takeIf { it.type == "Episode" } ?: return itemId
        val parent = episode.seriesId?.takeIf { it.isNotBlank() && it != itemId } ?: return itemId
        val series = lookup(parent)?.takeIf { it.type == "Series" && it.id == parent } ?: return itemId
        historyEpisode = server to episode
        return series.id
    }

    fun resumeEpisode(
        server: SavedServer,
        seriesId: String,
    ): MediaDetail? =
        historyEpisode?.takeIf { it.first == server && it.second.seriesId == seriesId }?.second
            ?: repo.cachedResumeEpisode(server, seriesId)

    /** The series this detail belongs to, if any. */
    fun seriesIdOf(detail: MediaDetail): String? =
        when (detail.type) {
            "Series" -> detail.id
            "Episode" -> detail.seriesId
            else -> null
        }

    /**
     * Resolves only the concrete item required to start playback. Season and episode
     * lists are useful detail-page enrichment, but a slow catalog endpoint must not
     * keep the play button spinning after its target is already known.
     */
    suspend fun resolveInitialPlaybackSelection(
        server: SavedServer,
        sourceDetail: MediaDetail,
    ): Result<ResolvedPlaybackSelection> =
        cancellableResult {
            if (sourceDetail.type != "Series") {
                val targetDetail =
                    if (server.kind != MediaServerKind.Plex) {
                        repo.playbackItemDetail(server, sourceDetail.id).getOrThrow()
                    } else {
                        // Plex ignores the lightweight-field flag and already returned its
                        // playback metadata with the first request.
                        sourceDetail
                    }
                return@cancellableResult ResolvedPlaybackSelection(
                    server = server,
                    sourceDetail = sourceDetail,
                    target = targetDetail,
                    positionTicks =
                        targetDetail.resumePositionTicks
                            ?: sourceDetail.resumePositionTicks
                            ?: 0L,
                )
            }

            resumeEpisode(server, sourceDetail.id)?.let { target ->
                val playableTarget =
                    if (target.versions.isNotEmpty()) {
                        target
                    } else {
                        repo.playbackItemDetail(server, target.id).getOrThrow()
                    }
                return@cancellableResult ResolvedPlaybackSelection(
                    server,
                    sourceDetail,
                    playableTarget,
                    target.resumePositionTicks ?: playableTarget.resumePositionTicks ?: 0L,
                )
            }
            val resolution = repo.resolveDetailPlayTarget(server, sourceDetail).getOrThrow()
            val targetDetail =
                repo
                    .playbackItemDetail(server, resolution.target.itemId)
                    .getOrThrow()
            ResolvedPlaybackSelection(
                server = server,
                sourceDetail = sourceDetail,
                target = targetDetail,
                positionTicks = resolution.target.startPositionTicks,
            )
        }

    suspend fun resolvePlaybackSelection(
        server: SavedServer,
        sourceDetail: MediaDetail,
        preferredEpisode: EpisodeCoordinate?,
        preferredPlaybackItemId: String? = null,
    ): Result<ResolvedPlaybackSelection> =
        cancellableResult {
            if (sourceDetail.type != "Series") {
                if (preferredEpisode?.episodeNumber != null &&
                    (
                        sourceDetail.type != "Episode" ||
                            sourceDetail.seasonNumber != preferredEpisode.seasonNumber ||
                            sourceDetail.episodeNumber != preferredEpisode.episodeNumber
                    )
                ) {
                    throw EpisodeUnavailableException(preferredEpisode.seasonNumber, preferredEpisode.episodeNumber)
                }
                val catalog =
                    seriesIdOf(sourceDetail)?.let { seriesId ->
                        loadSeriesCatalog(server, seriesId, sourceDetail, allEpisodes = null)
                    }
                return@cancellableResult ResolvedPlaybackSelection(
                    server = server,
                    sourceDetail = sourceDetail,
                    target = sourceDetail,
                    positionTicks = sourceDetail.resumePositionTicks ?: 0L,
                    seasons = catalog?.seasons.orEmpty(),
                    selectedSeasonId = catalog?.selectedSeasonId,
                    episodes = catalog?.episodes.orEmpty(),
                )
            }

            if (preferredPlaybackItemId != null) {
                val targetDetail =
                    repo
                        .itemDetail(
                            server,
                            preferredPlaybackItemId,
                            includeInheritedPeople = false,
                        ).getOrThrow()
                if (targetDetail.type != "Episode" || targetDetail.seriesId != sourceDetail.id) {
                    throw EpisodeUnavailableException(
                        seasonNumber = targetDetail.seasonNumber,
                        episodeNumber = targetDetail.episodeNumber,
                    )
                }
                val catalog =
                    loadSeriesCatalog(
                        server = server,
                        seriesId = sourceDetail.id,
                        target = targetDetail,
                        allEpisodes = null,
                    )
                return@cancellableResult ResolvedPlaybackSelection(
                    server = server,
                    sourceDetail = sourceDetail,
                    target = targetDetail,
                    positionTicks = targetDetail.resumePositionTicks ?: 0L,
                    seasons = catalog.seasons,
                    selectedSeasonId = catalog.selectedSeasonId,
                    episodes = catalog.episodes,
                )
            }

            var allEpisodes =
                preferredEpisode?.let {
                    // Failure is not the same as "this server lacks the episode". Treating both
                    // as an empty list silently selected NextUp and bypassed the retry policy.
                    repo
                        .episodes(
                            server = server,
                            seriesId = sourceDetail.id,
                            seasonId = null,
                            includeMediaSources = true,
                        ).getOrThrow()
                }
            val resolvedTarget =
                if (preferredEpisode != null) {
                    val matchedEpisode =
                        allEpisodes?.firstOrNull { episode ->
                            episode.seasonNumber == preferredEpisode.seasonNumber &&
                                episode.indexNumber == preferredEpisode.episodeNumber
                        } ?: throw EpisodeUnavailableException(
                            seasonNumber = preferredEpisode.seasonNumber,
                            episodeNumber = preferredEpisode.episodeNumber,
                        )
                    com.yfuse.core.model.PlayTarget(
                        matchedEpisode.id,
                        matchedEpisode.resumePositionTicks ?: 0L,
                    )
                } else {
                    val resolution = repo.resolvePlayTargetWithEpisodes(server, sourceDetail).getOrThrow()
                    allEpisodes = resolution.episodes
                    resolution.target
                }
            val targetDetail =
                repo
                    .itemDetail(
                        server,
                        resolvedTarget.itemId,
                        includeInheritedPeople = false,
                    ).getOrThrow()
            val catalog =
                loadSeriesCatalog(
                    server = server,
                    seriesId = sourceDetail.id,
                    target = targetDetail,
                    allEpisodes = allEpisodes,
                )
            ResolvedPlaybackSelection(
                server = server,
                sourceDetail = sourceDetail,
                target = targetDetail,
                positionTicks = resolvedTarget.startPositionTicks,
                seasons = catalog.seasons,
                selectedSeasonId = catalog.selectedSeasonId,
                episodes = catalog.episodes,
            )
        }

    /** Load the visible cards without waiting for every episode's files and tracks. */
    suspend fun loadInitialEpisodeDirectory(
        server: SavedServer,
        seriesId: String,
        target: MediaDetail,
        onKnownSeason: (SeriesCatalog) -> Unit,
    ): SeriesCatalog =
        coroutineScope {
            val preferredNumber = target.seasonNumber ?: 1
            // Emby and Jellyfin can read a single season by number before its id is known.
            // Plex would fetch allLeaves for this query, so use its season id instead.
            val byNumber =
                if (server.kind == MediaServerKind.Plex) {
                    null
                } else {
                    async {
                        val rows =
                            repo
                                .episodes(
                                    server,
                                    seriesId,
                                    seasonId = null,
                                    seasonNumber = preferredNumber,
                                ).getOrNull()
                        val seasonId = rows?.firstOrNull()?.seasonId
                        if (target.seasonNumber != null &&
                            !seasonId.isNullOrBlank() &&
                            rows != null &&
                            rows.all { it.seasonId == seasonId && it.seasonNumber == preferredNumber } &&
                            rows.any { it.id == target.id }
                        ) {
                            val season = Season(seasonId, "第 $preferredNumber 季", preferredNumber, posterTag = null)
                            onKnownSeason(SeriesCatalog(listOf(season), seasonId, rows))
                        }
                        rows
                    }
                }
            val seasons = repo.seasons(server, seriesId).getOrThrow()
            val selected = seasons.firstOrNull { it.indexNumber == target.seasonNumber } ?: seasons.firstOrNull()
            val numbered =
                if (selected != null && selected.indexNumber == preferredNumber) {
                    // Once the real season id is known, a stalled numeric lookup must not hold the rail.
                    withTimeoutOrNull(2_000L) { byNumber?.await() }?.takeIf { rows ->
                        rows.isNotEmpty() && rows.all { it.seasonId == selected.id }
                    }
                } else {
                    null
                }
            byNumber?.cancel()
            val episodes = numbered ?: repo.episodes(server, seriesId, selected?.id).getOrThrow()
            SeriesCatalog(seasons, selected?.id, episodes)
        }

    suspend fun loadSeriesCatalog(
        server: SavedServer,
        seriesId: String,
        target: MediaDetail,
        allEpisodes: List<Episode>?,
    ): SeriesCatalog = seriesCatalogLoader.load(server, seriesId, target, allEpisodes)
}
