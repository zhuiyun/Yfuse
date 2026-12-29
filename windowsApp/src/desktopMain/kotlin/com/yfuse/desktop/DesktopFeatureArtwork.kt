package com.yfuse.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.yfuse.core.designsystem.SOFT_FILL_PX
import com.yfuse.core.designsystem.SoftFillScrim
import com.yfuse.core.designsystem.fitsNarrowArtwork

/** Keep a portrait fallback intact. Sample its soft fill once, outside the frame loop. */
@Composable
internal fun DesktopFeatureArtwork(
    image: ImageBitmap,
    title: String,
    scale: ContentScale,
    modifier: Modifier,
) {
    BoxWithConstraints(modifier) {
        val aspect = image.width.toFloat() / image.height
        val fit = fitsNarrowArtwork(aspect, maxWidth / maxHeight)
        if (fit && aspect < 1f) {
            val fill = remember(image) {
                val preview = ImageBitmap(SOFT_FILL_PX, SOFT_FILL_PX)
                Canvas(preview).drawImageRect(
                    image, IntOffset.Zero, IntSize(image.width, image.height),
                    IntOffset.Zero, IntSize(SOFT_FILL_PX, SOFT_FILL_PX),
                    Paint().apply { filterQuality = FilterQuality.Low },
                )
                preview
            }
            Image(fill, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
            Box(Modifier.fillMaxSize().background(SoftFillScrim))
        }
        Image(image, title, Modifier.fillMaxSize(), contentScale = if (fit) ContentScale.Fit else scale)
    }
}
