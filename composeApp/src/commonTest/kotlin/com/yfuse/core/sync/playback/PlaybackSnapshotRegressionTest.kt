package com.yfuse.core.sync.playback

import com.russhwolf.settings.MapSettings
import com.russhwolf.settings.Settings
import com.yfuse.core.sync.watchMatchKeys
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PlaybackSnapshotRegressionTest {
    private val settings = MapSettings()
    private val store = PlaybackSyncStore(settings) { 1_800_000_000_000L }

    private fun pull(
        position: Long,
        date: Long?,
        duration: Long = 3_600_000L,
    ) = store.absorbServerProgressBatch(
        "server",
        listOf(PlaybackSyncStore.ServerProgressInput("item", position, false, date, duration)),
        store.scopeToken,
    )

    private fun PlaybackSyncStore.resume() =
        authoritativeStartPositionMs("emby:item", serverId = "server", serverItemId = "item")

    @Test
    fun importedMirrorRejectsStaleAndUndatedRepliesButAllowsLaterRewatch() {
        pull(300_000L, 1_000L)
        pull(1_320_000L, 601_000L)
        val revision = store.changes.value
        pull(300_000L, 1_000L)
        pull(300_000L, null)
        assertEquals(revision, store.changes.value)
        assertEquals(1_320_000L, PlaybackSyncStore(settings).resume())
        pull(310_000L, 701_000L)
        assertEquals(310_000L, PlaybackSyncStore(settings).resume())
        assertTrue(store.pending().isEmpty())
    }

    @Test
    fun runtimeChangesInEitherDirectionUpdateCompletionEvenIfThePositionDoesNotChange() {
        pull(300_000L, 1_000L, 1_200_000L)
        pull(1_320_000L, 2_000L)
        assertEquals(1_320_000L, store.resume())
        pull(1_170_000L, 3_000L, 1_200_000L)
        assertEquals(0L, store.resume())
        pull(1_170_000L, 3_000L)
        assertEquals(1_170_000L, store.resume())
        pull(1_170_000L, 4_000L, 0L)
        assertEquals(3_600_000L, PlaybackSyncStore(settings).stateForServerItem("server", "item")?.durationMs)
    }

    @Test
    fun theExistingSharedItemAliasStillCarriesResumeAcrossServers() {
        fun keys(tmdb: String) = watchMatchKeys(mapOf("Tmdb" to tmdb), fallbackId = "7")

        fun play(
            server: String,
            tmdb: String,
            position: Long,
        ) = store.updatePlayback(
            keys(tmdb).first(),
            keys(tmdb),
            position,
            3_600_000L,
            false,
            "session-$server",
            server,
            "7",
            PlaybackMutationKind.AutoProgress,
            PlaybackSyncTrigger.Stop,
        )
        play("A", "111", 300_000L)
        assertEquals(
            300_000L,
            store.authoritativeStartPositionMs(keys("222").first(), keys("222"), "B", serverItemId = "7"),
        )
        play("B", "222", 1_320_000L)
        assertEquals(1_320_000L, PlaybackSyncStore(settings).stateForServerItem("A", "7")?.positionMs)
    }

    @Test
    fun legacySnapshotOverFourMiBRetainsAllTitlesAndPendingWorkAcrossReloads() {
        val records =
            List(512) { i ->
                val state =
                    PlaybackStateRecord(
                        mediaKey = "tmdb:$i",
                        deviceId = "device",
                        serverId = "server",
                        serverItemId = "$i",
                        lastPlayedAtEpochMs = i.toLong(),
                        aliases = List(24) { "source-$it-" + "影".repeat(120) },
                    )
                StoredPlaybackDocument(PlaybackSyncDocument(state = state), dirty = i == 511, mutationId = "m$i")
            }
        val payload = Json.encodeToString(records)
        assertTrue(payload.encodeToByteArray().size > 4 * 1024 * 1024)
        val key = "playback.cross_platform.documents.v1"
        settings.putString(key, payload)
        val loaded = PlaybackSyncStore(settings)
        assertEquals(512, loaded.statesForServer("server").size)
        loaded.bindAccount("first")
        loaded.enqueueServerApply(records.first().document, listOf("target"))
        loaded.updateCursor(99L)
        assertTrue(loaded.absorbServerProgress("server", "0", 500L, false, 500_000L))
        assertTrue(settings.keys.any { it.startsWith("$key.page.") })
        val restored = PlaybackSyncStore(settings)
        assertEquals(512, restored.statesForServer("server").size)
        assertEquals(500L, restored.stateForServerItem("server", "0")?.positionMs)
        assertEquals("m511", restored.pending().single().mutationId)
        assertEquals(1, restored.serverApplyCount())
        assertEquals(99L, restored.cursor())
        restored.bindAccount("second")
        assertFalse(settings.keys.any { it.startsWith(key) })
        assertEquals(0, PlaybackSyncStore(settings).serverApplyCount())
    }

    @Test
    fun oversizedWriteBackQueueRetainsEveryTaskAndOnlyRetriesUnfinishedTargets() {
        val queue =
            List(512) { i ->
                val state =
                    PlaybackStateRecord(
                        mediaKey = "tmdb:$i",
                        deviceId = "device",
                        aliases = List(24) { "source-$i-$it-" + "片".repeat(120) },
                    )
                PendingPlaybackServerApply("task-$i", PlaybackSyncDocument(state = state), listOf("one", "two"))
            }
        val key = "playback.cross_platform.server_applies.v1"
        val raw = Json.encodeToString(queue)
        assertTrue(raw.encodeToByteArray().size > 4 * 1024 * 1024)
        settings.putString(key, raw)
        val loaded = PlaybackSyncStore(settings)
        assertEquals(512, loaded.serverApplyCount())
        loaded.markServerApplySucceeded("task-0", "one")
        val restored = PlaybackSyncStore(settings)
        assertTrue(settings.keys.any { it.startsWith("$key.page.") })
        assertEquals(512, restored.serverApplyCount())
        assertEquals(listOf("two"), restored.pendingServerApplies(1L).first().remainingServerIds)
        restored.bindAccount("first")
        restored.bindAccount("second")
        assertFalse(settings.keys.any { it.startsWith(key) })
    }

    @Test
    fun interruptedPageWriteLeavesPreviousGenerationReadableAndRetryReplacesIt() {
        var interrupt = false
        val failing =
            object : Settings by settings {
                override fun putString(
                    key: String,
                    value: String,
                ) {
                    if (interrupt && key.endsWith(".1")) error("interrupted second page")
                    settings.putString(key, value)
                }
            }
        val pages = PlaybackListStorage(failing, "root", Json, String.serializer(), limit = 16, pageBytes = 32)
        val first = List(8) { "第一$it" }
        val second = List(8) { "第二$it" }
        pages.write(first)
        interrupt = true
        assertFailsWith<IllegalStateException> { pages.write(second) }
        assertEquals(first, pages.read())
        interrupt = false
        pages.write(second)
        assertEquals(second, pages.read())
        pages.write(listOf("tiny"))
        assertEquals(listOf("tiny"), pages.read())
        assertFalse(settings.keys.any { it.startsWith("root.page.") })
    }

    @Test
    fun failedQueuePersistenceBlocksCheckpointUntilThePendingWriteSucceeds() {
        var interrupt = true
        val failing =
            object : Settings by settings {
                override fun putString(
                    key: String,
                    value: String,
                ) {
                    if (interrupt && key == "playback.cross_platform.server_applies.v1") error("disk full")
                    settings.putString(key, value)
                }
            }
        val session = PlaybackSyncStore(failing)
        val state = PlaybackStateRecord("tmdb:9", deviceId = "test")
        session.enqueueServerApply(PlaybackSyncDocument(state = state), listOf("target"))
        session.updateCursor(8L)
        assertEquals(0L, session.cursor())
        interrupt = false
        session.updateCursor(8L)
        val restored = PlaybackSyncStore(settings)
        assertEquals(8L, restored.cursor())
        assertEquals(1, restored.serverApplyCount())
    }

    @Test
    fun aDamagedProgressSnapshotNeverDeletesTheIndependentWriteBackQueue() {
        val state = PlaybackStateRecord("tmdb:7", deviceId = "test")
        store.enqueueServerApply(PlaybackSyncDocument(state = state), listOf("target"))
        settings.putString("playback.cross_platform.documents.v1", "{broken")
        assertEquals(1, PlaybackSyncStore(settings).serverApplyCount())
    }
}
