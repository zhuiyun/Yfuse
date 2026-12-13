package com.yfuse.core2.android

import com.yfuse.core2.api.YAudioEffect
import com.yfuse.core2.api.YPlaybackRoute
import com.yfuse.core2.api.YPlayer
import com.yfuse.core2.api.YTrackType
import com.yfuse.core2.api.YVideoOutput
import kotlinx.coroutines.CompletableDeferred
import java.util.concurrent.atomic.AtomicReference

internal sealed interface AndroidRouterCommand {
    /** Decoder callbacks stay with the instance that emitted them, even on a same-item retry. */
    sealed interface FromChild : AndroidRouterCommand {
        val fromChild: YPlayer

        fun belongsTo(active: YPlayer?): Boolean = fromChild === active
    }

    data class Advance(
        override val fromChild: YPlayer,
        val seekRevision: Long,
    ) : FromChild

    data class SetAudioDelay(
        val delayMs: Long,
    ) : AndroidRouterCommand

    data class SetAudioEffect(
        val effect: YAudioEffect,
    ) : AndroidRouterCommand

    data class AdaptiveTransition(
        override val fromChild: YPlayer,
        val globalPositionMs: Long,
        val target: YAdaptivePlaybackTarget?,
    ) : FromChild

    data object ApplyChildSettings : AndroidRouterCommand

    data object Prepare : AndroidRouterCommand

    class SetPlayback(
        val requested: Boolean,
    ) : AndroidRouterCommand

    data object Retry : AndroidRouterCommand

    data object QueueExtended : AndroidRouterCommand

    data object QueueUpdated : AndroidRouterCommand

    data object PreparationBoundaryChanged : AndroidRouterCommand

    data object AudioRouteChanged : AndroidRouterCommand

    data class NextItemPreloaded(
        val fromChild: YPlayer,
        val route: PreloadedNextRoute,
        val revision: Long,
    ) : AndroidRouterCommand

    data class SeekPending(
        val ticket: AndroidRouterSeeks.Ticket,
    ) : AndroidRouterCommand

    data class SetSpeed(
        val speed: Float,
    ) : AndroidRouterCommand

    data class SecondarySubtitleOffset(
        val offsetMs: Long,
    ) : AndroidRouterCommand

    data class SelectSecondarySubtitle(
        val id: String,
    ) : AndroidRouterCommand

    data class SelectTrack(
        val type: YTrackType,
        val id: String,
    ) : AndroidRouterCommand

    data class SetVideoOutput(
        val output: YVideoOutput?,
        /** Completed once the old output can no longer be rendered into; see [YPlayer.detachVideoOutput]. */
        val detached: CompletableDeferred<Unit>? = null,
    ) : AndroidRouterCommand

    data class SelectItem(
        val itemId: String,
    ) : AndroidRouterCommand

    data class FallbackFromTunnel(
        override val fromChild: YPlayer,
        val positionMs: Long,
        val renewProbeBudget: Boolean = false,
    ) : FromChild

    /**
     * [renewProbeBudget] grants a bounded retry its own deadline. Transport retries are
     * limited by their route counter; a deadline that cancelled the old sockets must not
     * cancel the replacement before it can open the source.
     */
    data class RecoverSameRoute(
        override val fromChild: YPlayer,
        val positionMs: Long,
        val route: YPlaybackRoute,
        val renewProbeBudget: Boolean = false,
    ) : FromChild

    data class FallbackToSoftware(
        override val fromChild: YPlayer,
        val positionMs: Long,
        val renewProbeBudget: Boolean = false,
    ) : FromChild

    data class FallbackToEnhanced(
        override val fromChild: YPlayer,
        val positionMs: Long,
        val renewProbeBudget: Boolean = false,
    ) : FromChild
}

/** A newer selection or playback request supersedes a queued command, even with the same value. */
internal class PendingRouterCommand<T : AndroidRouterCommand> {
    private val pending = AtomicReference<T?>(null)

    fun offer(command: T): T = command.also(pending::set)

    fun latest(): T? = pending.get()

    fun consume(command: T): Boolean = pending.compareAndSet(command, null)
}
