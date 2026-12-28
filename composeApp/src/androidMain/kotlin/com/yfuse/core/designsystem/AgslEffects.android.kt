package com.yfuse.core.designsystem

import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.asComposeRenderEffect
import android.graphics.RenderEffect as AndroidRenderEffect

/**
 * Single-pass interleaved gradient noise (IGN) dithering shader.
 * Breaks up 8-bit dark gradient banding on OLED displays without visible static.
 */
private const val CINEMA_DITHER_AGSL = """
uniform shader content;
uniform float strength;

half4 main(float2 fragCoord) {
    half4 color = content.eval(fragCoord);
    float ign = fract(52.9829189 * fract(dot(fragCoord, float2(0.06711056, 0.00583715))));
    half grain = half((ign - 0.5) * strength);
    color.rgb = clamp(color.rgb + half3(grain), half3(0.0), half3(1.0));
    return color;
}
"""

/**
 * Luminance-modulated holographic foil shimmer (`compose-graphics/agsl-recipes.md` #2 & #6).
 * Preserves sharp typography and artwork while sweeping a subtle cinema-grade prismatic highlight.
 */
private const val HOLOGRAPHIC_FOIL_AGSL = """
uniform shader content;
uniform float2 resolution;
uniform float phase;
uniform float intensity;

half4 main(float2 fragCoord) {
    half4 color = content.eval(fragCoord);
    if (color.a <= 0.001) return color;
    float2 uv = fragCoord / max(resolution, float2(1.0));
    float diag = uv.x * 0.85 + uv.y * 0.45;
    float band = exp(-pow((diag - phase) * 5.2, 2.0));
    float n = diag * 9.0 + phase * 4.0;
    half3 prism = half3(
        sin(n) * 0.5 + 0.5,
        sin(n + 2.094) * 0.5 + 0.5,
        sin(n + 4.188) * 0.5 + 0.5
    );
    half luma = dot(color.rgb, half3(0.299, 0.587, 0.114));
    half boost = half(band * intensity) * (half(0.45) + luma * half(0.85));
    half3 shimmer = mix(half3(1.0), prism, half(0.55));
    color.rgb = clamp(color.rgb + shimmer * boost, half3(0.0), half3(1.0));
    return color;
}
"""

actual fun cinemaDitherRenderEffect(strength: Float): RenderEffect? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || strength <= 0f) return null
    return buildCinemaDitherEffect(strength)
}

actual fun holographicFoilRenderEffect(
    widthPx: Float,
    heightPx: Float,
    phase: Float,
    intensity: Float,
): RenderEffect? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || intensity <= 0f) return null
    return buildHolographicFoilEffect(widthPx, heightPx, phase, intensity)
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private val cinemaDitherShader =
    object : ThreadLocal<RuntimeShader>() {
        override fun initialValue(): RuntimeShader = RuntimeShader(CINEMA_DITHER_AGSL)
    }

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private val holographicFoilShader =
    object : ThreadLocal<RuntimeShader>() {
        override fun initialValue(): RuntimeShader = RuntimeShader(HOLOGRAPHIC_FOIL_AGSL)
    }

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun buildCinemaDitherEffect(strength: Float): RenderEffect {
    val shader = cinemaDitherShader.get() ?: RuntimeShader(CINEMA_DITHER_AGSL)
    shader.setFloatUniform("strength", strength)
    return AndroidRenderEffect.createRuntimeShaderEffect(shader, "content").asComposeRenderEffect()
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun buildHolographicFoilEffect(
    widthPx: Float,
    heightPx: Float,
    phase: Float,
    intensity: Float,
): RenderEffect {
    val shader = holographicFoilShader.get() ?: RuntimeShader(HOLOGRAPHIC_FOIL_AGSL)
    shader.setFloatUniform("resolution", widthPx, heightPx)
    shader.setFloatUniform("phase", phase)
    shader.setFloatUniform("intensity", intensity)
    return AndroidRenderEffect.createRuntimeShaderEffect(shader, "content").asComposeRenderEffect()
}

private const val CAROUSEL_LENS = """
uniform shader content;
uniform float2 extent;
uniform float bend;
half4 main(float2 p) {
    float2 uv = p / extent;
    float edge = mix(uv.x, 1.0 - uv.x, step(0.0, bend));
    float arc = edge * edge * abs(bend);
    float y = (uv.y - 0.5) * (1.0 + 0.115 * arc) + 0.5;
    float feather = clamp(min(y, 1.0 - y) * extent.y + 0.5, 0.0, 1.0);
    float x = uv.x + bend * 0.09 * uv.x * (1.0 - uv.x);
    return content.eval(float2(x, clamp(y, 0.0, 1.0)) * extent) * half(feather);
}
"""

internal actual fun carouselLens(
    width: Float,
    height: Float,
    bend: Float,
): RenderEffect? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
    return try {
        buildCarouselLens(width, height, bend)
    } catch (_: IllegalArgumentException) {
        null
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private val carouselShader =
    object : ThreadLocal<RuntimeShader>() {
        override fun initialValue(): RuntimeShader = RuntimeShader(CAROUSEL_LENS)
    }

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun buildCarouselLens(
    width: Float,
    height: Float,
    bend: Float,
): RenderEffect {
    val shader = carouselShader.get() ?: RuntimeShader(CAROUSEL_LENS)
    shader.setFloatUniform("extent", width, height)
    shader.setFloatUniform("bend", bend)
    return AndroidRenderEffect.createRuntimeShaderEffect(shader, "content").asComposeRenderEffect()
}
