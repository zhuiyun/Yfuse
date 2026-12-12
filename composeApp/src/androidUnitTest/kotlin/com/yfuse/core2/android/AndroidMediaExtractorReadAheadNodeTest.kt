package com.yfuse.core2.android

import android.media.MediaFormat
import com.yfuse.core2.api.YMediaItem
import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Queue policy for the node that keeps MediaExtractor off the NativeDirect codec/render pump.
 *
 * The fake extractor stands in for MediaExtractor, which a JVM unit test cannot drive. Everything
 * asserted here is the part the pump depends on: the watermark that bounds memory, per-track
 * backpressure, seek invalidation, end-of-input ordering, and reuse of the staging buffer.
 */
class AndroidMediaExtractorReadAheadNodeTest {
    @Test
    fun `timestamp coverage intersects required tracks and moves past consumed packets`() {
        val node = AndroidMediaExtractorReadAheadNode(FakeExtractorSource(10, 100_000L, true))
        try {
            node.open(SOURCE)
            node.selectTracks(setOf(VIDEO_TRACK, AUDIO_TRACK))
            node.awaitQueued(10)
            assertEquals(100_000L, node.snapshot().bufferedFromUs)
            assertEquals(800_000L, node.snapshot().bufferedThroughUs)
            node.pollSample() // Remove video PTS 0; its first retained PTS is now 200 ms.
            assertEquals(200_000L, node.snapshot().bufferedFromUs)
            assertEquals(800_000L, node.snapshot().bufferedThroughUs)
        } finally {
            node.close()
        }
    }

    @Test
    fun `cached seek retains keyframe and reordered frames without waiting for blocked tail`() {
        val blocked = CountDownLatch(1)
        val unblock = CountDownLatch(1)
        val base = FakeExtractorSource(14, 100_000L)
        val reads = AtomicInteger()
        val source =
            object : YPlatformExtractorSource by base {
                override fun readSample(target: ByteBuffer): YExtractorSample? {
                    val index = reads.getAndIncrement()
                    if (index == 12) {
                        blocked.countDown()
                        check(unblock.await(5, TimeUnit.SECONDS))
                    }
                    return base.readSample(target)?.let {
                        it.copy(
                            flags = if (index % 4 == 0) 1 else 0,
                            presentationTimeUs = if (index == 5) 350_000L else it.presentationTimeUs,
                        )
                    }
                }
            }
        val node = AndroidMediaExtractorReadAheadNode(source)
        try {
            node.open(SOURCE)
            node.selectTracks(setOf(VIDEO_TRACK))
            assertTrue(blocked.await(2, TimeUnit.SECONDS))
            val stale = (node.pollSample() as YQueuedExtractorResult.Sample).value
            assertTrue(node.seekBuffered(600_000L, VIDEO_TRACK).hit)
            node.returnSample(stale)
            assertEquals(400_000L, (node.pollSample() as YQueuedExtractorResult.Sample).value.presentationTimeUs)
            // A reordered frame following the keyframe must not be discarded by PTS trimming.
            assertEquals(350_000L, (node.pollSample() as YQueuedExtractorResult.Sample).value.presentationTimeUs)
            assertEquals(0L, base.lastSeekUs)
            unblock.countDown()
            node.awaitQueued(8)
            val remaining = mutableListOf<Long>()
            repeat(8) { remaining += (node.pollSample() as YQueuedExtractorResult.Sample).value.presentationTimeUs }
            assertEquals((6L..13L).map { it * 100_000L }, remaining)
        } finally {
            unblock.countDown()
            node.close()
        }
    }

    @Test
    fun `buffered seek reuses a consumed video sync packet but never crosses a source reset`() {
        val base = FakeExtractorSource(12, 100_000L, true)
        val source =
            object : YPlatformExtractorSource by base {
                override fun readSample(target: ByteBuffer) =
                    base.readSample(target)?.let {
                        it.copy(flags = if (it.presentationTimeUs == 0L) 1 else 0)
                    }
            }
        val node = AndroidMediaExtractorReadAheadNode(source)
        try {
            node.open(SOURCE)
            node.selectTracks(setOf(VIDEO_TRACK, AUDIO_TRACK))
            node.awaitQueued(12)
            repeat(3) {
                val sample = (node.pollSample() as YQueuedExtractorResult.Sample).value
                node.acceptedSample(sample)
            }
            assertEquals(BufferedSeekResult("hit", 0L), node.seekBuffered(800_000L, VIDEO_TRACK, AUDIO_TRACK))
            val restored = (node.pollSample() as YQueuedExtractorResult.Sample).value
            assertEquals(0L, restored.presentationTimeUs)
            node.acceptedSample(restored)
            node.seekTo(400_000L)
            node.awaitQueued(8)
            assertEquals("missing_sync", node.seekBuffered(800_000L, VIDEO_TRACK).reason)
        } finally {
            node.close()
        }
    }

