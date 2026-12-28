import Foundation

public enum YfuseThemeMode: String, Codable, CaseIterable, Sendable {
    case system = "System"
    case dark = "Dark"
    case light = "Light"

    public var label: String {
        switch self {
        case .system: return "跟随系统"
        case .dark: return "深色"
        case .light: return "浅色"
        }
    }
}

public enum YfuseGlassStyle: String, Codable, CaseIterable, Sendable {
    case liquid = "Liquid"
    case frosted = "Frosted"

    public var label: String {
        switch self {
        case .liquid: return "液态玻璃"
        case .frosted: return "磨砂玻璃"
        }
    }
}

public struct IOSAppearance: Codable, Equatable, Sendable {
    public var theme: YfuseThemeMode
    public var glass: YfuseGlassStyle
    public var reduceTransparency: Bool
    public var reduceMotion: Bool
    public var largeText: Bool
    public var showFeature: Bool

    public init(
        theme: YfuseThemeMode = .dark,
        glass: YfuseGlassStyle = .liquid,
        reduceTransparency: Bool = false,
        reduceMotion: Bool = false,
        largeText: Bool = false,
        showFeature: Bool = true
    ) {
        self.theme = theme
        self.glass = glass
        self.reduceTransparency = reduceTransparency
        self.reduceMotion = reduceMotion
        self.largeText = largeText
        self.showFeature = showFeature
    }
}

public struct IOSServerConfig: Codable, Equatable, Identifiable, Sendable {
    public let id: String
    public var name: String
    public var baseUrl: String
    public var username: String
    public var userId: String
    public var serverKind: String
    public var movies: Int?
    public var series: Int?
    public var deviceId: String

    // Stored in iOS Keychain, never serialized to disk JSON.
    public var accessToken: String = ""

    enum CodingKeys: String, CodingKey {
        case id, name, baseUrl, username, userId, serverKind, movies, series, deviceId
    }

    public init(
        id: String,
        name: String,
        baseUrl: String,
        username: String = "",
        userId: String = "",
        accessToken: String = "",
        serverKind: String = "Emby",
        movies: Int? = nil,
        series: Int? = nil,
        deviceId: String = ""
    ) {
        self.id = id
        self.name = name
        self.baseUrl = baseUrl
        self.username = username
        self.userId = userId
        self.accessToken = accessToken
        self.serverKind = serverKind
        self.movies = movies
        self.series = series
        self.deviceId = deviceId
    }

    public var countsText: String {
        let m = movies.map(String.init) ?? "—"
        let s = series.map(String.init) ?? "—"
        return "电影 \(m)  ·  剧集 \(s)"
    }
}

public struct IOSMediaItem: Codable, Equatable, Identifiable, Sendable {
    public let id: String
    public let serverId: String
    public var title: String
    public var type: String
    public var year: Int?
    public var overview: String
    public var isFavorite: Bool
    public var played: Bool
    public var playedPercentage: Double?
    public var durationMs: Int64
    public var positionMs: Int64
    public var lastPlayed: Int64
    public var ids: [String: String]
    public var seriesId: String?
    public var season: Int?
    public var episode: Int?
    public var imageId: String
    public var premiere: String?

    public var key: String { "\(serverId):\(id)" }
    public var isEpisode: Bool { type == "Episode" }
    public var isSeries: Bool { type == "Series" }
    public var episodeLabel: String { isEpisode ? "S\(season ?? 0)E\(episode ?? 0)" : "" }

    public var facts: String {
        var parts: [String] = []
        if let year { parts.append(String(year)) }
        if isEpisode {
            parts.append(episodeLabel)
        } else if isSeries {
            parts.append("剧集")
        } else {
            parts.append("电影")
        }
        let mins = durationMs / 60_000
        if mins > 0 && !isSeries { parts.append("\(mins) 分钟") }
        return parts.joined(separator: "  ·  ")
    }

    public init(
        id: String,
        serverId: String,
        title: String,
        type: String = "Movie",
        year: Int? = nil,
        overview: String = "",
        isFavorite: Bool = false,
        played: Bool = false,
        playedPercentage: Double? = nil,
        durationMs: Int64 = 0,
        positionMs: Int64 = 0,
        lastPlayed: Int64 = 0,
        ids: [String: String] = [:],
        seriesId: String? = nil,
        season: Int? = nil,
        episode: Int? = nil,
        imageId: String? = nil,
        premiere: String? = nil
    ) {
        self.id = id
        self.serverId = serverId
        self.title = title
        self.type = type
        self.year = year
        self.overview = overview
        self.isFavorite = isFavorite
        self.played = played
        self.playedPercentage = playedPercentage
        self.durationMs = durationMs
        self.positionMs = positionMs
        self.lastPlayed = lastPlayed
        self.ids = ids
        self.seriesId = seriesId
        self.season = season
        self.episode = episode
        self.imageId = imageId ?? id
        self.premiere = premiere
    }

