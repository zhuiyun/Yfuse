package com.yfuse.core.sync.playback

import com.russhwolf.settings.MapSettings
import com.russhwolf.settings.Settings
import com.yfuse.core.personal.DEFAULT_PERSONAL_PROFILE
import com.yfuse.core.personal.PersonalLibraryRepository
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PlaybackSyncStoreTest {
    @Test
    fun olderCloudReceiptsCannotDiscardAMergedManualMarkOrRewindItsCursor() {
        val settings = MapSettings()
        val store = PlaybackSyncStore(settings)
        val sent = store.markManual("tmdb:1", watched = false, serverId = "one", serverItemId = "local")
        val other =
            sent.document.copy(
                state = sent.document.state.copy(serverId = "two", serverItemId = "remote", progressEpoch = 0L),
            )
        store.applyRemote(other, "entity", 12L)
        val merged = store.pending().single()
        assertTrue(merged.mutationId != sent.mutationId)
        store.markUploaded("tmdb:1", emptyList(), entityKey = "entity", mutationId = sent.mutationId, cursor = 11L)
        store.applyRemote(other, "entity", 10L)
        val persisted = PlaybackSyncStore(settings).pending().single()
        assertEquals(merged.mutationId, persisted.mutationId)
        assertEquals(12L, persisted.remoteCursors["entity"])
        assertFalse(persisted.document.state.played)
        assertTrue(persisted.document.state.matchesSource("two", "remote"))
    }

    @Test
    fun historyBatchMatchesIndividualResolutionAcrossAliasesAndServers() {
        val store = PlaybackSyncStore(MapSettings())
        store.markManual("tmdb:1", listOf("imdb:tt1"), true, "alpha", "1")
        store.markManual("emby:2", watched = false, serverId = "beta", serverItemId = "2")
        val keys =
            mapOf(
                ("alpha" to "1") to "legacy:1",
                ("beta" to "3") to "imdb:tt1",
                ("beta" to "2") to "emby:2",
                ("gamma" to "2") to "emby:2",
            )
        val resolved = store.resolveHistoryStates(keys)
        keys.forEach { (source, key) ->
            val single =
                store
                    .resolveState(key, serverId = source.first, serverItemId = source.second)
                    ?.copy(serverId = source.first, serverItemId = source.second)
            assertEquals(single, resolved[source])
        }
    }

    private class CountingSettings(
        val backing: MapSettings = MapSettings(),
    ) : Settings by backing {
        var documentWrites = 0

        override fun putString(
            key: String,
            value: String,
        ) {
            if (key == "playback.cross_platform.documents.v1") documentWrites++
            backing.putString(key, value)
        }
    }

    private fun PlaybackSyncStore.play(
        positionMs: Long,
        trigger: PlaybackSyncTrigger,
        mediaKey: String = "tmdb:1",
    ) = updatePlayback(
        mediaKey = mediaKey,
        aliases = emptyList(),
        positionMs = positionMs,
        durationMs = 100_000L,
        played = false,
        sessionId = "session",
        serverId = "server-a",
        serverItemId = "item-a",
        mutationKind = PlaybackMutationKind.AutoProgress,
        trigger = trigger,
    )

    private fun persistedPosition(
        settings: CountingSettings,
        mediaKey: String = "tmdb:1",
    ): Long? =
        PlaybackSyncStore(settings.backing)
            .find(mediaKey)
            ?.document
            ?.state
            ?.positionMs

    @Test
    fun observableProgressChangesBeforeDeferredDiskFlush() {
        val settings = CountingSettings()
        val store = PlaybackSyncStore(settings) { 1_000L }
        val initial = store.changes.value
        store.play(1_000L, PlaybackSyncTrigger.Started)
        assertTrue(store.changes.value > initial)
        val started = store.changes.value

        store.play(12_000L, PlaybackSyncTrigger.Periodic)

        assertTrue(store.changes.value > started)
        assertEquals(12_000L, store.stateForServerItem("server-a", "item-a")?.positionMs)
        assertEquals(1_000L, persistedPosition(settings))
        val beforeFlush = store.changes.value
        store.flush()
        assertEquals(beforeFlush, store.changes.value)
        assertEquals(12_000L, persistedPosition(settings))
    }

    @Test
    fun accountResetInvalidatesLocalProgressProjection() {
        val store = PlaybackSyncStore(MapSettings()) { 1_000L }
        store.bindAccount("first")
        store.play(12_000L, PlaybackSyncTrigger.Stop)
        val beforeReset = store.changes.value

        store.bindAccount("second")

        assertTrue(store.changes.value > beforeReset)
        assertEquals(null, store.stateForServerItem("server-a", "item-a"))
    }

    @Test
    fun profileSwitchInvalidatesProgressWithoutAnotherPlaybackWrite() =
        runTest {
            val settings = MapSettings()
            val personal = PersonalLibraryRepository(settings)
            val store = PlaybackSyncStore(settings, personal = personal)
            store.play(12_000L, PlaybackSyncTrigger.Stop)
            personal.saveProfile(name = "Other", child = false, serverIds = emptySet()).getOrThrow()
            val other =
                personal.state.value.profiles
                    .last()
                    .id
            val beforeSwitch = store.changes.value

            personal.switchProfile(other).getOrThrow()

            assertTrue(store.changes.value > beforeSwitch)
            assertEquals(null, store.stateForServerItem("server-a", "item-a"))
            val beforeReturn = store.changes.value
            personal.switchProfile(DEFAULT_PERSONAL_PROFILE).getOrThrow()
            assertTrue(store.changes.value > beforeReturn)
            assertEquals(12_000L, store.stateForServerItem("server-a", "item-a")?.positionMs)
        }

    @Test
    fun serverProgressBatchPublishesOneCompleteSnapshot() {
        val store = PlaybackSyncStore(MapSettings()) { 1_000L }
        val beforePull = store.changes.value
        store.absorbServerProgressBatch(
            "server-a",
            listOf(
                PlaybackSyncStore.ServerProgressInput("item-a", 10_000L, false),
                PlaybackSyncStore.ServerProgressInput("item-b", 20_000L, false),
            ),
            store.scopeToken,
        )
        assertEquals(beforePull + 1L, store.changes.value)
        assertEquals(10_000L, store.stateForServerItem("server-a", "item-a")?.positionMs)
        assertEquals(20_000L, store.stateForServerItem("server-a", "item-b")?.positionMs)
    }

    @Test
    fun periodicProgressIsCoalescedUntilATerminalTriggerWritesItThrough() {
        val settings = CountingSettings()
        val store = PlaybackSyncStore(settings) { 1_000L }
        store.play(0L, PlaybackSyncTrigger.Started)
        assertEquals(1, settings.documentWrites)

        (1..30).forEach { tick -> store.play(tick * 10_000L % 90_000L + 1L, PlaybackSyncTrigger.Periodic) }

        // Thirty ticks cost no serialization, yet every reader of this store sees the newest one.
        assertEquals(1, settings.documentWrites)
        assertEquals(
            30_001L,
            store
                .find("tmdb:1")
                ?.document
                ?.state
                ?.positionMs,
        )
        assertEquals(0L, persistedPosition(settings))

        store.play(42_000L, PlaybackSyncTrigger.Pause)
        assertEquals(2, settings.documentWrites)
        assertEquals(42_000L, persistedPosition(settings))
    }

    @Test
    fun everyTriggerThatCanEndASessionIsWrittenThrough() {
        listOf(
            PlaybackSyncTrigger.Pause,
            PlaybackSyncTrigger.Seek,
            PlaybackSyncTrigger.Stop,
            PlaybackSyncTrigger.Background,
            PlaybackSyncTrigger.Completed,
            PlaybackSyncTrigger.Manual,
        ).forEach { trigger ->
            val settings = CountingSettings()
            val store = PlaybackSyncStore(settings) { 1_000L }
            store.play(0L, PlaybackSyncTrigger.Started)
            store.play(10_000L, PlaybackSyncTrigger.Periodic)
            store.play(20_000L, trigger)
            assertEquals(20_000L, persistedPosition(settings), "trigger=$trigger")
        }
    }

    @Test
    fun flushAndTheAgeLimitBoundWhatAProcessDeathCanLose() {
        val settings = CountingSettings()
        var now = 1_000L
        val store = PlaybackSyncStore(settings) { now }
        store.play(0L, PlaybackSyncTrigger.Started)

        store.play(10_000L, PlaybackSyncTrigger.Periodic)
        assertEquals(0L, persistedPosition(settings))
        store.flush()
        assertEquals(10_000L, persistedPosition(settings))
        val afterFlush = settings.documentWrites
        store.flush()
        assertEquals(afterFlush, settings.documentWrites)

        now += 59_000L
        store.play(20_000L, PlaybackSyncTrigger.Periodic)
        assertEquals(10_000L, persistedPosition(settings))
        now += 1_000L
        store.play(30_000L, PlaybackSyncTrigger.Periodic)
        assertEquals(30_000L, persistedPosition(settings))
    }

    @Test
    fun theFirstTickOfANewRecordAndOtherMutationsCarryCoalescedProgressToDisk() {
        val settings = CountingSettings()
        val store = PlaybackSyncStore(settings) { 1_000L }
        store.play(0L, PlaybackSyncTrigger.Started)
        store.play(10_000L, PlaybackSyncTrigger.Periodic)

        // A record that does not exist yet is never deferred, and the write is the whole list.
        store.play(5_000L, PlaybackSyncTrigger.Periodic, mediaKey = "tmdb:2")
        assertEquals(5_000L, persistedPosition(settings, "tmdb:2"))
        assertEquals(10_000L, persistedPosition(settings))

        store.play(20_000L, PlaybackSyncTrigger.Periodic)
        store.markManual("tmdb:2", watched = true)
        assertEquals(20_000L, persistedPosition(settings))
    }

    @Test
    fun aDeferredUploadAcknowledgementOnlyCostsAResendAfterProcessDeath() {
        val settings = CountingSettings()
        val store = PlaybackSyncStore(settings) { 1_000L }
        val pending = store.play(40_000L, PlaybackSyncTrigger.Stop)
        val writes = settings.documentWrites

        store.markUploaded(
            mediaKey = "tmdb:1",
            aliases = emptyList(),
            entityKey = "entity",
            mutationId = pending.mutationId,
            cursor = 5L,
        )

        assertEquals(writes, settings.documentWrites)
        assertTrue(store.pending().isEmpty())
        val restarted = PlaybackSyncStore(settings.backing)
        assertEquals(pending.mutationId, restarted.pending().single().mutationId)
        assertEquals(
            40_000L,
            restarted
                .find("tmdb:1")
                ?.document
                ?.state
                ?.positionMs,
        )

        store.flush()
        assertTrue(PlaybackSyncStore(settings.backing).pending().isEmpty())
    }

    @Test
    fun a_missing_entity_rebase_survives_restart_without_losing_the_local_mutation() {
        val settings = MapSettings()
        val store = PlaybackSyncStore(settings) { 1_000L }
        store.markManual("tmdb:1", watched = true)
        val pending = store.pending().single()
        store.markUploaded("tmdb:1", emptyList(), entityKey = "entity", mutationId = pending.mutationId, cursor = 7L)
        store.markManual("tmdb:1", watched = false)
        val rejected = store.pending().single()

        assertTrue(store.resetMissingRemoteCursor(rejected, "entity", 7L))

        val restored = PlaybackSyncStore(settings).pending().single()
        assertEquals(rejected.document, restored.document)
        assertEquals(rejected.mutationId, restored.mutationId)
        assertTrue(restored.dirty)
        assertEquals(null, restored.remoteCursors["entity"])
    }

    @Test
    fun a_late_missing_response_cannot_reset_a_newer_cloud_cursor_or_local_mutation() {
        var now = 1_000L
        val store = PlaybackSyncStore(MapSettings()) { now }
        store.markManual("tmdb:1", watched = true)
        val original = store.pending().single()
        store.markUploaded("tmdb:1", emptyList(), entityKey = "entity", mutationId = original.mutationId, cursor = 7L)
        now++
        store.markManual("tmdb:1", watched = false)
        val rejected = store.pending().single()
        store.applyRemote(rejected.document, "entity", 9L)
        assertFalse(store.resetMissingRemoteCursor(rejected, "entity", 7L))
        assertEquals(9L, store.pending().single().remoteCursors["entity"])
        val olderMutation = store.pending().single()
        now++
        store.markManual("tmdb:1", watched = true)
        assertFalse(store.resetMissingRemoteCursor(olderMutation, "entity", 9L))
        assertEquals(9L, store.pending().single().remoteCursors["entity"])
        assertTrue(
            store
                .pending()
                .single()
                .document.state.played,
        )
    }

    @Test
    fun serverBatchPersistsOncePreservesLocalMutationsAndRejectsChangedScope() {
        val backing = MapSettings()
        var writes = 0
        val settings =
            object : Settings by backing {
                override fun putString(
                    key: String,
                    value: String,
                ) {
                    writes++
                    backing.putString(key, value)
                }
            }
        val store = PlaybackSyncStore(settings) { 1_000L }
        val inputs = (1..156).map { PlaybackSyncStore.ServerProgressInput("movie-$it", it * 1_000L, false) }
        writes = 0
        store.absorbServerProgressBatch("server-a", inputs, store.scopeToken)
        assertEquals(1, writes)
        assertTrue(store.pending().isEmpty())
        assertEquals(156_000L, PlaybackSyncStore(backing).stateForServerItem("server-a", "movie-156")?.positionMs)
        store.absorbServerProgressBatch("server-a", inputs, store.scopeToken)
        assertEquals(1, writes)
        store.absorbServerProgressBatch("server-b", inputs, "obsolete-scope")
        assertEquals(null, store.stateForServerItem("server-b", "movie-1"))
        assertEquals(1, writes)
        store.markManual("emby:movie-1", watched = true, serverId = "server-a", serverItemId = "movie-1")
        val afterLocalWrite = writes
        store.absorbServerProgressBatch("server-a", inputs, store.scopeToken)
        assertEquals(afterLocalWrite, writes)
        assertTrue(store.stateForServerItem("server-a", "movie-1")?.played == true)
        assertEquals(1, store.pending().size)
    }

    @Test
    fun aFullStoreJudgesEachPulledItemAgainstWhatTheSamePullAlreadyChanged() {
        val store = PlaybackSyncStore(MapSettings()) { 1_000L }

        fun pulled(
            itemId: String,
            positionMs: Long,
            playedAt: Long,
        ) = PlaybackSyncStore.ServerProgressInput(itemId, positionMs, false, playedAt, 3_600_000L)
        // The store keeps 512 records.
        val full = (1..512).map { pulled("movie-$it", 60_000L, 1_000L + it) }
        store.absorbServerProgressBatch("server-a", full, store.scopeToken)

        store.absorbServerProgressBatch(
            "server-a",
            listOf(
                // Older than everything kept: not imported.
                pulled("older", 60_000L, 500L),
                // The oldest record is watched again, so the oldest kept is now movie-2's 1,002 ...
                pulled("movie-1", 120_000L, 9_000L),
                // ... and an item from that same moment is no newer than it.
                pulled("same-age", 60_000L, 1_002L),
                // Imported, then moved on, within one pull.
                pulled("new", 10_000L, 20_000L),
                pulled("new", 20_000L, 30_000L),
            ),
            store.scopeToken,
        )

        assertEquals(null, store.stateForServerItem("server-a", "older"))
        assertEquals(null, store.stateForServerItem("server-a", "same-age"))
        assertEquals(120_000L, store.stateForServerItem("server-a", "movie-1")?.positionMs)
        assertEquals(20_000L, store.stateForServerItem("server-a", "new")?.positionMs)
        assertEquals(1, store.statesForServer("server-a").count { it.serverItemId == "new" })
        assertEquals(null, store.stateForServerItem("server-a", "movie-2"), "The newest records are kept")
    }

    @Test
    fun serverCooldownCoversEveryQueuedTitleAndSurvivesRestart() {
        val settings = MapSettings()
        val store = PlaybackSyncStore(settings) { 1_000L }
        repeat(40) { index ->
            store.enqueueServerApply(
                PlaybackSyncDocument(state = PlaybackStateRecord(mediaKey = "tmdb:$index", deviceId = "remote")),
                listOf("blocked", "healthy"),
            )
        }

        store.deferServerAppliesForServer("blocked", 31_000L)

        val restored = PlaybackSyncStore(settings) { 2_000L }
        repeat(40) {
            val task = restored.pendingServerApplies(2_000L, limit = 1).single()
            assertEquals(listOf("healthy"), task.readyServerIds(2_000L))
            restored.markServerApplySucceeded(task.id, "healthy")
        }
        assertEquals(40, restored.serverApplyCount())
        assertTrue(restored.pendingServerApplies(30_999L).isEmpty())
        assertEquals(31_000L, restored.nextServerApplyAtEpochMs())
        assertEquals(
            listOf("blocked"),
            restored.pendingServerApplies(31_000L, limit = 1).single().readyServerIds(31_000L),
        )
    }

    @Test
    fun replacingProgressAfterRestartKeepsTheNewPositionAndTheServerCooldown() {
        val settings = MapSettings()
        val store = PlaybackSyncStore(settings) { 1_000L }
        val original =
            PlaybackSyncDocument(
                state = PlaybackStateRecord(mediaKey = "tmdb:1", deviceId = "remote", positionMs = 10_000L),
            )
        store.enqueueServerApply(original, listOf("blocked", "healthy"))
        store.deferServerAppliesForServer("blocked", 31_000L)
        val restored = PlaybackSyncStore(settings) { 2_000L }

        restored.enqueueServerApply(
            original.copy(state = original.state.copy(positionMs = 20_000L)),
            listOf("blocked", "healthy"),
        )

        assertEquals(1, restored.serverApplyCount())
        val task = restored.pendingServerApplies(2_000L).single()
        assertEquals(20_000L, task.document.state.positionMs)
        assertEquals(listOf("healthy"), task.readyServerIds(2_000L))
        restored.markServerApplySucceeded(task.id, "healthy")
        assertTrue(restored.pendingServerApplies(30_999L).isEmpty())
        assertEquals(31_000L, restored.nextServerApplyAtEpochMs())
    }

    @Test
    fun aDifferentTitleInheritsThePersistedServerCooldownWithoutDelayingHealthyServers() {
        val settings = MapSettings()
        val store = PlaybackSyncStore(settings) { 1_000L }
        store.enqueueServerApply(
            PlaybackSyncDocument(state = PlaybackStateRecord(mediaKey = "tmdb:1", deviceId = "remote")),
            listOf("blocked"),
        )
        store.deferServerAppliesForServer("blocked", 31_000L)
        val restored = PlaybackSyncStore(settings) { 2_000L }

        restored.enqueueServerApply(
            PlaybackSyncDocument(state = PlaybackStateRecord(mediaKey = "tmdb:2", deviceId = "remote")),
            listOf("blocked", "healthy"),
        )

        val task = restored.pendingServerApplies(2_000L).single()
        assertEquals("tmdb:2", task.document.state.mediaKey)
        assertEquals(listOf("healthy"), task.readyServerIds(2_000L))
        assertEquals(31_000L, task.deferredUntilByServerId["blocked"])
    }

    @Test
    fun cooledServerStaysDurableWhileHealthyTargetsAdvance() {
        val settings = MapSettings()
        val store = PlaybackSyncStore(settings) { 1_000L }
        val document = PlaybackSyncDocument(state = PlaybackStateRecord(mediaKey = "tmdb:1", deviceId = "remote"))
        store.enqueueServerApply(document, listOf("blocked", "healthy"))
        val task = store.pendingServerApplies(1_000L).single()
        store.deferServerApplyTarget(task.id, "blocked", 31_000L)
        assertEquals(listOf("healthy"), store.pendingServerApplies(1_000L).single().readyServerIds(1_000L))
        store.markServerApplySucceeded(task.id, "healthy")
        assertTrue(store.pendingServerApplies(1_000L).isEmpty())
        assertEquals(1, store.serverApplyCount())
        assertEquals(31_000L, store.nextServerApplyAtEpochMs())
        val restored = PlaybackSyncStore(settings) { 2_000L }
        assertTrue(restored.pendingServerApplies(30_999L).isEmpty())
        assertEquals(listOf("blocked"), restored.pendingServerApplies(31_000L).single().readyServerIds(31_000L))
    }

    @Test
    fun aNewVaultKeyRestartsTheRelayAndUploadsEverythingButServerMirrors() {
        val settings = MapSettings()
        val store = PlaybackSyncStore(settings) { 1_000L }
        assertFalse(store.bindVaultKey(1), "An install that never recorded a version used the first key")
        store.markManual("tmdb:1", watched = true)
        val uploaded = store.pending().single()
        store.markUploaded(
            "tmdb:1",
            emptyList(),
            entityKey = "old-entity",
            mutationId = uploaded.mutationId,
            cursor = 7L,
        )
        store.updateCursor(7L)
        store.seedServerProgressIfAbsent(
            serverId = "server-a",
            itemId = "movie-1",
            positionMs = 25_000L,
            played = false,
        )
        assertTrue(store.pending().isEmpty())

        assertTrue(store.bindVaultKey(2))

        assertEquals(0L, store.cursor())
        val again = store.pending().single()
        assertEquals("tmdb:1", again.document.state.mediaKey)
        assertTrue(again.remoteCursors.isEmpty(), "Entity keys change with the vault key")
        assertFalse(store.bindVaultKey(2))
        assertEquals(1, PlaybackSyncStore(settings).pending().size, "The reset is persisted")
    }

    @Test
    fun startupServerProgressSeedsOnlyMissingItemsWithoutCreatingUpload() {
        val store = PlaybackSyncStore(MapSettings()) { 1_000L }

        assertTrue(
            store.seedServerProgressIfAbsent(
                serverId = "server-a",
                itemId = "movie-1",
                positionMs = 25_000L,
                played = false,
            ),
        )

        val seeded = requireNotNull(store.stateForServerItem("server-a", "movie-1"))
        assertEquals(25_000L, seeded.positionMs)
        assertFalse(seeded.played)
        assertTrue(store.pending().isEmpty())
    }

    @Test
    fun startupServerProgressNeverOverwritesExistingLocalState() {
        val store = PlaybackSyncStore(MapSettings()) { 1_000L }
        store.updatePlayback(
            mediaKey = "emby:movie-1",
            aliases = emptyList(),
            positionMs = 70_000L,
            durationMs = 100_000L,
            played = false,
            sessionId = "local",
            serverId = "server-a",
            serverItemId = "movie-1",
            mutationKind = PlaybackMutationKind.AutoProgress,
            trigger = PlaybackSyncTrigger.Periodic,
        )

        assertFalse(
            store.seedServerProgressIfAbsent(
                serverId = "server-a",
                itemId = "movie-1",
                positionMs = 10_000L,
                played = true,
            ),
        )
        val retained = requireNotNull(store.stateForServerItem("server-a", "movie-1"))
        assertEquals(70_000L, retained.positionMs)
        assertFalse(retained.played)
    }

    @Test
    fun serverProgressReplacesACleanLocalRecordButNeverAnUnsentOne() {
        val store = PlaybackSyncStore(MapSettings()) { 1_000L }
        store.seedServerProgressIfAbsent("server-a", "movie-1", positionMs = 25_000L, played = false)

        // Watched further on another device: the clean record follows the server.
        assertTrue(store.absorbServerProgress("server-a", "movie-1", positionMs = 80_000L, played = false))
        assertEquals(80_000L, store.stateForServerItem("server-a", "movie-1")?.positionMs)
        assertTrue(store.pending().isEmpty())

        // Same answer again: nothing to do.
        assertFalse(store.absorbServerProgress("server-a", "movie-1", positionMs = 80_000L, played = false))

        // A local playback the server has not received yet keeps its position.
        store.updatePlayback(
            mediaKey = "emby:movie-1",
            aliases = emptyList(),
            positionMs = 95_000L,
            durationMs = 100_000L,
            played = false,
            sessionId = "local",
            serverId = "server-a",
            serverItemId = "movie-1",
            mutationKind = PlaybackMutationKind.AutoProgress,
            trigger = PlaybackSyncTrigger.Periodic,
        )
        assertFalse(store.absorbServerProgress("server-a", "movie-1", positionMs = 10_000L, played = true))
        assertEquals(95_000L, store.stateForServerItem("server-a", "movie-1")?.positionMs)
    }

    @Test
    fun serverLocalEmbyIdsNeverMergeAcrossServers() {
        val store = PlaybackSyncStore(MapSettings()) { 1_000L }

        fun update(
            serverId: String,
            positionMs: Long,
        ) = store.updatePlayback(
            mediaKey = "emby:42",
            aliases = emptyList(),
            positionMs = positionMs,
            durationMs = 100_000L,
            played = false,
            sessionId = serverId,
            serverId = serverId,
            serverItemId = "42",
            mutationKind = PlaybackMutationKind.AutoProgress,
            trigger = PlaybackSyncTrigger.Periodic,
        )

        update("server-a", 10_000L)
        update("server-b", 80_000L)

        assertEquals(
            10_000L,
            store
                .find("emby:42", serverId = "server-a")
                ?.document
                ?.state
                ?.positionMs,
        )
        assertEquals(
            80_000L,
            store
                .find("emby:42", serverId = "server-b")
                ?.document
                ?.state
                ?.positionMs,
        )
        assertEquals(null, store.find("emby:42"))
        assertEquals(2, store.pending().size)
    }

    @Test
    fun invalidLocalDocumentsResetCloudCursorForFullRecovery() {
        val settings =
            MapSettings().apply {
                putString("playback.cross_platform.documents.v1", "{broken-json")
                putLong("playback.cross_platform.cursor.v1", 91L)
            }

        val store = PlaybackSyncStore(settings) { 1_000L }

        assertTrue(store.pending().isEmpty())
        assertEquals(0L, store.cursor())
    }

    @Test
    fun serverApplyQueueSurvivesRestartAndAdvancesOneServerAtATime() {
        val settings = MapSettings()
        val document =
            PlaybackSyncDocument(
                state =
                    PlaybackStateRecord(
                        mediaKey = "tmdb:1",
                        deviceId = "remote-device",
                    ),
            )
        val first = PlaybackSyncStore(settings) { 1_000L }
        first.enqueueServerApply(document, listOf("server-a", "server-b"))

        val restored = PlaybackSyncStore(settings) { 2_000L }
        val task = restored.pendingServerApplies(nowEpochMs = 2_000L).single()
        assertEquals(listOf("server-a", "server-b"), task.remainingServerIds)

        restored.markServerApplySucceeded(task.id, "server-a")
        assertEquals(listOf("server-b"), restored.pendingServerApplies(2_000L).single().remainingServerIds)
        restored.markServerApplySucceeded(task.id, "server-b")
        assertEquals(0, restored.serverApplyCount())
    }

    @Test
    fun sameAccountKeepsOfflineMutationsButDifferentAccountResetsPartition() {
        val settings = MapSettings()
        var now = 1_000L
        val store = PlaybackSyncStore(settings) { now++ }
        store.updatePlayback(
            mediaKey = "tmdb:1",
            aliases = listOf("imdb:tt1"),
            positionMs = 40_000L,
            durationMs = 100_000L,
            played = false,
            sessionId = "session",
            serverId = "server",
            serverItemId = "item",
            mutationKind = PlaybackMutationKind.AutoProgress,
            trigger = PlaybackSyncTrigger.Periodic,
        )
        store.updateCursor(42L)

        assertFalse(store.bindAccount("user-a"))
        assertEquals(1, store.pending().size)
        assertEquals(42L, store.cursor())
        assertFalse(store.bindAccount("user-a"))
        assertEquals(1, store.pending().size)

        assertTrue(store.bindAccount("user-b"))
        assertTrue(store.pending().isEmpty())
        assertEquals(0L, store.cursor())
        assertEquals(null, store.find("tmdb:1", listOf("imdb:tt1")))
    }

    @Test
    fun matchedAliasKeepsExistingCanonicalMediaKey() {
        val settings = MapSettings()
        var now = 1_000L
        val store = PlaybackSyncStore(settings) { now++ }
        store.updatePlayback(
            mediaKey = "tmdb:1",
            aliases = listOf("imdb:tt1"),
            positionMs = 10_000L,
            durationMs = 100_000L,
            played = false,
            sessionId = "phone",
            serverId = "server-a",
            serverItemId = "item-a",
            mutationKind = PlaybackMutationKind.AutoProgress,
            trigger = PlaybackSyncTrigger.Periodic,
        )

        store.updatePlayback(
            mediaKey = "imdb:tt1",
            aliases = listOf("tmdb:1"),
            positionMs = 20_000L,
            durationMs = 100_000L,
            played = false,
            sessionId = "tv",
            serverId = "server-b",
            serverItemId = "item-b",
            mutationKind = PlaybackMutationKind.AutoProgress,
            trigger = PlaybackSyncTrigger.Periodic,
        )

        val state = requireNotNull(store.find("imdb:tt1", listOf("tmdb:1"))).document.state
        assertEquals("tmdb:1", state.mediaKey)
        assertTrue("imdb:tt1" in state.aliases)
        assertEquals(20_000L, state.positionMs)
    }

    @Test
    fun equivalentAliasRemoteDoesNotCauseUploadPingPong() {
        val settings = MapSettings()
        val store = PlaybackSyncStore(settings) { 1_000L }
        val local =
            store.updatePlayback(
                mediaKey = "tmdb:1",
                aliases = listOf("imdb:tt1"),
                positionMs = 20_000L,
                durationMs = 100_000L,
                played = false,
                sessionId = "session",
                serverId = "server-a",
                serverItemId = "item-a",
                mutationKind = PlaybackMutationKind.AutoProgress,
                trigger = PlaybackSyncTrigger.Periodic,
            )
        store.markUploaded(
            mediaKey = "tmdb:1",
            aliases = listOf("imdb:tt1"),
            entityKey = "local-entity",
            mutationId = local.mutationId,
            cursor = 1L,
        )
        val remote =
            local.document.copy(
                state =
                    local.document.state.copy(
                        mediaKey = "imdb:tt1",
                        aliases = listOf("tmdb:1"),
                    ),
            )

        val applied = store.applyRemote(remote, entityKey = "remote-entity", cursor = 2L)

        assertFalse(applied.changedLocal)
        assertFalse(applied.needsUpload)
        assertTrue(store.pending().isEmpty())
        assertEquals("tmdb:1", applied.document.state.mediaKey)
    }

    @Test
    fun uploadAcknowledgementDoesNotAdvancePullCheckpoint() {
        val store = PlaybackSyncStore(MapSettings()) { 1_000L }
        store.updateCursor(7L)
        val pending =
            store.updatePlayback(
                mediaKey = "tmdb:1",
                aliases = emptyList(),
                positionMs = 20_000L,
                durationMs = 100_000L,
                played = false,
                sessionId = "phone",
                serverId = "server-a",
                serverItemId = "item-a",
                mutationKind = PlaybackMutationKind.AutoProgress,
                trigger = PlaybackSyncTrigger.Periodic,
            )

        store.markUploaded(
            mediaKey = "tmdb:1",
            aliases = emptyList(),
            entityKey = "local-entity",
            mutationId = pending.mutationId,
            cursor = 9L,
        )

        assertEquals(7L, store.cursor())
        assertEquals(9L, store.find("tmdb:1")?.remoteCursors?.get("local-entity"))
        assertTrue(store.pending().isEmpty())
    }

    @Test
    fun manualUnwatchedThenStartedCreatesFreshGeneration() {
        val settings = MapSettings()
        var now = 10_000L
        val store = PlaybackSyncStore(settings) { now++ }
        store.updatePlayback(
            mediaKey = "tmdb:1",
            aliases = emptyList(),
            positionMs = 70_000L,
            durationMs = 100_000L,
            played = false,
            sessionId = "old",
            serverId = "server-a",
            serverItemId = "item-a",
            mutationKind = PlaybackMutationKind.AutoProgress,
            trigger = PlaybackSyncTrigger.Periodic,
        )
        val reset = store.markManual("tmdb:1", watched = false)
        val resetEpoch = reset.document.state.progressEpoch

        val started =
            store.updatePlayback(
                mediaKey = "tmdb:1",
                aliases = emptyList(),
                positionMs = 0L,
                durationMs = 100_000L,
                played = false,
                sessionId = "new",
                serverId = "server-a",
                serverItemId = "item-a",
                mutationKind = PlaybackMutationKind.AutoProgress,
                trigger = PlaybackSyncTrigger.Started,
            )

        assertEquals(resetEpoch + 1L, started.document.state.progressEpoch)
        assertEquals(PlaybackMutationKind.AutoProgress, started.document.state.mutationKind)
    }

    @Test
    fun explicitRestartKeepsItsGenerationWhenPlayerStarts() {
        val settings = MapSettings()
        var now = 20_000L
        val store = PlaybackSyncStore(settings) { now++ }
        store.updatePlayback(
            mediaKey = "tmdb:1",
            aliases = emptyList(),
            positionMs = 70_000L,
            durationMs = 100_000L,
            played = false,
            sessionId = "old",
            serverId = "server-a",
            serverItemId = "item-a",
            mutationKind = PlaybackMutationKind.AutoProgress,
            trigger = PlaybackSyncTrigger.Periodic,
        )
        val restart = store.markRestarted("tmdb:1")
        val restartEpoch = restart.document.state.progressEpoch

        val started =
            store.updatePlayback(
                mediaKey = "tmdb:1",
                aliases = emptyList(),
                positionMs = 0L,
                durationMs = 100_000L,
                played = false,
                sessionId = "new",
                serverId = "server-a",
                serverItemId = "item-a",
                mutationKind = PlaybackMutationKind.AutoProgress,
                trigger = PlaybackSyncTrigger.Started,
            )

        assertEquals(restartEpoch, started.document.state.progressEpoch)
    }

    @Test
    fun projectResumeItemReflectsLocalProgressAndRemovesCompletedOrRestarted() {
        val settings = MapSettings()
        var now = 30_000L
        val store = PlaybackSyncStore(settings) { now++ }
        val card =
            com.yfuse.core.model.MediaItem(
                id = "item-a",
                title = "Demo Movie",
                subtitle = null,
                type = "Movie",
                posterItemId = "item-a",
                posterTag = null,
                backdropItemId = null,
                backdropTag = null,
                playedPercentage = 10.0,
                resumePositionTicks = 100_000_000L,
                providerIds = mapOf("Tmdb" to "42"),
            )

        // Untracked item stays unchanged.
        assertEquals(card, store.projectResumeItem("server-a", card))

        // Local progress updates percentage and resume ticks immediately.
        store.updatePlayback(
            mediaKey = "tmdb:42",
            aliases = emptyList(),
            positionMs = 50_000L,
            durationMs = 100_000L,
            played = false,
            sessionId = "s1",
            serverId = "server-a",
            serverItemId = "item-a",
            mutationKind = PlaybackMutationKind.AutoProgress,
            trigger = PlaybackSyncTrigger.Pause,
        )
        val updated = store.projectResumeItem("server-a", card)
        assertEquals(500_000_000L, updated?.resumePositionTicks)
        assertEquals(50.0, updated?.playedPercentage)

        // Restarting to 0 removes it from continue watching.
        store.markRestarted("tmdb:42", serverId = "server-a", serverItemId = "item-a")
        assertEquals(null, store.projectResumeItem("server-a", card))
    }

    @Test
    fun bindKnownSourceDefersDiskWriteAndSkipsChangeBroadcast() {
        val settings = MapSettings()
        var now = 40_000L
        val store =
            PlaybackSyncStore(settings) {
                now += 100L
                now
            }
        store.updatePlayback(
            mediaKey = "tmdb:99",
            aliases = emptyList(),
            positionMs = 20_000L,
            durationMs = 100_000L,
            played = false,
            sessionId = "s1",
            serverId = "server-a",
            serverItemId = "item-a",
            mutationKind = PlaybackMutationKind.AutoProgress,
            trigger = PlaybackSyncTrigger.Pause,
        )
        val changesBefore = store.changes.value

        store.bindKnownSource(
            mediaKey = "tmdb:99",
            aliases = listOf("imdb:tt99"),
            serverId = "server-b",
            serverItemId = "item-b",
        )

        assertEquals(changesBefore, store.changes.value)
        assertEquals(20_000L, store.stateForServerItem("server-b", "item-b")?.positionMs)

        // Reloading after flush persists the binding.
        store.flush()
        val reloaded = PlaybackSyncStore(settings) { now }
        assertEquals(20_000L, reloaded.stateForServerItem("server-b", "item-b")?.positionMs)
    }
}