    @Test
    fun `forward seek keeps the audio prefix and video GOP for a following rewind`() {
        val base = FakeExtractorSource(40, 100_000L, true)
        val source =
            object : YPlatformExtractorSource by base {
                override fun readSample(target: ByteBuffer) =
                    base.readSample(target)?.let {
                        it.copy(flags = if (it.presentationTimeUs % 2_000_000L == 0L) 1 else 0)
                    }
            }
        val node = AndroidMediaExtractorReadAheadNode(source)
        try {
            node.open(SOURCE)
            node.configureBufferPlan(5_000_000L, 8L * 1024 * 1024)
            node.selectTracks(setOf(VIDEO_TRACK, AUDIO_TRACK))
            node.awaitQueued(40)
            repeat(12) { node.acceptedSample((node.pollSample() as YQueuedExtractorResult.Sample).value) }
            assertTrue(node.seekBuffered(2_800_000L, VIDEO_TRACK, AUDIO_TRACK).hit)
            repeat(4) { node.acceptedSample((node.pollSample() as YQueuedExtractorResult.Sample).value) }
            val tail = node.snapshot().bufferedThroughUs
            assertEquals(BufferedSeekResult("hit", 0L), node.seekBuffered(1_000_000L, VIDEO_TRACK, AUDIO_TRACK))
            assertEquals(tail, node.snapshot().bufferedThroughUs)
            val replay = mutableListOf<YExtractorSample>()
            repeat(
                node.snapshot().queuedSamples,
            ) { replay += (node.pollSample() as YQueuedExtractorResult.Sample).value }
            assertEquals(
                (0..38 step 2).map {
                    it * 100_000L
                },
                replay.filter { it.trackIndex == VIDEO_TRACK }.map { it.presentationTimeUs },
            )
            assertEquals(
                (9..39 step 2).map {
                    it * 100_000L
                },
                replay.filter { it.trackIndex == AUDIO_TRACK }.map { it.presentationTimeUs },
            )
            assertEquals(0L, base.lastSeekUs)
        } finally {
            node.close()
        }
    }

    @Test
    fun `cached seek requires retained sync frame and coverage on every media track`() {
        val base = FakeExtractorSource(10, 100_000L, true)
        val source =
            object : YPlatformExtractorSource by base {
                override fun readSample(target: ByteBuffer) = base.readSample(target)?.copy(flags = 0)
            }
        val node = AndroidMediaExtractorReadAheadNode(source)
        try {
            node.open(SOURCE)
            node.selectTracks(setOf(VIDEO_TRACK, AUDIO_TRACK))
            node.awaitQueued(10)
            assertFalse(node.seekBuffered(500_000L, VIDEO_TRACK).hit)
            assertFalse(node.seekBuffered(900_000L, null).hit) // video ends at 800 ms
            assertEquals(10, node.snapshot().queuedSamples)
        } finally {
            node.close()
        }
    }

    @Test
    fun `seek budget aborts continuously active source and owner retires before reopen`() {
        val aborted = CountDownLatch(1)
        val base = FakeExtractorSource(10, 100_000L)
        val source =
            object : YPlatformExtractorSource by base {
                override fun seekTo(positionUs: Long) {
                    check(aborted.await(5, TimeUnit.SECONDS))
                }

                override fun abortPendingReads() {
                    aborted.countDown()
                }
            }
        val node = AndroidMediaExtractorReadAheadNode(source, seekTimeoutMs = 50L)
        try {
            node.open(SOURCE)
            node.selectTracks(setOf(VIDEO_TRACK), startReadAhead = false)
            val failure =
                kotlin.test.assertFailsWith<com.yfuse.core2.api.YPlaybackException> {
                    node.seekTo(60_000_000L)
                }
            assertEquals(com.yfuse.core2.api.YPlaybackFailureCategory.SeekTimeout, failure.category)
            assertEquals(com.yfuse.core2.api.YPlaybackFailureStage.Seek, failure.stage)
            assertEquals(
                com.yfuse.core2.recovery.YPlaybackRecoveryAction.FallbackToEnhanced,
                com.yfuse.core2.recovery.YPlaybackRecoveryPolicy.decide(
                    com.yfuse.core2.recovery.YPlaybackRecoveryContext(
                        route = com.yfuse.core2.api.YPlaybackRoute.NativeDirect,
                        category = failure.category,
                        sameRouteAttempts = 0,
                        protectedContent = false,
                    ),
                ),
            )
            assertEquals(0L, aborted.count)
            kotlin.test.assertFailsWith<IllegalStateException> { node.open(SOURCE) }
            node.release()
            assertTrue(base.released)
            node.open(SOURCE)
        } finally {
            node.close()
        }
    }

    @Test
    fun `seek timeout while blocked on remote read classifies as network failure`() {
        val aborted = CountDownLatch(1)
        val base = FakeExtractorSource(10, 100_000L)
        val source =
            object : YPlatformExtractorSource by base {
                override fun blockedForegroundReadMs(): Long = 9_500L

                override fun seekTo(positionUs: Long) {
                    check(aborted.await(5, TimeUnit.SECONDS))
                }

                override fun abortPendingReads() {
                    aborted.countDown()
                }
            }
        val node = AndroidMediaExtractorReadAheadNode(source, seekTimeoutMs = 50L)
        try {
            node.open(SOURCE)
            node.selectTracks(setOf(VIDEO_TRACK), startReadAhead = false)
            val failure =
                kotlin.test.assertFailsWith<com.yfuse.core2.api.YPlaybackException> {
                    node.seekTo(60_000_000L)
                }
            assertEquals(com.yfuse.core2.api.YPlaybackFailureCategory.Network, failure.category)
            assertEquals(com.yfuse.core2.api.YPlaybackFailureStage.Seek, failure.stage)
        } finally {
            node.close()
        }
    }

