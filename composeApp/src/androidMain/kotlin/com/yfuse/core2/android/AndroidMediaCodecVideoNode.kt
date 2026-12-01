package com.yfuse.core2.android

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaCrypto
import android.media.MediaFormat
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.view.Surface
import androidx.annotation.RequiresApi
import com.yfuse.core.logging.AppLog
import com.yfuse.core2.graph.YVideoDecodeNode
import kotlinx.coroutines.CancellationException
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicLong

/** Android rejected output after this codec had already started. */
internal class VideoCodecOutputStateException(
    cause: IllegalStateException,
) : IllegalStateException("Started video decoder rejected output", cause)

/** Result of a non-blocking compressed-sample enqueue. */
internal enum class YCodecQueueResult {
    Queued,
    TryAgain,
}

internal sealed interface YCodecOutputResult {
    data object TryAgain : YCodecOutputResult

    data class Buffer(
        val index: Int,
        val presentationTimeUs: Long,
        val flags: Int,
        val size: Int,
        internal val codecTimestampIdentity: Long? = null,
    ) : YCodecOutputResult {
        val endOfStream: Boolean get() = flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
    }

    data class FormatChanged(
        val format: MediaFormat,
    ) : YCodecOutputResult
}

internal sealed interface YVideoFrameReleaseDecision {
    data object Hold : YVideoFrameReleaseDecision

    data object Drop : YVideoFrameReleaseDecision

    data class Render(
        val releaseTimeNs: Long,
    ) : YVideoFrameReleaseDecision
}

/** Shared direct-Surface pacing policy. It drops only frames that can no longer meet the master clock. */
internal fun videoFrameReleaseDecision(
    presentationTimeUs: Long,
    masterPositionUs: Long,
    desiredReleaseTimeNs: Long,
    nowNs: Long,
    maximumScheduleAheadUs: Long,
    lateDropThresholdNs: Long,
    lateImmediateAllowanceNs: Long,
): YVideoFrameReleaseDecision {
    require(maximumScheduleAheadUs >= 0L)
    require(lateDropThresholdNs >= 0L)
    require(lateImmediateAllowanceNs >= 0L)
    if (presentationTimeUs - masterPositionUs > maximumScheduleAheadUs) {
        return YVideoFrameReleaseDecision.Hold
    }
    if (desiredReleaseTimeNs < nowNs - lateDropThresholdNs) {
        return YVideoFrameReleaseDecision.Drop
    }
    return YVideoFrameReleaseDecision.Render(
        releaseTimeNs = desiredReleaseTimeNs.coerceAtLeast(nowNs - lateImmediateAllowanceNs),
    )
}

/**
 * A display Surface holds a released frame until its render timestamp. The Vulkan renderer's
 * ImageReader and Anime4K's SurfaceTexture draw a frame as soon as it arrives instead, so at the
 * usual lead of up to 250 ms their video ran that far ahead of the audio. Frames for those
 * outputs are released only this close to their time: about one refresh, which drawing and
 * composition then use up.
 */
internal const val PRESENT_ON_ARRIVAL_RELEASE_LEAD_NS = 16_000_000L

internal fun YVideoFrameReleaseDecision.Render.tooEarlyToPresentOnArrival(nowNs: Long): Boolean =
    releaseTimeNs > nowNs + PRESENT_ON_ARRIVAL_RELEASE_LEAD_NS

internal fun preserveFirstVideoFrame(
    decision: YVideoFrameReleaseDecision,
    firstFrameRendered: Boolean,
    nowNs: Long,
): YVideoFrameReleaseDecision =
    if (!firstFrameRendered && decision == YVideoFrameReleaseDecision.Drop) {
        YVideoFrameReleaseDecision.Render(nowNs)
    } else {
        decision
    }

/**
 * Core2's native video primitive: compressed access units enter MediaCodec and decoded output goes
 * straight to a Surface. No decoded YUV frame is copied back through the CPU or Compose.
 *
 * Direct mode dequeues/release buffers so the audio-master clock can schedule them. Tunnel mode is
 * different: the decoder may expose no app-owned output buffers at all, so callers observe its
 * sideband output with [setOnFrameRenderedListener] instead of draining it.
 */
