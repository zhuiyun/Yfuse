package com.yfuse.core.account

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ServerPasswordsTest {
    private val target =
        checkNotNull(PasswordTarget.forServer("Jellyfin", "https://media.invalid/base", "u1", "viewer"))

    @Test
    fun exactIdentityAndHttpsOnly() {
        fun at(
            url: String,
            kind: String = "Jellyfin",
            id: String = "u1",
            user: String = "viewer",
        ) = PasswordTarget.forServer(kind, url, id, user)
        assertEquals(target, at("https://media.invalid:443/base/"))
        assertNotEquals(target, at("https://media.invalid:8443/base"))
        assertNotEquals(target, at("https://media.invalid/Base"))
        assertNotEquals(target, at(target.endpoint, id = "u2"))
        assertNotEquals(target, at(target.endpoint, user = "Viewer"))
        assertNotEquals(target, at(target.endpoint, kind = "Emby"))
        assertNull(at(target.endpoint, kind = "Plex"))
        assertNull(at(target.endpoint, id = ""))
        assertNull(at("http://media.invalid/base"))
        assertNull(at("https://media.invalid/base/%2e%2e/other"))
        assertNull(at("https://media.invalid/base%2fother"))
        assertNull(at("https://media.invalid/base//other"))
        assertNull(at("https://viewer@media.invalid/base"))
        assertNull(at("https://media.invalid/base?x=1"))
        assertNull(at("https://media.invalid/base#fragment"))
    }

    @Test
    fun updatePreservesUnknownFieldsInsidePasswordRecord() =
        runTest {
            var fields = JsonObject(emptyMap())

            suspend fun save(
                version: Long,
                value: String,
            ) {
                editServerPassword(fields, version, target, PasswordAction.Save(version, value)) {
                    fields = it
                    version + 1
                }
            }
            save(0, "first-fixture")
            val row =
                fields
                    .getValue("serverPasswordsV1")
                    .jsonArray
                    .single()
                    .jsonObject
            val future = buildJsonObject { put("enabled", true) }
            fields =
                buildJsonObject {
                    put("serverPasswordsV1", JsonArray(listOf(JsonObject(row + ("future" to future)))))
                }
            save(1, "next-fixture")
            val updated =
                fields
                    .getValue("serverPasswordsV1")
                    .jsonArray
                    .single()
                    .jsonObject
            assertEquals(future, updated["future"])
            assertTrue(updated["value"]?.jsonPrimitive?.content == "next-fixture")
        }

    @Test
    fun noImplicitWritesAndNoLossOfUnknownFields() =
        runTest {
            val original = buildJsonObject { put("future", "preserve") }
            var fields = original
            var version = 8L

            suspend fun edit(
                action: PasswordAction,
                identity: PasswordTarget = target,
            ) = editServerPassword(fields, version, identity, action) {
                fields = it
                ++version
            }
            val other = checkNotNull(PasswordTarget.forServer("Emby", target.endpoint, "u1", "viewer"))
            assertFalse(edit(PasswordAction.Inspect).saved)
            assertFails { edit(PasswordAction.Use(version)) }
            assertFails { edit(PasswordAction.Save(version, "")) }
            assertFails { edit(PasswordAction.Save(version, "a".repeat(1025))) }
            assertEquals(8L, version)
            val sample = " synthetic 🔒 Ä "
            val action = PasswordAction.Save(version, sample)
            assertFalse(sample in action.toString())
            edit(action)
            assertFalse(edit(PasswordAction.Inspect, other).saved)
            edit(PasswordAction.Save(version, "other"), other)
            assertFailsWith<PasswordProblem> { edit(PasswordAction.Delete(9)) }
            val result = edit(PasswordAction.Use(version))
            assertTrue(result.login == sample)
            assertFalse(sample in result.toString())
            edit(PasswordAction.Delete(version))
            assertTrue(edit(PasswordAction.Inspect, other).saved)
            edit(PasswordAction.Delete(version), other)
            assertEquals(original, fields)
            assertEquals(12L, version)
            fields = buildJsonObject { put("formatLevel", 99) }
            assertFails { edit(PasswordAction.Save(version, sample)) }
            fields = buildJsonObject { put("serverPasswordsV1", JsonNull) }
            assertFails { edit(PasswordAction.Save(version, sample)) }
            assertEquals(12L, version)
        }
}
