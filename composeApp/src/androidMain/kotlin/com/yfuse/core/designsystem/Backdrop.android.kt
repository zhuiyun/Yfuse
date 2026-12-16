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

internal actual val supportsGlassRefraction: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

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
uniform float dispersion;
uniform float time;
uniform float backdropLimit;
uniform float grain;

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

    // Bevel width derived from edge fraction & surface size. The ceiling stops short of the
    // half-extent so a short control keeps an undistorted centre — the lens rim may not eat
    // the whole surface, or a 20dp-tall capsule has no legible middle left.
    float bevel = clamp(min(size.x * edge.x, size.y * edge.y), 10.0, minHalf * 0.6);
    float depth = clamp(-dist / max(bevel, 1.0), 0.0, 1.0);
    float edgeFactor = 1.0 - sqrt(clamp((2.0 - depth) * depth, 0.0, 1.0));
    float2 offset = -normal * edgeFactor * strength;

    float2 basePos = position + offset;
    if (fluted > 0.0) {
        float period = max(fluteWidth, 1.0);
        basePos.x += sin(position.x / period * 6.2831853) * period * 0.1375 * fluted;
    }

    // The phase follows actual redraws and stays at zero under reduced motion.
    float drift = sin(time * 0.35 + (p.x + p.y) * 0.012);
    float2 disp = offset * (dispersion * edgeFactor * (1.0 + 0.18 * drift));

    float2 posR = clamp(basePos + disp, float2(0.0), size);
    float2 posG = clamp(basePos, float2(0.0), size);
    float2 posB = clamp(basePos - disp, float2(0.0), size);

    half4 sampleG = content.eval(posG);
    half r = content.eval(posR).r;
    half b = content.eval(posB).b;
    half4 pixel = half4(r, sampleG.g, b, sampleG.a);
    if (backdropLimit < 1.0) {
        // Keep the hue of bright artwork and leave the shadows intact. Fill transparent
        // parts of the captured layer with black so the unfiltered page cannot leak through.
        float peak = max(max(pixel.r, pixel.g), pixel.b);
        float knee = backdropLimit * 0.72;
        float room = backdropLimit - knee;
        float excess = max(peak - knee, 0.0);
        float compressed = knee + room * excess / (room + excess);
        pixel.rgb *= half(min(1.0, compressed / max(peak, 0.001)));
        pixel.a = 1.0;
    }
    if (grain > 0.0) {
        float noise = fract(52.9829189 * fract(dot(position, float2(0.06711056, 0.00583715))));
        pixel.rgb = clamp(pixel.rgb + half3((noise - 0.5) * grain), half3(0.0), half3(pixel.a));
    }
    return pixel;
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
    dispersion: Float,
    timeSeconds: Float,
): RenderEffect? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
    if (widthPx <= 0f || heightPx <= 0f) return null
    return buildRefractiveBlurEffect(
        blurRadiusPx,
        widthPx,
        heightPx,
        refraction,
        strengthPx,
        fluteWidthPx,
        saturation,
        dispersion,
        timeSeconds,
    )
}

actual fun saturatedBlurEffect(
    blurRadiusPx: Float,
    saturation: Float,
): RenderEffect? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
    return buildSaturatedBlurEffect(blurRadiusPx, saturation)
}

/** Fade a hardware-blurred layer into the sharp source already drawn underneath it. */
private const val PROGRESSIVE_BLUR_MASK = """
uniform shader content;
uniform float height;
uniform float fromTop;
uniform float alphaEdge;
uniform float alphaInner;

half4 main(float2 position) {
    float t = clamp(position.y / max(height, 1.0), 0.0, 1.0);
    float ramp = mix(t, 1.0 - t, fromTop);
    float opacity = smoothstep(0.0, 1.0, ramp) * mix(alphaInner, alphaEdge, ramp);
    return content.eval(position) * half(opacity);
}
"""

actual val supportsProgressiveBlur: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

actual fun progressiveBlurEffect(
    blurRadiusPx: Float,
    widthPx: Float,
    heightPx: Float,
    fromTop: Boolean,
    alphaEdge: Float,
    alphaInner: Float,
    saturation: Float,
): RenderEffect? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
    if (widthPx <= 0f || heightPx <= 0f) return null
    val shader =
        RuntimeShader(PROGRESSIVE_BLUR_MASK).apply {
            setFloatUniform("height", heightPx)
            setFloatUniform("fromTop", if (fromTop) 1f else 0f)
            setFloatUniform("alphaEdge", alphaEdge)
            setFloatUniform("alphaInner", alphaInner)
        }
    val mask = AndroidRenderEffect.createRuntimeShaderEffect(shader, "content")
    if (blurRadiusPx <= 0f) return mask.saturated(saturation).asComposeRenderEffect()
    val blur = AndroidRenderEffect.createBlurEffect(blurRadiusPx, blurRadiusPx, Shader.TileMode.CLAMP)
    return AndroidRenderEffect.createChainEffect(mask, blur.saturated(saturation)).asComposeRenderEffect()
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
    dispersion: Float,
    timeSeconds: Float,
): RenderEffect {
    val shader =
        RuntimeShader(REFRACTION_SHADER).apply {
            setFloatUniform("size", widthPx, heightPx)
            setFloatUniform("edge", refraction.edgeX, refraction.edgeY)
            setFloatUniform("strength", strengthPx)
            setFloatUniform("fluted", refraction.fluted)
            setFloatUniform("fluteWidth", fluteWidthPx)
            setFloatUniform("dispersion", dispersion)
            setFloatUniform("time", timeSeconds)
            setFloatUniform("backdropLimit", refraction.backdropLimit)
            setFloatUniform("grain", refraction.grain)
        }
    val refract = AndroidRenderEffect.createRuntimeShaderEffect(shader, "content")
    if (blurRadiusPx <= 0f) return refract.saturated(saturation).asComposeRenderEffect()
    val blur = AndroidRenderEffect.createBlurEffect(blurRadiusPx, blurRadiusPx, Shader.TileMode.CLAMP)
    if (refraction.backdropLimit < 1f || refraction.grain > 0f) {
        // Limit highlights after saturation. Dither the sampled page only, never the foreground text.
        return AndroidRenderEffect.createChainEffect(refract, blur.saturated(saturation)).asComposeRenderEffect()
    }
    return AndroidRenderEffect.createChainEffect(blur, refract).saturated(saturation).asComposeRenderEffect()
}

/** The vibrancy stage, chained behind [this]; identity saturation adds nothing to the chain. */
@RequiresApi(Build.VERSION_CODES.S)
private fun AndroidRenderEffect.saturated(saturation: Float): AndroidRenderEffect {
    if (saturation == 1f) return this
    val matrix = ColorMatrix().apply { setSaturation(saturation) }
    return AndroidRenderEffect.createColorFilterEffect(ColorMatrixColorFilter(matrix), this)
}
