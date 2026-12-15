#if canImport(CryptoKit)
import CryptoKit
#else
import Crypto
#endif
import Foundation
import HeelerExtensionCore

/// Where the core's secrets (passwords, the device key) live off Apple, in
/// place of the Keychain: one AES-GCM sealed file per Keychain service and
/// access group. The app hands in the 256-bit key and keeps it sealed by an
/// Android Keystore key, so the files are useless without the device.
///
/// One vault serves every `KeychainSecretStore`; its lock orders all reads and
/// writes, so two stores of one service never race on the same file.
package final class SealedSecretVault: @unchecked Sendable {
    private let directory: URL
    private let key: SymmetricKey
    private let lock = NSLock()
    private var loaded: [String: [String: Data]] = [:]

    package init(directory: URL, key: Data) throws {
        guard key.count == 32 else { throw VaultError.badKey }
        self.directory = directory
        self.key = SymmetricKey(data: key)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
    }

    package func store(service: String, accessGroup: String?) -> any SecretStore {
        Store(vault: self, file: Self.fileName(service: service, accessGroup: accessGroup))
    }

    package enum VaultError: Error, Equatable {
        case badKey
        /// A file the key cannot open: written under another key, or damaged.
        case unreadable(String)
    }

    private struct Store: SecretStore {
        let vault: SealedSecretVault
        let file: String

        func read(account: String) throws -> Data? {
            try vault.withSecrets(file) { $0[account] }
        }

        func readAll() throws -> [String: Data] {
            try vault.withSecrets(file) { $0 }
        }

        func write(_ secret: Data, account: String) throws {
            try vault.update(file) { $0[account] = secret }
        }

        func removeSecret(account: String) throws {
            try vault.update(file) { $0[account] = nil }
        }
    }

    private func withSecrets<T>(_ file: String, _ body: ([String: Data]) -> T) throws -> T {
        try lock.withLock { body(try secrets(file)) }
    }

    private func update(_ file: String, _ change: (inout [String: Data]) -> Void) throws {
        try lock.withLock {
            var secrets = try secrets(file)
            change(&secrets)
            let plain = try JSONEncoder().encode(secrets)
            let sealed = try AES.GCM.seal(plain, using: key).combined ?? Data()
            try sealed.write(to: directory.appendingPathComponent(file), options: .atomic)
            loaded[file] = secrets
        }
    }

    /// Call with `lock` held.
    private func secrets(_ file: String) throws -> [String: Data] {
        if let cached = loaded[file] { return cached }
        let url = directory.appendingPathComponent(file)
        guard FileManager.default.fileExists(atPath: url.path) else {
            loaded[file] = [:]
            return [:]
        }
        do {
            let box = try AES.GCM.SealedBox(combined: try Data(contentsOf: url))
            let secrets = try JSONDecoder().decode([String: Data].self, from: AES.GCM.open(box, using: key))
            loaded[file] = secrets
            return secrets
        } catch {
            throw VaultError.unreadable(file)
        }
    }

    private static func fileName(service: String, accessGroup: String?) -> String {
        let name = Data((service + "\u{0}" + (accessGroup ?? "")).utf8)
        return SHA256.hash(data: name).map { String(format: "%02x", $0) }.joined() + ".sealed"
    }
}
