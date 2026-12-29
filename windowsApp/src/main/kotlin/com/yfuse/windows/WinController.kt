package com.yfuse.windows

import com.yfuse.core.designsystem.AccessibilityOptions
import com.yfuse.core.designsystem.GlassStyle
import com.yfuse.core.designsystem.ThemeMode
import com.yfuse.desktop.DesktopLibrary
import com.yfuse.desktop.posterSizes
import com.yfuse.desktop.ServerAccess
import com.yfuse.desktop.sameSession
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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

internal fun WinAppSnapshot.serverLists(
    server: WinServerConfig,
    favoritesFromServer: List<WinMediaItem>,
    played: List<WinMediaItem>,
): WinAppSnapshot {
    if (server.id != active?.id) return this
    return copy(favorites = favoritesFromServer + favorites.filterNot { it.serverId == server.id })
        .mergeHistory(played.map { it.history() })
}

internal class WinController(
    private val scope: CoroutineScope,
    private val smoke: Boolean = false,
    val emby: WinEmbyClient = WinEmbyClient(),
) {
    val ycore = YCoreNativeBridge.probeAndLoad()
    val library = DesktopLibrary(scope, emby)
    private val access = androidx.compose.runtime.mutableStateMapOf<String, ServerAccess>()

    fun accessFor(server: WinServerConfig): ServerAccess =
        if (server.accessToken.isBlank()) ServerAccess.Missing else access[server.id] ?: ServerAccess.Unknown

    fun refreshServers() {
        if (!smoke) data.servers.filterNot { server -> server.sameSession(counting[server.id]) }.forEach(::countMedia)
    }
    var serverFormMessage by mutableStateOf("")
    private val vault = if (smoke) TestSessionVault() else WindowsVault
    private val cloud = WinDucklog(vault = vault)
    private val playback = WinPlayback(emby, cloud)
    private val store = if (smoke) {
        val temporary = java.nio.file.Files.createTempDirectory("yfuse-preview-")
        WinLocalStore(temporary.resolve("state.json").toFile(), vault)
    } else WinLocalStore(vault = vault)
    var data by mutableStateOf(WinAppSnapshot())
        private set
    var ready by mutableStateOf(false)
    var problem by mutableStateOf<String?>(null)
    var status by mutableStateOf("正在读取本地资料…")
    var tab by mutableStateOf(Tab.Library)
    private var appearance: WinAppearance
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
        get() = with(appearance) {
            AccessibilityOptions(
                reduceMotion = reduceMotion, reduceMotionByUser = reduceMotion,
                reduceTransparency = reduceTransparency, largeText = largeText,
            )
        }
        set(value) {
            appearance = appearance.copy(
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
    var openForm by mutableStateOf(false)
    var openServerFilters by mutableStateOf(false)
    var previous by mutableStateOf<List<Tab>>(emptyList())
        private set

    fun navigate(dest: Tab, root: Boolean = false, add: Boolean = false) {
        if (!ready) return
        show(null)
        if (dest == Tab.Library && root) library.open(null)
        previous = nextTrail(previous, tab, dest, root)
        openForm = add
        openServerFilters = false
        tab = dest
        when (dest) {
            Tab.Calendar -> loadCalendar()
            Tab.History, Tab.Library, Tab.Lists -> sync()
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

    var items by mutableStateOf<List<WinMediaItem>>(emptyList())
    var total by mutableStateOf(0)
    val recentSearches = com.yfuse.desktop.DesktopSearchHistory()
    var loading by mutableStateOf(false)
    var connecting by mutableStateOf(false)
    var savingError by mutableStateOf(false)
    var pending by mutableStateOf(emptySet<String>())
    var detail by mutableStateOf<WinMediaItem?>(null)
    var episodes by mutableStateOf<List<WinMediaItem>>(emptyList())
    var calendar by mutableStateOf<List<WinCalendarEntry>>(emptyList())
    var pairingCode by mutableStateOf("")
    var pairing by mutableStateOf(false)
    var syncing by mutableStateOf(false)
    var playing by mutableStateOf(false)
    private val saves = Channel<WinAppSnapshot>(Channel.CONFLATED)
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

    suspend fun start() {
        try {
            data = withContext(Dispatchers.IO) { store.load() }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            problem = "无法读取 Windows 凭据或配置。已停止写入，原文件保留在 ${WinLocalStore.defaultStateFile().absolutePath}"
            return
        }
        ready = true
        if (smoke) {
            status = ""
            items = smokeMedia()
            data = WinAppSnapshot(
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
        sync()
        while (currentCoroutineContext().isActive) {
            delay(300_000)
            sync()
        }
    }

    fun change(transform: (WinAppSnapshot) -> WinAppSnapshot) {
        if (!ready) return
        data = transform(data)
        saves.trySend(data)
    }

    fun retrySave() {
        saves.trySend(data)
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
                val url = WinEmbyClient.normalizeBaseUrl(raw)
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
                withContext(Dispatchers.IO) { vault.put("server:${server.id}", server.accessToken) }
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

    fun select(id: String?) {
        if (id != null && data.servers.none { it.id == id }) return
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
        if (playing || pending.isNotEmpty()) {
            status = "请先结束播放或等待同步完成"
            return
        }
        val selected = data.active?.id == id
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
                    check(server.accessToken.isNotBlank()) { "缺少服务器授权，请重新登录" }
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

    private val counting = mutableMapOf<String, WinServerConfig>()
    private val serverChecks = Semaphore(3)

    fun countMedia(server: WinServerConfig) {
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
        if (server.accessToken.isBlank()) {
            library.clear()
            items = emptyList()
            status = "缺少服务器授权，请重新登录"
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
        val server = data.active ?: return
        task {
            try {
                val rows = emby.upcoming(server)
                if (data.active?.id == server.id) calendar = rows
            } catch (e: ApiProblem) {
                if (tab == Tab.Calendar && data.active?.id == server.id) status = "服务器未提供追剧日程，可手动添加"
            }
        }
    }

    private suspend fun resolve(item: WinMediaItem): Pair<WinServerConfig, WinMediaItem> {
        val server = data.servers.find { it.id == item.serverId } ?: data.active ?: error("请先连接媒体服务器")
        val result = emby.lookup(server, item) ?: error("当前服务器没有匹配片源")
        currentCoroutineContext().ensureActive()
        check(data.servers.any { it.id == server.id }) { "该服务器已移除" }
        return server to result
    }

    fun show(item: WinMediaItem?) {
        detailJob?.cancel()
        detail = item
        episodes = emptyList()
        if (item == null) return
        detailJob =
            task {
                val (server, found) = resolve(item)
                detail = found
                if (found.isSeries) {
                    val list = emby.episodes(server, found)
                    currentCoroutineContext().ensureActive()
                    episodes = list
                }
            }
    }

    fun openLink(link: com.yfuse.feature.player.ExternalStreamUrl.Accepted): Boolean {
        if (playing || !ycore.loaded) return false
        playing = true
        status = "正在打开外部视频…"
        playJob = task {
            try {
                playStreamLink(link) { status = "正在播放外部视频" }
                status = "已结束播放"
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // An address can contain private query parameters. Never display it in an error.
                status = "无法播放，请检查链接和视频格式。"
            } finally {
                playing = false
            }
        }
        return true
    }

    fun play(
        item: WinMediaItem,
        restart: Boolean = false,
    ) {
        if (item.isSeries) {
            show(item)
            return
        }
        if (!ycore.loaded) { status = ycore.detail; return }
        if (playing) {
            status = "请先结束当前播放"
            return
        }
        playing = true
        show(null)
        playJob =
            task {
                try {
                    status = "正在获取片源…"
                    val (server, result) = resolve(item)
                    val media =
                        if (result.isEpisode && result.seriesId != null) {
                            val ids = item.ids.ifEmpty { emby.detail(server, result.seriesId).ids }
                            result.copy(ids = ids)
                        } else {
                            result
                        }
                    val saved = data.history.firstOrNull { it.key == media.key || it.item().matches(media) }
                    val epoch = authVersion
                    val viewing = WinViewingTracker(media)
                    playback.run(
                        server,
                        media,
                        resumeMs(media, saved, restart),
                        data.autoSkip,
                        data.onlineMarkers,
                        duckActive = { epoch == authVersion && data.ducklogEnabled },
                        observe = viewing::observe,
                        record = { entry -> change { it.recordLocalPlayback(entry, viewing.snapshot(entry.completed)) } },
                        message = { status = it },
                    )
                    if (status.startsWith("正在播放")) status = "已结束播放"
                } finally {
                    playing = false
                }
            }
    }

    fun toggle(
        item: WinMediaItem,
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
                if (favorite && server != null) emby.setFavorite(server, item, add)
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
        item: WinMediaItem,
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

    suspend fun shutdown(): Boolean {
        playJob?.cancelAndJoin()
        pairJob?.cancelAndJoin()
        cloudJob?.cancelAndJoin()
        library.clear()
        infoJob?.cancelAndJoin()
        browseJob?.cancelAndJoin()
        detailJob?.cancelAndJoin()
        if (pending.isNotEmpty() || connecting) {
            status = "正在保存，请稍后退出"
            return false
        }
        writer.cancelAndJoin()
        if (ready) {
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
        return true
    }
}

internal fun Throwable.serverAccess(): ServerAccess = when ((this as? ApiProblem)?.status) {
    401 -> ServerAccess.Refused
    403 -> ServerAccess.Forbidden
    else -> ServerAccess.Unavailable
}
