package com.yfuse.windows

import com.sun.jna.platform.win32.Crypt32Util
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.security.MessageDigest

internal fun windowsDataDir(
    local: String? = System.getenv("LOCALAPPDATA"),
    home: String = System.getProperty("user.home"),
): File {
    val base = local?.takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.isAbsolute }
        ?: File(home, "AppData/Local")
    require(base.isAbsolute)
    return base.resolve("Yfuse/WindowsPreview")
}

internal object WindowsVault : Vault by dpapiVault({ windowsDataDir().resolve("credentials") })

internal fun dpapiVault(directory: () -> File): Vault = FileVault(
    directory,
    { Crypt32Util.cryptProtectData(it) },
    { Crypt32Util.cryptUnprotectData(it) },
)

internal class FileVault(
    private val directory: () -> File,
    private val protect: (ByteArray) -> ByteArray,
    private val unprotect: (ByteArray) -> ByteArray,
) : Vault {
    private fun path(key: String) = directory().toPath().resolve(
        java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(key.encodeToByteArray())) + ".dpapi"
    )

    override fun read(key: String): String? {
        val file = path(key)
        if (Files.notExists(file)) return null
        val bytes = unprotect(Files.readAllBytes(file))
        return try {
            bytes.decodeToString(throwOnInvalidSequence = true)
        } finally {
            bytes.fill(0)
        }
    }

    override fun put(key: String, value: String) {
        require(value.isNotBlank())
        val bytes = value.encodeToByteArray()
        val encoded = try {
            protect(bytes).also { check(it.isNotEmpty()) }
        } finally {
            bytes.fill(0)
        }
        val file = path(key)
        Files.createDirectories(file.parent)
        val temp = Files.createTempFile(file.parent, "token-", ".tmp")
        try {
            Files.write(temp, encoded)
            Files.move(temp, file, ATOMIC_MOVE, REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(temp)
        }
    }

    override fun remove(key: String) {
        Files.deleteIfExists(path(key))
    }
}
