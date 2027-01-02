package com.yfuse.macos

import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.ThemeMode
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.swing.Swing
import kotlin.test.Test
import kotlin.test.assertTrue

/** Exercise every desktop destination with local fixtures, without starting network or keychain services. */
@OptIn(ExperimentalComposeUiApi::class)
class PageMatrixTest {
    @Test
    fun renderAllDestinations(): Unit = runBlocking(Dispatchers.Swing) {
        val capture = System.getenv("YFUSE_PAGE_CAPTURE")?.let { File(it).apply { mkdirs() } }
        val mark = loadBrandMark()
        for ((width, height, scale) in listOf(Triple(900, 630, 1.4f), Triple(1280, 800, 1f))) {
            val scope = CoroutineScope(Dispatchers.Swing + SupervisorJob())
            val app = MacController(scope, smoke = true)
            app.ready = true
            app.status = ""
            app.themeMode = if (width == 900) ThemeMode.Light else ThemeMode.Dark
            app.accessibility = app.accessibility.copy(reduceMotion = width == 900, reduceMotionByUser = width == 900)
            // Include different native title heights, even when running without AppKit.
            val titleInset = if (width == 900) 36.dp else 28.dp
            val scene = ImageComposeScene(width, height, density = Density(1f, scale)) {
                DesktopHome(app, mark, titleInset = titleInset)
            }
            try {
                var time = 0L
                fun nodes(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::nodes)
                fun frame(name: String) {
                    repeat(6) {
                        Snapshot.sendApplyNotifications()
                        time += 120_000_000L
                        scene.render(time).close()
                    }
                    val visible = scene.semanticsOwners.flatMap { nodes(it.unmergedRootSemanticsNode) }
                        .filter { it.boundsInRoot.width > 0 && it.boundsInRoot.height > 0 }
                    val texts = visible.flatMap { node ->
                        node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
                    }
                    assertTrue(texts.size > 1, "Missing content on $name at $width")
                    if (name == app.tab.name) {
                        val top = visible.filter { it.config.contains(SemanticsProperties.Text) }.minOf { it.boundsInRoot.top }
                        assertTrue(top >= titleInset.value, "Content overlaps native title on $name at $width (top=$top)")
                    }
                    if (app.tab !in settingsPages) {
                        val title = if (app.tab == Tab.Home) "我的首页" else app.tab.label
                        if (app.tab == Tab.Home) assertTrue("编辑" in texts, "Missing home editor at $width")
                        assertTrue(visible.any { node ->
                            node.config.contains(SemanticsProperties.Heading) &&
                                (node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == title } == true ||
                                    (app.tab == Tab.Search && node.config.getOrNull(SemanticsProperties.ContentDescription)?.contains("搜索") == true))
                        }, "Missing page heading on $name at $width")
                    }
                    if (app.tab == Tab.Search) {
                        assertTrue(visible.any { it.config.contains(androidx.compose.ui.semantics.SemanticsActions.SetText) })
                    }
                    if (name == "resume-detail") {
                        assertTrue("S2E9" in texts, "Last watched episode not visible at $width")
                    }
                    if (name == "series-detail") {
                        // The episode badge and title must both be visible in the same first episode row.
                        val row = visible.single { node ->
                            node.config.getOrNull(SemanticsProperties.TestTag) == "episode-${app.episodes.first().key}"
                        }
                        val labels = nodes(row).filter {
                            it.boundsInRoot.width > 0 && it.boundsInRoot.height > 0
                        }.flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { text -> text.text } }
                        if (width == 1280) assertTrue(row.boundsInRoot.left > width * .42f, "Detail covered library")
                        assertTrue("S1E1" in labels, "Missing first episode number")
                        assertTrue(labels.any { "最后一位乘客" in it }, "Missing first episode title")
                    }
                    if (capture != null) scene.render(time).use {
                        File(capture, "$width-$name.png").writeBytes(checkNotNull(it.encodeToData()).bytes)
                    }
                }
                for (tab in Tab.entries) {
                    app.tab = tab
                    frame(tab.name)
                }
                val sample = MacMediaItem(
                    "example", "fixture", "穿越星云的最后一班列车 · 超长片名与字幕适配测试",
                    year = 2026, overview = "穿过群山和海洋，列车在日出前抵达终点。".repeat(6),
                )
                app.items = List(8) { sample.copy(id = it.toString()) }
                for (tab in listOf(Tab.Home, Tab.Library, Tab.Search, Tab.Discover)) {
                    app.tab = tab
                    frame("content-$tab")
                }
                app.tab = Tab.Library
                app.detail = sample.copy(type = "Series")
                app.episodes = List(12) {
                    sample.copy(
                        id = "episode-$it", type = "Episode", season = 1, episode = it + 1,
                        title = "${sample.title} · 夜色中出发的列车与最后一位乘客",
                    )
                }
                frame("series-detail")
                app.episodes = app.episodes + app.episodes.map { it.copy(id = "second-${it.id}", season = 2) }
                app.change { it.copy(history = listOf(app.episodes[20].history())) }
                frame("resume-detail")
                app.detail = null
                app.episodes = emptyList()
                app.tab = Tab.Servers
                app.openForm = true
                frame("add-server")
            } finally {
                scene.close()
                scope.cancel()
            }
        }
    }
}
