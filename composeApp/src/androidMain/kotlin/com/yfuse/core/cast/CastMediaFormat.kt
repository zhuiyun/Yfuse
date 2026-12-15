package com.yfuse.core.cast

import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaMetadata
import org.json.JSONObject

internal fun String.castContentType(): String =
    when {
        substringBefore('?').endsWith(".m3u8", true) -> "application/x-mpegURL"
        substringBefore('?').endsWith(".webm", true) -> "video/webm"
        else -> "video/mp4"
    }

internal fun String.castXmlUnescape() =
    replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")

internal fun CastMediaProfile.toJson(): JSONObject =
    JSONObject().apply {
        contentType?.takeIf(String::isNotBlank)?.let { put("contentType", it) }
        videoCodec?.takeIf(String::isNotBlank)?.let { put("videoCodec", it) }
        audioCodec?.takeIf(String::isNotBlank)?.let { put("audioCodec", it) }
        width?.takeIf { it > 0 }?.let { put("width", it) }
        height?.takeIf { it > 0 }?.let { put("height", it) }
        frameRate?.takeIf { it.isFinite() && it > 0.0 }?.let { put("frameRate", it) }
        put("dolbyVision", dolbyVision)
        put("dolbyAtmos", dolbyAtmos)
    }

private fun CastMediaProfile.toCastCustomData(
    revision: Long,
    queueIndex: Int,
): JSONObject =
    JSONObject()
        .put("yfuseRevision", revision)
        .put("yfuseQueueIndex", queueIndex)
        .put("yfuseProfile", toJson())

internal fun castMediaInfo(
    mediaUrl: String,
    title: String,
    profile: CastMediaProfile,
    revision: Long,
    queueIndex: Int,
): MediaInfo {
    val metadata =
        MediaMetadata(MediaMetadata.MEDIA_TYPE_MOVIE).apply {
            putString(MediaMetadata.KEY_TITLE, title)
        }
    return MediaInfo
        .Builder(mediaUrl)
        .setStreamType(MediaInfo.STREAM_TYPE_BUFFERED)
        .setContentType(profile.contentType ?: mediaUrl.castContentType())
        .setMetadata(metadata)
        .setCustomData(profile.toCastCustomData(revision, queueIndex))
        .build()
}
