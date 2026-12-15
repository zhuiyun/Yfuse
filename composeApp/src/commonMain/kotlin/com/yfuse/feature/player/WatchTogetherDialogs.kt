package com.yfuse.feature.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.AppShapes
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.ConfirmDialog
import com.yfuse.core.designsystem.DarkPalette
import com.yfuse.core.designsystem.GlassDialog
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.OverlayButton
import com.yfuse.core.designsystem.OverlayButtonTone
import com.yfuse.core.designsystem.OverlayHeader
import com.yfuse.core.designsystem.PageLoadingSkeleton
import com.yfuse.core.designsystem.SegmentedRow
import com.yfuse.core.designsystem.SkeletonHandoff
import com.yfuse.core.designsystem.WatchAvatar
import com.yfuse.core.designsystem.cinemaReadyRing
import com.yfuse.core.designsystem.contentHandoff
import com.yfuse.core.designsystem.glass
import com.yfuse.core.designsystem.motionItems
import com.yfuse.core.designsystem.pressable
import com.yfuse.core.designsystem.rememberAccentColorsForSurface
import com.yfuse.core.designsystem.touchTarget
import com.yfuse.core.sync.WatchControlMode
import com.yfuse.core.sync.WatchInvite
import com.yfuse.core.sync.WatchNetworkQuality
import com.yfuse.core.sync.WatchParticipant
import com.yfuse.core.sync.WatchTogetherClient
import com.yfuse.core.sync.allConfirmed
import com.yfuse.core.sync.cinemaReady
import com.yfuse.feature.watch.CopyableRoomCode
import org.koin.core.context.GlobalContext
import com.yfuse.core.designsystem.ThemeText as Text

/**
 * In-player watch-together control. Since the entry points moved to where people actually
 * decide what to watch — 详情页 for hosting, an invite link for joining — this is now the
 * recovery path: "we're already watching, pull someone in."
 *
 * The relay address is deliberately not asked for here. It's infrastructure with a working
 * default, it belongs in 「我的」's settings, and putting it in front of someone mid-film (as
 * a required field, with both buttons disabled until it validated) was the single biggest
 * obstacle in the old flow.
 */
