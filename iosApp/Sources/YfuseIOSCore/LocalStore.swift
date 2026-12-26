import Foundation

public final class IOSLocalStore {
    private let fileURL: URL
    private let backupURL: URL
    private let vault: SecretVault
    public private(set) var restoredFromBackup = false

    public init(fileURL: URL, vault: SecretVault) {
        self.fileURL = fileURL
        self.backupURL = fileURL.appendingPathExtension("bak")
        self.vault = vault
    }

    public static func defaultStateURL() -> URL {
        let base = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
            ?? URL(fileURLWithPath: NSTemporaryDirectory(), isDirectory: true)
        return base.appendingPathComponent("Yfuse", isDirectory: true).appendingPathComponent("state.json")
    }

    public func load() throws -> IOSAppSnapshot {
        let fm = FileManager.default
        guard fm.fileExists(atPath: fileURL.path) || fm.fileExists(atPath: backupURL.path) else {
            return IOSAppSnapshot()
        }
        var snapshot: IOSAppSnapshot
        do {
            let data = try Data(contentsOf: fileURL)
            snapshot = try JSONDecoder().decode(IOSAppSnapshot.self, from: data)
        } catch {
            let backupData = try Data(contentsOf: backupURL)
            snapshot = try JSONDecoder().decode(IOSAppSnapshot.self, from: backupData)
            restoredFromBackup = true
            if fm.fileExists(atPath: fileURL.path) {
                let damaged = fileURL.deletingLastPathComponent()
                    .appendingPathComponent("state-\(Int64(Date().timeIntervalSince1970 * 1000)).damaged")
                try? fm.moveItem(at: fileURL, to: damaged)
            }
        }
        for idx in snapshot.servers.indices {
            let id = snapshot.servers[idx].id
            snapshot.servers[idx].accessToken = try vault.read(key: "server:\(id)") ?? ""
        }
        return snapshot
    }

    public func save(_ snapshot: IOSAppSnapshot) throws {
        let fm = FileManager.default
        let dir = fileURL.deletingLastPathComponent()
        try fm.createDirectory(at: dir, withIntermediateDirectories: true)
        for server in snapshot.servers where !server.accessToken.isEmpty {
            try vault.put(key: "server:\(server.id)", value: server.accessToken)
        }
        let encoded = try JSONEncoder().encode(snapshot)
        try encoded.write(to: fileURL, options: .atomic)
        try encoded.write(to: backupURL, options: .atomic)
    }
}
