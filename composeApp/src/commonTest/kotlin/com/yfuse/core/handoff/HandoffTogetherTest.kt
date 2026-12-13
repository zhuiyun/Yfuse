package com.yfuse.core.handoff

import com.yfuse.core.sync.WatchTogetherState
import com.yfuse.watch.protocol.HandoffDevice
import com.yfuse.watch.protocol.HandoffEnvelope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HandoffTogetherTest {
    private val movie = HandoffMedia("tmdb:603", "Movie", "server", "item", 1_000, 60_000, profileId = "adult")
    private val target = HandoffElsewhere("tv", "TV", "Movie", 1_000, 60_000, movie.mediaKey, "adult")

    private class Rooms : HandoffWatchRooms {
        override val state = MutableStateFlow(WatchTogetherState())
        var hosts = 0
        var joins = 0
        var cancellations = 0
        var wait = false
        var joinedMedia: String? = null

        override fun host(key: String) {
            hosts++
            state.value = WatchTogetherState(connected = true, isHost = true, roomCode = "ABC234", mediaKey = key)
        }

        override fun join(
            code: String,
            key: String,
        ): () -> Unit {
            joins++
            state.value =
                if (wait) {
                    WatchTogetherState(connecting = true)
                } else {
                    WatchTogetherState(connected = true, roomCode = code, mediaKey = joinedMedia ?: key)
                }
            return {
                cancellations++
                state.value = WatchTogetherState()
            }
        }
    }

    private class Cards : HandoffPayloadCipher {
        override fun encrypt(
            requestId: String,
            media: HandoffMedia,
        ) = HandoffEnvelope(requestId, Json.encodeToString(media))

        override fun decrypt(
            requestId: String,
            envelope: HandoffEnvelope,
        ): HandoffMedia {
            require(requestId == envelope.nonce)
            return Json.decodeFromString(envelope.ciphertext)
        }
    }

    private inner class Device(
        scope: TestScope,
        val id: String,
    ) {
        val rooms = Rooms()
        val player = HandoffControllerTest.FakePlayback()
        val api = HandoffControllerTest.FakeApi { scope.testScheduler.currentTime }.apply { currentSession = id }
        val owner = MutableStateFlow<String?>("user:adult")
        val controller =
            HandoffController(
                api,
                Cards(),
                player,
                owner,
                scope.backgroundScope,
                id,
                "Android",
                canReceive = { player.playing == null },
                cryptoDispatcher = StandardTestDispatcher(scope.testScheduler),
                rooms = rooms,
                now = { scope.testScheduler.currentTime },
            )

        fun read(other: Device) {
            val heartbeat = requireNotNull(other.api.lastHeartbeat)
            assertNull(heartbeat.pull)
            api.devices =
                listOf(HandoffDevice(other.id, other.id, "Android", 0, heartbeat.canReceive, heartbeat.nowPlaying))
            controller.refreshPresence()
        }
    }

    @Test
    fun twoDevicesCreateOnceAndFollowTheSameMovieWithoutAPullOrPause() =
        runTest {
            val source = Device(this, "tv")
            val guest = Device(this, "phone")
            source.player.playing = movie
            source.controller.start()
            guest.controller.start()
            runCurrent()
            source.controller.refreshPresence()
            runCurrent()
            guest.read(source)
            runCurrent()
            val offer =
                guest.controller.state.value.playingElsewhere
                    .single()
            repeat(2) { guest.controller.watchTogether(offer) }
            runCurrent()
            assertEquals(
                "together:phone",
                guest.api.lastHeartbeat
                    ?.nowPlaying
                    ?.nonce,
            )
            source.read(guest)
            runCurrent()
            assertTrue(
                source.controller.state.value.playingElsewhere
                    .isEmpty(),
            )
            assertEquals(1, source.rooms.hosts)
            assertEquals(
                "together:tv",
                source.api.lastHeartbeat
                    ?.nowPlaying
                    ?.nonce,
            )
            guest.read(source)
            runCurrent()
            assertEquals(1, guest.rooms.joins)
            assertEquals("ABC234", guest.rooms.state.value.roomCode)
            assertEquals(movie.mediaKey, guest.rooms.state.value.mediaKey)
            assertFalse(guest.controller.state.value.busy)
            assertNull(guest.controller.state.value.togetherFailure)
            assertEquals(0, source.api.offers)
            assertEquals(0, source.player.pauses)
            assertEquals(0, guest.player.starts)
            source.controller.close()
            guest.controller.close()
        }

    @Test
    fun existingRoomNeedsNoNewRoomAndCannotBeTakenOver() =
        runTest {
            val source = Device(this, "tv")
            val guest = Device(this, "phone")
            source.player.playing = movie
            source.rooms.host(movie.mediaKey)
            source.controller.start()
            guest.controller.start()
            runCurrent()
            source.controller.refreshPresence()
            runCurrent()
            guest.read(source)
            runCurrent()
            val room =
                guest.controller.state.value.playingElsewhere
                    .single()
            assertTrue(room.roomOnly)
            guest.controller.continueHere(room)
            assertNull(guest.controller.state.value.continuing)
            guest.controller.watchTogether(room)
            runCurrent()
            assertEquals(1, guest.rooms.joins)
            assertEquals("ABC234", guest.rooms.state.value.roomCode)
            assertNull(guest.api.lastHeartbeat?.nowPlaying)
            assertNull(guest.api.lastHeartbeat?.pull)
            source.controller.close()
            guest.controller.close()
        }

    @Test
    fun staleAndForeignRequestsNeverCreateRooms() {
        val rooms = Rooms()
        val host = HandoffTogether(rooms)
        val offer = assertNotNull(host.presence(movie))
        val command = offer.copy(together = offer.together!!.copy(requestFor = "tv", requestedAt = 1))
        host.answer("another", movie, command, 2)
        host.answer("tv", movie, command, 26_000)
        host.answer("tv", movie.copy(profileId = "child"), command, 2)
        host.answer("tv", movie.copy(itemId = "next"), command, 2)
        host.answer("tv", null, command, 2)
        host.presence(null)
        host.presence(movie)
        host.answer("tv", movie, command, 2)
        assertEquals(0, rooms.hosts)
    }

    @Test
    fun legacyTimeoutAndChangedEpisodeNeverFallBackToTakeover() =
        runTest {
            val rooms = Rooms()
            val guest = HandoffTogether(rooms)
            val offer = assertNotNull(guest.presence(movie))
            assertNotNull(guest.watch(target, movie, 0, { true }) { error("legacy") })
            assertNotNull(guest.watch(target, offer, 0, { true }) { awaitCancellation() })
            assertNull(guest.request)
            val next = offer.copy(itemId = "next", together = offer.together!!.copy(room = "ABC234"))
            assertNotNull(guest.watch(target, offer, 0, { true }) { next })
            assertEquals(0, rooms.joins)
        }

    @Test
    fun cancellingAndSwitchingAccountsWithdrawTheRequest() =
        runTest {
            val guest = Device(this, "phone")
            val offer = HandoffTogether(Rooms()).presence(movie)!!
            guest.api.devices =
                listOf(HandoffDevice("tv", "tv", "Android", 0, false, Cards().encrypt("now-playing:tv", offer)))
            guest.controller.start()
            runCurrent()
            val other =
                guest.controller.state.value.playingElsewhere
                    .single()
            guest.controller.watchTogether(other)
            runCurrent()
            guest.controller.cancelTransfer()
            runCurrent()
            assertNull(guest.api.lastHeartbeat?.nowPlaying)
            assertNull(guest.controller.state.value.joiningTogether)
            guest.controller.watchTogether(other)
            runCurrent()
            guest.owner.value = null
            advanceTimeBy(30_000)
            assertFalse(guest.controller.state.value.signedIn)
            assertEquals(0, guest.rooms.joins)
            guest.controller.close()
        }

    @Test
    fun aRoomWhoseHostChangedEpisodesDuringJoinIsNotAccepted() =
        runTest {
            val rooms = Rooms().apply { joinedMedia = "tmdb:next" }
            val guest = HandoffTogether(rooms)
            val offer = assertNotNull(guest.presence(movie))
            val card = offer.copy(together = offer.together!!.copy(room = "ABC234"))
            assertEquals("对方已切换影片，请刷新后重试", guest.watch(target, card, 0, { true }) { error("direct") })
            assertEquals(1, rooms.cancellations)
            assertFalse(rooms.state.value.connected)
        }

    @Test
    fun onlyTheHostSharesItsRoomAndAnExistingConnectionIsPreserved() =
        runTest {
            val rooms = Rooms()
            val guest = HandoffTogether(rooms)
            val offer = guest.presence(movie)!!
            val room = offer.copy(together = offer.together!!.copy(room = "ABC234"))
            rooms.join("ABC235", movie.mediaKey)
            assertNull(guest.presence(movie))
            assertNotNull(guest.watch(target, room, 0, { true }) { error("busy") })
            assertEquals("ABC235", rooms.state.value.roomCode)
            assertEquals(0, rooms.cancellations)
            rooms.state.value = WatchTogetherState()
            rooms.wait = true
            assertNotNull(guest.watch(target, room, 0, { true }) { error("direct") })
            assertEquals(1, rooms.cancellations)
            assertFalse(room.toString().contains("ABC234"))
        }
}
