package com.yfuse.core2.android

import android.content.Context
import com.yfuse.core.logging.AppLog
import com.yfuse.core.logging.diagnosticOrigin
import com.yfuse.core.logging.diagnosticRootCause
import com.yfuse.core.logging.diagnosticTypeName
import com.yfuse.core2.api.YAudioEffect
import com.yfuse.core2.api.YDolbyAtmosOutputMode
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
import com.yfuse.core2.api.YTrack
import com.yfuse.core2.api.YTrackType
import com.yfuse.core2.api.YVideoOutput
import com.yfuse.core2.api.invalidateOutputEvidence
import com.yfuse.core2.api.matchingPreference
import com.yfuse.core2.capability.YHdrType
import com.yfuse.core2.demux.YDemuxOpenResult
import com.yfuse.core2.demux.YDemuxTrackType
import com.yfuse.core2.demux.YTrackId
import com.yfuse.core2.demux.shownVideoSize
import com.yfuse.core2.network.DEFAULT_FORWARD_CACHE_TARGET_US
import com.yfuse.core2.recovery.YPlaybackFailureReporter
import com.yfuse.core2.render.YFrameRateSwitchMode
import com.yfuse.core2.strategy.YDecodePath
import com.yfuse.core2.strategy.YDemuxPath
import com.yfuse.core2.strategy.YPlaybackPlan
import com.yfuse.core2.strategy.YRenderPath
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.URI

/**
 * Unified YPlayer wrapper for the Phase-3 NativeEnhanced graph.
 *
 * The adaptive router selects the enhanced demux graph and its platform or in-core FFmpeg
 * decoders. Every recovery route remains inside YCore.
 */
