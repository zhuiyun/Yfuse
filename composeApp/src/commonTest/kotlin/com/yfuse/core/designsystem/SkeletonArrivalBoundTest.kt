package com.yfuse.core.designsystem

import androidx.compose.animation.core.Animatable
import kotlin.test.Test
import kotlin.test.assertEquals

class SkeletonArrivalBoundTest {
    @Test
    fun longFeedsPreserveFirstRowTimingAndShareTheFinalStagger() {
        val arrival = SkeletonArrival(Animatable(0f))
        assertEquals(0, arrival.index("first"))
        assertEquals(1, arrival.index("second"))
        val tail = (1..5000).map { arrival.index("poster-$it") }
        assertEquals(tail[50], tail.last())
        assertEquals(0, arrival.index("first"))
        assertEquals(1, arrival.index("second"))
    }
}
