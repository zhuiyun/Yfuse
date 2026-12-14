package com.yfuse.core.sync

import com.yfuse.core.data.CalendarFollowStore
import com.yfuse.core.data.DanmakuPreferences
import com.yfuse.core.data.DanmakuSyncSnapshot
import com.yfuse.core.data.FollowedSeries
import com.yfuse.core.data.MAX_CUSTOM_USER_AGENT_CHARS
import com.yfuse.core.data.ServerRegistry
import com.yfuse.core.data.SkipMode
import com.yfuse.core.data.SkipSegmentPreferences
import com.yfuse.core.data.SkipTimes
import com.yfuse.core.data.ThemePreferences
import com.yfuse.core.data.UserAgentPreferences
import com.yfuse.core.data.WatchTogetherPreferences
import com.yfuse.core.designsystem.MotionTheme
import com.yfuse.core.designsystem.SplashAnimation
import com.yfuse.core.designsystem.ThemeMode
import com.yfuse.core.model.ServersData
import com.yfuse.core.personal.PersonalCollection
import com.yfuse.core.personal.PersonalEntry
import com.yfuse.core.personal.PersonalLibraryRepository
import com.yfuse.core.personal.PersonalSnapshot
import com.yfuse.core.personal.mergePersonalSnapshots
import com.yfuse.core.personal.sanitizePersonalSnapshot
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.elementNames
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/** Everything in this document is encrypted before it leaves the device. */
@Serializable
data class CloudSyncSnapshotV1(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val servers: ServersData = ServersData(),
    val appearance: CloudAppearanceSettings = CloudAppearanceSettings(),
    val network: CloudNetworkSettings = CloudNetworkSettings(),
    val watchProfile: CloudWatchProfile = CloudWatchProfile(),
    val danmaku: DanmakuSyncSnapshot = DanmakuSyncSnapshot(),
    val serverSync: CloudServerSyncSettings = CloudServerSyncSettings(),
    val skipMode: String = SkipMode.Button.name,
    /** Null means a legacy snapshot that did not carry this domain; empty means clear it. */
    val skipTimesBySeries: Map<String, SkipTimes>? = null,
    val calendarFollows: List<FollowedSeries> = emptyList(),
    val personal: PersonalSnapshot? = null,
    /**
     * What a build must understand to rewrite this document without losing part of it. Builds
     * before this field write none and read as 0. A build that finds a higher level than its own
     * [CURRENT_FORMAT_LEVEL] may still restore from the document but never uploads over it.
     */
    val formatLevel: Int = 0,
) {
    companion object {
        const val CURRENT_SCHEMA_VERSION: Int = 1

        /**
         * Raise this when a build adds a field inside something older builds re-encode (a
         * 个人内容 row, a server, a settings group): their upload would drop it. A new top-level
         * field needs no raise, since [encodeCloudSyncDocument] carries unknown ones forward.
         */
        const val CURRENT_FORMAT_LEVEL: Int = 1
    }
}

/** Whether this build may upload over [this] document; see [CloudSyncSnapshotV1.formatLevel]. */
internal fun CloudSyncSnapshotV1.personalWithLegacyFollows(): PersonalSnapshot? {
    if (personal != null || calendarFollows.isEmpty()) return personal
    validateCollectionSizes()
    val records =
        calendarFollows.distinctBy { it.tmdbId }.map { series ->
            require(
                series.tmdbId > 0 &&
                    series.title.isNotBlank() &&
                    series.title.length <= 120 &&
                    series.remindBeforeMinutes in 0..1440,
            ) { "追剧同步数据无效" }
            com.yfuse.core.personal.PersonalFollow(
                com.yfuse.core.personal.DEFAULT_PERSONAL_PROFILE,
                series,
                com.yfuse.core.personal
                    .PersonalStamp(0, "legacy-calendar"),
            )
        }
    return PersonalSnapshot(follows = records)
}

internal fun CloudSyncSnapshotV1.oversizedParts(): List<String> =
    buildList {
        if (skipTimesBySeries.orEmpty().size > 10_000) add("片头片尾 ${skipTimesBySeries.orEmpty().size} 部")
        if ((personal?.follows?.size ?: calendarFollows.size) > com.yfuse.core.personal.MAX_PERSONAL_FOLLOWS) {
            add("追剧 ${personal?.follows?.size ?: calendarFollows.size} 条")
        }
    }

internal fun CloudSyncSnapshotV1.omitOversizedParts(): CloudSyncSnapshotV1 {
    val skipFollows = (personal?.follows?.size ?: calendarFollows.size) > com.yfuse.core.personal.MAX_PERSONAL_FOLLOWS
    return copy(
        skipTimesBySeries = skipTimesBySeries?.takeIf { it.size <= 10_000 },
        calendarFollows = if (skipFollows) emptyList() else calendarFollows,
        personal = if (skipFollows) personal?.copy(follows = emptyList()) else personal,
    )
}

