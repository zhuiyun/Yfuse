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
import java.io.File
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
class ProfileInteractionTest {
    @Test
    fun profileLinksAndCollectionTabsRespondToClicks(): Unit = runBlocking(Dispatchers.Swing) {
        // Layout, timers and mouse events must all use the same thread as a desktop window.
        val scope = CoroutineScope(Dispatchers.Swing + SupervisorJob())
        // Do not call start or use a real server. The test never loads a snapshot or signs in.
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

            fun capture(name: String) {
                val target = System.getProperty("yfuse.uiEvidence")?.let(::File) ?: return
                target.mkdirs()
                scene.render(clock).use { image ->
                    File(target, "$name.png").writeBytes(checkNotNull(image.encodeToData()).bytes)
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

            fun edit(label: String, value: String) {
                val field = nodes().single { node ->
                    node.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true &&
                        node.config.contains(SemanticsActions.SetText)
                }
                assertTrue(field.config[SemanticsActions.SetText].action?.invoke(AnnotatedString(value)) == true)
                frame()
            }

            fun checkEnabled(label: String, expected: Boolean) {
                val button = nodes().single { it.config.getOrNull(SemanticsActions.OnClick)?.label == label }
                assertEquals(expected, !button.config.contains(SemanticsProperties.Disabled), label)
            }

            fun find(label: String): SemanticsNode {
                return nodes().firstOrNull { node ->
                    node.config.getOrNull(SemanticsProperties.Text)?.any {
                        it.text.trim() == label || it.text.trim().startsWith("$label   ")
                    } == true || node.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true
                } ?: error("Missing $label in ${app.tab}")
            }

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
            app.navigate(Tab.Playback)
            frame()
            click("默认倍速")
            click("1.25×")
            assertEquals(1.25f, app.data.playbackSpeed)
            click("自动播放下一集")
            assertTrue(app.data.autoNext)
            click("返回")
            click("账号与同步")
            assertEquals(Tab.Account, app.tab)
            find("登录 Yfuse 账号")
            click("加密说明")
            find("关闭")
            click("关闭")
            click("没有账号？创建一个")
            find("创建 Yfuse 账号")
            find("邀请码")
            click("已有账号？去登录")
            find("登录 Yfuse 账号")
            click("返回")
            assertEquals(Tab.Profile, app.tab)
            click("我的片单")
            assertEquals(Tab.Lists, app.tab)
            find("想看什么，先记在这里")
            capture("watch-later")
            click("收藏")
            find("还没有收藏")
            capture("favorites")
            click("历史")
            find("还没有观看记录")
            capture("history")
            click("搜索片单")
            find("搜索历史")
            capture("search")
            enterText("不存在的影片")
            find("没有找到相关影片")
            click("收起搜索")
            find("还没有观看记录")
            click("返回")
            assertEquals(Tab.Profile, app.tab)
            capture("back")
            click("观影统计")
            assertEquals(Tab.Stats, app.tab)
            find("观影日历")
            click("全部")
            find("全部时间 · 观看时长")
            click("观看历史")
            find("观影日历")
            capture("viewing-history")
            click("返回")
            click("外观与交互")
            click("浅色")
            assertEquals(ThemeMode.Light, app.themeMode)
            find("浅色外观")
            click("深色")
            assertEquals(ThemeMode.Dark, app.themeMode)
            click("显示评分角标")
            assertTrue(!app.posterRatingBadge)
            click("显示评分角标")
            scene.sendPointerEvent(
                PointerEventType.Scroll, androidx.compose.ui.geometry.Offset(820f, 525f),
                scrollDelta = androidx.compose.ui.geometry.Offset(0f, 12f),
            )
            frame()
            click("紧凑")
            assertEquals(125, app.posterWidth)
            click("降低透明度")
            assertTrue(app.accessibility.reduceTransparency)
            click("降低透明度")
            scene.sendPointerEvent(
                PointerEventType.Scroll, androidx.compose.ui.geometry.Offset(820f, 525f),
                scrollDelta = androidx.compose.ui.geometry.Offset(0f, 40f),
            )
            frame()
            assertTrue(find("大号文字").boundsInRoot.height > 0f, "Large text must be reachable after scrolling")
            click("大号文字")
            assertTrue(app.accessibility.largeText)
            capture("large-text")
            click("大号文字")
            click("返回")
            click("服务器")
            assertEquals(Tab.Servers, app.tab)
            click("添加服务器")
            find("登录并连接")
            capture("add-server")
            checkEnabled("登录并连接", false)
            edit("用户名", "tester")
            edit("服务器地址", "https://")
            checkEnabled("登录并连接", false)
            edit("服务器地址", "https://media.example.org/emby")
            checkEnabled("登录并连接", true)
            edit("服务器地址", "http://media.example.org")
            checkEnabled("登录并连接", false)
            click("我信任此网络并允许 HTTP 连接")
            checkEnabled("登录并连接", true)
            edit("服务器地址", "http://other.example.org")
            checkEnabled("登录并连接", false)
            click("显示密码")
            find("隐藏密码")
            click("隐藏密码")
            capture("http-confirmation")
            click("关闭")
            click("媒体库")
            find("连接你的媒体库")
            find("添加 Emby 或 Jellyfin 服务器后，在这里浏览影片和剧集。")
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
            click("追剧管理")
            checkEnabled("添加", false)
            edit("剧集名称", "长夜列车")
            edit("播出日期", "2027-02-29")
            checkEnabled("添加", false)
            capture("invalid-date")
            edit("播出日期", "2028-02-29")
            checkEnabled("添加", true)
            edit("集数", "  ")
            checkEnabled("添加", false)
            edit("集数", "S01E02")
            checkEnabled("添加", true)
            click("添加")
            find("长夜列车 · S01E02")
            click("返回")
            click("发现")
            assertEquals(Tab.Discover, app.tab)
            click("搜索")
            assertEquals(Tab.Search, app.tab)
            app.change { snapshot ->
                snapshot.copy(watchlist = smokeMedia().take(2), favorites = smokeMedia().take(3))
            }
            click("我的")
            click("我的片单")
            find("播放检查 · 第 1 部")
            click("收藏")
            click("搜索片单")
            enterText("第 3 部")
            find("播放检查 · 第 3 部")
            assertTrue(nodes().none { node ->
                node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == "播放检查 · 第 1 部" } == true
            })
            capture("filtered")
        } finally {
            scene.close()
            assertTrue(app.shutdown())
            scope.cancel()
        }
    }
}
