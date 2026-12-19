package com.yfuse.core2.android

import java.nio.ByteBuffer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

class EncodedSampleReuseTest {
    @Test
    fun reuseRespectsOffsetsAndNeverExposesThePreviousTail() {
        val input = ByteBuffer.wrap(byteArrayOf(7, 8, 9))
        input.position(1)
        val first = copyEncodedSample(input, null)
        assertTrue(first.isDirect)
        assertEquals(1, input.position())
        assertEquals(8, first.get().toInt())
        assertEquals(9, first.get().toInt())
        val next = copyEncodedSample(ByteBuffer.wrap(byteArrayOf(4)), first)
        assertSame(first, next)
        assertEquals(1, next.remaining())
        assertEquals(4, next.get().toInt())
        assertNotSame(next, copyEncodedSample(ByteBuffer.allocate(100), next))
    }
}
