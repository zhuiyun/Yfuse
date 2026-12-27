package com.yfuse.windows

import com.yfuse.core.designsystem.UndoWindow
import com.yfuse.core.personal.PersonalEntry
import com.yfuse.core.personal.viewingSummary
import java.nio.file.Files
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PersonalCenterTest {
    @Test
    fun dockKeepsProfileSeparateFromServers() {
        assertEquals(listOf(Tab.Library, Tab.Home, Tab.History, Tab.Servers, Tab.Profile), dockTabs)
        assertTrue(Tab.Search !in dockTabs)
    }

    @Test
    fun listNavigationReturnsToProfileWithoutLoops() {
        val trail = nextTrail(emptyList(), Tab.Profile, Tab.Lists, false)
        assertEquals(listOf(Tab.Profile), trail)
        assertEquals(trail, nextTrail(trail, Tab.Lists, Tab.Lists, false))
        assertTrue(nextTrail(trail, Tab.Lists, Tab.Profile, false).isEmpty())
        assertTrue(nextTrail(trail, Tab.Lists, Tab.History, true).isEmpty())
    }

    @Test
    fun independentCollectionsRetainPhoneOrderAndCounts() {
        val movie = WinMediaItem("a", "s", "film")
        val data = WinAppSnapshot(favorites = listOf(movie), history = listOf(movie.history()))
        assertEquals(listOf("想看", "收藏", "历史"), com.yfuse.feature.personal.PersonalContentTabs.map { it.label })
        val library = data.personalLibrary()
        assertEquals(listOf(0, 1, 1), listOf(library.watchLater.size, library.favorites.size, library.history.size))
    }

    @Test
    fun verifiedTimeExcludesResumePauseStallAndSeek() {
        val item = WinMediaItem("a", "s", "film", durationMs = 600000, positionMs = 120000)
        val tracker = WinViewingTracker(item, ZoneOffset.UTC)
        val midnight = Instant.parse("2026-06-02T00:00:00Z").toEpochMilli()
        fun sample(t: Long, pos: Long, playing: Boolean = true, buffering: Boolean = false) {
            tracker.observe(PlayerSample(1, pos, item.durationMs, playing, buffering, true), t, midnight - 500 + t)
        }
        sample(0, 120000)
        assertEquals(null, tracker.snapshot(false))
        sample(1000, 121000)
        sample(2000, 121000)
        sample(3000, 320000)
        sample(4000, 321000, playing = false)
        sample(5000, 322000, buffering = true)
        sample(6000, 323000)
        sample(7000, 324000)
        val measured = checkNotNull(tracker.snapshot(false))
        assertEquals(mapOf("2026-06-01" to 500L, "2026-06-02" to 1500L), measured.watchedByDay)
        assertEquals(2000L, viewingSummary(listOf(measured)).watchedMs)
    }

    @Test
    fun existingProgressIsPreservedAndLocalSessionsAreRemovedWithTheHistory() {
        val file = Files.createTempDirectory("yfuse-local-sessions").resolve("state.json").toFile()
        file.writeText("""{"history":[{"mediaId":"a","serverId":"s","title":"film","progressPercent":50.0}]}""")
        val store = WinLocalStore(file, TestSessionVault())
        val old = store.load()
        assertTrue(old.viewingSessions.isEmpty())
        val entry = old.history.single()
        assertEquals(50.0, entry.progressPercent)
        val tracker = WinViewingTracker(entry.item())
        val sample = PlayerSample(1, 2000, 60000, true, false, true)
        tracker.observe(sample, 0, 1000)
        tracker.observe(sample.copy(position = 3000), 1000, 2000)
        val session = tracker.snapshot(false)
        val state = old.recordLocalPlayback(entry, session).recordLocalPlayback(entry, session)
        store.save(state)
        val restored = store.load()
        assertEquals(1000L, restored.viewingSessions.single().watchedMs)
        assertTrue(restored.withoutServer("s").viewingSessions.isEmpty())
        assertTrue(restored.removeHistory(listOf(entry), 3000).viewingSessions.isEmpty())
    }

    @Test
    fun appearanceRoundTripsWithoutChangingOtherDesktopData() {
        val file = Files.createTempDirectory("yfuse-appearance").resolve("state.json").toFile()
        val store = WinLocalStore(file, TestSessionVault())
        val data = WinAppSnapshot(favorites = listOf(WinMediaItem("a", "s", "film")), autoSkip = true)
        val style = WinAppearance(theme = "Light", glass = "Frosted", largeText = true, posterWidth = 125)
        store.save(data.copy(appearance = style))
        val restored = store.load()
        assertEquals(style, restored.appearance)
        assertEquals(data, restored.copy(appearance = WinAppearance()))
    }

    @Test
    fun sharedCardsKeepServerIdentityWithoutLoginInformation() {
        val item = WinMediaItem("movie", "s1", "同名")
        val server = WinServerConfig("s1", "媒体库", "https://fixture.invalid", "user", "id", "test-token")
        val snapshot = WinAppSnapshot(
            servers = listOf(server),
            favorites = listOf(item, item, item.copy(serverId = "s2")),
        )
        val cards = snapshot.personalLibrary().favorites
        assertEquals(2, cards.map { it.identity }.distinct().size)
        val safe = snapshot.personalServers().single()
        assertEquals(server.id, safe.baseUrl)
        assertEquals(listOf("", "", ""), listOf(safe.userName, safe.userId, safe.accessToken))
    }

    @Test
    fun removalCanBeUndoneAndNeverErasesANewerPlay() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val app = WinController(scope, smoke = true)
        try {
            app.ready = true
            val first = WinMediaItem("a", "s", "film", lastPlayed = 123).history()
            app.change { it.copy(history = listOf(first)) }
            val entry = app.data.personalLibrary().history.single()
            val undo = UndoWindow<PersonalEntry>(app::commitPersonalRemoval)
            undo.hold(entry)
            assertEquals(entry, undo.undo { it.identity == entry.identity })
            undo.settle()
            assertEquals(first, app.data.history.single())
            undo.hold(entry)
            val newer = first.copy(updatedAtEpochMs = 234)
            app.change { it.copy(history = listOf(newer)) }
            undo.settle()
            assertEquals(newer, app.data.history.single())
            undo.hold(app.data.personalLibrary().history.single())
            undo.settle()
            assertTrue(app.data.history.isEmpty())
        } finally {
            runBlocking { app.shutdown() }
            scope.cancel()
        }
    }
}