    @Test
    fun `timed out seek detaches without waiting and releases exactly once on its original owner`() {
        val finishSeek = CountDownLatch(1)
        val released = CountDownLatch(1)
        val releases = AtomicInteger()
        val seekOwner = AtomicReference<Thread>()
        val releaseOwner = AtomicReference<Thread>()
        val source =
            object : YPlatformExtractorSource by FakeExtractorSource(10, 100_000L) {
                override fun seekTo(positionUs: Long) {
                    seekOwner.set(Thread.currentThread())
                    check(finishSeek.await(5, TimeUnit.SECONDS))
                }

                override fun release() {
                    releaseOwner.set(Thread.currentThread())
                    releases.incrementAndGet()
                    released.countDown()
                }
            }
        val pool = PlaybackMemoryPool(64L * 1024 * 1024)
        val lease = pool.acquire(PlaybackBufferKind.Demux, MAXIMUM_PLAYBACK_DEMUX_BYTES)
        val node = AndroidMediaExtractorReadAheadNode(source, seekTimeoutMs = 200L) { lease }
        val caller = Executors.newSingleThreadExecutor()
        try {
            node.open(SOURCE)
            node.selectTracks(setOf(VIDEO_TRACK), startReadAhead = false)
            assertFalse(node.retireAfterSeekTimeout())
            assertFailsWith<com.yfuse.core2.api.YPlaybackException> { node.seekTo(6_516_170_000L) }
            caller
                .submit {
                    assertTrue(node.retireAfterSeekTimeout())
                    assertTrue(node.retireAfterSeekTimeout())
                    node.release()
                    node.close()
                }.get(1, TimeUnit.SECONDS)
            assertTrue(node.retiredAfterSeekTimeout)
            assertEquals(0L, lease.limitBytes)
            assertEquals(0, releases.get())
            assertFailsWith<IllegalStateException> { node.open(SOURCE) }
            finishSeek.countDown()
            assertTrue(released.await(2, TimeUnit.SECONDS))
            val owner = checkNotNull(seekOwner.get())
            assertSame(owner, releaseOwner.get())
            owner.join(2_000L)
            assertFalse(owner.isAlive)
            assertEquals(1, releases.get())
            assertEquals(0, node.snapshot().queuedSamples)
            assertFailsWith<IllegalStateException> { node.open(SOURCE) }
        } finally {
            finishSeek.countDown()
            caller.shutdownNow()
            node.close()
        }
    }

    @Test
    fun `a seek timed out behind a remote read never runs after retirement`() {
        val reading = CountDownLatch(1)
        val finishRead = CountDownLatch(1)
        val released = CountDownLatch(1)
        val seeks = AtomicInteger()
        val source =
            object : YPlatformExtractorSource by FakeExtractorSource(10, 100_000L) {
                override fun readSample(target: ByteBuffer): YExtractorSample? {
                    reading.countDown()
                    check(finishRead.await(5, TimeUnit.SECONDS))
                    return null
                }

                override fun blockedForegroundReadMs(): Long = 500L

                override fun seekTo(positionUs: Long) {
                    seeks.incrementAndGet()
                }

                override fun release() = released.countDown()
            }
        val node = AndroidMediaExtractorReadAheadNode(source, seekTimeoutMs = 50L)
        try {
            node.open(SOURCE)
            node.selectTracks(setOf(VIDEO_TRACK))
            assertTrue(reading.await(2, TimeUnit.SECONDS))
            val failure = assertFailsWith<com.yfuse.core2.api.YPlaybackException> { node.seekTo(8_000_000L) }
            assertEquals(com.yfuse.core2.api.YPlaybackFailureCategory.Network, failure.category)
            assertTrue(node.retireAfterSeekTimeout())
            assertEquals(1L, released.count)
            finishRead.countDown()
            assertTrue(released.await(2, TimeUnit.SECONDS))
            assertEquals(0, seeks.get())
            assertEquals(0, node.snapshot().queuedSamples)
        } finally {
            finishRead.countDown()
            node.close()
        }
    }

    @Test
    fun `final player release wakes a pending seek while ordinary read cancellation preserves the wait`() {
        val started = CountDownLatch(1)
        val finishSeek = CountDownLatch(1)
        val released = CountDownLatch(1)
        val source =
            object : YPlatformExtractorSource by FakeExtractorSource(10, 100_000L) {
                override fun seekTo(positionUs: Long) {
                    started.countDown()
                    check(finishSeek.await(5, TimeUnit.SECONDS))
                }

                override fun release() = released.countDown()
            }
        val node = AndroidMediaExtractorReadAheadNode(source)
        val caller = Executors.newSingleThreadExecutor()
        try {
            node.open(SOURCE)
            val seek = caller.submit { assertFailsWith<CancellationException> { node.seekTo(60_000_000L) } }
            assertTrue(started.await(2, TimeUnit.SECONDS))
            node.abortPendingReads()
            assertFalse(node.retireAfterSeekTimeout())
            assertFalse(seek.isDone)
            node.abortForPlayerRelease()
            seek.get(1, TimeUnit.SECONDS)
            assertTrue(node.retireAfterSeekTimeout())
            assertEquals(1L, released.count)
            finishSeek.countDown()
            assertTrue(released.await(2, TimeUnit.SECONDS))
        } finally {
            finishSeek.countDown()
            caller.shutdownNow()
            node.close()
        }
    }

