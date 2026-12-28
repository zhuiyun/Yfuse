package com.yfuse.core.designsystem

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.graphicsLayer

/**
 * Android 13+ AGSL film-grain dithering effect (`compose-graphics` AGSL recipe) that eliminates
 * 8-bit OLED banding on smooth dark dynamic gradients at negligible GPU cost. Returns null on
 * API < 33.
 */
expect fun cinemaDitherRenderEffect(strength: Float): RenderEffect?

/**
 * Android 13+ AGSL luminance-modulated holographic foil effect (`compose-graphics/agsl-recipes.md`).
 * [phase] sweeps the iridescent band across the surface; [intensity] controls shimmer visibility.
 */
expect fun holographicFoilRenderEffect(
    widthPx: Float,
    heightPx: Float,
    phase: Float,
    intensity: Float,
): RenderEffect?

/**
 * Subtle film-grain dithering on smooth ambient backdrops to prevent dark gradient banding.
 * Automatically disabled under reduced transparency or when AGSL is unavailable (API < 33).
 */
@Composable
fun Modifier.cinemaDitherGrain(
    strength: Float = 0.012f,
    enabled: Boolean = true,
): Modifier {
    if (!enabled || LocalAccessibilityOptions.current.opaqueGlass || LocalMotionBudget.current.reduced) return this
    val effect = remember(strength) { cinemaDitherRenderEffect(strength) } ?: return this
    return this.graphicsLayer {
        renderEffect = effect
    }
}

/**
 * GPU-accelerated holographic foil shimmer (Android 13+ AGSL) for hero badges and reveal cards.
 * Reads [phase] and [intensity] strictly in the graphicsLayer draw phase (zero recomposition).
 */
@Composable
fun Modifier.holographicFoil(
    phase: () -> Float,
    intensity: () -> Float,
    enabled: Boolean = true,
): Modifier {
    if (!enabled || LocalAccessibilityOptions.current.reduceMotion || calmMotion()) return this
    return this.graphicsLayer {
        val strength = intensity().coerceIn(0f, 1f)
        renderEffect =
            if (strength > 0.005f && size.width > 1f && size.height > 1f) {
                holographicFoilRenderEffect(size.width, size.height, phase(), strength)
            } else {
                null
            }
    }
}

internal expect fun carouselLens(
    width: Float,
    height: Float,
    bend: Float,
): RenderEffect?

/** Retain only the active size. Adjacent pages never share a mutable shader. */
internal class CarouselLensCache {
    private var width = 0f
    private var height = 0f
    private val effects = arrayOfNulls<RenderEffect>(49)
    private val attempted = BooleanArray(effects.size)

    fun get(
        w: Float,
        h: Float,
        bend: Float,
    ): RenderEffect? {
        if (w < 2f || h < 2f || !bend.isFinite()) return null
        val step = kotlin.math.round(bend.coerceIn(-1f, 1f) * 24f).toInt()
        if (step == 0) return null
        if (width != w || height != h) {
            effects.fill(null)
            attempted.fill(false)
            width = w
            height = h
        }
        val index = step + 24
        if (!attempted[index]) {
            attempted[index] = true
            effects[index] = carouselLens(w, h, step / 24f)
        }
        return effects[index]
    }
}
