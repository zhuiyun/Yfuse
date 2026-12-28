package com.yfuse.macos

import com.yfuse.backend.BackendAccess
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MacAccountTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun protocol2CryptoAndGzipSyncDocumentRoundTrip() {
        val salt = MacVaultCrypto.randomBytes(16)
        val keys = MacVaultCrypto.deriveAccountKeys("StrongPass123!".toCharArray(), salt, 100_000)
        try {
            assertEquals(32, keys.authKey.size)
            assertEquals(32, keys.wrapKey.size)
            assertFalse(keys.authKey.contentEquals(keys.wrapKey))

            val vaultKey = MacVaultCrypto.generateVaultKey()
            val wrapped = MacVaultCrypto.wrapAccountVaultKey(vaultKey, keys.wrapKey, keyVersion = 1)
            val unwrapped = MacVaultCrypto.unwrapAccountVaultKey(wrapped, keys.wrapKey, keyVersion = 1)
            assertTrue(vaultKey.contentEquals(unwrapped))

            val small = """{"schemaVersion":1,"hello":"world"}"""
            val smallEncoded = checkNotNull(MacVaultCrypto.encodeSyncDocument(small))
            assertEquals(small, MacVaultCrypto.decodeSyncDocument(smallEncoded))

            val big = """{"schemaVersion":1,"padding":"${"abcdef0123456789".repeat(20_000)}"}"""
            val bigEncoded = checkNotNull(MacVaultCrypto.encodeSyncDocument(big))
            assertTrue(bigEncoded.size < MacVaultCrypto.MAX_SYNC_PLAINTEXT_BYTES)
            assertEquals(0x1f.toByte(), bigEncoded[0])
            assertEquals(0x8b.toByte(), bigEncoded[1])
            assertEquals(big, MacVaultCrypto.decodeSyncDocument(bigEncoded))
        } finally {
            keys.wipe()
        }
    }

    @Test
    fun protocol2LoginRestoresAndroidCloudSnapshotAndUploadPreservesAndroidDomains(): Unit =
        runBlocking {
            val password = "YfusePassword2026!"
            val salt = MacVaultCrypto.randomBytes(16)
            val iterations = 100_000
            val keys = MacVaultCrypto.deriveAccountKeys(password.toCharArray(), salt, iterations)
            val vaultKey = MacVaultCrypto.generateVaultKey()
            val wrappedVault = MacVaultCrypto.wrapAccountVaultKey(vaultKey, keys.wrapKey, keyVersion = 1)

            // Build an Android CloudSyncSnapshotV1 containing Emby + Plex + Android-only domains.
            val androidCloudJson =
                """
                {
                  "schemaVersion": 1,
                  "formatLevel": 1,
                  "servers": {
                    "servers": [
                      {
                        "id": "https://emby.example.com#u1",
                        "baseUrl": "https://emby.example.com",
                        "serverName": "家庭 Emby",
                        "userId": "u1",
                        "userName": "alice",
                        "accessToken": "tok-emby-123",
                        "kind": "Emby"
                      },
                      {
                        "id": "https://plex.example.com#p1",
                        "baseUrl": "https://plex.example.com",
                        "serverName": "Android Plex",
                        "userId": "p1",
                        "userName": "alice",
                        "accessToken": "tok-plex-999",
                        "kind": "Plex"
                      }
                    ],
                    "defaultServerId": "https://emby.example.com#u1"
                  },
                  "appearance": {
                    "themeMode": "Light",
                    "reduceMotion": true,
                    "reduceTransparency": false,
                    "largeText": false
                  },
                  "danmaku": { "enabled": true, "customKey": "keep-me" },
                  "skipTimesBySeries": { "s1": { "introEndMs": 90000 } },
                  "futureAndroidField": { "nested": 42 },
                  "personal": {
                    "schemaVersion": 1,
                    "entries": [
                      {
                        "profileId": "default",
                        "collection": "Favorite",
                        "media": {
                          "mediaKey": "tmdb:100",
                          "title": "星际穿越",
                          "mediaType": "Movie",
                          "tmdbId": 100,
                          "year": 2014,
                          "serverId": "https://emby.example.com#u1",
                          "serverItemId": "m100"
                        },
                        "stamp": { "counter": 10, "deviceId": "phone" }
                      }
                    ]
                  }
                }
                """.trimIndent()

            val encryptedCloud =
                MacVaultCrypto.encrypt(
                    key = vaultKey,
                    plaintext = androidCloudJson.encodeToByteArray(),
                    aad = MacAccountService.syncAad("user-1", version = 3L, keyVersion = 1),
                )

            var uploadedPayloadNonce = ""
            var uploadedPayloadCiphertext = ""
            var loggedOut = false

            val engine =
                MockEngine { request ->
                    val path = request.url.encodedPath
                    val headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
                    when {
                        path == "/api/v1/auth/prelogin" ->
                            respond(
                                """{"authProtocol":2,"kdf":"PBKDF2-HMAC-SHA256","kdfIterations":$iterations,"kdfSalt":"${MacVaultCrypto.toBase64Url(salt)}"}""",
                                HttpStatusCode.OK,
                                headers,
                            )

                        path == "/api/v1/auth/login" -> {
                            val body = request.body.toByteArray().decodeToString()
                            assertTrue(body.contains(MacVaultCrypto.toBase64Url(keys.authKey)))
                            assertFalse(body.contains(password))
                            respond(
                                """
                                {
                                  "user": {"id":"user-1","username":"alice","nickname":"Alice","avatarId":2,"createdAtEpochMs":1000,"updatedAtEpochMs":2000},
                                  "accessToken": "acc-1",
                                  "accessExpiresAtEpochMs": 9999999999999,
                                  "refreshToken": "ref-1",
                                  "refreshExpiresAtEpochMs": 9999999999999,
                                  "authProtocol": 2,
                                  "vault": {
                                    "keyVersion": 1,
                                    "wrapVersion": 2,
                                    "nonce": "${MacVaultCrypto.toBase64Url(wrappedVault.nonce)}",
                                    "wrappedKey": "${MacVaultCrypto.toBase64Url(wrappedVault.ciphertext)}"
                                  }
                                }
                                """.trimIndent(),
                                HttpStatusCode.OK,
                                headers,
                            )
                        }

                        path == "/api/v1/account/sync" && request.method == HttpMethod.Get ->
                            respond(
                                """
                                {
                                  "version": 3,
                                  "updatedAtEpochMs": 1700000000000,
                                  "payload": {
                                    "schemaVersion": 1,
                                    "algorithm": "AES-256-GCM",
                                    "keyVersion": 1,
                                    "nonce": "${MacVaultCrypto.toBase64Url(encryptedCloud.nonce)}",
                                    "ciphertext": "${MacVaultCrypto.toBase64Url(encryptedCloud.ciphertext)}"
                                  }
                                }
                                """.trimIndent(),
                                HttpStatusCode.OK,
                                headers,
                            )

                        path == "/api/v1/account/sync" && request.method == HttpMethod.Put -> {
                            val reqObj = json.parseToJsonElement(request.body.toByteArray().decodeToString()).jsonObject
                            assertEquals("3", reqObj["baseVersion"]?.jsonPrimitive?.content)
                            val pObj = reqObj["payload"]!!.jsonObject
                            uploadedPayloadNonce = pObj["nonce"]!!.jsonPrimitive.content
                            uploadedPayloadCiphertext = pObj["ciphertext"]!!.jsonPrimitive.content
                            respond("""{"version":4,"updatedAtEpochMs":1700000005000}""", HttpStatusCode.OK, headers)
                        }

                        path == "/api/v1/auth/logout" -> {
                            loggedOut = true
                            respond("{}", HttpStatusCode.OK, headers)
                        }

                        else -> error("Unexpected request: ${request.method} $path")
                    }
                }

            val vault = SessionVault()
            MacAccountService(
                vault = vault,
                engine = engine,
                baseUrl = "https://account.test.invalid",
                backendAccess = BackendAccess(enabled = true),
                pbkdf2Iterations = iterations,
            ).use { service ->
                val signedIn = service.login("alice", password.toCharArray())
                assertEquals("alice", signedIn.session.user.username)
                assertEquals(3L, signedIn.syncVersion)
                assertTrue(signedIn.cloudHasData)

                // Restore Android snapshot onto empty macOS snapshot
                val outcome = service.restoreFromCloud(MacAppSnapshot())
                assertEquals(1, outcome.importedServers)
                assertEquals(1, outcome.skippedNonEmbyServers)
                assertEquals(1, outcome.snapshot.servers.size)
                assertEquals("家庭 Emby", outcome.snapshot.servers.single().name)
                assertEquals("tok-emby-123", service.serverSessions().first { it.serverName == "家庭 Emby" }.accessToken)
                assertEquals("tok-emby-123", outcome.snapshot.servers.single().accessToken)
                assertEquals("Light", outcome.snapshot.appearance.theme)
                assertTrue(outcome.snapshot.appearance.reduceMotion)
                assertEquals(listOf("星际穿越"), outcome.snapshot.favorites.map { it.title })

                // Upload from macOS and verify Android-only fields + Plex server survived intact
                val uploadedState = service.uploadToCloud(outcome.snapshot)
                assertEquals(4L, uploadedState.syncVersion)
                val plain =
                    MacVaultCrypto.decrypt(
                        key = vaultKey,
                        payload =
                            MacAesGcmPayload(
                                MacVaultCrypto.fromBase64Url(uploadedPayloadNonce),
                                MacVaultCrypto.fromBase64Url(uploadedPayloadCiphertext),
                            ),
                        aad = MacAccountService.syncAad("user-1", version = 4L, keyVersion = 1),
                    )
                val uploadedObj: JsonObject = json.parseToJsonElement(MacVaultCrypto.decodeSyncDocument(plain)).jsonObject
                assertNotNull(uploadedObj["danmaku"])
                assertNotNull(uploadedObj["skipTimesBySeries"])
                assertEquals("42", uploadedObj["futureAndroidField"]!!.jsonObject["nested"]!!.jsonPrimitive.content)
                val serversAfter = uploadedObj["servers"]!!.jsonObject["servers"]!!.jsonArray
                assertEquals(2, serversAfter.size)
                assertTrue(serversAfter.any { it.jsonObject["kind"]?.jsonPrimitive?.content == "Plex" })

                // Logout wipes refresh token & vault key
                service.logout()
                assertTrue(loggedOut)
                assertEquals(MacAccountState.SignedOut, service.state)
                assertNull(vault.read("account:refresh_token"))
                assertNull(vault.read("account:vault_key"))
                assertNotEquals(null, vault.read("account:protocol2_names"))
            }
            keys.wipe()
            vaultKey.fill(0)
        }
}