internal class AndroidMediaCodecVideoNode(
    private val createDecoder: (String) -> MediaCodec = MediaCodec::createDecoderByType,
    private val createDecoderByName: (String) -> MediaCodec = MediaCodec::createByCodecName,
) : YVideoDecodeNode {
    override val name: String = "MediaCodec"

    private var codec: MediaCodec? = null
    private var started = false

    @Volatile private var animeOutput: AndroidAnime4KOutput? = null
    private var displaySurface: Surface? = null
    val anime4KActive: Boolean get() = animeOutput != null
    val anime4KDescription: String? get() = animeOutput?.description

    private var frameTimestampMapper: CodecFrameTimestampMapper? = null
    private val frameListenerVersion = AtomicLong()
    private val frameCallbackGate = Any()
    private var endOfStreamPositionUs: Long? = null
    private var inputQueuedSinceFlush = false

    val frameTimestampIdentityIsolated: Boolean get() = started && frameTimestampMapper != null

    val decoderName: String? get() = codec?.name

    /** Playback speed the decoder has to keep up with; see [realtimeOperatingRate]. */
    private var playbackSpeed = 1f

    /** The stream frame rate the started codec's operating rate was derived from, if it got one. */
    private var operatingFrameRate: Float? = null

    /**
     * Tells a started codec the rate it now has to sustain. A vendor that refuses the value throws
     * from setParameters; the codec then simply keeps its own pace, as it did before.
     */
    fun setPlaybackSpeed(speed: Float) {
        if (!speed.isFinite() || speed <= 0f || speed == playbackSpeed) return
        playbackSpeed = speed
        val frameRate = operatingFrameRate ?: return
        val decoder = codec?.takeIf { started } ?: return
        val rate = realtimeOperatingRate(frameRate, speed) ?: return
        runCatching {
            decoder.setParameters(Bundle().apply { putFloat(MediaFormat.KEY_OPERATING_RATE, rate) })
        }
    }

    fun configure(
        format: MediaFormat,
        surface: Surface,
        decoderName: String? = null,
        mediaCrypto: MediaCrypto? = null,
        isolateFrameTimestamps: Boolean = false,
        anime4KContext: Context? = null,
        realtimeHints: Boolean = true,
    ) {
        release()
        operatingFrameRate = null
        frameTimestampMapper = if (isolateFrameTimestamps) CodecFrameTimestampMapper() else null
        val mime =
            format.getString(MediaFormat.KEY_MIME)
                ?: error("Video MediaFormat is missing ${MediaFormat.KEY_MIME}")
        // The caller keeps one MediaFormat for the whole item and reconfigures from it on surface
        // recreation and tail-seek retries. Configure attempts must therefore never write to it:
        // a compatibility retry strips optional Dolby Vision metadata, and MediaCodec itself may
        // add keys, so a shared format would arrive at the next attempt already degraded.
        val working = format.copyForCodecAttempt().also(MediaFormat::applyVideoMaxInputSizeFloor)
        val secureDecoderName =
            if (mediaCrypto?.requiresSecureDecoderComponent(mime) == true) {
                working.setFeatureEnabled(MediaCodecInfo.CodecCapabilities.FEATURE_SecurePlayback, true)
                MediaCodecList(MediaCodecList.ALL_CODECS).findDecoderForFormat(working)
                    ?: error("No secure video decoder accepts the encrypted format")
            } else {
                null
            }
        if (mime == MIME_DOLBY_VISION && secureDecoderName == null) {
            configureDolbyVisionDecoder(
                format = working,
                surface = surface,
                plannedDecoderName = decoderName,
                mediaCrypto = mediaCrypto,
            )
            return
        }
        displaySurface = surface
        val animeMode =
            if (anime4KContext != null && mediaCrypto == null && secureDecoderName == null) {
                requestedAnime4KMode()
            } else {
                com.yfuse.core.data.Anime4KMode.Off
            }
        val transfer = working.integerOrNull(MediaFormat.KEY_COLOR_TRANSFER)
        val sdr =
            transfer != MediaFormat.COLOR_TRANSFER_ST2084 &&
                transfer != MediaFormat.COLOR_TRANSFER_HLG &&
                !working.containsKey(MediaFormat.KEY_HDR_STATIC_INFO) &&
                mime != MIME_DOLBY_VISION
        if (sdr && animeMode != com.yfuse.core.data.Anime4KMode.Off && anime4KContext != null) {
            animeOutput = AndroidAnime4KOutput.create(anime4KContext, surface, working, animeMode)
        }
        var decoder: MediaCodec? = null
        val requestedDecoderName = secureDecoderName ?: decoderName
        // Only where this attempt owns a copy of the format (see copyForCodecAttempt): before Q the
        // hints would be written into the caller's format, and a retry could not take them out.
        val hinted = realtimeHints && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
        val hintedFrameRate = if (hinted) working.applyRealtimeDecodeHints(playbackSpeed) else null
        try {
            val candidate =
                createPlannedVideoDecoder(
                    mime = mime,
                    decoderName = requestedDecoderName,
                    createByType = createDecoder,
                    createByName = createDecoderByName,
                )
            decoder = candidate
            candidate.configure(working, animeOutput?.decoderSurface ?: surface, mediaCrypto, 0)
            candidate.start()
            codec = candidate
            started = true
            operatingFrameRate = hintedFrameRate
        } catch (throwable: Throwable) {
            if (throwable is CancellationException) {
                runCatching { decoder?.release() }
                animeOutput?.close()
                animeOutput = null
                throw throwable
            }
            val attemptedDecoderName =
                decoder
                    ?.let { candidate -> runCatching { candidate.name }.getOrNull() }
                    .orEmpty()
                    .ifBlank { requestedDecoderName.orEmpty().ifBlank { mime } }
            runCatching { decoder?.release() }
            val retry = nextVideoDecoderRetry(realtimeHints = hinted, anime4K = animeOutput != null)
            if (retry != null) {
                animeOutput?.close()
                animeOutput = null
                // Try without optional performance hints before giving up the requested filter.
                configure(
                    format,
                    surface,
                    decoderName,
                    mediaCrypto,
                    isolateFrameTimestamps,
                    anime4KContext = anime4KContext.takeIf { retry.anime4K },
                    realtimeHints = retry.realtimeHints,
                )
                return
            }
            throw throwable.toVideoDecoderConfigurationException(
                mime = mime,
                profile = working.integerOrNull(MediaFormat.KEY_PROFILE),
                decoderName = attemptedDecoderName,
            )
        }
    }

    private fun configureDolbyVisionDecoder(
        format: MediaFormat,
        surface: Surface,
        plannedDecoderName: String?,
        mediaCrypto: MediaCrypto?,
    ) {
        val codecList = MediaCodecList(MediaCodecList.ALL_CODECS)
        val profile = format.integerOrNull(MediaFormat.KEY_PROFILE)
        val codecInfos =
            codecList.codecInfos.filter { info ->
                !info.isEncoder && info.supportedTypes.any { it.equals(MIME_DOLBY_VISION, ignoreCase = true) }
            }
        val profileMatches =
            profile
                ?.let { exactProfile ->
                    codecInfos
                        .filter { info -> info.supportsProfile(MIME_DOLBY_VISION, exactProfile) }
                        .map { it.name }
                }.orEmpty()
        val preferredDecoderName = runCatching { codecList.findDecoderForFormat(format) }.getOrNull()
        val candidateNames =
            orderedVideoDecoderNames(
                plannedDecoderName = plannedDecoderName,
                preferredDecoderName = preferredDecoderName,
                profileMatchingDecoderNames = profileMatches,
                mimeDecoderNames = codecInfos.map { it.name },
            )
        AppLog.info(
            category = "player.core2",
            event = "video_decoder_candidates",
            message = "YCore enumerated exact-format Dolby Vision decoders",
            attributes =
                mapOf(
                    "mime" to MIME_DOLBY_VISION,
                    "profile" to (profile?.toString() ?: "unknown"),
                    "planned" to plannedDecoderName.orEmpty(),
                    "preferred" to preferredDecoderName.orEmpty(),
                    "candidates" to candidateNames.joinToString(","),
                ),
        )
        if (candidateNames.isEmpty()) {
            throw YVideoDecoderConfigurationException(
                mime = MIME_DOLBY_VISION,
                profile = profile,
                failures = emptyList(),
            )
        }

        val variants =
            dolbyVisionConfigureVariants(
                androidApi = Build.VERSION.SDK_INT,
                hasCsd2 = format.containsKey(CSD_2),
                hasProfile = format.containsKey(MediaFormat.KEY_PROFILE),
            )
        val failures = mutableListOf<YVideoDecoderAttemptFailure>()
        variants.forEach { variant ->
            if (variant != YDolbyVisionConfigureVariant.Exact) {
                AppLog.warning(
                    category = "player.core2",
                    event = "video_decoder_compatibility_retry",
                    message = "YCore retried the local Dolby Vision decoder with optional metadata removed",
                    attributes =
                        mapOf(
                            "variant" to variant.diagnosticLabel,
                            "profile" to (profile?.toString() ?: "unknown"),
                        ),
                )
            }
            candidateNames.forEachIndexed { index, candidateName ->
                var decoder: MediaCodec? = null
                // Each candidate gets the variant applied to a pristine format. Stripping one
                // shared object would hand every later candidate in this loop a format that had
                // already lost metadata an earlier candidate happened to reject.
                val attemptFormat = format.copyForCodecAttempt().also(variant::applyTo)
                try {
                    val candidateDecoder = createDecoderByName(candidateName)
                    decoder = candidateDecoder
                    candidateDecoder.configure(attemptFormat, surface, mediaCrypto, 0)
                    candidateDecoder.start()
                    codec = candidateDecoder
                    started = true
                    AppLog.info(
                        category = "player.core2",
                        event = "video_decoder_selected",
                        message = "YCore started a Dolby Vision decoder with a device-local format",
                        attributes =
                            mapOf(
                                "decoder" to candidateName,
                                "profile" to (profile?.toString() ?: "unknown"),
                                "candidateIndex" to index.toString(),
                                "candidateCount" to candidateNames.size.toString(),
                                "variant" to variant.diagnosticLabel,
                            ),
                    )
                    return
                } catch (failure: Throwable) {
                    runCatching { decoder?.release() }
                    if (failure is CancellationException) throw failure
                    failures +=
                        failure.toVideoDecoderAttemptFailure(
                            "$candidateName[${variant.diagnosticLabel}]",
                        )
                }
            }
        }
        throw YVideoDecoderConfigurationException(
            mime = MIME_DOLBY_VISION,
            profile = profile,
            failures = failures,
        )
    }

    /** Changes the target without decoding through a texture or CPU buffer. */
    fun setOutputSurface(surface: Surface) {
        if (animeOutput != null) animeOutput?.setOutput(surface) else requireStartedCodec().setOutputSurface(surface)
        displaySurface = surface
    }

    /** Informational render evidence used by tunnel mode; never drives presentation timing. */
    fun setOnFrameRenderedListener(
        handler: Handler? = null,
        listener: ((presentationTimeUs: Long, nanoTime: Long) -> Unit)?,
    ) {
        val decoder = requireStartedCodec()
        val mapper = frameTimestampMapper
        val version =
            synchronized(frameCallbackGate) {
                mapper?.listenerChanged()
                frameListenerVersion.incrementAndGet()
            }
        val present: ((Long, Long) -> Unit)? =
            listener?.let { callback ->
                { presentationTimeUs, nanoTime ->
                    synchronized(frameCallbackGate) {
                        if (codec === decoder && frameListenerVersion.get() == version) {
                            val mediaTimeUs =
                                if (mapper ==
                                    null
                                ) {
                                    presentationTimeUs
                                } else {
                                    mapper.rendered(presentationTimeUs)
                                }
                            if (mediaTimeUs != null) callback(mediaTimeUs, nanoTime)
                        }
                    }
                }
            }
        animeOutput?.onPresented = present
        decoder.setOnFrameRenderedListener(
            present?.let { callback ->
                MediaCodec.OnFrameRenderedListener { _, presentationTimeUs, nanoTime ->
                    // Texture receipt is not evidence that a frame reached the display.
                    if (animeOutput == null) callback(presentationTimeUs, nanoTime)
                }
            },
            handler,
        )
    }

    /**
     * API 31+ evidence that a tunneled first frame is decoded and ready. Older releases simply do
     * not expose this callback, so callers must rely on the rendered-frame listener instead.
     */
    fun setOnFirstTunnelFrameReadyListener(
        handler: Handler? = null,
        listener: (() -> Unit)?,
    ): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
        val decoder = requireStartedCodec()
        Api31TunnelFrameReadyListener.set(decoder, handler, listener)
        return true
    }

    /**
     * Queues one complete encoded access unit. The compressed sample is copied only into the codec
     * input buffer; decoded output remains on the Surface path.
     */
    fun queueAccessUnit(
        data: ByteBuffer,
        presentationTimeUs: Long,
        flags: Int = 0,
        cryptoInfo: YExtractorCryptoInfo? = null,
    ): YCodecQueueResult {
        val decoder = requireStartedCodec()
        if (frameTimestampMapper?.canQueue() == false) return YCodecQueueResult.TryAgain
        val inputIndex = decoder.dequeueInputBuffer(0L)
        if (inputIndex < 0) return YCodecQueueResult.TryAgain
        // A dequeued input buffer already belongs to this generation; only flush() returns it.
        inputQueuedSinceFlush = true

        val input = decoder.getInputBuffer(inputIndex) ?: error("MediaCodec input buffer unavailable")
        input.clear()
        val sample = data.duplicate()
        val size = sample.remaining()
        require(size <= input.remaining()) {
            "Encoded access unit ($size bytes) exceeds MediaCodec input buffer (${input.remaining()} bytes)"
        }
        input.put(sample)
        val encrypted = flags and MediaExtractorFlags.ENCRYPTED != 0
        require(encrypted == (cryptoInfo != null)) { "Encrypted video sample metadata is inconsistent" }
        val mapper = frameTimestampMapper
        val codecTimeUs = mapper?.queue(presentationTimeUs) ?: presentationTimeUs
        try {
            if (cryptoInfo == null) {
                decoder.queueInputBuffer(
                    inputIndex,
                    0,
                    size,
                    codecTimeUs,
                    flags.toCodecInputFlags(),
                )
            } else {
                decoder.queueSecureInputBuffer(
                    inputIndex,
                    0,
                    cryptoInfo.toMediaCodecCryptoInfo(),
                    codecTimeUs,
                    flags.toCodecInputFlags(),
                )
            }
        } catch (failure: Throwable) {
            mapper?.cancelQueue(codecTimeUs)
            throw failure
        }
        return YCodecQueueResult.Queued
    }

    /** Applies per-access-unit HDR10+ ITU-T T.35 metadata when the platform codec supports it. */
    fun setHdr10PlusMetadata(payload: ByteArray): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || payload.isEmpty()) return false
        return runCatching {
            requireStartedCodec().setParameters(
                Bundle().apply { putByteArray(MediaCodec.PARAMETER_KEY_HDR10_PLUS_INFO, payload) },
            )
            true
        }.getOrDefault(false)
    }

    fun queueEndOfStream(presentationTimeUs: Long): YCodecQueueResult {
        val decoder = requireStartedCodec()
        if (frameTimestampMapper?.canQueue() == false) return YCodecQueueResult.TryAgain
        val inputIndex = decoder.dequeueInputBuffer(0L)
        if (inputIndex < 0) return YCodecQueueResult.TryAgain
        inputQueuedSinceFlush = true
        val mapper = frameTimestampMapper
        val codecTimeUs = mapper?.queue(presentationTimeUs) ?: presentationTimeUs.coerceAtLeast(0L)
        try {
            decoder.queueInputBuffer(inputIndex, 0, 0, codecTimeUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            endOfStreamPositionUs = presentationTimeUs
        } catch (failure: Throwable) {
            mapper?.cancelQueue(codecTimeUs)
            throw failure
        }
        return YCodecQueueResult.Queued
    }

    /** Non-blocking output dequeue. The caller owns the returned buffer until releaseOutput(). */
    fun dequeueOutput(): YCodecOutputResult {
        val decoder = requireStartedCodec()
        animeOutput?.failure?.let { failure ->
            val target = displaySurface?.takeIf { it.isValid }
            if (target != null) {
                decoder.setOutputSurface(target)
                animeOutput?.close()
                animeOutput = null
                AppLog.warning(
                    category = "player.anime4k",
                    event = "direct_fallback",
                    message = "Anime4K output failed; restored direct output",
                    throwable = failure,
                )
            }
        }
        val info = MediaCodec.BufferInfo()
        val outputIndex =
            try {
                decoder.dequeueOutputBuffer(info, 0L)
            } catch (failure: IllegalStateException) {
                if (failure is MediaCodec.CodecException &&
                    (failure.isTransient || failure.isRecoverable)
                ) {
                    throw failure
                }
                throw VideoCodecOutputStateException(failure)
            }
        return when (outputIndex) {
            MediaCodec.INFO_TRY_AGAIN_LATER -> YCodecOutputResult.TryAgain
            MediaCodec.INFO_OUTPUT_FORMAT_CHANGED ->
                YCodecOutputResult.FormatChanged(decoder.outputFormat)
            else -> {
                if (outputIndex < 0) return YCodecOutputResult.TryAgain
                if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) {
                    decoder.releaseOutputBuffer(outputIndex, false)
                    return YCodecOutputResult.TryAgain
                }
                val mapper = frameTimestampMapper
                val restoredTimeUs = mapper?.dequeue(info.presentationTimeUs)
                val endOfStream = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                if (mapper != null && restoredTimeUs == null && info.size == 0 && !endOfStream) {
                    decoder.releaseOutputBuffer(outputIndex, false)
                    return YCodecOutputResult.TryAgain
                }
                val mediaTimeUs =
                    if (mapper == null) {
                        info.presentationTimeUs
                    } else {
                        restoredTimeUs ?: if (endOfStream && info.size == 0) {
                            endOfStreamPositionUs ?: 0L
                        } else {
                            decoder.releaseOutputBuffer(outputIndex, false)
                            throw CodecTimestampIdentityException()
                        }
                    }
                YCodecOutputResult.Buffer(
                    index = outputIndex,
                    presentationTimeUs = mediaTimeUs,
                    flags = info.flags,
                    size = info.size,
                    codecTimestampIdentity = if (restoredTimeUs != null) info.presentationTimeUs else null,
                )
            }
        }
    }

    /**
     * Releases a decoded frame directly to the Surface. A non-null [renderTimeNs] uses Android's
     * timed release API; null renders immediately. `render=false` discards without touching a GPU.
     */
    fun releaseOutput(
        output: YCodecOutputResult.Buffer,
        render: Boolean,
        renderTimeNs: Long? = null,
        alignToVsync: Boolean = true,
    ) {
        val decoder = requireStartedCodec()
        val mapper = frameTimestampMapper
        val token = output.codecTimestampIdentity
        if (mapper != null && token != null && !mapper.release(token, render)) return
        try {
            if (!render) {
                decoder.releaseOutputBuffer(output.index, false)
            } else if (renderTimeNs != null) {
                val aligned = if (alignToVsync) AndroidVideoVsyncSampler.align(renderTimeNs) else renderTimeNs
                animeOutput?.recordFrame(aligned, token ?: output.presentationTimeUs)
                decoder.releaseOutputBuffer(output.index, aligned)
            } else {
                animeOutput?.recordFrame(
                    (token ?: output.presentationTimeUs) * 1_000L,
                    token ?: output.presentationTimeUs,
                )
                decoder.releaseOutputBuffer(output.index, true)
            }
        } catch (failure: Throwable) {
            if (token != null) mapper?.cancelRelease(token)
            throw failure
        }
    }

    /**
     * Discards decoder input for a seek. A decoder that took no input buffer since it was configured
     * or flushed has nothing to discard; flushing a codec straight after start() gained nothing and
     * was part of the startup sequence that failed NativeDirect on one tablet (incident E).
     */
    override fun flush() {
        animeOutput?.flush()
        synchronized(frameCallbackGate) { frameTimestampMapper?.flush() }
        endOfStreamPositionUs = null
        if (started && inputQueuedSinceFlush) codec?.flush()
        inputQueuedSinceFlush = false
    }

    override fun release() {
        synchronized(frameCallbackGate) {
            frameListenerVersion.incrementAndGet()
            frameTimestampMapper?.flush()
            frameTimestampMapper = null
        }
        endOfStreamPositionUs = null
        inputQueuedSinceFlush = false
        val decoder = codec
        codec = null
        val wasStarted = started
        started = false
        if (decoder != null) {
            if (wasStarted) runCatching { decoder.stop() }
            runCatching { decoder.release() }
        }
        animeOutput?.close()
        animeOutput = null
        displaySurface = null
    }

    private fun requireStartedCodec(): MediaCodec =
        checkNotNull(codec).also {
            check(started) { "MediaCodec video node has not been configured" }
        }
}

