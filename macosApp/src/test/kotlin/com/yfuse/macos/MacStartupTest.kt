package com.yfuse.macos

import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.yfuse.desktop.ServerAccess
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.withTimeout

@OptIn(ExperimentalComposeUiApi::class)
class MacStartupTest {
    @Test
    fun onlyTheActiveServerAndExplicitSelectionsAccessTheVault(): Unit = runBlocking(Dispatchers.Swing) {
        val dir = Files.createTempDirectory("yfuse-deferred-").toFile()
        val file = File(dir, "state.json")
        val servers = List(12) {
            MacServerConfig("s$it", "服务器 $it", "https://host$it.invalid", "alice", "u$it", "token-$it")
        }
        val vault = SessionVault()
        MacLocalStore(file, vault).save(MacAppSnapshot(servers = servers, activeServerId = "s7"))
        val operations = CopyOnWriteArrayList<String>()
        val gate = object : Vault by vault {
            override fun read(key: String): String? {
                operations.add("read $key")
                if (key == "server:s3" && operations.size == 2) error("denied")
                return vault.read(key)
            }

            override fun put(key: String, value: String) {
                operations.add("write $key")
                vault.put(key, value)
            }

            override fun remove(key: String) {
                operations.add("remove $key")
                vault.remove(key)
            }
        }
        val store = MacLocalStore(file, gate)
        val scope = CoroutineScope(Dispatchers.Swing + SupervisorJob())
        val engine = MockEngine { req ->
            assertEquals("host3.invalid", req.url.host)
            assertEquals("token-3", req.headers["X-Emby-Token"])
            respond("""{"Items":[],"TotalRecordCount":0}""")
        }
        val app = MacController(scope, smoke = true, emby = MacEmbyClient(HttpClient(engine)), vault = gate, store = store)
        try {
            val loaded = store.load()
            assertEquals("token-7", loaded.active?.accessToken)
            assertEquals(11, loaded.servers.count { it.accessPending })
            app.ready = true
            app.change { loaded }
            app.navigate(Tab.Servers)
            app.refreshServers()
            assertFalse(app.requiresLogin())
            assertEquals(ServerAccess.Pending, app.accessFor(app.data.servers[3]))
            assertEquals(listOf("read server:s7"), operations.toList())
            app.select("s3")
            withTimeout(5000) { while (!app.status.contains("无法读取本机授权")) delay(10) }
            assertEquals("s7", app.data.active?.id)
            assertFalse(app.requiresLogin())
            app.select("s3")
            app.select("s3")
            withTimeout(5000) { while (app.data.active?.id != "s3" || app.loading) delay(10) }
            assertEquals("token-3", app.data.active?.accessToken)
            assertEquals(listOf("read server:s7", "read server:s3", "read server:s3"), operations.toList())
            app.delete("s4")
            assertTrue(app.shutdown())
            assertEquals("remove server:s4", operations.last())
            assertEquals(4, operations.size)
            assertNull(vault.read("server:s4"))
            assertEquals("token-5", vault.read("server:s5"))
            assertEquals("token-3", MacLocalStore(file, vault).load().active?.accessToken)
            assertFalse(file.readText().contains("token-"))
            assertFalse(File(dir, "state.json.bak").readText().contains("token-"))
        } finally {
            scope.cancel()
            dir.deleteRecursively()
        }
    }

