package com.yfuse.core2.android

import com.yfuse.core2.network.YByteRange
import com.yfuse.core2.network.YMediaTransport
import com.yfuse.core2.network.YMediaTransportRequest
import com.yfuse.core2.network.YMediaTransportResponse
import com.yfuse.core2.network.YSourceProtocol
import com.yfuse.core2.network.YTransportFeature
import java.io.IOException
import java.util.concurrent.Callable
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * How long a read may take before the test calls it stuck. None of these tests time anything: a read
 * either finishes without the full block, which [TestRangeTransport] holds until the test lets it go,
 * or it waits on that hold and never finishes. The bound only has to tell those apart, so it is
 * generous enough that a loaded machine never decides the outcome.
 */
private const val READ_BOUND_SECONDS = 20L

/** Longer than [READ_BOUND_SECONDS], so a read that waited for the held block fails on its own bound. */
private const val FULL_BLOCK_HOLD_SECONDS = 60L

/** Runs [read] on this worker and returns its result, failing if it has not finished in [READ_BOUND_SECONDS]. */
private fun <T> ExecutorService.await(read: () -> T): T =
    submit(Callable(read)).get(READ_BOUND_SECONDS, TimeUnit.SECONDS)

class AndroidTransportStartupAndResumeTest {
    @Test
    fun `continuous proxy startup reads the next block in one exchange and serves its received prefix`() =
        verifyContinuousProxyStartup("\"version-a\"")

    @Test
    fun `continuous proxy startup without a validator needs only one exchange for the next block`() =
        verifyContinuousProxyStartup(null)

    @Test
    fun `sequential startup keeps the next block queued when foreground slices bypass a busy worker`() =
        verifyContinuousProxyStartup(null, queuePrefetch = true)

    private fun verifyContinuousProxyStartup(
        entityTag: String?,
        queuePrefetch: Boolean = false,
    ) {
        val blockBytes = 2 * 1024 * 1024
        val media = ByteArray(blockBytes * 3) { (it % 251).toByte() }
        val requests = CopyOnWriteArrayList<YMediaTransportRequest>()
        val nextBlock = YByteRange(blockBytes.toLong(), 2L * blockBytes - 1)
        val nextBlockOpened = CountDownLatch(1)
        val suffixHeld = CountDownLatch(1)
        val finishNextBlock = CountDownLatch(1)
        val allowPrefetch = CountDownLatch(if (queuePrefetch) 1 else 0)
        val prefetchExecutor =
            if (queuePrefetch) {
                // Keep all speculative reads queued until foreground slices reach the boundary.
                Executors.newSingleThreadExecutor().also { executor ->
                    executor.execute { check(allowPrefetch.await(FULL_BLOCK_HOLD_SECONDS, TimeUnit.SECONDS)) }
                }
            } else {
                createTransportPrefetchExecutor()
            }
        val source =
            AndroidTransportMediaDataSource(
                prefetchExecutor = prefetchExecutor,
                uri = "https://example.invalid/movie",
                protocol = YSourceProtocol.Https,
                headers = emptyMap(),
                prioritizeStartupReads = true,
                memoryLeaseOverride =
                    PlaybackMemoryPool(64L * 1024 * 1024).acquire(
                        PlaybackBufferKind.Transport,
                        64L * 1024 * 1024,
                    ),
                allowsSpeculativeWork = { true },
                refreshMemoryPressure = {},
                createTransport = {
                    TestRangeTransport(
                        media,
                        requests,
                        entityTag = entityTag,
                        maxReadBytes = 64 * 1024,
                        beforeRead = { position ->
                            if (position in blockBytes + 128 * 1024 until blockBytes * 2) {
                                suffixHeld.countDown()
                                check(finishNextBlock.await(FULL_BLOCK_HOLD_SECONDS, TimeUnit.SECONDS))
                            }
                        },
                    ) { range -> if (range == nextBlock) nextBlockOpened.countDown() }
                },
            )
        val worker = Executors.newSingleThreadExecutor()
        try {
            val chunk = ByteArray(64 * 1024)
            worker.await {
                for (position in 0 until blockBytes step chunk.size) {
                    assertEquals(chunk.size, source.readAt(position.toLong(), chunk, 0, chunk.size))
                    assertContentEquals(media.copyOfRange(position, position + chunk.size), chunk)
                }
            }
            allowPrefetch.countDown()
            assertTrue(
                nextBlockOpened.await(2, TimeUnit.SECONDS),
                "Sequential startup must open the following block once",
            )
            assertTrue(
                suffixHeld.await(2, TimeUnit.SECONDS),
                "The fixture must hold the rest of the response after its prefix",
            )
            if (entityTag == null) finishNextBlock.countDown()
            assertEquals(chunk.size, worker.await { source.readAt(blockBytes.toLong(), chunk, 0, chunk.size) })
            assertContentEquals(media.copyOfRange(blockBytes, blockBytes + chunk.size), chunk)
            finishNextBlock.countDown()
            val full = ByteArray(blockBytes)
            assertEquals(blockBytes, worker.await { source.readAt(blockBytes.toLong(), full, 0, full.size) })
            assertContentEquals(media.copyOfRange(blockBytes, 2 * blockBytes), full)
            val nextRanges = requests.mapNotNull { it.range }.filter { it.startInclusive == nextBlock.startInclusive }
            assertEquals(listOf(nextBlock), nextRanges)
        } finally {
            allowPrefetch.countDown()
            finishNextBlock.countDown()
            source.close()
            worker.shutdownNow()
        }
    }

