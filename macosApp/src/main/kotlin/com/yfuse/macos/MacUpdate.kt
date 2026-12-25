package com.yfuse.macos

import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import java.awt.Desktop
import java.net.URI

internal class MacUpdate(
    val version: String,
    private val url: URI,
) {
    fun open() = Desktop.getDesktop().browse(url)
}

// Only published macOS releases from the project can be offered, never an Android build or a CI artifact.
internal fun newestMacRelease(
    rows: JsonArray,
    arch: String,
    current: String,
): MacUpdate? {
    val target =
        when (arch) {
            "aarch64", "arm64" -> "arm64"
            "x86_64", "amd64" -> "x86_64"
            else -> return null
        }
    val names = Regex("Yfuse-([0-9][.][0-9][.][0-9])-$target[.]dmg")
    return rows
        .filterIsInstance<JsonObject>()
        .mapNotNull { release ->
            if (release.str("draft") != "false" || release.str("prerelease") != "false") return@mapNotNull null
            val tag = release.str("tag_name")?.takeIf { it.matches(Regex("[a-zA-Z0-9._-]+")) } ?: return@mapNotNull null
            val name =
                release.array("assets").mapNotNull { it.str("name") }.firstOrNull { names.matches(it) }
                    ?: return@mapNotNull null
            val version = names.matchEntire(name)!!.groupValues[1]
            if (version <= current) return@mapNotNull null
            MacUpdate(version, URI("https://github.com/zhuiyun/Yfuse/releases/download/$tag/$name"))
        }.maxByOrNull { it.version }
}

internal suspend fun macUpdate(): MacUpdate? =
    httpClient().use { client ->
        val response =
            client
                .get("https://api.github.com/repos/zhuiyun/Yfuse/releases?per_page=50") {
                    header("User-Agent", "Yfuse-macOS")
                }.checked()
        newestMacRelease(
            wireJson.parseToJsonElement(response.bodyAsText()).jsonArray,
            System.getProperty("os.arch"),
            MacBuildConfig.VERSION_NAME,
        )
    }
