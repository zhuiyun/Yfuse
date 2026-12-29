package com.yfuse.feature.library

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.yfuse.core.designsystem.AppShapes
import com.yfuse.core.designsystem.Poster
import com.yfuse.core.designsystem.holographicFoil
import com.yfuse.core.model.MediaItem
import com.yfuse.core.network.EmbyImages

@Composable
internal fun RandomPickDialog(
    items: List<MediaItem>,
    baseUrl: String,
    accessToken: String,
    onOpen: (MediaItem) -> Unit,
    onPlay: (MediaItem) -> Unit,
    onDismiss: () -> Unit,
) {
    val speed by remember {
        org.koin.core.context.GlobalContext
            .get()
            .get<com.yfuse.core.data.PlaybackPreferences>()
    }.defaultSpeed
        .collectAsState()
    RandomPickSheet(
        items = items,
        speed = speed,
        onOpen = onOpen,
        onPlay = onPlay,
        onDismiss = onDismiss,
        poster = { item, height, modifier ->
            Poster(
                url = EmbyImages.poster(baseUrl, item, maxHeight = height, accessToken = accessToken),
                contentDescription = item.title,
                shape = AppShapes.card,
                modifier = modifier,
            )
        },
        foil = { sweep ->
            Modifier.holographicFoil(
                phase = { -0.2f + sweep() * 1.6f },
                intensity = {
                    val p = sweep()
                    if (p in 0.001f..0.999f) 0.55f * (1f - p * 0.55f) else 0f
                },
            )
        },
    )
}
