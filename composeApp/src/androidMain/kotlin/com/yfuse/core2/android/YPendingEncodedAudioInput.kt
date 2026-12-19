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

internal class EncodedAudioScratch {
    private var buffer: ByteBuffer? = null

    fun prepare(
        data: ByteBuffer,
        pending: YPendingEncodedAudioInput?,
    ): ByteBuffer {
        // A partially written buffer remains owned by the renderer until drained.
        check(pending == null)
        val copy = copyEncodedSample(data, buffer)
        if (copy.capacity() <= 256 * 1024) buffer = copy
        return copy
    }

    fun clear() {
        buffer = null
    }
}
