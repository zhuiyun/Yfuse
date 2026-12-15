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
    public var route: Int64 = 0
    public var draftQuery: String = ""
    private var query: String = ""
    private var generation: Int64 = 0
    private var checkpointMs: Int64 = -15000

    public init(documents: StringPreferenceStore, secrets: SecretStore, references: SecretReferenceFactory, transport: HttpTransport) {
        registry = ServerRegistry(secrets, PreferenceRegistryDocumentStore(documents), JsonRegistryCodec(), references)
        repository = MediaRepository(transport, registry)
        progress = PlaybackProgressStore(documents)
    }
    private func failed(problem: ApiFailure): Unit { loading = false; error = problem.message; changed() }
    public func restore(): Unit {
        ready = false
        let previousServerId = match (activeServer) { case Some(value) => value.id; case None => "" }
        match (registry.restore()) {
            case Failure(problem) => failed(problem); return
            case Success(_) => ready = true
        }
        match (progress.restore()) {
            case Failure(problem) => error = problem.message
            case Success(_) => ()
        }
        activeServer = None
        for (server in registry.servers) {
            if (server.id == registry.defaultServerId) { activeServer = Some(server) }
        }
        let restoredServerId = match (activeServer) { case Some(value) => value.id; case None => "" }
        if (restoredServerId != previousServerId) {
            generation++; route = 0; selected = None; source = ""; items = ArrayList<MediaItemModel>()
        }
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
                generation++; activeServer = Some(server); items = ArrayList<MediaItemModel>()
                hasMore = false; draftQuery = ""; load("")
        }
    }
    public func load(value: String, append!: Bool = false): Unit {
        if (!ready) { return }
        let server = match (activeServer) { case Some(value) => value; case None => return }
        generation++; let request = generation
        let refreshing = !append && value == query
        route = 0; selected = None; source = ""; query = value
        loading = true; error = ""
        if (!append && !refreshing) { items = ArrayList<MediaItemModel>(); hasMore = false }
        let start = if (append) { items.size } else { 0 }
        changed()
        repository.search(server, value, start, 60, { result =>
            if (request != generation) { return }
            match (result) {
                case Failure(problem) => failed(problem)
                case Success(page) =>
                    let next = ArrayList<MediaItemModel>()
                    if (append) { for (item in items) { next.add(item) } }
                    for (item in page.items) { next.add(item) }
                    items = next; hasMore = !page.items.isEmpty() && next.size < page.totalCount
                    loading = false; changed()
            }
        })
    }
    public func refresh(): Unit { if (!loading) { load(query) } }
    public func more(): Unit { if (!loading && hasMore) { load(query, append: true) } }
    public func open(item: MediaItemModel): Unit {
        if (!ready) { return }
        let server = match (activeServer) { case Some(value) => value; case None => return }
        if (item.serverId != server.id) { return }
        generation++; let request = generation
        route = 1; selected = None; sources = ArrayList<MediaSourceModel>(); loading = true; error = ""; changed()
        repository.detail(server, item.id, { result =>
            if (request != generation) { return }
            match (result) {
                case Failure(problem) => failed(problem)
                case Success(detail) =>
                    selected = Some(detail); changed()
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
        loading = true; error = ""; changed()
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
                            resumeMs = progress.position(server.id, detail.item.id, detail.resumePositionMs)
                            if (detail.durationMs > 0 && resumeMs >= detail.durationMs) { resumeMs = 0 }
                            checkpointMs = -15000; route = 2; loading = false; changed()
                    }
            }
        })
    }
    public func checkpoint(positionMs: Int64, paused: Bool, force: Bool): Unit {
        if (route != 2 || positionMs < 0) { return }
        if (!force && positionMs >= checkpointMs && positionMs - checkpointMs < 15000) { return }
        checkpointMs = positionMs
        let server = match (activeServer) { case Some(value) => value; case None => return }
        let detail = match (selected) { case Some(value) => value; case None => return }
        var savedLocally = false
        match (progress.save(server.id, detail.item.id, positionMs)) {
            case Failure(problem) => error = problem.message; changed()
            case Success(_) => savedLocally = true
        }
        let request = generation
        repository.progress(server, detail.item.id, sourceId, positionMs, paused, { result =>
            if (request != generation) { return }
            match (result) {
                case Failure(_) =>
                    error = if (savedLocally) { "服务器进度暂未同步；本机续播记录已保存" }
                        else { "本机和服务器均未能保存播放进度，请检查存储与网络" }
                    changed()
                case Success(_) => ()
            }
        })
    }
    public func back(): Unit {
        generation++
        loading = false
        source = ""
        error = ""
        if (route == 2) { route = 1 } else { route = 0; selected = None }
        changed()
    }
    public func leave(): Unit { generation++; if (route == 2) { route = 1 }; loading = false; source = ""; changed = { => } }
}
