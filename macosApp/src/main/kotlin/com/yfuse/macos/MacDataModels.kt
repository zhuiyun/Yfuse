package com.yfuse.macos

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class MacServerConfig(
    val id: String,
    val name: String,
    val baseUrl: String,
    val username: String = "",
    val userId: String = "",
    val accessToken: String = "",
    val serverKind: String = "Emby",
)

@Serializable
data class MacMediaItem(
    val id: String,
    val serverId: String,
    val title: String,
    val type: String = "Movie",
    val year: Int? = null,
    val overview: String = "",
    val isFavorite: Boolean = false,
    val played: Boolean = false,
    val playedPercentage: Double? = null,
)

@Serializable
data class MacHistoryEntry(
    val mediaId: String,
    val serverId: String,
    val title: String,
    val type: String = "Movie",
    val year: Int? = null,
    val progressPercent: Double = 0.0,
    val completed: Boolean = false,
    val updatedAtEpochMs: Long = 0L,
)

@Serializable
data class MacCalendarEntry(
    val id: String,
    val title: String,
    val episodeLabel: String,
    val airDate: String,
    val platform: String = "",
    val inLibrary: Boolean = false,
)

@Serializable
data class MacAppSnapshot(
    val servers: List<MacServerConfig> = emptyList(),
    val activeServerId: String? = null,
    val history: List<MacHistoryEntry> = emptyList(),
    val favorites: List<MacMediaItem> = emptyList(),
    val watchlist: List<MacMediaItem> = emptyList(),
    val calendar: List<MacCalendarEntry> = emptyList(),
    val ducklogUsername: String? = null,
    val ducklogEnabled: Boolean = false,
)

@Serializable
internal data class EmbyAuthRequest(
    @SerialName("Username") val username: String,
    @SerialName("Pw") val password: String,
)

@Serializable
internal data class EmbyAuthResponse(
    @SerialName("AccessToken") val accessToken: String? = null,
    @SerialName("User") val user: EmbyUserDto? = null,
)

@Serializable
internal data class EmbyUserDto(
    @SerialName("Id") val id: String? = null,
    @SerialName("Name") val name: String? = null,
)

@Serializable
internal data class EmbyItemsResponse(
    @SerialName("Items") val items: List<EmbyItemDto> = emptyList(),
)

@Serializable
internal data class EmbyItemDto(
    @SerialName("Id") val id: String = "",
    @SerialName("Name") val name: String = "",
    @SerialName("Type") val type: String = "Movie",
    @SerialName("ProductionYear") val productionYear: Int? = null,
    @SerialName("Overview") val overview: String? = null,
    @SerialName("UserData") val userData: EmbyUserDataDto? = null,
)

@Serializable
internal data class EmbyUserDataDto(
    @SerialName("IsFavorite") val isFavorite: Boolean = false,
    @SerialName("Played") val played: Boolean = false,
    @SerialName("PlayedPercentage") val playedPercentage: Double? = null,
)
