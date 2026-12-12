package com.yfuse.core.sync.playback

import com.russhwolf.settings.Settings
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeToSequence

/**
 * Small snapshots keep the original JSON list. Large snapshots use bounded lists of whole
 * records, with the root key as the commit point. A failed write cannot mix two generations.
 * The owner serializes all access, including account changes, under the store lock.
 */
internal class PlaybackListStorage<T>(
    private val settings: Settings,
    private val key: String,
    private val json: Json,
    private val item: KSerializer<T>,
    private val limit: Int,
    private val pageBytes: Int = 4 * 1024 * 1024,
) {
    private val list = ListSerializer(item)
    private val prefix = "$key.page."

    fun write(records: List<T>) {
        require(records.size <= limit)
        val previous = settings.getStringOrNull(key)
        val inline = json.encodeToString(list, records)
        if (fits(inline)) {
            settings.putString(key, inline)
            if (previous?.startsWith(PAGED) == true) removePages()
            return
        }

        val slot = if (previous?.startsWith(PAGED + "0:") == true) 1 else 0
        val activePrefix = "$prefix$slot."
        var count = 0

        fun stage(
            batch: List<T>,
            value: String = json.encodeToString(list, batch),
        ) {
            if (fits(value)) {
                settings.putString("$activePrefix$count", value)
                count++
            } else {
                check(batch.size > 1) { "Single playback record exceeds storage budget" }
                val mid = batch.size / 2
                stage(batch.subList(0, mid))
                stage(batch.subList(mid, batch.size))
            }
        }

        stage(records, inline)
        settings.putString(key, "$PAGED$slot:$count")
        removePages(keep = activePrefix, count = count)
    }

    private fun fits(value: String): Boolean =
        value.length <= pageBytes / 3 || (value.length <= pageBytes && value.encodeToByteArray().size <= pageBytes)

    @OptIn(ExperimentalSerializationApi::class)
    fun read(): List<T> {
        val root = settings.getStringOrNull(key) ?: return emptyList()
        if (!root.startsWith(PAGED)) {
            if (fits(root)) return json.decodeFromString(list, root).takeLast(limit)
            // Older builds could persist a valid list larger than the read budget. Recover
            // those records without constructing an unbounded list. The next write pages it.
            return root.byteInputStream().use { stream ->
                json
                    .decodeToSequence(stream, item)
                    .take(limit + 1)
                    .toList()
                    .also { check(it.size <= limit) }
            }
        }
        val header = root.removePrefix(PAGED).split(':')
        check(header.size == 2)
        val slot = header.first().toInt()
        val count = header.last().toInt()
        check(slot in 0..1 && count in 1..limit)
        return buildList {
            repeat(count) { index ->
                val page = checkNotNull(settings.getStringOrNull("$prefix$slot.$index"))
                check(fits(page))
                val records = json.decodeFromString(list, page)
                check(records.isNotEmpty() && records.size <= limit - size)
                addAll(records)
            }
        }
    }

    fun clear() {
        settings.remove(key)
        removePages()
    }

    private fun removePages(
        keep: String = "",
        count: Int = 0,
    ) {
        for (name in settings.keys.toList()) {
            if (!name.startsWith(prefix)) continue
            val index = if (name.startsWith(keep)) name.removePrefix(keep).toIntOrNull() else null
            if (index == null || index !in 0 until count) settings.remove(name)
        }
    }

    private companion object {
        const val PAGED = "pages-v1:"
    }
}