internal class AndroidNativeEnhancedYPlayer(
    context: Context,
    private val request: YPlayerOpenRequest,
    private val routeEvaluator: AndroidCore2RouteEvaluator = AndroidCore2RouteEvaluator(context),
    private val allowAudioPassthrough: Boolean = true,
    private val frameRateSwitchMode: YFrameRateSwitchMode = YFrameRateSwitchMode.SeamlessOnly,
    private val forcedPlan: YPlaybackPlan? = null,
    private val forceSoftwareDecode: Boolean = false,
    private val requireDolbyVisionIdentity: Boolean = false,
    private val preferredRemoteBufferTargetUs: Long? = null,
    private val initialDecision: YCore2RouteDecision? = null,
    private val initialProbeBudget: AndroidProbeBudget? = null,
) : YPlayer,
    ExternalSubtitleAppender,
    AndroidSerializedPlayerRelease,
    AndroidVideoOutputDetach,
    YPlaybackFailureReporter {
    internal val usesSoftwareVideoOutput: Boolean
        get() = forceSoftwareDecode || (forcedPlan ?: initialDecision?.plan)?.decodePath == YDecodePath.Software

    @Volatile
    override var lastPlaybackFailure: Throwable? = null
        private set

    private val appContext = context.applicationContext
    private val capabilityProvider = AndroidYCapabilityProvider(context)
    private val externalSubtitleLoader = AndroidExternalSubtitleLoader(context)
    private val bufferSessionId =
        java.util.UUID
            .randomUUID()
            .toString()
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
                        route =
                            if (forceSoftwareDecode) {
                                YPlaybackRoute.SoftwareFallback
                            } else {
                                forcedPlan?.route ?: YPlaybackRoute.NativeEnhanced
                            },
                        demuxer = "FFmpeg / libavformat",
                        renderer =
                            if (forcedPlan?.route == YPlaybackRoute.GpuEnhanced) {
                                "Vulkan + AudioTrack"
                            } else {
                                "Surface + AudioTrack"
                            },
                        dynamicRange = forcedPlan?.inputHdrType?.name.orEmpty(),
                        reason = "YCore 2.0 NativeEnhanced opt-in path",
                    ),
            ),
        )
    override val state: StateFlow<YPlayerState> = mutableState.asStateFlow()
    override val playbackRequested: Boolean get() = mutableState.value.playbackRequested

    @Volatile
    private var cleanupCompleted = false

    @Volatile
    private var workerStarted = false

    private val playbackDispatcher = createPlaybackWorkerDispatcher("YCore-NativeEnhanced")
    private val scope = CoroutineScope(SupervisorJob() + playbackDispatcher)
    private val commands = Channel<Command>(Channel.UNLIMITED)

    /** Conflated hint that wakes an idle run loop as soon as a command is queued. */
    private val wakeSignal = Channel<Unit>(Channel.CONFLATED)
    private val worker: Job =
        scope.launch {
            workerStarted = true
            runLoop()
        }

    @Volatile
    private var released = false

    @Volatile
    private var releasedAtMs: Long? = null

    @Volatile private var activeSession: AndroidEnhancedPlaybackSession? = null

    @Volatile private var proxy: AndroidYCoreHttpProxy? = null

    @Volatile private var activeProbeBudget: AndroidProbeBudget? = null

    @Volatile private var pendingProbeBudget: AndroidProbeBudget? = initialProbeBudget

    fun retryWithProbeBudget(
        budget: AndroidProbeBudget?,
        positionMs: Long? = null,
    ) {
        pendingProbeBudget = budget
        retryAt(positionMs)
    }

    override val releaseCompleted: Boolean get() = worker.isCompleted && (!workerStarted || cleanupCompleted)

    override suspend fun releaseAndJoin() {
        release()
        check(
            withContext(NonCancellable) {
                withTimeoutOrNull(5_000L) {
                    worker.join()
                    releaseCompleted
                }
            } == true,
        ) {
            "Previous enhanced decoder did not finish releasing; replacement was not started"
        }
    }

    override fun prepare() {
        if (released) return
        mutableState.updateState {
            it.copy(
                phase = YPlaybackPhase.Preparing,
                buffering = it.playbackRequested,
                error = null,
                errorCategory = null,
                diagnostics = it.diagnostics.copy(renderedFrameRate = null),
            )
        }
        submit(Command.Prepare())
    }

    override fun setVideoOutput(output: YVideoOutput?): Boolean {
        if (released) return false
        if (output != null && output !is AndroidSurfaceVideoOutput) return false
        submit(Command.SetVideoOutput(output as AndroidSurfaceVideoOutput?))
        return true
    }

    override fun detachVideoOutput(detached: CompletableDeferred<Unit>) {
        confirmVideoDetachAfterWorkerRelease(worker, this, detached)
        if (released) return
        submit(Command.SetVideoOutput(null, detached))
    }

    override fun play() {
        if (released || mutableState.value.phase == YPlaybackPhase.Failed) return
        mutableState.updateState {
            it.copy(
                playbackRequested = true,
                buffering = it.phase != YPlaybackPhase.Ended,
                error = null,
                errorCategory = null,
            )
        }
        submit(Command.Play)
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
        submit(Command.Pause)
    }

    override fun seekTo(positionMs: Long) {
        if (released) return
        val target = positionMs.coerceAtLeast(0L)
        mutableState.updateState {
            it.copy(
                positionMs = target,
                bufferSnapshot =
                    com.yfuse.core2.api
                        .YBufferSnapshot(sessionId = bufferSessionId),
                subtitleCues = emptyList(),
                secondarySubtitleCues = emptyList(),
                buffering = it.playbackRequested,
                diagnostics = it.diagnostics.copy(renderedFrameRate = null),
                phase = if (it.phase == YPlaybackPhase.Ended) YPlaybackPhase.Ready else it.phase,
            )
        }
        submit(Command.Seek(target * MICROS_PER_MILLISECOND))
    }

    override fun setSpeed(speed: Float) {
        if (released || !speed.isFinite() || speed <= 0f) return
        mutableState.updateState { it.copy(speed = speed) }
        submit(Command.SetSpeed(speed))
    }

    override val supportsAudioDelay: Boolean get() = true

    override fun setAudioDelayMs(delayMs: Long): Boolean {
        if (released) return false
        submit(Command.SetAudioDelay(delayMs.coerceIn(-5_000L, 5_000L)))
        return true
    }

    override val supportsAudioEffects: Boolean get() = true

    override fun setAudioEffect(effect: YAudioEffect): Boolean {
        if (released) return false
        submit(Command.SetAudioEffect(effect))
        return true
    }

    override fun appendSubtitles(addition: ExternalSubtitleAddition) {
        submit(Command.AppendSubtitles(addition))
    }

    override fun selectTrack(
        type: YTrackType,
        id: String,
    ) {
        if (released) return
        when (type) {
            YTrackType.Audio -> {
                val trackId = id.removePrefix(AUDIO_TRACK_PREFIX).toIntOrNull() ?: return
                if (mutableState.value.audioTracks.any { it.id == id && !it.selected }) {
                    submit(Command.SelectAudioTrack(trackId))
                }
            }
            YTrackType.Subtitle -> {
                val command =
                    when (id) {
                        SUBTITLE_OFF -> Command.SelectSubtitleTrack(null, externalTrackId = null)
                        EXTERNAL_SUBTITLE_TRACK_ID ->
                            Command.SelectSubtitleTrack(
                                null,
                                externalTrackId =
                                    mutableState.value.subtitleTracks
                                        .firstOrNull {
                                            it.id.startsWith(EXTERNAL_SUBTITLE_TRACK_PREFIX)
                                        }?.id,
                            )
                        else -> {
                            if (id.startsWith(EXTERNAL_SUBTITLE_TRACK_PREFIX)) {
                                Command.SelectSubtitleTrack(null, externalTrackId = id)
                            } else {
                                val trackId = id.removePrefix(SUBTITLE_TRACK_PREFIX).toIntOrNull() ?: return
                                Command.SelectSubtitleTrack(trackId, externalTrackId = null)
                            }
                        }
                    }
                if (id == SUBTITLE_OFF || mutableState.value.subtitleTracks.any { it.id == id && !it.selected }) {
                    submit(command)
                }
            }
        }
    }

    override val supportsSecondarySubtitleOffset: Boolean = true

    override fun setSecondarySubtitleOffsetMs(offsetMs: Long): Boolean {
        if (released || offsetMs !in -60_000L..60_000L) return false
        mutableState.updateState { it.copy(secondarySubtitleOffsetMs = offsetMs) }
        return true
    }

    override val supportsSecondarySubtitleTrack: Boolean = true

    override fun selectSecondarySubtitleTrack(id: String): Boolean {
        if (released) return false
        val selected = mutableState.value.subtitleTracks.firstOrNull { it.id == id }
        if (id != SUBTITLE_OFF && (selected == null || selected.selected)) return false
        val external = id.takeIf { it.startsWith(EXTERNAL_SUBTITLE_TRACK_PREFIX) }
        val embedded =
            if (id == SUBTITLE_OFF || external != null) {
                null
            } else {
                id.removePrefix(SUBTITLE_TRACK_PREFIX).toIntOrNull() ?: return false
            }
        submit(Command.SelectSubtitleTrack(embedded, externalTrackId = external, secondary = true))
        return true
    }

    override fun selectItem(index: Int) {
        if (released || index !in request.items.indices) return
        mutableState.updateState {
            it.copy(
                phase = YPlaybackPhase.Preparing,
                playing = false,
                buffering = it.playbackRequested,
                positionMs = 0L,
                currentIndex = index,
                error = null,
                errorCategory = null,
            )
        }
        submit(Command.SelectItem(index))
    }

    override fun currentPositionMs(): Long = mutableState.value.positionMs

    override fun retry() = retryAt(null)

    private fun retryAt(positionMs: Long?) {
        if (released) return
        mutableState.updateState {
            it.copy(
                phase = YPlaybackPhase.Preparing,
                positionMs = positionMs ?: it.positionMs,
                error = null,
                errorCategory = null,
                buffering = it.playbackRequested,
            )
        }
        submit(Command.Prepare(positionMs))
    }

    override fun release() {
        if (released) return
        releasedAtMs = System.nanoTime() / 1_000_000L
        released = true
        try {
            activeProbeBudget?.cancel("released")
            activeSession?.cancelPendingRead()
            proxy?.close()
        } finally {
            commands.close()
            wakeSignal.trySend(Unit)
            worker.invokeOnCompletion { playbackDispatcher.close() }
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

    private fun submit(command: Command) {
        commands.trySend(command)
        wakeSignal.trySend(Unit)
    }

    private fun checkEnhancedPlaybackPlan(
        playbackPlan: YPlaybackPlan,
        decision: YCore2RouteDecision?,
    ) {
        if (forcedPlan == null && !forceSoftwareDecode) {
            check(decision?.nativeEnhancedExecutable == true) {
                "Media item is not eligible for YCore NativeEnhanced"
            }
        } else {
            check(playbackPlan.demuxPath == YDemuxPath.Enhanced) {
                "Forced YCore plan must use the enhanced demux path"
            }
            check(
                playbackPlan.route in
                    setOf(
                        YPlaybackRoute.NativeEnhanced,
                        YPlaybackRoute.GpuEnhanced,
                        YPlaybackRoute.SoftwareFallback,
                    ),
            ) {
                "Only YCore enhanced, GPU and software plans may be forced"
            }
        }
    }

    private suspend fun runLoop() {
        PlaybackLoop().run()
    }

    /** One instance owns the enhanced worker's state until its release barrier completes. */
    private inner class PlaybackLoop {
        private fun newProxy(): AndroidYCoreHttpProxy? =
            runCatching {
                AndroidYCoreHttpProxy(
                    context = appContext,
                    userAgent =
                        request.items
                            .asSequence()
                            .flatMap { it.headers.asSequence() }
                            .firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }
                            ?.value
                            .orEmpty(),
                    cacheMaximumBytes = request.items.maxOfOrNull { it.cacheMaximumBytes } ?: 0L,
                    forwardCacheTargetUs = preferredRemoteBufferTargetUs ?: DEFAULT_FORWARD_CACHE_TARGET_US,
                )
            }.getOrNull()

        private val session =
            AndroidEnhancedPlaybackSession(
                context = appContext,
                runtimeCapabilities = AndroidRuntimeCapabilityRegistry(appContext),
                frameRateSwitchMode = frameRateSwitchMode,
                preferredRemoteBufferTargetUs = preferredRemoteBufferTargetUs,
            ).also { activeSession = it }
        private var surfaceOutput: AndroidSurfaceVideoOutput? = null
        private var currentIndex = request.startIndex
        private var requestedPlay = request.autoPlay
        private var speed = 1f
        private var audioDelayMs = 0L
        private var prepared = false

        // Attaching a Surface before Prepare only records the output. Otherwise the router's
        // SetVideoOutput, Prepare, Play sequence opens and discards the source twice.
        private var preparationRequested = false
        private var lastPublishNs = 0L
        private var externalSubtitles = emptyList<AndroidLoadedExternalSubtitle>()
        private val externalSubtitleSession =
            AndroidExternalSubtitleSession(
                scope = scope,
                load = { source, headers, id -> externalSubtitleLoader.load(source, headers, id) },
                completed = { submit(Command.ExternalSubtitleReady(it)) },
            )
        private var selectedExternalSubtitleId: String? = null
        private var secondaryExternalSubtitleId: String? = null
        private var secondaryTrackId: String? = null
        private var activePlan: YPlaybackPlan? = null
        private var activeDolbyProfile: Int? = null
        private var adaptiveFeedbackGeneration = 0L
        private val rebufferTracker =
            com.yfuse.core2.api
                .YRebufferTracker()

        private fun resolvePlaybackPlan(
            item: YMediaItem,
            decision: YCore2RouteDecision?,
        ): YPlaybackPlan {
            val playbackPlan =
                if (forceSoftwareDecode) {
                    requiredYCoreSoftwarePlan(
                        probedVideo = decision?.probe?.playbackRequest?.video,
                        protectedContent = item.drmConfiguration != null,
                        dolbyConfig = decision?.probe?.dolbyVisionConfig,
                    )
                } else {
                    forcedPlan ?: decision?.plan
                }
            checkNotNull(playbackPlan) { "Media item has no executable YCore enhanced plan" }
            checkEnhancedPlaybackPlan(playbackPlan, decision)
            return playbackPlan
        }

        private suspend fun decisionForPrepare(
            item: YMediaItem,
            budget: AndroidProbeBudget,
        ): YCore2RouteDecision? {
            initialDecision.takeIf { currentIndex == request.startIndex }?.let { return it }
            val forcedRecovery =
                forcedPlan?.route in setOf(YPlaybackRoute.NativeEnhanced, YPlaybackRoute.SoftwareFallback)
            // The router has already chosen this recovery graph. The fresh demux validates
            // actual formats, HDR and Dolby identity without repeating failed platform probes.
            if (forcedRecovery && !forceSoftwareDecode) return null
            return routeEvaluator.evaluate(item, allowAudioPassthrough = allowAudioPassthrough, budget = budget)
        }

        private suspend fun prepareCurrent(positionUs: Long) {
            rebufferTracker.discontinuity(System.nanoTime() / 1_000_000L)
            externalSubtitleSession.close()
            adaptiveFeedbackGeneration++
            proxy?.updatePlaybackFeedback(
                YAdaptivePlaybackFeedback(
                    bufferedDurationUs = 0L,
                    playing = false,
                    speed = speed,
                    generation = adaptiveFeedbackGeneration,
                ),
            )
            val output = surfaceOutput?.surface?.takeIf { it.isValid }
            if (output == null) {
                prepared = false
                mutableState.updateState {
                    it.copy(
                        phase = YPlaybackPhase.Preparing,
                        playing = false,
                        buffering = requestedPlay,
                        diagnostics =
                            it.diagnostics
                                .invalidateOutputEvidence(YOutputEvidenceResetReason.SurfaceChanged)
                                .copy(videoOutput = "等待 Surface"),
                    )
                }
                return
            }
            val item = request.items[currentIndex]
            val inheritedBudget = pendingProbeBudget.also { pendingProbeBudget = null }
            // Playback is waiting on this evaluation, exactly as on the router's own budget.
            val budget = inheritedBudget ?: AndroidProbeBudget(foreground = true)
            activeProbeBudget = budget
            val cancellation =
                budget.onCancel {
                    session.cancelPendingRead()
                    proxy?.close()
                }
            try {
                budget.ensureActive()
                currentCoroutineContext().ensureActive()
                val decision = decisionForPrepare(item, budget)
                budget.ensureActive()
                currentCoroutineContext().ensureActive()
                val playbackPlan = resolvePlaybackPlan(item, decision)
                val preparedDemux = routeEvaluator.takePreparedEnhancedDemux(item)
                if (preparedDemux != null) {
                    session.close()
                    proxy?.close()
                    proxy = preparedDemux.proxy
                } else {
                    // Each fresh demux attempt owns its proxy and failure window. A late
                    // response from the retired attempt cannot poison a retry or next item.
                    proxy?.close()
                    proxy = newProxy()
                }
                val result =
                    yCoreStartupStage("enhanced_session_prepare", item) {
                        session.open(
                            source = proxy?.enhancedSource(item) ?: enhancedDemuxSource(item),
                            plan = playbackPlan,
                            surface = output,
                            startPositionUs = positionUs.coerceAtLeast(0L),
                            runtimeCapabilityKey = decision?.runtimeCapabilityKey(),
                            requireDolbyVisionIdentity = requireDolbyVisionIdentity,
                            expectedAudio = (item.sourceHints?.audioTrackCount ?: 0) > 0,
                            sourceHints = item.sourceHints,
                            allowAudioPassthrough = allowAudioPassthrough,
                            preparedDemux = preparedDemux,
                            probeBudget = budget,
                            initialTrackSelection = item.initialTrackSelection,
                            diagnosticItem = item,
                            resolveSoftwareRecoveryFromDemux = playbackPlan.decodePath == YDecodePath.Software,
                            sourceFailure = { proxy?.sourceFailure(item.uri) },
                        )
                    }
                budget.ensureActive()
                currentCoroutineContext().ensureActive()
                session.clearProbeDeadline()
                prepared = true
                secondaryExternalSubtitleId = null
                secondaryTrackId = null
                val resolvedPlan = session.activePlaybackPlan ?: playbackPlan
                activePlan = resolvedPlan
                speed = mutableState.value.speed
                session.setSpeed(speed)
                session.setAudioDelayMs(audioDelayMs)
                val tracks = result.toAudioTracks(session.selectedAudioTrackId())
                externalSubtitleSession.reset(item)
                externalSubtitles = externalSubtitleSession.tracks
                selectedExternalSubtitleId = externalSubtitleSession.defaultId
                val initialSubtitle =
                    (result.toSubtitleTracks() + externalSubtitles.map { it.track })
                        .matchingPreference(item.initialTrackSelection?.subtitle)
                if (item.initialTrackSelection?.subtitlesDisabled == true) {
                    selectedExternalSubtitleId = null
                } else if (initialSubtitle != null) {
                    selectedExternalSubtitleId =
                        initialSubtitle.id.takeIf { id -> externalSubtitles.any { it.track.id == id } }
                }
                if (selectedExternalSubtitleId != null) session.selectSubtitleTrack(null)
                val subtitleTracks =
                    result.toSubtitleTracks().map {
                        it.copy(
                            selected =
                                it.id == "$SUBTITLE_TRACK_PREFIX${session.selectedSubtitleTrackId()?.value}",
                        )
                    } +
                        externalSubtitles.map { subtitle ->
                            subtitle.track.copy(selected = subtitle.track.id == selectedExternalSubtitleId)
                        }
                logInitialAudioSelection(
                    "NativeEnhanced",
                    item.initialTrackSelection?.audio != null,
                    tracks,
                    tracks.firstOrNull { it.selected }?.id,
                )
                val video = result.tracks.firstOrNull { it.type == YDemuxTrackType.Video }?.video
                // Every output turns the picture by the track's rotation: the GPU and software
                // renderers themselves, MediaCodec on a direct Surface. Those renderers also square
                // the pixels inside a surface of this shape; a direct Surface simply takes it.
                val (shownWidth, shownHeight) =
                    shownVideoSize(
                        width = video?.width ?: 0,
                        height = video?.height ?: 0,
                        rotationDegrees = video?.geometry?.rotationDegrees ?: 0,
                        pixelAspectRatio = video?.geometry?.pixelAspectRatio ?: 1.0,
                    )
                val audio = result.tracks.firstOrNull { it.id == session.selectedAudioTrackId() }?.audio
                activeDolbyProfile = video?.dolbyVisionConfig?.profile
                mutableState.updateState {
                    it.copy(
                        phase = YPlaybackPhase.Ready,
                        playing = false,
                        buffering = requestedPlay,
                        durationMs = (result.durationUs ?: 0L) / MICROS_PER_MILLISECOND,
                        currentIndex = currentIndex,
                        itemCount = request.items.size,
                        audioTracks = tracks,
                        subtitleTracks = subtitleTracks,
                        secondarySubtitleCues = emptyList(),
                        secondarySubtitleTrackId = null,
                        subtitleCues =
                            selectedExternalSubtitleId
                                ?.let { id -> externalSubtitles.firstOrNull { it.track.id == id }?.cues }
                                .orEmpty(),
                        error = null,
                        errorCategory = null,
                        diagnostics =
                            it.diagnostics.copy(
                                route = resolvedPlan.route,
                                container = result.container.name,
                                demuxer = "FFmpeg / libavformat",
                                videoCodec = video?.mimeType.orEmpty(),
                                videoWidth = shownWidth,
                                videoHeight = shownHeight,
                                frameRate = video?.frameRate ?: 0f,
                                renderedFrameRate = null,
                                audioCodec = audio?.mimeType.orEmpty(),
                                bitrateBitsPerSecond = result.bitRateBitsPerSecond ?: 0L,
                                dynamicRange = video?.hdrType?.name.orEmpty(),
                                videoOutput = "等待首帧",
                                audioOutput = if (tracks.isEmpty()) "无音频轨" else "等待 PCM 输出",
                                videoOutputVerified = false,
                                audioOutputVerified = false,
                                dolbyVisionOutput = false,
                                dolbyVisionRpuApplied = false,
                                dolbyVisionEnhancementLayerDelivered = false,
                                dolbyVisionFelComposed = false,
                                immersiveAudioCarrierOutput = false,
                                dolbyAtmosSourceDetected = audio?.codec.isDolbyAtmosSource(),
                                dolbyAtmosOutputMode = YDolbyAtmosOutputMode.None,
                                audioOutputRoute = "",
                                audioOutputRouteVerified = false,
                                dolbyAtmosOutput = false,
                                spatialAudioOutput = false,
                                headTrackingAvailable = false,
                                reason = resolvedPlan.reason,
                            ),
                    )
                }
                if (requestedPlay) session.play()
            } finally {
                cancellation.close()
                activeProbeBudget = null
                if (inheritedBudget == null) budget.close()
            }
        }

        private var lastAudioDiagnosticNs = 0L
        private var lastAudioRendering = false
        private var lastSubtitleDiagnosticNs = 0L

        private fun logSubtitleSummary(
            snapshot: YEnhancedPlaybackSnapshot,
            now: Long,
            force: Boolean,
        ) {
            if (snapshot.subtitleDiagnostics.isNotEmpty() &&
                (force || now - lastSubtitleDiagnosticNs >= 10_000_000_000L)
            ) {
                lastSubtitleDiagnosticNs = now
                AppLog.info(
                    category = "player.core2",
                    event = "subtitle_display_summary",
                    message = "YCore subtitle display state",
                    attributes =
                        snapshot.subtitleDiagnostics +
                            mapOf("positionMs" to (snapshot.positionUs / MICROS_PER_MILLISECOND).toString()),
                )
            }
        }

        private fun publishSnapshot(force: Boolean = false) {
            if (!prepared || released) return
            val now = System.nanoTime()
            if (!force && now - lastPublishNs < STATE_PUBLISH_INTERVAL_NS) return
            lastPublishNs = now
            val snapshot = session.snapshot()
            logSubtitleSummary(snapshot, now, force)
            val rebuffers =
                rebufferTracker.observe(
                    now / 1_000_000L,
                    requestedPlay && !snapshot.ended,
                    snapshot.buffering,
                    snapshot.firstVideoFrameRendered || snapshot.audioRendering,
                )
            val audioDiagnosticsDue =
                force ||
                    snapshot.audioRendering != lastAudioRendering ||
                    now - lastAudioDiagnosticNs >= 2_000_000_000L
            if (snapshot.audioSinkDiagnostics.isNotEmpty() && audioDiagnosticsDue) {
                lastAudioDiagnosticNs = now
                lastAudioRendering = snapshot.audioRendering
                AppLog.info(
                    category = "player.core2",
                    event = "enhanced_audio_output",
                    message = "YCore enhanced PCM sink progress",
                    attributes =
                        snapshot.audioSinkDiagnostics +
                            mapOf(
                                "route" to "NativeEnhanced",
                                "audioRendering" to snapshot.audioRendering.toString(),
                                "audioFallbacks" to snapshot.audioFallbackCount.toString(),
                                "positionMs" to (snapshot.positionUs / MICROS_PER_MILLISECOND).toString(),
                                "rebufferEvents" to rebuffers.events.toString(),
                                "rebufferDurationMs" to rebuffers.durationMs.toString(),
                                "longestRebufferMs" to rebuffers.longestMs.toString(),
                            ),
                )
            }
            if (snapshot.firstVideoFrameRendered) {
                externalSubtitleSession.request(selectedExternalSubtitleId)
                externalSubtitleSession.request(secondaryExternalSubtitleId)
            }
            proxy?.updatePlaybackFeedback(
                YAdaptivePlaybackFeedback(
                    bufferedDurationUs = snapshot.sourceBufferedUs,
                    playing = snapshot.playing,
                    speed = speed,
                    generation = adaptiveFeedbackGeneration,
                ),
            )
            mutableState.updateState {
                it.copy(
                    phase = if (snapshot.ended) YPlaybackPhase.Ended else YPlaybackPhase.Ready,
                    playing = snapshot.playing,
                    buffering = snapshot.buffering,
                    playbackRequested = requestedPlay && !snapshot.ended,
                    positionMs = snapshot.positionUs / MICROS_PER_MILLISECOND,
                    bufferSnapshot =
                        snapshot.sourceBuffer?.timestampBufferSnapshot(
                            bufferSessionId,
                            snapshot.positionUs / MICROS_PER_MILLISECOND,
                            it.durationMs,
                        ) ?: com.yfuse.core2.api
                            .YBufferSnapshot(sessionId = bufferSessionId),
                    bufferedPositionMs =
                        snapshot.sourceBuffer?.timestampBufferEndMs(
                            snapshot.positionUs / MICROS_PER_MILLISECOND,
                            it.durationMs,
                        ) ?: snapshot.positionUs / MICROS_PER_MILLISECOND,
                    subtitleCues =
                        if (selectedExternalSubtitleId != null) {
                            externalSubtitles.firstOrNull { it.track.id == selectedExternalSubtitleId }?.cues.orEmpty()
                        } else {
                            snapshot.subtitleCues
                        },
                    secondarySubtitleCues =
                        if (secondaryExternalSubtitleId != null) {
                            externalSubtitles.firstOrNull { it.track.id == secondaryExternalSubtitleId }?.cues.orEmpty()
                        } else {
                            snapshot.secondarySubtitleCues
                        },
                    secondarySubtitleTrackId = secondaryTrackId,
                    diagnostics =
                        it.diagnostics.copy(
                            decoder =
                                listOfNotNull(snapshot.videoDecoderName, snapshot.audioDecoderName)
                                    .joinToString(" + "),
                            videoOutput =
                                when {
                                    snapshot.pausedPreviewSubmittedUnconfirmed && !snapshot.firstVideoFrameRendered ->
                                        "暂停定位帧已提交 · 系统未回调确认"
                                    snapshot.nativeGpuFeatureMask != 0L && snapshot.firstVideoFrameRendered ->
                                        nativeGpuOutputLabel(
                                            plan = activePlan,
                                            dolbyProfile = activeDolbyProfile,
                                            gpuFrameDurationNs = snapshot.gpuFrameDurationNs,
                                        )
                                    snapshot.nativeGpuFeatureMask != 0L -> "等待 Vulkan 实测门槛"
                                    snapshot.firstVideoFrameRendered -> snapshot.anime4KDescription ?: "Surface 直出"
                                    else -> "等待首帧"
                                },
                            audioOutput =
                                if (snapshot.audioRendering) {
                                    when (snapshot.dolbyAtmosOutputMode) {
                                        YDolbyAtmosOutputMode.Eac3JocPassthrough ->
                                            "Dolby Atmos · E-AC-3 JOC 原码 · AudioTrack"
                                        YDolbyAtmosOutputMode.TrueHdAtmosPassthrough ->
                                            "Dolby Atmos · TrueHD 原码 · AudioTrack"
                                        YDolbyAtmosOutputMode.TrueHdCarrierPassthrough ->
                                            "TrueHD 载波 · AudioTrack（未验证 Atmos 对象输出）"
                                        YDolbyAtmosOutputMode.CarrierOnly ->
                                            "沉浸音频载波 · AudioTrack（未验证对象输出）"
                                        YDolbyAtmosOutputMode.AtmosSourceSpatializedPcm ->
                                            if (snapshot.headTrackingAvailable) {
                                                "Dolby Atmos 源 · 系统空间音频 · PCM · 头部跟踪可用"
                                            } else {
                                                "Dolby Atmos 源 · 系统空间音频 · PCM"
                                            }
                                        YDolbyAtmosOutputMode.None ->
                                            when {
                                                snapshot.immersiveAudioCarrierOutput ->
                                                    "沉浸音频载波 · AudioTrack（未验证对象输出）"
                                                snapshot.audioPassthrough -> "原码直通 · AudioTrack"
                                                snapshot.spatialAudioOutput && snapshot.headTrackingAvailable ->
                                                    "系统空间音频 · PCM · 头部跟踪可用"
                                                snapshot.spatialAudioOutput -> "系统空间音频 · PCM"
                                                else -> "PCM · AudioTrack"
                                            }
                                    }
                                } else {
                                    "等待实际音频输出"
                                },
                            videoDecoderName = snapshot.videoDecoderName.orEmpty(),
                            audioDecoderName = snapshot.audioDecoderName.orEmpty(),
                            outputEvidenceGeneration = snapshot.outputEvidenceGeneration,
                            outputEvidenceResetReason = snapshot.outputEvidenceResetReason,
                            videoOutputVerified = snapshot.firstVideoFrameRendered,
                            audioOutputVerified = snapshot.audioRendering,
                            // Native DV output claim requires a verified video frame AND a DV source
                            // route. P7 FEL composition remains a separate evidence gate.
                            dolbyVisionOutput =
                                snapshot.firstVideoFrameRendered &&
                                    activePlan?.renderPath == YRenderPath.SurfaceDirect &&
                                    activePlan?.usesHdrFallback == false &&
                                    activeDolbyProfile != null &&
                                    snapshot.outputHdrType == com.yfuse.core2.capability.YHdrType.DolbyVision,
                            convertedP7To81 =
                                snapshot.firstVideoFrameRendered && activePlan?.convertsDolbyProfile7To8 == true,
                            dolbyBaseHdr10 =
                                snapshot.firstVideoFrameRendered &&
                                    activeDolbyProfile != null &&
                                    activePlan?.extractsDolbyBaseLayer == true &&
                                    snapshot.outputHdrType == YHdrType.Hdr10,
                            dolbyToneMappedToSdr =
                                snapshot.firstVideoFrameRendered &&
                                    activeDolbyProfile != null &&
                                    activePlan?.usesHdrFallback == true &&
                                    snapshot.outputHdrType == YHdrType.Sdr,
                            dolbyVisionRpuApplied = snapshot.dolbyVisionRpuApplied,
                            dolbyVisionEnhancementLayerDelivered =
                                snapshot.dolbyVisionEnhancementLayerDelivered,
                            dolbyVisionFelComposed = snapshot.dolbyVisionFelComposed,
                            immersiveAudioCarrierOutput = snapshot.immersiveAudioCarrierOutput,
                            dolbyAtmosSourceDetected = snapshot.dolbyAtmosSourceDetected,
                            dolbyAtmosOutputMode = snapshot.dolbyAtmosOutputMode,
                            audioOutputRoute = snapshot.audioOutputRoute,
                            audioOutputFingerprint = snapshot.audioOutputFingerprint,
                            audioOutputRouteVerified = snapshot.audioOutputRouteVerified,
                            dolbyAtmosOutput = snapshot.dolbyAtmosOutput,
                            spatialAudioOutput = snapshot.spatialAudioOutput,
                            headTrackingAvailable = snapshot.headTrackingAvailable,
                            audioUnderrunCount = snapshot.audioUnderrunCount,
                            sourceQueueBytes = snapshot.sourceQueueBytes,
                            sourceBufferedMs = snapshot.sourceBufferedUs / MICROS_PER_MILLISECOND,
                            sourceStarvationCount = snapshot.sourceStarvationCount,
                            networkBitsPerSecond = snapshot.sourceNetworkBitsPerSecond,
                            droppedFrames = snapshot.droppedFrames,
                            renderedFrameRate = snapshot.renderedFrameRate,
                            bufferEvents = rebuffers.events,
                            rebufferDurationMs = rebuffers.durationMs,
                            longestRebufferMs = rebuffers.longestMs,
                            avSyncOffsetMs = snapshot.avSyncOffsetUs?.div(MICROS_PER_MILLISECOND),
                            avSyncMeasurement =
                                if (snapshot.avSyncOffsetUs != null) {
                                    "MediaCodec 帧渲染 / AudioTrack 时钟"
                                } else {
                                    "等待音视频时钟样本"
                                },
                        ),
                )
            }
        }

        private fun finishRebuffer() {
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

        private fun publishFailure(caught: Throwable) {
            if (caught is CancellationException) throw caught
            val failure = proxy?.sourceFailure(request.items[currentIndex].uri) ?: caught
            if (failure is CancellationException) throw failure
            // Before the Failed state below: the router reads it on that edge.
            lastPlaybackFailure = failure
            finishRebuffer()
            val typed = failure as? YPlaybackException
            // The deepest cause names what failed; one level down can still be a wrapper. Its first
            // non-library frame is retraceable with the build's mapping, where "first com.yfuse
            // frame" matched nothing in a release build and left every 1.0.83 origin empty.
            val root = failure.diagnosticRootCause()
            AppLog.error(
                category = "core2.native",
                event = "native_enhanced_failed",
                message = "YCore enhanced playback failed",
                throwable = failure,
                attributes =
                    mapOf(
                        "failureCategory" to (typed?.category?.name ?: "Unknown"),
                        "failureStage" to (typed?.stage?.name ?: "Unknown"),
                        "failureDetail" to typed?.safeDetail.orEmpty(),
                        "deterministic" to (typed?.deterministic == true).toString(),
                        "exceptionType" to root.diagnosticTypeName(),
                        "origin" to root.diagnosticOrigin(),
                        "itemIndex" to currentIndex.toString(),
                        "sourceScheme" to
                            request.items[currentIndex]
                                .uri
                                .substringBefore(':')
                                .lowercase(),
                    ),
            )
            prepared = false
            requestedPlay = false
            preparationRequested = false
            // Publish the failure before cleanup waits for a stalled demux owner. Resource
            // ownership remains with this worker until close reaches its safe release barrier.
            mutableState.updateState {
                it.copy(
                    phase = YPlaybackPhase.Failed,
                    playing = false,
                    playbackRequested = false,
                    buffering = false,
                    error = yCoreEnhancedFailureMessage(typed),
                    // Unknown is deliberately non-penalizing until each native stage has
                    // a typed failure domain. Never infer decoder failure from text.
                    errorCategory = typed?.category ?: YPlaybackFailureCategory.Unknown,
                    diagnostics =
                        it.diagnostics.copy(
                            recoverableNetworkFailure =
                                typed?.category == YPlaybackFailureCategory.Network &&
                                    isRecoverableMediaReadFailure(typed.cause),
                            videoOutput = "停止",
                            audioOutput = "停止",
                            videoOutputVerified = false,
                            audioOutputVerified = false,
                            dolbyVisionOutput = false,
                            dolbyVisionRpuApplied = false,
                            dolbyVisionEnhancementLayerDelivered = false,
                            dolbyVisionFelComposed = false,
                            immersiveAudioCarrierOutput = false,
                            dolbyAtmosSourceDetected = false,
                            dolbyAtmosOutputMode = YDolbyAtmosOutputMode.None,
                            audioOutputRoute = "",
                            audioOutputRouteVerified = false,
                            dolbyAtmosOutput = false,
                            spatialAudioOutput = false,
                            headTrackingAvailable = false,
                            reason =
                                typed?.stage?.let { stage -> "NativeEnhanced failed at ${stage.name}" }
                                    ?: "NativeEnhanced failed before typed-stage classification",
                        ),
                )
            }
            runCatching { session.close() }
            // A cancelled private proxy has stopped admitting routes. Never retain that object
            // across Retry, where localUrl would otherwise return the unproxied upstream URI.
            proxy?.close()
            proxy = null
        }

        private fun seek(positionUs: Long) {
            rebufferTracker.discontinuity(System.nanoTime() / 1_000_000L)
            if (prepared) {
                adaptiveFeedbackGeneration++
                proxy?.updatePlaybackFeedback(
                    YAdaptivePlaybackFeedback(
                        bufferedDurationUs = 0L,
                        playing = false,
                        speed = speed,
                        generation = adaptiveFeedbackGeneration,
                    ),
                )
                session.seekTo(positionUs)
            }
        }

        private suspend fun handleQueuedCommands(): Boolean {
            val pendingCommands = mutableListOf<Command>()
            while (true) {
                val command = commands.tryReceive().getOrNull() ?: break
                pendingCommands += command
            }
            val handled = pendingCommands.isNotEmpty()
            for (command in coalesceNativeEnhancedCommands(pendingCommands)) {
                try {
                    when (command) {
                        is Command.Prepare -> {
                            preparationRequested = true
                            val startMs = command.positionMs ?: mutableState.value.positionMs
                            prepareCurrent(startMs * MICROS_PER_MILLISECOND)
                        }
                        Command.Play -> {
                            if (mutableState.value.phase == YPlaybackPhase.Failed) continue
                            preparationRequested = true
                            requestedPlay = true
                            if (!prepared) {
                                prepareCurrent(mutableState.value.positionMs * MICROS_PER_MILLISECOND)
                            } else {
                                session.play()
                            }
                        }
                        Command.Pause -> {
                            requestedPlay = false
                            if (prepared) session.pause()
                        }
                        is Command.Seek -> seek(command.positionUs)
                        is Command.SetSpeed -> {
                            speed = command.speed
                            if (prepared) session.setSpeed(speed)
                        }
                        is Command.SetAudioDelay -> {
                            audioDelayMs = command.delayMs
                            session.setAudioDelayMs(audioDelayMs)
                        }
                        is Command.SetAudioEffect -> session.setAudioEffect(command.effect)
                        is Command.AppendSubtitles -> {
                            if (externalSubtitleSession.append(
                                    request.items[currentIndex].id,
                                    command.addition,
                                )
                            ) {
                                val extra = externalSubtitleSession.tracks.drop(externalSubtitles.size)
                                externalSubtitles = externalSubtitleSession.tracks
                                mutableState.updateState { state ->
                                    state.copy(subtitleTracks = state.subtitleTracks + extra.map { it.track })
                                }
                            }
                        }
                        is Command.ExternalSubtitleReady -> {
                            if (externalSubtitleSession.accept(command.result)) {
                                externalSubtitles = externalSubtitleSession.tracks
                            }
                        }
                        is Command.SetVideoOutput -> {
                            val previous = surfaceOutput
                            surfaceOutput = command.output
                            val next = command.output?.surface?.takeIf { it.isValid }
                            if (next == null) {
                                val position =
                                    if (prepared) {
                                        session.snapshot().positionUs
                                    } else {
                                        mutableState.value.positionMs * MICROS_PER_MILLISECOND
                                    }
                                session.closeForSurfaceChange(position)
                                prepared = false
                                mutableState.updateState {
                                    it.copy(
                                        playing = false,
                                        buffering = requestedPlay,
                                        positionMs = position / MICROS_PER_MILLISECOND,
                                        diagnostics =
                                            it.diagnostics
                                                .invalidateOutputEvidence(
                                                    YOutputEvidenceResetReason.SurfaceChanged,
                                                ).copy(videoOutput = "等待 Surface"),
                                    )
                                }
                            } else if (prepared && previous?.surface?.isValid == true) {
                                runCatching { session.setOutputSurface(next) }
                                    .onFailure {
                                        val position = session.snapshot().positionUs
                                        session.closeForSurfaceChange(position)
                                        prepared = false
                                        prepareCurrent(position)
                                    }
                            } else if (prepared) {
                                val position = session.snapshot().positionUs
                                session.closeForSurfaceChange(position)
                                prepared = false
                                prepareCurrent(position)
                            } else if (!prepared && preparationRequested) {
                                prepareCurrent(mutableState.value.positionMs * MICROS_PER_MILLISECOND)
                            }
                            command.detached?.complete(Unit)
                        }
                        is Command.SelectAudioTrack -> {
                            if (prepared) {
                                val changed =
                                    session.selectAudioTrack(
                                        YTrackId(command.trackId),
                                        capabilityProvider.current(),
                                    )
                                if (!changed) continue
                                val selectedTrackId = "$AUDIO_TRACK_PREFIX${command.trackId}"
                                mutableState.updateState { state ->
                                    state.copy(
                                        audioTracks =
                                            state.audioTracks.map { track ->
                                                track.copy(selected = track.id == selectedTrackId)
                                            },
                                        error = null,
                                        errorCategory = null,
                                    )
                                }
                            }
                        }
                        is Command.SelectSubtitleTrack -> {
                            externalSubtitleSession.retry(command.externalTrackId)
                            if (prepared) {
                                val selectedId =
                                    command.externalTrackId
                                        ?: command.trackId?.let { "$SUBTITLE_TRACK_PREFIX$it" }
                                val candidate =
                                    mutableState.value.subtitleTracks.firstOrNull {
                                        it.id == selectedId
                                    }
                                if (selectedId != null && candidate == null) continue
                                if (command.secondary && candidate?.selected == true) continue
                                // Repeated UI restore events must not clear the active channel.
                                if (command.secondary && selectedId == secondaryTrackId) continue
                                if (!command.secondary && candidate?.selected == true) continue
                                externalSubtitleSession.request(command.externalTrackId)
                                session.selectSubtitleTrack(command.trackId?.let(::YTrackId), command.secondary)
                                if (command.secondary) {
                                    secondaryExternalSubtitleId = command.externalTrackId
                                    secondaryTrackId = selectedId
                                } else {
                                    selectedExternalSubtitleId = command.externalTrackId
                                    if (selectedId != null && selectedId == secondaryTrackId) {
                                        session.selectSubtitleTrack(null, secondary = true)
                                        secondaryExternalSubtitleId = null
                                        secondaryTrackId = null
                                    }
                                }
                                mutableState.updateState { state ->
                                    state.copy(
                                        subtitleTracks =
                                            if (command.secondary) {
                                                state.subtitleTracks
                                            } else {
                                                state.subtitleTracks.map { track ->
                                                    track.copy(selected = track.id == selectedId)
                                                }
                                            },
                                        secondarySubtitleTrackId = secondaryTrackId,
                                        error = null,
                                        errorCategory = null,
                                    )
                                }
                            }
                        }
                        is Command.SelectItem -> {
                            currentIndex = command.index
                            session.close()
                            prepared = false
                            preparationRequested = true
                            prepareCurrent(0L)
                        }
                    }
                    publishSnapshot(force = true)
                } catch (failure: Throwable) {
                    publishFailure(failure)
                    break
                }
            }
            return handled
        }

        suspend fun run() {
            try {
                while (scope.isActive) {
                    val handled = handleQueuedCommands()
                    val didWork =
                        playbackWorkerStep(::publishFailure) {
                            val worked = if (prepared) session.pump() else false
                            publishSnapshot()
                            worked
                        } ?: false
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
                close()
            }
        }

        private fun close() {
            val sessionRelease =
                runCatching {
                    session.release()
                    activeSession = null
                }
            val failures =
                listOf(
                    runCatching { finishRebuffer() },
                    runCatching { externalSubtitleSession.close() },
                    sessionRelease,
                    runCatching {
                        proxy?.close()
                        proxy = null
                    },
                ).mapNotNull { it.exceptionOrNull() }
            if (sessionRelease.isSuccess) cleanupCompleted = true
            failures.firstOrNull()?.let { first ->
                failures.drop(1).filter { it !== first }.forEach(first::addSuppressed)
                throw first
            }
        }
    }

    internal sealed interface Command {
        data class SetAudioDelay(
            val delayMs: Long,
        ) : Command

        data class SetAudioEffect(
            val effect: YAudioEffect,
        ) : Command

        data class AppendSubtitles(
            val addition: ExternalSubtitleAddition,
        ) : Command

        data class ExternalSubtitleReady(
            val result: AndroidExternalSubtitleSession.Completion,
        ) : Command

        data class Prepare(
            val positionMs: Long? = null,
        ) : Command

        data object Play : Command

        data object Pause : Command

        data class Seek(
            val positionUs: Long,
        ) : Command

        data class SetSpeed(
            val speed: Float,
        ) : Command

        data class SetVideoOutput(
            val output: AndroidSurfaceVideoOutput?,
            /** Completed once the session no longer renders into the previous Surface. */
            val detached: CompletableDeferred<Unit>? = null,
        ) : Command

        data class SelectAudioTrack(
            val trackId: Int,
        ) : Command

        data class SelectSubtitleTrack(
            val trackId: Int?,
            val externalTrackId: String?,
            val secondary: Boolean = false,
        ) : Command

        data class SelectItem(
            val index: Int,
        ) : Command
    }
}

/**
 * Remote static files need the same redirect/range/credential boundary as adaptive manifests.
 * Shares, FTP, stable cloud identities and on-device documents use YCore's transports. FFmpeg
 * receives only an opaque loopback URL, never source credentials or a cloud signing identity.
 */
internal fun shouldProxyEnhancedSourceUri(uri: String): Boolean {
    if (uri.rawUriScheme() in setOf("smb", "ftp", "yfuse-cloud", "content")) return true
    val parsed = runCatching { URI(uri) }.getOrNull() ?: return false
    if (parsed.scheme?.lowercase() !in setOf("http", "https", "webdav", "webdavs")) return false
    val host = parsed.host?.lowercase()?.removeSurrounding("[", "]") ?: return false
    // A user's local media server still needs a playback byte source for scrub previews.
    // YCore's own already-localized route must continue directly to its owning proxy.
    val loopback = host in setOf("127.0.0.1", "localhost", "::1")
    return !(loopback && parsed.path?.startsWith("/$YCORE_HTTP_ROUTE_PREFIX/") == true)
}

internal fun yCoreEnhancedFailureMessage(failure: YPlaybackException?): String =
    when (failure?.category) {
        YPlaybackFailureCategory.Authorization -> "片源访问被拒绝，请检查访问权限或刷新播放地址"
        YPlaybackFailureCategory.Drm -> "YCore 2.0 无法建立当前片源的 DRM 会话"
        YPlaybackFailureCategory.Network -> "无法连接片源，请检查服务器或网络"
        YPlaybackFailureCategory.SeekTimeout -> YCORE_SEEK_TIMEOUT_MESSAGE
        YPlaybackFailureCategory.Container ->
            if (failure.isHiddenServerAudioTrackFailure()) {
                YCORE_HIDDEN_AUDIO_TRACK_MESSAGE
            } else {
                "YCore 2.0 无法解析当前片源容器"
            }
        YPlaybackFailureCategory.Decoder -> yCoreDecoderFailureMessage(failure)
        YPlaybackFailureCategory.Renderer -> "YCore 2.0 无法建立视频输出"
        YPlaybackFailureCategory.AudioSink -> "YCore 2.0 无法建立音频输出"
        YPlaybackFailureCategory.Unknown,
        null,
        -> "YCore 2.0 实际起播失败，请导出诊断日志"
    }

internal fun coalesceNativeEnhancedCommands(
    commands: List<AndroidNativeEnhancedYPlayer.Command>,
): List<AndroidNativeEnhancedYPlayer.Command> =
    commands.fold(mutableListOf()) { result, command ->
        val previous = result.lastOrNull()
        when {
            previous is AndroidNativeEnhancedYPlayer.Command.Prepare &&
                command is AndroidNativeEnhancedYPlayer.Command.Prepare ->
                result[result.lastIndex] = command.copy(positionMs = command.positionMs ?: previous.positionMs)
            previous != null && previous.canBeReplacedBy(command) -> result[result.lastIndex] = command
            else -> result += command
        }
        result
    }

private fun AndroidNativeEnhancedYPlayer.Command.canBeReplacedBy(next: AndroidNativeEnhancedYPlayer.Command): Boolean =
    when (this) {
        is AndroidNativeEnhancedYPlayer.Command.AppendSubtitles -> false
        is AndroidNativeEnhancedYPlayer.Command.ExternalSubtitleReady -> false
        is AndroidNativeEnhancedYPlayer.Command.Seek -> next is AndroidNativeEnhancedYPlayer.Command.Seek
        is AndroidNativeEnhancedYPlayer.Command.SetSpeed -> next is AndroidNativeEnhancedYPlayer.Command.SetSpeed
        is AndroidNativeEnhancedYPlayer.Command.SetAudioDelay ->
            next is AndroidNativeEnhancedYPlayer.Command.SetAudioDelay
        is AndroidNativeEnhancedYPlayer.Command.SetAudioEffect ->
            next is AndroidNativeEnhancedYPlayer.Command.SetAudioEffect
        // A confirmed detach is never dropped: someone is waiting for it.
        is AndroidNativeEnhancedYPlayer.Command.SetVideoOutput ->
            next is AndroidNativeEnhancedYPlayer.Command.SetVideoOutput && detached == null
        is AndroidNativeEnhancedYPlayer.Command.SelectAudioTrack ->
            next is AndroidNativeEnhancedYPlayer.Command.SelectAudioTrack
        is AndroidNativeEnhancedYPlayer.Command.SelectSubtitleTrack ->
            next is AndroidNativeEnhancedYPlayer.Command.SelectSubtitleTrack && secondary == next.secondary
        is AndroidNativeEnhancedYPlayer.Command.SelectItem -> next is AndroidNativeEnhancedYPlayer.Command.SelectItem
        is AndroidNativeEnhancedYPlayer.Command.Prepare -> false
        AndroidNativeEnhancedYPlayer.Command.Play -> next == AndroidNativeEnhancedYPlayer.Command.Play
        AndroidNativeEnhancedYPlayer.Command.Pause -> next == AndroidNativeEnhancedYPlayer.Command.Pause
    }

private fun YDemuxOpenResult.toAudioTracks(selectedAudioId: YTrackId?): List<YTrack> {
    return tracks.mapNotNull { track ->
        val audio = track.audio ?: return@mapNotNull null
        YTrack(
            id = "audio:${track.id.value}",
            type = YTrackType.Audio,
            label = track.label ?: track.language ?: "Audio ${track.id.value + 1}",
            language = track.language,
            codec = audio.mimeType,
            selected = track.id == selectedAudioId,
        )
    }
}

private fun YDemuxOpenResult.toSubtitleTracks(): List<YTrack> =
    tracks.mapNotNull { track ->
        val subtitle =
            track.subtitle?.takeIf {
                it.format.textOverlaySupported || it.format.bitmapDisplaySet
            } ?: return@mapNotNull null
        YTrack(
            id = "$SUBTITLE_TRACK_PREFIX${track.id.value}",
            type = YTrackType.Subtitle,
            label = track.label ?: track.language ?: "Subtitle ${track.id.value + 1}",
            language = track.language,
            codec = subtitle.mimeType,
            selected = false,
        )
    }

private inline fun MutableStateFlow<YPlayerState>.updateState(transform: (YPlayerState) -> YPlayerState) {
    update(transform)
}

private fun nativeGpuOutputLabel(
    plan: YPlaybackPlan?,
    dolbyProfile: Int?,
    gpuFrameDurationNs: Long,
): String {
    val duration = gpuFrameDurationNs / 1_000_000.0
    return when {
        plan?.usesHdrFallback == true ->
            "DV P${dolbyProfile ?: "7/8"} 兼容基层 ${plan.inputHdrType} → ${plan.outputHdrType} · " +
                "Vulkan $duration ms"
        plan?.inputHdrType == YHdrType.DolbyVision ->
            "DV P${dolbyProfile ?: "5/8"} MediaCodec → Vulkan（非原生 DV 输出）· $duration ms"
        plan != null && plan.inputHdrType != plan.outputHdrType ->
            "${plan.inputHdrType} → ${plan.outputHdrType} · Vulkan $duration ms"
        else -> "Vulkan Swapchain · GPU $duration ms"
    }
}

private const val MICROS_PER_MILLISECOND = 1_000L
private const val AUDIO_TRACK_PREFIX = "audio:"
private const val SUBTITLE_TRACK_PREFIX = "subtitle:"
private const val SUBTITLE_OFF = "off"
private const val STATE_PUBLISH_INTERVAL_NS = 200_000_000L
private const val PUMP_IDLE_DELAY_MS = 2L
private const val PUMP_PAUSED_IDLE_DELAY_MS = 20L
