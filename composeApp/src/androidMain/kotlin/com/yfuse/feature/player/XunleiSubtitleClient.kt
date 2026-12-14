package com.yfuse.feature.player

import com.yfuse.core.cloud.cloudReadBounded
import com.yfuse.core.cloud.withCloudResponse
import com.yfuse.core2.android.AndroidSubtitleDocument
import com.yfuse.core2.android.MAX_EXTERNAL_SUBTITLE_BYTES
import com.yfuse.core2.android.decodeExternalSubtitle
import com.yfuse.core2.api.YExternalSubtitleSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

private const val SEARCH_URL = "https://api-shoulei-ssl.xunlei.com/oracle/subtitle"
private const val SUBTITLE_HOST = "subtitle.v.geilijiasu.com"
private val textExtensions = setOf("srt", "vtt", "ass", "ssa", "smi", "sub", "ttml")
private val simplifiedTag = Regex("""(?i)(?:^|[._ -])(?:chs|zh-cn|zh-hans|chn)(?:[._ -]|$)|简体|简中""")
private val traditionalTag = Regex("""(?i)(?:^|[._ -])(?:cht|zh-tw|zh-hant)(?:[._ -]|$)|繁体|繁中""")
private val bilingualTag = Regex("""(?i)双语|雙語|中英|英中|chs[.&_-]?eng|cht[.&_-]?eng""")

internal class XunleiCandidate(
    val result: OnlineSubtitleResult,
    val url: HttpUrl,
)

/** No media-server cookies, authentication headers, proxy routes or redirects on either request. */
internal class XunleiSubtitleClient(
    base: OkHttpClient? = null,
) {
    private val http by lazy {
        (base?.newBuilder() ?: OkHttpClient.Builder())
            .followRedirects(false)
            .followSslRedirects(false)
            .callTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    suspend fun search(query: String): List<XunleiCandidate> =
        withContext(Dispatchers.IO) {
            require(query.validSubtitleQuery())
            val url =
                SEARCH_URL
                    .toHttpUrl()
                    .newBuilder()
                    .addQueryParameter("name", query.trim())
                    .build()
            parseXunleiResults(read(url, 1024 * 1024).decodeToString())
        }

    suspend fun download(candidate: XunleiCandidate): AndroidSubtitleDocument =
        withContext(Dispatchers.IO) {
            require(candidate.url.isSubtitleUrl())
            val bytes = read(candidate.url, MAX_EXTERNAL_SUBTITLE_BYTES)
            val result = candidate.result
            decodeExternalSubtitle(
                YExternalSubtitleSource("subtitle." + result.format.lowercase(), language = result.language),
                bytes,
            )
        }

    private suspend fun read(
        url: HttpUrl,
        limit: Int,
    ): ByteArray =
        http.newCall(Request.Builder().url(url).build()).withCloudResponse { response ->
            check(response.code == 200)
            response.cloudReadBounded(limit)
        }
}

private fun HttpUrl.isSubtitleUrl(): Boolean =
    isHttps &&
        host == SUBTITLE_HOST &&
        port == 443 &&
        username.isEmpty() &&
        password.isEmpty() &&
        fragment == null &&
        pathSegments.last().substringAfterLast('.', "").lowercase() in textExtensions

private fun JsonObject.field(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull.orEmpty()

internal fun parseXunleiResults(body: String): List<XunleiCandidate> {
    val response = Json.parseToJsonElement(body) as? JsonObject ?: error("Invalid subtitle response")
    check(response.field("code") == "0")
    val entries = response["data"] as? JsonArray ?: error("Missing subtitle results")
    return entries
        .asSequence()
        .filterIsInstance<JsonObject>()
        .mapNotNull { entry ->
            val url = entry.field("url").toHttpUrlOrNull()?.takeIf { it.isSubtitleUrl() } ?: return@mapNotNull null
            val ext =
                url.pathSegments
                    .last()
                    .substringAfterLast('.')
                    .lowercase()
            if (entry.field("ext").let { it.isNotBlank() && !it.equals(ext, true) }) return@mapNotNull null
            val name =
                entry
                    .field("name")
                    .ifBlank { entry.field("simple_name") }
                    .filterNot(Char::isISOControl)
                    .trim()
                    .take(180)
                    .ifEmpty { "未命名字幕" }
            val languages =
                (entry["languages"] as? JsonArray)
                    .orEmpty()
                    .mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                    .filter { it.isNotBlank() && it != "未知语言" }
                    .distinct()
                    .take(3)
            val filters =
                buildSet {
                    if ("简体" in languages || simplifiedTag.containsMatchIn(name)) add(OnlineSubtitleFilter.Simplified)
                    if ("繁体" in languages || traditionalTag.containsMatchIn(name)) add(OnlineSubtitleFilter.Traditional)
                    if (bilingualTag.containsMatchIn(name) ||
                        (isNotEmpty() && languages.any { it in listOf("英语", "英文") })
                    ) {
                        add(OnlineSubtitleFilter.Bilingual)
                    }
                }
            val language =
                filters.joinToString(" · ") { it.label }.ifEmpty {
                    languages.joinToString(" · ").take(22).ifBlank { "语言未知" }
                }
            XunleiCandidate(
                OnlineSubtitleResult(
                    id = url.encodedPath,
                    name = name,
                    format = ext.uppercase(),
                    language = language,
                    filters = filters,
                    durationMs = entry.field("duration").toLongOrNull()?.takeIf { it in 1..86_400_000L } ?: 0L,
                ),
                url,
            )
        }.distinctBy { it.result.id }
        .take(60)
        .toList()
}
