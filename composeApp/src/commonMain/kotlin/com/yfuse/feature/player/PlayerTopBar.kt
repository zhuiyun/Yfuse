package com.yfuse.feature.player

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.AmbientLight
import com.yfuse.core.designsystem.AppIcons
import com.yfuse.core.designsystem.AppShapes
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.DolbyChip
import com.yfuse.core.designsystem.LightEffect
import com.yfuse.core.designsystem.LocalAccessibilityOptions
import com.yfuse.core.designsystem.LocalHaptics
import com.yfuse.core.designsystem.floatingLight
import com.yfuse.core.designsystem.lightOnChange
import com.yfuse.core.designsystem.ThemeText as Text

/**
 * Player top chrome after the control hierarchy was simplified.
 *
 * Episode navigation belongs with the playback controls at the bottom. Cast and overflow are
 * session-level actions, so they live at the top where they no longer compete with subtitles,
 * audio, danmaku and episode navigation for the same narrow strip.
 */
@Composable
internal fun RefinedTopBar(
    title: String,
    subtitle: String,
    scaleMode: VideoScaleMode,
    dolbyVision: Boolean,
    dolbyAtmos: Boolean,
    onBack: () -> Unit,
    onEnterPictureInPicture: (() -> Unit)?,
    /** A tap on 画面 (false) or a held press, which asks for 拉伸填满 (true). */
    onToggleFill: (stretch: Boolean) -> Unit,
    onOpenCast: () -> Unit,
    onOpenMore: () -> Unit,
    watchConnected: Boolean,
    unreadChat: Boolean,
    onOpenChat: () -> Unit,
    modifier: Modifier = Modifier,
    /** 氛围光, read only inside the scrim's draw node; null keeps the plain black scrim. */
    ambientLight: State<AmbientLight>? = null,
    /** 旋转锁 and what holding 聊天 or 投屏 opens; the defaults leave the bar as it was. */
    extras: PlayerChromeExtras = PlayerChromeExtras(),
    /** A key is held open or toggled: keeps the chrome from hiding under the finger. */
    onKeyActivity: () -> Unit = {},
    /** A cast session is live: the key takes the same lit treatment as 弹幕 when it is on. */
    castActive: Boolean = false,
    /**
     * An upright phone window: the clock, battery, 小窗 and 画面比例 keys stay off a bar with no
     * room for them, so the title keeps its line. 小窗 remains the system's gesture away and
     * 画面比例 a pinch away.
     */
    compact: Boolean = false,
) {
    val reduceMotion = LocalAccessibilityOptions.current.reduceMotion
    val haptics = LocalHaptics.current
    // Keep the keys centred with equal safe margins; the scrim still runs edge to edge.
    val cutout = playerCutoutInsets(WindowInsetsSides.Horizontal + WindowInsetsSides.Top)
    Row(
        modifier
            .fillMaxWidth()
            .windowInsetsPadding(cutout)
            .padding(vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircleControl(
                AppIcons.Close,
                "关闭播放器",
                size = 28.dp,
                iconSize = 20.dp,
                onClick = onBack,
            )
            Column(Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    Text(
                        title,
                        style = AppTypography.body.strong.copy(shadow = PlayerVideoTextShadow),
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier =
                            Modifier
                                .weight(1f, fill = false)
                                .videoLabelPlate(AppShapes.thumb)
                                .padding(horizontal = 6.dp),
                    )
                    if (!compact) {
                        StreamBadges(dolbyVision, dolbyAtmos, reduceMotion)
                    }
                }
                // A portrait bar shares its width with cast, chat and overflow. Keep the
                // title stable when the engine discovers one or both stream formats.
                if (compact) {
                    FlowRow(
                        modifier = Modifier.padding(horizontal = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        StreamBadges(dolbyVision, dolbyAtmos, reduceMotion)
                    }
                }
                val shownSubtitle = rememberLastPlayerChromeLine(subtitle.takeIf(String::isNotEmpty)).orEmpty()
                Row(
                    Modifier
                        .padding(top = 2.dp)
                        .videoLabelPlate(AppShapes.thumb)
                        .padding(horizontal = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PlayerNetworkSpeed()
                    AnimatedVisibility(
                        visible = subtitle.isNotEmpty(),
                        enter = barLineEnter(reduceMotion),
                        exit = barLineExit(reduceMotion),
                        modifier = Modifier.weight(1f, fill = false),
                    ) {
                        Text(
                            shownSubtitle,
                            style = AppTypography.caption.regular.copy(shadow = PlayerVideoTextShadow),
                            color = Color.White.copy(alpha = 0.90f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (!compact) {
                Row(
                    Modifier.videoLabelPlate(AppShapes.thumb).padding(horizontal = 8.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PlayerClock()
                    PlayerBatteryStatus()
                }
                Spacer(Modifier.width(6.dp))
            }
            AnimatedVisibility(
                visible = watchConnected,
                enter = barControlEnter(reduceMotion),
                exit = barControlExit(reduceMotion),
            ) {
                // 有新消息 is a change of treatment on one key rather than a second key, so the
                // disc fills through a crossfade instead of being swapped for a filled one.
                // 一起看贴纸轮盘 is held on the container, not the key: a message arriving mid-hold swaps
                // the key for its unread twin, and would take the finger's gesture with it.
                AnimatedContent(
                    targetState = unreadChat,
                    modifier =
                        Modifier
                            .lightOnChange(unreadChat, LightEffect.Converge, emitWhen = unreadChat)
                            .stickerFanKey(extras, onKeyActivity),
                    contentKey = { it },
                    transitionSpec = { barSwapTransform(reduceMotion) },
                    label = "player-chat-unread",
                ) { unread ->
                    CircleControl(
                        AppIcons.Chat,
                        if (unread) "房间聊天，有新消息" else "房间聊天",
                        PlayerTopControlSize,
                        PlayerTopControlIconSize,
                        filled = unread,
                        onClick = onOpenChat,
                        modifier = Modifier.semantics { customActions = stickerKeyActions(extras, haptics) },
                    )
                }
            }
            if (!compact) {
                onEnterPictureInPicture?.let { enter ->
                    CircleControl(
                        AppIcons.PictureInPicture,
                        "小窗播放",
                        PlayerTopControlSize,
                        PlayerTopControlIconSize,
                        onClick = enter,
                    )
                }
                // One key with two readings, so the glyph dissolves into the other one inside the key,
                // which keeps its size and, once pressed, a keyboard's or a screen reader's focus. It
                // names the mode it is in: 拉伸填满 used to be read out as 填充.
                CircleControl(
                    icon = if (scaleMode == VideoScaleMode.Fit) AppIcons.AspectFit else AppIcons.AspectFill,
                    description = "画面比例：${scaleMode.label}",
                    size = PlayerTopControlSize,
                    iconSize = PlayerTopControlIconSize,
                    crossfadeIcon = true,
                    onClick = { onToggleFill(false) },
                    onLongClick = { onToggleFill(true) },
                    onLongClickLabel = if (scaleMode == VideoScaleMode.Stretch) "恢复适应" else "拉伸填满",
                )
            }
            extras.rotationLock?.let { lock ->
                // 旋转锁 changes its glyph in place the way 画面比例 beside it does.
                RotationLockKey(lock, lock.locked, onKeyActivity)
            }
            // 按住拖送: held, the key drops its recent devices underneath; tapped, it opens 投屏 as before.
            CircleControl(
                icon = AppIcons.Cast,
                // Also while connecting, so not 已连接.
                description = if (castActive) "投屏中" else "投屏",
                size = PlayerTopControlSize,
                iconSize = PlayerTopControlIconSize,
                active = castActive,
                onClick = onOpenCast,
                modifier =
                    Modifier
                        .castListKey(extras, onKeyActivity)
                        .floatingLight(androidx.compose.foundation.shape.CircleShape, castActive)
                        .semantics { customActions = castKeyActions(extras) },
            )
            CircleControl(
                AppIcons.More,
                "更多",
                PlayerTopControlSize,
                PlayerTopControlIconSize,
                onClick = onOpenMore,
            )
        }
    }
}

internal val PlayerTopControlSize = 24.dp
internal val PlayerTopControlIconSize = 16.dp

@Composable
private fun StreamBadges(
    vision: Boolean,
    atmos: Boolean,
    reduceMotion: Boolean,
) {
    AnimatedVisibility(
        visible = vision,
        enter = barControlEnter(reduceMotion),
        exit = barControlExit(reduceMotion),
    ) {
        DolbyChip("VISION", Color.White.copy(alpha = 0.88f))
    }
    AnimatedVisibility(
        visible = atmos,
        enter = barControlEnter(reduceMotion),
        exit = barControlExit(reduceMotion),
    ) {
        DolbyChip("ATMOS", Color.White.copy(alpha = 0.88f))
    }
}
