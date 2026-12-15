package com.yfuse.harmony.entry.provider

import std.collection.*
import com.yfuse.harmony.entry.data.*
import com.yfuse.harmony.entry.storage.*
import com.yfuse.harmony.entry.network.*

/** One foreground UI session. Generation guards prevent late requests replacing a newer page. */
public class ConnectedMediaSession {
    public let registry: ServerRegistry
    private let repository: MediaRepository
    private let progress: PlaybackProgressStore
    public var changed: () -> Unit = { => }
    public var items: ArrayList<MediaItemModel> = ArrayList<MediaItemModel>()
    public var selected: Option<MediaDetailModel> = None
    public var activeServer: Option<SavedServer> = None
    public var source: String = ""
    public var sourceId: String = ""
    public var sources: ArrayList<MediaSourceModel> = ArrayList<MediaSourceModel>()
    public var resumeMs: Int64 = 0
    public var loading: Bool = false
    public var ready: Bool = false
    public var error: String = ""
    public var hasMore: Bool = false
    public let pages = MediaPageWindow()
    public var route: Int64 = 0
    private var requestedDetail: Option<MediaItemModel> = None
    private var restartDetail: Bool = false
    public var detailFailed: Bool = false
    private var checkpointRevision: Int64 = 0
    public var draftQuery: String = ""
    private var query: String = ""
    private var generation: Int64 = 0
    private var checkpointMs: Int64 = -15000

