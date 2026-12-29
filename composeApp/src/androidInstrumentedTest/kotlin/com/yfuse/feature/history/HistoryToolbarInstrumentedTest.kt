package com.yfuse.feature.history

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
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
import com.yfuse.awaitInputFrame
import com.yfuse.core.data.ServerHealth
import com.yfuse.core.data.ServerHealthStatus
import com.yfuse.core.data.ServerStats
import com.yfuse.core.designsystem.Dimens
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.MinTouchTarget
import com.yfuse.core.designsystem.YfuseTheme
import com.yfuse.core.model.SavedServer
import com.yfuse.core.personal.PersonalCollection
import com.yfuse.core.personal.PersonalEntry
import com.yfuse.core.personal.PersonalMediaRef
import com.yfuse.core.personal.PersonalStamp
import com.yfuse.feature.profile.SettingsPage
import com.yfuse.feature.servers.ServerCard
import com.yfuse.feature.servers.ServerMenuState
import com.yfuse.feature.servers.ServerListFilter
import com.yfuse.feature.servers.ServersHeader
import com.yfuse.feature.servers.SourceChoice
import com.yfuse.feature.servers.SourceOptions
import com.yfuse.feature.servers.SourceShortcuts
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
                                        itemSpacing = Dimens.space.md,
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
                                        item { HistoryDateHeader(HistoryTimeBucket.Today, 2, true) }
                                        item { SampleHistory(grid, managing) }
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
                val play = bounds("继续播放雪国列车").single()
                assertTrue(play.width() >= minimum - 1 && play.height() >= minimum - 1)
                click("未看完")
                val filters = bounds("全部") + otherFilters
                assertTrue(filters.zipWithNext().all { (a, b) -> abs(a.width() - b.width()) <= 1 })
                assertTrue(filters.all { it.width() >= minimum - 1 && it.height() >= minimum - 1 })
                assertTrue(filters.first().left >= shortcuts.first().left - 1)
                assertTrue(filters.last().right <= shortcuts.last().right + 1)
                // Wait for each new accessibility state before invoking a second action.
                // The main thread can be idle before Compose delivers the next frame.
                click("切换为宫格视图", "切换为沉浸列表")
                assertEquals(normal, bounds("搜索观看记录", "切换为沉浸列表", "管理或删除播放记录"))
                capture(if (large) "grid-large" else "grid")
                click("搜索观看记录", "收起搜索")
                click("管理或删除播放记录", "完成管理")
                assertEquals(normal, bounds("收起搜索", "切换为沉浸列表", "完成管理"))
                capture(if (large) "large-active" else "active")
                click("完成管理", "管理或删除播放记录")
                click("收起搜索", "搜索观看记录")
                click("切换为沉浸列表", "切换为宫格视图")
                click("全部")
                assertEquals(otherFilters, bounds("未看完", "电影", "剧集"))
                assertEquals(normal, bounds("搜索观看记录", "切换为宫格视图", "管理或删除播放记录"))
            }
        }
    }

    private val sample = SavedServer("a", "https://example.test", "折纸", "u", "viewer", "")
    private val second = sample.copy(id = "b", serverName = "家庭影院", userName = "viewer-with-a-long-account-name")

    private fun sampleRow(
        title: String,
        position: Long,
        duration: Long,
        episode: Boolean,
    ) = PlaybackHistoryRow(
        PersonalEntry(
            "default",
            PersonalCollection.History,
            PersonalMediaRef(
                if (episode) "tmdb:7/s1e1" else "tmdb:8",
                title,
                if (episode) "Episode" else "Movie",
                serverId = "a",
            ),
            PersonalStamp(1L, "device"),
            watchedAtEpochMs = System.currentTimeMillis() - 900_000L,
            positionMs = position,
            durationMs = duration,
        ),
        null,
        sample,
    )

    @Composable
    private fun SampleHistory(
        grid: Boolean,
        editing: Boolean,
    ) {
        val rows =
            remember {
                listOf(
                    sampleRow("雪国列车", 8_000L, 7_580_000L, false),
                    sampleRow("江湖夜雨十年灯", 275_000L, 2_296_000L, true),
                )
            }
        if (grid) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = Dimens.pageHorizontal),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                rows.forEach { row ->
                    PlaybackHistoryGridTile(
                        row,
                        remember { PlaybackHistoryPosterState() },
                        null,
                        editMode = editing,
                        featured =
                            row == rows.first(),
                        onContinue = {},
                        onDelete = {},
                        onOpen = {},
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                rows.forEach { row ->
                    PlaybackHistoryRichRowCard(
                        row,
                        remember { PlaybackHistoryPosterState() },
                        null,
                        editMode = editing,
                        featured =
                            row == rows.first(),
                        onContinue = {},
                        onDelete = {},
                        onOpen = {},
                    )
                }
            }
        }
    }

    @Test(timeout = 90_000L)
    fun servers_keep_actions_aligned_and_sources_available_below_cards() {
        launchMainActivityForInput().use { scenario ->
            for (large in listOf(false, true)) {
                var choice: SourceChoice? = null
                scenario.onActivity { activity ->
                    activity.setContent {
                        val density = LocalDensity.current
                        CompositionLocalProvider(
                            LocalDensity provides Density(density.density, if (large) 1.3f else 1f),
                        ) {
                            YfuseTheme(dark = large) {
                                Box(
                                    Modifier.fillMaxSize().background(LocalPalette.current.background),
                                    contentAlignment = Alignment.TopCenter,
                                ) {
                                    SampleServers(large) { choice = it }
                                }
                            }
                        }
                    }
                }
                val buttons = bounds("筛选与排序", "添加来源")
                assertEquals(buttons[0].height(), buttons[1].height())
                assertTrue(abs(buttons[0].centerY() - buttons[1].centerY()) <= 1)
                val shortcuts = bounds("IPTV", "Wi-Fi 导入", "NAS / 网盘")
                assertTrue(shortcuts.zipWithNext().all { (a, b) -> !Rect.intersects(a, b) })
                capture(if (large) "servers-large" else "servers")
                click("NAS / 网盘")
                assertEquals(SourceChoice.Share, choice)
                click("添加来源", "添加服务器")
                capture(if (large) "source-options-large" else "source-options")
                click("添加服务器")
                assertEquals(SourceChoice.Server, choice)
            }
        }
    }

    @Composable
    private fun SampleServers(
        large: Boolean,
        choose: (SourceChoice) -> Unit,
    ) {
        var adding by remember(large) { mutableStateOf(false) }
        Column(
            Modifier
                .width(
                    if (large) 320.dp else 360.dp,
                ).statusBarsPadding()
                .padding(horizontal = Dimens.pageHorizontal)
                .padding(top = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ServersHeader(true, { adding = true }, false, {}, ServerListFilter(), onFilter = {})
            if (adding) {
                SourceOptions(choose)
            } else {
                if (large) {
                    SampleCard(true, false)
                    SampleCard(false, false)
                } else {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        SampleCard(true, true, Modifier.weight(1f))
                        SampleCard(false, true, Modifier.weight(1f))
                    }
                }
                SourceShortcuts(choose)
            }
        }
    }

    @Composable
    private fun SampleCard(
        current: Boolean,
        grid: Boolean,
        modifier: Modifier = Modifier,
    ) {
        ServerCard(
            if (current) sample else second,
            current,
            ServerHealth(ServerHealthStatus.Healthy, if (current) 229L else 786L),
            false,
            ServerStats(if (current) 20_000 else 37_664, 1585, 1L),
            if (current) "17 分钟前" else "1 个月前",
            false,
            {},
            remember { ServerMenuState() },
            modifier,
            grid,
        )
    }

    private fun bounds(vararg labels: String): List<Rect> =
        labels.map { label -> Rect().also(awaitNode(label, clickable = true)::getBoundsInScreen) }

    private fun click(
        label: String,
        expectedLabel: String? = null,
    ) {
        assertTrue(label, awaitNode(label, clickable = true).performAction(AccessibilityNodeInfo.ACTION_CLICK))
        awaitInputFrame()
        if (expectedLabel != null) awaitNode(expectedLabel, clickable = true)
    }

    private fun awaitNode(
        label: String,
        clickable: Boolean = false,
    ): AccessibilityNodeInfo {
        val deadline = SystemClock.uptimeMillis() + 8000L
        val automation = instrumentation.uiAutomation
        val visibleLabels = mutableSetOf<String>()
        while (SystemClock.uptimeMillis() < deadline) {
            // Replacing a lazy row with the grid invalidates virtual children. The service can
            // keep the previous button descriptions even after the new frame is on screen.
            if (Build.VERSION.SDK_INT >= 34) automation.clearCache()
            visibleLabels.clear()
            val queue = ArrayDeque<AccessibilityNodeInfo>()
            automation.rootInActiveWindow?.let(queue::addLast)
            while (queue.isNotEmpty()) {
                val node = queue.removeFirst()
                if (Build.VERSION.SDK_INT < 34 && !node.refresh()) continue
                if (node.isVisibleToUser) node.contentDescription?.let { visibleLabels.add(it.toString()) }
                if (node.isVisibleToUser &&
                    (
                        node.contentDescription?.toString() == label ||
                            node.actionList.any {
                                it.id == AccessibilityNodeInfo.ACTION_CLICK &&
                                    it.label?.toString() == label
                            } ||
                            node.text
                                ?.toString()
                                ?.lineSequence()
                                ?.any { it.trim() == label || it.startsWith("$label,") } == true
                    )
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
        capture("missing-action")
        throw AssertionError("Missing action $label. Visible descriptions $visibleLabels")
    }

    private fun capture(name: String) {
        awaitInputFrame()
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
