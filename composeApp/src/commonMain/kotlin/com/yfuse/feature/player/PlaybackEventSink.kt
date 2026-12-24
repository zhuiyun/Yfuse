package com.yfuse.feature.player

import com.yfuse.core.data.EmbyRepository
import com.yfuse.core.data.PlaybackEventOutbox
import com.yfuse.core.data.PlaybackOutboxEventKind
import com.yfuse.core.data.PlaybackProgressEvent
import com.yfuse.core.logging.AppLog
import com.yfuse.core.model.PlaybackMethod
import com.yfuse.core.model.SavedServer
import kotlinx.coroutines.withTimeoutOrNull

internal interface PlaybackEventSink {
    suspend fun started(
        itemId: String,
        sessionId: String,
        positionTicks: Long,
        isPaused: Boolean,
    )

    suspend fun progress(
        itemId: String,
        sessionId: String,
        positionTicks: Long,
        isPaused: Boolean,
    )

    suspend fun stopped(
        itemId: String,
        sessionId: String,
        positionTicks: Long,
        isPaused: Boolean,
    )

    suspend fun startedWithMethod(
        itemId: String,
        sessionId: String,
        positionTicks: Long,
        isPaused: Boolean,
        playMethod: String,
    ) = started(itemId, sessionId, positionTicks, isPaused)

    suspend fun progressWithMethod(
        itemId: String,
        sessionId: String,
        positionTicks: Long,
        isPaused: Boolean,
        playMethod: String,
        event: PlaybackProgressEvent = PlaybackProgressEvent.TimeUpdate,
    ) = progress(itemId, sessionId, positionTicks, isPaused)

    suspend fun stoppedWithMethod(
        itemId: String,
        sessionId: String,
        positionTicks: Long,
        isPaused: Boolean,
        playMethod: String,
    ) = stopped(itemId, sessionId, positionTicks, isPaused)

    /** Ends only the server's encoder job; the logical playback session remains active. */
    suspend fun stopEncoding(sessionId: String): Boolean = true
}

/** Keeps the normal durable reporter active for component videos, with no server HTTP events. */
internal object LocalPlaybackEventSink : PlaybackEventSink {
    override suspend fun started(
        itemId: String,
        sessionId: String,
        positionTicks: Long,
        isPaused: Boolean,
    ) = Unit

    override suspend fun progress(
        itemId: String,
        sessionId: String,
        positionTicks: Long,
        isPaused: Boolean,
    ) = Unit

    override suspend fun stopped(
        itemId: String,
        sessionId: String,
        positionTicks: Long,
        isPaused: Boolean,
    ) = Unit
}

internal fun playbackEventSinkFor(
    target: PlaybackReportingTarget,
    serverSinkFor: (PlaybackReportingTarget) -> PlaybackEventSink?,
): PlaybackEventSink? =
    if (target ==
        PlaybackReportingTarget.LocalOnly
    ) {
        LocalPlaybackEventSink
    } else {
        serverSinkFor(target)
    }

internal class EmbyPlaybackEventSink(
    private val repo: EmbyRepository,
    private val server: SavedServer,
) : PlaybackEventSink {
    override suspend fun started(
        itemId: String,
        sessionId: String,
        positionTicks: Long,
        isPaused: Boolean,
    ) {
        repo.reportPlaybackStarted(server, itemId, sessionId, positionTicks, isPaused).getOrThrow()
    }

    override suspend fun progress(
        itemId: String,
        sessionId: String,
        positionTicks: Long,
        isPaused: Boolean,
    ) {
        repo.reportPlaybackProgress(server, itemId, sessionId, positionTicks, isPaused).getOrThrow()
    }

    // Without a method the stop is reported as the default direct play, which left no encoder behind.
    override suspend fun stopped(
        itemId: String,
        sessionId: String,
        positionTicks: Long,
        isPaused: Boolean,
    ) = stoppedWithMethod(itemId, sessionId, positionTicks, isPaused, DEFAULT_PLAY_METHOD)

    override suspend fun startedWithMethod(
        itemId: String,
        sessionId: String,
        positionTicks: Long,
        isPaused: Boolean,
        playMethod: String,
    ) {
        repo
            .reportPlaybackStarted(
                server,
                itemId,
                sessionId,
                positionTicks,
                isPaused,
                playMethod,
            ).getOrThrow()
    }

    override suspend fun progressWithMethod(
        itemId: String,
        sessionId: String,
        positionTicks: Long,
        isPaused: Boolean,
        playMethod: String,
        event: PlaybackProgressEvent,
    ) {
        repo
            .reportPlaybackProgress(
                server,
                itemId,
                sessionId,
                positionTicks,
                isPaused,
                playMethod,
                event,
            ).getOrThrow()
    }

    override suspend fun stoppedWithMethod(
        itemId: String,
        sessionId: String,
        positionTicks: Long,
        isPaused: Boolean,
        playMethod: String,
    ) {
        repo
            .reportPlaybackStopped(
                server,
                itemId,
                sessionId,
                positionTicks,
                isPaused,
                playMethod,
            ).getOrThrow()
        // Only a transcode or a direct stream starts an encoder on the server. Every stopped direct
        // play used to send the cleanup too - to a server that may have been refusing the session.
        if (sessionId.isNotBlank() && playMethod.startsServerEncoder()) stopEncoding(sessionId)
    }

    override suspend fun stopEncoding(sessionId: String): Boolean =
        sessionId.isBlank() || repo.stopTranscoding(server, sessionId).isSuccess
}