internal data class YVideoDecoderAttemptFailure(
    val decoderName: String,
    val errorType: String,
    val diagnosticInfo: String? = null,
    val errorCode: Int? = null,
    val recoverable: Boolean = false,
    val transient: Boolean = false,
)

internal class YVideoDecoderConfigurationException(
    val mime: String,
    val profile: Int?,
    val failures: List<YVideoDecoderAttemptFailure>,
) : RuntimeException(
        "No local MediaCodec decoder accepted $mime; profile=${profile ?: "unknown"}; " +
            failures.take(8).joinToString(" | ") { failure ->
                "decoder=${failure.decoderName.safeDecoderDiagnostic()} " +
                    "type=${failure.errorType.safeDecoderDiagnostic()} " +
                    "code=${failure.errorCode ?: "unknown"} " +
                    "detail=${failure.diagnosticInfo?.safeDecoderDiagnostic() ?: "unknown"} " +
                    "recoverable=${failure.recoverable} transient=${failure.transient}"
            },
    )

private fun String.safeDecoderDiagnostic(): String =
    take(160).map { if (it.isLetterOrDigit() || it in "._:-") it else '_' }.joinToString("")

internal fun orderedVideoDecoderNames(
    plannedDecoderName: String?,
    preferredDecoderName: String?,
    profileMatchingDecoderNames: List<String>,
    mimeDecoderNames: List<String>,
): List<String> =
    buildList {
        plannedDecoderName?.takeIf(String::isNotBlank)?.let(::add)
        preferredDecoderName?.takeIf(String::isNotBlank)?.let(::add)
        addAll(profileMatchingDecoderNames.filter(String::isNotBlank))
        addAll(mimeDecoderNames.filter(String::isNotBlank))
    }.distinct()

