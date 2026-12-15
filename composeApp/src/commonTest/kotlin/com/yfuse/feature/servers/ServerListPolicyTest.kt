package com.yfuse.feature.servers

import com.yfuse.core.data.LatencySeverity
import com.yfuse.core.data.ServerHealth
import com.yfuse.core.data.ServerHealthStatus
import com.yfuse.core.data.latencySeverity
import com.yfuse.core.designsystem.Semantic
import com.yfuse.core.model.SavedServer
import com.yfuse.core.model.ServerRoute
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ServerListPolicyTest {
    private val alice = server("a", "Alice")
    private val bob = server("b", "Bob")
    private val charlie = server("c", "Alice")

    @Test
    fun onlineAndLatencySortingKeepMissingMeasurementsLast() {
        val health =
            mapOf(
                alice.id to ServerHealth(ServerHealthStatus.Degraded, latencyMs = 90),
                bob.id to ServerHealth(ServerHealthStatus.Healthy, latencyMs = 180),
            )

        assertEquals(
            listOf("b", "a", "c"),
            filterAndSortServers(
                listOf(alice, bob, charlie),
                health,
                emptyMap(),
                ServerListFilter(ServerSortOrder.Online),
            ).map { it.id },
        )
        assertEquals(
            listOf("a", "b", "c"),
            filterAndSortServers(
                listOf(alice, bob, charlie),
                health,
                emptyMap(),
                ServerListFilter(ServerSortOrder.Latency),
            ).map { it.id },
        )
    }

    @Test
    fun accountFilterAndRecentSortCompose() {
        assertEquals(
            listOf("c", "a"),
            filterAndSortServers(
                listOf(alice, bob, charlie),
                emptyMap(),
                mapOf("a" to 1L, "c" to 9L),
                ServerListFilter(ServerSortOrder.Recent, account = "Alice"),
            ).map { it.id },
        )
    }

    @Test
    fun transportDiagnosisExplainsHttpsAndConfirmedLan() {
        val server =
            alice.copy(
                routes =
                    listOf(
                        ServerRoute(ServerRoute.PRIMARY_ID, "主线路", "https://a.example"),
                        ServerRoute("lan", "内网", "http://192.168.1.8:8096"),
                    ),
                localCleartextConfirmed = true,
            )

        assertEquals(
            listOf(TransportDiagnosticSeverity.Secure, TransportDiagnosticSeverity.LocalCleartext),
            diagnoseServerTransport(server).map { it.severity },
        )
    }

    @Test
    fun reachabilityAndLatencySeverityAreIndependent() {
        assertTrue(
            com.yfuse.core.data
                .RouteHealth(
                    ServerHealthStatus.Healthy,
                    latencyMs = 1_329,
                ).reachable,
        )
        assertEquals(LatencySeverity.Stable, latencySeverity(399))
        assertEquals(LatencySeverity.Slow, latencySeverity(400))
        assertEquals(LatencySeverity.Slow, latencySeverity(1_199))
        assertEquals(LatencySeverity.Unstable, latencySeverity(1_200))
        assertEquals(LatencySeverity.Unstable, latencySeverity(1_329))
        assertEquals(
            "不稳定 · 1329 ms",
            latencyLabel(ServerHealth(ServerHealthStatus.Healthy, latencyMs = 1_329)),
        )
        assertEquals(
            "在线",
            connectionLabel(ServerHealth(ServerHealthStatus.Healthy, latencyMs = 1_329)),
        )
        assertEquals(Semantic.Error, latencySeverityColor(LatencySeverity.Unstable))
        assertTrue(latencySeverityColor(LatencySeverity.Unstable) != Semantic.Success)
    }

    @Test
    fun latencySeverityFilterComposesWithAccountFilter() {
        val health =
            mapOf(
                alice.id to ServerHealth(ServerHealthStatus.Healthy, latencyMs = 120),
                bob.id to ServerHealth(ServerHealthStatus.Healthy, latencyMs = 700),
                charlie.id to ServerHealth(ServerHealthStatus.Healthy, latencyMs = 1_329),
            )

        assertEquals(
            listOf("c"),
            filterAndSortServers(
                listOf(alice, bob, charlie),
                health,
                emptyMap(),
                ServerListFilter(
                    sort = ServerSortOrder.Latency,
                    account = "Alice",
                    latency = ServerLatencyFilter.Unstable,
                ),
            ).map { it.id },
        )
        assertEquals(
            listOf("b"),
            filterAndSortServers(
                listOf(alice, bob, charlie),
                health,
                emptyMap(),
                ServerListFilter(latency = ServerLatencyFilter.Slow),
            ).map { it.id },
        )
    }

    @Test
    fun currentServerIsPinnedOnlyForMatchingResultsAndDefaultOrder() {
        val saved = listOf(alice, bob, charlie)
        val health =
            mapOf(
                alice.id to ServerHealth(ServerHealthStatus.Healthy, 95L),
                bob.id to ServerHealth(ServerHealthStatus.Healthy, 720L),
            )

        fun result(filter: ServerListFilter) =
            filterAndSortServers(
                saved,
                health,
                mapOf("a" to 200L, "c" to 400L),
                filter,
                currentId = bob.id,
            ).map { it.id }
        assertEquals(listOf("b", "a", "c"), result(ServerListFilter()))
        assertEquals(listOf("a", "c"), result(ServerListFilter(account = "Alice")))
        assertEquals(listOf("a"), result(ServerListFilter(latency = ServerLatencyFilter.Stable)))
        assertEquals(emptyList(), result(ServerListFilter(account = "missing")))
        assertEquals(listOf("a", "b", "c"), result(ServerListFilter(sort = ServerSortOrder.Latency)))
        assertEquals(listOf("c", "a", "b"), result(ServerListFilter(sort = ServerSortOrder.Recent)))
        assertEquals(listOf("a", "c", "b"), result(ServerListFilter(sort = ServerSortOrder.Account)))
        assertEquals(listOf(alice, bob, charlie), saved)
    }

    @Test
    fun watchTimeAndConnectionHaveDistinctLabels() {
        assertEquals("17 分钟前看过", serverWatchedLabel("17 分钟前"))
        assertEquals("刚看过", serverWatchedLabel("刚看过"))
        assertEquals("未看过", serverWatchedLabel("未看过"))
        val healthy = ServerHealth(ServerHealthStatus.Healthy, 229L)
        assertEquals("延迟 229 ms", serverStatusLabel(healthy, false, false))
        assertEquals("延迟 786 ms · 较慢", serverStatusLabel(healthy.copy(latencyMs = 786), false, false))
        assertEquals("延迟 1200 ms · 不稳定", serverStatusLabel(healthy.copy(latencyMs = 1200), false, false))
        assertEquals("正在检查", serverStatusLabel(healthy, true, false))
        assertEquals("需重新登录", serverStatusLabel(healthy, false, true))
        assertEquals("无法连接", serverStatusLabel(healthy.copy(status = ServerHealthStatus.Offline), false, false))
    }

    private fun server(
        id: String,
        user: String,
    ) = SavedServer(
        id = id,
        baseUrl = "https://$id.example",
        serverName = id.uppercase(),
        userId = "user-$id",
        userName = user,
        accessToken = "token-$id",
    )
}
