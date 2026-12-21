package com.yfuse.feature.watch

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.AppShapes
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.Brand
import com.yfuse.core.designsystem.FallbackImage
import com.yfuse.core.designsystem.GlassDialog
import com.yfuse.core.designsystem.LightEffect
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.OverlayButton
import com.yfuse.core.designsystem.OverlayButtonTone
import com.yfuse.core.designsystem.OverlayHeader
import com.yfuse.core.designsystem.WatchAvatar
import com.yfuse.core.designsystem.cinemaMotion
import com.yfuse.core.designsystem.cinemaReadyRing
import com.yfuse.core.designsystem.lightOnChange
import com.yfuse.core.designsystem.overlayAction
import com.yfuse.core.sync.WatchControlMode
import com.yfuse.core.sync.WatchInvite
import com.yfuse.core.sync.WatchParticipant
import com.yfuse.core.sync.WatchTogetherState
import com.yfuse.core.sync.cinemaReady
import com.yfuse.core.sync.durationMismatchWarning
import com.yfuse.core.sync.parseEpisodeWatchKey
import com.yfuse.core.designsystem.ThemeText as Text

/**
 * 一起看 房间信息 — who is in the room, and what it is watching.
 *
 * The bar this opens from has one line to work with, and it spends it on the participant
 * count. Everything else the room knows — the code to share, who is actually ready, which
 * title is on the timeline — had no home outside the player until this.
 *
 * The title is resolved through [WatchInviteResolver], the same lookup the invite sheet runs:
 * a room publishes a `mediaKey` (`tmdb:1399/s2e5`), never a name, and the only way to turn
 * one into words is to ask this user's own servers what they hold under it. Resolved on open
 * rather than kept warm — the dialog is opened rarely, and a brief 正在识别 beats a stale name.
 */
@Composable
fun WatchRoomInfoDialog(
    state: WatchTogetherState,
    resolver: WatchInviteResolver,
    onEnter: () -> Unit,
    onDismiss: () -> Unit,
) {
    val mediaKey = state.mediaKey?.takeIf { it.isNotBlank() }

    var resolution by remember(mediaKey) {
        mutableStateOf<InviteResolution>(InviteResolution.Resolving)
    }
    LaunchedEffect(mediaKey) {
        val key = mediaKey ?: return@LaunchedEffect
        resolution =
            resolver.resolve(
                WatchInvite(roomCode = state.roomCode.orEmpty(), mediaKey = key),
            )
    }

    GlassDialog(onDismiss = onDismiss) {
        val palette = LocalPalette.current
        OverlayHeader(
            title = "一起看",
            subtitle = state.roomCode?.let { "房间号 $it" } ?: "未在房间中",
            onClose = onDismiss,
        )
        // No height cap of its own: [GlassDialog] scrolls whatever it cannot fit, and it is
        // the only one that knows how much screen there actually is.
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            state.roomCode?.let { roomCode ->
                CopyableRoomCode(
                    roomCode = roomCode,
                    modifier = Modifier.fillMaxWidth(),
                    style = AppTypography.section.strong,
                )
            }
            NowWatching(mediaKey = mediaKey, resolution = resolution)

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                InfoRow("我的身份", if (state.isHost) "房主" else "访客")
                InfoRow("控制权", state.controlMode.describe(state.canControl))
                InfoRow(
                    "连接",
                    when {
                        state.reconnecting -> "重连中"
                        state.connected -> "已连接"
                        else -> "未连接"
                    },
                )
                state.syncWarning?.let { InfoRow("提示", it) }
                state.durationMismatchWarning()?.let { InfoRow("版本", it) }
            }

            // The roster arrives with the room from protocol v3 on. The count is stated in the
            // heading because that is the one figure every room reports; the list is what a
            // room that sent participants can add to it.
            // A join sweeps light along the roster's edge; a leave lets it fall away. Read
            // before the count is remembered, so the first composition is silent.
            val previousCount = remember { mutableIntStateOf(state.participantCount) }
            val rosterEffect =
                if (state.participantCount >= previousCount.intValue) LightEffect.Edge else LightEffect.Dissolve
            SideEffect { previousCount.intValue = state.participantCount }
            Column(
                Modifier.lightOnChange(state.participantCount, rosterEffect),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    "参与者 · ${state.participantCount} 人",
                    style = AppTypography.body.strong,
                    color = palette.sub2,
                )
                CinemaParticipantRoster(state.participants) { ParticipantRow(it) }
            }

            if (state.connected) {
                OverlayButton(
                    label = "进入房间",
                    tone = OverlayButtonTone.Primary,
                    modifier = Modifier.fillMaxWidth(),
                    onClick =
                        overlayAction {
                            onDismiss()
                            onEnter()
                        },
                )
            }
        }
    }
}

