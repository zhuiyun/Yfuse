package com.yfuse.feature.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.AppShapes
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.CinemaMotion
import com.yfuse.core.designsystem.FallbackImage
import com.yfuse.core.designsystem.HapticSignal
import com.yfuse.core.designsystem.LocalAccessibilityOptions
import com.yfuse.core.designsystem.Motion
import com.yfuse.core.designsystem.cinemaMotion
import com.yfuse.core.designsystem.glass
import com.yfuse.core.designsystem.liveStatus
import com.yfuse.core.designsystem.pressable
import com.yfuse.core.designsystem.rememberDelayedBusy
import com.yfuse.core.designsystem.ThemeText as Text

/** Holds the artwork until the player has a verified picture. */
@Composable
internal fun PlaybackContinuityOverlay(
    artworkUrls: List<String?>,
    title: String,
    visible: Boolean,
    modifier: Modifier = Modifier,
    mediaKey: Any = title,
    cinemaEnabled: Boolean = true,
    pictureReady: Boolean = false,
) {
    val reduceMotion = LocalAccessibilityOptions.current.reduceMotion
    val cinema = cinemaMotion() && cinemaEnabled
    val entrance =
        rememberCinemaPlaybackEntrance(
            identity = mediaKey,
            awaitingPicture = visible,
            pictureReady = pictureReady,
            allowed = cinema && artworkUrls.any { !it.isNullOrBlank() },
        )
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(Motion.tween(if (reduceMotion) 0 else Motion.CONTINUITY_ENTER)),
        exit =
            fadeOut(
                Motion.tween(
                    if (reduceMotion || (cinema && !pictureReady)) {
                        0
                    } else if (cinema && entrance.choreographed) {
                        CinemaPlaybackEntrance.REVEAL_MS
                    } else if (cinema) {
                        CinemaMotion.REVEAL
                    } else {
                        Motion.CONTINUITY_EXIT
                    },
                ),
            ),
        modifier = modifier,
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .cinemaPlaybackReveal(entrance)
                .background(Color.Black),
        ) {
            if (artworkUrls.any { !it.isNullOrBlank() }) {
                FallbackImage(
                    urls = artworkUrls,
                    contentDescription = title,
                    contentScale = ContentScale.Crop,
                    progressive = false,
                    alphaOnly = true,
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .cinemaPlaybackPush(entrance)
                            .drawWithContent {
                                drawContent()
                                drawRect(Color.Black, alpha = entrance.artworkDim)
                            },
                )
            }
        }
    }
}

/**
 * Covers a long-paused HDR/static frame so an unattended OLED does not keep burning it in.
 *
 * A tap only takes the cover away and brings the controls back ([onDismiss]); it does not play.
 * Whoever comes back to a paused film five minutes on may have come back to pick up the phone,
 * not to have the film start without them.
 */
@Composable
internal fun OledPauseProtectionOverlay(
    visible: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val reduceMotion = LocalAccessibilityOptions.current.reduceMotion
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(Motion.tween(if (reduceMotion) 0 else Motion.OLED_PROTECTION)),
        exit = fadeOut(Motion.tween(if (reduceMotion) 0 else Motion.OLED_PROTECTION)),
        modifier = modifier,
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.96f))
                .pressable(
                    haptic = HapticSignal.Confirm,
                    onClickLabel = "关闭屏幕保护",
                    onClick = onDismiss,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                "已进入屏幕保护 · 点击唤醒",
                style = AppTypography.body.medium,
                color = Color.White.copy(alpha = 0.78f),
            )
        }
    }
}

/** Leave short stalls alone. Only a sustained, measured bandwidth shortfall warrants text. */
@Composable
internal fun PlaybackNetworkWarning(modifier: Modifier = Modifier) {
    if (rememberDelayedBusy(true, showAfterMillis = 3_000)) {
        Text(
            "网速低于片源码率",
            style = AppTypography.caption.medium,
            color = Color.White,
            modifier =
                modifier
                    .liveStatus()
                    .glass(
                        shape = AppShapes.pill,
                        fill = Color.Black.copy(alpha = 0.64f),
                        border = Color.White.copy(alpha = 0.20f),
                    ).padding(horizontal = 13.dp, vertical = 8.dp),
        )
    }
}
