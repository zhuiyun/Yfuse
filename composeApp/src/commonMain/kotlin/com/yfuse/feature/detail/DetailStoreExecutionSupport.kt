package com.yfuse.feature.detail

import com.yfuse.core.model.Episode
import com.yfuse.core.model.MediaContainer
import com.yfuse.core.model.MediaDetail
import com.yfuse.core.model.MediaItem
import com.yfuse.core.model.SavedServer
import com.yfuse.core.model.Season
import com.yfuse.core.model.ServerSource
import com.yfuse.core.network.EmbyError
import com.yfuse.core.network.EmbyErrorException
import com.yfuse.core.network.toUserMessage
import com.yfuse.core.sync.playback.PlaybackStateRecord
import kotlinx.coroutines.CancellationException

internal fun Throwable.toOrganizationMessage(fallback: String): String {
    val denied = (this as? EmbyErrorException)?.error as? EmbyError.AccessDenied
    return if (denied != null && denied.provider == null) {
        "当前账号没有权限使用此合集或播放列表"
    } else {
        toUserMessage(fallback)
    }
}

internal sealed interface DetailAction {
    data object Load : DetailAction
}

internal data class ResolvedPlaybackSelection(
    val server: SavedServer,
    val sourceDetail: MediaDetail,
    val target: MediaDetail,
    val positionTicks: Long,
    val seasons: List<Season>? = null,
    val selectedSeasonId: String? = null,
    val episodes: List<Episode>? = null,
)

internal data class EpisodeCoordinate(
    val seasonNumber: Int?,
    val episodeNumber: Int?,
)

internal const val SOURCE_SELECTION_MAX_ATTEMPTS = 3
internal const val SOURCE_SELECTION_RETRY_BASE_DELAY_MS = 250L
internal const val SOURCE_SELECTION_TIMEOUT_MS = 45_000L
internal const val PLAYBACK_RESOLUTION_TIMEOUT_MS = 5_000L

internal class PlaybackResolutionTimeoutException : Exception("playback resolution timed out")

internal sealed interface DetailMsg {
    data class CatalogUpdated(
        val snapshot: DetailState,
    ) : DetailMsg

    data object Loading : DetailMsg

    data class PeopleLoaded(
        val serverId: String,
        val itemId: String,
        val people: List<com.yfuse.core.model.Person>,
    ) : DetailMsg

    data class Loaded(
        val detail: MediaDetail,
        val server: SavedServer,
    ) : DetailMsg

    /** Refresh presentation without resetting a selection the user already made. */
    data class Refreshed(
        val detail: MediaDetail,
        val server: SavedServer,
    ) : DetailMsg

    data class Failed(
        val message: String,
    ) : DetailMsg

    data class Resolving(
        val value: Boolean,
    ) : DetailMsg

    data class SelectionLoading(
        val value: Boolean,
        val source: Pair<String, String>? = null,
    ) : DetailMsg

    data class VersionSelected(
        val versionId: String,
    ) : DetailMsg

    data class EpisodeSelected(
        val itemId: String?,
    ) : DetailMsg

    data class SeasonsLoaded(
        val seasons: List<Season>,
        val selected: String?,
    ) : DetailMsg

    data object EpisodesLoading : DetailMsg

    data object EpisodesLoadingFinished : DetailMsg

    data class EpisodesFailed(
        val message: String,
    ) : DetailMsg

    data class EpisodesLoaded(
        val episodes: List<Episode>,
    ) : DetailMsg

    data class EpisodeFilesLoaded(
        val episodes: List<Episode>,
    ) : DetailMsg

    data object SourcesLoading : DetailMsg

    data class SourcesFailed(
        val message: String,
    ) : DetailMsg

    data class SourcesLoaded(
        val sources: List<ServerSource>,
        val complete: Boolean = true,
    ) : DetailMsg

    data class RelatedLoaded(
        val items: List<MediaItem>,
    ) : DetailMsg

    data class FavoriteChanged(
        val serverId: String,
        val itemId: String,
        val value: Boolean,
    ) : DetailMsg

    data class FavoriteSaved(
        val serverId: String,
        val itemId: String,
        val value: Boolean,
    ) : DetailMsg

