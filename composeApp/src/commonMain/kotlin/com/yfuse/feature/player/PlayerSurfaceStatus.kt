package com.yfuse.feature.player

/**
 * The fitted video rectangle a transition lands in; the whole surface when the picture fills it.
 * Before the first frame the server's picture stands in, so an upright 短剧 lands in an upright
 * box rather than the 16:9 one assumed for an unknown picture.
 */
internal fun transitionAspectRatio(
    scaleMode: VideoScaleMode,
    state: PlaybackState,
    item: PlayerMediaItem? = null,
): Float? =
    when {
        scaleMode != VideoScaleMode.Fit -> null
        state.videoHeight > 0 -> state.diagnostics.videoWidth.toFloat() / state.videoHeight
        else -> item?.activeVersion?.displayAspectRatio()
    }
