package com.yfuse.app

import android.graphics.Bitmap
import android.os.Bundle
import android.os.Debug
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import android.view.FrameMetrics
import android.view.InputDevice
import android.view.MotionEvent
import android.view.Window
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import com.yfuse.MainActivity
import com.yfuse.core.designsystem.AccessibilityOptions
import com.yfuse.core.designsystem.CaptionedPoster
import com.yfuse.core.designsystem.LocalRouteVisible
import com.yfuse.core.designsystem.Poster
import com.yfuse.core.designsystem.ThemeText
import com.yfuse.core.designsystem.YfuseTheme
import com.yfuse.core.model.Episode
import com.yfuse.core.offline.DownloadStatus
import com.yfuse.core.offline.OfflineDownloadPolicy
import com.yfuse.core.offline.OfflineDownloadRequest
import com.yfuse.core.offline.OfflineIndexStatus
import com.yfuse.core.offline.OfflineMedia
import com.yfuse.core.offline.OfflineMediaManager
import com.yfuse.core.offline.OfflineRemovalReceipt
import com.yfuse.feature.detail.EpisodeSection
import com.yfuse.feature.home.HomeShelfHeader
import com.yfuse.feature.library.GridTile
import com.yfuse.feature.profile.DownloadsScreen
import com.yfuse.feature.search.SearchField
import com.yfuse.launchMainActivityForInput
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.ceil

/**
 * On-device rendering probe, API 28+. Replaces MainActivity's content with repeatable fixtures.
 * Uses production tiles, search field, posters, episode rails and downloads UI. Search result rows
 * and the arrangement of shelves/rails are synthetic. Revisits remount content without navigating
 * the app's actual back stack. No remote server, network throughput or persistent downloads tested.
 * FrameMetrics reports window rendering time. Missing reports are separate from slow frames.
 * PSS samples cover the whole process including image caches and the test harness, without forced GC.
 */
