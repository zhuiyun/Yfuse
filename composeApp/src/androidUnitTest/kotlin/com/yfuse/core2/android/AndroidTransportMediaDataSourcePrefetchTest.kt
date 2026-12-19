package com.yfuse.core2.android

import com.yfuse.core2.network.YByteRange
import com.yfuse.core2.network.YMediaTransport
import com.yfuse.core2.network.YMediaTransportRequest
import com.yfuse.core2.network.YMediaTransportResponse
import com.yfuse.core2.network.YSourceProtocol
import com.yfuse.core2.network.YTransportCredentials
import com.yfuse.core2.network.YTransportFeature
import java.io.IOException
import java.net.UnknownHostException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AndroidTransportMediaDataSourcePrefetchTest {
    @Test
    fun aSlowMultiBlockReadReturnsProgressAndTheNextCallGetsAFreshBudget() {
        val media = ByteArray(16) { it.toByte() }
        val clock = AtomicLong()
        val source =
            AndroidTransportMediaDataSource(
                uri = "https://example.invalid/budget.mkv",
                protocol = YSourceProtocol.Https,
                headers = emptyMap(),
                blockSizeOverride = 8,
                allowsSpeculativeWork = { false },
                rangeReadBudgetMs = 1_000L,
                rangeReadClock = clock::get,
                createTransport = {
                    MemoryRangeTransport(media) { _, done ->
                        if (done) clock.addAndGet(1_000_000_000L)
                    }
                },
            )
        val worker = Executors.newSingleThreadExecutor()
        val result = ByteArray(16)
        try {
            assertEquals(8, worker.submit<Int> { source.readAt(0L, result, 0, 16) }.get(2, TimeUnit.SECONDS))
            assertEquals(8, worker.submit<Int> { source.readAt(8L, result, 8, 8) }.get(2, TimeUnit.SECONDS))
            assertContentEquals(media, result)
        } finally {
            source.close()
            worker.shutdownNow()
        }
    }

    @Test
    fun retiredBlockSuppressesRepeatedSpeculativeRequestsWithoutBlockingAdjacentBlocks() {
        var now = 0L
        val retired = RetiredPrefetchBlocks { now }
        retired.retire(35L)
        repeat(343) {
            now += 2_000_000L
            assertFalse(retired.maySchedule(35L))
            assertTrue(retired.maySchedule(36L))
        }
        now = 1_000_000_000L
        assertTrue(retired.maySchedule(35L))
    }

    @Test
    fun `completed speculative ranges survive a distant extractor window and are reused`() {
        val media = ByteArray(TEST_BLOCK_BYTES * 32) { it.toByte() }
        val openedRanges = CopyOnWriteArrayList<Long>()
        val source =
            AndroidTransportMediaDataSource(
                uri = "https://example.invalid/video.mp4",
                protocol = YSourceProtocol.Https,
                headers = emptyMap(),
                blockSizeOverride = TEST_BLOCK_BYTES,
                createTransport = {
                    MemoryRangeTransport(media) { start, completed ->
                        if (!completed) openedRanges += start
                    }
                },
            )
        val worker = Executors.newSingleThreadExecutor()
        try {
            worker.submit<Int> { source.readAt(0L, ByteArray(1), 0, 1) }.get(2, TimeUnit.SECONDS)
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
            while (source.qoeSnapshot().bufferedAheadBytes < TEST_BLOCK_BYTES * 3L - 1L &&
                System.nanoTime() < deadline
            ) {
                Thread.yield()
            }
            assertTrue(source.qoeSnapshot().bufferedAheadBytes >= TEST_BLOCK_BYTES * 3L - 1L)
            // An index/other-track read moves the prefetch window without consuming blocks 1 and 2.
            worker
                .submit<Int> { source.readAt(TEST_BLOCK_BYTES * 20L, ByteArray(1), 0, 1) }
                .get(2, TimeUnit.SECONDS)
            val bytes = ByteArray(16)
            assertEquals(
                bytes.size,
                worker
                    .submit<Int> { source.readAt(TEST_BLOCK_BYTES.toLong(), bytes, 0, bytes.size) }
                    .get(2, TimeUnit.SECONDS),
            )
            assertContentEquals(media.copyOfRange(TEST_BLOCK_BYTES, TEST_BLOCK_BYTES + bytes.size), bytes)
            assertEquals(1, openedRanges.count { it == TEST_BLOCK_BYTES.toLong() })
        } finally {
            source.close()
            worker.shutdownNow()
        }
    }

    @Test
    fun `extractor receives a prefetched prefix before the slow block tail arrives`() {
        verifyProgressivePrefetch(tailFails = false)
    }

    @Test
    fun `failed prefetched tail is not silently replaced after its prefix reached the extractor`() {
        verifyProgressivePrefetch(tailFails = true)
    }

    private fun verifyProgressivePrefetch(tailFails: Boolean) {
        val media = ByteArray(256) { it.toByte() }
        val tailBlocked = CountDownLatch(1)
        val releaseTail = CountDownLatch(1)
        val secondBlockRequests = AtomicInteger()
        val source =
            AndroidTransportMediaDataSource(
                uri = "https://example.invalid/video.mkv",
                protocol = YSourceProtocol.Https,
                headers = emptyMap(),
                blockSizeOverride = 64,
                createTransport = {
                    object : YMediaTransport {
                        override val supportedProtocols = setOf(YSourceProtocol.Https)
                        override val features = emptySet<YTransportFeature>()
                        private var cursor = 0
                        private var end = 0
                        private var slow = false

                        override suspend fun open(request: YMediaTransportRequest): YMediaTransportResponse {
                            val range = requireNotNull(request.range)
                            cursor = range.startInclusive.toInt()
                            end = minOf(range.endInclusive!!.toInt() + 1, media.size)
                            slow = cursor in 64 until 128
                            if (slow) secondBlockRequests.incrementAndGet()
                            return YMediaTransportResponse(
                                206,
                                media.size.toLong(),
                                YByteRange(cursor.toLong(), (end - 1).toLong()),
                                entityTag = "\"stable\"",
                            )
                        }

                        override suspend fun read(
                            destination: ByteArray,
                            offset: Int,
                            length: Int,
                        ): Int {
                            if (cursor >= end) return -1
                            if (slow && cursor >= 80) {
                                tailBlocked.countDown()
                                check(releaseTail.await(2, TimeUnit.SECONDS))
                                if (tailFails) throw IOException("Connection closed before range tail")
                            }
                            val count = minOf(length, end - cursor, if (slow && cursor == 64) 16 else length)
                            media.copyInto(destination, offset, cursor, cursor + count)
                            cursor += count
                            return count
                        }

                        override suspend fun close() = Unit
                    }
                },
            )
        val worker = Executors.newSingleThreadExecutor()
        try {
            assertEquals(1, worker.submit<Int> { source.readAt(0, ByteArray(1), 0, 1) }.get(1, TimeUnit.SECONDS))
            assertTrue(tailBlocked.await(1, TimeUnit.SECONDS))
            val prefix = ByteArray(8)
            assertEquals(8, worker.submit<Int> { source.readAt(64, prefix, 0, 8) }.get(1, TimeUnit.SECONDS))
            assertContentEquals(media.copyOfRange(64, 72), prefix)
            assertEquals(1L, releaseTail.count, "read must finish while the network tail is still blocked")
            releaseTail.countDown()
            val whole = ByteArray(64)
            val read = worker.submit<Int> { source.readAt(64, whole, 0, 64) }
            if (tailFails) {
                val failure = assertFailsWith<ExecutionException> { read.get(2, TimeUnit.SECONDS) }
                assertTrue(failure.cause is IOException)
                assertEquals(3, secondBlockRequests.get(), "only the original exchange and its two validated resumes")
            } else {
                assertEquals(64, read.get(1, TimeUnit.SECONDS))
                assertContentEquals(media.copyOfRange(64, 128), whole)
                assertEquals(1, secondBlockRequests.get(), "partial reads reuse the same exchange")
            }
        } finally {
            releaseTail.countDown()
            source.close()
            worker.shutdownNow()
        }
    }

    @Test
    fun `foreground timeout cancels blocking body read and remains a network failure`() {
        val source =
            AndroidTransportMediaDataSource(
                uri = "https://example.invalid/video.mkv",
                protocol = YSourceProtocol.Https,
                headers = emptyMap(),
                blockSizeOverride = 8,
                rangeReadBudgetMs = 150L,
                createTransport = {
                    object : YMediaTransport {
                        private val closed = CountDownLatch(1)
                        override val supportedProtocols = setOf(YSourceProtocol.Https)
                        override val features = emptySet<YTransportFeature>()

                        override suspend fun open(request: YMediaTransportRequest) =
                            YMediaTransportResponse(206, 8L, YByteRange(0L, 7L))

                        override suspend fun read(
                            destination: ByteArray,
                            offset: Int,
                            length: Int,
                        ): Int {
                            check(closed.await(2, TimeUnit.SECONDS))
                            return -1
                        }

                        override suspend fun close() {
                            closed.countDown()
                        }
                    }
                },
            )
        val worker = Executors.newSingleThreadExecutor()
        try {
            val failure =
                kotlin.test.assertFailsWith<java.util.concurrent.ExecutionException> {
                    worker.submit<Int> { source.readAt(0L, ByteArray(8), 0, 8) }.get(2, TimeUnit.SECONDS)
                }
            assertTrue(failure.cause is java.net.SocketTimeoutException, failure.cause.toString())
            assertTrue(isRecoverableMediaReadFailure(failure.cause))
            kotlin.test.assertFailsWith<java.net.SocketTimeoutException> { source.throwIfReadFailed() }
        } finally {
            source.close()
            worker.shutdownNow()
        }
    }

    @Test
    fun `short body without range end metadata cannot masquerade as EOF`() {
        val source =
            AndroidTransportMediaDataSource(
                uri = "https://example.invalid/video.mkv",
                protocol = YSourceProtocol.Https,
                headers = emptyMap(),
                blockSizeOverride = 8,
                createTransport = {
                    object : YMediaTransport {
                        override val supportedProtocols = setOf(YSourceProtocol.Https)
                        override val features = emptySet<YTransportFeature>()

                        override suspend fun open(request: YMediaTransportRequest) =
                            YMediaTransportResponse(206, 8L, YByteRange(0L))

                        override suspend fun read(
                            destination: ByteArray,
                            offset: Int,
                            length: Int,
                        ) = -1

                        override suspend fun close() = Unit
                    }
                },
            )
        val worker = Executors.newSingleThreadExecutor()
        try {
            val failure =
                kotlin.test.assertFailsWith<java.util.concurrent.ExecutionException> {
                    worker.submit<Int> { source.readAt(0L, ByteArray(8), 0, 8) }.get(2, TimeUnit.SECONDS)
                }
            assertTrue(isRecoverableMediaReadFailure(failure.cause))
            assertEquals("Random-access transport ended before the accepted block range", failure.cause?.message)
            kotlin.test.assertFails { source.throwIfReadFailed() }
        } finally {
            source.close()
            worker.shutdownNow()
        }
    }

    @Test
    fun `moving and nearly complete ranges survive the old fixed promotion deadline`() {
        assertTrue(shouldKeepTransportPrefetch(2_000, 100, 90, 100, 0))
        assertTrue(shouldKeepTransportPrefetch(35_000, 100, 90, 100, 0))
        assertFalse(shouldKeepTransportPrefetch(35_000, 100, 10, 100, 0))
        assertFalse(shouldKeepTransportPrefetch(5_000, 5_000, 90, 100, 0))
        assertFalse(shouldKeepTransportPrefetch(45_000, 100, 90, 100, 0))
    }

    @Test
    fun `prefetch concurrency follows link capacity and remaining playback time`() {
        assertEquals(2, transportPrefetchConcurrency(0, 10, 0))
        assertEquals(2, transportPrefetchConcurrency(20, 10, 0))
        assertEquals(4, transportPrefetchConcurrency(20, 10, 4_000_000))
        assertEquals(2, transportPrefetchConcurrency(20, 10, 9_000_000))
        assertEquals(2, transportPrefetchConcurrency(8, 10, 0))
    }

    @Test
    fun `a previously known size also starts the container tail probe`() {
        val media = ByteArray(TEST_BLOCK_BYTES * 8) { it.toByte() }
        val tailOpened = CountDownLatch(1)
        val tailLoads = AtomicInteger()
        val source =
            AndroidTransportMediaDataSource(
                uri = "https://example.invalid/video.mkv",
                protocol = YSourceProtocol.Https,
                headers = emptyMap(),
                createTransport = {
                    MemoryRangeTransport(media) { start, completed ->
                        if (!completed && start == TEST_BLOCK_BYTES.toLong() * 7L) {
                            tailLoads.incrementAndGet()
                            tailOpened.countDown()
                        }
                    }
                },
                blockSizeOverride = TEST_BLOCK_BYTES,
            )
        val worker = Executors.newSingleThreadExecutor()
        try {
            worker.submit<Int> { source.readAt(0L, ByteArray(1), 0, 1) }.get(2, TimeUnit.SECONDS)
            // The default forward window cannot reach this block; only getSize can start it.
            assertEquals(0, tailLoads.get())
            assertEquals(media.size.toLong(), worker.submit<Long> { source.getSize() }.get(2, TimeUnit.SECONDS))
            assertTrue(tailOpened.await(2, TimeUnit.SECONDS))
            worker.submit<Long> { source.getSize() }.get(2, TimeUnit.SECONDS)
            assertEquals(1, tailLoads.get())
        } finally {
            source.close()
            worker.shutdownNow()
        }
    }

    @Test
    fun `random access forwards credentials to every transport request`() {
        val media = ByteArray(128) { it.toByte() }
        val opened = CopyOnWriteArrayList<YMediaTransportRequest>()
        val credentials = YTransportCredentials.UsernamePassword("viewer", "secret", "media")
        val source =
            AndroidTransportMediaDataSource(
                uri = "smb://nas/videos/movie.mkv",
                protocol = YSourceProtocol.Smb,
                headers = emptyMap(),
                credentials = credentials,
                createTransport = { CapturingRangeTransport(media, opened) },
                blockSizeOverride = TEST_BLOCK_BYTES,
            )
        val worker = Executors.newSingleThreadExecutor()
        try {
            val output = ByteArray(8)
            assertEquals(8, worker.submit<Int> { source.readAt(0, output, 0, output.size) }.get(2, TimeUnit.SECONDS))
            assertTrue(opened.isNotEmpty())
            assertTrue(opened.all { it.credentials === credentials })
        } finally {
            source.close()
            worker.shutdownNow()
        }
    }

    @Test
    fun `sequential read starts the following range before the extractor requests it`() {
        val media = ByteArray(256) { index -> index.toByte() }
        val openedRanges = CopyOnWriteArrayList<Long>()
        val secondBlockOpened = CountDownLatch(1)
        val secondBlockCompleted = CountDownLatch(1)
        val thirdBlockOpened = CountDownLatch(1)
        val source =
            AndroidTransportMediaDataSource(
                uri = "https://example.invalid/video.mp4",
                protocol = YSourceProtocol.Https,
                headers = emptyMap(),
                createTransport = {
                    MemoryRangeTransport(media) { start, completed ->
                        if (!completed) {
                            openedRanges += start
                            if (start == TEST_BLOCK_BYTES.toLong()) secondBlockOpened.countDown()
                            if (start == TEST_BLOCK_BYTES.toLong() * 2L) thirdBlockOpened.countDown()
                        } else if (start == TEST_BLOCK_BYTES.toLong()) {
                            secondBlockCompleted.countDown()
                        }
                    }
                },
                blockSizeOverride = TEST_BLOCK_BYTES,
            )
        val worker = Executors.newSingleThreadExecutor()
        try {
            val first = ByteArray(16)
            assertEquals(16, worker.submit<Int> { source.readAt(0L, first, 0, first.size) }.get(2, TimeUnit.SECONDS))
            assertContentEquals(media.copyOfRange(0, 16), first)
            assertTrue(secondBlockOpened.await(2, TimeUnit.SECONDS))
            assertTrue(secondBlockCompleted.await(2, TimeUnit.SECONDS))
            assertTrue(thirdBlockOpened.await(2, TimeUnit.SECONDS))

            val second = ByteArray(16)
            assertEquals(
                16,
                worker
                    .submit<Int> {
                        source.readAt(TEST_BLOCK_BYTES.toLong(), second, 0, second.size)
                    }.get(2, TimeUnit.SECONDS),
            )
            assertContentEquals(media.copyOfRange(TEST_BLOCK_BYTES, TEST_BLOCK_BYTES + 16), second)
            assertEquals(1, openedRanges.count { it == TEST_BLOCK_BYTES.toLong() })
        } finally {
            source.close()
            worker.shutdownNow()
        }
    }

    @Test
    fun `size probe overlaps the final container index range`() {
        val media = ByteArray(TEST_BLOCK_BYTES * 6) { index -> index.toByte() }
        val tailStart = TEST_BLOCK_BYTES.toLong() * 5L
        val tailOpened = CountDownLatch(1)
        val source =
            AndroidTransportMediaDataSource(
                uri = "https://example.invalid/video.mkv",
                protocol = YSourceProtocol.Https,
                headers = emptyMap(),
                createTransport = {
                    MemoryRangeTransport(media) { start, completed ->
                        if (!completed && start == tailStart) tailOpened.countDown()
                    }
                },
                blockSizeOverride = TEST_BLOCK_BYTES,
            )
        val worker = Executors.newSingleThreadExecutor()
        try {
            assertEquals(media.size.toLong(), worker.submit<Long> { source.getSize() }.get(2, TimeUnit.SECONDS))
            assertTrue(tailOpened.await(2, TimeUnit.SECONDS))
        } finally {
            source.close()
            worker.shutdownNow()
        }
    }

    @Test
    fun `prefetch stops at the known end of the source`() {
        assertTrue(shouldPrefetchTransportBlock(blockIndex = 1L, blockSize = 64, knownSize = -1L))
        assertTrue(shouldPrefetchTransportBlock(blockIndex = 3L, blockSize = 64, knownSize = 256L))
        assertFalse(shouldPrefetchTransportBlock(blockIndex = 4L, blockSize = 64, knownSize = 256L))
    }

    @Test
    fun `foreground range promotes only queued speculative work`() {
        assertTrue(shouldPromoteTransportPrefetch(futureDone = false, executionStarted = false))
        assertFalse(shouldPromoteTransportPrefetch(futureDone = false, executionStarted = true))
        assertFalse(shouldPromoteTransportPrefetch(futureDone = true, executionStarted = true))
    }

    @Test
    fun `queued foreground promotion is included in qoe diagnostics`() {
        val media = ByteArray(TEST_BLOCK_BYTES * 16) { it.toByte() }
        val activePrefetches = CountDownLatch(transportPrefetchConcurrency(0L, 40_000_000L, 0L))
        val releasePrefetches = CountDownLatch(1)
        val source =
            AndroidTransportMediaDataSource(
                uri = "https://example.invalid/video.mkv",
                protocol = YSourceProtocol.Https,
                headers = emptyMap(),
                createTransport = {
                    SelectivelyBlockingRangeTransport(
                        media,
                        activePrefetches,
                        releasePrefetches,
                        MAX_TRANSPORT_PREFETCH_CONCURRENCY,
                    )
                },
                initialMediaBitRateBitsPerSecond = 40_000_000L,
                blockSizeOverride = TEST_BLOCK_BYTES,
                memoryLeaseOverride =
                    PlaybackMemoryPool(128L * 1024L * 1024L)
                        .acquire(PlaybackBufferKind.Transport, 128L * 1024L * 1024L),
            )
        val worker = Executors.newSingleThreadExecutor()
        try {
            source.updatePlaybackWindow(YTransportPlaybackWindow(bufferedUs = 2_000_000L, playing = true))
            assertEquals(1, worker.submit<Int> { source.readAt(0L, ByteArray(1), 0, 1) }.get(2, TimeUnit.SECONDS))
            assertTrue(activePrefetches.await(2, TimeUnit.SECONDS))
            assertEquals(
                1,
                worker
                    .submit<Int> {
                        val queuedBlock = MAX_TRANSPORT_PREFETCH_CONCURRENCY.toLong() + 2L
                        source.readAt(TEST_BLOCK_BYTES.toLong() * queuedBlock, ByteArray(1), 0, 1)
                    }.get(2, TimeUnit.SECONDS),
            )
            assertEquals(1L, source.qoeSnapshot().promotedPrefetchCount)
        } finally {
            source.close()
            releasePrefetches.countDown()
            worker.shutdownNow()
        }
    }

    @Test
    fun `remote media keeps a bounded twenty second prefetch window`() {
        assertEquals(
            24,
            transportPrefetchDepthBlocks(
                blockSize = 2 * 1024 * 1024,
                mediaBitRateBitsPerSecond = 37_932_765L,
            ),
        )
        assertEquals(
            20,
            transportPrefetchDepthBlocks(
                blockSize = 2 * 1024 * 1024,
                mediaBitRateBitsPerSecond = 15_221_411L,
            ),
        )
        assertEquals(
            12,
            transportPrefetchDepthBlocks(
                blockSize = 2 * 1024 * 1024,
                mediaBitRateBitsPerSecond = 9_045_792L,
            ),
        )
        assertEquals(
            2,
            transportPrefetchDepthBlocks(
                blockSize = 2 * 1024 * 1024,
                mediaBitRateBitsPerSecond = 0L,
            ),
        )
    }

    @Test
    fun `server bitrate sizes prefetch before extractor opens and missing track bitrate cannot erase it`() {
        val media = ByteArray(256)
        val pool = PlaybackMemoryPool(128L * 1024L * 1024L)
        val source =
            AndroidTransportMediaDataSource(
                uri = "https://example.invalid/video.mkv",
                protocol = YSourceProtocol.Https,
                headers = emptyMap(),
                createTransport = { MemoryRangeTransport(media) { _, _ -> } },
                initialMediaBitRateBitsPerSecond = 37_932_765L,
                blockSizeOverride = 2 * 1024 * 1024,
                memoryLeaseOverride = pool.acquire(PlaybackBufferKind.Transport, 128L * 1024L * 1024L),
                allowsSpeculativeWork = { true },
                refreshMemoryPressure = {},
            )
        try {
            assertEquals(24, source.qoeSnapshot().depthBlocks)
            source.setMediaBitRateBitsPerSecond(0L)
            assertEquals(24, source.qoeSnapshot().depthBlocks)
        } finally {
            source.close()
        }
    }

    @Test
    fun `a synchronous range wait exposes buffering state to the playback clock`() {
        val states = CopyOnWriteArrayList<Boolean>()
        val source =
            AndroidTransportMediaDataSource(
                uri = "https://example.invalid/video.mp4",
                protocol = YSourceProtocol.Https,
                headers = emptyMap(),
                createTransport = { MemoryRangeTransport(ByteArray(256)) { _, _ -> } },
                onBlockingReadStateChanged = states::add,
                blockSizeOverride = TEST_BLOCK_BYTES,
            )
        val worker = Executors.newSingleThreadExecutor()
        try {
            assertEquals(1, worker.submit<Int> { source.readAt(0L, ByteArray(1), 0, 1) }.get(2, TimeUnit.SECONDS))
            assertEquals(listOf(true, false), states.take(2))
        } finally {
            source.close()
            worker.shutdownNow()
        }
    }

    @Test
    fun `short extractor window changes retain active ranges and source close releases them`() {
        val media = ByteArray(TEST_BLOCK_BYTES * 8) { it.toByte() }
        val prefetchOpened = CountDownLatch(2)
        val prefetchClosed = CountDownLatch(1)
        val source =
            AndroidTransportMediaDataSource(
                uri = "https://example.invalid/video.mp4",
                protocol = YSourceProtocol.Https,
                headers = emptyMap(),
                createTransport = {
                    SelectivelyBlockingRangeTransport(media, prefetchOpened, prefetchClosed)
                },
                blockSizeOverride = TEST_BLOCK_BYTES,
            )
        val worker = Executors.newSingleThreadExecutor()
        try {
            assertEquals(1, worker.submit<Int> { source.readAt(0L, ByteArray(1), 0, 1) }.get(2, TimeUnit.SECONDS))
            assertTrue(prefetchOpened.await(2, TimeUnit.SECONDS))
            assertEquals(
                1,
                worker
                    .submit<Int> {
                        source.readAt(TEST_BLOCK_BYTES.toLong() * 6L, ByteArray(1), 0, 1)
                    }.get(2, TimeUnit.SECONDS),
            )
            assertEquals(1L, prefetchClosed.count)
        } finally {
            source.close()
            assertTrue(prefetchClosed.await(2, TimeUnit.SECONDS))
            worker.shutdownNow()
        }
    }

    @Test
    fun `alternating reads of a non interleaved file keep each run's read ahead`() {
        val media = ByteArray(TEST_BLOCK_BYTES * 32) { it.toByte() }
        val openedRanges = CopyOnWriteArrayList<Long>()
        val completedRanges = CopyOnWriteArrayList<Long>()
        val video = TEST_BLOCK_BYTES.toLong() * 2L
        val audio = TEST_BLOCK_BYTES.toLong() * 20L
        val audioNext = audio + TEST_BLOCK_BYTES
        val source =
            AndroidTransportMediaDataSource(
                uri = "https://example.invalid/video.mp4",
                protocol = YSourceProtocol.Https,
                headers = emptyMap(),
                createTransport = {
                    MemoryRangeTransport(media) { start, completed ->
                        if (completed) completedRanges += start else openedRanges += start
                    }
                },
                blockSizeOverride = TEST_BLOCK_BYTES,
            )
        val worker = Executors.newSingleThreadExecutor()

        fun read(position: Long) =
            assertEquals(1, worker.submit<Int> { source.readAt(position, ByteArray(1), 0, 1) }.get(2, TimeUnit.SECONDS))
        try {
            // The extractor goes back and forth between the video run and the audio run.
            read(video)
            read(audio)
            read(video)
            read(audio)
            // Until both runs have been returned to, a switch still drops the other run's blocks,
            // so the next audio block may have been fetched twice by now. Let that settle.
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
            var settledSinceNs = Long.MAX_VALUE
            while (System.nanoTime() - settledSinceNs < TimeUnit.MILLISECONDS.toNanos(100)) {
                assertTrue(System.nanoTime() < deadline, "audio read-ahead never settled: $openedRanges")
                val settled =
                    audioNext in completedRanges &&
                        completedRanges.count { it == audioNext } == openedRanges.count { it == audioNext }
                settledSinceNs = if (!settled) Long.MAX_VALUE else minOf(settledSinceNs, System.nanoTime())
                Thread.sleep(5)
            }

            // Reading video used to discard the audio block that had already arrived, so the next
            // audio read waited for the same bytes again.
            val audioNextOpens = openedRanges.count { it == audioNext }
            read(video)
            val synchronousLoads = source.qoeSnapshot().synchronousLoadCount
            read(audioNext)

            assertEquals(
                synchronousLoads,
                source.qoeSnapshot().synchronousLoadCount,
                "audio read waited: $openedRanges",
            )
            assertEquals(audioNextOpens, openedRanges.count { it == audioNext }, "audio fetched again: $openedRanges")
        } finally {
            source.close()
            worker.shutdownNow()
        }
    }

    @Test
    fun `foreground joins an in flight range instead of opening the same bytes again`() {
        // Larger than the 128 KiB startup slice: this exercises the former cancel/reopen branch.
        val blockBytes = 256 * 1024
        val media = ByteArray(blockBytes * 8) { it.toByte() }
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val joined = CountDownLatch(1)
        val opens = AtomicInteger()
        val source =
            AndroidTransportMediaDataSource(
                uri = "https://example.invalid/video.mp4",
                protocol = YSourceProtocol.Https,
                headers = emptyMap(),
                blockSizeOverride = blockBytes,
                onBlockingReadStateChanged = { blocked ->
                    if (blocked && started.count == 0L) joined.countDown()
                },
                createTransport = {
                    MemoryRangeTransport(media) { start, complete ->
                        if (!complete && start == blockBytes.toLong()) {
                            opens.incrementAndGet()
                            started.countDown()
                            check(release.await(5, TimeUnit.SECONDS))
                        }
                    }
                },
            )
        val worker = Executors.newSingleThreadExecutor()
        try {
            worker.submit<Int> { source.readAt(0L, ByteArray(1), 0, 1) }.get(2, TimeUnit.SECONDS)
            assertTrue(started.await(2, TimeUnit.SECONDS))
            val output = ByteArray(1)
            val read = worker.submit<Int> { source.readAt(blockBytes.toLong(), output, 0, 1) }
            assertTrue(joined.await(2, TimeUnit.SECONDS))
            release.countDown()
            assertEquals(1, read.get(2, TimeUnit.SECONDS))
            assertEquals(media[blockBytes], output.single())
            assertEquals(1, opens.get())
            assertEquals(1L, source.qoeSnapshot().hitCount)
            assertEquals(0L, source.qoeSnapshot().promotedPrefetchCount)
        } finally {
            release.countDown()
            source.close()
            worker.shutdownNow()
        }
    }

    @Test
    fun `blocked foreground read is observable while the range is still in flight`() {
        val media = ByteArray(TEST_BLOCK_BYTES * 4) { it.toByte() }
        val foregroundReadStarted = CountDownLatch(1)
        val releaseForegroundRead = CountDownLatch(1)
        val source =
            AndroidTransportMediaDataSource(
                uri = "https://example.invalid/video.mkv",
                protocol = YSourceProtocol.Https,
                headers = emptyMap(),
                createTransport = {
                    MemoryRangeTransport(media) { start, completed ->
                        if (!completed && start == 0L) {
                            foregroundReadStarted.countDown()
                            releaseForegroundRead.await(5, TimeUnit.SECONDS)
                        }
                    }
                },
                blockSizeOverride = TEST_BLOCK_BYTES,
            )
        val worker = Executors.newSingleThreadExecutor()
        val sampler = Executors.newSingleThreadExecutor()
        try {
            val read = worker.submit<Int> { source.readAt(0L, ByteArray(16), 0, 16) }
            assertTrue(foregroundReadStarted.await(2, TimeUnit.SECONDS))

            // readAt holds this instance's monitor for the whole fetch, and qoeSnapshot() is
            // refreshed on the MediaExtractor owner - the same thread that blocks - so neither can
            // report a stall while it happens. NativeDirect's pump reads this accessor directly, so
            // it must stay lock-free: the get() bound below is the assertion.
            val blockedMs =
                sampler.submit<Long> {
                    var value = source.blockedForegroundReadMs()
                    while (value == 0L) value = source.blockedForegroundReadMs()
                    value
                }
            assertTrue(blockedMs.get(2, TimeUnit.SECONDS) > 0L)

            releaseForegroundRead.countDown()
            assertEquals(16, read.get(5, TimeUnit.SECONDS))
            assertEquals(0L, source.blockedForegroundReadMs())
        } finally {
            releaseForegroundRead.countDown()
            source.close()
            sampler.shutdownNow()
            worker.shutdownNow()
        }
    }

    @Test
    fun `speculative prefetch backs off after fast host-unreachable failures instead of storming`() {
        val media = ByteArray(TEST_BLOCK_BYTES * 16) { it.toByte() }
        val clockNs =
            java.util.concurrent.atomic
                .AtomicLong(1_000_000_000L)
        val failPrefetch =
            java.util.concurrent.atomic
                .AtomicBoolean(true)
        val prefetchAttempts = AtomicInteger(0)
        val source =
            AndroidTransportMediaDataSource(
                uri = "https://example.invalid/video.mkv",
                protocol = YSourceProtocol.Https,
                headers = emptyMap(),
                blockSizeOverride = TEST_BLOCK_BYTES,
                rangeReadClock = clockNs::get,
                createTransport = {
                    object : YMediaTransport {
                        override val supportedProtocols = setOf(YSourceProtocol.Http, YSourceProtocol.Https)
                        override val features = setOf(YTransportFeature.ByteRange)
                        private var delegate: MemoryRangeTransport? = null

                        override suspend fun open(request: YMediaTransportRequest): YMediaTransportResponse {
                            val start = requireNotNull(request.range).startInclusive
                            if (start > 0L && failPrefetch.get()) {
                                prefetchAttempts.incrementAndGet()
                                throw UnknownHostException("dns offline")
                            }
                            val transport = MemoryRangeTransport(media) { _, _ -> }
                            delegate = transport
                            return transport.open(request)
                        }

                        override suspend fun read(
                            destination: ByteArray,
                            offset: Int,
                            length: Int,
                        ): Int = requireNotNull(delegate).read(destination, offset, length)

                        override suspend fun close() {
                            delegate?.close()
                        }
                    }
                },
            )
        val worker = Executors.newSingleThreadExecutor()
        try {
            worker.submit<Int> { source.readAt(0L, ByteArray(1), 0, 1) }.get(2, TimeUnit.SECONDS)
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(1)
            while (prefetchAttempts.get() == 0 && System.nanoTime() < deadline) {
                Thread.yield()
            }
            // Wait briefly for any already-queued prefetch tasks to bail out under backoff.
            Thread.sleep(150L)
            val attemptsDuringOutage = prefetchAttempts.get()
            // Without fast-failure backoff, retries + forward blocks fired dozens of requests.
            assertTrue(
                attemptsDuringOutage in 1..4,
                "Expected bounded prefetch attempts during DNS outage, got $attemptsDuringOutage",
            )
            // A subsequent foreground read while DNS is back clears backoff and allows prefetch again.
            failPrefetch.set(false)
            clockNs.addAndGet(TimeUnit.SECONDS.toNanos(10))
            assertEquals(
                1,
                worker
                    .submit<Int> { source.readAt(TEST_BLOCK_BYTES.toLong(), ByteArray(1), 0, 1) }
                    .get(2, TimeUnit.SECONDS),
            )
        } finally {
            source.close()
            worker.shutdownNow()
        }
    }
}

