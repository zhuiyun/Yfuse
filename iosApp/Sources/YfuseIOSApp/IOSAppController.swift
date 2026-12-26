#if os(iOS)
import Combine
import Foundation
import SwiftUI

#if canImport(YfuseIOSCore)
import YfuseIOSCore
#endif

enum IOSTab: String, CaseIterable, Identifiable {
    case library = "媒体库"
    case home = "首页"
    case watching = "观看"
    case servers = "服务器"
    case profile = "我的"
    case search = "搜索"

    var id: String { rawValue }

    var icon: String {
        switch self {
        case .library: return "square.grid.2x2"
        case .home: return "house"
        case .watching: return "play.circle"
        case .servers: return "server.rack"
        case .profile: return "person"
        case .search: return "magnifyingglass"
        }
    }

    static var mainTabs: [IOSTab] {
        [.library, .home, .watching, .servers, .profile]
    }
}

enum IOSSubPage: Identifiable, Hashable {
    case calendar
    case lists
    case appearance
    case playback
    case diagnostics

    var id: Self { self }
}

@MainActor
final class IOSAppController: ObservableObject {
    @Published var snapshot: IOSAppSnapshot
    @Published var activeTab: IOSTab = .library
    @Published var activeSubPage: IOSSubPage?
    @Published var libraryItems: [IOSMediaItem] = []
    @Published var searchQuery: String = ""
    @Published var searchResults: [IOSMediaItem] = []
    @Published var selectedDetailItem: IOSMediaItem?
    @Published var activePlaybackTitle: String = ""
    @Published var isShowingPlayer: Bool = false
    @Published var isLoading: Bool = false
    @Published var statusMessage: String?
    @Published var errorMessage: String?
    @Published var showAddServerSheet: Bool = false
    @Published var showOpenLinkSheet: Bool = false

    let emby: IOSEmbyClient
    let store: IOSLocalStore
    let player: YCoreIOSPlayerBridge

    init(
        emby: IOSEmbyClient = IOSEmbyClient(),
        store: IOSLocalStore = IOSLocalStore(fileURL: IOSLocalStore.defaultStateURL(), vault: AppleKeychainVault()),
        player: YCoreIOSPlayerBridge? = nil
    ) {
        self.emby = emby
        self.store = store
        self.player = player ?? YCoreIOSPlayerBridge()
        self.snapshot = (try? store.load()) ?? IOSAppSnapshot()
        syncHDRPreferencesToPlayer()
    }

    var hdrNegotiation: AppleHDRNegotiation {
        AppleHDRNegotiation(
            hdrEnabled: snapshot.hdrOutput,
            dolbyVisionEnabled: snapshot.dolbyVisionOutput,
            spatialAudioEnabled: snapshot.spatialAudioOutput
        )
    }

    func onLaunch() {
        player.refreshDisplayCapabilities()
        if snapshot.activeServer != nil {
            Task { await refreshLibrary() }
        }
    }

    func persist() {
        do {
            try store.save(snapshot)
        } catch {
            errorMessage = "保存本地配置失败：\(error.localizedDescription)"
        }
    }

    func syncHDRPreferencesToPlayer() {
        player.applyHDRPreferences(hdrNegotiation)
    }

    func updateHDRPreferences(hdr: Bool? = nil, dolbyVision: Bool? = nil, spatialAudio: Bool? = nil) {
        if let hdr { snapshot.hdrOutput = hdr }
        if let dolbyVision { snapshot.dolbyVisionOutput = dolbyVision }
        if let spatialAudio { snapshot.spatialAudioOutput = spatialAudio }
        persist()
        syncHDRPreferencesToPlayer()
    }

    func updateAppearance(_ mutate: (inout IOSAppearance) -> Void) {
        mutate(&snapshot.appearance)
        persist()
    }

