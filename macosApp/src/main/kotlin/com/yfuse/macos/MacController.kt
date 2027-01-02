package com.yfuse.macos

import com.yfuse.desktop.ServerAccess
import com.yfuse.desktop.sameSession
import com.yfuse.desktop.DesktopLibrary
import com.yfuse.desktop.posterSizes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.yfuse.core.account.AccountDeviceSession
import com.yfuse.core.designsystem.AccessibilityOptions
import com.yfuse.core.designsystem.GlassStyle
import com.yfuse.core.designsystem.ThemeMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal class ServerRequests {
    private var generation = 0L

    fun next() = ++generation

    fun accepts(
        request: Long,
        expected: String,
        active: String?,
    ) = generation == request && expected == active
}

internal fun MacAppSnapshot.serverLists(
    server: MacServerConfig,
    favoritesFromServer: List<MacMediaItem>,
    played: List<MacMediaItem>,
): MacAppSnapshot {
    if (server.id != active?.id) return this
    return copy(favorites = favoritesFromServer + favorites.filterNot { it.serverId == server.id })
        .mergeHistory(played.map { it.history() })
}

internal enum class StartupMode { Default, LocalOnce, Retry, Postpone }

internal class MacController(
    private val scope: CoroutineScope,
    private val smoke: Boolean = false,
    val emby: MacEmbyClient = MacEmbyClient(),
    private val vault: Vault = if (smoke) SessionVault() else Keychain,
    private val store: MacLocalStore =
        if (smoke) {
            val temporary = java.nio.file.Files.createTempDirectory("yfuse-macos-preview-")
            MacLocalStore(temporary.resolve("state.json").toFile(), vault)
        } else {
            MacLocalStore(vault = vault)
        },
) {
    val ycore = YCoreNativeBridge.probeAndLoad()
    val library = DesktopLibrary(scope, emby)
    private val access = androidx.compose.runtime.mutableStateMapOf<String, ServerAccess>()

    fun accessFor(server: MacServerConfig): ServerAccess =
        when {
            server.accessPending -> if (server.id == openingServer) ServerAccess.Checking else ServerAccess.Pending
            server.accessToken.isBlank() -> ServerAccess.Missing
            else -> access[server.id] ?: ServerAccess.Unknown
        }

    fun requiresLogin() = data.servers.any { accessFor(it).needsSignIn }

    fun refreshServers() {
        if (!smoke) data.servers.filterNot { server -> server.sameSession(counting[server.id]) }.forEach(::countMedia)
    }
    val accountService = MacAccountService(vault = vault)
    private val cloud = MacDucklog(vault = vault)
    private val playback = MacPlayback(emby, cloud)
    private var readingStore = false
    // In local-only mode, opening and closing the app must not migrate a server
    // or rewrite either copy of a profile while its credentials are deferred.
    private var unchangedLocalProfile = false
    var canPostpone by mutableStateOf(false)
        private set
    var manualStartup by mutableStateOf(false)
        private set
    private var savingStartupMode = false

    fun setAutomaticConnection(enabled: Boolean) {
        if (!ready || savingStartupMode || manualStartup == !enabled) return
        savingStartupMode = true
        task {
            try {
                withContext(Dispatchers.IO) { store.setManualStartup(!enabled) }
                manualStartup = !enabled
                status = if (enabled) "已开启自动连接" else "已关闭自动连接"
            } finally {
                savingStartupMode = false
            }
        }
    }
    private var openingServer by mutableStateOf<String?>(null)
    private var switchJob: Job? = null
    var accountChecked by mutableStateOf(smoke)
        private set
    var data by mutableStateOf(MacAppSnapshot())
        private set
    var ready by mutableStateOf(false)
    var problem by mutableStateOf<String?>(null)
    var status by mutableStateOf("正在读取本地资料…")
    var tab by mutableStateOf(Tab.Library)
    private var appearance: MacAppearance
        get() = data.appearance
        set(value) {
            if (value != data.appearance) change { it.copy(appearance = value) }
        }
    var themeMode: ThemeMode
        get() = ThemeMode.entries.firstOrNull { it.name == appearance.theme } ?: ThemeMode.Dark
        set(value) { appearance = appearance.copy(theme = value.name) }
    var glassStyle: GlassStyle
        get() = GlassStyle.entries.firstOrNull { it.name == appearance.glass } ?: GlassStyle.Liquid
        set(value) { appearance = appearance.copy(glass = value.name) }
    var accessibility: AccessibilityOptions
        get() =
            with(appearance) {
                AccessibilityOptions(
                    reduceMotion = reduceMotion,
                    reduceMotionByUser = reduceMotion,
                    reduceTransparency = reduceTransparency,
                    largeText = largeText,
                )
            }
        set(value) {
            appearance =
                appearance.copy(
                    reduceMotion = value.reduceMotionByUser,
                    reduceTransparency = value.reduceTransparency,
                    largeText = value.largeText,
                )
        }
    var posterWidth: Int
        get() = appearance.posterWidth.takeIf { it in posterSizes } ?: 151
        set(value) { if (value in posterSizes) appearance = appearance.copy(posterWidth = value) }
    var showFeature: Boolean
        get() = appearance.showFeature
        set(value) { appearance = appearance.copy(showFeature = value) }
    var posterNames: Boolean
        get() = appearance.posterNames
        set(value) { appearance = appearance.copy(posterNames = value) }
    var posterRatingBadge: Boolean
        get() = appearance.posterRatingBadge
        set(value) { appearance = appearance.copy(posterRatingBadge = value) }
    var posterWatchedBadge: Boolean
        get() = appearance.posterWatchedBadge
        set(value) { appearance = appearance.copy(posterWatchedBadge = value) }
    var serverFormMessage by mutableStateOf("")
    var openForm by mutableStateOf(false)
    var openServerFilters by mutableStateOf(false)
    var previous by mutableStateOf<List<Tab>>(emptyList())
        private set

    fun navigate(dest: Tab, root: Boolean = false, add: Boolean = false) {
        if (!ready) return
        switchJob?.cancel()
        show(null)
        if (dest == Tab.Library && root) library.open(null)
        previous = nextTrail(previous, tab, dest, root)
        openForm = add
        openServerFilters = false
        tab = dest
        when (dest) {
            Tab.Calendar -> loadCalendar()
            Tab.Account -> if (!accountChecked) restoreAccount()
            Tab.History, Tab.Library, Tab.Lists -> if (data.active?.accessPending != true) sync()
            else -> Unit
        }
    }

    fun back() {
        if (tab == Tab.Library && library.destination != null) {
            library.back()
            return
        }
        val destination = previous.lastOrNull() ?: return
        previous = previous.dropLast(1)
        openForm = false
        tab = destination
    }

    var items by mutableStateOf<List<MacMediaItem>>(emptyList())
    var total by mutableStateOf(0)
    val recentSearches = com.yfuse.desktop.DesktopSearchHistory()
    var loading by mutableStateOf(false)
    var connecting by mutableStateOf(false)
    var savingError by mutableStateOf(false)
    var pending by mutableStateOf(emptySet<String>())
    var detail by mutableStateOf<MacMediaItem?>(null)
    var episodes by mutableStateOf<List<MacMediaItem>>(emptyList())
    var calendar by mutableStateOf<List<MacCalendarEntry>>(emptyList())
    var pairingCode by mutableStateOf("")
    var pairing by mutableStateOf(false)
    var syncing by mutableStateOf(false)
    var playing by mutableStateOf(false)
    var update by mutableStateOf<MacUpdate?>(null)
    var accountState by mutableStateOf<MacAccountState>(MacAccountState.SignedOut)
    var accountBusy by mutableStateOf(false)
    var accountError by mutableStateOf<String?>(null)
    var accountSessions by mutableStateOf<List<AccountDeviceSession>>(emptyList())
    private var accountJob: Job? = null
    private val saves = Channel<MacAppSnapshot>(Channel.CONFLATED)
    private val requests = ServerRequests()
    private var browseJob: Job? = null
    private var detailJob: Job? = null
    private var infoJob: Job? = null
    private var cloudJob: Job? = null
    private var pairJob: Job? = null
    private var playJob: Job? = null
    private var authVersion = 0L
    private var favoriteVersion = 0L
    private var nextStart = 0
    private val cloudLock = Mutex()
    private var writer = startWriter()

    private fun startWriter() =
        scope.launch {
            for (state in saves) {
                try {
                    withContext(Dispatchers.IO) { store.save(state) }
                    savingError = false
                } catch (_: Exception) {
                    ensureActive()
                    savingError = true
                }
            }
        }

    fun task(block: suspend () -> Unit) =
        scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                status = e.description()
            }
        }

    fun retryStartup() = retryRead(StartupMode.Retry)

    fun postponeAuthorization() = retryRead(StartupMode.Postpone)

    private fun retryRead(mode: StartupMode) {
        if (ready || readingStore || problem == null || (mode == StartupMode.Postpone && !canPostpone)) return
        // Consume the failure before dispatching so a second click cannot queue another Keychain prompt.
        problem = null
        scope.launch { start(mode) }
    }

    suspend fun start(mode: StartupMode = StartupMode.Default) {
        if (readingStore || ready) return
        readingStore = true
        canPostpone = false
        problem = null
        try {
            val (snapshot, manual, remembered) = withContext(Dispatchers.IO) {
                val savedMode = store.isManualStartup()
                val manual = savedMode || mode == StartupMode.Postpone
                val defer = mode == StartupMode.LocalOnce || (mode != StartupMode.Retry && manual)
                val loaded = store.load(openActive = !defer)
                val persisted = mode != StartupMode.Postpone || runCatching { store.setManualStartup(true) }.isSuccess
                Triple(loaded, manual && persisted, persisted)
            }
            data = snapshot
            manualStartup = manual
            if (mode == StartupMode.LocalOnce || mode == StartupMode.Postpone ||
                (manual && mode == StartupMode.Default)
            ) {
                unchangedLocalProfile = true
                tab = Tab.Servers
                status = if (remembered) "已打开本机资料，选择服务器时再读取授权"
                    else "已打开本机资料，未能保存启动偏好。下次启动可能需要确认。"
                ready = true
                return
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: VaultReadUnavailable) {
            canPostpone = true
            problem = "未能从钥匙串读取当前服务器的授权。你可以稍后再连接，原有资料已保留。"
            return
        } catch (_: Exception) {
            problem = "请检查钥匙串访问权限和本机配置，再重新读取。原有资料已保留。"
            return
        } finally {
            readingStore = false
        }
        ready = true
        if (smoke) {
            status = ""
            items = smokeMedia()
            data = MacAppSnapshot(
                history = items.drop(1).map { it.history() },
                favorites = items,
                watchlist = items.take(2),
                calendar = listOf(calendarEntry("播放检查", "S01E01", "2026-12-26")),
            )
            tab = Tab.Servers
            return
        }
        status = if (store.restored) "已从备份恢复配置，损坏文件已保留" else ""
        if (data.active == null) tab = Tab.Servers else refresh()
        if (data.autoUpdate) checkUpdate(false)
        // Restoring the independent Yfuse account can require several additional
        // Keychain operations. Wait until its screen is opened.
        sync()
        while (currentCoroutineContext().isActive) {
            delay(300_000)
            sync()
        }
    }

    fun change(transform: (MacAppSnapshot) -> MacAppSnapshot) {
        if (!ready) return
        data = transform(data)
        unchangedLocalProfile = false
        saves.trySend(data)
    }

    fun retrySave() {
        if (ready) saves.trySend(data)
    }

    fun connect(
        name: String,
        raw: String,
        user: String,
        pass: String,
        kind: String,
        insecure: Boolean,
    ) {
        if (connecting) return
        connecting = true
        serverFormMessage = ""
        task {
            try {
                check(ycore.loaded) { "请先恢复本机原生组件，无法访问钥匙串" }
                val url = MacEmbyClient.normalizeBaseUrl(raw)
                require(!url.startsWith("http:") || insecure) { "请确认允许通过 HTTP 发送凭据" }
                status = "正在验证账号…"
                val result = emby.authenticate(name, url, user, pass, kind, data.deviceId)
                val previous = data.servers.find { it.baseUrl == url && it.userId == result.userId && it.serverKind == kind }
                val server = result.copy(
                    id = previous?.id ?: result.id,
                    iconEmoji = previous?.iconEmoji,
                    iconTint = previous?.iconTint,
                    note = previous?.note,
                    aggregateEnabled = previous?.aggregateEnabled,
                    routes = previous?.routes.orEmpty(),
                )
                withContext(Dispatchers.IO) { store.persistSession(server) }
                access[server.id] = ServerAccess.Available
                change { it.copy(servers = it.servers.filterNot { s -> s.id == server.id } + server) }
                select(server.id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                serverFormMessage = if ((e as? ApiProblem)?.status == 401) "用户名或密码错误，请检查后重试。" else e.description()
                status = serverFormMessage
            } finally {
                connecting = false
            }
        }
    }

    private suspend fun openSession(server: MacServerConfig): MacServerConfig {
        if (!server.accessPending) return server
        check(openingServer == null) { "请先完成当前钥匙串确认" }
        openingServer = server.id
        try {
            val unlocked = withContext(Dispatchers.IO) { store.openSession(server) }
            val current = data.servers.firstOrNull { it.id == server.id }
            check(current != null && current.accessPending && server.sameSession(current)) { "服务器已改变，请重新选择" }
            val next = current.copy(accessToken = unlocked.accessToken, accessPending = false)
            // This is only an in-memory hydration. The persisted configuration is unchanged.
            data = data.copy(servers = data.servers.map { if (it.id == next.id) next else it })
            return next
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            error("无法读取本机授权，请检查钥匙串访问权限后重试")
        } finally {
            openingServer = null
        }
    }

    fun select(id: String?) {
        val server = data.servers.find { it.id == id }
        if (id != null && server == null) return
        if (server?.accessPending == true && openingServer != null) return
        switchJob?.cancel()
        if (server?.accessPending == true) {
            status = "正在读取 ${server.name} 的本机授权…"
            switchJob = task {
                val opened = openSession(server)
                if (opened.accessToken.isBlank()) {
                    status = "未找到本机授权，请恢复授权或重新登录"
                } else {
                    activate(opened.id)
                }
            }
        } else {
            activate(id)
        }
    }

    private fun activate(id: String?) {
        library.clear()
        detailJob?.cancel()
        detail = null
        episodes = emptyList()
        calendar = emptyList()
        recentSearches.clear()
        items = emptyList()
        total = 0
        nextStart = 0
        change { it.copy(activeServerId = id) }
        previous = emptyList()
        openForm = false
        tab = if (id == null) Tab.Servers else Tab.Library
        refresh()
    }

    fun delete(id: String) {
        if (playing || pending.isNotEmpty() || openingServer != null) {
            status = "请先结束播放或等待同步完成"
            return
        }
        val selected = data.active?.id == id
        access.remove(id)
        change { it.withoutServer(id) }
        if (selected) select(data.active?.id)
    }

    fun browse(append: Boolean = false) {
        val server = data.active ?: return
        if (append && loading) return
        val ticket = requests.next()
        browseJob?.cancel()
        if (!append) {
            items = emptyList()
            nextStart = 0
            total = 0
        }
        loading = true
        status = "正在读取 ${server.name}…"
        browseJob =
            task {
                try {
                    check(server.accessToken.isNotBlank()) { "缺少服务器授权，请从云端恢复或登录" }
                    val result = emby.browse(server, start = nextStart)
                    if (!requests.accepts(ticket, server.id, data.active?.id)) return@task
                    access[server.id] = ServerAccess.Available
                    items = (items + result.items).distinctBy { it.key }
                    nextStart += result.items.size
                    total = if (result.items.isEmpty()) nextStart else result.total
                    status = ""
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (!requests.accepts(ticket, server.id, data.active?.id) || !server.sameSession(data.active)) return@task
                    access[server.id] = e.serverAccess()
                    status = e.description()
                } finally {
                    if (requests.accepts(ticket, server.id, data.active?.id)) loading = false
                }
            }
    }

    val hasMore get() = nextStart < total

    private val counting = mutableMapOf<String, MacServerConfig>()
    private val serverChecks = Semaphore(3)

    fun countMedia(server: MacServerConfig) {
        if (server.accessToken.isBlank() || server.sameSession(counting[server.id])) return
        counting[server.id] = server
        if (access[server.id] != ServerAccess.Refused) access[server.id] = ServerAccess.Checking
        task {
            try {
                val (movies, shows) = serverChecks.withPermit {
                    if (!server.sameSession(data.servers.find { it.id == server.id })) return@task
                    emby.browse(server, type = "Movie", limit = 1).total to
                        emby.browse(server, type = "Series", limit = 1).total
                }
                if (!server.sameSession(data.servers.find { it.id == server.id })) return@task
                access[server.id] = ServerAccess.Available
                if (server.movies == movies && server.series == shows) return@task
                change { d ->
                    d.copy(
                        servers =
                            d.servers.map {
                                if (it.id == server.id && it.accessToken == server.accessToken) {
                                    it.copy(movies = movies, series = shows)
                                } else {
                                    it
                                }
                            },
                    )
                }
            } catch (error: Exception) {
                currentCoroutineContext().ensureActive()
                if (server.sameSession(data.servers.find { it.id == server.id }) &&
                    access[server.id] == ServerAccess.Checking
                ) access[server.id] = error.serverAccess()
            } finally {
                if (counting[server.id] === server) counting.remove(server.id)
            }
        }
    }

    fun refresh() {
        infoJob?.cancel()
        browseJob?.cancel()
        requests.next()
        loading = false
        val server = data.active ?: run { library.clear(); return }
        if (server.accessPending) {
            library.clear()
            items = emptyList()
            status = "选择服务器后读取本机授权"
            tab = Tab.Servers
            return
        }
        if (server.accessToken.isBlank()) {
            library.clear()
            items = emptyList()
            status = "缺少服务器授权，请从云端恢复或登录"
            return
        }
        browse()
        library.refresh(server)
        countMedia(server)
        val listVersion = favoriteVersion
        infoJob =
            task {
                coroutineScope {
                    launch {
                        val favorites = emby.favorites(server)
                        val recent = emby.resume(server)
                        val watched =
                            emby
                                .browse(
                                    server,
                                    filter = "IsPlayed",
                                    type = "Movie,Episode",
                                    limit = 100,
                                ).items
                        ensureActive()
                        if (server.sameSession(data.active)) {
                            library.updateResume(server, recent)
                            change { d ->
                                if (listVersion == favoriteVersion &&
                                    pending.isEmpty()
                                ) {
                                    d.serverLists(server, favorites, recent + watched)
                                } else {
                                    d.mergeHistory((recent + watched).map { it.history() })
                                }
                            }
                        }
                        sync()
                    }
                }
            }
        loadCalendar()
    }

    fun loadCalendar() {
        val server = data.active?.takeIf { it.accessToken.isNotBlank() } ?: return
        task {
            try {
                val rows = emby.upcoming(server)
                if (data.active?.id == server.id) calendar = rows
            } catch (e: ApiProblem) {
                if (tab == Tab.Calendar && data.active?.id == server.id) status = "服务器未提供追剧日程，可手动添加"
            }
        }
    }

    private suspend fun resolve(item: MacMediaItem): Pair<MacServerConfig, MacMediaItem> {
        val source = data.servers.find { it.id == item.serverId } ?: data.active ?: error("请先连接媒体服务器")
        val server = openSession(source)
        check(server.accessToken.isNotBlank()) { "缺少服务器授权，请从云端恢复或登录" }
        val result = emby.lookup(server, item) ?: error("当前服务器没有匹配片源")
        currentCoroutineContext().ensureActive()
        check(data.servers.any { it.id == server.id }) { "该服务器已移除" }
        return server to result
    }

    fun show(item: MacMediaItem?) {
        detailJob?.cancel()
        detail = item
        episodes = emptyList()
        if (item == null) return
        detailJob =
            task {
                val (server, found) = resolve(item)
                val parentId = if (found.isEpisode) found.seriesId ?: item.seriesId?.takeIf { item.serverId == server.id } else null
                val target = if (parentId.isNullOrBlank()) found else {
                    // Keep the episode playable when the parent is missing or inaccessible.
                    detail = found
                    try {
                        emby.detail(server, parentId).takeIf { it.isSeries } ?: found
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        found
                    }
                }
                currentCoroutineContext().ensureActive()
                detail = target
                if (target.isSeries) {
                    val list = emby.episodes(server, target)
                    currentCoroutineContext().ensureActive()
                    episodes = list
                }
            }
    }

    fun openLink(link: com.yfuse.feature.player.ExternalStreamUrl.Accepted): Boolean {
        if (playing || !ycore.loaded) return false
        playing = true
        show(null)
        status = "正在打开链接…"
        playJob =
            task {
                try {
                    DesktopPlayer.setHdrPreferences(
                        AppleHdrNegotiation(data.hdrOutput, data.dolbyVisionOutput, data.spatialAudioOutput),
                    )
                    playStreamLink(link, speed = data.playbackSpeed) { status = "正在播放外部链接" }
                    if (status.startsWith("正在播放")) status = "已结束播放"
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Do not include user-supplied URLs or private query parameters in errors.
                    status = "无法播放，请检查链接和视频格式。"
                } finally {
                    playing = false
                }
            }
        return true
    }

    fun play(
        item: MacMediaItem,
        restart: Boolean = false,
    ) {
        if (item.isSeries) {
            show(item)
            return
        }
        if (playing) {
            status = "请先结束当前播放"
            return
        }
        playing = true
        show(null)
        playJob =
            task {
                try {
                    check(ycore.loaded) { "原生播放器未加载" }
                    var next = item
                    val played = mutableSetOf<String>()
                    var queue = emptyList<MacMediaItem>()
                    while (currentCoroutineContext().isActive) {
                        status = "正在获取片源…"
                        val (server, result) = resolve(next)
                        val media =
                            if (result.isEpisode && result.seriesId != null) {
                                val ids = next.ids.ifEmpty { emby.detail(server, result.seriesId).ids }
                                result.copy(ids = ids)
                            } else {
                                result
                            }
                        val saved = data.history.firstOrNull { it.key == media.key || it.item().matches(media) }
                        val epoch = authVersion
                        val tracker = MacViewingTracker(media)
                        if (media.key in played) break
                        val hdr = AppleHdrNegotiation(data.hdrOutput, data.dolbyVisionOutput, data.spatialAudioOutput)
                        val finished = playback.run(
                            server,
                            media,
                            resumeMs(media, saved, restart && played.isEmpty()),
                            data.autoSkip,
                            data.onlineMarkers,
                            duckActive = { epoch == authVersion && data.ducklogEnabled },
                            record = { entry -> change { it.recordLocalPlayback(entry, tracker.snapshot(entry.completed)) } },
                            message = { status = it },
                            observe = tracker::observe,
                            hdr = hdr,
                            speed = data.playbackSpeed,
                        )
                        if (!finished || !data.autoNext || !media.isEpisode || media.seriesId == null) break
                        if (data.servers.none { server.sameSession(it) }) break
                        played += media.key
                        if (queue.isEmpty()) {
                            val series = MacMediaItem(media.seriesId, server.id, media.title, type = "Series")
                            queue = emby.episodes(server, series)
                        }
                        next = nextEpisode(media, queue) ?: break
                    }
                    if (status.startsWith("正在播放")) status = "已结束播放"
                } finally {
                    playing = false
                }
            }
    }

    fun toggle(
        item: MacMediaItem,
        favorite: Boolean,
    ) {
        if (item.key in pending) return
        pending += item.key
        favoriteVersion++
        val old = if (favorite) data.favorites else data.watchlist
        val add = old.none { it.matches(item) }
        val epoch = authVersion
        task {
            try {
                val server = data.servers.find { it.id == item.serverId }
                if (favorite && server != null) {
                    val opened = openSession(server)
                    check(opened.accessToken.isNotBlank()) { "缺少服务器授权，请从云端恢复或登录" }
                    emby.setFavorite(opened, item, add)
                }
                if (server != null && data.servers.none { it.id == server.id }) return@task
                if (item.serverId != DUCK) applyList(item, favorite, add)
                if (data.ducklogEnabled && authVersion == epoch) {
                    cloudLock.withLock {
                        if (epoch == authVersion) cloud.list(item, if (favorite) "favorites" else "watchlist", add)
                    }
                }
                if (item.serverId == DUCK && epoch == authVersion) applyList(item, favorite, add)
                status = if (add) "已添加" else "已移除"
            } finally {
                pending -= item.key
                favoriteVersion++
            }
        }
    }

    private fun applyList(
        item: MacMediaItem,
        favorite: Boolean,
        add: Boolean,
    ) {
        change { d ->
            val before = if (favorite) d.favorites else d.watchlist
            val result = if (add) listOf(item) + before else before.filterNot { it.matches(item) }
            if (favorite) d.copy(favorites = result) else d.copy(watchlist = result)
        }
    }

    fun pair() {
        if (pairing) return
        pairing = true
        pairJob =
            task {
                try {
                    check(ycore.loaded) { "钥匙串不可用" }
                    val user =
                        withContext(Dispatchers.IO) {
                            cloud.pair { code -> withContext(Dispatchers.Main) { pairingCode = code } }
                        }
                    authVersion++
                    change { it.copy(ducklogUsername = user, ducklogEnabled = true) }
                    sync()
                } finally {
                    pairingCode = ""
                    pairing = false
                }
            }
    }

    fun cancelPair() {
        pairJob?.cancel()
    }

    fun setSync(
        enabled: Boolean,
        disconnect: Boolean = false,
    ) {
        authVersion++
        cloudJob?.cancel()
        change { d ->
            d.copy(
                ducklogEnabled = enabled,
                ducklogUsername = if (disconnect) null else d.ducklogUsername,
                history = d.history.filterNot { it.serverId == DUCK },
                favorites = d.favorites.filterNot { it.serverId == DUCK },
                watchlist = d.watchlist.filterNot { it.serverId == DUCK },
            )
        }
        if (disconnect) task { withContext(Dispatchers.IO) { cloud.disconnect() } }
        if (enabled) sync()
    }

    fun sync() {
        if (!data.ducklogEnabled || cloudJob?.isActive == true) return
        val epoch = authVersion
        cloudJob =
            task {
                syncing = true
                try {
                    cloudLock.withLock {
                        val remote = withContext(Dispatchers.IO) { cloud.sync() }
                        if (epoch == authVersion &&
                            data.ducklogEnabled
                        ) {
                            change { it.mergeCloud(remote, items + episodes) }
                        }
                    }
                    status = "Ducklog 同步完成"
                } finally {
                    syncing = false
                }
            }
    }

    fun checkUpdate(manual: Boolean) =
        task {
            val available =
                try {
                    macUpdate()
                } catch (e: Exception) {
                    if (manual) throw e else return@task
                }
            update = available
            if (manual && available == null) status = "没有更新的 macOS 正式版"
        }

    fun restoreAccount() {
        if (smoke || accountBusy || accountState == MacAccountState.Restoring) return
        accountChecked = true
        accountState = MacAccountState.Restoring
        accountJob?.cancel()
        accountJob =
            scope.launch {
                accountError = null
                try {
                    accountState = accountService.restore()
                    if (accountState is MacAccountState.SignedIn) {
                        runCatching { accountSessions = accountService.sessions() }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    accountState = MacAccountState.RestoreFailed(MacAccountService.friendlyError(e))
                }
            }
    }

    fun loginAccount(
        username: String,
        password: CharArray,
    ) {
        if (accountBusy) {
            password.fill('\u0000')
            return
        }
        accountBusy = true
        accountError = null
        accountJob =
            scope.launch {
                try {
                    if (!smoke) check(ycore.loaded) { "请先恢复本机原生组件，无法访问钥匙串" }
                    val signedIn = accountService.login(username, password)
                    accountState = signedIn
                    status = signedIn.message ?: "已登录 Yfuse 账号"
                    runCatching { accountSessions = accountService.sessions() }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val msg = MacAccountService.friendlyError(e)
                    accountError = msg
                    status = msg
                } finally {
                    password.fill('\u0000')
                    accountBusy = false
                }
            }
    }

    fun registerAccount(
        username: String,
        password: CharArray,
        nickname: String?,
        avatarId: Int,
        inviteCode: String?,
    ) {
        if (accountBusy) {
            password.fill('\u0000')
            return
        }
        accountBusy = true
        accountError = null
        accountJob =
            scope.launch {
                try {
                    if (!smoke) check(ycore.loaded) { "请先恢复本机原生组件，无法访问钥匙串" }
                    val signedIn = accountService.register(username, password, nickname, avatarId, inviteCode)
                    accountState = signedIn
                    status = signedIn.message ?: "已创建 Yfuse 账号"
                    runCatching { accountSessions = accountService.sessions() }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val msg = MacAccountService.friendlyError(e)
                    accountError = msg
                    status = msg
                } finally {
                    password.fill('\u0000')
                    accountBusy = false
                }
            }
    }

    fun restoreFromCloud() {
        if (accountBusy) return
        accountBusy = true
        accountError = null
        accountJob =
            scope.launch {
                try {
                    val before = data
                    val verified = before.servers.filter { accessFor(it) == ServerAccess.Available }.map { it.id }.toSet()
                    val outcome = accountService.restoreFromCloud(before, verified)
                    check(data.servers.map { it.copy(movies = null, series = null) } ==
                        before.servers.map { it.copy(movies = null, series = null) }) {
                        "服务器列表已改变，请重新恢复"
                    }
                    library.clear()
                    access.clear()
                    items = emptyList()
                    recentSearches.clear()
                    change { outcome.snapshot }
                    accountState = accountService.state
                    status = (accountState as? MacAccountState.SignedIn)?.message ?: "已从云端恢复"
                    if (outcome.snapshot.active != null) {
                        refresh()
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val msg = MacAccountService.friendlyError(e)
                    accountError = msg
                    status = msg
                } finally {
                    accountBusy = false
                }
            }
    }

    fun recoverServerSessions() {
        if (accountBusy || connecting) return
        if (accountState !is MacAccountState.SignedIn) {
            navigate(Tab.Account)
            return
        }
        val targets = data.servers.filter { accessFor(it).needsSignIn }
        if (targets.isEmpty()) return
        accountBusy = true
        accountError = null
        accountJob = scope.launch {
            try {
                val saved = accountService.serverSessions()
                val attempts = targets.map { target ->
                    async {
                        try {
                            Result.success(serverChecks.withPermit { emby.recoverSession(target, saved) })
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Result.failure(e)
                        }
                    }
                }.awaitAll()
                val recovered = attempts.mapNotNull { it.getOrNull() }.associateBy { it.id }
                val failed = attempts.count { it.isFailure }
                ensureActive()
                val changed = targets.filter { old ->
                    old.id in recovered && old.sameSession(data.servers.find { it.id == old.id }) &&
                        accessFor(old).needsSignIn
                }.map { it.id }.toSet()
                if (changed.isNotEmpty()) {
                    change { snapshot ->
                        snapshot.copy(servers = snapshot.servers.map { srv ->
                            if (srv.id in changed) srv.copy(accessToken = recovered.getValue(srv.id).accessToken) else srv
                        })
                    }
                    changed.forEach { access[it] = ServerAccess.Available }
                    if (data.active?.id in changed) refresh()
                    data.servers.filter { it.id in changed }.forEach(::countMedia)
                }
                accountState = accountService.state
                status = when {
                    changed.size == targets.size -> "已恢复 ${changed.size} 台服务器的授权"
                    changed.isNotEmpty() -> "已恢复 ${changed.size} 台，另有 ${targets.size - changed.size} 台未能验证，请检查网络或更新登录状态。"
                    failed > 0 -> "无法验证云端授权，已保留本机资料。请检查连接或在手机更新登录状态。"
                    else -> "云端没有可替换的授权。请在可正常播放的设备同步，或登录对应服务器。"
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                status = MacAccountService.friendlyError(e)
            } finally {
                accountBusy = false
            }
        }
    }

    fun uploadToCloud() {
        if (accountBusy) return
        if (data.servers.any { accessFor(it) == ServerAccess.Refused }) {
            val message = "有服务器授权已失效，请先恢复授权或重新登录，再上传至云端。"
            accountError = message
            status = message
            return
        }
        accountBusy = true
        accountError = null
        accountJob =
            scope.launch {
                try {
                    val signedIn = accountService.uploadToCloud(data)
                    accountState = signedIn
                    status = signedIn.message ?: "已上传至云端"
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val msg = MacAccountService.friendlyError(e)
                    accountError = msg
                    status = msg
                } finally {
                    accountBusy = false
                }
            }
    }

    fun clearCloudSync() {
        if (accountBusy) return
        accountBusy = true
        accountError = null
        accountJob =
            scope.launch {
                try {
                    val signedIn = accountService.clearCloudSync()
                    accountState = signedIn
                    status = signedIn.message ?: "已清空云端同步数据"
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val msg = MacAccountService.friendlyError(e)
                    accountError = msg
                    status = msg
                } finally {
                    accountBusy = false
                }
            }
    }

    fun updateAccountProfile(
        nickname: String,
        avatarId: Int,
    ) {
        if (accountBusy) return
        accountBusy = true
        accountError = null
        accountJob =
            scope.launch {
                try {
                    val signedIn = accountService.updateProfile(nickname, avatarId)
                    accountState = signedIn
                    status = signedIn.message ?: "资料已保存"
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val msg = MacAccountService.friendlyError(e)
                    accountError = msg
                    status = msg
                } finally {
                    accountBusy = false
                }
            }
    }

    fun refreshAccountSessions() {
        if (accountBusy || accountState !is MacAccountState.SignedIn) return
        scope.launch {
            runCatching { accountService.sessions() }
                .onSuccess { accountSessions = it }
                .onFailure { accountError = MacAccountService.friendlyError(it) }
        }
    }

    fun revokeAccountSession(sessionId: String) {
        if (accountBusy) return
        accountBusy = true
        accountError = null
        accountJob =
            scope.launch {
                try {
                    accountService.revokeSession(sessionId)
                    accountSessions = accountService.sessions()
                    status = "已下线该设备"
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val msg = MacAccountService.friendlyError(e)
                    accountError = msg
                    status = msg
                } finally {
                    accountBusy = false
                }
            }
    }

    fun logoutAccount() {
        if (accountBusy) return
        accountBusy = true
        accountError = null
        accountJob =
            scope.launch {
                try {
                    accountService.logout()
                    accountState = MacAccountState.SignedOut
                    accountSessions = emptyList()
                    status = "已退出 Yfuse 账号"
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    accountError = MacAccountService.friendlyError(e)
                } finally {
                    accountBusy = false
                }
            }
    }

    suspend fun shutdown(): Boolean {
        switchJob?.cancelAndJoin()
        playJob?.cancelAndJoin()
        pairJob?.cancelAndJoin()
        accountJob?.cancelAndJoin()
        cloudJob?.cancelAndJoin()
        library.clear()
        infoJob?.cancelAndJoin()
        browseJob?.cancelAndJoin()
        detailJob?.cancelAndJoin()
        if (pending.isNotEmpty() || connecting || savingStartupMode) {
            status = "正在保存，请稍后退出"
            return false
        }
        writer.cancelAndJoin()
        if (ready && !unchangedLocalProfile) {
            try {
                withContext(Dispatchers.IO) { store.save(data) }
            } catch (_: Exception) {
                writer = startWriter()
                savingError = true
                return false
            }
        }
        playback.close()
        emby.close()
        cloud.close()
        accountService.close()
        return true
    }
}
