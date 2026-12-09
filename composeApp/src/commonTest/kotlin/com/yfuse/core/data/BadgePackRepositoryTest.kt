package com.yfuse.core.data

import com.russhwolf.settings.MapSettings
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BadgePackRepositoryTest {
    private val sampleJson =
        """
        {
          "groups": [
            {"id": "resolution", "name": "Resolution"},
            {"id": "audio-tech", "name": "Audio Tech"}
          ],
          "filters": [
            {
              "id": "r-4k",
              "groupId": "resolution",
              "name": "4K Ultra HD",
              "pattern": "(?i)\\b4k\\b",
              "imageURL": "https://media-badges.app.workbuddy.host/images/ext/4Kx-1.svg?sharecode=HM4GU4HHWC"
            }
          ]
        }
        """.trimIndent()

    @Test
    fun `imports from URL preserving sharecode query and isolates payload in cacheSettings`() =
        runTest {
            var requestedUrl: String? = null
            val client =
                HttpClient(MockEngine) {
                    engine {
                        addHandler { request ->
                            requestedUrl = request.url.toString()
                            respond(
                                content = sampleJson,
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, "application/json"),
                            )
                        }
                    }
                }
            val prefs = MapSettings()
            val cache = MapSettings()
            val repo =
                BadgePackRepository(
                    httpClient = client,
                    preferences = prefs,
                    cacheSettings = lazyOf(cache),
                    nowEpochMs = { 1_700_000_000_000L },
                )

            val url = "https://media-badges.app.workbuddy.host/xinyue4capyplayer.json?sharecode=HM4GU4HHWC"
            val draft = repo.previewFromUrl(url).getOrThrow()
            assertEquals(url, requestedUrl)
            assertTrue(repo.packs.value.isEmpty())
            assertTrue(cache.keys.isEmpty())
            assertNull(repo.activePackId.value)

            val summary = repo.saveDraft(draft, draft.pack.name, activate = true).getOrThrow()
            assertEquals("xinyue4capyplayer", summary.name)
            assertEquals(2, summary.groupCount)
            assertEquals(1, summary.filterCount)
            assertEquals(summary.id, repo.activePackId.value)
            assertNotNull(repo.activePack.value)

            // Large JSON payload lives only in cache, not in default preferences
            assertTrue(cache.keys.any { it.startsWith("badge.pack.doc.v1.") })
            assertTrue(prefs.keys.none { it.startsWith("badge.pack.doc.v1.") })

            // Group toggle persists and updates activePack
            repo.setGroupEnabled(summary.id, "audio-tech", enabled = false)
            assertEquals(setOf("audio-tech"), repo.activePack.value?.disabledGroupIds)

            // Switching to built-in clears activePack
            repo.selectPack(null)
            assertNull(repo.activePackId.value)
            assertNull(repo.activePack.value)

            // Re-selecting restores activePack
            repo.selectPack(summary.id)
            assertEquals(summary.id, repo.activePackId.value)
            assertNotNull(repo.activePack.value)

            // Deleting clears cache and resets activePack
            repo.deletePack(summary.id)
            assertTrue(repo.packs.value.isEmpty())
            assertNull(repo.activePackId.value)
            assertTrue(cache.keys.none { it.startsWith("badge.pack.doc.v1.") })
            client.close()
        }

    @Test
    fun `imports from pasted JSON and rejects invalid URL`() =
        runTest {
            val client = HttpClient(MockEngine) { engine { addHandler { error("should not be called") } } }
            val repo =
                BadgePackRepository(
                    httpClient = client,
                    preferences = MapSettings(),
                    cacheSettings = lazyOf(MapSettings()),
                    nowEpochMs = { 42L },
                )

            assertTrue(repo.importFromUrl("ftp://invalid.example/pack.json").isFailure)
            val current = repo.importFromJson(sampleJson, name = "当前方案").getOrThrow()
            val draft = repo.previewFromJson(sampleJson, name = "本地测试包").getOrThrow()
            val pasted = repo.saveDraft(draft, draft.pack.name, activate = false)
            assertTrue(pasted.isSuccess)
            assertEquals("本地测试包", pasted.getOrThrow().name)
            assertEquals(2, repo.packs.value.size)
            assertEquals(current.id, repo.activePackId.value)
            client.close()
        }
}
