package com.yfuse.core2.android

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import com.yfuse.core2.api.YPlaybackException
import com.yfuse.core2.api.YPlaybackFailureCategory
import com.yfuse.core2.api.YPlaybackFailureStage
import java.io.IOException
import java.nio.ByteBuffer
import java.util.ArrayDeque
import java.util.TreeMap
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Single-owner MediaExtractor executor with a bounded compressed-sample queue.
 *
 * MediaExtractor and its MediaDataSource may block while resolving a remote byte range. Keeping
 * those calls off NativeDirect's codec/render pump lets already queued MediaCodec and AudioTrack
 * output continue while the next range is fetched. Seek and track selection are serialized through
 * the same owner because MediaExtractor is not thread-safe.
 */
internal class AndroidMediaExtractorReadAheadNode(
    @Volatile private var delegate: YPlatformExtractorSource,
    private val seekTimeoutMs: Long = 10_000L,
    private val ownerTimeoutMs: Long = 30_000L,
    private val acquireMemoryLease: () -> PlaybackMemoryLease = {
        AndroidPlaybackMemoryBudget.acquire(PlaybackBufferKind.Demux, MAXIMUM_PLAYBACK_DEMUX_BYTES)
    },
) {
    constructor(
        context: Context,
        onBlockingReadStateChanged: ((Boolean) -> Unit)? = null,
    ) : this(
        AndroidMediaExtractorDemuxNode(
            context = context,
            onBlockingReadStateChanged = onBlockingReadStateChanged,
        ),
    )

    private val monitor = Any()
    private val samples = ArrayDeque<YExtractorSample>()
    private var executor: ExecutorService? = null
    private var opened = false
    private var readAheadEnabled = false
    private var selectedTracks = emptySet<Int>()
    private var bufferingTracks = emptySet<Int>()
    private var endOfInput = false
    private var failure: Throwable? = null
    private var fillScheduled = false
    private var sampleCapacity = DEFAULT_SAMPLE_CAPACITY_BYTES
    private var targetAheadUs = DEFAULT_HIGH_WATERMARK_US
    private var maximumQueueBytes = DEFAULT_PLAYBACK_DEMUX_BYTES
    private var memoryLease: PlaybackMemoryLease? = null

    private fun memoryBudgetBytes() =
        minOf(
            MAXIMUM_PLAYBACK_DEMUX_BYTES,
            memoryLease?.limitBytes ?: DEFAULT_PLAYBACK_DEMUX_BYTES,
        )

    private fun queueBudgetBytes() = minOf(maximumQueueBytes, memoryBudgetBytes())

    // History and unread samples share one memory grant. Keep a continuous suffix per required
    // track, including the packets a forward seek skips. A rewind still needs a real sync frame.
    private val sampleHistory = ArrayDeque<YExtractorSample>()
    private var historyBytes = 0L

    fun acceptedSample(sample: YExtractorSample) {
        synchronized(monitor) {
            if (sample.queueGeneration == sampleGeneration) retainSampleLocked(sample)
        }
    }

    private fun retainSampleLocked(sample: YExtractorSample) {
        if (sample.trackIndex !in selectedTracks) return
        if (sample.cryptoInfo != null) {
            clearHistoryLocked()
            return
        }
        sampleHistory.addLast(sample)
        historyBytes += sample.data.remaining()
        trimHistoryLocked()
    }

    private fun trimHistoryLocked() {
        val budget = minOf(queueBudgetBytes() / 4, 32L * 1024 * 1024)
        while (historyBytes > budget || sampleHistory.size > 4096) {
            historyBytes -= sampleHistory.removeFirst().data.remaining()
        }
    }

    private fun clearHistoryLocked() {
        sampleHistory.clear()
        historyBytes = 0L
    }

    private var queuedBytes = 0L
    private val queuedTimestamps = mutableMapOf<Int, TreeMap<Long, Int>>()
    private var starvationCount = 0L
    private var starved = false
    private var hasDeliveredSample = false
    private var generation = 0L
    private var sampleGeneration = 0L
    private var queueResetGeneration = 0L

    @Volatile private var ownerFailure: Throwable? = null

    @Volatile private var lastTimeoutDuringRemoteRead: Boolean = false

    @Volatile var readsAborted: Boolean = false
        private set

    @Volatile
    private var latestTransportQoeSnapshot: YTransportPrefetchQoeSnapshot? = null

    /**
     * Track formats read once on the owner when the source opens. MediaExtractor formats do not
     * change after open, and the playback pump asks for them on every embedded subtitle sample and
     * every track list; asking the owner instead parked the pump behind a read-ahead fill that can
     * wait seconds on the network.
     */
    @Volatile
    private var openedFormats: List<MediaFormat>? = null

    /** Owner work submitted by a caller and not yet started; the fill loop yields to it. */
    private val pendingOwnerControls = AtomicInteger()

    private val transportQoeRefreshScheduled = AtomicBoolean(false)

    val name: String get() = delegate.name

    fun open(
        source: YAndroidMediaSource,
        preparedSource: YPlatformExtractorSource? = null,
    ) {
        check(ownerFailure == null) { "Previous extractor operation has not retired" }
        synchronized(monitor) {
            if (memoryLease == null) {
                memoryLease = acquireMemoryLease()
            }
            opened = false
            readAheadEnabled = false
            selectedTracks = emptySet()
            clearQueueLocked()
            latestTransportQoeSnapshot = null
            transportQoeRefreshScheduled.set(false)
        }
        openedFormats = null
        runOnOwner {
            if (preparedSource == null) {
                delegate.open(source)
            } else {
                delegate.release()
                delegate = preparedSource
            }
            openedFormats = (0 until delegate.trackCount).map(delegate::trackFormat)
            synchronized(monitor) {
                opened = true
                readsAborted = false
                ownerSelectedTracks = emptySet()
                selectedTracks = emptySet()
                resetQueueStateLocked()
            }
        }
    }

    val trackCount: Int get() = openedFormats?.size ?: runOnOwner { delegate.trackCount }

    /**
     * The format read when the source opened. A caller that changes it for a codec attempt copies it
     * first (see copyForCodecAttempt), as it did when each call returned a fresh extractor copy.
     */
    fun trackFormat(index: Int): MediaFormat =
        openedFormats?.getOrNull(index) ?: runOnOwner { delegate.trackFormat(index) }

    fun findFirstTrack(mimePrefix: String): Int? {
        val formats = openedFormats ?: return runOnOwner { delegate.findFirstTrack(mimePrefix) }
        return formats
            .indexOfFirst { format -> format.getString(MediaFormat.KEY_MIME).startsWithIgnoringCase(mimePrefix) }
            .takeIf { it >= 0 }
    }

    fun readSourcePrefix(maximumBytes: Int): ByteArray? = runOnOwner { delegate.readSourcePrefix(maximumBytes) }

    /** Returns once owner work queued before this call has run; a fill in flight yields to it. */
    internal fun awaitOwnerTurn() = runOnOwner { }

    fun drmInitializationData(schemeUuid: java.util.UUID): ByteArray? =
        runOnOwner { delegate.drmInitializationData(schemeUuid) }

    fun setMediaBitRateBitsPerSecond(value: Long) {
        runOnOwner { delegate.setMediaBitRateBitsPerSecond(value) }
        requestTransportQoeRefresh()
    }

    /**
     * Returns the last completed transport snapshot immediately.
     *
     * The transport MediaDataSource serializes foreground random-access reads. Calling its
     * synchronized QoE snapshot directly from the NativeDirect codec/render pump can therefore
     * make diagnostics wait behind a slow network Range request and stop MediaCodec/AudioTrack
     * draining. Refresh the snapshot on the MediaExtractor owner instead and keep playback-side
     * observation strictly non-blocking.
     */
    fun transportQoeSnapshot(): YTransportPrefetchQoeSnapshot? {
        requestTransportQoeRefresh()
        return latestTransportQoeSnapshot
    }

    /**
     * How long the foreground range fetch has been outstanding, read live rather than from
     * [latestTransportQoeSnapshot].
     *
     * The snapshot above is refreshed on the owner executor, which is the same single thread that
     * blocks inside the fetch, so a snapshot can never carry the duration of the stall that is
     * holding it up - it just goes stale. Reading the transport's volatile marker directly is what
     * makes a blocked pump visible in diagnostics.
     */
    fun blockedForegroundReadMs(): Long = delegate.blockedForegroundReadMs()

    fun cancelPendingRead() = delegate.cancelPendingRead()

    /** Stops admission too: cancelling a single range cannot stop a seek scanning many ranges. */
    fun abortPendingReads() {
        readsAborted = true
        delegate.cancelPendingRead()
        delegate.abortPendingReads()
    }

    fun updatePlaybackWindow(window: YTransportPlaybackWindow) = delegate.updatePlaybackWindow(window)

    fun configureSampleCapacity(bytes: Int) {
        require(bytes > 0)
        synchronized(monitor) { sampleCapacity = bytes }
    }

    /**
     * Applies a [com.yfuse.core2.network.YBufferController] plan to the compressed queue.
     *
     * A fixed three-second watermark is a local-playback figure. The Enhanced session already
     * re-plans its read-ahead from measured throughput, so NativeDirect kept the shallowest queue
     * of the two exactly on the weak links where depth matters.
     */
    fun configureBufferPlan(
        targetAheadUs: Long,
        maximumBytes: Long,
    ) {
        require(targetAheadUs > 0L && maximumBytes > 0L)
        val fill =
            synchronized(monitor) {
                if (targetAheadUs == this.targetAheadUs && maximumBytes == maximumQueueBytes) {
                    return
                }
                this.targetAheadUs = targetAheadUs
                maximumQueueBytes = maximumBytes
                trimHistoryLocked()
                !queueAtHighWatermarkLocked()
            }
        if (fill) requestFill()
    }

    /**
     * Startup can select tracks without filling from the container's initial position. Metadata
     * reads and a resume seek must finish before [startReadAhead] queues any sample I/O; otherwise
     * those owner-thread commands wait behind a whole forward buffer that the seek discards.
     */
    fun selectTracks(
        trackIndices: Set<Int>,
        startReadAhead: Boolean = true,
        bufferingTrackIndices: Set<Int> = trackIndices,
    ) {
        synchronized(monitor) {
            readAheadEnabled = false
            selectedTracks = emptySet()
            clearQueueLocked()
        }
        delegate.cancelPendingRead()
        runOnOwner {
            val previous = synchronized(monitor) { ownerSelectedTracks }
            previous.minus(trackIndices).forEach(delegate::unselectTrack)
            trackIndices.minus(previous).forEach(delegate::selectTrack)
            synchronized(monitor) {
                ownerSelectedTracks = trackIndices
                selectedTracks = trackIndices
                bufferingTracks = bufferingTrackIndices.intersect(trackIndices)
                resetQueueStateLocked()
                readAheadEnabled = startReadAhead
            }
        }
        requestFill()
    }

    fun startReadAhead() {
        synchronized(monitor) {
            if (!opened) return
            readAheadEnabled = true
            requestFillLocked()
        }
    }

    fun pauseReadAhead() {
        synchronized(monitor) {
            readAheadEnabled = false
            generation++
        }
        delegate.cancelPendingRead()
    }

    /** Reposition the retained queue without touching the extractor or its in-flight read.
     * All required tracks must cover the target; video must retain a preceding sync sample.
     * Samples remain in decode order, including reordered PTS after the chosen keyframe.
     */
    fun seekBuffered(
        positionUs: Long,
        videoTrackIndex: Int?,
        audioPrerollTrack: Int? = null,
    ): BufferedSeekResult =
        synchronized(monitor) {
            if (!opened ||
                readsAborted ||
                failure != null ||
                (samples.isEmpty() && sampleHistory.isEmpty()) ||
                bufferingTracks.isEmpty()
            ) {
                return BufferedSeekResult("queue_unavailable")
            }
            val retained = sampleHistory + samples
            for (track in bufferingTracks) {
                val times = queuedTimestamps[track]
                val history = sampleHistory.filter { it.trackIndex == track }
                val start = listOfNotNull(times?.firstKey(), history.minOfOrNull { it.presentationTimeUs }).minOrNull()
                val end = listOfNotNull(times?.lastKey(), history.maxOfOrNull { it.presentationTimeUs }).maxOrNull()
                if (start == null || end == null || positionUs !in start..end) {
                    return BufferedSeekResult(
                        "track_outside_range",
                        missingTrack = track,
                        fromUs = start,
                        throughUs = end,
                    )
                }
            }
            val anchor =
                if (videoTrackIndex != null) {
                    retained
                        .indexOfLast {
                            it.trackIndex == videoTrackIndex &&
                                it.presentationTimeUs <= positionUs &&
                                it.flags and MediaExtractor.SAMPLE_FLAG_SYNC != 0
                        }.takeIf { it >= 0 } ?: return BufferedSeekResult("missing_sync")
                } else {
                    retained.indexOfFirst { it.presentationTimeUs >= positionUs }.takeIf { it >= 0 }
                        ?: return BufferedSeekResult("track_outside_range")
                }
            val anchorUs = retained[anchor].presentationTimeUs
            // Do not change the read generation: an in-flight tail sample still belongs here.
            // A separate sample generation rejects packets held by the caller before this seek.
            sampleGeneration++
            clearHistoryLocked()
            samples.clear()
            queuedTimestamps.clear()
            queuedBytes = 0L
            retained.forEachIndexed { index, sample ->
                val keep =
                    if (sample.trackIndex ==
                        videoTrackIndex
                    ) {
                        index >= anchor
                    } else if (sample.trackIndex == audioPrerollTrack) {
                        // AAC needs overlap for decoder priming, not the entire video GOP.
                        sample.presentationTimeUs >= maxOf(anchorUs, positionUs - 250_000L)
                    } else {
                        sample.presentationTimeUs >= anchorUs
                    }
                if (keep) {
                    val fresh = sample.copy(queueGeneration = sampleGeneration)
                    samples.addLast(fresh)
                    addTimestampLocked(fresh)
                    queuedBytes += fresh.data.remaining()
                } else {
                    retainSampleLocked(sample)
                }
            }
            starved = false
            requestFillLocked()
            BufferedSeekResult("hit", anchorUs)
        }

    fun seekTo(positionUs: Long) {
        val resume =
            synchronized(monitor) {
                val current = selectedTracks
                selectedTracks = emptySet()
                clearQueueLocked()
                current
            }
        delegate.cancelPendingRead()
        try {
            runOnOwner(timeoutMs = seekTimeoutMs) {
                delegate.seekTo(positionUs)
                synchronized(monitor) {
                    selectedTracks = resume
                    resetQueueStateLocked()
                }
            }
        } catch (failure: IOException) {
            synchronized(monitor) {
                if (opened && selectedTracks.isEmpty() && resume.isNotEmpty()) {
                    selectedTracks = resume
                }
            }
            if (failure.cause !is TimeoutException) throw failure
            if (lastTimeoutDuringRemoteRead) {
                throw YPlaybackException(
                    category = YPlaybackFailureCategory.Network,
                    stage = YPlaybackFailureStage.Seek,
                    safeDetail = "Platform seek timed out during remote read",
                    cause = failure,
                )
            }
            // This is an aggregate platform operation timeout, not proof of a network failure.
            // Let the router try enhanced demux rather than replaying the same platform seek.
            throw YPlaybackException(
                category = YPlaybackFailureCategory.Container,
                stage = YPlaybackFailureStage.Seek,
                safeDetail = "Platform seek timed out; enhanced demux required",
                cause = failure,
            )
        } catch (failure: Throwable) {
            synchronized(monitor) {
                if (opened && selectedTracks.isEmpty() && resume.isNotEmpty()) {
                    selectedTracks = resume
                }
            }
            throw failure
        }
        requestFill()
    }

    fun pollSample(excludedTrackIndex: Int? = null): YQueuedExtractorResult {
        synchronized(monitor) {
            val sample =
                if (excludedTrackIndex == null) {
                    samples.pollFirst()
                } else {
                    val iterator = samples.iterator()
                    var selected: YExtractorSample? = null
                    while (iterator.hasNext()) {
                        val candidate = iterator.next()
                        if (candidate.trackIndex != excludedTrackIndex) {
                            iterator.remove()
                            selected = candidate
                            break
                        }
                    }
                    selected
                }
            if (sample != null) {
                removeTimestampLocked(sample)
                queuedBytes = (queuedBytes - sample.data.remaining()).coerceAtLeast(0L)
                starved = false
                hasDeliveredSample = true
                requestFillLocked()
                return YQueuedExtractorResult.Sample(sample)
            }
            if (samples.isEmpty()) failure?.let { return YQueuedExtractorResult.Failed(it) }
            // End-of-input is terminal only after all samples, including samples for a temporarily
            // excluded/backpressured track, have been consumed.
            if (endOfInput && samples.isEmpty()) return YQueuedExtractorResult.EndOfInput
            if (samples.isNotEmpty()) return YQueuedExtractorResult.Empty
            if (!starved) {
                starved = true
                // The initial asynchronous fill is startup latency, not a rebuffer starvation.
                if (hasDeliveredSample) starvationCount++
            }
            requestFillLocked()
            return YQueuedExtractorResult.Empty
        }
    }

    fun returnSample(sample: YExtractorSample) {
        synchronized(monitor) {
            if (!opened || sample.queueGeneration != sampleGeneration) return
            samples.addFirst(sample)
            addTimestampLocked(sample)
            queuedBytes += sample.data.remaining()
            starved = false
        }
    }

    fun snapshot(): YExtractorReadAheadSnapshot =
        synchronized(monitor) {
            val liveThroughput = delegate.liveTransportThroughput()
            YExtractorReadAheadSnapshot(
                queuedSamples = samples.size,
                queuedBytes = queuedBytes,
                bufferedDurationUs = bufferedDurationUsLocked(),
                bufferedFromUs = bufferingTracks.maxOfOrNull { queuedTimestamps[it]?.firstKey() ?: 0L } ?: 0L,
                bufferedThroughUs =
                    bufferingTracks
                        .takeIf {
                            it.isNotEmpty()
                        }?.map { queuedTimestamps[it]?.lastKey() ?: 0L }
                        ?.minOrNull()
                        ?: 0L,
                starvationCount = starvationCount,
                starved = starved && samples.isEmpty() && !endOfInput,
                targetAheadUs = targetAheadUs,
                throughputBitsPerSecond = liveThroughput ?: latestTransportQoeSnapshot?.throughputBitsPerSecond ?: 0L,
                throughputMeasured = liveThroughput != null || latestTransportQoeSnapshot?.throughputMeasured == true,
                endOfInput = endOfInput || failure != null,
                atCapacity = samples.isNotEmpty() && queuedBytes + historyBytes >= queueBudgetBytes(),
                trackBufferedDurationUs = trackBufferedDurationsUsLocked(),
                generation = sampleGeneration,
                memoryBudgetBytes = memoryBudgetBytes(),
                queueBudgetBytes = queueBudgetBytes(),
            )
        }

    fun release() = releaseOnOwner(timeoutMs = 2_000L)

    private fun releaseOnOwner(timeoutMs: Long?) {
        val owner =
            synchronized(monitor) {
                opened = false
                readAheadEnabled = false
                selectedTracks = emptySet()
                clearQueueLocked()
                memoryLease?.close()
                memoryLease = null
                latestTransportQoeSnapshot = null
                transportQoeRefreshScheduled.set(false)
                executor
            }
        openedFormats = null
        if (owner != null) {
            abortPendingReads()
            runOnOwner(timeoutMs = timeoutMs, retiring = true) {
                delegate.release()
                ownerStagingBuffer = null
                synchronized(monitor) {
                    ownerSelectedTracks = emptySet()
                    resetQueueStateLocked()
                }
                ownerFailure = null
            }
        }
    }

    /** Final worker cleanup outlives a timed-out join. The owner may still be returning from seek. */
    fun close() {
        releaseOnOwner(timeoutMs = null)
        val owner = synchronized(monitor) { executor.also { executor = null } }
        owner?.shutdownNow()
    }

    private var ownerSelectedTracks = emptySet<Int>()

    /** Owner-thread only. Never read or written from the playback pump. */
    private var ownerStagingBuffer: ByteBuffer? = null

    private fun requestFill() {
        synchronized(monitor) { requestFillLocked() }
    }

    private fun requestFillLocked() {
        if (
            !opened ||
            !readAheadEnabled ||
            selectedTracks.isEmpty() ||
            endOfInput ||
            failure != null ||
            fillScheduled ||
            queueAtHighWatermarkLocked()
        ) {
            return
        }
        fillScheduled = true
        owner().execute(::fillToHighWatermark)
    }

    private fun requestTransportQoeRefresh() {
        val owner =
            synchronized(monitor) {
                val activeOwner = executor
                if (
                    !opened ||
                    activeOwner == null ||
                    !transportQoeRefreshScheduled.compareAndSet(false, true)
                ) {
                    null
                } else {
                    activeOwner
                }
            } ?: return

        runCatching {
            owner.execute {
                try {
                    val snapshot = delegate.transportQoeSnapshot()
                    synchronized(monitor) {
                        if (opened) latestTransportQoeSnapshot = snapshot
                    }
                } finally {
                    transportQoeRefreshScheduled.set(false)
                }
            }
        }.onFailure {
            transportQoeRefreshScheduled.set(false)
        }
    }

    /**
     * Owner-thread staging buffer for [AndroidMediaExtractorDemuxNode.readSample].
     *
     * A fill runs whenever the queue drops below the watermark, which in steady state is about
     * once per consumed sample. Allocating the staging buffer per fill therefore meant tens of
     * multi-MiB `allocateDirect` calls per second - each of them zeroing the whole block and
     * leaving native memory for the collector to reclaim. It is owner-confined, so a plain field
     * that only grows is enough.
     */
    private fun stagingBuffer(capacity: Int): ByteBuffer {
        // readSample() clears the target itself, so a buffer that is large enough is reusable as is.
        ownerStagingBuffer?.takeIf { it.capacity() >= capacity }?.let { return it }
        return ByteBuffer.allocateDirect(capacity).also { ownerStagingBuffer = it }
    }

    private fun fillToHighWatermark() {
        var readingGeneration = synchronized(monitor) { generation }
        try {
            val capacity = synchronized(monitor) { sampleCapacity }
            val buffer = stagingBuffer(capacity)
            while (true) {
                // A seek, a track change or a query waits behind this loop on the single owner
                // thread. Stop between samples and let it run; the finally below queues the next fill.
                if (pendingOwnerControls.get() > 0) return
                synchronized(monitor) {
                    if (
                        !opened ||
                        !readAheadEnabled ||
                        selectedTracks.isEmpty() ||
                        endOfInput ||
                        failure != null ||
                        queueAtHighWatermarkLocked()
                    ) {
                        return
                    }
                    readingGeneration = generation
                }
                val readingQueueResetGeneration = synchronized(monitor) { queueResetGeneration }
                val extracted = delegate.readSample(buffer)
                if (synchronized(monitor) {
                        !opened ||
                            !readAheadEnabled ||
                            selectedTracks.isEmpty() ||
                            generation != readingGeneration
                    }
                ) {
                    return
                }
                val copied =
                    extracted?.let { sample ->
                        val bytes = ByteArray(sample.data.remaining())
                        sample.data.duplicate().get(bytes)
                        sample.copy(data = ByteBuffer.wrap(bytes), queueGeneration = readingGeneration)
                    }
                if (copied != null) delegate.advance()
                synchronized(monitor) {
                    // Once delegate.advance() has consumed the sample, retain it as long as the
                    // queue was not cleared (e.g. pauseReadAhead raced between read and enqueue, or
                    // trySeekBuffered trimmed only the head while keeping the tail).
                    if (!opened ||
                        selectedTracks.isEmpty() ||
                        queueResetGeneration != readingQueueResetGeneration ||
                        (copied == null && (!readAheadEnabled || generation != readingGeneration))
                    ) {
                        return
                    }
                    if (copied == null) {
                        endOfInput = true
                        return
                    }
                    val fresh = copied.copy(queueGeneration = sampleGeneration)
                    samples.addLast(fresh)
                    addTimestampLocked(fresh)
                    queuedBytes += copied.data.remaining()
                    starved = false
                    if (!readAheadEnabled || generation != readingGeneration) return
                }
            }
        } catch (throwable: Throwable) {
            synchronized(monitor) {
                if (generation == readingGeneration) {
                    failure = throwable
                    endOfInput = true
                }
            }
        } finally {
            synchronized(monitor) {
                fillScheduled = false
                if (!queueAtHighWatermarkLocked()) requestFillLocked()
            }
        }
    }

    private fun queueAtHighWatermarkLocked(): Boolean =
        (samples.isNotEmpty() && queuedBytes + historyBytes >= queueBudgetBytes()) ||
            (samples.size >= MINIMUM_SAMPLES_BEFORE_TIME_LIMIT && bufferedDurationUsLocked() >= targetAheadUs)

    private fun bufferedDurationUsLocked(): Long = trackBufferedDurationsUsLocked().values.minOrNull() ?: 0L

    private fun trackBufferedDurationsUsLocked(): Map<Int, Long> =
        bufferingTracks.associateWith { track ->
            val times = queuedTimestamps[track]
            if (times.isNullOrEmpty()) 0L else (times.lastKey() - times.firstKey()).coerceAtLeast(0L)
        }

    // Maintain bounds incrementally: scanning every queued packet on every fill and codec pump
    // made a deeper buffer increasingly expensive. Counts preserve duplicate and reordered PTS.
    private fun addTimestampLocked(sample: YExtractorSample) {
        val times = queuedTimestamps.getOrPut(sample.trackIndex) { TreeMap() }
        times[sample.presentationTimeUs] = (times[sample.presentationTimeUs] ?: 0) + 1
    }

    private fun removeTimestampLocked(sample: YExtractorSample) {
        val times = queuedTimestamps[sample.trackIndex] ?: return
        val count = times[sample.presentationTimeUs] ?: return
        if (count == 1) {
            times.remove(sample.presentationTimeUs)
        } else {
            times[sample.presentationTimeUs] = count - 1
        }
        if (times.isEmpty()) queuedTimestamps.remove(sample.trackIndex)
    }

    private fun resetQueueStateLocked() {
        clearQueueLocked()
        endOfInput = false
        failure = null
        starved = false
        hasDeliveredSample = false
    }

    private fun clearQueueLocked() {
        generation++
        sampleGeneration++
        queueResetGeneration++
        clearHistoryLocked()
        samples.clear()
        queuedTimestamps.clear()
        queuedBytes = 0L
        starved = false
    }

    private fun owner(): ExecutorService =
        synchronized(monitor) {
            executor ?: Executors
                .newSingleThreadExecutor { runnable ->
                    Thread(runnable, "$EXTRACTOR_THREAD_NAME-${threadIndex.incrementAndGet()}").apply {
                        priority = Thread.NORM_PRIORITY + 1
                        isDaemon = true
                    }
                }.also { executor = it }
        }

    private fun <T> runOnOwner(
        timeoutMs: Long? = ownerTimeoutMs,
        retiring: Boolean = false,
        block: () -> T,
    ): T {
        if (!retiring) ownerFailure?.let { throw IOException("Extractor owner is awaiting retirement", it) }
        pendingOwnerControls.incrementAndGet()
        val future =
            try {
                owner().submit(
                    Callable {
                        pendingOwnerControls.decrementAndGet()
                        block()
                    },
                )
            } catch (rejected: Throwable) {
                pendingOwnerControls.decrementAndGet()
                throw rejected
            }
        return await(future, timeoutMs)
    }

    private fun <T> await(
        future: Future<T>,
        timeoutMs: Long?,
    ): T {
        try {
            lastTimeoutDuringRemoteRead = false
            return if (timeoutMs == null) future.get() else future.get(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (timeout: TimeoutException) {
            lastTimeoutDuringRemoteRead = delegate.blockedForegroundReadMs() > 0L
            val failure = IOException("Platform extractor operation exceeded ${timeoutMs}ms", timeout)
            ownerFailure = failure
            // Leave the owner task queued/running. Release is a barrier behind it; a replacement
            // must never race an extractor still inside a native call.
            abortPendingReads()
            throw failure
        } catch (failure: ExecutionException) {
            throw failure.cause ?: failure
        }
    }

    private companion object {
        val threadIndex = AtomicInteger()
    }
}

internal data class BufferedSeekResult(
    val reason: String,
    val anchorUs: Long? = null,
    val missingTrack: Int? = null,
    val fromUs: Long? = null,
    val throughUs: Long? = null,
) {
    val hit: Boolean get() = anchorUs != null

    fun diagnosticBounds(): Map<String, String> =
        buildMap {
            anchorUs?.let { put("anchorUs", it.toString()) }
            missingTrack?.let { put("missingTrack", it.toString()) }
            fromUs?.let { put("trackStartUs", it.toString()) }
            throughUs?.let { put("trackEndUs", it.toString()) }
        }
}

internal sealed interface YQueuedExtractorResult {
    data class Sample(
        val value: YExtractorSample,
    ) : YQueuedExtractorResult

    data class Failed(
        val cause: Throwable,
    ) : YQueuedExtractorResult

    data object Empty : YQueuedExtractorResult

    data object EndOfInput : YQueuedExtractorResult
}

internal data class YExtractorReadAheadSnapshot(
    val bufferedThroughUs: Long = 0L,
    /** Latest first queued timestamp across the required tracks; not the playback clock. */
    val bufferedFromUs: Long = 0L,
    val queuedSamples: Int,
    val queuedBytes: Long,
    val bufferedDurationUs: Long,
    val starvationCount: Long,
    val starved: Boolean,
    val targetAheadUs: Long = DEFAULT_HIGH_WATERMARK_US,
    /** Aggregate transport throughput, or 0 before the first measured busy period. */
    val throughputBitsPerSecond: Long = 0L,
    val throughputMeasured: Boolean = false,
    val endOfInput: Boolean = false,
    val atCapacity: Boolean = false,
    val trackBufferedDurationUs: Map<Int, Long> = emptyMap(),
    /** Changes when the queue is invalidated so consumers discard stale buffering state. */
    val generation: Long = 0L,
    val memoryBudgetBytes: Long = DEFAULT_PLAYBACK_DEMUX_BYTES,
    val queueBudgetBytes: Long = memoryBudgetBytes,
)

private const val EXTRACTOR_THREAD_NAME = "YCore-PlatformDemux"
private const val DEFAULT_SAMPLE_CAPACITY_BYTES = 8 * 1024 * 1024
private const val MINIMUM_SAMPLES_BEFORE_TIME_LIMIT = 8
private const val DEFAULT_HIGH_WATERMARK_US = 3_000_000L

private fun String?.startsWithIgnoringCase(prefix: String): Boolean =
    this?.startsWith(prefix, ignoreCase = true) == true
