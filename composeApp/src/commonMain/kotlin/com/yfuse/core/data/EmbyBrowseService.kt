package com.yfuse.core.data

import com.yfuse.core.data.dto.BaseItemDto
import com.yfuse.core.data.dto.ItemFiltersDto
import com.yfuse.core.data.dto.ItemsResponseDto
import com.yfuse.core.data.dto.PlaylistCreatedDto
import com.yfuse.core.data.dto.toMediaItem
import com.yfuse.core.logging.AppLog
import com.yfuse.core.model.LibraryPage
import com.yfuse.core.model.LibraryResolution
import com.yfuse.core.model.LibrarySort
import com.yfuse.core.model.MediaContainer
import com.yfuse.core.model.MediaContainerKind
import com.yfuse.core.model.MediaContainerPage
import com.yfuse.core.model.MediaServerKind
import com.yfuse.core.model.SavedServer
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import kotlinx.coroutines.CancellationException

internal class EmbyBrowseService(
    private val client: HttpClient,
    private val progress: PlaybackProgressProjection = PlaybackProgressProjection(),
) {
    /** Real BoxSet and Playlist containers visible to this Emby user. */
    suspend fun mediaContainers(server: SavedServer): Result<List<MediaContainer>> =
        embyApiCall("media_containers") {
            fetchMediaContainers(server, kind = null, startIndex = 0, limit = MEDIA_CONTAINER_LIMIT)
                .containers
        }

    /** A server-paged directory of one container type for the library's 查看全部 route. */
    suspend fun mediaContainersPage(
        server: SavedServer,
        kind: MediaContainerKind,
        startIndex: Int = 0,
        limit: Int = LIBRARY_PAGE_SIZE,
    ): Result<MediaContainerPage> =
        embyApiCall("media_containers_page") {
            fetchMediaContainers(server, kind, startIndex, limit)
        }

    /** Adds an existing media item to an existing server-owned BoxSet or Playlist. */
    suspend fun addItemToMediaContainer(
        server: SavedServer,
        containerId: String,
        kind: MediaContainerKind,
        itemId: String,
    ): Result<Unit> =
        embyApiCall("add_item_to_media_container") {
            val path =
                when (kind) {
                    MediaContainerKind.BoxSet -> "Collections/${embyPath(containerId)}/Items"
                    MediaContainerKind.Playlist -> "Playlists/${embyPath(containerId)}/Items"
                }
            client.post("${server.baseUrl}/$path") {
                header("X-Emby-Token", server.accessToken)
                parameter("Ids", itemId)
                if (kind == MediaContainerKind.Playlist) parameter("UserId", server.userId)
            }
        }

    /**
     * Removes one membership. PlaylistService requires its entry id; substituting [itemId]
     * can remove nothing or the wrong repeated occurrence, so a missing entry id fails closed.
     */
    suspend fun removeItemFromMediaContainer(
        server: SavedServer,
        containerId: String,
        kind: MediaContainerKind,
        itemId: String,
        playlistItemId: String? = null,
    ): Result<Unit> =
        embyApiCall("remove_item_from_media_container") {
            when (kind) {
                MediaContainerKind.BoxSet ->
                    client.delete(
                        "${server.baseUrl}/Collections/${embyPath(containerId)}/Items",
                    ) {
                        header("X-Emby-Token", server.accessToken)
                        parameter("Ids", itemId)
                    }

                MediaContainerKind.Playlist -> {
                    val entryId =
                        requireNotNull(playlistItemId?.takeIf(String::isNotBlank)) {
                            "PlaylistItemId is required to remove a playlist entry"
                        }
                    client.delete(
                        "${server.baseUrl}/Playlists/${embyPath(containerId)}/Items",
                    ) {
                        header("X-Emby-Token", server.accessToken)
                        parameter("EntryIds", entryId)
                    }
                }
            }
        }

    /**
     * Emby has no special “watch later” flag. It is represented by a real
     * user playlist so it follows the account across clients and servers.
     */
    suspend fun addToWatchLater(
        server: SavedServer,
        itemId: String,
    ): Result<Unit> =
        embyApiCall("add_to_watch_later") {
            val playlistId = findWatchLaterPlaylistId(server)
            if (playlistId != null) {
                if (findWatchLaterMembership(server, itemId)?.matched == true) return@embyApiCall
                client.post("${server.baseUrl}/Playlists/${embyPath(playlistId)}/Items") {
                    header("X-Emby-Token", server.accessToken)
                    parameter("Ids", itemId)
                    parameter("UserId", server.userId)
                }
            } else {
                val created: PlaylistCreatedDto =
                    client
                        .post("${server.baseUrl}/Playlists") {
                            header("X-Emby-Token", server.accessToken)
                            parameter("UserId", server.userId)
                            parameter("Name", "稍后观看")
                            parameter("Ids", itemId)
                        }.body()
                require(!created.Id.isNullOrBlank()) { "playlist was not created" }
            }
        }

    suspend fun isInWatchLater(
        server: SavedServer,
        itemId: String,
    ): Result<Boolean> =
        embyApiCall("watch_later_membership") {
            findWatchLaterMembership(server, itemId)?.matched == true
        }

    suspend fun removeFromWatchLater(
        server: SavedServer,
        itemId: String,
    ): Result<Unit> =
        embyApiCall("remove_from_watch_later") {
            val membership = findWatchLaterMembership(server, itemId) ?: return@embyApiCall
            if (!membership.matched) return@embyApiCall
            require(membership.entryIds.isNotEmpty()) {
                "PlaylistItemId is required to remove a watch-later entry"
            }
            client.delete(
                "${server.baseUrl}/Playlists/${embyPath(membership.playlistId)}/Items",
            ) {
                header("X-Emby-Token", server.accessToken)
                parameter("EntryIds", membership.entryIds.joinToString(","))
            }
        }

    /**
     * One page inside a real BoxSet or Playlist.
     *
     * PlaylistService deliberately exposes no sort parameters: omitting them preserves the
     * server's hand-arranged order. BoxSet is a folder and therefore uses the normal user Items
     * endpoint with ParentId, where the existing sort and genre controls remain valid.
     */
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
        embyApiCall("media_container_items") {
            val dto: ItemsResponseDto =
                when (kind) {
                    MediaContainerKind.BoxSet ->
                        client
                            .get("${server.baseUrl}/Users/${embyPath(server.userId)}/Items") {
                                header("X-Emby-Token", server.accessToken)
                                parameter("ParentId", containerId)
                                parameter("Recursive", false)
                                parameter("IncludeItemTypes", "Movie,Series,Episode,Video,MusicVideo")
                                parameter("SortBy", sort.sortBy)
                                parameter("SortOrder", if (sort.descending) "Descending" else "Ascending")
                                if (!genre.isNullOrBlank()) parameter("Genres", genre)
                                applyServerResolutionFilter(resolution)
                                containerItemParameters(startIndex, limit, includePlaylistItemId = false)
                            }.body()

                    MediaContainerKind.Playlist ->
                        client
                            .get("${server.baseUrl}/Playlists/${embyPath(containerId)}/Items") {
                                header("X-Emby-Token", server.accessToken)
                                parameter("UserId", server.userId)
                                // No SortBy/SortOrder here: this endpoint's original order is meaningful.
                                containerItemParameters(startIndex, limit, includePlaylistItemId = true)
                            }.body()
                }
            LibraryPage(
                items = dto.Items.map { progress.project(server, it).toMediaItem() },
                totalCount =
                    pageTotal(
                        reportedTotal = dto.TotalRecordCount,
                        startIndex = startIndex,
                        itemCount = dto.Items.size,
                        limit = limit,
                    ),
                startIndex = startIndex,
            )
        }

    /** Genre facets apply to BoxSet folders, never to a hand-ordered Playlist. */
    suspend fun mediaContainerGenres(
        server: SavedServer,
        containerId: String,
        kind: MediaContainerKind,
    ): Result<List<String>> {
        if (kind == MediaContainerKind.Playlist) return Result.success(emptyList())
        return runCatching {
            val dto: ItemsResponseDto =
                client
                    .get("${server.baseUrl}/Genres") {
                        header("X-Emby-Token", server.accessToken)
                        parameter("UserId", server.userId)
                        parameter("ParentId", containerId)
                        parameter("IncludeItemTypes", "Movie,Series,Episode,Video,MusicVideo")
                        parameter("SortBy", "SortName")
                        parameter("SortOrder", "Ascending")
                        parameter("Limit", LIBRARY_GENRE_LIMIT)
                    }.body()
            dedupeBilingualGenreLabels(
                dto.Items.mapNotNull { it.Name?.takeIf(String::isNotBlank) },
            )
        }.onFailure {
            if (it is CancellationException) throw it
            AppLog.warning(
                category = "emby",
                event = "container_genres_unavailable",
                message = "Collection genre facet is unavailable",
                throwable = it,
                attributes = mapOf("containerId" to containerId),
            )
        }
    }

    /**
     * One page of a library, for the "see all" grid.
     *
     * The normal route pages Movie/Series directly. A resolution filter cannot do that: Series is
     * a folder-like item and does not own the episode video stream, so applying IsHD/VideoTypes to
     * Series filters the show out before Yfuse ever sees it. Filtered pages therefore scan the real
     * playable Movie/Episode rows and collapse Episode -> Series before cards are fetched.
     */
    suspend fun libraryItems(
        server: SavedServer,
        libraryId: String,
        sort: LibrarySort = LibrarySort.RecentlyAdded,
        genre: String? = null,
        startIndex: Int = 0,
        limit: Int = LIBRARY_PAGE_SIZE,
        resolution: LibraryResolution = LibraryResolution.All,
        unplayedOnly: Boolean = false,
        /** A tag from [libraryTags] — 短剧, 甜宠 — the same way as [genre]. */
        tag: String? = null,
    ): Result<LibraryPage> =
        embyApiCall("library_items") {
            when (libraryId) {
                FAVORITES_COLLECTION_ID ->
                    return@embyApiCall fetchFavorites(server, limit, startIndex, sort, resolution)
                        .toLibraryPage(startIndex)
                // The playlist's own order is the one the user arranged, so 稍后观看 ignores
                // [sort] rather than overriding that with a column of its own choosing.
                WATCH_LATER_COLLECTION_ID ->
                    return@embyApiCall fetchWatchLater(server, limit, startIndex)
                        .toLibraryPage(startIndex)
            }
            if (resolution != LibraryResolution.All) {
                return@embyApiCall fetchResolutionFilteredLibraryPage(
                    server = server,
                    libraryId = libraryId,
                    sort = sort,
                    genre = genre,
                    startIndex = startIndex,
                    limit = limit,
                    resolution = resolution,
                    tag = tag,
                )
            }
            val dto: ItemsResponseDto =
                client
                    .get("${server.baseUrl}/Users/${embyPath(server.userId)}/Items") {
                        header("X-Emby-Token", server.accessToken)
                        parameter("ParentId", libraryId)
                        parameter("Recursive", true)
                        parameter("IncludeItemTypes", LIBRARY_ITEM_TYPES)
                        parameter("SortBy", sort.sortBy)
                        parameter("SortOrder", if (sort.descending) "Descending" else "Ascending")
                        if (!genre.isNullOrBlank()) parameter("Genres", genre)
                        if (!tag.isNullOrBlank()) parameter("Tags", tag)
                        if (unplayedOnly) parameter("IsPlayed", false)
                        libraryCardParameters(startIndex, limit)
                    }.body()
            LibraryPage(
                items = dto.Items.map { progress.project(server, it).toMediaItem() },
                totalCount =
                    pageTotal(
                        reportedTotal = dto.TotalRecordCount,
                        startIndex = startIndex,
                        itemCount = dto.Items.size,
                        limit = limit,
                    ),
                startIndex = startIndex,
            )
        }

    /**
     * Filters the actual playable stream rows, then maps every matching episode back to its Series.
     * This keeps the category page a Movie/Series grid instead of turning one show into hundreds of
     * episode cards. The server-side MinWidth hint keeps the scan bounded, while MediaSources are
     * still verified because server metadata and filtering behavior can vary.
     */
    private suspend fun fetchResolutionFilteredLibraryPage(
        server: SavedServer,
        libraryId: String,
        sort: LibrarySort,
        genre: String?,
        startIndex: Int,
        limit: Int,
        resolution: LibraryResolution,
        tag: String? = null,
    ): LibraryPage {
        val canonicalIds = mutableListOf<String>()
        val seenIds = mutableSetOf<String>()
        val targetCount =
            (startIndex.coerceAtLeast(0) + limit.coerceAtLeast(1) + 1)
                .coerceAtMost(MAX_RESOLUTION_CANONICAL_ITEMS)
        var rawStartIndex = 0
        var exhausted = false
        var scannedPages = 0

        while (
            !exhausted &&
            canonicalIds.size < targetCount &&
            scannedPages < MAX_RESOLUTION_SCAN_PAGES
        ) {
            val dto: ItemsResponseDto =
                client
                    .get("${server.baseUrl}/Users/${embyPath(server.userId)}/Items") {
                        header("X-Emby-Token", server.accessToken)
                        parameter("ParentId", libraryId)
                        parameter("Recursive", true)
                        parameter("IncludeItemTypes", "Movie,Episode,Video")
                        parameter("SortBy", sort.sortBy)
                        parameter("SortOrder", if (sort.descending) "Descending" else "Ascending")
                        if (!genre.isNullOrBlank()) parameter("Genres", genre)
                        if (!tag.isNullOrBlank()) parameter("Tags", tag)
                        applyServerResolutionFilter(resolution)
                        parameter(
                            "Fields",
                            "ProductionYear,CommunityRating,SeriesId,MediaSources,ProviderIds,SeriesPrimaryImageTag",
                        )
                        if (rawStartIndex > 0) parameter("StartIndex", rawStartIndex)
                        parameter("Limit", RESOLUTION_SCAN_PAGE_SIZE)
                    }.body()
            scannedPages++

            dto.Items
                .asSequence()
                .filter { item -> resolution != LibraryResolution.FourK || item.isFourKPlayable() }
                .mapNotNull(BaseItemDto::canonicalLibraryCardId)
                .forEach { id ->
                    if (seenIds.add(id)) canonicalIds += id
                }

            val pageSize = dto.Items.size
            rawStartIndex += pageSize
            val reportedTotal = dto.TotalRecordCount
            exhausted =
                pageSize == 0 ||
                pageSize < RESOLUTION_SCAN_PAGE_SIZE ||
                (reportedTotal != null && rawStartIndex >= reportedTotal)
        }

        val pageIds =
            canonicalIds
                .drop(startIndex.coerceAtLeast(0))
                .take(limit.coerceAtLeast(0))
        if (pageIds.isEmpty()) {
            return LibraryPage(
                items = emptyList(),
                totalCount = if (exhausted) canonicalIds.size else canonicalIds.size + 1,
                startIndex = startIndex,
            )
        }

        val cards: ItemsResponseDto =
            client
                .get("${server.baseUrl}/Users/${embyPath(server.userId)}/Items") {
                    header("X-Emby-Token", server.accessToken)
                    parameter("Ids", pageIds.joinToString(","))
                    parameter("Recursive", true)
                    parameter("IncludeItemTypes", LIBRARY_ITEM_TYPES)
                    parameter(
                        "Fields",
                        "ProductionYear,CommunityRating,Overview,ProviderIds,BackdropImageTags,ParentBackdropItemId," +
                            "ParentBackdropImageTags,SeriesPrimaryImageTag,UserData,RunTimeTicks,DateCreated",
                    )
                    parameter("EnableImageTypes", "Primary,Backdrop")
                    parameter("EnableUserData", true)
                    parameter("ImageTypeLimit", 2)
                    parameter("Limit", pageIds.size)
                }.body()
        val cardsById = cards.Items.associateBy(BaseItemDto::Id)
        val items = pageIds.mapNotNull(cardsById::get).map { progress.project(server, it).toMediaItem() }
        val totalCount =
            if (exhausted) {
                canonicalIds.size
            } else {
                maxOf(canonicalIds.size, startIndex + items.size + 1)
            }
        return LibraryPage(
            items = items,
            totalCount = totalCount,
            startIndex = startIndex,
        )
    }

    /**
     * The genres present in one library, for the grid's filter row.
     *
     * Failure stays separate from a valid empty facet so the grid can keep showing its
     * content while still allowing an explicit retry to recover the filter row.
     */
    suspend fun libraryGenres(
        server: SavedServer,
        libraryId: String,
    ): Result<List<String>> {
        if (libraryId == FAVORITES_COLLECTION_ID || libraryId == WATCH_LATER_COLLECTION_ID) {
            return Result.success(emptyList())
        }
        return runCatching {
            val dto: ItemsResponseDto =
                client
                    .get("${server.baseUrl}/Genres") {
                        header("X-Emby-Token", server.accessToken)
                        parameter("UserId", server.userId)
                        parameter("ParentId", libraryId)
                        parameter("IncludeItemTypes", LIBRARY_ITEM_TYPES)
                        parameter("SortBy", "SortName")
                        parameter("SortOrder", "Ascending")
                        parameter("Limit", LIBRARY_GENRE_LIMIT)
                    }.body()
            dedupeBilingualGenreLabels(
                dto.Items.mapNotNull { it.Name?.takeIf(String::isNotBlank) },
            )
        }.onFailure {
            if (it is CancellationException) throw it
            AppLog.warning(
                category = "emby",
                event = "library_genres_unavailable",
                message = "Library genre facet is unavailable; the filter row stays hidden",
                throwable = it,
                attributes = mapOf("libraryId" to libraryId),
            )
        }
    }

    /**
     * The tags used in one library — 短剧, 甜宠, 逆袭 — for the grid's filter row beside its
     * genres: libraries of 短剧 are told apart by tags far more than by genre. Jellyfin lists them
     * under /Items/Filters, Emby under /Tags. Failure, or none, leaves the row with genres alone.
     */
    suspend fun libraryTags(
        server: SavedServer,
        libraryId: String,
    ): Result<List<String>> {
        if (libraryId == FAVORITES_COLLECTION_ID || libraryId == WATCH_LATER_COLLECTION_ID) {
            return Result.success(emptyList())
        }
        return runCatching {
            val names =
                if (server.kind == MediaServerKind.Jellyfin) {
                    val dto: ItemFiltersDto =
                        client
                            .get("${server.baseUrl}/Items/Filters") {
                                header("X-Emby-Token", server.accessToken)
                                parameter("UserId", server.userId)
                                parameter("ParentId", libraryId)
                                parameter("IncludeItemTypes", LIBRARY_ITEM_TYPES)
                            }.body()
                    dto.Tags.orEmpty()
                } else {
                    val dto: ItemsResponseDto =
                        client
                            .get("${server.baseUrl}/Tags") {
                                header("X-Emby-Token", server.accessToken)
                                parameter("UserId", server.userId)
                                parameter("ParentId", libraryId)
                                parameter("IncludeItemTypes", LIBRARY_ITEM_TYPES)
                                parameter("Recursive", true)
                                parameter("SortBy", "SortName")
                                parameter("SortOrder", "Ascending")
                                parameter("Limit", LIBRARY_TAG_LIMIT)
                            }.body()
                    dto.Items.mapNotNull { it.Name }
                }
            names
                .map(String::trim)
                .filter(String::isNotBlank)
                .distinct()
                .take(LIBRARY_TAG_LIMIT)
        }.onFailure {
            if (it is CancellationException) throw it
            AppLog.warning(
                category = "emby",
                event = "library_tags_unavailable",
                message = "Library tag facet is unavailable; the filter row keeps its genres",
                throwable = it,
                attributes = mapOf("libraryId" to libraryId),
            )
        }
    }

    private suspend fun findWatchLaterPlaylistId(server: SavedServer): String? {
        val playlists: ItemsResponseDto =
            client
                .get("${server.baseUrl}/Users/${embyPath(server.userId)}/Items") {
                    header("X-Emby-Token", server.accessToken)
                    parameter("Recursive", true)
                    parameter("IncludeItemTypes", "Playlist")
                    parameter("SearchTerm", "稍后观看")
                    parameter("Limit", 20)
                }.body()
        return playlists.Items
            .firstOrNull { it.Name.equals("稍后观看", ignoreCase = true) }
            ?.Id
    }

    private suspend fun findWatchLaterMembership(
        server: SavedServer,
        itemId: String,
    ): WatchLaterMembership? {
        val playlistId = findWatchLaterPlaylistId(server) ?: return null
        val entryIds = mutableListOf<String>()
        var matched = false
        var startIndex = 0
        repeat(MAX_WATCH_LATER_MEMBERSHIP_PAGES) {
            val dto: ItemsResponseDto =
                client
                    .get("${server.baseUrl}/Playlists/${embyPath(playlistId)}/Items") {
                        header("X-Emby-Token", server.accessToken)
                        parameter("UserId", server.userId)
                        parameter("Fields", "PlaylistItemId")
                        if (startIndex > 0) parameter("StartIndex", startIndex)
                        parameter("Limit", WATCH_LATER_MEMBERSHIP_PAGE_SIZE)
                    }.body()
            dto.Items
                .filter { it.Id == itemId }
                .forEach { item ->
                    matched = true
                    item.PlaylistItemId
                        ?.takeIf(String::isNotBlank)
                        ?.let(entryIds::add)
                }
            val pageSize = dto.Items.size
            val total = dto.TotalRecordCount
            if (
                pageSize == 0 ||
                pageSize < WATCH_LATER_MEMBERSHIP_PAGE_SIZE ||
                (total != null && startIndex + pageSize >= total)
            ) {
                return WatchLaterMembership(playlistId, matched, entryIds.distinct())
            }
            startIndex += pageSize
        }
        return WatchLaterMembership(playlistId, matched, entryIds.distinct())
    }

    internal suspend fun fetchMediaContainers(
        server: SavedServer,
        kind: MediaContainerKind?,
        startIndex: Int,
        limit: Int,
    ): MediaContainerPage {
        val dto: ItemsResponseDto =
            client
                .get("${server.baseUrl}/Users/${embyPath(server.userId)}/Items") {
                    header("X-Emby-Token", server.accessToken)
                    parameter("Recursive", true)
                    parameter(
                        "IncludeItemTypes",
                        when (kind) {
                            MediaContainerKind.BoxSet -> "BoxSet"
                            MediaContainerKind.Playlist -> "Playlist"
                            null -> "BoxSet,Playlist"
                        },
                    )
                    parameter("SortBy", "SortName")
                    parameter("SortOrder", "Ascending")
                    parameter("Fields", "ChildCount")
                    parameter("EnableImageTypes", "Primary")
                    parameter("ImageTypeLimit", 1)
                    if (startIndex > 0) parameter("StartIndex", startIndex)
                    parameter("Limit", limit)
                }.body()
        val containers =
            dto.Items.mapNotNull { item ->
                val kind =
                    when (item.Type) {
                        "BoxSet" -> MediaContainerKind.BoxSet
                        "Playlist" -> MediaContainerKind.Playlist
                        else -> null
                    } ?: return@mapNotNull null
                MediaContainer(
                    id = item.Id,
                    title = item.Name?.takeIf(String::isNotBlank) ?: return@mapNotNull null,
                    kind = kind,
                    serverId = server.id,
                    posterTag = item.ImageTags?.get("Primary"),
                    itemCount = item.ChildCount,
                )
            }
        return MediaContainerPage(
            containers = containers,
            totalCount =
                pageTotal(
                    reportedTotal = dto.TotalRecordCount,
                    startIndex = startIndex,
                    itemCount = dto.Items.size,
                    limit = limit,
                ),
            startIndex = startIndex,
        )
    }

    private fun io.ktor.client.request.HttpRequestBuilder.containerItemParameters(
        startIndex: Int,
        limit: Int,
        includePlaylistItemId: Boolean,
    ) {
        val fields =
            buildString {
                append(
                    "ProductionYear,CommunityRating,Overview,ProviderIds,BackdropImageTags,ParentBackdropItemId," +
                        "ParentBackdropImageTags,SeriesPrimaryImageTag,UserData,RunTimeTicks",
                )
                if (includePlaylistItemId) append(",PlaylistItemId")
            }
        parameter("Fields", fields)
        parameter("EnableImageTypes", "Primary,Backdrop")
        parameter("EnableUserData", true)
        parameter("ImageTypeLimit", 2)
        if (startIndex > 0) parameter("StartIndex", startIndex)
        parameter("Limit", limit)
    }

    private fun io.ktor.client.request.HttpRequestBuilder.libraryCardParameters(
        startIndex: Int,
        limit: Int,
    ) {
        parameter(
            "Fields",
            "ProductionYear,CommunityRating,Overview,ProviderIds,BackdropImageTags,ParentBackdropItemId," +
                "ParentBackdropImageTags,SeriesPrimaryImageTag,UserData,RunTimeTicks,DateCreated",
        )
        parameter("EnableImageTypes", "Primary,Backdrop")
        parameter("EnableUserData", true)
        parameter("ImageTypeLimit", 2)
        if (startIndex > 0) parameter("StartIndex", startIndex)
        parameter("Limit", limit)
    }

    private fun io.ktor.client.request.HttpRequestBuilder.applyServerResolutionFilter(resolution: LibraryResolution) {
        when (resolution) {
            LibraryResolution.All -> Unit
            LibraryResolution.FourK -> {
                parameter("IsHD", true)
                parameter("MinWidth", 2_560)
            }
            LibraryResolution.Hd -> parameter("IsHD", true)
            LibraryResolution.Sd -> parameter("IsHD", false)
            LibraryResolution.DolbyVision -> {
                parameter("IsHD", true)
                parameter("ExtendedVideoTypes", "DolbyVision")
            }
            LibraryResolution.BluRay -> {
                parameter("IsHD", true)
                parameter("VideoTypes", "Bluray")
            }
        }
    }

    internal suspend fun fetchFavorites(
        server: SavedServer,
        limit: Int,
        startIndex: Int = 0,
        sort: LibrarySort = LibrarySort.RecentlyAdded,
        resolution: LibraryResolution = LibraryResolution.All,
    ): PersonalCollection {
        val dto: ItemsResponseDto =
            client
                .get("${server.baseUrl}/Users/${embyPath(server.userId)}/Items") {
                    header("X-Emby-Token", server.accessToken)
                    parameter("Recursive", true)
                    parameter("Filters", "IsFavorite")
                    parameter("IncludeItemTypes", LIBRARY_ITEM_TYPES)
                    parameter("SortBy", sort.sortBy)
                    parameter("SortOrder", if (sort.descending) "Descending" else "Ascending")
                    applyServerResolutionFilter(resolution)
                    personalCollectionParameters(limit, startIndex)
                }.body()
        return dto.toPersonalCollection(server, startIndex, limit)
    }

    internal suspend fun fetchWatchLater(
        server: SavedServer,
        limit: Int,
        startIndex: Int = 0,
    ): PersonalCollection {
        val playlistId =
            findWatchLaterPlaylistId(server)
                ?: return PersonalCollection(emptyList(), 0)
        val dto: ItemsResponseDto =
            client
                .get("${server.baseUrl}/Playlists/${embyPath(playlistId)}/Items") {
                    header("X-Emby-Token", server.accessToken)
                    parameter("UserId", server.userId)
                    personalCollectionParameters(limit, startIndex)
                }.body()
        return dto.toPersonalCollection(server, startIndex, limit)
    }

    private fun io.ktor.client.request.HttpRequestBuilder.personalCollectionParameters(
        limit: Int,
        startIndex: Int = 0,
    ) {
        parameter(
            "Fields",
            "ProductionYear,CommunityRating,Overview,ProviderIds,BackdropImageTags,ParentBackdropItemId," +
                "ParentBackdropImageTags,SeriesPrimaryImageTag,UserData,RunTimeTicks",
        )
        parameter("EnableImageTypes", "Primary,Backdrop")
        parameter("ImageTypeLimit", 2)
        if (startIndex > 0) parameter("StartIndex", startIndex)
        parameter("Limit", limit)
    }

    private fun ItemsResponseDto.toPersonalCollection(
        server: SavedServer,
        startIndex: Int,
        limit: Int,
    ): PersonalCollection =
        PersonalCollection(
            items = Items.map { progress.project(server, it).toMediaItem() },
            totalCount =
                pageTotal(
                    reportedTotal = TotalRecordCount,
                    startIndex = startIndex,
                    itemCount = Items.size,
                    limit = limit,
                ),
        )

    private fun PersonalCollection.toLibraryPage(startIndex: Int) =
        LibraryPage(
            items = items,
            totalCount = totalCount,
            startIndex = startIndex,
        )
}

