package com.yfuse.feature.personal

import com.yfuse.core.personal.PersonalCollection
import com.yfuse.core.personal.PersonalEntry
import com.yfuse.core.personal.PersonalMediaRef
import com.yfuse.core.personal.PersonalStamp
import kotlin.test.Test
import kotlin.test.assertEquals

class PersonalContentTest {
    @Test
    fun recentShelfRespectsVisibilityPendingRemovalAndOrdering() {
        fun record(id: Int) =
            PersonalEntry(
                profileId = "family",
                collection = PersonalCollection.History,
                media = PersonalMediaRef("tmdb:$id", "Movie $id", "Movie"),
                stamp = PersonalStamp(),
            )
        val entries =
            listOf(
                record(1).copy(profileId = "other"),
                record(2).copy(deleted = true),
                record(3),
                record(4),
                record(4),
                record(5),
                record(6),
                record(7),
            )
        assertEquals(
            listOf(record(4), record(5), record(6)),
            personalRecentEntries(entries, "family", record(3).identity),
        )
    }
}