/** Request coordinates identify speculative work; foreground transports are intentionally no longer reused. */
private class SelectivelyBlockingRangeTransport(
    private val media: ByteArray,
    private val opened: CountDownLatch,
    private val closed: CountDownLatch,
    private val blockingBlockCount: Int = 2,
) : YMediaTransport {
    override val supportedProtocols = setOf(YSourceProtocol.Http, YSourceProtocol.Https)
    override val features = setOf(YTransportFeature.ByteRange)
    private var delegate: YMediaTransport? = null

    override suspend fun open(request: YMediaTransportRequest): YMediaTransportResponse {
        val start = requireNotNull(request.range).startInclusive
        val selected =
            if (start in TEST_BLOCK_BYTES.toLong()..TEST_BLOCK_BYTES.toLong() * blockingBlockCount) {
                BlockingPrefetchTransport(media, opened, closed)
            } else {
                MemoryRangeTransport(media) { _, _ -> }
            }
        delegate = selected
        return selected.open(request)
    }

    override suspend fun read(
        destination: ByteArray,
        offset: Int,
        length: Int,
    ): Int = requireNotNull(delegate).read(destination, offset, length)

    override suspend fun close() {
        delegate?.close()
    }
}

private class BlockingPrefetchTransport(
    private val media: ByteArray,
    private val opened: CountDownLatch,
    private val closed: CountDownLatch,
) : YMediaTransport {
    override val supportedProtocols = setOf(YSourceProtocol.Http, YSourceProtocol.Https)
    override val features = setOf(YTransportFeature.ByteRange)
    private var start = 0L
    private var end = 0L

    override suspend fun open(request: YMediaTransportRequest): YMediaTransportResponse {
        val range = requireNotNull(request.range)
        start = range.startInclusive
        end = minOf(range.endInclusive ?: media.lastIndex.toLong(), media.lastIndex.toLong())
        opened.countDown()
        return YMediaTransportResponse(
            statusCode = 206,
            contentLength = media.size.toLong(),
            acceptedRange = YByteRange(start, end),
        )
    }

    override suspend fun read(
        destination: ByteArray,
        offset: Int,
        length: Int,
    ): Int {
        closed.await(5, TimeUnit.SECONDS)
        return -1
    }

    override suspend fun close() {
        closed.countDown()
    }
}

