package com.yfuse.watch

/** Validate by episode number, independent of page order. Same-day batches and incomplete lists are valid. */
internal fun Map<Int, String>.inBroadcastOrder(): Boolean =
    toSortedMap().values.zipWithNext().none { (earlier, later) -> earlier > later }

internal fun CalendarSeries.hasConsistentDates(): Boolean =
    origin != "Domestic" || episodes.associate { it.episodeNumber to it.airDate }.inBroadcastOrder()

/** A daily update post supplements a verified calendar; it cannot erase its future dates. */
internal fun mergeCollectedCalendarSchedule(
    previous: CalendarSeries?,
    incoming: CalendarSeries,
): CalendarSeries {
    if (previous == null ||
        previous.tmdbId != incoming.tmdbId ||
        previous.seasonNumber != incoming.seasonNumber ||
        previous.accessTier != incoming.accessTier ||
        previous.origin != incoming.origin ||
        !previous.hasConsistentDates()
    ) {
        return incoming
    }
    val coordinates = previous.episodes.associateByTo(linkedMapOf(), CalendarEpisode::episodeNumber)
    incoming.episodes.forEach { coordinates[it.episodeNumber] = it }
    if (incoming.origin == "Domestic" && !coordinates.mapValues { it.value.airDate }.inBroadcastOrder()) {
        // Do not splice a contradictory fragment into the last consistent publication.
        return previous.copy(revision = incoming.revision)
    }
    if (coordinates.size == incoming.episodes.size) return incoming
    val weaker = if (previous.confidence < incoming.confidence) previous else incoming
    val sameClock = previous.airTime == incoming.airTime && previous.timeZoneId == incoming.timeZoneId
    return incoming.copy(
        // A premiere announcement does not establish a time for retained dates.
        airTime = incoming.airTime.takeIf { sameClock },
        timeZoneId = incoming.timeZoneId.takeIf { sameClock },
        authority = weaker.authority,
        confidence = weaker.confidence,
        evidence = (previous.evidence + incoming.evidence).distinct().takeLast(20),
        episodes = coordinates.values.sortedBy(CalendarEpisode::episodeNumber),
    )
}
