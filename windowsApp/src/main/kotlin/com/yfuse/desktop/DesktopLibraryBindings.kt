package com.yfuse.desktop

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.yfuse.windows.*

// Both desktop targets compile the same directory and UI against their own server and vault types.
internal typealias DesktopMediaPage = MediaPage
internal typealias DesktopMediaItem = WinMediaItem
internal typealias DesktopServerConfig = WinServerConfig
internal typealias DesktopEmbyClient = WinEmbyClient
internal typealias DesktopController = WinController
internal typealias DesktopHistoryEntry = WinHistoryEntry
internal typealias DesktopTab = Tab

internal fun Throwable.libraryMessage() = description()
internal fun DesktopController.needsLogin(server: DesktopServerConfig) = server.accessToken.isBlank()

@Composable
internal fun LibraryArtwork(app: DesktopController, item: DesktopMediaItem, modifier: Modifier) =
    Poster(app, item, modifier, artwork = Artwork.Card, radius = 0, category = true)

@Composable
internal fun LibraryPoster(app: DesktopController, item: DesktopMediaItem) = MediaTile(app, item)

@Composable
internal fun LibraryRecentCard(app: DesktopController, item: DesktopHistoryEntry) = RecentCard(app, item)

@Composable
internal fun LibraryFeature(app: DesktopController, items: List<DesktopMediaItem>) = Feature(app, items)
