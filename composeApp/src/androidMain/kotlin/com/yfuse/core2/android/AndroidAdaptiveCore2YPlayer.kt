package com.yfuse.core2.android

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import com.yfuse.core.logging.AppLog
import com.yfuse.core.logging.diagnosticOrigin
import com.yfuse.core.logging.diagnosticRootCause
import com.yfuse.core.logging.diagnosticTypeName
import com.yfuse.core.logging.playbackDiagnosticTrace
import com.yfuse.core2.api.YAudioEffect
import com.yfuse.core2.api.YChapter
import com.yfuse.core2.api.YInitialTrackSelection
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
import com.yfuse.core2.api.appendingDistinct
import com.yfuse.core2.api.hasSameActiveSourceAs
import com.yfuse.core2.api.invalidateOutputEvidence
import com.yfuse.core2.api.isPrematurePlaybackEnd
import com.yfuse.core2.api.preferenceIn
import com.yfuse.core2.api.retainingActiveSources
import com.yfuse.core2.api.trackSelectionSkipReason
import com.yfuse.core2.capability.YAudioOutputPath
import com.yfuse.core2.capability.YContainer
import com.yfuse.core2.capability.YHdrType
import com.yfuse.core2.learning.YPlaybackLearningEngine
import com.yfuse.core2.learning.YPlaybackObservation
import com.yfuse.core2.legacy.YNativeSubtitleStyle
import com.yfuse.core2.legacy.YNativeSubtitleStyleTarget
import com.yfuse.core2.quirk.YCore2FailureKey
import com.yfuse.core2.quirk.YCore2FailureLedger
import com.yfuse.core2.quirk.penalizesCore2Route
import com.yfuse.core2.recovery.YPlaybackFailureReporter
import com.yfuse.core2.recovery.YPlaybackRecoveryAction
import com.yfuse.core2.recovery.YPlaybackRecoveryContext
import com.yfuse.core2.recovery.YPlaybackRecoveryPolicy
import com.yfuse.core2.render.YFrameRateSwitchMode
import com.yfuse.core2.render.YNativeGpuRuntimeProbe
import com.yfuse.core2.strategy.YDemuxPath
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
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
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import com.yfuse.core2.android.AndroidRouterCommand as Command

/**
 * Per-item Core2 router. It never assumes one queue shares one codec/HDR/audio route.
 *
 * Each selected item is probed independently and receives NativeTunnel, NativeDirect,
 * NativeEnhanced, GpuEnhanced, or SoftwareFallback. GPU/software tiers stay inside YCore's native
 * execution graph. If no executable route can be proven, playback fails with its source or decoder
 * evidence; no other playback engine is started.
 */
