package com.yfuse.feature.player

import android.graphics.Rect
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import com.yfuse.core.account.AccountAccessTokenSource
import com.yfuse.core.cast.CastManager
import com.yfuse.core.cast.CastPlaybackStatus
import com.yfuse.core.cast.CastTermination
import com.yfuse.core.cast.CastTrackKind
import com.yfuse.core.cast.castRecoveryDecision
import com.yfuse.core.data.DanmakuPreferences
import com.yfuse.core.data.DanmakuRepository
import com.yfuse.core.data.EmbyRepository
import com.yfuse.core.data.PlaybackAudioPassthrough
import com.yfuse.core.data.PlaybackPreferences
import com.yfuse.core.data.PlaybackTrackRequest
import com.yfuse.core.data.SeriesPlaybackPreference
import com.yfuse.core.data.ServerRegistry
import com.yfuse.core.data.SourcePreheatMode
import com.yfuse.core.data.ThemePreferences
import com.yfuse.core.data.WatchTogetherPreferences
import com.yfuse.core.logging.AppLog
import com.yfuse.core.model.DecoderMode
import com.yfuse.core.model.PlaybackMethod
import com.yfuse.core.model.PlayerEngine
import com.yfuse.core.model.ShortDramaMode
import com.yfuse.core.network.currentPlaybackNetworkClass
import com.yfuse.core.network.playbackNetworkClasses
import com.yfuse.core.network.rememberLocalNetworkPermissionRequest
import com.yfuse.core.playback.PlaybackDeviceCapabilities
import com.yfuse.core.playback.PlaybackDeviceCapabilitiesProvider
import com.yfuse.core.playback.PlaybackDolbyVisionRuntimeCapabilities
import com.yfuse.core.playback.PlaybackFailureKind
import com.yfuse.core.playback.PlaybackFailureMemory
import com.yfuse.core.playback.PlaybackPerformanceMemory
import com.yfuse.core.playback.planPlayback
import com.yfuse.core.sync.WatchStickers
import com.yfuse.core.sync.WatchTogetherClient
import com.yfuse.core2.android.canUseCore2Trial
import com.yfuse.core2.android.toCore2MediaItems
import com.yfuse.core2.api.YPlayer
import com.yfuse.core2.api.YTrackType
import com.yfuse.core2.legacy.YPlayerVideoEngineAdapter
import com.yfuse.core2.legacy.asPlaybackStateFlow
import com.yfuse.core2.legacy.asYPlayer
import com.yfuse.tv.player.TvPlayerChromeBridge
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.koin.core.context.GlobalContext

private const val RESUME_NOTICE_MIN_MS = 30_000L

/** Stable `engine_attached`/`engine_detached` label while [PreparingVideoEngine] fills the slot. */
private const val PREPARING_VIDEO_ENGINE_LABEL = "Preparing"

/**
 * The current item's repeat count after a playback-output generation change: 0 when
 * [previousItemIndex] does not match [currentItemIndex] - a genuine new item, whether the tap's
 * first one or the next one autoplaying into the same engine - or one more than
 * [previousRepeatCount] when it does, meaning the same item reported another generation.
 * outputEvidenceGeneration bumping on a rebuffer recovery, without the item changing, is the
 * chief reason for the latter; only the former is a real startup worth a fresh
 * `playback_startup_stage` (see the `stage` function in ObservePlaybackStartup).
 */
internal fun nextOutputRepeatCount(
    previousItemIndex: Int?,
    currentItemIndex: Int,
    previousRepeatCount: Int,
): Int = if (previousItemIndex == currentItemIndex) previousRepeatCount + 1 else 0

/**
 * The `engine` (and, since it must never carry an obfuscated class name, `implementation`)
 * attribute logged for [engine]'s current binding.
 *
 * PlaybackEngineSlot publishes [attachedKind] - the *target* engine - as soon as a switch
 * starts, well before construction finishes (see PlaybackEngineSlot.start), so [engine] can
 * still be the [PreparingVideoEngine] placeholder when this runs. Checking the concrete
 * instance first, rather than trusting [attachedKind] alone, is what keeps a log line from
 * identifying an engine before a player attaches.
 */
internal fun engineAttachedLabel(
    engine: VideoEngine,
    attachedKind: PlayerEngine,
): String =
    when {
        engine is PreparingVideoEngine -> PREPARING_VIDEO_ENGINE_LABEL
        engine is MissingNativeCapabilityVideoEngine -> UNAVAILABLE_VIDEO_ENGINE_LABEL
        engine is YPlayerVideoEngineAdapter -> YCORE2_NATIVE_ENGINE_LABEL
        else -> attachedKind.name
    }

/**
 * Owns the live player, its temporary presentation engine, and the shared control layer. Switching
 * implementations reads the outgoing player's position first, so the replacement picks up where
 * it left off instead of restarting the entry.
 */
