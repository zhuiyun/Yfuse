package com.yfuse.feature.player

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap

@Composable
internal expect fun TrickplayImage(
    storyboard: TrickplayStoryboard,
    frame: TrickplayFrame,
    description: String,
    modifier: Modifier,
)

internal data class TrickplayRegion(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
)

/** Compute in Long so malicious dimensions cannot wrap into an unrelated crop. */
internal fun trickplayRegion(
    width: Int,
    height: Int,
    columns: Int,
    rows: Int,
    column: Int,
    row: Int,
): TrickplayRegion {
    require(width > 0 && height > 0 && columns in 1..256 && rows in 1..256)
    require(column in 0 until columns && row in 0 until rows)
    val region =
        TrickplayRegion(
            (width.toLong() * column / columns).toInt(),
            (height.toLong() * row / rows).toInt(),
            (width.toLong() * (column + 1) / columns).toInt(),
            (height.toLong() * (row + 1) / rows).toInt(),
        )
    require(region.right > region.left && region.bottom > region.top)
    return region
}

internal data class ScrubPreviewImage(
    val bitmap: ImageBitmap,
    val exact: Boolean,
    val samplePositionMs: Long? = null,
)

@Composable
internal fun bufferedScrubBitmap(
    frame: TrickplayFrame,
    positionMs: Long,
    probeCachedFrame: Boolean = false,
    trace: SeekPreviewTrace? = null,
): ImageBitmap? = bufferedScrubImage(frame, positionMs, probeCachedFrame, trace)?.bitmap

@Composable
internal expect fun bufferedScrubImage(
    frame: TrickplayFrame,
    positionMs: Long,
    probeCachedFrame: Boolean = false,
    trace: SeekPreviewTrace? = null,
): ScrubPreviewImage?
