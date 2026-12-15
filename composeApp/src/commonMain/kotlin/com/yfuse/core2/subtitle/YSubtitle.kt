package com.yfuse.core2.subtitle

enum class YSubtitleFormat {
    Srt,
    WebVtt,
    Ass,
    Ssa,
    Pgs,
    VobSub,

    /** DVB bitmap subtitles (broadcast recordings); drawn from FFmpeg display sets like PGS. */
    DvbSub,
    Tx3g,

    /** SAMI (`.smi`), common for Korean releases. */
    Smi,

    /** MicroDVD (`.sub` text): frame-numbered lines. */
    MicroDvd,

    /** TTML / DFXP (`.ttml`, `.dfxp`, `.xml`). */
    Ttml,
    Unknown,
    ;

    val textOverlaySupported: Boolean
        get() = this == Srt || this == WebVtt || this == Ass || this == Ssa || this == Tx3g

    val standaloneTextSupported: Boolean
        get() =
            this == Srt ||
                this == WebVtt ||
                this == Ass ||
                this == Ssa ||
                this == Smi ||
                this == MicroDvd ||
                this == Ttml

    /** Bitmap formats FFmpeg decodes into display sets. */
    val bitmapDisplaySet: Boolean
        get() = this == Pgs || this == VobSub || this == DvbSub
}

/** Immutable script/header and optional container fonts, shared by every packet in one ASS track. */
class YAssSubtitleSource(
    val data: ByteArray,
    val fullScript: Boolean,
    val fonts: List<YSubtitleFont> = emptyList(),
    val canvasWidth: Int = 0,
    val canvasHeight: Int = 0,
)

class YSubtitleFont(
    val name: String,
    val data: ByteArray,
)

sealed interface YSubtitlePayload {
    /** The overlay owns rendering; packet decode never takes a libass frame at a future demux PTS. */
    data class AssEvent(
        val source: YAssSubtitleSource,
        val packet: ByteArray? = null,
    ) : YSubtitlePayload

    data class TextStyle(
        val bold: Boolean = false,
        val italic: Boolean = false,
        val underline: Boolean = false,
        /** Packed ARGB; null keeps the user-selected subtitle colour. */
        val primaryColorArgb: Int? = null,
        val fontSizePoints: Float? = null,
        /** ASS numpad alignment (1..9). */
        val alignment: Int = 2,
        val outline: Float? = null,
        val shadow: Float? = null,
    ) {
        init {
            require(alignment in 1..9)
            require(fontSizePoints == null || fontSizePoints.isFinite() && fontSizePoints > 0f)
            require(outline == null || outline.isFinite() && outline >= 0f)
            require(shadow == null || shadow.isFinite() && shadow >= 0f)
        }
    }

    data class Text(
        val plainText: String,
        val sourceMarkup: String = plainText,
        val style: TextStyle = TextStyle(),
    ) : YSubtitlePayload

    /** Encoded bitmap/text packet owned by a platform decoder, not by the video renderer. */
    data class Encoded(
        val data: ByteArray,
        val format: YSubtitleFormat,
    ) : YSubtitlePayload

    /** Straight ARGB pixels; platform Bitmap creation premultiplies them for presentation. */
    data class BitmapArgb(
        val width: Int,
        val height: Int,
        val x: Int,
        val y: Int,
        val canvasWidth: Int,
        val canvasHeight: Int,
        val pixels: IntArray,
    ) : YSubtitlePayload {
        init {
            require(width > 0 && height > 0)
            require(x >= 0 && y >= 0)
            require(canvasWidth >= x + width && canvasHeight >= y + height)
            require(pixels.size == width * height)
        }
    }
}

/** Embedded packets use their child source clock; sidecar files use the whole-title clock. */
enum class YSubtitleTimeBase { Source, Presentation }

data class YSubtitleCue(
    val id: String,
    val startUs: Long,
    val endUs: Long,
    val payload: YSubtitlePayload,
    /** Translation from the authored script clock to the public presentation clock. */
    val sourceTimeOffsetUs: Long = 0L,
    val timeBase: YSubtitleTimeBase = YSubtitleTimeBase.Source,
) {
    init {
        require(startUs >= 0L) { "Subtitle start must be non-negative" }
        require(endUs > startUs) { "Subtitle end must be after start" }
    }
}

