package com.yfuse.core2.android

import com.yfuse.core2.api.YPlaybackFailureCategory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AndroidRouterSeeksTest {
    @Test
    fun rapidSeeksStayWithTheirEpisodeAcrossRepeatedRouteReplacement() {
        val seeks = AndroidRouterSeeks()
        repeat(1_000) { index ->
            val id = "episode-$index"
            val command = assertNotNull(seeks.offer(id, 0L))
            for (step in 1..9) {
                assertNull(seeks.offer(id, step * 1_000L))
            }
            assertNull(seeks.take("episode-${index - 1}"))
            assertEquals(9_000L, seeks.take(id))
            val next = assertNotNull(seeks.offer(id, 1_500L))
            assertNull(seeks.take(id, command))
            if (index % 2 == 0) {
                seeks.clear()
                assertNull(seeks.take(id, next))
            } else {
                assertEquals(1_500L, seeks.take(id, next))
            }
        }
    }

    @Test
    fun `release and create both take the last seek without a duplicate after attachment`() {
        val seeks = AndroidRouterSeeks()
        val first = assertNotNull(seeks.offer("movie", 6_516_170))
        assertNull(seeks.offer("movie", 6_600_000))
        assertNull(seeks.offer("movie", 6_667_980))
        assertEquals(6_667_980L, seeks.take("movie"))
        val duringCreate = assertNotNull(seeks.offer("movie", 6_700_000))
        assertNull(seeks.take("movie", first))
        assertNull(seeks.offer("movie", 6_660_000))
        assertEquals(6_660_000L, seeks.take("movie"))
        assertNull(seeks.take("movie", duringCreate))
        assertNull(seeks.take("movie"))
    }

    @Test
    fun `late recovery of the previous entry cannot take the next episode seek`() {
        val seeks = AndroidRouterSeeks()
        val old = assertNotNull(seeks.offer("old", 8_000))
        val next = assertNotNull(seeks.offer("next", 1_200))
        assertNull(seeks.take("old", old))
        assertNull(seeks.take("old"))
        assertEquals(1_200L, seeks.take("next", next))
        assertNull(seeks.take("next", next))
    }

    @Test
    fun `selection and natural advance never apply a stale target`() {
        val seeks = AndroidRouterSeeks()
        val old = assertNotNull(seeks.offer("one", 3_000))
        seeks.clear()
        val again = assertNotNull(seeks.offer("one", 0))
        assertNull(seeks.take("one", old))
        assertEquals(0L, seeks.take("one", again))
        val beforeAutoNext = assertNotNull(seeks.offer("one", 120_000))
        assertNull(seeks.take("two", beforeAutoNext))
        assertNull(seeks.take("one"))
    }

    @Test
    fun `only clear seek timeouts and approved read retries may switch to enhanced`() {
        assertTrue(canUseEnhancedAfterSeekTimeout(YPlaybackFailureCategory.SeekTimeout, false, false))
        assertTrue(canUseEnhancedAfterSeekTimeout(YPlaybackFailureCategory.Network, true, false))
        assertFalse(canUseEnhancedAfterSeekTimeout(YPlaybackFailureCategory.Network, false, false))
        assertFalse(canUseEnhancedAfterSeekTimeout(YPlaybackFailureCategory.Network, true, true))
        assertFalse(canUseEnhancedAfterSeekTimeout(YPlaybackFailureCategory.SeekTimeout, false, true))
        assertFalse(canUseEnhancedAfterSeekTimeout(YPlaybackFailureCategory.Authorization, true, false))
        assertFalse(canUseEnhancedAfterSeekTimeout(YPlaybackFailureCategory.Drm, true, false))
        assertFalse(canUseEnhancedAfterSeekTimeout(null, false, false))
    }
}
