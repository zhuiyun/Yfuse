package com.yfuse.macos

import java.io.File
import java.security.MessageDigest

internal data class YCoreNativeStatus(
    val loaded: Boolean,
    val architecture: String,
    val libraryPath: String?,
    val sha256: String?,
    val detail: String,
)

internal object YCoreNativeBridge {
    private const val LIB_NAME = "libycore.dylib"

    fun probeAndLoad(extraSearchDirs: List<File> = emptyList()): YCoreNativeStatus {
        val arch = System.getProperty("os.arch").orEmpty().ifBlank { "unknown" }
        val candidates = buildCandidateFiles(arch, extraSearchDirs)
        val found =
            candidates.firstOrNull { it.isFile && it.canRead() }
                ?: return YCoreNativeStatus(
                    loaded = false,
                    architecture = arch,
                    libraryPath = null,
                    sha256 = null,
                    detail = "未检测到 $LIB_NAME（运行 ./scripts/build-macos-dmg.sh 将自动编译并打包）",
                )
        val digest = runCatching { sha256Of(found) }.getOrNull()
        return runCatching {
            System.load(found.absolutePath)
            YCoreNativeStatus(
                loaded = true,
                architecture = arch,
                libraryPath = found.absolutePath,
                sha256 = digest,
                detail = "已加载原生内核 ($arch)",
            )
        }.getOrElse { error ->
            YCoreNativeStatus(
                loaded = false,
                architecture = arch,
                libraryPath = found.absolutePath,
                sha256 = digest,
                detail = "已发现 $LIB_NAME 但加载失败：${error.message ?: error::class.simpleName}",
            )
        }
    }

    internal fun buildCandidateFiles(
        arch: String,
        extraSearchDirs: List<File> = emptyList(),
    ): List<File> {
        val normalizedArch =
            if (arch.contains("aarch64", ignoreCase = true) ||
                arch.contains("arm64", ignoreCase = true)
            ) {
                "macos-arm64"
            } else {
                "macos-x64"
            }
        val dirs =
            buildList {
                val packaged = System.getProperty("compose.application.resources.dir")
                if (!packaged.isNullOrBlank()) {
                    add(File(packaged))
                    return@buildList
                }
                addAll(extraSearchDirs)
                add(File("resources/$normalizedArch"))
                add(File("macosApp/resources/$normalizedArch"))
                add(File("../build/ycore-native"))
                add(File("build/ycore-native"))
            }
        return dirs.map { File(it, LIB_NAME) }.distinctBy { it.absolutePath }
    }

    private fun sha256Of(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}

internal object MacNative {
    external fun open(
        uri: String,
        title: String,
        start: Long,
    ): Boolean

    external fun state(): LongArray

    external fun seek(ms: Long)

    external fun setPaused(paused: Boolean)

    external fun setSpeed(speed: Float)

    external fun setVolume(
        volume: Float,
        muted: Boolean,
    )

    external fun close()

    external fun secret(
        op: Int,
        account: String,
        value: String?,
    ): String?
}
