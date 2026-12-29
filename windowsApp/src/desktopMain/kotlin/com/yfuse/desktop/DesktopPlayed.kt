package com.yfuse.desktop

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal fun DesktopMediaItem.withPlayed(value: Boolean, at: Long): DesktopMediaItem = copy(
    played = value, playedPercentage = if (value) 100.0 else 0.0, positionMs = 0, lastPlayed = at,
)

internal fun DesktopController.playedServer(item: DesktopMediaItem): DesktopServerConfig? {
    // Never apply a single-film action to an entire season, series or collection.
    if (item.type !in setOf("Movie", "Episode", "Video")) return null
    return data.servers.firstOrNull { it.id == item.serverId && it.accessToken.isNotBlank() }
}

internal fun DesktopController.setPlayed(item: DesktopMediaItem, value: Boolean) {
    if (playing || item.key in pending) return
    val server = playedServer(item) ?: return
    pending += item.key
    task {
        try {
            emby.setPlayed(server, item, value)
            currentCoroutineContext().ensureActive()
            if (!server.sameSession(playedServer(item))) return@task
            val at = System.currentTimeMillis()
            val next = item.withPlayed(value, at)
            fun patch(media: DesktopMediaItem) = if (media.key == item.key) media.withPlayed(value, at) else media
            library.confirmPlayed(server, next)
            detail = detail?.let(::patch)
            items = items.map(::patch)
            episodes = episodes.map(::patch)
            change { snapshot ->
                val others = snapshot.history.filterNot { it.key == item.key }
                // Marking a title is not a playback session. Preserve viewing-time statistics.
                val history = if (value) {
                    listOf(DesktopHistoryEntry(next.id, next.serverId, next.title, next.type, next.year,
                        progressPercent = 100.0, completed = true, updatedAtEpochMs = at, media = next)) + others
                } else others
                snapshot.copy(
                    history = history,
                    hiddenHistory = if (value) snapshot.hiddenHistory - item.key else snapshot.hiddenHistory + (item.key to at),
                    favorites = snapshot.favorites.map(::patch),
                    watchlist = snapshot.watchlist.map(::patch),
                )
            }
            status = if (value) "已标记为已看" else "已标记为未看"
        } finally {
            pending -= item.key
        }
    }
}