@RunWith(AndroidJUnit4::class)
class LongListRenderingInstrumentedTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    @Test(timeout = 180_000L)
    fun scrollAndRevisitLargeMediaLists() {
        val context = instrumentation.targetContext
        val artwork = mutableListOf<File>()
        try {
            val bitmap = Bitmap.createBitmap(240, 360, Bitmap.Config.ARGB_8888)
            try {
                repeat(48) { index ->
                    bitmap.eraseColor(android.graphics.Color.rgb(32 + 4 * index, 164 - index, 88 + index))
                    val file = File.createTempFile("list-probe-", ".png", context.cacheDir)
                    artwork += file
                    file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                }
            } finally {
                bitmap.recycle()
            }
            val urls = artwork.map { it.toURI().toString() }
            val decoded =
                runBlocking {
                    SingletonImageLoader.get(context).execute(ImageRequest.Builder(context).data(urls.first()).build())
                }
            assertTrue("Local artwork must decode", decoded is SuccessResult)
            val pages = listOf("library", "search", "detail", "downloads", "home", "library").map(::Page)
            val selected = mutableStateOf<Page?>(null)
            val frames = ArrayList<Sample>()
            val listener =
                Window.OnFrameMetricsAvailableListener { _, metrics, missing ->
                    val start = metrics.getMetric(FrameMetrics.INTENDED_VSYNC_TIMESTAMP)
                    val duration = metrics.getMetric(FrameMetrics.TOTAL_DURATION)
                    if (start > 0 && duration > 0) frames.add(Sample(start, duration, missing))
                }
            val worker = HandlerThread("list-frame-probe").apply { start() }
            try {
                launchMainActivityForInput().use { scenario ->
                    scenario.onActivity { activity ->
                        activity.setContent {
                            YfuseTheme(dark = false, accessibility = AccessibilityOptions()) {
                                CompositionLocalProvider(
                                    LocalRouteVisible provides true,
                                    LocalRemovals provides remember { PendingRemovals() },
                                ) {
                                    selected.value?.let { page -> key(page) { Content(page, urls) } }
                                }
                            }
                        }
                        activity.window.addOnFrameMetricsAvailableListener(listener, Handler(worker.looper))
                    }
                    try {
                        instrumentation.waitForIdleSync()
                        report("baseline pssKiB=${Debug.getPss().toLong()} sdk=${android.os.Build.VERSION.SDK_INT}")
                        for (page in pages) {
                            page.before = Debug.getPss().toLong()
                            scenario.onActivity {
                                page.start = System.nanoTime()
                                selected.value = page
                            }
                            assertTrue("${page.name} did not lay out", page.ready.await(15, TimeUnit.SECONDS))
                            SystemClock.sleep(300)
                            repeat(4) { swipe(scenario, forward = true) }
                            repeat(2) { swipe(scenario, forward = false) }
                            SystemClock.sleep(350)
                            scenario.onActivity {
                                page.end = System.nanoTime()
                                assertTrue("${page.name} did not scroll forward", page.forward > 0f)
                                assertTrue("${page.name} did not scroll back", page.reverse > 0f)
                            }
                            page.after = Debug.getPss().toLong()
                        }
                        scenario.onActivity { selected.value = null }
                        instrumentation.waitForIdleSync()
                        SystemClock.sleep(500)
                        report("after_dispose pssKiB=${Debug.getPss().toLong()}")
                    } finally {
                        scenario.onActivity { it.window.removeOnFrameMetricsAvailableListener(listener) }
                    }
                }
            } finally {
                worker.quitSafely()
                worker.join(5_000L)
                check(!worker.isAlive) { "FrameMetrics callback thread failed to stop" }
            }
            pages.forEachIndexed { index, page ->
                val samples = frames.filter { it.start >= page.start && it.start < page.end }
                assertTrue("No valid FrameMetrics for ${page.name}", samples.isNotEmpty())
                val durations = samples.map { it.duration }.sorted()

                fun percentile(fraction: Double) = durations[ceil(durations.size * fraction).toInt() - 1]
                report(
                    "page=${page.name} visit=$index frames=${durations.size} missingReports=${samples.sumOf {
                        it.missing
                    }} " +
                        "p50Ns=${percentile(0.50)} p95Ns=${percentile(0.95)} maxNs=${durations.last()} " +
                        "above16_67ms=${durations.count {
                            it > 16_666_667L
                        }} above33_33ms=${durations.count { it > 33_333_333L }} " +
                        "forwardPx=${page.forward.toInt()} reversePx=${page.reverse.toInt()} " +
                        "beforeKiB=${page.before} afterKiB=${page.after} deltaKiB=${page.after - page.before}",
                )
            }
        } finally {
            artwork.forEach { it.delete() }
        }
    }

    private fun report(line: String) {
        Log.i("YfuseListProbe", line)
        instrumentation.sendStatus(2, Bundle().apply { putString("stream", "YfuseListProbe $line\n") })
    }

    private data class Sample(
        val start: Long,
        val duration: Long,
        val missing: Int,
    )

    private class Page(
        val name: String,
    ) : NestedScrollConnection {
        val ready = CountDownLatch(1)
        var start = 0L
        var end = 0L
        var before = 0L
        var after = 0L
        var forward = 0f
        var reverse = 0f

        override fun onPostScroll(
            consumed: Offset,
            available: Offset,
            source: NestedScrollSource,
        ): Offset {
            if (source == NestedScrollSource.UserInput) {
                if (consumed.y < 0) forward -= consumed.y else reverse += consumed.y
            }
            return Offset.Zero
        }
    }

    private fun swipe(
        scenario: ActivityScenario<MainActivity>,
        forward: Boolean,
    ) {
        var down = 0L
        for (step in 0..17) {
            scenario.onActivity { activity ->
                val decor = activity.window.decorView
                val time = SystemClock.uptimeMillis()
                if (step == 0) down = time
                val action =
                    when (step) {
                        0 -> MotionEvent.ACTION_DOWN
                        17 -> MotionEvent.ACTION_UP
                        else -> MotionEvent.ACTION_MOVE
                    }
                val ratio = step.coerceAtMost(16) / 16f
                val y = decor.height * (if (forward) 0.78f - 0.52f * ratio else 0.26f + 0.52f * ratio)
                val event = MotionEvent.obtain(down, time, action, decor.width * 0.48f, y, 0)
                try {
                    event.source = InputDevice.SOURCE_TOUCHSCREEN
                    decor.dispatchTouchEvent(event)
                } finally {
                    event.recycle()
                }
            }
            SystemClock.sleep(if (step == 16) 100 else 16)
        }
    }

    @Composable
    private fun Content(
        page: Page,
        urls: List<String>,
    ) {
        Box(Modifier.fillMaxSize().nestedScroll(page).onGloballyPositioned { page.ready.countDown() }) {
            when (page.name) {
                "library" ->
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(3),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(1_800, key = { it }) { index ->
                            GridTile(
                                url = urls[index % urls.size],
                                title = "媒体库 $index",
                                caption = "2026",
                                showRating = true,
                                rating = 8.1,
                                played = index % 5 == 0,
                                onClick = {},
                            )
                        }
                    }
                "search" ->
                    Column(Modifier.padding(12.dp)) {
                        SearchField("测试片名", {}, {}, {}, remember { FocusRequester() })
                        LazyColumn {
                            items(1_200, key = { it }) { index ->
                                Row(
                                    Modifier.padding(vertical = 6.dp),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Poster(urls[index % urls.size], modifier = Modifier.size(80.dp, 120.dp))
                                    Column {
                                        ThemeText("测试片名 $index")
                                        ThemeText("2026 · 剧集 · 评分 8.0")
                                        ThemeText("来自模拟媒体库的匹配结果")
                                    }
                                }
                            }
                        }
                    }
                "detail" ->
                    LazyColumn {
                        items(40, key = { it }) { season ->
                            val episodes =
                                remember(season) {
                                    List(60) { index ->
                                        Episode(
                                            id = "episode-$season-$index",
                                            name = "正片 ${index + 1}",
                                            indexNumber = index + 1,
                                            seasonNumber = season + 1,
                                            seasonId = season.toString(),
                                            overview = "测试剧集简介和播放进度",
                                            runtimeMinutes = 48,
                                            primaryTag = null,
                                            playedPercentage = null,
                                            resumePositionTicks = null,
                                        )
                                    }
                                }
                            EpisodeSection(
                                baseUrl = "",
                                accessToken = "",
                                episodes = episodes,
                                seriesPosterUrl = urls[season % urls.size],
                                selectedEpisodeId = episodes.first().id,
                                accent = Color.Blue,
                                seasonLabel = "第 ${season + 1} 季",
                                availableEpisodeCount = episodes.size,
                                seasonCount = 40,
                                seasonLoading = false,
                                listedSeasonId = season.toString(),
                                pickerOpen = false,
                                onTogglePicker = {},
                                onPickerAnchor = {},
                                onManageProgress = {},
                                onPlayEpisode = {},
                                onSeeAll = {},
                            )
                        }
                    }
                "downloads" -> DownloadsScreen({}, {}, remember { Downloads(urls) }, {})
                "home" ->
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        items(100, key = { it }) { shelf ->
                            Column {
                                HomeShelfHeader("精选 $shelf", "媒体库", {})
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    items(12, key = { it }) { index ->
                                        CaptionedPoster(
                                            url = urls[(shelf * 12 + index) % urls.size],
                                            title = "推荐 $shelf · $index",
                                            year = "2026",
                                            modifier = Modifier.width(112.dp),
                                            rating = 8.1,
                                        )
                                    }
                                }
                            }
                        }
                    }
            }
        }
    }

    /** Read-only test queue. No calls are delegated to the application's live download manager. */
    private class Downloads(
        urls: List<String>,
    ) : OfflineMediaManager {
        override val items =
            MutableStateFlow(
                List(1_000) { index ->
                    OfflineMedia(
                        id = "probe-$index",
                        serverId = "fixture",
                        itemId = "movie-$index",
                        title = "离线影片 $index",
                        posterUrl = urls[index % urls.size],
                        downloadedBytes = 1_000_000L * (1 + index % 90),
                        totalBytes = 100_000_000L,
                        addedOrder = index.toLong() + 1,
                        status = DownloadStatus.Paused,
                    )
                },
            )
        override val indexStatus = MutableStateFlow(OfflineIndexStatus.Ready)
        override val policy = MutableStateFlow(OfflineDownloadPolicy())
        override val wifiOnly = MutableStateFlow(true)
        override val autoDownloadRuleCount = MutableStateFlow(0)
        override val operationError = MutableStateFlow<String?>(null)

        override fun clearOperationError() = Unit

        override fun enqueue(request: OfflineDownloadRequest) = Unit

        override fun enqueueAll(requests: List<OfflineDownloadRequest>) = Unit

        override fun pause(id: String) = Unit

        override fun pauseMany(ids: List<String>) = Unit

        override fun pauseAll() = Unit

        override fun resume(id: String) = Unit

        override fun resumeMany(ids: List<String>) = Unit

        override fun resumeAll() = Unit

        override fun remove(id: String) = Unit

        override fun removeMany(ids: List<String>) = Unit

        override suspend fun removeWithReceipt(id: String): OfflineRemovalReceipt = error("Read-only fixture")

        override fun setWifiOnly(value: Boolean) = Unit

        override fun setMaxConcurrentDownloads(value: Int) = Unit

        override fun setDownloadBudget(
            bytes: Long,
            chargingOnly: Boolean,
            startMinute: Int,
            endMinute: Int,
        ) = Unit

        override fun setAutoDeleteWatched(value: Boolean) = Unit

        override fun setAutoDownloadEnabled(value: Boolean) = Unit

        override fun setAutoDownloadItemLimit(value: Int) = Unit

        override fun setStorageDirectory(
            treeUri: String?,
            label: String?,
        ) = Unit

        override fun clearAutoDownloadRules() = Unit

        override fun onPlaybackCompleted(
            serverId: String,
            itemId: String,
        ) = Unit
    }
}
