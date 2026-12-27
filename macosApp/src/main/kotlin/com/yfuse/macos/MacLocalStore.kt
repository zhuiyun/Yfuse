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
    private val saved = mutableMapOf<String, String>()
    var restored = false
        private set

    private fun decode(input: File): Pair<MacAppSnapshot, JsonObject> {
        val obj = json.parseToJsonElement(input.readText()).jsonObject
        return json.decodeFromJsonElement<MacAppSnapshot>(obj) to obj
    }

    fun load(): MacAppSnapshot {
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
        val raw = obj["servers"] as? JsonArray
        var migrate = restored || "deviceId" !in obj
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
                val token = legacy?.takeIf(String::isNotBlank) ?: vault.read("server:${server.id}").orEmpty()
                if (legacy == null) saved[server.id] = token
                server.copy(accessToken = token, deviceId = server.deviceId.ifBlank { data.deviceId })
            }
        val next = data.copy(servers = servers)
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

    fun save(snapshot: MacAppSnapshot) {
        snapshot.servers.forEach { server ->
            if (server.accessToken.isNotBlank() && saved[server.id] != server.accessToken) {
                vault.put("server:${server.id}", server.accessToken)
                saved[server.id] = server.accessToken
            }
        }
        val clean = json.encodeToString(snapshot)
        replace(file, clean)
        replace(backup, clean)
        val deleted = saved.keys - snapshot.servers.map { it.id }.toSet()
        for (id in deleted) {
            vault.remove("server:$id")
            saved.remove(id)
        }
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