    public init(documents: StringPreferenceStore, secrets: SecretStore, references: SecretReferenceFactory, transport: HttpTransport) {
        registry = ServerRegistry(secrets, PreferenceRegistryDocumentStore(documents), JsonRegistryCodec(), references)
        repository = MediaRepository(transport, registry)
        progress = PlaybackProgressStore(documents)
    }
    private func failed(problem: ApiFailure): Unit {
        detailFailed = route == 1
        loading = false; error = problem.message; changed()
    }
    private func resetServer(): Unit {
        generation++; checkpointRevision++
        route = 0; selected = None; requestedDetail = None; restartDetail = false
        source = ""; sourceId = ""; resumeMs = 0; checkpointMs = -15000; detailFailed = false
        sources.clear(); items.clear(); pages.reset()
        hasMore = false; loading = false; query = ""; draftQuery = ""; error = ""
    }
    public func restore(): Unit {
        ready = false
        let previousServerId = match (activeServer) { case Some(value) => value.id; case None => "" }
        match (registry.restore()) {
            case Failure(problem) => resetServer(); activeServer = None; failed(problem); return
            case Success(_) => ready = true
        }
        activeServer = None
        for (server in registry.servers) {
            if (server.id == registry.defaultServerId) { activeServer = Some(server) }
        }
        let restoredServerId = match (activeServer) { case Some(value) => value.id; case None => "" }
        if (restoredServerId != previousServerId) {
            resetServer()
        }
        match (progress.restore()) {
            case Failure(problem) => error = problem.message
            case Success(_) => ()
        }
        if (restartDetail && route == 1) { retryDetail(); return }
        changed()
    }
    public func login(kind: ProviderKind, endpoint: String, user: String, password: String, cleartext: Bool): Unit {
        if (!ready || loading) { return }
        generation++; let request = generation
        loading = true; error = ""; changed()
        repository.login(kind, endpoint, user, password, cleartext, { result =>
            if (request != generation) { return }
            match (result) {
                case Failure(problem) => failed(problem)
                case Success(server) => loading = false; chooseServer(server)
            }
        })
    }
    public func chooseServer(server: SavedServer): Unit {
        if (!ready) { return }
        match (registry.setDefault(server.id)) {
            case Failure(problem) => failed(problem)
            case Success(_) =>
                resetServer(); activeServer = Some(server); load("")
        }
    }
    public func load(value: String, offset!: Int64 = 0): Unit {
        if (!ready) { return }
        let server = match (activeServer) { case Some(value) => value; case None => return }
        generation++; let request = generation
        if (value != query) { items.clear(); pages.reset(); hasMore = false }
        route = 0; selected = None; requestedDetail = None; source = ""; query = value
        loading = true; error = ""
        changed()
        repository.search(server, value, offset, 60, { result =>
            if (request != generation) { return }
            match (result) {
                case Failure(problem) => failed(problem)
                case Success(page) =>
                    if (page.items.isEmpty() && offset > pages.start) {
                        hasMore = false
                    } else {
                        pages.commit(offset)
                        items = page.items
                        hasMore = !items.isEmpty() && offset + items.size < page.totalCount
                    }
                    loading = false; changed()
            }
        })
    }
    public func refresh(): Unit { if (!loading) { load(query, offset: pages.start) } }
    public func more(): Unit { if (!loading && hasMore) { load(query, offset: pages.start + items.size) } }
    public func previous(): Unit {
        if (!loading && pages.hasPrevious()) { load(query, offset: pages.previousOffset()) }
    }
    public func retryDetail(): Unit {
        if (!ready || loading || route != 1) { return }
        restartDetail = false
        match (requestedDetail) {
            case Some(item) => open(item)
            case None => back()
        }
    }
    public func open(item: MediaItemModel): Unit {
        if (!ready) { return }
        let server = match (activeServer) { case Some(value) => value; case None => return }
        if (item.serverId != server.id) { return }
        generation++; let request = generation
        requestedDetail = Some(item); restartDetail = false; detailFailed = false
        route = 1; selected = None; sources = ArrayList<MediaSourceModel>(); loading = true; error = ""; changed()
        repository.detail(server, item.id, { result =>
            if (request != generation) { return }
            match (result) {
                case Failure(problem) => failed(problem)
                case Success(detail) =>
                    selected = Some(detail)
                    resumeMs = progress.position(server.id, detail.item.id, detail.resumePositionMs, detail.resumeUpdatedAtMs)
                    if (detail.durationMs > 0 && resumeMs >= detail.durationMs) { resumeMs = 0 }
                    changed()
                    repository.playbackSources(server, detail.item.id, "{}", { sourceResult =>
                        if (request != generation) { return }
                        match (sourceResult) {
                            case Failure(problem) => failed(problem)
                            case Success(values) => sources = values; loading = false; changed()
                        }
                    })
            }
        })
    }
    public func play(selectedSourceId!: String = ""): Unit {
        if (!ready || loading) { return }
        let server = match (activeServer) { case Some(value) => value; case None => return }
        let detail = match (selected) { case Some(value) => value; case None => return }
        generation++; let request = generation
        loading = true; error = ""; detailFailed = false; changed()
        repository.playbackSources(server, detail.item.id, "{}", { result =>
            if (request != generation) { return }
            match (result) {
                case Failure(problem) => failed(problem)
                case Success(sources) =>
                    if (sources.isEmpty()) {
                        failed(ApiFailure(FailureKind.NotFound, "此条目没有可播放片源，请打开具体电影或单集")); return
                    }
                    var chosen = sources[0]
                    if (!selectedSourceId.isEmpty()) {
                        var found = false
                        for (candidate in sources) {
                            if (candidate.id == selectedSourceId) { chosen = candidate; found = true }
                        }
                        if (!found) { failed(ApiFailure(FailureKind.NotFound, "所选片源已失效，请重新打开详情")); return }
                    }
                    match (repository.playbackUrl(server, chosen)) {
                        case Failure(problem) => failed(problem)
                        case Success(url) =>
                            source = url; sourceId = chosen.id
                            if (detail.durationMs > 0 && resumeMs >= detail.durationMs) { resumeMs = 0 }
                            checkpointMs = -15000; route = 2; loading = false; changed()
                    }
            }
        })
    }
    public func checkpoint(positionMs: Int64, paused: Bool, force: Bool): Unit {
        if (route != 2 || positionMs < 0) { return }
        if (!force && positionMs >= checkpointMs && positionMs - checkpointMs < 15000) { return }
        checkpointMs = positionMs; checkpointRevision++
        let revision = checkpointRevision
        let server = match (activeServer) { case Some(value) => value; case None => return }
        let detail = match (selected) { case Some(value) => value; case None => return }
        resumeMs = if (detail.durationMs > 0 && positionMs >= detail.durationMs) { 0 } else { positionMs }
        let sent = PlaybackCheckpoint.capture(positionMs)
        let savedLocally = match (progress.save(server.id, detail.item.id, sent)) {
            case Failure(problem) => error = problem.message; changed(); false
            case Success(_) => true
        }
        let request = generation
        repository.progress(server, detail.item.id, sourceId, positionMs, paused, { result =>
            let stillVisible = request == generation && revision == checkpointRevision
            match (result) {
                case Failure(_) =>
                    if (!stillVisible) { return }
                    error = if (savedLocally) { "服务器进度暂未同步；本机续播记录已保存" }
                        else { "本机和服务器均未能保存播放进度，请检查存储与网络" }
                    changed()
                case Success(_) =>
                    if (savedLocally) {
                        match (progress.save(server.id, detail.item.id, sent, confirmed: true)) {
                            case Failure(problem) => if (stillVisible) { error = problem.message; changed() }
                            case Success(_) => if (stillVisible) { error = ""; changed() }
                        }
                    }
            }
        })
    }
    public func back(): Unit {
        loading = false
        source = ""
        if (route == 2) {
            // Show the final receipt on this detail only. Persistence is independent of navigation.
            route = 1
        } else {
            generation++
            route = 0; selected = None; requestedDetail = None
            restartDetail = false; detailFailed = false; error = ""
        }
        changed()
    }
    public func leave(): Unit {
        generation++
        restartDetail = route == 1 && loading
        if (route == 2) { route = 1 }
        loading = false; source = ""; changed = { => }
    }
}
