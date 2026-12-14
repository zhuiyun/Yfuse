package com.yfuse.feature.player

import com.yfuse.core2.android.ExternalSubtitleAddition
import com.yfuse.core2.android.SubtitleCatalogUpdater
import com.yfuse.core2.android.externalSubtitleSources
import com.yfuse.core2.api.YPlayer
import com.yfuse.core2.api.YTrackType

internal fun updateImportedTracks(
    player: YPlayer,
    items: List<PlayerMediaItem>,
    casting: Boolean,
    sources: PlayerSourceChoices,
    choices: PlayerViewerChoices,
    owner: SubtitleItemKey,
    subtitles: List<PlayerExternalSubtitle>,
    selected: PlayerExternalSubtitle?,
    rebuild: () -> Unit,
): Boolean {
    val index = player.state.value.currentIndex
    val playing = items.getOrNull(index)
    return if (playing == null ||
        playing.subtitleItemKey() != owner ||
        casting
    ) {
        false
    } else {
        val existing = sources.importedSubtitles[owner].orEmpty()
        // Preserve external track indices, even when a new file's hash sorts first on disk.
        val ordered = existing.filter { it in subtitles } + subtitles.filterNot { it in existing }
        if (existing != ordered) {
            val updated = sources.importedSubtitles + (owner to ordered)
            val appended =
                ordered.size > existing.size &&
                    ordered.take(existing.size) == existing &&
                    (player as? SubtitleCatalogUpdater)?.appendExternalSubtitles(
                        owner.serverId,
                        ExternalSubtitleAddition(
                            playing.id,
                            playing.withImportedSubtitles(updated).externalSubtitleSources(),
                        ),
                    ) == true
            if (!appended) {
                rebuild()
            }
            sources.importedSubtitles = updated
        }
        if (selected != null) {
            // A deliberate download overrides an earlier "off" or saved language for this item only.
            choices.subtitlePeek = null
            choices.pendingSubtitleLanguage = null
            choices.handoverItemId = playing.id
            choices.restoreSubtitlesOff = false
            choices.subtitleRestore = TrackRestorePreference(selected.language, selected.label, null)
            if (choices.secondarySubtitleRestore?.language == selected.language) {
                choices.secondarySubtitleRestore = null
                choices.secondarySubtitleTrackId = null
            }
            player.state.value.subtitleTracks.firstOrNull { it.language == selected.language }?.let {
                if (!it.selected) player.selectTrack(YTrackType.Subtitle, it.id)
            }
        }
        true
    }
}
