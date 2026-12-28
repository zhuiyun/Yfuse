package com.yfuse.tv.ui

import androidx.compose.ui.focus.FocusRequester
import com.yfuse.tv.focus.FocusAnchor
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

class TvFocusMemoryTest {
    @Test
    fun restore_waits_for_the_requested_lazy_target_and_ignores_stale_disposal() =
        runTest {
            val memory = TvUiFocusMemory()
            val registry = memory.requesterRegistry
            val target = memory.targetId("home:quick", "home:calendar")
            val other = memory.targetId("home:quick", "home:refresh")
            val wait = async(start = CoroutineStart.UNDISPATCHED) { registry.awaitRegistration(target) }
            registry.register(other, FocusRequester())
            yield()
            assertFalse(wait.isCompleted)
            val first = FocusRequester()
            registry.register(target, first)
            wait.await()
            val next = FocusRequester()
            registry.register(target, next)
            registry.unregister(target, first)
            assertTrue(registry.contains(target))
            registry.awaitRegistration(target)
            registry.unregister(target, next)
            assertFalse(registry.contains(target))
        }

    @Test
    fun popping_one_detail_forgets_only_its_focus_and_scroll_position() {
        val memory = TvUiFocusMemory()
        val popped = memory.rowState("detail:1:episodes", "one", 0)
        val parent = memory.rowState("detail:2:episodes", "two", 1)
        memory.remember("detail:1:episodes", "one")
        memory.remember("detail:2:episodes", "two")
        memory.forgetDetail(tvDetailRoute("1"))
        assertEquals(null, memory.anchor("detail:1:episodes"))
        assertEquals("two", memory.anchor("detail:2:episodes"))
        assertNotSame(popped, memory.rowState("detail:1:episodes", "one", 2))
        assertSame(parent, memory.rowState("detail:2:episodes", "two", 2))
    }

    @Test
    fun manual_carousel_wraps_without_a_timer() {
        assertEquals(7, tvHeroIndex(0, -1, 8))
        assertEquals(0, tvHeroIndex(7, 1, 8))
        assertEquals(0, tvHeroIndex(0, -1, 0))
        assertEquals(0, tvHeroIndex(0, 1, 1))
    }

    @Test
    fun older_queries_and_rows_are_evicted_but_recent_destinations_survive() {
        val memory = TvUiFocusMemory()
        val oldGrid = memory.gridState("search:old")
        val row = memory.rowState("detail:old:episodes", "one", 0)
        val current = memory.gridState("search:current")
        repeat(200) { index ->
            memory.gridState("search:$index")
            memory.rowState("detail:$index:episodes", "one", 0)
            memory.remember("search:results:$index", "item")
            assertSame(current, memory.gridState("search:current"))
        }
        assertNotSame(oldGrid, memory.gridState("search:old"))
        assertNotSame(row, memory.rowState("detail:old:episodes", "one", 0))
        assertEquals(null, memory.anchor("search:results:0"))
        assertEquals("item", memory.anchor("search:results:199"))
    }

    @Test
    fun `every detail page is a route of its own`() {
        assertEquals(tvDetailRoute("42"), tvFocusRoute("detail:42:hero"))
        assertEquals(tvDetailRoute("42"), tvFocusRoute("detail:42:episodes"))
        assertEquals(tvDetailRoute("7"), tvFocusRoute("detail:7:related"))
    }

    @Test
    fun `other scopes keep their first segment`() {
        // The detail dialogs have no section after an id and are not pages.
        assertEquals("detail", tvFocusRoute("detail:more"))
        assertEquals("home", tvFocusRoute("home:tmdb:热门:3"))
        assertEquals("settings", tvFocusRoute("settings"))
        assertEquals("settings", tvFocusRoute("settings:downloads"))
    }

    @Test
    fun `an entry waits until focus lands in its own route`() {
        val memory = TvUiFocusMemory()
        memory.beginRestore("home")

        memory.remember("navigation", "navigation:Home")
        assertTrue(memory.restorePending("home"))

        memory.remember("home:resume", "resume:emby:server:item")
        assertFalse(memory.restorePending("home"))
    }

    @Test
    fun `focus on one detail page settles only that page`() {
        val memory = TvUiFocusMemory()
        memory.beginRestore(tvDetailRoute("a"))
        memory.beginRestore(tvDetailRoute("b"))

        memory.remember("detail:b:hero", "detail:b:play")

        assertTrue(memory.restorePending(tvDetailRoute("a")))
        assertFalse(memory.restorePending(tvDetailRoute("b")))
    }

    @Test
    fun `a restore a card left behind ends only with that card`() {
        val memory = TvUiFocusMemory()
        val card = Any()
        memory.beginRestore("home", owner = card)

        // The rail leaves it waiting, as it does a page's own entry; only its card can end it.
        memory.remember("navigation", "navigation:Home")
        memory.endRestore("home", owner = Any())
        assertTrue(memory.restoreOwnedBy("home", card))

        memory.endRestore("home", owner = card)
        assertFalse(memory.restorePending("home"))
    }

    @Test
    fun `a row shown other content starts again where it is told`() {
        val memory = TvUiFocusMemory()
        val firstSeason = memory.rowState("detail:x:episodes", content = "s1e1", initialIndex = 0)

        // The same season, back from the player: the row is where it was left.
        assertSame(firstSeason, memory.rowState("detail:x:episodes", content = "s1e1", initialIndex = 5))

        val secondSeason = memory.rowState("detail:x:episodes", content = "s2e1", initialIndex = 3)
        assertNotSame(firstSeason, secondSeason)
        assertEquals(3, secondSeason.firstVisibleItemIndex)
    }

    @Test
    fun `the settings root finds its own row after a sub-page moved the route on`() {
        val memory = TvUiFocusMemory()
        memory.repository.record(settingsAnchor(section = "settings", item = "settings:danmaku"))
        memory.repository.record(settingsAnchor(section = "settings:danmaku", item = "danmaku:enabled"))

        assertEquals("danmaku:enabled", memory.lastForRoute("settings")?.itemStableId)
        assertEquals("settings:danmaku", memory.lastInSection("settings", "settings")?.itemStableId)
    }

    private fun settingsAnchor(
        section: String,
        item: String,
    ) = FocusAnchor(
        route = "settings",
        sectionId = section,
        itemStableId = item,
        fallbackIndex = 0,
        scrollOffset = 0,
    )
}
