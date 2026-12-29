package com.yfuse.feature.library

import com.yfuse.core.model.LibraryResolution
import com.yfuse.core.model.LibrarySort
import com.yfuse.core.model.MediaContainer
import com.yfuse.core.model.MediaContainerKind
import com.yfuse.core.model.MediaItem

data class GridState(
    /** The first page is on its way; the grid has nothing to show yet. */
    val loading: Boolean = false,
    /** A further page is on its way under content that is already on screen. */
    val loadingMore: Boolean = false,
    val items: List<MediaItem> = emptyList(),
    /** Populated instead of [items] on the 查看全部 container directory route. */
    val containers: List<MediaContainer> = emptyList(),
    /** Size of the whole filtered set on the server, not of [items]. */
    val totalCount: Int = 0,
    /** Next raw server offset. This advances even when a returned item is de-duplicated. */
    val nextStartIndex: Int = 0,
    val sort: LibrarySort = LibrarySort.RecentlyAdded,
    /** Genre facets offered by this library; empty means no filter row. */
    val genres: List<String> = emptyList(),
    /** Facet loading is independent from the poster grid and has its own retry affordance. */
    val genresLoading: Boolean = false,
    val genreLoadError: String? = null,
    /** The selected genre, or null for 全部. */
    val genre: String? = null,
    /** Tags used in this library — 短剧, 甜宠 — offered after its genres in the same row. */
    val tags: List<String> = emptyList(),
    /** The selected tag; a tag and a genre are one choice in that row, so at most one is set. */
    val tag: String? = null,
    val resolution: LibraryResolution = LibraryResolution.All,
    /** Hand-ordered playlist endpoints do not support Emby's IsHD filter. */
    val resolutionFilterable: Boolean = true,
    /** 只看未看: the server's IsPlayed=false filter, on plain libraries only. */
    val unplayedOnly: Boolean = false,
    /** 稍后观看 keeps the order the user arranged, so it offers no sort. */
    val sortable: Boolean = true,
    /** Non-null only when this grid is inside a real BoxSet or Playlist. */
    val containerKind: MediaContainerKind? = null,
    val directoryKind: MediaContainerKind? = null,
    val error: String? = null,
    /** Appending failed. The loaded pages stay; the footer offers another try. */
    val loadMoreError: String? = null,
    /** Item awaiting the destructive-action confirmation dialog. */
    val pendingRemoval: MediaItem? = null,
    /** Memberships hidden optimistically until their write either commits or rolls back. */
    val locallyRemovedRowIds: Set<String> = emptySet(),
    val removingRowIds: Set<String> = emptySet(),
    val actionMessage: String? = null,
    /** True only while old cards bridge a sort/filter request to prevent a blank-frame flash. */
    val retainingPreviousCriteria: Boolean = false,
    val isFavoriteCollection: Boolean = false,
) {
    val canLoadMore: Boolean get() = nextStartIndex < totalCount
    val loadedCount: Int get() = if (directoryKind != null) containers.size else items.size

    /** 只看未看 is the library endpoint's IsPlayed filter; a collection's endpoint has none. */
    val unplayedFilterable: Boolean get() = resolutionFilterable && containerKind == null

    /**
     * Whether the fast-scroll index loads the rest of the set, so it can file every title rather
     * than the pages scrolled through: a sorted set of titles no larger than
     * [GRID_INDEX_FILL_LIMIT]. Not under a resolution filter, whose pages are found by reading the
     * library again from its start — loading ahead there would read it over and over.
     */
    val indexFillable: Boolean
        get() =
            sortable &&
                directoryKind == null &&
                resolution == LibraryResolution.All &&
                totalCount <= GRID_INDEX_FILL_LIMIT
}

/** The most titles the fast-scroll index loads to file a whole set; past it, it files what is loaded. */
internal const val GRID_INDEX_FILL_LIMIT = 3_000

/** The index loads the rest in pages this large: a handful of requests, not one per screenful. */
internal const val GRID_INDEX_FILL_PAGE_SIZE = 300

sealed interface GridIntent {
    data object Retry : GridIntent

    data object RetryGenres : GridIntent

    /** Reached the end of what is loaded — fetch the next page. */
    data object LoadMore : GridIntent

    /**
     * The fast-scroll index is on offer: load the rest of the set so it can file all of it, where
     * [GridState.indexFillable] allows.
     */
    data object LoadIndex : GridIntent

    data class SetSort(
        val sort: LibrarySort,
    ) : GridIntent

    /** Null selects 全部. */
    data class SetGenre(
        val genre: String?,
    ) : GridIntent

    data class SetTag(
        val tag: String,
    ) : GridIntent

    data class SetResolution(
        val resolution: LibraryResolution,
    ) : GridIntent

    data class SetUnplayedOnly(
        val value: Boolean,
    ) : GridIntent

    data object ClearFilters : GridIntent

    data class RequestRemove(
        val rowId: String,
    ) : GridIntent

    data object CancelRemove : GridIntent

    data object ConfirmRemove : GridIntent

    data object DismissMessage : GridIntent

    /** Long-press quick actions; optimistic, with the write queued by the sync manager. */
    data class SetFavorite(
        val itemId: String,
        val value: Boolean,
    ) : GridIntent

    data class SetPlayed(
        val itemId: String,
        val value: Boolean,
    ) : GridIntent
}
