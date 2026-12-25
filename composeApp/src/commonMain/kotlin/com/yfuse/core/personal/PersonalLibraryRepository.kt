package com.yfuse.core.personal

import com.russhwolf.settings.Settings
import com.yfuse.core.data.FollowedSeries
import com.yfuse.core.logging.AppLog
import com.yfuse.core.security.VaultCrypto
import com.yfuse.core.security.base64UrlToBytes
import com.yfuse.core.security.toBase64Url
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.random.Random

internal val transientHistoryStamp = PersonalStamp(0, "ducklog")
internal val newGuardianPinLength = 6..12
internal const val MAX_PROFILE_NAME_LENGTH = 40

/** Personal assets belong to an account/profile, independently of the available media servers. */
class PersonalLibraryRepository(
    private val settings: Settings,
    private val crypto: VaultCrypto = VaultCrypto(),
    private val nowEpochMs: () -> Long = { System.currentTimeMillis() },
    /** Time since the device started; it cannot be set, unlike [nowEpochMs]. */
    private val monotonicMs: () -> Long = { System.nanoTime() / 1_000_000L },
) {
    private val lock = Any()
    internal val coordinationLock: Any get() = lock
    private val json =
        Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }
    private val deviceId =
        settings.getStringOrNull(DEVICE_KEY) ?: randomId().also { settings.putString(DEVICE_KEY, it) }
    private var accountId = settings.getStringOrNull(OWNER_KEY).orEmpty()
    private var snapshot = load()
    private var activeId = settings.getStringOrNull(activeKey()).orEmpty().ifBlank { DEFAULT_PERSONAL_PROFILE }
    private var generation = 0L

    /** Playback progress already in [snapshot] but not yet in settings; see [change]. */
    private var progressUnsaved = false
    private var lastPersistAtMs = Long.MIN_VALUE
    private var publishedPin: PersonalPin? = null
    private val observers = mutableListOf<() -> Unit>()
    private val _policy = MutableStateFlow(PersonalAccessPolicy())
    val policy: StateFlow<PersonalAccessPolicy> = _policy.asStateFlow()
    private val _state = MutableStateFlow(PersonalLibraryState())
    val state: StateFlow<PersonalLibraryState> = _state.asStateFlow()
    private val _contentRevision = MutableStateFlow(0L)

    /**
     * Advances on every change another device should see soon: all of them except playback
     * carrying an existing 观看历史 entry forward, which the player reports every 15 seconds.
     */
    val contentRevision: StateFlow<Long> = _contentRevision.asStateFlow()

    // Unlike contentRevision, these are per list and do not echo an incoming service write
    // or a player's periodic resume position back to the service.
    private val mutableListRevisions = MutableStateFlow<Map<PersonalCollection, Long>>(emptyMap())
    internal val listRevisions = mutableListRevisions.asStateFlow()

    private fun listEdited(collection: PersonalCollection) {
        mutableListRevisions.update { it + (collection to ((it[collection] ?: 0L) + 1L)) }
    }

    private val _namespace = MutableStateFlow(storageNamespace)
    val namespace: StateFlow<String> = _namespace.asStateFlow()

    init {
        // Claim each legacy device store once, only for the original owner's adult profile.
        val destination =
            PersonalScopedSettings(settings) { "${accountId.ifEmpty { "anonymous" }}.$DEFAULT_PERSONAL_PROFILE" }
        for (key in listOf("search.recent", "media.smartPlaylists.v1", "playback.bookmarks.v1")) {
            val prior = settings.getStringOrNull(key) ?: continue
            if (destination.getStringOrNull(key) == null) destination.putString(key, prior)
            if (destination.getStringOrNull(key) == prior) settings.remove(key)
        }
        publish()
    }

    val scopeToken: String get() = synchronized(lock) { "$accountId:$activeId:$generation" }
    internal val accountOwnerId: String get() = synchronized(lock) { accountId }
    val externalSyncOwner: String get() = synchronized(lock) { "$accountId:$activeId" }
    val activeProfileId: String get() = synchronized(lock) { activeId }
    val storageNamespace: String get() = synchronized(lock) { "${accountId.ifEmpty { "anonymous" }}.$activeId" }

    fun canAccessServer(serverId: String): Boolean = policy.value.allowsServer(serverId)

    fun policyForProfile(profileId: String): PersonalAccessPolicy? =
        synchronized(lock) {
            snapshot.profiles
                .firstOrNull {
                    it.id == profileId && !it.deleted
                }?.let { PersonalAccessPolicy(it.id, it.child, it.serverIds) }
        }

    internal fun profileRemovalCount(profileId: String): Int? =
        synchronized(lock) {
            if (policy.value.child ||
                profileId == activeId ||
                profileId == DEFAULT_PERSONAL_PROFILE ||
                snapshot.profiles.none { it.id == profileId && !it.deleted }
            ) {
                return@synchronized null
            }

            val entries = visibleEntries(profileId).size
            val follows =
                snapshot.follows.filter { it.profileId == profileId }.groupBy { it.identity }.values.count { versions ->
                    !versions.maxWith(compareBy<PersonalFollow> { it.stamp }.thenBy { it.deleted }).deleted
                }
            entries + follows
        }

    fun requireServerManagement() {
        check(policy.value.canManageServers) { "请先使用家长 PIN 切换到成人资料" }
    }

    /** Observers are application-owned and run synchronously, before a switch returns. */
    fun observeChanges(observer: () -> Unit) {
        synchronized(lock) {
            observers += observer
            observer()
        }
    }

    fun bindAccount(userId: String?) =
        synchronized(lock) {
            val next = userId.orEmpty()
            if (next == accountId) return@synchronized
            // Session expiry must not be a way out of an active child profile.
            if (next.isEmpty() && policy.value.child) return@synchronized
            val adopting = accountId.isEmpty() && next.isNotEmpty() && settings.getStringOrNull(dataKey(next)) == null
            // The departing account's held-back progress belongs under its own key.
            if (progressUnsaved) persist(snapshot)
            if (adopting) {
                // Match adoption of the anonymous personal snapshot. Never migrate a signed-in account twice.
                for (profile in snapshot.profiles.filterNot { it.deleted }) {
                    val source = PersonalScopedSettings(settings) { "anonymous.${profile.id}" }
                    val target = PersonalScopedSettings(settings) { "$next.${profile.id}" }
                    val keysToMigrate =
                        listOf("search.recent", "media.smartPlaylists.v1", "playback.bookmarks.v1") +
                            source.keys.filter { it.startsWith("viewing.session.") }
                    for (key in keysToMigrate) {
                        val saved = source.getStringOrNull(key) ?: continue
                        if (target.getStringOrNull(key) == null) target.putString(key, saved)
                        if (target.getStringOrNull(key) == saved) source.remove(key)
                    }
                }
            }
            accountId = next
            settings.putString(OWNER_KEY, accountId)
            snapshot = if (adopting) snapshot else load()
            activeId = settings.getStringOrNull(activeKey()).orEmpty().ifBlank { DEFAULT_PERSONAL_PROFILE }
            generation++
            _state.value = PersonalLibraryState()
            if (adopting) persist(snapshot)
            publish()
        }

    fun snapshot(): PersonalSnapshot = synchronized(lock) { json.decodeFromString(json.encodeToString(snapshot)) }

    fun mergeRemote(remote: PersonalSnapshot) =
        synchronized(lock) {
            val previous = snapshot.entries
            val merged = mergePersonalSnapshots(snapshot, remote)
            persist(merged)
            snapshot = merged
            publish(pending = merged != remote)
            for (collection in PersonalCollection.entries) {
                fun relevant(entry: PersonalEntry) =
                    entry.profileId == activeId &&
                        entry.collection == collection &&
                        (collection != PersonalCollection.History || entry.completed)
                if (previous.filter(::relevant) != merged.entries.filter(::relevant)) listEdited(collection)
            }
        }

    fun beginSync() {
        _state.update { it.copy(syncing = true, error = null) }
    }

    fun finishSync(
        sent: PersonalSnapshot,
        epochMs: Long,
    ) = synchronized(lock) {
        val pending = snapshot != sent
        settings.putBoolean(pendingKey(), pending)
        settings.putLong(lastSyncKey(), epochMs)
        _state.update { it.copy(syncing = false, pendingSync = pending, lastSyncedAtEpochMs = epochMs, error = null) }
    }

    fun failSync(message: String) {
        _state.update { it.copy(syncing = false, error = message) }
    }

    suspend fun setGuardianPin(
        pin: CharArray,
        currentPin: CharArray = charArrayOf(),
    ): Result<Unit> =
        withContext(Dispatchers.Default) {
            runCatching {
                val token = scopeToken
                // Four digits fell to a patient child in an afternoon; existing short PINs still open.
                require(pin.size in newGuardianPinLength && pin.all(Char::isDigit)) {
                    "PIN 需为 ${newGuardianPinLength.first}–${newGuardianPinLength.last} 位数字"
                }
                verifyGuardian(currentPin, required = synchronized(lock) { snapshot.guardianPin != null })
                val salt = crypto.generateVaultKey().copyOf(16)
                val hash = crypto.deriveRecoveryKey(pin, salt, VaultCrypto.MIN_PBKDF2_ITERATIONS)
                try {
                    synchronized(lock) {
                        check(token == scopeToken) { "资料已切换，请重试" }
                        change(
                            snapshot.copy(
                                guardianPin = PersonalPin(salt.toBase64Url(), hash.toBase64Url(), nextStamp()),
                            ),
                        )
                    }
                } finally {
                    salt.fill(0)
                    hash.fill(0)
                }
            }.also {
                pin.fill('\u0000')
                currentPin.fill('\u0000')
            }
        }

    suspend fun saveProfile(
        id: String? = null,
        name: String,
        child: Boolean,
        serverIds: Set<String>,
        pin: CharArray = charArrayOf(),
    ): Result<Unit> =
        withContext(Dispatchers.Default) {
            runCatching {
                val token = scopeToken
                verifyGuardian(pin, required = policy.value.child)
                synchronized(lock) {
                    check(token == scopeToken) { "资料已切换，请重试" }
                    require(name.trim().length in 1..MAX_PROFILE_NAME_LENGTH) { "资料名称需为 1–$MAX_PROFILE_NAME_LENGTH 个字" }
                    require(!child || snapshot.guardianPin != null) { "请先设置家长 PIN" }
                    require(id != DEFAULT_PERSONAL_PROFILE || !child) { "主要资料必须是成人资料" }
                    require(id == null || snapshot.profiles.any { it.id == id && !it.deleted }) { "资料不存在" }
                    val profile = PersonalProfile(id ?: randomId(), name.trim(), child, serverIds.toSet(), nextStamp())
                    change(snapshot.copy(profiles = snapshot.profiles.filterNot { it.id == profile.id } + profile))
                }
            }.also { pin.fill('\u0000') }
        }

    suspend fun switchProfile(
        id: String,
        pin: CharArray = charArrayOf(),
    ): Result<Unit> =
        withContext(Dispatchers.Default) {
            runCatching {
                val token = scopeToken
                verifyGuardian(pin, required = policy.value.child && id != activeProfileId)
                synchronized(lock) {
                    check(token == scopeToken) { "资料已切换，请重试" }
                    require(snapshot.profiles.any { it.id == id && !it.deleted }) { "资料不存在" }
                    if (id != activeId) {
                        activeId = id
                        generation++
                        settings.putString(activeKey(), id)
                        publish()
                    }
                }
            }.also { pin.fill('\u0000') }
        }

    suspend fun deleteProfile(
        id: String,
        pin: CharArray = charArrayOf(),
    ): Result<Unit> =
        withContext(Dispatchers.Default) {
            runCatching {
                val token = scopeToken
                verifyGuardian(pin, required = policy.value.child)
                synchronized(lock) {
                    check(token == scopeToken) { "资料已切换，请重试" }
                    require(id != DEFAULT_PERSONAL_PROFILE && id != activeId) { "请先切换资料；主要资料不能删除" }
                    val old = snapshot.profiles.firstOrNull { it.id == id } ?: error("资料不存在")
                    change(
                        snapshot.copy(
                            profiles =
                                snapshot.profiles.filterNot { it.id == id } +
                                    old.copy(deleted = true, stamp = nextStamp()),
                        ),
                    )
                }
            }.also { pin.fill('\u0000') }
        }

    fun setFavorite(
        media: PersonalMediaRef,
        enabled: Boolean,
    ) = setEntry(PersonalCollection.Favorite, media, !enabled)

    fun setWatchLater(
        media: PersonalMediaRef,
        enabled: Boolean,
    ) = setEntry(PersonalCollection.WatchLater, media, !enabled)

    fun removeHistory(media: PersonalMediaRef) = setEntry(PersonalCollection.History, media, true)

    /** Include tombstones when reconciling the active profile with a transient remote list. */
    internal fun historyForProjection(): List<PersonalEntry> =
        synchronized(lock) {
            snapshot.entries.filter { it.profileId == activeId && it.collection == PersonalCollection.History }
        }

    /** Only remove the versions shown at confirmation. A new session wins even within the undo window. */
    internal fun removeHistorySnapshot(
        expectedScopeToken: String,
        entries: Map<String, PersonalEntry>,
    ): Boolean =
        synchronized(lock) {
            if (scopeToken != expectedScopeToken || entries.isEmpty()) return@synchronized false
            var removed = 0
            tryMutation {
                val stamp = nextStamp()
                val updated =
                    snapshot.entries.map { entry ->
                        val expected = entries[entry.identity]
                        if (entry.profileId == activeId &&
                            entry.collection == PersonalCollection.History &&
                            !entry.deleted &&
                            expected != null &&
                            expected.stamp == entry.stamp &&
                            expected.watchedAtEpochMs == entry.watchedAtEpochMs
                        ) {
                            removed++
                            entry.copy(deleted = true, stamp = stamp)
                        } else {
                            entry
                        }
                    }
                // A Ducklog-only pause has no persistent entry. Hide it locally without
                // deleting remote history or replacing a new session during the undo window.
                val hidden =
                    entries.values
                        .filter {
                            it.profileId == activeId &&
                                it.collection == PersonalCollection.History &&
                                it.stamp == transientHistoryStamp &&
                                it.media.serverId == null &&
                                findEntry(PersonalCollection.History, it.media) == null
                        }.map { it.copy(deleted = true, stamp = stamp) }
                removed += hidden.size
                if (removed > 0) change(snapshot.copy(entries = updated + hidden))
            } &&
                removed == entries.size
        }

    fun clearHistory() =
        synchronized(lock) {
            tryMutation {
                val stamp = nextStamp()
                change(
                    snapshot.copy(
                        entries =
                            snapshot.entries.map {
                                if (it.profileId == activeId &&
                                    it.collection == PersonalCollection.History &&
                                    !it.deleted
                                ) {
                                    it.copy(deleted = true, stamp = stamp)
                                } else {
                                    it
                                }
                            },
                    ),
                )
            }
        }

    fun recordHistory(
        media: PersonalMediaRef,
        positionMs: Long,
        durationMs: Long,
        completed: Boolean,
        expectedScopeToken: String = scopeToken,
    ) = synchronized(lock) {
        if (expectedScopeToken != scopeToken ||
            media.serverId?.let { !canAccessServer(it) } == true
        ) {
            return@synchronized
        }
        val previous = findEntry(PersonalCollection.History, media)
        val richMedia = if (previous != null && media.title == media.mediaKey) previous.media else media
        val entry =
            PersonalEntry(
                activeId,
                PersonalCollection.History,
                richMedia,
                nextStamp(),
                watchedAtEpochMs = nowEpochMs(),
                positionMs = positionMs.coerceAtLeast(0),
                durationMs = durationMs.coerceAtLeast(0),
                completed = completed,
            )
        val progressOnly = previous != null && !previous.deleted && previous.completed == completed
        tryMutation { putEntry(entry, progressOnly) }
        Unit
    }

    /** Imports never overwrite a local value or tombstone, including an explicit unwatched decision. */
    fun importWatchLater(media: PersonalMediaRef): Boolean =
        synchronized(lock) {
            if (findEntry(PersonalCollection.WatchLater, media) != null) return@synchronized false
            setWatchLater(media, true)
        }

    fun importFavorite(media: PersonalMediaRef): Boolean =
        synchronized(lock) {
            if (findEntry(PersonalCollection.Favorite, media) != null) return@synchronized false
            setFavorite(media, true)
        }

    fun importWatched(
        media: PersonalMediaRef,
        watchedAtEpochMs: Long,
    ): Boolean =
        synchronized(lock) {
            if (findEntry(PersonalCollection.History, media) != null) return@synchronized false
            tryMutation {
                putEntry(
                    PersonalEntry(
                        activeId,
                        PersonalCollection.History,
                        media,
                        nextStamp(),
                        watchedAtEpochMs = watchedAtEpochMs,
                        completed = true,
                    ),
                )
            }
        }

    /** Compare and merge an external library result without overwriting an edit made in flight. */
    fun externalEntryMatches(
        expectedScopeToken: String,
        expected: PersonalEntry,
    ): Boolean =
        synchronized(lock) {
            expectedScopeToken == scopeToken && findEntry(expected.collection, expected.media) == expected
        }

    fun mergeExternalEntry(
        expectedScopeToken: String,
        expected: PersonalEntry?,
        incoming: PersonalEntry,
    ): PersonalEntry =
        synchronized(lock) {
            if (expectedScopeToken != scopeToken) throw CancellationException("Personal profile changed")
            require(incoming.profileId == activeId && !policy.value.child)
            val current = findEntry(incoming.collection, incoming.media)
            check(current == expected) { "同步期间条目已修改，请重试" }
            require(incoming.media.serverId == null || canAccessServer(incoming.media.serverId))
            val replacement = incoming.copy(stamp = nextStamp())
            // Unlike a button callback, sync must propagate persistence/validation failures to its caller.
            putEntry(replacement, fromService = true)
            replacement
        }

    fun followedSeries(): List<FollowedSeries> =
        synchronized(lock) {
            snapshot.follows
                .filter { it.profileId == activeId && !it.deleted }
                .map { it.series }
                .sortedBy { it.title }
        }

    fun replaceFollowedSeries(
        series: List<FollowedSeries>,
        expectedScopeToken: String = scopeToken,
    ): Boolean =
        synchronized(lock) {
            if (expectedScopeToken != scopeToken) return@synchronized false
            tryMutation {
                val previous = snapshot.follows.filter { it.profileId == activeId }.associateBy { it.series.tmdbId }
                val incoming = series.associateBy { it.tmdbId }
                val changed =
                    (previous.keys + incoming.keys).mapNotNull { id ->
                        val old = previous[id]
                        val next = incoming[id]
                        when {
                            next == null && old?.deleted == false -> old.copy(deleted = true, stamp = nextStamp())
                            next != null && (old?.series != next || old?.deleted == true) ->
                                PersonalFollow(
                                    activeId,
                                    next,
                                    nextStamp(),
                                )
                            else -> old
                        }
                    }
                val value = snapshot.copy(follows = snapshot.follows.filterNot { it.profileId == activeId } + changed)
                if (value != snapshot) change(value)
            }
        }

    private fun setEntry(
        collection: PersonalCollection,
        media: PersonalMediaRef,
        deleted: Boolean,
    ): Boolean =
        synchronized(lock) {
            tryMutation {
                require(media.serverId == null || canAccessServer(media.serverId)) { "当前资料不能访问这个服务器用户" }
                val previous = findEntry(collection, media)
                if (previous != null && previous.deleted == deleted) return@tryMutation
                putEntry(
                    PersonalEntry(activeId, collection, media, nextStamp(), deleted, watchedAtEpochMs = nowEpochMs()),
                )
            }
        }

    private fun findEntry(
        collection: PersonalCollection,
        media: PersonalMediaRef,
    ): PersonalEntry? =
        snapshot.entries
            .filter {
                it.profileId == activeId &&
                    it.collection == collection &&
                    it.media.identity == media.identity
            }.maxWithOrNull(compareBy<PersonalEntry> { it.stamp }.thenBy { it.deleted }.thenBy { it.toString() })

    private fun putEntry(
        entry: PersonalEntry,
        progressOnly: Boolean = false,
        fromService: Boolean = false,
    ) {
        change(
            snapshot.copy(entries = snapshot.entries.filterNot { it.identity == entry.identity } + entry),
            progressOnly,
        )
        if (!fromService && !progressOnly && (entry.collection != PersonalCollection.History || entry.completed)) {
            listEdited(entry.collection)
        }
    }

    private suspend fun verifyGuardian(
        pin: CharArray,
        required: Boolean,
    ) {
        if (!required) return
        val owner = synchronized(lock) { accountId }
        val key = "$PIN_ATTEMPTS_PREFIX$owner"
        val now = monotonicMs()
        val waitUntil = pinWaitDeadline(key, now)
        check(now >= waitUntil) { "PIN 尝试过多，请 ${(waitUntil - now + 59_999) / 60_000} 分钟后再试" }
        val stored = synchronized(lock) { snapshot.guardianPin } ?: error("请先设置家长 PIN")
        require(pin.isNotEmpty()) { "请输入家长 PIN" }
        val actual = crypto.deriveRecoveryKey(pin, stored.salt.base64UrlToBytes(), stored.iterations)
        val expected = stored.hash.base64UrlToBytes()
        val matches =
            try {
                var difference = actual.size xor expected.size
                for (i in actual.indices) {
                    difference =
                        difference or (actual[i].toInt() xor expected.getOrElse(i) { 0 }.toInt())
                }
                difference == 0
            } finally {
                actual.fill(0)
                expected.fill(0)
            }
        if (!matches) {
            val count = settings.getInt(key, 0) + 1
            settings.putInt(key, count)
            if (count >= PIN_ATTEMPTS_PER_WAIT) {
                // Each further round of wrong guesses waits twice as long, up to a day.
                val waits = settings.getInt("$key.waits", 0) + 1
                settings.putInt("$key.waits", waits)
                settings.putLong("$key.wait_started", now)
                settings.putLong("$key.wait_ms", pinWaitMs(waits))
                settings.putInt(key, 0)
            }
            error("PIN 不正确")
        }
        listOf(key, "$key.blocked", "$key.waits", "$key.wait_started", "$key.wait_ms").forEach(settings::remove)
    }

    /**
     * When the current wait ends, on [monotonicMs]: a wall-clock deadline let anyone end it by
     * setting the clock forward. A restart resets that clock, so it starts the wait over.
     */
    private fun pinWaitDeadline(
        key: String,
        now: Long,
    ): Long {
        val waitMs = settings.getLong("$key.wait_ms", 0)
        if (waitMs <= 0) return 0
        val started =
            settings.getLong("$key.wait_started", 0).let { recorded ->
                if (now >= recorded) recorded else now.also { settings.putLong("$key.wait_started", it) }
            }
        if (now < started + waitMs) return started + waitMs
        settings.remove("$key.wait_ms")
        settings.remove("$key.wait_started")
        return 0
    }

    private fun nextStamp(): PersonalStamp =
        PersonalStamp(
            (
                snapshot.profiles.map { it.stamp.counter } + snapshot.entries.map { it.stamp.counter } +
                    snapshot.follows.map { it.stamp.counter } + (snapshot.guardianPin?.stamp?.counter ?: 0)
            ).maxOrNull()!!.plus(1),
            deviceId,
        )

    private fun change(
        value: PersonalSnapshot,
        progressOnly: Boolean = false,
    ) {
        // 观看历史 used to stop recording for good once a thousand rows had piled up, because the
        // tombstones of cleared history counted too. Old tombstones and the oldest history now make
        // room; only rows a person curated still have to be tidied by hand.
        val bounded = boundPersonalSnapshot(value, dropLiveCurated = false)
        if (bounded == snapshot) return
        validatePersonalSnapshot(bounded)
        // Playback reports progress every 15 seconds, and each write encodes the whole library.
        // Progress alone reaches settings at most once a minute; [flush], backgrounding and any
        // other change carry the rest.
        if (progressOnly &&
            lastPersistAtMs != Long.MIN_VALUE &&
            monotonicMs() - lastPersistAtMs in 0 until PROGRESS_PERSIST_INTERVAL_MS
        ) {
            progressUnsaved = true
        } else {
            persist(bounded)
        }
        snapshot = bounded
        _state.update { it.copy(error = null) }
        publish(pending = true)
        if (!progressOnly) _contentRevision.value++
    }

    /** Background playback and direct button callbacks keep the last valid snapshot on failure. */
    private fun tryMutation(action: () -> Unit): Boolean =
        try {
            action()
            true
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            _state.update { it.copy(error = error.message ?: "个人数据保存失败，原有记录已保留") }
            false
        }

    private fun visibleEntries(profileId: String): List<PersonalEntry> =
        snapshot.entries
            .filter { it.profileId == profileId }
            .groupBy { it.identity }
            .values
            .map { versions ->
                versions.maxWith(
                    compareBy<PersonalEntry> { it.stamp }.thenBy { it.deleted }.thenBy { it.toString() },
                )
            }.filterNot { it.deleted }

    private fun publish(pending: Boolean = settings.getBoolean(pendingKey(), false)) {
        val profiles = snapshot.profiles.filterNot { it.deleted }
        // Deleting the active profile on another device must not silently unlock the adult profile.
        val active = profiles.firstOrNull { it.id == activeId } ?: PersonalProfile(activeId, "资料已停用", child = true)
        val entries = visibleEntries(activeId)
        settings.putBoolean(pendingKey(), pending)
        val nextPolicy = PersonalAccessPolicy(active.id, active.child, active.serverIds)
        if (_policy.value != nextPolicy || publishedPin != snapshot.guardianPin) generation++
        publishedPin = snapshot.guardianPin
        _namespace.value = storageNamespace
        _policy.value = nextPolicy
        // beginSync and failSync write without the lock, so every write here is a compare-and-set.
        _state.update {
            it.copy(
                activeProfile = active,
                profiles = profiles,
                favorites =
                    entries
                        .filter {
                            it.collection == PersonalCollection.Favorite
                        }.sortedByDescending { it.stamp },
                watchLater =
                    entries
                        .filter {
                            it.collection == PersonalCollection.WatchLater
                        }.sortedByDescending { it.stamp },
                history =
                    entries
                        .filter {
                            it.collection == PersonalCollection.History
                        }.sortedByDescending { it.watchedAtEpochMs },
                hasGuardianPin = snapshot.guardianPin != null,
                pendingSync = pending,
                lastSyncedAtEpochMs = settings.getLongOrNull(lastSyncKey()),
            )
        }
        observers.toList().forEach { it() }
    }

    /** Writes held-back playback progress now: playback ended, or the app left the foreground. */
    fun flush() =
        synchronized(lock) {
            if (progressUnsaved) persist(snapshot)
        }

    private fun persist(value: PersonalSnapshot) {
        settings.putString(dataKey(), json.encodeToString(value))
        progressUnsaved = false
        lastPersistAtMs = monotonicMs()
    }

    /**
     * A stored library that no longer reads used to be replaced by an empty one, and the next save
     * overwrote the original. What still parses is repaired the way a merge repairs a remote
     * document; what does not is set aside under a quarantine key before starting over.
     */
    private fun load(): PersonalSnapshot {
        val raw = settings.getStringOrNull(dataKey()) ?: return PersonalSnapshot()
        return runCatching {
            boundPersonalSnapshot(
                sanitizePersonalSnapshot(json.decodeFromString<PersonalSnapshot>(raw)),
                dropLiveCurated = true,
            ).also(::validatePersonalSnapshot)
        }.getOrElse { error ->
            if (error is CancellationException) throw error
            runCatching { settings.putString("${dataKey()}.quarantine", raw) }
            AppLog.warning(
                category = "personal",
                event = "library_quarantined",
                message = "Stored personal library could not be read; kept aside and started empty",
                attributes = mapOf("reason" to (error::class.simpleName ?: "unknown")),
            )
            PersonalSnapshot()
        }
    }

    private fun dataKey(owner: String = accountId): String = "personal.library.v1.${owner.ifEmpty { "anonymous" }}"

    private fun activeKey(): String = "${dataKey()}.active"

    private fun pendingKey(): String = "${dataKey()}.pending"

    private fun lastSyncKey(): String = "${dataKey()}.last_synced"

    private fun randomId(): String = "p${Random.nextLong().toULong().toString(16)}"

    private companion object {
        const val DEVICE_KEY = "personal.device.v1"
        const val OWNER_KEY = "personal.owner.v1"
        const val PIN_ATTEMPTS_PREFIX = "personal.pin_attempts.v1."
        const val PROGRESS_PERSIST_INTERVAL_MS = 60_000L
        const val PIN_ATTEMPTS_PER_WAIT = 5
        const val MAX_PIN_WAIT_MS = 24 * 60 * 60_000L

        fun pinWaitMs(waits: Int): Long = (60_000L shl (waits - 1).coerceIn(0, 20)).coerceAtMost(MAX_PIN_WAIT_MS)
    }
}