@Composable
internal fun WatchTogetherDialog(
    endpoint: String,
    connecting: Boolean,
    connected: Boolean,
    roomCode: String?,
    isHost: Boolean,
    canControl: Boolean,
    controlMode: WatchControlMode,
    participantCount: Int,
    participants: List<WatchParticipant>,
    error: String?,
    controlRequested: Boolean,
    currentMediaTitle: String,
    onCreate: (String) -> Unit,
    onJoin: (String, String) -> Unit,
    onLeave: () -> Unit,
    onRequestControl: () -> Unit,
    onSetControlMode: (WatchControlMode) -> Unit,
    onSetModerator: (String, Boolean) -> Unit,
    onKickParticipant: (String) -> Unit,
    /** The player on screen, which says which entries it can start and starts them; null offers none. */
    playlistTarget: WatchPlaylistTarget?,
    onDismiss: () -> Unit,
) {
    var roomDraft by remember { mutableStateOf("") }
    var kickCandidate by remember { mutableStateOf<WatchParticipant?>(null) }
    var leaveConfirmOpen by remember { mutableStateOf(false) }
    val normalizedRoom = WatchInvite.normalizeCode(roomDraft)
    val palette = LocalPalette.current
    val accent = rememberAccentColorsForSurface(dark = true)
    val watchClient = remember { GlobalContext.get().get<WatchTogetherClient>() }
    val playlist by watchClient.roomPlaylist.state.collectAsState()
    val liveRoom by watchClient.state.collectAsState()
    val canEditPlaylist =
        isHost || participants.firstOrNull { it.isSelf }?.isModerator == true

    GlassDialog(onDismiss = onDismiss) {
        OverlayHeader(
            title = "一起看",
            subtitle =
                if (connected) {
                    val control = if (canControl) "你可控制播放" else "跟随播放"
                    "${currentMediaTitle.ifBlank { "当前影片" }} · ${controlMode.label} · $control"
                } else {
                    "${currentMediaTitle.ifBlank { "当前影片" }} · 每位成员使用自己的片源，房间只同步播放状态。"
                },
            onClose = onDismiss,
        )
        SkeletonHandoff(
            loading = connecting && !connected,
            modifier = Modifier.fillMaxWidth().heightIn(min = if (connecting && !connected) 210.dp else 0.dp),
            skeleton = { PageLoadingSkeleton(rows = 1) },
        ) {
            if (connected) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .contentHandoff(connected to connecting)
                        .glass(AppShapes.card, palette.card2, palette.border)
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    CopyableRoomCode(
                        roomCode = roomCode.orEmpty(),
                        style = AppTypography.display.strong,
                        color = accent.accent,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        "${if (isHost) {
                            "房主"
                        } else if (canControl) {
                            "可控制"
                        } else {
                            "成员"
                        }} · " +
                            "$participantCount 人在线 · ${participants.count { it.ready }} 人就绪",
                        style = AppTypography.caption.medium,
                        color = palette.sub2,
                        modifier = Modifier.fillMaxWidth(),
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
        if (connected) {
            if (isHost) {
                Text(
                    "控制权限",
                    style = AppTypography.caption.medium,
                    color = palette.sub2,
                    modifier = Modifier.padding(top = 12.dp, bottom = 6.dp),
                )
                SegmentedRow(
                    options = WatchControlMode.entries.map { it.label },
                    selectedIndex = WatchControlMode.entries.indexOf(controlMode),
                    onSelect = { onSetControlMode(WatchControlMode.entries[it]) },
                )
                if (controlMode == WatchControlMode.Moderators) {
                    Text(
                        "可在下方设置管理员或移出成员",
                        style = AppTypography.caption.medium,
                        color = palette.sub2,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            }
            if (participants.isNotEmpty()) {
                LazyRow(
                    Modifier.fillMaxWidth().padding(top = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    motionItems(participants, key = { it.clientId }) { participant ->
                        Column(
                            Modifier
                                .width(108.dp)
                                .then(Modifier),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            WatchAvatar(
                                participant.avatarId,
                                32.dp,
                                modifier = Modifier.cinemaReadyRing(participant.cinemaReady(), accent.accent),
                            )
                            Text(
                                when {
                                    participant.isSelf -> "我"
                                    participant.isHost -> "${participant.name} · 房主"
                                    participant.isModerator -> "${participant.name} · 管理员"
                                    participant.canControl -> "${participant.name} · 可控制"
                                    else -> participant.name
                                },
                                style = AppTypography.caption.medium,
                                color = palette.sub2,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                participant.playbackStatusLabel,
                                modifier = Modifier.contentHandoff(participant.playbackStatusLabel),
                                style = AppTypography.caption.medium,
                                color =
                                    when {
                                        !participant.mediaAvailable -> DarkPalette.error
                                        participant.buffering -> com.yfuse.core.designsystem.Semantic.Buffering
                                        participant.ready -> accent.accent
                                        else -> palette.sub2
                                    },
                                maxLines = 1,
                            )
                            Text(
                                participant.networkStatusLabel,
                                style = AppTypography.caption.medium,
                                color =
                                    when (participant.networkQuality) {
                                        WatchNetworkQuality.Excellent -> accent.accent
                                        WatchNetworkQuality.Fair -> com.yfuse.core.designsystem.Semantic.Buffering
                                        WatchNetworkQuality.Poor -> DarkPalette.error
                                        WatchNetworkQuality.Unknown -> palette.sub2
                                    },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (isHost && !participant.isHost && !participant.isSelf) {
                                if (controlMode == WatchControlMode.Moderators) {
                                    Text(
                                        if (participant.isModerator) "取消管理员" else "设为管理员",
                                        style = AppTypography.caption.medium,
                                        color = accent.accent,
                                        modifier =
                                            Modifier
                                                .pressable {
                                                    onSetModerator(
                                                        participant.clientId,
                                                        !participant.isModerator,
                                                    )
                                                }.touchTarget(),
                                    )
                                }
                                Text(
                                    "移出房间",
                                    style = AppTypography.caption.medium,
                                    color = DarkPalette.error,
                                    modifier =
                                        Modifier
                                            .pressable {
                                                kickCandidate = participant
                                            }.touchTarget(),
                                )
                            }
                        }
                    }
                }
            }

            WatchLobby(watchClient, playlistTarget)
            if (playlist.supported) {
                Text(
                    "房间播放列表 · ${playlist.entries.size}",
                    style = AppTypography.caption.medium,
                    color = palette.sub2,
                    modifier = Modifier.padding(top = 12.dp, bottom = 2.dp),
                )
                if (playlist.entries.isEmpty()) {
                    Text(
                        "暂无内容。主持人或管理员可以把当前播放加入列表。",
                        style = AppTypography.caption.medium,
                        color = palette.sub2,
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        playlist.entries.forEachIndexed { index, entry ->
                            val active = entry.mediaKey == liveRoom.mediaKey
                            // Only what this device's queue holds can be started from here; the
                            // rest says so instead of offering a 播放 that could do nothing.
                            val queueIndex = playlistTarget?.indexOf(entry.mediaKey)
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .glass(AppShapes.control, palette.card2, palette.border)
                                    .padding(horizontal = 12.dp, vertical = 9.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        entry.title,
                                        style = AppTypography.body.medium,
                                        color = if (active) accent.accent else palette.text,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (active) {
                                        Text(
                                            "正在播放",
                                            style = AppTypography.caption.medium,
                                            color = accent.accent,
                                        )
                                    } else if (canControl && queueIndex == null) {
                                        Text(
                                            "不在本机播放队列中",
                                            style = AppTypography.caption.medium,
                                            color = palette.sub2,
                                        )
                                    }
                                }
                                if (canControl && !active && queueIndex != null) {
                                    PlaylistAction("播放", enabled = !playlist.mutationPending) {
                                        // A queue index came from this target, so it is there.
                                        playlistTarget.play(queueIndex)
                                    }
                                }
                                if (canEditPlaylist) {
                                    PlaylistAction("上移", enabled = index > 0 && !playlist.mutationPending) {
                                        watchClient.roomPlaylist.move(entry.id, index - 1)
                                    }
                                    PlaylistAction(
                                        "下移",
                                        enabled = index < playlist.entries.lastIndex && !playlist.mutationPending,
                                    ) {
                                        watchClient.roomPlaylist.move(entry.id, index + 1)
                                    }
                                    PlaylistAction("删除", enabled = !playlist.mutationPending, destructive = true) {
                                        watchClient.roomPlaylist.remove(entry.id)
                                    }
                                }
                            }
                        }
                    }
                }
                if (canEditPlaylist) {
                    val currentKey = liveRoom.mediaKey
                    OverlayButton(
                        label = if (playlist.mutationPending) "播放列表更新中…" else "添加当前播放",
                        onClick = {
                            currentKey?.let {
                                watchClient.roomPlaylist.add(
                                    mediaKey = it,
                                    title = currentMediaTitle.ifBlank { "当前播放" },
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        enabled = !playlist.mutationPending && currentKey != null,
                    )
                }
                playlist.error?.let { message ->
                    Text(
                        message,
                        style = AppTypography.caption.medium,
                        color = DarkPalette.error,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }

            error?.let {
                Spacer(Modifier.height(8.dp))
                Text(it, style = AppTypography.caption.medium, color = DarkPalette.error)
            }
            if (!canControl) {
                // Deliberately still enabled once asked: a host who never answers would
                // otherwise leave this pinned on "waiting" with no way to ask again.
                OverlayButton(
                    label = if (controlRequested) "再次请求控制权" else "请求控制权",
                    onClick = onRequestControl,
                    modifier = Modifier.fillMaxWidth().padding(top = 14.dp),
                    tone = OverlayButtonTone.Primary,
                )
                if (controlRequested) {
                    Text(
                        "已发送请求，等待房主响应。",
                        style = AppTypography.caption.medium,
                        color = palette.sub2,
                        modifier = Modifier.fillMaxWidth().padding(top = 7.dp),
                        textAlign = TextAlign.Center,
                    )
                }
            }
            OverlayButton(
                label = "退出房间",
                onClick = { leaveConfirmOpen = true },
                modifier = Modifier.fillMaxWidth().padding(top = 14.dp),
                tone = OverlayButtonTone.Destructive,
            )
        } else {
            WatchInput(
                value = normalizedRoom,
                placeholder = "输入 6 位房间码",
                onValueChange = { roomDraft = it },
            )
            error?.let {
                Spacer(Modifier.height(7.dp))
                Text(it, style = AppTypography.caption.medium, color = DarkPalette.error)
            }
            Row(
                Modifier.fillMaxWidth().padding(top = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OverlayButton(
                    label = if (connecting) "连接中…" else "创建房间",
                    onClick = { onCreate(endpoint) },
                    modifier = Modifier.weight(1f),
                    tone = OverlayButtonTone.Primary,
                    enabled = !connecting,
                )
                OverlayButton(
                    label = "加入房间",
                    onClick = { onJoin(endpoint, normalizedRoom) },
                    modifier = Modifier.weight(1f),
                    enabled = WatchInvite.isCompleteCode(normalizedRoom) && !connecting,
                )
            }
        }
    }

    kickCandidate?.let { participant ->
        ConfirmDialog(
            title = "移出成员",
            message = "确定将 ${participant.name} 移出房间吗？对方将无法再次加入当前房间。",
            confirmLabel = "移出",
            onConfirm = {
                onKickParticipant(participant.clientId)
                kickCandidate = null
            },
            onDismiss = { kickCandidate = null },
            destructive = true,
        )
    }

    // A host leaving changes the room for everyone in it, so the message says what the server does:
    // it holds a departed host's place for a 20-second reconnect window, then hands the room to
    // whoever is still in it, and sweeps an empty room a few minutes later.
    if (leaveConfirmOpen) {
        ConfirmDialog(
            title = "退出房间",
            message =
                if (isHost) {
                    "你是房主。退出后约 20 秒，房主会转交给房间里的其他成员；房间里没有其他人时，几分钟后房间会关闭。"
                } else {
                    "退出后将不再与房间同步播放，之后仍可用房间码重新加入。"
                },
            confirmLabel = "退出房间",
            onConfirm = {
                onLeave()
                leaveConfirmOpen = false
            },
            onDismiss = { leaveConfirmOpen = false },
            destructive = true,
        )
    }
}

@Composable
private fun PlaylistAction(
    label: String,
    enabled: Boolean,
    destructive: Boolean = false,
    onClick: () -> Unit,
) {
    val palette = LocalPalette.current
    Text(
        label,
        style = AppTypography.caption.medium,
        color =
            when {
                !enabled -> palette.hint
                destructive -> DarkPalette.error
                else -> palette.sub2
            },
        modifier =
            Modifier
                .pressable { if (enabled) onClick() }
                .touchTarget(),
        maxLines = 1,
    )
}

/**
 * Host side of the control handoff: a member has asked to drive the room.
 *
 * Both answers are explicit. Granting moves the timeline to them — this device becomes a
 * follower and its own controls lock — and denying tells the asker so, rather than letting
 * the request expire into silence.
 */
@Composable
internal fun ControlRequestDialog(
    requesterName: String,
    onGrant: () -> Unit,
    onDeny: () -> Unit,
) {
    GlassDialog(onDismiss = onDeny) {
        OverlayHeader(
            title = "控制权请求",
            subtitle = "$requesterName 想要控制这个房间。交出后由对方掌握播放、暂停、进度和集数，你会跟随他们。",
            onClose = onDeny,
        )
        Row(
            Modifier.fillMaxWidth().padding(top = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            OverlayButton(
                label = "拒绝",
                onClick = onDeny,
                modifier = Modifier.weight(1f),
            )
            OverlayButton(
                label = "交给对方",
                onClick = onGrant,
                modifier = Modifier.weight(1f),
                tone = OverlayButtonTone.Primary,
            )
        }
    }
}

@Composable
private fun WatchInput(
    value: String,
    placeholder: String,
    onValueChange: (String) -> Unit,
    keyboardType: KeyboardType = KeyboardType.Text,
) {
    val palette = LocalPalette.current
    val accent = rememberAccentColorsForSurface(dark = true)
    Box(
        Modifier
            .fillMaxWidth()
            .glass(AppShapes.control, palette.card2, palette.border)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        if (value.isBlank()) {
            Text(
                placeholder,
                style = AppTypography.body.medium,
                color = palette.hint,
                maxLines = 1,
            )
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = AppTypography.body.medium.copy(color = palette.text),
            cursorBrush = SolidColor(accent.accent),
            keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
internal fun WatchLobby(
    client: WatchTogetherClient,
    target: WatchPlaylistTarget?,
) {
    val state by client.state.collectAsState()
    val playlist by client.roomPlaylist.state.collectAsState()
    val anchor by client.timeline.collectAsState()
    val self = state.participants.firstOrNull { it.isSelf } ?: return
    if (self.lobbyVoted == null || !state.connected) return
    val palette = LocalPalette.current
    val all = state.allConfirmed(anchor)
    var seconds by remember(all, anchor) { mutableStateOf(3) }
    androidx.compose.runtime.LaunchedEffect(all, anchor) {
        if (all) {
            repeat(3) {
                kotlinx.coroutines.delay(1000)
                seconds--
            }
        }
    }
    val ready = anchor != null && self.confirmedSequence == anchor?.seq
    val tip =
        when {
            all -> "准备开播 · $seconds 秒"
            anchor?.paused != true -> "先暂停影片，再核对版本和字幕"
            !self.ready -> "等待本机就绪"
            ready -> "已确认 · 等待其他成员"
            else -> "核对片长与所选字幕后确认"
        }
    Text("共看准备室 · $tip", style = AppTypography.body.strong, color = palette.text)
    val lengths = state.participants.mapNotNull { it.durationMs }
    if (lengths.isNotEmpty()) {
        Text(
            "本机 ${self.durationMs?.let {
                formatTime(
                    it,
                )
            } ?: "未知"} · 片长最大相差 ${(lengths.max() - lengths.min()) / 1000} 秒",
            style = AppTypography.caption.medium,
            color = palette.sub,
        )
    }
    if (anchor?.paused == true) {
        androidx.compose.material3.TextButton(
            enabled = ready || self.ready && self.mediaAvailable,
            onClick = { client.confirmVersion(if (ready) -1L else anchor?.seq ?: -1L) },
        ) { Text(if (ready) "取消准备" else "版本与字幕已确认") }
    }
    if (playlist.entries.isEmpty()) return
    val voted = state.participants.count { it.lobbyVoted == true }
    Text(
        "一起挑片 · $voted / ${state.participants.size} 人已选 · 只公布共同选择",
        style = AppTypography.caption.medium,
        color = palette.sub,
    )
    if (self.lobbyVoted != true) {
        val available = playlist.entries.filter { target?.indexOf(it.mediaKey) != null }
        if (available.isEmpty()) {
            if (!playlist.noMatchSupported) {
                Text("当前服务器不支持提交无匹配结果。请让房主添加本机可播放的影片，或更新一起看服务后重新加入。", color = palette.sub)
                return
            }
            Text("本机队列没有可选影片，提交后本轮将显示暂无共同选择。", color = palette.sub)
            androidx.compose.material3.TextButton(
                enabled = state.participants.size >= 2 && !state.reconnecting,
                onClick = { client.voteNoMatch(playlist.revision) },
            ) { Text("本轮无可选项") }
            return
        }
        // When the local queue is replaced, a removed pick must not occupy a slot or block submission.
        var picks by remember(state.roomCode, playlist.revision, available) { mutableStateOf(emptySet<String>()) }
        available.forEach { entry ->
            androidx.compose.material3.TextButton(
                enabled = entry.id in picks || picks.size < 3,
                onClick = { picks = if (entry.id in picks) picks - entry.id else picks + entry.id },
            ) {
                Text((if (entry.id in picks) "✓ " else "") + entry.title)
            }
        }
        androidx.compose.material3.TextButton(
            enabled = picks.isNotEmpty() && state.participants.size >= 2 && !state.reconnecting,
            onClick = { client.vote(picks.toList()) },
        ) { Text("提交选择（最多 3 项）") }
    } else {
        if (voted == state.participants.size && voted >= 2) {
            val common = state.participants.flatMap { it.sharedPicks }.toSet()
            val titles = playlist.entries.filter { it.id in common }.joinToString("、") { it.title }
            Text(if (titles.isBlank()) "暂无共同选择" else "都想看 · $titles", color = palette.text)
        }
        androidx.compose.material3.TextButton(
            enabled = !self.wantsNewRound,
            onClick = { client.vote(emptyList()) },
        ) { Text(if (self.wantsNewRound) "等待全员同意下一轮" else "再来一轮") }
    }
}
