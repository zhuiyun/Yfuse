package com.yfuse.core2.android

import com.yfuse.core2.api.YMediaItem
import com.yfuse.core2.capability.YContainer
import com.yfuse.core2.demux.YCompressedSample
import com.yfuse.core2.demux.YDemuxOpenResult
import com.yfuse.core2.demux.YDemuxSource
import com.yfuse.core2.demux.YDemuxTrack
import com.yfuse.core2.demux.YDemuxTrackType
import com.yfuse.core2.demux.YDemuxer
import com.yfuse.core2.demux.YSampleFlag
import com.yfuse.core2.demux.YSubtitlePacketDecoder
import com.yfuse.core2.demux.YSubtitleTrackFormat
import com.yfuse.core2.demux.YTrackId
import com.yfuse.core2.network.YBufferConditions
import com.yfuse.core2.network.YBufferController
import com.yfuse.core2.subtitle.YSubtitleCue
import com.yfuse.core2.subtitle.YSubtitleCueBuffer
import com.yfuse.core2.subtitle.YSubtitleDecodeResult
import com.yfuse.core2.subtitle.YSubtitleFormat
import com.yfuse.core2.subtitle.YSubtitlePayload
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class AndroidDemuxReadAheadNodeTest {
    @Test
    fun lease_shrink_and_recovery_replan_without_being_capped_by_the_previous_queue_limit() {
        val mib = 1024L * 1024L
        val pool = PlaybackMemoryPool(128L * mib)
        val transport = pool.acquire(PlaybackBufferKind.Transport, 64L * mib)
        val lease = pool.acquire(PlaybackBufferKind.Demux, 128L * mib)
        val staging = pool.reserve().also { it.resize(32L * mib) }
        val node = AndroidDemuxReadAheadNode(FakeDemuxer(emptyList()), memoryLeaseOverride = lease)
        try {
            node.open(YDemuxSource("file:///budget.mkv"))
            node.configure(20_000_000L, 78_938_975L, 24L * mib)
            val original = node.snapshot()
            assertTrue(original.memoryBudgetBytes > 24L * mib)
            assertEquals(24L * mib, original.queueBudgetBytes)

            pool.setPressure(true)
            val pressure = node.snapshot()
            assertTrue(pressure.memoryBudgetBytes < 24L * mib)
            assertEquals(pressure.memoryBudgetBytes, pressure.queueBudgetBytes)
            val smallerPlan =
                YBufferController.plan(
                    YBufferConditions(
                        remote = true,
                        mediaBitRateBitsPerSecond = 78_938_975L,
                        preferredTargetAheadUs = 20_000_000L,
                        memoryBudgetBytes = playbackDemuxMemoryBudgetBytes(pressure.memoryBudgetBytes),
                    ),
                )
            node.configure(smallerPlan.targetAheadUs, 78_938_975L, smallerPlan.maximumBytes)

            pool.setPressure(false)
            val recovered = node.snapshot()
            assertEquals(original.memoryBudgetBytes, recovered.memoryBudgetBytes)
            assertEquals(smallerPlan.maximumBytes, recovered.queueBudgetBytes)
            val recoveredPlan =
                YBufferController.plan(
                    YBufferConditions(
                        remote = true,
                        mediaBitRateBitsPerSecond = 78_938_975L,
                        preferredTargetAheadUs = 20_000_000L,
                        memoryBudgetBytes = playbackDemuxMemoryBudgetBytes(recovered.memoryBudgetBytes),
                    ),
                )
            assertTrue(recoveredPlan.targetAheadUs > smallerPlan.targetAheadUs)
            assertTrue(recoveredPlan.resumePlaybackUs > smallerPlan.resumePlaybackUs)
            node.configure(recoveredPlan.targetAheadUs, 78_938_975L, recoveredPlan.maximumBytes)
            assertTrue(node.snapshot().queueBudgetBytes > 24L * mib)
            assertTrue(node.snapshot().queueBudgetBytes <= recovered.memoryBudgetBytes)
        } finally {
            node.release()
            staging.close()
            transport.close()
        }
    }

    @Test
    fun high_bitrate_queue_can_fill_past_128_mib_and_thirty_seconds() {
        val mib = 1024L * 1024L
        val pool = PlaybackMemoryPool(1024L * mib)
        val packet = ByteArray(mib.toInt())
        val fake =
            FakeDemuxer(
                List(270) { index ->
                    YCompressedSample(TRACK, packet, index * 250_000L, durationUs = 250_000L)
                },
            )
        val node =
            AndroidDemuxReadAheadNode(
                fake,
                memoryLeaseOverride = pool.acquire(PlaybackBufferKind.Demux, 1024L * mib),
            )
        try {
            node.open(YDemuxSource("file:///high-bitrate.mkv"))
            node.configure(120_000_000L, 80_000_000L, 1024L * mib)
            node.selectTracks(setOf(TRACK))
            awaitQueuedSamples(node, fake, 270)
            assertEquals(270L * mib, node.snapshot().queuedBytes)
            assertEquals(67_500_000L, node.snapshot().bufferedDurationUs)
            assertEquals(1024L * mib, node.snapshot().queueBudgetBytes)
        } finally {
            node.release()
        }
    }

    @Test
    fun indexed_queue_duration_preserves_duplicate_and_reordered_timestamps_when_packets_are_removed() {
        val fake =
            FakeDemuxer(
                listOf(
                    YCompressedSample(TRACK, byteArrayOf(1), 2_000_000L, durationUs = 1_000_000L),
                    YCompressedSample(TRACK, byteArrayOf(1), 0L, durationUs = 10_000_000L),
                    YCompressedSample(TRACK, byteArrayOf(1), 2_000_000L, durationUs = 2_000_000L),
                    YCompressedSample(TRACK, byteArrayOf(1), 1_000_000L, durationUs = 1_000_000L),
                ),
            )
        val node = AndroidDemuxReadAheadNode(fake)
        try {
            node.open(YDemuxSource("file:///reordered.mkv"))
            node.configure(120_000_000L, 8_000_000L)
            node.selectTracks(setOf(TRACK))
            awaitQueuedSamples(node, fake, 4)
            assertEquals(10_000_000L, node.snapshot().bufferedDurationUs)
            assertTrue(node.pollSample() is YQueuedDemuxResult.Sample)
            assertEquals(10_000_000L, node.snapshot().bufferedDurationUs)
            assertTrue(node.pollSample() is YQueuedDemuxResult.Sample)
            assertEquals(3_000_000L, node.snapshot().bufferedDurationUs)
            assertTrue(node.pollSample() is YQueuedDemuxResult.Sample)
            assertEquals(mapOf(0 to 1_000_000L), node.snapshot(includeTrackDetails = true).trackBufferedUs)
            assertTrue(node.pollSample() is YQueuedDemuxResult.Sample)
            assertEquals(mapOf(0 to 0L), node.snapshot(includeTrackDetails = true).trackBufferedUs)
        } finally {
            node.release()
        }
    }

    @Test
    fun minute_long_queue_with_many_small_packets_keeps_its_time_span_without_full_queue_scans() {
        val packet = byteArrayOf(1)
        val fake =
            FakeDemuxer(
                List(50_000) { index -> YCompressedSample(TRACK, packet, index * 1_200L, durationUs = 1_200L) },
            )
        val node = AndroidDemuxReadAheadNode(fake)
        try {
            node.open(YDemuxSource("file:///many-packets.mkv"))
            node.configure(120_000_000L, 1_000_000L)
            node.selectTracks(setOf(TRACK))
            awaitQueuedSamples(node, fake, 50_000)
            assertEquals(60_000_000L, node.snapshot().bufferedDurationUs)
            assertTrue(node.pollSample() is YQueuedDemuxResult.Sample)
            assertEquals(59_998_800L, node.snapshot().bufferedDurationUs)
        } finally {
            node.release()
        }
    }

    @Test
    fun refill_request_at_owner_exit_survives_without_another_consumer_poll() {
        val finishing = CountDownLatch(1)
        val finishAllowed = CountDownLatch(1)
        val firstFill =
            java.util.concurrent.atomic
                .AtomicBoolean(true)
        val fake = FakeDemuxer(samples(0, 20))
        val node =
            AndroidDemuxReadAheadNode(fake, beforeFillFinished = {
                if (firstFill.compareAndSet(true, false)) {
                    finishing.countDown()
                    check(finishAllowed.await(3, TimeUnit.SECONDS))
                }
            })
        try {
            node.open(YDemuxSource("file:///handoff.mkv"))
            node.configure(10_000_000L, 8_000_000L, 4L * 1024L * 1024L)
            node.selectTracks(setOf(TRACK))
            assertTrue(finishing.await(2, TimeUnit.SECONDS))
            repeat(4) { assertTrue(node.pollSample() is YQueuedDemuxResult.Sample) }
            assertEquals(0, node.snapshot().queuedSamples)
            assertTrue(node.snapshot().fillScheduled)
            finishAllowed.countDown()
            // A buffering player no longer polls packets: only the producer can recover here.
            awaitQueuedSamples(node, fake, 4)
            assertTrue(node.snapshot().packetsRead >= 8)
        } finally {
            finishAllowed.countDown()
            node.release()
        }
    }

    @Test
    fun buffering_observes_read_failure_without_consuming_packets() {
        val finished = CountDownLatch(1)
        val failure = java.io.IOException("test read failed")
        val fake =
            object : YDemuxer by FakeDemuxer(emptyList()) {
                override fun readSample(): YCompressedSample? = throw failure
            }
        val node = AndroidDemuxReadAheadNode(fake, beforeFillFinished = { finished.countDown() })
        try {
            node.open(YDemuxSource("file:///failure.mkv"))
            node.selectTracks(setOf(TRACK))
            assertTrue(finished.await(2, TimeUnit.SECONDS))
            kotlin.test.assertSame(failure, kotlin.test.assertFailsWith<java.io.IOException> { node.ensureReadAhead() })
        } finally {
            node.release()
        }
    }

    @Test
    fun queue_diagnostics_distinguish_missing_audio_from_video_reserve() {
        val fake = FakeDemuxer(samples(0, 4))
        val node = AndroidDemuxReadAheadNode(fake)
        try {
            node.open(YDemuxSource("file:///tracks.mkv"))
            node.selectTracks(setOf(TRACK, YTrackId(1)))
            awaitQueuedSamples(node, fake, 4)
            assertEquals(mapOf(0 to 400_000L, 1 to 0L), node.snapshot(includeTrackDetails = true).trackBufferedUs)
            assertTrue(node.snapshot().trackBufferedUs.isEmpty())
        } finally {
            node.release()
        }
    }

    @Test
    fun future_subtitle_memory_pressure_does_not_hold_av_packets_behind_the_shared_queue() {
        val subtitleTrack = YTrackId(2)
        val packets =
            List(6) { YCompressedSample(subtitleTrack, byteArrayOf(1), it * 10_000_000L) } +
                listOf(YCompressedSample(TRACK, byteArrayOf(2), 0L), YCompressedSample(YTrackId(1), byteArrayOf(3), 0L))
        val demuxer = FakeDemuxer(packets)
        val fake =
            object : YDemuxer by demuxer, YSubtitlePacketDecoder {
                override fun open(source: YDemuxSource) =
                    YDemuxOpenResult(
                        YContainer.Matroska,
                        tracks =
                            listOf(
                                YDemuxTrack(
                                    subtitleTrack,
                                    YDemuxTrackType.Subtitle,
                                    subtitle = YSubtitleTrackFormat(YSubtitleFormat.Pgs, "application/pgs"),
                                ),
                            ),
                    )

                override fun supportsSubtitleFormat(format: YSubtitleFormat) = format == YSubtitleFormat.Pgs

                override fun decodeSubtitle(sample: YCompressedSample) =
                    YSubtitleDecodeResult.DisplaySet(
                        sample.presentationTimeUs,
                        listOf(
                            YSubtitleCue(
                                "${sample.presentationTimeUs}",
                                sample.presentationTimeUs,
                                Long.MAX_VALUE,
                                YSubtitlePayload.BitmapArgb(512, 1024, 0, 0, 512, 1024, IntArray(512 * 1024)),
                            ),
                        ),
                    )
            }
        val node = AndroidDemuxReadAheadNode(fake)
        val buffer = YSubtitleCueBuffer(maximumBitmapBytes = 4L * 1024L * 1024L)
        try {
            node.open(YDemuxSource("file:///badly-interleaved.mkv"))
            node.configure(
                targetAheadUs = 1_000_000L,
                mediaBitRateBitsPerSecond = 8_000_000L,
                memoryBudgetBytes = 4L * 1024L * 1024L,
            )
            node.selectTracks(setOf(TRACK, YTrackId(1), subtitleTrack))
            val receivedAv = mutableSetOf<YTrackId>()
            val deadline = System.nanoTime() + 5_000_000_000L
            while (receivedAv.size < 2 && System.nanoTime() < deadline) {
                when (val result = node.pollSample()) {
                    is YQueuedDemuxResult.Sample -> {
                        result.subtitleResult?.let {
                            buffer.apply(it)
                            // Playback is stalled at 0 while A/V waits behind all future subtitles.
                            buffer.prune(-60_000_000L, positionUs = 0L)
                        } ?: receivedAv.add(result.value.trackId)
                    }
                    is YQueuedDemuxResult.Failed -> throw result.cause
                    YQueuedDemuxResult.Empty -> demuxer.awaitNextRead()
                    YQueuedDemuxResult.EndOfInput -> break
                }
            }
            assertEquals(setOf(TRACK, YTrackId(1)), receivedAv)
            assertTrue(buffer.droppedFutureDisplayCount > 0L)
            assertTrue(buffer.retainedBitmapBytes <= 4L * 1024L * 1024L)
        } finally {
            node.release()
        }
    }

    @Test
    fun subtitle_result_is_ready_without_waiting_for_the_next_blocking_network_read() {
        val blockedRead = CountDownLatch(1)
        val releaseRead = CountDownLatch(1)
        val subtitle = YCompressedSample(YTrackId(2), byteArrayOf(1), 0L)
        val cue = YSubtitleCue("s", 0, 1_000_000, YSubtitlePayload.Text("subtitle"))
        var decodeThread = ""
        val fake =
            object : YDemuxer, YSubtitlePacketDecoder {
                override val name = "subtitle"
                var reads = 0

                override fun open(source: YDemuxSource) =
                    YDemuxOpenResult(
                        YContainer.Matroska,
                        tracks =
                            listOf(
                                YDemuxTrack(
                                    YTrackId(2),
                                    YDemuxTrackType.Subtitle,
                                    subtitle = YSubtitleTrackFormat(YSubtitleFormat.Pgs, "application/pgs"),
                                ),
                            ),
                    )

                override fun selectTracks(trackIds: Set<YTrackId>) = Unit

                override fun readSample(): YCompressedSample? {
                    when (reads++) {
                        0 -> return subtitle
                        1 -> return subtitle.copy(presentationTimeUs = 3_000_000L)
                        2 -> return subtitle.copy(presentationTimeUs = 4_000_000L)
                    }
                    blockedRead.countDown()
                    check(releaseRead.await(2, TimeUnit.SECONDS))
                    return null
                }

                override fun seekTo(positionUs: Long) = Unit

                override fun close() = Unit

                override fun supportsSubtitleFormat(format: YSubtitleFormat) = true

                override fun decodeSubtitle(sample: YCompressedSample): YSubtitleDecodeResult {
                    decodeThread = Thread.currentThread().name
                    return when (sample.presentationTimeUs) {
                        0L -> YSubtitleDecodeResult.DisplaySet(0L, listOf(cue))
                        3_000_000L -> YSubtitleDecodeResult.DisplaySet(3_000_000L, emptyList())
                        else -> YSubtitleDecodeResult.NoOutput
                    }
                }
            }
        val node = AndroidDemuxReadAheadNode(fake)
        try {
            node.open(YDemuxSource("file:///test.mkv"))
            node.selectTracks(setOf(YTrackId(2)))
            assertTrue(blockedRead.await(2, TimeUnit.SECONDS))
            // The demux owner is blocked. Polling still returns its earlier decoded subtitle.
            val result = node.pollSample() as YQueuedDemuxResult.Sample
            assertEquals(YSubtitleDecodeResult.DisplaySet(0L, listOf(cue)), result.subtitleResult)
            val clear = node.pollSample() as YQueuedDemuxResult.Sample
            assertEquals(YSubtitleDecodeResult.DisplaySet(3_000_000L, emptyList()), clear.subtitleResult)
            val unchanged = node.pollSample() as YQueuedDemuxResult.Sample
            assertEquals(YSubtitleDecodeResult.NoOutput, unchanged.subtitleResult)
            assertTrue(decodeThread.startsWith("YCore-Demux-"))
            assertEquals(1L, releaseRead.count)
        } finally {
            releaseRead.countDown()
            node.release()
        }
    }

    @Test
    fun backpressured_video_does_not_hide_audio_or_reorder_video_packets() {
        val video = samples(0, 2)
        val audio = video[0].copy(trackId = YTrackId(1))
        val fake = FakeDemuxer(video + audio)
        val node = AndroidDemuxReadAheadNode(fake)
        try {
            node.open(YDemuxSource("file:///test.mkv"))
            node.selectTracks(setOf(TRACK, YTrackId(1)))
            awaitQueuedSamples(node, fake, 3)
            assertEquals(audio, (node.pollSample(setOf(TRACK)) as YQueuedDemuxResult.Sample).value)
            assertEquals(video[0], awaitSample(node, fake))
            assertEquals(video[1], awaitSample(node, fake))
        } finally {
            node.release()
        }
    }

    @Test
    fun prepared_demux_adoption_never_repeats_open() {
        val fake = FakeDemuxer(samples(0, 2))
        val opened = fake.open(YDemuxSource("file:///test.mkv"))
        val node = AndroidDemuxReadAheadNode(fake)
        try {
            node.adoptOpen(opened)
            node.selectTracks(setOf(TRACK))
            assertEquals(0L, awaitSample(node, fake).presentationTimeUs)
            assertEquals(1, fake.openCount)
        } finally {
            node.release()
        }
    }

    @Test
    fun blocking_demux_reads_run_off_the_codec_pump_thread() {
        val callerThread = Thread.currentThread().name
        val fake = FakeDemuxer(samples(start = 0, count = 12))
        val node = AndroidDemuxReadAheadNode(fake)
        try {
            node.open(YDemuxSource("file:///test.mkv"))
            node.configure(targetAheadUs = 1_000_000L, mediaBitRateBitsPerSecond = 8_000_000L)
            node.selectTracks(setOf(TRACK))

            val first = awaitSample(node, fake)

            assertEquals(0L, first.presentationTimeUs)
            assertNotEquals(callerThread, fake.lastReadThread)
            assertTrue(fake.lastReadThread.startsWith("YCore-Demux-"))
        } finally {
            node.release()
        }
    }

    @Test
    fun queuedSeekUsesTheLastEligibleSyncAcrossBothQueues() {
        val packets =
            (0..7).map { index ->
                YCompressedSample(
                    TRACK,
                    byteArrayOf(1),
                    index * 100_000L,
                    durationUs = 100_000L,
                    flags = if (index % 4 == 0) setOf(YSampleFlag.Sync) else emptySet(),
                )
            }
        val fake = FakeDemuxer(packets)
        val node = AndroidDemuxReadAheadNode(fake)
        try {
            node.open(YDemuxSource("file:///retained.mkv"))
            node.selectTracks(setOf(TRACK))
            awaitQueuedSamples(node, fake, packets.size)
            repeat(3) { awaitSample(node, fake) }
            assertTrue(node.seekInQueue(550_000L, TRACK))
            assertEquals(400_000L, awaitSample(node, fake).presentationTimeUs)
            assertTrue(node.seekInQueue(150_000L, TRACK))
            assertEquals(0L, awaitSample(node, fake).presentationTimeUs)
        } finally {
            node.release()
        }
    }

    @Test
    fun memory_pressure_drops_rewind_before_live_packets_and_never_reuses_discarded_sync() {
        val packets =
            (0..7).map { index ->
                YCompressedSample(
                    TRACK,
                    ByteArray(4096),
                    index * 100_000L,
                    durationUs = 100_000L,
                    flags = if (index % 4 == 0) setOf(YSampleFlag.Sync) else emptySet(),
                )
            }
        val fake = FakeDemuxer(packets)
        val node = AndroidDemuxReadAheadNode(fake)
        try {
            node.open(YDemuxSource("file:///pressure.mkv"))
            node.selectTracks(setOf(TRACK))
            awaitQueuedSamples(node, fake, packets.size)
            repeat(4) { assertTrue(node.pollSample() is YQueuedDemuxResult.Sample) }
            node.configure(1_000_000L, null, 4096L)
            node.configure(1_000_000L, null, 1_000_000L)
            assertFalse(node.seekInQueue(150_000L, TRACK))
            assertEquals(4, node.snapshot().queuedSamples)
            assertTrue(node.seekInQueue(550_000L, TRACK))
            assertEquals(400_000L, awaitSample(node, fake).presentationTimeUs)
        } finally {
            node.release()
        }
    }

    @Test
    fun a_real_gap_after_the_consumed_sync_must_use_a_normal_seek() {
        val packets =
            listOf(0L, 100_000L, 2_000_000L, 2_100_000L).map { time ->
                YCompressedSample(
                    TRACK,
                    byteArrayOf(1),
                    time,
                    durationUs = 100_000L,
                    flags = if (time == 0L) setOf(YSampleFlag.Sync) else emptySet(),
                )
            }
        val fake = FakeDemuxer(packets)
        val node = AndroidDemuxReadAheadNode(fake)
        try {
            node.open(YDemuxSource("file:///gap.mkv"))
            node.selectTracks(setOf(TRACK))
            awaitQueuedSamples(node, fake, packets.size)
            repeat(2) { awaitSample(node, fake) }
            assertFalse(node.seekInQueue(2_050_000L, TRACK))
            assertEquals(2_000_000L, awaitSample(node, fake).presentationTimeUs)
        } finally {
            node.release()
        }
    }

    @Test
    fun rewind_recovers_consumed_sync_and_audio_and_refuses_holes_without_disturbing_the_queue() {
        val audio = YTrackId(1)
        val packets =
            (0..7).flatMap { i ->
                val v =
                    YCompressedSample(
                        TRACK,
                        byteArrayOf(1),
                        i * 100_000L,
                        durationUs = 100_000L,
                        flags = if (i % 3 == 0) setOf(YSampleFlag.Sync) else emptySet(),
                    )
                listOf(v, v.copy(trackId = audio, flags = emptySet()))
            }
        val fake = FakeDemuxer(packets)
        val node = AndroidDemuxReadAheadNode(fake)
        try {
            node.open(YDemuxSource("file:///rewind.mkv"))
            node.selectTracks(setOf(TRACK, audio))
            awaitQueuedSamples(node, fake, packets.size)
            repeat(10) { assertTrue(node.pollSample() is YQueuedDemuxResult.Sample) }
            val before = node.snapshot()
            assertFalse(node.seekInQueue(900_000L, TRACK))
            assertEquals(before.queuedSamples, node.snapshot().queuedSamples)
            assertTrue(node.seekInQueue(650_000L, TRACK))
            assertTrue(node.seekInQueue(150_000L, TRACK))
            assertEquals(before.generation, node.snapshot().generation)
            assertEquals(0L, (node.pollSample(setOf(audio)) as YQueuedDemuxResult.Sample).value.presentationTimeUs)
            assertEquals(0L, (node.pollSample(setOf(TRACK)) as YQueuedDemuxResult.Sample).value.presentationTimeUs)
        } finally {
            node.release()
        }
    }

    @Test
    fun queued_seek_requires_continuous_av_and_starts_video_at_the_retained_sync_packet() {
        val audio = YTrackId(1)
        val packets =
            (0..6).flatMap { index ->
                val video =
                    YCompressedSample(
                        TRACK,
                        byteArrayOf(1),
                        index * 100_000L,
                        durationUs = 100_000L,
                        flags = if (index == 2) setOf(YSampleFlag.Sync) else emptySet(),
                    )
                if (index < 5) listOf(video, video.copy(trackId = audio, flags = emptySet())) else listOf(video)
            }
        val fake = FakeDemuxer(packets)
        val node = AndroidDemuxReadAheadNode(fake)
        try {
            node.open(YDemuxSource("file:///buffered-seek.mkv"))
            node.selectTracks(setOf(TRACK, audio))
            awaitQueuedSamples(node, fake, packets.size)
            assertFalse(node.seekInQueue(100_000L, TRACK))
            assertFalse(node.seekInQueue(550_000L, TRACK))
            assertEquals(packets.size, node.snapshot().queuedSamples)
            assertTrue(node.seekInQueue(350_000L, TRACK))
            val first = (node.pollSample(setOf(audio)) as YQueuedDemuxResult.Sample).value
            assertEquals(200_000L, first.presentationTimeUs)
            assertTrue(YSampleFlag.Sync in first.flags)
        } finally {
            node.release()
        }
    }

    @Test
    fun seek_discards_prefetched_samples_before_refilling() {
        val fake = FakeDemuxer(samples(start = 0, count = 20))
        val node = AndroidDemuxReadAheadNode(fake)
        try {
            node.open(YDemuxSource("file:///test.mkv"))
            node.configure(targetAheadUs = 1_000_000L, mediaBitRateBitsPerSecond = 8_000_000L)
            node.selectTracks(setOf(TRACK))
            awaitQueuedSamples(node, fake, 4)

            fake.samplesAfterSeek = samples(start = 100, count = 8)
            node.seekTo(10_000_000L)

            assertEquals(10_000_000L, awaitSample(node, fake).presentationTimeUs)
        } finally {
            node.release()
        }
    }

    @Test
    fun an_unselected_interleaved_caption_survives_seek_and_track_selection_without_an_extra_read() {
        val english = subtitle(2, YSubtitleFormat.Srt)
        val chinese = subtitle(3, YSubtitleFormat.Srt)
        val packet = YCompressedSample(english.id, "first".encodeToByteArray(), 1_000_000L, durationUs = 598_000_000L)
        val translation = packet.copy(trackId = chinese.id, data = "second".encodeToByteArray())
        val video = samples(0, 1).single()
        val fake = FakeDemuxer(listOf(packet, translation, video), listOf(english, chinese))
        val node = AndroidDemuxReadAheadNode(fake)
        try {
            node.open(YDemuxSource("file:///subtitles.mkv"))
            node.selectTracks(setOf(TRACK))
            assertEquals(setOf(TRACK, english.id, chinese.id), fake.selected)
            assertEquals(TRACK, awaitSample(node, fake).trackId)
            assertEquals(0, node.snapshot().queuedSamples)
            node.selectTracks(setOf(TRACK, english.id), 30_000_000L)
            val buffer = YSubtitleCueBuffer()
            val active = node.retainedTextAt(english, 30_000_000L)
            buffer.clear(active)
            buffer.add(requireNotNull(packet.decodeTextCue(YSubtitleFormat.Srt)))
            assertEquals(listOf("first"), buffer.toList().map { (it.payload as YSubtitlePayload.Text).plainText })
            node.seekTo(395_000_000L)
            val secondary = node.retainedTextAt(chinese, 395_000_000L).single()
            assertEquals("second", (secondary.payload as YSubtitlePayload.Text).plainText)
            assertTrue(node.retainedTextAt(english, 599_000_000L).isEmpty())
            node.close()
            node.open(YDemuxSource("file:///next.mkv"))
            assertTrue(node.retainedTextAt(english, 10_000_000L).isEmpty())
        } finally {
            node.release()
        }
    }

    @Test
    fun surface_reopen_restores_only_same_item_active_matching_text_tracks() {
        val item = YMediaItem(id = "film", uri = "file:///film.mkv")
        val primary = subtitle(2, YSubtitleFormat.Srt).copy(language = "en")
        val secondary = subtitle(3, YSubtitleFormat.Srt).copy(language = "zh")
        val source = YDemuxOpenResult(YContainer.Matroska, tracks = listOf(primary, secondary))
        val text = YCompressedSample(primary.id, "a".encodeToByteArray(), 1_000_000L, durationUs = 598_000_000L)
        val translation = text.copy(trackId = secondary.id, data = "b".encodeToByteArray())
        val old =
            EmbeddedTextPacketHistory().apply {
                reset(source)
                remember(text)
                remember(translation)
                remember(text.copy(presentationTimeUs = 10_000L, durationUs = 500_000L))
            }
        val checkpoint = requireNotNull(old.checkpoint(item, source.tracks, 34_147_000L))
        old.reset()
        val reopened = EmbeddedTextPacketHistory().apply { reset(source) }
        checkpoint.restore(item.copy(), source.tracks, reopened)
        assertTrue(reopened.activeAt(primary.id, 35_000_000L).isEmpty())
        checkpoint.restore(item, listOf(primary.copy(language = "fr"), secondary.copy()), reopened)
        assertTrue(reopened.activeAt(primary.id, 35_000_000L).isEmpty())
        assertEquals(listOf(translation), reopened.activeAt(secondary.id, 35_000_000L))

        reopened.reset(source)
        checkpoint.restore(item, source.tracks, reopened)
        assertEquals(listOf(text), reopened.activeAt(primary.id, 395_000_000L))
        assertEquals(listOf(translation), reopened.activeAt(secondary.id, 395_000_000L))
        assertTrue(reopened.activeAt(primary.id, 10_000L).isEmpty())
        assertTrue(reopened.activeAt(secondary.id, 599_000_000L).isEmpty())
        reopened.reset(source.copy(container = YContainer.Unknown))
        checkpoint.restore(item, source.tracks, reopened)
        assertTrue(reopened.activeAt(primary.id, 35_000_000L).isEmpty())
    }

    @Test
    fun caption_history_bounds_bytes_and_packet_count_and_ignores_adaptive_or_bitmap_tracks() {
        val text = subtitle(2, YSubtitleFormat.Srt)
        val bitmap = subtitle(3, YSubtitleFormat.Pgs)
        val result = YDemuxOpenResult(YContainer.Matroska, tracks = listOf(text, bitmap))
        val cache = EmbeddedTextPacketHistory(maxBytes = 5, maxPackets = 2)
        cache.reset(result)
        assertEquals(setOf(text.id), cache.trackIds)

        fun packet(
            at: Long,
            data: String,
        ) = YCompressedSample(text.id, data.encodeToByteArray(), at, durationUs = 900L)

        cache.remember(packet(1, "abc"))
        cache.remember(packet(2, "def"))
        cache.remember(packet(3, "g"))
        cache.remember(packet(4, "h"))
        cache.remember(packet(5, "toolarge"))
        cache.remember(packet(6, "o").copy(durationUs = null))
        assertEquals(listOf(3L, 4L), cache.activeAt(text.id, 300L).map { it.presentationTimeUs })
        assertTrue(cache.activeAt(text.id, 2).isEmpty())
        cache.reset(result.copy(container = YContainer.Unknown))
        assertTrue(cache.trackIds.isEmpty())
        assertTrue(cache.activeAt(text.id, 300L).isEmpty())
    }

    private fun subtitle(
        index: Int,
        format: YSubtitleFormat,
    ) = YDemuxTrack(
        id = YTrackId(index),
        type = YDemuxTrackType.Subtitle,
        subtitle = YSubtitleTrackFormat(format, "application/x-subtitle"),
    )

    private fun awaitSample(
        node: AndroidDemuxReadAheadNode,
        fake: FakeDemuxer,
    ): YCompressedSample {
        val deadline = System.nanoTime() + 2_000_000_000L
        while (System.nanoTime() < deadline) {
            when (val result = node.pollSample()) {
                is YQueuedDemuxResult.Sample -> return result.value
                is YQueuedDemuxResult.Failed -> throw result.cause
                YQueuedDemuxResult.EndOfInput -> error("Unexpected end of input")
                YQueuedDemuxResult.Empty -> fake.awaitNextRead()
            }
        }
        error("Timed out waiting for demux read-ahead")
    }

    private fun awaitQueuedSamples(
        node: AndroidDemuxReadAheadNode,
        fake: FakeDemuxer,
        minimum: Int,
    ) {
        val deadline = System.nanoTime() + 2_000_000_000L
        while (System.nanoTime() < deadline) {
            if (node.snapshot().queuedSamples >= minimum) return
            fake.awaitNextRead()
        }
        error("Timed out waiting for queued samples")
    }

    private class FakeDemuxer(
        initial: List<YCompressedSample>,
        private val tracks: List<YDemuxTrack> = emptyList(),
    ) : YDemuxer {
        override val name: String = "fake"
        private var samples = ArrayDeque(initial)
        var samplesAfterSeek: List<YCompressedSample> = emptyList()
        var lastReadThread: String = ""
        var openCount = 0
        var selected = emptySet<YTrackId>()

        /** One permit per read: the read-ahead queue only changes when the owner thread reads. */
        private val reads = Semaphore(0)

        /**
         * Parks until the demuxer is read again instead of for a fixed interval. The bound covers
         * the gap between a read returning and the node publishing that sample, and the read
         * after which there are no more.
         */
        fun awaitNextRead() {
            reads.tryAcquire(READ_WAIT_MS, TimeUnit.MILLISECONDS)
        }

        override fun open(source: YDemuxSource): YDemuxOpenResult =
            YDemuxOpenResult(
                container = YContainer.Matroska,
                tracks = tracks,
            ).also { openCount++ }

        override fun selectTracks(trackIds: Set<YTrackId>) {
            selected = trackIds
        }

        override fun readSample(): YCompressedSample? {
            lastReadThread = Thread.currentThread().name
            return samples.removeFirstOrNull().also { reads.release() }
        }

        override fun seekTo(positionUs: Long) {
            samples = ArrayDeque(samplesAfterSeek)
        }

        override fun close() = Unit
    }

    private companion object {
        val TRACK = YTrackId(0)
        const val READ_WAIT_MS = 20L

        fun samples(
            start: Int,
            count: Int,
        ): List<YCompressedSample> =
            List(count) { offset ->
                val index = start + offset
                YCompressedSample(
                    trackId = TRACK,
                    data = ByteArray(1024 * 1024),
                    presentationTimeUs = index * 100_000L,
                    durationUs = 100_000L,
                )
            }
    }
}
