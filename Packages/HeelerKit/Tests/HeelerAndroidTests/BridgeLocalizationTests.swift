import Foundation
import Testing
@testable import HeelerAndroid
@testable import HeelerPlatformCompat

@Suite(.serialized)
@MainActor
struct BridgeLocalizationTests {
    private func makeTempDir(_ prefix: String = "bridge-i18n-") throws -> URL {
        let dir = FileManager.default.temporaryDirectory
            .appendingPathComponent("\(prefix)\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir
    }

    private func makeResourcesDir(_ dict: [String: String], language: String = "zh-Hans") throws -> URL {
        let dir = try makeTempDir("bridge-i18n-res-")
        let i18nDir = dir.appendingPathComponent("i18n", isDirectory: true)
        try FileManager.default.createDirectory(at: i18nDir, withIntermediateDirectories: true)
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.sortedKeys]
        let data = try encoder.encode(dict)
        try data.write(to: i18nDir.appendingPathComponent("\(language).json"))
        return dir
    }

    @Test func configurationWithoutLocaleDefaultsToEnglish() async throws {
        HeelerLocalization.resetForTesting()
        defer { HeelerLocalization.resetForTesting() }

        let dir = try makeTempDir()
        let resDir = try makeResourcesDir(["Settings": "设置", "All Hosts": "所有主机"])
        defer {
            try? FileManager.default.removeItem(at: dir)
            try? FileManager.default.removeItem(at: resDir)
        }

        let bridge = BridgeHarness(directory: dir, resourcesDir: resDir.path)
        _ = try await bridge.latest("ready")

        #expect(HeelerLocalization.isConfigured == true)
        #expect(HeelerLocalization.currentLanguage == "en")
        #expect(HeelerLocalization.currentLocale == Locale(identifier: "en_US"))
        #expect(HeelerLocalization.translate(key: "Settings", fallback: "Settings") == "Settings")
    }

    @Test func configurationLocaleConfiguresBeforeMakeCore() async throws {
        HeelerLocalization.resetForTesting()
        defer { HeelerLocalization.resetForTesting() }

        let dir = try makeTempDir()
        let dirFatal = try makeTempDir("bridge-i18n-fatal-")
        let resDir = try makeResourcesDir(["Settings": "设置", "All Hosts": "所有主机"])
        defer {
            try? FileManager.default.removeItem(at: dir)
            try? FileManager.default.removeItem(at: dirFatal)
            try? FileManager.default.removeItem(at: resDir)
        }

        // Sub-case A: valid configuration
        let bridge = BridgeHarness(directory: dir, resourcesDir: resDir.path, locale: "zh-Hans")
        _ = try await bridge.latest("ready")

        #expect(HeelerLocalization.isConfigured == true)
        #expect(HeelerLocalization.currentLanguage == "zh-Hans")
        #expect(HeelerLocalization.currentLocale == Locale(identifier: "zh_CN"))
        #expect(HeelerLocalization.translate(key: "Settings", fallback: "Settings") == "设置")
        #expect(UsageDays.deviceLocale == Locale(identifier: "zh_CN"))

        // Sub-case B: invalid secretKey fails in makeCore, yet localization was already configured
        HeelerLocalization.resetForTesting()
        let fatalBridge = BridgeHarness(
            directory: dirFatal,
            resourcesDir: resDir.path,
            locale: "zh-Hans",
            secretKey: "not-32-bytes"
        )
        let fatal = try await fatalBridge.latest("fatal")
        #expect(fatal["code"] as? String == "badConfig")
        #expect(HeelerLocalization.isConfigured == true)
        #expect(HeelerLocalization.currentLanguage == "zh-Hans")
        #expect(HeelerLocalization.currentLocale == Locale(identifier: "zh_CN"))
        #expect(HeelerLocalization.translate(key: "Settings", fallback: "Settings") == "设置")
    }

