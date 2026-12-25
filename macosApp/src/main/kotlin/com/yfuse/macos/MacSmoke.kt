package com.yfuse.macos

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.File
import java.util.UUID

internal suspend fun smokeTest(file: String) =
    withContext(Dispatchers.IO) {
        require(File(file).isFile)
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
            check(MacNative.open(File(file).toURI().toASCIIString(), "Yfuse · 播放检查", 0))
            withTimeout(35_000) {
                while (true) {
                    delay(150)
                    val s = MacNative.state()
                    check(s[0] in 1L..3L) { "YCore playback failed" }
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
