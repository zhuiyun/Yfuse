package com.yfuse.macos

import com.yfuse.desktop.ServerAccess
import com.yfuse.core.model.MediaServerKind
import com.yfuse.core.model.SavedServer
import com.yfuse.core.model.ServersData
import com.yfuse.desktop.ServerDraft
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import java.nio.file.Files
import kotlin.test.*

class MacServerSessionsTest {
    private val server = MacServerConfig(
        "mac", "家庭影院", "https://cinema.invalid/emby", "viewer", "user", "local-session", deviceId = "mac-device",
    )
    private val remote = SavedServer(
        id = "mobile", serverName = "家庭影院", baseUrl = server.baseUrl + "/", userId = server.userId,
        userName = server.username, accessToken = "cloud-session", iconEmoji = "🎬", iconTint = 0xff5588eeL,
    )

    private fun fields(vararg servers: SavedServer) = JsonObject(mapOf(
        "servers" to wireJson.encodeToJsonElement(ServersData.serializer(), ServersData(servers.toList(), servers.first().id)),
    ))

    @Test
    fun restoreAndBackupPreserveSettingsWithoutOpeningADeferredSession() {
        val route = com.yfuse.core.model.ServerRoute("primary", "主线路", remote.baseUrl)
        val saved = remote.copy(note = "我的电影", aggregateEnabled = false, routes = listOf(route))
        val gate = object : Vault by SessionVault() {
            override fun read(key: String): String? = error("unexpected vault request")
        }
        MacAccountService(vault = gate).use { service ->
            val snapshot = service.applyCloudFieldsToMacSnapshot(MacAppSnapshot(), fields(saved), 2).snapshot
            val local = checkNotNull(snapshot.active)
            assertEquals(saved.note, local.note)
            assertEquals(false, local.aggregateEnabled)
            assertEquals(listOf(route), local.routes)
            val pending = local.copy(note = "周末", accessToken = "", accessPending = true)
            val document = service.buildCloudDocumentFromMacSnapshot(snapshot.copy(servers = listOf(pending)), fields(saved))
            val restored = wireJson.decodeFromJsonElement(
                ServersData.serializer(), wireJson.parseToJsonElement(document).jsonObject.getValue("servers"),
            ).servers.single()
            assertEquals(saved.copy(note = "周末"), restored)
        }
    }

    @Test
    fun restorePreservesWorkingSessionHistoryAndOtherLocalServers() {
        val other = server.copy(id = "other", baseUrl = "https://office.invalid")
        val film = MacMediaItem("1", server.id, "影片")
        val before = MacAppSnapshot(
            servers = listOf(server, other), activeServerId = server.id, favorites = listOf(film),
            watchlist = listOf(film), history = listOf(film.history()), hiddenHistory = mapOf("mac:2" to 123L),
        )
        val vault = SessionVault()
        MacAccountService(vault = vault).use { service ->
            val fresh = service.applyCloudFieldsToMacSnapshot(before, fields(remote), 4).snapshot
            assertEquals(remote.accessToken, fresh.active?.accessToken)
            val verified = service.applyCloudFieldsToMacSnapshot(before, fields(remote), 4, setOf(server.id)).snapshot
            assertEquals(server.accessToken, verified.active?.accessToken)
            val after = service.applyCloudFieldsToMacSnapshot(before, fields(remote.copy(accessToken = "")), 4).snapshot
            assertEquals(listOf(remote.id, other.id), after.servers.map { it.id })
            assertEquals(server.accessToken, after.active?.accessToken)
            assertEquals(remote.iconEmoji, after.active?.iconEmoji)
            assertEquals("mobile:1", after.favorites.single().key)
            assertEquals("mobile:1", after.watchlist.single().key)
            assertEquals("mobile:1", after.history.single().item().key)
            assertEquals(123L, after.hiddenHistory["mobile:2"])
            val file = Files.createTempDirectory("yfuse-mock-restore-").resolve("state.json").toFile()
            try {
                MacLocalStore(file, vault).save(after)
                assertFalse(file.readText().contains(server.accessToken))
                assertFalse(file.parentFile.resolve("state.json.bak").readText().contains(server.accessToken))
                assertEquals(server.accessToken, MacLocalStore(file, vault).load().active?.accessToken)
            } finally {
                file.parentFile.deleteRecursively()
            }
        }
    }

