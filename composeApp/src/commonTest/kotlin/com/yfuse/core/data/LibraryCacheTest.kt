package com.yfuse.core.data

import com.russhwolf.settings.MapSettings
import com.yfuse.core.model.HomeContent
import com.yfuse.core.model.HomeRow
import com.yfuse.core.model.LibraryCounts
import com.yfuse.core.model.MediaItem
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LibraryCacheTest {
    @Test
    fun profileCachesAreIsolatedEvenOnTheSameServerAndLegacyDataIsNotInherited() {
        val cache = LibraryCache(MapSettings())
        val first = cache.scopedTo("account.parent")
        val second = cache.scopedTo("account.child")

        fun snapshot(id: String) = HomeContent(resume = listOf(item(id)))
        cache.write("server", snapshot("legacy"), 1L, "u")
        assertNull(first.readSnapshot("server", "u"))
        first.write("server", snapshot("parent"), 2L, "u")
        assertNull(second.readSnapshot("server", "u"))
        second.write("server", snapshot("child"), 3L, "u")
        // A delayed write uses the original scope even after another profile has loaded.
        first.write("server", snapshot("parent-updated"), 4L, "u")
        assertEquals(snapshot("child"), second.readSnapshot("server", "u")?.content)
        assertEquals(snapshot("parent-updated"), cache.scopedTo("account.parent").read("server"))
        assertEquals(0, cache.clearOrphans(setOf("server")))
        cache.clear("server")
        assertNull(first.read("server"))
        assertNull(second.read("server"))
        assertNull(cache.read("server"))
    }

    @Test
    fun separated_cache_opens_lazily_and_does_not_write_general_preferences() {
        val general = MapSettings()
        val feeds = MapSettings()
        var opens = 0
        val cache =
            LibraryCache(general, storage = {
                opens++
                feeds
            })
        assertEquals(0, opens)
        cache.write("server", HomeContent(rows = listOf(HomeRow("library", "Movies", listOf(item("one"))))), 42L)
        assertEquals(1, opens)
        assertTrue(general.keys.isEmpty())
        assertEquals(42L, cache.readSnapshot("server")?.updatedAtEpochMs)
        assertEquals(1, opens)
    }

    private fun item(id: String) =
        MediaItem(
            id = id,
            title = "Title $id",
            subtitle = null,
            type = "Movie",
            posterItemId = id,
            posterTag = "tag$id",
            backdropItemId = null,
            backdropTag = null,
            playedPercentage = null,
        )

    @Test
    fun round_trips_content_per_server() {
        val cache = LibraryCache(MapSettings())
        val content =
            HomeContent(
                featured = listOf(item("a")),
                resume = listOf(item("b")),
                rows = listOf(HomeRow("lib1", "电影", listOf(item("c")), totalCount = 99)),
                counts = LibraryCounts(movieCount = 42, seriesCount = 7),
            )

        cache.write("server1", content, updatedAtEpochMs = 1_700_000_000_000L)
        cache.write(
            "server2",
            HomeContent(featured = listOf(item("other"))),
            updatedAtEpochMs = 1_700_000_000_001L,
        )

        val restored = requireNotNull(cache.readSnapshot("server1"))
        assertEquals(content, restored.content)
        assertEquals(1_700_000_000_000L, restored.updatedAtEpochMs)
        // Servers do not share either a shelf or its freshness timestamp.
        val other = requireNotNull(cache.readSnapshot("server2"))
        assertEquals(
            "other",
            other.content.featured
                .single()
                .id,
        )
        assertEquals(1_700_000_000_001L, other.updatedAtEpochMs)
    }

    @Test
    fun legacyRawContentRemainsReadableWithUnknownFreshness() {
        val settings = MapSettings()
        val cache = LibraryCache(settings)
        val content = HomeContent(featured = listOf(item("legacy")))
        settings.putString(
            "library.cache.server1",
            Json.encodeToString(HomeContent.serializer(), content),
        )

        val restored = requireNotNull(cache.readSnapshot("server1"))

        assertEquals(content, restored.content)
        assertNull(restored.updatedAtEpochMs)
        assertEquals(content, cache.read("server1"))
    }

    @Test
    fun pre_container_cache_shape_uses_empty_container_defaults() {
        val settings = MapSettings()
        settings.putString(
            "library.cache.server1",
            """{"rows":[{"libraryId":"old","title":"旧媒体库","items":[]}]}""",
        )

        val restored = requireNotNull(LibraryCache(settings).readSnapshot("server1"))

        assertEquals(
            "old",
            restored.content.rows
                .single()
                .libraryId,
        )
        assertTrue(restored.content.collections.isEmpty())
        assertTrue(restored.content.playlists.isEmpty())
    }

    @Test
    fun trims_rows_so_the_stored_blob_stays_small() {
        val cache = LibraryCache(MapSettings())
        val many = (1..60).map { item("i$it") }

        cache.write(
            "server1",
            HomeContent(
                featured = many,
                resume = many,
                rows = (1..30).map { HomeRow("lib$it", "行 $it", many) },
            ),
            updatedAtEpochMs = 123L,
        )

        val restored = requireNotNull(cache.readSnapshot("server1"))
        assertEquals(123L, restored.updatedAtEpochMs)
        assertEquals(8, restored.content.featured.size)
        assertEquals(12, restored.content.resume.size)
        assertEquals(12, restored.content.rows.size)
        assertTrue(restored.content.rows.all { it.items.size == 20 })
    }

    @Test
    fun empty_content_clears_the_entry_rather_than_storing_nothing() {
        val cache = LibraryCache(MapSettings())
        cache.write("server1", HomeContent(featured = listOf(item("a"))), 123L)

        cache.write("server1", HomeContent(), 456L)

        assertNull(cache.readSnapshot("server1"))
    }

    @Test
    fun unreadable_content_is_discarded_instead_of_failing_every_launch() {
        val settings = MapSettings()
        val cache = LibraryCache(settings)
        settings.putString("library.cache.server1", "{ not json")

        assertNull(cache.read("server1"))
        // Dropped on the first failed read, so the next launch doesn't retry the same blob.
        assertNull(settings.getStringOrNull("library.cache.server1"))
    }

    @Test
    fun malformedV2EnvelopeDoesNotFallBackToAnEmptyLegacyShape() {
        val settings = MapSettings()
        val cache = LibraryCache(settings)
        settings.putString("library.cache.server1", """{"v":2,"updatedAt":123}""")

        assertNull(cache.readSnapshot("server1"))
        assertNull(settings.getStringOrNull("library.cache.server1"))
    }

    @Test
    fun legacy_cached_media_item_without_unplayed_or_child_count_remains_readable() {
        val settings = MapSettings()
        val legacyItemJson =
            """
            {
              "rows": [
                {
                  "libraryId": "tv",
                  "title": "剧集",
                  "items": [
                    {
                      "id": "show-1",
                      "title": "旧缓存剧集",
                      "subtitle": "2024",
                      "type": "Series",
                      "posterItemId": "show-1",
                      "posterTag": "p1",
                      "backdropItemId": null,
                      "backdropTag": null,
                      "playedPercentage": null
                    }
                  ]
                }
              ]
            }
            """.trimIndent()
        settings.putString("library.cache.server1", legacyItemJson)

        val restored = requireNotNull(LibraryCache(settings).readSnapshot("server1"))
        val show =
            restored.content.rows
                .single()
                .items
                .single()
        assertEquals("show-1", show.id)
        assertNull(show.unplayedCount)
        assertNull(show.childCount)
    }

    @Test
    fun media_item_unplayed_and_child_count_round_trip_through_cache() {
        val cache = LibraryCache(MapSettings())
        val series = item("series-1").copy(type = "Series", unplayedCount = 5, childCount = 2)
        cache.write("server1", HomeContent(rows = listOf(HomeRow("tv", "剧集", listOf(series)))), 999L)

        val restored =
            requireNotNull(cache.readSnapshot("server1"))
                .content.rows
                .single()
                .items
                .single()
        assertEquals(5, restored.unplayedCount)
        assertEquals(2, restored.childCount)
    }
}
