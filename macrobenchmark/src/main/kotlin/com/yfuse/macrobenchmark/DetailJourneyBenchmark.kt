package com.yfuse.macrobenchmark

import androidx.benchmark.macro.BaselineProfileMode
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.regex.Pattern
import kotlin.math.abs

/** 详情 opened from a grid poster and pulled back into it (跟手返回). Needs a signed-in server. */
@LargeTest
@RunWith(AndroidJUnit4::class)
class DetailJourneyBenchmark {
    @get:Rule
    val benchmarkRule = MacrobenchmarkRule()

    @Test
    fun pullDownBack() =
        benchmarkRule.measureRepeated(
            packageName = TARGET_PACKAGE,
            metrics = listOf(FrameTimingMetric()),
            compilationMode = CompilationMode.Partial(BaselineProfileMode.Disable, warmupIterations = 3),
            iterations = 5,
            setupBlock = {
                killProcess()
                openLibraryGrid()
            },
            measureBlock = { detailPullBackJourney() },
        )

    @Test
    fun compareSourcesAndReturnToPoster() =
        benchmarkRule.measureRepeated(
            packageName = TARGET_PACKAGE,
            metrics = listOf(FrameTimingMetric()),
            compilationMode = CompilationMode.Partial(BaselineProfileMode.Disable, warmupIterations = 3),
            iterations = 5,
            setupBlock = {
                killProcess()
                openLibraryGrid()
            },
            measureBlock = { compareSourcesJourney() },
        )
}

private val sourceCount = By.text(Pattern.compile("全部 · [0-9]+"))
private val availableSourceCount = By.text(Pattern.compile("全部 · [1-9][0-9]*"))
private val dialogSummary = By.textContains("个媒体库有这个片子")
private val namedPoster = By.desc(Pattern.compile(".+"))

private fun UiObject2.posterLabel(): String? =
    contentDescription?.takeIf { it.isNotBlank() } ?: findObject(namedPoster)?.contentDescription

private fun MacrobenchmarkScope.compareSourcesJourney() {
    val gridCount = awaitObject(GRID_COUNT, SERVER_CONTENT_TIMEOUT_MS, "媒体库计数未显示").text
    assumeTrue("此场景需要影片库", gridCount?.endsWith(" 部") == true)
    (libraryGrid() ?: failOnScreen("媒体库网格未显示")).scroll(Direction.DOWN, 0.75f)
    device.waitForIdle()
    val grid = libraryGrid() ?: failOnScreen("滚动后媒体库网格消失")
    val gridBounds = grid.visibleBounds
    // Pick a poster in the middle, below the floating toolbar. Caption settings may hide its Text.
    val poster =
        grid.children
            .filter { it.isClickable && it.posterLabel() != null }
            .minByOrNull { abs(it.visibleBounds.centerY() - gridBounds.centerY()) }
            ?: failOnScreen("没有带作品名的可点击海报")
    val title = checkNotNull(poster.posterLabel())
    val bounds = poster.visibleBounds
    poster.click()
    awaitObject(DETAIL_PLAY, SERVER_CONTENT_TIMEOUT_MS, "点击海报后详情未打开")
    findSourceSection()

    // A resolved empty comparison is a data precondition. A missing header, stalled lookup or
    // network error is a failed journey, not a successful frame sample.
    if (!device.wait(Until.hasObject(availableSourceCount), SERVER_CONTENT_TIMEOUT_MS)) {
        assumeTrue("所选作品没有可用来源", !device.hasObject(By.text("暂未找到可比较的版本，点击重试")))
        failOnScreen("来源查找未完成")
    }
    openComparison()
    val play = By.text("播放此版本")
    if (!device.hasObject(play)) {
        awaitObject(By.clazz("android.widget.RadioButton"), SERVER_CONTENT_TIMEOUT_MS, "无可选来源行").click()
    }
    val action = awaitObject(play, SERVER_CONTENT_TIMEOUT_MS, "选中版本后缺少播放操作")
    assertOnScreen("播放此版本不可用", action.isEnabled)

    awaitObject(By.desc("关闭"), SERVER_CONTENT_TIMEOUT_MS, "资源比较缺少关闭操作").click()
    assertOnScreen("关闭后仍显示资源比较弹窗", device.wait(Until.gone(dialogSummary), SERVER_CONTENT_TIMEOUT_MS))
    openComparison()
    awaitObject(play, SERVER_CONTENT_TIMEOUT_MS, "重新打开时丢失已选版本").click()
    val player = By.desc("播放画面")
    awaitObject(player, SERVER_CONTENT_TIMEOUT_MS, "播放此版本未进入播放器")
    device.pressBack()
    assertOnScreen("播放器未关闭", device.wait(Until.gone(player), SERVER_CONTENT_TIMEOUT_MS))
    awaitObject(DETAIL_PLAY, SERVER_CONTENT_TIMEOUT_MS, "退出播放器后未回到详情")
    assertOnScreen("播放后来源弹窗仍然打开", !device.hasObject(dialogSummary))
    device.pressBack()
    val returnedCount = awaitObject(GRID_COUNT, SERVER_CONTENT_TIMEOUT_MS, "未返回网格").text
    assertOnScreen("返回后媒体库不一致", returnedCount == gridCount)
    device.waitForIdle()
    val restored =
        libraryGrid()?.children.orEmpty().any { node ->
            node.isClickable &&
                node.posterLabel() == title &&
                abs(node.visibleBounds.top - bounds.top) <= 2 &&
                abs(node.visibleBounds.left - bounds.left) <= 2
        }
    assertOnScreen("返回网格后未恢复原海报及位置", restored)
}