    @Test
    fun `unresponsive seek cannot admit replacement before owner release barrier`() {
        val unblock = CountDownLatch(1)
        val base = FakeExtractorSource(10, 100_000L)
        val source =
            object : YPlatformExtractorSource by base {
                override fun seekTo(positionUs: Long) {
                    check(unblock.await(5, TimeUnit.SECONDS))
                }
            }
        val node = AndroidMediaExtractorReadAheadNode(source, seekTimeoutMs = 50L)
        try {
            node.open(SOURCE)
            node.selectTracks(setOf(VIDEO_TRACK), startReadAhead = false)
            kotlin.test.assertFailsWith<com.yfuse.core2.api.YPlaybackException> { node.seekTo(60_000_000L) }
            kotlin.test.assertFailsWith<java.io.IOException> { node.release() }
            assertFalse(base.released)
            kotlin.test.assertFailsWith<IllegalStateException> { node.open(SOURCE) }
            unblock.countDown()
            node.release()
            assertTrue(base.released)
            node.open(SOURCE)
        } finally {
            unblock.countDown()
            node.close()
        }
    }

    @Test
    fun `final close still confirms retirement when platform seek returns after the release budget`() {
        val seekStarted = CountDownLatch(1)
        val finishSeek = CountDownLatch(1)
        val releaseRequested = CountDownLatch(1)
        val releases = AtomicInteger()
        val source =
            object : YPlatformExtractorSource by FakeExtractorSource(10, 100_000L) {
                override fun seekTo(positionUs: Long) {
                    seekStarted.countDown()
                    check(finishSeek.await(10, TimeUnit.SECONDS))
                }

                override fun abortPendingReads() {
                    releaseRequested.countDown()
                }

                override fun release() {
                    releases.incrementAndGet()
                }
            }
        val node = AndroidMediaExtractorReadAheadNode(source)
        val callers =
            java.util.concurrent.Executors
                .newFixedThreadPool(2)
        try {
            node.open(SOURCE)
            val seek = callers.submit { node.seekTo(202_681_000L) }
            assertTrue(seekStarted.await(2, TimeUnit.SECONDS))
            val retirement = callers.submit { node.close() }
            assertTrue(releaseRequested.await(2, TimeUnit.SECONDS))
            kotlin.test.assertFailsWith<java.util.concurrent.TimeoutException> {
                retirement.get(2_300L, TimeUnit.MILLISECONDS)
            }
            assertEquals(0, releases.get())
            finishSeek.countDown()
            seek.get(2, TimeUnit.SECONDS)
            retirement.get(2, TimeUnit.SECONDS)
            assertEquals(1, releases.get())
        } finally {
            finishSeek.countDown()
            callers.shutdown()
            callers.awaitTermination(3, TimeUnit.SECONDS)
            node.close()
        }
    }

    @Test
    fun `platform queue uses shared grant beyond twenty four MiB and follows pressure`() {
        val mib = 1024L * 1024L
        val pool = PlaybackMemoryPool(128L * mib)
        val node =
            AndroidMediaExtractorReadAheadNode(FakeExtractorSource(8, 100_000L)) {
                pool.acquire(PlaybackBufferKind.Demux, MAXIMUM_PLAYBACK_DEMUX_BYTES)
            }
        try {
            node.open(SOURCE)
            assertEquals(128L * mib, node.snapshot().memoryBudgetBytes)
            node.configureBufferPlan(60_000_000L, 128L * mib)
            assertEquals(128L * mib, node.snapshot().queueBudgetBytes)
            pool.setPressure(true)
            assertEquals(64L * mib, node.snapshot().memoryBudgetBytes)
            assertEquals(64L * mib, node.snapshot().queueBudgetBytes)
            node.selectTracks(setOf(VIDEO_TRACK))
            node.awaitQueued(8)
            assertEquals(700_000L, node.snapshot().bufferedDurationUs)
        } finally {
            node.close()
        }
    }

    @Test
    fun `buffer bounds retain duplicate and reordered timestamps across poll return and seek`() {
        val delegate = FakeExtractorSource(4, 100_000L)
        val times = longArrayOf(300_000, 100_000, 100_000, 200_000)
        var index = 0
        val source =
            object : YPlatformExtractorSource by delegate {
                override fun readSample(target: ByteBuffer): YExtractorSample? =
                    delegate.readSample(target)?.copy(presentationTimeUs = times[index++])

                override fun seekTo(positionUs: Long) {
                    index = 0
                    delegate.seekTo(positionUs)
                }
            }
        val node = AndroidMediaExtractorReadAheadNode(source)
        try {
            node.open(SOURCE)
            node.selectTracks(setOf(VIDEO_TRACK))
            node.awaitQueued(4)
            assertEquals(200_000L, node.snapshot().bufferedDurationUs)
            val first = (node.pollSample() as YQueuedExtractorResult.Sample).value
            assertEquals(100_000L, node.snapshot().bufferedDurationUs)
            node.pollSample()
            assertEquals(100_000L, node.snapshot().bufferedDurationUs)
            node.returnSample(first)
            assertEquals(200_000L, node.snapshot().bufferedDurationUs)
            node.seekTo(0)
            node.awaitQueued(4)
            assertEquals(200_000L, node.snapshot().bufferedDurationUs)
        } finally {
            node.close()
        }
    }

    @Test
    fun `sample held by caller before seek cannot reenter new queue`() {
        val node = AndroidMediaExtractorReadAheadNode(FakeExtractorSource(1024, 100_000L))
        try {
            node.open(SOURCE)
            node.selectTracks(setOf(VIDEO_TRACK))
            node.awaitQueued(1)
            val old = (node.pollSample() as YQueuedExtractorResult.Sample).value
            val previousGeneration = node.snapshot().generation
            node.seekTo(9_000_000L)
            assertTrue(node.snapshot().generation > previousGeneration)
            node.returnSample(old)
            node.awaitQueued(1)
            val fresh = (node.pollSample() as YQueuedExtractorResult.Sample).value
            assertTrue(fresh.presentationTimeUs >= 9_000_000L)
        } finally {
            node.close()
        }
    }

