package com.yfuse.feature.player

import com.yfuse.core.subtitletranslation.SubtitleTranslationSettings
import com.yfuse.core2.android.AndroidSubtitleDocument
import com.yfuse.core2.subtitle.YSubtitleCue
import com.yfuse.core2.subtitle.YSubtitleFormat
import com.yfuse.core2.subtitle.YSubtitlePayload
import com.yfuse.core2.subtitle.YTextSubtitleParser
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SubtitleTranslationWorkTest {
    private val settings = SubtitleTranslationSettings("https://example.invalid/v1", "local", "test-secret")
    private val owner = SubtitleItemKey("server", "movie", "edition")
    private val cues =
        List(55) { i ->
            val start = i * 10_000_000L
            YSubtitleCue("$i", start, start + 2_000_000L, YSubtitlePayload.Text("Line $i"))
        }

    private fun withStore(block: suspend (ImportedSubtitleStore) -> Unit) {
        val temp = Files.createTempDirectory("ai-caption-test").toFile()
        try {
            runBlocking { withTimeout(12_000L) { block(ImportedSubtitleStore(temp)) } }
        } finally {
            temp.deleteRecursively()
        }
    }

    @Test
    fun followsCurrentTimeHonoursLookaheadAndSkipsCachedLines() =
        withStore { store ->
            val job =
                SubtitleTranslationWork(cues, settings, store.translationCache(owner)) { _, _, _ -> error("unused") }
            val done = MutableList<String?>(cues.size) { null }
            assertEquals(20..27, job.nextBatch(201_000_000L, TranslationMode.Following, done))
            for (i in 20..27) done[i] = "译文"
            assertEquals(28..50, job.nextBatch(201_000_000L, TranslationMode.Following, done))
            for (i in 28..50) done[i] = "译文"
            assertNull(job.nextBatch(201_000_000L, TranslationMode.Following, done))
            assertEquals(51..54, job.nextBatch(201_000_000L, TranslationMode.Whole, done))
            assertEquals(0..7, job.nextBatch(0, TranslationMode.Following, done))
            assertEquals(53..54, job.nextBatch(530_000_000L, TranslationMode.Following, done))
        }

    @Test
    fun firstBatchIsVisibleBeforeLaterFailureAndRestartOnlySendsGaps() =
        withStore { store ->
            val cache = store.translationCache(owner)
            val frames = mutableListOf<TranslationFrame>()
            val calls = mutableListOf<Int>()
            val first =
                SubtitleTranslationWork(cues, settings, cache) { batch, start, _ ->
                    calls.add(start)
                    if (calls.size == 2) error("offline")
                    batch.map { "译 $it" }
                }
            assertFailsWith<IllegalStateException> {
                first.run(TranslationMode.Whole, { 200000L }, frames::add, {})
            }
            assertEquals(listOf(20, 28), calls)
            val partial = frames.last()
            assertEquals(8, partial.completed)
            assertEquals("译 Line 20", partial.translations[20])
            assertEquals(8, partial.layer(TranslationDisplay.Bilingual, false).secondary.size)
            assertEquals(cues[0], partial.layer(TranslationDisplay.Translated, false).primary[0])
            assertEquals(
                cues[20].startUs,
                partial
                    .layer(TranslationDisplay.Bilingual, true)
                    .primary
                    .first()
                    .startUs,
            )
            assertFailsWith<IllegalArgumentException> { partial.srt(SubtitleExport.Translation) }
            val sent = mutableListOf<Int>()
            val next =
                SubtitleTranslationWork(cues, settings, cache) { batch, start, _ ->
                    sent.addAll(batch.indices.map { it + start })
                    batch.map { "译 $it" }
                }
            val result = next.run(TranslationMode.Whole, { 200000L }, {}, {})
            assertEquals((cues.indices - (20..27).toSet()).sorted(), sent.sorted())
            assertTrue(result.complete)
            val reopened = SubtitleTranslationWork(cues, settings, cache) { _, _, _ -> error("duplicate request") }
            assertTrue(reopened.run(TranslationMode.Following, { 0L }, {}, {}).complete)
        }

    @Test
    fun scrubbingCancelsObsoleteRequestAndStartsNearNewPlayhead() =
        withStore { store ->
            kotlinx.coroutines.coroutineScope {
                val started = CompletableDeferred<Unit>()
                val cancelled = CompletableDeferred<Unit>()
                var position = 0L
                val calls = mutableListOf<Int>()
                val work =
                    SubtitleTranslationWork(cues, settings, store.translationCache(owner)) { batch, offset, _ ->
                        calls.add(offset)
                        if (offset == 0) {
                            started.complete(Unit)
                            try {
                                awaitCancellation()
                            } finally {
                                cancelled.complete(Unit)
                            }
                        }
                        batch.map { "翻译" }
                    }
                val waiting = CompletableDeferred<Unit>()
                val running =
                    async {
                        work.run(TranslationMode.Following, { position }, {}, { if (it) waiting.complete(Unit) })
                    }
                started.await()
                position = 530_000L
                cancelled.await()
                waiting.await()
                running.cancel()
                running.join()
                assertEquals(listOf(0, 53), calls)
                val lines = store.translationCache(owner).load(translationCacheKey(cues, settings), cues.size)
                assertNull(lines[0])
                assertEquals("翻译", lines[53])
            }
        }

    @Test
    fun cacheSeparatesVersionLanguageModelEndpointAndSourceAndIgnoresSecretRotation() =
        withStore { store ->
            val cache = store.translationCache(owner)
            val key = translationCacheKey(cues, settings)
            assertFalse(key.contains("test-secret"))
            assertEquals(key, translationCacheKey(cues, settings.copy(apiKey = "other")))
            assertNotEquals(key, translationCacheKey(cues, settings.copy(model = "new")))
            assertNotEquals(key, translationCacheKey(cues, settings.copy(targetLanguage = "英文")))
            assertNotEquals(key, translationCacheKey(cues, settings.copy(endpoint = "https://other.invalid")))
            assertNotEquals(key, translationCacheKey(cues.dropLast(1), settings))
            val lines = List(cues.size) { "译 $it" }
            cache.save(key, lines)
            assertEquals(lines, cache.load(key, cues.size).filterNotNull())
            assertTrue(store.translationCache(owner.copy(versionId = "cut")).load(key, cues.size).all { it == null })
            assertTrue(store.translationCache(owner.copy(serverId = "another")).load(key, cues.size).all { it == null })
            assertTrue(cache.load(key, 2).all { it == null })
            store.clear(owner)
            assertTrue(cache.load(key, cues.size).all { it == null })
        }

    @Test
    fun clearingProgressKeepsOriginalAndCompletedSubtitles() =
        withStore { store ->
            val original = store.save(owner, "source", YSubtitleFormat.Srt)
            val result = store.save(owner, "result", YSubtitleFormat.Srt, translated = true)
            val cache = store.translationCache(owner)
            val key = translationCacheKey(cues, settings)
            cache.save(key, List(cues.size) { "translated" })
            cache.clear()
            assertTrue(cache.load(key, cues.size).all { it == null })
            assertEquals(setOf(original, result), store.load(owner).toSet())
        }

    @Test
    fun aLongLineNeverBreaksTheBatchSizeBudget() =
        withStore { store ->
            val long = cues.take(4).map { it.copy(payload = YSubtitlePayload.Text("a".repeat(6001))) }
            val work =
                SubtitleTranslationWork(long, settings, store.translationCache(owner)) { _, _, _ -> error("unused") }
            assertEquals(0..0, work.nextBatch(0L, TranslationMode.Whole, List(long.size) { null }))
        }

    @Test
    fun exportPreservesTimingAndBilingualOrderWithoutAcceptingInsertedTimecodes() {
        val frame = TranslationFrame(cues.take(2), listOf("第一行", "第二行\n\n00:00:00,000 --> 00:00:08,000"))
        for (type in SubtitleExport.entries) {
            val parsed = YTextSubtitleParser.parse(frame.srt(type), YSubtitleFormat.Srt)
            assertEquals(cues.take(2).map { it.startUs to it.endUs }, parsed.cues.map { it.startUs to it.endUs })
        }
        assertTrue(frame.srt(SubtitleExport.Bilingual).contains("Line 0\n第一行"))
        assertTrue(frame.srt(SubtitleExport.Bilingual, true).contains("第一行\nLine 0"))
        assertFalse(frame.srt(SubtitleExport.Translation).contains("Line 0"))
        assertFalse(frame.srt(SubtitleExport.Source).contains("第一行"))
    }

    @Test
    fun confirmedFlowSavesSrtAndReusesCacheWithoutSendingMediaOrFileAddress() =
        withStore { store ->
            MockWebServer().use { server ->
                server.enqueue(
                    MockResponse().setBody(
                        """{"choices":[{"message":{"content":"[{\"id\":0,\"text\":\"你好\"}]"}}]}""",
                    ),
                )
                val config = settings.copy(endpoint = server.url("/v1").toString(), apiKey = "")
                val source =
                    TranslationSource("private-name.srt") {
                        AndroidSubtitleDocument("private-file", YSubtitleFormat.Srt, cues.take(1))
                    }
                kotlinx.coroutines.coroutineScope {
                    var saved = emptyList<PlayerExternalSubtitle>()
                    val controller =
                        PlaybackTranslation(owner, store, this, { 0L }) { _, subtitles -> saved = subtitles }
                    controller.start(source, config)
                    while (saved.isEmpty()) delay(10L)
                    assertEquals("翻译字幕", saved.single().language)
                    assertTrue(controller.panel.complete && controller.panel.visible)
                    assertEquals("你好", controller.frame?.translations?.single())
                    val body = server.takeRequest().body.readUtf8()
                    assertTrue(body.contains("Line 0"))
                    assertFalse(body.contains("private-"))
                    assertFalse(body.contains("test-secret"))
                    assertTrue(controller.canResume(config))
                    assertFalse(controller.canResume(config.copy(model = "changed")))
                    assertFalse(controller.canResume(config.copy(apiKey = "changed")))
                    controller.mode(TranslationMode.Whole)
                    assertFalse(controller.canResume(config))
                    controller.hide()
                    assertFalse(controller.panel.visible)
                    controller.display(TranslationDisplay.Original)
                    assertTrue(controller.panel.visible)
                    saved = emptyList()
                    controller.start(source, config)
                    while (saved.isEmpty()) delay(10L)
                    controller.close()
                    assertEquals(1, server.requestCount)
                }
            }
        }
}
