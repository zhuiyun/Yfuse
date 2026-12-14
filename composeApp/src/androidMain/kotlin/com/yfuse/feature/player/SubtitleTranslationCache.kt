package com.yfuse.feature.player

import com.yfuse.core.subtitletranslation.SubtitleTranslationSettings
import com.yfuse.core.subtitletranslation.translationEndpoint
import com.yfuse.core2.subtitle.YSubtitleCue
import com.yfuse.core2.subtitle.YSubtitlePayload
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/** Length-prefix fields so punctuation inside an authored caption cannot alias another cache entry. */
internal fun translationCacheKey(
    original: List<YSubtitleCue>,
    settings: SubtitleTranslationSettings,
): String {
    val hash = MessageDigest.getInstance("SHA-256")

    fun field(value: String) {
        val bytes = value.encodeToByteArray()
        hash.update("${bytes.size}:".encodeToByteArray())
        hash.update(bytes)
    }
    field("caption-translation-v1")
    field(translationEndpoint(settings.endpoint).toString())
    field(settings.model.trim())
    field(settings.targetLanguage.trim())
    if (settings.glossary.isNotBlank()) {
        field(settings.ownerScope)
        field(settings.glossary)
    }
    for (cue in original) {
        field(cue.startUs.toString())
        field(cue.endUs.toString())
        field((cue.payload as YSubtitlePayload.Text).plainText)
    }
    return hash.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
}

/** One private directory per server/item/version, shared lock with the player's clear-import operation. */
internal class SubtitleTranslationCache(
    private val directory: File,
    private val root: File,
    private val lock: Any,
    private val maxBytes: Long,
) {
    private fun file(key: String): File {
        require(key.matches(Regex("[0-9a-f]{64}")))
        return File(directory, "$key.json")
    }

    fun load(
        key: String,
        count: Int,
    ): List<String?> =
        synchronized(lock) {
            val saved = file(key)
            if (saved.isFile && saved.length() in 1L..MAX_BYTES) {
                val entries = runCatching { Json.decodeFromString<List<String?>>(saved.readText()) }.getOrNull()
                if (entries != null &&
                    entries.size == count &&
                    entries.all { it == null || it.isNotBlank() && it.length <= 24_000 } &&
                    entries.sumOf { it?.length?.toLong() ?: 0L } <= 2_000_000L
                ) {
                    return@synchronized entries
                }
            }
            List(count) { null }
        }

    suspend fun save(
        key: String,
        entries: List<String?>,
    ) {
        val context = currentCoroutineContext()
        val bytes = Json.encodeToString(entries).encodeToByteArray()
        require(bytes.size.toLong() in 1L..MAX_BYTES)
        synchronized(lock) {
            context.ensureActive()
            val target = file(key)
            val used = root.walkTopDown().filter { it.isFile && it != target }.sumOf(File::length)
            check(used + bytes.size <= maxBytes) { "本地字幕缓存已满，请清理后继续。" }
            check(directory.mkdirs() || directory.isDirectory)
            val temp = File.createTempFile("progress-", ".tmp", directory)
            try {
                temp.writeBytes(bytes)
                context.ensureActive()
                Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            } finally {
                temp.delete()
            }
        }
    }

    fun clear() =
        synchronized(lock) {
            check(!directory.exists() || directory.deleteRecursively())
        }

    companion object {
        private const val MAX_BYTES = 16L * 1024 * 1024
    }
}
