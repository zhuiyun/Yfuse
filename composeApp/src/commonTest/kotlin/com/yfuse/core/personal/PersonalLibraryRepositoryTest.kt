package com.yfuse.core.personal

import com.russhwolf.settings.MapSettings
import com.yfuse.core.data.CalendarFollowStore
import com.yfuse.core.data.FollowedSeries
import com.yfuse.core.data.ServerRegistry
import com.yfuse.core.model.SavedServer
import com.yfuse.core.security.TestSecureStore
import com.yfuse.core.sync.playback.PlaybackMutationKind
import com.yfuse.core.sync.playback.PlaybackSyncStore
import com.yfuse.core.sync.playback.PlaybackSyncTrigger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PersonalLibraryRepositoryTest {
    @Test
    fun delayedSearchCannotWriteAnotherProfilesHistory() =
        runTest {
            val settings = MapSettings()
            val personal = PersonalLibraryRepository(settings)
            personal.bindAccount("alice")
            val history =
                com.yfuse.core.data
                    .SearchHistory(settings, personal)
            val initial = personal.storageNamespace
            history.remember("parent")
            personal.saveProfile(name = "另一位", child = false, serverIds = emptySet()).getOrThrow()
            personal
                .switchProfile(
                    personal.state.value.profiles
                        .last()
                        .id,
                ).getOrThrow()
            assertNull(history.rememberIfCurrent("late", initial))
            assertTrue(history.load().isEmpty())
            history.remember("other")
            personal.switchProfile(DEFAULT_PERSONAL_PROFILE).getOrThrow()
            assertEquals(listOf("parent"), history.load())
        }

    @Test
    fun filteredDeletionNeverRemovesHiddenOrNewerHistory() {
        val library = PersonalLibraryRepository(MapSettings())
        val a = PersonalMediaRef("tmdb:42/s1e1", "第一集", "Episode")
        val b = PersonalMediaRef("tmdb:42/s1e2", "第二集", "Episode")
        library.recordHistory(a, 3000L, 60000L, false)
        library.recordHistory(b, 3000L, 60000L, false)
        val targets =
            library.state.value.history
                .filter { it.media == a }
                .associateBy { it.identity }
        assertEquals(1, targets.size)
        assertFalse(library.removeHistorySnapshot("another-profile", targets))
        assertTrue(library.removeHistorySnapshot(library.scopeToken, targets))
        assertEquals(
            b,
            library.state.value.history
                .single()
                .media,
        )
        library.recordHistory(a, 5000L, 60000L, false)
        assertFalse(library.removeHistorySnapshot(library.scopeToken, targets))
        assertEquals(2, library.state.value.history.size)
    }

    private val media = PersonalMediaRef("tmdb:603", "黑客帝国", "Movie", tmdbId = 603)

    @Test
    fun favoritesReconcileProviderKeysAndOlderDuplicatesRespectTheLatestDeletion() {
        val repository = PersonalLibraryRepository(MapSettings())
        val imdb = media.copy(mediaKey = "IMDb:tt0133093", serverId = "one", serverItemId = "1")
        val tmdb = media.copy(serverId = "two", serverItemId = "2")
        assertTrue(repository.setFavorite(imdb, true))
        assertTrue(repository.setFavorite(tmdb, true))
        assertEquals(1, repository.state.value.favorites.size)
        val oldRows =
            repository.snapshot().copy(
                entries =
                    listOf(
                        PersonalEntry(
                            DEFAULT_PERSONAL_PROFILE,
                            PersonalCollection.Favorite,
                            imdb,
                            PersonalStamp(1, "old"),
                        ),
                        PersonalEntry(
                            DEFAULT_PERSONAL_PROFILE,
                            PersonalCollection.Favorite,
                            tmdb,
                            PersonalStamp(2, "old"),
                        ),
                    ),
            )
        val restored = PersonalLibraryRepository(MapSettings())
        restored.mergeRemote(oldRows)
        assertEquals(1, restored.state.value.favorites.size)
        assertTrue(restored.setFavorite(imdb, false))
        restored.mergeRemote(oldRows)
        assertTrue(
            restored.state.value.favorites
                .isEmpty(),
        )
    }

    @Test
    fun favoriteIdentityKeepsRemakesEpisodesAndServerOnlyItemsSeparate() {
        val repository = PersonalLibraryRepository(MapSettings())
        listOf(
            media,
            media.copy(mediaKey = "tmdb:604", tmdbId = 604, year = 2026),
            media.copy(mediaKey = "tmdb:7/s1e1", mediaType = "Episode", tmdbId = 7),
            media.copy(mediaKey = "tmdb:7/s1e2", mediaType = "Episode", tmdbId = 7),
            media.copy(mediaKey = "emby:42", tmdbId = null, serverId = "one"),
            media.copy(mediaKey = "emby:42", tmdbId = null, serverId = "two"),
        ).forEach { assertTrue(repository.setFavorite(it, true)) }
        assertEquals(6, repository.state.value.favorites.size)
    }

    @Test
    fun concurrentAdditionsMergeAndOfflineCopiesCannotResurrectDeletedItems() {
        val phone = PersonalLibraryRepository(MapSettings())
        val tablet = PersonalLibraryRepository(MapSettings())
        phone.setFavorite(media, true)
        tablet.setWatchLater(media.copy(mediaKey = "tmdb:604", title = "续集"), true)
        val left = mergePersonalSnapshots(phone.snapshot(), tablet.snapshot())
        val right = mergePersonalSnapshots(tablet.snapshot(), phone.snapshot())
        assertEquals(left, right)
        tablet.mergeRemote(left)
        tablet.setFavorite(media, false)
        phone.mergeRemote(tablet.snapshot())
        assertTrue(
            phone.state.value.favorites
                .isEmpty(),
        )
        phone.mergeRemote(left)
        assertTrue(
            phone.state.value.favorites
                .isEmpty(),
        )
        assertEquals(1, phone.state.value.watchLater.size)
        assertFalse(phone.importFavorite(media))
    }

    @Test
    fun accountsAndProfilesRetainSeparateListsAndCalendarAcrossRestart() =
        runTest {
            val settings = MapSettings()
            val personal = PersonalLibraryRepository(settings)
            val calendar = CalendarFollowStore(settings, personal)
            personal.bindAccount("alice")
            personal.setFavorite(media, true)
            calendar.follow(FollowedSeries(1, "主资料追剧"))
            personal.saveProfile(name = "另一位", child = false, serverIds = emptySet()).getOrThrow()
            val other =
                personal.state.value.profiles
                    .last()
                    .id
            personal.switchProfile(other).getOrThrow()
            assertTrue(
                personal.state.value.favorites
                    .isEmpty(),
            )
            assertTrue(calendar.followed.value.isEmpty())
            calendar.follow(FollowedSeries(2, "另一个追剧"))
            assertEquals(null, personal.profileRemovalCount(other))
            personal.bindAccount("bob")
            assertTrue(
                personal.state.value.favorites
                    .isEmpty(),
            )
            assertTrue(calendar.followed.value.isEmpty())
            personal.bindAccount("alice")
            assertEquals(listOf(2), calendar.followed.value.map { it.tmdbId })
            personal.switchProfile(DEFAULT_PERSONAL_PROFILE).getOrThrow()
            assertEquals(1, personal.profileRemovalCount(other))
            assertEquals(
                media,
                personal.state.value.favorites
                    .single()
                    .media,
            )
            assertEquals(listOf(1), calendar.followed.value.map { it.tmdbId })
            assertEquals(personal.snapshot(), PersonalLibraryRepository(settings).snapshot())
        }

    @Test
    fun childAccessIsClosedUntilLinkedAndPinCannotBeBypassedBySignOutOrBadAttempts() =
        runTest {
            var now = 1_000L
            val settings = MapSettings()
            val personal = PersonalLibraryRepository(settings, nowEpochMs = { now }, monotonicMs = { now })
            personal.bindAccount("owner")
            val registry = ServerRegistry(settings, TestSecureStore(), personal = personal)
            val adult = SavedServer("adult", "https://media.example", "影院", "adult", "家长", "token")
            val kid = adult.copy(id = "kid", userId = "kid", userName = "儿童")
            registry.addOrUpdate(adult)
            registry.addOrUpdate(kid)
            assertTrue(personal.saveProfile(name = "孩子", child = true, serverIds = setOf(kid.id)).isFailure)
            personal.setGuardianPin("583921".toCharArray()).getOrThrow()
            personal.saveProfile(name = "孩子", child = true, serverIds = setOf(kid.id)).getOrThrow()
            val child =
                personal.state.value.profiles
                    .last()
                    .id
            personal.switchProfile(child).getOrThrow()
            assertEquals(
                listOf(kid.id),
                registry.data.value.servers
                    .map { it.id },
            )
            assertNull(registry.serverById(adult.id))
            assertEquals(2, registry.allDataForSync().servers.size)
            assertFailsWith<IllegalStateException> { registry.addOrUpdate(adult) }
            assertTrue(registry.exportProtectedBackup("secret-password".toCharArray(), 1_000).isFailure)
            personal.bindAccount(null)
            assertEquals(child, personal.activeProfileId)
            repeat(5) { assertTrue(personal.switchProfile(DEFAULT_PERSONAL_PROFILE, "0000".toCharArray()).isFailure) }
            assertTrue(personal.switchProfile(DEFAULT_PERSONAL_PROFILE, "583921".toCharArray()).isFailure)
            now += 60_001
            personal.switchProfile(DEFAULT_PERSONAL_PROFILE, "583921".toCharArray()).getOrThrow()
            assertEquals(2, registry.data.value.servers.size)
            assertFalse(
                settings.keys.any {
                    runCatching { settings.getStringOrNull(it) }.getOrNull()?.contains("\"583921\"") == true
                },
            )
        }

    @Test
    fun delayedOldProfileResultCannotAddHistoryFollowsOrNotifyNewProfile() =
        runTest {
            val settings = MapSettings()
            val personal = PersonalLibraryRepository(settings)
            val calendar = CalendarFollowStore(settings, personal)
            val oldToken = personal.scopeToken
            val oldReminderSettings = calendar.reminderSettings()
            val response = CompletableDeferred<Unit>()
            var notifications = 0
            val pending =
                async {
                    response.await()
                    personal.recordHistory(media, 10_000, 100_000, false, oldToken)
                    calendar.runInScope(oldToken) {
                        calendar.follow(FollowedSeries(3, "旧资料返回"))
                        notifications++
                    }
                }
            personal.saveProfile(name = "新资料", child = false, serverIds = emptySet()).getOrThrow()
            personal
                .switchProfile(
                    personal.state.value.profiles
                        .last()
                        .id,
                ).getOrThrow()
            response.complete(Unit)
            assertFalse(pending.await())
            assertEquals(0, notifications)
            assertTrue(
                personal.state.value.history
                    .isEmpty(),
            )
            assertTrue(calendar.followed.value.isEmpty())
            oldReminderSettings.putBoolean("calendar.reminder.sent.test", true)
            assertFalse(calendar.reminderSettings().getBoolean("calendar.reminder.sent.test", false))
        }

    @Test
    fun playbackKeysAndAcknowledgementsRemainAttachedToTheirOriginalProfile() =
        runTest {
            val personal = PersonalLibraryRepository(MapSettings())
            val store = PlaybackSyncStore(MapSettings(), nowEpochMs = { 1_000 }, personal = personal)
            store.updatePlayback(
                media.mediaKey,
                emptyList(),
                12_000,
                100_000,
                false,
                "session",
                "server",
                "item",
                PlaybackMutationKind.AutoProgress,
                PlaybackSyncTrigger.Pause,
            )
            val old = store.find(media.mediaKey)!!
            personal.saveProfile(name = "平板用户", child = false, serverIds = emptySet()).getOrThrow()
            personal
                .switchProfile(
                    personal.state.value.profiles
                        .last()
                        .id,
                ).getOrThrow()
            assertNull(store.find(media.mediaKey))
            store.updatePlayback(
                media.mediaKey,
                emptyList(),
                2_000,
                100_000,
                false,
                "new-session",
                "server",
                "item",
                PlaybackMutationKind.AutoProgress,
                PlaybackSyncTrigger.Pause,
            )
            val fresh = store.find(media.mediaKey)!!
            assertNotEquals(old.document.state.profileId, fresh.document.state.profileId)
            store.markUploaded(
                media.mediaKey,
                emptyList(),
                "server",
                "opaque",
                old.mutationId,
                9,
                old.document.state.profileId,
            )
            assertTrue(store.find(media.mediaKey)!!.dirty)
            personal.switchProfile(DEFAULT_PERSONAL_PROFILE).getOrThrow()
            assertFalse(store.find(media.mediaKey)!!.dirty)
            assertEquals(
                12_000L,
                store
                    .find(media.mediaKey)!!
                    .document.state.positionMs,
            )
        }

    @Test
    fun changesDuringUploadRemainPendingAndTraktImportPreservesLocalHistory() {
        val personal = PersonalLibraryRepository(MapSettings())
        personal.setWatchLater(media, true)
        val sending = personal.snapshot()
        personal.setFavorite(media, true)
        personal.finishSync(sending, 1_000)
        assertTrue(personal.state.value.pendingSync)
        personal.recordHistory(media, 30_000, 100_000, false)
        assertFalse(personal.importWatched(media, 20))
        assertFalse(
            personal.state.value.history
                .single()
                .completed,
        )
        personal.removeHistory(media)
        assertFalse(personal.importWatched(media, 30))
    }

    @Test
    fun playbackMovingAnEntryAlongIsPendingWithoutCountingAsNewsForOtherDevices() {
        val personal = PersonalLibraryRepository(MapSettings())
        val episode = PersonalMediaRef("tmdb:1399/s1e1", "凛冬将至", "Episode")

        personal.recordHistory(episode, 15_000, 3_600_000, false)
        val watched = personal.contentRevision.value
        assertTrue(watched > 0)
        personal.recordHistory(episode, 30_000, 3_600_000, false)
        personal.recordHistory(episode, 45_000, 3_600_000, false)
        assertEquals(watched, personal.contentRevision.value)
        assertTrue(personal.state.value.pendingSync)

        personal.recordHistory(episode, 3_600_000, 3_600_000, true)
        val finished = personal.contentRevision.value
        assertTrue(finished > watched)
        personal.removeHistory(episode)
        val removed = personal.contentRevision.value
        assertTrue(removed > finished)
        personal.recordHistory(episode, 15_000, 3_600_000, false)
        assertTrue(personal.contentRevision.value > removed)
    }

    @Test
    fun serverLocalIdsRemainDistinctAndMalformedVersionsCannotPoisonMerge() {
        val personal = PersonalLibraryRepository(MapSettings())
        val local = media.copy(mediaKey = "emby:1", tmdbId = null, serverId = "server-a")
        personal.setFavorite(local, true)
        personal.setFavorite(local.copy(title = "不同作品", serverId = "server-b"), true)
        assertEquals(2, personal.state.value.favorites.size)
        val before = personal.snapshot()
        val malicious =
            before.copy(
                entries = before.entries.map { it.copy(stamp = PersonalStamp(Long.MAX_VALUE, "remote")) },
            )
        // Rows no build could have written are dropped instead of stopping every later sync.
        personal.mergeRemote(malicious)
        assertEquals(before.entries.toSet(), personal.snapshot().entries.toSet())
        personal.setFavorite(media, true)
        assertEquals(3, personal.state.value.favorites.size)
    }

    @Test
    fun anotherProfileDoesNotInheritSharedMediaServerProgress() =
        runTest {
            val personal = PersonalLibraryRepository(MapSettings())
            val store = PlaybackSyncStore(MapSettings(), personal = personal)
            assertTrue(store.seedServerProgressIfAbsent("server", "item", 50_000, true))
            personal.saveProfile(name = "另一个资料", child = false, serverIds = emptySet()).getOrThrow()
            personal
                .switchProfile(
                    personal.state.value.profiles
                        .last()
                        .id,
                ).getOrThrow()
            assertFalse(store.seedServerProgressIfAbsent("server", "item", 50_000, true))
            assertFalse(store.absorbServerProgress("server", "item", 80_000, true))
            assertNull(store.stateForServerItem("server", "item"))
            personal.switchProfile(DEFAULT_PERSONAL_PROFILE).getOrThrow()
            assertEquals(50_000L, store.stateForServerItem("server", "item")?.positionMs)
        }

    @Test
    fun serverFanOutWaitsForItsOwningProfileWithoutBlockingAnotherProfile() =
        runTest {
            val personal = PersonalLibraryRepository(MapSettings())
            val store = PlaybackSyncStore(MapSettings(), personal = personal)
            store.seedServerProgressIfAbsent("server", "item", 5_000, false)
            val original = store.find("emby:item", serverId = "server")!!.document
            store.enqueueServerApply(original, listOf("server"))
            assertEquals(1, store.pendingServerApplies(0).size)
            personal.saveProfile(name = "另一人", child = false, serverIds = emptySet()).getOrThrow()
            personal
                .switchProfile(
                    personal.state.value.profiles
                        .last()
                        .id,
                ).getOrThrow()
            assertTrue(store.pendingServerApplies(0).isEmpty())
            assertNull(store.nextServerApplyAtEpochMs())
            val other = original.copy(state = original.state.copy(profileId = personal.activeProfileId))
            store.enqueueServerApply(other, listOf("server"))
            val task = store.pendingServerApplies(0).single()
            assertEquals(personal.activeProfileId, task.document.state.profileId)
            store.markServerApplySucceeded(task.id, "server")
            personal.switchProfile(DEFAULT_PERSONAL_PROFILE).getOrThrow()
            assertEquals(original, store.pendingServerApplies(0).single().document)
            assertEquals(1, store.serverApplyCount())
        }

    @Test
    fun fullLibraryRejectsNewWritesWithoutCrashingOrDiscardingItsSnapshot() {
        val settings = MapSettings()
        val personal = PersonalLibraryRepository(settings)
        val full =
            PersonalSnapshot(
                entries =
                    (1..1_000).map { index ->
                        PersonalEntry(
                            DEFAULT_PERSONAL_PROFILE,
                            PersonalCollection.Favorite,
                            media.copy(mediaKey = "tmdb:${index + 10_000}", tmdbId = index + 10_000),
                            PersonalStamp(index.toLong(), "seed"),
                        )
                    },
                follows =
                    (1..1_000).map { index ->
                        PersonalFollow(
                            DEFAULT_PERSONAL_PROFILE,
                            FollowedSeries(index, "剧 $index"),
                            PersonalStamp(index.toLong(), "seed"),
                        )
                    },
            )
        personal.mergeRemote(full)
        val original = personal.snapshot()
        assertFalse(personal.setFavorite(media, true))
        assertFalse(personal.setWatchLater(media, true))
        personal.recordHistory(media, 1_000, 10_000, false)
        val calendar = CalendarFollowStore(settings, personal)
        calendar.follow(FollowedSeries(2_000, "超出容量的追剧"))
        assertEquals(original, personal.snapshot())
        assertEquals(1_000, calendar.followed.value.size)
        assertTrue(
            personal.state.value.error
                ?.contains("个人数据过多") == true,
        )
        val incoming =
            PersonalSnapshot(
                entries =
                    listOf(
                        PersonalEntry(
                            DEFAULT_PERSONAL_PROFILE,
                            PersonalCollection.WatchLater,
                            media,
                            PersonalStamp(2_000, "remote"),
                        ),
                    ),
            )
        // A merge must not fail, so the union is bounded: the oldest curated row gives way.
        personal.mergeRemote(incoming)
        val merged = personal.snapshot()
        assertEquals(MAX_PERSONAL_ENTRIES, merged.entries.size)
        assertTrue(merged.entries.any { it.collection == PersonalCollection.WatchLater && it.media == media })
        assertFalse(merged.entries.any { it.stamp == PersonalStamp(1, "seed") })
        assertEquals(merged, PersonalLibraryRepository(settings).snapshot())
    }

    @Test
    fun clearedHistoryNoLongerBlocksNewHistoryOnceTheLibraryIsFull() {
        val personal = PersonalLibraryRepository(MapSettings())
        personal.mergeRemote(PersonalSnapshot(entries = history(MAX_PERSONAL_ENTRIES, "phone")))
        personal.clearHistory()
        assertTrue(
            personal.state.value.history
                .isEmpty(),
        )
        assertEquals(MAX_PERSONAL_ENTRIES, personal.snapshot().entries.size, "Every cleared row left a tombstone")

        val tonight = media.copy(mediaKey = "tmdb:999999", title = "今晚")
        personal.recordHistory(tonight, 60_000, 2_700_000, false)

        assertEquals(
            listOf(tonight),
            personal.state.value.history
                .map { it.media },
        )
        assertNull(personal.state.value.error)
        assertEquals(MAX_PERSONAL_ENTRIES, personal.snapshot().entries.size)
    }

    @Test
    fun fullHistoryKeepsTheMostRecentEpisodes() {
        val personal = PersonalLibraryRepository(MapSettings())
        personal.mergeRemote(PersonalSnapshot(entries = history(MAX_PERSONAL_ENTRIES, "phone")))

        val tonight = media.copy(mediaKey = "tmdb:999999", title = "今晚")
        personal.recordHistory(tonight, 60_000, 2_700_000, false)

        val history =
            personal.state.value.history
                .map { it.media.mediaKey }
        assertEquals(MAX_PERSONAL_ENTRIES, history.size)
        assertTrue("tmdb:999999" in history)
        assertFalse("tmdb:1" in history, "The oldest episode made room")
    }

    @Test
    fun twoFullLibrariesMergeToTheSameBoundedResultOnBothDevices() {
        val phone = history(MAX_PERSONAL_ENTRIES, "phone")
        val tablet = history(MAX_PERSONAL_ENTRIES, "tablet", offset = MAX_PERSONAL_ENTRIES)
        val left = mergePersonalSnapshots(PersonalSnapshot(entries = phone), PersonalSnapshot(entries = tablet))
        val right = mergePersonalSnapshots(PersonalSnapshot(entries = tablet), PersonalSnapshot(entries = phone))

        assertEquals(left, right)
        assertEquals(MAX_PERSONAL_ENTRIES, left.entries.size)
        assertEquals(PersonalStamp(MAX_PERSONAL_ENTRIES.toLong() + 1, "tablet"), left.entries.minOf { it.stamp })
    }

    @Test
    fun aStoredLibraryThatNoLongerReadsIsSetAsideNotOverwritten() {
        val settings = MapSettings()
        settings.putString("personal.library.v1.anonymous", "{not json")

        val personal = PersonalLibraryRepository(settings)
        personal.setFavorite(media, true)

        assertEquals("{not json", settings.getStringOrNull("personal.library.v1.anonymous.quarantine"))
        assertEquals(1, personal.state.value.favorites.size)
    }

    @Test
    fun aStoredLibraryWithOneBadRowKeepsTheRest() {
        val settings = MapSettings()
        PersonalLibraryRepository(settings).apply {
            setFavorite(media, true)
            setWatchLater(media.copy(mediaKey = "tmdb:604", title = "续集"), true)
        }
        val stored = settings.getStringOrNull("personal.library.v1.anonymous").orEmpty()
        settings.putString("personal.library.v1.anonymous", stored.replace("\"续集\"", "\"\""))

        val reopened = PersonalLibraryRepository(settings)

        assertEquals(
            listOf(media),
            reopened.state.value.favorites
                .map { it.media },
        )
        assertTrue(
            reopened.state.value.watchLater
                .isEmpty(),
        )
        assertNull(settings.getStringOrNull("personal.library.v1.anonymous.quarantine"))
    }

    @Test
    fun guardianPinWaitsGrowAndCannotBeSkippedByChangingTheClockOrRestarting() =
        runTest {
            var wallClock = 1_700_000_000_000L
            var sinceBoot = 5_000_000L
            val personal =
                PersonalLibraryRepository(MapSettings(), nowEpochMs = { wallClock }, monotonicMs = { sinceBoot })
            assertTrue(personal.setGuardianPin("1234".toCharArray()).isFailure, "New PINs need six digits")
            personal.setGuardianPin("583921".toCharArray()).getOrThrow()

            suspend fun wrong() = personal.setGuardianPin("654321".toCharArray(), "000000".toCharArray())
            repeat(5) { assertEquals("PIN 不正确", wrong().exceptionOrNull()?.message) }
            assertEquals("PIN 尝试过多，请 1 分钟后再试", wrong().exceptionOrNull()?.message)
            wallClock += 24 * 60 * 60_000L
            assertEquals("PIN 尝试过多，请 1 分钟后再试", wrong().exceptionOrNull()?.message, "The clock is not the wait")

            sinceBoot += 60_000L
            repeat(5) { assertEquals("PIN 不正确", wrong().exceptionOrNull()?.message) }
            assertEquals("PIN 尝试过多，请 2 分钟后再试", wrong().exceptionOrNull()?.message)

            sinceBoot = 1_000L
            assertEquals("PIN 尝试过多，请 2 分钟后再试", wrong().exceptionOrNull()?.message, "A restart starts it over")

            sinceBoot += 2 * 60_000L
            assertTrue(personal.setGuardianPin("654321".toCharArray(), "583921".toCharArray()).isSuccess)
            assertEquals("PIN 不正确", wrong().exceptionOrNull()?.message, "Success starts the count again")
        }

    @Test
    fun playbackProgressReachesSettingsAtMostOnceAMinuteUntilFlushed() {
        var sinceBoot = 1_000L
        val settings = MapSettings()
        val personal = PersonalLibraryRepository(settings, monotonicMs = { sinceBoot })
        val episode = PersonalMediaRef("tmdb:1399/s1e1", "凛冬将至", "Episode")

        fun stored() =
            PersonalLibraryRepository(settings)
                .state.value.history
                .single()
                .positionMs

        personal.recordHistory(episode, 15_000, 3_600_000, false)
        assertEquals(15_000, stored(), "A new entry is written at once")

        sinceBoot += 15_000
        personal.recordHistory(episode, 30_000, 3_600_000, false)
        assertEquals(
            30_000,
            personal.state.value.history
                .single()
                .positionMs,
        )
        assertEquals(15_000, stored())
        personal.flush()
        assertEquals(30_000, stored())

        sinceBoot += 15_000
        personal.recordHistory(episode, 45_000, 3_600_000, false)
        assertEquals(30_000, stored())
        sinceBoot += 60_000
        personal.recordHistory(episode, 60_000, 3_600_000, false)
        assertEquals(60_000, stored())
    }

    private fun history(
        count: Int,
        deviceId: String,
        offset: Int = 0,
    ): List<PersonalEntry> =
        (1..count).map { index ->
            PersonalEntry(
                DEFAULT_PERSONAL_PROFILE,
                PersonalCollection.History,
                media.copy(
                    mediaKey = "tmdb:${index + offset}",
                    tmdbId = index + offset,
                    title = "第 ${index + offset} 集",
                ),
                PersonalStamp((index + offset).toLong(), deviceId),
                watchedAtEpochMs = (index + offset).toLong(),
            )
        }
}