    public func toHistoryEntry() -> IOSHistoryEntry {
        IOSHistoryEntry(
            mediaId: id,
            serverId: serverId,
            title: title,
            type: type,
            year: year,
            progressPercent: played ? 100.0 : min(max(playedPercentage ?? 0.0, 0.0), 100.0),
            completed: played,
            updatedAtEpochMs: lastPlayed,
            media: self
        )
    }
}

public struct IOSHistoryEntry: Codable, Equatable, Identifiable, Sendable {
    public var id: String { key }
    public let mediaId: String
    public let serverId: String
    public var title: String
    public var type: String
    public var year: Int?
    public var progressPercent: Double
    public var completed: Bool
    public var updatedAtEpochMs: Int64
    public var media: IOSMediaItem?

    public var key: String { "\(serverId):\(mediaId)" }

    public var actionLabel: String {
        if completed { return "重播" }
        if progressPercent > 0 { return "续播 \(Int(progressPercent))%" }
        return "播放"
    }

    public func resolveItem() -> IOSMediaItem {
        media ?? IOSMediaItem(id: mediaId, serverId: serverId, title: title, type: type, year: year)
    }

    public init(
        mediaId: String,
        serverId: String,
        title: String,
        type: String = "Movie",
        year: Int? = nil,
        progressPercent: Double = 0.0,
        completed: Bool = false,
        updatedAtEpochMs: Int64 = 0,
        media: IOSMediaItem? = nil
    ) {
        self.mediaId = mediaId
        self.serverId = serverId
        self.title = title
        self.type = type
        self.year = year
        self.progressPercent = progressPercent
        self.completed = completed
        self.updatedAtEpochMs = updatedAtEpochMs
        self.media = media
    }
}

public struct IOSCalendarEntry: Codable, Equatable, Identifiable, Sendable {
    public let id: String
    public var title: String
    public var episodeLabel: String
    public var airDate: String
    public var platform: String
    public var serverId: String?

    public init(
        id: String = UUID().uuidString,
        title: String,
        episodeLabel: String,
        airDate: String,
        platform: String = "",
        serverId: String? = nil
    ) {
        self.id = id
        self.title = title
        self.episodeLabel = episodeLabel
        self.airDate = airDate
        self.platform = platform
        self.serverId = serverId
    }
}

public struct IOSAppSnapshot: Codable, Equatable, Sendable {
    public var servers: [IOSServerConfig]
    public var activeServerId: String?
    public var history: [IOSHistoryEntry]
    public var favorites: [IOSMediaItem]
    public var watchlist: [IOSMediaItem]
    public var calendar: [IOSCalendarEntry]
    public var deviceId: String
    public var hdrOutput: Bool
    public var dolbyVisionOutput: Bool
    public var spatialAudioOutput: Bool
    public var autoSkip: Bool
    public var appearance: IOSAppearance

    public var activeServer: IOSServerConfig? {
        servers.first(where: { $0.id == activeServerId }) ?? servers.first
    }

    public init(
        servers: [IOSServerConfig] = [],
        activeServerId: String? = nil,
        history: [IOSHistoryEntry] = [],
        favorites: [IOSMediaItem] = [],
        watchlist: [IOSMediaItem] = [],
        calendar: [IOSCalendarEntry] = [],
        deviceId: String = UUID().uuidString,
        hdrOutput: Bool = true,
        dolbyVisionOutput: Bool = true,
        spatialAudioOutput: Bool = true,
        autoSkip: Bool = false,
        appearance: IOSAppearance = IOSAppearance()
    ) {
        self.servers = servers
        self.activeServerId = activeServerId
        self.history = history
        self.favorites = favorites
        self.watchlist = watchlist
        self.calendar = calendar
        self.deviceId = deviceId
        self.hdrOutput = hdrOutput
        self.dolbyVisionOutput = dolbyVisionOutput
        self.spatialAudioOutput = spatialAudioOutput
        self.autoSkip = autoSkip
        self.appearance = appearance
    }

    public func searchPersonalMedia(_ text: String) -> [IOSMediaItem] {
        let query = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !query.isEmpty else { return [] }
        var keys = Set<String>()
        return (watchlist + favorites + history.map { $0.resolveItem() }).filter {
            $0.title.localizedCaseInsensitiveContains(query) && keys.insert($0.key).inserted
        }
    }

    public func recentHistory(limit: Int = 12) -> [IOSHistoryEntry] {
        var seen = Set<String>()
        var result: [IOSHistoryEntry] = []
        for entry in history.sorted(by: { $0.updatedAtEpochMs > $1.updatedAtEpochMs }) {
            let dedupKey = entry.media?.seriesId.map { "\(entry.serverId):series:\($0)" } ?? entry.key
            if seen.insert(dedupKey).inserted {
                result.append(entry)
                if result.count >= limit { break }
            }
        }
        return result
    }

    public mutating func removeServer(id: String) {
        servers.removeAll { $0.id == id }
        if activeServerId == id {
            activeServerId = servers.first?.id
        }
        history.removeAll { $0.serverId == id }
        favorites.removeAll { $0.serverId == id }
        watchlist.removeAll { $0.serverId == id }
        calendar.removeAll { $0.serverId == id }
    }
}
