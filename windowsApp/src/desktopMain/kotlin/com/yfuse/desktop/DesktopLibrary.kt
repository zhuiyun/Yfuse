package com.yfuse.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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

internal enum class LibraryOrder(val label: String, val field: String, val descending: Boolean) {
    Newest("最近添加", "DateCreated", true),
    Name("名称", "SortName", false),
    Premiere("上映日期", "PremiereDate", true),
    Rating("评分", "CommunityRating", true),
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
                                api.browse(server, type = "Playlist", order = LibraryOrder.Name, limit = 1)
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
    genre: String?,
    order: LibraryOrder,
): DesktopMediaPage =
    when (shelf.kind) {
        ShelfKind.Library -> browse(server, start = offset, parentId = shelf.id, type = LIBRARY_TYPES, genre = genre, order = order)
        ShelfKind.Recent -> browse(server, start = offset, type = LIBRARY_TYPES, order = order)
        ShelfKind.Playlists -> browse(server, start = offset, type = "Playlist", order = LibraryOrder.Name)
        ShelfKind.Playlist -> playlist(server, shelf.id, offset)
        ShelfKind.Favorites, ShelfKind.Later -> error("本机片单无需网络请求")
    }
