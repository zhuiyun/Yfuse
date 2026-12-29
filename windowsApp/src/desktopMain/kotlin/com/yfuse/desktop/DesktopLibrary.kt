package com.yfuse.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.yfuse.core.model.LibraryResolution
import com.yfuse.core.model.LibrarySort
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.parameter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

internal const val LIBRARY_TYPES = "Movie,Series,Video"

internal data class ShelfQuery(
    val sort: LibrarySort = LibrarySort.RecentlyAdded,
    val genre: String? = null,
    val tag: String? = null,
    val resolution: LibraryResolution = LibraryResolution.All,
    val unplayedOnly: Boolean = false,
) {
    val filterCount get() = listOf(
        genre != null || tag != null, resolution != LibraryResolution.All, unplayedOnly,
    ).count { it }
}

internal fun HttpRequestBuilder.shelfFilters(criteria: ShelfQuery) {
    criteria.genre?.takeIf { it.isNotBlank() }?.let { parameter("Genres", it) }
    criteria.tag?.takeIf { it.isNotBlank() }?.let { parameter("Tags", it) }
    if (criteria.unplayedOnly) parameter("IsPlayed", false)
    criteria.resolution.run {
        isHd?.let { parameter("IsHD", it) }
        minWidth?.let { parameter("MinWidth", it) }
        videoType?.let { parameter("VideoTypes", it) }
        extendedVideoType?.let { parameter("ExtendedVideoTypes", it) }
    }
}

internal data class LibrarySection(
    val id: String,
    val title: String,
    val preview: List<DesktopMediaItem> = emptyList(),
    val total: Int? = null,
    val failed: Boolean = false,
)

internal enum class ShelfKind { Library, Favorites, Later, Playlists, Playlist, Recent }

internal data class Shelf(val title: String, val kind: ShelfKind, val id: String = "")

/** Owns only the current server's directory. Opening a shelf never replaces the home feed. */
internal class DesktopLibrary(private val scope: CoroutineScope, private val api: DesktopEmbyClient) {
    var sections by mutableStateOf(emptyList<LibrarySection>())
        private set
    var loading by mutableStateOf(false)
        private set
    var failure by mutableStateOf<String?>(null)
        private set
    var destination by mutableStateOf<Shelf?>(null)
        private set
    var revision by mutableStateOf(0)
        private set
    var heroActionsVisible by mutableStateOf(false)
    var resumeKeys by mutableStateOf(emptySet<String>())
        private set
    // A shelf may already be on screen when an item is changed from the detail pane.
    // Keep only acknowledged writes, and discard them on the next directory refresh.
    private var playedChanges by mutableStateOf(emptyMap<String, Pair<Boolean, Long>>())

    fun withPlayed(item: DesktopMediaItem): DesktopMediaItem {
        val (played, at) = playedChanges[item.key] ?: return item
        if (item.lastPlayed > at) return item
        return item.withPlayed(played, at)
    }

    fun confirmPlayed(server: DesktopServerConfig, item: DesktopMediaItem) {
        if (!server.sameSession(owner) || item.serverId != server.id) return
        playedChanges = playedChanges + (item.key to (item.played to item.lastPlayed))
        resumeKeys = resumeKeys - item.key
    }

    var playlistCover by mutableStateOf<DesktopMediaItem?>(null)
        private set
    private var owner: DesktopServerConfig? = null
    private var request: Job? = null

    fun open(shelf: Shelf?) { destination = shelf }

    fun updateResume(server: DesktopServerConfig, items: List<DesktopMediaItem>) {
        if (server.sameSession(owner)) {
            resumeKeys = items.filter { it.serverId == server.id }.mapTo(mutableSetOf()) { it.key }
        }
    }

    fun back() {
        open(if (destination?.kind == ShelfKind.Playlist) Shelf("播放列表", ShelfKind.Playlists) else null)
    }

    fun clear() {
        request?.cancel()
        owner = null
        playedChanges = emptyMap()
        playlistCover = null
        resumeKeys = emptySet()
        heroActionsVisible = false
        sections = emptyList()
        destination = null
        failure = null
        loading = false
    }

    fun refresh(server: DesktopServerConfig) {
        if (!server.sameSession(owner)) clear()
        request?.cancel()
        owner = server
        playedChanges = emptyMap()
        failure = null
        revision++
        loading = true
        request = scope.launch {
            try {
                val directory = api.libraries(server)
                currentCoroutineContext().ensureActive()
                val old = sections.associateBy { it.id }
                sections = directory.map { old[it.id]?.copy(title = it.title, failed = false) ?: it }
                loading = false
                // Keep server order even when the last section answers first.
                val permits = Semaphore(3)
                coroutineScope {
                    launch {
                        try {
                            val page = permits.withPermit {
                                api.browse(server, type = "Playlist", criteria = ShelfQuery(sort = LibrarySort.Name), limit = 1)
                            }
                            ensureActive()
                            playlistCover = page.items.firstOrNull()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            // A server without playlist support still has browsable media libraries.
                        }
                    }
                    directory.forEach { section ->
                        launch {
                            val next = try {
                                val page = permits.withPermit {
                                    api.browse(server, parentId = section.id, type = LIBRARY_TYPES, limit = 12)
                                }
                                section.copy(preview = page.items.distinctBy { it.key }, total = page.total)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                (old[section.id] ?: section).copy(title = section.title, failed = true)
                            }
                            ensureActive()
                            sections = sections.map { if (it.id == section.id) next else it }
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ensureActive()
                failure = e.libraryMessage()
            } finally {
                if (currentCoroutineContext()[Job] == request) loading = false
            }
        }
    }
}

/** Details are loaded on demand. ParentId and Genres are sent on every page, including retries. */
internal suspend fun DesktopEmbyClient.shelfPage(
    server: DesktopServerConfig,
    shelf: Shelf,
    offset: Int,
    criteria: ShelfQuery,
): DesktopMediaPage =
    when (shelf.kind) {
        ShelfKind.Library -> browse(server, start = offset, parentId = shelf.id, type = LIBRARY_TYPES, criteria = criteria)
        ShelfKind.Recent -> browse(server, start = offset, type = LIBRARY_TYPES, criteria = criteria)
        ShelfKind.Playlists -> browse(server, start = offset, type = "Playlist", criteria = ShelfQuery(sort = LibrarySort.Name))
        ShelfKind.Playlist -> playlist(server, shelf.id, offset)
        ShelfKind.Favorites, ShelfKind.Later -> error("本机片单无需网络请求")
    }

/** Match the phone carousel: recent titles across libraries with a real backdrop. */
internal fun librarySlides(
    items: List<DesktopMediaItem>,
    sections: List<LibrarySection>,
    serverId: String?,
): List<DesktopMediaItem> {
    if (serverId == null) return emptyList()
    val rails = sections.map { section -> section.preview.filter { it.hasBackdrop } }
    val entries = buildList {
        repeat(rails.maxOfOrNull { it.size } ?: 0) { index ->
            rails.forEach { it.getOrNull(index)?.let(::add) }
        }
        addAll(items.filter { it.hasBackdrop })
    }
    return entries.filter { it.serverId == serverId && !it.isEpisode }.distinctBy { it.key }.take(com.yfuse.core.model.HOME_CAROUSEL_SIZE)
}