/**
 * Returns a format a configure attempt may modify freely.
 *
 * `MediaFormat`'s copy constructor and `removeKey` both arrived in API 29. Below that the variants
 * that strip metadata are never produced ([dolbyVisionConfigureVariants] returns only `Exact`), so
 * returning the original is safe; the one remaining in-place write there is the secure-playback
 * feature flag, which is idempotent for a given encrypted item.
 */
internal fun MediaFormat.copyForCodecAttempt(): MediaFormat =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) MediaFormat(this) else this

internal enum class YDolbyVisionConfigureVariant(
    val diagnosticLabel: String,
) {
    Exact("exact"),
    WithoutCsd2("without-csd-2"),
    WithoutCsd2AndProfile("without-csd-2-and-profile"),
    ;

    fun applyTo(format: MediaFormat) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        when (this) {
            Exact -> Unit
            WithoutCsd2 -> format.removeKey(CSD_2)
            WithoutCsd2AndProfile -> {
                format.removeKey(CSD_2)
                format.removeKey(MediaFormat.KEY_PROFILE)
            }
        }
    }
}

internal fun dolbyVisionConfigureVariants(
    androidApi: Int,
    hasCsd2: Boolean,
    hasProfile: Boolean,
): List<YDolbyVisionConfigureVariant> =
    buildList {
        add(YDolbyVisionConfigureVariant.Exact)
        if (androidApi < Build.VERSION_CODES.Q) return@buildList
        if (hasCsd2) add(YDolbyVisionConfigureVariant.WithoutCsd2)
        if (hasProfile) add(YDolbyVisionConfigureVariant.WithoutCsd2AndProfile)
    }.distinct()

