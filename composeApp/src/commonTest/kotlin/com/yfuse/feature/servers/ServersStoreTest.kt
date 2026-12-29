package com.yfuse.feature.servers

import app.cash.turbine.test
import com.arkivanov.mvikotlin.core.store.Store
import com.arkivanov.mvikotlin.extensions.coroutines.labels
import com.arkivanov.mvikotlin.extensions.coroutines.states
import com.arkivanov.mvikotlin.main.store.DefaultStoreFactory
import com.russhwolf.settings.MapSettings
import com.yfuse.core.data.AuthedServer
import com.yfuse.core.data.ServerRegistry
import com.yfuse.core.model.MediaServerKind
import com.yfuse.core.model.SavedServer
import com.yfuse.core.network.LocalNetworkPermissionRequiredException
import com.yfuse.core.personal.PersonalLibraryRepository
import com.yfuse.core.security.TestSecureStore
import com.yfuse.feature.authRoutes
import com.yfuse.feature.json
import com.yfuse.feature.testRegistry
import com.yfuse.feature.testRepo
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ServersStoreTest {
    @BeforeTest fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterTest fun tearDown() = Dispatchers.resetMain()

    private fun store(
        registry: ServerRegistry,
        quickConnectGateway: QuickConnectGateway = UnsupportedQuickConnectGateway,
        nowEpochMs: () -> Long = { System.currentTimeMillis() },
        onAuthenticated: (String) -> Unit = {},
        handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData,
    ): Store<ServersIntent, ServersState, ServersLabel> =
        ServersStoreFactory(
            storeFactory = DefaultStoreFactory(),
            repo = testRepo(handler = handler),
            registry = registry,
            quickConnectGateway = quickConnectGateway,
            nowEpochMs = nowEpochMs,
            onAuthenticated = onAuthenticated,
        ).create()

    @Test
    fun recoveredLoginRejectsRedirectsAndOtherUsers() =
        runTest {
            val saved =
                SavedServer(
                    id = "sample",
                    baseUrl = "https://media.invalid/base",
                    serverName = "Fixture",
                    userName = "viewer",
                    userId = "u1",
                    accessToken = "synthetic-old",
                    kind = MediaServerKind.Emby,
                )
            var requests = 0
            val repo =
                testRepo { request ->
                    requests++
                    assertEquals("https://media.invalid/base/Users/AuthenticateByName", request.url.toString())
                    when (requests) {
                        1, 2, 3 ->
                            respond(
                                "",
                                listOf(
                                    HttpStatusCode.Found,
                                    HttpStatusCode.TemporaryRedirect,
                                    HttpStatusCode.PermanentRedirect,
                                )[
                                    requests -
                                        1,
                                ],
                                io.ktor.http.headersOf(
                                    "Location",
                                    listOf(
                                        "https://media.invalid/other",
                                        "http://media.invalid/base",
                                        "https://elsewhere.invalid/base",
                                    )[requests - 1],
                                ),
                            )
                        4 -> json("""{"AccessToken":"synthetic","User":{"Id":"u2","Name":"viewer"}}""")
                        5 -> json("""{"AccessToken":"synthetic","User":{"Id":"u1","Name":"other"}}""")
                        else -> json("""{"AccessToken":"synthetic","User":{"Id":"u1","Name":"viewer"}}""")
                    }
                }
            assertTrue(repo.renewWithPassword(saved.copy(baseUrl = "http://media.invalid"), "fixture").isFailure)
            assertEquals(0, requests)
            repeat(5) {
                assertTrue(repo.renewWithPassword(saved, "fixture").isFailure)
                assertEquals(it + 1, requests)
            }
            assertTrue(repo.renewWithPassword(saved, "fixture").isSuccess)
        }

    @Test
    fun recoveredPasswordOnlyRenewsTheSelectedHttpsIdentity() =
        runTest {
            for (kind in listOf(MediaServerKind.Emby, MediaServerKind.Jellyfin)) {
                val registry = ServerRegistry(MapSettings(), TestSecureStore())
                val server =
                    SavedServer(
                        id = "original-id",
                        baseUrl = "https://media.invalid/emby",
                        serverName = "Library",
                        userId = "u1",
                        userName = "viewer",
                        accessToken = "synthetic-old",
                        kind = kind,
                    )
                registry.addOrUpdate(server)
                var posts = 0
                val synthetic = "synthetic-only-login"
                val store =
                    store(registry) { request ->
                        if (request.method.value == "POST") {
                            assertEquals("media.invalid", request.url.host)
                            assertEquals("https", request.url.protocol.name)
                            assertEquals("/emby/Users/AuthenticateByName", request.url.encodedPath)
                            assertTrue(synthetic in request.body.toByteArray().decodeToString())
                            posts++
                        }
                        authRoutes(
                            request,
                            authBody = """{"AccessToken":"synthetic-new","User":{"Id":"u1","Name":"viewer"}}""",
                        )
                    }
                store.states.first { it.servers.isNotEmpty() }
                store.accept(ServersIntent.EditServer(server))
                val ready = store.state
                val target = requireNotNull(ready.passwordTarget())
                val intent = ServersIntent.LoginWithPassword(target, synthetic)
                assertTrue(intent.connectsToServer())
                assertFalse(synthetic in intent.toString())
                assertFalse(synthetic in ready.form.copy(password = synthetic).toString())
                assertNull(ready.copy(form = ready.form.copy(https = false)).passwordTarget())
                assertNull(ready.copy(form = ready.form.copy(kind = MediaServerKind.Plex)).passwordTarget())
                assertNull(ready.copy(form = ready.form.copy(username = "another")).passwordTarget())
                assertNull(ready.copy(form = ready.form.copy(basePath = "/other")).passwordTarget())
                store.accept(ServersIntent.HostChanged("elsewhere.invalid"))
                store.accept(intent)
                assertEquals(0, posts)
                store.accept(ServersIntent.EditServer(server))
                store.labels.test {
                    store.accept(intent)
                    assertEquals(ServersLabel.ServerAdded(first = false), awaitItem())
                    cancelAndConsumeRemainingEvents()
                }
                assertEquals(1, posts)
                assertEquals("original-id", registry.defaultServer?.id)
                assertEquals("synthetic-new", registry.defaultServer?.accessToken)
                assertTrue(
                    store.state.form.password
                        .isEmpty(),
                )
                store.dispose()
            }
        }

    @Test
    fun submit_adds_http_server_without_confirmation_and_emits_label() =
        runTest {
            val registry = ServerRegistry(MapSettings(), TestSecureStore())
            val authenticated = mutableListOf<String>()
            val store =
                store(
                    registry = registry,
                    onAuthenticated = authenticated::add,
                ) { req -> authRoutes(req) }
            store.accept(ServersIntent.ProtocolChanged(https = false))
            store.accept(ServersIntent.HostChanged("192.168.1.8"))
            store.accept(ServersIntent.PortChanged("8096"))
            store.accept(ServersIntent.UsernameChanged("zhuiyun"))
            store.accept(ServersIntent.PasswordChanged("123456"))

            store.labels.test {
                store.accept(ServersIntent.Submit)
                assertEquals(ServersLabel.ServerAdded(first = true), awaitItem())
                cancelAndConsumeRemainingEvents()
            }

            assertEquals("已连接「zhuiyun」", store.state.notice)
            assertEquals(1, registry.data.value.servers.size)
            assertEquals(
                "zhuiyun",
                registry.data.value.servers
                    .first()
                    .serverName,
            )
            assertEquals(
                listOf(
                    registry.data.value.servers
                        .single()
                        .id,
                ),
                authenticated,
            )
            store.dispose()
        }

    @Test
    fun searchOriginIsScopedToOneAddDialog() =
        runTest {
            val store = store(testRegistry()) { req -> authRoutes(req) }
            try {
                store.accept(ServersIntent.OpenAddFromSearch)
                assertTrue(store.state.fromSearch)
                store.accept(ServersIntent.DismissDialog)
                store.accept(ServersIntent.OpenAddDialog)
                assertFalse(store.state.fromSearch)
                store.accept(ServersIntent.DismissDialog)
                store.accept(ServersIntent.OpenAddFromSearch)
                store.accept(ServersIntent.ProtocolChanged(https = false))
                store.accept(ServersIntent.HostChanged("192.168.1.8"))
                store.accept(ServersIntent.PortChanged("8096"))
                store.accept(ServersIntent.UsernameChanged("test"))
                store.accept(ServersIntent.PasswordChanged("test"))
                store.labels.test {
                    store.accept(ServersIntent.Submit)
                    assertEquals(ServersLabel.ServerAdded(first = true, fromSearch = true), awaitItem())
                    cancelAndConsumeRemainingEvents()
                }
                assertFalse(store.state.fromSearch)
            } finally {
                store.dispose()
            }
        }

    @Test
    fun submit_uses_custom_server_name() =
        runTest {
            val registry = testRegistry()
            val store = store(registry) { req -> authRoutes(req) }
            store.accept(ServersIntent.ServerNameChanged("  客厅影院  "))
            store.accept(ServersIntent.ProtocolChanged(https = false))
            store.accept(ServersIntent.HostChanged("192.168.1.8"))
            store.accept(ServersIntent.PortChanged("8096"))
            store.accept(ServersIntent.UsernameChanged("zhuiyun"))
            store.accept(ServersIntent.PasswordChanged("123456"))
            store.accept(ServersIntent.HttpRiskAcceptedChanged(true))

            store.labels.test {
                store.accept(ServersIntent.Submit)
                assertEquals(ServersLabel.ServerAdded(first = true), awaitItem())
                cancelAndConsumeRemainingEvents()
            }

            assertEquals("已连接「客厅影院」", store.state.notice)
            assertEquals(
                "客厅影院",
                registry.data.value.servers
                    .single()
                    .serverName,
            )
            store.dispose()
        }

    @Test
    fun explicit_login_with_unchanged_fields_refreshes_instead_of_renaming() =
        runTest {
            val registry = testRegistry()
            val existing =
                SavedServer(
                    id = SavedServer.idOf("https://host.invalid", "u"),
                    baseUrl = "https://host.invalid",
                    serverName = "Cinema",
                    userId = "u",
                    userName = "viewer",
                    accessToken = "old-fixture",
                )
            registry.addOrUpdate(existing)
            val store =
                store(registry) { request ->
                    authRoutes(
                        request,
                        authBody = """{"AccessToken":"new-fixture","User":{"Id":"u","Name":"viewer"}}""",
                    )
                }
            store.states.first { it.servers.isNotEmpty() }
            store.accept(ServersIntent.EditServer(existing))
            store.labels.test {
                store.accept(ServersIntent.LoginAndSave)
                assertEquals(ServersLabel.ServerAdded(first = false), awaitItem())
                cancelAndConsumeRemainingEvents()
            }
            assertEquals("new-fixture", registry.defaultServer?.accessToken)
            store.dispose()
        }

    @Test
    fun editing_display_name_keeps_session_and_does_not_reauthenticate() =
        runTest {
            val registry = testRegistry()
            val existing =
                SavedServer(
                    id = SavedServer.idOf("http://host", "u"),
                    baseUrl = "http://host",
                    serverName = "旧名称",
                    userId = "u",
                    userName = "zhuiyun",
                    accessToken = "existing-token",
                    localCleartextConfirmed = true,
                )
            registry.addOrUpdate(existing)
            val store = store(registry) { error("rename must not make a network request") }
            store.states.first { it.servers.isNotEmpty() }

            store.accept(ServersIntent.EditServer(existing))
            assertEquals("旧名称", store.state.form.serverName)
            store.accept(ServersIntent.ServerNameChanged("  家庭影院  "))
            store.accept(ServersIntent.Submit)

            val renamed = registry.defaultServer
            assertEquals(existing.id, renamed?.id)
            assertEquals("家庭影院", renamed?.serverName)
            assertEquals("existing-token", renamed?.accessToken)
            assertEquals(false, store.state.dialogVisible)
            assertEquals(null, store.state.editingServerId)
            assertEquals("已更新「家庭影院」", store.state.notice)
            store.dispose()
        }

    @Test
    fun a_server_added_beside_others_is_not_the_first() =
        runTest {
            val registry = testRegistry()
            registry.addOrUpdate(
                SavedServer("id1", "http://h", "N", "u", "user", "tok", localCleartextConfirmed = true),
            )
            val store = store(registry) { req -> authRoutes(req) }
            store.states.first { it.servers.isNotEmpty() }
            store.accept(ServersIntent.HostChanged("https://media.example.com"))
            store.accept(ServersIntent.UsernameChanged("zhuiyun"))
            store.accept(ServersIntent.PasswordChanged("123456"))

            store.labels.test {
                store.accept(ServersIntent.Submit)
                assertEquals(ServersLabel.ServerAdded(first = false), awaitItem())
                cancelAndConsumeRemainingEvents()
            }

            assertEquals(2, registry.data.value.servers.size)
            store.dispose()
        }

    @Test
    fun editing_connection_reauthenticates_and_keeps_the_custom_name() =
        runTest {
            val settings = MapSettings()
            val registry = ServerRegistry(settings, TestSecureStore())
            val existing =
                SavedServer(
                    id = SavedServer.idOf("http://oldhost:8096", "old-user-id"),
                    baseUrl = "http://oldhost:8096",
                    serverName = "家庭影院",
                    userId = "old-user-id",
                    userName = "zhuiyun",
                    accessToken = "old-token",
                    localCleartextConfirmed = true,
                )
            registry.addOrUpdate(existing)
            val oldCacheKey = "library.cache.${existing.id}"
            settings.putString(oldCacheKey, "cached-home")
            val other =
                SavedServer(
                    id = SavedServer.idOf("http://other:8096", "other-user"),
                    baseUrl = "http://other:8096",
                    serverName = "其他服务器",
                    userId = "other-user",
                    userName = "other",
                    accessToken = "other-token",
                    localCleartextConfirmed = true,
                )
            registry.addOrUpdate(other)
            val store =
                store(registry) { request ->
                    authRoutes(
                        request,
                        authBody =
                            """{"AccessToken":"new-token","User":{"Id":"u1","Name":"zhuiyun"}}""",
                    )
                }
            store.states.first { it.servers.isNotEmpty() }
            store.accept(ServersIntent.EditServer(existing))
            store.accept(ServersIntent.HostChanged("newhost"))
            store.accept(ServersIntent.PasswordChanged("password"))

            store.labels.test {
                store.accept(ServersIntent.Submit)
                assertEquals(ServersLabel.ServerAdded(first = false), awaitItem())
                cancelAndConsumeRemainingEvents()
            }

            assertEquals("已更新「家庭影院」", store.state.notice)

            val updated =
                registry.data.value.servers
                    .first { it.baseUrl == "http://newhost:8096" }
            assertEquals(2, registry.data.value.servers.size)
            assertEquals("家庭影院", updated.serverName)
            assertEquals("new-token", updated.accessToken)
            assertEquals("http://newhost:8096", updated.baseUrl)
            // Stale routes and queued offline downloads keep resolving after an address edit.
            assertEquals(updated, registry.serverById(existing.id))
            assertTrue(existing.id in updated.previousIds)
            assertNull(settings.getStringOrNull(oldCacheKey))
            assertEquals(other, registry.serverById(other.id))
            assertEquals(updated.id, registry.data.value.defaultServerId)
            store.dispose()
        }

    @Test
    fun signing_in_again_authenticates_even_with_the_password_left_blank() =
        runTest {
            val registry = testRegistry()
            val existing =
                SavedServer(
                    id = SavedServer.idOf("http://host:8096", "u1"),
                    baseUrl = "http://host:8096",
                    serverName = "家庭影院",
                    userId = "u1",
                    userName = "zhuiyun",
                    accessToken = "refused-token",
                    localCleartextConfirmed = true,
                )
            registry.addOrUpdate(existing)
            var signIns = 0
            val store =
                store(registry) { request ->
                    if (request.url.encodedPath.endsWith("AuthenticateByName")) signIns++
                    authRoutes(
                        request,
                        authBody = """{"AccessToken":"fresh-token","User":{"Id":"u1","Name":"zhuiyun"}}""",
                    )
                }
            store.states.first { it.servers.isNotEmpty() }

            store.accept(ServersIntent.EditServer(existing, reauthenticate = true))
            assertTrue(store.state.reauthenticating)
            store.labels.test {
                store.accept(ServersIntent.Submit)
                assertEquals(ServersLabel.ServerAdded(first = false, signedInAgain = existing.id), awaitItem())
                cancelAndConsumeRemainingEvents()
            }

            assertEquals(1, signIns)
            assertEquals("fresh-token", registry.serverById(existing.id)?.accessToken)
            assertEquals("已重新登录「家庭影院」", store.state.notice)
            assertFalse(store.state.reauthenticating)
            store.dispose()
        }

    private fun plexServer(): SavedServer =
        SavedServer(
            id = SavedServer.idOf("http://plex:32400", "p1"),
            baseUrl = "http://plex:32400",
            serverName = "客厅 Plex",
            userId = "p1",
            userName = "zhuiyun",
            accessToken = "plex-token",
            localCleartextConfirmed = true,
            kind = MediaServerKind.Plex,
        )

    @Test
    fun a_plex_server_is_renamed_without_its_token() =
        runTest {
            val registry = testRegistry()
            val existing = plexServer()
            registry.addOrUpdate(existing)
            val store = store(registry) { error("rename must not make a network request") }
            store.states.first { it.servers.isNotEmpty() }

            store.accept(ServersIntent.EditServer(existing))
            store.accept(ServersIntent.ServerNameChanged("书房 Plex"))
            store.accept(ServersIntent.Submit)

            assertEquals("书房 Plex", registry.serverById(existing.id)?.serverName)
            assertEquals("plex-token", registry.serverById(existing.id)?.accessToken)
            assertFalse(store.state.dialogVisible)
            store.dispose()
        }

    @Test
    fun signing_in_to_plex_again_without_a_token_says_what_is_missing() =
        runTest {
            val registry = testRegistry()
            val existing = plexServer()
            registry.addOrUpdate(existing)
            val store = store(registry) { error("an empty token must not reach the server") }
            store.states.first { it.servers.isNotEmpty() }

            store.accept(ServersIntent.EditServer(existing, reauthenticate = true))
            store.accept(ServersIntent.Submit)

            assertEquals("请填写 Plex Token，或使用上方的 Plex 账号登录", store.state.form.error)
            assertTrue(store.state.dialogVisible)
            assertEquals("plex-token", registry.serverById(existing.id)?.accessToken)
            store.dispose()
        }

    /** A registry whose active profile is a child's, holding the one server it was given. */
    private suspend fun childRegistry(server: SavedServer): ServerRegistry {
        val settings = MapSettings()
        val personal = PersonalLibraryRepository(settings)
        val registry = ServerRegistry(settings, TestSecureStore(), personal = personal)
        registry.addOrUpdate(server)
        personal.setGuardianPin("583921".toCharArray()).getOrThrow()
        personal.saveProfile(name = "孩子", child = true, serverIds = setOf(server.id)).getOrThrow()
        val child =
            personal.state.value.profiles
                .last()
                .id
        personal.switchProfile(child).getOrThrow()
        return registry
    }

    private val kidServer = SavedServer("kid", "https://media.example", "影院", "kid", "儿童", "token")

    @Test
    fun a_child_profile_removing_a_server_is_refused_instead_of_crashing() =
        runTest {
            val registry = childRegistry(kidServer)
            val store = store(registry) { error("a refused removal must not make a network request") }
            store.states.first { it.servers.isNotEmpty() }

            store.accept(ServersIntent.Remove(kidServer.id))

            assertEquals(
                listOf(kidServer.id),
                registry.data.value.servers
                    .map { it.id },
            )
            assertEquals("请先使用家长 PIN 切换到成人资料", store.state.notice)
            store.dispose()
        }

    @Test
    fun a_child_profile_renaming_a_server_is_refused_instead_of_crashing() =
        runTest {
            val registry = childRegistry(kidServer)
            val store = store(registry) { error("a rename must not make a network request") }
            store.states.first { it.servers.isNotEmpty() }
            store.accept(ServersIntent.EditServer(kidServer))
            store.accept(ServersIntent.ServerNameChanged("客厅"))

            store.accept(ServersIntent.Submit)

            assertEquals("影院", registry.serverById(kidServer.id)?.serverName)
            assertEquals("请先使用家长 PIN 切换到成人资料", store.state.form.error)
            assertTrue(store.state.dialogVisible)
            store.dispose()
        }

    @Test
    fun a_child_profile_adding_a_server_is_refused_instead_of_crashing() =
        runTest {
            val registry = childRegistry(kidServer)
            val store = store(registry) { req -> authRoutes(req) }
            store.accept(ServersIntent.OpenAddDialog)
            store.accept(ServersIntent.HostChanged("https://other.example"))
            store.accept(ServersIntent.UsernameChanged("zhuiyun"))
            store.accept(ServersIntent.PasswordChanged("123456"))

            store.accept(ServersIntent.Submit)

            val refused = store.states.first { it.form.error != null }
            assertEquals("请先使用家长 PIN 切换到成人资料", refused.form.error)
            assertEquals(
                listOf(kidServer.id),
                registry.data.value.servers
                    .map { it.id },
            )
            store.dispose()
        }

    @Test
    fun submit_failure_sets_form_error() =
        runTest {
            val store = store(testRegistry()) { respond(content = "", status = HttpStatusCode.Unauthorized) }
            store.accept(ServersIntent.ProtocolChanged(https = false))
            store.accept(ServersIntent.HostChanged("192.168.1.8"))
            store.accept(ServersIntent.PortChanged("8096"))
            store.accept(ServersIntent.UsernameChanged("x"))
            store.accept(ServersIntent.PasswordChanged("y"))
            store.accept(ServersIntent.HttpRiskAcceptedChanged(true))
            store.accept(ServersIntent.Submit)

            val s = store.states.first { it.form.error != null }
            assertEquals("认证失败，请检查登录信息或重新登录该服务器", s.form.error)
            store.dispose()
        }

    @Test
    fun existing_registry_servers_reflected_in_state() =
        runTest {
            val registry = testRegistry()
            registry.addOrUpdate(
                SavedServer(
                    "id1",
                    "http://h",
                    "N",
                    "u",
                    "user",
                    "tok",
                    localCleartextConfirmed = true,
                ),
            )
            val store = store(registry) { authRoutes(it) }

            val s = store.states.first { it.servers.isNotEmpty() }
            assertEquals(1, s.servers.size)
            assertEquals("N", s.servers.first().serverName)
            store.dispose()
        }

    @Test
    fun denied_local_network_permission_surfaces_an_actionable_scan_error() =
        runTest {
            val store = store(testRegistry()) { authRoutes(it) }
            store.accept(ServersIntent.OpenAddDialog)

            store.accept(ServersIntent.LocalNetworkPermissionDenied)

            assertEquals(
                "需要允许“附近的设备”访问才能连接局域网服务器或投屏；可在设置的权限检查中开启",
                store.state.scanError,
            )
            assertFalse(store.state.scanning)
            assertEquals(store.state.scanError, store.state.form.error)
            assertTrue(store.state.discovered.isEmpty())
            store.dispose()
        }

    @Test
    fun protocol_switch_updates_the_default_port() =
        runTest {
            val store = store(testRegistry()) { authRoutes(it) }

            assertEquals("443", store.state.form.port)
            store.accept(ServersIntent.ProtocolChanged(https = false))
            assertEquals("8096", store.state.form.port)
            store.accept(ServersIntent.ProtocolChanged(https = true))
            assertEquals("443", store.state.form.port)

            store.dispose()
        }

    @Test
    fun address_with_http_scheme_updates_protocol_and_avoids_duplicate_scheme() =
        runTest {
            val store = store(testRegistry()) { authRoutes(it) }

            store.accept(ServersIntent.HostChanged("http://media.example.com"))

            assertEquals(false, store.state.form.https)
            assertEquals("media.example.com", store.state.form.host)
            assertEquals("8096", store.state.form.port)
            assertEquals("http://media.example.com:8096", store.state.form.url)
            store.dispose()
        }

    @Test
    fun address_without_scheme_keeps_selected_protocol_and_explicit_port() =
        runTest {
            val store = store(testRegistry()) { authRoutes(it) }
            store.accept(ServersIntent.ProtocolChanged(https = false))

            store.accept(ServersIntent.HostChanged("192.168.1.8:19001"))

            assertEquals(false, store.state.form.https)
            assertEquals("192.168.1.8", store.state.form.host)
            assertEquals("19001", store.state.form.port)
            assertEquals("http://192.168.1.8:19001", store.state.form.url)
            store.dispose()
        }

    @Test
    fun address_with_https_and_explicit_port_overrides_both_fields() =
        runTest {
            val store = store(testRegistry()) { authRoutes(it) }
            store.accept(ServersIntent.ProtocolChanged(https = false))

            store.accept(ServersIntent.HostChanged("https://media.example.com:9443"))

            assertEquals(true, store.state.form.https)
            assertEquals("media.example.com", store.state.form.host)
            assertEquals("9443", store.state.form.port)
            assertEquals("https://media.example.com:9443", store.state.form.url)
            store.dispose()
        }

    @Test
    fun complete_url_paste_splits_scheme_host_port_and_base_path() =
        runTest {
            val store = store(testRegistry()) { authRoutes(it) }

            store.accept(ServersIntent.HostChanged("https://media.example.com:9443/emby/"))

            assertTrue(store.state.form.https)
            assertEquals("media.example.com", store.state.form.host)
            assertEquals("9443", store.state.form.port)
            assertEquals("/emby", store.state.form.basePath)
            assertEquals("https://media.example.com:9443/emby", store.state.form.url)
            store.dispose()
        }

    @Test
    fun a_lan_address_defaults_to_http_on_8096() =
        runTest {
            val store = store(testRegistry()) { authRoutes(it) }

            store.accept(ServersIntent.HostChanged("192.168.1.8"))

            assertFalse(store.state.form.https)
            assertEquals("8096", store.state.form.port)
            assertEquals("http://192.168.1.8:8096", store.state.form.url)
            store.dispose()
        }

    @Test
    fun a_lan_address_with_its_port_still_gets_http() =
        runTest {
            val store = store(testRegistry()) { authRoutes(it) }

            store.accept(ServersIntent.HostChanged("nas.local:8096"))

            assertEquals("http://nas.local:8096", store.state.form.url)
            store.dispose()
        }

    @Test
    fun a_public_host_after_a_lan_one_goes_back_to_https() =
        runTest {
            val store = store(testRegistry()) { authRoutes(it) }
            store.accept(ServersIntent.HostChanged("192.168.1.8"))

            store.accept(ServersIntent.HostChanged("media.example.com"))

            assertEquals("https://media.example.com:443", store.state.form.url)
            store.dispose()
        }

    @Test
    fun a_picked_protocol_and_port_are_kept_for_a_lan_address() =
        runTest {
            val store = store(testRegistry()) { authRoutes(it) }
            store.accept(ServersIntent.ProtocolChanged(https = true))
            store.accept(ServersIntent.PortChanged("8920"))

            store.accept(ServersIntent.HostChanged("192.168.1.8"))

            assertEquals("https://192.168.1.8:8920", store.state.form.url)
            store.dispose()
        }

    @Test
    fun plex_on_a_lan_address_gets_http_and_keeps_its_own_port() =
        runTest {
            val store = store(testRegistry()) { authRoutes(it) }
            store.accept(ServersIntent.ProviderChanged(MediaServerKind.Plex))

            store.accept(ServersIntent.HostChanged("192.168.1.8"))

            assertEquals("http://192.168.1.8:32400", store.state.form.url)
            store.dispose()
        }

    @Test
    fun a_lan_address_with_an_https_port_keeps_https() =
        runTest {
            val store = store(testRegistry()) { authRoutes(it) }

            store.accept(ServersIntent.HostChanged("192.168.1.8:8920"))
            assertEquals("https://192.168.1.8:8920", store.state.form.url)

            store.accept(ServersIntent.HostChanged("nas.local:443"))
            assertEquals("https://nas.local:443", store.state.form.url)
            store.dispose()
        }

    @Test
    fun an_https_port_typed_for_a_lan_address_moves_it_to_https() =
        runTest {
            val store = store(testRegistry()) { authRoutes(it) }
            store.accept(ServersIntent.HostChanged("192.168.1.8"))

            store.accept(ServersIntent.PortChanged("8920"))

            assertEquals("https://192.168.1.8:8920", store.state.form.url)
            store.dispose()
        }

    @Test
    fun host_without_scheme_defaults_to_https() =
        runTest {
            val store = store(testRegistry()) { authRoutes(it) }

            store.accept(ServersIntent.HostChanged("media.example.com/emby"))

            assertTrue(store.state.form.https)
            assertEquals("https://media.example.com:443/emby", store.state.form.url)
            store.dispose()
        }

    @Test
    fun httpCanSubmitWithoutRiskConfirmation() =
        runTest {
            val store = store(testRegistry()) { authRoutes(it) }
            store.accept(ServersIntent.HostChanged("http://192.168.1.8:8096/emby"))
            store.accept(ServersIntent.UsernameChanged("user"))

            assertTrue(store.state.form.canSubmit)
            store.dispose()
        }

    @Test
    fun publicHttpCanSubmitWithoutRiskConfirmation() =
        runTest {
            val registry = testRegistry()
            val store = store(registry) { req -> authRoutes(req) }
            store.accept(ServersIntent.HostChanged("http://media.example.com:8096"))
            store.accept(ServersIntent.UsernameChanged("user"))

            assertTrue(store.state.form.canSubmit)
            store.dispose()
        }

    @Test
    fun invalid_port_cannot_submit_or_start_quick_connect() =
        runTest {
            val store = store(testRegistry()) { authRoutes(it) }
            store.accept(ServersIntent.HostChanged("media.example.com"))
            store.accept(ServersIntent.PortChanged("70000"))
            store.accept(ServersIntent.UsernameChanged("user"))

            assertFalse(store.state.form.canSubmit)
            assertFalse(store.state.form.canStartQuickConnect)
            store.dispose()
        }

    @Test
    fun unsupported_quick_connect_is_reported_without_persisting_a_server() =
        runTest {
            val registry = testRegistry()
            val store = store(registry) { authRoutes(it) }
            store.accept(ServersIntent.HostChanged("media.example.com"))

            store.accept(ServersIntent.StartQuickConnect)

            assertEquals(
                QuickConnectUiState.Unsupported(QUICK_CONNECT_UNSUPPORTED_MESSAGE),
                store.state.quickConnect,
            )
            assertTrue(
                registry.data.value.servers
                    .isEmpty(),
            )
            store.dispose()
        }

    @Test
    fun quick_connect_persists_only_the_authenticated_server_returned_by_gateway() =
        runTest {
            val registry = testRegistry()
            val gateway =
                object : QuickConnectGateway {
                    override suspend fun start(baseUrl: String) =
                        Result.success(
                            QuickConnectStartResult.AwaitingApproval(
                                QuickConnectSession(id = "session", code = "123456", expiresAtEpochMs = 10_000L),
                            ),
                        )

                    override suspend fun poll(
                        baseUrl: String,
                        sessionId: String,
                    ) = Result.success(
                        QuickConnectPollResult.Authenticated(
                            AuthedServer(
                                baseUrl = baseUrl,
                                serverName = "Home Emby",
                                userId = "user-id",
                                userName = "User",
                                accessToken = "real-server-token",
                            ),
                        ),
                    )

                    override suspend fun cancel(
                        baseUrl: String,
                        sessionId: String,
                    ) = Result.success(Unit)
                }
            val store =
                store(
                    registry = registry,
                    handler = { authRoutes(it) },
                    quickConnectGateway = gateway,
                    nowEpochMs = { 0L },
                )
            store.accept(ServersIntent.HostChanged("media.example.com"))

            store.accept(ServersIntent.StartQuickConnect)
            assertEquals(
                QuickConnectUiState.AwaitingApproval("123456", 10_000L),
                store.state.quickConnect,
            )
            advanceTimeBy(2_000L)
            runCurrent()

            assertEquals(
                "real-server-token",
                registry.data.value.servers
                    .single()
                    .accessToken,
            )
            assertEquals(
                "https://media.example.com:443",
                registry.data.value.servers
                    .single()
                    .baseUrl,
            )
            store.dispose()
        }

    /** A session a phone hands over on 用手机登录, as the television turns it back into a sign-in. */
    private val handed =
        AuthedServer(
            baseUrl = "http://192.168.1.8:8096",
            serverName = "家里的 Emby",
            userId = "u1",
            userName = "alice",
            accessToken = "handed-token",
            kind = MediaServerKind.Emby,
        )

    @Test
    fun a_session_a_phone_handed_over_is_checked_with_its_server_and_saved_like_a_sign_in() =
        runTest {
            val registry = testRegistry()
            val presented = mutableListOf<String?>()
            val store =
                store(registry) { request ->
                    presented += request.headers["X-Emby-Token"]
                    json("{}")
                }
            store.accept(ServersIntent.OpenAddDialog)

            store.labels.test {
                store.accept(ServersIntent.SignInWithSession(handed))
                assertEquals(ServersLabel.SessionHandedOver(saved = true), awaitItem())
                assertEquals(ServersLabel.ServerAdded(first = true), awaitItem())
                cancelAndConsumeRemainingEvents()
            }

            // The server took the session before it was kept, and nothing asked for a password.
            assertEquals(listOf<String?>("handed-token"), presented)
            val saved =
                registry.data.value.servers
                    .single()
            assertEquals(SavedServer.idOf("http://192.168.1.8:8096", "u1"), saved.id)
            assertEquals("handed-token", saved.accessToken)
            assertEquals("家里的 Emby", saved.serverName)
            assertEquals("已连接「家里的 Emby」", store.state.notice)
            assertFalse(store.state.dialogVisible)
            store.dispose()
        }

    @Test
    fun a_handed_session_its_server_refuses_is_not_kept_and_the_phone_hears_so() =
        runTest {
            val registry = testRegistry()
            val store = store(registry) { respond("", HttpStatusCode.Unauthorized) }
            store.accept(ServersIntent.OpenAddDialog)

            store.labels.test {
                store.accept(ServersIntent.SignInWithSession(handed))
                assertEquals(ServersLabel.SessionHandedOver(saved = false), awaitItem())
                cancelAndConsumeRemainingEvents()
            }

            assertTrue(
                registry.data.value.servers
                    .isEmpty(),
            )
            assertTrue(store.state.dialogVisible)
            assertFalse(store.state.form.submitting)
            assertTrue(store.state.form.error != null)
            store.dispose()
        }

    @Test
    fun only_the_add_form_takes_a_handed_session_and_a_refused_lan_is_answered_at_once() =
        runTest {
            val registry = testRegistry()
            val store = store(registry) { error("nothing may be asked of a server here") }

            store.labels.test {
                // With no form open, nothing is kept — and the phone is not left waiting.
                store.accept(ServersIntent.SignInWithSession(handed))
                assertEquals(ServersLabel.SessionHandedOver(saved = false), awaitItem())
                store.accept(ServersIntent.OpenAddDialog)
                store.accept(ServersIntent.SignInWithSession(handed, localNetworkDenied = true))
                assertEquals(ServersLabel.SessionHandedOver(saved = false), awaitItem())
                cancelAndConsumeRemainingEvents()
            }

            assertEquals(LocalNetworkPermissionRequiredException().message, store.state.form.error)
            assertTrue(
                registry.data.value.servers
                    .isEmpty(),
            )
            store.dispose()
        }
}
