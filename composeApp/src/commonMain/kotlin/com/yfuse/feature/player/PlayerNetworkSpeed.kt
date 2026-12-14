package com.yfuse.feature.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.ThemeText as Text

@Composable
internal expect fun rememberPlayerReceiveRate(): State<Long?>

/** An unavailable or reset counter needs another sample. A flat counter really means zero. */
internal fun playerReceiveBytesPerSecond(
    previousBytes: Long,
    currentBytes: Long,
    elapsedMs: Long,
): Long? {
    if (previousBytes < 0 || currentBytes < previousBytes || elapsedMs <= 0) return null
    return ((currentBytes - previousBytes).toDouble() * 1_000 / elapsedMs).toLong()
}

internal fun playerNetworkSpeedLabel(bytesPerSecond: Long?): String =
    when {
        bytesPerSecond == null -> "—"
        bytesPerSecond < 1_000 -> "$bytesPerSecond B/s"
        bytesPerSecond < 1_000_000 -> "${bytesPerSecond / 1_000} KB/s"
        else -> "${bytesPerSecond / 1_000_000}.${bytesPerSecond / 100_000 % 10} MB/s"
    }

@Composable
internal fun PlayerNetworkSpeed() {
    val rate by rememberPlayerReceiveRate()
    if ((rate ?: 0L) <= 0L) return
    val label = playerNetworkSpeedLabel(rate)
    Text(
        "↓ $label",
        style = AppTypography.caption.regular.copy(shadow = PlayerVideoTextShadow, fontFeatureSettings = "tnum"),
        color = Color.White.copy(alpha = 0.90f),
        maxLines = 1,
        softWrap = false,
        modifier = Modifier.clearAndSetSemantics { contentDescription = "应用下载速度 $label" },
    )
}