private fun MediaCodecInfo.supportsProfile(
    mime: String,
    profile: Int,
): Boolean =
    runCatching {
        getCapabilitiesForType(mime).profileLevels.any { it.profile == profile }
    }.getOrDefault(false)

/**
 * Marks the decode real-time and asks for the rate playback at [speed] needs. Without them some
 * vendor decoders run at a power-saving pace and drop frames at 1.5x or 2x. Returns the frame rate
 * the operating rate came from, or null when the stream declares none.
 */
private fun MediaFormat.applyRealtimeDecodeHints(speed: Float): Float? {
    setInteger(MediaFormat.KEY_PRIORITY, REALTIME_CODEC_PRIORITY)
    val frameRate =
        if (containsKey(MediaFormat.KEY_FRAME_RATE)) {
            runCatching { getFloat(MediaFormat.KEY_FRAME_RATE) }
                .recoverCatching { getInteger(MediaFormat.KEY_FRAME_RATE).toFloat() }
                .getOrNull()
        } else {
            null
        }
    val rate = frameRate?.let { realtimeOperatingRate(it, speed) } ?: return null
    setFloat(MediaFormat.KEY_OPERATING_RATE, rate)
    return frameRate
}

/** Frames per second a decoder must sustain for [frameRate] content played at [speed]. */
internal fun realtimeOperatingRate(
    frameRate: Float,
    speed: Float,
): Float? {
    if (!frameRate.isFinite() || frameRate <= 0f || !speed.isFinite() || speed <= 0f) return null
    return (frameRate * speed).takeIf { it.isFinite() && it > 0f }
}

