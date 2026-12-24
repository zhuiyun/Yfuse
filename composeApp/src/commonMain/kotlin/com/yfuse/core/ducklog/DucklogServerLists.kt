package com.yfuse.core.ducklog

import com.yfuse.core.data.EmbyRepository
import com.yfuse.core.data.ServerRegistry
import com.yfuse.core.model.MediaServerKind
import com.yfuse.core.personal.PersonalCollection
import com.yfuse.core.personal.PersonalLibraryRepository
import com.yfuse.core.personal.PersonalMediaRef
import com.yfuse.core.personal.importServerCollections
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Mirrors the user's own server actions, never background retries from another profile. */
class DucklogServerLists internal constructor(
    private val personal: PersonalLibraryRepository,
    private val registry: ServerRegistry? = null,
    private val repo: EmbyRepository? = null,
) {
    private var binding: Any? = null
    private var active: () -> Boolean = { false }

    internal fun bind(
        scope: CoroutineScope,
        ticket: Any,
        current: () -> Boolean,
    ): Job? {
        binding = ticket
        active = current
        if (registry == null || repo == null) return null
        return scope.launch {
            registry.data
                .map { it.servers.filter { server -> server.kind != MediaServerKind.Plex } }
                .distinctUntilChanged()
                .collectLatest { servers ->
                    // Import missing items only. A remote deletion or local opt-out leaves a
                    // tombstone, so a server that still has the item cannot re-add it.
                    var remaining = servers
                    var wait = 10_000L
                    while (remaining.isNotEmpty() && isActive && allowed(ticket)) {
                        remaining =
                            remaining.filter { server ->
                                if (!allowed(ticket) || registry.serverById(server.id) != server) return@filter false
                                personal
                                    .importServerCollections(repo, listOf(server)) {
                                        allowed(ticket) && registry.serverById(server.id) == server
                                    }.isFailure
                            }
                        if (remaining.isNotEmpty()) {
                            delay(wait)
                            wait = (wait * 2).coerceAtMost(15 * 60_000L)
                        }
                    }
                }
        }
    }

    internal fun unbind(ticket: Any) {
        if (binding !== ticket) return
        binding = null
        active = { false }
    }

    private fun allowed(ticket: Any) = binding === ticket && active() && personal.policy.value.canManageServers

    /** Capture at the tap. A slow server response must never target a new grant. */
    internal fun edit(
        media: PersonalMediaRef,
        collection: PersonalCollection,
        value: Boolean,
    ): (() -> Unit)? {
        val ticket = binding ?: return null
        val token = personal.scopeToken
        val server = media.serverId ?: return null
        if (!allowed(ticket) || !personal.canAccessServer(server)) return null
        return {
            synchronized(personal.coordinationLock) {
                if (personal.scopeToken == token && allowed(ticket) && personal.canAccessServer(server)) {
                    when (collection) {
                        PersonalCollection.Favorite -> personal.setFavorite(media, value)
                        PersonalCollection.WatchLater -> personal.setWatchLater(media, value)
                        PersonalCollection.History ->
                            if (media.mediaType.equals("Movie", true) || media.mediaType.equals("Episode", true)) {
                                if (value) {
                                    personal.recordHistory(media, 0L, 0L, completed = true, expectedScopeToken = token)
                                } else {
                                    personal.removeHistory(media)
                                }
                            }
                    }
                }
            }
        }
    }
}