@Suppress("ktlint:standard:function-naming")
@OptIn(UnstableApi::class)
@Composable
internal fun PlayerRoot(
    items: List<PlayerMediaItem>,
    startIndex: Int,
    startPositionMs: Long,
    refreshedResume: Pair<Int, Long>,
    queueRevision: Long,
    initialEngine: PlayerEngine,
    decoderMode: DecoderMode,
    autoNext: Boolean,
    playbackPreferences: PlaybackPreferences,
    inPictureInPicture: Boolean,
    playbackSinkFor: (PlaybackReportingTarget) -> PlaybackEventSink?,
    danmakuPreferences: DanmakuPreferences,
    danmakuRepository: DanmakuRepository,
    skipDependencies: PlayerSkipDependencies,
    /** Ticks on every volume key press; drives the player's own volume slider. */
    volumeKeyPresses: StateFlow<Long>,
    customUserAgent: String,
    videoCacheBytes: Long,
    yCoreBufferTargetUs: Long?,
    watchTogether: WatchTogetherClient,
    accountTokens: AccountAccessTokenSource,
    watchTogetherPreferences: WatchTogetherPreferences,
    playbackGate: WatchGatedPlayback,
    onPlayerAttached: (YPlayer, (List<PlayerMediaItem>) -> Boolean, (List<PlayerMediaItem>, Int) -> Boolean) -> Unit,
    onPlayerDetached: (YPlayer) -> Unit,
    onPlaybackState: (PlaybackState, PlayerMediaItem?) -> Unit,
    onPlaybackProgress: (PlaybackState, PlayerMediaItem?) -> Unit,
    onVideoBounds: (Rect) -> Unit,
    transition: PlayerTransitionState? = null,
    onBack: () -> Unit,
    /** Null where the device has no picture-in-picture; the key is left out then. */
    onEnterPictureInPicture: (() -> Unit)?,
    onRefreshEpisodes: () -> Unit,
    onRemotePlayRequested: () -> Boolean,
    remoteChrome: TvPlayerChromeBridge? = null,
    /** Initial Cast/user autoplay intent; engine handovers use the live snapshot after this. */
    startPlaybackRequested: Boolean = true,
    launchStartedElapsedMs: Long = SystemClock.elapsedRealtime(),
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val engineScope = remember(scope) { scope.playbackEngineScope() }
    val services = rememberPlayerRootServices()
    val personalPlaybackOwner = services.personalPlaybackOwner
    // 自动播放下一集 as it stands now, not as it stood when the player opened: the player's own switch
    // changes it mid-episode. The engine is opened able to advance and held at each end while it is
    // off ([autoNext] only seeds the setting the launch read).
    val autoNextSetting by services.themePreferences.autoNext.collectAsState(autoNext)
    val playbackNetworkFlow = remember { playbackNetworkClasses() }
    val playbackNetworkClass by
        playbackNetworkFlow.collectAsState(initial = currentPlaybackNetworkClass())
    val optimizationMode by playbackPreferences.optimizationMode.collectAsState()
    val audioPassthrough by playbackPreferences.audioPassthrough.collectAsState()
    val allowAudioPassthrough = audioPassthrough == PlaybackAudioPassthrough.Compatible
    val frameRateMatch by playbackPreferences.frameRateMatch.collectAsState()
    val configuredEngineSelection by playbackPreferences.engineSelection.collectAsState()
    val gestureSettings by playbackPreferences.gestureSettings.collectAsState()
    val choices = remember { PlayerViewerChoices(configuredEngineSelection) }

    // Plan from discovered source and output capabilities; native routes verify their own output.
    val capabilityProvider = services.capabilityProvider
    val capabilityRevisionFlow = remember(capabilityProvider) { capabilityProvider?.revisions() }
    val capabilityRevisionState =
        capabilityRevisionFlow?.collectAsState(initial = 0L)
            ?: remember { mutableLongStateOf(0L) }
    val capabilityRevision by capabilityRevisionState
    val deviceCapabilities =
        remember(capabilityProvider, capabilityRevision) {
            runCatching { capabilityProvider?.current() }
                .getOrNull()
                ?: PlaybackDeviceCapabilities.conservative()
        }
    val runtimeEnvironment = rememberPlaybackRuntimeEnvironment()
    val dolbyVisionRuntime =
        remember(context, runtimeEnvironment) {
            runCatching { dolbyVisionRuntimeCapabilities(context, runtimeEnvironment) }
                .getOrElse { PlaybackDolbyVisionRuntimeCapabilities.conservative() }
        }
    val resolvedOptimization = rememberPlaybackOptimization(optimizationMode, runtimeEnvironment)
    val effectiveOptimizationMode = resolvedOptimization.mode
    val failureMemory =
        remember(playbackPreferences) {
            createPlaybackFailureMemory(playbackPreferences)
        }
    val performanceMemory =
        remember(playbackPreferences) {
            createPlaybackPerformanceMemory(playbackPreferences)
        }
    val initialPlaybackPlan =
        remember(
            items,
            startIndex,
            deviceCapabilities,
            capabilityProvider,
            capabilityRevision,
            initialEngine,
            decoderMode,
            allowAudioPassthrough,
            effectiveOptimizationMode,
            choices.sessionEngineSelection,
            dolbyVisionRuntime,
            performanceMemory,
        ) {
            val probe = items.getOrNull(startIndex).playbackMediaProbe()
            planPlayback(
                probe = probe,
                capabilities = deviceCapabilities,
                preferredEngine = initialEngine,
                preferredDecoderMode = decoderMode,
                allowAudioPassthrough = allowAudioPassthrough,
                optimizationMode = effectiveOptimizationMode,
                engineSelection = choices.sessionEngineSelection,
                engineCosts = performanceMemory.engineCosts(probe.capabilitySignature),
                videoSupport =
                    capabilityProvider?.videoSupport(probe.source.videoRequirements)
                        ?: deviceCapabilities.videoSupport(probe.source.videoRequirements),
                dolbyVisionRuntime = dolbyVisionRuntime,
            )
        }
    val build =
        remember {
            PlayerEngineBuild(
                kind = initialPlaybackPlan.primaryEngine,
                decoderMode = initialPlaybackPlan.decoderMode,
                resume =
                    PlaybackHandoverSnapshot(
                        itemIndex = startIndex,
                        positionMs = startPositionMs,
                        playbackRequested = startPlaybackRequested,
                        speed = 1f,
                    ),
            )
        }
    // Removing legacy engines does not prohibit server transcoding through the selected backend.
    val core2NativeOnlyActive = false
    // The first item's resume point, offered once; later items and engine swaps do not re-ask.
    val initialResumeNoticeMs = remember { startPositionMs.takeIf { it >= RESUME_NOTICE_MIN_MS } }
    val sourceSwitchCoordinator = remember { PlaybackSourceSwitchCoordinator() }
    val latestQueueRevision by rememberUpdatedState(queueRevision)
    // 长按中间's rate and the seeks a drag proposes, kept out of this composition.
    // 片尾接管: the controls decide when the credits take the picture into its corner; the surface follows.
    val creditsTakeover = remember { mutableStateOf(false) }
    val audioOutputDelayPreferences = remember(context) { AudioOutputDelayPreferences(context) }
    val sleepTimer = remember { PlayerSleepTimer() }
    val playbackSinkCache =
        remember {
            mutableMapOf<PlaybackReportingTarget, PlaybackEventSink?>()
        }

    val sources = remember { PlayerSourceChoices() }
    val serverFallbackPlans =
        remember(items) {
            items.mapIndexed { index, item -> index to item.serverFallbacks }.toMap()
        }
    val activeItems =
        remember(
            items,
            sources.serverChoices,
            sources.versionChoices,
            sources.importedSubtitles,
            sources.forcedTranscodes,
        ) {
            val sourcedItems =
                items.mapIndexed { index, item -> sources.serverChoices[index] ?: item }
            val versionedItems =
                if (sources.versionChoices.isEmpty()) {
                    sourcedItems
                } else {
                    sourcedItems.map { item ->
                        sources.versionChoices[item.id]?.let(item::withVersion) ?: item
                    }
                }
            versionedItems.map { item ->
                val transcoded =
                    sources.forcedTranscodes[item.id]?.let { forced ->
                        item.withForcedServerTranscode(forced.reason, forced.byViewer)
                    } ?: item
                transcoded.withImportedSubtitles(sources.importedSubtitles)
            }
        }

    fun preflightItem(item: PlayerMediaItem): PlayerMediaItem {
        val probe = item.playbackMediaProbe()
        val videoSupport =
            capabilityProvider?.videoSupport(probe.source.videoRequirements)
                ?: deviceCapabilities.videoSupport(probe.source.videoRequirements)
        val plan =
            planPlayback(
                probe = probe,
                capabilities = deviceCapabilities,
                preferredEngine = build.kind,
                preferredDecoderMode = build.effectiveDecoderMode,
                allowAudioPassthrough = allowAudioPassthrough,
                optimizationMode = effectiveOptimizationMode,
                engineSelection = choices.sessionEngineSelection,
                engineCosts = performanceMemory.engineCosts(probe.capabilitySignature),
                videoSupport = videoSupport,
                dolbyVisionRuntime = dolbyVisionRuntime,
            )
        return if (!core2NativeOnlyActive && plan.requiresServerTranscode) {
            item.withForcedServerTranscode(
                plan.reason ?: "当前设备无法直接呈现片源，已预先选择服务器转码",
            )
        } else {
            item
        }
    }

    val preflightItems =
        remember(
            activeItems,
            capabilityProvider,
            deviceCapabilities,
            capabilityRevision,
            build.kind,
            build.effectiveDecoderMode,
            effectiveOptimizationMode,
            choices.sessionEngineSelection,
            dolbyVisionRuntime,
            core2NativeOnlyActive,
        ) {
            activeItems.map(::preflightItem)
        }

    fun cachedPlaybackSink(item: PlayerMediaItem?): PlaybackEventSink? {
        val target = playbackReportingTarget(item)
        return if (playbackSinkCache.containsKey(target)) {
            playbackSinkCache[target]
        } else {
            playbackSinkFor(target).also { playbackSinkCache[target] = it }
        }
    }

    fun playbackSinkForSession(sessionId: String): PlaybackEventSink? =
        activeItems
            .firstOrNull { item ->
                item.playSessionId == sessionId ||
                    item.versions.any { it.playSessionId == sessionId }
            }?.let(::cachedPlaybackSink)

    fun initialTracks(item: PlayerMediaItem) =
        item
            .initialPlaybackTracks(playbackPreferences, services.trackRequest.peek(item.id))
            .withInitialHandoff(
                item,
                services.handoffBridge?.pendingPreferences?.value,
                services.personalLibrary?.activeProfileId,
            )

    fun initialTrackSelections(items: List<PlayerMediaItem>) =
        items
            .mapNotNull { item ->
                initialTracks(item)?.let { item.id to it }
            }.toMap()
    val engineRequest =
        remember(
            build.kind,
            build.engineGeneration,
            build.effectiveDecoderMode,
            core2NativeOnlyActive,
            choices.sessionEngineSelection,
            allowAudioPassthrough,
            frameRateMatch,
            yCoreBufferTargetUs,
        ) {
            val requestedKind = build.kind
            PlaybackEngineRequest(
                PlaybackEngineInput(preflightItems, build.resume),
                kind = requestedKind,
            ) { input, crashOwner ->
                createVideoEngine(
                    kind = requestedKind,
                    context = context,
                    items = input.items,
                    startIndex = input.handover.itemIndex,
                    startPositionMs = input.handover.positionMs,
                    startPlaybackRequested = input.handover.playbackRequested,
                    startSpeed = input.handover.speed,
                    decoderMode = build.effectiveDecoderMode,
                    optimizationMode = effectiveOptimizationMode,
                    autoNext = true,
                    customUserAgent = customUserAgent,
                    videoCacheBytes = videoCacheBytes,
                    yCoreBufferTargetUs = yCoreBufferTargetUs,
                    allowAudioPassthrough = allowAudioPassthrough,
                    frameRateMatch = frameRateMatch,
                    initialTrackSelections = initialTrackSelections(input.items),
                    deviceCapabilities = deviceCapabilities,
                    capabilitySignature =
                        input.items
                            .getOrNull(input.handover.itemIndex)
                            ?.playbackMediaProbe()
                            ?.capabilitySignature
                            .orEmpty(),
                    crashOwner = crashOwner,
                )
            }
        }
    val engineSlot =
        remember {
            PlaybackEngineSlot(
                initial = engineRequest.input,
                scope = engineScope,
                retirements = AndroidPlaybackEngineRetirements.registry,
                onAbandonedOwner = { AndroidNativeCrashMonitor.disarm(it, successful = false) },
                onReleased = { binding, successful ->
                    binding.crashOwner?.let { owner ->
                        AndroidNativeCrashMonitor.disarm(
                            owner = owner,
                            successful = successful,
                        )
                    }
                },
            )
        }
    LaunchedEffect(engineSlot, engineRequest) { engineSlot.request(engineRequest) }
    DisposableEffect(engineSlot) { onDispose { engineSlot.close() } }
    val engineBinding by engineSlot.binding.collectAsState()
    val engine = engineBinding.engine
    val latestEngine by rememberUpdatedState(engine)
    val player = remember(engine) { engine.asYPlayer() }
    var reportingQueue by remember(engine) { mutableStateOf(engineBinding.input.items) }
    val engineCreatedElapsedMs = remember(engine) { SystemClock.elapsedRealtime() }
    val engineHandoverSnapshot = remember(engine) { engineBinding.input.handover }
    val backendExtensions = remember(engine) { PlayerBackendExtensions(engine) }
    val presentationState = remember(player) { player.asPlaybackStateFlow() }
    val latestQueueAppender =
        rememberUpdatedState<(List<PlayerMediaItem>) -> Boolean> { appended ->
            if (appended.isEmpty()) {
                true
            } else {
                val prepared =
                    appended.map { item ->
                        preflightItem(item)
                    }
                val appendedToPlayer =
                    prepared.canUseCore2Trial(startIndex = 0) &&
                        player.appendItems(
                            prepared.toCore2MediaItems(
                                initialTrackSelections = initialTrackSelections(prepared),
                                customUserAgent = customUserAgent,
                                cacheMaximumBytes = videoCacheBytes,
                            ),
                        )
                (appendedToPlayer || backendExtensions.appendItems(prepared)).also { accepted ->
                    if (accepted) reportingQueue = reportingQueue + prepared
                }
            }
        }

    val latestQueueUpdater =
        rememberUpdatedState<(List<PlayerMediaItem>, Int) -> Boolean> { refreshed, currentIndex ->
            sourceSwitchCoordinator.invalidate()
            val remappedChoices =
                sources.serverChoices
                    .mapNotNull { (oldIndex, chosen) ->
                        val original = items.getOrNull(oldIndex)
                        val nextIndex =
                            refreshed.indexOfFirst {
                                it.id == original?.id &&
                                    it.serverId == original?.serverId
                            }
                        nextIndex.takeIf { it >= 0 }?.let { it to chosen }
                    }.toMap()
            val prepared =
                refreshed.mapIndexed { index, item ->
                    val sourced = remappedChoices[index] ?: item
                    preflightItem(sources.versionChoices[sourced.id]?.let(sourced::withVersion) ?: sourced)
                }
            val accepted =
                prepared.canUseCore2Trial(startIndex = currentIndex) &&
                    player.updateQueue(
                        prepared.toCore2MediaItems(
                            initialTrackSelections = initialTrackSelections(prepared),
                            customUserAgent = customUserAgent,
                            cacheMaximumBytes = videoCacheBytes,
                        ),
                        currentIndex,
                    ) ||
                    backendExtensions.updateQueue(prepared, currentIndex)
            if (accepted) {
                reportingQueue = prepared
                sources.serverChoices = remappedChoices
                build.resume = build.resume.copy(itemIndex = currentIndex)
            }
            accepted
        }
    // Frozen once the tap's own generation reports its first output; later generations (chiefly
    // a rebuffer recovery, which bumps outputEvidenceGeneration) must not overwrite it with the
    // small time-since-the-rebuffer value their own session would otherwise report. See the
    // startup-time override passed into rememberYCoreRuntimeAssessmentState below.
    val tapAnchoredStartupMsState = remember(engine) { mutableStateOf<Long?>(null) }
    val tapAnchoredStartupMs by tapAnchoredStartupMsState
    ObservePlaybackStartup(
        engine = engine,
        preflightItems = preflightItems,
        sourceSwitchCoordinator = sourceSwitchCoordinator,
        tapAnchoredStartupMsState = tapAnchoredStartupMsState,
        engineCreatedElapsedMs = engineCreatedElapsedMs,
        launchStartedElapsedMs = launchStartedElapsedMs,
    )
    val attachedKind = engineBinding.kind ?: build.kind
    val attachedEngineLabel = engineAttachedLabel(engine, attachedKind)
    DisposableEffect(engine, player, attachedKind) {
        AppLog.info(
            category = "player",
            event = "engine_attached",
            message = "Playback engine attached",
            attributes =
                mapOf(
                    "engine" to attachedEngineLabel,
                    // Never engine::class.java.name here: R8 keeps names of Throwable
                    // subclasses only, so a real engine class obfuscates to a short opaque
                    // name (e.g. "yx7") that nobody downstream of the device can retrace.
                    // attachedEngineLabel is already the stable label this codebase uses for
                    // "which engine", so reuse it instead of a second, obfuscated answer to
                    // the same question.
                    "implementation" to attachedEngineLabel,
                ),
        )
        onPlayerAttached(
            player,
            { appended -> latestQueueAppender.value(appended) },
            { refreshed, currentIndex -> latestQueueUpdater.value(refreshed, currentIndex) },
        )
        onDispose {
            onPlayerDetached(player)
            AppLog.info(
                category = "player",
                event = "engine_detached",
                message = "Playback engine detached",
                attributes =
                    mapOf(
                        "engine" to attachedEngineLabel,
                        "implementation" to attachedEngineLabel,
                    ),
            )
        }
    }

    PlaybackRuntimeContent(
        owner = player,
        source = presentationState,
        items = items,
        seekRevision = { player.seekRevision },
    ) { localState, liveLocalState ->
        PlayerEngineReconciliation(
            engine = engine,
            localState = localState,
            player = player,
            backendExtensions = backendExtensions,
            build = build,
            choices = choices,
            core2NativeOnlyActive = core2NativeOnlyActive,
            attachedEngineLabel = attachedEngineLabel,
            capabilityRevisionState = capabilityRevisionState,
            effectiveOptimizationMode = effectiveOptimizationMode,
            activeItems = activeItems,
            preflightItems = preflightItems,
            deviceCapabilities = deviceCapabilities,
            capabilityProvider = capabilityProvider,
            allowAudioPassthrough = allowAudioPassthrough,
            performanceMemory = performanceMemory,
            dolbyVisionRuntime = dolbyVisionRuntime,
        )
        val castManager = services.castManager
        val liveCastState = castManager.state.collectAsState()
        val latestActiveItemsSource = rememberUpdatedState(activeItems)
        val latestActiveItems by latestActiveItemsSource
        val latestPlayerForGestures = rememberUpdatedState(player)
        val gestures =
            remember {
                PlayerGestureCommands {
                    val currentPlayer = latestPlayerForGestures.value
                    val index = currentPlayer.state.value.currentIndex
                    val item = latestActiveItemsSource.value.getOrNull(index)
                    val cast = castManager.state.value
                    PlaybackInteractionContext(
                        engine = currentPlayer,
                        itemIndex = index,
                        itemId = item?.id,
                        serverId = item?.serverId,
                        versionId = item?.versionId,
                        streamUrl = item?.url,
                        engineGeneration = build.engineGeneration,
                        runtimeSessionGeneration = build.runtimeSessionGeneration,
                        castRevision = cast.sessionRevision,
                        castDeviceId = cast.activeDeviceId,
                        castQueueIndex =
                            cast.currentQueueIndex.takeIf {
                                cast.hasActiveSession || cast.status == CastPlaybackStatus.Connecting
                            },
                        casting = cast.hasActiveSession || cast.status == CastPlaybackStatus.Connecting,
                    )
                }
            }
        DisposableEffect(gestures) {
            onDispose { gestures.invalidate() }
        }
        val castStateSource = remember(liveCastState) { derivedStateOf { liveCastState.value.copy(positionMs = 0L) } }
        val castState by castStateSource
        // Freeze the media owner once this receiver session has caught up with the local queue.
        // Later line/engine changes must not accept that session's old disconnect response.
        var castHandoffContext by remember(castState.sessionRevision, castState.currentQueueIndex) {
            mutableStateOf<Any?>(null)
        }
        SideEffect {
            if (
                castHandoffContext == null &&
                (castState.hasActiveSession || castState.status == CastPlaybackStatus.Connecting) &&
                localState.currentIndex == castState.currentQueueIndex
            ) {
                castHandoffContext = gestures.localMediaKey
            }
        }
        // The controls' proposed seeks, merged latest-wins before a receiver or the room sees them.
        LaunchedEffect(gestures, castManager, playbackGate) {
            gestures.deliverSeeks { positionMs ->
                if (castManager.state.value.hasActiveSession) {
                    castManager.seekTo(positionMs)
                } else {
                    playbackGate.seekTo(positionMs)
                }
            }
        }
        val requestCastDiscovery =
            rememberLocalNetworkPermissionRequest(
                onGranted = { scope.launch { castManager.discover() } },
                // Let CastManager publish its user-facing permission error after a denial instead of
                // leaving the cast sheet in an ambiguous idle state.
                onDenied = { scope.launch { castManager.discover() } },
            )
        var completedCastHandoffRevision by remember { mutableStateOf<Long?>(null) }
        val pendingUnexpectedHandoff =
            castState.termination == CastTermination.Unexpected &&
                completedCastHandoffRevision != castState.sessionRevision
        val castAuthoritative = castState.hasActiveSession || pendingUnexpectedHandoff
        val localCastItem = activeItems.getOrNull(localState.currentIndex)
        val networkRecovery =
            remember(localCastItem?.serverId, localCastItem?.id, localCastItem?.versionId) {
                PlaybackNetworkRecoveryState()
            }
        val longBufferRecoveryAttempts =
            remember(localCastItem?.serverId, localCastItem?.id, localCastItem?.versionId) {
                mutableIntStateOf(0)
            }
        val castPlayMethod =
            if (localCastItem?.transcodeUrl?.isNotBlank() == true) {
                PlaybackMethod.Transcode.label
            } else {
                localCastItem?.playMethod?.label ?: PlaybackMethod.DirectPlay.label
            }
        val deviceCapabilityLabel =
            remember(deviceCapabilities) { deviceCapabilities.diagnosticLabel() }
        val activeProbeResult =
            rememberDeepPlaybackProbe(
                item = localCastItem,
                transcoding = localState.transcoding,
                customUserAgent = customUserAgent,
                // The engine's own opening requests come first; the probe reads the same source
                // and used to race them for the server's bandwidth on the first seconds.
                playbackSettled = backgroundPlaybackProbeAllowed(localState),
                engine = engine,
            )
        val activeProbe = activeProbeResult.probe
        BindPlaybackNetworkRecovery(
            networkRecovery,
            playbackNetworkClass,
            engine,
            player,
            liveLocalState,
            castAuthoritative,
            attachedEngineLabel,
            activeProbe,
        )
        val activePlan =
            remember(
                activeProbe,
                deviceCapabilities,
                capabilityProvider,
                capabilityRevision,
                build.kind,
                build.effectiveDecoderMode,
                allowAudioPassthrough,
                effectiveOptimizationMode,
                choices.sessionEngineSelection,
                dolbyVisionRuntime,
                failureMemory,
                performanceMemory,
            ) {
                planPlayback(
                    probe = activeProbe,
                    capabilities = deviceCapabilities,
                    preferredEngine = build.kind,
                    preferredDecoderMode = build.effectiveDecoderMode,
                    allowAudioPassthrough = allowAudioPassthrough,
                    optimizationMode = effectiveOptimizationMode,
                    engineSelection = choices.sessionEngineSelection,
                    excludedEngines = failureMemory.excludedEngines(activeProbe.capabilitySignature),
                    engineCosts = performanceMemory.engineCosts(activeProbe.capabilitySignature),
                    videoSupport =
                        capabilityProvider?.videoSupport(activeProbe.source.videoRequirements)
                            ?: deviceCapabilities.videoSupport(activeProbe.source.videoRequirements),
                    dolbyVisionRuntime = dolbyVisionRuntime,
                )
            }
        RecordPlaybackSourceRoute(
            localCastItem,
            localState,
            activeProbe,
            activePlan,
            build.kind,
            build.effectiveDecoderMode,
            castAuthoritative,
            attachedEngineLabel,
            dolbyVisionRuntime,
            allowAudioPassthrough,
        )
        val runtimeAssessmentState =
            rememberYCoreRuntimeAssessmentState(
                player = player,
                engineKind = build.kind,
                probe = activeProbe,
                plan = activePlan,
                failureMemory = failureMemory,
                performanceMemory = performanceMemory,
                runtimeEnvironment = runtimeEnvironment,
                castAuthoritative = castAuthoritative,
                state = localState,
                stateSource = liveLocalState,
                networkRecoveryAttempts = networkRecovery.attempts,
                networkRecoverySuccesses = networkRecovery.successes,
                sessionRevision = build.runtimeSessionGeneration,
                tapAnchoredStartupMs = tapAnchoredStartupMs,
            )
        val runtimeAssessmentSource =
            remember(runtimeAssessmentState) {
                derivedStateOf {
                    val current = runtimeAssessmentState.value
                    current.copy(
                        health =
                            current.health.copy(
                                observedPlaybackMs = 0L,
                                droppedFrames = current.health.droppedFrames / 10 * 10,
                                droppedFramesPerMinute = 0f,
                            ),
                        power = current.power.copy(measuredMilliwatts = null),
                        reportHealth = false,
                    )
                }
            }
        val runtimeAssessment by runtimeAssessmentSource
        PlayerProbeReconciliation(
            activeProbe = activeProbe,
            activeProbeResult = activeProbeResult,
            activePlan = activePlan,
            localState = localState,
            localCastItem = localCastItem,
            castAuthoritative = castAuthoritative,
            core2NativeOnlyActive = core2NativeOnlyActive,
            player = player,
            backendExtensions = backendExtensions,
            build = build,
            choices = choices,
        )
        val metadataSource =
            rememberUpdatedState<(PlaybackState) -> PlaybackState> { base ->
                val assessment = runtimeAssessmentState.value
                base.copy(
                    diagnostics =
                        base.diagnostics.copy(
                            deviceOutputCapabilities = deviceCapabilityLabel,
                            plannedRenderPath = activePlan.renderPath.name,
                            planningReason = activePlan.reason ?: resolvedOptimization.reason,
                            playbackHealth =
                                assessment.runtimeFault?.reason
                                    ?: assessment.health.diagnosticLabel,
                            powerProfile = assessment.power.diagnosticLabel,
                            resourcePressure = runtimeEnvironment.diagnosticLabel,
                            mediaProbe = activeProbeResult.diagnosticLabel,
                            performanceBaseline =
                                performanceMemory.diagnosticLabel(activeProbe.capabilitySignature),
                            startupTimeMs = assessment.health.startupTimeMs ?: 0L,
                            networkRecoveryAttempts = networkRecovery.attempts,
                            networkRecoverySuccesses = networkRecovery.successes,
                        ),
                )
            }
        val livePlayback =
            remember(liveLocalState, liveCastState, castAuthoritative, castPlayMethod) {
                derivedStateOf {
                    val local = liveLocalState.value
                    val base =
                        if (castAuthoritative) {
                            local.withRemoteCast(
                                liveCastState.value,
                                castPlayMethod,
                            )
                        } else {
                            local
                        }
                    metadataSource.value(base)
                }
            }
        val runtimeState = remember(livePlayback) { derivedStateOf { livePlayback.value.runtimeProjection() } }
        val state by runtimeState
        val hdrPresentation =
            state.diagnostics.dolbyVisionOutput ||
                state.diagnostics.dynamicRange.contains("hdr", ignoreCase = true) ||
                state.diagnostics.dynamicRange.contains("dolby", ignoreCase = true)
        val presentationSubtitleControls =
            choices.subtitleControls.copy(
                brightness =
                    if (hdrPresentation && choices.subtitleControls.brightness >= 0.95f) {
                        HDR_DEFAULT_SUBTITLE_BRIGHTNESS
                    } else {
                        choices.subtitleControls.brightness
                    },
            )
        val oledPauseProtection = remember { mutableStateOf(false) }
        var oledPauseProtectionActive by oledPauseProtection
        // Taking the screensaver away brings the controls back with it; see OledPauseProtectionOverlay.
        var controlsWakeRequests by remember { mutableIntStateOf(0) }
        LaunchedEffect(
            state.currentIndex,
            state.playing,
            state.buffering,
            state.ended,
            state.error,
            // Woken without playing: the pause goes on, and so does the wait for the screensaver.
            controlsWakeRequests,
        ) {
            oledPauseProtectionActive = false
            if (!state.playing && !state.buffering && !state.ended && state.error == null) {
                delay(OLED_PAUSE_PROTECTION_DELAY_MS)
                oledPauseProtectionActive = true
            }
        }
        val latestPlayerForSleep by rememberUpdatedState(player)
        val latestCastStateForSleep by rememberUpdatedState(castState)

        fun pauseForSleepTimer(message: String) {
            latestPlayerForSleep.pause()
            val pauseCast = latestCastStateForSleep.hasActiveSession
            sleepTimer.finish()
            if (pauseCast) scope.launch { castManager.pause() }
            PlayerNotices.show(message)
        }

        // The item whose next-up card was dismissed. The card only hid itself before; the engine
        // still advanced ten seconds later, which is the opposite of what 取消 promised.
        var nextUpDismissedItemId by remember { mutableStateOf<String?>(null) }
        val currentQueueItemId = activeItems.getOrNull(state.currentIndex)?.id
        LaunchedEffect(
            backendExtensions,
            sleepTimer.option,
            nextUpDismissedItemId,
            currentQueueItemId,
            autoNextSetting,
        ) {
            backendExtensions.setPauseAtEndOfCurrentItem(
                !autoNextSetting ||
                    sleepTimer.option == SleepTimerOption.EndOfEpisode ||
                    (nextUpDismissedItemId != null && nextUpDismissedItemId == currentQueueItemId),
            )
        }
        PlayerSleepTimerEffects(
            sleepTimer = sleepTimer,
            playing = state.playing,
            localState = localState,
            liveLocalState = liveLocalState,
            castState = castStateSource,
            pauseForSleepTimer = ::pauseForSleepTimer,
        )

        LaunchedEffect(castState.sessionRevision, castState.termination) {
            val decision =
                castRecoveryDecision(
                    state = liveCastState.value,
                    fallbackPositionMs = liveLocalState.value.positionMs,
                ) ?: return@LaunchedEffect
            if (completedCastHandoffRevision == castState.sessionRevision) return@LaunchedEffect
            completedCastHandoffRevision = castState.sessionRevision
            if (castHandoffContext != gestures.localMediaKey) return@LaunchedEffect
            if (!playbackGate.restoreLocalPlayback(decision.positionMs, decision.resumePlayback)) return@LaunchedEffect
            PlayerNotices.show("${decision.reason ?: "投屏连接已断开"}，已回到本机 ${decision.positionMs / 1000} 秒", longer = true)
        }
        val watchStateSource = watchTogether.state.collectAsState()
        val watchState by watchStateSource
        val watchAvailable by accountTokens.sessionAvailable.collectAsState()
        val watchEndpoint by watchTogetherPreferences.endpoint.collectAsState()
        val watchChatPreview by watchTogetherPreferences.chatPreviewEnabled.collectAsState()
        val watchChatDanmaku = watchTogetherPreferences.chatDanmakuEnabled.collectAsState()
        val currentItem = activeItems.getOrNull(state.currentIndex)
        val bookmarkBinding =
            rememberPlaybackBookmarkBinding(playbackPreferences, currentItem) { livePlayback.value.positionMs }
        PlayerDolbyDiagnostics(
            currentItem = currentItem,
            stateSource = runtimeState,
            build = build,
            runtimeAssessmentSource = runtimeAssessmentSource,
            runtimeAssessmentState = runtimeAssessmentState,
            runtimeEnvironment = runtimeEnvironment,
            attachedEngineLabel = attachedEngineLabel,
        )
        // One toast for the 弹幕 key, the newest replacing the last: off and on again in quick taps
        // otherwise queued a stale 「弹幕已关闭」 behind the answer.
        val danmakuToast = remember { DanmakuKeyToastSlot() }
        val danmaku =
            rememberPlayerDanmakuController(
                currentItem = currentItem,
                positionMs = { livePlayback.value.positionMs },
                preferences = danmakuPreferences,
                repository = danmakuRepository,
                onNotice = { message -> danmakuToast.show(context, message) },
            )
        PlayerSeriesRestoreEffects(
            currentItem = currentItem,
            stateSource = runtimeState,
            choices = choices,
            playbackPreferences = playbackPreferences,
            audioOutputDelayPreferences = audioOutputDelayPreferences,
            initialTracks = ::initialTracks,
        )

        fun rememberSeriesPlayback(transform: (SeriesPlaybackPreference) -> SeriesPlaybackPreference) {
            playbackPreferences.updateSeriesPlayback(
                serverId = currentItem?.serverId,
                seriesId = currentItem?.seriesId,
                itemId = currentItem?.id,
                transform = transform,
            )
        }

        // 短剧模式 is kept with the series' other playback choices, or for videos queued from their
        // folder with the folder's; a phone turns to it at once.
        val entryOrientationHost = rememberEntryOrientationHost()
        val shortDramaKey = currentItem?.shortDramaKey()
        var shortDramaMode by remember(currentItem?.serverId, shortDramaKey) {
            mutableStateOf(
                ShortDramaMode.fromStorage(
                    playbackPreferences.rememberedSeriesPlayback(currentItem?.serverId, shortDramaKey)?.shortDrama,
                ),
            )
        }

        fun applySubtitlePair(
            primary: EngineTrack,
            secondary: EngineTrack,
        ) {
            if (!backendExtensions.supportsSecondarySubtitleTrack) return
            val oldPrimary = state.subtitleTracks.firstOrNull { it.selected }
            val oldSecondary = choices.secondarySubtitleTrackId
            backendExtensions.selectSecondarySubtitleTrack(EngineTrack.OFF)
            player.selectTrack(YTrackType.Subtitle, primary.id)
            if (!backendExtensions.selectSecondarySubtitleTrack(secondary.id)) {
                player.selectTrack(YTrackType.Subtitle, oldPrimary?.id ?: EngineTrack.OFF)
                oldSecondary?.let(backendExtensions::selectSecondarySubtitleTrack)
                PlayerNotices.show("当前内核无法应用此双字幕方案")
                return
            }
            choices.handoverItemId = currentItem?.id
            choices.subtitleRestore = state.subtitleTracks.restorePreferenceFor(primary)
            choices.secondarySubtitleRestore = state.subtitleTracks.restorePreferenceFor(secondary)
            choices.secondarySubtitleTrackId = secondary.id
            choices.restoreSubtitlesOff = false
            rememberSeriesPlayback {
                it.copy(
                    primarySubtitlesOff = false,
                    primarySubtitle = primary.toRememberedPlaybackTrack(),
                    secondarySubtitle = secondary.toRememberedPlaybackTrack(),
                )
            }
        }

        ObservePlaybackProcessMemory(livePlayback)
        val currentTrickplay =
            rememberCurrentTrickplay(
                currentItem = currentItem.takeUnless { castAuthoritative },
                playback = livePlayback,
                engineKey = engine,
                durationMs = state.durationMs,
            )
        // Selection is its own state, separate from position/buffering updates. Keying this on
        // the identifiers guarantees that a version-only change is handed back to the detail
        // page even when the replacement engine starts with a PlaybackState equal to the old one.
        LaunchedEffect(
            currentItem?.serverId,
            currentItem?.id,
            currentItem?.seriesId,
            currentItem?.versionId,
        ) {
            PlaybackSelection.update(currentItem)
        }
        // id to name, for the readout's leading segment. Read from the registry rather than
        // carried on the queue: the name is a property of the server, not of the file.
        val serverNames = remember(services) { services.serverNames() }
        val sourceOptions =
            remember(items, serverFallbackPlans, state.currentIndex, serverNames) {
                buildList {
                    items.getOrNull(state.currentIndex)?.let(::add)
                    addAll(serverFallbackPlans[state.currentIndex].orEmpty())
                }.distinctBy { it.serverId }
                    .mapNotNull { item ->
                        val id = item.serverId ?: return@mapNotNull null
                        id to (serverNames[id] ?: "服务器")
                    }
            }
        val skipSegmentPreferences = skipDependencies.preferences
        val skipSources =
            rememberPlayerSkipSources(
                currentItem,
                items.getOrNull(state.currentIndex + 1),
                state.durationMs,
                skipDependencies,
                services.serverRegistry,
                services.remoteSubtitleRepository,
            )
        val skip =
            rememberPlayerSkipController(
                currentItem = skipSources.current,
                playback = livePlayback,
                preferences = skipSegmentPreferences,
                playbackGate = playbackGate,
                watchGuest = watchState.connected && !watchState.canControl,
                online = skipSources.online,
            )
        // 起播预热 governs the next episode too; a skipped intro moves where it will start.
        val sourcePreheat by playbackPreferences.sourcePreheat.collectAsState()
        val skipTimesBySeries by skipSegmentPreferences.bySeries.collectAsState()
        val skipMode by skipSegmentPreferences.skipMode.collectAsState()
        val nextItem = skipSources.next
        val nextIntroEndMs =
            remember(nextItem, skipMode, skipTimesBySeries) {
                nextItemIntroEndMs(nextItem, skipMode, skipTimesBySeries, skipSegmentPreferences)
            }
        LaunchedEffect(
            player,
            currentItem?.id,
            skip.nextItemBoundaryMs,
            autoNextSetting,
            watchState.connected,
            watchState.canControl,
            sourcePreheat,
            nextIntroEndMs,
        ) {
            currentItem?.id?.let { id ->
                player.setNextItemPreparation(
                    itemId = id,
                    transitionPositionMs = skip.nextItemBoundaryMs,
                    enabled =
                        autoNextSetting &&
                            !(watchState.connected && !watchState.canControl) &&
                            sourcePreheat != SourcePreheatMode.Off,
                    allowMeteredNetwork = sourcePreheat == SourcePreheatMode.WifiAndMobile,
                    nextIntroEndMs = nextIntroEndMs,
                )
            }
        }
        PlayerRequestedTrackEffects(
            player = player,
            backendExtensions = backendExtensions,
            currentItem = currentItem,
            stateSource = runtimeState,
            choices = choices,
            trackRequest = services.trackRequest,
            handoffBridge = services.handoffBridge,
            personalLibrary = services.personalLibrary,
        )

        PlayerWatchSyncEffects(
            items = items,
            player = player,
            playbackState = livePlayback,
            watchState = watchState,
            castAuthoritative = castAuthoritative,
            watchTogether = watchTogether,
            playbackGate = playbackGate,
            onRemotePlayRequested = onRemotePlayRequested,
            onPlaybackRequestChanged = sourceSwitchCoordinator::invalidate,
        )
        val latestState by livePlayback

        fun sourceSwitchContext(): PlaybackSourceSwitchContext {
            val index = latestState.currentIndex
            val item = latestActiveItems.getOrNull(index)
            return PlaybackSourceSwitchContext(
                queueRevision = latestQueueRevision,
                engineGeneration = build.engineGeneration,
                runtimeSessionGeneration = build.runtimeSessionGeneration,
                itemIndex = index,
                itemId = item?.id,
                serverId = item?.serverId,
                playSessionId = item?.playSessionId,
                engineIdentity = latestEngine,
            )
        }

        fun capturePlaybackHandover() {
            val snapshot = latestState
            build.resume =
                choices.handover(
                    state = snapshot,
                    positionMs = player.currentPositionMs(),
                    playbackRequested = player.playbackRequested,
                )
            val itemId = latestActiveItems.getOrNull(snapshot.currentIndex)?.id ?: return
            val sameItem = choices.handoverItemId == itemId
            choices.handoverItemId = itemId
            if (snapshot.audioTracks.isNotEmpty()) {
                choices.audioRestore =
                    snapshot.audioTracks
                        .firstOrNull { it.selected }
                        ?.let(snapshot.audioTracks::restorePreferenceFor)
            } else if (!sameItem) {
                choices.audioRestore = null
            }
            // What 没听清 is showing is the moment's: the handover carries the choice it set aside, and
            // the new session restores that one with nothing standing in its way.
            val peek = choices.subtitlePeek
            choices.subtitlePeek = null
            if (snapshot.subtitleTracks.isNotEmpty()) {
                val selectedSubtitle = viewerSubtitleChoice(snapshot.subtitleTracks, peek)
                choices.subtitleRestore = selectedSubtitle?.let(snapshot.subtitleTracks::restorePreferenceFor)
                choices.restoreSubtitlesOff = selectedSubtitle == null
            } else if (!sameItem) {
                choices.subtitleRestore = null
                choices.restoreSubtitlesOff = false
            }
            build.resume.secondarySubtitle?.let { choices.secondarySubtitleRestore = it }
            backendExtensions.prepareForHandover()
        }
        // YCore cannot rewrite an open source in place. A server transcode asked for by hand or by the
        // plan restarts the session at the same position with the entry transcoded, the handover an
        // engine switch already performs.
        backendExtensions.transcodeRebuild = transcode@{ reason, viewerRequested ->
            val snapshot = latestState
            val item = latestActiveItems.getOrNull(snapshot.currentIndex) ?: return@transcode false
            if (item.startsWithServerTranscode() ||
                !item.allowsServerTranscodeFallback(viewerRequested)
            ) {
                return@transcode false
            }
            val shownReason =
                reason.orEmpty().ifBlank {
                    if (viewerRequested) VIEWER_TRANSCODE_REASON else "播放失败，已切换服务器转码"
                }
            if (!item
                    .withForcedServerTranscode(
                        shownReason,
                        viewerRequested,
                    ).startsWithServerTranscode()
            ) {
                return@transcode false
            }
            capturePlaybackHandover()
            player.pause()
            sources.forcedTranscodes =
                sources.forcedTranscodes + (item.id to ForcedTranscode(shownReason, viewerRequested))
            build.engineGeneration++
            true
        }
        val (remoteSubtitles, remoteSubtitleActions) =
            rememberPlayerSubtitleLibrary(
                item = currentItem,
                server = currentItem?.serverId?.let(services.serverRegistry::serverById),
                casting = castState.hasActiveSession,
                repository = services.remoteSubtitleRepository,
                onImportsChanged = { owner, subtitles ->
                    if (currentItem?.subtitleItemKey() == owner) {
                        val existing = sources.importedSubtitles[owner].orEmpty()
                        if (existing != subtitles) {
                            capturePlaybackHandover()
                            player.pause()
                            sources.importedSubtitles = sources.importedSubtitles + (owner to subtitles)
                            build.engineGeneration++
                        }
                        true
                    } else {
                        false
                    }
                },
            )
        PlayerAccountBindings(
            item = currentItem,
            player = player,
            playback = presentationState,
            casting = castState.hasActiveSession,
            handoffAllowed = !watchState.connected,
            personal = services.personalLibrary,
            ownerToken = personalPlaybackOwner,
            subtitleOffsetMs = choices.subtitleControls.offsetMs,
            secondarySubtitleOffsetMs = choices.subtitleControls.secondaryOffsetMs,
            audioOffsetMs = choices.audioControls.delayMs,
        )
        // A refreshed queue is one deliberate handover. It must not turn a user pause into autoplay.
        LaunchedEffect(queueRevision) {
            if (queueRevision <= 0L) return@LaunchedEffect
            sourceSwitchCoordinator.invalidate()
            capturePlaybackHandover()
            sources.serverChoices = emptyMap()
            build.resume =
                build.resume.copy(
                    itemIndex = refreshedResume.first,
                    positionMs = refreshedResume.second,
                )
            build.engineGeneration++
        }
        BindPlaybackReporting(
            engine,
            castManager,
            playbackReportingQueue(reportingQueue, activeItems),
            ::cachedPlaybackSink,
            liveLocalState,
            liveCastState,
            rememberUpdatedState(completedCastHandoffRevision),
            livePlayback,
            playbackGate,
            onPlaybackState,
            onPlaybackProgress,
        )

        val switching =
            rememberPlayerSourceSwitching(
                stateSource = runtimeState,
                livePlayback = livePlayback,
                latestActiveItemsSource = latestActiveItemsSource,
                currentItem = currentItem,
                items = items,
                serverFallbackPlans = serverFallbackPlans,
                build = build,
                choices = choices,
                sources = sources,
                core2NativeOnlyActive = core2NativeOnlyActive,
                player = player,
                backendExtensions = backendExtensions,
                playbackSink = cachedPlaybackSink(currentItem),
                sourceSwitchCoordinator = sourceSwitchCoordinator,
                sourceSwitchContext = ::sourceSwitchContext,
                capturePlaybackHandover = ::capturePlaybackHandover,
                scope = scope,
                attachedEngineLabel = attachedEngineLabel,
                activeProbe = activeProbe,
                deviceCapabilities = deviceCapabilities,
                capabilityProvider = capabilityProvider,
                allowAudioPassthrough = allowAudioPassthrough,
                effectiveOptimizationMode = effectiveOptimizationMode,
                dolbyVisionRuntime = dolbyVisionRuntime,
                failureMemory = failureMemory,
                performanceMemory = performanceMemory,
            )

        PlayerRuntimeFaultRecovery(
            stateSource = runtimeState,
            livePlayback = livePlayback,
            runtimeAssessmentSource = runtimeAssessmentSource,
            engine = engine,
            player = player,
            backendExtensions = backendExtensions,
            build = build,
            choices = choices,
            core2NativeOnlyActive = core2NativeOnlyActive,
            castAuthoritative = castAuthoritative,
            activeProbe = activeProbe,
            activePlan = activePlan,
            networkRecovery = networkRecovery,
            longBufferRecoveryAttemptsState = longBufferRecoveryAttempts,
            enginesTriedState = switching.enginesTried,
            switchEngine = switching.switchEngine,
            attachedEngineLabel = attachedEngineLabel,
        )

        PlayerTrackEffects(
            player = player,
            backendExtensions = backendExtensions,
            engineKind = build.kind,
            state = state,
            currentItemId = currentItem?.id,
            handoverItemId = choices.handoverItemId,
            requestedSpeed = { gestures.boost ?: choices.requestedPlaybackSpeed },
            canApplySpeed = {
                !playbackGate.locked &&
                    castManager.state.value.let { !it.hasActiveSession && it.status != CastPlaybackStatus.Connecting }
            },
            audioRestore = choices.audioRestore,
            subtitleRestore = choices.subtitleRestore,
            secondarySubtitleRestore = choices.secondarySubtitleRestore,
            restoreSubtitlesOff = choices.restoreSubtitlesOff,
            subtitleControls = presentationSubtitleControls,
            audioControls = choices.audioControls,
            handoverSnapshot = build.resume,
            scaleMode = choices.scaleMode,
            onUnsupportedScaleMode = { choices.scaleMode = VideoScaleMode.Fit },
            pendingSubtitleLanguage = choices.pendingSubtitleLanguage,
            onSecondarySubtitleTrackChanged = { choices.secondarySubtitleTrackId = it },
            onPendingSubtitleLanguageApplied = { choices.pendingSubtitleLanguage = null },
            onUnsupportedSetting = { setting ->
                setting.reset(choices)
                PlayerNotices.show("当前 YCore 管线不支持「${setting.label}」，已恢复此设置")
            },
            subtitlePeekActive = choices.subtitlePeek != null,
        )

        PlayerHandoverValidation(
            engine = engine,
            stateSource = runtimeState,
            player = player,
            engineHandoverSnapshot = engineHandoverSnapshot,
            attachedEngineLabel = attachedEngineLabel,
        )

        PlaybackFailureRecovery(
            engine = engine,
            stateSource = runtimeState,
            currentItem = currentItem,
            serverFallbackPlans = serverFallbackPlans,
            build = build,
            choices = choices,
            sources = sources,
            switching = switching,
            core2NativeOnlyActive = core2NativeOnlyActive,
            player = player,
            capturePlaybackHandover = ::capturePlaybackHandover,
            activeProbe = activeProbe,
            deviceCapabilities = deviceCapabilities,
            capabilityProvider = capabilityProvider,
            allowAudioPassthrough = allowAudioPassthrough,
            effectiveOptimizationMode = effectiveOptimizationMode,
            dolbyVisionRuntime = dolbyVisionRuntime,
            failureMemory = failureMemory,
            performanceMemory = performanceMemory,
        )
        // Held as State and read where the level is drawn. Destructured to a Float here, every
        // pointer sample of a volume/brightness drag invalidated this whole runtime scope.
        val (volumeLevel, setVolume) = rememberSystemVolume()
        val (brightnessLevel, setBrightness) = rememberWindowBrightness(followSystem = inPictureInPicture)

        suspend fun loadCastItem(
            deviceId: String,
            index: Int,
            positionMs: Long,
        ): Boolean {
            gestures.invalidate()
            val loaded = loadPlaybackCastItem(castManager, latestActiveItems, deviceId, index, positionMs)
            if (!loaded) return false
            if (localState.currentIndex != index) {
                sourceSwitchCoordinator.invalidate()
                player.selectItem(index)
            }
            player.pause()
            sleepTimer.follow(index, castManager.state.value.sessionRevision)
            return true
        }
        BindCastQueue(castState, player, activeItems, localState.currentIndex)

        // 点弹幕, 旋转锁, 一起看贴纸轮盘 and 按住拖送: what the chrome is handed, and the layers they draw in.
        val danmakuPicker = remember { DanmakuPicker() }
        val quickPickHost = remember { PlayerQuickPickHost() }
        val quickCast =
            rememberPlayerQuickCast(
                castManager = castManager,
                castState = castState,
                handoffAllowed = !watchState.connected,
                requestDiscovery = requestCastDiscovery,
                castTo = { deviceId -> loadCastItem(deviceId, state.currentIndex, livePlayback.value.positionMs) },
            )
        val stickerPick =
            remember(watchState.chatMessages, watchState.connected, watchState.reconnecting) {
                StickerQuickPick(
                    stickers = quickStickers(watchState.chatMessages),
                    canSend = watchState.connected && !watchState.reconnecting,
                    onSend = { sticker -> watchTogether.sendChat(WatchStickers.token(sticker)) },
                )
            }
        val rotationLock = rememberPlayerRotationLock()
        val chromeExtras =
            PlayerChromeExtras(
                onPictureTap = danmakuPicker::claim,
                rotationLock = rotationLock,
                quickPick = quickPickHost,
                stickers = stickerPick.takeIf { watchState.connected },
                cast = quickCast.pick,
            )

        var autoAdvancedCastRevision by remember { mutableStateOf<Long?>(null) }
        LaunchedEffect(
            castState.status,
            castState.sessionRevision,
            localState.currentIndex,
            autoNextSetting,
            sleepTimer.option,
            sleepTimer.endIndex,
            sleepTimer.endSessionRevision,
        ) {
            if (
                sleepTimer.option == SleepTimerOption.EndOfEpisode &&
                shouldCompleteCastEndOfEpisodeTimer(
                    armedIndex = sleepTimer.endIndex,
                    armedSessionRevision = sleepTimer.endSessionRevision,
                    currentIndex = localState.currentIndex,
                    currentSessionRevision = castState.sessionRevision,
                    castEnded = castState.status == CastPlaybackStatus.Ended,
                )
            ) {
                autoAdvancedCastRevision = castState.sessionRevision
                pauseForSleepTimer("本集已结束，投屏已暂停")
                return@LaunchedEffect
            }
            if (
                !autoNextSetting ||
                castState.status != CastPlaybackStatus.Ended ||
                autoAdvancedCastRevision == castState.sessionRevision
            ) {
                return@LaunchedEffect
            }
            val deviceId = castState.activeDeviceId ?: return@LaunchedEffect
            val next = localState.currentIndex + 1
            if (next !in activeItems.indices) return@LaunchedEffect
            autoAdvancedCastRevision = castState.sessionRevision
            loadCastItem(deviceId, next, 0L)
        }

        val posture = com.yfuse.core.designsystem.LocalWindowPosture.current
        val tabletopActive = posture.isTabletop && !inPictureInPicture
        if (tabletopActive) {
            val topWeight = (posture.horizontalHingeFraction ?: 0.5f).coerceIn(0.35f, 0.65f)
            Column(Modifier.fillMaxSize().background(Color.Black)) {
                Box(Modifier.fillMaxWidth().weight(topWeight)) {
                    PlayerRootSurface(
                        engine = engine,
                        state = state,
                        livePlayback = livePlayback,
                        currentItem = currentItem,
                        startIndex = startIndex,
                        choices = choices,
                        presentationSubtitleControls = presentationSubtitleControls,
                        playbackPreferences = playbackPreferences,
                        ambientPowerLimited =
                            runtimeEnvironment.pressure.requiresPowerSaving ||
                                resolvedOptimization.mode == com.yfuse.core.playback.PlaybackOptimizationMode.PowerSaver,
                        inPictureInPicture = inPictureInPicture,
                        rotationLocked = rotationLock?.locked == true,
                        transition = transition,
                        creditsTakeover = creditsTakeover,
                        networkRecovery = networkRecovery,
                        danmaku = danmaku,
                        danmakuPicker = danmakuPicker,
                        chromeExtras = chromeExtras,
                        oledPauseProtectionActive = oledPauseProtection,
                        onDismissOledPauseProtection = {
                            oledPauseProtectionActive = false
                            controlsWakeRequests++
                        },
                        onVideoBounds = onVideoBounds,
                        onBack = onBack,
                    ) { /* Tabletop upper screen stays completely unobstructed. */ }
                }
                if (posture.hingeThicknessDp > 0.dp) {
                    Spacer(Modifier.height(posture.hingeThicknessDp))
                }
                val controlOwner = gestures.contextKey
                val tabletopSpeedUnavailable =
                    playbackSpeedUnavailableReason(
                        watchLocked = playbackGate.locked,
                        casting = castState.hasActiveSession || castState.status == CastPlaybackStatus.Connecting,
                    )
                val selectedSubtitle = state.subtitleTracks.firstOrNull { it.selected }
                val tabletopSubtitleLabel =
                    when {
                        state.subtitleTracks.isEmpty() -> null
                        selectedSubtitle == null -> "字幕关"
                        else -> selectedSubtitle.label.take(6).ifBlank { "字幕" }
                    }
                PlayerTabletopDeck(
                    title = currentItem?.title.orEmpty(),
                    playback = livePlayback,
                    onBack = onBack,
                    onPlayPause = {
                        if (castState.hasActiveSession) {
                            scope.launch {
                                if (
                                    castState.status == CastPlaybackStatus.Playing ||
                                    castState.status == CastPlaybackStatus.Buffering ||
                                    (
                                        castState.status == CastPlaybackStatus.Error &&
                                            castState.lastRemoteWasPlaying
                                    )
                                ) {
                                    castManager.pause()
                                } else {
                                    castManager.resume()
                                }
                            }
                        } else {
                            playbackGate.togglePlayPause()
                        }
                    },
                    onSeek = { targetMs -> gestures.seek(targetMs, controlOwner) },
                    onSpeed = { newSpeed ->
                        val cast = castManager.state.value
                        val refusal =
                            playbackSpeedUnavailableReason(
                                watchLocked = playbackGate.locked,
                                casting = cast.hasActiveSession || cast.status == CastPlaybackStatus.Connecting,
                            )
                        if (refusal != null) {
                            PlayerNotices.show(refusal)
                        }
                        applyRememberedPlaybackSpeed(
                            speed = newSpeed,
                            canChange = { refusal == null },
                            applySpeed = playbackGate::setSpeed,
                            rememberSpeed = { accepted ->
                                choices.requestedPlaybackSpeed = accepted
                                rememberSeriesPlayback { remembered -> remembered.copy(speed = accepted) }
                            },
                        )
                    },
                    onPrevious = {
                        gestures.invalidate()
                        sourceSwitchCoordinator.invalidate()
                        val previous = state.currentIndex - 1
                        if (previous in activeItems.indices) {
                            sleepTimer.follow(
                                previous,
                                castState.sessionRevision.takeIf { castState.hasActiveSession },
                            )
                        }
                        val deviceId = castState.activeDeviceId
                        if (castState.hasActiveSession && deviceId != null && previous in activeItems.indices) {
                            scope.launch {
                                if (!castManager.queuePrevious()) loadCastItem(deviceId, previous, 0L)
                            }
                        } else {
                            playbackGate.selectPrevious()
                        }
                    },
                    onNext = {
                        gestures.invalidate()
                        sourceSwitchCoordinator.invalidate()
                        val next = state.currentIndex + 1
                        if (next in activeItems.indices) {
                            sleepTimer.follow(next, castState.sessionRevision.takeIf { castState.hasActiveSession })
                        }
                        val deviceId = castState.activeDeviceId
                        if (castState.hasActiveSession && deviceId != null && next in activeItems.indices) {
                            scope.launch {
                                if (!castManager.queueNext()) loadCastItem(deviceId, next, 0L)
                            }
                        } else {
                            playbackGate.selectNext()
                        }
                    },
                    casting = castState.hasActiveSession,
                    speedUnavailableReason = tabletopSpeedUnavailable,
                    errorMessage = state.error,
                    onRetry = {
                        gestures.invalidate()
                        sourceSwitchCoordinator.invalidate()
                        val deviceId = castState.activeDeviceId
                        if (castState.hasActiveSession && deviceId != null) {
                            scope.launch {
                                loadCastItem(deviceId, state.currentIndex, livePlayback.value.positionMs)
                            }
                        } else {
                            playbackGate.retry()
                        }
                    },
                    subtitleLabel = tabletopSubtitleLabel,
                    trickplay = currentTrickplay,
                    episodeTitles = activeItems.map { it.title },
                    currentEpisodeIndex = state.currentIndex,
                    onSelectEpisode = { index ->
                        if (index in activeItems.indices && index != state.currentIndex) {
                            gestures.invalidate()
                            sourceSwitchCoordinator.invalidate()
                            sleepTimer.follow(
                                index,
                                castState.sessionRevision.takeIf { castState.hasActiveSession },
                            )
                            val deviceId = castState.activeDeviceId
                            if (castState.hasActiveSession && deviceId != null) {
                                scope.launch { loadCastItem(deviceId, index, 0L) }
                            } else {
                                playbackGate.selectItem(index)
                            }
                        }
                    },
                    onCycleSubtitle =
                        state.subtitleTracks.takeIf { it.isNotEmpty() }?.let { tracks ->
                            {
                                choices.subtitlePeek = null
                                val currentIdx = tracks.indexOfFirst { it.selected }
                                val nextTrack =
                                    when {
                                        currentIdx < 0 -> tracks.first()
                                        currentIdx + 1 < tracks.size -> tracks[currentIdx + 1]
                                        else -> null
                                    }
                                val nextId = nextTrack?.id ?: EngineTrack.OFF
                                choices.handoverItemId = currentItem?.id
                                choices.subtitleRestore = nextTrack?.let { tracks.restorePreferenceFor(it) }
                                choices.restoreSubtitlesOff = nextId == EngineTrack.OFF
                                rememberSeriesPlayback { remembered ->
                                    remembered.copy(
                                        primarySubtitlesOff = nextId == EngineTrack.OFF,
                                        primarySubtitle = nextTrack?.toRememberedPlaybackTrack(),
                                    )
                                }
                                if (castState.hasActiveSession) {
                                    scope.launch {
                                        castManager.selectTrack(
                                            kind = CastTrackKind.Subtitle,
                                            language = nextTrack?.language,
                                            label = nextTrack?.label.orEmpty(),
                                            enabled = nextId != EngineTrack.OFF,
                                        )
                                    }
                                } else {
                                    player.selectTrack(YTrackType.Subtitle, nextId)
                                }
                                PlayerNotices.show(nextTrack?.let { "字幕：${it.label}" } ?: "已关闭字幕")
                            }
                        },
                    modifier = Modifier.fillMaxWidth().weight(1f - topWeight),
                )
            }
        } else {
            PlayerRootSurface(
            engine = engine,
            state = state,
            livePlayback = livePlayback,
            currentItem = currentItem,
            startIndex = startIndex,
            choices = choices,
            presentationSubtitleControls = presentationSubtitleControls,
            playbackPreferences = playbackPreferences,
            ambientPowerLimited =
                runtimeEnvironment.pressure.requiresPowerSaving ||
                    resolvedOptimization.mode == com.yfuse.core.playback.PlaybackOptimizationMode.PowerSaver,
            inPictureInPicture = inPictureInPicture,
            rotationLocked = rotationLock?.locked == true,
            transition = transition,
            creditsTakeover = creditsTakeover,
            networkRecovery = networkRecovery,
            danmaku = danmaku,
            danmakuPicker = danmakuPicker,
            chromeExtras = chromeExtras,
            oledPauseProtectionActive = oledPauseProtection,
            onDismissOledPauseProtection = {
                oledPauseProtectionActive = false
                controlsWakeRequests++
            },
            onVideoBounds = onVideoBounds,
            onBack = onBack,
        ) { ambient ->
            PlayerRootControls(
                ambient = ambient,
                engine = engine,
                player = player,
                backendExtensions = backendExtensions,
                build = build,
                choices = choices,
                sleepTimer = sleepTimer,
                gestures = gestures,
                livePlayback = livePlayback,
                stateSource = runtimeState,
                liveLocalState = liveLocalState,
                castStateSource = castStateSource,
                liveCastState = liveCastState,
                watchStateSource = watchStateSource,
                watchAvailable = watchAvailable,
                watchEndpoint = watchEndpoint,
                watchChatPreview = watchChatPreview,
                watchChatDanmaku = watchChatDanmaku,
                activeItems = activeItems,
                currentItem = currentItem,
                currentTrickplay = currentTrickplay,
                bookmarkBinding = bookmarkBinding,
                remoteSubtitles = remoteSubtitles,
                remoteSubtitleActions = remoteSubtitleActions,
                danmaku = danmaku,
                danmakuPicker = danmakuPicker,
                skip = skip,
                quickCast = quickCast,
                chromeExtras = chromeExtras,
                serverNames = serverNames,
                sourceOptions = sourceOptions,
                initialResumeNoticeMs = initialResumeNoticeMs,
                core2NativeOnlyActive = core2NativeOnlyActive,
                autoNext = autoNextSetting,
                onToggleAutoNext = { services.themePreferences.setAutoNext(!autoNextSetting) },
                shortDramaMode =
                    shortDramaMode.takeIf {
                        entryOrientationHost != null && shortDramaKey != null
                    },
                onSelectShortDramaMode = { mode ->
                    playbackPreferences.updateSeriesPlayback(currentItem?.serverId, shortDramaKey) {
                        it.copy(shortDrama = mode.name)
                    }
                    shortDramaMode = mode
                    entryOrientationHost?.reorientForCurrentEntry()
                },
                customUserAgent = customUserAgent,
                gestureSettings = gestureSettings,
                volumeLevel = volumeLevel,
                setVolume = setVolume,
                brightnessLevel = brightnessLevel,
                setBrightness = setBrightness,
                volumeKeyPresses = volumeKeyPresses,
                controlsWakeRequests = controlsWakeRequests,
                creditsTakeover = creditsTakeover,
                transition = transition,
                remoteChrome = remoteChrome,
                playbackPreferences = playbackPreferences,
                audioOutputDelayPreferences = audioOutputDelayPreferences,
                failureMemory = failureMemory,
                performanceMemory = performanceMemory,
                castManager = castManager,
                playbackGate = playbackGate,
                watchTogether = watchTogether,
                watchTogetherPreferences = watchTogetherPreferences,
                sourceSwitchCoordinator = sourceSwitchCoordinator,
                scope = scope,
                requestCastDiscovery = requestCastDiscovery,
                loadCastItem = { deviceId, index, positionMs -> loadCastItem(deviceId, index, positionMs) },
                rememberSeriesPlayback = ::rememberSeriesPlayback,
                applySubtitlePair = ::applySubtitlePair,
                switchEngine = switching.switchEngine,
                selectServer = switching.selectServer,
                selectVersion = { versionId -> switching.selectVersion(versionId) },
                onDismissNextUp = { nextUpDismissedItemId = activeItems.getOrNull(state.currentIndex)?.id },
                onBack = onBack,
                onEnterPictureInPicture = onEnterPictureInPicture,
                onRefreshEpisodes = onRefreshEpisodes,
            )
            }
        }
    }
}

