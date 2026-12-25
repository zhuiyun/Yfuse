package com.yfuse.core.data

import com.yfuse.core.data.dto.BaseItemDto
import com.yfuse.core.data.dto.UserDataDto
import com.yfuse.core.model.SavedServer
import com.yfuse.core.sync.playback.PlaybackStateRecord
import com.yfuse.core.sync.playback.PlaybackSyncStore
import com.yfuse.core.sync.watchKey
import com.yfuse.core.sync.watchMatchKeys

/**
 * The single boundary between server metadata and progress shown by the app.
 *
 * Server UserData is never a live progress source for screens. A startup pull may seed records
 * which do not exist locally; after that, watched state, percentage and resume position always
 * come from [localStore]. Favorites remain server-owned.
 */
class PlaybackProgressProjection(
    private val localStore: PlaybackSyncStore? = null,
    private val progressSyncEnabled: () -> Boolean = { true },
) {
    internal val scopeToken: String? get() = localStore?.scopeToken

    val localOnly: Boolean get() = !progressSyncEnabled()

    fun project(
        server: SavedServer,
        item: BaseItemDto,
        seriesProviderIds: Map<String, String> = emptyMap(),
        expectedScopeToken: String? = scopeToken,
    ): BaseItemDto {
        if (seriesProviderIds.isNotEmpty() && item.IndexNumber != null && expectedScopeToken != null) {
            val keys =
                watchMatchKeys(
                    ownProviderIds = item.ProviderIds.orEmpty(),
                    seriesProviderIds = seriesProviderIds,
                    seasonNumber = item.ParentIndexNumber,
                    episodeNumber = item.IndexNumber,
                    fallbackId = item.Id,
                )
            localStore?.bindKnownSource(keys.first(), keys, server.id, item.Id, expectedScopeToken)
        }
        val state = stateFor(server, item)
        val favorite = item.UserData?.IsFavorite
        val unplayedItemCount = item.UserData?.UnplayedItemCount
        val positionMs = state?.positionMs?.coerceAtLeast(0L) ?: 0L
        val durationMs =
            (state?.durationMs ?: 0L)
                .takeIf { it > 0L }
                ?: item.RunTimeTicks?.div(TICKS_PER_MILLISECOND)?.takeIf { it > 0L }
                ?: 0L
        val percentage =
            if (state != null && !state.played && positionMs > 0L && durationMs > 0L) {
                (positionMs.toDouble() * 100.0 / durationMs.toDouble()).coerceIn(0.0, 100.0)
            } else {
                null
            }
        return item.copy(
            UserData =
                UserDataDto(
                    PlayedPercentage = percentage,
                    PlaybackPositionTicks =
                        positionMs
                            .takeIf { state != null && !state.played && it > 0L }
                            ?.let(::millisecondsToTicks),
                    LastPlayedDate =
                        state
                            ?.lastPlayedAtEpochMs
                            ?.takeIf { it > 0L }
                            ?.let { java.time.Instant.ofEpochMilli(it).toString() }
                            ?: item.UserData?.LastPlayedDate,
                    Played = state?.played == true,
                    IsFavorite = favorite,
                    UnplayedItemCount = unplayedItemCount,
                ),
        )
    }

    fun stateFor(
        server: SavedServer,
        item: BaseItemDto,
    ): PlaybackStateRecord? {
        val store = localStore ?: return null
        return store.resolveState(
            mediaKey = item.ProviderIds.orEmpty().watchKey(item.Id),
            aliases = watchMatchKeys(ownProviderIds = item.ProviderIds.orEmpty(), fallbackId = item.Id),
            serverId = server.id,
            serverItemId = item.Id,
        )
    }

    fun localStates(server: SavedServer): List<PlaybackStateRecord> = localStore?.statesForServer(server.id).orEmpty()

    /** Cached metadata is reusable; progress must always be projected from the current local state. */
    fun projectDetail(
        server: SavedServer,
        detail: com.yfuse.core.model.MediaDetail,
    ): com.yfuse.core.model.MediaDetail {
        val state =
            localStore?.resolveState(
                mediaKey = detail.providerIds.watchKey(detail.id),
                aliases = watchMatchKeys(ownProviderIds = detail.providerIds, fallbackId = detail.id),
                serverId = server.id,
                serverItemId = detail.id,
            )
        return detail.copy(
            played = state?.played == true,
            resumePositionTicks =
                state
                    ?.takeUnless { it.played }
                    ?.positionMs
                    ?.takeIf { it > 0L }
                    ?.let(::millisecondsToTicks),
        )
    }

    private fun millisecondsToTicks(value: Long): Long =
        if (value > Long.MAX_VALUE / TICKS_PER_MILLISECOND) Long.MAX_VALUE else value * TICKS_PER_MILLISECOND

    private companion object {
        const val TICKS_PER_MILLISECOND = 10_000L
    }
}
