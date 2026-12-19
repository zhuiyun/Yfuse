package com.yfuse.core2.android

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.os.CancellationSignal
import com.yfuse.core2.api.YExternalSubtitleSource
import com.yfuse.core2.api.YTrack
import com.yfuse.core2.network.YMediaTransportRequest
import com.yfuse.core2.network.YSourceProtocol
import com.yfuse.core2.subtitle.YAssSubtitleSource
import com.yfuse.core2.subtitle.YSubtitleCue
import com.yfuse.core2.subtitle.YSubtitleFormat
import com.yfuse.core2.subtitle.YSubtitlePayload
import com.yfuse.core2.subtitle.YSubtitleTimeBase
import com.yfuse.core2.subtitle.YTextSubtitleParser
import com.yfuse.core2.subtitle.externalTextSubtitleFormat
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.atomic.AtomicReference

internal data class AndroidLoadedExternalSubtitle(
    val track: YTrack,
    val cues: List<YSubtitleCue>,
)

internal data class AndroidSubtitleDocument(
    val text: String,
    val format: YSubtitleFormat,
    val cues: List<YSubtitleCue>,
)

/** Bounded sidecar loader. It never feeds external subtitle bytes into the video decoder. */
internal class AndroidExternalSubtitleLoader(
    private val resolveContent: () -> ContentResolver,
) {
    constructor(context: Context) : this({ context.applicationContext.contentResolver })

    suspend fun readDocument(
        source: YExternalSubtitleSource,
        headers: Map<String, String>,
    ): AndroidSubtitleDocument {
        val loaded = read(source.uri, headers)
        return decodeExternalSubtitle(source, loaded.data, loaded.mimeType)
    }

    suspend fun load(
        source: YExternalSubtitleSource,
        headers: Map<String, String>,
        trackId: String = EXTERNAL_SUBTITLE_TRACK_ID,
        onValidated: ((String, YSubtitleFormat) -> Unit)? = null,
    ): AndroidLoadedExternalSubtitle {
        val (text, format, parsed) = readDocument(source, headers)
        val loadingContext = currentCoroutineContext()
        val cues =
            if (format in setOf(YSubtitleFormat.Ass, YSubtitleFormat.Ssa) &&
                FfmpegNativeBridge.dynamicAssRendererAvailable
            ) {
                val script = YAssSubtitleSource(text.encodeToByteArray(), fullScript = true)
                // Keep the event intervals so idle gaps do not run a frame callback. The full script
                // remains shared and is parsed once by libass, retaining all styles and embedded fonts.
                parsed.map {
                    loadingContext.ensureActive()
                    it.copy(payload = YSubtitlePayload.AssEvent(script))
                }
            } else {
                parsed
            }
        loadingContext.ensureActive()
        onValidated?.invoke(text, format)
        return AndroidLoadedExternalSubtitle(
            track = source.catalogTrack(trackId).copy(codec = format.externalMimeType(), selected = true),
            cues = cues,
        )
    }

    private suspend fun read(
        uriString: String,
        headers: Map<String, String>,
    ): LoadedBytes =
        when (uriString.substringBefore(':').lowercase()) {
            "http", "https" -> retrySubtitleRead { readHttp(uriString, headers) }
            "content", "file", "android.resource" -> {
                val uri = Uri.parse(uriString)
                val contentResolver = resolveContent()
                val signal = CancellationSignal()
                val input = AtomicReference<InputStream?>()
                withSubtitleReadCancellation(
                    close = {
                        signal.cancel()
                        runCatching { input.getAndSet(null)?.close() }
                    },
                ) {
                    // getType is a synchronous provider call without CancellationSignal. The
                    // declared format, URI suffix and content prefix already identify text cues.
                    val descriptor =
                        requireNotNull(contentResolver.openAssetFileDescriptor(uri, "r", signal)) {
                            "External subtitle source cannot be opened"
                        }
                    descriptor.use {
                        currentCoroutineContext().ensureActive()
                        descriptor.createInputStream().use { stream ->
                            input.set(stream)
                            currentCoroutineContext().ensureActive()
                            LoadedBytes(stream.readBoundedSubtitleBytes(), mimeType = null)
                        }
                    }
                }
            }
            else -> error("External subtitle source scheme is unsupported")
        }

    private suspend fun readHttp(
        uri: String,
        headers: Map<String, String>,
    ): LoadedBytes {
        val transport = AndroidHttpMediaTransport(followSafeRedirects = true, callTimeoutSeconds = 12L)
        return withSubtitleReadCancellation(close = { transport.close() }) {
            val protocol =
                if (uri.startsWith("https:", ignoreCase = true)) {
                    YSourceProtocol.Https
                } else {
                    YSourceProtocol.Http
                }
            val response =
                transport.open(
                    YMediaTransportRequest(
                        uri = uri,
                        protocol = protocol,
                        headers = headers,
                        originBoundHeaderNames = headers.keys.filterNot { it.equals("User-Agent", true) }.toSet(),
                    ),
                )
            if (response.statusCode in RETRYABLE_SUBTITLE_STATUS) throw TransientSubtitleResponse()
            require(response.statusCode in 200..299) { "External subtitle request failed" }
            response.contentLength?.let { declaredLength ->
                require(declaredLength <= MAX_EXTERNAL_SUBTITLE_BYTES) {
                    "External subtitle exceeds the size limit"
                }
            }
            val initialSize = response.contentLength?.coerceIn(0L, 256L * 1024)?.toInt() ?: READ_BUFFER_BYTES
            val output = ByteArrayOutputStream(initialSize)
            val buffer = ByteArray(READ_BUFFER_BYTES)
            var emptyReads = 0
            var total = 0
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = transport.read(buffer, 0, buffer.size)
                if (count < 0) break
                if (count == 0) {
                    emptyReads++
                    if (emptyReads >= 8) throw IOException("Subtitle read stalled")
                    delay(10L)
                    continue
                }
                emptyReads = 0
                total += count
                require(total <= MAX_EXTERNAL_SUBTITLE_BYTES) {
                    "External subtitle exceeds the size limit"
                }
                output.write(buffer, 0, count)
            }
            LoadedBytes(data = output.toByteArray(), mimeType = null)
        }
    }
}

