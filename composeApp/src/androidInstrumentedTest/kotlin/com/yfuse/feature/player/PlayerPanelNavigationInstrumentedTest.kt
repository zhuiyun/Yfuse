package com.yfuse.feature.player

import android.app.ActivityOptions
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.yfuse.core.designsystem.AccessibilityOptions
import com.yfuse.core.designsystem.CinemaConnection
import com.yfuse.core.designsystem.YfuseTheme
import com.yfuse.core.playback.PlaybackFailureKind
import com.yfuse.launchMainActivityForInput
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import androidx.compose.ui.graphics.Color as ComposeColor

@RunWith(AndroidJUnit4::class)
class PlayerPanelNavigationInstrumentedTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test(timeout = 150_000L)
    fun playback_problem_captions_are_readable_on_bright_and_dark_pictures() {
        val directory = File(instrumentation.targetContext.getExternalFilesDir(null), "problem-contrast")
        directory.mkdirs()
        val rows = mutableListOf<JSONObject>()
        for (dark in listOf(false, true)) {
            val theme = if (dark) "dark" else "light"
            rows += captureProblemCaptions(dark, ComposeColor.Black, "$theme-black", directory)
            rows += captureProblemCaptions(dark, ComposeColor.White, "$theme-white", directory)
        }
        rows += captureProblemCaptions(true, null, "dark-default", directory)
        File(directory, "measurements.json").writeText(JSONArray(rows).toString(2))
        val dim = rows.filter { it.getDouble("contrast") < 4.5 || it.getDouble("settledContrast") < 4.5 }
        assertTrue("Playback diagnostic captions below 4.5:1: $dim", dim.isEmpty())
    }

    private fun captureProblemCaptions(
        dark: Boolean,
        backing: ComposeColor?,
        name: String,
        directory: File,
    ): List<JSONObject> {
        val labels =
            listOf(
                "连接与读取",
                "播放器",
                "视频输出",
                "声音输出",
                "当前音轨",
                "前向缓冲",
                "实时读取",
                "网络恢复",
                "检查服务器可达性与下载速度，再重试当前片源。",
            )
        // Capture the dialog opening on an already visible player, without the host Activity transition.
        val launch = ActivityOptions.makeCustomAnimation(instrumentation.targetContext, 0, 0).toBundle()
        return launchMainActivityForInput(launch).use { scenario ->
            scenario.onActivity { it.setContent { ProblemContrastFixture(dark, backing) } }
            await("Diagnostic captions visible on $name") { labels.all { find(it) != null } }
            instrumentation.waitForIdleSync()
            val positions =
                labels.associateWith { label ->
                    Rect().also(requireNotNull(find(label))::getBoundsInScreen)
                }
            val area = Rect().apply { positions.values.forEach(::union) }
            val first = captureFirstPanelFrame(area)
            try {
                val settled = captureSettledPixels(area)
                try {
                    savePixels(first, File(directory, "$name.png"))
                    savePixels(settled, File(directory, "settled-$name.png"))
                    positions.map { (label, bounds) ->
                        JSONObject()
                            .put("screen", name)
                            .put("label", label)
                            .put("bounds", bounds.flattenToString())
                            .put("contrast", captionContrast(first, bounds))
                            .put("settledContrast", captionContrast(settled, bounds))
                    }
                } finally {
                    settled.recycle()
                }
            } finally {
                first.recycle()
            }
        }
    }

    private fun capturePixels(): Bitmap {
        val screenshot = requireNotNull(instrumentation.uiAutomation.takeScreenshot())
        try {
            return requireNotNull(screenshot.copy(Bitmap.Config.ARGB_8888, false))
        } finally {
            screenshot.recycle()
        }
    }

    private fun savePixels(
        pixels: Bitmap,
        file: File,
    ) {
        file.outputStream().use { check(pixels.compress(Bitmap.CompressFormat.PNG, 100, it)) }
    }

    // Accessibility can publish every node before SurfaceFlinger has latched the dialog.
    // Ignore only a completely flat backing. Measure the very first nonuniform frame, even
    // if a label is missing, dim or still animating. Never wait for a contrast threshold.
    private fun captureFirstPanelFrame(area: Rect): Bitmap {
        require(!area.isEmpty)
        val deadline = SystemClock.uptimeMillis() + 2_000L
        val pixels = IntArray(area.width() * area.height())
        do {
            val frame = capturePixels()
            frame.getPixels(pixels, 0, area.width(), area.left, area.top, area.width(), area.height())
            if (pixels.any { it != pixels[0] }) return frame
            frame.recycle()
            SystemClock.sleep(16L)
        } while (SystemClock.uptimeMillis() < deadline)
        throw AssertionError("Diagnostic panel remained blank after accessibility announced its captions")
    }

    private fun captureSettledPixels(area: Rect): Bitmap {
        require(!area.isEmpty)
        val deadline = SystemClock.uptimeMillis() + 5_000L
        var previous: IntArray? = null
        var matches = 0
        while (SystemClock.uptimeMillis() < deadline) {
            val frame = capturePixels()
            val pixels = IntArray(area.width() * area.height())
            frame.getPixels(pixels, 0, area.width(), area.left, area.top, area.width(), area.height())
            matches = if (pixels.contentEquals(previous)) matches + 1 else 0
            if (matches == 2) return frame
            frame.recycle()
            previous = pixels
            SystemClock.sleep(150)
        }
        throw AssertionError("Diagnostic panel did not produce three identical consecutive caption regions")
    }

    private fun captionContrast(
        bitmap: Bitmap,
        bounds: Rect,
    ): Double {
        require(!bounds.isEmpty && Rect(0, 0, bitmap.width, bitmap.height).contains(bounds))
        val counts = mutableMapOf<Int, Int>()
        for (y in bounds.top until bounds.bottom) {
            for (x in bounds.left until bounds.right) {
                val colour = bitmap.getPixel(x, y)
                counts[colour] = counts.getOrDefault(colour, 0) + 1
            }
        }
        val background = Color.luminance(counts.maxBy { it.value }.key).toDouble()
        val ratios =
            counts.map { (colour, count) ->
                val ink = Color.luminance(colour).toDouble()
                (maxOf(ink, background) + 0.05) / (minOf(ink, background) + 0.05) to count
            }
        var pixels = 0
        return ratios
            .sortedByDescending { it.first }
            .first { (_, count) ->
                pixels += count
                pixels >= 7
            }.first
    }

    @Test(timeout = 120_000L)
    fun scrolled_playback_destinations_open_at_heading_and_return_remains_reachable() {
        launchMainActivityForInput().use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    YfuseTheme(dark = true, accessibility = AccessibilityOptions(reduceMotion = true)) {
                        SettingsFixture()
                    }
                }
            }
            val playbackHeading = "‹  播放设置"
            click("播放设置", from = "更多", to = playbackHeading)
            await("Opened playback settings") { find(playbackHeading) != null }
            for (destination in listOf("睡眠定时", "手势设置", "画面设置")) {
                val heading = "‹  $destination"
                click(destination, from = playbackHeading, to = heading)
                await("Destination heading and back action: $destination") {
                    find(heading)?.let { label ->
                        val action = generateSequence(label) { it.parent }.firstOrNull { it.isClickable }
                        action != null &&
                            fullyVisible(label, Rect().also(label::getBoundsInScreen)) &&
                            fullyVisible(action, Rect().also(action::getBoundsInScreen))
                    } == true
                }
                capture(destination)
                click(heading, from = heading, to = playbackHeading)
                await("Returned to playback header") { find("‹  播放设置") != null }
            }
        }
    }

    private fun click(
        label: String,
        from: String,
        to: String,
    ) {
        var previous: Pair<AccessibilityNodeInfo, Rect>? = null
        var staleRejections = 0
        var last = "no snapshot"
        val description = "Click $label ($from -> $to)"
        await(description, detail = { "$last, stale rejections=$staleRejections" }) {
            val tree = nodes()
            val prior = previous
            previous = null
            // Never click a replacement after navigation, or count a rejected action as a pass.
            if (find(to, tree) != null) {
                last = "destination visible before click acceptance"
                if (staleRejections != 0) failWithCapture("$description: $last after ACTION_CLICK rejection")
                return@await false
            }
            if (find(from, tree) == null) {
                last = "source heading missing"
                return@await false
            }
            val action = generateSequence(find(label, tree)) { it.parent }.firstOrNull { it.isClickable }
            if (action != null && !action.refresh()) {
                last = "stale before click"
                return@await false
            }
            val box = Rect()
            action?.getBoundsInScreen(box)
            last = "bounds=$box, enabled=${action?.isEnabled}, clickable=${action?.isClickable}"
            if (action == null || !fullyVisible(action, box)) {
                tree.firstOrNull { it.isScrollable }?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
                SystemClock.sleep(150)
                return@await false
            }
            if (!action.isEnabled || !action.isClickable) return@await false

            // Require the same accessible control and bounds on two fresh polls after scrolling.
            previous = action to box
            if (prior != previous) return@await false
            if (action.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return@await true

            // Retry once only if the provider confirms the node disappeared during dispatch.
            if (action.refresh() || staleRejections != 0) {
                failWithCapture("$description: ACTION_CLICK rejected, $last, stale rejections=$staleRejections")
            }
            android.util.Log.w("PlayerPanelTest", "$description: rejected stale node, rechecking once. $last")
            staleRejections++
            previous = null
            false
        }
        instrumentation.waitForIdleSync()
    }

    private fun nodes(): List<AccessibilityNodeInfo> {
        val result = mutableListOf<AccessibilityNodeInfo>()

        fun visit(node: AccessibilityNodeInfo?) {
            if (node == null || !node.refresh()) return
            result += node
            for (index in 0 until node.childCount) visit(node.getChild(index))
        }
        visit(instrumentation.uiAutomation.rootInActiveWindow)
        return result
    }

    private fun find(
        label: String,
        tree: List<AccessibilityNodeInfo> = nodes(),
    ): AccessibilityNodeInfo? =
        tree.firstOrNull {
            it.isVisibleToUser &&
                (it.text?.toString() == label || it.contentDescription?.toString() == label)
        }

    private fun fullyVisible(
        node: AccessibilityNodeInfo,
        box: Rect,
    ): Boolean {
        if (box.isEmpty || !node.isVisibleToUser) return false
        var parent = node.parent
        while (parent != null) {
            if (parent.isScrollable && !Rect().also(parent::getBoundsInScreen).contains(box)) return false
            parent = parent.parent
        }
        return true
    }

    private fun await(
        description: String,
        detail: () -> String = { "" },
        condition: () -> Boolean,
    ) {
        val deadline = SystemClock.uptimeMillis() + 15_000L
        while (SystemClock.uptimeMillis() < deadline) {
            if (condition()) return
            SystemClock.sleep(50)
        }
        failWithCapture("$description ${detail()}".trimEnd())
    }

    private fun failWithCapture(message: String): Nothing {
        val failure = AssertionError(message)
        runCatching { capture("failure") }.onFailure { failure.addSuppressed(it) }
        throw failure
    }

    private fun capture(name: String) {
        val directory = File(instrumentation.targetContext.getExternalFilesDir(null), "player-panel-evidence")
        directory.mkdirs()
        instrumentation.uiAutomation.takeScreenshot()?.let { bitmap ->
            File(directory, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
    }
}

@Composable
private fun ProblemContrastFixture(
    dark: Boolean,
    backing: ComposeColor?,
) {
    YfuseTheme(dark = dark, accessibility = AccessibilityOptions(reduceMotion = true)) {
        val fill = Modifier.fillMaxSize()
        Box(if (backing != null) fill.background(backing) else fill) {
            val playback =
                remember {
                    mutableStateOf(PlaybackState(error = "测试读取被拒绝", errorKind = PlaybackFailureKind.Network))
                }
            PlaybackProblemDialog(playback, onDismiss = {})
        }
    }
}

@Composable
private fun SettingsFixture() {
    val playback = remember { mutableStateOf(PlaybackState(durationMs = 600_000L)) }
    SettingsPanel(
        kind = SettingsPanelKind.More,
        state = playback.value,
        playback = playback,
        containerLabel = "MP4",
        transcodeLabel = null,
        transcodeActive = false,
        castDevices = emptyList(),
        castingDeviceId = null,
        castDiscovering = false,
        castConnection = CinemaConnection.Idle,
        castError = null,
        castStatus = null,
        castPosition = null,
        castPositionSource = null,
        castCapabilities = null,
        castTransport = null,
        danmaku = DanmakuPanelState(),
        danmakuActions = DanmakuPanelActions(),
        onOpenDanmakuSearch = {},
        onOpenDanmakuSend = {},
        onSelectSubtitle = {},
        subtitleControls = SubtitleControlState(),
        subtitleActions = SubtitleControlActions(),
        remoteSubtitles = RemoteSubtitlePanelState(),
        remoteSubtitleActions = RemoteSubtitleActions(),
        audioControls = AudioControlState(),
        audioActions = AudioControlActions(),
        onSelectAudio = {},
        sleepTimer = SleepTimerState(),
        sleepTimerActions = SleepTimerActions(),
        onTranscode = {},
        onResetAdaptiveLearning = {},
        onNextDiscTitle = {},
        onNextDiscChapter = {},
        onShowDiscMenu = {},
        onExternalPlayer = null,
        onDiscoverCast = {},
        onCastTo = {},
        onStopCast = {},
        onLock = {},
        onOpenGestureHelp = {},
        watch = WatchRoomState(),
        onOpenWatchTogether = {},
        versions = emptyList(),
        selectedVersionId = null,
        onSelectVersion = {},
        skip = SkipSegmentState(),
        skipActions = SkipSegmentActions(),
        onDismiss = {},
    )
}
