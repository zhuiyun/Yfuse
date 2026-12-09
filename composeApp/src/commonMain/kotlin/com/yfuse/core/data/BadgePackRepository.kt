package com.yfuse.core.data

import com.russhwolf.settings.Settings
import com.yfuse.core.model.BadgePackMatcher
import com.yfuse.core.model.BadgePackSummary
import com.yfuse.core.model.ImportedBadgePack
import com.yfuse.core.util.currentEpochMillis
import io.ktor.client.HttpClient
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.Url
import io.ktor.http.isSuccess
import io.ktor.utils.io.readBuffer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.io.readByteArray
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

private const val KEY_BADGE_PACK_INDEX = "badge.packs.index.v1"
private const val KEY_BADGE_PACK_ACTIVE = "badge.packs.active.v1"
private const val KEY_BADGE_PACK_DOC_PREFIX = "badge.pack.doc.v1."
private const val MAX_BADGE_PACK_BYTES = 8 * 1024 * 1024
private const val MAX_URL_CHARS = 4_096

internal data class BadgePackDraft(
    val rawJson: String,
    val pack: ImportedBadgePack,
) {
    val updatesExisting: Boolean get() = pack.id.isNotEmpty()
}

/**
 * Manages imported external badge packs (Fusion Filters / BetterFormatter / CapyPlayer JSON).
 *
 * Lightweight metadata and active selection live in [preferences], while potentially large JSON
 * payloads (e.g. 650 KB+ packs with 1,700+ filters) are stored in isolated [cacheSettings] so
 * the default app preferences file stays small and fast at startup.
 */