internal class AndroidAdaptiveCore2YPlayer(
    private val context: Context,
    private val request: YPlayerOpenRequest,
    private val routeEvaluator: AndroidCore2RouteEvaluator = AndroidCore2RouteEvaluator(context),
    private val discRouteFactory: AndroidCore2DiscRouteFactory? = null,
    private val allowAudioPassthrough: Boolean = true,
    private val frameRateSwitchMode: YFrameRateSwitchMode = YFrameRateSwitchMode.SeamlessOnly,
    private val nativeGpuRuntimeProbe: YNativeGpuRuntimeProbe = AndroidYCoreGpuRuntime.probe(context),
    private val preferSoftwareDecode: Boolean = false,
    private val preferredRemoteBufferTargetUs: Long? = null,
    private val failureLedger: YCore2FailureLedger =
        YCore2FailureLedger(
            store = AndroidYCore2FailureStore(context),
            nowEpochMs = System::currentTimeMillis,
        ),
    private val learningEngine: YPlaybackLearningEngine =
        YPlaybackLearningEngine(
            store = AndroidYPlaybackLearningStore(context),
            nowEpochMs = System::currentTimeMillis,
        ),
    private val adaptiveFeedbackSink: AndroidYCoreHttpProxy? = null,
    private val verifiedRouteMemory: AndroidYCoreVerifiedRouteMemory = AndroidYCoreVerifiedRouteMemory(context),
    private val onRelease: () -> Unit = {},
) : YPlayer,
    SubtitleCatalogUpdater,
    YNativeSubtitleStyleTarget,
    AndroidVideoOutputDetach,
    AndroidVideoOutputRenewal,
    AndroidSerializedPlayerRelease {
    private val queueLock = Any()
    private val videoOutputReplacement = AndroidVideoOutputReplacement<YVideoOutput>()
    override val videoOutputGeneration = videoOutputReplacement.generation

    /**
     * Owned here rather than inside [runLoop] so a caller can wait for the last child decoder
     * after the worker itself has finished: [releaseAndJoin] must not return while a MediaCodec
     * the router handed to its child is still tearing down.
     */
    private val releaseBarrier = AndroidPlayerReleaseBarrier()

    @Volatile
    private var queueItems = request.items

    private val mutableState =
        MutableStateFlow(
            YPlayerState(
                phase = YPlaybackPhase.Idle,
                playbackRequested = request.autoPlay,
                positionMs = request.startPositionMs,
                currentIndex = request.startIndex,
                itemCount = queueItems.size,
                diagnostics =
                    YPlayerDiagnostics(
                        route = YPlaybackRoute.Unknown,
                        reason = "YCore 2.0 route not evaluated yet",
                    ),
            ),
        )
    private val seekCounter = AtomicLong()
    override val seekRevision: Long get() = seekCounter.get()

    override val state: StateFlow<YPlayerState> = mutableState.asStateFlow()
    val sourceFacts = routeEvaluator.sourceFacts.asStateFlow()
    override val playbackRequested: Boolean get() = mutableState.value.playbackRequested

    /** Advanced only by the child-state collector, on the router dispatcher. */
    private val childOutputEvidence = ChildOutputEvidenceSequence()

    /** A child's state as this player publishes it: on the whole title, continuing its output generation. */
    private fun presentedChildState(
        child: YPlayer,
        state: YPlayerState,
        target: YAdaptivePlaybackTarget?,
    ): YPlayerState =
        childOutputEvidence.continued(child, mapAdaptivePresentationState(state, target), mutableState.value)

    /**
     * Every router coroutine - the command loop, the child-state collector and the monitors - runs
     * one at a time on this view of Default. The loop and the collector both mutate the recovery
     * counters and the next-item preparation; on plain Default a collector write could land inside
     * the loop's iteration of the same map, and the ConcurrentModificationException had no handler.
     *
     * Confinement rather than posting child states through [commands]: the posting design would
     * queue position and failure handling behind whatever the loop is executing and would mean
     * rewriting the collector's per-child recovery edges as loop state. Here both keep their code
     * and simply interleave at suspension points. Nothing on this view may block for long, so the
     * one step that does - route evaluation, probing and child construction - runs on IO (see
     * createChildOffRouter), and the next-item preload launches on IO itself.
     */
    private val scope = CoroutineScope(SupervisorJob() + androidCore2RouterDispatcher())
    private val commands = Channel<Command>(Channel.UNLIMITED)
    private val childSettings = AndroidChildPlaybackSettings { commands.trySend(Command.ApplyChildSettings) }
    private val worker = scope.launch { runLoop() }
    private val audioManager = context.applicationContext.getSystemService(AudioManager::class.java)
    private val batteryManager = context.applicationContext.getSystemService(BatteryManager::class.java)
    private val powerManager = context.applicationContext.getSystemService(PowerManager::class.java)
    private val audioCallbackHandler = Handler(Looper.getMainLooper())
    private val audioRouteChangeQueued = AtomicBoolean(false)
    private val deferredAudioRouteChange = AtomicBoolean(false)
    private val audioOutputFingerprintLock = Any()

    /**
     * Seeded here, before the spatializer monitor and device callback below are registered.
     *
     * Both of those can report immediately - registerAudioDeviceCallback always does - and a
     * change measured against an empty baseline is indistinguishable from a real one.
     */
    @Volatile
    private var observedAudioOutputFingerprint = currentAudioOutputFingerprint()

    private val spatialAudioStateMonitor =
        createAndroidSpatialAudioStateMonitor(context, ::queueAudioRouteChange)
    private val pendingSeeks = AndroidRouterSeeks()
    private val pendingPlayIntent = PendingRouterCommand<Command.SetPlayback>()
    private val pendingSelection = PendingRouterCommand<Command.SelectItem>()
    private val audioDeviceCallback =
        object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) = queueAudioRouteChange()

            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) = queueAudioRouteChange()
        }

    @Volatile
    private var released = false

    @Volatile
    private var activeChild: YPlayer? = null

    /**
     * The newest output the caller has set, written on the caller's thread.
     *
     * prepare() normally arrives before the Surface does, and the SetVideoOutput command then waits
     * behind the whole first probe and child construction. A child attached from the command's
     * copy started without a Surface, so NativeDirect configured video only when the command
     * finally ran and had to reposition its extractor for it (1.0.83: a startup seek to 0 followed
     * by an IllegalStateException). The attach hands this to a NativeDirect child instead.
     */
    @Volatile
    private var requestedVideoOutput: YVideoOutput? = null

    private val probes = AndroidProbeController()
    private val activeProbeBudget: AndroidProbeBudget? get() = probes.budget()

    private fun invalidateProbe(reason: String) {
        probes.invalidate(reason)
    }

    private val actualAudioRouteMonitor =
        scope.launch {
            mutableState
                .map { it.diagnostics.audioOutputFingerprint }
                .filter { it.isNotBlank() }
                .distinctUntilChanged()
                .collect { queueAudioRouteChange() }
        }

    init {
        // registerAudioDeviceCallback immediately invokes onAudioDevicesAdded with every output
        // already connected. Against the seeded fingerprint above that is now a no-op; before,
        // merely constructing this player reported a route change, and it arrived while the first
        // graph was being built - which tore that graph down and started over.
        audioManager?.registerAudioDeviceCallback(audioDeviceCallback, audioCallbackHandler)
    }

    override fun prepare() {
        if (released) return
        invalidateProbe("superseded")
        send(Command.Prepare)
    }

    override fun setVideoOutput(output: YVideoOutput?): Boolean {
        if (released) return false
        requestedVideoOutput = output
        if (videoOutputReplacement.accept(output)) return true
        commands.trySend(Command.SetVideoOutput(output))
        return true
    }

    /** The detach travels the command loop to the child, which confirms once its codec let go. */
    override fun detachVideoOutput(detached: CompletableDeferred<Unit>) {
        if (videoOutputReplacement.awaitingReplacement) {
            // Renewal starts only after stopChild awaited every outgoing decoder's release.
            requestedVideoOutput = null
            detached.complete(Unit)
            return
        }
        confirmVideoDetachAfterWorkerRelease(worker, this, detached)
        if (released) return
        requestedVideoOutput = null
        commands.trySend(Command.SetVideoOutput(null, detached))
    }

    override fun play() {
        if (released) return
        val intent = pendingPlayIntent.offer(Command.SetPlayback(true))
        mutableState.updateState { it.copy(playbackRequested = true, error = null, errorCategory = null) }
        commands.trySend(intent)
    }

    override fun pause() {
        if (released) return
        val intent = pendingPlayIntent.offer(Command.SetPlayback(false))
        mutableState.updateState { it.copy(playbackRequested = false, playing = false, buffering = false) }
        commands.trySend(intent)
    }

    override fun seekTo(positionMs: Long) {
        if (released) return
        synchronized(queueLock) {
            val item = queueItems.getOrNull(mutableState.value.currentIndex) ?: return
            seekCounter.incrementAndGet()
            val target = positionMs.coerceAtLeast(0L)
            mutableState.updateState {
                it.copy(positionMs = target, subtitleCues = emptyList(), secondarySubtitleCues = emptyList())
            }
            pendingSeeks.offer(item.id, target)?.let { commands.trySend(Command.SeekPending(it)) }
        }
    }

    override fun setSpeed(speed: Float) {
        if (released || !speed.isFinite() || speed <= 0f) return
        mutableState.updateState { it.copy(speed = speed) }
        commands.trySend(Command.SetSpeed(speed))
    }

    override fun selectTrack(
        type: YTrackType,
        id: String,
    ) = send(Command.SelectTrack(type, id))

    @Volatile
    private var secondarySubtitleSupported = false

    override val supportsSecondarySubtitleTrack: Boolean get() = secondarySubtitleSupported

    override val supportsSecondarySubtitleOffset: Boolean get() = activeChild?.supportsSecondarySubtitleOffset == true

    override fun setSecondarySubtitleOffsetMs(offsetMs: Long): Boolean {
        if (released || !supportsSecondarySubtitleOffset || offsetMs !in -60_000L..60_000L) return false
        send(Command.SecondarySubtitleOffset(offsetMs))
        return true
    }

    override fun selectSecondarySubtitleTrack(id: String): Boolean {
        if (released || !supportsSecondarySubtitleTrack) return false
        if (id != "off" && mutableState.value.subtitleTracks.none { it.id == id && !it.selected }) return false
        send(Command.SelectSecondarySubtitle(id))
        return true
    }

    private val nextPreparationBoundary = AtomicReference<NextItemPreparationBoundary?>(null)
    private val nextPreparationRevision = AtomicLong()
    private val nextItemNetworkGate =
        NextItemNetworkGate { allowMeteredNetwork -> nextItemNetworkAllowed(context, allowMeteredNetwork) }

    override fun setNextItemPreparation(
        itemId: String,
        transitionPositionMs: Long?,
        enabled: Boolean,
        allowMeteredNetwork: Boolean,
        nextIntroEndMs: Long?,
    ) {
        if (released) return
        val next =
            NextItemPreparationBoundary(
                itemId = itemId,
                positionMs = transitionPositionMs?.takeIf { it > 0L },
                enabled = enabled,
                allowMeteredNetwork = allowMeteredNetwork,
                nextIntroEndMs = nextIntroEndMs?.takeIf { it > 0L },
            )
        if (nextPreparationBoundary.getAndSet(next) != next) {
            nextPreparationRevision.incrementAndGet()
            commands.trySend(Command.PreparationBoundaryChanged)
        }
    }

    /**
     * 取消 on the next-up card and 睡眠定时's 本集结束: the entry that ends next stops there instead
     * of opening the next one. Written on the caller's thread, read where the router decides on a
     * natural advance; the caller clears it once the entry changes.
     */
    @Volatile
    private var pauseAtEndOfCurrentItem = false

    /**
     * 熄屏继续播放声音. YCore's routes drop their video decoder with the Surface; each child is told,
     * including every child attached
     * while it holds.
     */
    override val videoOutputSuspended: Boolean get() = childSettings.videoSuspended

    override val supportsBackgroundAudio: Boolean get() = activeChild?.supportsBackgroundAudio ?: true

    override fun setVideoSuspended(suspended: Boolean) {
        if (!released) childSettings.setVideoSuspended(suspended)
    }

    override fun setPauseAtEndOfCurrentItem(enabled: Boolean) {
        pauseAtEndOfCurrentItem = enabled
    }

    override fun selectItem(index: Int) {
        if (released) return
        // Queue the selection before a seek can observe the new index.
        synchronized(queueLock) {
            val selected = queueItems.getOrNull(index) ?: return
            val command = pendingSelection.offer(Command.SelectItem(selected.id))
            pendingSeeks.clear()
            invalidateProbe("superseded")
            mutableState.updateState { it.preparingQueueItem(index, queueItems.size) }
            commands.trySend(command)
        }
    }

    override fun selectDiscTitle(index: Int): Boolean = !released && activeChild?.selectDiscTitle(index) == true

    override fun selectDiscChapter(index: Int): Boolean = !released && activeChild?.selectDiscChapter(index) == true

    override fun selectDiscAngle(index: Int): Boolean = !released && activeChild?.selectDiscAngle(index) == true

    override fun sendDiscMenuCommand(command: com.yfuse.core.playback.PlaybackDiscMenuCommand): Boolean =
        !released && activeChild?.sendDiscMenuCommand(command) == true

    override fun appendItems(items: List<YMediaItem>): Boolean =
        synchronized(queueLock) {
            if (released) return@synchronized false
            val previous = queueItems
            val extended = previous.appendingDistinct(items) ?: return@synchronized false
            if (extended === previous) return@synchronized true
            queueItems = extended
            if (commands.trySend(Command.QueueExtended).isSuccess) {
                true
            } else {
                queueItems = previous
                false
            }
        }

    /** Keep the queue used for future route changes in sync with the current decoder. */
    override fun appendExternalSubtitles(
        provider: String?,
        addition: ExternalSubtitleAddition,
    ): Boolean =
        synchronized(queueLock) {
            val state = mutableState.value
            if (released ||
                pendingSelection.latest() != null ||
                state.phase != YPlaybackPhase.Ready
            ) {
                return@synchronized false
            }
            val current = queueItems.getOrNull(state.currentIndex) ?: return@synchronized false
            val child = activeChild as? ExternalSubtitleAppender ?: return@synchronized false
            if (current.id != addition.itemId ||
                current.providerKey != provider ||
                !addition.extends(current.allExternalSubtitles)
            ) {
                return@synchronized false
            }
            val next = current.copy(externalSubtitle = null, externalSubtitles = addition.sources)
            queueItems = queueItems.toMutableList().apply { set(state.currentIndex, next) }
            child.appendSubtitles(addition)
            true
        }

    override fun updateQueue(
        items: List<YMediaItem>,
        currentIndex: Int,
    ): Boolean =
        synchronized(queueLock) {
            if (released ||
                activeChild == null ||
                pendingSelection.latest() != null ||
                mutableState.value.phase != YPlaybackPhase.Ready
            ) {
                return@synchronized false
            }
            val oldItems = queueItems
            val current = oldItems.getOrNull(mutableState.value.currentIndex) ?: return@synchronized false
            val replacement = items.getOrNull(currentIndex) ?: return@synchronized false
            // Metadata may arrive later, but an update must never replace an active byte source.
            // The caller maps entries without the loopback routes this player was opened with, so
            // the comparison is by source fingerprint and the open address is kept.
            if (!current.hasSameActiveSourceAs(replacement)) return@synchronized false
            if (items.map { it.id }.distinct().size != items.size) return@synchronized false
            queueItems = items.retainingActiveSources(oldItems)
            if (!commands.trySend(Command.QueueUpdated).isSuccess) {
                queueItems = oldItems
                return@synchronized false
            }
            mutableState.update { it.copy(currentIndex = currentIndex, itemCount = items.size) }
            true
        }

    override fun currentPositionMs(): Long = mutableState.value.positionMs

    /**
     * Whether the active child honours a setting. A NativeTunnel child counts as honouring what the
     * router provides by rebuilding off the tunnel. Before any child exists the router keeps the
     * value and hands it to the child that attaches; every route it builds accepts these.
     */
    private inline fun activeChildHonors(capability: (YPlayer) -> Boolean): Boolean {
        val child = activeChild ?: return true
        return capability(child) || child.state.value.diagnostics.route == YPlaybackRoute.NativeTunnel
    }

    override val supportsAudioDelay: Boolean get() = activeChildHonors { it.supportsAudioDelay }

    override fun setAudioDelayMs(delayMs: Long): Boolean {
        if (released) return false
        val bounded = delayMs.coerceIn(-5_000L, 5_000L)
        // Kept even when the active child refuses it, so the next route that can honours it.
        commands.trySend(Command.SetAudioDelay(bounded))
        return bounded == 0L || supportsAudioDelay
    }

    override val supportsAudioEffects: Boolean get() = activeChildHonors { it.supportsAudioEffects }

    override fun setAudioEffect(effect: YAudioEffect): Boolean {
        if (released) return false
        commands.trySend(Command.SetAudioEffect(effect))
        return effect == YAudioEffect.Off || supportsAudioEffects
    }

    override fun setNativeSubtitleStyle(style: YNativeSubtitleStyle): Boolean {
        if (released) return false
        childSettings.setSubtitleStyle(style)
        return true
    }

    override fun retry() {
        if (released) return
        invalidateProbe("superseded")
        send(Command.Retry)
    }

    override fun release() {
        if (released) return
        released = true
        try {
            invalidateProbe("released")
            audioManager?.unregisterAudioDeviceCallback(audioDeviceCallback)
        } finally {
            // The released flag must never strand a live worker when a framework callback
            // throws: a subsequent releaseAndJoin still has to be able to finish cleanup.
            commands.close()
            worker.cancel()
            scope.cancel()
            runCatching { spatialAudioStateMonitor?.release() }
        }
        runCatching(onRelease)
        mutableState.update { current ->
            current.copy(
                phase = YPlaybackPhase.Idle,
                playing = false,
                playbackRequested = false,
                buffering = false,
            )
        }
    }

    override val releaseCompleted: Boolean
        get() = released && worker.isCompleted && releaseBarrier.idle

    /**
     * [release] only asks the worker to stop; the child decoder it owned is released from the
     * worker's `finally` without being awaited. Joining both here is what lets a replacement
     * engine allocate its own MediaCodec without overlapping the outgoing one.
     */
    override suspend fun releaseAndJoin() {
        release()
        val completed =
            withContext(NonCancellable) {
                withTimeoutOrNull(RELEASE_JOIN_TIMEOUT_MS) {
                    worker.join()
                    releaseBarrier.await()
                    true
                }
            }
        check(completed == true) {
            "YCore 2.0 router did not finish releasing its decoder; replacement was not started"
        }
    }

    private fun send(command: Command) {
        if (!released) commands.trySend(command)
    }

    /**
     * Comparable identity of everything that decides where decoded audio actually goes.
     *
     * Both sources feeding [queueAudioRouteChange] are broad: AudioDeviceCallback fires for any
     * device appearing or disappearing anywhere in the system, and the spatializer listener says
     * only that spatial audio changed somehow. Neither says whether *this* playback's output
     * moved, and creating an AudioTrack alone produces several of them. Comparing this value is
     * what separates a real route change from that noise.
     */
    private fun currentAudioOutputFingerprint(): String {
        val routed =
            activeChild
                ?.state
                ?.value
                ?.diagnostics
                ?.audioOutputFingerprint
                .orEmpty()
        if (routed.isBlank()) return ""
        val outputs =
            audioManager?.getDevices(AudioManager.GET_DEVICES_OUTPUTS).orEmpty().map {
                it.playbackCapabilityFingerprint()
            }
        return activeAudioOutputFingerprint(routed, outputs, androidSpatialAudioFingerprint(context))
    }

    private fun queueAudioRouteChange() {
        if (released) return
        val fingerprint = currentAudioOutputFingerprint()
        if (fingerprint.isBlank()) return
        synchronized(audioOutputFingerprintLock) {
            if (fingerprint == observedAudioOutputFingerprint) return
            if (observedAudioOutputFingerprint.isBlank()) {
                observedAudioOutputFingerprint = fingerprint
                return
            }
            observedAudioOutputFingerprint = fingerprint
        }
        if (audioRouteChangeQueued.compareAndSet(false, true)) {
            if (commands.trySend(Command.AudioRouteChanged).isFailure) {
                audioRouteChangeQueued.set(false)
            }
        }
    }

    private fun currentBatteryPermille(): Int {
        val percent = batteryManager?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: return -1
        return if (percent in 0..100) percent * 10 else -1
    }

    private fun currentThermalStatus(): Int =
        if (Build.VERSION.SDK_INT >= 29) {
            powerManager?.currentThermalStatus ?: 0
        } else {
            0
        }

    private fun logSelectedRoute(
        item: YMediaItem,
        decision: YCore2RouteDecision,
    ) {
        val plan = decision.plan
        AppLog.info(
            category = "player.core2",
            event = "route_selected",
            message =
                "YCore selected ${plan.route.name} playback graph " +
                    "(${playbackDiagnosticTrace(item.playbackSessionId)})",
            attributes =
                mapOf(
                    "itemId" to item.id,
                    "serverId" to item.providerKey.orEmpty(),
                    "sessionId" to item.playbackSessionId.orEmpty(),
                    "playbackTrace" to playbackDiagnosticTrace(item.playbackSessionId),
                    "route" to plan.route.name,
                    "demuxPath" to plan.demuxPath.name,
                    "decodePath" to plan.decodePath.name,
                    "renderPath" to plan.renderPath.name,
                    "platformDemuxSupported" to
                        decision.probe.playbackRequest.platformDemuxSupported
                            .toString(),
                    "enhancedDemuxSupported" to
                        decision.probe.playbackRequest.enhancedDemuxSupported
                            .toString(),
                    "videoCodec" to decision.probe.playbackRequest.video.codec.name,
                    "sourceDolbyProfile" to
                        decision.probe.dolbyVisionConfig
                            ?.profile
                            .toString(),
                    "convertsP7To81" to plan.convertsDolbyProfile7To8.toString(),
                    "usesHdrBase" to plan.extractsDolbyBaseLayer.toString(),
                    "plannedOutputHdr" to plan.outputHdrType.name,
                    "audioCodec" to
                        (
                            decision.probe.playbackRequest.audio
                                ?.codec
                                ?.name ?: "None"
                        ),
                ),
        )
    }

    private suspend fun runLoop() {
        val loop = RouterLoop()
        try {
            for (command in commands) {
                try {
                    loop.handle(command)
                } catch (failure: Throwable) {
                    // Throwable on purpose, like the engine workers under this router (NativeDirect
                    // hands every failure to fail()). This scope has no exception handler, so an Error
                    // escaping here would end the app rather than one route, and such Errors do occur
                    // on this path: R8 output failing verification when a class first loads (1.0.91
                    // shipped one), a native artifact missing a JNI entry point, an allocation sized
                    // from a malformed file. Cancellation still propagates.
                    if (failure is CancellationException) throw failure
                    if (released) break
                    if (failure is AndroidProbeAbortedException && failure.reason == "superseded") continue
                    val probeTimedOut = failure is AndroidProbeAbortedException && failure.reason == "deadline"
                    logRouterFailure(failure, command, loop.keptRouteFailure)
                    // Preserve earlier route evidence without presenting a later deadline as
                    // proof that every route lacks support for the source format.
                    loop.publishUnavailable(
                        reason = core2RouterFailureReason(failure),
                        sourceFailure = failure.mediaSourceFailure(),
                        probeTimedOut = probeTimedOut,
                    )
                }
            }
        } finally {
            probes.invalidate("released")
            loop.discardNextPreparation()
            // A bounded, non-suspending drain, deliberately not `while (isActive)`: this runs in the
            // worker's `finally`, where the scope is already cancelled, and skipping it would leak
            // the sources of every preloaded route still sitting in the channel.
            var pending = commands.tryReceive().getOrNull()
            while (pending != null) {
                if (pending is Command.NextItemPreloaded) pending.route.sources.close()
                pending = commands.tryReceive().getOrNull()
            }
            try {
                loop.stopChild(waitForRelease = false)
            } finally {
                routeEvaluator.closePreparedExtractor()
                routeEvaluator.closePreparedEnhancedDemux()
                loop.videoHandoff.close()
            }
        }
    }

    /**
     * The command loop's state and the steps it takes on it: the current item and child, the
     * caller's latest intent, the recovery counters and the next-item preparation. [runLoop] owns
     * the one instance and hands it every command.
     *
     * Every member runs on the router dispatcher, so the loop and the child-state collector it
     * launches interleave only at suspension points (see [scope]). Route construction is the one
     * step that leaves for IO, and no collector is attached while it runs (see createChildOffRouter).
     */
    private inner class RouterLoop {
        var currentIndex by AndroidQueueCursor(request.items[request.startIndex].id) { queueItems }
        var child: YPlayer? = null
        var secondarySubtitleOffsetMs = 0L
        var childCollector: Job? = null
        var chapterLoader: Job? = null
        var output: YVideoOutput? = null

        /** The output the active child was last given, so a queued duplicate is not re-applied. */
        var childVideoOutput: YVideoOutput? = null
        var softwareOutputProducer: Boolean? = null
        var requestedPlay = request.autoPlay
        var speed = 1f
        var audioDelayMs = 0L
        var audioEffect = YAudioEffect.Off
        var adaptiveTarget: YAdaptivePlaybackTarget? = null
        var pendingAdaptiveTarget: YAdaptivePlaybackTarget? = null
        var pausedSeekPreviewRequested = false

        fun globalChildPosition(): Long =
            (child?.currentPositionMs() ?: 0L) + (adaptiveTarget?.presentationOffsetMs ?: 0L)

        var pendingPositionMs = request.startPositionMs
        var allowTunnel = true
        val runtimeTrackSelections =
            request.items
                .mapNotNull { item ->
                    item.initialTrackSelection?.orNull()?.let { item.id to it }
                }.toMap()
                .toMutableMap()
        val loggedTrackSkips = mutableSetOf<String>()
        private var preferEnhancedAfterSeekTimeout = false
        var forceEnhancedFallback = false
        var forceSoftwareFallback = false
        var lastRouteDecision: Pair<YMediaItem, YCore2RouteDecision>? = null
        var pendingFailureKey: YCore2FailureKey? = null

        /** Whether the child being built plays an audio-only source, which never verifies video. */
        var pendingAudioOnly = false

        /** Dynamic range entering the child being started; decides whether software can take over. */
        var pendingInputHdrType: YHdrType? = null

        /** The media and probe behind the child being started, recorded once the child renders. */
        var pendingVerifiedRoute: Pair<YMediaItem, YCore2ProbeResult.Success>? = null

        /** The container chapters the probe read for the child about to attach. */
        var pendingChapters: List<YChapter> = emptyList()
        var finalizeChildLearning: (() -> Unit)? = null
        val videoHandoff = AndroidVideoDecoderHandoff()
        var nextItemPreloadJob: Job? = null
        var preloadedNextRoute: PreloadedNextRoute? = null
        var nextPreloadRetryAfterMs = 0L
        var handoffStartedNs: Long? = null
        var handoffItemId: String? = null
        var handoffVideoLogged = false
        var handoffAudioLogged = false

        fun discardNextPreparation() {
            nextPreparationRevision.incrementAndGet()
            nextItemPreloadJob?.cancel()
            nextItemPreloadJob = null
            preloadedNextRoute?.sources?.close()
            preloadedNextRoute = null
        }

        /**
         * A seek within the entry stops next-item work still in flight, so the seek has the network
         * to itself, but keeps a next entry already prepared: its sources do not depend on this
         * entry's position and lapse on their own lease ([PreloadedNextRoute.matches]). Dropping it
         * threw away the preparation of every short episode scrubbed in its last seconds.
         */
        fun stopNextPreparationForSeek() {
            if (preloadedNextRoute?.index != currentIndex + 1) {
                discardNextPreparation()
                return
            }
            nextPreparationRevision.incrementAndGet()
            nextItemPreloadJob?.cancel()
            nextItemPreloadJob = null
        }

        val adaptiveFeedbackGeneration = AtomicLong(0L)
        val sameRouteRecoveryAttempts = mutableMapOf<RouteRecoveryKey, Int>()
        val codecResetCounts = mutableMapOf<Int, Int>()

        suspend fun stopChild(waitForRelease: Boolean = true) {
            chapterLoader?.cancel()
            chapterLoader = null
            nextItemPreloadJob?.cancel()
            nextItemPreloadJob = null
            runCatching { finalizeChildLearning?.invoke() }.onFailure { failure ->
                AppLog.warning(
                    "player.core2",
                    "route_learning_failed",
                    "Route learning could not be saved",
                    throwable = failure,
                )
            }
            finalizeChildLearning = null
            childCollector?.cancel()
            childCollector = null
            val previous = child
            child = null
            secondarySubtitleSupported = false
            activeChild = null
            if (previous is AndroidSerializedPlayerRelease) releaseBarrier.retire(previous)
            previous?.release()
            // A timed-out release remains a barrier for every later Retry. Clearing the visible
            // child cannot grant another codec while its old owner is still tearing down.
            if (waitForRelease) releaseBarrier.await()
        }

        /**
         * The last concrete failure a route of the current start published.
         *
         * Every rebuild clears the visible error, so without this a recovery that could not
         * finish published whatever the router itself hit last. In 1.0.83 NativeDirect failed with
         * a concrete Demux failure, the enhanced recovery died on the spent start deadline, and
         * the user read "片源起播探测超时，请检查网络" (Network) about media that never had a
         * network problem.
         */
        var keptRouteFailure: YCoreRouteFailure? = null

        suspend fun publishUnavailable(
            reason: String,
            sourceFailure: YPlaybackException? = null,
            probeTimedOut: Boolean = false,
        ) {
            stopChild(waitForRelease = false)
            val item = queueItems[currentIndex]
            mutableState.updateState {
                if (pendingSelection.latest() != null) return@updateState it
                val published =
                    yCoreUnavailableError(
                        routerReason = reason,
                        sourceFailure = sourceFailure,
                        keptFailure = keptRouteFailure,
                        protectedContent = item.drmConfiguration != null,
                        probeTimedOut = probeTimedOut,
                        currentError = it.error,
                        currentCategory = it.errorCategory,
                    )
                it.copy(
                    phase = YPlaybackPhase.Failed,
                    playing = false,
                    playbackRequested = requestedPlay,
                    buffering = false,
                    error = published.message,
                    errorCategory = published.category,
                    diagnostics =
                        it.diagnostics
                            .invalidateOutputEvidence(YOutputEvidenceResetReason.DecoderReconfigured)
                            .copy(reason = published.reason),
                )
            }
        }

        /**
         * Makes sure a recovery attempt of a start that has not rendered yet has time to run.
         *
         * One deadline used to cover a start and every recovery tier after it. In 1.0.83
         * NativeDirect failed at 32 s with a concrete Demux failure, the policy chose the enhanced
         * route, and the rebuild died at its first ensureActive() on the spent start budget, so
         * NativeEnhanced was never tried. The failed route has just read this source, so an
         * attempt with less than [RECOVERY_PROBE_ALLOWANCE_MS] left gets that much of its own;
         * one with more keeps what it has. A start that already rendered has no active budget,
         * and its rebuild begins a full one as before.
         */
        fun ensureRecoveryProbeBudget() {
            val current = activeProbeBudget ?: return
            val remainingMs = current.remainingMsOrZero()
            if (!yCoreRecoveryNeedsFreshProbeBudget(remainingMs)) return
            probes.invalidate("recovery")
            probes.begin(timeoutMs = RECOVERY_PROBE_ALLOWANCE_MS)
            AppLog.info(
                category = "player.core2",
                event = "recovery_probe_budget_renewed",
                message = "YCore gave a recovery attempt its own startup deadline",
                attributes =
                    mapOf(
                        "allowanceMs" to RECOVERY_PROBE_ALLOWANCE_MS.toString(),
                        "previousRemainingMs" to remainingMs.toString(),
                        "generation" to probes.generation().toString(),
                    ),
            )
        }

        fun scheduleNextItemPreload(fromIndex: Int) {
            if (!request.autoNext || fromIndex != currentIndex) return
            val preloadChild = child ?: return
            val currentItem = queueItems.getOrNull(fromIndex) ?: return
            val nextIndex = fromIndex + 1
            val item = queueItems.getOrNull(nextIndex) ?: return
            val hint = nextPreparationBoundary.get()?.takeIf { it.itemId == currentItem.id }
            if (hint?.enabled == false || !nextItemSourceEligible(item)) return
            val nowMs = System.nanoTime() / 1_000_000L
            val preferTunnel =
                !anime4KRequestedFor(item) &&
                    item.allExternalSubtitles.isEmpty() &&
                    audioDelayMs == 0L &&
                    audioEffect == YAudioEffect.Off &&
                    kotlin.math.abs(speed - 1f) <= TUNNEL_SPEED_EPSILON
            if (nextItemPreloadJob?.isActive == true ||
                nowMs < nextPreloadRetryAfterMs ||
                preloadedNextRoute?.matches(nextIndex, item, preferTunnel, allowAudioPassthrough) ==
                true
            ) {
                return
            }
            preloadedNextRoute?.sources?.close()
            preloadedNextRoute = null
            nextPreloadRetryAfterMs = nowMs + 10_000L
            val preparationRevision = nextPreparationRevision.get()
            nextItemPreloadJob =
                scope.launch(Dispatchers.IO) {
                    val sources = AndroidNextItemSources()
                    var transferred = false
                    val preloadEvaluator = routeEvaluator.newPreparationEvaluator()
                    val preloadPassthrough = allowAudioPassthrough

                    fun snapshot(): YPlayerState? = activeChild?.takeIf { it === preloadChild }?.state?.value

                    fun hint(): NextItemPreparationBoundary? =
                        nextPreparationBoundary.get()?.takeIf { it.itemId == currentItem.id }

                    fun boundary(): Long? = hint()?.positionMs

                    fun allowed(): Boolean =
                        !released &&
                            activeChild === preloadChild &&
                            nextPreparationRevision.get() == preparationRevision &&
                            hint()?.enabled != false &&
                            nextItemNetworkAllowed(context, hint()?.allowMeteredNetwork == true)

                    fun healthy(): Boolean = allowed() && snapshot()?.let(::nextItemPlaybackHealthy) == true
                    try {
                        if (!awaitNextItemBoundary(
                                90_000L,
                                ::boundary,
                                ::snapshot,
                                ::allowed,
                                stableMs = 5_000L,
                            )
                        ) {
                            return@launch
                        }
                        // The opening prefix (up to 12 MB) is a Wi-Fi convenience; on mobile data the
                        // extractor preparation below reads only what the start itself needs.
                        if (nextItemNetworkAllowed(context)) {
                            speculativeNextItemWork(
                                ::healthy,
                            ) { budget ->
                                warmNextItemBytes(
                                    context.cacheDir,
                                    item,
                                    budget,
                                    shouldContinue = { nextItemNetworkAllowed(context) },
                                )
                            }
                        }
                        // Sources have a 30s lease. Open them only close to credits/natural end.
                        if (!awaitNextItemBoundary(20_000L, ::boundary, ::snapshot, ::allowed)) return@launch
                        val decision =
                            speculativeNextItemWork({
                                healthy() &&
                                    (snapshot()?.let { nextItemRemainingMs(it, boundary()) } ?: Long.MAX_VALUE) <=
                                    25_000L
                            }) { budget ->
                                preloadEvaluator.evaluate(
                                    item,
                                    preferTunnel,
                                    preloadPassthrough,
                                    prepareSourceForPlayback = true,
                                    budget = budget,
                                )
                            } ?: return@launch
                        currentCoroutineContext().ensureActive()
                        if (!healthy()) return@launch
                        var preparedExtractor = preloadEvaluator.takePreparedExtractor(item)
                        val introEndMs = hint()?.nextIntroEndMs
                        if (preparedExtractor != null &&
                            introEndMs != null &&
                            !warmNextItemIntroEnd(preparedExtractor, introEndMs, ::healthy)
                        ) {
                            preparedExtractor.release()
                            preparedExtractor = null
                        }
                        preparedExtractor?.let { sources.extractor.offer(item, it) }
                        preloadEvaluator.takePreparedEnhancedDemux(item)?.let { sources.enhanced.offer(item, it) }
                        val route =
                            PreloadedNextRoute(
                                nextIndex,
                                item,
                                preferTunnel,
                                preloadPassthrough,
                                decision,
                                sources,
                            )
                        transferred =
                            commands
                                .trySend(
                                    Command.NextItemPreloaded(preloadChild, route, preparationRevision),
                                ).isSuccess
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        AppLog.warning(
                            category = "player.core2",
                            event = "next_item_preload_failed",
                            message = "Optional next-item preparation stopped; normal open remains available",
                            throwable = error,
                            attributes = mapOf("itemIndex" to nextIndex.toString()),
                        )
                    } finally {
                        preloadEvaluator.closePreparedExtractor()
                        preloadEvaluator.closePreparedEnhancedDemux()
                        if (!transferred) sources.close()
                    }
                }
        }

        fun createInternalEnhancedRoute(
            item: YMediaItem,
            singleRequest: YPlayerOpenRequest,
            decision: YCore2RouteDecision?,
        ): YPlayer? {
            if (item.drmConfiguration != null) return null
            if (!FfmpegNativeBridge.available) {
                AppLog.warning(
                    category = "player.core2",
                    event = "internal_route_unavailable",
                    message = "YCore enhanced demux is unavailable because the native FFmpeg bridge failed to load",
                    attributes =
                        mapOf(
                            "route" to YPlaybackRoute.NativeEnhanced.name,
                            "loadFailure" to (FfmpegNativeBridge.loadFailureDescription ?: "unknown"),
                        ),
                )
                return null
            }
            val inputHdrType =
                decision
                    ?.probe
                    ?.playbackRequest
                    ?.video
                    ?.hdrType
                    ?: item.hintedHdrType()
            AppLog.info(
                category = "player.core2",
                event = "internal_route_attempt",
                message = "YCore is attempting enhanced demux with hardware decode",
                attributes =
                    mapOf(
                        "route" to YPlaybackRoute.NativeEnhanced.name,
                        "inputHdr" to inputHdrType.name,
                    ),
            )
            return AndroidNativeEnhancedYPlayer(
                context = context,
                request = singleRequest,
                routeEvaluator = routeEvaluator,
                initialDecision = decision,
                initialProbeBudget = activeProbeBudget,
                allowAudioPassthrough = allowAudioPassthrough,
                frameRateSwitchMode = frameRateSwitchMode,
                forcedPlan =
                    yCoreInternalEnhancedRecoveryPlan(
                        inputHdrType = inputHdrType,
                        decoderName = decision?.plan?.decoderName,
                        audioPath = decision?.plan?.audioPath ?: YAudioOutputPath.DecodePcm,
                    ),
                requireDolbyVisionIdentity = inputHdrType == YHdrType.DolbyVision,
                preferredRemoteBufferTargetUs = preferredRemoteBufferTargetUs,
            )
        }

        fun createInconclusiveSourceRoute(
            item: YMediaItem,
            singleRequest: YPlayerOpenRequest,
            decision: YCore2RouteDecision? = null,
        ): YPlayer? {
            if (item.drmConfiguration != null) return null
            val preservedProbe =
                decision?.probe
                    ?: routeEvaluator.probePlatformForNativeAttempt(item, activeProbeBudget)
            if (preservedProbe?.requiresEnhancedAudioDemux(item.sourceHints?.audioTrackCount ?: 0) == true) {
                AppLog.info(
                    category = "player.core2",
                    event = "platform_audio_demux_skipped",
                    message = "YCore skipped platform-direct because the probe did not expose required audio",
                    attributes = mapOf("route" to YPlaybackRoute.NativeEnhanced.name),
                )
                return createInternalEnhancedRoute(item, singleRequest, decision)
            }
            AppLog.info(
                category = "player.core2",
                event = "internal_route_attempt",
                message = "YCore is attempting its platform-direct route",
                attributes =
                    mapOf(
                        "route" to YPlaybackRoute.NativeDirect.name,
                        "reason" to "inconclusive_probe",
                    ),
            )
            val probeHdrType =
                preservedProbe
                    ?.playbackRequest
                    ?.video
                    ?.hdrType
            return AndroidNativeDirectYPlayer(
                context = context,
                request = singleRequest,
                decoderName = decision?.plan?.decoderName,
                runtimeCapabilityKey = decision?.runtimeCapabilityKey(),
                plannedAudioOutputPath = decision?.plan?.audioPath,
                preferredRemoteBufferTargetUs = preferredRemoteBufferTargetUs,
                preparedExtractor = routeEvaluator::takePreparedExtractor,
                frameRateSwitchMode = frameRateSwitchMode,
                plannedDolbyVisionConfig = preservedProbe?.dolbyVisionConfig,
                confirmedDolbyVisionNalIdentity =
                    preservedProbe?.unconfiguredDolbyVisionSignal == true,
                requireDolbyVisionIdentity =
                    probeHdrType == YHdrType.DolbyVision ||
                        (decision == null && item.hintedHdrType() == YHdrType.DolbyVision),
            )
        }

        fun createInternalSoftwareRoute(
            item: YMediaItem,
            singleRequest: YPlayerOpenRequest,
            decision: YCore2RouteDecision?,
        ): YPlayer? {
            if (item.drmConfiguration != null) return null
            val inputHdrType =
                decision
                    ?.probe
                    ?.playbackRequest
                    ?.video
                    ?.hdrType
                    ?: item.hintedHdrType()
            val config = decision?.probe?.dolbyVisionConfig
            val plan = yCoreInternalSoftwareRecoveryPlan(inputHdrType, config)
            if (plan == null || !yCoreSoftwarePlanExecutable(plan, config)) {
                AppLog.warning(
                    category = "player.core2",
                    event = "internal_route_unavailable",
                    message = "YCore software recovery is unavailable for the current source",
                    attributes =
                        mapOf(
                            "route" to YPlaybackRoute.SoftwareFallback.name,
                            "inputHdr" to inputHdrType.name,
                            "dolbyGuard" to (inputHdrType == YHdrType.DolbyVision).toString(),
                        ),
                )
                return null
            }
            AppLog.info(
                category = "player.core2",
                event = "internal_route_attempt",
                message = "YCore is attempting its software decode route",
                attributes =
                    mapOf(
                        "route" to YPlaybackRoute.SoftwareFallback.name,
                        "inputHdr" to inputHdrType.name,
                    ),
            )
            return AndroidNativeEnhancedYPlayer(
                context = context,
                request = singleRequest,
                routeEvaluator = routeEvaluator,
                initialDecision = decision,
                initialProbeBudget = activeProbeBudget,
                allowAudioPassthrough = false,
                frameRateSwitchMode = frameRateSwitchMode,
                forcedPlan = plan,
                requireDolbyVisionIdentity = plan.usesHdrFallback,
                preferredRemoteBufferTargetUs = preferredRemoteBufferTargetUs,
            )
        }

        private fun createForcedEnhancedChild(
            item: YMediaItem,
            singleRequest: YPlayerOpenRequest,
        ): YPlayer? {
            // The failed platform route already spent its probe budget. A forced recovery
            // opens the enhanced demuxer directly; probing the platform again here and in
            // the child used 16 of its 20 seconds before FFmpeg could even open the source.
            val decision = lastRouteDecision?.takeIf { it.first == item }?.second
            decision?.let {
                pendingInputHdrType = it.probe.playbackRequest.video.hdrType
                pendingChapters = it.probe.chapters
            }
            videoHandoff.close()
            routeEvaluator.closePreparedExtractor()
            return createInternalEnhancedRoute(item, singleRequest, decision)
                ?: createInternalSoftwareRoute(item, singleRequest, decision)
        }

        private fun createPlannedChild(
            item: YMediaItem,
            singleRequest: YPlayerOpenRequest,
            decision: YCore2RouteDecision,
            tunnelAllowed: Boolean,
        ): YPlayer? {
            val plan = decision.plan
            return when {
                !forceSoftwareFallback && tunnelAllowed && decision.nativeTunnelExecutable ->
                    AndroidNativeTunnelYPlayer(
                        context = context,
                        request = singleRequest,
                        routeEvaluator = routeEvaluator,
                        initialDecision = decision,
                        allowAudioPassthrough = allowAudioPassthrough,
                        frameRateSwitchMode = frameRateSwitchMode,
                        preferredRemoteBufferTargetUs = preferredRemoteBufferTargetUs,
                    )
                !forceSoftwareFallback &&
                    decision.nativeDirectExecutable &&
                    !decision.plan.usesHdrFallback ->
                    AndroidNativeDirectYPlayer(
                        context = context,
                        request = singleRequest,
                        decoderName = decision.plan.decoderName,
                        runtimeCapabilityKey = decision.runtimeCapabilityKey(),
                        plannedAudioOutputPath = decision.plan.audioPath,
                        preparedExtractor = routeEvaluator::takePreparedExtractor,
                        videoHandoff =
                            videoHandoff.takeIf {
                                item.drmConfiguration == null &&
                                    decision.probe.playbackRequest.video.hdrType == YHdrType.Sdr &&
                                    decision.plan.audioPath == YAudioOutputPath.DecodePcm
                            },
                        preferredRemoteBufferTargetUs = preferredRemoteBufferTargetUs,
                        frameRateSwitchMode = frameRateSwitchMode,
                        plannedDolbyVisionConfig = decision.probe.dolbyVisionConfig,
                        confirmedDolbyVisionNalIdentity =
                            decision.probe.unconfiguredDolbyVisionSignal,
                        requireDolbyVisionIdentity =
                            decision.probe.playbackRequest.video.hdrType == YHdrType.DolbyVision,
                    )
                !forceSoftwareFallback && decision.nativeEnhancedExecutable ->
                    AndroidNativeEnhancedYPlayer(
                        context = context,
                        request = singleRequest,
                        routeEvaluator = routeEvaluator,
                        initialDecision = decision,
                        initialProbeBudget = activeProbeBudget,
                        allowAudioPassthrough = allowAudioPassthrough,
                        frameRateSwitchMode = frameRateSwitchMode,
                        preferredRemoteBufferTargetUs = preferredRemoteBufferTargetUs,
                    )
                // The enhanced session is built around a video track and a valid Surface.
                plan.route == YPlaybackRoute.SoftwareFallback &&
                    !decision.audioOnly &&
                    plan.demuxPath == YDemuxPath.Enhanced &&
                    item.drmConfiguration == null &&
                    yCoreSoftwarePlanExecutable(plan, decision.probe.dolbyVisionConfig) ->
                    AndroidNativeEnhancedYPlayer(
                        context = context,
                        request = singleRequest,
                        routeEvaluator = routeEvaluator,
                        initialDecision = decision,
                        initialProbeBudget = activeProbeBudget,
                        allowAudioPassthrough = false,
                        frameRateSwitchMode = frameRateSwitchMode,
                        forcedPlan = plan,
                        requireDolbyVisionIdentity = plan.inputHdrType == YHdrType.DolbyVision || plan.usesHdrFallback,
                        preferredRemoteBufferTargetUs = preferredRemoteBufferTargetUs,
                    )
                plan.route == YPlaybackRoute.GpuEnhanced -> {
                    val routeGpuProbe =
                        AndroidYCoreGpuRuntime.probe(
                            context,
                            yCoreGpuEvidenceKey(decision.probe.playbackRequest, plan),
                        )
                    if (
                        routeGpuProbe.canAttemptNativeVulkan &&
                        decision.probe.playbackRequest.enhancedDemuxSupported &&
                        item.drmConfiguration == null
                    ) {
                        val nativeGpuPlan =
                            plan.copy(
                                demuxPath = YDemuxPath.Enhanced,
                                reason =
                                    buildString {
                                        append(plan.reason)
                                        if (plan.demuxPath != YDemuxPath.Enhanced) {
                                            append("; Vulkan frame ownership requires YCore enhanced demux")
                                        }
                                        append(
                                            if (routeGpuProbe.canClaimNativeVulkan) {
                                                "; native Vulkan output passed the persisted measurement gate"
                                            } else {
                                                "; native Vulkan measurement trial (libplacebo remains recovery)"
                                            },
                                        )
                                    },
                            )
                        AndroidNativeEnhancedYPlayer(
                            context = context,
                            request = singleRequest,
                            routeEvaluator = routeEvaluator,
                            initialDecision = decision,
                            initialProbeBudget = activeProbeBudget,
                            allowAudioPassthrough = false,
                            frameRateSwitchMode = frameRateSwitchMode,
                            forcedPlan = nativeGpuPlan,
                            preferredRemoteBufferTargetUs = preferredRemoteBufferTargetUs,
                        )
                    } else {
                        createInconclusiveSourceRoute(item, singleRequest, decision)
                    }
                }
                plan.route == YPlaybackRoute.SoftwareFallback ->
                    createInternalSoftwareRoute(item, singleRequest, decision)
                        ?: createInconclusiveSourceRoute(item, singleRequest, decision)
                else -> createInconclusiveSourceRoute(item, singleRequest, decision)
            }
        }

        private fun adoptPreloadedRoute(
            item: YMediaItem,
            positionMs: Long,
            target: YAdaptivePlaybackTarget?,
            tunnelAllowed: Boolean,
        ): PreloadedNextRoute? {
            val warmedRoute =
                preloadedNextRoute?.takeIf { warmed ->
                    target == null &&
                        positionMs == 0L &&
                        warmed.matches(
                            index = currentIndex,
                            item = item,
                            preferTunnel = tunnelAllowed,
                            allowAudioPassthrough = allowAudioPassthrough,
                        )
                }
            if (warmedRoute == null) {
                videoHandoff.close()
                preloadedNextRoute?.sources?.close()
                preloadedNextRoute = null
            }
            if (warmedRoute != null) {
                preloadedNextRoute = null
                val adopted = routeEvaluator.adoptPreparedSources(item, warmedRoute.sources)
                AppLog.info(
                    category = "player.core2",
                    event = "next_item_source_adopted",
                    message = "Next-item prepared source ownership resolved",
                    attributes = mapOf("adopted" to adopted.toString(), "itemIndex" to currentIndex.toString()),
                )
                AppLog.info(
                    category = "player.core2",
                    event = "next_item_preload_reused",
                    message = "YCore reused the preheated route and decoder capability",
                    attributes = mapOf("itemIndex" to currentIndex.toString()),
                )
            }
            return warmedRoute
        }

        private fun recordPlannedChild(
            item: YMediaItem,
            target: YAdaptivePlaybackTarget?,
            decision: YCore2RouteDecision,
        ) {
            if (!decision.nativeDirectExecutable) routeEvaluator.closePreparedExtractor()
            if (!decision.nativeDirectExecutable ||
                decision.probe.playbackRequest.video.hdrType != YHdrType.Sdr ||
                decision.plan.audioPath != YAudioOutputPath.DecodePcm
            ) {
                videoHandoff.close()
            }
            logSelectedRoute(item, decision)
            pendingFailureKey = decision.toFailureKey()
            pendingAudioOnly = decision.audioOnly
            pendingChapters = decision.probe.chapters
            // Manifest target revisions may carry a different init under the same user cache identity.
            // Each revision is probed afresh and must never poison the root item's learned probe.
            pendingVerifiedRoute = if (target == null) item to decision.probe else null
        }

        suspend fun createChild(
            positionMs: Long,
            budget: AndroidProbeBudget,
        ): YPlayer? {
            currentCoroutineContext().ensureActive()
            budget.ensureActive()
            pendingFailureKey = null
            pendingAudioOnly = false
            pendingVerifiedRoute = null
            pendingInputHdrType = null
            pendingChapters = emptyList()
            val queueItem = queueItems[currentIndex]
            val rootItem =
                runtimeTrackSelections[queueItem.id]?.let { queueItem.copy(initialTrackSelection = it) }
                    ?: queueItem
            val target =
                pendingAdaptiveTarget?.takeIf { it.rootUri == rootItem.uri }
                    ?: budget.await {
                        adaptiveFeedbackSink?.resolvePlaybackTarget(rootItem.uri, positionMs.coerceAtLeast(0L))
                    }
            pendingAdaptiveTarget = null
            adaptiveTarget = target
            val item = target?.let { rootItem.copy(uri = it.uri) } ?: rootItem
            pendingInputHdrType = item.hintedHdrType()
            val tunnelAllowed =
                allowTunnel &&
                    !anime4KRequestedFor(item) &&
                    audioDelayMs == 0L &&
                    // Tunnelled audio goes straight to the HAL; effects need YCore's own PCM sink.
                    audioEffect == YAudioEffect.Off &&
                    item.drmConfiguration == null &&
                    item.allExternalSubtitles.isEmpty() &&
                    item.initialTrackSelection?.subtitle == null &&
                    kotlin.math.abs(speed - 1f) <= TUNNEL_SPEED_EPSILON
            val singleRequest =
                YPlayerOpenRequest(
                    items = listOf(item),
                    startIndex = 0,
                    startPositionMs = target?.localPositionMs ?: positionMs.coerceAtLeast(0L),
                    autoPlay = requestedPlay,
                    autoNext = false,
                )
            if (item.disc != null) {
                return discRouteFactory?.create(
                    item = item,
                    request = singleRequest,
                    startSpeed = speed,
                    forceSoftwareDecode = forceSoftwareFallback || preferSoftwareDecode,
                )
            }
            if (forceEnhancedFallback) {
                return createForcedEnhancedChild(item, singleRequest)
            }

            if (forceSoftwareFallback) {
                val previous = lastRouteDecision?.takeIf { it.first == item }?.second
                videoHandoff.close()
                routeEvaluator.closePreparedExtractor()
                // The failed platform path already spent its probe budget. The software
                // session validates the actual demuxed track before configuring a decoder.
                return createInternalSoftwareRoute(item, singleRequest, previous)
            }
            val warmedRoute = adoptPreloadedRoute(item, positionMs, target, tunnelAllowed)
            // A route this device already rendered for exactly this media skips the probes and
            // starts at planning; the device-side gates below still run on it.
            val adoptedCurrentItem =
                target == null && warmedRoute == null && routeEvaluator.adoptCurrentItem(item, positionMs, budget)
            // Persisted success/failure memory remains diagnostic evidence. A fresh explicit
            // YCore request always probes its bytes; history cannot veto the only selected engine.
            if (target == null &&
                warmedRoute == null &&
                !adoptedCurrentItem &&
                !forceSoftwareFallback &&
                !preferSoftwareDecode &&
                item.prefersEnhancedStartupDemux()
            ) {
                videoHandoff.close()
                routeEvaluator.closePreparedExtractor()
                return createInternalEnhancedRoute(item, singleRequest, null)
            }
            val decision =
                warmedRoute?.decision
                    ?: routeEvaluator.evaluate(
                        item,
                        preferTunnel = tunnelAllowed,
                        allowAudioPassthrough = allowAudioPassthrough,
                        budget = budget,
                    )
            currentCoroutineContext().ensureActive()
            budget.ensureActive()
            decision?.let {
                lastRouteDecision = item to it
                pendingInputHdrType = it.probe.playbackRequest.video.hdrType
                pendingChapters = it.probe.chapters
            }
            if (decision == null) return createInconclusiveSourceRoute(item, singleRequest)
            recordPlannedChild(item, target, decision)
            return createPlannedChild(item, singleRequest, decision, tunnelAllowed)
        }

        suspend fun attachChild(next: YPlayer) {
            stopChild()
            try {
                renewVideoOutputFor(next)
            } catch (error: Throwable) {
                next.release()
                throw error
            }
            val attachedTarget = adaptiveTarget
            val attachedProbeBudget = activeProbeBudget
            val attachedFeedbackGeneration = adaptiveFeedbackGeneration.incrementAndGet()
            adaptiveFeedbackSink?.updatePlaybackFeedback(
                YAdaptivePlaybackFeedback(
                    bufferedDurationUs = 0L,
                    playing = false,
                    speed = speed,
                    generation = attachedFeedbackGeneration,
                ),
            )
            child = next
            secondarySubtitleSupported = next.supportsSecondarySubtitleTrack
            val childItemId = queueItems[currentIndex].id
            val childSoftwareFallbackAttempted =
                forceSoftwareFallback || (preferSoftwareDecode && queueItems[currentIndex].disc != null)
            activeChild = next
            val attached =
                AttachedChild(next, attachedTarget, attachedProbeBudget, childItemId, childSoftwareFallbackAttempted)
            finalizeChildLearning = {
                attached.recordLearning(next.state.value, terminal = false)
            }

            next.setSpeed(speed)
            if (!next.setAudioDelayMs(audioDelayMs)) reportRejectedSetting(next, "audioDelay")
            if (!next.setAudioEffect(audioEffect)) reportRejectedSetting(next, "audioEffect")
            applyChildSettings(next)
            // Both native children record the initial Surface without opening until Prepare.
            // Direct uses the caller's latest output; enhanced keeps the route-selected Surface,
            // including a replacement requested when switching to a software producer.
            val attachedOutput = if (next is AndroidNativeDirectYPlayer) requestedVideoOutput else output
            next.setVideoOutput(attachedOutput)
            childVideoOutput = attachedOutput
            childCollector =
                scope.launch {
                    next.state.collect { localChildState -> attached.onState(localChildState) }
                }
            next.setSecondarySubtitleOffsetMs(secondarySubtitleOffsetMs)
            // The requested state can change while any route is being constructed on IO.
            val pendingPlay = pendingPlayIntent.latest()?.requested
            requestedPlay = pendingPlay ?: requestedPlay
            if (pendingPlay == false || (!requestedPlay && preferEnhancedAfterSeekTimeout)) next.pause()
            if (preferEnhancedAfterSeekTimeout && next is AndroidNativeEnhancedYPlayer && attachedTarget == null) {
                // A newer scrub can land during construction. Prepare only its final position.
                val latestMs = pendingSeeks.take(childItemId)
                if (latestMs != null) {
                    pendingPositionMs = latestMs
                    next.retryWithProbeBudget(attachedProbeBudget, latestMs)
                } else {
                    next.prepare()
                }
            } else {
                next.prepare()
            }
            // Enhanced open already asks for a pause frame at every nonzero start. At 0 it
            // initializes only the clock, so explicitly request the first frame in that case.
            val previewAtStart =
                preferEnhancedAfterSeekTimeout &&
                    next is AndroidNativeEnhancedYPlayer &&
                    !requestedPlay &&
                    (attachedTarget?.localPositionMs ?: pendingPositionMs) == 0L
            if (pausedSeekPreviewRequested || previewAtStart) {
                pausedSeekPreviewRequested = false
                next.seekTo(attachedTarget?.localPositionMs ?: pendingPositionMs)
            }
            if (requestedPlay) next.play()
        }

        private suspend fun renewVideoOutputFor(next: YPlayer) {
            val software = (next as? AndroidNativeEnhancedYPlayer)?.usesSoftwareVideoOutput == true
            val previous = output as? AndroidSurfaceVideoOutput
            if (previous?.renewable == true && softwareOutputProducer?.let { it != software } == true) {
                // A failed MediaCodec can leave its Surface queue unusable by a CPU producer.
                // Retire that consumer too; a second Java Surface reference keeps the same queue.
                output = videoOutputReplacement.awaitReplacement(previous)
                childVideoOutput = null
            }
            softwareOutputProducer = software
        }

        /**
         * One child from its attach until the next one replaces it, with what its states have told
         * the router so far: the failure, success, learning and auto-next edges already taken, and
         * whether a recovery of it is queued. The collector attachChild launches hands it every
         * state, on the router dispatcher.
         */
        private inner class AttachedChild(
            val next: YPlayer,
            val attachedTarget: YAdaptivePlaybackTarget?,
            val attachedProbeBudget: AndroidProbeBudget?,
            val childItemId: String,
            val childSoftwareFallbackAttempted: Boolean,
        ) {
            val childFailureKey = pendingFailureKey
            val childAudioOnly = pendingAudioOnly
            val childVerifiedRoute = pendingVerifiedRoute
            var childChapters = pendingChapters
            private var chaptersReadStarted = false
            private val chapterItem = queueItems[currentIndex]
            val childInputHdrType = pendingInputHdrType ?: queueItems[currentIndex].hintedHdrType()
            var failureRecorded = false
            var successRecorded = false
            var learningRecorded = false
            var autoNextQueued = false
            var recoveryQueued = false
            val verifiedRouteSuspicion = YCoreVerifiedRouteSuspicion()

            /** What the latest failure of this child tells the recovery decision. */
            var attemptDeterministic = false
            var platformDecoderOutputRejected = false
            private var hasPresentedVideo = false
            var attemptRanOutOfTime = false
            val networkRecoveryWindow = AndroidNetworkRecoveryWindow()
            val learningStartPositionMs = next.currentPositionMs() + (attachedTarget?.presentationOffsetMs ?: 0L)
            val learningStartBatteryPermille = currentBatteryPermille()
            val learningStartThermalStatus = currentThermalStatus()

            private val childCursor = AndroidQueueCursor(childItemId) { queueItems }

            fun childIndex(): Int = childCursor.indexOrMissing().coerceAtLeast(0)

            fun recordLearning(
                childState: YPlayerState,
                terminal: Boolean,
            ) {
                val key = childFailureKey?.toLearningKey() ?: return
                if (learningRecorded) return
                val playedDurationMs =
                    (childState.positionMs - learningStartPositionMs).coerceAtLeast(0L)
                // A normal handover after only a few frames is not a useful quality sample.
                // Failures and naturally-ended short clips remain terminal evidence.
                if (!terminal && playedDurationMs < MIN_LEARNING_PLAYBACK_MS) return
                val endBatteryPermille = currentBatteryPermille()
                learningEngine.record(
                    key = key,
                    observation =
                        YPlaybackObservation(
                            // An audio-only source has no picture to verify; its sound reaching the
                            // sink is the success a video source proves with a frame.
                            rendered =
                                childState.diagnostics.videoOutputVerified ||
                                    (childAudioOnly && childState.diagnostics.audioOutputVerified),
                            playedDurationMs = playedDurationMs,
                            droppedFrames = childState.diagnostics.droppedFrames.coerceAtLeast(0),
                            codecResets =
                                maxOf(
                                    childState.diagnostics.codecResetCount +
                                        (codecResetCounts[childIndex()] ?: 0),
                                    if (childState.errorCategory == YPlaybackFailureCategory.Decoder) 1 else 0,
                                ),
                            audioUnderruns =
                                maxOf(
                                    childState.diagnostics.audioUnderrunCount,
                                    if (childState.errorCategory == YPlaybackFailureCategory.AudioSink) 1 else 0,
                                ),
                            maximumAbsoluteAvDriftMs =
                                if (childState.diagnostics.avSyncMeasured) {
                                    kotlin.math.abs(childState.diagnostics.avSyncOffsetMs ?: 0L)
                                } else {
                                    0L
                                },
                            maximumThermalStatus =
                                maxOf(learningStartThermalStatus, currentThermalStatus()),
                            batteryDeltaPermille =
                                if (learningStartBatteryPermille >= 0 && endBatteryPermille >= 0) {
                                    endBatteryPermille - learningStartBatteryPermille
                                } else {
                                    0
                                },
                        ),
                )
                learningRecorded = true
            }

            private fun loadChaptersAfterFirstOutput() {
                if (chaptersReadStarted ||
                    childChapters.isNotEmpty() ||
                    childFailureKey?.container != YContainer.Matroska
                ) {
                    return
                }
                chaptersReadStarted = true
                chapterLoader =
                    scope.launch {
                        val chapters =
                            try {
                                loadAndroidMatroskaChapters(context, chapterItem)
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                emptyList()
                            }
                        if (!released && activeChild === next && chapters.isNotEmpty()) {
                            childChapters = chapters
                            mutableState.update { it.copy(chapters = chapters) }
                        }
                    }
            }

            fun onState(localChildState: YPlayerState) {
                if (released || activeChild !== next || pendingSelection.latest() != null) return
                if (localChildState.diagnostics.videoOutputVerified ||
                    localChildState.diagnostics.audioOutputVerified
                ) {
                    loadChaptersAfterFirstOutput()
                    attachedProbeBudget?.let(probes::complete)
                    // An in-place recovery of this child may run on a renewed deadline.
                    activeProbeBudget?.let(probes::complete)
                    keptRouteFailure = null
                }
                if (localChildState.diagnostics.videoOutputVerified) {
                    hasPresentedVideo = true
                    verifiedRouteSuspicion.onVideoOutput()
                }
                if (activeChild !== next) return
                val reportedChildState = presentedChildState(next, localChildState, attachedTarget)
                if (queueNextPeriod(localChildState)) return
                reportAdaptiveFeedback(reportedChildState)
                if (queueAdaptiveTransition(localChildState, reportedChildState)) return
                val prematureEnd =
                    reportedChildState.phase == YPlaybackPhase.Ended &&
                        isPrematurePlaybackEnd(
                            positionMs = reportedChildState.positionMs,
                            durationMs = reportedChildState.durationMs,
                        )
                // A decoder change does not create a new network outage. Keep the same
                // transport allowance across routes until sustained output resets it.
                val prematureEndRecoveryKey =
                    RouteRecoveryKey(
                        itemIndex = childIndex(),
                        route = reportedChildState.diagnostics.route,
                        category = YPlaybackFailureCategory.Network,
                    ).sharedNetworkKey()
                if (networkRecoveryWindow.observe(
                        nowMs = System.nanoTime() / 1_000_000L,
                        positionMs = reportedChildState.positionMs,
                        playing =
                            reportedChildState.playing &&
                                !reportedChildState.buffering &&
                                (
                                    if (childAudioOnly) {
                                        reportedChildState.diagnostics.audioOutputVerified
                                    } else {
                                        reportedChildState.diagnostics.videoOutputVerified
                                    }
                                ) &&
                                (
                                    reportedChildState.audioTracks.isEmpty() ||
                                        reportedChildState.diagnostics.audioOutputVerified
                                ),
                        speed = speed,
                    )
                ) {
                    sameRouteRecoveryAttempts.remove(prematureEndRecoveryKey)
                }
                discardNextPreparationIfUnaffordable(reportedChildState)
                if (reopenAfterTransportFailure(reportedChildState, prematureEnd, prematureEndRecoveryKey)) return
                val childState =
                    if (prematureEnd) {
                        reportedChildState.copy(
                            phase = YPlaybackPhase.Failed,
                            playing = false,
                            playbackRequested = requestedPlay,
                            buffering = false,
                            error = "片源在声明时长前提前结束，已判定为网络传输中断",
                            errorCategory = YPlaybackFailureCategory.Network,
                            diagnostics =
                                reportedChildState.diagnostics.copy(
                                    reason = "Premature EOF remained after bounded transport recovery",
                                ),
                        )
                    } else {
                        reportedChildState
                    }
                if (childState.phase != YPlaybackPhase.Failed && recoveryQueued) {
                    // An in-place retry keeps this collector. Give the recovered attempt a
                    // fresh failure edge so a second terminal failure can advance to the
                    // next recovery tier instead of being hidden by the first attempt.
                    failureRecorded = false
                    recoveryQueued = false
                }
                recordFailureEdge(childState, prematureEnd)
                recordSuccessEdge(childState)
                if (
                    !childState.buffering &&
                    childState.playing &&
                    childState.phase == YPlaybackPhase.Ready
                ) {
                    scheduleNextItemPreload(childIndex())
                }
                if (queueRecovery(childState)) return
                // Final cleanup may refresh diagnostics after the Failed edge. Publishing it
                // again would clear the play intent while the replacement is still queued.
                if (recoveryQueued && next.hasRetiredExtractor()) return
                // Recheck cancellation and the owner when the queued advance actually executes.
                val revisionAtEnd = seekRevision
                val naturalAutoNext =
                    childState.phase == YPlaybackPhase.Ended &&
                        canAdvanceNow() &&
                        childIndex() + 1 < queueItems.size
                publish(childState, naturalAutoNext)
                // An audio route change held back during preparation applies now that
                // the graph has reached a settled phase.
                if (
                    childState.phase != YPlaybackPhase.Preparing &&
                    childState.phase != YPlaybackPhase.Idle &&
                    deferredAudioRouteChange.compareAndSet(true, false)
                ) {
                    commands.trySend(Command.AudioRouteChanged)
                }
                logHandoffOutput(childState)
                if (
                    childState.phase == YPlaybackPhase.Ended &&
                    !learningRecorded
                ) {
                    recordLearning(childState, terminal = true)
                }
                if (naturalAutoNext && !autoNextQueued) {
                    autoNextQueued = true
                    commands.trySend(Command.Advance(next, revisionAtEnd))
                }
            }

            /** Moves on to the next Period once this one ended at its boundary; true when it queued that. */
            private fun queueNextPeriod(localChildState: YPlayerState): Boolean {
                val nextPeriodPosition = attachedTarget?.nextPeriodStartMs(localChildState)
                if (nextPeriodPosition != null && !recoveryQueued) {
                    recoveryQueued = true
                    commands.trySend(Command.AdaptiveTransition(next, nextPeriodPosition, null))
                    return true
                }
                return false
            }

            /** Reports this child's buffer and play state to the adaptive source, which paces its reads by them. */
            private fun reportAdaptiveFeedback(reportedChildState: YPlayerState) {
                val reportedBufferedDurationMs =
                    maxOf(
                        reportedChildState.diagnostics.sourceBufferedMs,
                        (reportedChildState.bufferedPositionMs - reportedChildState.positionMs)
                            .coerceAtLeast(0L),
                    )
                adaptiveFeedbackSink?.updatePlaybackFeedback(
                    YAdaptivePlaybackFeedback(
                        bufferedDurationUs =
                            reportedBufferedDurationMs * MICROSECONDS_PER_MILLISECOND,
                        playing = reportedChildState.playing,
                        speed = speed,
                        generation = adaptiveFeedbackGeneration.get(),
                    ),
                )
            }

            /**
             * Queues the rebuild the adaptive source asks for at this position, when the request answers
             * this child's latest feedback; true when it queued that.
             */
            private fun queueAdaptiveTransition(
                localChildState: YPlayerState,
                reportedChildState: YPlayerState,
            ): Boolean {
                if (attachedTarget != null &&
                    localChildState.phase == YPlaybackPhase.Ready &&
                    !recoveryQueued
                ) {
                    val transition =
                        adaptiveFeedbackSink?.pollPlaybackTransition(
                            attachedTarget.rootUri,
                            reportedChildState.positionMs,
                        )
                    if (transition != null &&
                        transition.feedbackGeneration == adaptiveFeedbackGeneration.get()
                    ) {
                        recoveryQueued = true
                        commands.trySend(
                            Command.AdaptiveTransition(next, reportedChildState.positionMs, transition),
                        )
                        return true
                    }
                }
                return false
            }

            /** Next-item preparation gives way while this child buffers or the network no longer allows it. */
            private fun discardNextPreparationIfUnaffordable(reportedChildState: YPlayerState) {
                if ((nextItemPreloadJob != null || preloadedNextRoute != null) &&
                    (
                        reportedChildState.buffering ||
                            !nextItemNetworkGate.allowed(
                                nextPreparationBoundary.get()?.allowMeteredNetwork == true,
                            )
                    )
                ) {
                    discardNextPreparation()
                }
            }

            /**
             * Reopens the route in place after a premature end or a recoverable read failure, at most
             * [MAX_CONSECUTIVE_NETWORK_RECOVERY_ATTEMPTS] times in a row; true when it queued that.
             */
            private fun reopenAfterTransportFailure(
                reportedChildState: YPlayerState,
                prematureEnd: Boolean,
                prematureEndRecoveryKey: RouteRecoveryKey,
            ): Boolean {
                val transientNetworkFailure =
                    reportedChildState.phase == YPlaybackPhase.Failed &&
                        reportedChildState.errorCategory == YPlaybackFailureCategory.Network &&
                        reportedChildState.diagnostics.recoverableNetworkFailure
                if (
                    (prematureEnd || transientNetworkFailure) &&
                    !recoveryQueued &&
                    (sameRouteRecoveryAttempts[prematureEndRecoveryKey] ?: 0) <
                    MAX_CONSECUTIVE_NETWORK_RECOVERY_ATTEMPTS
                ) {
                    recoveryQueued = true
                    sameRouteRecoveryAttempts[prematureEndRecoveryKey] =
                        (sameRouteRecoveryAttempts[prematureEndRecoveryKey] ?: 0) + 1
                    mutableState.value =
                        reportedChildState.projectForTransportRecovery(
                            currentIndex = childIndex(),
                            itemCount = queueItems.size,
                            requestedPlay = requestedPlay,
                            chapters = childChapters,
                            priorCodecResetCount = codecResetCounts[childIndex()] ?: 0,
                        )
                    AppLog.warning(
                        category = "player.network",
                        event = if (prematureEnd) "premature_eof_recovery" else "transport_read_recovery",
                        message =
                            "YCore is retrying the active route after a recoverable source read failure",
                        attributes =
                            mapOf(
                                "route" to reportedChildState.diagnostics.route.name,
                                "itemIndex" to childIndex().toString(),
                                "positionMs" to reportedChildState.positionMs.toString(),
                                "durationMs" to reportedChildState.durationMs.toString(),
                                "attempt" to sameRouteRecoveryAttempts[prematureEndRecoveryKey].toString(),
                            ),
                    )
                    commands.trySend(
                        Command.RecoverSameRoute(
                            fromChild = next,
                            positionMs = reportedChildState.positionMs,
                            route = reportedChildState.diagnostics.route,
                            // The retry count above bounds automatic recovery. A permitted retry
                            // must never inherit the deadline that cancelled the previous open.
                            renewProbeBudget = true,
                        ),
                    )
                    return true
                }
                return false
            }

            /**
             * Takes this attempt's failure edge once: files the failure under the route that ran and notes
             * what it tells the recovery decision.
             */
            private fun recordFailureEdge(
                childState: YPlayerState,
                prematureEnd: Boolean,
            ) {
                if (childState.phase == YPlaybackPhase.Failed && !failureRecorded) {
                    failureRecorded = true
                    val category = childState.errorCategory
                    val executedRoute = childState.diagnostics.route
                    // Filed under the route that ran, not the plan's label: 1.0.83 filed
                    // a NativeEnhanced decoder failure under the SoftwareFallback plan
                    // the Dolby guard had turned away.
                    val executedFailureKey = childFailureKey?.forExecutedRoute(executedRoute)
                    if (executedFailureKey != null && category != null) {
                        failureLedger.recordFailure(executedFailureKey, category)
                    }
                    verifiedRouteSuspicion.onFailure(category)
                    val reportedFailure =
                        if (prematureEnd) null else (next as? YPlaybackFailureReporter)?.lastPlaybackFailure
                    val typedFailure = reportedFailure as? YPlaybackException
                    // No registered candidate can appear by reopening the same decoder profile.
                    val configurationFailure = typedFailure?.cause as? YVideoDecoderConfigurationException
                    attemptDeterministic =
                        typedFailure?.deterministic == true ||
                        configurationFailure?.failures?.isEmpty() == true
                    platformDecoderOutputRejected =
                        generateSequence(reportedFailure) { it.cause }
                            .take(16)
                            .any { it is VideoCodecOutputStateException || it is VideoDecoderNoOutputException }
                    attemptRanOutOfTime =
                        yCoreAttemptRanOutOfTime(
                            reported = reportedFailure,
                            category = category,
                            attemptDeadlineStopped = activeProbeBudget?.hasStopped() == true,
                        )
                    if (!attemptRanOutOfTime) {
                        yCoreRouteFailure(
                            route = executedRoute,
                            category = category,
                            message = childState.error,
                            reason = childState.diagnostics.reason,
                            reported = reportedFailure,
                        )?.takeIf { it.concrete }?.let { keptRouteFailure = it }
                    }
                    // A dropped network, a refused login or a licence says nothing about how well this
                    // route decodes: such failures teach the ledger nothing and the learning memory
                    // nothing either, so a flaky connection cannot push a class of media off hardware.
                    if (!prematureEnd && category?.penalizesCore2Route() == true) {
                        recordLearning(childState, terminal = true)
                    }
                }
            }

            /**
             * Takes the success edge once video, and audio when there is any, is verified: records the
             * route's success and this media's verified route.
             */
            private fun recordSuccessEdge(childState: YPlayerState) {
                if (
                    !successRecorded &&
                    childFailureKey != null &&
                    childState.diagnostics.videoOutputVerified &&
                    (childState.audioTracks.isEmpty() || childState.diagnostics.audioOutputVerified)
                ) {
                    successRecorded = true
                    val executedFailureKey = childFailureKey.forExecutedRoute(childState.diagnostics.route)
                    failureLedger.recordSuccess(executedFailureKey)
                    // Failures an earlier build filed under the plan's label describe
                    // this same route.
                    if (executedFailureKey != childFailureKey) failureLedger.recordSuccess(childFailureKey)
                    childVerifiedRoute?.let { (verifiedItem, probe) ->
                        verifiedRouteMemory.recordVerified(verifiedItem, probe)
                    }
                }
            }

            /** Asks the recovery policy what follows this child's failure and queues it; true when it queued one. */
            private fun queueRecovery(childState: YPlayerState): Boolean {
                if (
                    childState.phase == YPlaybackPhase.Failed &&
                    failureRecorded &&
                    !recoveryQueued
                ) {
                    val recoveryKey =
                        RouteRecoveryKey(
                            itemIndex = childIndex(),
                            route = childState.diagnostics.route,
                            category = childState.errorCategory,
                        ).sharedNetworkKey()
                    val failedItem = queueItems[childIndex()]
                    val action =
                        YPlaybackRecoveryPolicy.decide(
                            YPlaybackRecoveryContext(
                                route = childState.diagnostics.route,
                                category = childState.errorCategory,
                                sameRouteAttempts = sameRouteRecoveryAttempts[recoveryKey] ?: 0,
                                protectedContent = failedItem.drmConfiguration != null,
                                softwareFallbackAttempted = childSoftwareFallbackAttempted,
                                deterministic = attemptDeterministic,
                                platformDecoderOutputRejected = platformDecoderOutputRejected,
                                videoOutputPreviouslyVerified = hasPresentedVideo,
                                softwareFallbackAvailable =
                                    yCoreSoftwareRecoveryAvailable(
                                        protectedContent = failedItem.drmConfiguration != null,
                                        inputHdrType = childInputHdrType,
                                        dolbyConfig =
                                            lastRouteDecision
                                                ?.takeIf { it.first == failedItem }
                                                ?.second
                                                ?.probe
                                                ?.dolbyVisionConfig,
                                    ),
                            ),
                        )
                    recoveryQueued = action != YPlaybackRecoveryAction.Stop
                    if (verifiedRouteSuspicion.onRecovery(action)) {
                        childVerifiedRoute?.first?.let(verifiedRouteMemory::forget)
                    }
                    // Every recovery attempt gets time to run, except after an attempt
                    // that failed only because the start ran out of time.
                    val renewProbeBudget = !attemptRanOutOfTime
                    // The audio or wall clock may run several seconds before the very first video
                    // frame. Carry the requested start/seek into recovery until a picture exists.
                    val recoveryPositionMs =
                        if (hasPresentedVideo || childAudioOnly) childState.positionMs else pendingPositionMs
                    when (action) {
                        YPlaybackRecoveryAction.RetrySameRoute -> {
                            sameRouteRecoveryAttempts[recoveryKey] =
                                (sameRouteRecoveryAttempts[recoveryKey] ?: 0) + 1
                            codecResetCounts[childIndex()] = (codecResetCounts[childIndex()] ?: 0) + 1
                            commands.trySend(
                                Command.RecoverSameRoute(
                                    fromChild = next,
                                    positionMs = recoveryPositionMs,
                                    route = childState.diagnostics.route,
                                    renewProbeBudget = renewProbeBudget,
                                ),
                            )
                            return true
                        }
                        YPlaybackRecoveryAction.DisableTunnel -> {
                            commands.trySend(
                                Command.FallbackFromTunnel(
                                    fromChild = next,
                                    positionMs = recoveryPositionMs,
                                    renewProbeBudget = renewProbeBudget,
                                ),
                            )
                            return true
                        }
                        YPlaybackRecoveryAction.FallbackToEnhanced -> {
                            commands.trySend(
                                Command.FallbackToEnhanced(
                                    fromChild = next,
                                    positionMs = recoveryPositionMs,
                                    renewProbeBudget = renewProbeBudget,
                                ),
                            )
                            return true
                        }
                        YPlaybackRecoveryAction.FallbackToSoftware -> {
                            commands.trySend(
                                Command.FallbackToSoftware(
                                    fromChild = next,
                                    positionMs = recoveryPositionMs,
                                    renewProbeBudget = renewProbeBudget,
                                ),
                            )
                            return true
                        }
                        YPlaybackRecoveryAction.Stop -> Unit
                    }
                }
                return false
            }

            /**
             * Publishes [childState] as the router's state, placed in the whole queue and carrying the play
             * intent it leaves behind: an entry that ended keeps playback requested only when
             * [naturalAutoNext] opens the next one.
             */
            private fun publish(
                childState: YPlayerState,
                naturalAutoNext: Boolean,
            ) {
                if (childState.phase == YPlaybackPhase.Failed ||
                    childState.phase == YPlaybackPhase.Ended &&
                    !naturalAutoNext
                ) {
                    requestedPlay = false
                }
                if (childState.phase == YPlaybackPhase.Ready) autoNextQueued = false
                val publishedChildState =
                    childState.withStartFailure(attemptRanOutOfTime, keptRouteFailure)
                val snapshot =
                    publishedChildState.copy(
                        currentIndex = childIndex(),
                        itemCount = queueItems.size,
                        playbackRequested = requestedPlay && childState.phase != YPlaybackPhase.Ended,
                        // MediaExtractor and FFmpeg children report none; the probe read the header.
                        chapters = childChapters.ifEmpty { publishedChildState.chapters },
                        diagnostics =
                            publishedChildState.diagnostics.copy(
                                codecResetCount =
                                    childState.diagnostics.codecResetCount +
                                        (codecResetCounts[childIndex()] ?: 0),
                            ),
                    )
                // A manual selection can arrive while the outgoing state is being projected.
                mutableState.update { if (pendingSelection.latest() == null) snapshot else it }
            }

            /** Logs how long after its selection this child's first video and audio output arrived. */
            private fun logHandoffOutput(childState: YPlayerState) {
                handoffStartedNs?.takeIf { handoffItemId == childItemId }?.let { started ->
                    val video = childState.diagnostics.videoOutputVerified
                    val audio = childState.diagnostics.audioOutputVerified
                    if ((!handoffVideoLogged && video) || (!handoffAudioLogged && audio)) {
                        AppLog.info(
                            category = "player.core2",
                            event = "next_item_output_ready",
                            message = "Output confirmed after item selection",
                            attributes =
                                mapOf(
                                    "elapsedMs" to ((System.nanoTime() - started) / 1_000_000L).toString(),
                                    "video" to video.toString(),
                                    "audio" to audio.toString(),
                                    "itemIndex" to currentIndex.toString(),
                                ),
                        )
                        handoffVideoLogged = handoffVideoLogged || video
                        handoffAudioLogged = handoffAudioLogged || audio
                    }
                }
            }
        }

        /**
         * Probing the source over the network and constructing decoders can block for seconds, so it
         * leaves the one-at-a-time router dispatcher for IO. Callers stop the previous child first:
         * no collector is attached while this runs, and the monitors only post commands. A child
         * finished just as the router is cancelled is released here instead of being lost with the
         * result withContext discards.
         */
        suspend fun createChildOffRouter(
            positionMs: Long,
            budget: AndroidProbeBudget,
        ): YPlayer? {
            var created: YPlayer? = null
            try {
                withContext(Dispatchers.IO) { created = createChild(positionMs, budget) }
            } catch (cancelled: CancellationException) {
                created?.release()
                throw cancelled
            }
            return created
        }

        suspend fun rebuild(
            positionMs: Long,
            switchingItem: Boolean = false,
        ) {
            val retired = child?.takeIf { !switchingItem && it.hasRetiredExtractor() }
            if (switchingItem) {
                preferEnhancedAfterSeekTimeout = false
            } else if (retired != null) {
                val failed = retired.state.value
                preferEnhancedAfterSeekTimeout =
                    canUseEnhancedAfterSeekTimeout(
                        category = failed.errorCategory,
                        recoverableNetworkFailure = failed.diagnostics.recoverableNetworkFailure,
                        protectedContent = queueItems[currentIndex].drmConfiguration != null,
                    )
            }
            // A manual retry of this same entry must not probe the extractor that just timed out.
            if (preferEnhancedAfterSeekTimeout && !forceSoftwareFallback) {
                allowTunnel = false
                forceEnhancedFallback = true
            }
            val generationBeforeRelease = probes.generation()
            // MediaCodec instances are scarce on vendor builds. Release the failed/old graph
            // before probing and constructing its replacement so Retry cannot contend with it.
            stopChild()
            if (released || pendingSelection.latest() != null || generationBeforeRelease != probes.generation()) return
            // Only a fresh start gets a new deadline. Recovery still shares the active probe budget.
            val ticket = probes.begin()
            val budget = ticket.budget
            // Seeks and pause/play requests can arrive while awaiting the release barrier.
            requestedPlay = pendingPlayIntent.latest()?.requested ?: requestedPlay
            val startMs =
                if (retired != null || preferEnhancedAfterSeekTimeout) {
                    pendingSeeks.take(queueItems[currentIndex].id) ?: positionMs
                } else {
                    positionMs
                }
            if (retired != null) {
                AppLog.info(
                    category = "player.core2",
                    event = "seek_timeout_recovery",
                    message = "YCore retired the timed-out platform extractor before reopening",
                    attributes =
                        mapOf(
                            "itemIndex" to currentIndex.toString(),
                            "positionMs" to startMs.toString(),
                            "enhanced" to forceEnhancedFallback.toString(),
                            "playbackRequested" to requestedPlay.toString(),
                        ),
                )
            }
            pendingPositionMs = startMs
            // The replacement evaluates the current output from scratch, so any route change
            // still held from the graph being replaced has already been accounted for.
            deferredAudioRouteChange.set(false)
            mutableState.updateState {
                if (pendingSelection.latest() != null) return@updateState it
                if (switchingItem) {
                    return@updateState it.preparingQueueItem(
                        currentIndex,
                        queueItems.size,
                        requestedPlay,
                    )
                }
                it.copy(
                    phase = YPlaybackPhase.Preparing,
                    playing = false,
                    playbackRequested = requestedPlay,
                    buffering = requestedPlay,
                    positionMs = startMs.coerceAtLeast(0L),
                    currentIndex = currentIndex,
                    bufferedPositionMs = startMs.coerceAtLeast(0L),
                    subtitleCues = emptyList(),
                    secondarySubtitleCues = emptyList(),
                    error = null,
                    errorCategory = null,
                    diagnostics =
                        it.diagnostics
                            .copy(
                                reason = "Evaluating YCore 2.0 route for queue item $currentIndex",
                            ).invalidateOutputEvidence(YOutputEvidenceResetReason.DecoderReconfigured),
                )
            }
            val next = createChildOffRouter(startMs, budget)
            var transferred = false
            try {
                if (released || !probes.isCurrent(ticket)) return
                currentCoroutineContext().ensureActive()
                budget.ensureActive()
                if (next == null) {
                    publishUnavailable("No executable YCore route for item $currentIndex")
                } else {
                    attachChild(next)
                    transferred = true
                }
            } finally {
                if (!transferred) next?.release()
            }
        }

        /** Runs one command to completion. A failure it throws ends only this command (see [runLoop]). */
        suspend fun handle(command: Command) {
            if (command is Command.FromChild && (!command.belongsTo(child) || pendingSelection.latest() != null)) return
            when (command) {
                Command.Prepare -> {
                    keptRouteFailure = null
                    rebuild(pendingPositionMs)
                }
                is Command.SetPlayback -> applyPlaybackIntent(command)
                is Command.Advance -> advanceAfterEnd(command)
                is Command.SeekPending -> seekToPending(command.ticket)
                is Command.SetSpeed -> updateSpeed(command)
                is Command.SetAudioDelay -> updateAudioDelay(command)
                is Command.SetAudioEffect -> updateAudioEffect(command)
                Command.ApplyChildSettings -> child?.let(::applyChildSettings)
                is Command.AdaptiveTransition -> {
                    pendingAdaptiveTarget = command.target
                    pendingPositionMs = command.globalPositionMs
                    rebuild(pendingPositionMs)
                }
                is Command.SecondarySubtitleOffset -> {
                    secondarySubtitleOffsetMs = command.offsetMs
                    child?.setSecondarySubtitleOffsetMs(command.offsetMs)
                }
                is Command.SelectSecondarySubtitle -> {
                    child?.selectSecondarySubtitleTrack(command.id)
                }
                is Command.SelectTrack -> changeTrack(command)
                is Command.SetVideoOutput -> updateVideoOutput(command)
                is Command.SelectItem -> if (pendingSelection.consume(command)) switchToItem(command)
                Command.QueueUpdated -> adoptUpdatedQueue()
                Command.QueueExtended -> {
                    mutableState.updateState { it.copy(itemCount = queueItems.size) }
                    if (child?.state?.value?.phase == YPlaybackPhase.Ready) {
                        scheduleNextItemPreload(currentIndex)
                    }
                }
                Command.PreparationBoundaryChanged -> {
                    discardNextPreparation()
                    nextPreloadRetryAfterMs = 0L
                    scheduleNextItemPreload(currentIndex)
                }
                is Command.NextItemPreloaded -> acceptPreloadedNextRoute(command)
                Command.AudioRouteChanged -> followAudioRouteChange()
                is Command.FallbackFromTunnel -> fallBackFromTunnel(command)
                is Command.RecoverSameRoute -> recoverSameRoute(command)
                is Command.FallbackToEnhanced -> fallBackToEnhanced(command)
                is Command.FallbackToSoftware -> fallBackToSoftware(command)
                Command.Retry -> retryCurrentItem()
            }
        }

        private suspend fun applyPlaybackIntent(command: Command.SetPlayback) {
            if (!pendingPlayIntent.consume(command)) return
            requestedPlay = command.requested
            val active = child
            if (!requestedPlay) {
                discardNextPreparation()
                active?.pause()
            } else if (active == null || active.state.value.phase == YPlaybackPhase.Failed) {
                keptRouteFailure = null
                rebuild(pendingPositionMs)
            } else {
                active.play()
            }
        }

        private fun canAdvanceNow(): Boolean =
            mayAdvanceEndedItem(
                request.autoNext,
                pauseAtEndOfCurrentItem,
                requestedPlay,
                pendingPlayIntent.latest()?.requested,
            )

        private suspend fun advanceAfterEnd(command: Command.Advance) {
            if (command.seekRevision != seekRevision || command.fromChild.state.value.phase != YPlaybackPhase.Ended) {
                return
            }
            val nextId = synchronized(queueLock) { queueItems.getOrNull(currentIndex + 1)?.id }
            if (!canAdvanceNow() || nextId == null) {
                requestedPlay = false
                return
            }
            switchToItem(Command.SelectItem(nextId))
        }

        private suspend fun seekToPending(ticket: AndroidRouterSeeks.Ticket) {
            // Keep the latest target for rebuild instead of dispatching to a dead worker.
            if (child.hasRetiredExtractor()) return
            val positionMs = pendingSeeks.take(queueItems[currentIndex].id, ticket)
            if (positionMs != null) {
                stopNextPreparationForSeek()
                nextPreloadRetryAfterMs = 0L
                val seekFeedbackGeneration = adaptiveFeedbackGeneration.incrementAndGet()
                adaptiveFeedbackSink?.updatePlaybackFeedback(
                    YAdaptivePlaybackFeedback(
                        bufferedDurationUs = 0L,
                        playing = false,
                        speed = speed,
                        generation = seekFeedbackGeneration,
                    ),
                )
                pendingPositionMs = positionMs
                val target = adaptiveTarget
                val active = child
                if (target != null && (target.periodEndGlobalMs != null || active == null)) {
                    // Static DASH resolves the destination Period before opening its decoder.
                    // Retiring a still-starting decoder must not cancel the new probe.
                    invalidateProbe("superseded")
                    pausedSeekPreviewRequested = !requestedPlay
                    rebuild(positionMs)
                } else {
                    // A managed HLS VOD exposes its entire playlist on the active graph.
                    // Keeping its demuxer also preserves the seek ordering and segment cache.
                    active?.seekTo(positionMs)
                }
            }
        }

        private suspend fun updateSpeed(command: Command.SetSpeed) {
            speed = command.speed
            val active = child
            if (
                active
                    ?.state
                    ?.value
                    ?.diagnostics
                    ?.route == YPlaybackRoute.NativeTunnel &&
                kotlin.math.abs(speed - 1f) > TUNNEL_SPEED_EPSILON
            ) {
                allowTunnel = false
                pendingPositionMs = globalChildPosition()
                rebuild(pendingPositionMs)
            } else {
                active?.setSpeed(speed)
            }
        }

        private suspend fun updateAudioDelay(command: Command.SetAudioDelay) {
            audioDelayMs = command.delayMs
            if (audioDelayMs != 0L &&
                child
                    ?.state
                    ?.value
                    ?.diagnostics
                    ?.route == YPlaybackRoute.NativeTunnel
            ) {
                allowTunnel = false
                pendingPositionMs = globalChildPosition()
                rebuild(pendingPositionMs)
            } else {
                child?.let { active ->
                    if (!active.setAudioDelayMs(audioDelayMs)) reportRejectedSetting(active, "audioDelay")
                }
            }
        }

        private suspend fun updateAudioEffect(command: Command.SetAudioEffect) {
            audioEffect = command.effect
            if (audioEffect != YAudioEffect.Off &&
                child
                    ?.state
                    ?.value
                    ?.diagnostics
                    ?.route == YPlaybackRoute.NativeTunnel
            ) {
                allowTunnel = false
                pendingPositionMs = globalChildPosition()
                rebuild(pendingPositionMs)
            } else {
                child?.let { active ->
                    if (!active.setAudioEffect(audioEffect)) reportRejectedSetting(active, "audioEffect")
                }
            }
        }

        private fun applyChildSettings(active: YPlayer) {
            if (!childSettings.applyTo(active)) reportRejectedSetting(active, "subtitleStyle")
        }

        /**
         * A setting the active child refused. The value stays with the router for the next child;
         * the player screen learns of the refusal from the capability, which now follows the child.
         */
        private fun reportRejectedSetting(
            active: YPlayer,
            setting: String,
        ) {
            AppLog.warning(
                category = "player.core2",
                event = "child_setting_rejected",
                message = "The active YCore route did not accept a playback setting",
                attributes =
                    mapOf(
                        "setting" to setting,
                        "route" to active.state.value.diagnostics.route.name,
                    ),
            )
        }

        private suspend fun changeTrack(command: Command.SelectTrack) {
            val active = child
            val state = active?.state?.value ?: return
            val skipReason = state.trackSelectionSkipReason(command.type, command.id)
            if (skipReason != null) {
                if (loggedTrackSkips.add("$currentIndex:${command.type}:$skipReason")) {
                    AppLog.info(
                        category = "player.core2",
                        event = "track_selection_skipped",
                        message = "Track selection does not require a playback change",
                        attributes = mapOf("type" to command.type.name, "reason" to skipReason),
                    )
                }
                return
            }
            val tracks =
                if (command.type ==
                    YTrackType.Audio
                ) {
                    state.audioTracks
                } else {
                    state.subtitleTracks
                }
            val preference = tracks.firstOrNull { it.id == command.id }?.preferenceIn(tracks)
            val currentItem = queueItems[currentIndex]
            val previousSelection =
                runtimeTrackSelections[currentItem.id]
                    ?: currentItem.initialTrackSelection ?: YInitialTrackSelection()
            runtimeTrackSelections[currentItem.id] =
                if (command.type == YTrackType.Audio) {
                    previousSelection.copy(audio = preference)
                } else {
                    previousSelection.copy(
                        subtitle = preference,
                        subtitlesDisabled =
                            command.id == "off",
                    )
                }
            if (state.diagnostics.route == YPlaybackRoute.NativeTunnel) {
                allowTunnel = false
                pendingPositionMs = globalChildPosition()
                AppLog.info(
                    category = "player.core2",
                    event = "track_selection_route_rebuild",
                    message = "Changing an active Tunnel track requires a new playback graph",
                    attributes = mapOf("type" to command.type.name, "reason" to "tunnel_track_change"),
                )
                rebuild(pendingPositionMs)
                // The new demux resolves the stable preference itself. Platform and
                // FFmpeg stream indexes need not agree, so never forward the old id.
                return
            }
            child?.selectTrack(command.type, command.id)
        }

        private suspend fun updateVideoOutput(command: Command.SetVideoOutput) {
            output = command.output
            val active = child
            val detached = command.detached
            if (active != null) {
                // Even repeated null outputs need a worker acknowledgement: an earlier detach
                // may still be queued in the child while the router already records null.
                if (output == null && detached != null && active is AndroidVideoOutputDetach) {
                    active.detachVideoOutput(detached)
                    childVideoOutput = null
                    return
                }
                if (output != childVideoOutput) {
                    active.setVideoOutput(output)
                    childVideoOutput = output
                }
            } else if (
                output != null &&
                mutableState.value.phase != YPlaybackPhase.Idle &&
                mutableState.value.phase != YPlaybackPhase.Failed
            ) {
                rebuild(pendingPositionMs)
            }
            // A removed child may still own the old Surface while serial retirement completes.
            if (detached != null) {
                releaseBarrier.await()
                detached.complete(Unit)
            }
        }

        private suspend fun switchToItem(command: Command.SelectItem) {
            val selectedIndex = queueItems.indexOfFirst { it.id == command.itemId }
            if (selectedIndex < 0) return
            nextItemPreloadJob?.cancel()
            nextItemPreloadJob = null
            if (preloadedNextRoute?.index != selectedIndex) {
                preloadedNextRoute?.sources?.close()
                preloadedNextRoute = null
            }
            val preparedDecision = preloadedNextRoute?.decision
            if (selectedIndex == currentIndex + 1 &&
                preparedDecision?.nativeDirectExecutable == true &&
                preparedDecision.probe.playbackRequest.video.hdrType == YHdrType.Sdr &&
                preparedDecision.plan.audioPath == YAudioOutputPath.DecodePcm
            ) {
                (child as? AndroidNativeDirectYPlayer)?.prepareVideoHandoff()
            } else {
                videoHandoff.close()
            }
            handoffItemId = command.itemId
            handoffStartedNs = System.nanoTime()
            handoffVideoLogged = false
            handoffAudioLogged = false
            pendingPositionMs = 0L
            currentIndex = selectedIndex
            sameRouteRecoveryAttempts.keys.removeAll { it.itemIndex == currentIndex }
            codecResetCounts.remove(currentIndex)
            allowTunnel = true
            forceEnhancedFallback = false
            forceSoftwareFallback = false
            keptRouteFailure = null
            rebuild(0L, switchingItem = true)
        }

        private fun adoptUpdatedQueue() {
            discardNextPreparation()
            nextPreloadRetryAfterMs = 0L
            sameRouteRecoveryAttempts.clear()
            codecResetCounts.clear()
            mutableState.updateState {
                it.copy(
                    currentIndex = currentIndex,
                    itemCount = queueItems.size,
                )
            }
            if (child?.state?.value?.phase ==
                YPlaybackPhase.Ready
            ) {
                scheduleNextItemPreload(currentIndex)
            }
        }

        private fun acceptPreloadedNextRoute(command: Command.NextItemPreloaded) {
            val item = queueItems.getOrNull(command.route.index)
            if (command.revision != nextPreparationRevision.get() ||
                child !== command.fromChild ||
                item == null ||
                command.route.index != currentIndex + 1 ||
                !command.route.sourceItem.matchesPreparedSource(item)
            ) {
                command.route.sources.close()
                return
            }
            nextItemPreloadJob = null
            preloadedNextRoute?.sources?.close()
            preloadedNextRoute = command.route
            AppLog.info(
                category = "player.core2",
                event = "next_item_preloaded",
                message = "YCore next-item route and expiring media sources prepared",
                attributes = mapOf("itemIndex" to command.route.index.toString()),
            )
        }

        private suspend fun followAudioRouteChange() {
            audioRouteChangeQueued.set(false)
            val phase = mutableState.value.phase
            when {
                phase == YPlaybackPhase.Ended || phase == YPlaybackPhase.Failed -> Unit
                child == null && phase == YPlaybackPhase.Idle -> Unit
                // A route change during startup is nearly always the system
                // settling the output around the AudioTrack this graph is in the
                // middle of creating. Rebuilding then discards a probe, a decoder
                // and an open byte range only to arrive at the same route - and
                // does it while the first frame is still pending. Hold it, and
                // apply it once the graph is actually up.
                phase == YPlaybackPhase.Preparing ->
                    deferredAudioRouteChange.set(true)
                else -> {
                    pendingPositionMs =
                        if (child != null) globalChildPosition() else mutableState.value.positionMs
                    // A route this item already fell back from stays behind it, as tunnelling
                    // does: clearing the fallback here sent every headphone, Bluetooth or HDMI
                    // change back to a route that had failed, through a stall and a second
                    // fallback. The rebuilt graph still takes the new output into account.
                    rebuild(pendingPositionMs)
                }
            }
        }

        private suspend fun fallBackFromTunnel(command: Command.FallbackFromTunnel) {
            if (command.fromChild.state.value.diagnostics.route == YPlaybackRoute.NativeTunnel) {
                allowTunnel = false
                pendingPositionMs = command.positionMs
                if (command.renewProbeBudget) ensureRecoveryProbeBudget()
                rebuild(pendingPositionMs)
            }
        }

        private suspend fun recoverSameRoute(command: Command.RecoverSameRoute) {
            val active = command.fromChild
            val activeState = active.state.value
            if (
                activeState.phase in
                setOf(YPlaybackPhase.Failed, YPlaybackPhase.Ended) &&
                activeState.diagnostics.route == command.route
            ) {
                pendingPositionMs = command.positionMs
                if (command.renewProbeBudget) ensureRecoveryProbeBudget()
                if (!active.hasRetiredExtractor() &&
                    canRetryCore2RouteInPlace(command.route, active is AndroidNativeEnhancedYPlayer)
                ) {
                    // The child owns a serialized codec command queue. Reusing it
                    // guarantees releaseMedia() finishes before the same decoder is
                    // configured again; rebuilding here allowed the replacement
                    // child to race the outgoing MediaCodec release on OEM devices.
                    val localPositionMs =
                        (command.positionMs - (adaptiveTarget?.presentationOffsetMs ?: 0L))
                            .coerceAtLeast(
                                0L,
                            )
                    when (active) {
                        is AndroidNativeEnhancedYPlayer ->
                            active.retryWithProbeBudget(
                                activeProbeBudget,
                                localPositionMs,
                            )
                        is AndroidNativeDirectYPlayer -> active.retryAt(localPositionMs)
                        else -> active.retry()
                    }
                    // Ended/failed children may have cleared their own play intent.
                    // Restore the router's latest user intent after serialized prepare.
                    if (requestedPlay) active.play() else active.pause()
                } else {
                    rebuild(pendingPositionMs)
                }
            }
        }

        private suspend fun fallBackToEnhanced(command: Command.FallbackToEnhanced) {
            val activeRoute = command.fromChild.state.value.diagnostics.route
            if (
                activeRoute !in
                setOf(
                    YPlaybackRoute.NativeEnhanced,
                    YPlaybackRoute.GpuEnhanced,
                    YPlaybackRoute.SoftwareFallback,
                )
            ) {
                allowTunnel = false
                forceEnhancedFallback = true
                forceSoftwareFallback = false
                pendingPositionMs = command.positionMs
                if (command.renewProbeBudget) ensureRecoveryProbeBudget()
                rebuild(pendingPositionMs)
            }
        }

        private suspend fun fallBackToSoftware(command: Command.FallbackToSoftware) {
            if (command.fromChild.state.value.diagnostics.route != YPlaybackRoute.SoftwareFallback) {
                allowTunnel = false
                forceEnhancedFallback = false
                forceSoftwareFallback = true
                pendingPositionMs = command.positionMs
                if (command.renewProbeBudget) ensureRecoveryProbeBudget()
                rebuild(pendingPositionMs)
            }
        }

        private suspend fun retryCurrentItem() {
            // A queued recovery may have begun another budget since retry() interrupted the probe.
            // Reset at command execution too, and do not reuse the failed deep-probe cooldown.
            invalidateProbe("superseded")
            routeEvaluator.resetForRetry()
            sameRouteRecoveryAttempts.keys.removeAll { it.itemIndex == currentIndex }
            codecResetCounts.remove(currentIndex)
            allowTunnel = true
            forceEnhancedFallback = false
            forceSoftwareFallback = false
            pendingFailureKey = null
            keptRouteFailure = null
            pendingPositionMs =
                mutableState.value
                    .takeIf { it.currentIndex == currentIndex }
                    ?.positionMs
                    ?.coerceAtLeast(0L)
                    ?: pendingPositionMs
            val active = child
            val activeState = active?.state?.value
            if (
                active != null &&
                activeState != null &&
                !active.hasRetiredExtractor() &&
                shouldRetryActiveNativeChildInPlace(
                    phase = activeState.phase,
                    route = activeState.diagnostics.route,
                    enhancedChild = active is AndroidNativeEnhancedYPlayer,
                )
            ) {
                // Runtime silent-output recovery is not a route change. Keep the
                // active child and let its worker release, reopen and configure in
                // strict order instead of constructing a competing codec instance.
                if (active is AndroidNativeEnhancedYPlayer) {
                    active.retryWithProbeBudget(probes.begin().budget)
                } else {
                    active.retry()
                }
            } else {
                rebuild(pendingPositionMs)
            }
        }
    }

    /**
     * A failure the router caught, logged here because the state it publishes cannot carry it: a
     * probe out of its shared deadline as a warning, anything else as an error with its stack, since
     * [core2RouterFailureReason] keeps only the type name and that cannot be traced to a line.
     */
    private fun logRouterFailure(
        failure: Throwable,
        command: Command,
        keptRouteFailure: YCoreRouteFailure?,
    ) {
        if (failure is AndroidProbeAbortedException) {
            AppLog.warning(
                category = "player.core2",
                event = "startup_probe_aborted",
                message = "YCore stopped source preparation within its shared deadline",
                attributes =
                    mapOf(
                        "reason" to failure.reason,
                        "generation" to probes.generation().toString(),
                        "keptFailureCategory" to keptRouteFailure?.category?.name.orEmpty(),
                    ),
            )
            return
        }
        val root = failure.diagnosticRootCause()
        AppLog.error(
            category = "player.core2",
            event = "router_command_failed",
            message = "YCore router failed while handling a command",
            throwable = failure,
            attributes =
                mapOf(
                    "command" to command.javaClass.simpleName,
                    "exceptionType" to root.diagnosticTypeName(),
                    "origin" to root.diagnosticOrigin(),
                ) +
                    root.stackTrace.take(8).mapIndexed { index, frame ->
                        // Only source symbols, never exception messages, URLs or local file paths.
                        "frame$index" to
                            "${frame.className.substringAfterLast('.')}.${frame.methodName}:${frame.lineNumber}"
                    },
        )
    }

    private data class RouteRecoveryKey(
        val itemIndex: Int,
        val route: YPlaybackRoute,
        val category: YPlaybackFailureCategory?,
    ) {
        fun sharedNetworkKey(): RouteRecoveryKey =
            if (category == YPlaybackFailureCategory.Network) copy(route = YPlaybackRoute.Unknown) else this
    }
}

private fun YPlayer?.hasRetiredExtractor(): Boolean = this is AndroidNativeDirectYPlayer && retiredAfterSeekTimeout

private inline fun MutableStateFlow<YPlayerState>.updateState(transform: (YPlayerState) -> YPlayerState) {
    update(transform)
}