@Composable
private fun NowWatching(
    mediaKey: String?,
    resolution: InviteResolution,
) {
    val palette = LocalPalette.current
    val coordinate = mediaKey?.let(::parseEpisodeWatchKey)
    // What can be said from the key alone, for every case the lookup cannot improve on.
    val fromKey =
        when {
            mediaKey == null -> "房间还没有开始播放"
            coordinate != null -> "第 ${coordinate.seasonNumber} 季 第 ${coordinate.episodeNumber} 集"
            else -> mediaKey
        }
    val title =
        when (resolution) {
            is InviteResolution.Found -> resolution.title
            is InviteResolution.Missing -> resolution.title ?: "本机的服务器没有这个片子"
            is InviteResolution.Failed -> fromKey
            InviteResolution.Resolving -> if (mediaKey == null) fromKey else "正在识别…"
        }
    val subtitle =
        when (resolution) {
            is InviteResolution.Found ->
                listOfNotNull(
                    resolution.subtitle,
                    resolution.serverName,
                ).joinToString(" · ")
            else -> fromKey
        }
    val poster = (resolution as? InviteResolution.Found)?.posterUrl

    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .width(44.dp)
                .height(62.dp)
                .clip(AppShapes.chip)
                .background(palette.card3),
        ) {
            if (poster != null) {
                // Raw [AsyncImage] had no answer for a poster that fails to load: the box
                // stayed on whatever it happened to be showing. [FallbackImage] leaves the
                // card colour behind it and fades the artwork in over that. No blur — a
                // 44dp thumbnail has nothing to resolve into.
                FallbackImage(
                    urls = listOf(poster),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    progressive = false,
                    alphaOnly = true,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("正在观看", style = AppTypography.caption.strong, color = palette.sub2)
            Text(
                title,
                style = AppTypography.body.strong,
                color = palette.text,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle.isNotBlank() && subtitle != title) {
                Text(
                    subtitle,
                    style = AppTypography.caption.regular,
                    color = palette.sub2,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun ParticipantRow(participant: WatchParticipant) {
    val palette = LocalPalette.current
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (cinemaMotion()) {
            WatchAvatar(
                participant.avatarId,
                28.dp,
                modifier =
                    Modifier
                        .cinemaReadyRing(
                            participant.cinemaReady(),
                            Brand.Online,
                        ).lightOnChange(
                            participant.cinemaReady(),
                            LightEffect.Converge,
                            emitWhen = participant.cinemaReady(),
                        ),
            )
        } else {
            Box(
                Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(if (participant.ready) Brand.Online else Brand.Offline),
            )
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                if (participant.isSelf) "${participant.name}（我）" else participant.name,
                style = AppTypography.body.strong,
                color = palette.text,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                listOfNotNull(
                    if (participant.isHost) "房主" else null,
                    participant.playbackStatusLabel,
                ).joinToString(" · "),
                style = AppTypography.caption.regular,
                color = palette.sub2,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            participant.networkStatusLabel,
            style = AppTypography.caption.medium,
            color = palette.hint,
            maxLines = 2,
            textAlign = TextAlign.End,
        )
    }
}

@Composable
private fun InfoRow(
    label: String,
    value: String,
) {
    val palette = LocalPalette.current
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top,
    ) {
        Text(label, style = AppTypography.caption.regular, color = palette.sub2)
        Spacer(Modifier.width(12.dp))
        Text(
            value,
            style = AppTypography.caption.strong,
            color = palette.body,
            textAlign = TextAlign.End,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
    }
}

/** 共同控制 says nothing about *this* device, and whether it holds control is the useful half. */
private fun WatchControlMode.describe(canControl: Boolean): String = label + if (canControl) " · 我可控制" else " · 我不可控制"