    func refreshLibrary() async {
        guard let server = snapshot.activeServer else {
            libraryItems = []
            return
        }
        isLoading = true
        errorMessage = nil
        defer { isLoading = false }
        do {
            let items = try await emby.browse(server: server, limit: 60)
            libraryItems = items
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    func runSearch() async {
        let q = searchQuery.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !q.isEmpty else {
            searchResults = []
            return
        }
        guard let server = snapshot.activeServer else {
            searchResults = libraryItems.filter { $0.title.localizedCaseInsensitiveContains(q) }
            return
        }
        isLoading = true
        errorMessage = nil
        defer { isLoading = false }
        do {
            searchResults = try await emby.browse(server: server, query: q, limit: 48)
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    func addServer(name: String, rawURL: String, username: String, password: String, kind: String) async -> Bool {
        isLoading = true
        errorMessage = nil
        defer { isLoading = false }
        do {
            let config = try await emby.authenticate(
                name: name,
                rawURL: rawURL,
                username: username,
                password: password,
                kind: kind,
                deviceId: snapshot.deviceId
            )
            snapshot.servers.append(config)
            snapshot.activeServerId = config.id
            persist()
            statusMessage = "已连接 \(config.name)"
            await refreshLibrary()
            return true
        } catch {
            errorMessage = error.localizedDescription
            return false
        }
    }

    func selectServer(_ server: IOSServerConfig) {
        snapshot.activeServerId = server.id
        persist()
        Task { await refreshLibrary() }
    }

    func deleteServer(_ server: IOSServerConfig) {
        snapshot.removeServer(id: server.id)
        persist()
        Task { await refreshLibrary() }
    }

    func toggleFavorite(_ item: IOSMediaItem) {
        if let idx = snapshot.favorites.firstIndex(where: { $0.key == item.key }) {
            snapshot.favorites.remove(at: idx)
        } else {
            var copy = item
            copy.isFavorite = true
            snapshot.favorites.insert(copy, at: 0)
        }
        persist()
    }

    func toggleWatchlist(_ item: IOSMediaItem) {
        if let idx = snapshot.watchlist.firstIndex(where: { $0.key == item.key }) {
            snapshot.watchlist.remove(at: idx)
        } else {
            snapshot.watchlist.insert(item, at: 0)
        }
        persist()
    }

    func isFavorite(_ item: IOSMediaItem) -> Bool {
        snapshot.favorites.contains(where: { $0.key == item.key })
    }

    func isInWatchlist(_ item: IOSMediaItem) -> Bool {
        snapshot.watchlist.contains(where: { $0.key == item.key })
    }

    func playMediaItem(_ item: IOSMediaItem, forceHLS: Bool = false) async {
        guard let server = snapshot.servers.first(where: { $0.id == item.serverId }) ?? snapshot.activeServer else {
            errorMessage = "未找到对应的媒体服务器"
            return
        }
        isLoading = true
        errorMessage = nil
        defer { isLoading = false }
        do {
            let choice = try await emby.stream(server: server, item: item, forceHLS: forceHLS, hdr: hdrNegotiation)
            var historyEntry = item.toHistoryEntry()
            historyEntry.updatedAtEpochMs = Int64(Date().timeIntervalSince1970 * 1000)
            snapshot.history.removeAll { $0.key == historyEntry.key }
            snapshot.history.insert(historyEntry, at: 0)
            persist()

            activePlaybackTitle = item.title
            player.open(url: choice.url, title: item.title, startPositionMs: item.positionMs)
            isShowingPlayer = true
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    func openExternalLink(_ rawURL: String, title: String) -> String? {
        switch ExternalStreamURLValidator.validate(rawURL) {
        case .rejected(let reason):
            return reason
        case .accepted(let url):
            let displayTitle = title.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                ? (url.lastPathComponent.isEmpty ? "网络视频" : url.lastPathComponent)
                : title.trimmingCharacters(in: .whitespacesAndNewlines)
            activePlaybackTitle = displayTitle
            player.open(url: url, title: displayTitle)
            isShowingPlayer = true
            return nil
        }
    }

    func closePlayer() {
        player.stop()
        isShowingPlayer = false
    }

    func posterURL(for item: IOSMediaItem, backdrop: Bool = false) -> URL? {
        guard let server = snapshot.servers.first(where: { $0.id == item.serverId }) ?? snapshot.activeServer else {
            return nil
        }
        return emby.posterURL(server: server, item: item, backdrop: backdrop)
    }
}
#endif
