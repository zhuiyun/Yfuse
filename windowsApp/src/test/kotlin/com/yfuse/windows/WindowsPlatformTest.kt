package com.yfuse.windows

import java.nio.file.Files
import kotlin.test.*

class WindowsPlatformTest {
    @Test fun profileUsesAbsolutePerUserPath() {
        val home = Files.createTempDirectory("yfuse-user").toFile()
        val local = home.resolve("本地 资料")
        assertEquals(local.resolve("Yfuse/WindowsPreview"), windowsDataDir(local.path, home.path))
        listOf(null, "", "relative").forEach {
            assertEquals(home.resolve("AppData/Local/Yfuse/WindowsPreview"), windowsDataDir(it, home.path))
        }
        assertTrue(home.listFiles()!!.isEmpty())
    }

    @Test fun failurePreservesPriorCredentialAndNeverWritesPlaintext() {
        val dir = Files.createTempDirectory("yfuse-vault").toFile()
        var denied = false
        // Exercise file semantics with a test transform, independent of Windows DPAPI.
        val vault = FileVault({ dir }, { check(!denied); it.reversedArray() }, { it.reversedArray() })
        val key = "../server:CON"
        vault.put(key, "令牌-A")
        vault.put(key, "令牌-B")
        val file = dir.listFiles()!!.single()
        assertTrue(file.name.matches(Regex("[a-f0-9]{64}\\.dpapi")))
        assertFalse(file.readBytes().contentEquals("令牌-B".encodeToByteArray()))
        denied = true
        assertFails { vault.put(key, "令牌-C") }
        assertEquals("令牌-B", vault.read(key))
        vault.remove(key)
        assertNull(vault.read(key))
    }

    @Test fun rejectsWrongOrMissingNativePayload() {
        val digest = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
        assertTrue(YCoreNativeBridge.accepts("abc".encodeToByteArray(), digest))
        assertFalse(YCoreNativeBridge.accepts("abd".encodeToByteArray(), digest))
        assertFalse(YCoreNativeBridge.accepts(byteArrayOf(), digest))
        if (!System.getProperty("os.name").startsWith("Windows")) {
            assertFalse(YCoreNativeBridge.probeAndLoad().loaded)
            assertFalse(DesktopPlayer.open("https://example.invalid/", "", 0))
        }
    }

    @Test fun windowsDpapiRoundTripInTemporaryDirectory() {
        if (!System.getProperty("os.name").startsWith("Windows")) return
        val dir = Files.createTempDirectory("yfuse-dpapi").toFile()
        val vault = dpapiVault { dir }
        vault.put("fixture", "示例令牌-A")
        vault.put("fixture", "示例令牌-B")
        assertEquals("示例令牌-B", dpapiVault { dir }.read("fixture"))
        vault.remove("fixture")
        assertNull(vault.read("fixture"))
    }
}
