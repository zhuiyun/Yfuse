package com.yfuse.core.designsystem

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale

internal val LocalDesktopTransition = staticCompositionLocalOf<AnimatedVisibilityScope?> { null }

internal typealias PersonalArtwork = @Composable (List<String?>, String?, Modifier, ContentScale) -> Unit
internal val LocalPersonalArtwork = staticCompositionLocalOf<PersonalArtwork> {
    error("Personal artwork requires a desktop media source")
}

@Composable
internal fun FallbackImage(
    urls: List<String?>, description: String?, modifier: Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    progressive: Boolean = false,
) {
    require(!progressive) { "Desktop posters are decoded once" }
    LocalPersonalArtwork.current(urls, description, modifier, contentScale)
}

@Composable
internal expect fun DesktopWallpaper(
    model: String,
    contentDescription: String?,
    contentScale: ContentScale,
    modifier: Modifier,
)