    @Test
    fun `proxy startup reads only the demanded block until playback begins`() {
        val blockBytes = 2 * 1024 * 1024
        val media = ByteArray(blockBytes * 6) { it.toByte() }
        val requests = CopyOnWriteArrayList<YMediaTransportRequest>()
        val releaseBlocks = CountDownLatch(1)
        val currentBlockOpened = CountDownLatch(1)
        val forwardBlockOpened = CountDownLatch(1)
        val allowsSpeculativeWork = AtomicBoolean(false)
        val source =
            AndroidTransportMediaDataSource(
                uri = "https://example.invalid/video.mkv",
                protocol = YSourceProtocol.Https,
                headers = emptyMap(),
                prioritizeStartupReads = true,
                memoryLeaseOverride =
                    PlaybackMemoryPool(64L * 1024 * 1024)
                        .acquire(PlaybackBufferKind.Transport, 64L * 1024 * 1024),
                allowsSpeculativeWork = allowsSpeculativeWork::get,
                refreshMemoryPressure = {},
                createTransport = {
                    TestRangeTransport(media, requests, fullBlockRelease = releaseBlocks) { range ->
                        if (range == YByteRange(0L, blockBytes - 1L)) currentBlockOpened.countDown()
                        if (range.startInclusive == blockBytes.toLong()) forwardBlockOpened.countDown()
                    }
                },
            )
        val worker = Executors.newSingleThreadExecutor()
        try {
            assertEquals(media.size.toLong(), worker.await { source.getSize() })
            assertEquals(1, worker.await { source.readAt(0L, ByteArray(1), 0, 1) })
            // Pressure drops the cached slice before the second foreground demand, so both reads
            // request only that short range; neither may start a speculative full block.
            assertEquals(List(2) { YByteRange(0L, 128 * 1024L - 1L) }, requests.map { it.range })
            assertEquals(1L, currentBlockOpened.count)
            // Admission resumes independently of the process-wide heap and other tests' leases.
            allowsSpeculativeWork.set(true)
            assertEquals(1, worker.await { source.readAt(0L, ByteArray(1), 0, 1) })
            assertTrue(currentBlockOpened.await(2, TimeUnit.SECONDS))
            assertTrue(requests.all { it.range?.startInclusive == 0L })
            source.updatePlaybackWindow(YTransportPlaybackWindow(playing = true, bufferedUs = 3_000_000L))
            assertEquals(1, worker.await { source.readAt(1L, ByteArray(1), 0, 1) })
            assertTrue(forwardBlockOpened.await(2, TimeUnit.SECONDS))
        } finally {
            releaseBlocks.countDown()
            source.close()
            worker.shutdownNow()
        }
    }

    @Test
    fun `release and supersession are not retried as transient network failures`() {
        assertTrue(isRecoverableMediaReadFailure(AndroidProbeAbortedException("deadline")))
        for (reason in listOf("released", "superseded")) {
            val cancellation = AndroidProbeAbortedException(reason)
            assertFalse(isRecoverableMediaReadFailure(cancellation))
            assertFalse(isRecoverableMediaReadFailure(IOException("read cancelled", cancellation)))
        }
    }