    @Test
    fun aLocalLaunchDoesNotPromptOrChangeTheNextStartup(): Unit = runBlocking(Dispatchers.Swing) {
        val dir = Files.createTempDirectory("yfuse-single-start-").toFile()
        val file = File(dir, "state.json")
        val vault = SessionVault()
        val server = MacServerConfig("s", "Home", "https://example.com", "alice", "u", "original")
        MacLocalStore(file, vault).save(MacAppSnapshot(servers = listOf(server)))
        val before = file.readText()
        val local = object : Vault by vault {
            override fun read(key: String): String? = error("unexpected read")
            override fun put(key: String, value: String) = error("unexpected write")
            override fun remove(key: String) = error("unexpected removal")
        }
        val scope = CoroutineScope(Dispatchers.Swing + SupervisorJob())
        try {
            val app = MacController(scope, smoke = true, store = MacLocalStore(file, local))
            app.start(StartupMode.LocalOnce)
            assertTrue(app.ready)
            assertFalse(app.manualStartup)
            assertEquals(Tab.Servers, app.tab)
            assertTrue(checkNotNull(app.data.active).accessPending)
            assertTrue(app.shutdown())
            assertEquals(before, file.readText())
            val next = MacLocalStore(file, vault)
            assertFalse(next.isManualStartup())
            assertEquals("original", next.load().active?.accessToken)
        } finally {
            scope.cancel()
            dir.deleteRecursively()
        }
    }

