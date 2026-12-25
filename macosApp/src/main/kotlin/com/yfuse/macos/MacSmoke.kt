package com.yfuse.macos

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.File

internal suspend fun smokeTest(file: String) = withContext(Dispatchers.IO) {
    val native = YCoreNativeBridge.probeAndLoad()
    check(native.loaded) { native.detail }
    require(File(file).isFile)
    try {
        check(MacNative.open(File(file).toURI().toASCIIString(), "Yfuse · 播放检查", 0))
        withTimeout(35_000) {
            while (true) {
                delay(150)
                val s = MacNative.state()
                check(s[0] in 1L..3L) { "YCore playback failed" }
                if (s[5] == 1L && s[1] > 350 && s[2] > 0) {
                    println("YFUSE_FIRST_FRAME_OK ${s[1]} / ${s[2]}")
                    break
                }
            }
        }
    } finally {
        MacNative.close()
    }
}