    @Test
    fun `seek cancels blocked old read and resumes without publishing stale samples or failure`() {
        val blocked = CountDownLatch(1)
        val cancelled = CountDownLatch(1)
        val reads = AtomicInteger()
        val base = FakeExtractorSource(1_024, 100_000L)
        val source =
            object : YPlatformExtractorSource by base {
                override fun readSample(target: ByteBuffer): YExtractorSample? {
                    if (reads.getAndIncrement() == 0) {
                        blocked.countDown()
                        check(cancelled.await(5, TimeUnit.SECONDS))
                        throw java.io.InterruptedIOException("Cancelled old range")
                    }
                    return base.readSample(target)
                }

                override fun cancelPendingRead() {
                    if (blocked.count == 0L) cancelled.countDown()
                }
            }
        val node = AndroidMediaExtractorReadAheadNode(source)
        try {
            node.open(SOURCE)
            node.selectTracks(setOf(VIDEO_TRACK))
            assertTrue(blocked.await(2, TimeUnit.SECONDS))
            node.seekTo(9_000_000L)
            node.awaitQueued(1)
            val sample = node.pollSample() as YQueuedExtractorResult.Sample
            assertEquals(9_000_000L, sample.value.presentationTimeUs)
        } finally {
            node.close()
        }
    }

    @Test
    fun `release cancels a blocked read before waiting for extractor ownership`() {
        val blocked = CountDownLatch(1)
        val cancelled = CountDownLatch(1)
        val base = FakeExtractorSource(10, 100_000L)
        val source =
            object : YPlatformExtractorSource by base {
                override fun readSample(target: ByteBuffer): YExtractorSample? {
                    blocked.countDown()
                    check(cancelled.await(5, TimeUnit.SECONDS))
                    throw java.io.InterruptedIOException("Cancelled range")
                }

                override fun cancelPendingRead() {
                    if (blocked.count == 0L) cancelled.countDown()
                }
            }
        val node = AndroidMediaExtractorReadAheadNode(source)
        val closer =
            java.util.concurrent.Executors
                .newSingleThreadExecutor()
        try {
            node.open(SOURCE)
            node.selectTracks(setOf(VIDEO_TRACK))
            assertTrue(blocked.await(2, TimeUnit.SECONDS))
            closer.submit { node.close() }.get(1, TimeUnit.SECONDS)
            assertTrue(base.released)
        } finally {
            cancelled.countDown()
            node.close()
            closer.shutdownNow()
        }
    }

    @Test
    fun `live throughput reports a measured zero while the extractor owner is blocked`() {
        val blocked = CountDownLatch(1)
        val release = CountDownLatch(1)
        val throughput =
            java.util.concurrent.atomic
                .AtomicLong(40_000_000L)
        val base = FakeExtractorSource(64, 100_000L)
        val source =
            object : YPlatformExtractorSource by base {
                override fun readSample(target: ByteBuffer): YExtractorSample? {
                    blocked.countDown()
                    check(release.await(5, TimeUnit.SECONDS))
                    return base.readSample(target)
                }

                override fun liveTransportThroughput(): Long = throughput.get()
            }
        val node = AndroidMediaExtractorReadAheadNode(source)
        val sampler =
            java.util.concurrent.Executors
                .newSingleThreadExecutor()
        try {
            node.open(SOURCE)
            node.selectTracks(setOf(VIDEO_TRACK))
            assertTrue(blocked.await(2, TimeUnit.SECONDS))
            throughput.set(0L)
            val snapshot = sampler.submit<YExtractorReadAheadSnapshot> { node.snapshot() }.get(1, TimeUnit.SECONDS)
            assertEquals(0L, snapshot.throughputBitsPerSecond)
            assertTrue(snapshot.throughputMeasured)
        } finally {
            release.countDown()
            node.close()
            sampler.shutdownNow()
        }
    }

    @Test
    fun `missing audio does not count video span as playable buffer and memory cap still releases gate`() {
        val node = AndroidMediaExtractorReadAheadNode(FakeExtractorSource(1_024, 100_000L))
        try {
            node.open(SOURCE)
            node.configureBufferPlan(3_000_000L, 16L * SAMPLE_BYTES)
            node.selectTracks(setOf(VIDEO_TRACK, AUDIO_TRACK))
            node.awaitQueued(16)
            val snapshot = node.snapshot()
            assertEquals(0L, snapshot.bufferedDurationUs)
            assertTrue(snapshot.trackBufferedDurationUs.getValue(VIDEO_TRACK) > 0L)
            assertEquals(0L, snapshot.trackBufferedDurationUs.getValue(AUDIO_TRACK))
            assertTrue(snapshot.atCapacity)
            val gate =
                com.yfuse.core2.network
                    .YPlaybackBufferGate(true, 2_500_000L)
            assertTrue(
                gate.evaluate(snapshot.bufferedDurationUs, snapshot.endOfInput, snapshot.atCapacity).outputAllowed,
            )
        } finally {
            node.close()
        }
    }

    @Test
    fun `sparse subtitle track does not prevent audio video buffer readiness`() {
        val node = AndroidMediaExtractorReadAheadNode(FakeExtractorSource(1_024, 100_000L, true))
        try {
            node.open(SOURCE)
            node.configureBufferPlan(1_000_000L, 24L * 1024L * 1024L)
            node.selectTracks(
                setOf(VIDEO_TRACK, AUDIO_TRACK, 2),
                bufferingTrackIndices = setOf(VIDEO_TRACK, AUDIO_TRACK),
            )
            node.awaitQueued(12)
            assertTrue(node.snapshot().bufferedDurationUs >= 1_000_000L)
        } finally {
            node.close()
        }
    }

