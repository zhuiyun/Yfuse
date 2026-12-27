package com.yfuse.macos

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.AppIcons
import com.yfuse.core.designsystem.SettingRow
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.swing.Swing
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class)
class SettingRowLayoutTest {
    @Test
    fun keepsThemeAndDescriptionReadable(): Unit = runBlocking(Dispatchers.Swing) {
        for ((width, scale) in listOf(280 to 2f, 320 to 1.6f, 600 to 1f, 960 to 1f)) {
            var clicks = 0
            val description = "已保存所选风格，限制解除后生效"
            val scene = ImageComposeScene(width, 300, density = Density(1f, scale)) {
                Column(Modifier.fillMaxSize().background(Color.White)) {
                    SettingRow(
                        title = "动效主题",
                        supporting = description,
                        icon = AppIcons.Movie,
                        trailingLabel = "经典",
                        onClick = { clicks++ },
                        embedded = true,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 11.dp),
                    )
                }
            }
            try {
                scene.render(0L).use { image ->
                    System.getenv("YFUSE_ROW_CAPTURE")?.let {
                        File(it, "row-$width.png").writeBytes(checkNotNull(image.encodeToData()).bytes)
                    }
                }
                fun all(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::all)
                val nodes = scene.semanticsOwners.flatMap { all(it.unmergedRootSemanticsNode) }
                fun textNode(label: String) = nodes.first { node ->
                    node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true
                }
                val title = textNode("动效主题").boundsInRoot
                val hint = textNode(description).boundsInRoot
                val action = textNode("经典").boundsInRoot
                val layouts = mutableListOf<TextLayoutResult>()
                val read = textNode(description).config[SemanticsActions.GetTextLayoutResult]
                assertTrue(read.action?.invoke(layouts) == true)
                val result = layouts.single()
                val last = result.lineCount - 1
                assertTrue(!result.isLineEllipsized(last), "Description ellipsized at width $width")
                assertEquals(description.length, result.getLineEnd(last, visibleEnd = true))
                assertTrue(hint.bottom <= 300f && action.bottom <= 300f)
                scene.sendPointerEvent(PointerEventType.Press, action.center)
                scene.sendPointerEvent(PointerEventType.Release, action.center)
                assertEquals(1, clicks)
                assertTrue(hint.top >= title.bottom)
                if (width == 280) {
                    assertTrue(action.top >= hint.bottom)
                    assertEquals(title.left, action.left)
                } else {
                    assertTrue(action.left > hint.right && action.top < hint.bottom)
                }
            } finally {
                scene.close()
            }
        }
    }
}
