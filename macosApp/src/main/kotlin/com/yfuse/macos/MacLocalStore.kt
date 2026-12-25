package com.yfuse.macos

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

internal class MacLocalStore(
    private val file: File = defaultStateFile(),
) {
    private val json =
        Json {
            ignoreUnknownKeys = true
            prettyPrint = true
            encodeDefaults = true
        }

    fun load(): MacAppSnapshot {
        if (!file.isFile) return MacAppSnapshot()
        return runCatching {
            json.decodeFromString<MacAppSnapshot>(file.readText(Charsets.UTF_8))
        }.getOrElse { MacAppSnapshot() }
    }

    fun save(snapshot: MacAppSnapshot) {
        file.parentFile?.mkdirs()
        val temp = File(file.parentFile, "${file.name}.tmp")
        temp.writeText(json.encodeToString(snapshot), Charsets.UTF_8)
        Files.move(
            temp.toPath(),
            file.toPath(),
            StandardCopyOption.REPLACE_EXISTING,
            StandardCopyOption.ATOMIC_MOVE,
        )
    }

    companion object {
        fun defaultStateFile(): File {
            val home = System.getProperty("user.home").orEmpty().ifBlank { "." }
            val os = System.getProperty("os.name").orEmpty()
            val dir =
                if (os.contains("Mac", ignoreCase = true)) {
                    File(home, "Library/Application Support/Yfuse")
                } else {
                    File(home, ".yfuse-desktop")
                }
            return File(dir, "state.json")
        }
    }
}
