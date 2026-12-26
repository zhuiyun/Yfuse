package com.yfuse.windows

import com.yfuse.core.personal.LocalViewingSession
import com.yfuse.core.personal.PersonalMediaRef
import com.yfuse.core.personal.ViewingTimeCounter
import com.yfuse.core.personal.viewingDayDurations
import java.time.ZoneId
import java.util.UUID

/** Counts verified local playback only. Remote progress and old resume points are not sessions. */
internal class WinViewingTracker(
    private val item: WinMediaItem,
    private val zone: ZoneId = ZoneId.systemDefault(),
) {
    private val counter = ViewingTimeCounter()
    private val days = mutableMapOf<String, Long>()
    private val id = UUID.randomUUID().toString()
    private var started: Long? = null
    private var last = 0L

    fun observe(current: PlayerSample, monotonicMs: Long, now: Long) {
        val active = current.valid && current.playing && !current.buffering && !current.ended && !current.closed
        val delta = counter.sample(monotonicMs, current.position, active)
        if (delta <= 0) return
        if (started == null) started = now - delta
        last = now
        for ((day, duration) in viewingDayDurations(now, delta, zone)) {
            days[day] = (days[day] ?: 0L) + duration
        }
    }

    fun snapshot(completed: Boolean): LocalViewingSession? {
        val first = started ?: return null
        return LocalViewingSession(
            id = id,
            media = PersonalMediaRef(
                mediaKey = item.key, title = item.title, mediaType = item.type, year = item.year,
                serverId = item.serverId, serverItemId = item.id,
            ),
            seriesKey = item.seriesId?.let { "${item.serverId}:$it" },
            seasonNumber = item.season,
            episodeNumber = item.episode,
            startedAtEpochMs = first,
            lastWatchedAtEpochMs = last,
            watchedByDay = days.toMap(),
            completed = completed,
        )
    }
}

internal fun WinAppSnapshot.recordLocalPlayback(entry: WinHistoryEntry, session: LocalViewingSession?): WinAppSnapshot {
    val updated = mergeHistory(listOf(entry))
    if (session == null || updated.history.none { it.key == entry.key }) return updated
    require(session.media.mediaKey == entry.key)
    return updated.copy(viewingSessions = listOf(session) + viewingSessions.filterNot { it.id == session.id })
}
