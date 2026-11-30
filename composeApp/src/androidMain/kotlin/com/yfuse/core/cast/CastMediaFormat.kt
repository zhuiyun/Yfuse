package com.yfuse.core.cast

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