    @Test
    fun `metadata reads beyond the first slice do not wait for a full speculative block`() {
        val media = ByteArray(4 * 1024 * 1024) { it.toByte() }
        val requests = CopyOnWriteArrayList<YMediaTransportRequest>()
        val release = CountDownLatch(1)
        val source =
            AndroidTransportMediaDataSource(
                uri = "https://example.invalid/video.mkv",
                protocol = YSourceProtocol.Https,
                headers = emptyMap(),
                createTransport = { TestRangeTransport(media, requests, fullBlockRelease = release) },
            )
        val worker = Executors.newSingleThreadExecutor()
        try {
            for (position in listOf(0L, 128 * 1024L, 256 * 1024L)) {
                val output = ByteArray(16)
                // The full block stays held by the release latch until `finally`, so a read that waited
                // for it never returns.
                assertEquals(16, worker.await { source.readAt(position, output, 0, 16) })
                assertContentEquals(media.copyOfRange(position.toInt(), position.toInt() + 16), output)
            }
        } finally {
            release.countDown()
            source.close()
            worker.shutdownNow()
        }
    }

    @Test
    fun `cold seek after reading the header bypasses an unfinished full block prefetch`() {
        val blockBytes = 2 * 1024 * 1024
        val media = ByteArray(blockBytes * 8) { it.toByte() }
        val requests = CopyOnWriteArrayList<YMediaTransportRequest>()
        val releaseFullBlocks = CountDownLatch(1)
        val source =
            AndroidTransportMediaDataSource(
                uri = "https://example.invalid/video.mp4",
                protocol = YSourceProtocol.Https,
                headers = emptyMap(),
                initialMediaBitRateBitsPerSecond = 40_000_000L,
                createTransport = { TestRangeTransport(media, requests, fullBlockRelease = releaseFullBlocks) },
            )
        val worker = Executors.newSingleThreadExecutor()
        try {
            assertEquals(1, worker.await { source.readAt(0L, ByteArray(1), 0, 1) })
            val position = blockBytes * 3L + 37L
            val output = ByteArray(16)
            assertEquals(16, worker.await { source.readAt(position, output, 0, 16) })
            assertContentEquals(media.copyOfRange(position.toInt(), position.toInt() + 16), output)
            assertTrue(requests.any { it.range == YByteRange(position, position + 128 * 1024L - 1L) })
        } finally {
            releaseFullBlocks.countDown()
            source.close()
            worker.shutdownNow()
        }
    }

    @Test
    fun `unknown length probe returns without downloading the full first block`() {
        verifyStartupRead(position = 0L, probeSize = true)
    }

    @Test
    fun `first cold read at a resume position does not download preceding block bytes`() {
        verifyStartupRead(position = 1024L * 1024L + 37L, probeSize = false)
    }

    private fun verifyStartupRead(
        position: Long,
        probeSize: Boolean,
    ) {
        val media = ByteArray(2 * 1024 * 1024) { it.toByte() }
        val requests = CopyOnWriteArrayList<YMediaTransportRequest>()
        val releaseFullBlock = CountDownLatch(1)
        val source =
            AndroidTransportMediaDataSource(
                uri = "https://example.invalid/video.mp4",
                protocol = YSourceProtocol.Https,
                headers = emptyMap(),
                createTransport = { TestRangeTransport(media, requests, fullBlockRelease = releaseFullBlock) },
            )
        val worker = Executors.newSingleThreadExecutor()
        try {
            val output = ByteArray(16)
            if (probeSize) {
                assertEquals(media.size.toLong(), worker.await { source.getSize() })
            } else {
                assertEquals(16, worker.await { source.readAt(position, output, 0, 16) })
                assertContentEquals(media.copyOfRange(position.toInt(), position.toInt() + 16), output)
            }
            val initial = requests.first { it.range?.startInclusive == position }
            assertEquals(position + 128 * 1024L - 1, initial.range?.endInclusive)
            // Allow the background full block now, then cross the end of the startup slice.
            releaseFullBlock.countDown()
            val next = position + 128 * 1024L
            assertEquals(16, worker.await { source.readAt(next, output, 0, 16) })
            assertContentEquals(media.copyOfRange(next.toInt(), next.toInt() + 16), output)
        } finally {
            releaseFullBlock.countDown()
            source.close()
            worker.shutdownNow()
        }
    }

    @Test
    fun `retry resumes only remaining bytes under the same strong entity tag`() {
        verifyRetry(entityTag = "\"version-a\"", changedTag = false, expectedStarts = listOf(0L, 48L))
    }

