package com.yfuse.core.designsystem

import androidx.compose.foundation.Image
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asSkiaPath
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.skiaCanvas
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import java.awt.Toolkit
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.skia.FilterBlurMode
import org.jetbrains.skia.Image
import org.jetbrains.skia.MaskFilter
import org.jetbrains.skia.Paint

actual val NumericFontFamily: FontFamily by lazy {
    val bytes = checkNotNull(MotionBudget::class.java.getResourceAsStream("/manrope_variable.ttf")).use { it.readBytes() }
    FontFamily(listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold).map {
        Font("Manrope-" + it.weight, bytes, it)
    })
}

@Composable
internal actual fun rememberIncreasedContrast(): Boolean =
    remember { Toolkit.getDefaultToolkit().getDesktopProperty("apple.awt.accessibility.increaseContrast") == true }

@Composable
internal actual fun rememberMotionBudget(): MotionBudget = remember {
    MotionBudget(lowRam = Runtime.getRuntime().maxMemory() < 512L * 1024 * 1024)
}

// A keyboard and mouse do not provide Android vibration. Keep the design system's silent policy.
@Composable
actual fun rememberHaptics(): Haptics = NoHaptics

internal object DesktopMotion {
    val samples = AtomicInteger()
    val running = AtomicInteger()
}

@Composable
actual fun TrackMotion(action: MotionAction, active: Boolean) {
    if (active) DisposableEffect(action) {
        DesktopMotion.samples.incrementAndGet()
        DesktopMotion.running.incrementAndGet()
        onDispose { DesktopMotion.running.decrementAndGet() }
    }
}

// Compose Desktop composites the blur and saturation in two passes in Backdrop.kt.
// Its Skia implementation has no Android AGSL refraction or variable-radius blur.
actual val supportsBackdropBlur = true
actual val supportsProgressiveBlur = false
internal actual val supportsGlassRefraction = false

actual fun saturatedBlurEffect(blurRadiusPx: Float, saturation: Float): RenderEffect? = null

actual fun refractiveBlurEffect(
    blurRadiusPx: Float, widthPx: Float, heightPx: Float, refraction: BackdropRefraction,
    strengthPx: Float, fluteWidthPx: Float, saturation: Float, dispersion: Float, timeSeconds: Float,
): RenderEffect? = null

actual fun progressiveBlurEffect(
    blurRadiusPx: Float, widthPx: Float, heightPx: Float, fromTop: Boolean,
    alphaEdge: Float, alphaInner: Float, saturation: Float,
): RenderEffect? = null

actual fun Modifier.cssShadow(
    offsetX: Dp, offsetY: Dp, blur: Dp, spread: Dp, color: Color, shape: Shape,
): Modifier = dropShadow(shape, Shadow(blur, color, spread, DpOffset(offsetX, offsetY)))

internal actual fun DrawScope.drawPathShadow(path: Path, shadow: CssShadow) {
    val blur = shadow.blur.toPx() * 0.5f
    drawIntoCanvas { canvas ->
        canvas.save()
        try {
            canvas.translate(shadow.offsetX.toPx(), shadow.offsetY.toPx())
            Paint().use { paint ->
                paint.color = shadow.color.toArgb()
                if (blur > 0) MaskFilter.makeBlur(FilterBlurMode.NORMAL, blur).use { paint.maskFilter = it }
                canvas.skiaCanvas.drawPath(path.asSkiaPath(), paint)
            }
        } finally {
            canvas.restore()
        }
    }
}

// Desktop dialogs are modal until dismissed. There are no mobile system bars to recolor.
@Composable
internal actual fun DialogTouchPassThrough(enabled: Boolean) = Unit

@Composable
internal actual fun rememberDialogSystemBarStyle(fallbackDarkIcons: Boolean) =
    DialogSystemBarStyle(fallbackDarkIcons, fallbackDarkIcons)

@Composable
internal actual fun DialogSystemBars(style: DialogSystemBarStyle) = Unit

@Composable
internal actual fun DesktopWallpaper(
    model: String, contentDescription: String?, contentScale: ContentScale, modifier: Modifier,
) {
    val image by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, model) {
        value = withContext(Dispatchers.IO) {
            val file = File(model)
            if (!file.isAbsolute || !file.isFile || file.length() !in 1..16_777_216) return@withContext null
            runCatching { Image.makeFromEncoded(file.readBytes()).toComposeImageBitmap() }.getOrNull()
        }
    }
    image?.let { Image(it, contentDescription, modifier, contentScale = contentScale) }
}
