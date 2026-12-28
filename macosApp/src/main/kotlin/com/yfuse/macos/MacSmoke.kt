package com.yfuse.macos

import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.ThemeMode
import com.yfuse.core.designsystem.resolveDark
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.UUID

internal suspend fun smokeTest(file: String) =
    withContext(Dispatchers.IO) {
        val uri =
            if (file.startsWith("http://") || file.startsWith("https://")) {
                file
            } else {
                require(File(file).isFile)
                File(file).toURI().toASCIIString()
            }
        if (System.getenv("YFUSE_SMOKE_KEYCHAIN") == "1") {
            val account = "smoke-${UUID.randomUUID()}"
            try {
                Keychain.put(account, "Yfuse-test")
                Keychain.put(account, "测试-2")
                check(Keychain.read(account) == "测试-2")
            } finally {
                Keychain.remove(account)
            }
            check(Keychain.read(account) == null)
            println("YFUSE_KEYCHAIN_OK")
        }
        try {
            check(MacNative.open(uri, "Yfuse · 播放检查", 0)) { "YCore open failed: ${MacNative.lastError()}" }
            withTimeout(35_000) {
                while (true) {
                    delay(150)
                    val s = MacNative.state()
                    check(s[0] in 1L..3L) { "YCore playback failed: ${MacNative.lastError()}" }
                    if (s[5] == 1L && s[1] > 350 && s[2] > 0) {
                        println("YFUSE_FIRST_FRAME_OK ${s[1]} / ${s[2]}")
                        MacNative.seek(2800)
                        break
                    }
                }
            }
            withTimeout(10_000) {
                while (MacNative.state()[1] < 2750) delay(100)
                println("YFUSE_SEEK_OK")
            }
        } finally {
            MacNative.close()
        }
    }

// No configured server, network, or user artwork is needed to exercise the packaged layouts.
internal fun smokeMedia() =
    (1..12).map { n ->
        MacMediaItem(
            id = "demo$n",
            serverId = "fixture",
            title = "播放检查 · 第 $n 部",
            type = if (n == 1) "Series" else "Movie",
            overview = "简介与长标题排版检查。".repeat(12),
            year = 2026,
            durationMs = if (n == 1) 0L else 5_400_000L,
            positionMs = if (n == 1) 0L else 2_268_000L,
            played = n % 4 == 0,
            playedPercentage = 42.0,
            lastPlayed = 1_700_000_000_000L - n * 86_400_000L,
        )
    }

internal suspend fun MacController.smokeTitleBar(window: ComposeWindow, systemDark: Boolean, inset: () -> Dp) {
    check(System.getenv("YFUSE_MAC_SMOKE") != null)
    val initial = themeMode
    // On software-rendered runners the first frame can take several seconds.
    // Turn a timeout into an explicit smoke failure, not a cancelled LaunchedEffect
    // that leaves the application's event loop running until the shell kills it.
    val passed = withTimeoutOrNull(35_000) {
        for (mode in listOf(ThemeMode.Dark, ThemeMode.Light, ThemeMode.System, initial)) {
            themeMode = mode
            val dark = mode.resolveDark(systemDark)
            println("YFUSE_TITLEBAR_CHECK mode=$mode dark=$dark")
            while (!window.isShowing || inset() <= 0.dp || window.insets.top != 0) delay(50)
            do {
                androidx.compose.runtime.withFrameNanos { }
                val handle = window.windowHandle
                val matches = withContext(Dispatchers.IO) { MacNative.titleBarMatches(handle, dark) }
                if (!matches) delay(50)
            } while (!matches)
            println("YFUSE_TITLEBAR_MATCH mode=$mode inset=${inset()}")
        }
        true
    }
    check(passed == true) {
        "Title bar did not settle: mode=$themeMode, showing=${window.isShowing}, " +
            "inset=${inset()}, awtTop=${window.insets.top}, content=${window.contentPane.height}/${window.height}"
    }
    println("YFUSE_TITLEBAR_OK")
}

internal suspend fun MacController.smokePages() {
    check(System.getenv("YFUSE_MAC_SMOKE") != null)
    suspend fun settle() {
        repeat(3) { androidx.compose.runtime.withFrameNanos { } }
    }
    for (page in Tab.entries) {
        tab = page
        settle()
        if (page == Tab.Library) {
            detail = items.first()
            episodes = listOf(MacMediaItem("ep", "fixture", "第一集", "Episode", season = 1, episode = 1))
            settle()
            show(null)
            settle()
        }
    }
    println("YFUSE_PAGES_OK")
}
