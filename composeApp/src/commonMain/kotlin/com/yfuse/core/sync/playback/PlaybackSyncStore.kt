package com.yfuse.core.sync.playback

import com.russhwolf.settings.Settings
import com.yfuse.core.logging.AppLog
import com.yfuse.core.sync.watchKey
import com.yfuse.core.sync.watchMatchKeys
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import java.util.TreeMap
import kotlin.random.Random

class PlaybackSyncStore(
    private val settings: Settings,
    private val nowEpochMs: () -> Long = { System.currentTimeMillis() },
    private val personal: com.yfuse.core.personal.PersonalLibraryRepository? = null,
) {
    constructor(settings: Settings, nowEpochMs: () -> Long) : this(settings, nowEpochMs, null)

    private val activeProfileId: String get() =
        personal?.activeProfileId
            ?: com.yfuse.core.personal.DEFAULT_PERSONAL_PROFILE
    val scopeToken: String get() = personal?.scopeToken ?: "legacy"
    private val json =
        Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }
    private val documentStorage =
        PlaybackListStorage(settings, KEY_DOCUMENTS, json, StoredPlaybackDocument.serializer(), MAX_LOCAL_DOCUMENTS)
    private val applyStorage =
        PlaybackListStorage(
            settings,
            KEY_SERVER_APPLIES,
            json,
            PendingPlaybackServerApply.serializer(),
            MAX_SERVER_APPLIES,
        )
    internal val coordinationLock = personal?.coordinationLock ?: Any()
    private val lock = coordinationLock
    private var documents = loadDocuments().toMutableList()
    private val mutableChanges = MutableStateFlow(0L)
    private val mutableScopeChanges = MutableStateFlow(scopeToken)
    internal val scopeChanges: StateFlow<String> = mutableScopeChanges.asStateFlow()
    private val sessionEpochs = PlaybackSessionEpochs()

    /** Invalidates screen projections as soon as memory changes, independently of disk/network flush. */
    val changes: StateFlow<Long> = mutableChanges.asStateFlow()

    /** True while [documents] holds coalesced progress that settings have not received yet. */
    private var documentsUnsaved = false
    private var lastDocumentsPersistAtEpochMs = Long.MIN_VALUE
    private var batchingServerProgress = false
    private var serverProgressBatchChanged = false
    private var serverApplies = loadServerApplies().toMutableList()
    private var appliesUnsaved = false

    val deviceId: String =
        settings
            .getStringOrNull(KEY_DEVICE_ID)
            ?.takeIf(String::isNotBlank)
            ?: newId("device").also { settings.putString(KEY_DEVICE_ID, it) }

    init {
        var observedScope = scopeToken
        personal?.observeChanges {
            synchronized(lock) {
                bindAccountOwner(personal.accountOwnerId.takeIf(String::isNotBlank))
                if (observedScope != scopeToken) {
                    observedScope = scopeToken
                    mutableScopeChanges.value = observedScope
                    publishChangeLocked()
                }
            }
        }
    }

    /**
     * Binds the local cloud-sync partition to one Yfuse account. Re-entering the same account
     * keeps offline mutations; switching accounts removes the previous account's local history
     * and cursor before any ciphertext can be uploaded under the new vault key.
     *
     * The first account adopts anonymous local playback so a user can sign in after watching.
     * Returns true only when an existing account partition had to be reset.
     */
    fun bindAccount(userId: String): Boolean {
        require(userId.isNotBlank())
        return bindAccountOwner(userId)
    }

    private fun bindAccountOwner(userId: String?): Boolean =
        synchronized(lock) {
            val previous = settings.getStringOrNull(KEY_ACCOUNT_USER_ID)?.takeIf(String::isNotBlank)
            if (previous == userId) return@synchronized false
            if (previous == null) {
                userId?.let { settings.putString(KEY_ACCOUNT_USER_ID, it) }
                return@synchronized false
            }

            documents.clear()
            documentsUnsaved = false
            serverApplies.clear()
            appliesUnsaved = false
            sessionEpochs.clear()
            documentStorage.clear()
            applyStorage.clear()
            settings.putLong(KEY_CURSOR, 0L)
            settings.remove(KEY_VAULT_KEY_VERSION)
            if (userId ==
                null
            ) {
                settings.remove(KEY_ACCOUNT_USER_ID)
            } else {
                settings.putString(KEY_ACCOUNT_USER_ID, userId)
            }
            publishChangeLocked()
            true
        }

    /**
     * Binds the relay partition to the account's vault key version. A re-key makes every record
     * the relay held unreadable (and the service drops them), and the opaque entity keys change
     * with the key, so the cursor restarts and every document is uploaded again under the new key.
     * Returns true when that reset happened.
     */
    fun bindVaultKey(keyVersion: Int): Boolean =
        synchronized(lock) {
            require(keyVersion > 0)
            val previous = settings.getIntOrNull(KEY_VAULT_KEY_VERSION)
            if (previous == keyVersion) return@synchronized false
            settings.putInt(KEY_VAULT_KEY_VERSION, keyVersion)
            // An install that never recorded a version has only ever used the first key.
            if (previous == null && keyVersion == FIRST_VAULT_KEY_VERSION) return@synchronized false
            documents =
                documents
                    .map { stored ->
                        if (stored.mutationId.startsWith(SERVER_MUTATION_PREFIX) && stored.document.history.isEmpty()) {
                            // Mirrors without local sessions never travel through the relay.
                            stored.copy(remoteCursors = emptyMap())
                        } else {
                            stored.copy(remoteCursors = emptyMap(), dirty = true, mutationId = newId("rekey"))
                        }
                    }.toMutableList()
            persistLocked()
            settings.putLong(KEY_CURSOR, 0L)
            true
        }

    fun cursor(): Long = settings.getLong(KEY_CURSOR, 0L).coerceAtLeast(0L)

    fun updateCursor(value: Long) =
        synchronized(lock) {
            // A page is not durable until both the progress and any server write-backs are saved.
            flush()
            if (documentsUnsaved || appliesUnsaved) return@synchronized
            val bounded = value.coerceAtLeast(0L)
            if (bounded > cursor()) settings.putLong(KEY_CURSOR, bounded)
        }

    fun enqueueServerApply(
        document: PlaybackSyncDocument,
        serverIds: List<String>,
    ) = synchronized(lock) {
        val targets = serverIds.filter(String::isNotBlank).distinct()
        if (targets.isEmpty()) return@synchronized
        // Replacing progress, or enqueuing a different title after a process restart, must
        // not forget a server-wide rejection already recorded in the durable queue.
        val now = nowEpochMs()
        val deferredUntilByServerId =
            targets
                .mapNotNull { serverId ->
                    serverApplies
                        .maxOfOrNull { it.deferredUntilByServerId[serverId] ?: 0L }
                        ?.takeIf { it > now }
                        ?.let { serverId to it }
                }.toMap()
        val keys = (document.state.aliases + document.state.mediaKey).filter(String::isNotBlank).toSet()
        val portableIdentity = keys.any { !isServerScopedKey(it) }
        val replaced =
            serverApplies.filter { queued ->
                val queuedKeys =
                    (queued.document.state.aliases + queued.document.state.mediaKey)
                        .filter(String::isNotBlank)
                        .toSet()
                queued.document.state.profileId == document.state.profileId &&
                    queuedKeys.any(keys::contains) &&
                    (portableIdentity || queued.document.state.serverId == document.state.serverId)
            }
        serverApplies =
            (
                serverApplies.filterNot { it in replaced } +
                    PendingPlaybackServerApply(
                        id = newId("server-apply"),
                        document = document,
                        remainingServerIds = targets,
                        forceApply = replaced.any { it.forceApply },
                        deferredUntilByServerId = deferredUntilByServerId,
                    )
            ).takeLast(MAX_SERVER_APPLIES).toMutableList()
        persistServerAppliesLocked()
    }

    internal fun isCurrentServerApply(task: PendingPlaybackServerApply): Boolean =
        synchronized(lock) {
            serverApplies.any { it.id == task.id && it.document.state == task.document.state } &&
                task.document.state.profileId == activeProfileId
        }

    fun pendingServerApplies(
        nowEpochMs: Long,
        limit: Int = 16,
    ): List<PendingPlaybackServerApply> =
        synchronized(lock) {
            serverApplies
                .filter {
                    it.document.state.profileId == activeProfileId &&
                        it.nextAttemptAtEpochMs <= nowEpochMs &&
                        it.readyServerIds(nowEpochMs).isNotEmpty()
                }.take(limit.coerceIn(1, MAX_SERVER_APPLY_BATCH))
        }

    fun serverApplyCount(): Int = synchronized(lock) { serverApplies.size }

    fun nextServerApplyAtEpochMs(): Long? =
        synchronized(lock) {
            serverApplies
                .filter { it.document.state.profileId == activeProfileId }
                .mapNotNull { task ->
                    task.remainingServerIds
                        .minOfOrNull { task.deferredUntilByServerId[it] ?: 0L }
                        ?.let { targetReadyAt -> maxOf(task.nextAttemptAtEpochMs, targetReadyAt) }
                }.minOrNull()
        }

    fun markServerApplySucceeded(
        taskId: String,
        serverId: String,
    ) = synchronized(lock) {
        val index = serverApplies.indexOfFirst { it.id == taskId }
        val existing = serverApplies.getOrNull(index) ?: return@synchronized
        val remaining = existing.remainingServerIds.filterNot { it == serverId }
        if (remaining.isEmpty()) {
            serverApplies.removeAt(index)
        } else {
            serverApplies[index] =
                existing.copy(
                    remainingServerIds = remaining,
                    deferredUntilByServerId = existing.deferredUntilByServerId - serverId,
                    attemptCount = 0,
                    nextAttemptAtEpochMs = 0L,
                )
        }
        persistServerAppliesLocked()
    }

    /** Keep rejected targets durable without holding healthy servers behind them. */
    fun deferServerApplyTarget(
        taskId: String,
        serverId: String,
        untilEpochMs: Long,
    ) = synchronized(lock) {
        val index = serverApplies.indexOfFirst { it.id == taskId }
        val existing = serverApplies.getOrNull(index) ?: return@synchronized
        if (serverId !in existing.remainingServerIds) return@synchronized
        serverApplies[index] =
            existing.copy(
                deferredUntilByServerId =
                    existing.deferredUntilByServerId + (serverId to untilEpochMs.coerceAtLeast(0L)),
            )
        persistServerAppliesLocked()
    }

    fun deferServerApply(
        taskId: String,
        nextAttemptAtEpochMs: Long,
    ) = synchronized(lock) {
        val index = serverApplies.indexOfFirst { it.id == taskId }
        val existing = serverApplies.getOrNull(index) ?: return@synchronized
        serverApplies[index] =
            existing.copy(
                attemptCount = (existing.attemptCount + 1).coerceAtMost(MAX_SERVER_APPLY_ATTEMPTS),
                nextAttemptAtEpochMs = nextAttemptAtEpochMs.coerceAtLeast(0L),
            )
        persistServerAppliesLocked()
    }

    /** Release only the re-authenticated server; other servers keep their own retry deadlines. */
    fun resumeServerAppliesForServer(serverId: String) =
        synchronized(lock) {
            var changed = false
            serverApplies.indices.forEach { index ->
                val task = serverApplies[index]
                if (serverId in task.remainingServerIds && serverId in task.deferredUntilByServerId) {
                    serverApplies[index] = task.copy(deferredUntilByServerId = task.deferredUntilByServerId - serverId)
                    changed = true
                }
            }
            if (changed) persistServerAppliesLocked()
        }

    /** Persist a server-wide denial in one write, including tasks beyond the current drain batch. */
    fun deferServerAppliesForServer(
        serverId: String,
        untilEpochMs: Long,
    ) = synchronized(lock) {
        val until = untilEpochMs.coerceAtLeast(0L)
        var changed = false
        serverApplies.indices.forEach { index ->
            val existing = serverApplies[index]
            if (
                serverId in existing.remainingServerIds &&
                (existing.deferredUntilByServerId[serverId] ?: 0L) < until
            ) {
                serverApplies[index] =
                    existing.copy(
                        deferredUntilByServerId = existing.deferredUntilByServerId + (serverId to until),
                    )
                changed = true
            }
        }
        if (changed) persistServerAppliesLocked()
    }

    fun find(
        mediaKey: String,
        aliases: List<String> = emptyList(),
        serverId: String? = null,
    ): StoredPlaybackDocument? =
        synchronized(lock) {
            findIndexLocked(mediaKey, aliases, serverId).takeIf { it >= 0 }?.let(documents::get)
        }

    /** Device-local playback state for one concrete item on one media server. */
    fun stateForServerItem(
        serverId: String,
        itemId: String,
    ): PlaybackStateRecord? =
        synchronized(lock) {
            documents
                .asReversed()
                .firstOrNull {
                    it.document.state.profileId == activeProfileId &&
                        it.document.state.matchesSource(serverId, itemId)
                }?.document
                ?.state
                ?.copy(serverId = serverId, serverItemId = itemId)
        }

    /** Batch equivalent of resolveState for history, without scanning every document for each row. */
    internal fun resolveHistoryStates(
        mediaKeys: Map<Pair<String, String>, String>,
    ): Map<Pair<String, String>, PlaybackStateRecord> {
        if (mediaKeys.isEmpty()) return emptyMap()
        val records =
            synchronized(lock) {
                documents.mapNotNull { it.document.state.takeIf { state -> state.profileId == activeProfileId } }
            }
        val direct = mutableMapOf<Pair<String, String>, PlaybackStateRecord>()
        val shared = mutableMapOf<Pair<String?, String>, PlaybackStateRecord>()
        val wanted = mediaKeys.values.toHashSet()

        // A server-local Emby/Plex identity is never portable across servers.
        fun scoped(
            server: String?,
            key: String,
        ) = (if (isServerScopedKey(key)) server else null) to key

        for (record in records) {
            // Last source binding wins, matching stateForServerItem.
            fun bind(
                server: String,
                item: String,
            ) {
                val source = server to item
                if (source in mediaKeys) direct[source] = record
            }
            if (record.serverId != null && record.serverItemId != null) bind(record.serverId, record.serverItemId)
            record.serverItems.forEach { (server, items) -> items.forEach { bind(server, it) } }
            for (key in record.aliases + record.mediaKey) {
                if (key.isBlank() || key !in wanted) continue
                val identity = scoped(record.serverId, key)
                shared[identity] = shared[identity]?.let { PlaybackConflictResolver.chooseState(it, record) } ?: record
            }
        }
        return buildMap {
            mediaKeys.forEach { (source, key) ->
                val local = direct[source]?.copy(serverId = source.first, serverItemId = source.second)
                val portable = shared[scoped(source.first, key)]
                val resolved =
                    when {
                        local == null -> portable
                        portable == null -> local
                        else -> PlaybackConflictResolver.chooseState(local, portable)
                    }
                if (resolved != null) put(source, resolved.copy(serverId = source.first, serverItemId = source.second))
            }
        }
    }

    /** All screens and playback launches resolve the same locally held progress. */
    fun resolveState(
        mediaKey: String,
        aliases: List<String> = emptyList(),
        serverId: String? = null,
        serverItemId: String? = null,
    ): PlaybackStateRecord? =
        synchronized(lock) {
            val direct =
                if (serverId != null &&
                    serverItemId != null
                ) {
                    stateForServerItem(serverId, serverItemId)
                } else {
                    null
                }
            val shared = find(mediaKey, aliases, serverId)?.document?.state
            when {
                direct == null -> shared
                shared == null -> direct
                else -> PlaybackConflictResolver.chooseState(direct, shared)
            }
        }

    /**
     * Re-projects a continue-watching [item] against the latest locally held state without
     * hitting the network. Returns null when the item has been completed or restarted to 0.
     */
    fun projectResumeItem(
        serverId: String,
        item: com.yfuse.core.model.MediaItem,
    ): com.yfuse.core.model.MediaItem? = projectItem(serverId, item, resumeOnly = true)

    /** Snapshot menus also need completed and explicitly reset rows, with stale resume values removed. */
    internal fun projectItem(
        serverId: String,
        item: com.yfuse.core.model.MediaItem,
        resumeOnly: Boolean = false,
    ): com.yfuse.core.model.MediaItem? {
        val state =
            resolveState(
                mediaKey = item.providerIds.watchKey(item.id),
                aliases =
                    watchMatchKeys(
                        ownProviderIds = item.providerIds,
                        fallbackId = item.id,
                    ),
                serverId = serverId,
                serverItemId = item.id,
            ) ?: return item
        if (state.played || state.positionMs <= 0L) {
            if (resumeOnly) return null
            return item.copy(played = state.played, playedPercentage = null, resumePositionTicks = null)
        }
        val durationMs =
            state.durationMs
                .takeIf { it > 0L }
                ?: item.runtimeMinutes?.takeIf { it > 0 }?.let { it * 60_000L }
                ?: 0L
        val percentage =
            if (durationMs > 0L) {
                (state.positionMs.toDouble() * 100.0 / durationMs.toDouble()).coerceIn(0.0, 100.0)
            } else {
                item.playedPercentage
            }
        val ticks =
            if (state.positionMs > Long.MAX_VALUE / 10_000L) {
                Long.MAX_VALUE
            } else {
                state.positionMs * 10_000L
            }
        return item.copy(
            played = false,
            playedPercentage = percentage,
            resumePositionTicks = ticks,
        )
    }

    /** Learn a verified library source without creating playback or changing its timeline. */
    fun bindKnownSource(
        mediaKey: String,
        aliases: List<String>,
        serverId: String,
        serverItemId: String,
        expectedScopeToken: String = scopeToken,
    ) = synchronized(lock) {
        if (scopeToken != expectedScopeToken) return@synchronized
        val index = findIndexLocked(mediaKey, aliases, serverId)
        val existing = documents.getOrNull(index) ?: return@synchronized
        val state = existing.document.state
        val updated =
            state.copy(
                aliases = (state.aliases + aliases + mediaKey).normalizedAliases(state.mediaKey),
                serverItems = mergePlaybackBindings(state.sourceBindings(), mapOf(serverId to listOf(serverItemId))),
            )
        if (updated == state) return@synchronized
        replaceLocked(
            index = index,
            value = existing.copy(document = existing.document.copy(state = updated)),
            deferrable = true,
            notifyChanges = false,
        )
    }

    /** Latest per-episode records for a catalog series, scoped to the active profile. */
    fun statesForSeries(seriesKey: String): List<PlaybackStateRecord> =
        synchronized(lock) {
            documents
                .map { it.document.state }
                .filter { state ->
                    state.profileId == activeProfileId &&
                        (listOf(state.mediaKey) + state.aliases).any {
                            com.yfuse.core.sync
                                .parseEpisodeWatchKey(it)
                                ?.seriesKey == seriesKey
                        }
                }.sortedByDescending(PlaybackStateRecord::lastPlayedAtEpochMs)
        }

    /** Snapshot used to build local-only resume and next-up shelves. */
    fun statesForServer(serverId: String): List<PlaybackStateRecord> =
        synchronized(lock) {
            documents
                .asSequence()
                .map { it.document.state }
                .filter {
                    it.profileId == activeProfileId && it.sourceBindings()[serverId].orEmpty().isNotEmpty()
                }.flatMap { state ->
                    state.sourceBindings()[serverId].orEmpty().asSequence().map { item ->
                        state.copy(serverId = serverId, serverItemId = item)
                    }
                }.sortedByDescending(PlaybackStateRecord::lastPlayedAtEpochMs)
                .toList()
        }

    /**
     * Seeds one Emby/Jellyfin value when this device has never recorded the item.
     * Existing local state always wins, and imported values are clean so a pull cannot be echoed
     * back to Yfuse cloud as if it were a new local playback mutation.
     *
     * The record is dated when the server says the item was last played ([lastPlayedAtEpochMs]),
     * or as the oldest entry when it does not know. Stamping the pull's own time made every
     * imported item newer than everything played here: the 512-record trim then evicted real
     * local progress, and 继续观看 followed the snapshot's ID order instead of when things were
     * watched. Once the store is full, an item older than everything it keeps is not imported.
     */
    fun seedServerProgressIfAbsent(
        serverId: String,
        itemId: String,
        positionMs: Long,
        played: Boolean,
        lastPlayedAtEpochMs: Long? = null,
        durationMs: Long = 0L,
    ): Boolean =
        synchronized(lock) {
            seedServerProgressLocked(
                serverId,
                ServerProgressInput(itemId, positionMs, played, lastPlayedAtEpochMs, durationMs),
                pull = null,
            )
        }

    private fun seedServerProgressLocked(
        serverId: String,
        input: ServerProgressInput,
        pull: ServerPullIndex?,
    ): Boolean {
        val itemId = input.itemId
        if (activeProfileId != com.yfuse.core.personal.DEFAULT_PERSONAL_PROFILE) return false
        if (serverId.isBlank() || itemId.isBlank()) return false
        val normalizedPosition = input.positionMs.coerceAtLeast(0L)
        if (!input.played && normalizedPosition == 0L) return false
        val alreadyLocal =
            if (pull != null) {
                pull.positionOf(itemId) >= 0
            } else {
                documents.any {
                    it.document.state.profileId == activeProfileId &&
                        it.document.state.matchesSource(serverId, itemId)
                }
            }
        if (alreadyLocal) return false
        val playedAt = input.lastPlayedAtEpochMs?.takeIf { it > 0L } ?: 0L
        if (documents.size >= MAX_LOCAL_DOCUMENTS &&
            playedAt <= (pull?.oldestPlayedAt() ?: documents.minOf { it.document.state.lastPlayedAtEpochMs })
        ) {
            return false
        }
        val state =
            PlaybackStateRecord(
                profileId = activeProfileId,
                mediaKey = "emby:$itemId",
                positionMs = normalizedPosition,
                durationMs = input.durationMs.coerceAtLeast(0L),
                played = input.played,
                lastPlayedAtEpochMs = playedAt,
                deviceId = deviceId,
                serverId = serverId,
                serverItemId = itemId,
                revision = 1L,
                mutationKind =
                    if (input.played) {
                        PlaybackMutationKind.AutoFinished
                    } else {
                        PlaybackMutationKind.AutoProgress
                    },
            )
        replaceLocked(
            index = -1,
            value =
                StoredPlaybackDocument(
                    document = PlaybackSyncDocument(state = state),
                    dirty = false,
                    mutationId = newId(SERVER_SEED_MUTATION),
                ),
        )
        pull?.appended(documents.lastIndex)
        return true
    }

    /**
     * Takes the media server's progress for an item as the truth wherever this device has
     * nothing unsent of its own, and the server saw a later playback than the one recorded here.
     *
     * An imported mirror follows the server unless a dated snapshot would regress. A record written by a
     * playback — on this device, or another Yfuse device through the cloud — is replaced only when
     * the server's [lastPlayedAtEpochMs] is later (an episode watched on the television). The
     * server's copy of *this* playback is not newer: Jellyfin turns an item shorter than
     * MinResumeDurationSeconds (300 s by default) into "played, position 0" once a progress
     * report passes 5%, so taking it erased the resume point of every 短剧 episode left halfway.
     * Without a server timestamp, a snapshot cannot prove that it is newer than local playback.
     * Keep the local record even after upload acknowledgement; acknowledgement is not freshness.
     *
     * A dirty record is a local playback the server has not received yet; it stays, and the
     * outbox delivers it. Imported values are clean, so a pull is never echoed back to the cloud
     * as a fresh local mutation. Returns true when anything changed.
     */
    fun absorbServerProgress(
        serverId: String,
        itemId: String,
        positionMs: Long,
        played: Boolean,
        lastPlayedAtEpochMs: Long? = null,
        durationMs: Long = 0L,
    ): Boolean =
        synchronized(lock) {
            absorbServerProgressLocked(
                serverId,
                ServerProgressInput(itemId, positionMs, played, lastPlayedAtEpochMs, durationMs),
                pull = null,
            )
        }

    private fun absorbServerProgressLocked(
        serverId: String,
        input: ServerProgressInput,
        pull: ServerPullIndex?,
    ): Boolean {
        val itemId = input.itemId
        if (activeProfileId != com.yfuse.core.personal.DEFAULT_PERSONAL_PROFILE) return false
        if (serverId.isBlank() || itemId.isBlank()) return false
        val index =
            pull?.positionOf(itemId) ?: documents.indexOfLast {
                it.document.state.profileId == activeProfileId &&
                    it.document.state.matchesSource(serverId, itemId)
            }
        if (index < 0) return seedServerProgressLocked(serverId, input, pull)
        val stored = documents[index]
        if (stored.dirty) return false
        val normalizedPosition = input.positionMs.coerceAtLeast(0L)
        val current = stored.document.state
        val serverPlayedAt = input.lastPlayedAtEpochMs?.takeIf { it > 0L }
        // Older versions could relabel a locally watched record as server-only after a pull.
        // Session history still proves its local provenance; preserve that freshness boundary.
        val imported = stored.mutationId.startsWith(SERVER_MUTATION_PREFIX) && stored.document.history.isEmpty()
        if (imported) {
            // A mirror with no date can follow an undated server. Once dated, never move
            // its watermark backwards. A later rewatch can legitimately move the position back.
            if ((serverPlayedAt ?: 0L) < current.lastPlayedAtEpochMs) return false
        } else {
            val serverSawLaterPlayback =
                if (serverPlayedAt != null) {
                    serverPlayedAt > current.lastPlayedAtEpochMs + SERVER_CLOCK_TOLERANCE_MS
                } else {
                    false
                }
            if (!serverSawLaterPlayback) return false
        }
        val duration = input.durationMs.takeIf { it > 0L } ?: current.durationMs
        val valuesChanged =
            current.positionMs != normalizedPosition || current.played != input.played || current.durationMs != duration
        // Advance the freshness watermark even if a newer playback happens to stop at the same position.
        val dateHealed = serverPlayedAt != null && serverPlayedAt != current.lastPlayedAtEpochMs
        if (!valuesChanged && !dateHealed) return false
        val state =
            current.copy(
                positionMs = normalizedPosition,
                played = input.played,
                durationMs = duration,
                lastPlayedAtEpochMs =
                    serverPlayedAt ?: if (imported) current.lastPlayedAtEpochMs else nowEpochMs(),
                revision = current.revision + 1L,
                mutationKind =
                    if (input.played) {
                        PlaybackMutationKind.AutoFinished
                    } else {
                        PlaybackMutationKind.AutoProgress
                    },
            )
        replaceLocked(
            index = index,
            value =
                stored.copy(
                    document = stored.document.copy(state = state),
                    dirty = false,
                    // A dated pull does not turn previously local state into an unprotected import.
                    mutationId = newId(if (imported) SERVER_ABSORB_MUTATION else DATED_SERVER_ABSORB_MUTATION),
                ),
        )
        pull?.replaced(stored, index)
        return true
    }

    data class ServerProgressInput(
        val itemId: String,
        val positionMs: Long,
        val played: Boolean,
        /** When the server says the item was last played; null when it does not say. */
        val lastPlayedAtEpochMs: Long? = null,
        val durationMs: Long = 0L,
    )

    /** One complete server pull sorts/serializes once, under the same account/profile lock. */
    fun absorbServerProgressBatch(
        serverId: String,
        progress: List<ServerProgressInput>,
        expectedScopeToken: String,
    ) = synchronized(lock) {
        if (scopeToken != expectedScopeToken) return@synchronized
        batchingServerProgress = true
        serverProgressBatchChanged = false
        try {
            val pull = ServerPullIndex(serverId)
            progress.forEach { item -> absorbServerProgressLocked(serverId, item, pull) }
        } finally {
            batchingServerProgress = false
            if (serverProgressBatchChanged) trimAndPersistDocumentsLocked()
            serverProgressBatchChanged = false
        }
    }

    fun pending(limit: Int = 64): List<StoredPlaybackDocument> =
        synchronized(lock) {
            documents.filter(StoredPlaybackDocument::dirty).take(limit.coerceIn(1, 128))
        }

    fun updatePlayback(
        mediaKey: String,
        aliases: List<String>,
        positionMs: Long,
        durationMs: Long,
        played: Boolean,
        sessionId: String?,
        serverId: String?,
        serverItemId: String?,
        mutationKind: PlaybackMutationKind,
        trigger: PlaybackSyncTrigger,
    ): StoredPlaybackDocument =
        synchronized(lock) {
            val now = nowEpochMs()
            val index = findIndexLocked(mediaKey, aliases, serverId)
            val existing = documents.getOrNull(index)
            if (existing != null &&
                sessionEpochs.isStale(
                    activeProfileId,
                    existing.document.state.mediaKey,
                    sessionId,
                    existing.document.state.progressEpoch,
                )
            ) {
                return@synchronized existing
            }
            val startsNewGeneration =
                trigger == PlaybackSyncTrigger.Started &&
                    positionMs.coerceAtLeast(0L) <= NEW_GENERATION_START_WINDOW_MS &&
                    (
                        existing?.document?.state?.played == true ||
                            existing
                                ?.document
                                ?.state
                                ?.mutationKind
                                ?.isManual == true
                    )
            val state =
                buildState(existing?.document?.state, mediaKey, aliases, now) { base ->
                    base.copy(
                        positionMs = positionMs.coerceAtLeast(0L),
                        durationMs = durationMs.coerceAtLeast(0L),
                        played = played,
                        progressEpoch =
                            if (startsNewGeneration) {
                                nextProgressEpoch(base.progressEpoch)
                            } else {
                                base.progressEpoch
                            },
                        sessionId = sessionId?.takeIf(String::isNotBlank),
                        // Playback names the server it runs on; it never inherits an earlier one.
                        serverId = serverId?.takeIf(String::isNotBlank),
                        serverItemId = serverItemId?.takeIf(String::isNotBlank),
                        mutationKind = mutationKind,
                    )
                }
            sessionEpochs.remember(state)
            val history = updateHistory(existing?.document?.history.orEmpty(), state, trigger, now)
            val stored = locallyMutatedLocked(existing, state, history)
            // The ten-second tick of an existing record is the one write that may wait; a new
            // record, and every trigger that can be the last of a session, is written through.
            replaceLocked(index, stored, deferrable = trigger == PlaybackSyncTrigger.Periodic && index >= 0)
            stored
        }

    fun updatePreference(
        mediaKey: String,
        aliases: List<String> = emptyList(),
        serverId: String? = null,
        transform: (PlaybackTrackPreference?) -> PlaybackTrackPreference,
    ): StoredPlaybackDocument? =
        synchronized(lock) {
            val index = findIndexLocked(mediaKey, aliases, serverId)
            val existing = documents.getOrNull(index) ?: return@synchronized null
            val preference = transform(existing.document.preference).copy(updatedAtEpochMs = nowEpochMs())
            val stored =
                existing.copy(
                    document = existing.document.copy(preference = preference),
                    dirty = true,
                    mutationId = newId("mutation"),
                )
            replaceLocked(index, stored)
            stored
        }

    fun markRestarted(
        mediaKey: String,
        aliases: List<String> = emptyList(),
        serverId: String? = null,
        serverItemId: String? = null,
    ): StoredPlaybackDocument =
        synchronized(lock) {
            val index = findIndexLocked(mediaKey, aliases, serverId)
            val existing = documents.getOrNull(index)
            val state =
                buildState(existing?.document?.state, mediaKey, aliases, nowEpochMs()) { base ->
                    base.copy(
                        positionMs = 0L,
                        played = false,
                        progressEpoch = nextProgressEpoch(base.progressEpoch),
                        sessionId = null,
                        serverId = serverId ?: base.serverId,
                        serverItemId = serverItemId ?: base.serverItemId,
                        // Keep the v1 enum closed for rolling-upgrade compatibility. The generation and
                        // zero position carry restart semantics for newer clients.
                        mutationKind = PlaybackMutationKind.AutoProgress,
                    )
                }
            val stored = locallyMutatedLocked(existing, state, existing?.document?.history.orEmpty())
            replaceLocked(index, stored)
            stored
        }

    fun markManual(
        mediaKey: String,
        aliases: List<String> = emptyList(),
        watched: Boolean,
        serverId: String? = null,
        serverItemId: String? = null,
    ): StoredPlaybackDocument =
        synchronized(lock) {
            val index = findIndexLocked(mediaKey, aliases, serverId)
            val existing = documents.getOrNull(index)
            val state =
                buildState(existing?.document?.state, mediaKey, aliases, nowEpochMs()) { base ->
                    base.copy(
                        positionMs = if (watched) maxOf(base.positionMs, base.durationMs) else 0L,
                        played = watched,
                        progressEpoch = nextProgressEpoch(base.progressEpoch),
                        serverId = serverId ?: base.serverId,
                        serverItemId = serverItemId ?: base.serverItemId,
                        mutationKind =
                            if (watched) PlaybackMutationKind.ManualWatched else PlaybackMutationKind.ManualUnwatched,
                    )
                }
            val stored = locallyMutatedLocked(existing, state, existing?.document?.history.orEmpty())
            replaceLocked(index, stored)
            stored
        }

    data class RemoteApplyResult(
        val document: PlaybackSyncDocument,
        val changedLocal: Boolean,
        val needsUpload: Boolean,
    )

    /**
     * [deferPersist] is for a caller applying a whole pulled page: it must [flush] before it
     * advances the cursor, or a crash would skip the unsaved documents for good.
     */
    fun applyRemote(
        remote: PlaybackSyncDocument,
        entityKey: String,
        cursor: Long,
        deferPersist: Boolean = false,
    ): RemoteApplyResult =
        synchronized(lock) {
            val index =
                findIndexLocked(
                    remote.state.mediaKey,
                    remote.state.aliases,
                    remote.state.serverId,
                    remote.state.profileId,
                )
            val existing = documents.getOrNull(index)
            if (existing == null) {
                val stored =
                    StoredPlaybackDocument(
                        document = remote,
                        remoteCursors = mapOf(entityKey to cursor),
                        dirty = false,
                        mutationId = newId("remote"),
                    )
                replaceLocked(-1, stored, deferrable = deferPersist)
                return@synchronized RemoteApplyResult(remote, changedLocal = true, needsUpload = false)
            }
            if (cursor < (existing.remoteCursors[entityKey] ?: 0L)) {
                return@synchronized RemoteApplyResult(
                    existing.document,
                    changedLocal = false,
                    needsUpload = existing.dirty,
                )
            }
            val localMediaKey = existing.document.state.mediaKey
            val mergedRaw = PlaybackConflictResolver.merge(existing.document, remote)
            val merged =
                mergedRaw.copy(
                    state =
                        mergedRaw.state.copy(
                            mediaKey = localMediaKey,
                            aliases =
                                (mergedRaw.state.aliases + mergedRaw.state.mediaKey)
                                    .normalizedAliases(localMediaKey),
                        ),
                )
            val changedLocal = merged != existing.document
            val needsUpload = existing.dirty || (changedLocal && merged != remote)
            val stored =
                existing.copy(
                    document = merged,
                    remoteCursors = existing.remoteCursors + (entityKey to cursor),
                    dirty = needsUpload,
                    // A merged document is a different write, even if an earlier mutation is in flight.
                    mutationId = if (changedLocal && needsUpload) newId("mutation") else existing.mutationId,
                )
            replaceLocked(index, stored, deferrable = deferPersist)
            RemoteApplyResult(merged, changedLocal, needsUpload)
        }

    /** Reset only the rejected write's cursor; a late response must not undo a newer merge. */
    fun resetMissingRemoteCursor(
        expected: StoredPlaybackDocument,
        entityKey: String,
        baseCursor: Long,
    ): Boolean =
        synchronized(lock) {
            if (baseCursor <= 0L) return@synchronized false
            val state = expected.document.state
            val index = findIndexLocked(state.mediaKey, state.aliases, state.serverId, state.profileId)
            val existing = documents.getOrNull(index) ?: return@synchronized false
            if (!existing.dirty ||
                existing.mutationId != expected.mutationId ||
                existing.remoteCursors[entityKey] != baseCursor
            ) {
                return@synchronized false
            }
            replaceLocked(index, existing.copy(remoteCursors = existing.remoteCursors - entityKey))
            true
        }

    fun markUploaded(
        mediaKey: String,
        aliases: List<String>,
        serverId: String? = null,
        entityKey: String,
        mutationId: String,
        cursor: Long,
        profileId: String = activeProfileId,
    ) = synchronized(lock) {
        val index = findIndexLocked(mediaKey, aliases, serverId, profileId)
        val existing = documents.getOrNull(index) ?: return@synchronized
        if (existing.mutationId != mutationId || cursor < (existing.remoteCursors[entityKey] ?: 0L)) return@synchronized
        // Losing an acknowledgement only re-sends a mutation the cloud already holds, and it
        // follows every debounced progress push - writing it through would undo the coalescing.
        replaceLocked(
            index,
            existing.copy(
                remoteCursors = existing.remoteCursors + (entityKey to cursor),
                dirty = false,
            ),
            deferrable = true,
        )
    }

    /**
     * Writes coalesced progress now. For the moments the process may go away without another
     * playback event: the app leaving the foreground, or a caller that needs the settings
     * value itself to be current.
     */
    fun flush() =
        synchronized(lock) {
            if (documentsUnsaved) persistLocked()
            if (appliesUnsaved) persistServerAppliesLocked()
        }

    /**
     * The record a local mutation produces. Everything a mutation does not name is carried over
     * from [previous]; the identity, clock, device and revision are derived the same way for
     * all of them, and [overrides] states only what this particular mutation changes.
     */
    private fun buildState(
        previous: PlaybackStateRecord?,
        mediaKey: String,
        aliases: List<String>,
        now: Long,
        overrides: (base: PlaybackStateRecord) -> PlaybackStateRecord,
    ): PlaybackStateRecord {
        val canonicalMediaKey = previous?.mediaKey?.takeIf(String::isNotBlank) ?: mediaKey
        val localMonotonicFloor =
            documents
                .asSequence()
                .map { it.document.state.lastPlayedAtEpochMs }
                .filter { it <= now + 10_000L }
                .maxOrNull()
                ?: -1L
        val timestampFloor = maxOf(localMonotonicFloor, previous?.lastPlayedAtEpochMs ?: -1L)
        return PlaybackStateRecord(
            profileId = activeProfileId,
            mediaKey = canonicalMediaKey,
            aliases =
                (previous?.aliases.orEmpty() + aliases + mediaKey + previous?.mediaKey.orEmpty())
                    .normalizedAliases(canonicalMediaKey),
            positionMs = previous?.positionMs ?: 0L,
            durationMs = previous?.durationMs ?: 0L,
            played = previous?.played ?: false,
            lastPlayedAtEpochMs =
                maxOf(
                    now,
                    when {
                        timestampFloor == Long.MAX_VALUE -> timestampFloor
                        timestampFloor >= 0L -> timestampFloor + 1L
                        else -> now
                    },
                ),
            progressEpoch = previous?.progressEpoch ?: 0L,
            deviceId = deviceId,
            sessionId = previous?.sessionId,
            serverId = previous?.serverId,
            serverItemId = previous?.serverItemId,
            serverItems = previous?.sourceBindings().orEmpty(),
            revision = (previous?.revision ?: 0L) + 1L,
        ).let(overrides).let { it.copy(serverItems = it.sourceBindings()) }
    }

    /** Every other name a title is known by, without blanks, repeats or its canonical key. */
    private fun List<String>.normalizedAliases(canonicalMediaKey: String): List<String> =
        asSequence()
            .filter(String::isNotBlank)
            .filterNot { it == canonicalMediaKey }
            .distinct()
            .take(MAX_ALIASES)
            .toList()

    private fun locallyMutatedLocked(
        existing: StoredPlaybackDocument?,
        state: PlaybackStateRecord,
        history: List<PlaybackHistoryEntry>,
    ): StoredPlaybackDocument =
        StoredPlaybackDocument(
            document =
                PlaybackSyncDocument(
                    state = state,
                    preference = existing?.document?.preference,
                    history = history,
                ),
            remoteCursors = existing?.remoteCursors.orEmpty(),
            dirty = true,
            mutationId = newId("mutation"),
        )

    private fun updateHistory(
        current: List<PlaybackHistoryEntry>,
        state: PlaybackStateRecord,
        trigger: PlaybackSyncTrigger,
        now: Long,
    ): List<PlaybackHistoryEntry> {
        val session = state.sessionId ?: return current
        val index = current.indexOfLast { it.sessionId == session }
        val existing = current.getOrNull(index)
        val updated =
            when {
                existing == null ->
                    PlaybackHistoryEntry(
                        sessionId = session,
                        startedAtEpochMs = now,
                        endedAtEpochMs = now.takeIf { trigger in TERMINAL_TRIGGERS },
                        updatedAtEpochMs = now,
                        startPositionMs = state.positionMs,
                        endPositionMs = state.positionMs,
                        deviceId = state.deviceId,
                        serverId = state.serverId,
                    )
                else ->
                    existing.copy(
                        endedAtEpochMs = now.takeIf { trigger in TERMINAL_TRIGGERS } ?: existing.endedAtEpochMs,
                        endPositionMs = state.positionMs,
                        updatedAtEpochMs = maxOf(now, existing.updatedAtEpochMs + 1L),
                    )
            }
        return (current.filterNot { it.sessionId == session } + updated)
            .sortedBy(PlaybackHistoryEntry::startedAtEpochMs)
            .takeLast(PlaybackConflictResolver.MAX_HISTORY_PER_MEDIA)
    }

    private fun findIndexLocked(
        mediaKey: String,
        aliases: List<String>,
        serverId: String?,
        profileId: String = activeProfileId,
    ): Int {
        val candidates = (aliases + mediaKey).filter(String::isNotBlank).toSet()
        if (candidates.isEmpty()) return -1
        val portableIdentity = candidates.any { !isServerScopedKey(it) }
        if (!portableIdentity && serverId.isNullOrBlank()) return -1
        return documents.indices
            .filter { index ->
                val stored = documents[index]
                val state = stored.document.state
                val identityMatches =
                    state.mediaKey in candidates || state.aliases.any(candidates::contains)
                state.profileId == profileId && identityMatches && (portableIdentity || state.serverId == serverId)
            }.reduceOrNull { selected, candidate ->
                if (PlaybackConflictResolver.chooseState(
                        documents[selected].document.state,
                        documents[candidate].document.state,
                    ) ==
                    documents[candidate].document.state
                ) {
                    candidate
                } else {
                    selected
                }
            } ?: -1
    }

    /**
     * One server pull's view of [documents]: where each of the server's items sits, and how many
     * documents carry each played-at time. A pull names every played item on the server, often
     * thousands, and scanning every document for each of them held [lock] for seconds. Valid only
     * while [batchingServerProgress] keeps [replaceLocked] from trimming and reordering the list.
     */
    private inner class ServerPullIndex(
        private val serverId: String,
    ) {
        private val positions = HashMap<String, Int>()
        private val playedAtCounts = TreeMap<Long, Int>()

        init {
            documents.indices.forEach(::appended)
        }

        /** Like indexOfLast: of two documents for one item, the later one. */
        fun positionOf(itemId: String): Int = positions[itemId] ?: -1

        fun oldestPlayedAt(): Long = playedAtCounts.firstKey()

        fun appended(position: Int) {
            val state = documents[position].document.state
            if (state.profileId == activeProfileId) {
                state.sourceBindings()[serverId].orEmpty().forEach { positions[it] = position }
            }
            playedAtCounts.merge(state.lastPlayedAtEpochMs, 1, Int::plus)
        }

        fun replaced(
            previous: StoredPlaybackDocument,
            position: Int,
        ) {
            val before = previous.document.state.lastPlayedAtEpochMs
            val remaining = playedAtCounts.getValue(before) - 1
            if (remaining == 0) playedAtCounts.remove(before) else playedAtCounts[before] = remaining
            playedAtCounts.merge(documents[position].document.state.lastPlayedAtEpochMs, 1, Int::plus)
        }
    }

    /**
     * [deferrable] marks a write whose loss costs at most [DEFERRED_PERSIST_MAX_AGE_MS] of
     * progress. Persisting is a full re-serialization of up to [MAX_LOCAL_DOCUMENTS] documents
     * - hundreds of KB for a long-time user - and used to run on every ten-second tick. Such
     * writes now only mark the list unsaved; the next written-through mutation (pause, seek,
     * stop, background, completion, anything manual or remote), [flush], or the age limit
     * carries them to disk. In-memory reads are unaffected either way.
     */
    private fun replaceLocked(
        index: Int,
        value: StoredPlaybackDocument,
        deferrable: Boolean = false,
        notifyChanges: Boolean = true,
    ) {
        val previousState = documents.getOrNull(index)?.document?.state
        if (previousState != null && previousState != value.document.state) {
            var changed = false
            serverApplies =
                serverApplies
                    .map { task ->
                        if (task.document.state == previousState) {
                            changed = true
                            task.copy(
                                id = newId("server-apply"),
                                document = value.document,
                                forceApply =
                                    task.forceApply ||
                                        previousState.positionMs != value.document.state.positionMs ||
                                        previousState.played != value.document.state.played ||
                                        previousState.progressEpoch != value.document.state.progressEpoch,
                                attemptCount = 0,
                            )
                        } else {
                            task
                        }
                    }.toMutableList()
            if (changed) persistServerAppliesLocked()
        }
        if (index >= 0) documents[index] = value else documents += value
        if (batchingServerProgress) {
            serverProgressBatchChanged = true
            return
        }
        trimDocumentsLocked()
        if (notifyChanges) publishChangeLocked()
        if (deferrable && !deferredPersistOverdueLocked()) {
            documentsUnsaved = true
            return
        }
        persistLocked()
    }

    private fun deferredPersistOverdueLocked(): Boolean {
        val last = lastDocumentsPersistAtEpochMs
        if (last == Long.MIN_VALUE) return true
        // A clock that moved backwards counts as overdue rather than postponing the write.
        return nowEpochMs() - last !in 0L until DEFERRED_PERSIST_MAX_AGE_MS
    }

    private fun publishChangeLocked() {
        mutableChanges.value += 1L
    }

    private fun trimAndPersistDocumentsLocked() {
        trimDocumentsLocked()
        publishChangeLocked()
        persistLocked()
    }

    private fun trimDocumentsLocked() {
        documents =
            documents
                .sortedWith(
                    compareBy<StoredPlaybackDocument> { it.dirty }
                        .thenBy { it.document.state.lastPlayedAtEpochMs },
                ).takeLast(MAX_LOCAL_DOCUMENTS)
                .toMutableList()
    }

    private fun isServerScopedKey(key: String): Boolean =
        key.startsWith("emby:", ignoreCase = true) || key.startsWith("plex:", ignoreCase = true)

    private fun persistLocked() {
        runCatching {
            documentStorage.write(documents)
            documentsUnsaved = false
            lastDocumentsPersistAtEpochMs = nowEpochMs()
        }.onFailure { error ->
            // Still unsaved: the next write-through or flush tries again.
            documentsUnsaved = true
            AppLog.error(
                category = "playback.sync",
                event = "local_persist_failed",
                message = "Cross-platform playback state could not be persisted",
                throwable = error,
            )
        }
    }

    private fun persistServerAppliesLocked() {
        runCatching {
            if (serverApplies.isEmpty()) {
                applyStorage.clear()
            } else {
                applyStorage.write(serverApplies)
            }
            appliesUnsaved = false
        }.onFailure { error ->
            appliesUnsaved = true
            AppLog.error(
                category = "playback.sync",
                event = "server_apply_persist_failed",
                message = "Cloud-to-server playback operations could not be persisted",
                throwable = error,
            )
        }
    }

    private fun loadDocuments(): List<StoredPlaybackDocument> =
        runCatching { documentStorage.read() }.getOrElse {
            // The write-back queue is independently recoverable. Never erase it for a bad snapshot.
            settings.putLong(KEY_CURSOR, 0L)
            AppLog.warning(
                category = "playback.sync",
                event = "local_documents_unreadable",
                message = "Local playback state could not be read. Cloud replay was requested",
                attributes = mapOf("reason" to "invalid"),
            )
            emptyList()
        }

    private fun loadServerApplies(): List<PendingPlaybackServerApply> =
        runCatching { applyStorage.read() }
            .onFailure {
                AppLog.warning(
                    category = "playback.sync",
                    event = "server_applies_unreadable",
                    message = "Playback write-back queue could not be read",
                    attributes = mapOf("reason" to "invalid"),
                )
            }.getOrDefault(emptyList())
            .filter { it.id.isNotBlank() && it.remainingServerIds.isNotEmpty() }

    private fun nextProgressEpoch(current: Long): Long =
        if (current == Long.MAX_VALUE) Long.MAX_VALUE else current.coerceAtLeast(0L) + 1L

    private fun newId(prefix: String): String =
        "$prefix-${Random.nextLong().toULong().toString(16)}-${nowEpochMs().toString(16)}"

    private companion object {
        const val KEY_DOCUMENTS = "playback.cross_platform.documents.v1"
        const val KEY_CURSOR = "playback.cross_platform.cursor.v1"
        const val KEY_DEVICE_ID = "playback.cross_platform.device.v1"
        const val KEY_ACCOUNT_USER_ID = "playback.cross_platform.account_user.v1"
        const val KEY_SERVER_APPLIES = "playback.cross_platform.server_applies.v1"
        const val KEY_VAULT_KEY_VERSION = "playback.cross_platform.vault_key_version.v1"
        const val FIRST_VAULT_KEY_VERSION = 1
        const val MAX_LOCAL_DOCUMENTS = 512

        /** Mutation-id prefixes of records that only mirror the media server. */
        const val SERVER_MUTATION_PREFIX = "server-"
        const val SERVER_SEED_MUTATION = "server-seed"
        const val SERVER_ABSORB_MUTATION = "server-absorb"
        const val DATED_SERVER_ABSORB_MUTATION = "dated-server-absorb"

        /** A server date within this of the local one is the same playback seen by two clocks. */
        const val SERVER_CLOCK_TOLERANCE_MS = 2 * 60_000L

        const val MAX_ALIASES = 32

        /** The most playback progress a process death can cost; see [replaceLocked]. */
        const val DEFERRED_PERSIST_MAX_AGE_MS = 60_000L
        const val MAX_SERVER_APPLIES = 512
        const val MAX_SERVER_APPLY_BATCH = 32
        const val MAX_SERVER_APPLY_ATTEMPTS = 20
        const val NEW_GENERATION_START_WINDOW_MS = 5_000L
        val TERMINAL_TRIGGERS =
            setOf(
                PlaybackSyncTrigger.Stop,
                PlaybackSyncTrigger.Background,
                PlaybackSyncTrigger.Completed,
            )
    }
}