private fun BaseItemDto.canonicalLibraryCardId(): String? =
    when {
        Type.equals("Movie", ignoreCase = true) || Type.equals("Video", ignoreCase = true) -> Id
        Type.equals("Episode", ignoreCase = true) -> SeriesId?.takeIf(String::isNotBlank)
        else -> null
    }

private fun BaseItemDto.isFourKPlayable(): Boolean =
    MediaSources
        .orEmpty()
        .asSequence()
        .flatMap { it.MediaStreams.orEmpty().asSequence() }
        .filter { it.Type.equals("Video", ignoreCase = true) }
        .any { stream ->
            val width = stream.Width ?: 0
            val height = stream.Height ?: 0
            val longEdge = maxOf(width, height)
            val shortEdge = minOf(width, height)
            longEdge >= 3_000 || shortEdge >= 1_600
        }

private data class WatchLaterMembership(
    val playlistId: String,
    val matched: Boolean,
    val entryIds: List<String>,
)

private const val RESOLUTION_SCAN_PAGE_SIZE = 200
private const val MAX_RESOLUTION_SCAN_PAGES = 50
private const val MAX_RESOLUTION_CANONICAL_ITEMS = 5_000
private const val WATCH_LATER_MEMBERSHIP_PAGE_SIZE = 200
private const val MAX_WATCH_LATER_MEMBERSHIP_PAGES = 50

/** At most this many tags in the filter row; a library tagged per title would otherwise flood it. */
private const val LIBRARY_TAG_LIMIT = 40

/**
 * What a library grid lists: films, series, and videos outside both — a home-video, mixed or
 * folder library of 短剧 kept as 01.mp4, 02.mp4 used to show an empty grid.
 */
private const val LIBRARY_ITEM_TYPES = "Movie,Series,Video"
