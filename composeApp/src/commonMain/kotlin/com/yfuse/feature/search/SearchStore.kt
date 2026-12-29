package com.yfuse.feature.search

import androidx.compose.runtime.Immutable
import com.arkivanov.mvikotlin.core.store.Reducer
import com.arkivanov.mvikotlin.core.store.Store
import com.arkivanov.mvikotlin.core.store.StoreFactory
import com.arkivanov.mvikotlin.extensions.coroutines.CoroutineExecutor
import com.arkivanov.mvikotlin.extensions.coroutines.coroutineBootstrapper
import com.yfuse.core.data.CrossServerMediaGroup
import com.yfuse.core.data.CrossServerMediaHit
import com.yfuse.core.data.EmbyRepository
import com.yfuse.core.data.MediaSearchFilter
import com.yfuse.core.data.MediaSearchPage
import com.yfuse.core.data.PlaybackPreferences
import com.yfuse.core.data.SearchHistory
import com.yfuse.core.data.ServerHealth
import com.yfuse.core.data.ServerHealthMonitor
import com.yfuse.core.data.ServerHealthStatus
import com.yfuse.core.data.ServerRegistry
import com.yfuse.core.data.aggregateCrossServerMedia
import com.yfuse.core.logging.AppLog
import com.yfuse.core.model.MediaItem
import com.yfuse.core.model.SavedServer
import com.yfuse.core.network.toUserMessage
import com.yfuse.core.util.currentIsoDate
import io.ktor.client.plugins.ResponseException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class ServerSearchGroup(
    val serverId: String,
    val serverName: String,
    val items: List<MediaItem> = emptyList(),
    val totalCount: Int = items.size,
    val error: String? = null,
    val loadingMore: Boolean = false,
    val retrying: Boolean = false,
    val loadMoreError: String? = null,
    /** The server-side offset of the next page; the card count drifts below it after de-duplication. */
    val nextStartIndex: Int = items.size,
) {
    val canLoadMore: Boolean get() = error == null && nextStartIndex < totalCount
}

data class SearchOption(
    val id: String,
    val label: String,
)

enum class SearchType(
    val label: String,
    val embyType: String?,
) {
    All("全部", null),
    Movie("影片", "Movie"),
    Series("剧集", "Series"),
}

enum class SearchWatchStatus(
    val label: String,
) {
    All("全部状态"),
    Unplayed("未看"),
    Played("已看"),
    Resumable("未看完"),
}

enum class SearchSort(
    val label: String,
    val sortBy: String?,
    val descending: Boolean,
) {
    Relevance("相关度", null, false),
    RecentlyAdded("最近添加", "DateCreated", true),
    YearNewest("年份", "ProductionYear", true),
    Rating("评分", "CommunityRating", true),
    Name("名称", "SortName", false),
}

data class PersonHit(
    val serverId: String,
    val serverName: String,
    val personId: String,
    val name: String,
    val imageTag: String?,
)

enum class SearchRecovery(
    val label: String,
) {
    AddServer("添加服务器"),
    ExitPlaylist("退出片单"),
    ClearFilters("重置筛选"),
    Retry("重试"),
}

/** Immutable for the same reasons as [com.yfuse.feature.home.HomeState]. */
@Immutable
data class SearchState(
    val query: String = "",
    val playlistName: String? = null,
    val playlistSource: String = "all",
    val searchedQuery: String = "",
    val loading: Boolean = false,
    val items: List<MediaItem> = emptyList(),
    val groups: List<ServerSearchGroup> = emptyList(),
    val aggregated: List<CrossServerMediaGroup> = emptyList(),
    /**
     * Whether the request under way merges every server's matches into one list (智能跨服务器片源)
     * rather than grouping them by server, so the placeholder can take the shape that lands.
     */
    val mergesServers: Boolean = false,
    val people: List<PersonHit> = emptyList(),
    val person: PersonHit? = null,
    val type: SearchType = SearchType.All,
    val serverOptions: List<SearchOption> = emptyList(),
    val serverId: String? = null,
    val libraryOptions: List<SearchOption> = emptyList(),
    val libraryId: String? = null,
    val year: Int? = null,
    val genreOptions: List<String> = emptyList(),
    val genre: String? = null,
    val watchStatus: SearchWatchStatus = SearchWatchStatus.All,
    val sort: SearchSort = SearchSort.Relevance,
    val recent: List<String> = emptyList(),
    val error: String? = null,
) {
    val hasSearched: Boolean get() = searchedQuery.isNotEmpty() || playlistName != null

    fun recovery(canManageServers: Boolean): SearchRecovery =
        when {
            error == null -> SearchRecovery.Retry
            serverOptions.isEmpty() && canManageServers -> SearchRecovery.AddServer
            serverId != null && serverOptions.none { it.id == serverId } ->
                if (playlistName != null) SearchRecovery.ExitPlaylist else SearchRecovery.ClearFilters
            else -> SearchRecovery.Retry
        }

    fun errorMessage(canManageServers: Boolean): String =
        if (serverOptions.isEmpty() && !canManageServers) {
            "当前资料没有可用服务器，请由家长关联"
        } else {
            error.orEmpty()
        }

    /**
     * The server whose 媒体库 and 风格 筛选 offers: the one picked there, or the only one there
     * is. Several servers with none picked share no libraries to choose from.
     */
    val facetServerId: String? get() = serverId ?: serverOptions.singleOrNull()?.id
    val visibleGroups: List<ServerSearchGroup>
        get() =
            if (type == SearchType.All) {
                groups.filter { it.error == null && it.items.isNotEmpty() }
            } else {
                groups.mapNotNull { group ->
                    if (group.error == null) {
                        group
                            .copy(items = group.items.filter { it.type == type.embyType })
                            .takeIf { it.items.isNotEmpty() }
                    } else {
                        null
                    }
                }
            }
    val unavailableGroups: List<ServerSearchGroup>
        get() = groups.filter { it.error != null }
    val emptyServerCount: Int
        get() = groups.count { it.error == null && it.items.isEmpty() }
    val visibleCount: Int get() = visibleGroups.sumOf { it.items.size }
    val visibleAggregated: List<CrossServerMediaGroup>
        get() =
            aggregated
                .filter { group ->
                    type.embyType == null || group.recommended.item.type == type.embyType
                }.let { groups ->
                    if (sort == SearchSort.Relevance) rankAggregatedSearch(groups, searchedQuery) else groups
                }
    val visibleResultCount: Int
        get() = if (aggregated.isNotEmpty()) visibleAggregated.size else visibleCount
    val availableTypes: List<SearchType>
        get() {
            // A selected type is fetched remotely, so keep every type reachable while it is
            // active. The unfiltered response can safely hide types that no server returned.
            if (type != SearchType.All) return SearchType.entries.toList()
            val presentTypes = groups.flatMap { it.items }.mapTo(HashSet()) { it.type }
            return SearchType.entries.filter { candidate ->
                candidate.embyType == null || candidate.embyType in presentTypes
            }
        }
    val filterCount: Int
        get() =
            listOf(
                serverId != null,
                libraryId != null,
                year != null,
                genre != null,
                watchStatus != SearchWatchStatus.All,
                sort != SearchSort.Relevance,
                type != SearchType.All,
            ).count { it }
    val yearOptions: List<Int>
        get() {
            val current = currentIsoDate().take(4).toIntOrNull() ?: 2026
            return (current downTo 1950).toList()
        }
}

