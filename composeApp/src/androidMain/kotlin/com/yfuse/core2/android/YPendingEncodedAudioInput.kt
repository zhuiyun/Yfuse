package com.yfuse.core2.android

import java.nio.ByteBuffer

/** Retained encoded input when the audio sink can only accept a partial write. */
internal data class YPendingEncodedAudioInput(
    val data: ByteBuffer,
    val presentationTimeUs: Long,
)

internal fun copyEncodedSample(
    data: ByteBuffer,
    scratch: ByteBuffer?,
): ByteBuffer {
    val size = data.remaining()
    val target = scratch?.takeIf { it.capacity() >= size } ?: ByteBuffer.allocateDirect(size)
    target.clear()
    target.put(data.duplicate())
    target.flip()
    return target
}
