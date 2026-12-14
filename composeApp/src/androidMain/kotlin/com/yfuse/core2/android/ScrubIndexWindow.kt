package com.yfuse.core2.android

/**
 * Retain bytes fetched by playback before a preview reader exists. Startup probes can be
 * unaligned, e.g. an MKV index starting several MiB before EOF. Store only the actual slices,
 * never the unfilled part of a transport block. The sparse window caps this at 4 MiB/source.
 */
internal class ScrubIndexWindow {
    private val window = ScrubByteWindow(maxPages = 64)

    fun retain(
        position: Long,
        bytes: ByteArray,
        total: Long,
        preparing: Boolean,
    ) {
        if (bytes.isEmpty() || position < 0 || total <= 0 || position > total - bytes.size) return
        val end = position + bytes.size
        // Hold non-sequential startup probes, including partial reads outside the fixed ends.
        if (preparing && position >= HEADER && total - end < INDEX_REGION) {
            window.add(position, bytes, 0, bytes.size, total)
            return
        }
        val head = minOf(end, HEADER) - position
        if (head > 0) window.add(position, bytes, 0, head.toInt(), total)
        val tail = maxOf(position, total - TAIL, HEADER)
        if (tail < end) window.add(tail, bytes, (tail - position).toInt(), (end - tail).toInt(), total)
    }

    fun read(
        position: Long,
        out: ByteArray,
        offset: Int,
        count: Int,
    ): Int = window.readAvailable(position, out, offset, count)

    fun reset() = window.reset()

    private companion object {
        const val HEADER = 512L * 1024
        const val TAIL = 256L * 1024
        const val INDEX_REGION = 16L * 1024 * 1024
    }
}