private const val HDR_DEFAULT_SUBTITLE_BRIGHTNESS = 0.78f
private const val OLED_PAUSE_PROTECTION_DELAY_MS = 5L * 60L * 1_000L

/** Explicit Android return types keep Compose lint from treating common constructors as Unit. */
private fun createPlaybackFailureMemory(preferences: PlaybackPreferences): PlaybackFailureMemory =
    PlaybackFailureMemory(
        initialRecords = preferences.playbackFailureRecords(),
        onChanged = preferences::storePlaybackFailureRecords,
    )

private fun createPlaybackPerformanceMemory(preferences: PlaybackPreferences): PlaybackPerformanceMemory =
    PlaybackPerformanceMemory(
        nowEpochMs = System::currentTimeMillis,
        initialRecords = preferences.playbackPerformanceRecords(),
        onChanged = preferences::storePlaybackPerformanceRecords,
    )

private fun PlaybackDeviceCapabilities.diagnosticLabel(): String {
    val display =
        hdrFormats
            .sortedBy { it.ordinal }
            .joinToString { it.name }
            .ifBlank { "SDR" }
    val routes =
        audioRoutes
            .sortedBy { it.ordinal }
            .joinToString { it.name }
            .ifBlank { "未知音频线路" }
    val passthrough =
        directAudioFormats
            .sortedBy { it.ordinal }
            .joinToString { it.name }
            .ifBlank { "PCM" }
    return "显示 $display · 线路 $routes · 音频 $passthrough"
}

/**
 * Notice for a terminal failure in the native-only runtime, which has no compatibility engine to
 * hand over to. A source the server could not deliver is not an engine failure: telling the user
 * the kernel "did not switch" hid the fact that the server behind their tunnel was unreachable.
 */
internal fun core2NativeOnlyFailureToast(kind: PlaybackFailureKind?): String =
    when (kind) {
        PlaybackFailureKind.Network -> "片源连接失败，请检查服务器或网络后重试"
        PlaybackFailureKind.Authorization -> "片源授权已失效，请刷新播放地址后重试"
        else -> "YCore 播放失败，请重试或调整解码方式"
    }
