@file:Suppress("ktlint:standard:property-naming")

package com.yfuse.core.designsystem

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance

private const val MinimumArtworkPageContrast = 4.5f
private const val StrongArtworkPageContrast = 7.0f

internal fun artworkPageContrastRatio(
    first: Color,
    second: Color,
): Float {
    val light = maxOf(first.luminance(), second.luminance())
    val dark = minOf(first.luminance(), second.luminance())
    return (light + 0.05f) / (dark + 0.05f)
}

/**
 * Moves a semantic foreground toward whichever neutral endpoint has the greater contrast.
 *
 * [preferredContrast] is a target, not a promise: around middle luminance no colour can reach
 * 7:1 against the background. In that case the function returns the higher-contrast of black
 * or white. One of those endpoints always clears the 4.5:1 normal-text floor, so readability
 * is protected without changing the sampled page colour that has to meet the hero exactly.
 */
private fun readableArtworkInk(
    foreground: Color,
    background: Color,
    preferredContrast: Float,
): Color {
    if (artworkPageContrastRatio(foreground, background) >= preferredContrast) return foreground

    val whiteContrast = artworkPageContrastRatio(Color.White, background)
    val blackContrast = artworkPageContrastRatio(Color.Black, background)
    val target = if (whiteContrast >= blackContrast) Color.White else Color.Black
    var result = foreground
    repeat(24) {
        result = lerp(result, target, 0.12f)
        if (artworkPageContrastRatio(result, background) >= preferredContrast) return result
    }
    return target
}

/**
 * Semantic palette for the exact poster-derived page colour.
 *
 * The sampled background is intentionally never retinted here. Altering it would make
 * the fully transparent final hero pixel reveal a different colour and bring the seam
 * back. Readability is solved only on the foreground side.
 */
fun resolveArtworkPagePalette(background: Color): Palette {
    val darkPaletteContrast = artworkPageContrastRatio(DarkPalette.text, background)
    val lightPaletteContrast = artworkPageContrastRatio(LightPalette.text, background)
    val useDarkPalette = darkPaletteContrast >= lightPaletteContrast
    val base = if (useDarkPalette) DarkPalette else LightPalette
    return base.copy(
        background = background,
        text = readableArtworkInk(base.text, background, StrongArtworkPageContrast),
        sub = readableArtworkInk(base.sub, background, MinimumArtworkPageContrast),
        sub2 = readableArtworkInk(base.sub2, background, MinimumArtworkPageContrast),
        body = readableArtworkInk(base.body, background, MinimumArtworkPageContrast),
        hint = readableArtworkInk(base.hint, background, MinimumArtworkPageContrast),
        error = readableArtworkInk(base.error, background, MinimumArtworkPageContrast),
        isDark = useDarkPalette,
    )
}

@Composable
fun rememberArtworkPagePalette(background: Color?): Palette {
    val inherited = LocalPalette.current
    return remember(background, inherited) {
        background?.let(::resolveArtworkPagePalette) ?: inherited
    }
}

internal fun Palette.artworkPageForegrounds(): List<Color> = listOf(text, sub, sub2, body, hint, error)

internal fun carouselArtworkPagePalette(
    target: Palette,
    displayed: Color,
): Palette =
    if (displayed == target.background ||
        target.artworkPageForegrounds().all {
            artworkPageContrastRatio(it.compositeOver(displayed), displayed) >= MinimumArtworkPageContrast
        }
    ) {
        target
    } else {
        resolveArtworkPagePalette(displayed)
    }

/** Keep the normal palette stable through a carousel transition while its ink remains readable. */
@Composable
internal fun CarouselArtworkPageTheme(
    background: Color?,
    artworkAccent: Color?,
    content: @Composable (State<Color>) -> Unit,
) {
    val useArtwork = LocalAccessibilityOptions.current.glassArtwork
    val targetPalette = rememberArtworkPagePalette(if (useArtwork) background else null)
    // Match the detail surface. A route returning to view already starts at its retained colour.
    val pageColor =
        if (LocalRouteVisible.current) {
            rememberAnimatedColorState(targetPalette.background)
        } else {
            rememberUpdatedState(targetPalette.background)
        }
    val palette =
        remember(targetPalette, pageColor) {
            derivedStateOf(structuralEqualityPolicy()) { carouselArtworkPagePalette(targetPalette, pageColor.value) }
        }
    ArtworkPaletteTheme(palette.value, artworkAccent) { content(pageColor) }
}

/** Publishes the poster-aware semantic palette to Yfuse and Material controls. */
@Composable
fun ArtworkPageTheme(
    background: Color?,
    artworkAccent: Color?,
    content: @Composable () -> Unit,
) {
    val useArtwork = LocalAccessibilityOptions.current.glassArtwork
    ArtworkPaletteTheme(rememberArtworkPagePalette(if (useArtwork) background else null), artworkAccent, content)
}

@Composable
private fun ArtworkPaletteTheme(
    palette: Palette,
    artworkAccent: Color?,
    content: @Composable () -> Unit,
) {
    val inheritedArtwork = LocalArtworkAccent.current
    val enabled = LocalAccessibilityOptions.current.glassArtwork
    val resolvedArtwork = if (enabled) artworkAccent ?: inheritedArtwork else null
    val inheritedAccent = LocalAccentColors.current
    val accentColors =
        remember(resolvedArtwork, palette, inheritedAccent) {
            resolveAccentColors(resolvedArtwork ?: inheritedAccent.accent, palette.isDark, palette.background)
        }
    val outerScheme = MaterialTheme.colorScheme
    val surface = palette.card.compositeOver(palette.background)
    val surfaceVariant = palette.card2.compositeOver(palette.background)

    CompositionLocalProvider(
        LocalPalette provides palette,
        LocalGlassAppearance provides palette.isDark,
        LocalArtworkAccent provides resolvedArtwork,
        LocalAccentColors provides accentColors,
    ) {
        MaterialTheme(
            colorScheme =
                outerScheme.copy(
                    primary = accentColors.accent,
                    onPrimary = accentColors.onAccent,
                    primaryContainer = accentColors.container,
                    onPrimaryContainer = accentColors.accent,
                    secondary = palette.sub,
                    tertiary = accentColors.accent,
                    onTertiary = accentColors.onAccent,
                    tertiaryContainer = accentColors.container,
                    onTertiaryContainer = accentColors.accent,
                    background = palette.background,
                    onBackground = palette.text,
                    surface = surface,
                    onSurface = palette.text,
                    surfaceVariant = surfaceVariant,
                    onSurfaceVariant = palette.sub2,
                    outline = palette.controlBorder,
                    outlineVariant = palette.tabbarBorder,
                    error = palette.error,
                    onError = palette.onError,
                    errorContainer = palette.errorContainer,
                    onErrorContainer = palette.onErrorContainer,
                ),
            typography = MaterialTheme.typography,
            shapes = MaterialTheme.shapes,
            content = content,
        )
    }
}
