package com.yfuse.core.designsystem

import androidx.compose.animation.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.isSpecified

/** Stable destination colours, published once per theme change. Consumers own their paint clocks. */
@Immutable
data class ThemeColors(
    val palette: Palette,
    val accent: AccentColors,
)

internal val LocalThemeColorTarget = compositionLocalOf<ThemeColors?> { null }

private class ThemeConsumerMemory(
    var theme: ThemeColors?,
    var color: Color,
    var shown: State<Color>? = null,
)

/** Ordinary status/artwork animations pass through. Only a theme target change starts this clock. */
@Composable
internal fun rememberThemeConsumerColor(target: Color): State<Color> {
    val theme = LocalThemeColorTarget.current
    // Route visibility is consulted when a theme change arrives, not observed: read in
    // composition, a route flip recomposed every ThemeText on the covered and uncovered pages.
    val routeVisibility = rememberRouteVisibility()
    val reduced =
        LocalAccessibilityOptions.current.reduceMotion ||
            !Snapshot.withoutReadObservation { routeVisibility.value }
    val memory = remember { ThemeConsumerMemory(theme, target) }
    val animation =
        remember(theme) {
            val visible = Snapshot.withoutReadObservation { memory.shown?.value ?: memory.color }
            if (theme != memory.theme &&
                visible.isSpecified &&
                target.isSpecified &&
                visible != target &&
                !reduced
            ) {
                Animatable(visible)
            } else {
                null
            }
        }
    var finished by remember(animation) { mutableStateOf(animation == null) }
    val shown = if (!finished && animation != null) animation.asState() else rememberUpdatedState(target)
    SideEffect {
        memory.theme = theme
        memory.color = target
        memory.shown = shown
    }
    if (animation != null && !finished) {
        LaunchedEffect(animation, target, reduced) {
            if (reduced || !target.isSpecified) {
                animation.snapTo(if (target.isSpecified) target else animation.value)
            } else {
                animation.animateTo(target, tween(Motion.THEME_CROSSFADE, easing = Motion.Curve))
            }
            finished = true
        }
    }
    return shown
}

/** Compare the ink against the same moving page colour as the background paint. */
internal val LocalThemeSurface = compositionLocalOf<State<Color>?> { null }

internal fun legibleThemeInk(
    ink: Color,
    surface: Color,
): Color =
    if (artworkPageContrastRatio(ink.compositeOver(surface), surface) >= 4.5f) {
        ink
    } else {
        contentColorForSurface(surface)
    }

@Composable
internal fun rememberThemeInk(target: Color): State<Color> {
    val shown = rememberThemeConsumerColor(target)
    val surface = LocalThemeSurface.current ?: return shown
    val palette = LocalThemeColorTarget.current?.palette ?: return shown
    if (target != palette.text && target != palette.body && target != palette.sub && target != palette.sub2) {
        return shown
    }
    return remember(shown, surface, palette) {
        derivedStateOf {
            val background = surface.value
            if (background == palette.background) shown.value else legibleThemeInk(shown.value, background)
        }
    }
}

@Composable
internal fun Modifier.themeBackground(
    color: Color,
    shape: Shape = RectangleShape,
): Modifier {
    val shown = rememberThemeConsumerColor(color)
    return drawWithCache {
        val outline = shape.createOutline(size, layoutDirection, this)
        onDrawBehind { drawOutline(outline, shown.value) }
    }
}
