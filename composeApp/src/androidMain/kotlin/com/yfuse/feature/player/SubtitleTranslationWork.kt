package com.yfuse.feature.player

import com.yfuse.core.subtitletranslation.OpenAiSubtitleTranslator
import com.yfuse.core.subtitletranslation.SubtitleTranslationSettings
import com.yfuse.core.subtitletranslation.renderSubtitleSrt
import com.yfuse.core.subtitletranslation.translationTexts
import com.yfuse.core2.subtitle.YSubtitleCue
import com.yfuse.core2.subtitle.YSubtitlePayload
import com.yfuse.core2.subtitle.YSubtitleTimeline
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.math.abs

internal const val TRANSLATION_WINDOW_US = 300_000_000L
private const val URGENT_WINDOW_US = 30_000_000L

internal class TranslationLayer(
    val primary: List<YSubtitleCue>,
    val secondary: List<YSubtitleCue>,
)

/** The time axis always comes from the source. Missing lines fall back to the original exactly once. */
internal class TranslationFrame(
    val originals: List<YSubtitleCue>,
    val translations: List<String?>,
) {
    val completed = translations.count { it != null }
    val complete = completed == originals.size
    private val translated =
        translations.mapIndexedNotNull {
                index,
                line,
            ->
            line?.let { originals[index].copy(payload = YSubtitlePayload.Text(it)) }
        }
    private val fallback =
        originals.mapIndexed { index, cue ->
            translations[index]?.let { cue.copy(payload = YSubtitlePayload.Text(it)) } ?: cue
        }

    fun layer(
        display: TranslationDisplay,
        reverse: Boolean,
    ): TranslationLayer =
        when (display) {
            TranslationDisplay.Original -> TranslationLayer(originals, emptyList())
            TranslationDisplay.Translated -> TranslationLayer(fallback, emptyList())
            TranslationDisplay.Bilingual ->
                if (reverse) TranslationLayer(translated, originals) else TranslationLayer(originals, translated)
        }

    fun srt(
        type: SubtitleExport,
        reverse: Boolean = false,
    ): String {
        val lines =
            originals.mapIndexed { index, cue ->
                val original = (cue.payload as YSubtitlePayload.Text).plainText
                when (type) {
                    SubtitleExport.Source -> original
                    SubtitleExport.Translation -> requireNotNull(translations[index])
                    SubtitleExport.Bilingual -> {
                        val translated = requireNotNull(translations[index])
                        if (reverse) "$translated\n$original" else "$original\n$translated"
                    }
                }
            }
        return renderSubtitleSrt(originals, lines)
    }
}