    @Test
    fun `prepared extractor is adopted without reopening and released by its new owner`() {
        val original = FakeExtractorSource(100, 100_000L)
        val prepared = FakeExtractorSource(100, 100_000L)
        prepared.open(SOURCE)
        prepared.seekTo(2_000_000L)
        val node = AndroidMediaExtractorReadAheadNode(original)
        try {
            node.open(SOURCE, prepared)
            assertTrue(original.released)
            node.selectTracks(setOf(VIDEO_TRACK))
            node.awaitQueued(minimumSamples = 1)
            assertEquals(2_000_000L, prepared.firstReadUs)
        } finally {
            node.release()
        }
        assertTrue(prepared.released)
    }

    @Test
    fun `prepared extractor handoff rejects changed authorization and can only be consumed once`() {
        val slot = AndroidPreparedExtractorSlot()
        val prepared = FakeExtractorSource(100, 100_000L)
        val item = YMediaItem("one", "https://example.invalid/video", headers = mapOf("Authorization" to "old"))
        try {
            slot.offer(item, prepared)
            assertNull(slot.take(item.copy(headers = mapOf("Authorization" to "new"))))
            assertSame(prepared, slot.take(item))
            assertNull(slot.take(item))
            slot.close()
            assertFalse(prepared.released)
        } finally {
            slot.close()
            prepared.release()
        }
    }

    @Test
    fun `resume startup waits for metadata and seek before reading any samples`() {
        val extractor = FakeExtractorSource(sampleCount = 1_024, sampleDurationUs = 100_000L)
        val node = AndroidMediaExtractorReadAheadNode(extractor)
        try {
            node.open(SOURCE)
            node.selectTracks(setOf(VIDEO_TRACK), startReadAhead = false)
            node.configureBufferPlan(targetAheadUs = 8_000_000L, maximumBytes = 24L * 1024L * 1024L)
            assertEquals(YQueuedExtractorResult.Empty, node.pollSample())
            // Owner-thread barriers: metadata must not accidentally activate a deferred fill.
            assertEquals(1, node.trackCount)
            node.awaitOwnerTurn()
            assertEquals(0, extractor.readCount.get())

            node.seekTo(60_000_000L)
            assertEquals(1, node.trackCount)
            node.awaitOwnerTurn()
            assertEquals(0, extractor.readCount.get())
            node.startReadAhead()
            node.awaitQueued(minimumSamples = 1)

            assertEquals(60_000_000L, extractor.firstReadUs)
            val sample = node.pollSample() as YQueuedExtractorResult.Sample
            assertTrue(sample.value.presentationTimeUs >= 60_000_000L)
        } finally {
            node.close()
        }
    }

    @Test
    fun `deferred startup at zero starts filling without requiring a seek`() {
        val extractor = FakeExtractorSource(sampleCount = 64, sampleDurationUs = 100_000L)
        val node = AndroidMediaExtractorReadAheadNode(extractor)
        try {
            node.open(SOURCE)
            node.selectTracks(setOf(VIDEO_TRACK), startReadAhead = false)
            node.startReadAhead()
            node.awaitQueued(minimumSamples = 1)

            assertEquals(0L, extractor.firstReadUs)
            assertTrue(node.pollSample() is YQueuedExtractorResult.Sample)
        } finally {
            node.close()
        }
    }

    @Test
    fun `fills up to the configured watermark and stops`() {
        val extractor = FakeExtractorSource(sampleCount = 512, sampleDurationUs = 100_000L)
        val node = AndroidMediaExtractorReadAheadNode(extractor)
        node.open(SOURCE)
        node.configureBufferPlan(targetAheadUs = 3_000_000L, maximumBytes = 64L * 1024L * 1024L)
        node.selectTracks(setOf(VIDEO_TRACK))

        val snapshot = node.awaitBufferedDuration(3_000_000L)

        assertTrue(snapshot.bufferedDurationUs >= 3_000_000L, "buffered ${snapshot.bufferedDurationUs}")
        // A watermark that keeps filling would defeat the point of bounding the queue at all.
        assertTrue(snapshot.queuedSamples < 512, "queued ${snapshot.queuedSamples}")
    }

    @Test
    fun `a deeper plan buys more read-ahead`() {
        val shallow = AndroidMediaExtractorReadAheadNode(FakeExtractorSource(512, 100_000L))
        val deep = AndroidMediaExtractorReadAheadNode(FakeExtractorSource(512, 100_000L))
        listOf(shallow to 3_000_000L, deep to 12_000_000L).forEach { (node, targetUs) ->
            node.open(SOURCE)
            node.configureBufferPlan(targetAheadUs = targetUs, maximumBytes = 64L * 1024L * 1024L)
            node.selectTracks(setOf(VIDEO_TRACK))
            node.awaitBufferedDuration(targetUs)
        }

        assertTrue(
            deep.snapshot().bufferedDurationUs > shallow.snapshot().bufferedDurationUs,
            "deep ${deep.snapshot().bufferedDurationUs} shallow ${shallow.snapshot().bufferedDurationUs}",
        )
    }

