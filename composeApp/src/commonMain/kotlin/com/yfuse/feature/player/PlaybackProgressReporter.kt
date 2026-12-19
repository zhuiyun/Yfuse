package com.yfuse.feature.player

import com.yfuse.core.logging.AppLog
import com.yfuse.core.model.PlaybackMethod
import com.yfuse.core.sync.playback.PlaybackSyncManager
import com.yfuse.core.sync.playback.PlaybackSyncTrigger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import org.koin.core.context.GlobalContext
import kotlin.math.abs
import kotlin.random.Random

private const val REPORT_INTERVAL_MS = 10_000L
private const val SEEK_THRESHOLD_MS = 5_000L
private const val TICKS_PER_MILLISECOND = 10_000L
private const val MAX_PENDING_REPORT_COMMANDS = 8
private const val DEFAULT_PLAY_METHOD = "DirectPlay"

/** Token-free projection of the progress event already emitted by this reporter. */
internal data class SystemPlaybackProgressEvent(
    val serverId: String?,
    val itemId: String,
    val title: String,
    val seriesName: String?,
    val seasonNumber: Int?,
    val episodeNumber: Int?,
    val posterUrl: String?,
    val positionMs: Long,
    val durationMs: Long,
    val trigger: PlaybackSyncTrigger,
)

/** Android TV persists and schedules its local system surface; other playback reporting stays unchanged. */
internal expect fun publishSystemPlaybackProgress(event: SystemPlaybackProgressEvent)

/**
 * Serializes media-server and Yfuse playback events so item transitions always stop the old
 * session before starting the new one. Local cross-platform state is persisted before native
 * network reporting. Position updates are throttled to ten seconds, while pause/resume, seeks,
 * app-background, item changes and terminal state are immediate.
 */
