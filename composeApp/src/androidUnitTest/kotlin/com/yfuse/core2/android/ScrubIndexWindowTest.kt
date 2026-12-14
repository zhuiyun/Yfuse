package com.yfuse.core2.android

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ScrubIndexWindowTest {
    @Test
    fun tailSliceBeforePreviewAttachSurvivesThePlaybackWindowMoving() {
        val length = 4_844_883_051L
        val start = length - 10_717L
        val window = ScrubIndexWindow()
        val tail = ByteArray(10_717) { (it % 97).toByte() }
        window.retain(start, tail, length, preparing = true)
        repeat(128) {
            window.retain(length - 12_000_000L + it * 65_536L, ByteArray(65_536), length, preparing = true)
        }
        val read = ByteArray(32_768)
        assertEquals(tail.size, window.read(start, read, 0, read.size))
        assertContentEquals(tail, read.copyOf(tail.size))
        assertEquals(0, window.read(start - 1, read, 0, 1))
        window.reset()
        assertEquals(0, window.read(start, read, 0, 1))
    }

    @Test
    fun distantUnalignedIndexProbeDoesNotFillAdjacentHoles() {
        val length = 2_396_497_963L
        val offset = 2_388_592_713L
        val index = ScrubIndexWindow()
        val data = byteArrayOf(21, 42, 63)
        index.retain(offset, data, length, preparing = true)
        index.retain(0, byteArrayOf(1, 2), length, preparing = true)
        val out = ByteArray(5)
        assertEquals(3, index.read(offset, out, 1, 4))
        assertContentEquals(byteArrayOf(0, 21, 42, 63, 0), out)
        assertEquals(0, index.read(offset + 3, out, 0, 1))
        assertEquals(0, index.read(offset - 1, out, 0, 1))
        assertEquals(2, index.read(0, out, 0, 3))
    }

    @Test
    fun missingIndexRetriesOnlyAfterTheRequiredByteArrives() {
        val gaps = ScrubReadGaps()
        val offset = 4_844_872_334L
        val length = offset + 10_717L
        gaps.record(35_000_000, offset, length, true)
        assertEquals(offset, gaps.blockedAt(35_000_000) { false })
        assertNull(gaps.blockedAt(37_000_000) { false })
        gaps.record(37_000_000, offset, length, true)
        repeat(99) { assertEquals(offset, gaps.blockedAt(94_000_000L + it) { false }) }
        assertNull(gaps.blockedAt(94_000_000) { it == offset })
        assertNull(gaps.blockedAt(35_000_000) { error("cleared") })
    }

    @Test
    fun missingMediaPacketCannotBlockADifferentTimestamp() {
        val gaps = ScrubReadGaps()
        repeat(2) { gaps.record(10_000_000, 1024, 65536, metadata = false) }
        assertEquals(1024L, gaps.blockedAt(10_000_000) { false })
        assertNull(gaps.blockedAt(11_000_000) { false })
    }
}