/** Whether a reported play method had the server run an encoder that must be ended afterwards. */
internal fun String.startsServerEncoder(): Boolean =
    equals(PlaybackMethod.Transcode.embyValue, ignoreCase = true) ||
        equals(PlaybackMethod.DirectStream.embyValue, ignoreCase = true)

/**
 * Persists before returning to the reporter actor. Network delivery happens on the coordinator's
 * application scope, so a failed request cannot terminate the actor or discard a later stop.
 */
internal class ReliablePlaybackEventSink(
    private val serverId: String,
    private val outbox: PlaybackEventOutbox,
    private val directSink: PlaybackEventSink,
    private val wakeDelivery: (String) -> Unit,
    private val progressSyncEnabled: () -> Boolean = { true },
) : PlaybackEventSink {
    override suspend fun started(
        itemId: String,
        sessionId: String,
        positionTicks: Long,
        isPaused: Boolean,
    ) = submitDefault(
        PlaybackOutboxEventKind.Started,
        itemId,
        sessionId,
        positionTicks,
        isPaused,
    )

    override suspend fun progress(
        itemId: String,
        sessionId: String,
        positionTicks: Long,
        isPaused: Boolean,
    ) = submitDefault(
        PlaybackOutboxEventKind.Progress,
        itemId,
        sessionId,
        positionTicks,
        isPaused,
    )

    override suspend fun stopped(
        itemId: String,
        sessionId: String,
        positionTicks: Long,
        isPaused: Boolean,
    ) = submitDefault(
        PlaybackOutboxEventKind.Stopped,
        itemId,
        sessionId,
        positionTicks,
        isPaused,
    )

    override suspend fun startedWithMethod(
        itemId: String,
        sessionId: String,
        positionTicks: Long,
        isPaused: Boolean,
        playMethod: String,
    ) = submit(
        PlaybackOutboxEventKind.Started,
        itemId,
        sessionId,
        positionTicks,
        isPaused,
        playMethod,
    )

    override suspend fun progressWithMethod(
        itemId: String,
        sessionId: String,
        positionTicks: Long,
        isPaused: Boolean,
        playMethod: String,
        event: PlaybackProgressEvent,
    ) = submit(
        PlaybackOutboxEventKind.Progress,
        itemId,
        sessionId,
        positionTicks,
        isPaused,
        playMethod,
        event,
    )

    override suspend fun stoppedWithMethod(
        itemId: String,
        sessionId: String,
        positionTicks: Long,
        isPaused: Boolean,
        playMethod: String,
    ) {
        // Server resources belong to this session even when the user disabled progress sync.
        if (!progressSyncEnabled()) {
            if (sessionId.isNotBlank() && playMethod.startsServerEncoder()) {
                withTimeoutOrNull(5_000L) { directSink.stopEncoding(sessionId) }
            }
            return
        }
        submit(PlaybackOutboxEventKind.Stopped, itemId, sessionId, positionTicks, isPaused, playMethod)
    }

    override suspend fun stopEncoding(sessionId: String): Boolean = directSink.stopEncoding(sessionId)

    private fun submitDefault(
        kind: PlaybackOutboxEventKind,
        itemId: String,
        sessionId: String,
        positionTicks: Long,
        isPaused: Boolean,
    ) = submit(
        kind,
        itemId,
        sessionId,
        positionTicks,
        isPaused,
        DEFAULT_PLAY_METHOD,
    )

    private fun submit(
        kind: PlaybackOutboxEventKind,
        itemId: String,
        sessionId: String,
        positionTicks: Long,
        isPaused: Boolean,
        playMethod: String,
        event: PlaybackProgressEvent = PlaybackProgressEvent.TimeUpdate,
    ) {
        // The reporter continues persisting Yfuse's local resume state while this remote
        // transport is disabled. Checking at submit time also covers a switch changed mid-play.
        if (!progressSyncEnabled()) return
        val accepted =
            outbox.enqueue(
                kind = kind,
                progressEvent = event,
                serverId = serverId,
                itemId = itemId,
                sessionId = sessionId,
                positionTicks = positionTicks,
                isPaused = isPaused,
                playMethod = playMethod,
            )
        if (accepted == null) {
            AppLog.error(
                category = "playback.outbox",
                event = "event_rejected",
                message = "Playback report could not be queued",
                attributes =
                    mapOf(
                        "serverId" to serverId,
                        "kind" to kind.name,
                    ),
            )
            return
        }
        wakeDelivery(serverId)
    }
}

private const val DEFAULT_PLAY_METHOD = "DirectPlay"