/** Decodes one subtitle packet whose timing is supplied by its media container. */
object YEmbeddedSubtitleDecoder {
    fun decode(
        data: ByteArray,
        format: YSubtitleFormat,
        startUs: Long,
        durationUs: Long?,
        id: String,
    ): YSubtitleCue? {
        if (!format.textOverlaySupported || data.isEmpty()) return null
        val packetText =
            when (format) {
                YSubtitleFormat.Tx3g -> data.decodeTx3g()
                else -> data.decodeToString()
            }.trimEnd('\u0000', '\r', '\n')
        val markup =
            when (format) {
                YSubtitleFormat.Ass, YSubtitleFormat.Ssa -> packetText.assDialogueText()
                else -> packetText
            }.replace("\\N", "\n").replace("\\n", "\n")
        val plainText =
            markup
                .replace(ASS_OVERRIDE, "")
                .replace(SIMPLE_TAG, "")
                .decodeBasicEntities()
                .trim()
        if (plainText.isEmpty()) return null
        val safeStartUs = startUs.coerceAtLeast(0L)
        val safeDurationUs = durationUs?.takeIf { it > 0L } ?: DEFAULT_PACKET_DURATION_US
        return YSubtitleCue(
            id = id,
            startUs = safeStartUs,
            endUs = safeStartUs + safeDurationUs,
            payload =
                YSubtitlePayload.Text(
                    plainText = plainText,
                    sourceMarkup = markup,
                    style =
                        if (format == YSubtitleFormat.Ass || format == YSubtitleFormat.Ssa) {
                            assTextStyle(markup)
                        } else {
                            YSubtitlePayload.TextStyle()
                        },
                ),
        )
    }
}

/** Immutable cue index used by an independent subtitle overlay above SurfaceView. */
class YSubtitleTimeline(
    cues: List<YSubtitleCue>,
) {
    private val ordered = cues.sortedWith(compareBy(YSubtitleCue::startUs, YSubtitleCue::endUs, YSubtitleCue::id))

    // Prefix maxima let a seek skip expired runs while preserving long overlapping cues.
    private val latestEnd =
        LongArray(ordered.size).apply {
            var end = Long.MIN_VALUE
            ordered.forEachIndexed { index, cue ->
                end = maxOf(end, cue.endUs)
                this[index] = end
            }
        }

    val cues: List<YSubtitleCue> get() = ordered

    fun activeAt(
        playbackPositionUs: Long,
        delayUs: Long = 0L,
    ): List<YSubtitleCue> {
        val subtitlePositionUs = playbackPositionUs - delayUs
        if (subtitlePositionUs < 0L || ordered.isEmpty()) return emptyList()
        val upperBound = ordered.firstIndexAfter(subtitlePositionUs)
        var first = 0
        var last = upperBound
        while (first < last) {
            val mid = (first + last) ushr 1
            if (latestEnd[mid] <= subtitlePositionUs) first = mid + 1 else last = mid
        }
        if (first == upperBound) return emptyList()
        return ordered.subList(first, upperBound).filter { cue -> subtitlePositionUs < cue.endUs }
    }
}

/** Resolves supported text sidecars without trusting an HTTP content type or filename alone. */
fun externalTextSubtitleFormat(
    uri: String,
    mimeType: String? = null,
    contentPrefix: String = "",
): YSubtitleFormat? {
    val declared =
        when (mimeType?.substringBefore(';')?.trim()?.lowercase()) {
            "application/x-subrip", "application/srt", "text/srt" -> YSubtitleFormat.Srt
            "text/vtt" -> YSubtitleFormat.WebVtt
            "text/x-ass", "text/x-ssa", "application/x-ass", "application/x-ssa" -> YSubtitleFormat.Ass
            "application/x-sami", "application/smil" -> YSubtitleFormat.Smi
            "application/ttml+xml" -> YSubtitleFormat.Ttml
            else -> null
        }
    if (declared != null) return declared

    val prefix = contentPrefix.removePrefix("\uFEFF").trimStart()
    val path = uri.substringBefore('#').substringBefore('?').lowercase()
    val extension =
        when {
            path.endsWith(".srt") -> YSubtitleFormat.Srt
            path.endsWith(".vtt") -> YSubtitleFormat.WebVtt
            path.endsWith(".ass") -> YSubtitleFormat.Ass
            path.endsWith(".ssa") -> YSubtitleFormat.Ssa
            path.endsWith(".smi") || path.endsWith(".sami") -> YSubtitleFormat.Smi
            path.endsWith(".ttml") || path.endsWith(".dfxp") -> YSubtitleFormat.Ttml
            // A .sub is MicroDVD text only when it reads as such; VobSub's .sub is binary.
            path.endsWith(".sub") && MICRO_DVD_LINE.containsMatchIn(prefix.take(256)) -> YSubtitleFormat.MicroDvd
            else -> null
        }
    if (extension != null) return extension

    return when {
        prefix.startsWith("WEBVTT", ignoreCase = true) -> YSubtitleFormat.WebVtt
        prefix.startsWith("<SAMI", ignoreCase = true) -> YSubtitleFormat.Smi
        TTML_ROOT_NAME.containsMatchIn(
            prefix,
        ) &&
            (prefix.contains("ttml") || prefix.contains("ttaf1")) -> YSubtitleFormat.Ttml
        MICRO_DVD_LINE.matchesAt(prefix, 0) -> YSubtitleFormat.MicroDvd
        prefix.startsWith("[Script Info]", ignoreCase = true) ||
            prefix.contains("\n[Events]", ignoreCase = true) -> YSubtitleFormat.Ass
        "-->" in prefix -> YSubtitleFormat.Srt
        else -> null
    }
}

