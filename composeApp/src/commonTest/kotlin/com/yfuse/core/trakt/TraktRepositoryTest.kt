package com.yfuse.core.trakt

import com.yfuse.core.security.SECURE_STORE_MAX_VALUE_BYTES
import com.yfuse.core.security.SecureStore
import com.yfuse.core.security.TestSecureStore
import com.yfuse.watch.protocol.TraktAuthChallenge
import com.yfuse.watch.protocol.TraktAuthPoll
import com.yfuse.watch.protocol.TraktAuthStatus
import com.yfuse.watch.protocol.TraktConfiguration
import com.yfuse.watch.protocol.TraktRefreshRequest
import com.yfuse.watch.protocol.TraktToken
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TraktRepositoryTest {
    @Test
    fun reportingRequiresExplicitOptInAndRespectsWriteInterval() =
        runTest {
            val fixture = fixture()
            fixture.connect()
            fixture.record(TraktPlaybackAction.Start)
            runCurrent()
            assertTrue(fixture.api.writes.isEmpty())
            fixture.repository.setScrobbling(true)
            fixture.record(TraktPlaybackAction.Start)
            runCurrent()
            fixture.record(TraktPlaybackAction.Pause)
            runCurrent()
            assertEquals(listOf(TraktPlaybackAction.Start), fixture.api.writes)
            advanceTimeBy(1_000)
            fixture.repository.retryPending()
            runCurrent()
            assertEquals(listOf(TraktPlaybackAction.Start, TraktPlaybackAction.Pause), fixture.api.writes)
            fixture.repository.close()
        }

    @Test
    fun waitingStopDoesNotBlockAnotherPlaybackAndInvalidEventsAreSkipped() =
        runTest {
            val fixture = fixture()
            fixture.connect()
            fixture.repository.setScrobbling(true)
            fixture.api.failure = TraktApiException(500, 0)
            fixture.record(TraktPlaybackAction.Stop)
            runCurrent()
            advanceTimeBy(1_001)
            fixture.api.failure = TraktApiException(422, 0)
            fixture.repository.recordPlayback(media, "other", TraktPlaybackAction.Start, 1_000, 100_000)
            runCurrent()
            assertEquals(listOf(TraktPlaybackAction.Stop, TraktPlaybackAction.Start), fixture.api.writes)
            assertEquals(1, fixture.repository.state.value.pending)
            fixture.repository.close()
        }

    @Test
    fun retryAfterCannotBeBypassedAndCompletedOfflineEventIsRetained() =
        runTest {
            val fixture = fixture()
            fixture.connect()
            fixture.repository.setScrobbling(true)
            fixture.api.failure = TraktApiException(429, 30)
            fixture.record(TraktPlaybackAction.Stop)
            runCurrent()
            assertEquals(1, fixture.api.writes.size)
            advanceTimeBy(10_000)
            fixture.repository.retryPending()
            runCurrent()
            assertEquals(1, fixture.api.writes.size)
            advanceTimeBy(16 * 60_000)
            runCurrent()
            assertEquals(1, fixture.repository.state.value.pending)
            fixture.api.failure = null
            advanceTimeBy(901_000)
            runCurrent()
            assertEquals(0, fixture.repository.state.value.pending)
            fixture.repository.close()
        }

    @Test
    fun profileSwitchAndReturnCannotRecordOldPlayerCallbacks() =
        runTest {
            val fixture = fixture()
            fixture.connect()
            fixture.repository.setScrobbling(true)
            val captured = fixture.repository.capturePlaybackOwner()
            fixture.owner.value = "account:child"
            runCurrent()
            assertFalse(fixture.repository.state.value.connected)
            fixture.owner.value = "account:adult"
            runCurrent()
            assertTrue(fixture.repository.state.value.connected)
            fixture.repository.recordPlayback(
                media,
                "old-player",
                TraktPlaybackAction.Stop,
                95_000,
                100_000,
                expectedOwner = captured,
            )
            runCurrent()
            assertTrue(fixture.api.writes.isEmpty())
            fixture.repository.close()
        }

    @Test
    fun expiredTokenRotatesOnceBeforeImportAndStoresReplacement() =
        runTest {
            val fixture = fixture()
            fixture.auth.token = token.copy(createdAt = 1, expiresIn = 60)
            fixture.connect()
            fixture.repository.importHistory()
            runCurrent()
            assertEquals(1, fixture.auth.refreshes.size)
            assertEquals("rotated-access", fixture.api.lastToken)
            fixture.repository.importHistory()
            runCurrent()
            assertEquals(1, fixture.auth.refreshes.size)
            fixture.repository.close()
        }

    @Test
    fun failedImportContinuesAtUnfinishedPageAndDisconnectDropsQueue() =
        runTest {
            val fixture = fixture()
            fixture.connect()
            fixture.api.failPage = 2
            fixture.api.morePages = true
            fixture.repository.importWatchlist()
            runCurrent()
            assertEquals(listOf(1, 2), fixture.api.pages)
            fixture.api.failPage = null
            fixture.repository.importWatchlist()
            runCurrent()
            assertEquals(listOf(1, 2, 2), fixture.api.pages)
            fixture.repository.setScrobbling(true)
            fixture.api.failure = TraktApiException(503)
            fixture.record(TraktPlaybackAction.Stop)
            runCurrent()
            assertEquals(1, fixture.repository.state.value.pending)
            fixture.repository.disconnect()
            runCurrent()
            assertFalse(fixture.repository.state.value.connected)
            assertEquals(0, fixture.repository.state.value.pending)
            fixture.repository.close()
        }

    @Test
    fun optingOutDuringTokenRefreshDoesNotSendQueuedPlayback() =
        runTest {
            val fixture = fixture()
            fixture.auth.token = token.copy(createdAt = 1, expiresIn = 60)
            fixture.connect()
            fixture.repository.setScrobbling(true)
            val gate = CompletableDeferred<Unit>()
            fixture.auth.refreshGate = gate
            fixture.record(TraktPlaybackAction.Stop)
            runCurrent()
            assertEquals(1, fixture.auth.refreshes.size)

            fixture.repository.setScrobbling(false)
            gate.complete(Unit)
            runCurrent()
            assertTrue(fixture.api.writes.isEmpty())
            assertEquals(0, fixture.repository.state.value.pending)

            fixture.repository.setScrobbling(true)
            advanceTimeBy(1_000)
            fixture.record(TraktPlaybackAction.Start)
            runCurrent()
            assertEquals(listOf(TraktPlaybackAction.Start), fixture.api.writes)
            fixture.repository.close()
        }

    @Test
    fun disconnectedImportCannotPublishAfterAnotherTraktAccountConnects() =
        runTest {
            val fixture = fixture()
            fixture.connect()
            val gate = CompletableDeferred<Unit>()
            fixture.api.watchlistGate = gate
            fixture.api.watchlistItems = listOf(TraktListItem(type = "movie"))
            fixture.repository.importWatchlist()
            runCurrent()
            assertEquals(TraktOperation.Watchlist, fixture.repository.state.value.operation)
            assertTrue(fixture.repository.state.value.busy)

            fixture.repository.disconnect()
            runCurrent()
            assertFalse(fixture.repository.state.value.busy)
            fixture.auth.token = token.copy(accessToken = "another-access", refreshToken = "another-refresh")
            fixture.connect()
            fixture.repository.setScrobbling(true)

            gate.complete(Unit)
            runCurrent()
            assertTrue(fixture.imported.isEmpty())
            assertTrue(fixture.repository.state.value.connected)
            assertTrue(fixture.repository.state.value.scrobbling)
            assertEquals("Trakt 已连接；播放上报默认关闭", fixture.repository.state.value.message)
            fixture.repository.close()
        }

    @Test
    fun refreshStartedByRetryLoopDoesNotStopLoopAfterDisconnect() =
        runTest {
            val fixture = fixture()
            fixture.connect()
            fixture.repository.setScrobbling(true)
            fixture.api.failure = TraktApiException(503)
            fixture.record(TraktPlaybackAction.Stop)
            runCurrent()
            // A rejected credential makes the periodic retry wait for token refresh.
            val gate = CompletableDeferred<Unit>()
            fixture.auth.refreshGate = gate
            fixture.api.failure = TraktApiException(401)
            advanceTimeBy(5_000)
            runCurrent()
            assertEquals(1, fixture.auth.refreshes.size)
            fixture.repository.disconnect()
            runCurrent()
            gate.complete(Unit)
            runCurrent()
            fixture.auth.refreshGate = null
            fixture.connect()
            fixture.repository.close()
        }

    @Test
    fun multibytePlaybackQueueRespectsTheActualEncryptedEntryLimit() =
        runTest {
            val stored = TestSecureStore()
            var largestWrite = 0
            val boundedStore =
                object : SecureStore by stored {
                    override fun put(
                        key: String,
                        value: ByteArray,
                    ) {
                        require(value.size <= SECURE_STORE_MAX_VALUE_BYTES)
                        largestWrite = maxOf(largestWrite, value.size)
                        stored.put(key, value)
                    }
                }
            val fixture = fixture(boundedStore)
            fixture.connect()
            fixture.repository.setScrobbling(true)
            repeat(128) { index ->
                fixture.repository.recordPlayback(
                    media,
                    "$index:${"影".repeat(128)}",
                    TraktPlaybackAction.Stop,
                    95_000,
                    100_000,
                )
            }
            val pending = fixture.repository.state.value.pending
            assertTrue(pending in 1..127)
            assertTrue(largestWrite <= SECURE_STORE_MAX_VALUE_BYTES)
            assertTrue(
                fixture.repository.state.value.error
                    .orEmpty()
                    .contains("存储已满"),
            )
            assertTrue(fixture.repository.state.value.connected)
            fixture.repository.close()
        }

    @Test
    fun malformedProviderIdsCannotOverflowThePlaybackOutbox() =
        runTest {
            val fixture = fixture()
            fixture.connect()
            fixture.repository.setScrobbling(true)
            fixture.repository.recordPlayback(
                media.copy(ids = TraktIds(tmdb = 603, imdb = "tt" + "1".repeat(70_000))),
                "untrusted-metadata",
                TraktPlaybackAction.Stop,
                95_000,
                100_000,
            )
            assertEquals(0, fixture.repository.state.value.pending)
            assertTrue(TraktPlaybackMedia("movie", TraktIds(imdb = "tt0133093")).valid())
            assertFalse(TraktPlaybackMedia("movie", TraktIds(tmdb = -1)).valid())
            fixture.repository.close()
        }

    @Test
    fun playbackPersistenceFailurePreservesTheQueueAndShowsAnError() =
        runTest {
            val stored = TestSecureStore()
            val fixture = fixture(stored)
            fixture.connect()
            fixture.repository.setScrobbling(true)
            stored.failWrites = true
            fixture.record(TraktPlaybackAction.Stop)
            assertEquals(0, fixture.repository.state.value.pending)
            assertTrue(
                fixture.repository.state.value.error
                    .orEmpty()
                    .contains("安全保存"),
            )
            assertTrue(fixture.repository.state.value.connected)
            fixture.repository.close()
        }

    private fun TestScope.fixture(secureStore: SecureStore = TestSecureStore()): Fixture {
        val api = FakeApi()
        val auth = FakeAuth { BASE_TIME + testScheduler.currentTime }
        val owner = MutableStateFlow<String?>("account:adult")
        val imported = mutableListOf<TraktListItem>()
        val sink =
            object : TraktImportSink {
                override suspend fun importWatchlist(item: TraktListItem) = imported.add(item)

                override suspend fun importHistory(item: TraktListItem) = imported.add(item)
            }
        val repository =
            TraktRepository(api, auth, secureStore, owner, sink, backgroundScope) {
                BASE_TIME +
                    testScheduler.currentTime
            }
        repository.start()
        runCurrent()
        return Fixture(repository, api, auth, owner, imported, this)
    }

    private class Fixture(
        val repository: TraktRepository,
        val api: FakeApi,
        val auth: FakeAuth,
        val owner: MutableStateFlow<String?>,
        val imported: List<TraktListItem>,
        val scope: TestScope,
    ) {
        fun connect() {
            repository.connect(true)
            scope.runCurrent()
            scope.advanceTimeBy(5_000)
            scope.runCurrent()
            assertTrue(repository.state.value.connected)
        }

        fun record(action: TraktPlaybackAction) =
            repository.recordPlayback(media, "playback-1", action, 95_000, 100_000)
    }

    internal class FakeAuth(
        private val now: () -> Long,
    ) : TraktAuthApi {
        var token = TraktRepositoryTest.token
        val refreshes = mutableListOf<TraktRefreshRequest>()
        var refreshGate: CompletableDeferred<Unit>? = null

        override suspend fun configuration() = TraktConfiguration("public-id", true, true)

        override suspend fun begin(device: Boolean) =
            TraktAuthChallenge(
                "request-0000000001",
                "https://auth.trakt.tv/activate",
                "ABCD",
                now() + 600_000,
            )

        override suspend fun poll(id: String) = TraktAuthPoll(TraktAuthStatus.Connected, token)

        override suspend fun cancel(id: String) {}

        override suspend fun refresh(request: TraktRefreshRequest): TraktToken {
            refreshes += request
            refreshGate?.await()
            return TraktRepositoryTest.token.copy(accessToken = "rotated-access", refreshToken = "rotated-refresh")
        }

        override suspend fun revoke(accessToken: String) {}
    }

    internal class FakeApi : TraktApi {
        val writes = mutableListOf<TraktPlaybackAction>()
        val pages = mutableListOf<Int>()
        var failure: Exception? = null
        var failPage: Int? = null
        var morePages = false
        var lastToken: String? = null
        var watchlistGate: CompletableDeferred<Unit>? = null
        var watchlistItems = emptyList<TraktListItem>()

        override suspend fun history(
            clientId: String,
            token: String,
            page: Int,
            endAt: String,
        ): TraktPage {
            lastToken =
                token
            return TraktPage(emptyList(), false)
        }

        override suspend fun watchlist(
            clientId: String,
            token: String,
            page: Int,
        ): TraktPage {
            pages += page
            watchlistGate?.await()
            if (page == failPage) error("network unavailable")
            return TraktPage(watchlistItems, morePages && page == 1)
        }

        override suspend fun scrobble(
            clientId: String,
            token: String,
            media: TraktPlaybackMedia,
            action: TraktPlaybackAction,
            progress: Float,
        ) {
            writes +=
                action
            failure?.let { throw it }
        }
    }

    companion object {
        private const val BASE_TIME = 1_700_000_000_000L
        private val token = TraktToken("access", "refresh", 604800, BASE_TIME / 1000)
        private val media = TraktPlaybackMedia("movie", TraktIds(tmdb = 603))
    }
}
