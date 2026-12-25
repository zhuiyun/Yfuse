package com.yfuse.core.ducklog

import com.yfuse.core.personal.PersonalCollection
import com.yfuse.core.security.SecureStore
import com.yfuse.core.security.toBase64Url
import com.yfuse.core.trakt.PersonalTraktImportSink
import com.yfuse.core.trakt.TrackingService
import com.yfuse.core.trakt.TraktApiException
import com.yfuse.core.trakt.TraktLibrarySink
import com.yfuse.core.trakt.TraktLibrarySync
import com.yfuse.core.trakt.TraktSyncCheckpoint
import com.yfuse.core.trakt.TraktSyncResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import java.time.Instant
import java.util.UUID

internal data class DucklogState(
    val signedIn: Boolean = false,
    val username: String? = null,
    val code: String? = null,
    val codeExpiresAt: Long = 0L,
    val busy: Boolean = false,
    val enabled: Boolean = false,
    val message: String? = null,
    val awaitingBrowser: Boolean = false,
    val link: String? = null,
    val syncProgress: String? = null,
    val results: List<TraktSyncResult> = emptyList(),
)

@Serializable
private data class Binding(
    val user: String,
    val grant: Grant,
    val enabled: Boolean = true,
    val link: String = UUID.randomUUID().toString(),
) {
    override fun toString() = "Ducklog binding"
}

internal fun ducklogMessage(error: Exception): String {
    if (error !is DucklogError) return "连接 Ducklog 失败，请检查网络后重试"
    return when {
        error.code == "unauthorized_client" -> "请在 Ducklog 开发者应用中为 Yfuse 启用设备码流程，手机端也可使用浏览器授权"
        error.code == "invalid_grant" -> "授权已失效，请重新连接"
        error.status == 404 -> "配对码不存在，请重新获取"
        error.status == 409 -> "该配对码已使用，请重新获取"
        error.status == 418 -> "此次授权已拒绝"
        error.status == 410 -> "配对码已过期，请重新获取"
        error.status == 401 || error.status == 403 -> "授权无效，请检查应用配置或重新连接"
        error.status == 429 -> "请求过于频繁，请稍后再试"
        else -> "Ducklog 请求失败（${error.status}），请重试"
    }
}