private fun MacrobenchmarkScope.findSourceSection() {
    repeat(12) {
        if (device.hasObject(By.text("资源比较")) && device.hasObject(sourceCount)) return
        val x = device.displayWidth / 2
        device.swipe(x, device.displayHeight * 3 / 4, x, device.displayHeight * 2 / 5, 45)
        device.waitForIdle()
    }
    failOnScreen("详情中未找到资源比较入口")
}

private fun MacrobenchmarkScope.openComparison() {
    val heading = awaitObject(By.text("资源比较"), SERVER_CONTENT_TIMEOUT_MS, "找不到资源比较区")
    val count =
        device
            .findObjects(availableSourceCount)
            .minByOrNull { abs(it.visibleBounds.centerY() - heading.visibleBounds.centerY()) }
            ?: failOnScreen("资源比较没有可用版本入口")
    val headingBounds = heading.visibleBounds
    assertOnScreen(
        "来源计数不在资源比较标题行内",
        abs(count.visibleBounds.centerY() - headingBounds.centerY()) <= headingBounds.height(),
    )
    count.click()
    awaitObject(dialogSummary, SERVER_CONTENT_TIMEOUT_MS, "未打开资源比较弹窗")
}

/**
 * Five times: open the first poster's 详情, then pull the page down from near its top. The pull
 * commits past 0.3 of an extent 0.45 of the page high, so half the screen is well past it.
 */
internal fun MacrobenchmarkScope.detailPullBackJourney() {
    val x = device.displayWidth / 2
    repeat(5) {
        openFirstDetail()
        device.waitForIdle()
        device.swipe(x, (device.displayHeight * 0.3f).toInt(), x, (device.displayHeight * 0.8f).toInt(), 50)
        assertOnScreen("跟手返回 did not leave 详情", device.wait(Until.gone(DETAIL_PLAY), SERVER_CONTENT_TIMEOUT_MS))
        assertOnScreen(
            "跟手返回 did not land on the grid",
            device.wait(Until.hasObject(GRID_COUNT), SERVER_CONTENT_TIMEOUT_MS),
        )
        device.waitForIdle()
    }
}
