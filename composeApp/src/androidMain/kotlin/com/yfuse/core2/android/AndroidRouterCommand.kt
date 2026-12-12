package com.yfuse.core2.android

import com.yfuse.core2.api.YAudioEffect
import com.yfuse.core2.api.YPlaybackRoute
import com.yfuse.core2.api.YPlayer
import com.yfuse.core2.api.YTrackType
import com.yfuse.core2.api.YVideoOutput
import kotlinx.coroutines.CompletableDeferred

internal sealed interface AndroidRouterCommand {
    data class SetAudioDelay(
        val delayMs: Long,
    ) : AndroidRouterCommand

    data class SetAudioEffect(
        val effect: YAudioEffect,
    ) : AndroidRouterCommand

    data class AdaptiveTransition(
        val fromChild: YPlayer,
        val globalPositionMs: Long,
        val target: YAdaptivePlaybackTarget?,
    ) : AndroidRouterCommand

    data object ApplyChildSettings : AndroidRouterCommand

    data object Prepare : AndroidRouterCommand

    data object Play : AndroidRouterCommand

    data object Pause : AndroidRouterCommand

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
        val index: Int,
        val positionMs: Long,
        val renewProbeBudget: Boolean = false,
    ) : AndroidRouterCommand

    /**
     * [renewProbeBudget] grants a bounded retry its own deadline. Transport retries are
     * limited by their route counter; a deadline that cancelled the old sockets must not
     * cancel the replacement before it can open the source.
     */
    data class RecoverSameRoute(
        val fromChild: YPlayer,
        val positionMs: Long,
        val route: YPlaybackRoute,
        val renewProbeBudget: Boolean = false,
    ) : AndroidRouterCommand

    data class FallbackToSoftware(
        val index: Int,
        val positionMs: Long,
        val renewProbeBudget: Boolean = false,
    ) : AndroidRouterCommand

    data class FallbackToEnhanced(
        val fromChild: YPlayer,
        val positionMs: Long,
        val renewProbeBudget: Boolean = false,
    ) : AndroidRouterCommand
}