    data class PlayedChanged(
        val serverId: String,
        val itemId: String,
        val value: Boolean,
    ) : DetailMsg

    data object ProgressManagerOpened : DetailMsg

    data object ProgressManagerClosed : DetailMsg

    data class ProgressSelectionChanged(
        val episodeIds: Set<String>,
    ) : DetailMsg

    data class ProgressSaving(
        val value: Boolean,
        /** Episodes already written in the running batch; 0/0 outside a batch. */
        val completed: Int = 0,
        val total: Int = 0,
    ) : DetailMsg

    data class EpisodesProgressChanged(
        val episodeIds: Set<String>,
        val played: Boolean,
        val message: String,
    ) : DetailMsg

    /** The episodes' side of [EpisodesProgressChanged] alone: the sheet and its selection stay. */
    data class EpisodesPlayedChanged(
        val episodeIds: Set<String>,
        val played: Boolean,
    ) : DetailMsg

    /** The whole series was marked, which the server applies to every one of its episodes. */
    data class SeriesProgressChanged(
        val serverId: String,
        val itemId: String,
        val played: Boolean,
    ) : DetailMsg

    data class WatchLaterChanged(
        val serverId: String,
        val itemId: String,
        val value: Boolean,
    ) : DetailMsg

    data class WatchLaterLoading(
        val serverId: String,
        val itemId: String,
        val value: Boolean,
    ) : DetailMsg

    data class WatchLaterMutating(
        val serverId: String,
        val itemId: String,
        val value: Boolean,
        val added: Boolean = false,
    ) : DetailMsg

    data class ActionMessage(
        val value: String?,
    ) : DetailMsg

    /** The 提示 has gone: the notice, and the failed 资源切换 it may have been saying, are both over. */
    data object MessageDismissed : DetailMsg

    data class SourceFailure(
        val value: SourceSelectionFailure?,
    ) : DetailMsg

    data class PlaybackSelectionLoaded(
        val server: SavedServer,
        val sourceDetail: MediaDetail,
        val target: MediaDetail,
        val positionTicks: Long,
        val seasons: List<Season>? = null,
        val selectedSeasonId: String? = null,
        val episodes: List<Episode>? = null,
        val preferredVersionId: String? = null,
    ) : DetailMsg

    /**
     * 播放's target resolved again after marks. The target, its position and its file change;
     * nothing the page lists does.
     */
    data class PlayTargetRefreshed(
        val serverId: String,
        val sourceItemId: String,
        val target: MediaDetail,
        val positionTicks: Long,
        val preferredVersionId: String? = null,
    ) : DetailMsg

    data class LocalProgressSynced(
        val progress: Map<Pair<String, String>, PlaybackStateRecord?>,
    ) : DetailMsg

    /** [DetailIntent.SyncPlayPosition]: a resume point for the target it was read for, and no other. */
    data class PlayPositionSynced(
        val serverId: String,
        val itemId: String,
        val positionTicks: Long,
    ) : DetailMsg

    data class AudioLanguageSelected(
        val language: String?,
        val ordinal: Int? = null,
    ) : DetailMsg

    data class SubtitleLanguageSelected(
        val language: String?,
        val ordinal: Int? = null,
    ) : DetailMsg

    data object OrganizationLoading : DetailMsg

    data class OrganizationLoaded(
        val containers: List<MediaContainer>,
    ) : DetailMsg

    data class OrganizationLoadFailed(
        val message: String,
    ) : DetailMsg

    data class OrganizationAdding(
        val containerId: String,
    ) : DetailMsg

    data class OrganizationAdded(
        val containerId: String,
    ) : DetailMsg

    data class OrganizationAddFailed(
        val containerId: String,
        val message: String,
    ) : DetailMsg
}

internal fun Throwable.isTransientSourceFailure(): Boolean =
    when (val error = (this as? EmbyErrorException)?.error) {
        is EmbyError.Unreachable -> true
        is EmbyError.Server -> error.code in 500..599
        else -> false
    }

internal suspend inline fun <T> cancellableResult(crossinline block: suspend () -> T): Result<T> =
    try {
        Result.success(block())
    } catch (error: CancellationException) {
        throw error
    } catch (error: Throwable) {
        Result.failure(error)
    }
