package com.yfuse.core2.android

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** A released wrapper still owns its codecs until its worker finishes cleanup. */
internal interface AndroidSerializedPlayerRelease {
    val releaseCompleted: Boolean

    suspend fun releaseAndJoin()
}

/** A timeout reports a failure but does not grant permission to allocate the next decoder. */
internal class AndroidPlayerReleaseBarrier {
    @Volatile
    private var pending: AndroidSerializedPlayerRelease? = null

    /** True when no retired decoder is still tearing down. */
    val idle: Boolean get() = pending?.releaseCompleted != false

    fun retire(player: AndroidSerializedPlayerRelease) {
        check(pending == null || pending === player || pending?.releaseCompleted == true) {
            "A previous decoder is still releasing"
        }
        pending = player
    }

    suspend fun await() {
        val previous = pending ?: return
        if (!previous.releaseCompleted) {
            try {
                previous.releaseAndJoin()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (timeout: IllegalStateException) {
                // A delayed vendor callback can finish just after the join deadline.
                // A late completion is safe only if the wrapper confirms all cleanup.
                for (attempt in 1..10) {
                    if (previous.releaseCompleted) break
                    delay(50L)
                }
                if (!previous.releaseCompleted) throw timeout
            }
        }
        check(previous.releaseCompleted) { "Previous decoder cleanup is not complete" }
        pending = null
    }
}
