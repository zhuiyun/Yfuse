package com.yfuse.feature.history

import androidx.compose.runtime.Immutable
import com.yfuse.core.ducklog.DucklogResumeCache
import com.yfuse.core.model.MediaDetail
import com.yfuse.core.model.SavedServer
import com.yfuse.core.model.TmdbItem
import com.yfuse.core.personal.LocalViewingSession
import com.yfuse.core.personal.PersonalAccessPolicy
import com.yfuse.core.personal.PersonalCollection
import com.yfuse.core.personal.PersonalEntry
import com.yfuse.core.personal.PersonalMediaRef
import com.yfuse.core.personal.transientHistoryStamp
import com.yfuse.core.sync.parseEpisodeWatchKey
import com.yfuse.core.sync.playback.PlaybackStateRecord
import com.yfuse.core.trakt.TrackingService
import com.yfuse.core.trakt.traktMedia

internal data class PlaybackHistoryMetadataKey(
    val scopeToken: String,
    val serverId: String,
    val itemId: String,
)

@Immutable
internal data class PlaybackHistoryMetadata(
    val item: MediaDetail,
    val series: MediaDetail?,
    val complete: Boolean = true,
)

@Immutable
internal data class PlaybackHistoryRow(
    val entry: PersonalEntry,
    val session: LocalViewingSession?,
    val server: SavedServer?,
    val metadata: PlaybackHistoryMetadata? = null,
    val metadataLoaded: Boolean = false,
    val mergedEntries: List<PersonalEntry> = listOf(entry),
    val pause: DucklogResumeCache.Point? = null,
    val artwork: TmdbItem? = null,
) {
    val watchedAt: Long get() = pause?.time ?: entry.watchedAtEpochMs
    val resumeMs: Long get() = pause?.let { (durationMs * (it.percent / 100.0)).toLong() } ?: entry.positionMs
    val title: String get() =
        session?.seriesTitle?.takeIf(String::isNotBlank)
            ?: metadata?.series?.title ?: metadata?.item?.seriesName?.takeIf(String::isNotBlank) ?: artwork?.title
            ?: entry.media.title
    val overview: String? get() =
        metadata?.series?.overview?.takeIf(String::isNotBlank)
            ?: metadata?.item?.overview?.takeIf(String::isNotBlank)
    val durationMs: Long get() =
        entry.durationMs.takeIf { it > 0 }
            ?: metadata
                ?.item
                ?.runtimeTicks
                ?.let { it / 10_000 }
                ?.coerceAtLeast(0L) ?: 0L
    val episodeLabel: String?
        get() {
            val coordinate = parseEpisodeWatchKey(entry.media.mediaKey)
            val episode =
                session?.episodeNumber ?: metadata?.item?.episodeNumber ?: coordinate?.episodeNumber ?: return null
            val season = session?.seasonNumber ?: metadata?.item?.seasonNumber ?: coordinate?.seasonNumber
            return (season?.let { "第 $it 季 · " }.orEmpty()) + "第 $episode 集"
        }
    val progress: Float
        get() =
            when {
                entry.completed -> 1f
                pause != null -> (pause.percent / 100.0).toFloat()
                durationMs > 0 -> (entry.positionMs.toDouble() / durationMs).toFloat().coerceIn(0f, 1f)
                else -> 0f
            }
}

internal fun PlaybackHistoryRow.catalogItem(): TmdbItem? {
    val media = entry.media
    val type =
        when (media.mediaType.lowercase()) {
            "movie" -> "movie"
            "series", "tv", "episode" -> "tv"
            else -> return null
        }
    // An episode TMDB id cannot be used to open or illustrate the parent show.
    val id =
        if (media.mediaType.equals("episode", true)) {
            val series = parseEpisodeWatchKey(media.mediaKey)?.seriesKey
            series?.takeIf { it.startsWith("tmdb:") }?.substringAfter(':')?.toIntOrNull()
        } else {
            media.tmdbId
        }
    return TmdbItem(
        id = id?.takeIf { it > 0 } ?: return null,
        title = media.title,
        overview = null,
        posterPath = media.posterPath,
        backdropPath = null,
        year = media.year?.toString(),
        mediaType = type,
        rating = null,
    )
}

