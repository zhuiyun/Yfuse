package com.yfuse.core2.android

import android.content.Context
import com.yfuse.core2.api.YBufferSnapshot
import com.yfuse.core2.api.YMediaItem
import com.yfuse.core2.api.YOutputEvidenceResetReason
import com.yfuse.core2.api.YPlaybackException
import com.yfuse.core2.api.YPlaybackFailureCategory
import com.yfuse.core2.api.YPlaybackPhase
import com.yfuse.core2.api.YPlaybackRoute
import com.yfuse.core2.api.YPlayer
import com.yfuse.core2.api.YPlayerDiagnostics
import com.yfuse.core2.api.YPlayerOpenRequest
import com.yfuse.core2.api.YPlayerState
import com.yfuse.core2.api.YTrackType
import com.yfuse.core2.api.YVideoOutput
import com.yfuse.core2.api.invalidateOutputEvidence
import com.yfuse.core2.demux.shownVideoSize
import com.yfuse.core2.render.YFrameRateSwitchMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.Executors

/**
 * Unified YPlayer wrapper for Android multimedia tunneling.
 *
 * Tunnel is deliberately narrow: platform demux, a proven tunneled video decoder, HW_AV_SYNC audio,
 * 1.0x playback, and direct sideband Surface output. AdaptiveCore2 owns every escape hatch back to
 * NativeDirect when the user asks for a feature that breaks that hardware contract.
 */