internal class PlaybackProgressReporter(
    items: List<PlayerMediaItem>,
    private val sink: PlaybackEventSink,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val sourcePreloader: PlaybackSourcePreloader? =
        runCatching {
            GlobalContext.get().get<PlaybackSourcePreloader>()
        }.getOrNull(),
    private val playbackSync: PlaybackSyncManager? =
        runCatching {
            GlobalContext.get().get<PlaybackSyncManager>()
        }.getOrNull(),
    private val sinkForItem: ((PlayerMediaItem) -> PlaybackEventSink?)? = null,
) {
    private val fixedTarget = items.firstOrNull()?.let(::playbackReportingTarget)
    private var activeSink: PlaybackEventSink? = null

    private fun reportingSink(item: PlayerMediaItem): PlaybackEventSink? =
        if (sinkForItem != null) {
            sinkForItem.invoke(item)
        } else {
            sink.takeIf { playbackReportingTarget(item) == fixedTarget }
        }

    private sealed interface Command {
        data class Update(
            val state: PlaybackState,
            val seeked: Boolean = false,
        ) : Command

        data class Background(
            val state: PlaybackState,
        ) : Command

        data class Rebind(
            val items: List<PlayerMediaItem>,
            val state: PlaybackState,
            val seeked: Boolean,
        ) : Command

        data class Close(
            val state: PlaybackState,
        ) : Command
    }

    private var items = items
    private var observedItems = items
    private val localScopeToken = playbackSync?.playbackScopeToken
    private val generatedSessions = mutableMapOf<Triple<String?, String, String>, String>()

    // A queue refresh can precede the engine's remapped index by one snapshot.
    private var oldIndexSample: PlaybackState? = null
    private val commandLock = Any()
    private val pendingCommands = ArrayDeque<Command>()
    private val commandWakeups = Channel<Unit>(Channel.CONFLATED)

    @Volatile
    private var closed = false

    private var latestState: PlaybackState? = null

    private var observedItem: PlayerMediaItem? = null
    private var observedPlaying: Boolean? = null
    private var observedEnded = false
    private var observedPositionMs = 0L
    private var observedDurationMs = 0L
    private var enqueuedPositionMs = Long.MIN_VALUE

    /** The entry playback just left, with the last position the sampling path saw on it. */
    private data class Departure(
        val item: PlayerMediaItem,
        val positionMs: Long,
        val durationMs: Long,
    )

    /**
     * Written by [update] when the entry changes, consumed by the actor when it stops that entry.
     *
     * Reports are throttled to ten seconds, so the last *reported* position of an episode that
     * ran to its end can be up to ten seconds short of it. A playlist may move to the next
     * entry without an ended state, and a 60-second episode stopped at 50 seconds read as 83%
     * watched: never finished, left in 继续观看 and picked again by 播放. The last *sampled*
     * position is at most one tick old.
     */
    private val pendingDepartures = mutableMapOf<Pair<String?, String>, Departure>()
    private val preloadedSources = mutableSetOf<String>()

    private var activeIndex = -1

    /** Stable identity of the reported entry; unlike [activeIndex], it survives queue reorders. */
    private var activeItemId = ""

    /** Session id stored on the item; may be blank even though [activeSessionId] is generated. */
    private var activeBindingSessionId = ""
    private var activeSessionId = ""
    private var activePositionMs = 0L
    private var activeDurationMs = 0L
    private var activePaused = true
    private var activePlayMethod = DEFAULT_PLAY_METHOD
    private var reportedPositionMs = Long.MIN_VALUE
    private var terminalIndex = -1

    private val removeBackgroundListener =
        PlaybackBackgroundNotifier.register {
            synchronized(commandLock) {
                if (!closed) latestState?.let { enqueue(Command.Background(it)) }
            }
        }

    init {
        val reporter =
            scope.launch {
                for (ignored in commandWakeups) {
                    while (true) {
                        val command =
                            synchronized(commandLock) {
                                pendingCommands.removeFirstOrNull()
                            } ?: break
                        val closeAfterCommand = command is Command.Close
                        try {
                            when (command) {
                                is Command.Update -> handleUpdate(command.state, command.seeked)
                                is Command.Background -> handleBackground(command.state)
                                is Command.Rebind -> handleRebind(command)
                                is Command.Close ->
                                    try {
                                        if (activeIndex >= 0 || !command.state.ended) {
                                            handleUpdate(command.state)
                                        }
                                    } finally {
                                        stopActive(
                                            if (command.state.ended) {
                                                PlaybackSyncTrigger.Completed
                                            } else {
                                                PlaybackSyncTrigger.Stop
                                            },
                                        )
                                    }
                            }
                        } catch (error: Exception) {
                            currentCoroutineContext().ensureActive()
                            AppLog.error(
                                category = "playback.reporting",
                                event = "command_failed",
                                message = "Playback reporting command failed; actor will continue",
                                throwable = error,
                                attributes = mapOf("command" to command.logName),
                            )
                        }
                        if (closeAfterCommand) {
                            commandWakeups.close()
                            return@launch
                        }
                    }
                }
            }
        reporter.invokeOnCompletion { removeBackgroundListener() }
    }

    /**
     * A failed extractor may publish a default clock during teardown. Keep the latest observation
     * only for that exact session. Playing from zero, deliberate rewinds and new items remain valid.
     */
    private fun reportableClock(
        sample: PlaybackState,
        queue: List<PlayerMediaItem>,
    ): PlaybackState {
        if (sample.ended || sample.playing || sample.positionMs > 0L || sample.durationMs > 0L) return sample
        if (sample.error == null && sample.errorKind == null) return sample
        val previous = observedItem ?: return sample
        val current = queue.getOrNull(sample.currentIndex) ?: return sample
        if (!current.sameReportingSession(previous)) return sample
        return sample.copy(positionMs = observedPositionMs, durationMs = observedDurationMs)
    }

    fun update(state: PlaybackState) {
        val preload =
            synchronized(commandLock) {
                if (closed) return
                val sample = resolveIndex(state)
                if (sample.currentIndex !in observedItems.indices) return
                val clock = reportableClock(sample, observedItems)
                observe(clock, rebind = false)
                nextPreload(clock)
            }
        if (preload != null) sourcePreloader?.preloadNext(preload.first, holdMs = preload.second)
    }

    // The binding passes the same tick to rebind and update. A pause/dispose may also use
    // that tick before the engine emits a new index. Never pin future selections to it.
    private fun resolveIndex(state: PlaybackState): PlaybackState {
        val stale = oldIndexSample ?: return state
        if (state.currentIndex == stale.currentIndex &&
            state.positionMs == stale.positionMs &&
            state.durationMs == stale.durationMs
        ) {
            return state.copy(currentIndex = latestState?.currentIndex ?: state.currentIndex)
        }
        oldIndexSample = null
        return state
    }

    private fun rememberDeparture(previous: PlayerMediaItem?) {
        if (previous == null) return
        pendingDepartures[previous.serverId to previous.id] =
            Departure(previous, observedPositionMs, observedDurationMs)
    }

    /** Publish the queue and its matching sample together, including to background flushes. */
    private fun observe(
        state: PlaybackState,
        rebind: Boolean,
    ) {
        val currentItem = observedItems.getOrNull(state.currentIndex)
        val previous = observedItem
        val itemChanged = currentItem == null || !currentItem.sameReportingSession(previous)
        val playStateChanged = state.playing != observedPlaying
        val endedChanged = state.ended != observedEnded
        val seeked = !itemChanged && abs(state.positionMs - observedPositionMs) >= SEEK_THRESHOLD_MS
        val periodic =
            enqueuedPositionMs == Long.MIN_VALUE ||
                abs(state.positionMs - enqueuedPositionMs) >= REPORT_INTERVAL_MS

        if (itemChanged) {
            rememberDeparture(previous)
            // A later visit supersedes the old stop for this item, even across versions.
            if (currentItem != null) pendingDepartures.remove(currentItem.serverId to currentItem.id)
        }
        latestState = state
        observedItem = currentItem
        observedPlaying = state.playing
        observedEnded = state.ended
        observedPositionMs = state.positionMs
        observedDurationMs = state.durationMs

        val due = currentItem != null && (itemChanged || playStateChanged || endedChanged || seeked || periodic)
        if (due) enqueuedPositionMs = state.positionMs
        if (rebind) {
            enqueue(Command.Rebind(observedItems, state, seeked))
        } else if (due) {
            enqueue(Command.Update(state, seeked))
        }
    }

    /**
     * The queue already contains concrete URLs for sibling episodes. When the active episode has
     * at most 90 seconds left — half of a shorter one — warm the beginning of the next direct
     * source, and keep what is prepared until this episode has ended: the 30-second hold it used
     * to have ran out a minute before the end, and for a 90-second 短剧 before it was half over.
     * The platform implementation de-duplicates concurrent requests and writes into the player's
     * shared cache, so this is cheap to call from the normal 500 ms playback-state sampling path.
     */
    private fun nextPreload(state: PlaybackState): Pair<PlayerMediaItem, Long>? {
        if (sourcePreloader == null || state.durationMs <= 0L) return null
        val remaining = state.remainingMs
        if (remaining <= 0L || remaining > nextSourcePreloadWindowMs(state.durationMs)) return null
        val next = observedItems.getOrNull(state.currentIndex + 1) ?: return null
        if (!next.canPreloadSource || !preloadedSources.add(next.url)) return null
        return next to nextSourceHoldMs(remaining)
    }

    /**
     * Replaces queue/session metadata on the same actor that reports playback.
     *
     * A version handover is ordered stop-old → bind-new → start-new. A tail append merely
     * grows [items], because the active `(item, session)` pair did not change and stopping
     * it would kill the healthy transcode the player is still consuming.
     */
    fun rebind(
        items: List<PlayerMediaItem>,
        state: PlaybackState,
    ) {
        synchronized(commandLock) {
            if (closed || items.isEmpty() || items == observedItems) return
            val sample = resolveIndex(state)
            val previous = observedItem
            val oldEntry = observedItems.getOrNull(sample.currentIndex)
            val retained =
                if (previous != null && oldEntry?.sameReportingSession(previous) == true) {
                    items.indexOfFirst { it.sameReportingSession(previous) }
                } else {
                    -1
                }
            val mapped =
                if (retained >= 0 && retained != sample.currentIndex) {
                    oldIndexSample = state
                    sample.copy(currentIndex = retained)
                } else {
                    sample
                }
            observedItems = items
            observe(reportableClock(mapped, items), rebind = true)
        }
    }

    fun close(finalState: PlaybackState) {
        val state: PlaybackState
        synchronized(commandLock) {
            if (closed) return
            val resolved = resolveIndex(finalState)
            state =
                if (resolved.currentIndex in observedItems.indices) {
                    reportableClock(resolved, observedItems)
                } else {
                    latestState ?: resolved
                }
            closed = true
            // Close can overtake a pending episode transition. Preserve that episode's sampled
            // stop too, since all subsequent actor-side local writes are suppressed after close.
            val closingItem = observedItems.getOrNull(state.currentIndex)
            if (closingItem?.sameReportingSession(observedItem) != true) rememberDeparture(observedItem)
            pendingDepartures.values.forEach { departure ->
                if (closingItem == null ||
                    departure.item.id != closingItem.id ||
                    departure.item.serverId != closingItem.serverId
                ) {
                    recordLocalPlayback(
                        departure.item,
                        departure.positionMs,
                        departure.durationMs,
                        sessionIdFor(departure.item),
                        PlaybackSyncTrigger.Stop,
                    )
                }
            }
            // Persist the final sample before waiting for an in-flight server request. The actor
            // cannot subsequently replace it with an older queued sample.
            closingItem?.let { item ->
                recordLocalPlayback(
                    item,
                    state.positionMs,
                    state.durationMs,
                    sessionIdFor(item),
                    if (state.ended) PlaybackSyncTrigger.Completed else PlaybackSyncTrigger.Stop,
                )
            }
        }
        removeBackgroundListener()
        enqueue(Command.Close(state))
    }

    /**
     * Keeps report memory independent of seek frequency and server latency.
     *
     * Updates are snapshots, so only the newest pending one after a control command matters.
     * Background is durable and supersedes stale pending progress. A rebind carries its own state
     * and supersedes older queued updates/rebinds, but preserves a pending background durability
     * barrier after the rebind. Close retains at most the latest rebind (its item metadata may be
     * needed by the final state), discards stale progress, and becomes the next command after any
     * request already in flight.
     */
    private fun enqueue(command: Command) {
        val accepted =
            synchronized(commandLock) {
                when (command) {
                    is Command.Update -> enqueueUpdate(command)
                    is Command.Background -> {
                        pendingCommands.removeAll {
                            it is Command.Update || it is Command.Background
                        }
                        pendingCommands.addLast(command)
                        true
                    }
                    is Command.Rebind -> {
                        val preserveBackground = pendingCommands.any { it is Command.Background }
                        pendingCommands.removeAll {
                            it is Command.Update || it is Command.Background || it is Command.Rebind
                        }
                        pendingCommands.addLast(command)
                        if (preserveBackground) {
                            // Rebind is newer than the original signal and carries the same player
                            // clock sampled against the new queue, so use it for the durable flush.
                            pendingCommands.addLast(Command.Background(command.state))
                        }
                        true
                    }
                    is Command.Close -> {
                        val latestRebind = pendingCommands.lastOrNull { it is Command.Rebind }
                        pendingCommands.clear()
                        latestRebind?.let(pendingCommands::addLast)
                        pendingCommands.addLast(command)
                        true
                    }
                }
            }
        if (accepted) commandWakeups.trySend(Unit)
    }

    private fun enqueueUpdate(command: Command.Update): Boolean {
        if (pendingCommands.lastOrNull() is Command.Update) {
            val previous = pendingCommands.removeLast() as Command.Update
            pendingCommands.addLast(command.copy(seeked = command.seeked || previous.seeked))
            return true
        }
        if (pendingCommands.size < MAX_PENDING_REPORT_COMMANDS) {
            pendingCommands.addLast(command)
            return true
        }
        val staleUpdate = pendingCommands.indexOfFirst { it is Command.Update }
        if (staleUpdate < 0) return false
        pendingCommands.removeAt(staleUpdate)
        pendingCommands.addLast(command)
        return true
    }

    private suspend fun handleUpdate(
        state: PlaybackState,
        seeked: Boolean = false,
    ) {
        val index = state.currentIndex
        if (index !in items.indices) return
        val terminal = state.ended
        if (terminal && index == terminalIndex && activeIndex < 0) return
        if (index != activeIndex) {
            applyDeparture()
            stopActive(PlaybackSyncTrigger.Stop)
            activeIndex = index
            terminalIndex = -1
            activeSessionId = sessionIdFor(index)
            activePositionMs = state.positionMs
            activeDurationMs = state.durationMs
            activePaused = !state.playing
            reportedPositionMs = state.positionMs
            val item = items[index]
            activeSink = reportingSink(item)
            activePlayMethod = state.playMethodFor(item)
            activeItemId = item.id
            activeBindingSessionId = item.playSessionId
            recordCrossPlatform(item, PlaybackSyncTrigger.Started)
            activeSink?.startedWithMethod(
                item.id,
                activeSessionId,
                state.positionMs.toTicks(),
                activePaused,
                activePlayMethod,
            )
            if (!terminal) return
        }

        if (terminal) {
            activePositionMs = state.positionMs
            activeDurationMs = state.durationMs
            activePaused = !state.playing
            terminalIndex = index
            stopActive(PlaybackSyncTrigger.Completed)
            return
        }

        activePositionMs = state.positionMs
        activeDurationMs = state.durationMs
        val paused = !state.playing
        activePlayMethod = state.playMethodFor(items[index])
        val pauseChanged = paused != activePaused
        val positionDue =
            reportedPositionMs == Long.MIN_VALUE ||
                abs(state.positionMs - reportedPositionMs) >= REPORT_INTERVAL_MS
        if (pauseChanged || positionDue || seeked) {
            activePaused = paused
            reportedPositionMs = state.positionMs
            val item = items[index]
            val trigger =
                when {
                    seeked -> PlaybackSyncTrigger.Seek
                    pauseChanged && paused -> PlaybackSyncTrigger.Pause
                    else -> PlaybackSyncTrigger.Periodic
                }
            recordCrossPlatform(item, trigger)
            activeSink?.progressWithMethod(
                item.id,
                activeSessionId,
                state.positionMs.toTicks(),
                paused,
                activePlayMethod,
            )
        }
    }

    /** Writes the freshest sample even when the ten-second network/report interval is not due. */
    private suspend fun handleBackground(state: PlaybackState) {
        if (items.isEmpty()) return
        if (state.ended) {
            handleUpdate(state)
            return
        }
        val index = state.currentIndex
        if (index !in items.indices) return
        if (index != activeIndex) handleUpdate(state)
        if (activeIndex < 0) return

        val item = items.getOrNull(activeIndex) ?: return
        activePositionMs = state.positionMs
        activeDurationMs = state.durationMs
        activePaused = !state.playing
        activePlayMethod = state.playMethodFor(item)
        reportedPositionMs = state.positionMs
        recordCrossPlatform(item, PlaybackSyncTrigger.Background)
        activeSink?.progressWithMethod(
            itemId = item.id,
            sessionId = activeSessionId,
            positionTicks = state.positionMs.toTicks(),
            isPaused = activePaused,
            playMethod = activePlayMethod,
        )
    }

    private suspend fun handleRebind(command: Command.Rebind) {
        val (newItems, state, seeked) = command
        val active = items.getOrNull(activeIndex)
        val incoming = newItems.getOrNull(state.currentIndex)
        val sameSession = active != null && incoming?.sameReportingSession(active) == true
        val terminal = items.getOrNull(terminalIndex)
        if (!sameSession) {
            applyDeparture()
            stopActive(PlaybackSyncTrigger.Stop)
        }
        items = newItems
        if (sameSession) activeIndex = state.currentIndex
        terminalIndex = if (terminal == null) -1 else items.indexOfFirst { it.sameReportingSession(terminal) }
        handleUpdate(state, seeked)
    }

    /** Stops the departed entry where it was last seen rather than where it was last reported. */
    private fun applyDeparture() {
        synchronized(commandLock) {
            val activeItem = items.getOrNull(activeIndex) ?: return
            val key = activeItem.serverId to activeItemId
            val departure = pendingDepartures[key] ?: return
            if (departure.item.playSessionId != activeBindingSessionId) return
            activePositionMs = departure.positionMs.coerceAtLeast(0L)
            if (departure.durationMs > 0L) activeDurationMs = departure.durationMs
            // Persist before consuming the departure. Otherwise close could see no departure
            // here, then suppress stopActive's local write while its server request is pending.
            if (!closed) {
                recordLocalPlayback(
                    departure.item,
                    activePositionMs,
                    activeDurationMs,
                    activeSessionId,
                    PlaybackSyncTrigger.Stop,
                )
            }
            pendingDepartures.remove(key)
        }
    }

    private suspend fun stopActive(trigger: PlaybackSyncTrigger) {
        val item = items.getOrNull(activeIndex)
        val itemId = activeItemId.ifBlank { item?.id.orEmpty() }
        try {
            if (activeIndex >= 0 && itemId.isNotBlank()) {
                item?.let { recordCrossPlatform(it, trigger) }
                try {
                    activeSink?.stoppedWithMethod(
                        itemId = itemId,
                        sessionId = activeSessionId,
                        positionTicks = activePositionMs.toTicks(),
                        isPaused = activePaused,
                        playMethod = activePlayMethod,
                    )
                } catch (error: Exception) {
                    // A failed HTTP request must not abort the next item's start in this command.
                    currentCoroutineContext().ensureActive()
                    AppLog.error(
                        category = "playback.reporting",
                        event = "stop_failed",
                        message = "Could not report the end of the previous playback session",
                        throwable = error,
                    )
                }
            }
        } finally {
            activeIndex = -1
            activeSink = null
            activeItemId = ""
            activeBindingSessionId = ""
            activeSessionId = ""
            activePositionMs = 0L
            activeDurationMs = 0L
            activePlayMethod = DEFAULT_PLAY_METHOD
            reportedPositionMs = Long.MIN_VALUE
        }
    }

    private fun recordCrossPlatform(
        item: PlayerMediaItem,
        trigger: PlaybackSyncTrigger,
    ) {
        if (activeSink == null) return
        publishSystemPlaybackProgress(
            SystemPlaybackProgressEvent(
                serverId = item.serverId,
                itemId = item.id,
                title = item.title,
                seriesName = item.seriesName,
                seasonNumber = item.seasonNumber,
                episodeNumber = item.episodeNumber,
                posterUrl = item.posterUrl,
                positionMs = activePositionMs,
                durationMs = activeDurationMs,
                trigger = trigger,
            ),
        )
        synchronized(commandLock) {
            if (!closed) recordLocalPlayback(item, activePositionMs, activeDurationMs, activeSessionId, trigger)
        }
    }

    private fun recordLocalPlayback(
        item: PlayerMediaItem,
        positionMs: Long,
        durationMs: Long,
        sessionId: String,
        trigger: PlaybackSyncTrigger,
    ) {
        val sync = playbackSync ?: return
        runCatching {
            if (reportingSink(item) == null) return
            sync.recordPlayback(
                mediaKey = item.watchKey,
                aliases = item.matchKeys,
                positionMs = positionMs,
                durationMs = durationMs,
                sessionId = sessionId,
                serverId = item.serverId,
                serverItemId = item.id,
                trigger = trigger,
                expectedScopeToken = localScopeToken,
            )
        }.onFailure { error ->
            AppLog.error(
                category = "playback.reporting",
                event = "local_progress_failed",
                message = "Local progress could not be saved",
                throwable = error,
            )
        }
    }

    private fun sessionIdFor(index: Int): String = sessionIdFor(items[index])

    private fun sessionIdFor(item: PlayerMediaItem): String =
        item.playSessionId.takeIf { it.isNotBlank() } ?: synchronized(commandLock) {
            generatedSessions.getOrPut(
                Triple(item.serverId, item.id, item.playSessionId),
            ) { "yfuse${Random.nextLong().toULong().toString(16)}" }
        }

    private fun Long.toTicks(): Long =
        coerceAtLeast(0L).coerceAtMost(Long.MAX_VALUE / TICKS_PER_MILLISECOND) * TICKS_PER_MILLISECOND

    private val Command.logName: String
        get() =
            when (this) {
                is Command.Update -> "update"
                is Command.Background -> "background"
                is Command.Rebind -> "rebind"
                is Command.Close -> "close"
            }
}

internal fun PlaybackState.playMethodFor(item: PlayerMediaItem): String =
    when {
        transcoding || item.startsWithServerTranscode() -> PlaybackMethod.Transcode.embyValue
        item.playMethod == PlaybackMethod.DirectStream -> PlaybackMethod.DirectStream.embyValue
        else -> PlaybackMethod.DirectPlay.embyValue
    }
