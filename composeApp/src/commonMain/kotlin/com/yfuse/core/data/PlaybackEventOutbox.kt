package com.yfuse.core.data

import com.russhwolf.settings.Settings
import com.yfuse.core.logging.AppLog
import com.yfuse.core.network.EmbyError
import com.yfuse.core.network.EmbyErrorException
import io.ktor.client.plugins.ResponseException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private const val PLAYBACK_OUTBOX_KEY = "playback.event.outbox.v1"
private const val DEFAULT_MAX_PLAYBACK_OUTBOX_EVENTS = 256
private const val MAX_FLUSH_BATCH = 64
private const val MAX_REJECTED_SESSIONS = 32
private const val INITIAL_RETRY_DELAY_MS = 5_000L
private const val MAX_RETRY_DELAY_MS = 15L * 60L * 1_000L

/** Reason for a progress report, persisted with the sample across retries. */
@Serializable
enum class PlaybackProgressEvent {
    TimeUpdate,
    Pause,
    Unpause,
}

@Serializable
enum class PlaybackOutboxEventKind {
    @SerialName("started")
    Started,

    @SerialName("progress")
    Progress,

    @SerialName("stopped")
    Stopped,
}

/**
 * A replayable Emby playback report. It deliberately contains neither a server URL nor a token;
 * delivery resolves [serverId] through the current encrypted [ServerRegistry] entry.
 */
@Serializable
data class PlaybackOutboxEvent(
    val order: Long,
    val kind: PlaybackOutboxEventKind,
    val serverId: String,
    val itemId: String,
    val sessionId: String,
    val positionTicks: Long,
    val isPaused: Boolean,
    val playMethod: String,
    val createdAtEpochMs: Long,
    val attemptCount: Int = 0,
    val nextAttemptAtEpochMs: Long = 0L,
    val authenticationRequired: Boolean = false,
    val progressEvent: PlaybackProgressEvent = PlaybackProgressEvent.TimeUpdate,
) {
    internal val isTimeUpdate: Boolean
        get() = kind == PlaybackOutboxEventKind.Progress && progressEvent == PlaybackProgressEvent.TimeUpdate
}

@Serializable
private data class PersistedPlaybackOutbox(
    val nextOrder: Long = 1L,
    val events: List<PlaybackOutboxEvent> = emptyList(),
    val droppedTerminalEvents: Long = 0L,
    val rejectedSessions: List<PlaybackRejectedSession> = emptyList(),
    val rejectedSessionWarnings: Long = 0L,
)

/** A server-declared missing item/session is isolated without discarding its final position. */
@Serializable
data class PlaybackRejectedSession(
    val events: List<PlaybackOutboxEvent>,
    val failedAtEpochMs: Long,
)

data class PlaybackOutboxFlushResult(
    val deliveredCount: Int,
    val pendingCount: Int,
    val authenticationRequired: Boolean,
    val nextAttemptAtEpochMs: Long?,
)

enum class PlaybackDeliveryFailure {
    Authentication,
    Permanent,
    Retryable,
}

/** 401 and 403 need user action; treating either as a transient outage creates a busy loop. */
internal fun Throwable.playbackDeliveryFailure(): PlaybackDeliveryFailure {
    var current: Throwable? = this
    while (current != null) {
        when (current) {
            is EmbyErrorException ->
                when (current.error) {
                    EmbyError.Unauthorized, is EmbyError.AccessDenied ->
                        return PlaybackDeliveryFailure.Authentication
                    EmbyError.NotFound -> return PlaybackDeliveryFailure.Permanent
                    else -> Unit
                }

            is ResponseException ->
                when (current.response.status.value) {
                    401, 403 -> return PlaybackDeliveryFailure.Authentication
                    404, 410 -> return PlaybackDeliveryFailure.Permanent
                }
        }
        current = current.cause
    }
    return PlaybackDeliveryFailure.Retryable
}

internal fun playbackOutboxBackoffMs(attemptCount: Int): Long {
    val exponent = (attemptCount - 1).coerceIn(0, 20)
    var delayMs = INITIAL_RETRY_DELAY_MS
    repeat(exponent) {
        delayMs = (delayMs * 2L).coerceAtMost(MAX_RETRY_DELAY_MS)
    }
    return delayMs
}

/**
 * Settings-backed, process-death-safe playback-event queue.
 *
 * Events are globally ordered but flushed per server. Merge only adjacent time updates within
 * each session. Pause and unpause retain their own positions and order. Stop removes snapshots,
 * is never overwritten by a late started/progress event, and is the last event considered by the
 * absolute storage safety valve.
 */
