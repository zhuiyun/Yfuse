package com.yfuse.core.sync

import com.yfuse.core.model.SavedServer
import com.yfuse.core.personal.PersonalCollection
import com.yfuse.core.personal.PersonalMediaRef

/**
 * The two per-item flags a browsing surface can flip. [ServerSyncManager] is the production
 * implementation. Queued failures are retried. [UnqueuedFavoriteFailure] means a direct
 * write failed with favorite sync disabled, so the caller should undo its optimistic change.
 */
interface UserStateWriter {
    suspend fun setFavorite(
        server: SavedServer,
        itemId: String,
        title: String,
        value: Boolean,
    ): Result<Unit>

    suspend fun setPlayed(
        server: SavedServer,
        itemId: String,
        title: String,
        value: Boolean,
    ): Result<Unit>

    /** A direct (non-queued) server edit can defer its local mirror until success. */
    fun prepareListEdit(
        media: PersonalMediaRef,
        collection: PersonalCollection,
        value: Boolean,
    ): (() -> Unit)? = null

    companion object {
        /** Accepts and forgets; for tests and previews that never toggle a flag. */
        val Silent: UserStateWriter =
            object : UserStateWriter {
                override suspend fun setFavorite(
                    server: SavedServer,
                    itemId: String,
                    title: String,
                    value: Boolean,
                ): Result<Unit> = Result.success(Unit)

                override suspend fun setPlayed(
                    server: SavedServer,
                    itemId: String,
                    title: String,
                    value: Boolean,
                ): Result<Unit> = Result.success(Unit)
            }
    }
}

/** Route the actual write through the original methods, including decorated implementations. */
internal suspend fun UserStateWriter.setFavorite(
    server: SavedServer,
    media: PersonalMediaRef,
    value: Boolean,
): Result<Unit> {
    val itemId = requireNotNull(media.serverItemId)
    val confirm = prepareListEdit(media, PersonalCollection.Favorite, value)
    return setFavorite(server, itemId, media.title, value).onSuccess { confirm?.invoke() }
}

internal suspend fun UserStateWriter.setPlayed(
    server: SavedServer,
    media: PersonalMediaRef,
    value: Boolean,
): Result<Unit> {
    val itemId = requireNotNull(media.serverItemId)
    val confirm = prepareListEdit(media, PersonalCollection.History, value)
    return setPlayed(server, itemId, media.title, value).onSuccess { confirm?.invoke() }
}
