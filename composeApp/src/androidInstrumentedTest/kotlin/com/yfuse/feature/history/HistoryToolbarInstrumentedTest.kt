package com.yfuse.feature.history

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.MinTouchTarget
import com.yfuse.core.designsystem.YfuseTheme
import com.yfuse.feature.profile.SettingsPage
import com.yfuse.launchMainActivityForInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
class HistoryToolbarInstrumentedTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test(timeout = 90_000L)
    fun toolbar_keeps_three_aligned_targets_across_modes_and_font_sizes() {
        launchMainActivityForInput().use { scenario ->
            for (large in listOf(false, true)) {
                var minimum = 0
                scenario.onActivity { activity ->
                    activity.setContent {
                        val density = LocalDensity.current
                        CompositionLocalProvider(
                            LocalDensity provides Density(density.density, if (large) 1.3f else 1f),
                        ) {
                            YfuseTheme(dark = large) {
                                var searching by remember(large) { mutableStateOf(false) }
                                var grid by remember(large) { mutableStateOf(false) }
                                var managing by remember(large) { mutableStateOf(false) }
                                var filter by remember(large) { mutableStateOf(HistoryFilter.All) }
                                minimum = with(LocalDensity.current) { MinTouchTarget.roundToPx() }
                                Box(
                                    Modifier.fillMaxSize().background(LocalPalette.current.background),
                                    contentAlignment = Alignment.TopCenter,
                                ) {
                                    SettingsPage(
                                        title = "观看",
                                        subtitle = if (large) "82 部作品" else "82 部作品 · 最近观看优先",
                                        onBack = {},
                                        showBackButton = false,
                                        modifier = Modifier.width(if (large) 320.dp else 360.dp),
                                        headerActions = {
                                            HistoryToolbarActions(
                                                searching,
                                                grid,
                                                managing,
                                                onSearch = { searching = !searching },
                                                onSwitchView = { grid = !grid },
                                                onManage = { managing = !managing },
                                            )
                                        },
                                    ) {
                                        item { WatchingEntrySection({}, {}) }
                                        item { HistoryFilterBar(filter) { filter = it } }
                                    }
                                }
                            }
                        }
                    }
                }
                awaitNode(if (large) "82 部作品" else "82 部作品 · 最近观看优先")
                val normal = bounds("搜索观看记录", "切换为宫格视图", "管理或删除播放记录")
                assertTrue(minimum > 0)
                normal.forEach {
                    assertTrue(
                        "Small or clipped toolbar action $it",
                        it.width() >= minimum - 1 && it.height() >= minimum - 1,
                    )
                    assertTrue(abs(it.centerY() - normal.first().centerY()) <= 1)
                    assertTrue(abs(it.width() - normal.first().width()) <= 1)
                    assertTrue(abs(it.height() - normal.first().height()) <= 1)
                }
                assertTrue(normal.zipWithNext().all { (a, b) -> a.right <= b.left })
                val shortcuts = bounds("发现", "追剧日历")
                assertTrue(abs(shortcuts[0].height() - shortcuts[1].height()) <= 1)
                assertTrue(!Rect.intersects(shortcuts[0], shortcuts[1]))
                // Android omits the click action for the selected tab. Measure each tab while unselected.
                val otherFilters = bounds("未看完", "电影", "剧集")
                capture(if (large) "large" else "normal")
                click("未看完")
                val filters = bounds("全部") + otherFilters
                assertTrue(filters.zipWithNext().all { (a, b) -> abs(a.width() - b.width()) <= 1 })
                assertTrue(filters.all { it.width() >= minimum - 1 && it.height() >= minimum - 1 })
                assertTrue(filters.first().left >= shortcuts.first().left - 1)
                assertTrue(filters.last().right <= shortcuts.last().right + 1)
                click("搜索观看记录")
                click("切换为宫格视图")
                click("管理或删除播放记录")
                assertEquals(normal, bounds("收起搜索", "切换为沉浸列表", "完成管理"))
                capture(if (large) "large-active" else "active")
                click("完成管理")
                click("切换为沉浸列表")
                click("收起搜索")
                click("全部")
                assertEquals(otherFilters, bounds("未看完", "电影", "剧集"))
                assertEquals(normal, bounds("搜索观看记录", "切换为宫格视图", "管理或删除播放记录"))
            }
        }
    }

    private fun bounds(vararg labels: String): List<Rect> =
        labels.map { label -> Rect().also(awaitNode(label, clickable = true)::getBoundsInScreen) }

    private fun click(label: String) {
        assertTrue(label, awaitNode(label, clickable = true).performAction(AccessibilityNodeInfo.ACTION_CLICK))
        instrumentation.waitForIdleSync()
    }

    private fun awaitNode(
        label: String,
        clickable: Boolean = false,
    ): AccessibilityNodeInfo {
        val deadline = SystemClock.uptimeMillis() + 8000L
        while (SystemClock.uptimeMillis() < deadline) {
            val queue = ArrayDeque<AccessibilityNodeInfo>()
            instrumentation.uiAutomation.rootInActiveWindow?.let(queue::addLast)
            while (queue.isNotEmpty()) {
                val node = queue.removeFirst()
                if (node.isVisibleToUser &&
                    (node.contentDescription?.toString() == label || node.text?.toString() == label)
                ) {
                    if (!clickable) return node
                    generateSequence(
                        node,
                    ) { it.parent }.firstOrNull { it.isClickable && it.isEnabled }?.let { return it }
                }
                repeat(node.childCount) { node.getChild(it)?.let(queue::addLast) }
            }
            SystemClock.sleep(50)
        }
        throw AssertionError("Missing history action $label")
    }

    private fun capture(name: String) {
        instrumentation.waitForIdleSync()
        val image = instrumentation.uiAutomation.takeScreenshot() ?: return
        try {
            val dir = instrumentation.targetContext.getExternalFilesDir(null) ?: return
            File(
                dir,
                "history-toolbar-$name.png",
            ).outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        } finally {
            image.recycle()
        }
    }
}
