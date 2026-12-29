package com.yfuse.desktop

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.yfuse.macos.*

// Both desktop targets compile the same directory and UI against their own server and vault types.
internal typealias DesktopMediaPage = MediaPage
internal typealias DesktopMediaItem = MacMediaItem
internal typealias DesktopServerConfig = MacServerConfig
internal typealias DesktopEmbyClient = MacEmbyClient
internal typealias DesktopController = MacController
internal typealias DesktopHistoryEntry = MacHistoryEntry
internal typealias DesktopTab = Tab

internal fun Throwable.libraryMessage() = description()
internal fun DesktopController.needsLogin(server: DesktopServerConfig) = accessFor(server).needsSignIn

@Composable
internal fun LibraryArtwork(app: DesktopController, item: DesktopMediaItem, modifier: Modifier) =
    Poster(app, item, modifier, artwork = Artwork.Card, radius = 0, category = true)

@Composable
internal fun LibraryPoster(
    app: DesktopController,
    item: DesktopMediaItem,
    showRating: Boolean = true,
    open: (() -> Unit)? = null,
) = MediaTile(app, item, showRating = showRating, open = open)

@Composable
internal fun LibraryRecentCard(app: DesktopController, item: DesktopHistoryEntry) = RecentCard(app, item)

@Composable
internal fun LibraryHeroImage(app: DesktopController, item: DesktopMediaItem, modifier: Modifier) =
    Poster(app, item, modifier, artwork = Artwork.Feature, radius = 0)

internal fun DesktopHistoryEntry.lastWatchedDay() = day()
internal fun DesktopServerConfig.resourceCounts() = counts()
internal fun newCalendarEntry(title: String, episode: String, date: String) = calendarEntry(title, episode, date)

internal fun DesktopController.pickPlaybackSpeed() = data.playbackSpeed

@Composable
internal fun PickArtwork(app: DesktopController, item: DesktopMediaItem, modifier: Modifier) =
    Poster(app, item, modifier, radius = 0)