internal fun playbackHistoryServer(
    media: PersonalMediaRef,
    servers: List<SavedServer>,
): SavedServer? =
    servers.firstOrNull { it.id == media.serverId }
        ?: servers.firstOrNull { media.serverId in it.previousIds }

/** One card per series, keeping the latest episode's source, detail target and progress together. */
internal fun playbackHistoryRows(
    entries: List<PersonalEntry>,
    sessions: List<LocalViewingSession>,
    servers: List<SavedServer>,
    policy: PersonalAccessPolicy,
    metadataByItem: Map<Pair<String, String>, PlaybackHistoryMetadata?> = emptyMap(),
    ducklog: DucklogResumeCache.Snapshot? = null,
    pending: Map<String, PersonalEntry> = emptyMap(),
    progressForItem: (serverId: String, itemId: String) -> PlaybackStateRecord? = { _, _ -> null },
): List<PlaybackHistoryRow> {
    val metadata =
        sessions
            .sortedByDescending { it.lastWatchedAtEpochMs }
            .distinctBy { it.media.serverId to it.media.serverItemId }
            .associateBy { it.media.serverId to it.media.serverItemId }
    val points = ducklog?.takeIf { !policy.child && it.current() }?.positions.orEmpty()
    val matched = mutableSetOf<DucklogResumeCache.Point>()
    val rows =
        entries
            .filter { it.profileId == policy.profileId && it.collection == PersonalCollection.History }
            .mapNotNull { entry ->
                val server = playbackHistoryServer(entry.media, servers)
                val key = server?.let { origin -> entry.media.serverItemId?.let { origin.id to it } }
                val progress =
                    key?.takeIf { policy.allowsServer(it.first) }?.let { (serverId, itemId) ->
                        progressForItem(serverId, itemId)?.takeIf {
                            it.profileId == entry.profileId && it.serverId == serverId && it.serverItemId == itemId
                        }
                    }
                val pause =
                    if (points.isEmpty()) {
                        null
                    } else {
                        val kind = entry.media.mediaType.lowercase()
                        val aliases =
                            entry.media
                                .traktMedia(TrackingService.Ducklog)
                                ?.aliases()
                                .orEmpty() +
                                (progress?.aliases.orEmpty() + listOfNotNull(progress?.mediaKey)).map { "$kind:$it" } +
                                entry.media.identity
                        aliases.mapNotNull(points::get).also { matched.addAll(it) }.maxByOrNull { it.time }
                    }
                val resolvedServerId = server?.id ?: entry.media.serverId
                if (entry.deleted ||
                    pending[entry.identity]?.stamp == entry.stamp ||
                    resolvedServerId?.let(policy::allowsServer) == false
                ) {
                    return@mapNotNull null
                }
                val session =
                    entry.media.serverItemId?.takeIf(String::isNotBlank)?.let { itemId ->
                        metadata[entry.media.serverId to itemId] ?: metadata[resolvedServerId to itemId]
                    }
                val projectedEntry =
                    progress?.let {
                        entry.copy(
                            positionMs = it.positionMs.coerceAtLeast(0L),
                            durationMs = it.durationMs.takeIf { duration -> duration > 0L } ?: entry.durationMs,
                            completed = it.played,
                        )
                    } ?: entry
                PlaybackHistoryRow(
                    projectedEntry,
                    session,
                    server,
                    key?.let(metadataByItem::get),
                    key != null && metadataByItem.containsKey(key),
                    pause =
                        pause?.takeIf {
                            !projectedEntry.completed &&
                                (progress == null || progress.positionMs > 0) &&
                                it.time > maxOf(entry.watchedAtEpochMs, progress?.lastPlayedAtEpochMs ?: 0L)
                        },
                )
            }.toMutableList()
    for (point in points.values.distinct()) {
        if (point in matched || point.media.title.isBlank() || point.aliases.any { points[it] != point }) continue
        val remote =
            PersonalEntry(
                policy.profileId,
                PersonalCollection.History,
                point.media,
                transientHistoryStamp,
                watchedAtEpochMs = point.time,
            )
        if (remote.identity !in pending) rows.add(PlaybackHistoryRow(remote, null, null, pause = point))
    }
    rows.sortWith(compareByDescending<PlaybackHistoryRow> { it.watchedAt }.thenByDescending { it.entry.stamp })

    // Several providers can identify a show. Joining aliases also merges groups connected by
    // an older record, while the newest row retains the exact server and episode to open.
    val parents = IntArray(rows.size) { it }

    fun root(index: Int): Int {
        var current = index
        while (parents[current] != current) {
            parents[current] = parents[parents[current]]
            current = parents[current]
        }
        return current
    }
    val owners = mutableMapOf<String, Int>()
    rows.forEachIndexed { index, row ->
        row.workKeys().forEach { key ->
            val other = owners.getOrPut(key) { index }
            val a = root(index)
            val b = root(other)
            parents[maxOf(a, b)] = minOf(a, b)
        }
    }
    val groups = mutableMapOf<Int, MutableList<PersonalEntry>>()
    rows.forEachIndexed { index, row ->
        groups.getOrPut(root(index)) { mutableListOf() }.add(row.entry)
    }
    return rows.mapIndexedNotNull { index, row ->
        if (root(index) == index) {
            row.copy(mergedEntries = groups[index].orEmpty().ifEmpty { listOf(row.entry) })
        } else {
            null
        }
    }
}

