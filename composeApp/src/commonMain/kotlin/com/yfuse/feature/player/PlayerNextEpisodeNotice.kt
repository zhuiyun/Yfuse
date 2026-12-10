package com.yfuse.feature.player

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.AppShapes
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.liveStatus
import kotlinx.coroutines.delay
import com.yfuse.core.designsystem.ThemeText as Text

internal class NextEpisodeHandoff {
    private var previous: PlaybackTimelineIdentity? = null
    private var pending = false

    fun awaitingNext(
        entry: PlaybackTimelineIdentity?,
        awaitingPicture: Boolean,
    ): Boolean {
        val from = previous
        if (entry != null && from != entry) {
            pending =
                from != null &&
                entry.queueIndex == from.queueIndex + 1 &&
                (entry.serverId != from.serverId || entry.itemId != from.itemId)
            previous = entry
        }
        if (entry == null || !awaitingPicture) pending = false
        return pending
    }
}

@Composable
internal fun PlayerNextEpisodeNotice(
    entry: PlaybackTimelineIdentity?,
    awaitingPicture: Boolean,
    inPictureInPicture: Boolean,
    modifier: Modifier = Modifier,
) {
    val handoff = remember { NextEpisodeHandoff() }
    var visible by remember(entry) { mutableStateOf(false) }
    LaunchedEffect(entry, awaitingPicture) {
        visible = false
        if (handoff.awaitingNext(entry, awaitingPicture)) {
            delay(550L)
            visible = true
        }
    }
    if (visible && awaitingPicture && !inPictureInPicture) {
        Text(
            "正在衔接下一集",
            style = AppTypography.caption.medium.copy(shadow = PlayerVideoTextShadow),
            color = Color.White,
            modifier =
                modifier
                    .liveStatus()
                    .videoLabelPlate(
                        AppShapes.pill,
                    ).padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}