    @Test
    fun theServerPageSavesLocalStartupWithoutOpeningAnySession(): Unit = runBlocking(Dispatchers.Swing) {
        val mark = loadBrandMark()
        for ((width, height, scale) in listOf(Triple(900, 630, 1.4f), Triple(1280, 800, 1f))) {
            val dir = Files.createTempDirectory("yfuse-startup-switch-").toFile()
            val file = File(dir, "state.json")
            val original = SessionVault()
            val servers = List(8) {
                MacServerConfig("s$it", "家庭影院 ${it + 1}", "https://server$it.invalid", "alice", "u$it", "token-$it")
            }
            MacLocalStore(file, original).save(MacAppSnapshot(servers = servers, activeServerId = "s6"))
            val saved = file.readText()
            val calls = AtomicInteger()
            val selections = CopyOnWriteArrayList<String>()
            val gate = object : Vault {
                override fun read(key: String): String? {
                    calls.incrementAndGet()
                    selections.add(key)
                    return null
                }

                override fun put(key: String, value: String) {
                    calls.incrementAndGet()
                }

                override fun remove(key: String) {
                    calls.incrementAndGet()
                }
            }
            val scope = CoroutineScope(Dispatchers.Swing + SupervisorJob())
            fun controller() = MacController(scope, smoke = true, vault = gate, store = MacLocalStore(file, gate))
            val app = controller()
            val scene = ImageComposeScene(width, height, density = Density(1f, scale)) {
                DesktopHome(app, mark, dark = width == 1280, titleInset = 28.dp)
            }
            try {
                app.start(StartupMode.LocalOnce)
                var time = 0L
                fun nodes(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::nodes)
                suspend fun frame() {
                    repeat(6) {
                        delay(10)
                        Snapshot.sendApplyNotifications()
                        time += 120_000_000L
                        scene.render(time).close()
                    }
                }
                frame()
                val toggle = scene.semanticsOwners.flatMap { nodes(it.unmergedRootSemanticsNode) }.single {
                    it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { t -> t.text == "启动时连接当前服务器" }
                }.boundsInRoot
                assertTrue(toggle.width > 0 && toggle.height > 0 && toggle.top >= 28 && toggle.bottom <= height)
                assertFalse(app.manualStartup)
                scene.sendPointerEvent(PointerEventType.Press, toggle.center)
                scene.sendPointerEvent(PointerEventType.Release, toggle.center)
                withTimeout(5_000) { while (!app.manualStartup) frame() }
                frame()
                System.getenv("YFUSE_PAGE_CAPTURE")?.let { output ->
                    scene.render(time).use {
                        File(output, "$width-startup-local.png").apply { parentFile.mkdirs() }
                            .writeBytes(checkNotNull(it.encodeToData()).bytes)
                    }
                }
                val reopened = controller()
                reopened.start()
                assertTrue(reopened.ready && reopened.manualStartup)
                assertEquals(Tab.Servers, reopened.tab)
                assertEquals("s6", reopened.data.active?.id)
                assertTrue(reopened.data.servers.all { it.accessPending })
                assertTrue(reopened.shutdown())
                assertEquals(0, calls.get())
                if (width == 1280) {
                    val labels = scene.semanticsOwners.flatMap { nodes(it.unmergedRootSemanticsNode) }
                    fun SemanticsNode.hasText(text: String) =
                        config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == text }
                    assertTrue(labels.any { it.hasText("默认") })
                    assertTrue(labels.none { it.hasText("使用中") || it.hasText("检查连接") })
                    val connect = labels.single { it.hasText("连接默认服务器") }.boundsInRoot
                    scene.sendPointerEvent(PointerEventType.Press, connect.center)
                    scene.sendPointerEvent(PointerEventType.Release, connect.center)
                    withTimeout(5_000) { while (app.data.active?.accessPending != false) frame() }
                    assertEquals(listOf("server:s6"), selections.toList())
                    assertEquals(1, calls.get())
                }
                assertTrue(app.shutdown())
                assertEquals(saved, file.readText())
                assertEquals(saved, File(dir, "state.json.bak").readText())
                assertEquals("token-6", original.read("server:s6"))
            } finally {
                scene.close()
                scope.cancel()
                dir.deleteRecursively()
            }
        }
    }

    @Test
    fun postponingAfterDenialLeavesEveryCredentialUntouched(): Unit = runBlocking(Dispatchers.Swing) {
        val dir = Files.createTempDirectory("yfuse-local-").toFile()
        val file = File(dir, "state.json")
        val vault = SessionVault()
        val server = MacServerConfig("s", "Home", "https://example.com", "alice", "u", "original", deviceId = "device")
        MacLocalStore(file, vault).save(MacAppSnapshot(servers = listOf(server)))
        val saved = file.readText()
        val reads = AtomicInteger()
        val denied = object : Vault by vault {
            override fun read(key: String): String? {
                reads.incrementAndGet()
                error("denied")
            }
            override fun put(key: String, value: String) = error("unexpected update")
            override fun remove(key: String) = error("unexpected deletion")
        }
        val scope = CoroutineScope(Dispatchers.Swing + SupervisorJob())
        val app = MacController(scope, smoke = true, store = MacLocalStore(file, denied))
        try {
            app.start()
            assertTrue(app.canPostpone)
            app.postponeAuthorization()
            app.retryStartup()
            withTimeout(5000) { while (!app.ready) delay(10) }
            assertEquals(Tab.Servers, app.tab)
            assertEquals(ServerAccess.Pending, app.accessFor(checkNotNull(app.data.active)))
            assertTrue(app.shutdown())
            assertEquals(1, reads.get())
            assertEquals(saved, file.readText())
            assertEquals(saved, File(dir, "state.json.bak").readText())
            assertEquals("original", vault.read("server:s"))
            // Opening the same profile on a subsequent launch must not show the same prompt.
            repeat(2) { launch ->
                val reopened = MacController(scope, smoke = true, store = MacLocalStore(file, denied))
                reopened.start()
                assertTrue(reopened.ready)
                assertTrue(reopened.manualStartup)
                assertEquals(Tab.Servers, reopened.tab)
                assertEquals(ServerAccess.Pending, reopened.accessFor(checkNotNull(reopened.data.active)))
                if (launch == 1) {
                    reopened.setAutomaticConnection(true)
                    withTimeout(5000) { while (reopened.manualStartup) delay(10) }
                }
                assertTrue(reopened.shutdown())
                assertEquals(1, reads.get())
                assertEquals(saved, file.readText())
                assertEquals(saved, File(dir, "state.json.bak").readText())
            }
            val enabled = MacController(scope, smoke = true, store = MacLocalStore(file, denied))
            enabled.start()
            assertTrue(enabled.canPostpone)
            assertEquals(2, reads.get())
            assertTrue(enabled.shutdown())
        } finally {
            scope.cancel()
            dir.deleteRecursively()
        }
    }

    @Test
    fun pendingAndDeniedReadsKeepFilesAndAllowASingleRetry(): Unit = runBlocking(Dispatchers.Swing) {
        val mark = loadBrandMark()
        for ((width, height, scale) in listOf(Triple(900, 630, 1.4f), Triple(1280, 800, 1f))) {
            val dir = Files.createTempDirectory("yfuse-startup-").toFile()
            val file = File(dir, "state.json")
            val vault = SessionVault()
            val server = MacServerConfig("s", "Home", "https://example.com", "alice", "u", "fixture-token")
            MacLocalStore(file, vault).save(MacAppSnapshot(servers = listOf(server)))
            val saved = file.readText()
            val reads = AtomicInteger()
            val waiting = CompletableDeferred<Unit>()
            val deny = CompletableDeferred<Unit>()
            val gate = object : Vault by vault {
                override fun read(key: String): String? {
                    if (reads.incrementAndGet() == 1) {
                        waiting.complete(Unit)
                        runBlocking { deny.await() }
                        error("locked")
                    }
                    return vault.read(key)
                }
            }
            val scope = CoroutineScope(Dispatchers.Swing + SupervisorJob())
            val app = MacController(scope, smoke = true, store = MacLocalStore(file, gate))
            val scene = ImageComposeScene(width, height, density = Density(1f, scale)) {
                DesktopHome(app, mark, dark = width == 1280, titleInset = 28.dp)
            }
            try {
                var time = 0L
                fun nodes(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::nodes)
                fun frame(): List<SemanticsNode> {
                    repeat(4) {
                        Snapshot.sendApplyNotifications()
                        time += 120_000_000
                        scene.render(time).close()
                    }
                    return scene.semanticsOwners.flatMap { nodes(it.unmergedRootSemanticsNode) }
                }
                fun snapshot(name: String) {
                    val dirName = System.getenv("YFUSE_PAGE_CAPTURE") ?: return
                    scene.render(time).use {
                        File(dirName, "$width-startup-$name.png").apply { parentFile.mkdirs() }
                            .writeBytes(checkNotNull(it.encodeToData()).bytes)
                    }
                }
                fun SemanticsNode.hasText(label: String) =
                    config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == label }

                val first = scope.launch { app.start() }
                withTimeout(5_000) { waiting.await() }
                withTimeout(5_000) {
                    while (frame().none { it.hasText("正在读取本机资料") }) delay(50)
                }
                val pending = frame()
                assertTrue(pending.none { it.hasText("重新读取") || it.hasText(Tab.Servers.label) })
                assertTrue(pending.none { it.config.contains(SemanticsProperties.ProgressBarRangeInfo) })
                snapshot("wait")
                app.start()
                assertEquals(1, reads.get())
                deny.complete(Unit)
                first.join()
                assertFalse(app.ready)
                app.change { error("must not mutate user data before load succeeds") }
                app.retrySave()
                val failed = frame()
                assertTrue(failed.any { it.hasText("暂时无法读取授权") })
                assertTrue(failed.any { it.hasText("稍后连接") })
                val retry = failed.single { it.hasText("重新读取") }.boundsInRoot
                assertTrue(retry.width > 0 && retry.height > 0 && retry.top >= 28 && retry.bottom <= height)
                snapshot("retry")
                assertEquals(saved, file.readText())
                assertEquals(saved, File(dir, "state.json.bak").readText())
                scene.sendPointerEvent(PointerEventType.Press, retry.center)
                scene.sendPointerEvent(PointerEventType.Release, retry.center)
                assertNull(app.problem)
                app.retryStartup()
                withTimeout(5_000) { while (!app.ready) delay(10) }
                assertEquals(2, reads.get())
                assertTrue(frame().none { it.hasText("重新读取") })
                assertEquals("fixture-token", MacLocalStore(file, vault).load().active?.accessToken)
                assertEquals(saved, file.readText())
            } finally {
                deny.complete(Unit)
                scene.close()
                app.shutdown()
                scope.cancel()
                dir.deleteRecursively()
            }
        }
    }
}
