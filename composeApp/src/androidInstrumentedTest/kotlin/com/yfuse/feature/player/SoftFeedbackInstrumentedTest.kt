package com.yfuse.feature.player

import android.graphics.Bitmap
import android.os.SystemClock
import android.view.MotionEvent
import android.view.ViewTreeObserver
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.yfuse.MainActivity
import com.yfuse.core.designsystem.AccessibilityOptions
import com.yfuse.core.designsystem.MinTouchTarget
import com.yfuse.core.designsystem.YfuseTheme
import com.yfuse.core.logging.DiagnosticLogStore
import com.yfuse.core2.android.BufferedScrubMedia
import com.yfuse.core2.android.toCore2MediaItems
import com.yfuse.core2.api.YBufferRangeCoverage
import com.yfuse.core2.api.YBufferSnapshot
import com.yfuse.core2.api.YBufferedRange
import com.yfuse.feature.detail.DetailActionDock
import com.yfuse.feature.detail.DetailPlayButtonHeight
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.ZipFile

@RunWith(AndroidJUnit4::class)
class SoftFeedbackInstrumentedTest {
    private lateinit var currentActivity: MainActivity

    @Test(timeout = 60_000L)
    fun buffered_picture_preview_survives_forward_and_backward_seek() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val url = "http://127.0.0.1:1/seek-preview.mp4?api_key=fixture-token&UserId=fixture-user"
        val item = PlayerMediaItem("preview", url, "", "Preview")
        val durationMs = 12_000L
        val snapshot =
            YBufferSnapshot(
                sessionId = "preview-session",
                coverage = YBufferRangeCoverage.ForwardOnly,
                ranges = listOf(YBufferedRange(0L, 8_000L)),
            )
        val playback = mutableStateOf(PlaybackState(durationMs = durationMs, bufferSnapshot = snapshot))
        var step by mutableStateOf<StepSeekPreview?>(null)
        var held by mutableStateOf<Long?>(null)

