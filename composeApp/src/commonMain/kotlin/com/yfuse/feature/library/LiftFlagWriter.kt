package com.yfuse.feature.library

import androidx.compose.runtime.mutableStateMapOf
import com.yfuse.core.model.MediaItem
import com.yfuse.core.model.SavedServer
import com.yfuse.core.personal.toPersonalMediaRef
import com.yfuse.core.sync.UnqueuedFavoriteFailure
import com.yfuse.core.sync.UserStateWriter
import com.yfuse.core.sync.playback.PlaybackSyncManager
import com.yfuse.core.sync.setFavorite
import com.yfuse.core.sync.setPlayed
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * 标记已看 and 收藏 from a 浮起菜单 on a screen whose items are a snapshot — search results,
 * 相关推荐 — with nothing to reload afterwards.
 *
 * Re-read progress when opening a menu so a newer playback session or cloud update wins.
 * Only the changed flags are kept here, never an old copy of the entire poster.
 */
class LiftFlagWriter(
    private val scope: CoroutineScope,
    private val writer: UserStateWriter,
    private val serverById: (String) -> SavedServer?,
    private val playbackSync: PlaybackSyncManager? = null,
) {
    private val favorites = mutableStateMapOf<Pair<String, String>, Boolean>()
    private val fallbackPlayed = mutableStateMapOf<Pair<String, String>, Boolean>()
    private val requests = mutableMapOf<Triple<String, String, Boolean>, Any>()
    private var owner = playbackSync?.playbackScopeToken

    private val _message = MutableStateFlow<String?>(null)

    /** What the page's toast says once a write has been handed over. */
    val message: StateFlow<String?> = _message.asStateFlow()

    /** [item] with any flag changed here since the snapshot was taken. */
    fun current(
        serverId: String,
        item: MediaItem,
    ): MediaItem {
        if (owner != playbackSync?.playbackScopeToken) clear()
        val key = serverId to item.id
        val projected = playbackSync?.projectItem(serverId, item) ?: item
        val played = fallbackPlayed[key]
        return projected.copy(
            isFavorite = favorites[key] ?: projected.isFavorite,
            played = played ?: projected.played,
            playedPercentage = if (played == null) projected.playedPercentage else null,
            resumePositionTicks = if (played == null) projected.resumePositionTicks else null,
        )
    }

    internal fun clear() {
        owner = playbackSync?.playbackScopeToken
        favorites.clear()
        fallbackPlayed.clear()
        requests.clear()
        dismissMessage()
    }

    fun setFavorite(
        serverId: String,
        item: MediaItem,
        favorite: Boolean,
    ) = write(serverId, item, favorite = favorite)

    fun setPlayed(
        serverId: String,
        item: MediaItem,
        played: Boolean,
    ) = write(serverId, item, played = played)

    fun dismissMessage() {
        _message.value = null
    }

    private fun write(
        serverId: String,
        item: MediaItem,
        favorite: Boolean? = null,
        played: Boolean? = null,
    ) {
        val server = serverById(serverId) ?: return
        val before = current(serverId, item)
        val key = serverId to item.id
        val operation = Triple(serverId, item.id, favorite != null)
        val request = Any()
        if (played != null) {
            if (playbackSync != null) {
                playbackSync.markItemWatched(server.id, item, played)
            } else {
                fallbackPlayed[key] = played
            }
        }
        if (favorite != null) favorites[key] = favorite
        requests[operation] = request
        scope.launch {
            if (requests[operation] !== request || owner != playbackSync?.playbackScopeToken) return@launch
            val result =
                if (favorite != null) {
                    writer.setFavorite(server, item.toPersonalMediaRef(server.id), favorite)
                } else {
                    writer.setPlayed(server, item.toPersonalMediaRef(server.id), played ?: return@launch)
                }
            if (requests[operation] !== request || owner != playbackSync?.playbackScopeToken) return@launch
            requests.remove(operation)
            if (favorite != null && result.exceptionOrNull() is UnqueuedFavoriteFailure) {
                favorites[key] = before.isFavorite
                _message.value = "收藏修改失败，请重试"
                return@launch
            }
            _message.value = flagChangeMessage(favorite = favorite, played = played, queued = result.isFailure)
        }
    }
}
