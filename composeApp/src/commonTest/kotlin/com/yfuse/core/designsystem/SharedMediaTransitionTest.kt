package com.yfuse.core.designsystem

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SharedMediaTransitionTest {
    @Test
    fun tappedRailWinsEvenWhenAnotherCopyWasComposedLast() {
        val controller = SharedMediaTransitionController()
        val key = MediaSharedElementKey("server", "same")
        controller.contact(key, 2, listOf("portrait", null, "portrait"))
        controller.registerArtworkUrls(key, listOf("landscape"))
        controller.begin(key)
        assertEquals(listOf("portrait"), controller.artworkUrls(key))
        assertFalse(controller.matches(key, 3))
    }

    @Test
    fun oneOccurrenceOwnsTheFlightAndKeyboardNavigationDoesNotReuseTheLastTouch() {
        val controller = SharedMediaTransitionController()
        val poster = MediaSharedElementKey("server", "movie")
        controller.contact(poster, 9)
        controller.begin(poster)
        assertTrue(controller.matches(poster, 9))
        assertFalse(controller.matches(poster, 4))
        controller.finish(poster)
        controller.begin(poster)
        assertTrue(controller.matches(poster, 4))
    }

    @Test
    fun a_lifted_card_arms_its_return_without_starting_a_second_forward_morph() {
        val controller = SharedMediaTransitionController()
        val poster = MediaSharedElementKey("server", "movie")
        val origin = controller.openFromCard { controller.begin(poster) }
        controller.prepareReturn(origin)
        assertNull(controller.activeKey)
        assertFalse(controller.isArtworkRegistered(poster))
        assertFalse(controller.hasPreparedReturn)

        controller.markReturnReady(poster)
        assertTrue(controller.isArtworkRegistered(poster))
        assertTrue(controller.hasPreparedReturn)
        controller.onPop(poster)
        assertEquals(poster, controller.activeKey)
    }

    @Test
    fun a_retained_entry_cannot_arm_a_different_routes_return() {
        val controller = SharedMediaTransitionController()
        val first = MediaSharedElementKey("server", "first")
        val second = MediaSharedElementKey("server", "second")
        controller.prepareReturn(first)
        controller.prepareReturn(second)
        controller.markReturnReady(first)
        assertFalse(controller.hasPreparedReturn)
        controller.markReturnReady(second)
        assertTrue(controller.hasPreparedReturn)
        controller.prepareReturn(null)
        assertFalse(controller.hasPreparedReturn)
    }

    @Test
    fun a_settled_cinema_hero_stays_registered_until_its_return_finishes() {
        val controller = SharedMediaTransitionController()
        val poster = MediaSharedElementKey("server", "movie")
        controller.begin(poster, AppShapes.thumb)
        controller.prepareReturn(poster)
        controller.finish(poster)

        assertNull(controller.activeKey)
        assertTrue(controller.isArtworkRegistered(poster))
        assertFalse(controller.isArtworkRegistered(poster.copy(serverId = "other")))
        controller.onPop(poster)
        controller.prepareReturn(null)
        assertTrue(controller.isArtworkRegistered(poster))
        controller.finish(poster)
        assertFalse(controller.isArtworkRegistered(poster))
    }

    @Test
    fun nested_return_keeps_the_flying_pair_then_prepares_the_underlying_hero() {
        val controller = SharedMediaTransitionController()
        val first = MediaSharedElementKey("server", "first")
        val second = MediaSharedElementKey("server", "second")
        controller.begin(first, AppShapes.thumb)
        controller.prepareReturn(first)
        controller.finish(first)
        controller.begin(second, AppShapes.sheet)
        controller.prepareReturn(second)
        controller.finish(second)

        controller.onPop(second)
        controller.prepareReturn(first)
        assertTrue(controller.isArtworkRegistered(second))
        assertFalse(controller.isArtworkRegistered(first))
        assertEquals(AppShapes.sheet, controller.artworkShape)
        controller.finish(second)
        assertTrue(controller.isArtworkRegistered(first))
        assertFalse(controller.isArtworkRegistered(second))
        assertEquals(AppShapes.thumb, controller.artworkShape)
    }

    @Test
    fun a_second_back_during_return_uses_the_next_posters_key() {
        val controller = SharedMediaTransitionController()
        val first = MediaSharedElementKey("server", "first")
        val second = MediaSharedElementKey("server", "second")
        controller.onPop(second)
        controller.onPop(first)
        controller.finish(second)
        assertEquals(first, controller.activeKey)
        assertTrue(controller.isArtworkRegistered(first))
    }

    @Test
    fun clearing_return_readiness_does_not_enable_an_unrelated_poster() {
        val controller = SharedMediaTransitionController()
        val poster = MediaSharedElementKey("server", "movie")
        controller.prepareReturn(poster)
        controller.markReturnReady(poster)
        controller.prepareReturn(null)
        assertFalse(controller.isArtworkRegistered(poster))
        controller.prepareReturn(poster)
        controller.markReturnReady(poster)
        controller.suppressForPop()
        assertFalse(controller.isArtworkRegistered(poster))
    }

    @Test
    fun returning_to_an_earlier_poster_restores_its_own_shape() {
        val controller = SharedMediaTransitionController()
        val first = MediaSharedElementKey("server-a", "movie-1")
        val second = MediaSharedElementKey("server-a", "movie-2")
        controller.begin(first, AppShapes.thumb)
        controller.finish(first)
        controller.begin(second, AppShapes.sheet)
        controller.finish(second)

        controller.onPop(first)

        assertEquals(AppShapes.thumb, controller.artworkShape)
        assertEquals(first, controller.activeKey)
    }

    @Test
    fun an_artwork_registration_keeps_the_destination_contour_before_return_begins() {
        val controller = SharedMediaTransitionController()
        val poster = MediaSharedElementKey("server-a", "movie-1")
        controller.registerArtworkShape(poster, AppShapes.sheet)

        controller.onPop(poster)

        assertEquals(AppShapes.sheet, controller.artworkShape)
    }

    @Test
    fun an_explicit_source_shape_replaces_an_earlier_copy_of_the_same_media() {
        val controller = SharedMediaTransitionController()
        val poster = MediaSharedElementKey("server-a", "movie-1")
        controller.registerArtworkShape(poster, AppShapes.thumb)

        controller.begin(poster, AppShapes.card)
        controller.finish(poster)
        controller.onPop(poster)

        assertEquals(AppShapes.card, controller.artworkShape)
    }

    @Test
    fun only_the_matching_forward_transition_can_clear_the_active_artwork() {
        val controller = SharedMediaTransitionController()
        val first = MediaSharedElementKey(serverId = "server-a", itemId = "movie-1")
        val second = MediaSharedElementKey(serverId = "server-a", itemId = "movie-2")

        controller.begin(first)
        controller.finish(second)

        assertEquals(first, controller.activeKey)
        controller.finish(first)
        assertNull(controller.activeKey)
    }

    @Test
    fun a_new_forward_tap_replaces_a_stale_transition_key() {
        val controller = SharedMediaTransitionController()
        val first = MediaSharedElementKey(serverId = "server-a", itemId = "movie-1")
        val second = MediaSharedElementKey(serverId = "server-b", itemId = "movie-1")

        controller.begin(first)
        controller.begin(second)

        assertEquals(second, controller.activeKey)
    }

    @Test
    fun a_pop_suppresses_the_overlay_until_another_forward_tap() {
        val controller = SharedMediaTransitionController()
        val first = MediaSharedElementKey(serverId = "server-a", itemId = "movie-1")
        val second = MediaSharedElementKey(serverId = "server-a", itemId = "movie-2")

        controller.begin(first)
        controller.suppressForPop()

        assertEquals(true, controller.popSuppressed)
        controller.begin(second)
        assertEquals(false, controller.popSuppressed)
        assertEquals(second, controller.activeKey)
    }

    @Test
    fun a_back_during_the_morph_keeps_it_so_it_turns_round_where_it_is() {
        val controller = SharedMediaTransitionController()
        val poster = MediaSharedElementKey(serverId = "server-a", itemId = "movie-1")

        controller.begin(poster)
        controller.onPop(returnTo = null)

        assertEquals(poster, controller.activeKey)
        assertFalse(controller.popSuppressed)
    }

    @Test
    fun a_back_after_the_morph_settled_morphs_into_the_poster_it_came_from() {
        val controller = SharedMediaTransitionController()
        val poster = MediaSharedElementKey(serverId = "server-a", itemId = "movie-1")
        controller.begin(poster)
        controller.finish(poster)

        controller.onPop(returnTo = poster)

        assertEquals(poster, controller.activeKey)
        assertFalse(controller.popSuppressed)
    }

    @Test
    fun a_back_with_nowhere_to_return_to_suppresses_the_forward_morph() {
        val controller = SharedMediaTransitionController()
        val poster = MediaSharedElementKey(serverId = "server-a", itemId = "movie-1")
        controller.begin(poster)
        controller.finish(poster)

        controller.onPop(returnTo = null)

        assertNull(controller.activeKey)
        assertTrue(controller.popSuppressed)
    }

    @Test
    fun a_card_opening_the_page_keeps_the_poster_as_origin_but_calls_its_morph_off() {
        val controller = SharedMediaTransitionController()
        val poster = MediaSharedElementKey(serverId = "server-a", itemId = "movie-1")
        var opened = 0

        val key =
            controller.openFromCard {
                opened++
                controller.begin(poster)
            }

        assertEquals(1, opened)
        assertEquals(poster, key)
        assertNull(controller.activeKey)
        assertEquals(poster, controller.takeOrigin())
    }

    @Test
    fun a_card_does_not_carry_a_page_its_open_never_named() {
        val controller = SharedMediaTransitionController()
        val earlier = MediaSharedElementKey(serverId = "server-a", itemId = "movie-1")
        controller.noteOrigin(earlier)

        val key = controller.openFromCard {}

        assertNull(key)
        assertNull(controller.takeOrigin())
    }
}