internal data class VideoDecoderRetry(
    val realtimeHints: Boolean,
    val anime4K: Boolean,
)

/** Optional hints may be rejected even when the decoder supports Anime4K's texture output. */
internal fun nextVideoDecoderRetry(
    realtimeHints: Boolean,
    anime4K: Boolean,
): VideoDecoderRetry? =
    when {
        realtimeHints -> VideoDecoderRetry(realtimeHints = false, anime4K = anime4K)
        anime4K -> VideoDecoderRetry(realtimeHints = false, anime4K = false)
        else -> null
    }

/** MediaFormat.KEY_PRIORITY: 0 is real-time, 1 best effort. */
private const val REALTIME_CODEC_PRIORITY = 0

private fun MediaFormat.integerOrNull(key: String): Int? =
    if (containsKey(key)) {
        runCatching { getInteger(key) }.getOrNull()
    } else {
        null
    }

private fun Throwable.toVideoDecoderAttemptFailure(decoderName: String): YVideoDecoderAttemptFailure =
    if (this is MediaCodec.CodecException) {
        YVideoDecoderAttemptFailure(
            decoderName = decoderName,
            errorType = this::class.simpleName ?: "CodecException",
            diagnosticInfo = diagnosticInfo,
            errorCode = errorCode,
            recoverable = isRecoverable,
            transient = isTransient,
        )
    } else {
        YVideoDecoderAttemptFailure(
            decoderName = decoderName,
            errorType = this::class.simpleName ?: "unknown",
        )
    }

