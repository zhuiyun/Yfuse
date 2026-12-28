package com.yfuse.feature.personal

import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.yfuse.awaitInputFrame
import com.yfuse.core.designsystem.OfficialNavDisplay
import com.yfuse.core.designsystem.ThemeText
import com.yfuse.core.designsystem.YfuseTheme
import com.yfuse.launchMainActivityForInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicInteger

/** Real pointer presses retain the animated feedback which accessibility-only clicks bypass. */
@RunWith(AndroidJUnit4::class)
class PersonalSearchNavigationInstrumentedTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test(timeout = 120_000L)
    fun repeated_search_collapse_keeps_the_current_list_and_back_returns_one_level() {
        val pages = mutableStateOf(listOf("profile", "personal"))
        val backCalls = AtomicInteger()
        val popPage = {
            backCalls.incrementAndGet()
            pages.value = pages.value.dropLast(1)
        }
        launchMainActivityForInput().use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    // Use the normal animated theme, including press feedback and particles.
                    YfuseTheme(dark = true) {
                        OfficialNavDisplay(
                            backStack = pages.value,
                            onBack = popPage,
                            contentKey = { it },
                        ) { page ->
                            if (page == "personal") {
                                PersonalContentScreen(
                                    state = PersonalCenterState(),
                                    onIntent = {},
                                    servers = emptyList(),
                                    onBack = popPage,
                                    onOpenMedia = {},
                                    onBrowse = null,
                                    initialTab = PersonalCenterTab.WatchLater,
                                    onSwipeable = {},
                                )
                            } else {
                                Box(Modifier.fillMaxSize()) { ThemeText("片单返回后的个人页") }
                            }
                        }
                    }
                }
            }
            for ((tab, empty) in listOf(
                "想看" to "想看什么，先记在这里",
                "收藏" to "还没有收藏",
                "历史" to "还没有观看记录",
            )) {
                tap("$tab，0 项")
                repeat(3) {
                    tap("搜索片单")
                    await("Search opened on $tab") { node("收起搜索") != null && node(empty) != null }
                    tap("收起搜索")
                    // The release crash happened here, before the subsequent Back command.
                    await("Search collapsed without leaving $tab") { node("搜索片单") != null && node(empty) != null }
                    assertTrue("Search remained open", node("收起搜索") == null)
                }
            }
            instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
            // During predictive back the parent is drawn before navigation commits. Wait for
            // the model as well as the visible page, then verify a single callback on Main.
            await("Back commits the personal route and shows its parent") {
                var committed = false
                scenario.onActivity { committed = pages.value == listOf("profile") }
                committed && node("片单返回后的个人页") != null && node("搜索片单") == null
            }
            awaitInputFrame()
            scenario.onActivity {
                assertEquals("Back callback count", 1, backCalls.get())
                assertEquals("Back stack after one press", listOf("profile"), pages.value)
            }
        }
    }

    private fun tap(label: String) {
        val bounds = Rect()
        // The search icon slides during disclosure. A stale node or an in-flight hit box can
        // still point to the old tab. Send the real pointer press once two frames agree.
        await("Visible and stable $label") {
            val target = node(label) ?: return@await false
            target.getBoundsInScreen(bounds)
            awaitInputFrame()
            val next = node(label) ?: return@await false
            val updated = Rect()
            next.getBoundsInScreen(updated)
            !bounds.isEmpty && bounds == updated
        }
        val downAt = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event =
                MotionEvent.obtain(
                    downAt,
                    SystemClock.uptimeMillis(),
                    action,
                    bounds.exactCenterX(),
                    bounds.exactCenterY(),
                    0,
                )
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            try {
                assertTrue(
                    "Pointer event rejected for $label",
                    instrumentation.uiAutomation.injectInputEvent(event, true),
                )
            } finally {
                event.recycle()
            }
            if (action == MotionEvent.ACTION_DOWN) SystemClock.sleep(40L)
        }
    }

    private fun node(label: String): AccessibilityNodeInfo? {
        if (Build.VERSION.SDK_INT >= 34) instrumentation.uiAutomation.clearCache()
        val pending = ArrayDeque<AccessibilityNodeInfo>()
        instrumentation.uiAutomation.rootInActiveWindow?.let(pending::addLast)
        while (pending.isNotEmpty()) {
            val current = pending.removeFirst()
            if (current.isVisibleToUser &&
                current.isEnabled &&
                (current.text?.toString() == label || current.contentDescription?.toString() == label)
            ) {
                return current
            }
            repeat(current.childCount) { current.getChild(it)?.let(pending::addLast) }
        }
        return null
    }

    private fun await(
        description: String,
        predicate: () -> Boolean,
    ) {
        val deadline = SystemClock.elapsedRealtime() + 10_000L
        while (SystemClock.elapsedRealtime() < deadline) {
            if (predicate()) return
            SystemClock.sleep(50L)
        }
        assertTrue(description, predicate())
    }
}
