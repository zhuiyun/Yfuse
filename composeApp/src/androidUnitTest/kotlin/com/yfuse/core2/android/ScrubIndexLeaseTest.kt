package com.yfuse.core2.android

import com.yfuse.core2.network.YCacheIdentity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertSame

class ScrubIndexLeaseTest {
    private val initial = ByteArray(128 * 1024) { (it % 251).toByte() }
    private val length = 4_844_883_051L

    private fun lease(
        scope: String = "owner",
        headers: Map<String, String> = emptyMap(),
    ) = ScrubIndexLease("https://media.test/film", headers, null, YCacheIdentity(scope, "movie"))

    @Test fun closedProbeLeavesCuesOnlyWithAnOverlappingPlaybackReader() {
        val main = lease()
        val probe = lease()
        main.bind(initial, length, null)
        probe.bind(initial.copyOf(65536), length, null)
        val offset = length - 10717
        probe.index.retain(offset, byteArrayOf(42), length, true)
        probe.detach()
        val out = ByteArray(1)
        assertEquals(0, probe.index.read(offset, out, 0, 1))
        assertEquals(1, main.index.read(offset, out, 0, 1))
        assertEquals(42, out[0].toInt())
        main.detach()
        val later = lease()
        later.bind(initial, length, null)
        assertEquals(0, later.index.read(offset, out, 0, 1))
        later.detach()
    }

    @Test fun mismatchedReadersDoNotShareAndAChangedRepresentationRetiresPeers() {
        val main = lease()
        val probe = lease()
        main.bind(initial, length, "v1")
        probe.bind(initial, length, "v1")
        assertSame(main.index, probe.index)
        val others =
            listOf(
                lease("other").apply { bind(initial, length, "v1") },
                lease(headers = mapOf("Cookie" to "other")).apply { bind(initial, length, "v1") },
                lease().apply { bind(initial, length + 1L, "v1") },
                lease().apply { bind(initial, length, "v2") },
                lease().apply { bind(initial.copyOf().also { it[120]++ }, length, "v1") },
                lease().apply { bind(initial.copyOf(100), length, "v1") },
            )
        others.forEach {
            assertNotSame(main.index, it.index)
            it.detach()
        }
        val old = main.index
        old.retain(0L, initial, length, true)
        probe.detach(invalidate = true)
        assertNotSame(main.index, old)
        assertNotSame(probe.index, main.index)
        assertEquals(0, old.read(0L, ByteArray(1), 0, 1))
        main.detach()
    }
}
