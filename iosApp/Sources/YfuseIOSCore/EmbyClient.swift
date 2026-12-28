import Foundation

public struct IOSStreamChoice: Equatable, Sendable {
    public let url: URL
    public let playSessionId: String
    public let mediaSourceId: String
    public let isTranscode: Bool
}

public enum EmbyClientError: Error, LocalizedError, Equatable {
    case invalidURL
    case crossOriginBlocked
    case httpStatus(Int)
    case malformedPayload

    public var errorDescription: String? {
        switch self {
        case .invalidURL: return "请填写有效的 HTTP 或 HTTPS 服务器地址"
        case .crossOriginBlocked: return "不允许跨站播放地址"
        case .httpStatus(401): return "授权已过期或账号密码错误，请重新登录"
        case .httpStatus(403): return "没有访问权限"
        case .httpStatus(let code): return "请求失败（HTTP \(code)）"
        case .malformedPayload: return "服务器返回数据格式异常"
        }
    }
}

public final class IOSEmbyClient {
    private let session: URLSession
    private let appVersion: String

    public init(session: URLSession = .shared, appVersion: String = Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "3.2.4") {
        self.session = session
        self.appVersion = appVersion
    }

    public static func normalizeBaseURL(_ raw: String) throws -> String {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
            .trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        guard let components = URLComponents(string: trimmed),
              let scheme = components.scheme?.lowercased(),
              scheme == "http" || scheme == "https",
              let host = components.host, !host.isEmpty,
              components.user == nil,
              components.password == nil,
              components.query == nil,
              components.fragment == nil else {
            throw EmbyClientError.invalidURL
        }
        return trimmed
    }

    public static func safeStreamURL(base: String, path: String) throws -> URL {
        guard let origin = URL(string: base) else { throw EmbyClientError.invalidURL }
        let candidate: URL?
        if path.hasPrefix("http://") || path.hasPrefix("https://") {
            candidate = URL(string: path)
        } else if path.hasPrefix("//") {
            throw EmbyClientError.crossOriginBlocked
        } else {
            let trimmedBase = base.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
            let trimmedPath = path.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
            candidate = URL(string: "\(trimmedBase)/\(trimmedPath)")
        }
        guard let resolved = candidate,
              resolved.scheme == origin.scheme,
              resolved.host == origin.host,
              resolved.port == origin.port,
              resolved.user == nil else {
            throw EmbyClientError.crossOriginBlocked
        }
        return resolved
    }

    private func authHeaders(for server: IOSServerConfig) -> [String: String] {
        let device = server.deviceId.isEmpty ? "ios-device" : server.deviceId
        let info = "MediaBrowser Client=\"Yfuse iOS\", Device=\"iPhone/iPad\", DeviceId=\"\(device)\", Version=\"\(appVersion)\""
        if server.serverKind == "Jellyfin" {
            let value = server.accessToken.isEmpty ? info : "\(info), Token=\"\(server.accessToken)\""
            return ["Authorization": value]
        }
        var headers = ["X-Emby-Authorization": info]
        if !server.accessToken.isEmpty {
            headers["X-Emby-Token"] = server.accessToken
        }
        return headers
    }

