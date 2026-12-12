package com.yfuse.core2.android

import java.nio.ByteBuffer

/** Retained encoded input when the audio sink can only accept a partial write. */
internal data class YPendingEncodedAudioInput(
    val data: ByteBuffer,
    val presentationTimeUs: Long,
)
