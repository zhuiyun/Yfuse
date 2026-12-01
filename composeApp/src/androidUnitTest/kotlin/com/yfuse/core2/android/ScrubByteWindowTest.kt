package com.yfuse.core2.android

import java.io.EOFException
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ScrubByteWindowTest {
    @Test fun holesAcrossPageEdgesNeverBecomeZeroFilledFrames() {
        val w = ScrubByteWindow(3, 4)
        w.add(0, byteArrayOf(1, 2, 3), 0, 3, 12)
        w.add(4, byteArrayOf(5, 6, 7, 8), 0, 4, 12)
        assertFailsWith<EOFException> { w.read(1, ByteArray(5), 0, 5) }
        w.add(3, byteArrayOf(4), 0, 1, 12)
        val bytes = ByteArray(5)
        assertEquals(5, w.read(1, bytes, 0, 5))
        assertContentEquals(byteArrayOf(2, 3, 4, 5, 6), bytes)
        assertEquals(-1, w.read(12, bytes, 0, 5))
    }

    @Test fun evictionAndReplacementDoNotReturnAnEarlierFrame() {
        val w = ScrubByteWindow(3, 4)
        repeat(5) { i -> w.add(i * 4L, ByteArray(4) { i.toByte() }, 0, 4, 20) }
        assertFailsWith<EOFException> { w.read(4, ByteArray(1), 0, 1) }
        assertEquals(1, w.read(0, ByteArray(1), 0, 1))
        w.add(16, ByteArray(4), 0, 4, 24)
        assertFailsWith<EOFException> { w.read(0, ByteArray(1), 0, 1) }
        w.reset()
        assertFailsWith<EOFException> { w.read(16, ByteArray(1), 0, 1) }
    }

    @Test fun multiPageContainerHeaderAndTailStayPinnedDuringLargePlayback() {
        val pageSize = 64
        val totalPages = 48
        val totalLength = pageSize.toLong() * totalPages
        val w = ScrubByteWindow(maxPages = 32, pageSize = pageSize)
        // Write first 8 header pages and last 4 tail pages (e.g. MKV Tracks + Cues / MP4 moov).
        for (page in 0 until 8) {
            w.add(page.toLong() * pageSize, ByteArray(pageSize) { (page + 1).toByte() }, 0, pageSize, totalLength)
        }
        for (page in (totalPages - 4) until totalPages) {
            w.add(page.toLong() * pageSize, ByteArray(pageSize) { (page + 1).toByte() }, 0, pageSize, totalLength)
        }
        // Stream through all middle pages to force LRU eviction past maxPages.
        for (page in 8 until (totalPages - 4)) {
            w.add(page.toLong() * pageSize, ByteArray(pageSize) { 99 }, 0, pageSize, totalLength)
        }
        val out = ByteArray(1)
        for (page in 0 until 8) {
            assertEquals(1, w.read(page.toLong() * pageSize, out, 0, 1))
            assertEquals((page + 1).toByte(), out[0])
        }
        for (page in (totalPages - 4) until totalPages) {
            assertEquals(1, w.read(page.toLong() * pageSize, out, 0, 1))
            assertEquals((page + 1).toByte(), out[0])
        }
    }

    @Test fun largeWindowRetainsMultiMegabyteMkvTailCues() {
        val pageSize = 64
        val totalPages = 400
        val totalLength = pageSize.toLong() * totalPages
        val w = ScrubByteWindow(maxPages = 256, pageSize = pageSize)
        // Pin first 16 head pages (1 MiB at 64 KiB/page) and last 32 tail pages (2 MiB at 64 KiB/page).
        for (page in 0 until 16) {
            w.add(page.toLong() * pageSize, ByteArray(pageSize) { (page + 1).toByte() }, 0, pageSize, totalLength)
        }
        for (page in (totalPages - 32) until totalPages) {
            w.add(page.toLong() * pageSize, ByteArray(pageSize) { (page and 0x7F).toByte() }, 0, pageSize, totalLength)
        }
        // Stream through 352 middle pages to force LRU eviction well past maxPages.
        for (page in 16 until (totalPages - 32)) {
            w.add(page.toLong() * pageSize, ByteArray(pageSize) { 99 }, 0, pageSize, totalLength)
        }
        val out = ByteArray(1)
        for (page in 0 until 16) {
            assertEquals(1, w.read(page.toLong() * pageSize, out, 0, 1))
            assertEquals((page + 1).toByte(), out[0])
        }
        for (page in (totalPages - 32) until totalPages) {
            assertEquals(1, w.read(page.toLong() * pageSize, out, 0, 1))
            assertEquals((page and 0x7F).toByte(), out[0])
        }
    }
}
