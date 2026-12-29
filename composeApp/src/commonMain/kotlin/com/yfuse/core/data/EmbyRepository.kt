package com.yfuse.core.data

import com.yfuse.core.data.dto.PlaybackInfoResponseDto
import com.yfuse.core.data.dto.PublicUserDto
import com.yfuse.core.data.dto.RemoteSubtitleInfoDto
import com.yfuse.core.logging.AppLog
import com.yfuse.core.model.Episode
import com.yfuse.core.model.HomeContent
import com.yfuse.core.model.LibraryCounts
import com.yfuse.core.model.LibraryPage
import com.yfuse.core.model.LibraryResolution
import com.yfuse.core.model.LibrarySort
import com.yfuse.core.model.MediaContainer
import com.yfuse.core.model.MediaContainerKind
import com.yfuse.core.model.MediaContainerPage
import com.yfuse.core.model.MediaDetail
import com.yfuse.core.model.MediaItem
import com.yfuse.core.model.MediaLibrary
import com.yfuse.core.model.MediaServerKind
import com.yfuse.core.model.MediaTrailer
import com.yfuse.core.model.Person
import com.yfuse.core.model.PersonProfile
import com.yfuse.core.model.PlayTarget
import com.yfuse.core.model.PlaybackSegment
import com.yfuse.core.model.SavedServer
import com.yfuse.core.model.Season
import com.yfuse.core.model.ServerRoute
import com.yfuse.core.model.ServerSource
import com.yfuse.core.model.ThemeSong
import com.yfuse.core.model.TrickplayInfo
import com.yfuse.core.model.capabilities
import com.yfuse.core.network.EmbyError
import com.yfuse.core.network.EmbyErrorException
import com.yfuse.core.playback.PlaybackDeviceCapabilities
import com.yfuse.core.playback.PlaybackDeviceCapabilitiesProvider
import com.yfuse.core.sync.SyncedUserItem
import io.ktor.client.HttpClient
import io.ktor.client.plugins.ResponseException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull

/** Result of a successful authentication, ready to persist as a [SavedServer]. */
data class AuthedServer(
    val baseUrl: String,
    val serverName: String,
    val userId: String,
    val userName: String,
    val accessToken: String,
    val cloudAccessToken: String? = null,
    val cloudOwnerAccessToken: String? = null,
    val kind: MediaServerKind = MediaServerKind.Emby,
    val routes: List<ServerRoute> = emptyList(),
) {
    fun toSavedServer(
        serverName: String? = null,
        localCleartextConfirmed: Boolean = false,
    ) = SavedServer(
        id = SavedServer.idOf(baseUrl, userId),
        baseUrl = baseUrl,
        serverName = serverName ?: this.serverName,
        userId = userId,
        userName = userName,
        accessToken = accessToken,
        cloudAccessToken = cloudAccessToken,
        cloudOwnerAccessToken = cloudOwnerAccessToken,
        kind = kind,
        routes = routes,
        activeRouteId = ServerRoute.PRIMARY_ID.takeIf { routes.isNotEmpty() },
        localCleartextConfirmed = localCleartextConfirmed,
    )
}

/*
 * Talks to Emby. Stateless with respect to sessions: every call targets an
 * explicit server. Failures carry an [EmbyErrorException].
 */

/** One library item found by provider id: what to open, and whether it was watched. */
data class ProviderHit(
    val itemId: String,
    val played: Boolean,
)

/** A real page of server search results, including the server-reported result boundary. */
data class MediaSearchPage(
    val items: List<MediaItem>,
    val totalCount: Int,
    val startIndex: Int,
    /**
     * Where the next page starts on the server. It advances by the rows the server returned,
     * not by the cards kept after type filtering and de-duplication — those can be fewer, and
     * asking from the card count re-reads rows already seen.
     */
    val nextStartIndex: Int = startIndex + items.size,
)

/** Virtual library ids routed to user-specific Emby collections. */
internal const val FAVORITES_COLLECTION_ID = "__yfuse_favorites__"
internal const val WATCH_LATER_COLLECTION_ID = "__yfuse_watch_later__"

internal const val PERSONAL_COLLECTION_PREVIEW_LIMIT = 16
internal const val MEDIA_CONTAINER_LIMIT = 500
internal const val MEDIA_CONTAINER_PREVIEW_LIMIT = 16

/**
 * How many titles one 「查看更多」 request asks for. Small enough that the first screenful
 * arrives quickly on a slow remote server, large enough that a fast one rarely pages.
 */
const val LIBRARY_PAGE_SIZE = 60

/** Genre facets are a filter row, not a catalogue; nobody scrolls past this many. */
internal const val LIBRARY_GENRE_LIMIT = 60

// 演员 is one chip row above the titles, not a directory.
private const val PERSON_SEARCH_LIMIT = 8

// One person's filmography, as much of it as this server holds.
private const val PERSON_ITEMS_LIMIT = 60

/** One page of [EmbyRepository.userLibrarySnapshot]; small enough to arrive inside a timeout. */
internal const val SNAPSHOT_PAGE_SIZE = 2_000