    private func requestJSON(_ request: URLRequest) async throws -> [String: Any] {
        let (data, response) = try await session.data(for: request)
        guard let http = response as? HTTPURLResponse else { throw EmbyClientError.malformedPayload }
        guard (200..<300).contains(http.statusCode) else { throw EmbyClientError.httpStatus(http.statusCode) }
        guard let obj = try JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            throw EmbyClientError.malformedPayload
        }
        return obj
    }

    public func authenticate(
        name: String,
        rawURL: String,
        username: String,
        password: String,
        kind: String,
        deviceId: String
    ) async throws -> IOSServerConfig {
        let base = try Self.normalizeBaseURL(rawURL)
        let draft = IOSServerConfig(
            id: UUID().uuidString,
            name: name.trimmingCharacters(in: .whitespaces).isEmpty ? base : name.trimmingCharacters(in: .whitespaces),
            baseUrl: base,
            serverKind: kind,
            deviceId: deviceId
        )
        guard let url = URL(string: "\(base)/Users/AuthenticateByName") else { throw EmbyClientError.invalidURL }
        var req = URLRequest(url: url)
        req.httpMethod = "POST"
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        for (k, v) in authHeaders(for: draft) { req.setValue(v, forHTTPHeaderField: k) }
        req.httpBody = try JSONSerialization.data(withJSONObject: [
            "Username": username.trimmingCharacters(in: .whitespaces),
            "Pw": password,
        ])
        let obj = try await requestJSON(req)
        guard let user = obj["User"] as? [String: Any],
              let userId = user["Id"] as? String, !userId.isEmpty,
              let token = obj["AccessToken"] as? String, !token.isEmpty else {
            throw EmbyClientError.malformedPayload
        }
        var authed = draft
        authed.username = (user["Name"] as? String) ?? username
        authed.userId = userId
        authed.accessToken = token
        return authed
    }

    public func browse(server: IOSServerConfig, query: String = "", start: Int = 0, limit: Int = 48) async throws -> [IOSMediaItem] {
        var components = URLComponents(string: "\(server.baseUrl)/Users/\(server.userId)/Items")
        var items = [
            URLQueryItem(name: "Recursive", value: "true"),
            URLQueryItem(name: "IncludeItemTypes", value: "Movie,Series"),
            URLQueryItem(name: "SortBy", value: "DateCreated"),
            URLQueryItem(name: "SortOrder", value: "Descending"),
            URLQueryItem(name: "StartIndex", value: "\(start)"),
            URLQueryItem(name: "Limit", value: "\(limit)"),
            URLQueryItem(name: "Fields", value: "Overview,ProviderIds,PremiereDate,UserData"),
        ]
        if !query.trimmingCharacters(in: .whitespaces).isEmpty {
            items.append(URLQueryItem(name: "SearchTerm", value: query.trimmingCharacters(in: .whitespaces)))
        }
        components?.queryItems = items
        guard let url = components?.url else { throw EmbyClientError.invalidURL }
        var req = URLRequest(url: url)
        for (k, v) in authHeaders(for: server) { req.setValue(v, forHTTPHeaderField: k) }
        let obj = try await requestJSON(req)
        let rawItems = (obj["Items"] as? [[String: Any]]) ?? []
        return rawItems.compactMap { parseItem($0, serverId: server.id) }
    }

    public func stream(
        server: IOSServerConfig,
        item: IOSMediaItem,
        forceHLS: Bool,
        hdr: AppleHDRNegotiation = AppleHDRNegotiation()
    ) async throws -> IOSStreamChoice {
        guard let url = URL(string: "\(server.baseUrl)/Items/\(item.id)/PlaybackInfo?UserId=\(server.userId)") else {
            throw EmbyClientError.invalidURL
        }
        var req = URLRequest(url: url)
        req.httpMethod = "POST"
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        for (k, v) in authHeaders(for: server) { req.setValue(v, forHTTPHeaderField: k) }
        let body: [String: Any] = [
            "UserId": server.userId,
            "IsPlayback": true,
            "AutoOpenLiveStream": true,
            "MaxStreamingBitrate": 140_000_000,
            "EnableDirectPlay": !forceHLS,
            "EnableDirectStream": !forceHLS,
            "EnableTranscoding": true,
            "DeviceProfile": AppleDeviceProfileBuilder.build(clientName: "Yfuse iOS", forceHLS: forceHLS, hdr: hdr),
        ]
        req.httpBody = try JSONSerialization.data(withJSONObject: body)
        let info = try await requestJSON(req)
        guard let sources = info["MediaSources"] as? [[String: Any]], let source = sources.first else {
            throw EmbyClientError.malformedPayload
        }
        let playSessionId = (info["PlaySessionId"] as? String) ?? UUID().uuidString
        let sourceId = (source["Id"] as? String) ?? item.id
        let supportsDirect = (source["SupportsDirectPlay"] as? Bool) ?? false
        let useHLS = forceHLS || !supportsDirect
        let rawPath = useHLS
            ? ((source["TranscodingUrl"] as? String) ?? "/Videos/\(item.id)/master.m3u8")
            : "/Videos/\(item.id)/stream"
        let baseStream = try Self.safeStreamURL(base: server.baseUrl, path: rawPath)
        var components = URLComponents(url: baseStream, resolvingAgainstBaseURL: false)
        var queryItems = components?.queryItems ?? []
        func appendIfMissing(_ name: String, _ value: String) {
            if !queryItems.contains(where: { $0.name == name }) {
                queryItems.append(URLQueryItem(name: name, value: value))
            }
        }
        appendIfMissing("api_key", server.accessToken)
        appendIfMissing("DeviceId", server.deviceId)
        appendIfMissing("MediaSourceId", sourceId)
        appendIfMissing("PlaySessionId", playSessionId)
        if !useHLS {
            appendIfMissing("Static", "true")
        } else if source["TranscodingUrl"] == nil {
            appendIfMissing("VideoCodec", hdr.hdrEnabled ? "hevc,h264" : "h264")
            appendIfMissing("AudioCodec", hdr.spatialAudioEnabled ? "eac3,ac3,aac" : "aac")
            appendIfMissing("SegmentContainer", hdr.hdrEnabled ? "mp4" : "ts")
        }
        components?.queryItems = queryItems
        guard let finalURL = components?.url else { throw EmbyClientError.invalidURL }
        return IOSStreamChoice(url: finalURL, playSessionId: playSessionId, mediaSourceId: sourceId, isTranscode: useHLS)
    }

    public func posterURL(server: IOSServerConfig, item: IOSMediaItem, backdrop: Bool = false) -> URL? {
        let kind = backdrop ? "Backdrop/0" : "Primary"
        let maxWidth = backdrop ? 1280 : 400
        return URL(string: "\(server.baseUrl)/Items/\(item.imageId)/Images/\(kind)?maxWidth=\(maxWidth)&quality=86&api_key=\(server.accessToken)")
    }

    private func parseItem(_ obj: [String: Any], serverId: String) -> IOSMediaItem? {
        guard let id = obj["Id"] as? String, !id.isEmpty else { return nil }
        let userData = (obj["UserData"] as? [String: Any]) ?? [:]
        let runTimeTicks = (obj["RunTimeTicks"] as? Int64) ?? Int64((obj["RunTimeTicks"] as? Int) ?? 0)
        let posTicks = (userData["PlaybackPositionTicks"] as? Int64) ?? Int64((userData["PlaybackPositionTicks"] as? Int) ?? 0)
        let seriesName = obj["SeriesName"] as? String
        let name = obj["Name"] as? String
        let title = [seriesName, name].compactMap { $0 }.joined(separator: " · ")
        return IOSMediaItem(
            id: id,
            serverId: serverId,
            title: title.isEmpty ? id : title,
            type: (obj["Type"] as? String) ?? "Movie",
            year: obj["ProductionYear"] as? Int,
            overview: (obj["Overview"] as? String) ?? "",
            isFavorite: (userData["IsFavorite"] as? Bool) ?? false,
            played: (userData["Played"] as? Bool) ?? false,
            playedPercentage: userData["PlayedPercentage"] as? Double,
            durationMs: runTimeTicks / 10_000,
            positionMs: posTicks / 10_000,
            seriesId: obj["SeriesId"] as? String,
            season: obj["ParentIndexNumber"] as? Int,
            episode: obj["IndexNumber"] as? Int,
            imageId: (obj["SeriesId"] as? String) ?? id,
            premiere: (obj["PremiereDate"] as? String).map { String($0.prefix(10)) }
        )
    }
}
