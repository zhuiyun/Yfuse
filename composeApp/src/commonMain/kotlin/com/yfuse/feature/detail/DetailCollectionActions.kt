package com.yfuse.feature.detail

import com.yfuse.core.data.EmbyRepository
import com.yfuse.core.logging.AppLog
import com.yfuse.core.model.SavedServer
import com.yfuse.core.network.toUserMessage
import com.yfuse.core.personal.toPersonalMediaRef
import com.yfuse.core.sync.ServerSyncManager
import com.yfuse.core.util.LatestWins
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal class DetailCollectionActions(
    private val repo: EmbyRepository,
    private val scope: CoroutineScope,
    private val state: () -> DetailState,
    private val dispatch: (DetailMsg) -> Unit,
    private val isVisibleSource: (String, String) -> Boolean,
    private val syncManager: ServerSyncManager? = null,
) {
    private val watchLaterLoad = LatestWins(scope)
    private val organizationLoad = LatestWins(scope)

    fun cancelWatchLaterLoad() = watchLaterLoad.cancel()

    fun loadWatchLater(
        server: SavedServer,
        itemId: String,
    ) {
        val request = watchLaterLoad.next()
        dispatch(DetailMsg.WatchLaterLoading(server.id, itemId, true))
        watchLaterLoad.launch(request) {
            repo
                .isInWatchLater(server, itemId)
                .onSuccess { value ->
                    if (request.isCurrent && isVisibleSource(server.id, itemId)) {
                        dispatch(DetailMsg.WatchLaterChanged(server.id, itemId, value))
                        dispatch(DetailMsg.WatchLaterLoading(server.id, itemId, false))
                    }
                }.onFailure {
                    if (!request.isCurrent || !isVisibleSource(server.id, itemId)) {
                        return@onFailure
                    }
                    dispatch(DetailMsg.WatchLaterLoading(server.id, itemId, false))
                    AppLog.warning(
                        category = "feature.detail",
                        event = "watch_later_status_failed",
                        message = "Failed to load watch-later membership",
                        throwable = it,
                        attributes = mapOf("serverId" to server.id),
                    )
                }
        }
    }

    fun toggleWatchLater() {
        val current = state()
        val detail = current.detail ?: return
        val server = current.server ?: return
        if (current.watchLaterMutating) return
        val target = !current.watchLater
        val mirror = syncManager?.watchLaterEdit(detail.toPersonalMediaRef(server.id), target)

        watchLaterLoad.outdate()
        dispatch(DetailMsg.WatchLaterLoading(server.id, detail.id, false))
        dispatch(DetailMsg.WatchLaterChanged(server.id, detail.id, target))
        dispatch(DetailMsg.WatchLaterMutating(server.id, detail.id, true))
        scope.launch {
            val result =
                if (target) {
                    repo.addToWatchLater(server, detail.id)
                } else {
                    repo.removeFromWatchLater(server, detail.id)
                }
            result
                .onSuccess {
                    mirror?.invoke()
                    if (isVisibleSource(server.id, detail.id)) {
                        dispatch(DetailMsg.WatchLaterMutating(server.id, detail.id, false, added = target))
                    }
                }.onFailure {
                    if (!isVisibleSource(server.id, detail.id)) return@onFailure
                    dispatch(DetailMsg.WatchLaterChanged(server.id, detail.id, !target))
                    dispatch(DetailMsg.WatchLaterMutating(server.id, detail.id, false))
                    AppLog.warning(
                        category = "feature.detail",
                        event = "watch_later_failed",
                        message = "Failed to update watch-later membership",
                        throwable = it,
                        attributes = mapOf("serverId" to server.id),
                    )
                    dispatch(
                        DetailMsg.ActionMessage(
                            it.toUserMessage(if (target) "加入稍后观看失败" else "移出稍后观看失败"),
                        ),
                    )
                }
        }
    }

    fun loadOrganizationContainers() {
        val current = state()
        val detail = current.detail ?: return
        val server = current.server ?: return
        val request = organizationLoad.outdate()
        dispatch(DetailMsg.OrganizationLoading)
        organizationLoad.launch(request) {
            repo
                .mediaContainers(server)
                .onSuccess { containers ->
                    if (
                        request.isCurrent &&
                        isVisibleSource(server.id, detail.id)
                    ) {
                        dispatch(DetailMsg.OrganizationLoaded(containers))
                    }
                }.onFailure {
                    if (
                        request.isCurrent &&
                        isVisibleSource(server.id, detail.id)
                    ) {
                        AppLog.warning(
                            category = "feature.detail",
                            event = "organization_containers_failed",
                            message = "Existing media containers could not be listed",
                            throwable = it,
                            attributes = mapOf("serverId" to server.id),
                        )
                        dispatch(
                            DetailMsg.OrganizationLoadFailed(
                                it.toOrganizationMessage("无法加载合集和播放列表"),
                            ),
                        )
                    }
                }
        }
    }

    fun addToOrganizationContainer(containerId: String) {
        val current = state()
        val detail = current.detail ?: return
        val server = current.server ?: return
        if (containerId in current.addingContainerIds || containerId in current.addedContainerIds) {
            return
        }
        val container =
            current.organizationContainers.firstOrNull { it.id == containerId }
                ?: return
        // A container response from another account must never be reused after a source switch.
        if (container.serverId != server.id) {
            dispatch(DetailMsg.ActionMessage("容器所属服务器已切换，请重新加载"))
            return
        }
        dispatch(DetailMsg.OrganizationAdding(container.id))
        scope.launch {
            repo
                .addItemToMediaContainer(
                    server = server,
                    containerId = container.id,
                    kind = container.kind,
                    itemId = detail.id,
                ).onSuccess {
                    if (isVisibleSource(server.id, detail.id)) {
                        dispatch(DetailMsg.OrganizationAdded(container.id))
                        dispatch(DetailMsg.ActionMessage("已加入${container.title}"))
                    }
                }.onFailure {
                    if (isVisibleSource(server.id, detail.id)) {
                        AppLog.warning(
                            category = "feature.detail",
                            event = "organization_add_failed",
                            message = "Adding media to an existing container failed",
                            throwable = it,
                            attributes =
                                mapOf(
                                    "serverId" to server.id,
                                    "containerId" to container.id,
                                ),
                        )
                        val message = it.toOrganizationMessage("加入合集或播放列表失败")
                        dispatch(DetailMsg.OrganizationAddFailed(container.id, message))
                        dispatch(DetailMsg.ActionMessage(message))
                    }
                }
        }
    }
}
