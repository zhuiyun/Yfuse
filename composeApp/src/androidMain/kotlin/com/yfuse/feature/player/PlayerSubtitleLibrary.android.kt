package com.yfuse.feature.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.yfuse.core.data.EmbyRepository
import com.yfuse.core.model.SavedServer
import com.yfuse.core.network.toUserMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

/** Subtitle operations belong to a media version and are canceled on source/language changes. */
@Composable
internal fun rememberPlayerSubtitleLibrary(
    item: PlayerMediaItem?,
    server: SavedServer?,
    casting: Boolean,
    repository: EmbyRepository,
    durationMs: Long,
    positionMs: () -> Long,
    selectedId: String?,
    rehearsal: LineRehearsal,
    onImportsChanged: (SubtitleItemKey, List<PlayerExternalSubtitle>, PlayerExternalSubtitle?) -> Boolean,
    awaitActive: suspend (PlayerExternalSubtitle) -> Boolean,
): Triple<RemoteSubtitlePanelState, RemoteSubtitleActions, TranslationLayer?> {
    val key = item?.subtitleItemKey()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val store = remember(context) { ImportedSubtitleStore(context.applicationContext.filesDir) }
    val client = remember { XunleiSubtitleClient() }
    val online =
        remember(key, casting) {
            if (!casting && item != null) OnlineSubtitleController(scope, client, store, item) else null
        }
    val waitForActive by rememberUpdatedState(awaitActive)
    var panel by remember(key, casting) { mutableStateOf(RemoteSubtitlePanelState()) }
    var operation by remember { mutableStateOf<Job?>(null) }
    var importRevision by remember(key) { mutableStateOf(0L) }
    val latestKey by rememberUpdatedState(key)
    val imported by rememberUpdatedState(onImportsChanged)
    var copies by remember(key) { mutableStateOf(emptyList<PlayerExternalSubtitle>()) }
    var bytes by remember(key) { mutableStateOf(0L) }
    LaunchedEffect(key, importRevision, panel.importedCount, panel.message) {
        if (key != null && !casting) {
            val info = withContext(Dispatchers.IO) { store.load(key) to store.usage() }
            copies = info.first
            bytes = info.second
        }
    }
    val unavailable = if (casting) "请先返回本机播放，再搜索或导入字幕。" else subtitleSearchUnavailableReason(server?.kind)
    DisposableEffect(key, casting) {
        onDispose {
            operation?.cancel()
            online?.cancel()
        }
    }
    LaunchedEffect(key, casting) {
        if (key != null && !casting) {
            val revision = importRevision
            val saved = withContext(Dispatchers.IO) { store.load(key) }
            if (revision == importRevision && saved.isNotEmpty() && key == latestKey && imported(key, saved, null)) {
                panel = panel.copy(importedCount = saved.size)
            }
        }
    }
    val picker =
        rememberLocalSubtitlePicker(
            target = key,
            enabled = item != null && !casting,
            store = store,
            onImported = { owner, saved ->
                importRevision++
                if (owner == latestKey && imported(owner, saved, null)) {
                    panel = panel.copy(importedCount = saved.size, message = "已保存到本机，下次播放当前版本会自动加载。")
                }
            },
            onMessage = { panel = panel.copy(message = it) },
        )
    val translator =
        rememberSubtitleTranslationPicker(
            item = item.takeUnless { casting },
            positionMs = positionMs,
            selectedId = selectedId,
            online = online,
            store = store,
            onImported = { owner, saved ->
                importRevision++
                if (owner == latestKey && imported(owner, saved, null)) panel = panel.copy(importedCount = saved.size)
            },
        )
    val actions =
        RemoteSubtitleActions(
            online =
                if (online != null && item != null) {
                    online.actions(item, durationMs) { owner, saved, selected ->
                        translator?.actions?.onHide?.invoke()
                        importRevision++
                        if (owner == latestKey && imported(owner, saved, selected)) {
                            panel = panel.copy(importedCount = saved.size, message = null)
                            waitForActive(selected)
                        } else {
                            false
                        }
                    }
                } else {
                    OnlineSubtitleActions()
                },
            translation = translator?.actions ?: TranslationPanelActions(),
            onLanguage = { language ->
                if (language != panel.language) {
                    operation?.cancel()
                    panel =
                        panel.copy(
                            language = language,
                            loading = false,
                            downloadingId = null,
                            results = emptyList(),
                            message = null,
                        )
                }
            },
            onSearch = {
                if (unavailable == null &&
                    item != null &&
                    server != null &&
                    !panel.loading &&
                    panel.downloadingId == null
                ) {
                    operation?.cancel()
                    val language = panel.language
                    panel = panel.copy(loading = true, results = emptyList(), message = null)
                    operation =
                        scope.launch {
                            val result = repository.searchRemoteSubtitles(server, item.id, language.code)
                            coroutineContext.ensureActive()
                            if (key == latestKey) {
                                panel = panel.withSearchResult(result, language)
                            }
                        }
                }
            },
            onDownload = { subtitleId ->
                if (unavailable == null &&
                    item != null &&
                    server != null &&
                    panel.downloadingId == null &&
                    !panel.loading
                ) {
                    operation?.cancel()
                    panel = panel.copy(downloadingId = subtitleId, message = null)
                    operation =
                        scope.launch {
                            val result = repository.downloadRemoteSubtitle(server, item.id, subtitleId)
                            coroutineContext.ensureActive()
                            if (key == latestKey) {
                                panel =
                                    panel.copy(
                                        downloadingId = null,
                                        message =
                                            result.fold(
                                                onSuccess = { "字幕已添加到服务器，重新打开影片后可选择新轨道。" },
                                                onFailure = { it.toUserMessage("字幕下载失败，请重试。") },
                                            ),
                                    )
                            }
                        }
                }
            },
            onImport = {
                online?.cancel()
                importRevision++
                picker.open()
            },
            onReplayLine = rehearsal.perform,
            onRemoveCopy = { index ->
                if (key != null && !casting) {
                    val uri = copies.getOrNull(index)?.uri
                    val revision = ++importRevision
                    online?.cancel()
                    picker.cancel()
                    operation?.cancel()
                    operation =
                        scope.launch {
                            try {
                                val (saved, message) =
                                    withContext(Dispatchers.IO) {
                                        val result =
                                            if (index == -1) {
                                                "已清理 ${store.clearOnlineCopies(key)} 条其他影片的在线字幕副本。"
                                            } else {
                                                store.removeCopy(key, requireNotNull(uri))
                                                "已移除本机副本。"
                                            }
                                        store.load(key) to result
                                    }
                                if (key == latestKey && revision == importRevision && imported(key, saved, null)) {
                                    panel = panel.copy(importedCount = saved.size, message = message)
                                }
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                if (key == latestKey) panel = panel.copy(message = "未能清理字幕，请重试。")
                            }
                        }
                }
            },
            onClearImports = {
                if (key != null && !casting) {
                    online?.clear()
                    picker.cancel()
                    translator?.reset?.invoke()
                    val revision = ++importRevision
                    operation?.cancel()
                    panel = panel.copy(loading = false, downloadingId = null)
                    operation =
                        scope.launch {
                            try {
                                withContext(Dispatchers.IO) { store.clear(key) }
                                if (revision == importRevision &&
                                    key == latestKey &&
                                    imported(key, emptyList(), null)
                                ) {
                                    panel = panel.copy(importedCount = 0, message = "已清除本片的本地字幕副本。")
                                }
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                if (key == latestKey) panel = panel.copy(message = "字幕未能清除，请检查存储后重试。")
                            }
                        }
                }
            },
        )
    return Triple(
        panel.copy(
            online = online?.state,
            recentLine = rehearsal.text,
            replaying = rehearsal.looping,
            usageBytes = bytes,
            importLabels = copies.map { it.label + " · " + it.uri.substringBeforeLast('.').takeLast(6) },
            translation = translator?.panel,
            searchUnavailableReason = unavailable,
            importUnavailableReason = "请先返回本机播放，再导入本地字幕。".takeIf { casting },
        ),
        actions,
        translator?.layer,
    )
}
