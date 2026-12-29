package com.yfuse.core.account

import io.ktor.http.Url
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** Exact login target, independent of per-device registry IDs and failover aliases. */
data class PasswordTarget private constructor(
    val kind: String,
    val endpoint: String,
    val userId: String,
    val username: String,
) {
    companion object {
        fun forServer(
            kind: String,
            address: String,
            userId: String,
            username: String,
        ): PasswordTarget? {
            if (kind !in listOf("Emby", "Jellyfin") || userId.isBlank() || username.isBlank()) return null
            if (!address.startsWith("https://") || address.any { it <= ' ' || it in "@?#\\" }) return null
            val url = runCatching { Url(address) }.getOrNull() ?: return null
            if (url.host.isBlank() || url.port !in 1..65535) return null
            val path = url.encodedPath.trimEnd('/')
            // Avoid ambiguous paths that URL parsers or reverse proxies can normalize differently.
            if ('%' in path || "//" in path || path.split('/').any { it == "." || it == ".." }) return null
            return PasswordTarget(kind, "https://${url.host.lowercase()}:${url.port}$path", userId, username)
        }
    }
}

sealed interface PasswordAction {
    data object Inspect : PasswordAction

    class Use(
        val version: Long,
    ) : PasswordAction

    class Save(
        val version: Long,
        val value: String,
    ) : PasswordAction

    class Delete(
        val version: Long,
    ) : PasswordAction
}

class PasswordStatus(
    val version: Long,
    val saved: Boolean,
    val login: String? = null,
)

class PasswordProblem(
    val notice: String,
) : Exception(notice)

private const val FIELD = "serverPasswordsV1"

/**
 * Only called inside the authenticated account vault. Do not put this field in SavedServer,
 * session handoff, local settings or backup DTOs. Pass raw fields so unrelated domains survive.
 * The write callback must use the same base version in the service's compare-and-swap.
 */
suspend fun editServerPassword(
    fields: JsonObject,
    version: Long,
    target: PasswordTarget,
    action: PasswordAction,
    writeEncrypted: suspend (JsonObject) -> Long,
): PasswordStatus {
    require((fields["schemaVersion"]?.jsonPrimitive?.int ?: 1) == 1)
    require((fields["formatLevel"]?.jsonPrimitive?.int ?: 0) in 0..1)
    require(PasswordTarget.forServer(target.kind, target.endpoint, target.userId, target.username) == target)
    val rows = fields[FIELD]?.jsonArray.orEmpty()
    val identity = JsonArray(listOf(target.kind, target.endpoint, target.userId, target.username).map(::JsonPrimitive))
    val matches = rows.filter { it.jsonObject["target"] == identity }
    require(matches.size <= 1)
    val current = matches.firstOrNull()
    val expected =
        when (action) {
            PasswordAction.Inspect -> return PasswordStatus(version, current != null)
            is PasswordAction.Save -> action.version
            is PasswordAction.Use -> action.version
            is PasswordAction.Delete -> action.version
        }
    if (version != expected) throw PasswordProblem("云端已更新，请重新检查后再操作")
    val next = rows.filterNot { it == current }.toMutableList()
    when (action) {
        is PasswordAction.Use -> {
            val value = requireNotNull(current).jsonObject.getValue("value").jsonPrimitive
            require(value.isString && value.content.length in 1..1024)
            return PasswordStatus(version, true, value.content)
        }
        is PasswordAction.Save -> {
            if (action.value.length !in 1..1024) throw PasswordProblem("请输入 1 至 1024 个字符的服务器密码")
            require(next.size < 256)
            next.add(
                buildJsonObject {
                    current?.jsonObject?.forEach { (name, field) -> put(name, field) }
                    put("target", identity)
                    put("value", action.value)
                },
            )
        }
        is PasswordAction.Delete -> requireNotNull(current)
        PasswordAction.Inspect -> error("Unexpected action")
    }
    val updated = fields.toMutableMap()
    if (next.isEmpty()) updated.remove(FIELD) else updated[FIELD] = JsonArray(next)
    return PasswordStatus(writeEncrypted(JsonObject(updated)), action is PasswordAction.Save)
}
