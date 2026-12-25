package com.yfuse.app

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import com.yfuse.core.designsystem.ActionToast
import com.yfuse.core.designsystem.ToastAction
import com.yfuse.core.personal.PersonalEntry
import com.yfuse.core.personal.PersonalLibraryRepository
import com.yfuse.feature.profile.downloadsStillLeaving

internal val LocalRemovals = staticCompositionLocalOf<PendingRemovals> { error("Missing removal host") }

// Scope the undo window to the shell, not the lifetime of a tab or an outgoing route.
internal class PendingRemovals {
    class Batch(
        val owner: PersonalLibraryRepository,
        val token: String,
        val downloads: Set<String>,
        val history: Map<String, PersonalEntry>,
    ) {
        val summary =
            listOfNotNull(
                downloads.size.takeIf { it > 0 }?.let { "$it 项下载" },
                history.size.takeIf { it > 0 }?.let { "$it 条记录" },
            ).joinToString("、")
    }

    var pending by mutableStateOf<Batch?>(null)
        private set
    var leaving by mutableStateOf<Map<String, String?>>(emptyMap())
    var failure by mutableStateOf<String?>(null)

    fun stage(
        owner: PersonalLibraryRepository,
        token: String,
        downloads: Set<String> = emptySet(),
        history: List<PersonalEntry> = emptyList(),
    ) {
        if (owner.scopeToken != token || (downloads.isEmpty() && history.isEmpty())) return
        val before = pending?.takeIf { it.token == token && it.owner === owner }
        pending =
            Batch(
                owner,
                token,
                before?.downloads.orEmpty() + downloads,
                before?.history.orEmpty() + history.associateBy { it.identity },
            )
    }

    // A stale dismissal or undo from a replaced toast must not settle a newer batch.
    fun take(batch: Batch): Boolean {
        if (pending !== batch) return false
        pending = null
        return batch.owner.scopeToken == batch.token
    }
}

@Composable
internal fun BoxScope.RemovalHost(
    state: PendingRemovals,
    dependencies: AppDependencies,
) {
    val manager = dependencies.offlineMediaManager
    if (state.leaving.isNotEmpty()) {
        val files by manager.items.collectAsState()
        val error by manager.operationError.collectAsState()
        LaunchedEffect(files, error, state.leaving) {
            state.leaving = if (error != null) emptyMap() else downloadsStillLeaving(state.leaving, files)
        }
    }
    val batch = state.pending
    if (batch == null) {
        ActionToast(message = state.failure, onDismiss = { state.failure = null })
        return
    }
    val profile by batch.owner.state.collectAsState()
    LaunchedEffect(profile.activeProfile.id, batch, batch.owner.scopeToken) {
        if (batch.owner.scopeToken != batch.token) state.take(batch)
    }
    key(batch) {
        ActionToast(
            message = "已移除 ${batch.summary}",
            action = ToastAction("撤销") { state.take(batch) },
            onDismiss = {
                if (state.take(batch)) {
                    if (batch.history.isNotEmpty()) {
                        if (!batch.owner.removeHistorySnapshot(batch.token, batch.history)) {
                            state.failure = "部分记录已更新或未能删除，请重新查看"
                        } else {
                            org.koin.core.context.GlobalContext
                                .getOrNull()
                                ?.getOrNull<com.yfuse.core.personal.LocalViewingStore>()
                                ?.removeForIdentities(batch.history.keys, batch.token)
                        }
                    }
                    val targets =
                        manager.items.value.filter {
                            it.id in batch.downloads &&
                                batch.owner.canAccessServer(it.serverId)
                        }
                    if (targets.isNotEmpty()) {
                        state.leaving = state.leaving + targets.associate { it.id to it.error }
                        manager.removeMany(targets.map { it.id })
                    }
                }
            },
        )
    }
}