class PlaybackEventOutbox(
    private val settings: Settings,
    private val maxEvents: Int = DEFAULT_MAX_PLAYBACK_OUTBOX_EVENTS,
    private val nowEpochMs: () -> Long = { System.currentTimeMillis() },
) {
    private val json =
        Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }
    private val stateLock = Any()

    /** One slow server must never hold another server's delivery lane. */
    private val serverFlushMutexes = mutableMapOf<String, Mutex>()
    private var persisted = load()
    private val _events = MutableStateFlow(persisted.events.sortedBy(PlaybackOutboxEvent::order))
    val events: StateFlow<List<PlaybackOutboxEvent>> = _events.asStateFlow()
    private val _droppedTerminalEvents = MutableStateFlow(persisted.droppedTerminalEvents)
    val droppedTerminalEvents: StateFlow<Long> = _droppedTerminalEvents.asStateFlow()
    private val _rejectedSessionWarnings = MutableStateFlow(persisted.rejectedSessionWarnings)
    val rejectedSessionWarnings: StateFlow<Long> = _rejectedSessionWarnings.asStateFlow()
    private val _rejectedSessions = MutableStateFlow(persisted.rejectedSessions)
    val rejectedSessions: StateFlow<List<PlaybackRejectedSession>> = _rejectedSessions.asStateFlow()

    /** Restore each session's unacknowledged events in order; never regenerate a delivered start. */
    fun retryRejectedReports(): Set<String> =
        synchronized(stateLock) {
            val restored =
                persisted.rejectedSessions.flatMap { it.events }.map {
                    it.copy(attemptCount = 0, nextAttemptAtEpochMs = 0L, authenticationRequired = false)
                }
            val current = (persisted.events + restored).distinctBy { it.order }
            val bounded = bound(current)
            val lost =
                current.count { it.kind == PlaybackOutboxEventKind.Stopped } -
                    bounded.count { it.kind == PlaybackOutboxEventKind.Stopped }
            persisted =
                persisted.copy(
                    events = bounded,
                    rejectedSessions = emptyList(),
                    rejectedSessionWarnings = 0L,
                    droppedTerminalEvents = safeAdd(persisted.droppedTerminalEvents, lost.toLong()),
                )
            persistLocked()
            restored.mapTo(linkedSetOf()) { it.serverId }
        }

    /** Acknowledge only the loss the user saw, preserving a concurrently arriving warning. */
    fun acknowledgeDroppedReports(observedCount: Long) =
        synchronized(stateLock) {
            persisted =
                persisted.copy(
                    droppedTerminalEvents =
                        (
                            persisted.droppedTerminalEvents -
                                observedCount.coerceAtLeast(
                                    0L,
                                )
                        ).coerceAtLeast(0L),
                )
            persistLocked()
        }

    init {
        require(maxEvents > 0) { "maxEvents must be positive" }
    }

    fun enqueue(
        kind: PlaybackOutboxEventKind,
        serverId: String,
        itemId: String,
        sessionId: String,
        positionTicks: Long,
        isPaused: Boolean,
        playMethod: String,
        progressEvent: PlaybackProgressEvent = PlaybackProgressEvent.TimeUpdate,
    ): PlaybackOutboxEvent? {
        if (serverId.isBlank() || itemId.isBlank() || sessionId.isBlank()) return null
        return synchronized(stateLock) {
            val sameSession: (PlaybackOutboxEvent) -> Boolean = {
                it.serverId == serverId && it.itemId == itemId && it.sessionId == sessionId
            }
            val rejectedIndex = persisted.rejectedSessions.indexOfFirst { it.events.any(sameSession) }
            val current =
                (
                    persisted.rejectedSessions
                        .getOrNull(
                            rejectedIndex,
                        )?.events ?: persisted.events
                ).toMutableList()
            val stopped =
                current.firstOrNull {
                    sameSession(it) && it.kind == PlaybackOutboxEventKind.Stopped
                }

            // A delayed callback from the old reporter must not resurrect a session which is
            // already durably terminal.
            if (stopped != null && kind != PlaybackOutboxEventKind.Stopped) {
                return@synchronized stopped
            }

            val existing =
                current.lastOrNull { sameSession(it) && it.kind == kind }?.takeIf {
                    kind != PlaybackOutboxEventKind.Progress ||
                        (it.isTimeUpdate && progressEvent == PlaybackProgressEvent.TimeUpdate)
                }
            val event =
                if (existing != null) {
                    if (kind == PlaybackOutboxEventKind.Started) {
                        // The first start position is the lifecycle boundary; a duplicate is stale.
                        existing
                    } else {
                        existing.copy(
                            positionTicks = positionTicks.coerceAtLeast(0L),
                            isPaused = isPaused,
                            playMethod = playMethod,
                            createdAtEpochMs = nowEpochMs(),
                        )
                    }
                } else {
                    PlaybackOutboxEvent(
                        order = persisted.nextOrder,
                        kind = kind,
                        progressEvent = progressEvent,
                        serverId = serverId,
                        itemId = itemId,
                        sessionId = sessionId,
                        positionTicks = positionTicks.coerceAtLeast(0L),
                        isPaused = isPaused,
                        playMethod = playMethod,
                        createdAtEpochMs = nowEpochMs(),
                    )
                }

            if (existing != null) current[current.indexOf(existing)] = event else current += event
            if (kind == PlaybackOutboxEventKind.Stopped) {
                current.removeAll { sameSession(it) && it.isTimeUpdate }
            }
            val bounded = bound(current)
            val lost =
                current.count { it.kind == PlaybackOutboxEventKind.Stopped } -
                    bounded.count { it.kind == PlaybackOutboxEventKind.Stopped }
            persisted =
                persisted.copy(
                    nextOrder = if (existing == null) persisted.nextOrder + 1L else persisted.nextOrder,
                    events = if (rejectedIndex < 0) bounded else persisted.events,
                    rejectedSessions =
                        persisted.rejectedSessions.mapIndexed { index, rejected ->
                            if (index == rejectedIndex) rejected.copy(events = bounded) else rejected
                        },
                    droppedTerminalEvents = safeAdd(persisted.droppedTerminalEvents, lost.toLong()),
                )
            persistLocked()
            event.takeIf { candidate -> bounded.any { it.order == candidate.order } }
        }
    }

    /** A successful re-login or explicit new play is allowed to retry that server immediately. */
    fun resumeAfterAuthentication(serverId: String) {
        synchronized(stateLock) {
            val resumed =
                persisted.events.map { event ->
                    if (event.serverId == serverId && event.authenticationRequired) {
                        event.copy(
                            authenticationRequired = false,
                            attemptCount = 0,
                            nextAttemptAtEpochMs = 0L,
                        )
                    } else {
                        event
                    }
                }
            if (resumed == persisted.events) return
            persisted = persisted.copy(events = resumed)
            persistLocked()
        }
    }

    /** Server identities with pending work; callers still resolve each id independently. */
    fun pendingServerIds(): Set<String> =
        synchronized(stateLock) {
            persisted.events.mapTo(linkedSetOf(), PlaybackOutboxEvent::serverId)
        }

    suspend fun flush(
        serverId: String,
        deliver: suspend (PlaybackOutboxEvent) -> Result<Unit>,
    ): PlaybackOutboxFlushResult {
        val serverMutex =
            synchronized(stateLock) {
                serverFlushMutexes.getOrPut(serverId) { Mutex() }
            }
        return serverMutex.withLock {
            var deliveredCount = 0
            repeat(MAX_FLUSH_BATCH) {
                val head =
                    synchronized(stateLock) {
                        persisted.events.filter { it.serverId == serverId }.minByOrNull { it.order }
                    } ?: return@withLock resultFor(serverId, deliveredCount)

                val now = nowEpochMs()
                if (head.authenticationRequired || head.nextAttemptAtEpochMs > now) {
                    return@withLock resultFor(serverId, deliveredCount)
                }

                val outcome =
                    try {
                        deliver(head)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Throwable) {
                        Result.failure(error)
                    }
                outcome.exceptionOrNull()?.let { if (it is CancellationException) throw it }
                if (outcome.exceptionOrNull()?.playbackDeliveryFailure() == PlaybackDeliveryFailure.Permanent) {
                    synchronized(stateLock) { rejectSessionLocked(head, now) }
                    return@repeat
                }
                outcome
                    .onSuccess {
                        synchronized(stateLock) {
                            // A progress/stop snapshot may have advanced while this request was in
                            // flight. Acknowledge only the exact payload that reached the server.
                            val current = persisted.events.firstOrNull { it.order == head.order }
                            if (current == head) {
                                persisted =
                                    persisted.copy(
                                        events = persisted.events.filterNot { it.order == head.order },
                                    )
                                persistLocked()
                            }
                        }
                        deliveredCount++
                    }.onFailure { error ->
                        synchronized(stateLock) {
                            val current =
                                persisted.events.firstOrNull { it.order == head.order }
                                    ?: return@synchronized
                            val failure = error.playbackDeliveryFailure()
                            val attempts =
                                if (current.attemptCount == Int.MAX_VALUE) {
                                    Int.MAX_VALUE
                                } else {
                                    current.attemptCount + 1
                                }
                            val updated =
                                current.copy(
                                    attemptCount = attempts,
                                    authenticationRequired =
                                        failure == PlaybackDeliveryFailure.Authentication,
                                    nextAttemptAtEpochMs =
                                        if (failure == PlaybackDeliveryFailure.Authentication) {
                                            Long.MAX_VALUE
                                        } else {
                                            safeAdd(now, playbackOutboxBackoffMs(attempts))
                                        },
                                )
                            persisted =
                                persisted.copy(
                                    events =
                                        persisted.events.map {
                                            if (it.order == head.order) updated else it
                                        },
                                )
                            persistLocked()
                        }
                        return@withLock resultFor(serverId, deliveredCount)
                    }
            }
            resultFor(serverId, deliveredCount)
        }
    }

    private fun rejectSessionLocked(
        head: PlaybackOutboxEvent,
        now: Long,
    ) {
        val sameSession: (PlaybackOutboxEvent) -> Boolean = {
            it.serverId == head.serverId && it.itemId == head.itemId && it.sessionId == head.sessionId
        }
        val rejected = persisted.events.filter(sameSession)
        if (rejected.isEmpty()) return
        persisted =
            persisted.copy(
                events = persisted.events.filterNot(sameSession),
                rejectedSessions =
                    (
                        persisted.rejectedSessions +
                            PlaybackRejectedSession(
                                rejected,
                                now,
                            )
                    ).takeLast(MAX_REJECTED_SESSIONS),
                rejectedSessionWarnings = safeAdd(persisted.rejectedSessionWarnings, 1L),
            )
        AppLog.warning(
            category = "playback.outbox",
            event = "session_rejected",
            message = "Playback reporting session isolated after the server declared it missing",
            attributes = mapOf("eventCount" to rejected.size.toString()),
        )
        persistLocked()
    }

    private fun resultFor(
        serverId: String,
        deliveredCount: Int,
    ): PlaybackOutboxFlushResult =
        synchronized(stateLock) {
            val serverEvents = persisted.events.filter { it.serverId == serverId }
            val head = serverEvents.minByOrNull(PlaybackOutboxEvent::order)
            PlaybackOutboxFlushResult(
                deliveredCount = deliveredCount,
                pendingCount = serverEvents.size,
                authenticationRequired = head?.authenticationRequired == true,
                nextAttemptAtEpochMs =
                    head
                        ?.takeUnless { it.authenticationRequired }
                        ?.nextAttemptAtEpochMs,
            )
        }

    private fun bound(source: List<PlaybackOutboxEvent>): List<PlaybackOutboxEvent> {
        val result = source.sortedBy(PlaybackOutboxEvent::order).toMutableList()
        var terminalEvicted = false
        while (result.size > maxEvents) {
            val removableIndex =
                result.indexOfFirst { it.isTimeUpdate }.takeIf { it >= 0 }
                    ?: result.indexOfFirst { it.kind == PlaybackOutboxEventKind.Progress }.takeIf { it >= 0 }
                    ?: result
                        .indexOfFirst { candidate ->
                            candidate.kind == PlaybackOutboxEventKind.Started &&
                                result.any {
                                    it.serverId == candidate.serverId &&
                                        it.itemId == candidate.itemId &&
                                        it.sessionId == candidate.sessionId &&
                                        it.kind == PlaybackOutboxEventKind.Stopped
                                }
                        }.takeIf { it >= 0 }
                    ?: result.indexOfFirst { it.kind == PlaybackOutboxEventKind.Started }.takeIf { it >= 0 }
                    ?: 0.also { terminalEvicted = true }
            result.removeAt(removableIndex)
        }
        if (terminalEvicted) {
            AppLog.error(
                category = "playback.outbox",
                event = "terminal_capacity_exhausted",
                message = "Playback outbox reached its absolute terminal-event safety limit",
                attributes = mapOf("maxEvents" to maxEvents.toString()),
            )
        }
        return result
    }

    private fun persistLocked() {
        _events.value = persisted.events.sortedBy(PlaybackOutboxEvent::order)
        _droppedTerminalEvents.value = persisted.droppedTerminalEvents
        _rejectedSessionWarnings.value = persisted.rejectedSessionWarnings
        _rejectedSessions.value = persisted.rejectedSessions
        runCatching {
            settings.putString(PLAYBACK_OUTBOX_KEY, json.encodeToString(persisted))
        }.onFailure {
            AppLog.error(
                category = "playback.outbox",
                event = "persist_failed",
                message = "Failed to persist playback reporting outbox",
                throwable = it,
                attributes = mapOf("pendingCount" to persisted.events.size.toString()),
            )
        }
    }

    private fun load(): PersistedPlaybackOutbox {
        val raw = settings.getStringOrNull(PLAYBACK_OUTBOX_KEY) ?: return PersistedPlaybackOutbox()
        return runCatching {
            json.decodeFromString(PersistedPlaybackOutbox.serializer(), raw)
        }.onFailure {
            AppLog.warning(
                category = "playback.outbox",
                event = "stored_outbox_invalid",
                message = "Stored playback reporting outbox could not be decoded",
                throwable = it,
            )
        }.getOrDefault(PersistedPlaybackOutbox())
    }
}

private fun safeAdd(
    value: Long,
    increment: Long,
): Long = if (increment > Long.MAX_VALUE - value) Long.MAX_VALUE else value + increment
