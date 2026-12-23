import Foundation
import Testing
@testable import HeelerPlatformCompat

@Suite(.serialized)
struct LocalizationTests {
    private struct CustomDisplay: CustomStringConvertible, Sendable {
        let description: String
    }

    private func makeTempDir(_ prefix: String = "heeler-loc-") throws -> URL {
        let dir = FileManager.default.temporaryDirectory
            .appendingPathComponent("\(prefix)\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir
    }

    private func writeDictionary(_ dict: [String: String], language: String, in dir: URL) throws {
        let i18nDir = dir.appendingPathComponent("i18n", isDirectory: true)
        try FileManager.default.createDirectory(at: i18nDir, withIntermediateDirectories: true)
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.sortedKeys]
        let data = try encoder.encode(dict)
        try data.write(to: i18nDir.appendingPathComponent("\(language).json"))
    }

    private func repoRoot() -> URL {
        URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent() // HeelerPlatformCompatTests
            .deletingLastPathComponent() // Tests
            .deletingLastPathComponent() // HeelerKit
            .deletingLastPathComponent() // Packages
            .deletingLastPathComponent() // repo root
    }

    // MARK: - Default / Unconfigured behavior

    @Test func unconfiguredDefaultsToEnglish() {
        HeelerLocalization.resetForTesting()
        defer { HeelerLocalization.resetForTesting() }

        #expect(HeelerLocalization.isConfigured == false)
        #expect(HeelerLocalization.currentLanguage == "en")
        #expect(HeelerLocalization.currentLocale == Locale(identifier: "en_US"))
        #expect(HeelerLocalization.translate(key: "Settings", fallback: "Settings") == "Settings")
        #expect(
            HeelerLocalization.translate(
                key: "Hello %@",
                arguments: ["World"],
                fallback: "Hello World"
            ) == "Hello World"
        )
    }

    // MARK: - Interpolation builder overloads (zero ambiguity in Swift 6)

    @Test func interpolationBuilderMapsExactSpecifiersAndEscapesPercent() {
        let literalOnly: LocalizationFormatBuilder = "Plain text"
        #expect(literalOnly.key == "Plain text")
        #expect(literalOnly.english == "Plain text")
        #expect(literalOnly.arguments.isEmpty)

        let vInt: Int = -42
        let vInt64: Int64 = 123_456_789_012
        let vInt32: Int32 = 7
        let vInt16: Int16 = -3
        let vInt8: Int8 = 5
        let vUInt: UInt = 99
        let vUInt64: UInt64 = 18_000
        let vUInt32: UInt32 = 12
        let vDouble: Double = 3.5
        let vFloat: Float = 1.25
        let vString = "mini"
        let vAny = CustomDisplay(description: "custom")

        let bInt: LocalizationFormatBuilder = "n=\(vInt)"
        #expect(bInt.key == "n=%lld")
        #expect(bInt.english == "n=-42")
        #expect(bInt.arguments == ["-42"])

        let bInt64: LocalizationFormatBuilder = "n=\(vInt64)"
        #expect(bInt64.key == "n=%lld")
        #expect(bInt64.arguments == ["123456789012"])

        let bIntLit: LocalizationFormatBuilder = "lit=\(42)"
        #expect(bIntLit.key == "lit=%lld")
        #expect(bIntLit.arguments == ["42"])

        let bInt32: LocalizationFormatBuilder = "n=\(vInt32)"
        #expect(bInt32.key == "n=%d")
        #expect(bInt32.arguments == ["7"])

        let bInt16: LocalizationFormatBuilder = "n=\(vInt16)"
        #expect(bInt16.key == "n=%d")
        #expect(bInt16.arguments == ["-3"])

        let bInt8: LocalizationFormatBuilder = "n=\(vInt8)"
        #expect(bInt8.key == "n=%d")
        #expect(bInt8.arguments == ["5"])

        let bUInt: LocalizationFormatBuilder = "u=\(vUInt)"
        #expect(bUInt.key == "u=%llu")
        #expect(bUInt.arguments == ["99"])

        let bUInt64: LocalizationFormatBuilder = "u=\(vUInt64)"
        #expect(bUInt64.key == "u=%llu")
        #expect(bUInt64.arguments == ["18000"])

        let bUInt32: LocalizationFormatBuilder = "u=\(vUInt32)"
        #expect(bUInt32.key == "u=%llu")
        #expect(bUInt32.arguments == ["12"])

        let bDouble: LocalizationFormatBuilder = "d=\(vDouble)"
        #expect(bDouble.key == "d=%lf")
        #expect(bDouble.arguments == ["\(vDouble)"])

        let bFloat: LocalizationFormatBuilder = "f=\(vFloat)"
        #expect(bFloat.key == "f=%lf")
        #expect(bFloat.arguments == ["\(vFloat)"])

        let bFloatLit: LocalizationFormatBuilder = "fl=\(1.5)"
        #expect(bFloatLit.key == "fl=%lf")
        #expect(bFloatLit.arguments == ["\(1.5)"])

        let bString: LocalizationFormatBuilder = "s=\(vString)"
        #expect(bString.key == "s=%@")
        #expect(bString.arguments == ["mini"])

        let bAny: LocalizationFormatBuilder = "a=\(vAny)"
        #expect(bAny.key == "a=%@")
        #expect(bAny.arguments == ["custom"])

        let bPercent: LocalizationFormatBuilder = "100% done \(vInt32)"
        #expect(bPercent.key == "100%% done %d")
        #expect(bPercent.english == "100% done 7")
        #expect(bPercent.arguments == ["7"])

        let vUInt8: UInt8 = 3
        let vUInt16: UInt16 = 4
        let vSub: Substring = "sub"[...]
        let vStatic: StaticString = "stat"

        let bUInt8: LocalizationFormatBuilder = "u8=\(vUInt8)"
        #expect(bUInt8.key == "u8=%llu")
        #expect(bUInt8.arguments == ["3"])

        let bUInt16: LocalizationFormatBuilder = "u16=\(vUInt16)"
        #expect(bUInt16.key == "u16=%llu")
        #expect(bUInt16.arguments == ["4"])

        let bSub: LocalizationFormatBuilder = "sub=\(vSub)"
        #expect(bSub.key == "sub=%@")
        #expect(bSub.arguments == ["sub"])

        let bStatic: LocalizationFormatBuilder = "stat=\(vStatic)"
        #expect(bStatic.key == "stat=%@")
        #expect(bStatic.arguments == ["stat"])
    }

    // MARK: - Formatting & positional reordering

    @Test func formatsSequentialAndPositionalPlaceholdersSafely() throws {
        HeelerLocalization.resetForTesting()
        defer { HeelerLocalization.resetForTesting() }

        let dir = try makeTempDir()
        defer { try? FileManager.default.removeItem(at: dir) }

        try writeDictionary([
            "Seq %@ %lld %d %llu %lf %%": "顺序 %@ %lld %d %llu %lf %%",
            "%@ %@ keeps working on %@.": "%3$@ 上的 %1$@ %2$@ 仍可继续使用。",
            "Count %lld on %@": "%2$@ 有 %1$lld 项",
            "Code %d flag %llu": "标志 %2$llu 代码 %1$d",
            "Terminals running count": "%lld 个运行中",
            "Usage note about one Host": "%1$@：%2$@",
            "Esc %@": "%%%@",
            "EscPos %@": "%% %1$@",
            "Flags %d %f %d %d": "%05d %.2f %+d %1$02d",
            "FlagsSeq %d %f %d": "%05d %.2f %+d",
            "Repeat %@": "%1$@ %1$@",
            "Single %@": "仅 %@",
        ], language: "zh-Hans", in: dir)

        HeelerLocalization.configure(resourcesDir: dir.path, language: "zh-Hans")

        #expect(
            HeelerLocalization.translate(
                key: "Seq %@ %lld %d %llu %lf %%",
                arguments: ["ok", "-1", "2", "3", "4.5"],
                fallback: "fallback"
            ) == "顺序 ok -1 2 3 4.5 %"
        )

        #expect(
            HeelerLocalization.translate(
                key: "%@ %@ keeps working on %@.",
                arguments: ["Claude", "Code", "Mac Studio"],
                fallback: "Claude Code keeps working on Mac Studio."
            ) == "Mac Studio 上的 Claude Code 仍可继续使用。"
        )

        #expect(
            HeelerLocalization.translate(
                key: "Count %lld on %@",
                arguments: ["5", "mini"],
                fallback: "Count 5 on mini"
            ) == "mini 有 5 项"
        )

        #expect(
            HeelerLocalization.translate(
                key: "Code %d flag %llu",
                arguments: ["1", "8"],
                fallback: "Code 1 flag 8"
            ) == "标志 8 代码 1"
        )

        // defaultValue style keys
        #expect(
            HeelerLocalization.translate(
                key: "Terminals running count",
                arguments: ["3"],
                fallback: "3 running"
            ) == "3 个运行中"
        )

        #expect(
            HeelerLocalization.translate(
                key: "Usage note about one Host",
                arguments: ["mini", "slow"],
                fallback: "mini: slow"
            ) == "mini：slow"
        )

        // Missing key falls back to English
        #expect(
            HeelerLocalization.translate(key: "Missing", fallback: "English fallback") == "English fallback"
        )

        // Argument values containing % placeholders must not be re-interpreted
        #expect(
            HeelerLocalization.translate(
                key: "Single %@",
                arguments: ["100% %@ %1$d"],
                fallback: "fallback"
            ) == "仅 100% %@ %1$d"
        )

        // %% immediately before sequential and positional placeholders
        #expect(
            HeelerLocalization.translate(key: "Esc %@", arguments: ["ok"], fallback: "fallback") == "%ok"
        )
        #expect(
            HeelerLocalization.translate(key: "EscPos %@", arguments: ["ok"], fallback: "fallback") == "% ok"
        )

        // Flags, width, and precision
        #expect(
            HeelerLocalization.translate(
                key: "FlagsSeq %d %f %d",
                arguments: ["7", "1.25", "3"],
                fallback: "fallback"
            ) == "7 1.25 3"
        )
        // Mixed positional and sequential in Flags must fail safely
        #expect(
            HeelerLocalization.translate(
                key: "Flags %d %f %d %d",
                arguments: ["7", "1.25", "3", "4"],
                fallback: "fallback"
            ) == "fallback"
        )
        // Repeated positional index and extra trailing arguments
        #expect(
            HeelerLocalization.translate(
                key: "Repeat %@",
                arguments: ["x"],
                fallback: "fallback"
            ) == "x x"
        )
        #expect(
            HeelerLocalization.translate(
                key: "Single %@",
                arguments: ["a", "b"],
                fallback: "fallback"
            ) == "仅 a"
        )
    }

    @Test func malformedAndOutOfBoundsTemplatesFallBackSafely() throws {
        HeelerLocalization.resetForTesting()
        defer { HeelerLocalization.resetForTesting() }

        let dir = try makeTempDir()
        defer { try? FileManager.default.removeItem(at: dir) }

        let cases: [(String, [String])] = [
            ("zero %0$@", ["a"]),
            ("oob %2$@", ["a"]),
            ("huge %999999999999999999999$@", ["a"]),
            ("exhausted %@ %@", ["a"]),
            ("trailing %", []),
            ("triple %%%", []),
            ("unknown %k", ["a"]),
            ("unknown pos %1$k", ["a"]),
            ("incomplete pos %1$", ["a"]),
            ("incomplete mod %ll", ["1"]),
            ("mixed %1$@ %@", ["a", "b"]),
            ("empty prec %.d", ["1"]),
            ("width empty prec %5.d", ["1"]),
            ("empty prec obj %.@", ["a"]),
        ]

        var dict: [String: String] = [:]
        for (idx, pair) in cases.enumerated() {
            dict["bad-\(idx)"] = pair.0
        }
        try writeDictionary(dict, language: "zh-Hans", in: dir)
        HeelerLocalization.configure(resourcesDir: dir.path, language: "zh-Hans")

        for (idx, pair) in cases.enumerated() {
            let fallback = "SAFE-\(idx)"
            let result = HeelerLocalization.translate(
                key: "bad-\(idx)",
                arguments: pair.1,
                fallback: fallback
            )
            #expect(result == fallback, "Expected safe fallback for template \(pair.0)")
        }
    }

    // MARK: - setLanguage round-trip & error resilience

    @Test func setLanguageRoundTripsAndSyncsCurrentLocale() throws {
        HeelerLocalization.resetForTesting()
        defer { HeelerLocalization.resetForTesting() }

        let dir = try makeTempDir()
        defer { try? FileManager.default.removeItem(at: dir) }
        try writeDictionary(["Settings": "设置"], language: "zh-Hans", in: dir)

        HeelerLocalization.configure(resourcesDir: dir.path, language: "zh-Hans")
        #expect(HeelerLocalization.isConfigured == true)
        #expect(HeelerLocalization.currentLanguage == "zh-Hans")
        #expect(HeelerLocalization.currentLocale == Locale(identifier: "zh_CN"))
        #expect(HeelerLocalization.translate(key: "Settings", fallback: "Settings") == "设置")

        HeelerLocalization.setLanguage("en")
        #expect(HeelerLocalization.isConfigured == true)
        #expect(HeelerLocalization.currentLanguage == "en")
        #expect(HeelerLocalization.currentLocale == Locale(identifier: "en_US"))
        #expect(HeelerLocalization.translate(key: "Settings", fallback: "Settings") == "Settings")

        HeelerLocalization.setLanguage("zh-Hans")
        #expect(HeelerLocalization.currentLanguage == "zh-Hans")
        #expect(HeelerLocalization.currentLocale == Locale(identifier: "zh_CN"))
        #expect(HeelerLocalization.translate(key: "Settings", fallback: "Settings") == "设置")

        HeelerLocalization.setLanguage("zh-Hant")
        #expect(HeelerLocalization.currentLanguage == "zh-Hant")
        #expect(HeelerLocalization.currentLocale == Locale(identifier: "zh_TW"))

        HeelerLocalization.setLanguage("   ")
        #expect(HeelerLocalization.currentLanguage == "en")
        #expect(HeelerLocalization.currentLocale == Locale(identifier: "en_US"))

        HeelerLocalization.resetForTesting()
        #expect(HeelerLocalization.isConfigured == false)
        HeelerLocalization.setLanguage("zh-Hans")
        #expect(HeelerLocalization.isConfigured == true)
    }

    @Test func missingCorruptAndTraversalDictionariesFallBackCleanly() throws {
        HeelerLocalization.resetForTesting()
        defer { HeelerLocalization.resetForTesting() }

        // nil resourcesDir
        HeelerLocalization.configure(resourcesDir: nil, language: "zh-Hans")
        #expect(HeelerLocalization.translate(key: "Settings", fallback: "Settings") == "Settings")

        let dir = try makeTempDir()
        defer { try? FileManager.default.removeItem(at: dir) }
        let i18nDir = dir.appendingPathComponent("i18n", isDirectory: true)
        try FileManager.default.createDirectory(at: i18nDir, withIntermediateDirectories: true)
        try Data("{not valid json".utf8).write(to: i18nDir.appendingPathComponent("zh-Hans.json"))

        HeelerLocalization.configure(resourcesDir: dir.path, language: "zh-Hans")
        #expect(HeelerLocalization.translate(key: "Settings", fallback: "Settings") == "Settings")

        // Path traversal attempt should not read secret.json outside i18n/
        // and must fall back currentLanguage/currentLocale to English
        let secret = try JSONEncoder().encode(["Settings": "LEAKED"])
        try secret.write(to: dir.appendingPathComponent("secret.json"))
        HeelerLocalization.setLanguage("../secret")
        #expect(HeelerLocalization.currentLanguage == "en")
        #expect(HeelerLocalization.currentLocale == Locale(identifier: "en_US"))
        #expect(HeelerLocalization.translate(key: "Settings", fallback: "Settings") == "Settings")

        // configure() with an unsafe language tag still persists resourcesDir
        try writeDictionary(["Settings": "设置"], language: "zh-Hans", in: dir)
        HeelerLocalization.configure(resourcesDir: dir.path, language: "../secret")
        #expect(HeelerLocalization.currentLanguage == "en")
        #expect(HeelerLocalization.currentLocale == Locale(identifier: "en_US"))
        HeelerLocalization.setLanguage("zh-Hans")
        #expect(HeelerLocalization.translate(key: "Settings", fallback: "Settings") == "设置")
    }

    // MARK: - Concurrency

    @Test func concurrentReadAndWriteAccessIsThreadSafe() async throws {
        HeelerLocalization.resetForTesting()
        defer { HeelerLocalization.resetForTesting() }

        let dir = try makeTempDir()
        defer { try? FileManager.default.removeItem(at: dir) }
        try writeDictionary([
            "%@ %@ keeps working on %@.": "%3$@ 上的 %1$@ %2$@ 仍可继续使用。",
        ], language: "zh-Hans", in: dir)

        HeelerLocalization.configure(resourcesDir: dir.path, language: "zh-Hans")

        let validOutputs: Set<String> = [
            "Mac Studio 上的 Claude Code 仍可继续使用。",
            "Claude Code keeps working on Mac Studio.",
        ]
        let validLocales: Set<String> = ["zh_CN", "en_US"]

        await withTaskGroup(of: Bool.self) { group in
            for worker in 0..<8 {
                group.addTask {
                    for step in 0..<100 {
                        if worker % 2 == 0 {
                            HeelerLocalization.setLanguage(step % 2 == 0 ? "zh-Hans" : "en")
                        } else {
                            let text = HeelerLocalization.translate(
                                key: "%@ %@ keeps working on %@.",
                                arguments: ["Claude", "Code", "Mac Studio"],
                                fallback: "Claude Code keeps working on Mac Studio."
                            )
                            let localeID = HeelerLocalization.currentLocale.identifier
                            if !validOutputs.contains(text) || !validLocales.contains(localeID) {
                                return false
                            }
                        }
                    }
                    return true
                }
            }
            for await ok in group {
                #expect(ok)
            }
        }
    }

    // MARK: - Integration with real Localizable.xcstrings

    @Test func packsAndLoadsRealLocalizableXcstrings() throws {
        HeelerLocalization.resetForTesting()
        defer { HeelerLocalization.resetForTesting() }

        let root = repoRoot()
        let script = root.appendingPathComponent("android/scripts/pack-i18n.py")
        let dest = try makeTempDir("heeler-i18n-int-")
        defer { try? FileManager.default.removeItem(at: dest) }

        let process = Process()
        process.executableURL = URL(fileURLWithPath: "/usr/bin/env")
        process.arguments = ["python3", "-I", script.path, dest.path]
        let errPipe = Pipe()
        process.standardError = errPipe
        process.standardOutput = FileHandle.nullDevice
        try process.run()
        let stderrData = errPipe.fileHandleForReading.readDataToEndOfFile()
        process.waitUntilExit()
        let stderrText = String(data: stderrData, encoding: .utf8) ?? ""
        #expect(process.terminationStatus == 0, "pack-i18n.py failed: \(stderrText)")

        let jsonURL = dest.appendingPathComponent("i18n/zh-Hans.json")
        #expect(FileManager.default.fileExists(atPath: jsonURL.path))

        HeelerLocalization.configure(resourcesDir: dest.path, language: "zh-Hans")
        #expect(HeelerLocalization.currentLanguage == "zh-Hans")
        #expect(HeelerLocalization.currentLocale == Locale(identifier: "zh_CN"))

        #expect(HeelerLocalization.translate(key: "Settings", fallback: "Settings") == "设置")
        #expect(HeelerLocalization.translate(key: "Add Host", fallback: "Add Host") == "添加主机")
        #expect(HeelerLocalization.translate(key: "Terminals", fallback: "Terminals") == "终端")
        #expect(
            HeelerLocalization.translate(
                key: "%@ %@ keeps working on %@.",
                arguments: ["Claude", "Code", "Mac Studio"],
                fallback: "Claude Code keeps working on Mac Studio."
            ) == "Mac Studio 上的 Claude Code 仍可继续使用。"
        )
        #expect(HeelerLocalization.translate(key: "Agent status Done", fallback: "Done") == "已完成")
        #expect(
            HeelerLocalization.translate(
                key: "Terminals running count",
                arguments: ["3"],
                fallback: "3 running"
            ) == "3 个运行中"
        )
        #expect(
            HeelerLocalization.translate(
                key: "Usage note about one Host",
                arguments: ["mini", "slow"],
                fallback: "mini: slow"
            ) == "mini：slow"
        )

        let exitBuilder: LocalizationFormatBuilder = "Herdr exited with status \(Int32(2))"
        #expect(
            HeelerLocalization.translate(
                key: exitBuilder.key,
                arguments: exitBuilder.arguments,
                fallback: exitBuilder.english
            ) == "Herdr 已退出，状态码为 2"
        )

        let sftpBuilder: LocalizationFormatBuilder = "SFTP status \(UInt64(4))"
        #expect(
            HeelerLocalization.translate(
                key: sftpBuilder.key,
                arguments: sftpBuilder.arguments,
                fallback: sftpBuilder.english
            ) == "SFTP 状态 4"
        )

        // Round-trip back to English and then Chinese
        HeelerLocalization.setLanguage("en")
        #expect(HeelerLocalization.currentLocale == Locale(identifier: "en_US"))
        #expect(HeelerLocalization.translate(key: "Settings", fallback: "Settings") == "Settings")

        HeelerLocalization.setLanguage("zh-Hans")
        #expect(HeelerLocalization.currentLocale == Locale(identifier: "zh_CN"))
        #expect(HeelerLocalization.translate(key: "Settings", fallback: "Settings") == "设置")
    }

    #if !canImport(Darwin)
    @Test func stringLocalizedInitializersUseHeelerLocalization() throws {
        HeelerLocalization.resetForTesting()
        defer { HeelerLocalization.resetForTesting() }

        let dir = try makeTempDir()
        defer { try? FileManager.default.removeItem(at: dir) }
        try writeDictionary([
            "Settings": "设置",
            "Terminals running count": "%lld 个运行中",
        ], language: "zh-Hans", in: dir)

        HeelerLocalization.configure(resourcesDir: dir.path, language: "zh-Hans")
        #expect(String(localized: "Settings") == "设置")
        let count = 3
        #expect(String(localized: "Terminals running count", defaultValue: "\(count) running") == "3 个运行中")
    }
    #endif
}