    @Test
    fun restoreDoesNotDiscardAnUnopenedKeychainItem() {
        val vault = SessionVault()
        vault.put("server:mac", server.accessToken)
        val local = MacAppSnapshot(servers = listOf(server.copy(accessToken = "", accessPending = true)))
        MacAccountService(vault = vault).use { service ->
            val same = service.applyCloudFieldsToMacSnapshot(local, fields(remote.copy(id = server.id)), 2).snapshot
            assertTrue(same.servers.single().accessPending)
            assertEquals("", same.servers.single().accessToken)
            val moved = service.applyCloudFieldsToMacSnapshot(local, fields(remote.copy(accessToken = "")), 2).snapshot
            assertEquals("mobile", moved.servers.single().id)
            assertEquals(server.accessToken, moved.servers.single().accessToken)
            assertFalse(moved.servers.single().accessPending)
            val different = service.applyCloudFieldsToMacSnapshot(local, fields(remote.copy(id = server.id, userId = "other")), 2).snapshot
            assertFalse(different.servers.single().accessPending)
            assertEquals(remote.accessToken, different.servers.single().accessToken)
        }
    }

    @Test
    fun missingOrInvalidDataCannotReplaceAnExistingCredential() {
        val saved = remote.copy(id = server.id)
        MacAccountService(vault = SessionVault()).use { service ->
            val before = MacAppSnapshot(servers = listOf(server))
            val empty = before.copy(servers = listOf(server.copy(accessToken = "")))
            val other = saved.copy(id = "secondary", userId = "another")
            val next = service.buildCloudDocumentFromMacSnapshot(empty, fields(saved, other))
            val servers = wireJson.decodeFromJsonElement(
                ServersData.serializer(), wireJson.parseToJsonElement(next).jsonObject.getValue("servers"),
            ).servers
            assertEquals(listOf(saved, other), servers)
            assertFails { service.buildCloudDocumentFromMacSnapshot(empty, null) }
            assertFails { service.buildCloudDocumentFromMacSnapshot(empty, fields(saved.copy(userId = "x"))) }
            assertFails { service.applyCloudFieldsToMacSnapshot(before, fields(saved, saved), 3) }
            assertFails {
                service.applyCloudFieldsToMacSnapshot(before, fields(saved.copy(baseUrl = "https://other.invalid", accessToken = "")), 3)
            }
        }
        assertEquals(ServerAccess.Refused, ApiProblem(401).serverAccess())
        assertEquals(ServerAccess.Forbidden, ApiProblem(403).serverAccess())
        assertEquals(ServerAccess.Unavailable, java.io.IOException().serverAccess())
        assertFalse(ServerAccess.Unavailable.needsSignIn)
        assertFalse(ServerAccess.Forbidden.needsSignIn)
    }

    @Test
    fun sessionRecoveryVerifiesTheExactUserHostAndServiceBeforeUse(): Unit = runBlocking {
        var requests = 0
        val engine = MockEngine { req ->
            requests++
            assertEquals("cinema.invalid", req.url.host)
            assertEquals("/emby/Users/user/Items", req.url.encodedPath)
            assertEquals("1", req.url.parameters["Limit"])
            assertEquals(remote.accessToken, req.headers["X-Emby-Token"])
            assertEquals("mac-device", req.headers["X-Emby-Device-Id"])
            assertTrue(req.headers["Authorization"].orEmpty().contains("Token=\"cloud-session\""))
            assertTrue(req.headers["X-Emby-Authorization"].orEmpty().contains("Yfuse macOS"))
            assertFalse(req.url.toString().contains(remote.accessToken))
            if (requests == 3) respond("{}", HttpStatusCode.Unauthorized) else respond("""{"Items":[]}""")
        }
        MacEmbyClient(HttpClient(engine)).use { api ->
            for (invalid in listOf(
                remote.copy(userId = "other"), remote.copy(kind = MediaServerKind.Plex),
                remote.copy(baseUrl = "https://cinema.invalid.evil.invalid/emby"), remote.copy(accessToken = ""),
                remote.copy(accessToken = server.accessToken),
            )) assertNull(api.recoverSession(server, listOf(invalid)))
            assertNull(api.recoverSession(server, listOf(remote, remote.copy(id = "duplicate"))))
            assertEquals(0, requests)
            for (kind in listOf(MediaServerKind.Emby, MediaServerKind.Jellyfin)) {
                val next = api.recoverSession(server.copy(serverKind = kind.name), listOf(remote.copy(kind = kind)))
                assertEquals(remote.accessToken, next?.accessToken)
                assertEquals(server.id, next?.id)
            }
            assertEquals(401, assertFailsWith<ApiProblem> { api.recoverSession(server, listOf(remote)) }.status)
            assertEquals(3, requests)
        }
    }

    @Test
    fun pasteParsesServerPartsAndResetTrustAfterAnyAddressEdit() {
        val form = ServerDraft()
        form.editAddress("https://media.invalid:8920/library")
        assertEquals("media.invalid", form.host)
        assertEquals("8920", form.port)
        assertEquals("/library", form.path)
        form.editAddress("http://media.invalid")
        assertEquals("http://media.invalid", form.address)
        form.allowHttp = true
        form.editPort("8096")
        assertFalse(form.allowHttp)
        form.allowHttp = true
        form.editPath("emby")
        assertFalse(form.allowHttp)
        assertEquals("http://media.invalid:8096/emby", form.address)
    }
}
