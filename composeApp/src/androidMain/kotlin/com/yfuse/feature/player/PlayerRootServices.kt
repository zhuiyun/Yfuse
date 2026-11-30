package com.yfuse.feature.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import com.yfuse.core.cast.CastManager
import com.yfuse.core.data.EmbyRepository
import com.yfuse.core.data.PlaybackTrackRequest
import com.yfuse.core.data.ServerRegistry
import com.yfuse.core.data.ThemePreferences
import com.yfuse.core.handoff.HandoffPlaybackRegistry
import com.yfuse.core.personal.PersonalLibraryRepository
import com.yfuse.core.playback.PlaybackDeviceCapabilitiesProvider
import org.koin.core.context.GlobalContext

/**
 * Consolidates Koin service lookups for [PlayerRoot] into a single remembered holder, reducing
 * service-locator scatter and local register pressure inside the root player composable.
 */
@Immutable
internal class PlayerRootServices(
    val personalLibrary: PersonalLibraryRepository?,
    val themePreferences: ThemePreferences,
    val capabilityProvider: PlaybackDeviceCapabilitiesProvider?,
    val trackRequest: PlaybackTrackRequest,
    val handoffBridge: HandoffPlaybackRegistry?,
    val castManager: CastManager,
    val remoteSubtitleRepository: EmbyRepository,
    val serverRegistry: ServerRegistry,
) {
    val personalPlaybackOwner: String? get() = personalLibrary?.scopeToken

    fun serverNames(): Map<String, String> =
        serverRegistry.data.value.servers
            .associate { it.id to it.serverName }
}

@Composable
internal fun rememberPlayerRootServices(): PlayerRootServices =
    remember {
        val koin = GlobalContext.get()
        PlayerRootServices(
            personalLibrary = koin.getOrNull(),
            themePreferences = koin.get(),
            capabilityProvider = runCatching { koin.get<PlaybackDeviceCapabilitiesProvider>() }.getOrNull(),
            trackRequest = koin.get(),
            handoffBridge = koin.getOrNull(),
            castManager = koin.get(),
            remoteSubtitleRepository = koin.get(),
            serverRegistry = koin.get(),
        )
    }
