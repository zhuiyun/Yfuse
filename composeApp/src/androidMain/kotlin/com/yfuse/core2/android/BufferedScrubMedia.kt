package com.yfuse.core2.android

import android.media.MediaDataSource
import com.yfuse.core2.adaptive.YHlsPlaylist
import com.yfuse.core2.adaptive.parseYHlsPlaylist
import com.yfuse.core2.network.YTransportCredentials
import java.io.Closeable
import java.io.EOFException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** One current player binding. Writers keep their binding, so late bytes from a previous item are dropped. */
internal object BufferedScrubMedia {
    private val active = AtomicReference<Session?>()

    interface CachedSource {
        fun matches(
            uri: String,
            headers: Map<String, String>,
            credentials: YTransportCredentials?,
        ): Boolean

        fun cachedSize(): Long

        fun cachedRead(
            position: Long,
            bytes: ByteArray,
            offset: Int,
            size: Int,
        ): Int
    }

    private val existing = java.util.concurrent.CopyOnWriteArrayList<java.lang.ref.WeakReference<CachedSource>>()

    fun register(source: CachedSource) {
        existing.removeAll { it.get() == null }
        existing.add(java.lang.ref.WeakReference(source))
    }

    private fun reader(
        uri: String,
        headers: Map<String, String>,
        credentials: YTransportCredentials?,
    ) = existing.asReversed().firstNotNullOfOrNull {
        it.get()?.takeIf { s ->
            s.matches(uri, headers, credentials) &&
                s.cachedSize() > 0L
        }
    }

    fun attach(
        uri: String,
        headers: Map<String, String>,
        credentials: YTransportCredentials?,
    ): Session = Session(uri, headers, credentials).also { active.getAndSet(it)?.close() }

    fun lookup(
        uri: String,
        headers: Map<String, String>,
        credentials: YTransportCredentials?,
        owner: CachedSource? = null,
    ): Writer? = active.get()?.writer(uri, headers, credentials, owner)

    fun hlsManifest(
        root: String?,
        manifest: String,
        base: String,
    ) {
        val session =
            active.get()?.takeIf { (it.root == root || it.root == base || it.child(base)) && it.permitsSegments }
                ?: return
        val parsed = runCatching { parseYHlsPlaylist(manifest, base) }.getOrNull() ?: return
        if (parsed is YHlsPlaylist.Master) {
            parsed.variants.forEach { session.addChild(it.uri) }
            return
        }
        val media = parsed as? YHlsPlaylist.Media ?: return
        if (!media.isLive) {
            media.segments.forEach {
                if (it.encryption == null && it.initialization?.byteRange == null && it.byteRange == null) {
                    session.map(it.uri, it.startTimeUs, it.durationUs, it.initialization?.uri)
                }
            }
        }
    }

    class Session internal constructor(
        val root: String,
        private val headers: Map<String, String>,
        private val credentials: YTransportCredentials?,
    ) : Closeable {
        internal val permitsSegments get() =
            credentials == null &&
                headers.keys.all { it.equals("User-Agent", true) || it.equals("Accept", true) }
        private val initUrls = mutableSetOf<String>()
        private val initWindows = LinkedHashMap<String, ScrubByteWindow>(4, .75f, true)
        private val file = ScrubByteWindow()
        private var playbackReader: java.lang.ref.WeakReference<CachedSource>? = null
        private val gaps = ScrubReadGaps()

        private data class Segment(
            val start: Long,
            val duration: Long,
            val initUri: String?,
        )

        private val children = HashSet<String>()

        @Synchronized internal fun addChild(uri: String) {
            if (children.size < 64) children.add(uri)
        }

        @Synchronized internal fun child(uri: String) = uri in children

        private val segments = LinkedHashMap<String, Segment>()
        private val stores = LinkedHashMap<String, ScrubByteWindow>(8, .75f, true)
        private val closed = AtomicBoolean()

        @Synchronized internal fun map(
            uri: String,
            start: Long,
            duration: Long,
            initUri: String? = null,
        ) {
            if (closed.get() || segments.size >= 8192 || start < 0 || duration <= 0) return
            if (initUri == uri) return
            if (initUri != null) initUrls.add(initUri)
            segments[uri] = Segment(start, duration, initUri)
        }

        @Synchronized internal fun writer(
            uri: String,
            supplied: Map<String, String>,
            suppliedCredentials: YTransportCredentials?,
            owner: CachedSource?,
        ): Writer? {
            if (closed.get() ||
                credentials != suppliedCredentials ||
                !headers.all { (k, v) -> supplied.entries.any { it.key.equals(k, true) && it.value == v } }
            ) {
                return null
            }
            if (uri == root) {
                if (owner != null && owner.matches(uri, headers, credentials)) {
                    playbackReader = java.lang.ref.WeakReference(owner)
                }
                return Writer(this, file)
            }
            if (!permitsSegments) return null
            if (uri in initUrls) {
                val init = initWindows.getOrPut(uri) { ScrubByteWindow(maxPages = 8) }
                if (initWindows.size > 2) initWindows.remove(initWindows.keys.first())?.reset()
                return Writer(this, init)
            }
            if (uri !in segments) return null
            val store = stores.getOrPut(uri) { ScrubByteWindow(maxPages = 32) }
            if (stores.size > 4) stores.remove(stores.keys.first())?.reset()
            return Writer(this, store)
        }

        @Synchronized fun input(timeUs: Long): Pair<Input, Long>? {
            if (closed.get()) return null
            val entry =
                stores.keys.firstOrNull { key ->
                    segments[key]?.let { timeUs >= it.start && timeUs - it.start < it.duration } == true
                }
            if (entry == null && segments.isNotEmpty()) return null
            val segment = entry?.let(segments::get)
            val prefix = segment?.initUri?.let { initWindows[it]?.takeIf { w -> w.size() > 0L } ?: return null }
            val window = if (entry == null) file else stores[entry] ?: return null
            // A newer metadata probe for the same URI must not displace the actual playback reader.
            val bound = playbackReader?.get()?.takeIf { entry == null && it.matches(root, headers, credentials) }
            val cached =
                (bound ?: reader(entry ?: root, headers, credentials))?.takeIf {
                    val length = it.cachedSize()
                    length > 0 && (window.size() <= 0 || window.size() == length)
                }
            if (window.size() <= 0 && cached == null) return null
            return Input(this, window, cached, prefix) to (timeUs - (segment?.start ?: 0L))
        }

        // Only called on the preview IO worker. Recheck one missing byte before reopening a decoder.
        fun blockingGap(timeUs: Long): Long? =
            gaps.blockedAt(timeUs) { offset ->
                val probe = input(timeUs)?.first ?: return@blockedAt false
                probe.use {
                    try {
                        it.readAt(offset, ByteArray(1), 0, 1) == 1
                    } catch (_: java.io.IOException) {
                        false
                    }
                }
            }

        fun recordGap(
            timeUs: Long,
            input: Input,
            metadata: Boolean,
        ) {
            if (input.firstMissPosition >= 0 && current()) {
                gaps.record(timeUs, input.firstMissPosition, input.sourceLength, metadata)
            }
        }

        fun current() = !closed.get() && active.get() === this

        @Synchronized override fun close() {
            if (!closed.compareAndSet(false, true)) return
            active.compareAndSet(this, null)
            playbackReader = null
            file.reset()
            stores.values.forEach { it.reset() }
            stores.clear()
            segments.clear()
            initWindows.values.forEach { it.reset() }
            initWindows.clear()
            initUrls.clear()
        }
    }

