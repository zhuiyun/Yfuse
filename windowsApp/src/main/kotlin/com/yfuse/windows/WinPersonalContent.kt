package com.yfuse.windows

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import com.yfuse.core.designsystem.ActionToast
import com.yfuse.core.designsystem.LocalPersonalArtwork
import com.yfuse.core.designsystem.ToastAction
import com.yfuse.core.designsystem.rememberUndoWindow
import com.yfuse.core.model.MediaServerKind
import com.yfuse.core.model.SavedServer
import com.yfuse.core.personal.*
import com.yfuse.feature.personal.*

/** Project the existing data, without migrating the state file or copying credentials into UI objects. */
internal fun WinAppSnapshot.personalLibrary(): PersonalLibraryState {
    val profile = PersonalProfile(DEFAULT_PERSONAL_PROFILE, "个人")
    fun WinMediaItem.entry(collection: PersonalCollection, viewed: WinHistoryEntry? = null): PersonalEntry {
        val duration = durationMs.coerceAtLeast(0)
        val elapsed = if (positionMs > 0 || viewed == null) positionMs else {
            (duration * viewed.progressPercent.coerceIn(0.0, 100.0) / 100).toLong()
        }
        return PersonalEntry(
            profileId = profile.id,
            collection = collection,
            media = PersonalMediaRef(
                mediaKey = key, title = title, mediaType = type, year = year, serverId = serverId, serverItemId = id,
            ),
            stamp = PersonalStamp(),
            watchedAtEpochMs = viewed?.updatedAtEpochMs ?: lastPlayed,
            positionMs = elapsed.coerceAtLeast(0),
            durationMs = duration,
            completed = viewed?.completed ?: played,
        )
    }
    return PersonalLibraryState(
        activeProfile = profile,
        profiles = listOf(profile),
        favorites = favorites.distinctBy { it.key }.map { it.entry(PersonalCollection.Favorite) },
        watchLater = watchlist.distinctBy { it.key }.map { it.entry(PersonalCollection.WatchLater) },
        history = history.distinctBy { it.key }.map { it.item().entry(PersonalCollection.History, it) },
    )
}

internal fun WinAppSnapshot.personalServers() = servers.map {
    SavedServer(
        id = it.id, serverName = it.name, baseUrl = it.id, userName = "", userId = "", accessToken = "",
        kind = if (it.serverKind.equals("Jellyfin", true)) MediaServerKind.Jellyfin else MediaServerKind.Emby,
    )
}

internal fun WinController.commitPersonalRemoval(entry: PersonalEntry) {
    val key = entry.media.mediaKey
    if (key in pending) return
    when (entry.collection) {
        PersonalCollection.History -> {
            val record = data.history.find { it.key == key && it.updatedAtEpochMs == entry.watchedAtEpochMs } ?: return
            change { it.removeHistory(listOf(record), System.currentTimeMillis()) }
        }
        PersonalCollection.WatchLater, PersonalCollection.Favorite -> {
            val favorite = entry.collection == PersonalCollection.Favorite
            val current = if (favorite) data.favorites else data.watchlist
            // A sync can remove a record during the undo window. Do not toggle it back on.
            val item = current.find { it.key == key } ?: return
            toggle(item, favorite)
        }
    }
}

@Composable
internal fun DesktopPersonalPage(app: WinController, library: PersonalLibraryState) {
    val data = app.data
    val servers = remember(data.servers) { data.personalServers() }
    val media = remember(data.history, data.watchlist, data.favorites) {
        (data.history.map { it.item() } + data.favorites + data.watchlist).associateBy { it.key }
    }
    var pending by remember { mutableStateOf<PersonalEntry?>(null) }
    val undo = rememberUndoWindow<PersonalEntry>(app) { app.commitPersonalRemoval(it) }
    val artwork: com.yfuse.core.designsystem.PersonalArtwork = { urls, _, modifier, scale ->
        val item = urls.firstNotNullOfOrNull { media[it] }
        if (item != null) Poster(app, item, modifier, contentScale = scale)
    }
    CompositionLocalProvider(LocalPersonalArtwork provides artwork) {
        if (app.tab == Tab.Stats) {
            ViewingStatisticsScreen(
                sessions = data.viewingSessions,
                servers = servers,
                profileName = library.activeProfile.name,
                onBack = app::back,
                onOpenMedia = { entry -> media[entry.mediaKey]?.let(app::show) },
            )
            return@CompositionLocalProvider
        }
        Box(Modifier.fillMaxSize()) {
            PersonalContentScreen(
                state = PersonalCenterState(library, DEFAULT_PERSONAL_PROFILE, pending, app.syncing),
                onIntent = { intent ->
                    when (intent) {
                        is PersonalCenterIntent.RemoveEntry -> {
                            if (intent.entry.media.mediaKey !in app.pending && pending != intent.entry) {
                                undo.hold(intent.entry)
                                pending = intent.entry
                            }
                        }
                        PersonalCenterIntent.RetryFailure -> app.sync()
                        is PersonalCenterIntent.ImportFromServers -> app.status = "当前仅支持服务器收藏同步"
                    }
                },
                servers = servers,
                onBack = app::back,
                onOpenMedia = { entry -> media[entry.mediaKey]?.let(app::show) },
                initialTab = PersonalCenterTab.WatchLater,
                onSwipeable = {},
                onBrowse = {
                    if (data.active == null) app.navigate(Tab.Servers, add = true)
                    else app.navigate(Tab.Library, root = true)
                },
            )
            pending?.let { removed ->
                key(removed.identity) {
                    ActionToast(
                        message = "已移除「${removed.media.title}」",
                        onDismiss = { if (pending == removed) { undo.settle(); pending = null } },
                        action = ToastAction("撤销") {
                            if (undo.undo { it == removed } != null) pending = null
                        },
                    )
                }
            }
        }
    }
}