internal class SubtitleTranslationWork(
    cues: List<YSubtitleCue>,
    private val settings: SubtitleTranslationSettings,
    private val cache: SubtitleTranslationCache,
    private val translate: suspend (List<String>, Int, SubtitleTranslationSettings) -> List<String> =
        OpenAiSubtitleTranslator()::translateBatch,
) {
    private val original = YSubtitleTimeline(cues).cues
    private val texts = translationTexts(original)
    private val key = translationCacheKey(original, settings)

    @Volatile private var pending: List<String?>? = null
    private var maxLines = 40
    var sent = 0
        private set

    private suspend fun flush() {
        val snapshot = pending ?: return
        try {
            cache.save(key, snapshot)
            pending = null
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (failed: Exception) {
            throw TranslationStorageFailure()
        }
    }

    /** Compute the next contiguous gap afresh after every reply or seek. Never resend a covered cue. */
    internal fun nextBatch(
        positionUs: Long,
        mode: TranslationMode,
        lines: List<String?>,
    ): IntRange? {
        val limit = if (mode == TranslationMode.Following) positionUs + TRANSLATION_WINDOW_US else Long.MAX_VALUE
        val forward =
            original.indices.firstOrNull { i ->
                lines[i] == null && original[i].endUs > positionUs && original[i].startUs <= limit
            }
        val start = forward ?: if (mode == TranslationMode.Whole) lines.indexOfFirst { it == null } else -1
        if (start < 0) return null
        val urgent = forward != null && original[start].startUs <= positionUs + URGENT_WINDOW_US
        val batchSize = minOf(maxLines, if (urgent) 8 else 40)
        var end = start
        var chars = 0
        while (end < original.size &&
            end - start < batchSize &&
            lines[end] == null &&
            original[end].startUs <= limit &&
            chars + texts[end].length <= (if (end == start) 12_000 else 5_000)
        ) {
            chars += texts[end].length
            end++
        }
        check(end > start) { "单条字幕过长，请拆分后重试" }
        return start until end
    }

    /** Read the playhead on the main dispatcher. HTTP and disk work never hold up the video. */
    suspend fun run(
        mode: TranslationMode,
        positionMs: () -> Long,
        onFrame: (TranslationFrame) -> Unit,
        onWaiting: (Boolean) -> Unit,
    ): TranslationFrame {
        val lines =
            withContext(Dispatchers.IO) {
                flush()
                cache.load(key, original.size).toMutableList()
            }
        var frame = withContext(Dispatchers.Default) { TranslationFrame(original, lines.toList()) }
        onFrame(frame)
        var waiting = false
        while (!frame.complete) {
            currentCoroutineContext().ensureActive()
            val position = positionMs().coerceAtLeast(0) * 1_000L
            val batch = nextBatch(position, mode, lines)
            // Once buffered, refill in groups instead of sending one paid request for each new line.
            val buffered =
                waiting &&
                    batch != null &&
                    mode == TranslationMode.Following &&
                    original[batch.first].startUs > position + 180_000_000L
            if (batch == null || buffered) {
                if (!waiting) onWaiting(true)
                waiting = true
                delay(450L)
                continue
            }
            if (waiting) onWaiting(false)
            waiting = false
            val chars = batch.sumOf { texts[it].length } + settings.glossary.length
            if (settings.characterLimit > 0 && sent + chars > settings.characterLimit) {
                if (batch.count() > 1) {
                    maxLines = maxOf(1, batch.count() / 2)
                    continue
                }
                throw TranslationLimitReached()
            }
            sent += chars
            val answer =
                try {
                    coroutineScope {
                        val request =
                            async(Dispatchers.IO) {
                                translate(texts.subList(batch.first, batch.last + 1), batch.first, settings)
                            }
                        var previousPosition = position
                        while (!request.isCompleted) {
                            delay(200L)
                            val now = positionMs().coerceAtLeast(0) * 1_000L
                            if (!request.isCompleted &&
                                abs(now - previousPosition) > 8_000_000L &&
                                (nextBatch(now, mode, lines)?.first ?: -1) !in batch
                            ) {
                                request.cancelAndJoin()
                                return@coroutineScope null
                            }
                            previousPosition = now
                        }
                        request.await()
                    } ?: continue
                } catch (failed: com.yfuse.core.subtitletranslation.IncompleteTranslation) {
                    maxLines = maxOf(1, batch.count() / 2)
                    if (batch.count() == 1) throw failed
                    throw TranslationReduceBatch()
                }
            require(answer.size == batch.count() && answer.all { it.isNotBlank() && it.length <= 24_000 })
            answer.forEachIndexed { index, text -> lines[batch.first + index] = text }
            frame =
                withContext(Dispatchers.IO) {
                    require(lines.sumOf { it?.length?.toLong() ?: 0L } <= 2_000_000L)
                    val snapshot = TranslationFrame(original, lines.toList())
                    pending = snapshot.translations
                    flush()
                    snapshot
                }
            onFrame(frame)
        }
        return frame
    }
}

internal class TranslationStorageFailure : IllegalStateException()

internal class TranslationLimitReached : IllegalStateException()

internal class TranslationReduceBatch : IllegalStateException()
