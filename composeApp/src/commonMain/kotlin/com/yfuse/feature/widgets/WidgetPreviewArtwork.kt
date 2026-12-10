package com.yfuse.feature.widgets

import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.yfuse.core.designsystem.LocalAccessibilityOptions

/** Original bundled raster artwork works offline in previews and the example component. */
@Composable
internal fun WidgetPreviewArtwork(
    id: String,
    modifier: Modifier = Modifier,
) {
    val index = id.substringAfterLast('-').toIntOrNull() ?: (id.hashCode() and Int.MAX_VALUE)
    val slot = index % 3
    val name = listOf("lake", "space", "rain")[slot]
    val plate =
        remember(slot) {
            val colors =
                when (slot) {
                    0 -> listOf(Color(0xffbdac87), Color(0xff344a48))
                    1 -> listOf(Color(0xff25282e), Color(0xff936744))
                    else -> listOf(Color(0xff586d82), Color(0xff3c3034))
                }
            Brush.verticalGradient(colors)
        }
    val context = LocalPlatformContext.current
    val reduceMotion = LocalAccessibilityOptions.current.reduceMotion
    val request =
        remember(context, name, reduceMotion) {
            ImageRequest
                .Builder(context)
                .data("file:///android_asset/widget-preview/$name.webp")
                .crossfade(if (reduceMotion) 0 else 160)
                .build()
        }
    AsyncImage(
        model = request,
        contentDescription = null,
        modifier = modifier.background(plate),
        contentScale = ContentScale.Crop,
    )
}
