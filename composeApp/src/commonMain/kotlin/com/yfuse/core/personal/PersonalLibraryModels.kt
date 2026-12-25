package com.yfuse.core.personal

import com.yfuse.core.data.FollowedSeries
import kotlinx.serialization.Serializable

const val DEFAULT_PERSONAL_PROFILE = "default"
internal const val MAX_PERSONAL_MEDIA_TITLE_CHARS = 240

@Serializable
data class PersonalStamp(
    val counter: Long = 0,
    val deviceId: String = "",
) : Comparable<PersonalStamp> {
    override fun compareTo(other: PersonalStamp): Int =
        compareValuesBy(this, other, PersonalStamp::counter, PersonalStamp::deviceId)
}

@Serializable
data class PersonalMediaRef(
    val mediaKey: String,
    val title: String,
    val mediaType: String,
    val tmdbId: Int? = null,
    val year: Int? = null,
    val posterPath: String? = null,
    val serverId: String? = null,
    val serverItemId: String? = null,
    val widgetSource: com.yfuse.core.widget.WidgetSourceContext? = null,
) {
    val identity: String
        get() {
            val type = mediaType.trim().lowercase()
            val key = mediaKey.trim()
            val provider = key.substringBefore(':').lowercase()
            val value = key.substringAfter(':', "")
            // An episode coordinate must retain its season/episode suffix. TMDB film/show
            // metadata can otherwise reconcile a server-only or IMDb key with the same work.
            val tmdb = if (provider == "tmdb") value.toIntOrNull() else tmdbId
            val canonical =
                when {
                    type in setOf("movie", "series") && tmdb != null && tmdb > 0 && '/' !in key -> "tmdb:$tmdb"
                    provider == "imdb" -> "imdb:${value.trim().lowercase()}"
                    provider in setOf("tmdb", "tvdb") -> "$provider:${value.trim()}"
                    else -> key
                }
            return "$type:$canonical" +
                if (canonical.startsWith("emby:", ignoreCase = true) ||
                    canonical.startsWith("plex:", ignoreCase = true)
                ) {
                    ":server:${serverId.orEmpty()}"
                } else {
                    ""
                }
        }
}

@Serializable
data class PersonalProfile(
    val id: String,
    val name: String,
    val child: Boolean = false,
    val serverIds: Set<String> = emptySet(),
    val stamp: PersonalStamp = PersonalStamp(),
    val deleted: Boolean = false,
)

@Serializable
data class PersonalPin(
    val salt: String,
    val hash: String,
    val stamp: PersonalStamp,
    val iterations: Int = 100_000,
)

@Serializable
enum class PersonalCollection { Favorite, WatchLater, History }

@Serializable
data class PersonalEntry(
    val profileId: String,
    val collection: PersonalCollection,
    val media: PersonalMediaRef,
    val stamp: PersonalStamp,
    val deleted: Boolean = false,
    val watchedAtEpochMs: Long = 0,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val completed: Boolean = false,
) {
    val identity: String get() = "$profileId:${collection.name}:${media.identity}"
}

@Serializable
data class PersonalFollow(
    val profileId: String,
    val series: FollowedSeries,
    val stamp: PersonalStamp,
    val deleted: Boolean = false,
) {
    val identity: String get() = "$profileId:${series.tmdbId}"
}

/** Tombstones are retained so an offline device cannot resurrect a removed entry. */
@Serializable
data class PersonalSnapshot(
    val schemaVersion: Int = 1,
    val profiles: List<PersonalProfile> = listOf(PersonalProfile(DEFAULT_PERSONAL_PROFILE, "个人")),
    val entries: List<PersonalEntry> = emptyList(),
    val follows: List<PersonalFollow> = emptyList(),
    val guardianPin: PersonalPin? = null,
)

data class PersonalAccessPolicy(
    val profileId: String = DEFAULT_PERSONAL_PROFILE,
    val child: Boolean = false,
    val serverIds: Set<String> = emptySet(),
) {
    /** Linked ids include the media-server user; this never grants a server permission. */
    fun allowsServer(serverId: String): Boolean = serverId in serverIds || (!child && serverIds.isEmpty())

    val canManageServers: Boolean get() = !child
}

data class PersonalLibraryState(
    val activeProfile: PersonalProfile = PersonalProfile(DEFAULT_PERSONAL_PROFILE, "个人"),
    val profiles: List<PersonalProfile> = emptyList(),
    val favorites: List<PersonalEntry> = emptyList(),
    val watchLater: List<PersonalEntry> = emptyList(),
    val history: List<PersonalEntry> = emptyList(),
    val hasGuardianPin: Boolean = false,
    val pendingSync: Boolean = false,
    val syncing: Boolean = false,
    val lastSyncedAtEpochMs: Long? = null,
    val error: String? = null,
)