    @Test
    fun `track metadata is answered while the owner is blocked in a read`() {
        val entered = CountDownLatch(1)
        val unblock = CountDownLatch(1)
        val extractor =
            object : YPlatformExtractorSource by FakeExtractorSource(sampleCount = 64, sampleDurationUs = 100_000L) {
                override fun readSample(target: ByteBuffer): YExtractorSample? {
                    entered.countDown()
                    unblock.await(5, TimeUnit.SECONDS)
                    return null
                }
            }
        val node = AndroidMediaExtractorReadAheadNode(extractor)
        try {
            node.open(SOURCE)
            node.selectTracks(setOf(VIDEO_TRACK))
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            // The playback pump asks for formats on every embedded subtitle sample. With the owner
            // parked in a network read these used to wait for it; they must come from the open.
            val started = System.nanoTime()
            assertEquals(1, node.trackCount)
            node.trackFormat(0)
            assertTrue(System.nanoTime() - started < TimeUnit.SECONDS.toNanos(1))
        } finally {
            unblock.countDown()
            node.close()
        }
    }

    @Test
    fun `the byte ceiling bounds the queue independently of the time target`() {
        val extractor = FakeExtractorSource(sampleCount = 4_096, sampleDurationUs = 1_000L)
        val node = AndroidMediaExtractorReadAheadNode(extractor)
        node.open(SOURCE)
        // An hour of look-ahead that only the byte ceiling can stop.
        node.configureBufferPlan(targetAheadUs = 3_600_000_000L, maximumBytes = 64L * 1024L)
        node.selectTracks(setOf(VIDEO_TRACK))
        node.awaitQueued(minimumSamples = 2)

        // Nothing is polled here, so the fill that queued those samples is the only one: once the
        // owner has come back from it the queue is as full as it will ever get.
        node.awaitOwnerTurn()
        assertTrue(node.snapshot().queuedBytes <= 64L * 1024L + SAMPLE_BYTES, "bytes ${node.snapshot().queuedBytes}")
    }

    @Test
    fun `an excluded track still yields samples of the other track`() {
        val extractor = FakeExtractorSource(sampleCount = 64, sampleDurationUs = 100_000L, interleaveAudio = true)
        val node = AndroidMediaExtractorReadAheadNode(extractor)
        node.open(SOURCE)
        node.selectTracks(setOf(VIDEO_TRACK, AUDIO_TRACK))
        node.awaitQueued(minimumSamples = 8)

        // A full video codec must never starve audio: this is the per-track backpressure path.
        val audio = node.pollSample(excludedTrackIndex = VIDEO_TRACK)
        assertTrue(audio is YQueuedExtractorResult.Sample)
        assertEquals(AUDIO_TRACK, (audio as YQueuedExtractorResult.Sample).value.trackIndex)
    }

    @Test
    fun `end of input is reported only after the queue drains`() {
        val extractor = FakeExtractorSource(sampleCount = 3, sampleDurationUs = 100_000L)
        val node = AndroidMediaExtractorReadAheadNode(extractor)
        node.open(SOURCE)
        node.selectTracks(setOf(VIDEO_TRACK))
        node.awaitQueued(minimumSamples = 3)

        repeat(3) { assertTrue(node.pollSample() is YQueuedExtractorResult.Sample, "sample $it") }
        assertEquals(YQueuedExtractorResult.EndOfInput, node.awaitTerminal())
    }

    @Test
    fun `a returned sample is delivered again before the rest`() {
        val extractor = FakeExtractorSource(sampleCount = 16, sampleDurationUs = 100_000L)
        val node = AndroidMediaExtractorReadAheadNode(extractor)
        node.open(SOURCE)
        node.selectTracks(setOf(VIDEO_TRACK))
        node.awaitQueued(minimumSamples = 4)

        val first = (node.pollSample() as YQueuedExtractorResult.Sample).value
        node.returnSample(first)
        val again = (node.pollSample() as YQueuedExtractorResult.Sample).value
        assertEquals(first.presentationTimeUs, again.presentationTimeUs)
    }

    @Test
    fun `seek drops everything the old position had queued`() {
        val extractor = FakeExtractorSource(sampleCount = 1_024, sampleDurationUs = 100_000L)
        val node = AndroidMediaExtractorReadAheadNode(extractor)
        node.open(SOURCE)
        node.selectTracks(setOf(VIDEO_TRACK))
        node.awaitQueued(minimumSamples = 8)

        node.seekTo(60_000_000L)
        val resumed = node.awaitQueued(minimumSamples = 1)

        assertEquals(60_000_000L, extractor.lastSeekUs)
        assertTrue(resumed.queuedSamples > 0)
        // Every queued sample must come from the new position, not the abandoned one.
        val sample = (node.pollSample() as YQueuedExtractorResult.Sample).value
        assertTrue(sample.presentationTimeUs >= 60_000_000L, "pts ${sample.presentationTimeUs}")
    }

    @Test
    fun `startup starvation is not counted as a rebuffer`() {
        val extractor = FakeExtractorSource(sampleCount = 8, sampleDurationUs = 100_000L)
        val node = AndroidMediaExtractorReadAheadNode(extractor)
        node.open(SOURCE)
        node.selectTracks(setOf(VIDEO_TRACK))

        // Before the first fill lands the queue is empty, which is startup latency.
        node.pollSample()
        assertEquals(0L, node.snapshot().starvationCount)
    }

