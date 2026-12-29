package com.yfuse.feature.servers

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.yfuse.app.rootListBottomInset
import com.yfuse.core.designsystem.BackdropState
import com.yfuse.core.designsystem.PlatformBackHandler
import com.yfuse.core.model.SavedServer

@Composable
internal fun ServerQuickMenu(
    menu: ServerMenuState,
    servers: List<SavedServer>,
    currentId: String?,
    canManage: Boolean,
    backdrop: BackdropState,
    onIntent: (ServersIntent) -> Unit,
    routes: (SavedServer) -> Unit,
    refresh: (SavedServer) -> Unit,
    icon: (SavedServer) -> Unit,
    more: (SavedServer) -> Unit,
    remove: (SavedServer) -> Unit,
) {
    val server = servers.firstOrNull { it.id == menu.id }
    PlatformBackHandler(enabled = server != null) { menu.close() }
    val content =
        server?.let { target ->
            ServerMenuContent(
                target.id,
                target.serverName,
                target.iconTint,
                serverMenuActions(
                    canManage,
                    target.id == currentId,
                    target.aggregateEnabled,
                    configure = { onIntent(ServersIntent.EditServer(target)) },
                    toggleAggregation = { onIntent(ServersIntent.SetAggregation(target.id, !target.aggregateEnabled)) },
                    makeDefault = { onIntent(ServersIntent.SelectDefault(target.id)) },
                    routes = { routes(target) },
                    refresh = { refresh(target) },
                    icon = { icon(target) },
                    more = { more(target) },
                    remove = { remove(target) },
                ),
            )
        }
    ServerMenuPanel(menu, content, Modifier.statusBarsPadding().padding(bottom = rootListBottomInset()), backdrop)
}