internal fun Throwable.toVideoDecoderConfigurationException(
    mime: String,
    profile: Int?,
    decoderName: String,
): YVideoDecoderConfigurationException =
    YVideoDecoderConfigurationException(
        mime = mime,
        profile = profile,
        failures = listOf(toVideoDecoderAttemptFailure(decoderName)),
    )

/** Keeps API 31-only verifier types out of [AndroidMediaCodecVideoNode] on Android 10 and older. */
@RequiresApi(Build.VERSION_CODES.S)
private object Api31TunnelFrameReadyListener {
    fun set(
        codec: MediaCodec,
        handler: Handler?,
        listener: (() -> Unit)?,
    ) {
        codec.setOnFirstTunnelFrameReadyListener(
            handler,
            listener?.let { callback ->
                MediaCodec.OnFirstTunnelFrameReadyListener { callback() }
            },
        )
    }
}

internal fun <T> createPlannedVideoDecoder(
    mime: String,
    decoderName: String?,
    createByType: (String) -> T,
    createByName: (String) -> T,
): T =
    decoderName
        ?.takeIf(String::isNotBlank)
        ?.let(createByName)
        ?: createByType(mime)

internal fun emptyTailSeekRetryTarget(
    currentTargetUs: Long,
    retryCount: Int,
    maxRetries: Int = DEFAULT_EMPTY_TAIL_SEEK_RETRIES,
    retryStepUs: Long = DEFAULT_EMPTY_TAIL_SEEK_RETRY_STEP_US,
): Long? {
    require(currentTargetUs >= 0L)
    require(retryCount >= 0)
    require(maxRetries >= 0)
    require(retryStepUs > 0L)
    if (currentTargetUs == 0L || retryCount >= maxRetries) return null
    return (currentTargetUs - retryStepUs).coerceAtLeast(0L)
}

/** MediaExtractor's SYNC bit matches MediaCodec's key-frame bit. */
private fun Int.toCodecInputFlags(): Int =
    if (this and MediaExtractorFlags.SYNC != 0) {
        MediaCodec.BUFFER_FLAG_KEY_FRAME
    } else {
        0
    }

/** Kept local so the video node does not depend on MediaExtractor at runtime. */
private object MediaExtractorFlags {
    const val SYNC = 1
    const val ENCRYPTED = 2
}

private const val DEFAULT_EMPTY_TAIL_SEEK_RETRY_STEP_US = 1_000_000L
private const val DEFAULT_EMPTY_TAIL_SEEK_RETRIES = 3
private const val MIME_DOLBY_VISION = "video/dolby-vision"
private const val CSD_2 = "csd-2"

internal class CodecTimestampIdentityException :
    IllegalStateException("Video decoder rewrote queued frame timestamp identity")
