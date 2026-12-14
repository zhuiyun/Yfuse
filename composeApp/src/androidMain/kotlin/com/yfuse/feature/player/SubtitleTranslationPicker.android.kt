package com.yfuse.feature.player

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.yfuse.core.designsystem.ConfirmDialog
import com.yfuse.core.subtitletranslation.SubtitleTranslationSettings
import com.yfuse.core.subtitletranslation.createSubtitleTranslationSettingsStore
import com.yfuse.core.subtitletranslation.translationEndpoint
import com.yfuse.core2.android.AndroidExternalSubtitleLoader
import com.yfuse.core2.android.core2CustomHeaders
import com.yfuse.core2.android.core2MediaHeaders
import com.yfuse.core2.android.externalSubtitleHeaders
import com.yfuse.core2.android.externalSubtitleSources
import com.yfuse.core2.android.externalSubtitleTrackId
import com.yfuse.core2.api.YExternalSubtitleSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class TranslationBinding(
    val panel: TranslationPanelState,
    val actions: TranslationPanelActions,
    val layer: TranslationLayer?,
    val reset: () -> Unit,
)

private class ExportRequest(
    val task: PlaybackTranslation,
    val frame: TranslationFrame,
    val type: SubtitleExport,
    val reverse: Boolean,
)

@Composable
internal fun rememberSubtitleTranslationPicker(
    item: PlayerMediaItem?,
    store: ImportedSubtitleStore,
    positionMs: () -> Long,
    selectedId: String?,
    online: OnlineSubtitleController?,
    onImported: (SubtitleItemKey, List<PlayerExternalSubtitle>) -> Unit,
): TranslationBinding? {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val owner = item?.subtitleItemKey()
    val latestPosition by rememberUpdatedState(positionMs)
    val imported by rememberUpdatedState(onImported)
    val graph =
        remember {
            org.koin.core.context.GlobalContext
                .get()
        }
    val namespace by graph.get<com.yfuse.core.personal.PersonalLibraryRepository>().namespace.collectAsState()
    val prefs =
        remember(namespace) {
            com.yfuse.core.personal
                .PersonalScopedSettings(graph.get()) { namespace }
        }
    val termsKey = "glossary.${item?.serverId}.${item?.seriesId ?: item?.id}"
    var terms by remember(namespace, termsKey) { mutableStateOf(prefs.getString(termsKey, "")) }
    var limit by remember(namespace) { mutableStateOf(prefs.getString("translation.limit", "")) }
    val task =
        remember(owner, namespace) {
            owner?.let {
                PlaybackTranslation(
                    it,
                    store,
                    scope,
                    { latestPosition() },
                ) { key, saved -> imported(key, saved) }
            }
        }
    val current by rememberUpdatedState(task)
    var pendingFile by remember { mutableStateOf<PlaybackTranslation?>(null) }
    var pendingExport by remember { mutableStateOf<ExportRequest?>(null) }
    var approval by remember(task) { mutableStateOf<Pair<TranslationSource, SubtitleTranslationSettings>?>(null) }
    DisposableEffect(task) {
        onDispose {
            task?.close()
            pendingFile = null
            pendingExport = null
        }
    }

    fun request(
        source: TranslationSource,
        resume: Boolean = false,
    ) {
        if (task == null || current !== task) return
        val settings =
            runCatching {
                createSubtitleTranslationSettingsStore().load().copy(
                    glossary = terms.trim(),
                    ownerScope = namespace,
                    characterLimit = limit.toIntOrNull() ?: 0,
                )
            }.getOrNull()
        if (settings == null ||
            settings.model.isBlank() ||
            runCatching { translationEndpoint(settings.endpoint, settings.apiKey) }.isFailure ||
            settings.targetLanguage.isBlank()
        ) {
            task.notice("请先在「高级播放设置 → 字幕翻译」中配置接口、模型和目标语言。")
            return
        }
        if (resume && task.canResume(settings)) task.resume() else approval = source to settings
    }
    val loader = remember(context) { AndroidExternalSubtitleLoader(context) }
    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            val recipient = pendingFile
            pendingFile = null
            if (uri != null && recipient != null && recipient === current) {
                request(
                    TranslationSource("本地字幕文件") {
                        loader.readDocument(YExternalSubtitleSource(uri.toString()), emptyMap())
                    },
                )
            }
        }
    val export =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/x-subrip")) { uri ->
            val pending = pendingExport
            pendingExport = null
            if (pending != null && current === pending.task) {
                val recipient = pending.task
                if (uri == null) {
                    recipient.exporting(false)
                } else {
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) {
                                val text = pending.frame.srt(pending.type, pending.reverse)
                                checkNotNull(
                                    context.contentResolver.openOutputStream(uri, "wt"),
                                ).use { it.write(text.encodeToByteArray()) }
                            }
                            recipient.notice("已导出${pending.type.label} SRT。")
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            recipient.notice("导出失败，请检查目标位置和可用空间。")
                        } finally {
                            recipient.exporting(false)
                        }
                    }
                }
            }
        }
    if (task == null || item == null) return null
    val sources = remember(item) { item.externalSubtitleSources() }
    val options =
        remember(sources, selectedId) {
            sources
                .mapIndexedNotNull { index, source ->
                    val codec = source.format?.name ?: externalSubtitleFormatHint(source.uri)
                    if (codec?.lowercase() in listOf("pgs", "sup", "idx", "vobsub")) return@mapIndexedNotNull null
                    val label = listOfNotNull(source.language ?: "外挂字幕", codec?.uppercase()).joinToString(" · ")
                    TranslationOption(index, "${index + 1}  $label", selectedId == externalSubtitleTrackId(index))
                }.sortedByDescending { it.selected }
        }
    val state = task.panel
    approval?.let { (source, settings) ->
        val range = if (state.mode == TranslationMode.Whole) "翻译整片" else "优先翻译当前及未来 5 分钟，随播放继续"
        val endpoint = translationEndpoint(settings.endpoint, settings.apiKey)
        val host = "${endpoint.scheme}://${endpoint.host}:${endpoint.port}"
        val extra = if (settings.glossary.isBlank()) "" else "本片译名表也会发送（${settings.glossary}）。"
        val budget = if (settings.characterLimit > 0) "本次上限 ${settings.characterLimit} 字。" else "本次输入字数不限。"
        ConfirmDialog(
            title = "开始 AI 字幕翻译？",
            message =
                "${source.label} · $range。将字幕文字发送至 $host，使用 ${settings.model} 翻译为${settings.targetLanguage}。" +
                    "$extra$budget 可能产生服务费用。命中缓存的片段会直接复用，原文件不变。",
            confirmLabel = "开始翻译",
            onDismiss = { approval = null },
            onConfirm = {
                approval = null
                if (current === task) task.start(source, settings)
            },
        )
    }
    val actions =
        TranslationPanelActions(
            onGlossary = { text ->
                if (state.running) task.pause()
                terms = text.take(500)
                prefs.putString(termsKey, terms)
            },
            onLimit = { text ->
                if (state.running) task.pause()
                limit = text.filter(Char::isDigit).take(7)
                prefs.putString("translation.limit", limit)
            },
            onSource = { index ->
                val option = options.firstOrNull { it.index == index }
                if (option != null) {
                    val source = sources[index]
                    request(
                        TranslationSource(option.label) {
                            val headers =
                                externalSubtitleHeaders(
                                    item.url,
                                    item.core2MediaHeaders(item.url),
                                    item.core2CustomHeaders(item.url).keys,
                                    source.uri,
                                )
                            loader.readDocument(source, headers)
                        },
                    )
                }
            },
            onOnline = { id ->
                val source = online?.translationSource(id)
                if (source == null) task.notice("搜索结果已更新，请重新选择。") else request(source)
            },
            onFile = {
                pendingFile = task
                try {
                    picker.launch(arrayOf("*/*"))
                } catch (_: Exception) {
                    pendingFile = null
                    task.notice("此设备没有可用的文件选择器。")
                }
            },
            onDisplay = task::display,
            onReverse = task::reverse,
            onMode = task::mode,
            onPause = task::pause,
            onResume = { task.source?.let { request(it, resume = true) } },
            onHide = task::hide,
            onClear = task::clearCache,
            onExport = { type ->
                val frame = task.frame
                if (frame != null && !state.exporting && (type == SubtitleExport.Source || frame.complete)) {
                    pendingExport = ExportRequest(task, frame, type, state.reverse)
                    task.exporting(true)
                    try {
                        val title =
                            item
                                .subtitleQuery()
                                .filterNot { it in ":*\"<>|" }
                                .take(80)
                                .ifBlank { "字幕" }
                        export.launch("$title.${type.suffix}.srt")
                    } catch (_: Exception) {
                        pendingExport = null
                        task.exporting(false)
                        task.notice("此设备不支持选择导出位置。")
                    }
                }
            },
        )
    val frame = task.frame
    val layer =
        remember(frame, state.visible, state.display, state.reverse) {
            if (state.visible) frame?.layer(state.display, state.reverse) else null
        }
    return TranslationBinding(state.copy(sources = options, glossary = terms, limit = limit), actions, layer) {
        approval = null
        pendingFile = null
        pendingExport = null
        task.reset()
    }
}