private fun CloudSyncSnapshotV1.validateCollectionSizes() {
    require(skipTimesBySeries.orEmpty().size <= 10_000) { "片头片尾数据超过 10000 部，请先整理" }
    require((personal?.follows?.size ?: calendarFollows.size) <= com.yfuse.core.personal.MAX_PERSONAL_FOLLOWS) {
        "追剧数据超过 1000 部，请先整理"
    }
}

fun CloudSyncSnapshotV1.requireWritableByThisBuild() {
    require(formatLevel <= CloudSyncSnapshotV1.CURRENT_FORMAT_LEVEL) {
        "云端数据由更新版本的应用写入，请先更新本机应用再同步"
    }
}

/**
 * [snapshot] as JSON, plus the top-level fields of [previous] (the cloud's copy) that this build
 * does not know. Older builds used to decode, merge and upload the document with only the
 * fields they knew, so whatever a newer build had added disappeared from every device.
 */
fun encodeCloudSyncDocument(
    json: Json,
    snapshot: CloudSyncSnapshotV1,
    previous: JsonObject?,
): String {
    snapshot.validateCollectionSizes()
    val compatible =
        if (snapshot.personal ==
            null
        ) {
            snapshot
        } else {
            snapshot.copy(calendarFollows = snapshot.calendarFollows.take(500))
        }
    val ours = json.encodeToJsonElement(CloudSyncSnapshotV1.serializer(), compatible).jsonObject
    val known =
        CloudSyncSnapshotV1
            .serializer()
            .descriptor.elementNames
            .toSet()
    val carried = previous.orEmpty().filterKeys { it !in known }
    return json.encodeToString(JsonObject.serializer(), JsonObject(ours + carried))
}

@Serializable
data class CloudAppearanceSettings(
    val themeMode: String = ThemeMode.Dark.name,
    val autoNext: Boolean = true,
    val reduceTransparency: Boolean = false,
    val largeText: Boolean = false,
    val reduceMotion: Boolean = false,
    val splashAnimation: Boolean = true,
    val splashVariant: String = SplashAnimation.One.name,
    /**
     * [MotionTheme] by name — the television is its own install and only hears the phone's
     * 动效主题 through here. Null is a snapshot from before it was synced; that, and a name this
     * build does not know, leave the device's own choice as it is.
     */
    val motionTheme: String? = null,
)

@Serializable
data class CloudNetworkSettings(
    /** Blank means the stock application User-Agent. */
    val customUserAgent: String = "",
)

@Serializable
data class CloudWatchProfile(
    val chatPreviewEnabled: Boolean = true,
    val chatDanmakuEnabled: Boolean = true,
)

/** Stable user choices only; queues, conflicts, status, and retry state remain device-local. */
@Serializable
data class CloudServerSyncSettings(
    val autoSync: Boolean = true,
    val syncMetadata: Boolean = true,
    val syncProgress: Boolean = true,
    val syncArtwork: Boolean = true,
    val syncFavorites: Boolean = true,
)

fun captureCloudSyncSnapshot(
    registry: ServerRegistry,
    theme: ThemePreferences,
    userAgent: UserAgentPreferences,
    watch: WatchTogetherPreferences,
    danmaku: DanmakuPreferences,
    skip: SkipSegmentPreferences,
    serverSync: ServerSyncManager,
    calendarFollows: CalendarFollowStore? = null,
    personal: PersonalLibraryRepository? = null,
): CloudSyncSnapshotV1 =
    CloudSyncSnapshotV1(
        servers = registry.allDataForSync(),
        appearance =
            CloudAppearanceSettings(
                themeMode = theme.mode.value.name,
                autoNext = theme.autoNext.value,
                reduceTransparency = theme.reduceTransparency.value,
                largeText = theme.largeText.value,
                reduceMotion = theme.reduceMotion.value,
                splashAnimation = theme.splashAnimation.value,
                splashVariant = theme.splashVariant.value.name,
                motionTheme = theme.motionTheme.value.name,
            ),
        network = CloudNetworkSettings(customUserAgent = userAgent.customValue.value),
        watchProfile =
            CloudWatchProfile(
                chatPreviewEnabled = watch.chatPreviewEnabled.value,
                chatDanmakuEnabled = watch.chatDanmakuEnabled.value,
            ),
        danmaku = danmaku.snapshot(),
        serverSync =
            CloudServerSyncSettings(
                autoSync = serverSync.autoSync.value,
                syncMetadata = serverSync.syncMetadata.value,
                syncProgress = serverSync.syncProgress.value,
                syncArtwork = serverSync.syncArtwork.value,
                syncFavorites = serverSync.syncFavorites.value,
            ),
        skipMode = skip.skipMode.value.name,
        skipTimesBySeries = skip.bySeries.value,
        calendarFollows = calendarFollows?.followed?.value.orEmpty(),
        personal = personal?.snapshot(),
        formatLevel = CloudSyncSnapshotV1.CURRENT_FORMAT_LEVEL,
    )

/**
 * The part of this snapshot that takes the most room, by the name the app shows for it, for
 * the message shown when even the compressed document is more than the cloud keeps.
 */