    @Test
    fun `retry without a strong validator restarts the entire block`() {
        verifyRetry(entityTag = null, changedTag = false, expectedStarts = listOf(0L, 0L))
        verifyRetry(entityTag = "W/\"version-a\"", changedTag = false, expectedStarts = listOf(0L, 0L))
    }

    @Test
    fun `changed entity after a partial response cannot splice different versions`() {
        verifyRetry(entityTag = "\"version-a\"", changedTag = true, expectedStarts = listOf(0L, 48L))
    }

    private fun verifyRetry(
        entityTag: String?,
        changedTag: Boolean,
        expectedStarts: List<Long>,
    ) {
        val media = ByteArray(64) { (it + 19).toByte() }
        val requests = CopyOnWriteArrayList<YMediaTransportRequest>()
        val source =
            AndroidTransportMediaDataSource(
                uri = "https://example.invalid/video.mp4",
                protocol = YSourceProtocol.Https,
                headers = emptyMap(),
                blockSizeOverride = 64,
                createTransport = {
                    TestRangeTransport(
                        media,
                        requests,
                        entityTag,
                        failFirstAfter = 48,
                        changedTag = changedTag,
                    )
                },
            )
        val worker = Executors.newSingleThreadExecutor()
        try {
            if (changedTag) {
                val failure =
                    assertFailsWith<java.util.concurrent.ExecutionException> {
                        worker.await { source.getSize() }
                    }
                assertTrue(
                    failure.cause
                        ?.message
                        .orEmpty()
                        .contains("representation changed"),
                )
            } else {
                assertEquals(64L, worker.await { source.getSize() })
                val output = ByteArray(64)
                assertEquals(64, worker.await { source.readAt(0L, output, 0, 64) })
                assertContentEquals(media, output)
            }
            assertEquals(expectedStarts, requests.map { it.range?.startInclusive })
            val expectedValidator = entityTag?.takeIf { it.startsWith('"') }
            assertEquals(expectedValidator, requests.last().headers["If-Range"])
        } finally {
            source.close()
            worker.shutdownNow()
        }
    }
}

private class TestRangeTransport(
    private val media: ByteArray,
    private val requests: MutableList<YMediaTransportRequest>,
    private val entityTag: String? = "\"version-a\"",
    private val failFirstAfter: Int? = null,
    private val changedTag: Boolean = false,
    private val fullBlockRelease: CountDownLatch? = null,
    private val maxReadBytes: Int = Int.MAX_VALUE,
    private val beforeRead: (Int) -> Unit = {},
    private val opened: (YByteRange) -> Unit = {},
) : YMediaTransport {
    override val supportedProtocols = setOf(YSourceProtocol.Https)
    override val features = setOf(YTransportFeature.ByteRange)
    private var attempt = 0
    private var position = 0
    private var endExclusive = 0
    private var fullBlock = false

    override suspend fun open(request: YMediaTransportRequest): YMediaTransportResponse {
        val range = checkNotNull(request.range)
        position = range.startInclusive.toInt()
        endExclusive = minOf(checkNotNull(range.endInclusive).toInt() + 1, media.size)
        if (position >= endExclusive) throw IOException("Outside media")
        requests.add(request)
        opened(range)
        attempt++
        fullBlock = endExclusive - position >= 2 * 1024 * 1024
        return YMediaTransportResponse(
            statusCode = 206,
            contentLength = media.size.toLong(),
            acceptedRange = YByteRange(position.toLong(), endExclusive - 1L),
            entityTag = if (changedTag && attempt > 1) "\"version-b\"" else entityTag,
        )
    }

    override suspend fun read(
        destination: ByteArray,
        offset: Int,
        length: Int,
    ): Int {
        beforeRead(position)
        if (fullBlock && fullBlockRelease != null) {
            check(fullBlockRelease.await(FULL_BLOCK_HOLD_SECONDS, TimeUnit.SECONDS))
        }
        if (position == endExclusive) return -1
        if (attempt == 1 &&
            failFirstAfter != null &&
            position >= failFirstAfter
        ) {
            throw IOException("Injected disconnection")
        }
        val end = if (attempt == 1 && failFirstAfter != null) minOf(endExclusive, failFirstAfter) else endExclusive
        val count = minOf(length, end - position, maxReadBytes)
        media.copyInto(destination, offset, position, position + count)
        position += count
        return count
    }

    override suspend fun close() = Unit
}