class BadgePackRepository(
    private val httpClient: HttpClient,
    private val preferences: Settings,
    private val cacheSettings: Lazy<Settings>,
    private val nowEpochMs: () -> Long = ::currentEpochMillis,
) {
    private val json =
        Json {
            ignoreUnknownKeys = true
            isLenient = true
            coerceInputValues = true
        }

    private val _packs = MutableStateFlow(readIndex())
    val packs: StateFlow<List<BadgePackSummary>> = _packs.asStateFlow()

    private val _activePackId = MutableStateFlow(readInitialActiveId(_packs.value))
    val activePackId: StateFlow<String?> = _activePackId.asStateFlow()

    private val _activePack = MutableStateFlow(_activePackId.value?.let(::loadPack))
    val activePack: StateFlow<ImportedBadgePack?> = _activePack.asStateFlow()

    /**
     * Downloads a badge pack JSON from [rawUrl] (preserving query parameters such as `sharecode`),
     * validates it, persists it, and activates it.
     */
    suspend fun importFromUrl(
        rawUrl: String,
        customName: String? = null,
    ): Result<BadgePackSummary> =
        previewFromUrl(rawUrl, customName).fold(
            onSuccess = { saveDraft(it, it.pack.name, activate = true) },
            onFailure = { Result.failure(it) },
        )

    internal suspend fun previewFromUrl(
        rawUrl: String,
        customName: String? = null,
    ): Result<BadgePackDraft> {
        val normalizedUrl =
            normalizeBadgePackUrl(rawUrl)
                ?: return Result.failure(IllegalArgumentException("请输入有效的 http:// 或 https:// 徽章配置链接"))
        return try {
            val payload = fetchJson(normalizedUrl)
            val resolvedName = customName?.trim()?.takeIf(String::isNotEmpty) ?: deriveNameFromUrl(normalizedUrl)
            previewFromJson(
                rawJson = payload,
                name = resolvedName,
                sourceUrl = normalizedUrl,
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            Result.failure(error)
        }
    }

    /**
     * Parses, validates, persists, and activates a badge pack from raw JSON text.
     */
    fun importFromJson(
        rawJson: String,
        name: String,
        sourceUrl: String? = null,
    ): Result<BadgePackSummary> =
        previewFromJson(rawJson, name, sourceUrl).fold(
            onSuccess = { saveDraft(it, name, activate = true) },
            onFailure = { Result.failure(it) },
        )

    internal fun previewFromJson(
        rawJson: String,
        name: String = "",
        sourceUrl: String? = null,
    ): Result<BadgePackDraft> =
        runCatching {
            val payload = rawJson.trim()
            val document =
                try {
                    BadgePackMatcher.parseDocument(payload)
                } catch (error: IllegalArgumentException) {
                    throw IllegalArgumentException("徽章 JSON 格式有误或没有可用规则", error)
                }
            val existing = _packs.value.firstOrNull { sourceUrl != null && it.sourceUrl == sourceUrl }
            val summary =
                BadgePackSummary(
                    id = existing?.id.orEmpty(),
                    name = name.trim().ifEmpty { "自定义徽章包" },
                    sourceUrl = sourceUrl,
                    groupCount = document.groups.size,
                    filterCount = document.filters.size,
                    disabledGroupIds = existing?.disabledGroupIds.orEmpty(),
                )
            BadgePackDraft(payload, ImportedBadgePack(summary, document))
        }

    internal fun saveDraft(
        draft: BadgePackDraft,
        name: String,
        activate: Boolean,
    ): Result<BadgePackSummary> =
        runCatching {
            val pack = draft.pack
            val sourceUrl = pack.sourceUrl
            val normalizedName = name.trim().ifEmpty { "自定义徽章包" }
            val existing = _packs.value.firstOrNull { sourceUrl != null && it.sourceUrl == sourceUrl }
            val now = nowEpochMs()
            val id = existing?.id ?: generatePackId(normalizedName, now)
            val summary =
                pack.summary.copy(
                    id = id,
                    name = normalizedName,
                    importedAtEpochMs = now,
                    disabledGroupIds = existing?.disabledGroupIds.orEmpty(),
                )
            cacheSettings.value.putString(docKey(id), draft.rawJson)
            val updated = _packs.value.filterNot { it.id == id } + summary
            writeIndex(updated)
            _packs.value = updated
            if (activate) {
                preferences.putString(KEY_BADGE_PACK_ACTIVE, id)
                _activePackId.value = id
            }
            if (_activePackId.value == id) {
                _activePack.value = ImportedBadgePack(summary, pack.document)
            }
            summary
        }

    /**
     * Re-downloads the JSON for an URL-imported pack while preserving its name and group toggles.
     */
    suspend fun refreshPack(packId: String): Result<BadgePackSummary> {
        val existing =
            _packs.value.firstOrNull { it.id == packId }
                ?: return Result.failure(IllegalArgumentException("未找到对应的徽章包"))
        val url =
            existing.sourceUrl
                ?: return Result.failure(IllegalStateException("本地粘贴导入的徽章包不支持网络刷新"))
        return try {
            val payload = fetchJson(url)
            val document = BadgePackMatcher.parseDocument(payload)
            val summary =
                existing.copy(
                    importedAtEpochMs = nowEpochMs(),
                    groupCount = document.groups.size,
                    filterCount = document.filters.size,
                )
            cacheSettings.value.putString(docKey(packId), payload.trim())
            val updated = _packs.value.map { if (it.id == packId) summary else it }
            writeIndex(updated)
            _packs.value = updated
            if (_activePackId.value == packId) {
                _activePack.value = ImportedBadgePack(summary = summary, document = document)
            }
            Result.success(summary)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            Result.failure(error)
        }
    }

    /**
     * Selects [packId] as the active badge pack, or `null` to use Yfuse's built-in vector badges.
     */
    fun selectPack(packId: String?) {
        if (packId == null) {
            preferences.remove(KEY_BADGE_PACK_ACTIVE)
            _activePackId.value = null
            _activePack.value = null
            return
        }
        val loaded = loadPack(packId) ?: return
        preferences.putString(KEY_BADGE_PACK_ACTIVE, packId)
        _activePackId.value = packId
        _activePack.value = loaded
    }

    /**
     * Enables or disables a specific badge group within [packId].
     */
    fun setGroupEnabled(
        packId: String,
        groupId: String,
        enabled: Boolean,
    ) {
        val current = _packs.value.firstOrNull { it.id == packId } ?: return
        val nextDisabled =
            if (enabled) {
                current.disabledGroupIds - groupId
            } else {
                current.disabledGroupIds + groupId
            }
        if (nextDisabled == current.disabledGroupIds) return
        val updatedSummary = current.copy(disabledGroupIds = nextDisabled)
        val updatedList = _packs.value.map { if (it.id == packId) updatedSummary else it }
        writeIndex(updatedList)
        _packs.value = updatedList
        if (_activePackId.value == packId) {
            val currentLoaded = _activePack.value
            _activePack.value =
                if (currentLoaded != null) {
                    currentLoaded.copy(summary = updatedSummary)
                } else {
                    loadPack(packId)
                }
        }
    }

    /**
     * Deletes [packId] and its cached JSON payload. Resets to built-in badges if it was active.
     */
    fun deletePack(packId: String) {
        cacheSettings.value.remove(docKey(packId))
        val updated = _packs.value.filterNot { it.id == packId }
        writeIndex(updated)
        _packs.value = updated
        if (_activePackId.value == packId) {
            preferences.remove(KEY_BADGE_PACK_ACTIVE)
            _activePackId.value = null
            _activePack.value = null
        }
    }

    /**
     * Loads the full [ImportedBadgePack] (including groups and filters) for [packId].
     */
    fun loadPack(packId: String): ImportedBadgePack? {
        val summary = _packs.value.firstOrNull { it.id == packId } ?: return null
        val raw = cacheSettings.value.getStringOrNull(docKey(packId)) ?: return null
        val document = runCatching { BadgePackMatcher.parseDocument(raw) }.getOrNull() ?: return null
        return ImportedBadgePack(summary = summary, document = document)
    }

    private suspend fun fetchJson(url: String): String =
        withContext(Dispatchers.Default) {
            httpClient.prepareGet(url).execute { response ->
                check(response.status.isSuccess()) {
                    "下载徽章配置失败（HTTP ${response.status.value}）"
                }
                val channel = response.bodyAsChannel()
                val chunks = ArrayList<ByteArray>()
                var total = 0
                while (!channel.isClosedForRead) {
                    val buffer = channel.readBuffer(16 * 1024)
                    val bytes = buffer.readByteArray()
                    if (bytes.isEmpty()) break
                    total += bytes.size
                    check(total <= MAX_BADGE_PACK_BYTES) {
                        "徽章配置文件超过 8 MB 上限"
                    }
                    chunks.add(bytes)
                }
                val merged = ByteArray(total)
                var offset = 0
                for (chunk in chunks) {
                    chunk.copyInto(merged, destinationOffset = offset)
                    offset += chunk.size
                }
                merged.decodeToString()
            }
        }

    private fun readIndex(): List<BadgePackSummary> {
        val raw = preferences.getStringOrNull(KEY_BADGE_PACK_INDEX) ?: return emptyList()
        return runCatching {
            json.decodeFromString(ListSerializer(BadgePackSummary.serializer()), raw)
        }.getOrDefault(emptyList())
    }

    private fun writeIndex(packs: List<BadgePackSummary>) {
        if (packs.isEmpty()) {
            preferences.remove(KEY_BADGE_PACK_INDEX)
        } else {
            preferences.putString(
                KEY_BADGE_PACK_INDEX,
                json.encodeToString(ListSerializer(BadgePackSummary.serializer()), packs),
            )
        }
    }

    private fun readInitialActiveId(packs: List<BadgePackSummary>): String? {
        val stored = preferences.getStringOrNull(KEY_BADGE_PACK_ACTIVE) ?: return null
        return stored.takeIf { id -> packs.any { it.id == id } }
    }

    private fun docKey(packId: String): String = "$KEY_BADGE_PACK_DOC_PREFIX$packId"

    private fun generatePackId(
        name: String,
        timestampMs: Long,
    ): String {
        val slug =
            name
                .lowercase()
                .replace(Regex("[^a-z0-9]+"), "-")
                .trim('-')
                .take(24)
                .ifEmpty { "pack" }
        val base = "$slug-$timestampMs"
        val existingIds = _packs.value.mapTo(hashSetOf()) { it.id }
        var candidate = base
        var suffix = 2
        while (candidate in existingIds) {
            candidate = "$base-$suffix"
            suffix++
        }
        return candidate
    }
}

internal fun normalizeBadgePackUrl(input: String?): String? {
    val raw = input?.trim() ?: return null
    if (raw.isEmpty() || raw.length > MAX_URL_CHARS) return null
    if (!raw.startsWith("https://", ignoreCase = true) && !raw.startsWith("http://", ignoreCase = true)) {
        return null
    }
    if (raw.any { it.isISOControl() || it == '\\' }) return null
    return runCatching { Url(raw.replace(" ", "%20")) }
        .getOrNull()
        ?.takeIf { it.host.isNotBlank() }
        ?.toString()
}

internal fun deriveNameFromUrl(url: String): String {
    val parsed = runCatching { Url(url) }.getOrNull() ?: return "外部徽章包"
    val lastSegment =
        parsed.segments
            .lastOrNull { it.isNotBlank() }
            ?.removeSuffix(".json")
            ?.removeSuffix(".JSON")
            ?.trim()
    return lastSegment?.takeIf(String::isNotEmpty) ?: parsed.host
}
