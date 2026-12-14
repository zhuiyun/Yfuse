package com.yfuse.feature.player

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

/** Owned by exactly one playback item/version. Keep transport URLs out of presentation state. */
internal class OnlineSubtitleController(
    private val scope: CoroutineScope,
    private val client: XunleiSubtitleClient,
    private val store: ImportedSubtitleStore,
    item: PlayerMediaItem,
) {
    private val owner = item.subtitleItemKey()
    private var job: Job? = null
    private var candidates = emptyMap<String, XunleiCandidate>()
    var state by mutableStateOf(OnlineSubtitleState(item.subtitleQuery()))
        private set

    fun translationSource(id: String): TranslationSource? {
        val candidate = candidates[id] ?: return null
        return TranslationSource("迅雷 · ${candidate.result.name}") { client.download(candidate) }
    }

    fun cancel() {
        job?.cancel()
        job = null
        state = state.copy(searching = false, loadingId = null, activating = false, appliedId = null)
    }

    fun clear() {
        cancel()
        state = state.copy(message = null)
    }

    fun actions(
        item: PlayerMediaItem,
        durationMs: Long,
        onSaved: suspend (SubtitleItemKey, List<PlayerExternalSubtitle>, PlayerExternalSubtitle) -> Boolean,
    ) = OnlineSubtitleActions(
        onQuery = { text ->
            if (!state.activating && text != state.query && text.length <= MAX_SUBTITLE_QUERY) {
                cancel()
                candidates = emptyMap()
                state = OnlineSubtitleState(text)
            }
        },
        onFilter = { filter -> if (!state.busy) state = state.copy(filter = filter) },
        onSearch = { search(item, durationMs) },
        onLoad = { id -> load(id, onSaved) },
        onCancel = { if (!state.activating) cancel() },
        onApplied = { state = state.copy(appliedId = null, message = null) },
    )

    private fun search(
        item: PlayerMediaItem,
        durationMs: Long,
    ) {
        if (state.busy || item.subtitleItemKey() != owner) return
        val query = state.query.trim()
        if (!query.validSubtitleQuery()) {
            state = state.copy(message = "请输入片名或剧名，请勿填写链接或文件路径。")
            return
        }
        candidates = emptyMap()
        state = OnlineSubtitleState(query, searching = true)
        job =
            scope.launch {
                try {
                    val found = client.search(query)
                    coroutineContext.ensureActive()
                    candidates = found.associateBy { it.result.id }
                    state =
                        state.copy(
                            searching = false,
                            results = rankOnlineSubtitles(found.map { it.result }, item, durationMs),
                            message = "未找到可用字幕，试试原片名或去掉年份。".takeIf { found.isEmpty() },
                        )
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    state = state.copy(searching = false, message = "迅雷字幕暂时不可用，请重试或导入本地字幕。")
                }
            }
    }

    private fun load(
        id: String,
        onSaved: suspend (SubtitleItemKey, List<PlayerExternalSubtitle>, PlayerExternalSubtitle) -> Boolean,
    ) {
        if (state.busy) return
        val candidate = candidates[id] ?: return
        state = state.copy(loadingId = id, message = null, appliedId = null)
        job =
            scope.launch {
                var failure = "字幕下载或解析失败，请重试或选择其他版本。"
                try {
                    val document = client.download(candidate)
                    failure = "无法保存字幕，请检查本机存储或清除已导入字幕。"
                    val (selected, saved) =
                        withContext(Dispatchers.IO) {
                            val context = coroutineContext
                            val language =
                                candidate.result.filters.let { filters ->
                                    if (OnlineSubtitleFilter.Bilingual in filters) {
                                        OnlineSubtitleFilter.Bilingual
                                    } else {
                                        filters.firstOrNull() ?: OnlineSubtitleFilter.All
                                    }
                                }
                            val selected =
                                store.save(owner, document.text, document.format, online = language) {
                                    context.ensureActive()
                                }
                            selected to store.load(owner)
                        }
                    coroutineContext.ensureActive()
                    failure = "字幕已保存，未能自动启用。请在「选轨」中选择对应字幕。"
                    state = state.copy(activating = true)
                    val applied = onSaved(owner, saved, selected)
                    coroutineContext.ensureActive()
                    state =
                        state.copy(
                            loadingId = null,
                            activating = false,
                            appliedId = id.takeIf { applied },
                            message = if (applied) "已启用 ${selected.language}" else failure,
                        )
                    if (applied) PlayerNotices.show("已启用 ${selected.language}")
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    val detail = error.message?.takeIf { it.startsWith("本片已保存") || it.startsWith("本地字幕已达到") }
                    state = state.copy(loadingId = null, activating = false, message = detail ?: failure)
                }
            }
    }
}
