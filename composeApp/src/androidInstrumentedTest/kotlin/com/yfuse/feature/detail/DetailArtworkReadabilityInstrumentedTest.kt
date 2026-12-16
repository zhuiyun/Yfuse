package com.yfuse.feature.detail

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.PixelCopy
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.yfuse.core.data.dto.BaseItemDto
import com.yfuse.core.data.dto.toMediaDetail
import com.yfuse.core.designsystem.AccessibilityOptions
import com.yfuse.core.designsystem.LocalRouteVisible
import com.yfuse.core.designsystem.YfuseTheme
import com.yfuse.core.designsystem.artworkRegionInk
import com.yfuse.launchMainActivityForInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

@RunWith(AndroidJUnit4::class)
class DetailArtworkReadabilityInstrumentedTest {
    @Test(timeout = 60_000)
    fun actual_detail_caption_selects_dark_and_light_ink_without_painting_over_the_poster() {
        for (bright in listOf(true, false)) checkActualCaption(bright)
    }

    @Test
    fun region_sampler_ignores_bright_title_letters_outside_the_overview() {
        val bitmap = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(android.graphics.Color.BLACK)
            Canvas(bitmap).drawRect(0f, 128f, 256f, 256f, Paint().apply { color = android.graphics.Color.WHITE })
            assertEquals(android.graphics.Color.WHITE, bitmap.artworkRegionInk(1f, Rect(0f, 0f, 1f, 0.4f)))
            assertEquals(android.graphics.Color.BLACK, bitmap.artworkRegionInk(1f, Rect(0f, 0.6f, 1f, 1f)))
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun landscape_fallback_samples_the_fitted_picture_and_page_letterbox_separately() {
        val bitmap = Bitmap.createBitmap(256, 144, Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(android.graphics.Color.WHITE)
            assertEquals(android.graphics.Color.BLACK, bitmap.artworkRegionInk(0.7f, Rect(0.2f, 0.4f, 0.8f, 0.6f)))
            assertEquals(android.graphics.Color.WHITE, bitmap.artworkRegionInk(0.7f, Rect(0.2f, 0.85f, 0.8f, 1f)))
        } finally {
            bitmap.recycle()
        }
    }

    @Test(timeout = 60_000)
    fun actual_detail_without_overview_still_chooses_readable_title_ink() {
        checkActualCaption(bright = true, hasOverview = false)
    }

    private fun checkActualCaption(
        bright: Boolean,
        hasOverview: Boolean = true,
    ) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val background =
            if (bright) {
                android.graphics.Color.rgb(
                    218,
                    238,
                    240,
                )
            } else {
                android.graphics.Color.rgb(23, 35, 40)
            }
        val fixture =
            Bitmap.createBitmap(480, 600, Bitmap.Config.ARGB_8888).apply {
                eraseColor(background)
                Canvas(this).drawText(
                    "12 12 12",
                    60f,
                    130f,
                    Paint().apply {
                        color = android.graphics.Color.RED
                        textSize = 80f
                    },
                )
            }
        val file = File.createTempFile("detail-ink-", ".png", context.cacheDir)
        file.outputStream().use { fixture.compress(Bitmap.CompressFormat.PNG, 100, it) }
        fixture.recycle()
        val bounds = AtomicReference(Rect.Zero)
        val captionBounds = AtomicReference(Rect.Zero)
        val resolved = AtomicReference(false)
        val detail =
            BaseItemDto(
                Id = "ink-$bright",
                Name = "12 小时行动",
                Type = "Movie",
                Overview = if (hasOverview) "一宗劫案，经历十二个月密谋，十二小时行动。盗贼若在十二天内逃过法网，就会从此逍遥法外。故事横跨三条惊心动魄的时间线。" else null,
            ).toMediaDetail()
        try {
            launchMainActivityForInput().use { scenario ->
                scenario.onActivity { activity ->
                    activity.setContent {
                        YfuseTheme(dark = true, accessibility = AccessibilityOptions(reduceMotion = true)) {
                            CompositionLocalProvider(LocalRouteVisible provides true) {
                                val density = LocalDensity.current
                                val surfaceColor = remember(background) { mutableStateOf(Color(background)) }
                                val scroll = remember { mutableStateOf(0f) }
                                var captionHeight by remember { mutableStateOf(if (hasOverview) 160.dp else 40.dp) }
                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(top = 32.dp)
                                        .height(500.dp)
                                        .onGloballyPositioned { bounds.set(it.boundsInWindow()) },
                                ) {
                                    Hero(
                                        urls = listOf(file.toURI().toString()),
                                        title = detail.title,
                                        height = 500.dp,
                                        surfaceColor = surfaceColor,
                                        animationKey = detail.id,
                                        sharedKey = null,
                                        scroll = scroll,
                                        onResolvedUrl = { resolved.set(true) },
                                    )
                                    Box(
                                        Modifier.align(Alignment.BottomCenter).padding(bottom = PlayButtonHeroOverlap),
                                    ) {
                                        TitleBlock(
                                            detail,
                                            detail.title,
                                            null,
                                            source = null,
                                            onReadOverview = {},
                                            artworkUrl = file.toURI().toString(),
                                            artworkAspectRatio = 0.8f,
                                            heroHeight = 500.dp,
                                            captionTop =
                                                ((500.dp - PlayButtonHeroOverlap - captionHeight).value / 500f)
                                                    .coerceIn(
                                                        0f,
                                                        1f,
                                                    ),
                                            modifier =
                                                Modifier
                                                    .padding(horizontal = 24.dp)
                                                    .onGloballyPositioned {
                                                        captionBounds.set(it.boundsInWindow())
                                                        captionHeight = with(density) { it.size.height.toDp() }
                                                    },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                val deadline = SystemClock.elapsedRealtime() + 12_000
                var matched = false
                while (SystemClock.elapsedRealtime() < deadline && !matched) {
                    if (!resolved.get() || captionBounds.get().height <= 0f) {
                        SystemClock.sleep(40)
                        continue
                    }
                    val root = bounds.get()
                    val pixels = Bitmap.createBitmap(root.width.toInt(), root.height.toInt(), Bitmap.Config.ARGB_8888)
                    val done = CountDownLatch(1)
                    var result = -1
                    scenario.onActivity { activity ->
                        PixelCopy.request(
                            activity.window,
                            android.graphics.Rect(
                                root.left.toInt(),
                                root.top.toInt(),
                                root.right.toInt(),
                                root.bottom.toInt(),
                            ),
                            pixels,
                            {
                                result = it
                                done.countDown()
                            },
                            Handler(Looper.getMainLooper()),
                        )
                    }
                    assertTrue(done.await(5, TimeUnit.SECONDS))
                    assertEquals(PixelCopy.SUCCESS, result)
                    val caption = captionBounds.get()
                    val top = ((caption.top + caption.height * 0.5f) - root.top).toInt().coerceAtLeast(0)
                    val bottom = (caption.bottom - root.top).toInt().coerceAtMost(pixels.height)
                    var inkPixels = 0
                    for (y in top until bottom) {
                        for (x in pixels.width / 8 until pixels.width * 7 / 8) {
                            val c = pixels.getPixel(x, y)
                            val sum =
                                android.graphics.Color.red(c) + android.graphics.Color.green(c) +
                                    android.graphics.Color.blue(c)
                            if (if (bright) sum < 180 else sum > 650) inkPixels++
                        }
                    }
                    matched = inkPixels > 200
                    val evidence = File(context.getExternalFilesDir(null), "detail-artwork-evidence").apply { mkdirs() }
                    File(
                        evidence,
                        "caption-${if (bright) "bright" else "dark"}-${if (hasOverview) "overview" else "title"}.png",
                    ).outputStream().use {
                        pixels.compress(Bitmap.CompressFormat.PNG, 100, it)
                    }
                    // Side of the caption retains its original art; a contrast mask would change it.
                    val side = pixels.getPixel(4, pixels.height / 2)
                    matched = matched && side == background
                    pixels.recycle()
                    if (!matched) SystemClock.sleep(50)
                }
                assertTrue("Actual overview failed to choose ${if (bright) "dark" else "light"} ink", matched)
            }
        } finally {
            file.delete()
        }
    }
}
