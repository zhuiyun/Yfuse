package com.yfuse.core.handoff

import com.yfuse.core.data.WatchTogetherPreferences
import com.yfuse.core.sync.WatchTogetherClient
import com.yfuse.core.sync.WatchTogetherState
import com.yfuse.watch.protocol.WatchProtocol
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import java.util.UUID

/** Inside the vault only. Requests and room-only cards have separate authenticated data from
 * normal playback so older builds cannot offer to take over an idle guest or a room host. */
@Serializable
data class TogetherCard(
    val ticket: String,
    val room: String? = null,
    val requestFor: String? = null,
    val requestedAt: Long = 0L,
) {
    fun valid(): Boolean =
        ticket.length == 36 &&
            (room == null || WatchProtocol.isValidRoomCode(room)) &&
            (requestFor == null || (requestFor.length in 1..128 && room == null))

    override fun toString(): String = "TogetherCard(redacted)"
}

interface HandoffWatchRooms {
    val state: StateFlow<WatchTogetherState>

    fun host(key: String)

    fun join(
        code: String,
        key: String,
    )

    fun cancelJoin(code: String)
}

internal class AccountWatchRooms(
    private val client: WatchTogetherClient,
) : HandoffWatchRooms {
    override val state = client.state

    override fun host(key: String) = client.createHandoffRoom(WatchTogetherPreferences.DEFAULT_ENDPOINT, key)

    override fun join(
        code: String,
        key: String,
    ) {
        // An existing member needs the resume capability even when arriving from the device banner.
        val endpoint = WatchTogetherPreferences.DEFAULT_ENDPOINT
        if (client.resumableRoom.value?.roomCode == code) {
            client.rejoinPersistedRoom(endpoint)
        } else {
            client.joinRoomFromInvite(endpoint, code, key)
        }
    }

    override fun cancelJoin(code: String) = client.cancelPendingInvite(code)
}

private val WatchTogetherState.occupied: Boolean
    get() = connected || connecting || reconnecting || roomCode != null

/** A ticket is scoped to one uninterrupted playback on one device. It is never a pull id. */
internal class HandoffTogether(
    private val rooms: HandoffWatchRooms,
) {
    private var current: HandoffMedia? = null
    private var requestedTicket: String? = null
    private var lastRequestAt = Long.MIN_VALUE
    var request: HandoffMedia? = null
        private set

    fun presence(media: HandoffMedia?): HandoffMedia? {
        val state = rooms.state.value
        if (media == null ||
            (
                state.occupied &&
                    (!state.connected || !state.isHost || state.roomCode == null || state.mediaKey != media.mediaKey)
            )
        ) {
            // Keep the ticket during host creation, so the guest can match the reply.
            if (media == null || !state.connecting) current = null
            return null
        }
        val ticket = current?.takeIf { it.sameItem(media) }?.together?.ticket ?: UUID.randomUUID().toString()
        return media.copy(together = TogetherCard(ticket, room = state.roomCode)).also { current = it }
    }

    fun answer(
        session: String,
        media: HandoffMedia?,
        command: HandoffMedia,
        serverNow: Long,
    ) {
        val card = command.together ?: return
        val offered = current ?: return
        if (card.requestFor != session ||
            card.ticket != offered.together?.ticket ||
            media == null ||
            !offered.sameItem(media) ||
            !offered.sameItem(command) ||
            serverNow - card.requestedAt !in -2_000L..25_000L ||
            rooms.state.value.occupied
        ) {
            return
        }
        if (requestedTicket == card.ticket && card.requestedAt <= lastRequestAt) return
        requestedTicket = card.ticket
        lastRequestAt = card.requestedAt
        rooms.host(media.mediaKey)
    }

    suspend fun watch(
        target: HandoffElsewhere,
        card: HandoffMedia,
        now: Long,
        ready: () -> Boolean,
        waitForRoom: suspend () -> HandoffMedia?,
    ): String? {
        if (rooms.state.value.occupied) return "请先退出当前一起看房间"
        val offer = card.together ?: return "请先在另一台设备更新 Yfuse，再使用一起看"
        val code =
            offer.room ?: run {
                request = card.copy(title = "", together = offer.copy(requestFor = target.sessionId, requestedAt = now))
                val reply =
                    try {
                        withTimeoutOrNull(25_000L) { waitForRoom() }
                    } finally {
                        request = null
                    }
                if (reply == null || !reply.sameItem(card) || reply.together?.ticket != offer.ticket) {
                    return "对方已切换影片或未响应，请稍后重试"
                }
                reply.together.room ?: return "对方未能创建房间，请重试"
            }
        if (!ready() || rooms.state.value.occupied) return "当前播放状态已变化，请重试"
        var joined = false
        try {
            rooms.join(code, card.mediaKey)
            // The existing room follower opens the exact episode from the host timeline.
            val result =
                withTimeoutOrNull(15_000L) {
                    rooms.state.first { it.connected || (!it.connecting && !it.reconnecting) }
                }
            joined = result?.connected == true && result.roomCode == code && !result.isHost
            return if (joined) null else result?.error ?: "未能加入房间，请稍后重试"
        } finally {
            if (!joined) rooms.cancelJoin(code)
        }
    }

    private fun HandoffMedia.sameItem(other: HandoffMedia): Boolean =
        mediaKey == other.mediaKey &&
            profileId == other.profileId &&
            serverId == other.serverId &&
            itemId == other.itemId &&
            mediaSourceId == other.mediaSourceId
}
