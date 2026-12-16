package com.yfuse.core.designsystem

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.palette.graphics.Palette
import coil3.BitmapImage
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.size.Precision
import coil3.size.Scale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.math.pow
import kotlin.math.roundToInt
import android.graphics.Color as AndroidColor

private val artworkColors = ArtworkColorCache(CoroutineScope(SupervisorJob() + Dispatchers.Default))

@Composable
actual fun rememberDominantColor(
    url: String?,
    fallback: Color,
): Color {
    // Android Lint resolves this commonMain return type as Unit; retain the typed cached value.
    @SuppressLint("RememberReturnType")
    val key: ArtworkColorKey? =
        remember<ArtworkColorKey?>(url) {
            url?.takeIf(String::isNotBlank)?.let { ArtworkColorKey(it, ArtworkColorSample.Dominant) }
        }
    return rememberExtractedArtworkColor(key)?.let { Color(it) } ?: fallback
}

@Composable
actual fun rememberArtworkPageColor(
    url: String?,
    targetAspectRatio: Float,
    fadeFraction: Float,
): Color? {
    // Android Lint resolves this commonMain return type as Unit; retain the typed cached value.
    @SuppressLint("RememberReturnType")
    val key: ArtworkColorKey? =
        remember<ArtworkColorKey?>(url, targetAspectRatio, fadeFraction) {
            url?.takeIf(String::isNotBlank)?.let { artworkPageColorKey(it, targetAspectRatio, fadeFraction) }
        }
    return rememberExtractedArtworkColor(key)?.let { Color(it) }
}

@Composable
actual fun rememberArtworkRegionInk(
    url: String?,
    targetAspectRatio: Float,
    region: Rect,
    backing: Color,
): Color? {
    // Quantize layout measurements; a subpixel change must not decode or resample the image.
    fun bucket(value: Float): Float = (value.coerceIn(0f, 1f) * 64f).roundToInt() / 64f
    val area = Rect(bucket(region.left), bucket(region.top), bucket(region.right), bucket(region.bottom))

    @SuppressLint("RememberReturnType")
    val key: ArtworkColorKey? =
        remember<ArtworkColorKey?>(url, targetAspectRatio, area, backing) {
            url?.takeIf(String::isNotBlank)?.takeIf { area.width > 0f && area.height > 0f }?.let {
                ArtworkColorKey(
                    it,
                    ArtworkColorSample.RegionInk,
                    targetAspectRatio,
                    region = area,
                    backingArgb = backing.toArgb(),
                )
            }
        }
    val extracted = rememberExtractedArtworkColor(key)
    var retained by remember(url) { mutableStateOf<Int?>(null) }
    LaunchedEffect(extracted) { if (extracted != null) retained = extracted }
    return (extracted ?: retained)?.let { Color(it) }
}

@Composable
private fun rememberExtractedArtworkColor(key: ArtworkColorKey?): Int? {
    val context = LocalContext.current.applicationContext
    val visible = LocalRouteVisible.current
    // Retained routes keep their result. A new image starts empty, even under a shared saveable slot.
    var colorArgb by remember(key) { mutableStateOf(key?.let(artworkColors::peek)) }
    LaunchedEffect(key, visible) {
        if (key == null || !visible || colorArgb != null) return@LaunchedEffect
        colorArgb = artworkColors.get(key) { extractArtworkColor(context, key) }
    }
    return colorArgb
}

/** FIT retains the full source aspect ratio so centre-crop and bottom-fade sampling are unchanged. */
internal fun artworkColorImageRequest(
    context: Context,
    url: String,
): ImageRequest =
    ImageRequest
        .Builder(context)
        .data(url)
        .size(256, 256)
        .scale(Scale.FIT)
        .precision(Precision.EXACT)
        // Only this bounded sampling bitmap needs CPU pixels; display requests stay hardware-capable.
        .allowHardware(false)
        .build()

