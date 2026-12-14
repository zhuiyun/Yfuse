package com.yfuse.feature.player

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.yfuse.core.subtitletranslation.SubtitleTranslationSettings
import com.yfuse.core2.android.AndroidSubtitleDocument
import com.yfuse.core2.subtitle.YSubtitleFormat
import com.yfuse.core2.subtitle.YSubtitlePayload
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

internal class TranslationSource(
    val label: String,
    val read: suspend () -> AndroidSubtitleDocument,
)

/** All state belongs to one exact playback version. Never send anything until start is confirmed. */
internal class PlaybackTranslation(
    private val owner: SubtitleItemKey,
    private val store: ImportedSubtitleStore,
    private val scope: CoroutineScope,
    private val positionMs: () -> Long,
    private val onImported: (SubtitleItemKey, List<PlayerExternalSubtitle>) -> Unit,
) {
    var panel by mutableStateOf(TranslationPanelState())
        private set
    var frame by mutableStateOf<TranslationFrame?>(null)
        private set
    private var job: Job? = null
    private var work: SubtitleTranslationWork? = null
    private var active = true
    var source: TranslationSource? = null
        private set
    private var approvedSettings: SubtitleTranslationSettings? = null
    private var approvedMode: TranslationMode? = null

    fun canResume(settings: SubtitleTranslationSettings): Boolean =
        work != null && approvedSettings == settings && approvedMode == panel.mode

    fun notice(message: String) {
        panel = panel.copy(message = message)
    }

    fun exporting(value: Boolean) {
        panel = panel.copy(exporting = value)
    }

    fun display(display: TranslationDisplay) {
        panel = panel.copy(display = display, visible = frame != null)
    }

    fun reverse() {
        panel = panel.copy(reverse = !panel.reverse)
    }

    fun mode(next: TranslationMode) {
        if (panel.mode == next) return
        if (panel.running) pause()
        panel = panel.copy(mode = next, ready = false)
    }

    fun pause() {
        job?.cancel()
        job = null
        panel = panel.copy(running = false, ready = false, message = "翻译已暂停，已译内容会保留。")
    }

    fun hide() {
        if (panel.running) pause()
        panel = panel.copy(visible = false)
    }

    fun close() {
        active = false
        job?.cancel()
    }

    fun reset() {
        job?.cancel()
        job = null
        work = null
        source = null
        approvedSettings = null
        approvedMode = null
        frame = null
        panel = TranslationPanelState(mode = panel.mode, display = panel.display)
    }

    fun clearCache() {
        reset()
        job =
            scope.launch {
                try {
                    withContext(Dispatchers.IO) { store.translationCache(owner).clear() }
                    notice("已清除当前版本的翻译进度，已保存的字幕文件仍可使用。")
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    notice("无法清除翻译进度，请重试。")
                }
            }
    }

    fun start(
        source: TranslationSource,
        settings: SubtitleTranslationSettings,
    ) {
        if (!active) return
        reset()
        this.source = source
        approvedSettings = settings
        approvedMode = panel.mode
        panel = panel.copy(source = source.label, target = settings.targetLanguage, model = settings.model)
        runTranslation {
            val document = source.read()
            SubtitleTranslationWork(document.cues, settings, store.translationCache(owner))
        }
    }

    fun resume() {
        if (!active || panel.running || panel.complete) return
        val previous = work ?: return
        runTranslation { previous }
    }

    private fun runTranslation(prepare: suspend () -> SubtitleTranslationWork) {
        val mode = panel.mode
        panel = panel.copy(running = true, ready = false, message = "正在读取字幕和翻译进度…")
        job =
            scope.launch {
                try {
                    val current = withContext(Dispatchers.IO) { prepare() }
                    work = current
                    val result =
                        current.run(
                            mode = mode,
                            positionMs = positionMs,
                            onFrame = { snapshot ->
                                frame = snapshot
                                panel =
                                    panel.copy(
                                        total = snapshot.originals.size,
                                        sent = current.sent,
                                        remaining =
                                            snapshot.originals.indices.sumOf { index ->
                                                if (snapshot.translations[index] != null) {
                                                    0
                                                } else {
                                                    (snapshot.originals[index].payload as YSubtitlePayload.Text)
                                                        .plainText.length
                                                }
                                            },
                                        completed = snapshot.completed,
                                        visible = true,
                                        message = null,
                                    )
                            },
                            onWaiting = { ready -> panel = panel.copy(ready = ready) },
                        )
                    coroutineContext.ensureActive()
                    panel = panel.copy(running = false, message = "已全部译完，可导出 SRT。")
                    val saved =
                        withContext(Dispatchers.IO) {
                            val context = coroutineContext
                            val text = result.srt(SubtitleExport.Translation)
                            store.save(owner, text, YSubtitleFormat.Srt, translated = true) { context.ensureActive() }
                            store.load(owner)
                        }
                    coroutineContext.ensureActive()
                    onImported(owner, saved)
                    notice("译文已保存到本机，可在「选轨」中使用或导出 SRT。")
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    coroutineContext.ensureActive()
                    val message =
                        when {
                            error is TranslationLimitReached -> "已暂停。下一句会超过本次输入字数额度，可提高额度后重新确认。"
                            error is TranslationReduceBatch -> "服务返回不完整。继续时会缩小批次，可能再次计费。"
                            error is TranslationStorageFailure -> "译文暂存于内存。释放空间后点继续，先重试保存，离开本片会丢失未写入的译文。"
                            error.message == "字幕文本过大" -> "文件过大或单句超过 12000 字，请拆分后再试。"
                            panel.complete -> "已译完，未能添加本地字幕轨道。可直接导出 SRT。"
                            error.message?.startsWith("本地字幕缓存已满") == true -> "本地字幕缓存已满，请先清理。"
                            work == null -> "无法读取文本字幕，请检查来源或选择其他 SRT、ASS、VTT 文件。"
                            else -> "翻译中断，已译内容已保留。请检查接口、模型或余额后继续。"
                        }
                    panel =
                        panel.copy(running = false, ready = false, sent = work?.sent ?: panel.sent, message = message)
                }
            }
    }
}
