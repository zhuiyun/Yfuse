package com.yfuse.macos

import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import com.yfuse.core.designsystem.ThemeMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.swing.Swing
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class)
class MacProfileInteractionTest {
    @Test
    fun profileLinksAndCollectionTabsRespondToClicks(): Unit =
        runBlocking(Dispatchers.Swing) {
            val scope = CoroutineScope(Dispatchers.Swing + SupervisorJob())
            val app = MacController(scope, smoke = true)
            app.ready = true
            app.status = ""
            app.navigate(Tab.Profile, root = true)
            val mark = loadBrandMark()
            val scene = ImageComposeScene(1190, 788) {
                DesktopHome(app, mark)
            }
            try {
                var clock = 0L
                fun frame() {
                    repeat(10) {
                        Snapshot.sendApplyNotifications()
                        clock += 90_000_000L
                        scene.render(clock).close()
                    }
                }

                fun nodes(): List<SemanticsNode> {
                    fun all(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap { all(it) }
                    return scene.semanticsOwners.flatMap { all(it.unmergedRootSemanticsNode) }
                }

                fun enterText(value: String) {
                    val field = nodes().last { it.config.getOrNull(SemanticsActions.SetText) != null }
                    assertTrue(field.config[SemanticsActions.SetText].action?.invoke(AnnotatedString(value)) == true)
                    frame()
                }

                fun find(label: String): SemanticsNode =
                    nodes().firstOrNull { node ->
                        node.config.getOrNull(SemanticsProperties.Text)?.any {
                            it.text.trim() == label || it.text.trim().startsWith("$label   ")
                        } == true || node.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true
                    } ?: error("Missing $label in ${app.tab}")

                fun click(label: String) {
                    val pos = find(label).boundsInRoot.center
                    scene.sendPointerEvent(PointerEventType.Press, pos)
                    scene.sendPointerEvent(PointerEventType.Release, pos)
                    frame()
                }

                frame()
                enterText("日历")
                find("搜索结果")
                find("追剧日历")
                enterText("")
                click("我的片单")
                assertEquals(Tab.Lists, app.tab)
                find("想看什么，先记在这里")
                click("收藏")
                find("还没有收藏")
                click("历史")
                find("还没有观看记录")
                click("返回")
                assertEquals(Tab.Profile, app.tab)
                click("观影统计")
                assertEquals(Tab.Stats, app.tab)
                find("观影日历")
                click("返回")
                click("外观与交互")
                click("浅色")
                assertEquals(ThemeMode.Light, app.themeMode)
                find("浅色外观")
                click("深色")
                assertEquals(ThemeMode.Dark, app.themeMode)
                click("返回")
                click("服务器")
                assertEquals(Tab.Servers, app.tab)
                click("打开链接")
                find("视频链接")
                click("关闭")
                click("添加服务器")
                find("登录并连接")
                click("关闭")
                click("媒体库")
                find("连接你的媒体库")
                find("添加服务器后，就能在这里浏览影片和剧集。")
                click("添加服务器")
                find("登录并连接")
                click("关闭")
                click("观看")
                click("打开链接")
                find("视频链接")
                enterText("file:///invalid")
                find("只支持 http:// 或 https:// 开头的链接")
                click("取消")
                click("追剧日历")
                assertEquals(Tab.Calendar, app.tab)
                click("返回")
                click("发现")
                assertEquals(Tab.Discover, app.tab)
                click("搜索")
                assertEquals(Tab.Search, app.tab)
            } finally {
                scene.close()
                assertTrue(app.shutdown())
                scope.cancel()
            }
        }

    @Test
    fun renderVisualAuditScreensWhenRequested(): Unit =
        runBlocking(Dispatchers.Swing) {
            val targetDir = System.getProperty("yfuse.uiEvidence")?.let { java.io.File(it) } ?: return@runBlocking
            targetDir.mkdirs()
            val scope = CoroutineScope(Dispatchers.Swing + SupervisorJob())
            val app = MacController(scope, smoke = true)
            app.ready = true
            app.status = ""
            val server = MacServerConfig(
                id = "srv-demo",
                name = "Living Room Emby",
                baseUrl = "https://emby.local:8920",
                username = "alex",
                userId = "u1",
                serverKind = "Emby",
                movies = 148,
                series = 36,
            )
            val movies = listOf(
                MacMediaItem("m1", server.id, "沙丘：第二部", "Movie", 2024, "保罗·厄崔迪与弗雷曼人踏上复仇与命运之路，在广袤沙漠中掀起星际史诗风暴。", durationMs = 9960_000, positionMs = 4200_000, playedPercentage = 42.0),
                MacMediaItem("m2", server.id, "星际穿越", "Movie", 2014, "穿越虫洞，寻找人类新家园。", durationMs = 10140_000, played = true),
                MacMediaItem("m3", server.id, "银翼杀手 2049", "Movie", 2017, "新一代银翼杀手揭开埋藏三十年的秘密。", durationMs = 9840_000),
                MacMediaItem("m4", server.id, "奥本海默", "Movie", 2023, "原子弹之父的科学与道德风暴。", durationMs = 10800_000),
                MacMediaItem("m5", server.id, "头号玩家", "Movie", 2018, "绿洲虚拟世界里的彩蛋竞逐。", durationMs = 8400_000),
                MacMediaItem("m6", server.id, "瞬息全宇宙", "Movie", 2022, "平行宇宙中的亲情与和解。", durationMs = 8340_000, played = true),
            )
            val history = listOf(
                movies[0].history().copy(progressPercent = 42.0, updatedAtEpochMs = System.currentTimeMillis()),
                movies[1].history().copy(progressPercent = 100.0, completed = true, updatedAtEpochMs = System.currentTimeMillis() - 3600_000),
            )
            app.change {
                it.copy(
                    servers = listOf(server),
                    activeServerId = server.id,
                    history = history,
                    favorites = listOf(movies[0], movies[2]),
                )
            }
            app.items = movies
            app.total = movies.size
            app.navigate(Tab.Library, root = true)
            val mark = loadBrandMark()
            val scene = ImageComposeScene(1280, 820) {
                DesktopHome(app, mark)
            }
            try {
                var clock = 0L
                fun snap(name: String) {
                    repeat(8) {
                        Snapshot.sendApplyNotifications()
                        clock += 60_000_000L
                        scene.render(clock).close()
                    }
                    scene.render(clock).use { img ->
                        java.io.File(targetDir, "$name.png").writeBytes(checkNotNull(img.encodeToData()).bytes)
                    }
                }
                snap("mac-library-dark")
                app.show(movies[0])
                snap("mac-detail-dark")
                app.show(null)
                app.navigate(Tab.Playback)
                snap("mac-playback-hdr-dark")
                app.navigate(Tab.Account)
                snap("mac-account-dark")
                app.navigate(Tab.Diagnostics)
                snap("mac-diagnostics-dark")
                app.themeMode = ThemeMode.Light
                app.navigate(Tab.Account)
                snap("mac-account-light")
                app.navigate(Tab.Library, root = true)
                snap("mac-library-light")
            } finally {
                scene.close()
                assertTrue(app.shutdown())
                scope.cancel()
            }
        }
}