internal class AndroidNativeTunnelYPlayer(
    context: Context,
    private val request: YPlayerOpenRequest,
    private val routeEvaluator: AndroidCore2RouteEvaluator = AndroidCore2RouteEvaluator(context),
    private val initialDecision: YCore2RouteDecision? = null,
    private val allowAudioPassthrough: Boolean = true,
    private val frameRateSwitchMode: YFrameRateSwitchMode = YFrameRateSwitchMode.SeamlessOnly,
    private val preferredRemoteBufferTargetUs: Long? = null,
) : YPlayer,
    AndroidSerializedPlayerRelease,
    AndroidVideoOutputDetach {
    private val mutableState =
        MutableStateFlow(
            YPlayerState(
                phase = YPlaybackPhase.Idle,
                playbackRequested = request.autoPlay,
                positionMs = request.startPositionMs,
                currentIndex = request.startIndex,
                itemCount = request.items.size,
                diagnostics =
                    YPlayerDiagnostics(
                        route = YPlaybackRoute.NativeTunnel,
                        demuxer = "MediaExtractor",
                        renderer = "MediaCodec tunnel sideband + HW_AV_SYNC AudioTrack",
                        reason = "YCore 2.0 NativeTunnel",
                    ),
            ),
        )
    override val state: StateFlow<YPlayerState> = mutableState.asStateFlow()
    override val playbackRequested: Boolean get() = mutableState.value.playbackRequested

    private val appContext = context.applicationContext
    private val playbackDispatcher =
        Executors
            .newSingleThreadExecutor { runnable ->
                Thread(runnable, "YCore-Tunnel").apply { isDaemon = true }
            }.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + playbackDispatcher)
    private val commands = Channel<Command>(Channel.UNLIMITED)

    /** Conflated hint that wakes an idle run loop as soon as a command is queued. */
    private val wakeSignal = Channel<Unit>(Channel.CONFLATED)

    @Volatile
    private var released = false

    @Volatile
    private var activeSession: AndroidNativeTunnelSession? = null

    @Volatile
    private var releasedAtMs: Long? = null

    // A worker cancelled before its first instruction never acquired a session.
    @Volatile private var cleanupCompleted = true

    private val worker: Job =
        scope.launch { runLoop() }.also { job ->
            job.invokeOnCompletion { playbackDispatcher.close() }
        }

    override fun prepare() = send(Command.Prepare)

    override fun setVideoOutput(output: YVideoOutput?): Boolean {
        if (released || output != null && output !is AndroidSurfaceVideoOutput) return false
        send(Command.SetVideoOutput(output as AndroidSurfaceVideoOutput?))
        return true
    }

    override fun detachVideoOutput(detached: CompletableDeferred<Unit>) {
        confirmVideoDetachAfterWorkerRelease(worker, this, detached)
        if (released) return
        send(Command.SetVideoOutput(null, detached))
    }

    override fun play() {
        if (released) return
        mutableState.updateState {
            it.copy(playbackRequested = true, error = null, errorCategory = null)
        }
        send(Command.Play)
    }

    override fun pause() {
        if (released) return
        mutableState.updateState {
            it.copy(
                playbackRequested = false,
                playing = false,
                buffering = false,
                diagnostics = it.diagnostics.copy(renderedFrameRate = null),
            )
        }
        send(Command.Pause)
    }

    override fun seekTo(positionMs: Long) {
        if (released) return
        val target = positionMs.coerceAtLeast(0L)
        mutableState.updateState {
            it.copy(
                positionMs = target,
                bufferedPositionMs = target,
                bufferSnapshot = YBufferSnapshot(sessionId = it.bufferSnapshot.sessionId),
                buffering = it.playbackRequested,
                diagnostics = it.diagnostics.copy(renderedFrameRate = null),
            )
        }
        send(Command.Seek(target * MICROS_PER_MILLISECOND))
    }

    override fun setSpeed(speed: Float) {
        if (released || !speed.isFinite() || speed <= 0f) return
        if (kotlin.math.abs(speed - 1f) <= SPEED_EPSILON) {
            mutableState.updateState { it.copy(speed = 1f) }
            return
        }
        // AdaptiveCore2 observes this typed capability escape and rebuilds the item as Direct.
        commands.trySend(Command.Pause)
        mutableState.updateState {
            it.copy(
                phase = YPlaybackPhase.Failed,
                playing = false,
                buffering = false,
                error = "硬件 Tunnel 不支持变速，切换普通原生路径",
                errorCategory = YPlaybackFailureCategory.Unknown,
                diagnostics =
                    it.diagnostics.copy(
                        reason = "NativeTunnel supports 1.0x only; route handover required",
                    ),
            )
        }
    }

    override fun selectTrack(
        type: YTrackType,
        id: String,
    ) {
        if (released) return
        val selected =
            when (type) {
                YTrackType.Audio -> mutableState.value.audioTracks.any { it.id == id && it.selected }
                YTrackType.Subtitle -> false
            }
        if (selected) return
        commands.trySend(Command.Pause)
        mutableState.updateState {
            it.copy(
                phase = YPlaybackPhase.Failed,
                playing = false,
                buffering = false,
                error = "Tunnel 当前不支持热切轨道，切换普通原生路径",
                errorCategory = YPlaybackFailureCategory.Unknown,
                diagnostics =
                    it.diagnostics.copy(reason = "Track change requires NativeDirect handover"),
            )
        }
    }

    override fun selectItem(index: Int) {
        if (released || index !in request.items.indices) return
        mutableState.updateState {
            it.copy(
                phase = YPlaybackPhase.Preparing,
                playing = false,
                buffering = it.playbackRequested,
                positionMs = 0L,
                bufferedPositionMs = 0L,
                bufferSnapshot = YBufferSnapshot(),
                currentIndex = index,
                error = null,
                errorCategory = null,
            )
        }
        send(Command.SelectItem(index))
    }

    override fun currentPositionMs(): Long = mutableState.value.positionMs

    override fun setAudioDelayMs(delayMs: Long): Boolean = !released && delayMs == 0L

    override fun retry() = send(Command.Prepare)

    override val releaseCompleted: Boolean get() = worker.isCompleted && cleanupCompleted

    override suspend fun releaseAndJoin() {
        release()
        check(
            withContext(NonCancellable) {
                withTimeoutOrNull(5_000L) {
                    worker.join()
                    true
                }
            } == true &&
                cleanupCompleted,
        ) {
            "Previous tunneled decoder did not finish releasing; replacement was not started"
        }
    }

    override fun release() {
        if (released) return
        releasedAtMs = System.nanoTime() / 1_000_000L
        released = true
        try {
            activeSession?.cancelPendingRead()
        } finally {
            commands.close()
            wakeSignal.trySend(Unit)
            worker.cancel()
            scope.cancel()
        }
        mutableState.update { current ->
            current.copy(
                phase = YPlaybackPhase.Idle,
                playing = false,
                playbackRequested = false,
                buffering = false,
            )
        }
    }

    private fun send(command: Command) {
        if (released) return
        commands.trySend(command)
        wakeSignal.trySend(Unit)
    }

    private fun publishRebufferStats(rebufferTracker: com.yfuse.core2.api.YRebufferTracker) {
        val stats = rebufferTracker.stop(releasedAtMs ?: System.nanoTime() / 1_000_000L)
        mutableState.updateState {
            it.copy(
                diagnostics =
                    it.diagnostics.copy(
                        bufferEvents = stats.events,
                        rebufferDurationMs = stats.durationMs,
                        longestRebufferMs = stats.longestMs,
                    ),
            )
        }
    }

    private fun updateFailureState(failure: Throwable) {
        val typed = failure as? YPlaybackException
        mutableState.updateState {
            it.copy(
                phase = YPlaybackPhase.Failed,
                playing = false,
                playbackRequested = false,
                buffering = false,
                error = "YCore 2.0 Tunnel 路径失败，切换普通原生路径",
                errorCategory = typed?.category ?: YPlaybackFailureCategory.Unknown,
                diagnostics =
                    it.diagnostics
                        .invalidateOutputEvidence(YOutputEvidenceResetReason.DecoderReconfigured)
                        .copy(
                            // Same contract as NativeDirect: a transient read lets the router
                            // reopen this route in place before it leaves Tunnel.
                            recoverableNetworkFailure =
                                typed?.category == YPlaybackFailureCategory.Network &&
                                    isRecoverableMediaReadFailure(typed.cause),
                            videoOutput = "停止",
                            audioOutput = "停止",
                            reason =
                                typed?.stage?.let { stage -> "NativeTunnel failed at ${stage.name}" }
                                    ?: "NativeTunnel failed before typed-stage classification",
                        ),
            )
        }
    }

    private suspend fun runLoop() {
        cleanupCompleted = false
        val session =
            AndroidNativeTunnelSession(
                appContext,
                frameRateSwitchMode = frameRateSwitchMode,
                preferredRemoteBufferTargetUs = preferredRemoteBufferTargetUs,
            )
        activeSession = session
        var surfaceOutput: AndroidSurfaceVideoOutput? = null
        var currentIndex = request.startIndex
        var pendingInitialDecision = initialDecision
        val rebufferTracker =
            com.yfuse.core2.api
                .YRebufferTracker()
        var requestedPlay = request.autoPlay
        var preparationRequested = false
        var prepared = false
        var lastPublishNs = 0L
        var nativeDolbyVisionRoute = false

        fun finishRebuffer() = publishRebufferStats(rebufferTracker)

        fun publishFailure(failure: Throwable) {
            if (failure is CancellationException) throw failure
            finishRebuffer()
            prepared = false
            runCatching { session.close() }
            nativeDolbyVisionRoute = false
            requestedPlay = false
            updateFailureState(failure)
        }

        fun prepareCurrent(positionUs: Long) {
            rebufferTracker.discontinuity(System.nanoTime() / 1_000_000L)
            nativeDolbyVisionRoute = false
            mutableState.updateState {
                it.copy(
                    diagnostics =
                        it.diagnostics.invalidateOutputEvidence(
                            YOutputEvidenceResetReason.SourceChanged,
                        ),
                )
            }
            val surface = surfaceOutput?.surface?.takeIf { it.isValid }
            if (surface == null) {
                prepared = false
                mutableState.updateState {
                    it.copy(
                        phase = YPlaybackPhase.Preparing,
                        playing = false,
                        buffering = requestedPlay,
                        diagnostics = it.diagnostics.copy(videoOutput = "等待 Surface"),
                    )
                }
                return
            }
            val item = request.items[currentIndex]
            val decision =
                pendingInitialDecision
                    .takeIf { currentIndex == request.startIndex }
                    .also { pendingInitialDecision = null } ?: routeEvaluator.evaluate(
                    item,
                    preferTunnel = true,
                    allowAudioPassthrough = allowAudioPassthrough,
                )
            check(decision?.nativeTunnelExecutable == true) {
                "Media item is not eligible for YCore NativeTunnel"
            }
            nativeDolbyVisionRoute =
                decision.probe.dolbyVisionConfig != null &&
                decision.plan.outputHdrType == com.yfuse.core2.capability.YHdrType.DolbyVision
            session.open(
                source = item.toAndroidTunnelSource(),
                surface = surface,
                startPositionUs = positionUs.coerceAtLeast(0L),
                decoderName = decision.plan.decoderName,
                runtimeCapabilityKey = decision.runtimeCapabilityKey(),
                dolbyVisionConfig = decision.probe.dolbyVisionConfig,
                audioPreference = item.initialTrackSelection?.audio,
                sourceBitRateBitsPerSecond = item.sourceHints?.bitrateBitsPerSecond ?: 0L,
            )
            prepared = true
            val snapshot = session.snapshot()
            // The surface takes the shape of non-square pixels; nothing in a tunnel stretches them.
            val (shownWidth, shownHeight) =
                shownVideoSize(
                    width = decision.probe.playbackRequest.video.width,
                    height = decision.probe.playbackRequest.video.height,
                    rotationDegrees = 0,
                    pixelAspectRatio = decision.probe.pixelAspectRatio ?: 1.0,
                )
            mutableState.updateState {
                it.copy(
                    phase = YPlaybackPhase.Ready,
                    playing = false,
                    buffering = requestedPlay,
                    durationMs = snapshot.durationUs / MICROS_PER_MILLISECOND,
                    bufferSnapshot = snapshot.bufferSnapshot,
                    bufferedPositionMs = snapshot.bufferedPositionMs,
                    currentIndex = currentIndex,
                    itemCount = request.items.size,
                    speed = 1f,
                    audioTracks = session.audioTracks(),
                    error = null,
                    errorCategory = null,
                    diagnostics =
                        it.diagnostics.copy(
                            route = YPlaybackRoute.NativeTunnel,
                            recoverableNetworkFailure = false,
                            container = decision.probe.playbackRequest.container.name,
                            decoder =
                                listOfNotNull(snapshot.videoDecoderName, snapshot.audioDecoderName)
                                    .joinToString(" + "),
                            renderer = "Tunnel sideband + HW_AV_SYNC AudioTrack",
                            videoCodec = decision.probe.videoMime,
                            videoWidth = shownWidth,
                            videoHeight = shownHeight,
                            frameRate = decision.probe.playbackRequest.video.frameRate,
                            renderedFrameRate = null,
                            audioCodec = decision.probe.audioMime.orEmpty(),
                            dynamicRange = decision.plan.outputHdrType.name,
                            videoOutput = "等待 Tunnel 首帧",
                            audioOutput = "等待 HW_AV_SYNC 时钟",
                            videoOutputVerified = false,
                            audioOutputVerified = false,
                            // Promoted only after the tunnel decoder emits a frame-render callback.
                            dolbyVisionOutput = false,
                            immersiveAudioCarrierOutput = false,
                            dolbyAtmosOutput = false,
                            spatialAudioOutput = false,
                            headTrackingAvailable = false,
                            reason = decision.plan.reason,
                        ),
                )
            }
            if (requestedPlay) session.play()
        }

        fun publishSnapshot(force: Boolean = false) {
            if (!prepared || released || mutableState.value.phase == YPlaybackPhase.Failed) return
            val now = System.nanoTime()
            if (!force && now - lastPublishNs < STATE_PUBLISH_INTERVAL_NS) return
            lastPublishNs = now
            val snapshot = session.snapshot()
            if (snapshot.ended) requestedPlay = false
            val rebuffers =
                rebufferTracker.observe(
                    now / 1_000_000L,
                    requestedPlay,
                    snapshot.buffering,
                    snapshot.videoOutputVerified || snapshot.audioClockReady,
                )
            mutableState.updateState {
                it.copy(
                    phase = if (snapshot.ended) YPlaybackPhase.Ended else YPlaybackPhase.Ready,
                    playing = snapshot.playing,
                    buffering = snapshot.buffering,
                    playbackRequested = requestedPlay,
                    positionMs = snapshot.positionUs / MICROS_PER_MILLISECOND,
                    bufferSnapshot = snapshot.bufferSnapshot,
                    bufferedPositionMs = snapshot.bufferedPositionMs,
                    diagnostics =
                        it.diagnostics.copy(
                            decoder =
                                listOfNotNull(snapshot.videoDecoderName, snapshot.audioDecoderName)
                                    .joinToString(" + "),
                            videoOutput = snapshot.videoOutputLabel,
                            audioOutput =
                                if (snapshot.audioClockReady) {
                                    "HW_AV_SYNC AudioTrack"
                                } else {
                                    "等待 HW_AV_SYNC 时钟"
                                },
                            videoOutputVerified = snapshot.videoOutputVerified,
                            renderedFrameRate = snapshot.renderedFrameRate,
                            renderer =
                                if (snapshot.tunneledOutput) {
                                    "Tunnel sideband + HW_AV_SYNC AudioTrack"
                                } else {
                                    "暂停定位帧 · MediaCodec Surface（音频暂停）"
                                },
                            bufferEvents = rebuffers.events,
                            rebufferDurationMs = rebuffers.durationMs,
                            longestRebufferMs = rebuffers.longestMs,
                            sourceQueueBytes = snapshot.sourceQueueBytes,
                            sourceBufferedMs = snapshot.sourceBufferedUs / MICROS_PER_MILLISECOND,
                            sourceStarvationCount = snapshot.sourceStarvationCount,
                            audioOutputVerified = snapshot.audioClockReady,
                            audioOutputRoute = snapshot.audioOutputRoute,
                            audioOutputRouteVerified = snapshot.audioOutputRouteVerified,
                            audioOutputFingerprint = snapshot.audioOutputFingerprint,
                            dolbyVisionOutput = snapshot.videoOutputVerified && nativeDolbyVisionRoute,
                        ),
                )
            }
        }

        try {
            while (scope.isActive) {
                val pendingCommands = mutableListOf<Command>()
                while (true) {
                    val command = commands.tryReceive().getOrNull() ?: break
                    pendingCommands += command
                }
                val handled = pendingCommands.isNotEmpty()
                for (command in pendingCommands) {
                    try {
                        when (command) {
                            Command.Prepare -> {
                                preparationRequested = true
                                if (!prepared) {
                                    prepareCurrent(mutableState.value.positionMs * MICROS_PER_MILLISECOND)
                                }
                            }
                            Command.Play -> {
                                preparationRequested = true
                                requestedPlay = true
                                if (prepared) {
                                    session.play()
                                } else {
                                    prepareCurrent(mutableState.value.positionMs * MICROS_PER_MILLISECOND)
                                }
                            }
                            Command.Pause -> {
                                requestedPlay = false
                                if (prepared) session.pause()
                            }
                            is Command.Seek -> {
                                rebufferTracker.discontinuity(System.nanoTime() / 1_000_000L)
                                if (prepared) {
                                    session.seekTo(command.positionUs)
                                    mutableState.updateState {
                                        it.copy(
                                            diagnostics =
                                                it.diagnostics
                                                    .invalidateOutputEvidence(YOutputEvidenceResetReason.Seek)
                                                    .copy(
                                                        videoOutput = "等待 Tunnel 首帧",
                                                        audioOutput = "等待 HW_AV_SYNC 时钟",
                                                    ),
                                        )
                                    }
                                }
                            }
                            is Command.SetVideoOutput -> {
                                val previous = surfaceOutput
                                surfaceOutput = command.output
                                val next = command.output?.surface?.takeIf { it.isValid }
                                if (next == null) {
                                    val positionUs =
                                        if (prepared) {
                                            session.snapshot().positionUs
                                        } else {
                                            mutableState.value.positionMs * MICROS_PER_MILLISECOND
                                        }
                                    session.close().also { command.detached?.complete(Unit) }
                                    prepared = false
                                    mutableState.updateState {
                                        it.copy(
                                            playing = false,
                                            buffering = requestedPlay,
                                            positionMs = positionUs / MICROS_PER_MILLISECOND,
                                            diagnostics =
                                                it.diagnostics
                                                    .invalidateOutputEvidence(
                                                        YOutputEvidenceResetReason.SurfaceChanged,
                                                    ).copy(videoOutput = "等待 Surface"),
                                        )
                                    }
                                } else if (prepared && previous?.surface?.isValid == true) {
                                    session.setOutputSurface(next)
                                    mutableState.updateState {
                                        it.copy(
                                            diagnostics =
                                                it.diagnostics
                                                    .invalidateOutputEvidence(
                                                        YOutputEvidenceResetReason.SurfaceChanged,
                                                    ).copy(videoOutput = "等待 Tunnel 首帧"),
                                        )
                                    }
                                } else if (prepared) {
                                    val positionUs = session.snapshot().positionUs
                                    session.close()
                                    prepared = false
                                    prepareCurrent(positionUs)
                                } else if (!prepared && preparationRequested) {
                                    prepareCurrent(mutableState.value.positionMs * MICROS_PER_MILLISECOND)
                                }
                            }
                            is Command.SelectItem -> {
                                preparationRequested = true
                                currentIndex = command.index
                                session.close()
                                prepared = false
                                prepareCurrent(0L)
                            }
                        }
                        publishSnapshot(force = true)
                    } catch (failure: Throwable) {
                        if (failure is CancellationException) throw failure
                        publishFailure(failure)
                        break
                    }
                }

                val didWork =
                    if (prepared) {
                        try {
                            session.pump()
                        } catch (failure: Throwable) {
                            if (failure is CancellationException) throw failure
                            publishFailure(failure)
                            false
                        }
                    } else {
                        false
                    }
                playbackWorkerStep(::publishFailure) { publishSnapshot() }
                if (!handled && !didWork) {
                    // A queued command ends the wait at once; a paused session has no pump work
                    // and can sleep longer without delaying command handling.
                    val idleDelayMs =
                        playbackPumpIdleDelayMs(
                            playing = requestedPlay,
                            buffering = mutableState.value.buffering,
                            previewPending = session.previewPending,
                        )
                    withTimeoutOrNull(idleDelayMs) { wakeSignal.receiveCatching() }
                }
            }
        } finally {
            try {
                finishRebuffer()
            } finally {
                session.release()
                activeSession = null
                cleanupCompleted = true
            }
        }
    }

    private sealed interface Command {
        data object Prepare : Command

        data object Play : Command

        data object Pause : Command

        data class Seek(
            val positionUs: Long,
        ) : Command

        data class SetVideoOutput(
            val output: AndroidSurfaceVideoOutput?,
            /** Completed once the session no longer renders into the previous Surface. */
            val detached: CompletableDeferred<Unit>? = null,
        ) : Command

        data class SelectItem(
            val index: Int,
        ) : Command
    }
}

private fun YMediaItem.toAndroidTunnelSource(): YAndroidMediaSource =
    YAndroidMediaSource(
        uri = uri,
        headers = headers,
        originBoundHeaderNames = originBoundHeaderNames,
        credentials = transportCredentials,
        cacheIdentity = cacheIdentity,
        cacheMaximumBytes = cacheMaximumBytes,
    )

private inline fun MutableStateFlow<YPlayerState>.updateState(transform: (YPlayerState) -> YPlayerState) {
    update(transform)
}

private const val MICROS_PER_MILLISECOND = 1_000L
private const val STATE_PUBLISH_INTERVAL_NS = 200_000_000L
private const val PUMP_IDLE_DELAY_MS = 2L
private const val PUMP_PAUSED_IDLE_DELAY_MS = 20L
private const val SPEED_EPSILON = 0.0001f