    class Writer internal constructor(
        private val session: Session,
        private val window: ScrubByteWindow,
    ) {
        fun put(
            position: Long,
            bytes: ByteArray,
            offset: Int,
            count: Int,
            total: Long,
        ) {
            if (session.current()) window.add(position, bytes, offset, count, total)
        }

        fun current() = session.current()
    }

    class Input internal constructor(
        private val session: Session,
        private val window: ScrubByteWindow,
        private val fallback: CachedSource?,
        private val prefix: ScrubByteWindow? = null,
    ) : MediaDataSource() {
        private val closed = AtomicBoolean()
        private val missed = AtomicBoolean()

        @Volatile var firstMissPosition = -1L
            private set

        // MediaMetadataRetriever can close its cursor while releasing a successfully decoded frame.
        // Cursor lifetime controls subsequent reads; only the session and read integrity own the frame.
        val readerClosed get() = closed.get()

        fun frameUsable() = session.current() && !missed.get()

        fun valid() = !readerClosed && frameUsable()

        private val prefixSize = prefix?.size() ?: 0L
        internal val sourceLength = maxOf(window.size(), fallback?.cachedSize() ?: -1L)

        @Volatile var lastStore = "none"
            private set

        override fun getSize(): Long {
            if (!valid()) return -1L
            val length = sourceLength
            return if (length <= 0L || length > Long.MAX_VALUE - prefixSize) -1L else length + prefixSize
        }

        override fun readAt(
            position: Long,
            buffer: ByteArray,
            offset: Int,
            size: Int,
        ): Int {
            if (!valid()) throw EOFException("Inactive playback buffer")
            if (size == 0) return 0
            if (position < 0) throw EOFException("Negative cache offset")
            return try {
                // MediaDataSource permits short reads. Never let a sparse initialization
                // window fall through to bytes belonging to the media segment.
                if (position < prefixSize) {
                    prefix!!.read(position, buffer, offset, minOf(size.toLong(), prefixSize - position).toInt())
                } else {
                    val mediaOffset = position - prefixSize
                    if (mediaOffset >= sourceLength) return -1
                    val local = window.readAvailable(mediaOffset, buffer, offset, size)
                    if (local > 0) {
                        lastStore = "preview_window"
                        return local
                    }
                    lastStore = if (fallback == null) "no_playback_reader" else "playback_cache"
                    val cache = fallback ?: throw EOFException("Unbuffered")
                    if (cache.cachedSize() != sourceLength) throw EOFException("Playback representation changed")
                    val n = cache.cachedRead(mediaOffset, buffer, offset, size)
                    if (n <= 0) throw EOFException("Missing playback bytes")
                    n
                }
            } catch (miss: java.io.IOException) {
                firstMissPosition = position
                missed.set(true)
                throw miss
            }
        }

        override fun close() {
            closed.set(true)
        }
    }
}