private const val DEBOUNCE_MS = 300L
private const val RECENT_LIMIT = 8

sealed interface SearchIntent {
    /** File-index-only scope must not send its query to media servers. */
    data class SetRemoteSearchEnabled(
        val enabled: Boolean,
    ) : SearchIntent

    data class ApplyPlaylist(
        val rule: com.yfuse.core.data.SmartPlaylist,
    ) : SearchIntent

    data class QueryChanged(
        val value: String,
    ) : SearchIntent

    data object Submit : SearchIntent

    data object Retry : SearchIntent

    /** Null retries the failed servers only, leaving successful results in place. */
    data class RetryServer(
        val serverId: String? = null,
    ) : SearchIntent

    data object Clear : SearchIntent

    data class ForgetRecent(
        val term: String,
    ) : SearchIntent

    data object ClearRecent : SearchIntent

    data class SetType(
        val type: SearchType,
    ) : SearchIntent

    data class SetServer(
        val serverId: String?,
    ) : SearchIntent

    data class SetLibrary(
        val libraryId: String?,
    ) : SearchIntent

    data class SetYear(
        val year: Int?,
    ) : SearchIntent

    data class SetGenre(
        val genre: String?,
    ) : SearchIntent

    data class SetWatchStatus(
        val status: SearchWatchStatus,
    ) : SearchIntent

    data class SetSort(
        val sort: SearchSort,
    ) : SearchIntent

    data object ClearFilters : SearchIntent

    /** Leaves a smart playlist: its name and every filter it brought go together. */
    data object ExitPlaylist : SearchIntent

    data class SelectPerson(
        val person: PersonHit?,
    ) : SearchIntent

    data class LoadMore(
        val serverId: String,
    ) : SearchIntent
}

private sealed interface SearchMsg {
    data class ProfileChanged(
        val terms: List<String>,
    ) : SearchMsg

    data class ServerRetrying(
        val serverId: String,
    ) : SearchMsg

    data class ServerRetried(
        val query: String,
        val groups: List<ServerSearchGroup>,
        val aggregated: List<CrossServerMediaGroup>,
    ) : SearchMsg

    data class Playlist(
        val rule: com.yfuse.core.data.SmartPlaylist,
    ) : SearchMsg

    data class QueryChanged(
        val value: String,
    ) : SearchMsg

    data class Loading(
        val query: String,
        val merges: Boolean = false,
    ) : SearchMsg

    data class Loaded(
        val query: String,
        val groups: List<ServerSearchGroup>,
        val aggregated: List<CrossServerMediaGroup> = emptyList(),
    ) : SearchMsg

    data class PartialLoaded(
        val query: String,
        val groups: List<ServerSearchGroup>,
        val aggregated: List<CrossServerMediaGroup> = emptyList(),
    ) : SearchMsg

    data class Failed(
        val query: String,
        val message: String,
    ) : SearchMsg

    data class People(
        val values: List<PersonHit>,
    ) : SearchMsg

    data class Recent(
        val terms: List<String>,
    ) : SearchMsg

    data class Type(
        val value: SearchType,
    ) : SearchMsg

    data class ServerOptions(
        val values: List<SearchOption>,
    ) : SearchMsg

    data class ServerFilter(
        val value: String?,
    ) : SearchMsg

    data class Libraries(
        val values: List<SearchOption>,
    ) : SearchMsg