private suspend fun extractArtworkColor(
    context: Context,
    key: ArtworkColorKey,
): Int? =
    try {
        val result = SingletonImageLoader.get(context).execute(artworkColorImageRequest(context, key.url))
        val bitmap = ((result as? SuccessResult)?.image as? BitmapImage)?.bitmap
        val extractionContext = currentCoroutineContext()
        extractionContext.ensureActive()
        val value =
            bitmap?.let {
                when (key.sample) {
                    ArtworkColorSample.Dominant -> it.dominantArtworkColor()
                    ArtworkColorSample.RegionInk -> it.artworkRegionInk(key.aspectRatio, key.region, key.backingArgb)
                    ArtworkColorSample.PageFade ->
                        it.weightedArtworkPageColor(key.aspectRatio, key.fadeFraction) {
                            extractionContext.ensureActive()
                        }
                }
            }
        extractionContext.ensureActive()
        value
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

internal fun Bitmap.dominantArtworkColor(): Int? {
    val palette =
        Palette
            .from(this)
            // Preserve Palette's filters: subtitles, black bars and skin must not become the accent.
            .maximumColorCount(24)
            .generate()
    val largestPopulation = palette.swatches.maxOfOrNull { it.population }?.coerceAtLeast(1) ?: 1
    return palette.swatches
        .asSequence()
        .filter { swatch -> swatch.hsl[1] >= 0.20f && swatch.hsl[2] in 0.16f..0.82f }
        .maxByOrNull { swatch ->
            val hsl = swatch.hsl
            val population = swatch.population.toFloat() / largestPopulation
            val usefulLightness = 1f - kotlin.math.abs(hsl[2] - 0.52f)
            hsl[1] * 0.20f + population * 0.65f + usefulLightness * 0.15f
        }?.rgb ?: palette.vibrantSwatch?.rgb ?: palette.dominantSwatch?.rgb ?: palette.mutedSwatch?.rgb
}

private data class BitmapCrop(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
)

/** Reproduces the centred source rectangle used by `ContentScale.Crop`. */
private fun Bitmap.centerCrop(targetAspectRatio: Float): BitmapCrop {
    val sourceAspectRatio = width.toFloat() / height.toFloat()
    val safeTargetAspectRatio =
        targetAspectRatio
            .takeIf { it.isFinite() && it > 0f }
            ?: sourceAspectRatio
    return if (sourceAspectRatio > safeTargetAspectRatio) {
        val visibleWidth = height * safeTargetAspectRatio
        val left = (width - visibleWidth) / 2f
        BitmapCrop(left, 0f, left + visibleWidth, height.toFloat())
    } else {
        val visibleHeight = width / safeTargetAspectRatio
        val top = (height - visibleHeight) / 2f
        BitmapCrop(0f, top, width.toFloat(), top + visibleHeight)
    }
}

/**
 * Fits one opaque page colour to the exact visible hero fade in linear sRGB.
 *
 * Sampling a small grid keeps this cheap even for a 4K backdrop. Baked-in black letterbox rows
 * are ignored only when almost the entire row is neutral black; varied dark artwork remains
 * valid source material. If the whole region really is black, a second pass retains it.
 */
internal fun Bitmap.weightedArtworkPageColor(
    targetAspectRatio: Float,
    fadeFraction: Float,
    checkActive: () -> Unit = {},
): Int? {
    if (width <= 0 || height <= 0) return null
    val crop = centerCrop(targetAspectRatio)
    val visibleHeight = crop.bottom - crop.top
    val safeFadeFraction = fadeFraction.takeIf(Float::isFinite)?.coerceIn(0.02f, 1f) ?: 0.25f
    val fadeTop = crop.bottom - visibleHeight * safeFadeFraction

    return sampleArtworkFade(crop, fadeTop, skipLetterboxRows = true, checkActive)
        ?: sampleArtworkFade(crop, fadeTop, skipLetterboxRows = false, checkActive)
}

private fun Bitmap.sampleArtworkFade(
    crop: BitmapCrop,
    fadeTop: Float,
    skipLetterboxRows: Boolean,
    checkActive: () -> Unit,
): Int? {
    val sampleColumns = minOf(72, (crop.right - crop.left).roundToInt().coerceAtLeast(1))
    val sampleRows = minOf(48, (crop.bottom - fadeTop).roundToInt().coerceAtLeast(1))
    var redLinear = 0.0
    var greenLinear = 0.0
    var blueLinear = 0.0
    var totalWeight = 0.0
    val pixels = IntArray(sampleColumns)

    repeat(sampleRows) { row ->
        checkActive()
        val fadeProgress = (row + 0.5f) / sampleRows
        val y =
            (fadeTop + (crop.bottom - fadeTop) * fadeProgress)
                .toInt()
                .coerceIn(0, height - 1)
        var opaquePixels = 0
        var neutralBlackPixels = 0

        repeat(sampleColumns) { column ->
            val horizontalProgress = (column + 0.5f) / sampleColumns
            val x =
                (crop.left + (crop.right - crop.left) * horizontalProgress)
                    .toInt()
                    .coerceIn(0, width - 1)
            val pixel = getPixel(x, y)
            pixels[column] = pixel
            if (AndroidColor.alpha(pixel) >= 128) {
                opaquePixels++
                val red = AndroidColor.red(pixel)
                val green = AndroidColor.green(pixel)
                val blue = AndroidColor.blue(pixel)
                if (maxOf(red, green, blue) <= 10 && maxOf(red, green, blue) - minOf(red, green, blue) <= 3) {
                    neutralBlackPixels++
                }
            }
        }

        val looksLikeLetterbox =
            skipLetterboxRows &&
                opaquePixels > 0 &&
                neutralBlackPixels.toFloat() / opaquePixels >= 0.88f
        if (!looksLikeLetterbox) {
            val rowWeight = artworkPageSampleWeight(fadeProgress).toDouble()
            pixels.forEach { pixel ->
                val alpha = AndroidColor.alpha(pixel) / 255.0
                if (alpha >= 0.5) {
                    val weight = rowWeight * alpha
                    redLinear += AndroidColor.red(pixel).srgbToLinear() * weight
                    greenLinear += AndroidColor.green(pixel).srgbToLinear() * weight
                    blueLinear += AndroidColor.blue(pixel).srgbToLinear() * weight
                    totalWeight += weight
                }
            }
        }
    }

    if (totalWeight <= 0.0) return null
    return AndroidColor.rgb(
        (redLinear / totalWeight).linearToSrgb(),
        (greenLinear / totalWeight).linearToSrgb(),
        (blueLinear / totalWeight).linearToSrgb(),
    )
}

private fun Int.srgbToLinear(): Double {
    val encoded = this / 255.0
    return if (encoded <= 0.04045) encoded / 12.92 else ((encoded + 0.055) / 1.055).pow(2.4)
}

private fun Double.linearToSrgb(): Int {
    val linear = coerceIn(0.0, 1.0)
    val encoded = if (linear <= 0.0031308) linear * 12.92 else 1.055 * linear.pow(1.0 / 2.4) - 0.055
    return (encoded * 255.0).roundToInt().coerceIn(0, 255)
}

/** Score real text backing pixels, not the saturated title/logo elsewhere in the poster. */
internal fun Bitmap.artworkRegionInk(
    targetAspectRatio: Float,
    region: Rect,
    backingArgb: Int = AndroidColor.BLACK,
): Int {
    val crop = centerCrop(targetAspectRatio)
    val sourceAspect = width.toFloat() / height
    val fitted = fitsNarrowArtwork(sourceAspect, targetAspectRatio)
    val fittedWidth = if (sourceAspect < targetAspectRatio) sourceAspect / targetAspectRatio else 1f
    val fittedHeight = if (sourceAspect > targetAspectRatio) targetAspectRatio / sourceAspect else 1f
    var blackScore = 0.0
    var whiteScore = 0.0
    repeat(24) { row ->
        repeat(48) { column ->
            val u = region.left + region.width * (column + 0.5f) / 48f
            val v = region.top + region.height * (row + 0.5f) / 24f
            val x = (crop.left + (crop.right - crop.left) * u).toInt().coerceIn(0, width - 1)
            val y = (crop.top + (crop.bottom - crop.top) * v).toInt().coerceIn(0, height - 1)
            val pixel =
                if (fitted) {
                    val fitX = (u - (1f - fittedWidth) / 2f) / fittedWidth
                    val fitY = (v - (1f - fittedHeight) / 2f) / fittedHeight
                    if (fitX in 0f..1f && fitY in 0f..1f) {
                        getPixel(
                            (fitX * width).toInt().coerceIn(0, width - 1),
                            (fitY * height).toInt().coerceIn(
                                0,
                                height - 1,
                            ),
                        )
                    } else if (sourceAspect >= 1f) {
                        // Landscape fallback is fitted over the page; its letterbox contains no poster pixels.
                        backingArgb
                    } else {
                        // Portrait side fill is a softened rendition of the same artwork.
                        getPixel(x, y)
                    }
                } else {
                    getPixel(x, y)
                }
            val light = Color(pixel).luminance()
            // Log contrast prevents a few white/black pixels overwhelming the surrounding text field.
            blackScore += kotlin.math.ln(((light + 0.05f) / 0.05f).toDouble())
            whiteScore += kotlin.math.ln((1.05f / (light + 0.05f)).toDouble())
        }
    }
    return if (blackScore >= whiteScore) AndroidColor.BLACK else AndroidColor.WHITE
}