/** Per-filter backstop against a server whose `TotalRecordCount` is wrong, or a paging loop. */
internal const val SNAPSHOT_MAX_PAGES_PER_QUERY = 250

internal fun userLibrarySnapshotPageBudgetExhausted(
    pagesRead: Int,
    startIndex: Int,
    reportedTotal: Int,
    maxPages: Int,
): Boolean = pagesRead >= maxPages && startIndex < reportedTotal

/**
 * Resolves the total used by the grid when an Emby-compatible endpoint omits it.
 *
 * A short page proves that the end was reached. A full page does not, so expose one
 * additional sentinel row to keep `canLoadMore` true until the next request answers.
 * When the server does report a total, keep that exact boundary (with a floor for broken
 * under-counts) so an exactly-full final page does not cause an unnecessary request.
 */
internal fun pageTotal(
    reportedTotal: Int?,
    startIndex: Int,
    itemCount: Int,
    limit: Int,
): Int {
    val loadedThrough = startIndex + itemCount
    return if (reportedTotal == null && limit > 0 && itemCount >= limit) {
        loadedThrough + 1
    } else {
        (reportedTotal ?: loadedThrough).coerceAtLeast(loadedThrough)
    }
}

/** Exact and prefix matches stay ahead without destroying the server's order inside a tier. */
internal fun rankSearchResults(
    items: List<MediaItem>,
    query: String,
): List<MediaItem> {
    val needle = query.trim().lowercase()
    if (needle.isEmpty()) return items

    fun score(title: String): Int {
        val value = title.trim().lowercase()
        return when {
            value == needle -> 0
            value.startsWith(needle) -> 1
            value.split(Regex("\\s+")).any { it.startsWith(needle) } -> 2
            needle in value -> 3
            else -> 4
        }
    }
    return items
        .withIndex()
        .sortedWith(compareBy<IndexedValue<MediaItem>> { score(it.value.title) }.thenBy { it.index })
        .map(IndexedValue<MediaItem>::value)
}

internal data class PersonalCollection(
    val items: List<MediaItem>,
    val totalCount: Int,
)

private val bilingualGenrePairs =
    mapOf(
        "action" to "动作",
        "adventure" to "冒险",
        "animation" to "动画",
        "biography" to "传记",
        "children" to "儿童",
        "kids" to "儿童",
        "comedy" to "喜剧",
        "crime" to "犯罪",
        "documentary" to "纪录片",
        "drama" to "剧情",
        "family" to "家庭",
        "fantasy" to "奇幻",
        "history" to "历史",
        "horror" to "恐怖",
        "music" to "音乐",
        "mystery" to "悬疑",
        "romance" to "爱情",
        "science fiction" to "科幻",
        "sci-fi" to "科幻",
        "sci-fi & fantasy" to "科幻",
        "sport" to "体育",
        "sports" to "体育",
        "thriller" to "惊悚",
        "war" to "战争",
        "western" to "西部",
    )

/**
 * Removes bilingual duplicates without translating a server-only English value.
 *
 * If both "Action" and "动作" exist, keep "动作". If only "Action" exists, keep
 * "Action" so the value sent back through the Genres query remains valid for that server.
 */
internal fun dedupeBilingualGenreLabels(values: List<String>): List<String> {
    val cleaned = values.map { it.trim() }.filter { it.isNotEmpty() }
    val exactValues = cleaned.toHashSet()
    val seen = hashSetOf<String>()
    return cleaned.filter { value ->
        val chineseTwin = bilingualGenrePairs[value.lowercase()]
        val shadowedByChinese = chineseTwin != null && chineseTwin in exactValues
        !shadowedByChinese && seen.add(value.lowercase())
    }
}