    @Test func appLocaleSwitchesLanguageAndResendsSnapshots() async throws {
        HeelerLocalization.resetForTesting()
        defer { HeelerLocalization.resetForTesting() }

        let dir = try makeTempDir()
        let resDir = try makeResourcesDir(["Settings": "设置", "All Hosts": "所有主机"])
        defer {
            try? FileManager.default.removeItem(at: dir)
            try? FileManager.default.removeItem(at: resDir)
        }

        let bridge = BridgeHarness(directory: dir, resourcesDir: resDir.path, locale: "en")
        _ = try await bridge.latest("ready")
        _ = try await bridge.latest("hosts")
        _ = try await bridge.latest("console")
        _ = try await bridge.latest("usage")

        let beforeZh = bridge.eventCount
        try await bridge.call("app.locale", ["locale": "zh-Hans"])

        #expect(HeelerLocalization.currentLanguage == "zh-Hans")
        #expect(HeelerLocalization.currentLocale == Locale(identifier: "zh_CN"))
        #expect(HeelerLocalization.translate(key: "Settings", fallback: "Settings") == "设置")

        _ = try await bridge.any("hosts", since: beforeZh) { _ in true }
        _ = try await bridge.any("console", since: beforeZh) { _ in true }
        _ = try await bridge.any("usage", since: beforeZh) { _ in true }

        let beforeEn = bridge.eventCount
        try await bridge.call("app.locale", ["locale": "en"])

        #expect(HeelerLocalization.currentLanguage == "en")
        #expect(HeelerLocalization.currentLocale == Locale(identifier: "en_US"))
        #expect(HeelerLocalization.translate(key: "Settings", fallback: "Settings") == "Settings")
        _ = try await bridge.any("usage", since: beforeEn) { _ in true }

        // Missing locale argument fails with badArguments
        let bad = try await bridge.reply("app.locale")
        #expect(bad[path: "error", "code"] as? String == "badArguments")

        // Unsafe or empty locale safely falls back to English
        try await bridge.call("app.locale", ["locale": "../secret"])
        #expect(HeelerLocalization.currentLanguage == "en")
        #expect(HeelerLocalization.currentLocale == Locale(identifier: "en_US"))

        try await bridge.call("app.locale", ["locale": "zh-Hans"])
        #expect(HeelerLocalization.currentLanguage == "zh-Hans")
        try await bridge.call("app.locale", ["locale": ""])
        #expect(HeelerLocalization.currentLanguage == "en")
        #expect(HeelerLocalization.currentLocale == Locale(identifier: "en_US"))
    }

    @Test func appLocaleOnUnstartedBridgeReturnsNotReady() async throws {
        HeelerLocalization.resetForTesting()
        defer { HeelerLocalization.resetForTesting() }

        let dir = try makeTempDir("bridge-i18n-notready-")
        defer { try? FileManager.default.removeItem(at: dir) }

        let bridge = BridgeHarness(directory: dir, protocolVersion: 2)
        _ = try await bridge.latest("fatal")
        let reply = try await bridge.reply("app.locale", ["locale": "zh-Hans"])
        #expect(reply[path: "error", "code"] as? String == "notReady")
        #expect(HeelerLocalization.isConfigured == false)
    }

    @Test func usageDaysDeviceLocaleTracksLocalizationAndPreservesUnconfiguredFallback() {
        HeelerLocalization.resetForTesting()
        defer { HeelerLocalization.resetForTesting() }

        #expect(HeelerLocalization.isConfigured == false)
        #if canImport(Darwin)
        #expect(UsageDays.deviceLocale == .current)
        #else
        if let value = ProcessInfo.processInfo.environment["LANG"],
            let code = value.split(separator: ".").first, !code.isEmpty, code != "C", code != "POSIX"
        {
            #expect(UsageDays.deviceLocale == Locale(identifier: String(code)))
        } else {
            #expect(UsageDays.deviceLocale == .current)
        }
        #endif

        HeelerLocalization.configure(resourcesDir: nil, language: "zh-Hans")
        #expect(HeelerLocalization.isConfigured == true)
        #expect(UsageDays.deviceLocale == Locale(identifier: "zh_CN"))

        HeelerLocalization.setLanguage("en")
        #expect(UsageDays.deviceLocale == Locale(identifier: "en_US"))

        HeelerLocalization.resetForTesting()
        #expect(HeelerLocalization.isConfigured == false)
        HeelerLocalization.setLanguage("zh-Hans")
        #expect(HeelerLocalization.isConfigured == true)
        #expect(UsageDays.deviceLocale == Locale(identifier: "zh_CN"))
    }
}