private fun PlaybackHistoryRow.workKeys(): Set<String> {
    val media = entry.media
    val episode =
        media.mediaType.equals("episode", true) || session?.isEpisode == true || metadata?.item?.seriesId != null
    val series = episode || media.mediaType.lowercase() in setOf("series", "tv")
    val normalizedTitle = title.normalizedHistoryTitleKey()
    val serverScope = server?.id ?: media.serverId
    if (!series) {
        return buildSet {
            add(media.identity)
            media.mediaKey.externalSeriesKey()?.let { add("movie-provider:$it") }
            metadata?.item?.providerIds?.forEach { (provider, id) ->
                "$provider:$id".externalSeriesKey()?.let { add("movie-provider:$it") }
            }
            if (normalizedTitle != null && !serverScope.isNullOrBlank()) {
                val yearSuffix = media.year?.let { ":$it" }.orEmpty()
                add("movie-server-title:$serverScope:$normalizedTitle$yearSuffix")
            }
        }
    }
    return buildSet {
        add("series-item:${media.identity}")
        val providerKey = if (episode) parseEpisodeWatchKey(media.mediaKey)?.seriesKey else media.mediaKey
        providerKey?.externalSeriesKey()?.let { add("series-provider:$it") }
        session
            ?.seriesKey
            ?.removePrefix("provider:")
            ?.externalSeriesKey()
            ?.let { add("series-provider:$it") }
        session?.seriesKey?.takeIf { it.startsWith("server:") }?.let { add(it) }
        metadata?.series?.providerIds?.forEach { (provider, id) ->
            "$provider:$id".externalSeriesKey()?.let { add("series-provider:$it") }
        }
        val seriesItemId = if (episode) metadata?.item?.seriesId ?: session?.posterItemId else media.serverItemId
        if (!seriesItemId.isNullOrBlank() && !media.serverId.isNullOrBlank()) {
            add("series-server:${server?.id ?: media.serverId}:$seriesItemId")
        }
        // Merge duplicate rows of the same show on the same server immediately on first render
        // (before async Emby metadata arrives), without falsely merging unrelated local-only
        // shows across different servers that lack shared provider IDs.
        if (normalizedTitle != null && !serverScope.isNullOrBlank()) {
            val yearSuffix = media.year?.let { ":$it" }.orEmpty()
            add("series-server-title:$serverScope:$normalizedTitle$yearSuffix")
        }
    }
}

private val GenericEpisodeOnlyRegex = Regex("""^(第\s*\d+\s*集|ep?\s*\d+|s\d+\s*e\d+)$""", RegexOption.IGNORE_CASE)

private fun String.normalizedHistoryTitleKey(): String? {
    val cleaned =
        trim()
            .lowercase()
            .replace(Regex("""\s+"""), " ")
    if (cleaned.isEmpty() || GenericEpisodeOnlyRegex.matches(cleaned)) return null
    return cleaned
}

private fun String.externalSeriesKey(): String? =
    trim().lowercase().takeIf {
        it.substringBefore(':') in setOf("tmdb", "tvdb", "imdb") && it.substringAfter(':', "").isNotBlank()
    }