class EmbyRepository(
    private val client: HttpClient,
    capabilitiesProvider: PlaybackDeviceCapabilitiesProvider =
        PlaybackDeviceCapabilitiesProvider { PlaybackDeviceCapabilities.conservative() },
    audioPassthroughEnabled: () -> Boolean = { false },
    private val progressProjection: PlaybackProgressProjection = PlaybackProgressProjection(),
) {
    private val authService = EmbyAuthService(client)
    private val detailService = EmbyDetailService(client, progressProjection)
    private val playbackDetails = PlaybackMetadataCache<Pair<SavedServer, String>, MediaDetail>()
    private val detailSnapshots = PlaybackMetadataCache<Pair<SavedServer, String>, MediaDetail>(ttlMs = 30_000L)
    private val watchLaterMembership = PlaybackMetadataCache<Pair<SavedServer, String>, Boolean>(ttlMs = 30_000L)
    private val sourceService = EmbySourceService(client, detailService)
    private val sourceLookupCooldown = SourceLookupCooldown()
    private val libraryService = EmbyLibraryService(client)
    private val browseService = EmbyBrowseService(client, progressProjection)
    private val emby =
        EmbyAdapter(
            client = client,
            authService = authService,
            detailService = detailService,
            libraryService = libraryService,
            browseService = browseService,
            homeService = EmbyHomeService(client, libraryService, browseService, progressProjection),
            lookupService = EmbyLookupService(client, progressProjection),
            playbackService = EmbyPlaybackService(client, capabilitiesProvider, audioPassthroughEnabled),
            searchService = EmbySearchService(client, progressProjection),
            serverService = EmbyServerService(client),
            sourceService = EmbySourceService(client, detailService),
            subtitleService = EmbySubtitleService(client),
            userDataService = EmbyUserDataService(client),
            extrasService = EmbyExtrasService(client),
        )
    private val plexCloud = PlexCloudAccountService(client)
    private val plex = PlexAdapter(PlexMediaServerAdapter(client, progressProjection), plexCloud)

    /** The one place a server's kind is turned into a provider. */
    private fun adapterFor(kind: MediaServerKind): MediaServerAdapter =
        when (kind) {
            MediaServerKind.Emby, MediaServerKind.Jellyfin -> emby
            MediaServerKind.Plex -> plex
        }

    private fun adapterFor(server: SavedServer): MediaServerAdapter = adapterFor(server.kind)

    suspend fun publicUsers(baseUrl: String): Result<List<PublicUserDto>> = authService.publicUsers(baseUrl)

    suspend fun startPlexCloudSignIn(nowEpochMs: Long): Result<PlexPinSession> = plexCloud.startPin(nowEpochMs)

    suspend fun pollPlexCloudSignIn(
        session: PlexPinSession,
        nowEpochMs: Long,
    ): Result<PlexPinPoll> = plexCloud.pollPin(session, nowEpochMs)

    suspend fun plexHomeUsers(accountToken: String): Result<List<PlexHomeUser>> = plexCloud.homeUsers(accountToken)

    suspend fun switchPlexHomeUser(
        accountToken: String,
        userId: String,
        pin: String,
    ): Result<String> = plexCloud.switchHomeUser(accountToken, userId, pin)

    suspend fun plexCloudResources(accountToken: String): Result<List<PlexCloudResource>> =
        plexCloud.resources(accountToken)

    /** Tries the advertised Plex routes in safe order and persists every usable fallback. */
    suspend fun authenticatePlexCloudResource(
        accountToken: String,
        resource: PlexCloudResource,
        ownerAccountToken: String = accountToken,
    ): Result<AuthedServer> {
        // A server shared with this account belongs to someone else. The plex.tv account token
        // would let that server's owner act as this account everywhere, so it only ever goes to a
        // server the account owns; a shared one must come with a token of its own.
        val serverToken =
            resource.accessToken
                ?: accountToken.takeIf { resource.owned }
                ?: return Result.failure(
                    IllegalStateException("Plex 没有提供这台共享服务器的访问令牌，请让服务器主人重新共享后再试"),
                )
        val account = plexCloud.currentUser(accountToken).getOrElse { return Result.failure(it) }
        var lastError: Throwable? = null
        resource.rankedConnections().forEach { connection ->
            val authenticated = plex.authenticateWithToken(connection.uri, serverToken, account)
            authenticated.onSuccess { server ->
                return Result.success(
                    server.copy(
                        serverName = resource.name,
                        cloudAccessToken = accountToken,
                        cloudOwnerAccessToken = ownerAccountToken,
                        routes = resource.routes(server.baseUrl),
                    ),
                )
            }
            lastError = authenticated.exceptionOrNull()
        }
        return Result.failure(lastError ?: IllegalStateException("Plex 账号中没有可连接的服务器线路"))
    }

    suspend fun switchPlexServerHomeUser(
        server: SavedServer,
        userId: String,
        pin: String,
    ): Result<AuthedServer> {
        require(server.kind == MediaServerKind.Plex) { "这不是 Plex 服务器" }
        val ownerToken =
            server.cloudOwnerAccessToken ?: server.cloudAccessToken
                ?: return Result.failure(IllegalStateException("此服务器不是通过 Plex 云账号连接的"))
        val activeToken =
            switchPlexHomeUser(ownerToken, userId, pin).getOrElse { return Result.failure(it) }
        val machineId = plex.machineIdentifierFor(server).getOrElse { return Result.failure(it) }
        val resource =
            plexCloudResources(activeToken)
                .getOrElse { return Result.failure(it) }
                .firstOrNull { it.id == machineId }
                ?: return Result.failure(IllegalStateException("切换后的 Plex 用户无权访问此服务器"))
        return authenticatePlexCloudResource(activeToken, resource, ownerToken)
    }

    suspend fun authenticate(
        baseUrl: String,
        username: String,
        password: String,
        kind: MediaServerKind = MediaServerKind.Emby,
    ): Result<AuthedServer> = adapterFor(kind).authenticate(baseUrl, username, password)

    internal suspend fun renewWithPassword(
        server: SavedServer,
        password: String,
    ) = authService.renew(server, password)

    suspend fun libraries(server: SavedServer): Result<List<MediaLibrary>> = adapterFor(server).libraries(server)

    suspend fun serverManagement(server: SavedServer): Result<ServerManagementSnapshot> {
        val adapter = adapterFor(server)
        val mediaLibraries = adapter.libraries(server).getOrElse { return Result.failure(it) }
        // Not mapCatching: the follow-up requests suspend, and a cancelled management page must
        // stay cancelled instead of coming back as a failed snapshot.
        return runCatchingCancellable {
            val capabilities = server.kind.capabilities()
            val taskResult: Result<List<ServerScheduledTask>> =
                if (!capabilities.scheduledTasks) {
                    Result.success(emptyList())
                } else {
                    adapter.scheduledTasks(server)
                }
            ServerManagementSnapshot(
                libraries = mediaLibraries,
                tasks = taskResult.getOrDefault(emptyList()),
                supportsScheduledTasks = capabilities.scheduledTasks,
                supportsMetadataAnalysis = capabilities.itemAnalysis,
                plexHomeUsers = adapter.homeUsers(server),
                supportsPlexHomeSwitch = adapter.supportsHomeUserSwitch(server),
                scheduledTasksError =
                    taskResult.exceptionOrNull()?.let {
                        "当前账号无权读取服务器计划任务，媒体库扫描仍可使用"
                    },
            )
        }
    }

    suspend fun refreshLibrary(
        server: SavedServer,
        libraryId: String? = null,
    ): Result<Unit> = adapterFor(server).refreshLibrary(server, libraryId)

    suspend fun runServerTask(
        server: SavedServer,
        taskId: String,
    ): Result<Unit> =
        if (!server.kind.capabilities().scheduledTasks) {
            Result.failure(UnsupportedOperationException("Plex 没有可远程运行的通用计划任务接口"))
        } else {
            adapterFor(server).runServerTask(server, taskId)
        }

    suspend fun refreshMetadata(
        server: SavedServer,
        itemId: String,
    ): Result<Unit> = adapterFor(server).refreshMetadata(server, itemId)

    suspend fun analyzeMetadata(
        server: SavedServer,
        itemId: String,
    ): Result<Unit> = adapterFor(server).analyzeMetadata(server, itemId)

    suspend fun mediaContainers(server: SavedServer): Result<List<MediaContainer>> =
        adapterFor(server).mediaContainers(server)

    suspend fun mediaContainersPage(
        server: SavedServer,
        kind: MediaContainerKind,
        startIndex: Int = 0,
        limit: Int = LIBRARY_PAGE_SIZE,
    ): Result<MediaContainerPage> = adapterFor(server).mediaContainersPage(server, kind, startIndex, limit)

    suspend fun setFavorite(
        server: SavedServer,
        itemId: String,
        favorite: Boolean,
    ): Result<Unit> =
        adapterFor(server).setFavorite(server, itemId, favorite).onSuccess {
            detailSnapshots.invalidate { it == (server to itemId) }
        }

    suspend fun setPlayed(
        server: SavedServer,
        itemId: String,
        played: Boolean,
    ): Result<Unit> =
        if (progressProjection.localOnly) {
            Result.success(Unit)
        } else {
            adapterFor(server).setPlayed(server, itemId, played)
        }

    suspend fun addItemToMediaContainer(
        server: SavedServer,
        containerId: String,
        kind: MediaContainerKind,
        itemId: String,
    ): Result<Unit> = adapterFor(server).addItemToMediaContainer(server, containerId, kind, itemId)

    suspend fun removeItemFromMediaContainer(
        server: SavedServer,
        containerId: String,
        kind: MediaContainerKind,
        itemId: String,
        playlistItemId: String? = null,
    ): Result<Unit> =
        adapterFor(server)
            .removeItemFromMediaContainer(
                server,
                containerId,
                kind,
                itemId,
                playlistItemId,
            ).onSuccess {
                if (kind == MediaContainerKind.Playlist) {
                    watchLaterMembership.invalidate { it == (server to itemId) }
                }
            }

    suspend fun addToWatchLater(
        server: SavedServer,
        itemId: String,
    ): Result<Unit> =
        adapterFor(server).addToWatchLater(server, itemId).onSuccess {
            watchLaterMembership.invalidate { it == (server to itemId) }
        }

    suspend fun isInWatchLater(
        server: SavedServer,
        itemId: String,
    ): Result<Boolean> =
        runCatchingCancellable {
            watchLaterMembership.get(server to itemId) {
                adapterFor(server).isInWatchLater(server, itemId).getOrThrow()
            }
        }

    suspend fun removeFromWatchLater(
        server: SavedServer,
        itemId: String,
    ): Result<Unit> =
        adapterFor(server).removeFromWatchLater(server, itemId).onSuccess {
            watchLaterMembership.invalidate { it == (server to itemId) }
        }

    suspend fun reportPlaybackStarted(
        server: SavedServer,
        itemId: String,
        playSessionId: String,
        positionTicks: Long,
        isPaused: Boolean,
        playMethod: String = "DirectPlay",
    ): Result<Unit> =
        reportPlayback(
            server = server,
            itemId = itemId,
            playSessionId = playSessionId,
            positionTicks = positionTicks,
            isPaused = isPaused,
            playMethod = playMethod,
            phase = PlaybackReportPhase.Started,
        )

    suspend fun reportPlaybackProgress(
        server: SavedServer,
        itemId: String,
        playSessionId: String,
        positionTicks: Long,
        isPaused: Boolean,
        playMethod: String = "DirectPlay",
        event: PlaybackProgressEvent = PlaybackProgressEvent.TimeUpdate,
    ): Result<Unit> =
        reportPlayback(
            server = server,
            itemId = itemId,
            playSessionId = playSessionId,
            positionTicks = positionTicks,
            isPaused = isPaused,
            playMethod = playMethod,
            phase = PlaybackReportPhase.Progress(event),
        )

    suspend fun reportPlaybackStopped(
        server: SavedServer,
        itemId: String,
        playSessionId: String,
        positionTicks: Long,
        isPaused: Boolean,
        playMethod: String = "DirectPlay",
    ): Result<Unit> =
        reportPlayback(
            server = server,
            itemId = itemId,
            playSessionId = playSessionId,
            positionTicks = positionTicks,
            isPaused = isPaused,
            playMethod = playMethod,
            phase = PlaybackReportPhase.Stopped,
        )

    private suspend fun reportPlayback(
        server: SavedServer,
        itemId: String,
        playSessionId: String,
        positionTicks: Long,
        isPaused: Boolean,
        playMethod: String,
        phase: PlaybackReportPhase,
    ): Result<Unit> =
        if (progressProjection.localOnly) {
            Result.success(Unit)
        } else {
            adapterFor(server).reportPlayback(
                server = server,
                itemId = itemId,
                playSessionId = playSessionId,
                positionTicks = positionTicks,
                isPaused = isPaused,
                playMethod = playMethod,
                phase = phase,
            )
        }

    /**
     * Negotiates the actual source URL and playback method with the server.
     * Metadata endpoints describe files; PlaybackInfo applies this device profile and is
     * the authoritative answer for DirectPlay, DirectStream, or Transcode.
     */
    suspend fun playbackInfo(
        server: SavedServer,
        itemId: String,
        mediaSourceId: String? = null,
        startPositionTicks: Long = 0L,
        playSessionId: String,
        sourceRequiresDolbyDecoder: Boolean = false,
    ): Result<PlaybackInfoResponseDto> =
        adapterFor(server).playbackInfo(
            server = server,
            itemId = itemId,
            mediaSourceId = mediaSourceId,
            startPositionTicks = startPositionTicks,
            playSessionId = playSessionId,
            sourceRequiresDolbyDecoder = sourceRequiresDolbyDecoder,
        )

    suspend fun probeServer(server: SavedServer): Result<Long> = adapterFor(server).probe(server)

    suspend fun probeAddress(
        baseUrl: String,
        accessToken: String,
        kind: MediaServerKind = MediaServerKind.Emby,
    ): Result<Long> = adapterFor(kind).probeAddress(baseUrl, accessToken)

    /** Server-wide Movie/Series totals, for the server cards' at-a-glance figures. */
    suspend fun itemCounts(server: SavedServer): Result<LibraryCounts> = adapterFor(server).itemCounts(server)

    suspend fun homeContent(
        server: SavedServer,
        initialContent: HomeContent = HomeContent(),
        onProgress: suspend (HomeContent) -> Unit = {},
    ): Result<HomeContent> = adapterFor(server).homeContent(server, initialContent, onProgress)

    suspend fun mediaContainerItems(
        server: SavedServer,
        containerId: String,
        kind: MediaContainerKind,
        sort: LibrarySort = LibrarySort.RecentlyAdded,
        genre: String? = null,
        startIndex: Int = 0,
        limit: Int = LIBRARY_PAGE_SIZE,
        resolution: LibraryResolution = LibraryResolution.All,
    ): Result<LibraryPage> =
        adapterFor(server).mediaContainerItems(server, containerId, kind, sort, genre, startIndex, limit, resolution)

    suspend fun mediaContainerGenres(
        server: SavedServer,
        containerId: String,
        kind: MediaContainerKind,
    ): Result<List<String>> = adapterFor(server).mediaContainerGenres(server, containerId, kind)

    suspend fun libraryItems(
        server: SavedServer,
        libraryId: String,
        sort: LibrarySort = LibrarySort.RecentlyAdded,
        genre: String? = null,
        startIndex: Int = 0,
        limit: Int = LIBRARY_PAGE_SIZE,
        resolution: LibraryResolution = LibraryResolution.All,
        /** Emby/Jellyfin only; Plex libraries ignore it. */
        unplayedOnly: Boolean = false,
        /** Emby/Jellyfin only, like [unplayedOnly]. */
        tag: String? = null,
    ): Result<LibraryPage> =
        adapterFor(server)
            .libraryItems(server, libraryId, sort, genre, startIndex, limit, resolution, unplayedOnly, tag)

    suspend fun libraryGenres(
        server: SavedServer,
        libraryId: String,
    ): Result<List<String>> = adapterFor(server).libraryGenres(server, libraryId)

    suspend fun libraryTags(
        server: SavedServer,
        libraryId: String,
    ): Result<List<String>> = adapterFor(server).libraryTags(server, libraryId)

    suspend fun similarItems(
        server: SavedServer,
        itemId: String,
        limit: Int = 12,
    ): Result<List<MediaItem>> = adapterFor(server).similarItems(server, itemId, limit)

    suspend fun resolvePlayTarget(
        server: SavedServer,
        detail: MediaDetail,
    ): Result<PlayTarget> = adapterFor(server).resolvePlayTarget(server, detail)

    /** Playback target plus a reusable series directory when the provider can return both cheaply. */
    internal suspend fun resolvePlayTargetWithEpisodes(
        server: SavedServer,
        detail: MediaDetail,
    ): Result<PlayTargetResolution> = adapterFor(server).resolvePlayTargetWithEpisodes(server, detail)

    /** The detail button only needs a target; the full episode catalog loads after it is ready. */
    internal suspend fun resolveDetailPlayTarget(
        server: SavedServer,
        detail: MediaDetail,
    ): Result<PlayTargetResolution> =
        if (server.kind == MediaServerKind.Plex) {
            adapterFor(server).resolvePlayTargetWithEpisodes(server, detail)
        } else {
            detailService.resolveDetailPlayTarget(server, detail)
        }

    internal suspend fun resolveSeriesPlayback(
        server: SavedServer,
        seriesId: String,
    ): Result<SeriesPlaybackResolution> =
        adapterFor(server).resolveSeriesPlayback(server, seriesId).onSuccess { resolution ->
            playbackDetails.put(server to resolution.target.itemId, resolution.detail)
        }

    /** Libraries available to advanced search filters. */
    suspend fun mediaLibraries(server: SavedServer): Result<List<MediaLibrary>> = libraries(server)

    suspend fun searchGenres(
        server: SavedServer,
        parentId: String? = null,
    ): Result<List<String>> = adapterFor(server).searchGenres(server, parentId)

    suspend fun nextUpEpisodes(
        server: SavedServer,
        limit: Int = 12,
    ): Result<List<MediaItem>> = adapterFor(server).nextUpEpisodes(server, limit)

    /** Title search with filters executed by Emby rather than against a truncated client list. */
    suspend fun search(
        server: SavedServer,
        query: String,
        limit: Int = 24,
        filter: MediaSearchFilter = MediaSearchFilter(),
    ): Result<List<MediaItem>> =
        searchPage(
            server = server,
            query = query,
            startIndex = 0,
            limit = limit,
            filter = filter,
        ).map(MediaSearchPage::items)

    /** Search page with offset/total preserved so UI pagination is not a fake fixed cap. */
    suspend fun searchPage(
        server: SavedServer,
        query: String,
        startIndex: Int = 0,
        limit: Int = 24,
        filter: MediaSearchFilter = MediaSearchFilter(),
    ): Result<MediaSearchPage> = adapterFor(server).searchPage(server, query, startIndex, limit, filter)

    /**
     * People whose name matches the query, for the search tab's 演员 row.
     *
     * Failure is intentionally degraded to an empty row by the focused search service.
     */
    suspend fun searchPeople(
        server: SavedServer,
        query: String,
        limit: Int = PERSON_SEARCH_LIMIT,
    ): List<Person> = adapterFor(server).searchPeople(server, query, limit)

    /** Everything on this server that credits one person, newest first. */
    suspend fun itemsByPerson(
        server: SavedServer,
        personId: String,
        limit: Int = PERSON_ITEMS_LIMIT,
    ): Result<List<MediaItem>> = adapterFor(server).itemsByPerson(server, personId, limit)

    /**
     * 预告片 for one title: the files the server keeps, then the links it scraped.
     *
     * The two halves are separate requests, and a server that cannot answer one — a version without
     * the route, say — only loses that half. Like [searchPeople], a failure is logged under a fixed
     * label and the part it would have filled stays hidden.
     */
    suspend fun trailers(
        server: SavedServer,
        itemId: String,
    ): List<MediaTrailer> =
        coroutineScope {
            val files = async { localTrailers(server, itemId) }
            val links = async { remoteTrailers(server, itemId) }
            files.await() + links.await()
        }

    /** Only what the app can play itself — the television's hero previews nothing else. */
    suspend fun localTrailers(
        server: SavedServer,
        itemId: String,
    ): List<MediaTrailer.Local> =
        adapterFor(server)
            .localTrailers(server, itemId)
            .orHidden(server, "trailers_unavailable", "Local trailers are unavailable; they stay hidden")

    private suspend fun remoteTrailers(
        server: SavedServer,
        itemId: String,
    ): List<MediaTrailer.Remote> =
        adapterFor(server)
            .remoteTrailers(server, itemId)
            .orHidden(server, "remote_trailers_unavailable", "Trailer links are unavailable; they stay hidden")

    /** 主题曲 for a title; an empty list both when there is none and when the server cannot say. */
    suspend fun themeSongs(
        server: SavedServer,
        itemId: String,
    ): List<ThemeSong> =
        adapterFor(server)
            .themeSongs(server, itemId)
            .orHidden(server, "theme_songs_unavailable", "Theme songs are unavailable; the detail page stays silent")

    /** The person's own record for 演员页, or null when the server keeps none or cannot answer. */
    suspend fun person(
        server: SavedServer,
        personId: String,
    ): PersonProfile? =
        adapterFor(server)
            .person(server, personId)
            .onFailure { error ->
                logHidden(server, "person_detail_unavailable", "No person details; 演员页 shows the name only", error)
            }.getOrNull()

    private fun <T> Result<List<T>>.orHidden(
        server: SavedServer,
        event: String,
        message: String,
    ): List<T> = onFailure { logHidden(server, event, message, it) }.getOrDefault(emptyList())

    private fun logHidden(
        server: SavedServer,
        event: String,
        message: String,
        error: Throwable,
    ) {
        AppLog.warning(
            category = "emby",
            event = event,
            message = message,
            throwable = error.withoutResponseBody(),
            attributes = mapOf("serverId" to server.id, "serverKind" to server.kind.name),
        )
    }

    /** A response exception's text can be a proxy's whole HTML page; its status is enough for a log. */
    private fun Throwable.withoutResponseBody(): Throwable =
        if (this is ResponseException) EmbyErrorException(EmbyError.Unknown("HTTP ${response.status.value}")) else this

    /** Complete paged user-state snapshot used by the multi-server sync coordinator. */
    suspend fun userLibrarySnapshot(
        server: SavedServer,
        includeProgress: Boolean = true,
        includeFavorites: Boolean = true,
    ): Result<List<SyncedUserItem>> = adapterFor(server).userLibrarySnapshot(server, includeProgress, includeFavorites)

    /**
     * Asks the server to end the encoding started for [playSessionId] on this device.
     *
     * `Playing/Stopped` alone does not always reap the ffmpeg process — and never did while
     * the stream URL carried no session id to match against. Failure is not worth surfacing:
     * the job may already be gone, or the server may be the one that is unreachable.
     */
    suspend fun stopTranscoding(
        server: SavedServer,
        playSessionId: String,
    ): Result<Unit> = adapterFor(server).stopTranscoding(server, playSessionId)

    suspend fun findByTmdbId(
        server: SavedServer,
        tmdbId: Int,
        mediaType: String,
    ): Result<MediaItem?> = adapterFor(server).findByTmdbId(server, tmdbId, mediaType)

    suspend fun findByMediaKey(
        server: SavedServer,
        mediaKey: String,
    ): Result<MediaItem?> = adapterFor(server).findByMediaKey(server, mediaKey)

    suspend fun itemDetail(
        server: SavedServer,
        itemId: String,
        includeInheritedPeople: Boolean = true,
        includePlaybackFields: Boolean = true,
    ): Result<MediaDetail> =
        embyApiCall("item_detail") {
            val key = server to itemId
            val previous = detailSnapshots.peek(key)
            detailSnapshots
                .get(key, reuse = false) {
                    val loaded =
                        if (includePlaybackFields) {
                            playbackDetails.get(server to itemId, reuse = false) {
                                adapterFor(server)
                                    .itemDetail(
                                        server,
                                        itemId,
                                        includeInheritedPeople,
                                        includePlaybackFields = true,
                                    ).getOrThrow()
                            }
                        } else {
                            adapterFor(server)
                                .itemDetail(
                                    server,
                                    itemId,
                                    includeInheritedPeople,
                                    includePlaybackFields = false,
                                ).getOrThrow()
                        }
                    if (includePlaybackFields) loaded else loaded.retainPlaybackMetadata(previous)
                }.let { progressProjection.projectDetail(server, it) }
        }

    /** A lightweight refresh must never erase file metadata already shown from a full snapshot. */
    private fun MediaDetail.retainPlaybackMetadata(previous: MediaDetail?): MediaDetail {
        if (previous == null) return this
        return copy(
            dateCreated = dateCreated ?: previous.dateCreated,
            source = source ?: previous.source,
            versions = versions.ifEmpty { previous.versions },
            playbackSegments = playbackSegments.ifEmpty { previous.playbackSegments },
            playbackChapters = playbackChapters.ifEmpty { previous.playbackChapters },
            trickplay = trickplay ?: previous.trickplay,
            runtimeTicks = runtimeTicks ?: previous.runtimeTicks,
        )
    }

    internal fun cachedItemDetail(
        server: SavedServer,
        itemId: String,
    ): MediaDetail? = detailSnapshots.peek(server to itemId)?.let { progressProjection.projectDetail(server, it) }

    /** Only a known exact episode may bypass the directory; never guess a series from a title. */
    internal fun cachedResumeEpisode(
        server: SavedServer,
        seriesId: String,
    ): MediaDetail? =
        progressProjection
            .localStates(server)
            .asSequence()
            .filter { !it.played && it.positionMs > 0L }
            .mapNotNull { it.serverItemId?.let { id -> cachedItemDetail(server, id) } }
            .firstOrNull { it.type == "Episode" && it.seriesId == seriesId }

    /** Reuses a fresh detail-page snapshot, otherwise requests only playback fields. */
    suspend fun playbackItemDetail(
        server: SavedServer,
        itemId: String,
    ): Result<MediaDetail> =
        embyApiCall("playback_item_detail") {
            playbackDetails
                .get(server to itemId) {
                    detailSnapshots
                        .peek(server to itemId)
                        ?.takeIf { it.versions.isNotEmpty() || it.source != null }
                        ?: if (server.kind == MediaServerKind.Plex) {
                            adapterFor(server).itemDetail(server, itemId, includeInheritedPeople = false).getOrThrow()
                        } else {
                            detailService
                                .itemDetail(
                                    server,
                                    itemId,
                                    includeInheritedPeople = false,
                                    playbackOnly = true,
                                ).getOrThrow()
                        }
                }.let { progressProjection.projectDetail(server, it) }
        }

    suspend fun inheritedEpisodePeople(
        server: SavedServer,
        detail: MediaDetail,
    ): Result<List<Person>> = adapterFor(server).inheritedEpisodePeople(server, detail)

    suspend fun compareSources(
        servers: List<SavedServer>,
        currentServerId: String?,
        title: String,
        tmdbId: Int? = null,
        mediaType: String? = null,
        year: Int? = null,
        seasonNumber: Int? = null,
        episodeNumber: Int? = null,
        forceRefresh: Boolean = false,
        titleOnly: Boolean = false,
        onSource: (ServerSource) -> Unit = {},
    ): List<ServerSource> =
        coroutineScope {
            val permits = Semaphore(4)
            val callbackLock = Mutex()
            servers
                .map { server ->
                    async {
                        permits.withPermit {
                            val unavailable =
                                ServerSource(
                                    serverId = server.id,
                                    serverName = server.serverName,
                                    isCurrent = server.id == currentServerId,
                                    itemId = null,
                                    source = null,
                                    reachable = false,
                                )
                            val coolingDown = !forceRefresh && sourceLookupCooldown.blocked(server)
                            val source =
                                if (coolingDown) {
                                    unavailable
                                } else if (server.kind == MediaServerKind.Plex) {
                                    withTimeoutOrNull(8_000L) {
                                        plex
                                            .compareSources(
                                                listOf(server),
                                                currentServerId,
                                                title,
                                                tmdbId,
                                                mediaType,
                                                year,
                                                seasonNumber,
                                                episodeNumber,
                                                forceRefresh = forceRefresh,
                                                titleOnly = titleOnly,
                                            ).single()
                                    } ?: unavailable
                                } else {
                                    sourceService
                                        .compareSources(
                                            listOf(server),
                                            currentServerId,
                                            title,
                                            tmdbId,
                                            mediaType,
                                            year,
                                            seasonNumber,
                                            episodeNumber,
                                            forceRefresh = forceRefresh,
                                            titleOnly = titleOnly,
                                        ).single()
                                }
                            // A skipped lookup must not perpetually extend its own cooldown.
                            if (!coolingDown) sourceLookupCooldown.record(server, source.reachable)
                            callbackLock.withLock { onSource(source) }
                            source
                        }
                    }
                }.awaitAll()
        }

    suspend fun seasons(
        server: SavedServer,
        seriesId: String,
    ): Result<List<Season>> = adapterFor(server).seasons(server, seriesId)

    suspend fun seriesProviderIndex(server: SavedServer): Result<Map<String, String>> =
        adapterFor(server).seriesProviderIndex(server)

    suspend fun seriesIdentityCatalog(server: SavedServer): Result<List<LibrarySeriesIdentity>> =
        adapterFor(server).seriesIdentityCatalog(server)

    suspend fun movieProviderIndex(server: SavedServer): Result<Map<String, ProviderHit>> =
        adapterFor(server).movieProviderIndex(server)

    /** Episodes of a season (or of the whole series when [seasonId] is null). */
    suspend fun episodes(
        server: SavedServer,
        seriesId: String,
        seasonId: String?,
        includeMediaSources: Boolean = false,
        seasonNumber: Int? = null,
    ): Result<List<Episode>> =
        adapterFor(server).episodes(
            server = server,
            seriesId = seriesId,
            seasonId = seasonId,
            includeMediaSources = includeMediaSources,
            seasonNumber = seasonNumber,
        )

    suspend fun trickplayInfo(
        server: SavedServer,
        itemId: String,
        mediaSourceId: String = itemId,
    ): Result<TrickplayInfo?> = adapterFor(server).trickplayInfo(server, itemId, mediaSourceId)

    /** The videos of one folder, in name order: the queue for a video outside any series. */
    suspend fun folderVideos(
        server: SavedServer,
        folderId: String,
    ): Result<List<Episode>> = adapterFor(server).folderVideos(server, folderId)

    /** Jellyfin's intro/recap/outro segments for [itemId]; empty for other servers. */
    suspend fun mediaSegments(
        server: SavedServer,
        itemId: String,
    ): Result<List<PlaybackSegment>> = adapterFor(server).mediaSegments(server, itemId)

    suspend fun searchRemoteSubtitles(
        server: SavedServer,
        itemId: String,
        language: String = "zh",
    ): Result<List<RemoteSubtitleInfoDto>> = adapterFor(server).searchRemoteSubtitles(server, itemId, language)

    suspend fun downloadRemoteSubtitle(
        server: SavedServer,
        itemId: String,
        subtitleId: String,
    ): Result<Unit> = adapterFor(server).downloadRemoteSubtitle(server, itemId, subtitleId)
}
