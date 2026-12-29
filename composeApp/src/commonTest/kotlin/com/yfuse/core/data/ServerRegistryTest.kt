package com.yfuse.core.data

import com.russhwolf.settings.MapSettings
import com.russhwolf.settings.Settings
import com.yfuse.core.model.MediaServerKind
import com.yfuse.core.model.SavedServer
import com.yfuse.core.model.ServerRoute
import com.yfuse.core.model.ServersData
import com.yfuse.core.security.SecureStoreException
import com.yfuse.core.security.ServerMigrationCrypto
import com.yfuse.core.security.TestSecureStore
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ServerRegistryTest {
    @Test
    fun changingAnotherServersCardPreservesOrderDefaultAndSessions() {
        val settings = MapSettings()
        val secrets = TestSecureStore()
        val registry = registry(settings, secrets)
        val ids = listOf("a", "b", "c")
        ids.forEach { registry.addOrUpdate(server(it)) }
        registry.setDefault("b")
        val before = registry.data.value
        registry.setAggregation("missing", false)
        registry.setAggregation("c", true)
        assertSame(before, registry.data.value)
        registry.setAggregation("c", false)
        assertTrue(registry.setIcon("c", "🎬", 42L))

        val after = ServerRegistry(settings, secrets).data.value
        assertEquals(before.servers.map { it.id }, after.servers.map { it.id })
        assertEquals("b", after.defaultServer?.id)
        assertEquals(before.servers.map { it.accessToken }, after.servers.map { it.accessToken })
        assertEquals(before.servers.filterNot { it.id == "c" }, after.servers.filterNot { it.id == "c" })
        val updated = after.servers.single { it.id == "c" }
        assertFalse(updated.aggregateEnabled)
        assertEquals("🎬", updated.iconEmoji)
        assertEquals(42L, updated.iconTint)
    }

    @Test
    fun aggregationAndNoteSurviveReloadAndNewCredentials() {
        val settings = MapSettings()
        val secrets = TestSecureStore()
        val original = server("a")
        val registry = registry(settings, secrets)
        registry.addOrUpdate(original)
        assertTrue(original.aggregateEnabled)
        registry.setAggregation(original.id, false)
        assertTrue(registry.rename(original.id, original.serverName, " 客厅 "))
        val reopened = ServerRegistry(settings, secrets)
        assertEquals("客厅", reopened.defaultServer?.note)
        assertEquals(false, reopened.defaultServer?.aggregateEnabled)
        reopened.addOrUpdate(original.copy(accessToken = "new-token"))
        assertEquals("客厅", reopened.defaultServer?.note)
        assertEquals(false, reopened.defaultServer?.aggregateEnabled)
        assertTrue(reopened.replace(original.id, server("b"), note = ""))
        assertEquals("", reopened.defaultServer?.note)
        assertEquals(false, reopened.defaultServer?.aggregateEnabled)
        reopened.setAggregation("b", true)
        assertEquals(true, ServerRegistry(settings, secrets).defaultServer?.aggregateEnabled)
    }

    @Test
    fun selectedOnlineIconSurvivesReloadAndReloginAndCanBeCleared() {
        val settings = MapSettings()
        val secrets = TestSecureStore()
        val original = server("a")
        val url = "https://icons.example/cinema.png"
        val registry = registry(settings, secrets)
        registry.addOrUpdate(original)
        assertTrue(registry.setIcon(original.id, "🎬", 42L, url))

        val reopened = ServerRegistry(settings, secrets)
        reopened.addOrUpdate(original.copy(accessToken = "renewed"))
        assertEquals(url, reopened.serverById(original.id)?.iconUrl)
        assertTrue(reopened.setIcon(original.id, "🎬", 42L, null))
        val cleared = ServerRegistry(settings, secrets).serverById(original.id)
        assertNull(cleared?.iconUrl)
        assertEquals("🎬", cleared?.iconEmoji)
        assertEquals(42L, cleared?.iconTint)
    }

    @Test
    fun httpServersSyncAndReloadWithoutConfirmation() {
        val settings = MapSettings()
        val secrets = TestSecureStore()
        val endpoints = listOf("http://media.example.com:8096", "http://192.168.1.8:8096")
        val servers =
            endpoints.map { endpoint ->
                SavedServer(
                    id = SavedServer.idOf(endpoint, "user"),
                    baseUrl = endpoint,
                    serverName = "HTTP server",
                    userId = "user",
                    userName = "User",
                    accessToken = "token",
                    localCleartextConfirmed = false,
                )
            }
        val registry = registry(settings, secrets)
        assertEquals(2, registry.replaceFromSync(ServersData(servers, servers.first().id)).getOrThrow())

        val restored = registry(settings, secrets).data.value.servers
        assertEquals(endpoints, restored.map { it.baseUrl })
        assertTrue(restored.all { !it.localCleartextConfirmed && it.accessToken == "token" })
    }

    private fun server(
        id: String,
        token: String = "tok-$id",
    ) = SavedServer(id, "https://$id", "name-$id", "u", "user", token)

    private fun registry(
        settings: Settings = MapSettings(),
        secrets: TestSecureStore = TestSecureStore(),
    ) = ServerRegistry(settings, secrets)

    @Test
    fun reselecting_the_current_default_does_not_republish_the_registry() {
        val registry = registry()
        registry.addOrUpdate(server("a"))
        registry.addOrUpdate(server("b"))
        val unchanged = registry.data.value

        registry.setDefault("a")

        // Every registry write restarts the collectors downstream - health probing re-runs across
        // every server and address. Re-selecting the server that is already default is not a
        // change, and it also logged a default_changed that read as an unprompted server switch.
        assertSame(unchanged, registry.data.value)

        registry.setDefault("b")

        assertEquals("b", registry.defaultServer?.id)
    }

    @Test
    fun firstAddedBecomesDefaultAndRemovingItReassignsDefault() {
        val registry = registry()
        registry.addOrUpdate(server("a"))
        registry.addOrUpdate(server("b"))
        assertEquals("a", registry.defaultServer?.id)

        registry.remove("a")

        assertEquals("b", registry.defaultServer?.id)
        registry.remove("b")
        assertNull(registry.defaultServer)
    }

    @Test
    fun tokenIsAbsentFromOrdinarySettingsAndReloadsFromSecureStore() {
        val settings = MapSettings()
        val secrets = TestSecureStore()
        val token = "very-sensitive-bearer-token"
        registry(settings, secrets).addOrUpdate(server("a", token))

        val persisted = requireNotNull(settings.getStringOrNull("servers.data"))
        assertFalse(token in persisted)
        assertFalse("accessToken" in persisted)
        assertFalse("\"t\"" in persisted)
        assertEquals(1, secrets.storedKeys().size)

        val reloaded = registry(settings, secrets)
        assertEquals(token, reloaded.defaultServer?.accessToken)
        assertEquals("name-a", reloaded.defaultServer?.serverName)
    }

    @Test
    fun plex_cloud_token_uses_a_second_secure_slot_and_never_enters_settings() {
        val settings = MapSettings()
        val secrets = TestSecureStore()
        val cloudToken = "plex-cloud-secret"
        val ownerToken = "plex-owner-secret"
        registry(settings, secrets).addOrUpdate(
            server("plex", "pms-token").copy(
                kind = MediaServerKind.Plex,
                cloudAccessToken = cloudToken,
                cloudOwnerAccessToken = ownerToken,
            ),
        )

        val persisted = requireNotNull(settings.getStringOrNull("servers.data"))
        assertFalse(cloudToken in persisted)
        assertFalse(ownerToken in persisted)
        assertEquals(3, secrets.storedKeys().size)
        assertEquals(cloudToken, registry(settings, secrets).defaultServer?.cloudAccessToken)
        assertEquals(ownerToken, registry(settings, secrets).defaultServer?.cloudOwnerAccessToken)
    }

    @Test
    fun jellyfin_provider_kind_survives_encrypted_registry_reload() {
        val settings = MapSettings()
        val secrets = TestSecureStore()
        registry(settings, secrets).addOrUpdate(server("jellyfin").copy(kind = MediaServerKind.Jellyfin))

        assertEquals(MediaServerKind.Jellyfin, registry(settings, secrets).defaultServer?.kind)
    }

    @Test
    fun legacyPlaintextRegistryMigratesOnceAndIsImmediatelySanitized() {
        val settings = MapSettings()
        val secrets = TestSecureStore()
        val saved = server("legacy", "legacy-plaintext-token")
        settings.putString(
            "servers.data",
            Json.encodeToString(
                ServersData.serializer(),
                ServersData(listOf(saved), saved.id),
            ),
        )

        val migrated = registry(settings, secrets)

        assertEquals(saved.accessToken, migrated.defaultServer?.accessToken)
        val persisted = requireNotNull(settings.getStringOrNull("servers.data"))
        assertFalse(saved.accessToken in persisted)
        assertFalse("accessToken" in persisted)
        assertEquals(1, secrets.storedKeys().size)
        assertEquals(saved.accessToken, registry(settings, secrets).defaultServer?.accessToken)
    }

    @Test
    fun failedLegacySecretMigrationPurgesPlaintextAndRequiresLogin() {
        val settings = MapSettings()
        val saved = server("legacy", "must-not-remain")
        settings.putString(
            "servers.data",
            Json.encodeToString(ServersData.serializer(), ServersData(listOf(saved), saved.id)),
        )
        val secrets = TestSecureStore().apply { failWrites = true }

        val loaded = registry(settings, secrets)

        assertTrue(
            loaded.data.value.servers
                .isEmpty(),
        )
        assertFalse("must-not-remain" in settings.getStringOrNull("servers.data").orEmpty())
    }

    @Test
    fun missingOrCorruptedSecureSecretFailsClosedAndRequiresLogin() {
        val settings = MapSettings()
        val secrets = TestSecureStore()
        registry(settings, secrets).addOrUpdate(server("a"))
        secrets.clear()

        assertTrue(
            registry(settings, secrets)
                .data.value.servers
                .isEmpty(),
        )

        registry(settings, secrets).addOrUpdate(server("b"))
        secrets.corruptedKeys += secrets.storedKeys().single()
        assertTrue(
            registry(settings, secrets)
                .data.value.servers
                .isEmpty(),
        )
    }

    @Test
    fun renamePersistsWithoutChangingIdentitySessionOrDefault() {
        val settings = MapSettings()
        val secrets = TestSecureStore()
        val original = server("a")
        val registry = registry(settings, secrets)
        registry.addOrUpdate(original)

        assertTrue(registry.rename(original.id, "  客厅影院  "))

        val renamed = registry(settings, secrets).defaultServer
        assertEquals(original.id, renamed?.id)
        assertEquals("客厅影院", renamed?.serverName)
        assertEquals(original.accessToken, renamed?.accessToken)
    }

    @Test
    fun replacingConnectionKeepsBoundedPersistedAliasesAndReusesOneSecretSlot() {
        val settings = MapSettings()
        val secrets = TestSecureStore()
        val registry = registry(settings, secrets)
        val ids = (0..MAX_SERVER_PREVIOUS_IDS + 2).map { "server-$it" }
        registry.addOrUpdate(server(ids.first()))

        ids.drop(1).forEach { nextId ->
            assertTrue(registry.replace(requireNotNull(registry.defaultServer).id, server(nextId)))
        }

        val reloaded = registry(settings, secrets)
        val latest = requireNotNull(reloaded.defaultServer)
        val expected = ids.dropLast(1).takeLast(MAX_SERVER_PREVIOUS_IDS)
        assertEquals(expected, latest.previousIds.toList())
        expected.forEach { alias -> assertEquals(latest.id, reloaded.serverById(alias)?.id) }
        assertEquals(1, secrets.storedKeys().size)
    }

    @Test
    fun removingServerRemovesItsEncryptedSecret() {
        val secrets = TestSecureStore()
        val registry = registry(secrets = secrets)
        registry.addOrUpdate(server("a"))
        assertEquals(1, secrets.storedKeys().size)

        registry.remove("a")

        assertTrue(secrets.storedKeys().isEmpty())
    }

    @Test
    fun routeMutationsAllowPublicAndLocalHttpWithoutConfirmation() {
        val registry = registry()
        val original =
            SavedServer(
                id = "secure",
                baseUrl = "https://media.example.com",
                serverName = "Emby",
                userId = "u",
                userName = "User",
                accessToken = "token",
            )
        registry.addOrUpdate(original)

        assertTrue(
            registry.setRoutes(
                original.id,
                listOf(
                    ServerRoute(ServerRoute.PRIMARY_ID, "主线路", original.baseUrl),
                    ServerRoute("r2", "公网 HTTP", "http://media.example.com:8096"),
                ),
            ),
        )
        assertTrue(
            registry.setRoutes(
                original.id,
                listOf(
                    ServerRoute(ServerRoute.PRIMARY_ID, "主线路", original.baseUrl),
                    ServerRoute("r2", "家庭 HTTP", "http://192.168.1.8:8096"),
                ),
            ),
        )
        assertTrue(
            registry.setRoutes(
                original.id,
                listOf(ServerRoute("r2", "家庭 HTTP", "http://192.168.1.8:8096")),
                localCleartextConfirmed = true,
            ),
        )
    }

    @Test
    fun failedOldCacheCleanupDoesNotFailCommittedReplacement() {
        val original = server("old")
        val replacement = server("new")
        val cacheKey = "library.cache.${original.id}"
        val backing = MapSettings().apply { putString(cacheKey, "cached-home") }
        val settings =
            object : Settings by backing {
                override fun remove(key: String) {
                    if (key == cacheKey) error("cache storage unavailable")
                    backing.remove(key)
                }
            }
        val registry = registry(settings).apply { addOrUpdate(original) }

        assertTrue(registry.replace(original.id, replacement))
        assertEquals(replacement.id, registry.defaultServer?.id)
        assertEquals("cached-home", backing.getStringOrNull(cacheKey))
    }

    @Test
    fun protectedBackupRoundTripsCredentialsAndRejectsWrongPasswordExpiryAndV1() {
        val source = registry()
        val first =
            SavedServer(
                SavedServer.idOf("https://one.example", "u1"),
                "https://one.example",
                "客厅影院",
                "u1",
                "Alice",
                "secret-one",
                iconUrl = "https://icons.example/cinema.png",
            )
        val second =
            SavedServer(
                SavedServer.idOf("https://two.example", "u2"),
                "https://two.example",
                "Two",
                "u2",
                "Bob",
                "secret-two",
            )
        source.addOrUpdate(first)
        source.addOrUpdate(second)
        source.setDefault(second.id)
        val password = "correct horse battery staple".toCharArray()
        val createdAt = 2_000_000_000L
        val payload = source.exportProtectedBackup(password, createdAt).getOrThrow()
        assertFalse("secret-one" in payload)
        assertFalse("secret-two" in payload)

        val target = registry()
        assertEquals(
            2,
            target.importProtectedBackup(payload, password, createdAt + 1).getOrThrow(),
        )
        assertEquals(second.id, target.defaultServer?.id)
        assertEquals("secret-one", target.serverById(first.id)?.accessToken)
        assertEquals("客厅影院", target.serverById(first.id)?.serverName)
        assertEquals(first.iconUrl, target.serverById(first.id)?.iconUrl)
        assertTrue(
            registry()
                .importProtectedBackup(
                    payload,
                    "incorrect password value".toCharArray(),
                    createdAt + 1,
                ).isFailure,
        )
        assertTrue(
            registry()
                .importProtectedBackup(
                    payload,
                    password,
                    createdAt + ServerMigrationCrypto.DEFAULT_TTL_SECONDS + 1,
                ).isFailure,
        )
        val v1 =
            """{"v":1,"s":[{"b":"https://old.example","u":"u","a":"User","t":"tok"}]}"""
        assertTrue(registry().importProtectedBackup(v1, password, createdAt + 1).isFailure)
        password.fill('\u0000')
    }

    @Test
    fun localCleartextConfirmationPersistsLocallyButIsNotCloudSerializable() {
        val settings = MapSettings()
        val secrets = TestSecureStore()
        val local =
            SavedServer(
                id = SavedServer.idOf("http://192.168.1.8:8096", "u"),
                baseUrl = "http://192.168.1.8:8096",
                serverName = "Home",
                userId = "u",
                userName = "User",
                accessToken = "token",
                localCleartextConfirmed = true,
            )

        registry(settings, secrets).addOrUpdate(local)

        assertTrue(registry(settings, secrets).defaultServer?.localCleartextConfirmed == true)
        assertTrue("\"lc\":true" in settings.getStringOrNull("servers.data").orEmpty())
        val cloudJson =
            Json.encodeToString(
                ServersData.serializer(),
                ServersData(listOf(local), local.id),
            )
        assertFalse("localCleartextConfirmed" in cloudJson)
    }

    @Test
    fun publicHttpCanBeSavedWithoutConfirmation() {
        val cleartext =
            SavedServer(
                id = SavedServer.idOf("http://media.example.com", "u"),
                baseUrl = "http://media.example.com",
                serverName = "Public",
                userId = "u",
                userName = "User",
                accessToken = "token",
            )
        val registry = registry()
        registry.addOrUpdate(cleartext)

        assertEquals("http://media.example.com", registry.defaultServer?.baseUrl)
    }

    @Test
    fun protectedBackupRestoresHttpServersWithoutConfirmation() {
        val http =
            SavedServer(
                id = SavedServer.idOf("http://192.168.1.8:8096", "u"),
                baseUrl = "http://192.168.1.8:8096",
                serverName = "Home",
                userId = "u",
                userName = "User",
                accessToken = "token",
                localCleartextConfirmed = false,
            )
        val source = registry().apply { addOrUpdate(http) }
        val passphrase = "correct horse battery staple".toCharArray()
        val now = 2_000_000_000L
        val payload = source.exportProtectedBackup(passphrase, now).getOrThrow()

        val freshDevice = registry()
        assertEquals(1, freshDevice.importProtectedBackup(payload, passphrase, now + 1).getOrThrow())
        assertTrue(
            freshDevice.data.value.servers
                .isNotEmpty(),
        )
        val confirmedDevice = registry().apply { addOrUpdate(http.copy(localCleartextConfirmed = true)) }
        assertEquals(1, confirmedDevice.importProtectedBackup(payload, passphrase, now + 1).getOrThrow())
        assertTrue(confirmedDevice.defaultServer?.localCleartextConfirmed == true)
        passphrase.fill('\u0000')
    }

    @Test
    fun aSynchronousCommitThatStorageRefusesThrowsAndPublishesNothing() {
        val settings = MapSettings()
        val secrets = TestSecureStore()
        val registry = registry(settings, secrets).apply { addOrUpdate(server("a")) }
        secrets.failWrites = true

        assertFailsWith<SecureStoreException> { registry.addOrUpdate(server("b")) }

        assertEquals(
            listOf("a"),
            registry.data.value.servers
                .map { it.id },
        )
        secrets.failWrites = false
        registry.addOrUpdate(server("c"))
        assertEquals(
            listOf("a", "c"),
            registry(settings, secrets)
                .data.value.servers
                .map { it.id },
        )
    }

    @Test
    fun aPersistDispatcherPublishesAtOnceAndWritesStorageOffTheCallingThread() =
        runTest {
            val settings = MapSettings()
            val secrets = TestSecureStore()
            val registry =
                ServerRegistry(settings, secrets, persistDispatcher = StandardTestDispatcher(testScheduler))

            registry.addOrUpdate(server("a"))
            registry.addOrUpdate(server("b"))
            assertTrue(registry.rename("a", "Renamed"))

            // Published to every reader, while the caller's thread has not touched storage.
            assertEquals(
                listOf("a", "b"),
                registry.data.value.servers
                    .map { it.id },
            )
            assertNull(settings.getStringOrNull("servers.data"))
            assertTrue(secrets.storedKeys().isEmpty())

            testScheduler.advanceUntilIdle()

            val restored = registry(settings, secrets).data.value
            assertEquals(listOf("Renamed", "name-b"), restored.servers.map { it.serverName })
            assertEquals(listOf("tok-a", "tok-b"), restored.servers.map { it.accessToken })
            assertEquals("a", restored.defaultServerId)

            registry.remove("a")
            testScheduler.advanceUntilIdle()
            assertEquals(
                listOf("b"),
                registry(settings, secrets)
                    .data.value.servers
                    .map { it.id },
            )
            assertEquals(1, secrets.storedKeys().size)
        }

    @Test
    fun aRefusedDeferredPersistKeepsStorageWholeAndIsRetriedFromWhatStorageHolds() =
        runTest {
            val settings = MapSettings()
            val secrets = TestSecureStore()
            val registry =
                ServerRegistry(settings, secrets, persistDispatcher = StandardTestDispatcher(testScheduler))
            registry.addOrUpdate(server("a"))
            testScheduler.advanceUntilIdle()

            secrets.failWrites = true
            registry.addOrUpdate(server("a", token = "rotated"))
            registry.addOrUpdate(server("b"))
            testScheduler.runCurrent()

            // This session keeps working from memory; storage still holds the old registry whole.
            assertEquals("rotated", registry.serverById("a")?.accessToken)
            assertEquals(
                listOf("tok-a"),
                registry(settings, secrets)
                    .data.value.servers
                    .map { it.accessToken },
            )

            secrets.failWrites = false
            testScheduler.advanceUntilIdle()

            assertEquals(
                listOf("rotated", "tok-b"),
                registry(settings, secrets)
                    .data.value.servers
                    .map { it.accessToken },
            )
        }

    @Test
    fun aDeferredPersistThatKeepsFailingRollsMemoryBackToStorageAndReportsIt() =
        runTest {
            val settings = MapSettings()
            val secrets = TestSecureStore()
            val registry =
                ServerRegistry(settings, secrets, persistDispatcher = StandardTestDispatcher(testScheduler))
            registry.addOrUpdate(server("a"))
            testScheduler.advanceUntilIdle()
            val failures = mutableListOf<Throwable>()
            val collector = launch { registry.persistFailures.collect { failures += it } }
            testScheduler.runCurrent()

            secrets.failWrites = true
            registry.addOrUpdate(server("b"))
            assertEquals(
                listOf("a", "b"),
                registry.data.value.servers
                    .map { it.id },
            )
            testScheduler.advanceUntilIdle()

            // Every attempt was refused: the session shows what storage holds, and says why.
            assertEquals(
                listOf("a"),
                registry.data.value.servers
                    .map { it.id },
            )
            assertEquals(1, failures.size)
            assertEquals(
                listOf("a"),
                registry(settings, secrets)
                    .data.value.servers
                    .map { it.id },
            )
            collector.cancel()
        }
}
