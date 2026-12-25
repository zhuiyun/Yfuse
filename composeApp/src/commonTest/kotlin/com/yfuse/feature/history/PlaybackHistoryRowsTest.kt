package com.yfuse.feature.history

import com.russhwolf.settings.MapSettings
import com.yfuse.core.data.PlaybackProgressProjection
import com.yfuse.core.data.dto.BaseItemDto
import com.yfuse.core.data.dto.toMediaDetail
import com.yfuse.core.ducklog.DucklogResumeCache
import com.yfuse.core.model.MediaServerKind
import com.yfuse.core.model.SavedServer
import com.yfuse.core.personal.LocalViewingSession
import com.yfuse.core.personal.PersonalAccessPolicy
import com.yfuse.core.personal.PersonalCollection
import com.yfuse.core.personal.PersonalEntry
import com.yfuse.core.personal.PersonalMediaRef
import com.yfuse.core.personal.PersonalStamp
import com.yfuse.core.sync.playback.PlaybackMutationKind
import com.yfuse.core.sync.playback.PlaybackStateRecord
import com.yfuse.core.sync.playback.PlaybackSyncStore
import com.yfuse.core.sync.playback.PlaybackSyncTrigger
import com.yfuse.feature.library.recentLibraryHistory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlaybackHistoryRowsTest {
    @Test
    fun libraryTakesTwelveDistinctWorksAfterCombiningEpisodes() {
        val entries = (1..14).map { episode("tmdb:$it/s1e1", "$it", it.toLong()) }
        val latest = episode("tmdb:14/s1e2", "latest", 15)
        val all = playbackHistoryRows(entries + latest, emptyList(), listOf(first), policy)
        val shelf = recentLibraryHistory(all)
        assertEquals(14, all.size)
        assertEquals(12, shelf.size)
        assertEquals(
            "latest",
            shelf
                .first()
                .entry.media.serverItemId,
        )
        assertEquals(14, shelf.first().catalogItem()?.id)
        assertEquals(
            "3",
            shelf
                .last()
                .entry.media.serverItemId,
        )
    }

    @Test
    fun newerDucklogPointReordersSeriesAndKeepsTheExactSourceAndOriginalRemovalStamp() {
        val local = episode("tmdb:7/s1e1", "a", 10)
        val next = episode("tmdb:7/s1e2", "b", 20)
        val other = episode("tmdb:8/s1e1", "c", 25)
        val alias = "episode:tmdb:7/s1e1"
        val point = DucklogResumeCache.Point(30, 50.0, local.media.copy(serverId = null), setOf(alias))
        var current = true
        val snapshot = DucklogResumeCache.Snapshot(Any(), { current }, mapOf(alias to point))

        fun rows(entry: PersonalEntry) =
            playbackHistoryRows(
                listOf(entry, next, other),
                emptyList(),
                listOf(first),
                policy,
                ducklog = snapshot,
            )
        val merged = rows(local)
        assertEquals(2, merged.size)
        val top = merged.first()
        assertEquals("a", top.entry.media.serverItemId)
        assertEquals(120_000L, top.resumeMs)
        assertEquals(30L, top.watchedAt)
        assertEquals(0.5f, top.progress)
        assertEquals("2:00 / 4:00", historyProgressText(top))
        assertEquals(local, top.mergedEntries.first())
        assertEquals(
            "c",
            rows(local.copy(completed = true))
                .first()
                .entry.media.serverItemId,
        )
        assertEquals(60_000L, rows(local.copy(watchedAtEpochMs = 31)).first().resumeMs)
        current = false
        assertEquals(
            "c",
            rows(local)
                .first()
                .entry.media.serverItemId,
        )
    }

    @Test
    fun historyAndDetailUseTheSameLatestStoreProgressWithoutRewritingHistory() {
        val entry = episode("tmdb:7/s1e1", "a", 10)
        val store = PlaybackSyncStore(MapSettings()) { 1_000L }
        val detail = BaseItemDto(Id = "a", Type = "Episode").toMediaDetail()
        val projection = PlaybackProgressProjection(store)
        for (position in listOf(120_000L, 30_000L, 150_000L)) {
            val revision = store.changes.value
            store.updatePlayback(
                mediaKey = entry.media.mediaKey,
                aliases = emptyList(),
                positionMs = position,
                durationMs = 240_000,
                played = false,
                sessionId = "session",
                serverId = "first",
                serverItemId = "a",
                mutationKind = PlaybackMutationKind.AutoProgress,
                trigger = PlaybackSyncTrigger.Periodic,
            )
            assertTrue(store.changes.value > revision)
            val row =
                playbackHistoryRows(
                    listOf(entry),
                    emptyList(),
                    listOf(first),
                    policy,
                    progressForItem = store::stateForServerItem,
                ).single()
            assertEquals(position, row.entry.positionMs)
            assertEquals(projection.projectDetail(first, detail).resumePositionTicks, row.entry.positionMs * 10_000L)
            assertEquals(entry.watchedAtEpochMs, row.entry.watchedAtEpochMs)
            assertEquals(60_000L, entry.positionMs)
        }
    }

    @Test
    fun exactLocalProgressOverridesStaleHistoryIncludingRewindAndCompletionReset() {
        val entry = episode("tmdb:7/s1e1", "a", 10).copy(positionMs = 220_000, completed = true)
        val session = LocalViewingSession("session", entry.media, seriesTitle = "剧名", startedAtEpochMs = 1)
        val state =
            PlaybackStateRecord(
                mediaKey = entry.media.mediaKey,
                positionMs = 30_000,
                durationMs = 300_000,
                played = false,
                deviceId = "device",
                serverId = "first",
                serverItemId = "a",
            )
        val row = playbackHistoryRows(listOf(entry), listOf(session), listOf(first), policy) { _, _ -> state }.single()
        assertEquals(0.1f, row.progress)
        assertEquals(30_000L, row.entry.positionMs)
        assertEquals(300_000L, row.durationMs)
        assertEquals(false, row.entry.completed)
        assertEquals(entry.identity, row.entry.identity)
        assertEquals(entry.watchedAtEpochMs, row.entry.watchedAtEpochMs)
        assertEquals(entry.stamp, row.entry.stamp)
        assertEquals(session, row.session)
        assertEquals("剧名", row.title)
    }

    @Test
    fun historyProgressNeverBorrowsAnotherServerItemOrProfileRecord() {
        val entry = episode("tmdb:7/s1e1", "a", 10)
        val matching =
            PlaybackStateRecord(
                mediaKey = entry.media.mediaKey,
                positionMs = 200_000,
                played = true,
                deviceId = "device",
                serverId = "first",
                serverItemId = "a",
            )
        val foreignRecords =
            listOf(
                matching.copy(serverId = "second"),
                matching.copy(serverItemId = "b"),
                matching.copy(profileId = "child"),
            )
        for (foreign in foreignRecords) {
            val row =
                playbackHistoryRows(listOf(entry), emptyList(), listOf(first), policy) { _, _ -> foreign }.single()
            assertEquals(entry, row.entry)
            assertEquals(0.25f, row.progress)
        }
    }

    @Test
    fun renamedServerProjectsTheSameCanonicalItemAsDetailAndKeepsDurationFallback() {
        val entry = episode("tmdb:7/s1e1", "a", 10)
        val renamed = first.copy(id = "new", previousIds = setOf("first"))
        val requested = mutableListOf<Pair<String, String>>()
        val row =
            playbackHistoryRows(listOf(entry), emptyList(), listOf(renamed), policy) { serverId, itemId ->
                requested += serverId to itemId
                PlaybackStateRecord(
                    mediaKey = entry.media.mediaKey,
                    positionMs = 120_000,
                    durationMs = 0,
                    deviceId = "device",
                    serverId = serverId,
                    serverItemId = itemId,
                )
            }.single()
        assertEquals(listOf("new" to "a"), requested)
        assertEquals(0.5f, row.progress)
        assertEquals(240_000L, row.durationMs)
    }

    @Test
    fun localProgressDoesNotChangeWhichEpisodeIsTheLatestHistoryTarget() {
        val older = episode("tmdb:7/s1e1", "older", 10)
        val latest = episode("tmdb:7/s1e2", "latest", 20, "second")
        val row =
            playbackHistoryRows(listOf(older, latest), emptyList(), listOf(first, second), policy) { serverId, itemId ->
                PlaybackStateRecord(
                    mediaKey = "tmdb:7",
                    positionMs = if (itemId == "older") 230_000 else 120_000,
                    durationMs = 240_000,
                    lastPlayedAtEpochMs = if (itemId == "older") 100 else 1,
                    deviceId = "device",
                    serverId = serverId,
                    serverItemId = itemId,
                )
            }.single()
        assertEquals("latest", row.entry.media.serverItemId)
        assertEquals("second", row.server?.id)
        assertEquals(0.5f, row.progress)
    }

    @Test
    fun loadingWindowPrioritizesVisibleCardsAndAddsOnlyAdjacentPrefetch() {
        val rows =
            playbackHistoryRows(
                (1..10).map { episode("tmdb:$it/s1e1", "$it", it.toLong()) },
                emptyList(),
                listOf(first),
                policy,
            )
        assertEquals(
            listOf(rows[4], rows[5], rows[3], rows[6]),
            playbackHistoryLoadWindow(rows, listOf("watching-entries", rows[4].entry.identity, rows[5].entry.identity)),
        )
        assertTrue(playbackHistoryLoadWindow(rows, emptyList()).isEmpty())
    }

    private val first = SavedServer("first", "https://first", "一号服务器", "u", "User", "token")
    private val second = first.copy(id = "second", baseUrl = "https://second")
    private val policy = PersonalAccessPolicy()

    private fun episode(
        key: String,
        id: String,
        watchedAt: Long,
        serverId: String = "first",
    ) = PersonalEntry(
        "default",
        PersonalCollection.History,
        PersonalMediaRef(key, "单集 $id", "Episode", serverId = serverId, serverItemId = id),
        PersonalStamp(watchedAt, "device"),
        watchedAtEpochMs = watchedAt,
        positionMs = 60_000,
        durationMs = 240_000,
    )

    @Test
    fun aLegacyLinkIsNotAMovieAndAWholeSeriesIsNotAMovie() {
        val key = "external-01234567-89ab-4cde-abcd-123456789abc"
        val link = PersonalMediaRef(key, "测试", "Movie", serverItemId = key)
        val row = PlaybackHistoryRow(episode(key, key, 10).copy(media = link), null, null)
        assertTrue(row.inProgress)
        assertTrue(!row.isMovie && !row.isSeries)
        val series = row.copy(entry = row.entry.copy(media = PersonalMediaRef("tmdb:1", "剧集", "Series")))
        assertTrue(series.isSeries && !series.isMovie)
        val movie = row.copy(entry = row.entry.copy(media = PersonalMediaRef("tmdb:2", "电影", "Movie")))
        assertTrue(movie.isMovie && !movie.isSeries)
    }

    @Test
    fun differentSeasonsAndServersCollapseToTheLatestExactEpisodeAndProgress() {
        val old = episode("tmdb:7/s1e1", "old", 10).copy(completed = true)
        val latest = episode("tmdb:7/s2e3", "latest", 30, "second")
        val rows = playbackHistoryRows(listOf(old, latest), emptyList(), listOf(first, second), policy)
        val row = rows.single()
        assertEquals("latest", row.entry.media.serverItemId)
        assertEquals("second", row.server?.id)
        assertEquals("第 2 季 · 第 3 集", row.episodeLabel)
        assertEquals(0.25f, row.progress)
        assertEquals(false, row.entry.completed)
    }

    @Test
    fun localSeriesIdsDeduplicateEpisodesWithoutProviderIdsButNeverOtherServers() {
        val a = episode("emby:a", "a", 10)
        val b = episode("emby:b", "b", 20)
        val c = episode("emby:c", "c", 30, "second")
        val sessions =
            listOf(a, b, c).map {
                LocalViewingSession(
                    it.media.serverItemId!!,
                    it.media,
                    seriesTitle = "同名剧",
                    posterItemId = "series",
                    startedAtEpochMs = 1,
                )
            }
        val rows = playbackHistoryRows(listOf(a, b, c), sessions, listOf(first, second), policy)
        assertEquals(listOf("c", "b"), rows.map { it.entry.media.serverItemId })
        assertEquals("同名剧", rows.last().title)
    }

    @Test
    fun olderMetadataCanBridgeProviderAliasesWithoutReplacingTheNewestTarget() {
        val a = episode("tmdb:7/s1e1", "a", 30)
        val b = episode("tvdb:70/s1e2", "b", 20, "second")
        val bridge = episode("tmdb:7/s1e3", "c", 10, "second")
        val metadata =
            PlaybackHistoryMetadata(
                BaseItemDto(Id = "c", Type = "Episode", SeriesId = "s").toMediaDetail(),
                BaseItemDto(
                    Id = "s",
                    Type = "Series",
                    ProviderIds = mapOf("Tmdb" to "7", "Tvdb" to "70"),
                ).toMediaDetail(),
            )
        val row =
            playbackHistoryRows(
                listOf(bridge, b, a),
                emptyList(),
                listOf(first, second),
                policy,
                mapOf(
                    ("second" to "c") to metadata,
                ),
            ).single()
        assertEquals("a", row.entry.media.serverItemId)
        assertEquals("first", row.server?.id)
    }

    @Test
    fun sameTitlesWithDifferentSeriesIdsAndMoviesRemainSeparate() {
        val a = episode("tmdb:7/s1e1", "a", 10)
        val b = episode("tmdb:8/s1e1", "b", 20)
        val movie = a.copy(media = a.media.copy(mediaKey = "tmdb:7", mediaType = "Movie"), watchedAtEpochMs = 30)
        assertEquals(3, playbackHistoryRows(listOf(a, b, movie), emptyList(), listOf(first), policy).size)
    }

    @Test
    fun profilePermissionsAndTombstonesAreAppliedBeforeSeriesDeduplication() {
        val allowed = episode("tmdb:7/s1e1", "allowed", 10)
        val denied = episode("tmdb:7/s1e2", "denied", 40, "second")
        val otherProfile = allowed.copy(profileId = "child", watchedAtEpochMs = 50)
        val deleted = allowed.copy(deleted = true, watchedAtEpochMs = 60)
        val favorite = allowed.copy(collection = PersonalCollection.Favorite, watchedAtEpochMs = 70)
        val rows =
            playbackHistoryRows(
                listOf(denied, otherProfile, deleted, favorite, allowed),
                emptyList(),
                listOf(first, second),
                policy.copy(child = true, serverIds = setOf("first")),
            )
        assertEquals(listOf(allowed), rows.map { it.entry })
    }

    @Test
    fun synopsisArtworkAndEpisodeCoordinatesComeFromTheRecordedSource() {
        val entry = episode("emby:one", "one", 10).copy(durationMs = 0)
        val detail =
            BaseItemDto(
                Id = "one",
                Type = "Episode",
                SeriesId = "series",
                IndexNumber = 4,
                ParentIndexNumber = 2,
                Overview = "单集简介",
                RunTimeTicks = 2_400_000_000L,
            ).toMediaDetail()
        val series =
            BaseItemDto(
                Id = "series",
                Name = "测试剧",
                Type = "Series",
                Overview = "剧集简介",
                ImageTags =
                    mapOf(
                        "Primary" to "poster",
                    ),
            ).toMediaDetail()
        val row =
            playbackHistoryRows(
                listOf(entry),
                emptyList(),
                listOf(first),
                policy,
                mapOf(
                    ("first" to "one") to PlaybackHistoryMetadata(detail, series),
                ),
            ).single()
        assertEquals("测试剧", row.title)
        assertEquals("剧集简介", row.overview)
        assertEquals("第 2 季 · 第 4 集", row.episodeLabel)
        assertEquals(0.25f, row.progress)
        assertTrue(playbackHistoryPosterUrls(row).first()!!.contains("/Items/series/Images/Primary"))
    }

    @Test
    fun wideHistoryWithholdsPostersUntilSeriesArtworkIsKnown() {
        val entry = episode("tmdb:7/s1e1", "one", 10)
        val session = LocalViewingSession("s", entry.media, posterItemId = "series", startedAtEpochMs = 1)
        val pending = PlaybackHistoryRow(entry, session, first)
        assertTrue(playbackHistoryPosterUrls(pending).first()!!.contains("/Items/series/Images/Primary"))
        assertTrue(playbackHistoryWideUrls(pending).filterNotNull().isEmpty())

        val artwork = pending.catalogItem()!!.copy(backdropPath = "/wide.jpg", posterPath = "/poster.jpg")
        val known = playbackHistoryWideUrls(pending.copy(artwork = artwork)).filterNotNull()
        assertTrue(known.single().endsWith("/wide.jpg"))

        val item =
            BaseItemDto(
                Id = "one",
                Type = "Episode",
                SeriesId = "series",
                BackdropImageTags = listOf("still"),
            ).toMediaDetail()
        val series = BaseItemDto(Id = "series", Type = "Series", BackdropImageTags = listOf("wide")).toMediaDetail()
        val loaded = pending.copy(metadata = PlaybackHistoryMetadata(item, series), metadataLoaded = true)
        val urls = playbackHistoryWideUrls(loaded).filterNotNull()
        assertTrue(urls.first().contains("/Items/series/Images/Backdrop/0"))
        assertTrue(urls.drop(1).any { it.contains("/Items/series/Images/Primary") })
    }

    @Test
    fun wideHistoryFallsBackToPostersAfterLookupFailureOrWithoutAServerItem() {
        val entry = episode("tmdb:7/s1e1", "one", 10)
        val failed = PlaybackHistoryRow(entry, null, first, metadataLoaded = true)
        assertTrue(playbackHistoryWideUrls(failed).filterNotNull().first().contains("/Items/one/Images/Primary"))

        val media = entry.media.copy(serverId = null, serverItemId = null, posterPath = "/local.jpg")
        val local = entry.copy(media = media)
        val row = PlaybackHistoryRow(local, null, null)
        assertTrue(playbackHistoryWideUrls(row).filterNotNull().first().endsWith("/local.jpg"))
        val noItem = row.copy(entry = local.copy(media = media.copy(serverId = first.id)), server = first)
        assertEquals(playbackHistoryWideUrls(row), playbackHistoryWideUrls(noItem))
    }

    @Test
    fun wideHistoryUsesOnlyPlexArtworkWhenTheServerIsPlex() {
        val entry = episode("tmdb:7/s1e1", "one", 10)
        val server = first.copy(kind = MediaServerKind.Plex)
        val item = BaseItemDto(Id = "one", Type = "Episode", SeriesId = "series").toMediaDetail()
        val series =
            BaseItemDto(
                Id = "series",
                Type = "Series",
                ImageTags = mapOf("Primary" to "plex:/library/metadata/9/thumb"),
            ).toMediaDetail()

        fun urls(tag: String?): List<String> {
            val metadata = PlaybackHistoryMetadata(item, series.copy(backdropTag = tag))
            val row = PlaybackHistoryRow(entry, null, server, metadata, metadataLoaded = true)
            return playbackHistoryWideUrls(row).filterNotNull()
        }

        assertTrue(urls(null).single().contains("/photo/:/transcode"))
        val images = urls("plex:/library/metadata/9/art/series-wide")
        assertTrue(images.first().contains("/photo/:/transcode") && images.first().contains("series-wide"))
        assertTrue(images.none { it.contains("/Items/") })
    }

    @Test
    fun renamedServersResolveByAliasAndPlexArtworkNeverUsesAnEmbyEndpoint() {
        val renamed = first.copy(id = "new", previousIds = setOf("first"), kind = MediaServerKind.Plex)
        val entry = episode("tmdb:7/s1e1", "a", 10)
        val row = playbackHistoryRows(listOf(entry), emptyList(), listOf(renamed), policy).single()
        assertEquals("new", row.server?.id)
        assertNull(playbackHistoryPosterUrls(row).first())
        val session =
            LocalViewingSession(
                "s",
                entry.media,
                posterItemId = "series",
                posterTag = "plex:/library/metadata/9/thumb",
                startedAtEpochMs = 1,
            )
        val plexRow = row.copy(session = session)
        assertTrue(playbackHistoryPosterUrls(plexRow).first()!!.contains("/photo/:/transcode"))
    }

    @Test
    fun firstUnfinishedWorkKeepsItsExactPositionInBothLayouts() {
        val entry = episode("tmdb:7/s1e2", "a", 10).copy(positionMs = 8_000L, durationMs = 7_580_000L)
        val brief = PlaybackHistoryRow(entry, null, first)
        val zero = brief.copy(entry = entry.copy(positionMs = 0L))
        val almost = brief.copy(entry = entry.copy(positionMs = entry.durationMs - 1))
        val finished = brief.copy(entry = entry.copy(completed = true))
        assertEquals(0f, zero.progress)
        assertEquals(8f / 7580f, brief.progress)
        assertEquals("0:08 / 2:06:20", historyProgressText(brief))
        assertEquals("已看完", historyProgressText(finished))
        assertTrue(historySubtitle(brief).startsWith("第 1 季 · 第 2 集"))
        assertTrue(almost.progress < 1f && almost.progress > 0.99f)
        assertEquals(brief, listOf(finished, zero, brief, almost).firstResumeRow())
        assertNull(
            listOf(finished, zero, brief.copy(entry = entry.copy(positionMs = entry.durationMs))).firstResumeRow(),
        )
        val unknown = brief.copy(entry = entry.copy(durationMs = 0L))
        assertEquals("0:08", historyProgressText(unknown))
        assertEquals(unknown, listOf(unknown).firstResumeRow())
    }

    @Test
    fun gridLoadsEveryVisibleWorkWithoutCrossingDateGroupBoundaries() {
        val rows = (1..5).map { PlaybackHistoryRow(episode("tmdb:$it/s1e1", "$it", 10), null, first) }
        val keys =
            historyGridKeys(
                listOf(
                    HistoryTimeBucket.Today to rows.take(1),
                    HistoryTimeBucket.Earlier to rows.drop(1),
                ),
                2,
            )
        val identities = rows.map { it.entry.identity }
        assertEquals(listOf(identities.first()), keys["grid-${identities.first()}"])
        assertEquals(identities.drop(1).take(2), keys["grid-${identities[1]}"])
        assertEquals(identities, keys.values.flatten())
        assertEquals(
            rows.take(4).toSet(),
            playbackHistoryLoadWindow(rows, keys.getValue("grid-${identities[1]}")).toSet(),
        )
    }

    @Test
    fun completedAndInvalidPositionsKeepProgressAndTimeLabelsWithinBounds() {
        val row = PlaybackHistoryRow(episode("tmdb:7/s1e1", "a", 10), null, first)
        assertEquals(1f, row.copy(entry = row.entry.copy(completed = true, positionMs = 0)).progress)
        assertEquals(0f, row.copy(entry = row.entry.copy(positionMs = -1)).progress)
        assertEquals(1f, row.copy(entry = row.entry.copy(positionMs = Long.MAX_VALUE)).progress)
        assertEquals("0:00", historyPositionLabel(-1))
        assertEquals("1:02:03", historyPositionLabel(3_723_000))
    }
}