    @Test
    fun `the staging buffer is allocated once, not once per fill`() {
        val extractor = FakeExtractorSource(sampleCount = 4_096, sampleDurationUs = 100_000L)
        val node = AndroidMediaExtractorReadAheadNode(extractor)
        try {
            node.open(SOURCE)
            node.configureSampleCapacity(SAMPLE_BYTES * 4)
            node.selectTracks(setOf(VIDEO_TRACK))
            // Empty polls do not consume samples. Wait for each sample so this forces refills
            // even when the caller runs all its polls before the extractor owner is scheduled.
            repeat(64) {
                node.awaitQueued(minimumSamples = 1)
                assertTrue(node.pollSample() is YQueuedExtractorResult.Sample, "sample $it")
            }
        } finally {
            // Join the owner before reading its identity set, and release its direct buffer.
            node.close()
        }

        assertTrue(extractor.readCount.get() >= 64, "reads ${extractor.readCount.get()}")
        assertEquals(1, extractor.distinctTargets.size, "staging buffers ${extractor.distinctTargets.size}")
    }

    @Test
    fun `release stops the owner and clears the queue`() {
        val extractor = FakeExtractorSource(sampleCount = 512, sampleDurationUs = 100_000L)
        val node = AndroidMediaExtractorReadAheadNode(extractor)
        node.open(SOURCE)
        node.selectTracks(setOf(VIDEO_TRACK))
        node.awaitQueued(minimumSamples = 8)

        node.close()

        assertTrue(extractor.released)
        assertEquals(0, node.snapshot().queuedSamples)
    }

    /** Re-checks [ready] after each owner turn instead of on a timer; the deadline only bounds a failure. */
    private fun AndroidMediaExtractorReadAheadNode.awaitOwner(
        failure: String,
        ready: () -> Boolean,
    ) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (System.nanoTime() < deadline) {
            if (ready()) return
            awaitOwnerTurn()
        }
        if (!ready()) throw AssertionError("read-ahead never settled: $failure: ${snapshot()}")
    }

    private fun AndroidMediaExtractorReadAheadNode.awaitQueued(minimumSamples: Int): YExtractorReadAheadSnapshot {
        awaitOwner("queued $minimumSamples samples") { snapshot().queuedSamples >= minimumSamples }
        return snapshot()
    }

    private fun AndroidMediaExtractorReadAheadNode.awaitBufferedDuration(targetUs: Long): YExtractorReadAheadSnapshot {
        awaitOwner("reached ${targetUs}us") { snapshot().bufferedDurationUs >= targetUs }
        return snapshot()
    }

    private fun AndroidMediaExtractorReadAheadNode.awaitTerminal(): YQueuedExtractorResult {
        var result = pollSample()
        // An empty poll asks for a fill, so the next owner turn is that fill.
        awaitOwner("a terminal result") {
            if (result is YQueuedExtractorResult.Empty) result = pollSample()
            result !is YQueuedExtractorResult.Empty
        }
        return result
    }

    private companion object {
        const val VIDEO_TRACK = 0
        const val AUDIO_TRACK = 1
        const val SAMPLE_BYTES = 1_024
        val SOURCE = YAndroidMediaSource(uri = "file:///fake")
    }
}

/** Deterministic stand-in for MediaExtractor: fixed-size samples on a fixed cadence. */
private class FakeExtractorSource(
    private val sampleCount: Int,
    private val sampleDurationUs: Long,
    private val interleaveAudio: Boolean = false,
) : YPlatformExtractorSource {
    override val name: String = "FakeExtractor"

    val readCount = AtomicInteger()
    val distinctTargets = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<ByteBuffer, Boolean>())

    @Volatile
    var released = false

    @Volatile
    var lastSeekUs = 0L

    @Volatile
    var firstReadUs: Long? = null

    private val opened = CountDownLatch(1)
    private var index = 0
    private var selected = emptySet<Int>()

    override fun open(source: YAndroidMediaSource) {
        index = 0
        opened.countDown()
    }

    override val trackCount: Int get() = if (interleaveAudio) 2 else 1

    override fun trackFormat(index: Int): MediaFormat = MediaFormat()

    override fun findFirstTrack(mimePrefix: String): Int? = 0

    override fun readSourcePrefix(maximumBytes: Int): ByteArray? = null

    override fun drmInitializationData(schemeUuid: UUID): ByteArray? = null

    override fun setMediaBitRateBitsPerSecond(value: Long) = Unit

    override fun transportQoeSnapshot(): YTransportPrefetchQoeSnapshot? = null

    override fun blockedForegroundReadMs(): Long = 0L

    override fun selectTrack(index: Int) {
        selected = selected + index
    }

    override fun unselectTrack(index: Int) {
        selected = selected - index
    }

    override fun seekTo(positionUs: Long) {
        lastSeekUs = positionUs
        index = (positionUs / sampleDurationUs).toInt()
    }

    override fun readSample(target: ByteBuffer): YExtractorSample? {
        if (index >= sampleCount) return null
        if (readCount.getAndIncrement() == 0) firstReadUs = index * sampleDurationUs
        synchronized(distinctTargets) { distinctTargets.add(target) }
        target.clear()
        repeat(SAMPLE_BYTES) { target.put(0) }
        target.position(0)
        target.limit(SAMPLE_BYTES)
        val track = if (interleaveAudio && index % 2 == 1) 1 else 0
        return YExtractorSample(
            trackIndex = track,
            data = target.slice(),
            presentationTimeUs = index * sampleDurationUs,
            flags = 1,
        )
    }

    override fun advance(): Boolean {
        index++
        return index < sampleCount
    }

    override fun flush() = Unit

    override fun release() {
        released = true
    }

    private companion object {
        const val SAMPLE_BYTES = 1_024
    }
}
