package com.yfuse.core.sync

import com.russhwolf.settings.MapSettings
import com.yfuse.core.data.CalendarReminderMode
import com.yfuse.core.data.FollowedSeries
import com.yfuse.core.data.PlaybackBookmarkKey
import com.yfuse.core.data.PlaybackBookmarks
import com.yfuse.core.data.SearchHistory
import com.yfuse.core.data.SmartPlaylist
import com.yfuse.core.data.SmartPlaylistStore
import com.yfuse.core.personal.DEFAULT_PERSONAL_PROFILE
import com.yfuse.core.personal.PersonalLibraryRepository
import com.yfuse.core.personal.PersonalScopedSettings
import com.yfuse.core.personal.PersonalSnapshot
import com.yfuse.core.personal.PersonalStamp
import com.yfuse.core.personal.mergePersonalSnapshots
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ReviewRegressionTest {
    @Test
    fun oldCalendarIsIdempotentAndCannotResurrectADeletion() {
        val series = FollowedSeries(101, "片名", reminderMode = CalendarReminderMode.BeforeAndAtBroadcast)
        val old = CloudSyncSnapshotV1(calendarFollows = listOf(series, series))
        val migrated = requireNotNull(old.personalWithLegacyFollows())
        assertEquals(series, mergePersonalSnapshots(migrated, migrated).follows.single().series)
        val deleted =
            migrated.copy(
                follows = listOf(migrated.follows.single().copy(deleted = true, stamp = PersonalStamp(2, "A"))),
            )
        assertTrue(mergePersonalSnapshots(deleted, migrated).follows.single().deleted)
        assertTrue(
            old
                .copy(personal = PersonalSnapshot())
                .personalWithLegacyFollows()!!
                .follows
                .isEmpty(),
        )
    }

    @Test
    fun calendarLimitsAreCheckedBeforeRestore() {
        for (count in listOf(499, 500, 501, 1000)) {
            val old = CloudSyncSnapshotV1(calendarFollows = (1..count).map { FollowedSeries(it, "标题 $it") })
            assertEquals(count, old.personalWithLegacyFollows()?.follows?.size)
        }
        val large = CloudSyncSnapshotV1(calendarFollows = (1..1001).map { FollowedSeries(it, "标题") })
        assertFailsWith<IllegalArgumentException> { large.personalWithLegacyFollows() }
        assertEquals(1, large.oversizedParts().size)
        assertTrue(large.omitOversizedParts().calendarFollows.isEmpty())
    }

    @Test
    fun profileSwitchClearsPrivateDataAndSwitchBackRestoresIt() =
        runTest {
            val settings = MapSettings()
            settings.putString("search.recent", "旧搜索")
            val library = PersonalLibraryRepository(settings)
            val history = SearchHistory(settings, library)
            val lists = SmartPlaylistStore(settings, library)
            val favorite = SmartPlaylist("晚上", sourceFilter = "source:abc", ruleId = "rule")
            val media = PlaybackBookmarkKey("a", "movie", "v")

            fun bookmarks(): PlaybackBookmarks {
                val scope = library.storageNamespace
                return PlaybackBookmarks(PersonalScopedSettings(settings) { scope })
            }
            assertEquals(listOf("旧搜索"), history.load())
            assertTrue(lists.scoped(library.storageNamespace).save(favorite))
            bookmarks().save(media, 5_000L, "我的一句", "A")
            library.bindAccount("account")
            assertEquals(listOf("旧搜索"), history.load())
            library.saveProfile(name = "第二位", child = false, serverIds = emptySet()).getOrThrow()
            val second =
                library
                    .snapshot()
                    .profiles
                    .single { it.name == "第二位" }
                    .id
            library.switchProfile(second).getOrThrow()
            assertTrue(history.load().isEmpty())
            assertTrue(
                lists
                    .scoped(library.storageNamespace)
                    .items.value
                    .isEmpty(),
            )
            assertTrue(bookmarks().items.value.isEmpty())
            history.remember("B")
            bookmarks().save(media, 5_000L, "另一句", "B")
            library.switchProfile(DEFAULT_PERSONAL_PROFILE).getOrThrow()
            assertEquals(
                "A",
                bookmarks()
                    .items.value
                    .single()
                    .note,
            )
            assertEquals(listOf("旧搜索"), history.load())
            assertEquals(
                favorite,
                lists
                    .scoped(library.storageNamespace)
                    .items.value
                    .single(),
            )
        }

    @Test
    fun departureGapsNeverCrossSeriesOrServer() {
        fun episode(
            index: Int,
            server: String = "s",
        ) = com.yfuse.core.offline.OfflineMedia(
            id = "$server-$index",
            itemId = "id$index",
            serverId = server,
            seriesId = "show",
            title = "S2 E$index 标题",
            localPath = "local",
            status = com.yfuse.core.offline.DownloadStatus.Completed,
        )
        val gaps =
            com.yfuse.core.offline
                .downloadGaps(listOf(episode(1), episode(2, "second"), episode(3)))
        assertEquals(setOf("s-3"), gaps.keys)
    }

    @Test
    fun readinessOnlyAppliesToThisPausedSequenceAndFullRoster() {
        val host = WatchParticipant("host", "A", 1, true, true, ready = true, confirmedSequence = 4)
        val guest = host.copy(clientId = "guest", isHost = false, isSelf = false)
        val room = WatchTogetherState(connected = true, participants = listOf(host, guest), participantCount = 2)
        val timeline = WatchTimeline("movie", 100, 1000, 1f, true, 4)
        assertTrue(room.allConfirmed(timeline))
        assertFalse(room.allConfirmed(timeline.copy(seq = 5)))
        assertFalse(room.copy(participantCount = 3).allConfirmed(timeline))
        assertFalse(room.copy(participants = listOf(host, guest.copy(buffering = true))).allConfirmed(timeline))
        assertFalse(room.copy(reconnecting = true).allConfirmed(timeline))
    }
}
