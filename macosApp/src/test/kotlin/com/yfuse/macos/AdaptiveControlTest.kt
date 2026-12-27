package com.yfuse.macos

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.GlassSegmentedPill
import com.yfuse.core.designsystem.OverlayButtonRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.swing.Swing
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class)
class AdaptiveControlTest {
    @Test
    fun actionsRemainReadableAndIgnoreRepeatedSubmission(): Unit = runBlocking(Dispatchers.Swing) {
        for ((width, scale) in listOf(280 to 2f, 600 to 1f)) {
            val loading = mutableStateOf(false)
            val selection = mutableStateOf(0)
            var submissions = 0
            val scene = ImageComposeScene(width, 460, density = Density(1f, scale)) {
                Column {
                    GlassSegmentedPill(
                        options = listOf("频道", "订阅管理"),
                        selectedIndex = selection.value,
                        onSelect = { selection.value = it },
                        itemHorizontalPadding = 4.dp,
                    )
                    OverlayButtonRow(
                        dismissLabel = "取消",
                        confirmLabel = "登录并保存服务器",
                        onDismiss = {},
                        onConfirm = { submissions++; loading.value = true },
                        confirming = loading.value,
                    )
                }
            }
            try {
                fun nodes(n: SemanticsNode): List<SemanticsNode> = listOf(n) + n.children.flatMap(::nodes)
                fun label(text: String): SemanticsNode {
                    val node = scene.semanticsOwners.flatMap { nodes(it.unmergedRootSemanticsNode) }.first {
                        it.config.getOrNull(SemanticsProperties.Text)?.any { label -> label.text == text } == true
                    }
                    val layouts = mutableListOf<TextLayoutResult>()
                    assertTrue(node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts) == true)
                    val layout = layouts.single()
                    val last = layout.lineCount - 1
                    assertEquals(text.length, layout.getLineEnd(last, visibleEnd = true), "$width dp, $text")
                    assertFalse(layout.didOverflowHeight)
                    assertFalse(layout.isLineEllipsized(layout.lineCount - 1))
                    assertTrue(node.boundsInRoot.bottom <= 460f && node.boundsInRoot.right <= width)
                    return node
                }
                fun click(node: SemanticsNode) {
                    val center = node.boundsInRoot.center
                    scene.sendPointerEvent(PointerEventType.Press, center)
                    scene.sendPointerEvent(PointerEventType.Release, center)
                }
                scene.render(0L).close()
                click(label("订阅管理"))
                assertEquals(1, selection.value)
                val cancel = label("取消").boundsInRoot
                val save = label("登录并保存服务器")
                if (width == 280) {
                    assertTrue(save.boundsInRoot.top >= cancel.bottom)
                } else {
                    assertTrue(save.boundsInRoot.left > cancel.right && save.boundsInRoot.top < cancel.bottom)
                }
                click(save)
                Snapshot.sendApplyNotifications()
                scene.render(100_000_000L).close()
                click(label("登录并保存服务器"))
                assertEquals(1, submissions)
            } finally {
                scene.close()
            }
        }
    }
}
