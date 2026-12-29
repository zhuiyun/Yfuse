package com.yfuse.macos

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.attribute.PosixFilePermissions

internal interface Vault {
    fun read(key: String): String?

    fun put(
        key: String,
        value: String,
    )

    fun remove(key: String)
}

internal class SessionVault : Vault {
    private val map = java.util.concurrent.ConcurrentHashMap<String, String>()

    override fun read(key: String): String? = map[key]

    override fun put(
        key: String,
        value: String,
    ) {
        map[key] = value
    }

    override fun remove(key: String) {
        map.remove(key)
    }
}

internal object Keychain : Vault {
    override fun read(key: String) = MacNative.secret(0, key, null)

    override fun put(
        key: String,
        value: String,
    ) {
        require(value.isNotEmpty())
        MacNative.secret(1, key, value)
        check(read(key) == value) { "钥匙串未保存授权" }
    }

    override fun remove(key: String) {
        MacNative.secret(2, key, null)
    }
}

internal class VaultReadUnavailable(cause: Exception) : IllegalStateException("无法读取本机授权", cause)

internal class MacLocalStore(
    private val file: File = defaultStateFile(),
    private val vault: Vault = Keychain,
) {
    private val json =
        Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }
    private val backup = File(file.parentFile, "${file.name}.bak")
    // A device-local choice. Saving it must never rewrite the snapshot or visit the vault.
    private val manualStartup = File(file.parentFile, "${file.name}.manual-start")

    fun isManualStartup() = manualStartup.isFile

    fun setManualStartup(manual: Boolean) {
        if (manual) replace(manualStartup, "1\n") else Files.deleteIfExists(manualStartup.toPath())
    }
    private val saved = mutableMapOf<String, String>()
    private var listed = emptySet<String>()
    var restored = false
        private set

    private fun decode(input: File): Pair<MacAppSnapshot, JsonObject> {
        val obj = json.parseToJsonElement(input.readText()).jsonObject
        return json.decodeFromJsonElement<MacAppSnapshot>(obj) to obj
    }

    @Synchronized
    fun load(openActive: Boolean = true): MacAppSnapshot {
        if (!file.exists() && !backup.exists()) return MacAppSnapshot()
        val (data, obj) =
            try {
                decode(file)
            } catch (_: Exception) {
                val recovered =
                    runCatching { decode(backup) }.getOrNull()
                        ?: error("配置损坏，已停止写入。请检查 ${file.absolutePath}")
                restored = true
                if (file.isFile) {
                    Files.move(
                        file.toPath(),
                        File(file.parentFile, "state-${System.nanoTime()}.damaged").toPath(),
                    )
                }
                recovered
            }
        val active = data.active?.id
        val raw = obj["servers"] as? JsonArray
        var migrate = restored || "deviceId" !in obj
        // Local-only mode must never trigger a migration or write an old inline credential.
        val canDefer = !migrate && raw.orEmpty().none { "accessToken" in it.jsonObject }
        check(openActive || canDefer) { "需要先完成配置迁移" }
        val servers =
            data.servers.mapIndexed { index, server ->
                val legacy =
                    raw
                        ?.get(index)
                        ?.jsonObject
                        ?.get("accessToken")
                        ?.jsonPrimitive
                        ?.contentOrNull
                if (legacy != null) migrate = true
                val inline = legacy?.takeIf(String::isNotBlank)
                val pending = inline == null && (!openActive || server.id != active)
                val token = inline ?: if (pending) "" else {
                    try {
                        vault.read("server:${server.id}").orEmpty()
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        if (canDefer) throw VaultReadUnavailable(e)
                        throw e
                    }
                }
                // Track unopened IDs too, so an explicit deletion still removes the right item.
                if (inline == null) saved[server.id] = token
                server.copy(accessToken = token, accessPending = pending, deviceId = server.deviceId.ifBlank { data.deviceId })
            }
        val next = data.copy(servers = servers)
        listed = servers.mapTo(mutableSetOf()) { it.id }
        if (migrate) save(next)
        return next
    }

    private fun replace(
        dest: File,
        content: String,
    ) {
        val dir = dest.absoluteFile.parentFile.toPath()
        Files.createDirectories(dir)
        val temp = Files.createTempFile(dir, ".yfuse-", ".tmp")
        try {
            if (temp.fileSystem.supportedFileAttributeViews().contains("posix")) {
                Files.setPosixFilePermissions(temp, PosixFilePermissions.fromString("rw-------"))
            }
            Files.writeString(temp, content)
            Files.move(temp, dest.toPath(), REPLACE_EXISTING, ATOMIC_MOVE)
        } finally {
            Files.deleteIfExists(temp)
        }
    }

    // Only an explicit switch or an action on that server's media may open a deferred item.
    // Serialise with writes so a newly read value is never written back just to acknowledge the read.
    @Synchronized
    fun openSession(server: MacServerConfig): MacServerConfig {
        if (!server.accessPending) return server
        val cached = saved[server.id] ?: error("该服务器已移除")
        val token = cached.ifBlank { vault.read("server:${server.id}").orEmpty() }
        saved[server.id] = token
        return server.copy(accessToken = token, accessPending = false)
    }

    @Synchronized
    fun persistSession(server: MacServerConfig) {
        if (server.accessPending || server.accessToken.isBlank() || saved[server.id] == server.accessToken) return
        vault.put("server:${server.id}", server.accessToken)
        saved[server.id] = server.accessToken
    }

    @Synchronized
    fun save(snapshot: MacAppSnapshot) {
        snapshot.servers.forEach(::persistSession)
        val clean = json.encodeToString(snapshot)
        replace(file, clean)
        replace(backup, clean)
        // A possibly older queued save must not remove a session which was just authenticated
        // and has not appeared in the configuration yet.
        val live = snapshot.servers.mapTo(mutableSetOf()) { it.id }
        for (id in listed - live) {
            vault.remove("server:$id")
            saved.remove(id)
        }
        listed = live
    }

    companion object {
        fun defaultStateFile(): File {
            if (System.getenv("YFUSE_MAC_SMOKE") != null) {
                return Files.createTempDirectory("yfuse-smoke").resolve("state.json").toFile()
            }
            return File(System.getProperty("user.home"), "Library/Application Support/Yfuse/state.json")
        }
    }
}