internal fun CloudSyncSnapshotV1.largestPartName(json: Json): String {
    val entries = personal?.entries.orEmpty().groupBy(PersonalEntry::collection)
    return listOf(
        "服务器" to json.encodeToString(servers),
        "弹幕绑定" to json.encodeToString(danmaku.bindings),
        "片头片尾标记" to json.encodeToString(skipTimesBySeries.orEmpty()),
        "追剧" to json.encodeToString(calendarFollows) + json.encodeToString(personal?.follows.orEmpty()),
        "观看历史" to json.encodeToString(entries[PersonalCollection.History].orEmpty()),
        "收藏" to json.encodeToString(entries[PersonalCollection.Favorite].orEmpty()),
        "稍后观看" to json.encodeToString(entries[PersonalCollection.WatchLater].orEmpty()),
    ).maxBy { (_, encoded) -> encoded.length }.first
}

/** Applies a successfully authenticated and decrypted snapshot through typed preference APIs. */
fun applyCloudSyncSnapshot(
    snapshot: CloudSyncSnapshotV1,
    registry: ServerRegistry,
    theme: ThemePreferences,
    userAgent: UserAgentPreferences,
    watch: WatchTogetherPreferences,
    danmaku: DanmakuPreferences,
    skip: SkipSegmentPreferences,
    serverSync: ServerSyncManager,
    calendarFollows: CalendarFollowStore? = null,
    personal: PersonalLibraryRepository? = null,
): Result<Unit> =
    runCatching {
        require(snapshot.schemaVersion == CloudSyncSnapshotV1.CURRENT_SCHEMA_VERSION) {
            "暂不支持这个同步数据版本"
        }
        snapshot.validateCollectionSizes()
        val restoredPersonal = snapshot.personalWithLegacyFollows()
        require(
            snapshot.skipTimesBySeries
                .orEmpty()
                .keys
                .all { it.isNotBlank() && it.length <= 512 },
        ) {
            "片头片尾同步数据无效"
        }
        require(snapshot.network.customUserAgent.length <= MAX_CUSTOM_USER_AGENT_CHARS) {
            "自定义 User-Agent 同步数据过长"
        }
        require('\r' !in snapshot.network.customUserAgent && '\n' !in snapshot.network.customUserAgent) {
            "自定义 User-Agent 同步数据无效"
        }

        val mode = ThemeMode.entries.named(snapshot.appearance.themeMode, ThemeMode.Dark)
        val splash =
            SplashAnimation.entries.named(
                snapshot.appearance.splashVariant,
                SplashAnimation.One,
            )
        val motionTheme = MotionTheme.entries.firstOrNull { it.name == snapshot.appearance.motionTheme }
        val skipMode = SkipMode.entries.named(snapshot.skipMode, SkipMode.Button)
        val normalizedDanmaku = danmaku.validateSnapshot(snapshot.danmaku).getOrThrow()
        // Worked out before anything is applied: a 个人内容 document that cannot merge must not
        // leave the servers and settings below already replaced.
        restoredPersonal?.let { remote ->
            if (personal !=
                null
            ) {
                mergePersonalSnapshots(personal.snapshot(), remote)
            } else {
                sanitizePersonalSnapshot(remote)
            }
        }

        registry.replaceFromSync(snapshot.servers).getOrThrow()
        theme.setMode(mode)
        theme.setAutoNext(snapshot.appearance.autoNext)
        theme.setReduceTransparency(snapshot.appearance.reduceTransparency)
        theme.setLargeText(snapshot.appearance.largeText)
        theme.setReduceMotion(snapshot.appearance.reduceMotion)
        theme.setSplashAnimation(snapshot.appearance.splashAnimation)
        theme.setSplashVariant(splash)
        motionTheme?.let(theme::setMotionTheme)
        userAgent.setUserAgent(snapshot.network.customUserAgent)
        watch.setChatPreviewEnabled(snapshot.watchProfile.chatPreviewEnabled)
        watch.setChatDanmakuEnabled(snapshot.watchProfile.chatDanmakuEnabled)
        danmaku.applySnapshot(normalizedDanmaku).getOrThrow()
        serverSync.setMetadata(snapshot.serverSync.syncMetadata)
        serverSync.setProgress(snapshot.serverSync.syncProgress)
        serverSync.setArtwork(snapshot.serverSync.syncArtwork)
        serverSync.setFavorites(snapshot.serverSync.syncFavorites)
        serverSync.setAutoSync(snapshot.serverSync.autoSync)

        snapshot.skipTimesBySeries?.let { remoteTimes ->
            (skip.bySeries.value.keys - remoteTimes.keys).forEach(skip::clear)
            remoteTimes.forEach(skip::set)
        }
        skip.setSkipMode(skipMode)
        if (restoredPersonal != null && personal != null) {
            personal.mergeRemote(restoredPersonal)
        } else {
            calendarFollows?.replaceFromSync(snapshot.calendarFollows)?.getOrThrow()
        }
    }

private fun <T : Enum<T>> List<T>.named(
    name: String,
    fallback: T,
): T = firstOrNull { it.name == name } ?: fallback
