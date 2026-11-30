package com.yfuse.core.data

internal fun Int?.toBitsPerSecond(): Int? =
    this?.takeIf { it > 0 }?.let { value ->
        if (value > Int.MAX_VALUE / 1_000) Int.MAX_VALUE else value * 1_000
    }

internal fun String?.toFrameRate(): Double? {
    val value = this?.lowercase() ?: return null
    return when {
        value.startsWith("24") -> 24.0
        value.startsWith("25") || value == "pal" -> 25.0
        value.startsWith("30") || value == "ntsc" -> 30.0
        value.startsWith("50") -> 50.0
        value.startsWith("60") -> 60.0
        else -> value.filter { it.isDigit() || it == '.' }.toDoubleOrNull()
    }
}
