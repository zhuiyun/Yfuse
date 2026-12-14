package com.yfuse.feature.detail

import com.yfuse.core.model.Episode
import com.yfuse.core.model.MediaContainer
import com.yfuse.core.model.MediaDetail
import com.yfuse.core.model.MediaItem
import com.yfuse.core.model.SavedServer
import com.yfuse.core.model.Season
import com.yfuse.core.model.ServerSource
import com.yfuse.core.sync.playback.PlaybackStateRecord

data class DetailPageArtwork(
    val detail: MediaDetail,
    val server: SavedServer?,
)

data class DetailState(
    val loading: Boolean = false,
    /** The primary play action currently uses a component resource, not a media-server item. */
    val catalogPlayback: Boolean = false,
    val detail: MediaDetail? = null,
    val server: SavedServer? = null,
    val resolvingPlay: Boolean = false,
    /** A newly selected resource/episode is being resolved into a concrete playable file. */
    val selectionLoading: Boolean = false,
    /** Resource being resolved; playback and track metadata still use the committed selection. */
    val pendingSource: Pair<String, String>? = null,
    /**
     * Which of [playTarget]'s files plays. Null means "whatever the server lists first",
     * which is also what a library with a single file always resolves to.
     */
    val selectedVersionId: String? = null,
    /** Cards select on first tap; tapping the selected card again uses the main play target. */
    val selectedSourceServerId: String? = null,
    val selectedSourceItemId: String? = null,
    val selectedEpisodeId: String? = null,
    /**
     * The 音轨 / 字幕 to open with, as languages.
     *
     * Null means "whatever the file defaults to", which is what every entry starts as and
     * what most stay. See `PlaybackTrackRequest` for why these travel as languages and why
     * they are not part of the navigation config.
     */
    val preferredAudioLanguage: String? = null,
    val preferredSubtitleLanguage: String? = null,
    /**
     * Which of the preferred language's tracks, counted as `sameLanguageOrdinals` counts them.
     * Two 中文 subtitle tracks share everything a language can say; null means the first.
     */
    val preferredAudioOrdinal: Int? = null,
    val preferredSubtitleOrdinal: Int? = null,
    /**
     * The entry 播放 would actually open, resolved at load rather than on the tap.
     *
     * For a film that is the item itself. For a series it is the 下一集 — a different item
     * with its own file, its own runtime and its own progress, none of which the series
     * carries. The page needs all three before anything is tapped: the button says what it
     * will play, 从头播放 only appears when there is something to rewind, and the 杜比 badge
     * describes a file, which a series does not have one of.
     */
    val playTarget: MediaDetail? = null,
    /** Server and root library item which own [playTarget]. */
    val playServer: SavedServer? = null,
    val playSourceDetail: MediaDetail? = null,
    /** Where [playTarget] would resume from, in Emby ticks. Zero for something unstarted. */
    val playPositionTicks: Long = 0L,
    val seasons: List<Season> = emptyList(),
    val selectedSeasonId: String? = null,
    /**
     * The season [episodes] belong to. It trails [selectedSeasonId] while a newly picked season
     * loads, and is where a pick that fails goes back to.
     */
    val listedSeasonId: String? = null,
    val episodes: List<Episode> = emptyList(),
    val episodeFilesReady: Boolean = true,
    val episodesLoading: Boolean = false,
    val episodesError: String? = null,
    val progressManagerOpen: Boolean = false,
    val progressSelection: Set<String> = emptySet(),
    val progressSaving: Boolean = false,
    /** n/N of the running batch write, for the sheet's counter; both 0 when idle. */
    val progressCompleted: Int = 0,
    val progressTotal: Int = 0,
    /** 跨服务器片源对比. */
    val sources: List<ServerSource> = emptyList(),
    val sourcesLoading: Boolean = false,
    val sourcesError: String? = null,
    val related: List<MediaItem> = emptyList(),
    val error: String? = null,
    val actionMessage: String? = null,
    /** Current route's optimistic/server-confirmed membership in Yfuse's 稍后观看 playlist. */
    val watchLater: Boolean = false,
    /** Initial membership lookup. This is background enrichment and must not look like a user sync. */
    val watchLaterLoading: Boolean = false,
    /** An explicit add/remove operation is still in flight. */
    val watchLaterMutating: Boolean = false,
    val sourceFailure: SourceSelectionFailure? = null,
    val organizationContainers: List<MediaContainer> = emptyList(),
    val organizationLoading: Boolean = false,
    val organizationError: String? = null,
    val addingContainerIds: Set<String> = emptySet(),
    val addedContainerIds: Set<String> = emptySet(),
    val confirmedFavorite: Pair<String, String>? = null,
    /** The artwork that establishes the visual theme of this detail page. */
    val pageArtwork: DetailPageArtwork? = null,
    /** Created only for an acknowledged add, never when reading existing membership. */
    val watchLaterReceipt: Pair<String, String>? = null,
) {
    /** Batch downloads must match files and subtitle tracks across episodes. */
    val episodesForDownload: List<Episode> get() = if (episodeFilesReady) episodes else emptyList()

    /** Compatibility/readiness view used by store tests and non-visual consumers. */
    val watchLaterBusy: Boolean
        get() = watchLaterLoading || watchLaterMutating
}

