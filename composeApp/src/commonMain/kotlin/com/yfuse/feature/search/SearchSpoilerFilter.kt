package com.yfuse.feature.search

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import com.yfuse.core.designsystem.LocalRouteVisible
import com.yfuse.core.personal.PersonalLibraryRepository
import com.yfuse.core.personal.PersonalScopedSettings
import com.yfuse.feature.detail.spoilerKey
import org.koin.core.context.GlobalContext

@Composable
internal fun spoilerSafeResults(state: SearchState): SearchState {
    val graph = GlobalContext.get()
    val owner by graph.get<PersonalLibraryRepository>().namespace.collectAsState()
    val visible = LocalRouteVisible.current
    return remember(state, owner, visible) {
        val prefs = PersonalScopedSettings(graph.get()) { owner }
        val hidden = mutableSetOf<String>()
        val groups =
            state.groups.map { group ->
                group.copy(
                    items =
                        group.items.map { item ->
                            if (!item.played &&
                                item.type.equals("Episode", true) &&
                                prefs.getBoolean(
                                    spoilerKey(group.serverId, item.posterItemId),
                                    false,
                                )
                            ) {
                                hidden += item.id
                                item.copy(
                                    title = "未看剧集",
                                    subtitle = null,
                                    overview = null,
                                    stillTag = null,
                                    backdropTag = null,
                                )
                            } else {
                                item
                            }
                        },
                )
            }
        if (hidden.isEmpty()) {
            state
        } else {
            state.copy(
                groups = groups,
                items =
                    state.items.map { item ->
                        if (item.id in hidden) {
                            item.copy(
                                title = "未看剧集",
                                subtitle = null,
                                overview = null,
                                stillTag = null,
                                backdropTag = null,
                            )
                        } else {
                            item
                        }
                    },
            )
        }
    }
}
