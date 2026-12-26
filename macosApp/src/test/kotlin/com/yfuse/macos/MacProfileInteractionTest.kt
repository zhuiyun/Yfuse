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
                click("添加服务器")
                find("登录并连接")
                click("媒体库")
                find("还没有可用的服务器，添加一台就能在这里浏览媒体库")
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
}
