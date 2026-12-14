package com.yfuse.watch

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WatchBallotTest {
    @Test
    fun ballotDisclosesOnlySharedIdsAfterEveryoneVoted() {
        val one = setOf("A", "private")
        val two = setOf("B", "A")
        assertTrue(commonPicks(listOf(one)).isEmpty())
        assertTrue(commonPicks(listOf(one, two, emptySet())).isEmpty())
        assertEquals(listOf("A"), commonPicks(listOf(one, two)))
        assertTrue(commonPicks(listOf(one, two, setOf("B"))).isEmpty())
    }
}
