package com.yfuse.windows

import java.nio.file.Files
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WindowsRuntimeTest {
    @Test
    fun verifyDesktopRuntimeAndVault() {
        val status = YCoreNativeBridge.probeAndLoad()
        val required = System.getenv("YFUSE_WINDOWS_X64_CI") == "1"
        if (!required && javaClass.getResource("/ycore.dll") == null) {
            assertFalse(status.loaded)
            return
        }

        assertTrue(System.getProperty("os.name").startsWith("Windows"))
        assertTrue(status.architecture in setOf("amd64", "x86_64"))
        val api = assertNotNull(status.api, "Bundled x64 YCore failed to load through JNA")
        val state = LongArray(6)
        api.winClose()
        api.winState(state)
        assertEquals(4L, state[0])
        assertEquals(0L, state[5])

        val dir = Files.createTempDirectory("yfuse-ci-凭据 ").toFile()
        val vault = dpapiVault { dir }
        val token = UUID.randomUUID().toString()
        vault.put("ci", token)
        val file = assertNotNull(dir.listFiles()).single()
        val bytes = file.readBytes()
        assertTrue(bytes.isNotEmpty())
        assertFalse(bytes.decodeToString().contains(token))
        assertTrue(dpapiVault { dir }.read("ci") == token)
        vault.remove("ci")
        assertNull(vault.read("ci"))
        if (required) println("YFUSE_CI_WINDOWS_JNA_DPAPI_OK")
    }
}