private fun List<YSubtitleCue>.firstIndexAfter(positionUs: Long): Int {
    var low = 0
    var high = size
    while (low < high) {
        val middle = (low + high) ushr 1
        if (this[middle].startUs <= positionUs) {
            low = middle + 1
        } else {
            high = middle
        }
    }
    return low
}

private fun ByteArray.decodeTx3g(): String {
    if (size < 2) return decodeToString()
    val textSize = ((this[0].toInt() and 0xff) shl 8) or (this[1].toInt() and 0xff)
    if (textSize <= 0 || textSize > size - 2) return decodeToString()
    return copyOfRange(2, 2 + textSize).decodeToString()
}

private fun String.assDialogueText(): String {
    val payload = removePrefix("Dialogue:").trimStart()
    val fields = payload.split(',', limit = ASS_PACKET_FIELD_COUNT)
    return fields.lastOrNull().orEmpty()
}

/** Parses whole-cue ASS overrides without moving video frames through a GPU composition path. */
fun assTextStyle(
    markup: String,
    inherited: YSubtitlePayload.TextStyle = YSubtitlePayload.TextStyle(),
): YSubtitlePayload.TextStyle {
    val commands = ASS_OVERRIDE.findAll(markup).joinToString("\\") { it.value.trim('{', '}') }

    fun flag(name: String): Boolean? =
        Regex("(?:^|\\\\)$name(-?\\d+)", RegexOption.IGNORE_CASE)
            .findAll(commands)
            .lastOrNull()
            ?.groupValues
            ?.get(1)
            ?.toIntOrNull()
            ?.let { it != 0 }

    fun number(name: String): Float? =
        Regex("(?:^|\\\\)$name([0-9]+(?:\\.[0-9]+)?)", RegexOption.IGNORE_CASE)
            .findAll(commands)
            .lastOrNull()
            ?.groupValues
            ?.get(1)
            ?.toFloatOrNull()
    val alignment =
        Regex("(?:^|\\\\)an([1-9])", RegexOption.IGNORE_CASE)
            .findAll(commands)
            .lastOrNull()
            ?.groupValues
            ?.get(1)
            ?.toIntOrNull()
            ?: inherited.alignment
    val color =
        Regex("(?:^|\\\\)(?:1?c)&H([0-9A-F]{6,8})&?", RegexOption.IGNORE_CASE)
            .findAll(commands)
            .lastOrNull()
            ?.groupValues
            ?.get(1)
            ?.assColorArgb()
    return YSubtitlePayload.TextStyle(
        bold = flag("b") ?: inherited.bold,
        italic = flag("i") ?: inherited.italic,
        underline = flag("u") ?: inherited.underline,
        primaryColorArgb = color ?: inherited.primaryColorArgb,
        fontSizePoints = number("fs") ?: inherited.fontSizePoints,
        alignment = alignment,
        outline = number("bord") ?: inherited.outline,
        shadow = number("shad") ?: inherited.shadow,
    )
}

internal fun String.assColorArgb(): Int? {
    val raw = toLongOrNull(16) ?: return null
    val red = (raw and 0xff).toInt()
    val green = ((raw ushr 8) and 0xff).toInt()
    val blue = ((raw ushr 16) and 0xff).toInt()
    val assAlpha = if (length >= 8) ((raw ushr 24) and 0xff).toInt() else 0
    val alpha = 0xff - assAlpha
    return (alpha shl 24) or (red shl 16) or (green shl 8) or blue
}

private fun String.decodeBasicEntities(): String =
    replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&amp;", "&")
        .replace("&nbsp;", " ")

private val SIMPLE_TAG = Regex("</?[A-Za-z][^>]*>")
private val ASS_OVERRIDE = Regex("\\{[^}]*\\}")
private const val ASS_PACKET_FIELD_COUNT = 9
private const val DEFAULT_PACKET_DURATION_US = 5_000_000L

private val MICRO_DVD_LINE = Regex("\\{\\d+\\}\\{\\d*\\}")

private val TTML_ROOT_NAME = Regex("<(?:[A-Za-z_][A-Za-z0-9_.-]*:)?tt(?:\\s|>)")
