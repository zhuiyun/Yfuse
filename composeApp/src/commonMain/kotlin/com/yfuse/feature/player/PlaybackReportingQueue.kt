package com.yfuse.feature.player

internal fun PlayerMediaItem.sameReportingSession(other: PlayerMediaItem?): Boolean =
    other != null && serverId == other.serverId && id == other.id && playSessionId == other.playSessionId

private fun PlayerMediaItem.reportingKey() = Triple(serverId, id, playSessionId)

/** Engine order is authoritative. Only enrich metadata from the exact same server and session. */
internal fun playbackReportingQueue(
    engineItems: List<PlayerMediaItem>,
    latestItems: List<PlayerMediaItem>,
): List<PlayerMediaItem> {
    if (engineItems === latestItems || engineItems.isEmpty() || latestItems.isEmpty()) return engineItems
    // Keep the first match, as in the original linear search, even for duplicate entries.
    val metadata = HashMap<Triple<String?, String, String>, PlayerMediaItem>(latestItems.size)
    for (item in latestItems) metadata.putIfAbsent(item.reportingKey(), item)
    return engineItems.map { metadata[it.reportingKey()] ?: it }
}
