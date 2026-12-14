package com.yfuse.feature.player

import com.yfuse.core2.subtitle.YSubtitleFormat
import com.yfuse.core2.subtitle.YSubtitleTimeBase
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class XunleiSubtitleClientTest {
    private val cdn = "https://subtitle.v.geilijiasu.com"
    private val entry =
        """{"url":"$cdn/AB/01.srt","ext":"srt","languages":["简体","英语"],"name":"x.srt","duration":580000}"""
    private val response = """{"code":0,"data":[$entry]}"""
    private val sample = "1\n00:00:05,000 --> 00:00:10,000\n中文字幕\n"

    private fun client(body: (Request) -> String): XunleiSubtitleClient =
        XunleiSubtitleClient(
            OkHttpClient
                .Builder()
                .addInterceptor { chain ->
                    val request = chain.request()
                    Response
                        .Builder()
                        .request(request)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(body(request).toResponseBody())
                        .build()
                }.build(),
        )

    @Test
    fun searchAndDownloadUseAnonymousRequestsAndTheRealParser() =
        runBlocking {
            val requests = mutableListOf<Request>()
            val api =
                client { request ->
                    requests += request
                    if (requests.size == 1) response else sample
                }
            val found = api.search("电影 + 测试 & 2024").single()
            assertEquals(setOf(OnlineSubtitleFilter.Simplified, OnlineSubtitleFilter.Bilingual), found.result.filters)
            assertEquals(580000L, found.result.durationMs)
            val parsed = api.download(found)
            assertEquals("api-shoulei-ssl.xunlei.com", requests.first().url.host)
            assertEquals(setOf("name"), requests.first().url.queryParameterNames)
            assertEquals("电影 + 测试 & 2024", requests.first().url.queryParameter("name"))
            assertEquals("$cdn/AB/01.srt", requests.last().url.toString())
            requests.forEach {
                assertNull(it.header("Authorization"))
                assertNull(it.header("X-Emby-Token"))
                assertNull(it.header("Cookie"))
            }
            assertEquals(YSubtitleFormat.Srt, parsed.format)
            assertEquals(YSubtitleTimeBase.Presentation, parsed.cues.single().timeBase)
            assertEquals(5_000_000L, parsed.cues.single().startUs)
            assertTrue(parsed.text.contains("中文字幕"))
        }

    @Test
    fun untrustedHostsCredentialsArchivesAndBadResultsNeverBecomeCandidates() {
        val bad =
            listOf(
                "http://subtitle.v.geilijiasu.com",
                "https://user@subtitle.v.geilijiasu.com",
                "$cdn.other.invalid",
                "https://127.0.0.1",
                "$cdn:444",
                "file:///tmp",
            ).map { entry.replace(cdn, it) } + listOf(entry.replace(".srt", ".zip"), "null", "{}")
        assertTrue(parseXunleiResults("""{"code":0,"data":[${bad.joinToString()}]}""").isEmpty())
        assertEquals(1, parseXunleiResults("""{"code":0,"data":[$entry,$entry]}""").size)
        assertFails { parseXunleiResults("""{"code":1,"data":[]}""") }
        assertFails { parseXunleiResults("not json") }
    }

    @Test
    fun rejectsOversizeOrNonSubtitleContentAndPrivateQueries() =
        runBlocking {
            val candidate = parseXunleiResults(response).single()
            var called = false
            val api =
                client {
                    called = true
                    "<html>login</html>"
                }
            assertFails { api.search("http://nas/file.mkv?token=secret") }
            assertFalse(called)
            assertFails { api.download(candidate) }
            assertFails { client { "a".repeat(8 * 1024 * 1024 + 1) }.download(candidate) }
            Unit
        }

    @Test
    fun editingCancelsStaleResultsAndActivationWaitsForPlayback() =
        runBlocking {
            val root = Files.createTempDirectory("online-subtitle-flow").toFile()
            try {
                val api = client { if (it.url.host == "api-shoulei-ssl.xunlei.com") response else sample }
                val item = PlayerMediaItem(id = "episode", title = "电影", url = "file:/x", transcodeUrl = "")
                val store = ImportedSubtitleStore(root)
                val controller = OnlineSubtitleController(this, api, store, item)
                var activated = false
                val actions =
                    controller.actions(item, 580000L) { owner, list, selected ->
                        assertEquals(item.subtitleItemKey(), owner)
                        assertEquals(listOf(selected), list)
                        activated
                    }

                suspend fun idle() {
                    withTimeout(5_000L) {
                        while (controller.state.busy) delay(10L)
                    }
                }

                actions.onSearch()
                actions.onQuery("另一个片名")
                assertFalse(controller.state.busy)
                assertTrue(controller.state.results.isEmpty())
                actions.onSearch()
                idle()
                val id =
                    controller.state.results
                        .single()
                        .id
                actions.onLoad(id)
                idle()
                assertNull(controller.state.appliedId)
                assertTrue(
                    controller.state.message
                        .orEmpty()
                        .contains("选轨"),
                )
                activated = true
                actions.onLoad(id)
                idle()
                assertEquals(id, controller.state.appliedId)
                assertEquals(1, store.load(item.subtitleItemKey()).size)
                actions.onApplied()
                assertNull(controller.state.message)
            } finally {
                root.deleteRecursively()
            }
        }

    @Test
    fun savedOnlineVersionsHaveStableDistinctLabelsAndReuseTheSameContent() {
        val root = Files.createTempDirectory("online-subtitles").toFile()
        try {
            val owner = SubtitleItemKey("a", "movie", "1")
            val store = ImportedSubtitleStore(root)

            fun save(text: String) =
                store.save(owner, text, YSubtitleFormat.Srt, online = OnlineSubtitleFilter.Simplified)
            val first = save(sample)
            val second = save(sample.replace("字幕", "测试"))
            assertEquals(first, save(sample))
            assertTrue(first.language != second.language)
            assertEquals(setOf(first, second), ImportedSubtitleStore(root).load(owner).toSet())
            assertTrue(store.load(owner.copy(versionId = "2")).isEmpty())
            store.clear(owner)
            assertTrue(store.load(owner).isEmpty())
        } finally {
            root.deleteRecursively()
        }
    }
}