    data class LibraryFilter(
        val value: String?,
    ) : SearchMsg

    data class Genres(
        val values: List<String>,
    ) : SearchMsg

    data class YearFilter(
        val value: Int?,
    ) : SearchMsg

    data class GenreFilter(
        val value: String?,
    ) : SearchMsg

    data class WatchFilter(
        val value: SearchWatchStatus,
    ) : SearchMsg

    data class SortFilter(
        val value: SearchSort,
    ) : SearchMsg

    data class PersonLoading(
        val person: PersonHit,
    ) : SearchMsg

    data class PersonLoaded(
        val person: PersonHit,
        val group: ServerSearchGroup,
    ) : SearchMsg

    data class PersonFailed(
        val person: PersonHit,
        val message: String,
    ) : SearchMsg

    data class LoadingMore(
        val serverId: String,
    ) : SearchMsg

    data class MoreLoaded(
        val query: String,
        val serverId: String,
        val page: MediaSearchPage,
        val health: Map<String, ServerHealth>,
    ) : SearchMsg

    data class MoreFailed(
        val query: String,
        val serverId: String,
        val message: String,
    ) : SearchMsg

    data object FiltersCleared : SearchMsg

    data object PlaylistExited : SearchMsg

    data object Cleared : SearchMsg
}

private sealed interface SearchAction {
    data object ProfileChanged : SearchAction

    /** The saved servers as they are now, after one was added, removed or renamed. */
    data class Servers(
        val options: List<SearchOption>,
        val excluded: Set<String>,
    ) : SearchAction
}

