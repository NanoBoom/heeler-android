import Foundation
import Testing
@testable import HeelerAndroid

@MainActor
struct BridgeStartTests {
    @Test func aConfigForAnotherProtocolIsFatalAndCommandsAreRefused() async throws {
        let directory = FileManager.default.temporaryDirectory.appendingPathComponent("bridge-start-\(UUID().uuidString)")
        let bridge = BridgeHarness(directory: directory, protocolVersion: 2)
        let fatal = try await bridge.latest("fatal")
        #expect(fatal["code"] as? String == "badConfig")
        #expect(bridge.eventCount == 1)
        #expect(try await bridge.reply("state.resync")[path: "error", "code"] as? String == "notReady")
    }
}

struct SealedSecretVaultTests {
    private func directory() -> URL {
        FileManager.default.temporaryDirectory.appendingPathComponent("vault-\(UUID().uuidString)")
    }

    @Test func secretsSurviveANewVaultWithTheSameKey() throws {
        let folder = directory()
        let key = Data(repeating: 1, count: 32)
        let store = try SealedSecretVault(directory: folder, key: key).store(service: "dev.bybee.heeler.ssh", accessGroup: nil)
        try store.write(Data("hunter2".utf8), account: "host-password-1")
        try store.write(Data("other".utf8), account: "host-password-2")
        try store.removeSecret(account: "host-password-2")
        try store.removeSecret(account: "never-written")

        let reopened = try SealedSecretVault(directory: folder, key: key).store(service: "dev.bybee.heeler.ssh", accessGroup: nil)
        #expect(try reopened.read(account: "host-password-1") == Data("hunter2".utf8))
        #expect(try reopened.readAll() == ["host-password-1": Data("hunter2".utf8)])
        let otherService = try SealedSecretVault(directory: folder, key: key).store(service: "another", accessGroup: nil)
        #expect(try otherService.read(account: "host-password-1") == nil)
    }

    @Test func theFilesHoldNoPlainTextAndAnotherKeyCannotOpenThem() throws {
        let folder = directory()
        let store = try SealedSecretVault(directory: folder, key: Data(repeating: 1, count: 32))
            .store(service: "dev.bybee.heeler.ssh", accessGroup: nil)
        try store.write(Data("hunter2".utf8), account: "host-password-1")
        for name in try FileManager.default.contentsOfDirectory(atPath: folder.path) {
            let bytes = try Data(contentsOf: folder.appendingPathComponent(name))
            #expect(bytes.range(of: Data("hunter2".utf8)) == nil)
            #expect(bytes.range(of: Data("host-password-1".utf8)) == nil)
        }
        let wrongKey = try SealedSecretVault(directory: folder, key: Data(repeating: 2, count: 32))
            .store(service: "dev.bybee.heeler.ssh", accessGroup: nil)
        #expect(throws: SealedSecretVault.VaultError.self) { try wrongKey.read(account: "host-password-1") }
        #expect(throws: SealedSecretVault.VaultError.badKey) { try SealedSecretVault(directory: folder, key: Data(count: 16)) }
    }
}
