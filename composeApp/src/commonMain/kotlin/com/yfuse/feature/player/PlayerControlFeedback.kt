package com.yfuse.feature.player

import com.yfuse.core.sync.WatchChatMessage

/**
 * What a just-picked track is called, for the acknowledgement HUD.
 *
 * The list is this frame's, so a track that has already gone — a downloaded subtitle replaced by
 * the next search — still gets a name rather than an id. 关闭 is not in any list and never will be.
 */
internal fun trackLabel(
    tracks: List<EngineTrack>,
    id: String,
): String =
    when {
        id == EngineTrack.OFF -> "关闭"
        else -> tracks.firstOrNull { it.id == id }?.label ?: "已切换"
    }

/**
 * True once the current item has finished and stands on its last frame.
 *
 * [PlaybackState.ended] says so for most engines. A player told to stop at the end of a queue item
 * — 自动播放下一集 off, 取消 on the next-up card, 睡眠定时's 本集结束 — does not end it: it pauses on
 * the final frame with the next item still queued, and resuming runs straight into that one. To
 * whoever is watching, that pause is the end of the episode, not a pause in the middle of it.
 */
internal fun playbackStoppedAtItemEnd(state: PlaybackState): Boolean =
    state.error == null &&
        (
            state.ended ||
                (
                    state.hasNext &&
                        !state.playing &&
                        !state.buffering &&
                        state.durationMs > 0L &&
                        state.remainingMs <= ITEM_END_SLACK_MS
                )
        )

/** A queue item parked this close to its end has, for the viewer, ended. */
private const val ITEM_END_SLACK_MS = 1_000L

/**
 * The manual 跳过片头 / 跳过片尾 pill: up on its own for the first seconds after playback enters the
 * segment ([segmentJustEntered]) whatever the controls are doing, and with the controls after that.
 * Never while an automatic skip counts down; that pill speaks for the segment then.
 */
internal fun shouldShowManualSkipPill(
    segmentLabel: String?,
    countdownSeconds: Int?,
    controlsVisible: Boolean,
    segmentJustEntered: Boolean,
): Boolean = segmentLabel != null && countdownSeconds == null && (controlsVisible || segmentJustEntered)

/**
 * Where a double tap on a side of the picture lands, [deltaMs] from [positionMs]. Null while the
 * duration is unknown — a file still opening, the next episode loading, a live stream — where the
 * clamp could only land on 0:00 and restart the episode over the resume point it was opening at.
 */
internal fun doubleTapSeekTarget(
    positionMs: Long,
    durationMs: Long,
    deltaMs: Long,
): Long? = if (durationMs <= 0L) null else (positionMs + deltaMs).coerceIn(0L, durationMs)

/** What the gesture HUD says as a gesture or a key starts playback, and as one pauses it. */
private const val HUD_PLAY = "播放"
private const val HUD_PAUSE = "暂停"

/** The HUD's word for a play/pause key or gesture, given whether playback was [playing] before it. */
internal fun playPauseHud(playing: Boolean): String = if (playing) HUD_PAUSE else HUD_PLAY

/**
 * The gesture HUD's line while [centreKeysShown] — the paused key or the ending's keys — hold the
 * middle of the frame. Everything is still said, beneath them, except 播放 and 暂停: the keys say
 * that already, and the double tap that pauses would only stack the word on the key it brought up.
 */
internal fun gestureHudLine(
    message: String?,
    centreKeysShown: Boolean,
): String? = message?.takeUnless { centreKeysShown && (it == HUD_PLAY || it == HUD_PAUSE) }

/** How a send that 发送弹幕 asked for stands, as the player's 弹幕 state tells it. */
internal enum class DanmakuSendProgress {
    InFlight,
    Sent,
    Failed,
}

/**
 * Read once a send has been asked for. The source marks the send as under way before the request
 * returns, so not sending with no error means it has gone through already — however soon after the
 * press that was.
 */
internal fun danmakuSendProgress(
    sending: Boolean,
    error: String?,
): DanmakuSendProgress =
    when {
        sending -> DanmakuSendProgress.InFlight
        error != null -> DanmakuSendProgress.Failed
        else -> DanmakuSendProgress.Sent
    }

/**
 * Where 有新消息 is measured from: the newest line someone else wrote. Your own never count — a
 * pending one carries a negative local id and the server's echo of it a new one, and either used to
 * light the dot for a sticker you had just sent.
 */
internal fun chatReadMark(messages: List<WatchChatMessage>): Long? = messages.lastOrNull { !it.isMine }?.id

/** 有新消息: someone else has written since [readMark], or at all while nothing has been read. */
internal fun hasUnreadChat(
    messages: List<WatchChatMessage>,
    readMark: Long?,
): Boolean {
    val latest = chatReadMark(messages) ?: return false
    return readMark == null || latest > readMark
}
