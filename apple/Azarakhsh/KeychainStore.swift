import Foundation
import Security
import AzarakhshKit

/// Small Keychain wrapper for the shared app state. No provider credentials in NSUserDefaults.
enum KeychainStore {
    private static let service = "io.github.sudosz.azarakhsh"
    private static let account = "state"
    private static let lock = NSLock()

    static func load() -> String? {
        lock.lock()
        defer { lock.unlock() }
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitOne,
        ]
        var item: CFTypeRef?
        let status = SecItemCopyMatching(query as CFDictionary, &item)
        guard status == errSecSuccess, let data = item as? Data else { return nil }
        return String(data: data, encoding: .utf8)
    }

    @discardableResult
    static func save(_ value: String) -> Bool {
        lock.lock()
        defer { lock.unlock() }
        let data = Data(value.utf8)
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
        ]
        let attributes: [String: Any] = [
            kSecValueData as String: data,
            kSecAttrAccessible as String: kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly,
        ]
        let status = SecItemUpdate(query as CFDictionary, attributes as CFDictionary)
        if status == errSecItemNotFound {
            var add = query
            add.merge(attributes) { _, new in new }
            let added = SecItemAdd(add as CFDictionary, nil)
            if added != errSecSuccess {
                print("Keychain save failed: \(added)")
            }
            return added == errSecSuccess
        }
        if status != errSecSuccess {
            print("Keychain update failed: \(status)")
        }
        return status == errSecSuccess
    }
}

/// Load/store callbacks handed to Kotlin before the first Compose invocation.
final class KeychainStateStore: NSObject, IosStateStore {
    func load() -> String? {
        KeychainStore.load()
    }

    func save(value_ value: String) -> Bool {
        guard KeychainStore.save(value) else { return false }
        DispatchQueue.main.async { WatchSync.shared.push() }
        return true
    }
}

enum AppleBootstrap {
    private static var store: KeychainStateStore?

    /// Idempotent. Registers the Keychain store so IosPlatform.canConnect becomes true.
    static func configure() {
        guard store == nil else { return }
        let store = KeychainStateStore()
        self.store = store
        IosPlatform.shared.configure(store: store)
    }
}

/// Bridges the Kotlin background-sync completion callback to Swift.
final class SyncCompletion: NSObject, IosSyncCallback {
    private let action: (Bool) -> Void

    init(_ action: @escaping (Bool) -> Void) {
        self.action = action
    }

    func onSyncFinished(success: Bool) {
        action(success)
    }
}
