package com.yfuse.shortcuts

import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.yfuse.appEntryIntent
import com.yfuse.core.data.LibraryCache
import com.yfuse.core.data.ServerRegistry
import com.yfuse.core.designsystem.currentAppIconVariant
import com.yfuse.core.designsystem.launcherIcon
import com.yfuse.core.offline.DownloadNotificationActions
import com.yfuse.core.sync.parseEpisodeWatchKey
import com.yfuse.core.sync.playback.PlaybackStateRecord
import com.yfuse.core.sync.playback.PlaybackSyncStore
import org.koin.core.context.GlobalContext

/** How many 继续观看 titles the launcher lists above 搜索 and 下载. */
private const val RESUME_SHORTCUTS = 2

/** Launchers cut a short label off at about this many characters; a title is trimmed to fit. */
private const val SHORT_LABEL_MAX = 12

internal data class ResumeShortcutCandidate(
    val serverId: String,
    val serverItemId: String,
    val title: String,
    val positionMs: Long,
    val lastPlayedAtEpochMs: Long,
    val mediaKey: String,
    val aliases: List<String> = emptyList(),
)

internal fun selectResumeShortcutCandidates(
    states: List<PlaybackStateRecord>,
    activeServerId: String?,
    resolveTitle: (serverId: String, itemId: String) -> String?,
    limit: Int = RESUME_SHORTCUTS,
): List<ResumeShortcutCandidate> {
    if (limit <= 0) return emptyList()
    val sorted =
        states
            .asSequence()
            .filter { state ->
                !state.played &&
                    state.positionMs > 0 &&
                    !state.serverId.isNullOrBlank() &&
                    !state.serverItemId.isNullOrBlank()
            }.sortedWith(
                compareByDescending<PlaybackStateRecord> { it.lastPlayedAtEpochMs }
                    .thenByDescending { it.serverId == activeServerId },
            )

    val seenKeys = HashSet<String>()
    val selected = ArrayList<ResumeShortcutCandidate>(limit)
    for (state in sorted) {
        if (selected.size >= limit) break
        val serverId = state.serverId ?: continue
        val itemId = state.serverItemId ?: continue
        val title = resolveTitle(serverId, itemId)?.trim()?.takeIf(String::isNotEmpty) ?: continue
        val keys = resumeDedupeKeys(state, serverId, itemId, title)
        if (keys.any { it in seenKeys }) continue
        seenKeys.addAll(keys)
        selected +=
            ResumeShortcutCandidate(
                serverId = serverId,
                serverItemId = itemId,
                title = title,
                positionMs = state.positionMs,
                lastPlayedAtEpochMs = state.lastPlayedAtEpochMs,
                mediaKey = state.mediaKey,
                aliases = state.aliases,
            )
    }
    return selected
}

private val WHITESPACE_REGEX = Regex("""\s+""")

private fun resumeDedupeKeys(
    state: PlaybackStateRecord,
    serverId: String,
    itemId: String,
    title: String,
): Set<String> =
    buildSet {
        add("item:$serverId:$itemId")
        val normalizedTitle = title.trim().lowercase().replace(WHITESPACE_REGEX, " ")
        if (normalizedTitle.isNotEmpty()) {
            add("title:$normalizedTitle")
        }
        val mediaKeys =
            buildList {
                add(state.mediaKey)
                addAll(state.aliases)
            }
        for (raw in mediaKeys) {
            val key = raw.trim().lowercase()
            if (key.isEmpty()) continue
            add("media:$key")
            parseEpisodeWatchKey(key)?.seriesKey?.trim()?.lowercase()?.takeIf(String::isNotEmpty)?.let { seriesKey ->
                add("series:$seriesKey")
            }
        }
    }

/**
 * 桌面快捷方式: holding the app icon offers the two titles last left part-way, then 搜索 and 下载.
 * Rebuilt in the background each time the app leaves the screen, from local progress and cached
 * titles only — the same sources, and the same intents, as the 继续观看 widget.
 */
fun scheduleShortcutUpdate(context: Context) {
    WorkManager.getInstance(context).enqueueUniqueWork(
        "app-shortcuts",
        ExistingWorkPolicy.REPLACE,
        OneTimeWorkRequestBuilder<AppShortcutsWorker>().build(),
    )
}

class AppShortcutsWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val context = applicationContext
        val manager = context.getSystemService(ShortcutManager::class.java) ?: return Result.success()
        val koin = GlobalContext.getOrNull() ?: return Result.success()
        val registryData = koin.get<ServerRegistry>().data.value
        val servers = registryData.servers
        val activeServerId = registryData.defaultServerId
        val progress = koin.get<PlaybackSyncStore>()
        val cache = koin.get<LibraryCache>()
        // The icon chosen in APP 图标, like the one the shortcuts open from. A switch republishes
        // them, so they never keep the icon that was swapped out.
        val icon = Icon.createWithResource(context, currentAppIconVariant().launcherIcon())
        val cachedTitlesByServer = HashMap<String, Map<String, String>>()
        val resume =
            selectResumeShortcutCandidates(
                states = servers.flatMap { server -> progress.statesForServer(server.id) },
                activeServerId = activeServerId,
                resolveTitle = { serverId, itemId ->
                    val titles =
                        cachedTitlesByServer.getOrPut(serverId) {
                            cache
                                .read(serverId)
                                ?.let { it.resume + it.featured + it.rows.flatMap { row -> row.items } }
                                ?.associate { it.id to it.title }
                                .orEmpty()
                        }
                    titles[itemId]
                },
                limit = RESUME_SHORTCUTS,
            ).mapIndexed { rank, candidate ->
                ShortcutInfo
                    .Builder(context, "resume-$rank")
                    .setShortLabel(candidate.title.take(SHORT_LABEL_MAX))
                    .setLongLabel("继续播放 · ${candidate.title}")
                    .setIcon(icon)
                    .setIntent(
                        launch(context)
                            .putExtra("widget_action", "resume")
                            .putExtra("widget_server", candidate.serverId)
                            .putExtra("widget_item", candidate.serverItemId)
                            .putExtra("widget_position", candidate.positionMs),
                    ).setRank(rank)
                    .build()
            }
        val fixed =
            listOf(
                ShortcutInfo
                    .Builder(context, "search")
                    .setShortLabel("搜索")
                    .setLongLabel("搜索媒体库")
                    .setIcon(icon)
                    .setIntent(launch(context).putExtra("widget_action", "search"))
                    .setRank(RESUME_SHORTCUTS)
                    .build(),
                ShortcutInfo
                    .Builder(context, "downloads")
                    .setShortLabel("下载")
                    .setLongLabel("下载与离线")
                    .setIcon(icon)
                    .setIntent(launch(context).putExtra(DownloadNotificationActions.EXTRA_OPEN_DOWNLOADS, true))
                    .setRank(RESUME_SHORTCUTS + 1)
                    .build(),
            )
        runCatching {
            manager.setDynamicShortcuts((resume + fixed).take(manager.maxShortcutCountPerActivity))
        }
        return Result.success()
    }

    /**
     * A launcher shortcut needs an action; the extras say where to go, as the widget's do.
     * No target activity is set on the shortcut itself, so Android files it under whichever
     * launcher icon is enabled when it is published.
     */
    private fun launch(context: Context): Intent =
        appEntryIntent(context)
            .setAction(Intent.ACTION_VIEW)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
}