class SearchStoreFactory(
    private val storeFactory: StoreFactory,
    private val repo: EmbyRepository,
    private val registry: ServerRegistry,
    private val history: SearchHistory? = null,
    private val playbackPreferences: PlaybackPreferences? = null,
    private val healthMonitor: ServerHealthMonitor? = null,
) {
    private fun serverOptions(servers: List<SavedServer> = registry.data.value.servers) =
        servers.map { SearchOption(it.id, it.serverName) }

    fun create(): Store<SearchIntent, SearchState, Nothing> =
        storeFactory.create(
            name = "SearchStore",
            initialState = SearchState(recent = history?.load().orEmpty(), serverOptions = serverOptions()),
            bootstrapper =
                coroutineBootstrapper<SearchAction> {
                    // Whether there is exactly one server decides what 筛选 offers, so the list is
                    // followed as it changes rather than read once per search.
                    val initialOwner = history?.namespace?.value
                    var previousOwner = initialOwner
                    history
                        ?.namespace
                        ?.onEach { owner ->
                            if (previousOwner != owner) dispatch(SearchAction.ProfileChanged)
                            previousOwner = owner
                        }?.launchIn(this)
                    registry.data
                        .map { data ->
                            SearchAction.Servers(
                                serverOptions(data.servers),
                                data.servers
                                    .filterNot { it.aggregateEnabled }
                                    .map { it.id }
                                    .toSet(),
                            )
                        }.distinctUntilChanged()
                        .onEach { dispatch(it) }
                        .launchIn(this)
                },
            executorFactory = ::ExecutorImpl,
            reducer = ReducerImpl,
        )

    private inner class ExecutorImpl :
        CoroutineExecutor<SearchIntent, SearchAction, SearchState, SearchMsg, Nothing>() {
        private var debounceJob: Job? = null
        private var personJob: Job? = null
        private var searchJob: Job? = null
        private var peopleJob: Job? = null
        private val loadMoreJobs = mutableMapOf<String, Job>()
        private val retryJobs = mutableMapOf<String, Job>()
        private var searchGeneration = 0L
        private var remoteSearchEnabled = true
        private var excludedServers = emptySet<String>()

        /** The server whose 媒体库 the state offers, loaded or on the way. */
        private var librariesFor: String? = null
        private var librariesJob: Job? = null

        /** The server, and the library within it, whose 风格 the state offers, loaded or on the way. */
        private var genresFor: Pair<String, String?>? = null
        private var genresJob: Job? = null

        private fun cancelInFlight() {
            searchGeneration++
            retryJobs.values.forEach { it.cancel() }
            retryJobs.clear()
            searchJob?.cancel()
            peopleJob?.cancel()
            personJob?.cancel()
            loadMoreJobs.values.forEach { it.cancel() }
            loadMoreJobs.clear()
        }

        override fun executeAction(action: SearchAction) {
            when (action) {
                SearchAction.ProfileChanged -> {
                    debounceJob?.cancel()
                    cancelInFlight()
                    librariesJob?.cancel()
                    genresJob?.cancel()
                    librariesFor = null
                    genresFor = null
                    dispatch(SearchMsg.ProfileChanged(history?.load().orEmpty()))
                    syncServers()
                }
                is SearchAction.Servers -> {
                    val previous = state()
                    val changed = excludedServers != action.excluded
                    excludedServers = action.excluded
                    syncServers(action.options)
                    if (changed && previous.serverId == null && (previous.loading || previous.hasSearched)) {
                        search(previous.query)
                        return
                    }
                    if (previous.error != null &&
                        previous.serverOptions.isEmpty() &&
                        action.options.isNotEmpty() &&
                        previous.query.trim() == previous.searchedQuery &&
                        previous.hasSearched
                    ) {
                        search(previous.query)
                    }
                }
            }
        }

        override fun executeIntent(intent: SearchIntent) {
            when (intent) {
                is SearchIntent.SetRemoteSearchEnabled -> {
                    if (remoteSearchEnabled == intent.enabled) return
                    remoteSearchEnabled = intent.enabled
                    debounceJob?.cancel()
                    cancelInFlight()
                    followFacets()
                    search(state().query)
                }
                is SearchIntent.ApplyPlaylist -> {
                    debounceJob?.cancel()
                    cancelInFlight()
                    remoteSearchEnabled = intent.rule.sourceFilter in setOf("all", "servers")
                    dispatch(SearchMsg.Playlist(intent.rule))
                    followFacets()
                    search(intent.rule.query)
                }
                is SearchIntent.QueryChanged -> {
                    dispatch(SearchMsg.QueryChanged(intent.value))
                    followFacets()
                    debouncedSearch(intent.value)
                }
                SearchIntent.Submit -> search(state().query)
                SearchIntent.Retry -> search(state().searchedQuery.ifEmpty { state().query })
                is SearchIntent.RetryServer -> retryFailedServers(intent.serverId)
                SearchIntent.Clear -> {
                    debounceJob?.cancel()
                    clear()
                }
                is SearchIntent.ForgetRecent ->
                    dispatch(SearchMsg.Recent(history?.remove(intent.term) ?: state().recent))
                SearchIntent.ClearRecent -> dispatch(SearchMsg.Recent(history?.clear() ?: emptyList()))
                is SearchIntent.SetType -> {
                    dispatch(SearchMsg.Type(intent.type))
                    refreshCurrent()
                }
                is SearchIntent.SetServer -> {
                    dispatch(SearchMsg.ServerOptions(serverOptions()))
                    dispatch(SearchMsg.ServerFilter(intent.serverId))
                    followFacets()
                    refreshCurrent()
                }
                is SearchIntent.SetLibrary -> {
                    dispatch(SearchMsg.LibraryFilter(intent.libraryId))
                    followFacets()
                    refreshCurrent()
                }
                is SearchIntent.SetYear -> {
                    dispatch(SearchMsg.YearFilter(intent.year))
                    refreshCurrent()
                }
                is SearchIntent.SetGenre -> {
                    dispatch(SearchMsg.GenreFilter(intent.genre))
                    refreshCurrent()
                }
                is SearchIntent.SetWatchStatus -> {
                    dispatch(SearchMsg.WatchFilter(intent.status))
                    refreshCurrent()
                }
                is SearchIntent.SetSort -> {
                    dispatch(SearchMsg.SortFilter(intent.sort))
                    refreshCurrent()
                }
                SearchIntent.ClearFilters -> {
                    dispatch(SearchMsg.FiltersCleared)
                    followFacets()
                    refreshCurrent()
                }
                SearchIntent.ExitPlaylist -> {
                    debounceJob?.cancel()
                    dispatch(SearchMsg.PlaylistExited)
                    followFacets()
                    // The playlist's own words carry on as an ordinary search across every
                    // server; a playlist that had none goes back to the start page.
                    search(state().query)
                }
                is SearchIntent.SelectPerson -> selectPerson(intent.person)
                is SearchIntent.LoadMore -> loadMore(intent.serverId)
            }
        }

        private fun retryFailedServers(serverId: String?) {
            if (!remoteSearchEnabled) return
            val snapshot = state()
            if (snapshot.loading || snapshot.person != null || snapshot.query.trim() != snapshot.searchedQuery) return
            snapshot.unavailableGroups.filter { serverId == null || it.serverId == serverId }.forEach { group ->
                retryServer(snapshot, group.serverId)
            }
        }

        private fun retryServer(
            snapshot: SearchState,
            serverId: String,
        ) {
            if (retryJobs[serverId]?.isActive == true) return
            val server = registry.serverById(serverId) ?: return
            if (snapshot.serverId == null && !server.aggregateEnabled) return
            val generation = searchGeneration
            dispatch(SearchMsg.ServerRetrying(serverId))
            retryJobs[serverId] =
                scope.launch {
                    val result = repo.searchPage(server, snapshot.searchedQuery, filter = searchFilter(snapshot))
                    currentCoroutineContext().ensureActive()
                    if (generation != searchGeneration ||
                        state().query != snapshot.query ||
                        registry.serverById(serverId) != server
                    ) {
                        return@launch
                    }
                    val replacement =
                        result.fold(
                            onSuccess = {
                                ServerSearchGroup(
                                    server.id,
                                    server.serverName,
                                    it.items,
                                    it.totalCount,
                                    nextStartIndex = it.nextStartIndex,
                                )
                            },
                            onFailure = {
                                ServerSearchGroup(
                                    server.id,
                                    server.serverName,
                                    error = it.toUserMessage("搜索失败"),
                                )
                            },
                        )
                    val groups = state().groups.map { if (it.serverId == serverId) replacement else it }
                    val aggregated =
                        if (snapshot.mergesServers) {
                            aggregateCrossServerMedia(
                                groups.flatMap { group ->
                                    group.items.map { CrossServerMediaHit(group.serverId, group.serverName, it) }
                                },
                                health = healthMonitor?.health?.value.orEmpty(),
                            )
                        } else {
                            emptyList()
                        }
                    dispatch(SearchMsg.ServerRetried(snapshot.searchedQuery, groups, aggregated))
                }
        }

        private fun searchFilter(snapshot: SearchState) =
            MediaSearchFilter(
                parentId = snapshot.libraryId,
                includeItemTypes = snapshot.type.embyType ?: "Movie,Series",
                productionYear = snapshot.year,
                genre = snapshot.genre,
                played =
                    when (snapshot.watchStatus) {
                        SearchWatchStatus.Played -> true
                        SearchWatchStatus.Unplayed -> false
                        else -> null
                    },
                resumable = snapshot.watchStatus == SearchWatchStatus.Resumable,
                sortBy = snapshot.sort.sortBy,
                descending = snapshot.sort.descending,
            )

        private fun loadMore(serverId: String) {
            val snapshot = state()
            val group = snapshot.groups.firstOrNull { it.serverId == serverId } ?: return
            if (snapshot.loading ||
                !group.canLoadMore ||
                group.loadingMore ||
                loadMoreJobs[serverId]?.isActive == true
            ) {
                return
            }
            val server = registry.serverById(serverId) ?: return
            if (snapshot.serverId == null && !server.aggregateEnabled) return
            val query = snapshot.searchedQuery
            val generation = searchGeneration
            if (query.isBlank() && snapshot.playlistName == null) return
            dispatch(SearchMsg.LoadingMore(serverId))
            loadMoreJobs[serverId] =
                scope.launch {
                    val result =
                        repo.searchPage(
                            server = server,
                            query = query,
                            startIndex = group.nextStartIndex,
                            filter = searchFilter(snapshot),
                        )
                    currentCoroutineContext().ensureActive()
                    if (generation != searchGeneration || registry.serverById(serverId) != server) return@launch
                    result.fold(
                        onSuccess = {
                            dispatch(SearchMsg.MoreLoaded(query, serverId, it, healthMonitor?.health?.value.orEmpty()))
                        },
                        onFailure = {
                            dispatch(
                                SearchMsg.MoreFailed(
                                    query,
                                    serverId,
                                    it.toUserMessage("加载更多失败"),
                                ),
                            )
                        },
                    )
                    loadMoreJobs.remove(serverId)
                }
        }

        private fun refreshCurrent() {
            val value = state().searchedQuery.ifBlank { state().query }.trim()
            if (value.isNotEmpty() || state().playlistName != null) search(value)
        }

        /** Empties the words and the results; [SearchMsg.Cleared] says what 筛选 keeps. */
        private fun clear() {
            cancelInFlight()
            dispatch(SearchMsg.Cleared)
            followFacets()
        }

        private fun syncServers(options: List<SearchOption> = serverOptions()) {
            dispatch(SearchMsg.ServerOptions(options))
            followFacets()
        }

        /**
         * Keeps 筛选's 媒体库 and 风格 describing [SearchState.facetServerId], with 风格 narrowed to
         * the chosen library. Called after anything that can move either: asking again for what is
         * already there costs nothing, and an answer that failed is asked for again next time
         * rather than leaving the panel without it for the rest of the session.
         */
        private fun followFacets() {
            val serverId = state().facetServerId.takeIf { remoteSearchEnabled }
            val libraryId = state().libraryId
            val server = serverId?.let(registry::serverById)
            if (serverId != librariesFor) {
                librariesJob?.cancel()
                librariesFor = serverId
                // Until its own arrive, another server's libraries must not pass for this one's.
                dispatch(SearchMsg.Libraries(emptyList()))
                if (server != null) {
                    librariesJob =
                        scope.launch {
                            val libraries = repo.mediaLibraries(server)
                            currentCoroutineContext().ensureActive()
                            if (librariesFor != serverId) return@launch
                            dispatch(
                                SearchMsg.Libraries(
                                    libraries.getOrDefault(emptyList()).map { SearchOption(it.id, it.name) },
                                ),
                            )
                            if (libraries.isFailure) librariesFor = null
                        }
                }
            }
            val genresKey = serverId?.let { it to libraryId }
            if (genresKey != genresFor) {
                genresJob?.cancel()
                genresFor = genresKey
                dispatch(SearchMsg.Genres(emptyList()))
                if (server != null) {
                    genresJob =
                        scope.launch {
                            val genres = repo.searchGenres(server, libraryId)
                            currentCoroutineContext().ensureActive()
                            if (genresFor != genresKey) return@launch
                            dispatch(SearchMsg.Genres(genres.getOrDefault(emptyList())))
                            if (genres.isFailure) genresFor = null
                        }
                }
            }
        }

        private fun debouncedSearch(rawQuery: String) {
            debounceJob?.cancel()
            // Invalidate before the debounce delay: A → B → A must not revive A's old filters.
            cancelInFlight()
            if (rawQuery.isBlank()) {
                clear()
                return
            }
            debounceJob =
                scope.launch {
                    delay(DEBOUNCE_MS)
                    debounceJob = null
                    search(rawQuery)
                }
        }

        private fun selectPerson(person: PersonHit?) {
            debounceJob?.cancel()
            cancelInFlight()
            if (person == null) {
                search(state().searchedQuery.ifEmpty { state().query })
                return
            }
            dispatch(SearchMsg.PersonLoading(person))
            val server = registry.serverById(person.serverId)
            if (server == null) {
                dispatch(SearchMsg.PersonFailed(person, "这台服务器已经不在列表里了"))
                return
            }
            personJob =
                scope.launch {
                    val result = repo.itemsByPerson(server, person.personId)
                    currentCoroutineContext().ensureActive()
                    result
                        .onSuccess {
                            dispatch(
                                SearchMsg.PersonLoaded(person, ServerSearchGroup(server.id, server.serverName, it)),
                            )
                        }.onFailure {
                            AppLog.warning("feature.search", "person_items_failed", "Person filmography failed", it)
                            dispatch(SearchMsg.PersonFailed(person, it.toUserMessage("加载作品失败")))
                        }
                }
        }

        private fun search(rawQuery: String) {
            val owner = history?.namespace?.value
            val query = rawQuery.trim()
            if (query.isEmpty() && state().playlistName == null) {
                clear()
                return
            }
            debounceJob?.cancel()
            cancelInFlight()
            if (!remoteSearchEnabled) {
                dispatch(SearchMsg.Loading(query))
                dispatch(SearchMsg.Loaded(query, emptyList()))
                history?.rememberIfCurrent(query, owner)?.let { dispatch(SearchMsg.Recent(it)) }
                return
            }
            syncServers()
            val allServers = registry.data.value.servers
            val servers =
                state().serverId?.let { selected -> allServers.filter { it.id == selected } }
                    ?: allServers.filter { it.aggregateEnabled }
            if (servers.isEmpty()) {
                val message =
                    if (allServers.isEmpty()) {
                        "还没有可用的服务器，请先到「服务器」添加"
                    } else if (state().serverId == null) {
                        "所有服务器均已禁用聚合，请指定服务器搜索"
                    } else if (state().playlistName == null) {
                        "筛选的服务器已移除，请重置筛选"
                    } else {
                        "片单指定的服务器已不在列表里，退出片单即可搜索全部服务器"
                    }
                dispatch(SearchMsg.Failed(query, message))
                return
            }
            val snapshot = state()
            val generation = searchGeneration
            val filter = searchFilter(snapshot)
            // Opt-in, like every other 智能跨服务器片源 behaviour: an unavailable preference
            // store leaves results grouped per server rather than silently merging them.
            val aggregate =
                playbackPreferences?.smartCrossServerSource?.value == true &&
                    snapshot.serverId == null &&
                    snapshot.person == null
            dispatch(SearchMsg.Loading(query, merges = aggregate))

            fun aggregated(groups: List<ServerSearchGroup>): List<CrossServerMediaGroup> =
                if (aggregate) {
                    aggregateCrossServerMedia(
                        hits =
                            groups.flatMap { group ->
                                group.items.map { item ->
                                    CrossServerMediaHit(group.serverId, group.serverName, item)
                                }
                            },
                        health = healthMonitor?.health?.value.orEmpty(),
                    )
                } else {
                    emptyList()
                }
            val completedGroups = mutableMapOf<String, ServerSearchGroup>()
            val completedGroupsMutex = Mutex()
            val titleJob =
                scope.launch {
                    coroutineScope {
                        servers
                            .map { server ->
                                launch {
                                    // A server the monitor already knows is unreachable is
                                    // not asked twice per keystroke; and only a transient
                                    // failure earns the one retry, never a 4xx.
                                    val offline =
                                        healthMonitor
                                            ?.health
                                            ?.value
                                            ?.get(server.id)
                                            ?.status == ServerHealthStatus.Offline
                                    val first =
                                        if (offline) {
                                            Result.failure(IllegalStateException("服务器离线"))
                                        } else {
                                            repo.searchPage(server, query, filter = filter)
                                        }
                                    val retryable =
                                        !offline &&
                                            first.isFailure &&
                                            first.exceptionOrNull().isTransientSearchFailure()
                                    val result =
                                        if (retryable) {
                                            delay(300L)
                                            repo.searchPage(server, query, filter = filter)
                                        } else {
                                            first
                                        }
                                    currentCoroutineContext().ensureActive()
                                    if (generation != searchGeneration ||
                                        history?.namespace?.value != owner ||
                                        registry.serverById(server.id) != server
                                    ) {
                                        return@launch
                                    }
                                    val group =
                                        result.fold(
                                            onSuccess = {
                                                ServerSearchGroup(
                                                    serverId = server.id,
                                                    serverName = server.serverName,
                                                    items = it.items,
                                                    totalCount = it.totalCount,
                                                    nextStartIndex = it.nextStartIndex,
                                                )
                                            },
                                            onFailure = {
                                                ServerSearchGroup(
                                                    server.id,
                                                    server.serverName,
                                                    error = it.toUserMessage("搜索失败"),
                                                )
                                            },
                                        )
                                    val partial =
                                        completedGroupsMutex.withLock {
                                            completedGroups[server.id] = group
                                            servers.mapNotNull { completedGroups[it.id] }
                                        }
                                    dispatch(SearchMsg.PartialLoaded(query, partial, aggregated(partial)))
                                }
                            }.joinAll()
                    }
                    val groups = completedGroupsMutex.withLock { servers.mapNotNull { completedGroups[it.id] } }
                    currentCoroutineContext().ensureActive()
                    if (generation != searchGeneration || history?.namespace?.value != owner) return@launch
                    // Preserve per-server failures even when every server failed. The result page
                    // can then name each unavailable server and offer the direct re-login action,
                    // instead of collapsing useful recovery context into one generic error.
                    dispatch(
                        SearchMsg.Loaded(
                            query,
                            groups,
                            aggregated = aggregated(groups),
                        ),
                    )
                    if (groups.any { it.items.isNotEmpty() }) {
                        history?.rememberIfCurrent(query, owner)?.let { dispatch(SearchMsg.Recent(it)) }
                    }
                }
            searchJob = titleJob
            val advanced =
                snapshot.libraryId != null ||
                    snapshot.year != null ||
                    snapshot.genre != null ||
                    snapshot.watchStatus != SearchWatchStatus.All
            peopleJob =
                scope.launch {
                    if (advanced) {
                        dispatch(SearchMsg.People(emptyList()))
                        return@launch
                    }
                    // Cast is secondary content. Let the title requests release their server and
                    // connection capacity first so actor discovery cannot delay the first result.
                    titleJob.join()
                    val people =
                        coroutineScope {
                            servers
                                .map { server ->
                                    async {
                                        repo.searchPeople(server, query).map { person ->
                                            PersonHit(
                                                server.id,
                                                server.serverName,
                                                person.id,
                                                person.name,
                                                person.primaryImageTag,
                                            )
                                        }
                                    }
                                }.awaitAll()
                                .flatten()
                        }
                    currentCoroutineContext().ensureActive()
                    if (generation == searchGeneration &&
                        history?.namespace?.value == owner &&
                        state().searchedQuery == query
                    ) {
                        dispatch(SearchMsg.People(people))
                    }
                }
        }
    }

    private object ReducerImpl : Reducer<SearchState, SearchMsg> {
        override fun SearchState.reduce(msg: SearchMsg): SearchState =
            when (msg) {
                is SearchMsg.Playlist ->
                    SearchState(
                        query = msg.rule.query,
                        playlistName = msg.rule.name,
                        playlistSource = msg.rule.sourceFilter,
                        serverOptions = serverOptions,
                        recent = recent,
                        serverId = msg.rule.serverId,
                        libraryId = msg.rule.libraryId,
                        type = SearchType.entries.firstOrNull { it.name == msg.rule.type } ?: SearchType.All,
                        year = msg.rule.year,
                        genre = msg.rule.genre,
                        watchStatus =
                            SearchWatchStatus.entries.firstOrNull { it.name == msg.rule.watchStatus }
                                ?: SearchWatchStatus.All,
                        sort = SearchSort.entries.firstOrNull { it.name == msg.rule.sort } ?: SearchSort.RecentlyAdded,
                        // Still the ones loaded before; the executor replaces them if the playlist
                        // points elsewhere.
                        libraryOptions = libraryOptions,
                        genreOptions = genreOptions,
                    )
                is SearchMsg.QueryChanged ->
                    if (msg.value.trim() == query.trim()) {
                        copy(query = msg.value, error = null)
                    } else {
                        // The type chips narrow the results on screen, and a new word brings new
                        // ones. What 筛选 holds stays until 清除筛选: refining 沙丘 to 沙丘2 still
                        // means 2021 and 未看. A smart playlist's filters are its own and leave
                        // with it, as on 退出片单; kept, one naming a server since removed would
                        // fail every later search.
                        (if (playlistName == null) copy(type = SearchType.All) else withoutFilters()).copy(
                            query = msg.value,
                            playlistName = null,
                            error = null,
                            aggregated = emptyList(),
                        )
                    }
                // The input keeps whatever the user has typed since; only the searched
                // query and the results belong to the request that is now loading.
                is SearchMsg.Loading ->
                    if (msg.query == searchedQuery && groups.isNotEmpty()) {
                        copy(
                            loading = true,
                            error = null,
                            people = emptyList(),
                            person = null,
                            mergesServers = msg.merges,
                        )
                    } else {
                        copy(
                            searchedQuery = msg.query,
                            loading = true,
                            items = emptyList(),
                            groups = emptyList(),
                            error = null,
                            people = emptyList(),
                            person = null,
                            aggregated = emptyList(),
                            mergesServers = msg.merges,
                        )
                    }
                is SearchMsg.PartialLoaded ->
                    if (msg.query != query.trim()) {
                        this
                    } else {
                        copy(
                            items = msg.groups.flatMap(ServerSearchGroup::items),
                            groups = msg.groups,
                            aggregated = msg.aggregated,
                            error = null,
                        )
                    }
                is SearchMsg.Loaded ->
                    if (msg.query != query.trim()) {
                        this
                    } else {
                        val all = msg.groups.flatMap { it.items }
                        copy(
                            loading = false,
                            items = all,
                            groups = msg.groups,
                            aggregated = msg.aggregated,
                            person = null,
                            recent =
                                if (all.isEmpty()) {
                                    recent
                                } else {
                                    (
                                        listOf(msg.query) +
                                            recent.filterNot {
                                                it == msg.query
                                            }
                                    ).take(RECENT_LIMIT)
                                },
                            error = null,
                        )
                    }
                is SearchMsg.Failed ->
                    if (msg.query != query.trim()) {
                        this
                    } else {
                        copy(
                            searchedQuery = msg.query,
                            loading = false,
                            items = emptyList(),
                            groups = emptyList(),
                            aggregated = emptyList(),
                            people = emptyList(),
                            person = null,
                            error = msg.message,
                        )
                    }
                is SearchMsg.People -> copy(people = msg.values)
                is SearchMsg.ProfileChanged -> SearchState(recent = msg.terms, serverOptions = serverOptions)
                is SearchMsg.Recent -> copy(recent = msg.terms)
                is SearchMsg.Type -> copy(type = msg.value)
                is SearchMsg.ServerOptions ->
                    copy(serverOptions = msg.values).let { next ->
                        // A library or genre chosen on the only server there was belongs to none
                        // once another joins or it leaves; they go, as when 筛选 switches server.
                        if (next.facetServerId == facetServerId) next else next.copy(libraryId = null, genre = null)
                    }
                // The options follow in the executor, which knows what it has already loaded.
                is SearchMsg.ServerFilter -> copy(serverId = msg.value, libraryId = null, genre = null)
                is SearchMsg.Libraries -> copy(libraryOptions = msg.values)
                is SearchMsg.LibraryFilter -> copy(libraryId = msg.value, genre = null)
                is SearchMsg.Genres -> copy(genreOptions = msg.values)
                is SearchMsg.YearFilter -> copy(year = msg.value)
                is SearchMsg.GenreFilter -> copy(genre = msg.value)
                is SearchMsg.WatchFilter -> copy(watchStatus = msg.value)
                is SearchMsg.SortFilter -> copy(sort = msg.value)
                is SearchMsg.PersonLoading ->
                    copy(
                        loading = true,
                        person = msg.person,
                        items = emptyList(),
                        groups = emptyList(),
                        aggregated = emptyList(),
                        mergesServers = false,
                        error = null,
                    )
                is SearchMsg.PersonLoaded ->
                    if (person !=
                        msg.person
                    ) {
                        this
                    } else {
                        copy(
                            loading = false,
                            items = msg.group.items,
                            groups = listOf(msg.group),
                            aggregated = emptyList(),
                            error = null,
                        )
                    }
                is SearchMsg.PersonFailed ->
                    if (person !=
                        msg.person
                    ) {
                        this
                    } else {
                        copy(
                            loading = false,
                            items = emptyList(),
                            groups = emptyList(),
                            aggregated = emptyList(),
                            error = msg.message,
                        )
                    }
                is SearchMsg.LoadingMore ->
                    copy(
                        groups =
                            groups.map {
                                if (it.serverId == msg.serverId) {
                                    it.copy(loadingMore = true, loadMoreError = null)
                                } else {
                                    it
                                }
                            },
                    )
                is SearchMsg.ServerRetrying ->
                    copy(
                        groups =
                            groups.map {
                                if (it.serverId == msg.serverId) it.copy(retrying = true) else it
                            },
                    )
                is SearchMsg.ServerRetried ->
                    if (msg.query != searchedQuery) {
                        this
                    } else {
                        copy(
                            groups = msg.groups,
                            items = msg.groups.flatMap(ServerSearchGroup::items),
                            aggregated = msg.aggregated,
                        )
                    }
                is SearchMsg.MoreLoaded ->
                    if (msg.query != searchedQuery) {
                        this
                    } else {
                        val updated =
                            groups.map { group ->
                                if (group.serverId != msg.serverId) {
                                    group
                                } else {
                                    group.copy(
                                        items = (group.items + msg.page.items).distinctBy(MediaItem::id),
                                        totalCount =
                                            msg.page.totalCount.coerceAtLeast(
                                                group.items.size + msg.page.items.size,
                                            ),
                                        nextStartIndex = maxOf(msg.page.nextStartIndex, group.nextStartIndex),
                                        loadingMore = false,
                                        loadMoreError = null,
                                    )
                                }
                            }
                        copy(
                            groups = updated,
                            items = updated.flatMap(ServerSearchGroup::items),
                            aggregated =
                                if (mergesServers) {
                                    aggregateCrossServerMedia(
                                        updated.flatMap { group ->
                                            group.items.map {
                                                CrossServerMediaHit(
                                                    group.serverId,
                                                    group.serverName,
                                                    it,
                                                )
                                            }
                                        },
                                        health = msg.health,
                                    )
                                } else {
                                    emptyList()
                                },
                        )
                    }
                is SearchMsg.MoreFailed ->
                    if (msg.query != searchedQuery) {
                        this
                    } else {
                        copy(
                            groups =
                                groups.map {
                                    if (it.serverId == msg.serverId) {
                                        it.copy(loadingMore = false, loadMoreError = msg.message)
                                    } else {
                                        it
                                    }
                                },
                        )
                    }
                SearchMsg.FiltersCleared -> withoutFilters()
                SearchMsg.PlaylistExited -> withoutFilters().copy(playlistName = null, playlistSource = "all")
                SearchMsg.Cleared -> {
                    // ✕ empties the words and the results, not 筛选, which still shows its
                    // choices; the type chip stays too, for the TV clear button to put focus
                    // back on. Clearing leaves a smart playlist, and its filters leave with it.
                    val kept = if (playlistName == null) this else withoutFilters()
                    SearchState(
                        recent = recent,
                        serverOptions = serverOptions,
                        type = kept.type,
                        serverId = kept.serverId,
                        libraryOptions = libraryOptions,
                        libraryId = kept.libraryId,
                        year = kept.year,
                        genreOptions = genreOptions,
                        genre = kept.genre,
                        watchStatus = kept.watchStatus,
                        sort = kept.sort,
                    )
                }
            }

        private fun SearchState.withoutFilters(): SearchState =
            copy(
                type = SearchType.All,
                serverId = null,
                libraryId = null,
                year = null,
                genre = null,
                watchStatus = SearchWatchStatus.All,
                sort = SearchSort.Relevance,
            )
    }
}

/** A 4xx is the server's considered answer; only transport trouble and 5xx earn a retry. */
private fun Throwable?.isTransientSearchFailure(): Boolean {
    val response = this as? ResponseException ?: return this != null
    return response.response.status.value >= 500
}