sealed interface DetailIntent {
    data class SelectCatalogCoordinate(
        val season: Int,
        val episode: Int,
    ) : DetailIntent

    data class SelectCatalogSource(
        val routeId: String,
    ) : DetailIntent

    data object Retry : DetailIntent

    data object RetryEpisodes : DetailIntent

    data object RetrySources : DetailIntent

    /** The one-shot 提示 has been on screen long enough — see [ActionToast]. */
    data object DismissMessage : DetailIntent

    /** A 提示 about something the page did outside the store, such as queueing a download. */
    data class ShowMessage(
        val message: String,
    ) : DetailIntent

    data object Play : DetailIntent

    data object ToggleFavorite : DetailIntent

    data object TogglePlayed : DetailIntent

    data object OpenProgressManager : DetailIntent

    data object CloseProgressManager : DetailIntent

    data class ToggleProgressEpisode(
        val episodeId: String,
    ) : DetailIntent

    data class SelectProgressEpisodes(
        val preset: EpisodeSelectionPreset,
    ) : DetailIntent

    data class ApplyEpisodeProgress(
        val action: EpisodeProgressAction,
    ) : DetailIntent

    /**
     * 标记已看 / 未看 for the episodes named rather than the 管理进度 selection — a swiped row, the
     * 浮起菜单's 标记此前全部已看. The selection, and the sheet if it is open, stay as they are.
     */
    data class MarkEpisodes(
        val episodeIds: Set<String>,
        val played: Boolean,
    ) : DetailIntent

    data object ToggleWatchLater : DetailIntent

    data object LoadOrganizationContainers : DetailIntent

    data class AddToOrganizationContainer(
        val containerId: String,
    ) : DetailIntent

    /** 从头播放 — the same target as [Play], with the stored progress ignored. */
    data object PlayFromStart : DetailIntent

    data class SelectSource(
        val serverId: String,
        val itemId: String,
    ) : DetailIntent

    /** Picks one of the several files the server holds for this title. */
    data class SelectVersion(
        val versionId: String,
    ) : DetailIntent

    data class SelectSeason(
        val seasonId: String,
    ) : DetailIntent

    /** Null restores the file's own default track; [ordinal] picks among that language's tracks. */
    data class SelectAudioLanguage(
        val language: String?,
        val ordinal: Int? = null,
    ) : DetailIntent

    /** `PlaybackTrackRequest.SUBTITLES_OFF` starts with subtitles off. */
    data class SelectSubtitleLanguage(
        val language: String?,
        val ordinal: Int? = null,
    ) : DetailIntent

    data class SelectEpisode(
        val episodeId: String,
        val startPositionTicks: Long,
    ) : DetailIntent

    /** Mirrors episode/resource/version changes made inside the dedicated player. */
    data class SyncPlaybackSelection(
        val serverId: String?,
        val itemId: String?,
        val versionId: String?,
    ) : DetailIntent

    /** Current local records for the exact server/items displayed on this page. */
    data class SyncLocalProgress(
        val progress: Map<Pair<String, String>, PlaybackStateRecord?>,
    ) : DetailIntent

    /**
     * Where [itemId] — 播放's target, unchanged — resumes now, from this device's own playback
     * record. The player moves it while this page waits behind it without reloading anything.
     */
    data class SyncPlayPosition(
        val serverId: String,
        val itemId: String,
        val positionTicks: Long,
    ) : DetailIntent
}

enum class EpisodeSelectionPreset { All, Watched, Unwatched, Invert }

enum class EpisodeProgressAction { MarkWatched, MarkUnwatched, Reset }

sealed interface DetailLabel {
    /** Resolved playable target; the component turns this into navigation. */
    data class Play(
        val serverId: String,
        val itemId: String,
        val startPositionTicks: Long,
        /** Names one file when the item has several; null takes the server's first. */
        val mediaSourceId: String? = null,
    ) : DetailLabel
}