private class MemoryRangeTransport(
    private val media: ByteArray,
    private val onRange: (start: Long, completed: Boolean) -> Unit,
) : YMediaTransport {
    override val supportedProtocols = setOf(YSourceProtocol.Http, YSourceProtocol.Https)
    override val features = setOf(YTransportFeature.ByteRange)
    private var start = 0
    private var endExclusive = 0
    private var position = 0

    override suspend fun open(request: YMediaTransportRequest): YMediaTransportResponse {
        val range = requireNotNull(request.range)
        start = range.startInclusive.toInt()
        position = start
        endExclusive = minOf((range.endInclusive ?: media.lastIndex.toLong()).toInt() + 1, media.size)
        onRange(start.toLong(), false)
        return YMediaTransportResponse(
            statusCode = 206,
            contentLength = media.size.toLong(),
            acceptedRange = YByteRange(start.toLong(), (endExclusive - 1).toLong()),
        )
    }

    override suspend fun read(
        destination: ByteArray,
        offset: Int,
        length: Int,
    ): Int {
        if (position >= endExclusive) return -1
        val count = minOf(length, endExclusive - position)
        media.copyInto(destination, offset, position, position + count)
        position += count
        if (position == endExclusive) onRange(start.toLong(), true)
        return count
    }

    override suspend fun close() = Unit
}

private class CapturingRangeTransport(
    private val media: ByteArray,
    private val opened: MutableList<YMediaTransportRequest>,
) : YMediaTransport {
    override val supportedProtocols = setOf(YSourceProtocol.Smb)
    override val features = setOf(YTransportFeature.ByteRange)
    private var position = 0
    private var endExclusive = 0

    override suspend fun open(request: YMediaTransportRequest): YMediaTransportResponse {
        opened += request
        val range = requireNotNull(request.range)
        position = range.startInclusive.toInt()
        endExclusive = minOf((range.endInclusive ?: media.lastIndex.toLong()).toInt() + 1, media.size)
        return YMediaTransportResponse(
            statusCode = 206,
            contentLength = media.size.toLong(),
            acceptedRange = YByteRange(position.toLong(), (endExclusive - 1).toLong()),
        )
    }

    override suspend fun read(
        destination: ByteArray,
        offset: Int,
        length: Int,
    ): Int {
        if (position >= endExclusive) return -1
        val count = minOf(length, endExclusive - position)
        media.copyInto(destination, offset, position, position + count)
        position += count
        return count
    }

    override suspend fun close() = Unit
}

private const val TEST_BLOCK_BYTES = 64
