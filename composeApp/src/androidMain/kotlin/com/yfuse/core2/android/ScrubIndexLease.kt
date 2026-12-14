package com.yfuse.core2.android

import com.yfuse.core2.network.YCacheIdentity
import com.yfuse.core2.network.YTransportCredentials
import java.lang.ref.WeakReference
import java.security.MessageDigest

/**
 * The enhanced MKV probe can read the cues on a short-lived HTTP range, then close before
 * the preview is attached. Only overlapping, independently opened readers for the same media
 * may share this preview-only index. Nothing here supplies bytes to the playback transport.
 */
internal class ScrubIndexLease(
    private val uri: String,
    private val headers: Map<String, String>,
    private val credentials: YTransportCredentials?,
    private val identity: YCacheIdentity?,
) {
    @Volatile var index = ScrubIndexWindow()
        private set

    @Volatile private var fingerprint: Fingerprint? = null

    private data class Fingerprint(
        val length: Long,
        val tag: String?,
        val digest: List<Byte>,
    )

    fun bind(
        initial: ByteArray,
        length: Long,
        tag: String?,
    ) {
        if (fingerprint != null || initial.size < SAMPLE || length <= SAMPLE) return
        val sha = MessageDigest.getInstance("SHA-256")
        sha.update(initial, 0, SAMPLE)
        val signature = Fingerprint(length, tag, sha.digest().asList())
        synchronized(live) {
            if (fingerprint != null) return
            live.removeAll { it.get() == null }
            val peer =
                live.firstNotNullOfOrNull { ref ->
                    ref.get()?.takeIf {
                        it.uri == uri &&
                            it.identity == identity &&
                            it.credentials == credentials &&
                            it.headers == headers &&
                            it.fingerprint == signature
                    }
                }
            if (peer != null) index = peer.index
            fingerprint = signature
            live.add(WeakReference(this))
        }
    }

    fun detach(invalidate: Boolean = false) {
        synchronized(live) {
            val previous = index
            live.removeAll { ref ->
                val entry = ref.get() ?: return@removeAll true
                if (entry !== this && !(invalidate && entry.index === previous)) return@removeAll false
                entry.fingerprint = null
                entry.index = ScrubIndexWindow()
                true
            }
            if (index === previous) index = ScrubIndexWindow()
            if (invalidate) previous.reset()
        }
    }

    private companion object {
        const val SAMPLE = 64 * 1024
        val live = mutableListOf<WeakReference<ScrubIndexLease>>()
    }
}