internal suspend fun decodeExternalSubtitle(
    source: YExternalSubtitleSource,
    data: ByteArray,
    mimeType: String? = null,
): AndroidSubtitleDocument {
    val loadingContext = currentCoroutineContext()
    loadingContext.ensureActive()
    val text = decodeSubtitleFile(data, source.language, subtitleAddressName(source.uri))
    loadingContext.ensureActive()
    val format =
        source.format
            ?: externalTextSubtitleFormat(
                uri = source.uri,
                mimeType = mimeType,
                contentPrefix = text.take(FORMAT_SNIFF_CHARACTERS),
            )
            ?: error("External subtitle format is unsupported")
    require(format.standaloneTextSupported) {
        "External subtitle format is unsupported"
    }
    // A sidecar describes the whole title, even when the video child opens just one DASH
    // Period. Mark that time domain before either plain text or full-script ASS is published.
    val parsed =
        YTextSubtitleParser.parse(text, format, loadingContext::ensureActive).cues.map {
            it.copy(timeBase = YSubtitleTimeBase.Presentation)
        }
    loadingContext.ensureActive()
    require(parsed.isNotEmpty()) { "External subtitle contains no displayable cues" }
    return AndroidSubtitleDocument(text, format, parsed)
}

/** A sibling closes blocking IO as soon as its parent is cancelled, before the read can return. */
internal suspend fun <T> withSubtitleReadCancellation(
    close: suspend () -> Unit,
    read: suspend () -> T,
): T =
    withContext(Dispatchers.IO) {
        coroutineScope {
            val closer =
                launch(start = CoroutineStart.UNDISPATCHED) {
                    try {
                        awaitCancellation()
                    } finally {
                        withContext(NonCancellable + Dispatchers.IO) { close() }
                    }
                }
            try {
                read().also { currentCoroutineContext().ensureActive() }
            } finally {
                withContext(NonCancellable) { closer.cancelAndJoin() }
            }
        }
    }

private val RETRYABLE_SUBTITLE_STATUS = setOf(408, 500, 502, 503, 504)

private class TransientSubtitleResponse : IOException()

internal suspend fun <T> retrySubtitleRead(read: suspend () -> T): T =
    try {
        read()
    } catch (error: IOException) {
        currentCoroutineContext().ensureActive()
        if (error is AndroidRangeResponseException ||
            error is javax.net.ssl.SSLException ||
            error is java.net.ProtocolException
        ) {
            throw error
        }
        // The previous transport has closed. A new selection or session cancels this delay.
        delay(350L)
        read()
    }

private data class LoadedBytes(
    val data: ByteArray,
    val mimeType: String?,
)

private suspend fun InputStream.readBoundedSubtitleBytes(): ByteArray {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(READ_BUFFER_BYTES)
    var emptyReads = 0
    var total = 0
    while (true) {
        currentCoroutineContext().ensureActive()
        val count = read(buffer)
        if (count < 0) break
        if (count == 0) {
            emptyReads++
            if (emptyReads >= 8) throw IOException("Subtitle read stalled")
            delay(10L)
            continue
        }
        emptyReads = 0
        total += count
        require(total <= MAX_EXTERNAL_SUBTITLE_BYTES) { "External subtitle exceeds the size limit" }
        output.write(buffer, 0, count)
    }
    return output.toByteArray()
}

private fun YSubtitleFormat.externalMimeType(): String =
    when (this) {
        YSubtitleFormat.Srt -> "application/x-subrip"
        YSubtitleFormat.WebVtt -> "text/vtt"
        YSubtitleFormat.Ass -> "text/x-ass"
        YSubtitleFormat.Ssa -> "text/x-ssa"
        YSubtitleFormat.Smi -> "application/x-sami"
        YSubtitleFormat.MicroDvd -> "text/x-microdvd"
        YSubtitleFormat.Ttml -> "application/ttml+xml"
        else -> error("External subtitle format is unsupported")
    }

internal const val EXTERNAL_SUBTITLE_TRACK_ID = "subtitle:external"
internal const val EXTERNAL_SUBTITLE_TRACK_PREFIX = "$EXTERNAL_SUBTITLE_TRACK_ID:"

internal fun externalSubtitleTrackId(index: Int): String {
    require(index >= 0)
    return "$EXTERNAL_SUBTITLE_TRACK_PREFIX$index"
}

private const val FORMAT_SNIFF_CHARACTERS = 4_096
internal const val MAX_EXTERNAL_SUBTITLE_BYTES = 8 * 1024 * 1024
private const val READ_BUFFER_BYTES = 16 * 1024
