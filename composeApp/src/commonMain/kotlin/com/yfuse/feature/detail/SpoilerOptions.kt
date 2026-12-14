package com.yfuse.feature.detail

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.russhwolf.settings.Settings
import com.yfuse.core.designsystem.LocalAccentColors
import com.yfuse.core.model.Episode
import com.yfuse.core.personal.PersonalLibraryRepository
import com.yfuse.core.personal.PersonalScopedSettings
import org.koin.core.context.GlobalContext
import com.yfuse.core.designsystem.ThemeText as Text

internal class SpoilerChoice(
    private val settings: Settings,
    private val key: String,
    private val tmdbId: Int?,
) {
    var enabled by mutableStateOf(settings.getBoolean(key, false))
        private set

    fun toggle() {
        settings.putBoolean(key, !enabled)
        tmdbId?.let { settings.putBoolean("spoiler.tmdb.$it", !enabled) }
        enabled = !enabled
    }
}

internal fun spoilerKey(
    serverId: String?,
    series: String?,
) = "spoiler.${serverId?.length}.$serverId.$series"

@Composable
internal fun rememberSpoilerChoice(
    serverId: String?,
    series: String?,
    tmdb: Int?,
): SpoilerChoice {
    val graph = GlobalContext.get()
    val namespace by graph.get<PersonalLibraryRepository>().namespace.collectAsState()
    return remember(namespace, serverId, series, tmdb) {
        SpoilerChoice(PersonalScopedSettings(graph.get()) { namespace }, spoilerKey(serverId, series), tmdb)
    }
}

internal const val HIDDEN_EPISODE = "未看 · 已隐藏剧透"

internal fun Episode.withoutSpoilers() =
    if (played) {
        this
    } else {
        copy(
            name = HIDDEN_EPISODE,
            overview = null,
            primaryTag = null,
            trickplay = null,
            playbackChapters = emptyList(),
        )
    }

@Composable
internal fun SpoilerOptions(
    choice: SpoilerChoice,
    episodes: List<Episode>,
    revealed: String?,
    reveal: (String?) -> Unit,
) {
    val accent = LocalAccentColors.current.accent
    Row(Modifier.horizontalScroll(rememberScrollState())) {
        TextButton(onClick = {
            choice.toggle()
            reveal(null)
        }) {
            Text(if (choice.enabled) "防剧透已开" else "开启本剧防剧透", color = accent)
        }
        if (choice.enabled) {
            episodes.filterNot { it.played }.forEachIndexed { index, episode ->
                TextButton(onClick = { reveal(if (revealed == episode.id) null else episode.id) }) {
                    Text(
                        if (episode.id ==
                            revealed
                        ) {
                            "重新隐藏"
                        } else {
                            "揭晓第 ${episode.indexNumber ?: index + 1} 集"
                        },
                        color = accent,
                    )
                }
            }
        }
    }
}