/** Each signed-in owner has its own encrypted grant. Old players cannot follow a new login. */
internal class DucklogRepository(
    private val api: DucklogApi,
    private val secure: SecureStore,
    private val owner: StateFlow<String?>,
    private val scope: CoroutineScope,
    private val sink: TraktLibrarySink? = null,
    private val foreground: StateFlow<Boolean> = MutableStateFlow(false),
    private val serverLists: DucklogServerLists? = null,
    private val resume: DucklogResumeCache? = null,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val mutable = MutableStateFlow(DucklogState())
    val state = mutable.asStateFlow()
    private var current: Session? = null
    private val observation =
        scope.launch {
            owner.collectLatest { id ->
                current?.abandonBrowser()
                current?.cancel()
                current = null
                mutable.value = DucklogState()
                if (!id.isNullOrBlank()) {
                    val session = Session(id)
                    current = session
                    session.restore()
                }
            }
        }

    private inner class Session(
        val id: String,
    ) {
        val key = "ducklog:" + id.encodeToByteArray().toBase64Url()
        var binding: Binding? = null
        var pair: Job? = null
        var pending: BrowserLogin? = null
        var libraryJob: Job? = null
        var autoSync: DucklogAutoSync? = null
        var serverJob: Job? = null
        var retryAt = 0L
        var nextWrite = 0L
        val latestReport = mutableMapOf<DucklogMedia, Any>()
        val activity = mutableMapOf<PersonalCollection, Pair<String, Long>>()
        var pausedAt: String? = null
        val pendingKey = "$key:browser"
        val serial = Mutex()
        var generation = Any()
        val job = Job(scope.coroutineContext[Job])
        val work = CoroutineScope(scope.coroutineContext + job)

        fun active() =
            current === this && owner.value == id && job.isActive && (sink == null || sink.ownerIdentity == id)

        fun cancel() {
            stopSync()
            job.cancel()
        }

        fun stopSync() {
            autoSync = null
            libraryJob?.cancel()
            serverJob?.cancel()
            serverLists?.unbind(generation)
            resume?.clear(generation)
            activity.clear()
            latestReport.clear()
            pausedAt = null
        }

        fun startSync() {
            val library = sink ?: return
            val saved = binding?.takeIf { it.enabled } ?: return
            val personal = library as? PersonalTraktImportSink
            if (personal?.canSync == false) return
            val ticket = generation
            serverJob =
                serverLists?.bind(work, ticket) { active() && generation === ticket && binding?.enabled == true }
            autoSync =
                DucklogAutoSync(
                    revisions = personal?.listRevisions,
                    foreground = foreground,
                    now = now,
                    retryAt = { retryAt },
                    sync = { batch -> syncLibrary(this, library, saved.link, ticket, batch) },
                )
            libraryJob = autoSync?.start(work)
        }

        fun display(message: String? = null) {
            if (current === this && owner.value == id && job.isActive) {
                val old = mutable.value.takeIf { binding != null && it.link == binding?.link }
                mutable.value =
                    DucklogState(
                        signedIn = true,
                        username = binding?.user,
                        enabled = binding?.enabled == true,
                        message = message,
                        awaitingBrowser = pending != null,
                        busy = pending != null,
                        link = binding?.link,
                        syncProgress = old?.syncProgress,
                        results = old?.results.orEmpty(),
                    )
            }
        }

        fun restore() {
            try {
                binding = secure.get(key)?.let { Json.decodeFromString<Binding>(it.decodeToString()) }
                if (binding == null) {
                    pending = secure.get(pendingKey)?.let { Json.decodeFromString<BrowserLogin>(it.decodeToString()) }
                    if (pending?.isValid(now()) == false) abandonBrowser()
                }
                display()
                startSync()
            } catch (_: Exception) {
                display("本机授权无法读取，请重新授权")
            }
        }

        fun abandonBrowser() {
            if (pending == null) return
            pending = null
            runCatching { secure.remove(pendingKey) }
        }

        fun startBrowser(): String? {
            if (!active() || binding != null || pair?.isActive == true) return null
            return try {
                val login = BrowserLogin.create(now())
                val bytes = Json.encodeToString(BrowserLogin.serializer(), login).encodeToByteArray()
                secure.put(pendingKey, bytes)
                pending = login
                display()
                login.url()
            } catch (_: Exception) {
                abandonBrowser()
                display("无法安全保存本次登录，请稍后重试")
                null
            }
        }

        fun finishBrowser(callback: DucklogCallback) {
            val login = pending ?: return
            if (!active() || binding != null || callback.state != login.state) return
            // Consume before any suspension so Android's intent replay cannot claim a second grant.
            abandonBrowser()
            if (!login.isValid(now())) return display("本次登录已超时，请重新登录")
            val code = callback.code ?: return display("已取消 Ducklog 授权")
            mutable.value = DucklogState(signedIn = true, busy = true)
            pair = runOperation { bind(api.exchangeBrowser(code, login.verifier)) }
        }

        fun save(value: Binding) {
            if (!active()) return
            secure.put(key, Json.encodeToString(Binding.serializer(), value).encodeToByteArray())
            binding = value
        }

        fun runOperation(block: suspend Session.() -> Unit) =
            work.launch {
                try {
                    serial.withLock {
                        if (active()) block()
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    display(ducklogMessage(e))
                }
            }

        suspend fun pair() {
            mutable.value = DucklogState(signedIn = true, busy = true)
            val challenge = api.requestCode()
            currentCoroutineContext().ensureActive()
            if (!active()) return
            mutable.value =
                mutable.value.copy(code = challenge.code, codeExpiresAt = now() + challenge.lifetime * 1000L)
            val grant =
                withTimeoutOrNull(challenge.lifetime * 1000L) {
                    var wait = challenge.interval
                    var result: Grant? = null
                    while (result == null) {
                        delay(wait * 1000L)
                        if (!active()) return@withTimeoutOrNull null
                        try {
                            result = api.exchange(challenge.device)
                        } catch (e: DucklogError) {
                            when {
                                e.status == 400 && e.code == "authorization_pending" -> Unit
                                e.status == 429 -> wait = maxOf(wait + 5, e.retrySeconds)
                                else -> throw e
                            }
                        }
                    }
                    result
                } ?: throw DucklogError(410)
            bind(grant)
        }

        suspend fun bind(grant: Grant) {
            currentCoroutineContext().ensureActive()
            if (!active()) return
            val name = api.username(grant.access)
            currentCoroutineContext().ensureActive()
            if (!active()) return
            generation = Any()
            save(Binding(name, grant))
            retryAt = 0L
            nextWrite = 0L
            val syncAllowed = (sink as? PersonalTraktImportSink)?.canSync != false
            display(if (syncAllowed) "已连接，正在自动同步" else "已连接（当前资料不自动同步片单）")
            startSync()
        }

        suspend fun send(
            media: DucklogMedia,
            event: PlaybackEvent,
            percent: Float,
            ticket: Any,
        ) {
            val saved = binding ?: return
            if (!saved.enabled || generation !== ticket) return
            authorized { api.report(it, media, event, percent) }
            display("上次同步成功 · ${percent.toInt()}%")
        }

        /** The caller holds serial for one request and its optional token rotation. */
        suspend fun <T> authorized(call: suspend (String) -> T): T {
            val saved = binding ?: throw CancellationException()
            if (!active()) throw CancellationException()
            try {
                return call(saved.grant.access)
            } catch (e: Exception) {
                if ((e as? DucklogError)?.status != 401 && (e as? TraktApiException)?.status != 401) throw e
            }
            currentCoroutineContext().ensureActive()
            if (!active()) throw CancellationException()
            val renewed = api.refresh(saved.grant.refresh)
            if (!active()) throw CancellationException()
            save(saved.copy(grant = renewed))
            currentCoroutineContext().ensureActive()
            return call(renewed.access)
        }
    }

    fun startBrowserLogin(): String? = current?.startBrowser()

    fun handleCallback(uri: String) {
        val callback = DucklogCallback.parse(uri) ?: return
        // A cold launch may deliver the intent before the encrypted Yfuse session has been restored.
        scope.launch {
            withTimeoutOrNull(30_000L) { state.first { it.signedIn } } ?: return@launch
            current?.finishBrowser(callback)
        }
    }

    fun connect() {
        val s = current ?: return
        if (!s.active() || s.binding != null || s.pair?.isActive == true || s.pending != null) return
        s.pair = s.runOperation { pair() }
    }

    fun cancelPairing() {
        current?.apply {
            pair?.cancel()
            abandonBrowser()
            display()
        }
    }

    fun enable(enabled: Boolean) {
        current?.runOperation {
            val saved = binding ?: return@runOperation
            if (enabled == saved.enabled) return@runOperation
            save(saved.copy(enabled = enabled))
            stopSync()
            generation = Any()
            mutable.value = mutable.value.copy(syncProgress = null)
            display()
            startSync()
        }
    }

    fun disconnect() {
        current?.stopSync()
        current?.runOperation {
            val previous = binding ?: return@runOperation
            secure.remove(key)
            runCatching { TraktSyncCheckpoint(secure, "$key:library:${previous.link}").clearAll() }
            generation = Any()
            binding = null
            display("已在本机断开")
            try {
                api.revoke(previous.grant.access)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                display("已在本机断开，请在 Ducklog 已授权设备中核对授权")
            }
        }
    }

    private suspend fun syncLibrary(
        s: Session,
        library: TraktLibrarySink,
        link: String,
        ticket: Any,
        collections: Set<PersonalCollection>,
    ): Set<PersonalCollection> {
        val expectedScope = library.scopeToken

        fun guard() {
            if (!s.active() ||
                s.generation !== ticket ||
                s.binding?.link != link ||
                library.scopeToken != expectedScope
            ) {
                throw CancellationException()
            }
        }

        fun progress(message: String) {
            guard()
            mutable.value = mutable.value.copy(syncProgress = message)
        }

        suspend fun <T> request(call: suspend (String) -> T): T =
            s.serial.withLock {
                guard()
                if (now() < s.retryAt) throw TraktApiException(429)
                try {
                    s.authorized {
                        guard()
                        call(it)
                    }
                } catch (e: TraktApiException) {
                    if (e.status == 429) s.retryAt = now() + e.retryAfterSeconds.coerceIn(1, 3600) * 1000L
                    throw e
                } catch (e: DucklogError) {
                    if (e.status == 429) s.retryAt = now() + e.retrySeconds.coerceIn(1, 3600) * 1000L
                    throw TraktApiException(e.status, e.retrySeconds)
                }
            }
        guard()
        val remaining = collections.toMutableSet()
        mutable.value = mutable.value.copy(syncProgress = "正在自动同步…", message = null)
        try {
            val end = Instant.ofEpochMilli(now()).toString()
            val client = DUCKLOG_CLIENT
            val remote = api.library

            suspend fun activities(): JsonObject =
                try {
                    Json.parseToJsonElement(request { remote.libraryActivity(client, it) }).jsonObject
                } catch (e: TraktApiException) {
                    if (e.status != 404) throw e
                    JsonObject(emptyMap())
                }

            // A service without per-list timestamps still gets a normal, paginated sync.
            val initial =
                try {
                    activities()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    JsonObject(emptyMap())
                }
            val checkpoint = TraktSyncCheckpoint(secure, "${s.key}:library:$link")
            for (category in collections) {
                guard()
                val version = (library as? PersonalTraktImportSink)?.listRevisions?.value?.get(category) ?: 0L
                val stamp = initial.activityFor(category)?.let { it to version }
                if (stamp != null && s.activity[category] == stamp) {
                    remaining.remove(category)
                    continue
                }
                val sync =
                    TraktLibrarySync(
                        sink = library,
                        checkpoint = checkpoint,
                        readPage = { collection, page ->
                            request { token ->
                                when (collection) {
                                    PersonalCollection.Favorite -> remote.favorites(client, token, page)
                                    PersonalCollection.WatchLater -> remote.watchlist(client, token, page)
                                    PersonalCollection.History -> remote.history(client, token, page, end)
                                }
                            }
                        },
                        activity = {
                            val value = activities()
                            value.activityFor(category) ?: value.toString()
                        },
                        write = { collection, media, remove, watchedAt, beforeWrite ->
                            delay((s.nextWrite - now()).coerceIn(0L, 1000L))
                            request { token ->
                                beforeWrite()
                                s.nextWrite = now() + 1000L
                                remote.writeLibrary(client, token, collection, media, remove, watchedAt)
                            }
                        },
                        ensureCurrent = ::guard,
                        service = TrackingService.Ducklog,
                        progress = ::progress,
                    )
                val result = sync.sync(category)
                guard()
                if (result.error == null) {
                    remaining.remove(category)
                    if (stamp != null) s.activity[category] = stamp
                }
                val results = mutable.value.results.filterNot { it.collection == category } + result
                mutable.value = mutable.value.copy(results = results.sortedBy { it.collection.ordinal })
                if (s.retryAt > now()) break
            }
            if (resume != null && PersonalCollection.History in collections) {
                val paused = initial.activityFor(null)
                if (paused == null || paused != s.pausedAt) {
                    remaining.add(PersonalCollection.History)
                    progress("正在更新续播进度…")
                    resume.replace(
                        ticket = ticket,
                        current = { s.active() && s.generation === ticket && s.binding?.link == link },
                        now = now(),
                        read = { page -> request { token -> remote.playback(client, token, page) } },
                    )
                    guard()
                    s.pausedAt = paused
                    if (mutable.value.results.any { it.collection == PersonalCollection.History && it.error == null }) {
                        remaining.remove(PersonalCollection.History)
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // The worker retains unfinished lists and retries without losing the local edits.
        } finally {
            if (s.active() && s.generation === ticket && s.binding?.link == link) {
                val message = if (remaining.isEmpty()) "片单与历史已同步" else "部分记录未同步，将自动重试"
                mutable.value = mutable.value.copy(syncProgress = null, message = message)
            }
        }
        return remaining
    }

    fun refreshHistory() {
        current?.takeIf { it.active() && it.binding?.enabled == true }?.autoSync?.refreshHistory()
    }

    fun capture(): Any? = current?.takeIf { it.active() && it.binding?.enabled == true }?.generation

    // Wait only for the original owner's initial restore, never a later login or relink.
    fun pendingPlaybackOwner(): String? =
        owner.value?.takeIf { it.isNotBlank() && !state.value.signedIn && current == null }

    suspend fun captureAfterRestore(expectedOwner: String): Any? {
        if (owner.value != expectedOwner) return null
        state.first { it.signedIn || owner.value != expectedOwner }
        if (owner.value != expectedOwner || current?.id != expectedOwner) return null
        return capture()
    }

    fun report(
        ticket: Any?,
        media: DucklogMedia?,
        event: PlaybackEvent,
        position: Long,
        duration: Long,
    ) {
        val session = current ?: return
        if (!session.active() || ticket == null || ticket !== session.generation) return
        if (media == null) {
            session.display("此影片缺少可用的作品编号，未同步")
            return
        }
        if (duration <= 0L && event != PlaybackEvent.Start) return
        val percent = if (duration > 0L) (100.0 * position / duration).coerceIn(0.0, 100.0).toFloat() else 0f
        val reportId = Any()
        session.latestReport[media] = reportId
        session.work.launch {
            try {
                for (attempt in 0..3) {
                    try {
                        session.serial.withLock {
                            if (!session.active() || session.generation !== ticket) return@launch
                            // Always deliver the original transitions in order. Only a retry may be superseded.
                            if (attempt > 0 && session.latestReport[media] !== reportId) return@launch
                            session.send(media, event, percent, ticket)
                        }
                        return@launch
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        if (session.latestReport[media] !== reportId || session.generation !== ticket) return@launch
                        val status = (error as? DucklogError)?.status
                        if (attempt == 3 || (status != null && status in 400..499 && status !in setOf(408, 429))) {
                            session.display(ducklogMessage(error))
                            return@launch
                        }
                        session.display("播放上报暂时失败，正在自动重试")
                        val retry = (error as? DucklogError)?.retrySeconds?.coerceIn(0, 3600) ?: 0
                        delay(maxOf(3_000L shl attempt, retry * 1_000L))
                    }
                }
            } finally {
                if (session.latestReport[media] === reportId) session.latestReport.remove(media)
            }
        }
    }

    fun close() {
        observation.cancel()
        current?.cancel()
        current = null
    }
}
