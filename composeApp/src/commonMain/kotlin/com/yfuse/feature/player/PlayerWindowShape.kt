package com.yfuse.feature.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.useNavigationRail

/** Narrower than this, an upright player window is a phone's. */
private val UprightPhoneMaxWidth = 600.dp

/**
 * The player window stands upright and narrow: a phone playing an upright 短剧. The chrome was
 * drawn for a landscape strip — a top bar needing some 360dp of keys and a bottom row of 600 —
 * so here it stacks its rows and keeps only the keys a narrow bar has room for.
 */
@Composable
internal fun rememberUprightPhoneWindow(): Boolean {
    val size = LocalWindowInfo.current.containerSize
    val density = LocalDensity.current
    return remember(size, density) {
        size.height > size.width && with(density) { size.width.toDp() } < UprightPhoneMaxWidth
    }
}

/** Allow long labels to breathe, leaving a strip of the picture as a dismiss target. */
internal fun fittedPanelWidth(
    width: Dp,
    height: Dp,
    compactWidth: Dp,
    fontScale: Float,
): Dp {
    val natural = if (useNavigationRail(width, height)) (width * 0.32f).coerceIn(320.dp, 420.dp) else compactWidth
    val expanded = natural + 106.dp * (fontScale - 1f).coerceIn(0f, 0.75f)
    val available = if (width >= 320.dp) width - 32.dp else width
    return expanded.coerceIn(1.dp, available.coerceAtLeast(1.dp))
}

@Composable
internal fun playerPanelWidth(compactWidth: Dp): Dp {
    val size = LocalWindowInfo.current.containerSize
    return with(LocalDensity.current) {
        fittedPanelWidth(size.width.toDp(), size.height.toDp(), compactWidth, fontScale)
    }
}