        fun awaitPicture(ms: Long) {
            val label = "${formatTime(ms)} 预览"

            fun visible(node: AccessibilityNodeInfo?): Boolean =
                node != null &&
                    (
                        (node.isVisibleToUser && node.contentDescription?.toString() == label) ||
                            (0 until node.childCount).any { visible(node.getChild(it)) }
                    )
            val deadline = SystemClock.uptimeMillis() + 8_000L
            while (SystemClock.uptimeMillis() < deadline) {
                if (visible(instrumentation.uiAutomation.rootInActiveWindow)) return
                frame()
            }
            throw AssertionError("Missing decoded preview at $ms ms")
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                currentActivity = activity
                activity.setContent {
                    YfuseTheme(dark = true) {
                        LaunchedEffect(step) {
                            val pending = step ?: return@LaunchedEffect
                            pending.awaitExpiry()
                            if (step === pending) step = null
                        }
                        val board = rememberLocalFrameStoryboard(item, playback, Unit, durationMs)
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            PictureScrubPreview(board, { held }, step, emptyList())
                        }
                    }
                }
            }
            val bytes =
                instrumentation.context.assets.open("ycore/scrub-avc.mp4.b64").use {
                    android.util.Base64.decode(it.readBytes(), android.util.Base64.DEFAULT)
                }
            repeat(3) { frame() }
            val playbackHeaders = listOf(item).toCore2MediaItems("test-player").single().headers
            assertNull(BufferedScrubMedia.lookup(url, emptyMap(), null))
            val writer = requireNotNull(BufferedScrubMedia.lookup(url, playbackHeaders, null))
            val forward = StepSeekPreview(7_000L, "button", 1_000L)
            scenario.onActivity { step = forward }
            // Delayed bytes used to miss the final decode even though the overlay was still waiting.
            SystemClock.sleep(2_000L)
            writer.put(0L, bytes, 0, bytes.size, bytes.size.toLong())
            awaitPicture(7_000L)
            scenario.onActivity {
                playback.value = playback.value.copy(bufferSnapshot = YBufferSnapshot(sessionId = snapshot.sessionId))
                step = StepSeekPreview(1_000L)
            }
            awaitPicture(1_000L)
            scenario.onActivity {
                step = null
                held = 7_000L
            }
            awaitPicture(7_000L)
            // A cold timestamp, with no queue history and no origin at the fixture URL.
            // It must be visible before we release, without the step-preview code path.
            scenario.onActivity {
                held = 3_000L
                playback.value = playback.value.copy(bufferSnapshot = YBufferSnapshot(sessionId = "empty-queue"))
            }
            awaitPicture(3_000L)
            val export = File.createTempFile("preview-test-", ".zip", instrumentation.targetContext.cacheDir)
            try {
                export.outputStream().use(DiagnosticLogStore::export)
                val events =
                    ZipFile(export).use { zip ->
                        zip
                            .entries()
                            .asSequence()
                            .filter { it.name.startsWith("logs/") }
                            .flatMap { entry ->
                                zip.getInputStream(entry).bufferedReader().useLines { lines ->
                                    lines.filter { forward.trace.request in it }.toList()
                                }
                            }.map {
                                org.json.JSONObject(
                                    it,
                                )
                            }.filter { it.optString("category") == "player.seek_preview" }
                            .toList()
                    }
                val shown = events.single { it.getString("event") == "frame_shown" }.getJSONObject("attributes")
                assertTrue(events.any { it.getString("event") == "placeholder_drawn" })
                assertTrue(events.any { it.getString("event") == "image_drawn" })
                assertTrue(events.any { it.getString("event") == "window_layout" })
                assertTrue(events.any { it.getString("event") == "decode_stage" })
                assertEquals("button", shown.getString("input"))
                assertEquals("7000", shown.getString("shownms"))
                assertEquals("reported_range", shown.getString("rangedecision"))
                assertTrue(events.none { it.toString().contains("fixture-token") })
            } finally {
                export.delete()
            }
        }
    }

    @Test(timeout = 30_000L)
    fun preview_stays_above_the_rail_at_both_edges_and_the_middle() {
        var target by mutableStateOf(0L)
        val card = AtomicReference<Rect>()
        val rail = AtomicReference<Rect>()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                currentActivity = activity
                activity.setContent {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(Modifier.width(280.dp)) {
                            RailAnchoredPreview(target, 10_000L) { placement ->
                                Box(
                                    placement.width(TrickplayPreviewWidth).height(80.dp).onGloballyPositioned {
                                        card.set(it.boundsInWindow())
                                    },
                                )
                            }
                            Box(
                                Modifier.width(280.dp).height(MinTouchTarget).onGloballyPositioned {
                                    rail.set(it.boundsInWindow())
                                },
                            )
                        }
                    }
                }
            }
            for (time in listOf(0L, 5_000L, 10_000L)) {
                scenario.onActivity { target = time }
                repeat(3) { frame() }
                val track = requireNotNull(rail.get())
                val preview = requireNotNull(card.get())
                val gapPx = track.width * 8f / 280f
                assertEquals(gapPx, track.center.y - preview.bottom, 2f)
                // The card keeps 6 dp clearance. Its tip, not its edge, tracks the two endpoints.
                val insetPx = track.width * 6f / 280f
                val expectedX =
                    when (time) {
                        0L -> track.left + insetPx
                        5_000L -> track.center.x - preview.width / 2f
                        else -> track.right - insetPx - preview.width
                    }
                assertEquals(expectedX, preview.left, 2f)
                val fraction = time / 10_000f
                val position =
                    previewPlacement(
                        track.width.toInt(),
                        preview.width.toInt(),
                        fraction,
                        (insetPx + 0.5f).toInt(),
                    )
                assertEquals(track.left + track.width * fraction, preview.left + position.tip, 2f)
            }
        }
    }

    @Test(timeout = 45_000L)
    fun buffered_rail_is_visible_and_updates_while_the_playhead_is_stationary() {
        var fraction by mutableStateOf<State<Float>>(mutableFloatStateOf(0.2f))
        var buffered by mutableStateOf<State<Float>>(mutableFloatStateOf(0.4f))
        var bufferedRanges by mutableStateOf(listOf(YBufferedRange(24_000L, 48_000L)))
        var reduced by mutableStateOf(false)
        var accent by mutableStateOf(Color.Black)
        val bounds = AtomicReference<Rect>()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                currentActivity = activity
                activity.setContent {
                    YfuseTheme(dark = true, accessibility = AccessibilityOptions(reduceMotion = reduced)) {
                        Box(
                            Modifier.fillMaxSize().background(Color(0xFF151725)).safeDrawingPadding(),
                            contentAlignment = Alignment.Center,
                        ) {
                            StandardSeekBar(
                                fraction = fraction,
                                bufferedFraction = buffered,
                                bufferedRanges = { bufferedRanges },
                                positionMs = { (fraction.value * 120_000).toLong() },
                                durationMs = 120_000,
                                progressMarkers = emptyList(),
                                accent = { accent },
                                onScrubTo = {},
                                onCommit = {},
                                onCancel = {},
                                modifier =
                                    Modifier.width(300.dp).onGloballyPositioned {
                                        bounds.set(it.boundsInWindow())
                                    },
                            )
                        }
                    }
                }
            }
            repeat(3) { frame() }
            val track = requireNotNull(bounds.get())
            for (reduceMotion in listOf(false, true)) {
                for (color in listOf(Color.Black, Color.White)) {
                    onMain {
                        reduced = reduceMotion
                        accent = color
                        fraction = mutableFloatStateOf(0.2f)
                        buffered = mutableFloatStateOf(0.4f)
                        bufferedRanges = listOf(YBufferedRange(24_000L, 48_000L))
                    }
                    repeat(3) { frame() }
                    assertBufferContrast(track, bufferedAt = 0.3f, emptyAt = 0.8f)
                    // No position tick: paused playback must still show newly downloaded data.
                    onMain {
                        buffered = mutableFloatStateOf(0.75f)
                        bufferedRanges = listOf(YBufferedRange(24_000L, 90_000L))
                    }
                    repeat(3) { frame() }
                    assertBufferContrast(track, bufferedAt = 0.6f, emptyAt = 0.85f)
                    // A seek/new engine discards its old buffer, even with unchanged duration.
                    onMain {
                        fraction = mutableFloatStateOf(0.05f)
                        buffered = mutableFloatStateOf(0.3f)
                        bufferedRanges = listOf(YBufferedRange(6_000L, 36_000L))
                    }
                    repeat(3) { frame() }
                    assertBufferContrast(track, bufferedAt = 0.15f, emptyAt = 0.6f)
                    val pixels = railBrightness(track, 0.6f, 0.85f)
                    assertEquals("A cleared buffer remained painted", pixels[0], pixels[1], 5f)
                }
            }
            // Unknown/cleared ranges must not fall back to the stale scalar endpoint.
            onMain { bufferedRanges = emptyList() }
            repeat(3) { frame() }
            val clearedPixels = railBrightness(track, 0.15f, 0.6f)
            assertEquals("An empty range snapshot painted a buffer", clearedPixels[0], clearedPixels[1], 5f)
            // Native cache islands remain separate; the gap is not confirmed buffered data.
            onMain {
                bufferedRanges = listOf(YBufferedRange(12_000L, 30_000L), YBufferedRange(78_000L, 90_000L))
            }
            repeat(3) { frame() }
            assertBufferContrast(track, bufferedAt = 0.15f, emptyAt = 0.45f)
            assertBufferContrast(track, bufferedAt = 0.7f, emptyAt = 0.85f)
            val gapPixels = railBrightness(track, 0.45f, 0.85f)
            assertEquals("A gap between buffer ranges was painted", gapPixels[0], gapPixels[1], 5f)
            capture("seek-buffered.png")
        }
    }

    @Test(timeout = 45_000L)
    fun seek_cancel_never_commits_and_release_commits_once_with_or_without_motion() {
        val fraction = mutableFloatStateOf(0.25f)
        val buffered = mutableFloatStateOf(0.8f)
        var reduced by mutableStateOf(false)
        val bounds = AtomicReference<Rect>()
        val preview = AtomicReference(0f)
        val committed = AtomicReference(0f)
        val commits = AtomicInteger()
        val cancels = AtomicInteger()
        val presses = AtomicInteger()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                currentActivity = activity
                activity.setContent {
                    YfuseTheme(dark = true, accessibility = AccessibilityOptions(reduceMotion = reduced)) {
                        Box(
                            Modifier.fillMaxSize().background(Color(0xFF151725)).safeDrawingPadding(),
                            contentAlignment = Alignment.Center,
                        ) {
                            StandardSeekBar(
                                fraction = fraction,
                                bufferedFraction = buffered,
                                positionMs = { (fraction.floatValue * 120_000).toLong() },
                                durationMs = 120_000,
                                progressMarkers = emptyList(),
                                accent = { Color(0xFF90B6ED) },
                                onScrubTo = preview::set,
                                onPress = { presses.incrementAndGet() },
                                onCommit = {
                                    committed.set(it)
                                    commits.incrementAndGet()
                                    fraction.floatValue = it
                                },
                                onCancel = { cancels.incrementAndGet() },
                                modifier =
                                    Modifier
                                        .width(
                                            300.dp,
                                        ).onGloballyPositioned { bounds.set(it.boundsInWindow()) },
                            )
                        }
                    }
                }
            }
            repeat(3) { frame() }
            val track = requireNotNull(bounds.get())
            for (reduceMotion in listOf(false, true)) {
                scenario.onActivity { reduced = reduceMotion }
                frame()
                val before = commits.get()
                val pressCount = presses.get()
                val cancelled = cancels.get()
                val held = SystemClock.uptimeMillis()
                touch(held, MotionEvent.ACTION_DOWN, track, 0.25f)
                frame()
                assertEquals(pressCount + 1, presses.get())
                touch(held, MotionEvent.ACTION_CANCEL, track, 0.25f)
                frame()
                assertEquals(cancelled + 1, cancels.get())
                assertEquals(before, commits.get())
                val time = SystemClock.uptimeMillis()
                touch(time, MotionEvent.ACTION_DOWN, track, 0.25f)
                touch(time, MotionEvent.ACTION_MOVE, track, 0.6f)
                repeat(8) { frame() }
                assertEquals(0.6f, preview.get(), 0.015f)
                if (!reduceMotion) capture("seek-pressed.png")
                touch(time, MotionEvent.ACTION_CANCEL, track, 0.6f)
                frame()
                assertEquals(before, commits.get())

                val next = SystemClock.uptimeMillis()
                touch(next, MotionEvent.ACTION_DOWN, track, 0.3f)
                touch(next, MotionEvent.ACTION_MOVE, track, 0.75f)
                touch(next, MotionEvent.ACTION_UP, track, 0.75f)
                repeat(3) { frame() }
                assertEquals(before + 1, commits.get())
                assertEquals(0.75f, committed.get(), 0.015f)
                assertEquals(track, bounds.get())
            }
            assertEquals(4, cancels.get())
            capture("seek-reduced.png")
        }
    }

    @Test(timeout = 90_000L)
    fun long_movie_clock_never_moves_the_held_seek_rail() {
        val duration = 12_000_000L
        var state by mutableStateOf(
            PlaybackTransportState(0, 8_000L, duration, 0L, 1f, PlaybackButtonState(false, false, false, false, true)),
        )
        var scale by mutableFloatStateOf(1f)
        val committed = AtomicReference<Long>()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                currentActivity = activity
                activity.setContent {
                    val density = LocalDensity.current.density
                    CompositionLocalProvider(LocalDensity provides Density(density, scale)) {
                        YfuseTheme(dark = true, accessibility = AccessibilityOptions(reduceMotion = true)) {
                            Box(
                                Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding(),
                                contentAlignment = Alignment.Center,
                            ) {
                                RefinedBottomBar(
                                    state = state,
                                    seekLocked = false,
                                    onPlayPause = {},
                                    onPrevious = {},
                                    onNext = {},
                                    onSeek = {
                                        committed.set(it)
                                        state = state.copy(positionMs = it)
                                    },
                                    onScrub = {},
                                    trickplay = null,
                                    progressMarkers = emptyList(),
                                    hasEpisodes = false,
                                    onOpenEpisodes = {},
                                    hasMultipleSources = false,
                                    onOpenSources = {},
                                    onOpenSubtitles = {},
                                    onOpenAudio = {},
                                    onOpenSpeed = {},
                                    skipSettingsAvailable = false,
                                    onOpenSkipSettings = {},
                                    danmakuEnabled = false,
                                    onToggleDanmaku = {},
                                    onOpenDanmaku = {},
                                    artworkUrl = null,
                                    artworkIdentity = null,
                                )
                            }
                        }
                    }
                }
            }
            for (fontScale in listOf(1f, 1.3f)) {
                onMain {
                    scale = fontScale
                    state = state.copy(positionMs = 8_000L)
                }
                SystemClock.sleep(500)
                repeat(4) { frame() }
                for (target in listOf(.63f, .21f)) {
                    val before = seekRailBounds()
                    val down = SystemClock.uptimeMillis()
                    touch(down, MotionEvent.ACTION_DOWN, before, if (target > .5f) .17f else .83f)
                    touch(down, MotionEvent.ACTION_MOVE, before, target)
                    SystemClock.sleep(500)
                    repeat(4) { frame() }
                    val held = seekRailBounds()
                    capture("long-clock-held-$fontScale-$target.png")
                    touch(down, MotionEvent.ACTION_UP, before, target)
                    repeat(4) { frame() }
                    assertEquals("Clock changed the held seek rail at font scale $fontScale", before, held)
                    val toleranceMs = duration * 1.5 / before.width
                    assertEquals(duration * target.toDouble(), requireNotNull(committed.get()).toDouble(), toleranceMs)
                }
            }
        }
    }

    private fun seekRailBounds(): Rect {
        fun find(node: AccessibilityNodeInfo?): Rect? {
            if (node == null) return null
            node.refresh()
            if (node.stateDescription?.toString()?.startsWith("播放进度") == true && node.rangeInfo != null) {
                val bounds = android.graphics.Rect()
                node.getBoundsInScreen(bounds)
                return Rect(
                    bounds.left.toFloat(),
                    bounds.top.toFloat(),
                    bounds.right.toFloat(),
                    bounds.bottom.toFloat(),
                )
            }
            for (index in 0 until node.childCount) find(node.getChild(index))?.let { return it }
            return null
        }
        repeat(20) {
            find(InstrumentationRegistry.getInstrumentation().uiAutomation.rootInActiveWindow)?.let { return it }
            frame()
        }
        throw AssertionError("No visible seek rail")
    }

    @Test(timeout = 45_000L)
    fun menu_cancel_and_rapid_selection_keep_a_single_action_per_click() {
        var selection by mutableStateOf(0)
        val clicks = AtomicInteger()
        val bounds = AtomicReference<Rect>()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                currentActivity = activity
                activity.setContent {
                    YfuseTheme(dark = true) {
                        Box(
                            Modifier.fillMaxSize().background(Color(0xFF151725)).safeDrawingPadding(),
                            contentAlignment = Alignment.Center,
                        ) {
                            Column(Modifier.width(300.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                OptionRow("简体中文", selected = selection == 0, onClick = { selection = 0 })
                                Box(Modifier.onGloballyPositioned { bounds.set(it.boundsInWindow()) }) {
                                    OptionRow("English", selected = selection == 1, onClick = {
                                        selection = 1
                                        clicks.incrementAndGet()
                                    })
                                }
                            }
                        }
                    }
                }
            }
            repeat(3) { frame() }
            val row = requireNotNull(bounds.get())
            val canceled = SystemClock.uptimeMillis()
            touch(canceled, MotionEvent.ACTION_DOWN, row, 0.5f)
            repeat(8) { frame() }
            capture("menu-pressed.png")
            touch(canceled, MotionEvent.ACTION_CANCEL, row, 0.5f)
            assertEquals(0, clicks.get())
            repeat(4) {
                val time = SystemClock.uptimeMillis()
                touch(time, MotionEvent.ACTION_DOWN, row, 0.5f)
                touch(time, MotionEvent.ACTION_UP, row, 0.5f)
                frame()
            }
            assertEquals(4, clicks.get())
            assertEquals(1, selection)
            repeat(20) { frame() }
            capture("menu-selected.png")
        }
    }

    @Test(timeout = 45_000L)
    fun compound_play_surface_preserves_separate_actions_and_disabled_state() {
        val plays = AtomicInteger()
        val restarts = AtomicInteger()
        val bounds = AtomicReference<Rect>()
        var resolving by mutableStateOf(false)
        var rowHeight = 0f
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                currentActivity = activity
                rowHeight = DetailPlayButtonHeight.value * activity.resources.displayMetrics.density
                activity.setContent {
                    YfuseTheme(dark = false) {
                        Box(
                            Modifier.fillMaxSize().background(Color(0xFFF1F3F8)).safeDrawingPadding(),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(Modifier.width(320.dp).onGloballyPositioned { bounds.set(it.boundsInWindow()) }) {
                                DetailActionDock(
                                    accent = Color(0xFF7295C6),
                                    label = "继续播放",
                                    detailLine = "S1 E4",
                                    resumeTimeLabel = "12:34",
                                    resolving = resolving,
                                    canPlayFromStart = true,
                                    onPlay = { plays.incrementAndGet() },
                                    onPlayFromStart = { restarts.incrementAndGet() },
                                )
                            }
                        }
                    }
                }
            }
            repeat(3) { frame() }
            awaitFromStartSplit()
            val dock = requireNotNull(bounds.get())
            val row = Rect(dock.left, dock.top, dock.right, dock.top + rowHeight)
            val down = SystemClock.uptimeMillis()
            touch(down, MotionEvent.ACTION_DOWN, row, 0.35f)
            repeat(8) { frame() }
            capture("play-pressed-light.png")
            touch(down, MotionEvent.ACTION_CANCEL, row, 0.35f)
            assertEquals(0, plays.get())
            for (position in listOf(0.35f, 0.9f)) {
                val time = SystemClock.uptimeMillis()
                touch(time, MotionEvent.ACTION_DOWN, row, position)
                touch(time, MotionEvent.ACTION_UP, row, position)
                frame()
            }
            assertEquals(1, plays.get())
            assertEquals(1, restarts.get())
            onMain { resolving = true }
            repeat(3) { frame() }
            for (position in listOf(0.35f, 0.9f)) {
                val time = SystemClock.uptimeMillis()
                touch(time, MotionEvent.ACTION_DOWN, row, position)
                touch(time, MotionEvent.ACTION_UP, row, position)
            }
            assertEquals(1, plays.get())
            assertEquals(1, restarts.get())
            onMain { resolving = false }
            repeat(20) { frame() }
        }
    }

    private fun touch(
        downTime: Long,
        action: Int,
        bounds: Rect,
        fraction: Float,
    ) {
        onMain { activity ->
            val event =
                MotionEvent.obtain(
                    downTime,
                    SystemClock.uptimeMillis(),
                    action,
                    bounds.left + bounds.width * fraction,
                    bounds.center.y,
                    0,
                )
            try {
                activity.window.decorView.dispatchTouchEvent(event)
            } finally {
                event.recycle()
            }
        }
    }

    /**
     * Wait for the actual separate action. Slow guest frames can keep the liquid mid-split
     * beyond its nominal wall-clock duration; while it is one key the end correctly plays.
     */
    private fun awaitFromStartSplit() {
        fun ready(node: AccessibilityNodeInfo?): Boolean {
            if (node == null) return false
            if (node.isVisibleToUser && node.isEnabled && node.actionList.any { it.label?.toString() == "从头播放" }) {
                return true
            }
            return (0 until node.childCount).any { ready(node.getChild(it)) }
        }
        val deadline = SystemClock.uptimeMillis() + 15_000L
        while (SystemClock.uptimeMillis() < deadline) {
            if (ready(InstrumentationRegistry.getInstrumentation().uiAutomation.rootInActiveWindow)) return
            frame()
        }
        capture("split-action-unavailable.png")
        throw AssertionError("Separate from-start action did not become available")
    }

    private fun frame() {
        val drawn = CountDownLatch(1)
        var listener: ViewTreeObserver.OnDrawListener? = null
        onMain { activity ->
            val decor = activity.window.decorView
            listener = ViewTreeObserver.OnDrawListener { decor.post { drawn.countDown() } }
            decor.viewTreeObserver.addOnDrawListener(listener)
            decor.postInvalidateOnAnimation()
        }
        try {
            assertTrue("No rendered frame", drawn.await(5, TimeUnit.SECONDS))
        } finally {
            onMain {
                it.window.decorView.viewTreeObserver
                    .removeOnDrawListener(listener)
            }
        }
    }

    private fun onMain(action: (MainActivity) -> Unit) {
        // A resolving button deliberately keeps drawing; waiting for global idleness can
        // wait forever. Run the event on the UI thread, then use the bounded frame fence.
        InstrumentationRegistry.getInstrumentation().runOnMainSync { action(currentActivity) }
    }

    private fun capture(name: String) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val output = File(instrumentation.targetContext.getExternalFilesDir(null), "soft-feedback")
        output.mkdirs()
        val bitmap = requireNotNull(instrumentation.uiAutomation.takeScreenshot())
        try {
            File(output, name).outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally {
            bitmap.recycle()
        }
    }

    private fun assertBufferContrast(
        bounds: Rect,
        bufferedAt: Float,
        emptyAt: Float,
    ) {
        val pixels = railBrightness(bounds, bufferedAt, emptyAt)
        assertTrue("Buffered and empty track are indistinguishable: ${pixels.toList()}", pixels[0] - pixels[1] > 60f)
    }

    private fun railBrightness(
        bounds: Rect,
        vararg fractions: Float,
    ): FloatArray {
        val bitmap = requireNotNull(InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot())
        try {
            return fractions
                .map { fraction ->
                    val x = (bounds.left + bounds.width * fraction).toInt()
                    val y = bounds.center.y.toInt()
                    (-2..2)
                        .map { offset ->
                            val pixel = bitmap.getPixel(x + offset, y)
                            val red = android.graphics.Color.red(pixel)
                            val green = android.graphics.Color.green(pixel)
                            val blue = android.graphics.Color.blue(pixel)
                            (red + green + blue) / 3f
                        }.average()
                        .toFloat()
                }.toFloatArray()
        } finally {
            bitmap.recycle()
        }
    }
}
