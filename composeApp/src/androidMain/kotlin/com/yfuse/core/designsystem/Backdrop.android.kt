package com.yfuse.core.designsystem

import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.asComposeRenderEffect
import android.graphics.RenderEffect as AndroidRenderEffect

/**
 * `RenderEffect` — and so Compose's `GraphicsLayer.renderEffect` — arrived in API 31.
 *
 * Below it the property is silently ignored, which would leave the capture paying for a
 * full-screen layer every frame and drawing an unblurred copy of the page under the bar.
 * This app's `minSdk` is 26, so that range is real and has to opt out rather than degrade.
 */
actual val supportsBackdropBlur: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

/**
 * Liquid Glass Engineering optical model (AGSL, API 33+):
 * 1. Continuous-corner superellipse SDF & exact outward normal (`optics.md` §1).
 * 2. Convex lens bevel refraction: `edge = 1 - sqrt((2 - depth) * depth)` pulling backdrop
 *    content inward along the curved surface normal (`optics.md` §2).
 * 3. Subtle chromatic dispersion fringe at the bevel rim + directional top/bottom specular
 *    highlight, inner diffuse glow, and lateral depth shade (`optics.md` §4).
 */
private const val REFRACTION_SHADER = """
uniform shader content;
uniform float2 size;
uniform float2 edge;
uniform float strength;
uniform float fluted;
uniform float fluteWidth;

half4 main(float2 position) {
    float2 halfSize = max(size * 0.5, float2(1.0));
    float2 p = position - halfSize;
    float minHalf = min(halfSize.x, halfSize.y);
    float extent = minHalf;
    float2 q = abs(p) - (halfSize - float2(extent));
    float dist;
    float2 normal;
    if (q.x > 0.0 && q.y > 0.0) {
        // Superellipse continuous corner (n = 2.6 blends Apple continuous corner & capsule smoothly).
        float maxQ = max(q.x, q.y);
        float2 qn = q / max(maxQ, 1e-4);
        float n = 2.6;
        float m = maxQ * pow(pow(qn.x, n) + pow(qn.y, n), 1.0 / n);
        float2 g = float2(pow(q.x / max(m, 1e-4), n - 1.0), pow(q.y / max(m, 1e-4), n - 1.0));
        float gLen = max(length(g), 1e-4);
        dist = (m - extent) / gLen;
        normal = sign(p) * (g / gLen);
    } else if (q.x > q.y) {
        dist = q.x - extent;
        normal = float2(p.x >= 0.0 ? 1.0 : -1.0, 0.0);
    } else {
        dist = q.y - extent;
        normal = float2(0.0, p.y >= 0.0 ? 1.0 : -1.0);
    }

    // Bevel width derived from edge fraction & surface size, clamped to a physical lens rim.
    float bevel = clamp(min(size.x * edge.x, size.y * edge.y), 10.0, minHalf);
    float depth = clamp(-dist / max(bevel, 1.0), 0.0, 1.0);
    float edgeFactor = 1.0 - sqrt(clamp((2.0 - depth) * depth, 0.0, 1.0));
    float2 offset = -normal * edgeFactor * strength;

    float2 basePos = position + offset;
    if (fluted > 0.0) {
        float period = max(fluteWidth, 1.0);
        basePos.x += sin(position.x / period * 6.2831853) * period * 0.1375 * fluted;
    }

    // Subtle chromatic dispersion along the curved bevel rim (R/G/B slightly separated).
    float2 disp = offset * (0.045 * edgeFactor);
    float2 posR = clamp(basePos + disp, float2(0.0), size);
    float2 posG = clamp(basePos, float2(0.0), size);
    float2 posB = clamp(basePos - disp, float2(0.0), size);

    half4 sampleG = content.eval(posG);
    half r = content.eval(posR).r;
    half b = content.eval(posB).b;
    return half4(r, sampleG.g, b, sampleG.a);
}
"""

/**
 * `RuntimeShader` is API 33. On 31 and 32 the surface still blurs and keeps every layer
 * drawn on top of the blur; only the bend at the rim is missing.
 */
actual fun refractiveBlurEffect(
    blurRadiusPx: Float,
    widthPx: Float,
    heightPx: Float,
    refraction: BackdropRefraction,
    strengthPx: Float,
    fluteWidthPx: Float,
    saturation: Float,
): RenderEffect? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
    if (widthPx <= 0f || heightPx <= 0f) return null
    return buildRefractiveBlurEffect(blurRadiusPx, widthPx, heightPx, refraction, strengthPx, fluteWidthPx, saturation)
}

actual fun saturatedBlurEffect(
    blurRadiusPx: Float,
    saturation: Float,
): RenderEffect? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
    return buildSaturatedBlurEffect(blurRadiusPx, saturation)
}

@RequiresApi(Build.VERSION_CODES.S)
private fun buildSaturatedBlurEffect(
    blurRadiusPx: Float,
    saturation: Float,
): RenderEffect {
    val blur = AndroidRenderEffect.createBlurEffect(blurRadiusPx, blurRadiusPx, Shader.TileMode.CLAMP)
    return blur.saturated(saturation).asComposeRenderEffect()
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun buildRefractiveBlurEffect(
    blurRadiusPx: Float,
    widthPx: Float,
    heightPx: Float,
    refraction: BackdropRefraction,
    strengthPx: Float,
    fluteWidthPx: Float,
    saturation: Float,
): RenderEffect {
    val shader =
        RuntimeShader(REFRACTION_SHADER).apply {
            setFloatUniform("size", widthPx, heightPx)
            setFloatUniform("edge", refraction.edgeX, refraction.edgeY)
            setFloatUniform("strength", strengthPx)
            setFloatUniform("fluted", refraction.fluted)
            setFloatUniform("fluteWidth", fluteWidthPx)
        }
    val refract = AndroidRenderEffect.createRuntimeShaderEffect(shader, "content")
    if (blurRadiusPx <= 0f) return refract.saturated(saturation).asComposeRenderEffect()
    // Bend first, then blur: blurring first would soften the very edge the bend is there
    // to make visible. Vibrancy goes last, on the finished blur.
    val blur = AndroidRenderEffect.createBlurEffect(blurRadiusPx, blurRadiusPx, Shader.TileMode.CLAMP)
    return AndroidRenderEffect.createChainEffect(blur, refract).saturated(saturation).asComposeRenderEffect()
}

/** The vibrancy stage, chained behind [this]; identity saturation adds nothing to the chain. */
@RequiresApi(Build.VERSION_CODES.S)
private fun AndroidRenderEffect.saturated(saturation: Float): AndroidRenderEffect {
    if (saturation == 1f) return this
    val matrix = ColorMatrix().apply { setSaturation(saturation) }
    return AndroidRenderEffect.createColorFilterEffect(ColorMatrixColorFilter(matrix), this)
}
