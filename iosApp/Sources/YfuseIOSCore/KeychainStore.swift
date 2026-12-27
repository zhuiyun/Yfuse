import Foundation
#if canImport(Security)
import Security
#endif

public protocol SecretVault: Sendable {
    func read(key: String) throws -> String?
    func put(key: String, value: String) throws
    func remove(key: String) throws
}

public enum VaultError: Error, LocalizedError {
    case keychainFailure(Int32)
    case emptySecret

    public var errorDescription: String? {
        switch self {
        case .keychainFailure(let status): return "钥匙串访问失败（状态码 \(status)）"
        case .emptySecret: return "凭据不能为空"
        }
    }
}

public final class InMemoryVault: SecretVault, @unchecked Sendable {
    private let lock = NSLock()
    private var storage: [String: String] = [:]

    public init() {}

    public func read(key: String) throws -> String? {
        lock.lock()
        defer { lock.unlock() }
        return storage[key]
    }

    public func put(key: String, value: String) throws {
        guard !value.isEmpty else { throw VaultError.emptySecret }
        lock.lock()
        defer { lock.unlock() }
        storage[key] = value
    }

    public func remove(key: String) throws {
        lock.lock()
        defer { lock.unlock() }
        storage.removeValue(forKey: key)
    }
}

#if canImport(Security)
public final class AppleKeychainVault: SecretVault, @unchecked Sendable {
    private let service: String

    public init(service: String = "com.yfuse.ios") {
        self.service = service
    }

    public func read(key: String) throws -> String? {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: key,
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitOne,
        ]
        var result: AnyObject?
        let status = SecItemCopyMatching(query as CFDictionary, &result)
        if status == errSecItemNotFound { return nil }
        guard status == errSecSuccess, let data = result as? Data,
              let text = String(data: data, encoding: .utf8) else {
            throw VaultError.keychainFailure(status)
        }
        return text
    }

    public func put(key: String, value: String) throws {
        guard !value.isEmpty, let data = value.data(using: .utf8) else {
            throw VaultError.emptySecret
        }
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: key,
        ]
        let attributes: [String: Any] = [
            kSecValueData as String: data,
            kSecAttrAccessible as String: kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly,
        ]
        var status = SecItemUpdate(query as CFDictionary, attributes as CFDictionary)
        if status == errSecItemNotFound {
            var newItem = query
            newItem[kSecValueData as String] = data
            newItem[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
            status = SecItemAdd(newItem as CFDictionary, nil)
        }
        guard status == errSecSuccess else {
            throw VaultError.keychainFailure(status)
        }
    }

    public func remove(key: String) throws {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: key,
        ]
        let status = SecItemDelete(query as CFDictionary)
        guard status == errSecSuccess || status == errSecItemNotFound else {
            throw VaultError.keychainFailure(status)
        }
    }
}
#endif
