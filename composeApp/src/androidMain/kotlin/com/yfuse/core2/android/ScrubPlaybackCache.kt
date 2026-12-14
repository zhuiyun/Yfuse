package com.yfuse.core2.android

import java.io.EOFException

/** Read only completed slices or local blocks. A partial read can stop at a hole, never skip it. */
internal inline fun ScrubIndexWindow.readPlaybackCache(
    position: Long,
    bytes: ByteArray,
    offset: Int,
    size: Int,
    length: Long,
    blockSize: Int,
    startup: Pair<Long, YLoadedTransportBlock>?,
    completed: (Long) -> YLoadedTransportBlock?,
    block: (Long) -> ByteArray?,
): Int {
    if (length <= 0) throw EOFException("Inactive cache")
    if (position >= length) return -1
    val retained = read(position, bytes, offset, size)
    if (retained > 0) return retained
    val wanted = minOf(size.toLong(), length - position).toInt()
    var done = 0
    while (done < wanted) {
        val p = position + done
        val index = p / blockSize
        val at = (p % blockSize).toInt()
        val slice = startup?.takeIf { it.first == index }?.second?.takeIf { it.coversPreviewByte(at) }
        val partial = slice ?: completed(index)?.takeIf { it.coversPreviewByte(at) }
        val data = partial?.bytes ?: block(index) ?: if (done > 0) return done else throw EOFException("Unbuffered")
        val within = at - (partial?.offsetInBlock ?: 0)
        val count = minOf(wanted - done, data.size - within)
        if (within < 0 || count <= 0) throw EOFException("Sparse cache hole")
        data.copyInto(bytes, offset + done, within, within + count)
        done += count
    }
    return done
}

internal fun YLoadedTransportBlock.coversPreviewByte(at: Int) = at in offsetInBlock until (offsetInBlock + bytes.size)
