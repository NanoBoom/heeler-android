// Localization lookup and safe formatting engine shared by Android, Linux,
// and macOS unit tests. The `String.LocalizationValue` and
// `String.init(localized:...)` shims remain strictly inside
// `#if !canImport(Darwin)` so iOS and macOS Apple builds are untouched.
import Foundation

/// Builds a String Catalog format key, ordered stringified arguments, and an
/// English fallback string from Swift string interpolation.
public struct LocalizationFormatBuilder: ExpressibleByStringInterpolation, Sendable {
    public let key: String
    public let arguments: [String]
    public let english: String

    public init(stringLiteral value: String) {
        key = value
        arguments = []
        english = value
    }

    public init(stringInterpolation: StringInterpolation) {
        key = stringInterpolation.key
        arguments = stringInterpolation.arguments
        english = stringInterpolation.english
    }

    public struct StringInterpolation: StringInterpolationProtocol, Sendable {
        var key = ""
        var arguments: [String] = []
        var english = ""

        public init(literalCapacity: Int, interpolationCount: Int) {
            key.reserveCapacity(literalCapacity)
            english.reserveCapacity(literalCapacity)
            arguments.reserveCapacity(interpolationCount)
        }

        public mutating func appendLiteral(_ literal: String) {
            key += literal.replacingOccurrences(of: "%", with: "%%")
            english += literal
        }

        public mutating func appendInterpolation(_ value: Int) {
            let rendered = String(value)
            key += "%lld"
            arguments.append(rendered)
            english += rendered
        }

        public mutating func appendInterpolation(_ value: Int32) {
            let rendered = String(value)
            key += "%d"
            arguments.append(rendered)
            english += rendered
        }

        public mutating func appendInterpolation(_ value: Int16) {
            let rendered = String(value)
            key += "%d"
            arguments.append(rendered)
            english += rendered
        }

        public mutating func appendInterpolation(_ value: Int8) {
            let rendered = String(value)
            key += "%d"
            arguments.append(rendered)
            english += rendered
        }

        public mutating func appendInterpolation(_ value: some UnsignedInteger) {
            let rendered = String(value)
            key += "%llu"
            arguments.append(rendered)
            english += rendered
        }

        public mutating func appendInterpolation(_ value: some SignedInteger) {
            let rendered = String(value)
            key += "%lld"
            arguments.append(rendered)
            english += rendered
        }

        public mutating func appendInterpolation(_ value: some BinaryFloatingPoint) {
            let rendered = "\(value)"
            key += "%lf"
            arguments.append(rendered)
            english += rendered
        }

        public mutating func appendInterpolation(_ value: some Any) {
            let rendered = String(describing: value)
            key += "%@"
            arguments.append(rendered)
            english += rendered
        }
    }
}

/// Thread-safe localization dictionary store and pure-Swift format engine.
/// Defaults to English (`en_US`) until `configure(resourcesDir:language:)` is
/// called, keeping unit tests that do not configure it in English.
public enum HeelerLocalization {
    private struct State {
        var isConfigured: Bool = false
        var resourcesDir: String?
        var language: String = "en"
        var locale: Locale = Locale(identifier: "en_US")
        var translations: [String: String] = [:]
        var generation: UInt64 = 0
    }

    private final class LockedStorage: @unchecked Sendable {
        private let lock = NSLock()
        private var state = State()

        func withLock<R>(_ body: (inout State) -> R) -> R {
            lock.lock()
            defer { lock.unlock() }
            return body(&state)
        }
    }

    private static let storage = LockedStorage()

    public static var isConfigured: Bool {
        storage.withLock { $0.isConfigured }
    }

    public static var currentLocale: Locale {
        storage.withLock { $0.locale }
    }

    public static var currentLanguage: String {
        storage.withLock { $0.language }
    }

    public static func configure(resourcesDir: String?, language: String) {
        let normalized = normalizeLanguage(language)
        let locale = locale(for: normalized)
        let myGeneration = storage.withLock { state -> UInt64 in
            state.resourcesDir = resourcesDir
            state.generation &+= 1
            return state.generation
        }
        let loaded = loadTranslations(resourcesDir: resourcesDir, language: normalized)
        storage.withLock { state in
            guard state.generation == myGeneration else { return }
            state.isConfigured = true
            state.language = normalized
            state.locale = locale
            state.translations = loaded
        }
    }

    public static func setLanguage(_ language: String) {
        let normalized = normalizeLanguage(language)
        let locale = locale(for: normalized)
        let (myGeneration, resourcesDir) = storage.withLock { state -> (UInt64, String?) in
            state.generation &+= 1
            return (state.generation, state.resourcesDir)
        }
        let loaded = loadTranslations(resourcesDir: resourcesDir, language: normalized)
        storage.withLock { state in
            guard state.generation == myGeneration else { return }
            state.isConfigured = true
            state.language = normalized
            state.locale = locale
            state.translations = loaded
        }
    }

    public static func translate(key: String, arguments: [String] = [], fallback: String) -> String {
        let template = storage.withLock { $0.translations[key] }
        guard let template else {
            return fallback
        }
        return format(template, arguments: arguments) ?? fallback
    }

    static func resetForTesting() {
        storage.withLock { state in
            let nextGeneration = state.generation &+ 1
            state = State()
            state.generation = nextGeneration
        }
    }

    static func format(_ template: String, arguments: [String]) -> String? {
        if !template.contains("%") {
            return template
        }

        let scalars = Array(template.unicodeScalars)
        var output = ""
        output.unicodeScalars.reserveCapacity(scalars.count)

        var index = 0
        var nextSequential = 0
        var usedPositional = false
        var usedSequential = false

        while index < scalars.count {
            let scalar = scalars[index]
            if scalar != "%" {
                output.unicodeScalars.append(scalar)
                index += 1
                continue
            }

            index += 1
            guard index < scalars.count else {
                return nil
            }

            if scalars[index] == "%" {
                output.unicodeScalars.append("%")
                index += 1
                continue
            }

            // Optional positional index: <digits>$
            var explicitIndex: Int?
            var scan = index
            while scan < scalars.count && isASCIIDigit(scalars[scan]) {
                scan += 1
            }
            if scan > index && scan < scalars.count && scalars[scan] == "$" {
                let digits = String(String.UnicodeScalarView(scalars[index..<scan]))
                guard let oneBased = Int(digits), oneBased >= 1 else {
                    return nil
                }
                explicitIndex = oneBased - 1
                index = scan + 1
            }

            // Optional flags: - + 0 # ' space
            while index < scalars.count && isFlagScalar(scalars[index]) {
                index += 1
            }

            // Optional width digits
            while index < scalars.count && isASCIIDigit(scalars[index]) {
                index += 1
            }

            // Optional .precision digits (requires at least one digit, matching APPLE_SPECIFIER)
            if index < scalars.count && scalars[index] == "." {
                index += 1
                let precisionStart = index
                while index < scalars.count && isASCIIDigit(scalars[index]) {
                    index += 1
                }
                guard index > precisionStart else {
                    return nil
                }
            }

            // Optional length modifier: hh, ll, h, l, q, z, t, j
            if index < scalars.count {
                let current = scalars[index]
                if (current == "h" || current == "l")
                    && index + 1 < scalars.count
                    && scalars[index + 1] == current
                {
                    index += 2
                } else if isLengthModifier(current) {
                    index += 1
                }
            }

            guard index < scalars.count && isConversionSpecifier(scalars[index]) else {
                return nil
            }
            index += 1

            let argIndex: Int
            if let explicit = explicitIndex {
                if usedSequential {
                    return nil
                }
                usedPositional = true
                argIndex = explicit
            } else {
                if usedPositional {
                    return nil
                }
                usedSequential = true
                argIndex = nextSequential
                nextSequential += 1
            }

            guard argIndex >= 0 && argIndex < arguments.count else {
                return nil
            }
            output += arguments[argIndex]
        }

        return output
    }

    private static func normalizeLanguage(_ raw: String) -> String {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else {
            return "en"
        }
        guard isSafeLanguageTag(trimmed) else {
            logError("Rejected unsafe language tag: \(trimmed)")
            return "en"
        }
        return trimmed
    }

    private static func locale(for language: String) -> Locale {
        switch language {
        case "zh-Hans":
            return Locale(identifier: "zh_CN")
        case "zh-Hant":
            return Locale(identifier: "zh_TW")
        case "en":
            return Locale(identifier: "en_US")
        default:
            return Locale(identifier: language)
        }
    }

    private static func isSafeLanguageTag(_ language: String) -> Bool {
        guard !language.isEmpty, !language.contains("..") else {
            return false
        }
        return language.unicodeScalars.allSatisfy { scalar in
            (scalar.value >= 0x41 && scalar.value <= 0x5A) // A-Z
                || (scalar.value >= 0x61 && scalar.value <= 0x7A) // a-z
                || (scalar.value >= 0x30 && scalar.value <= 0x39) // 0-9
                || scalar == "-"
        }
    }

    private static func loadTranslations(resourcesDir: String?, language: String) -> [String: String] {
        if language == "en" {
            return [:]
        }
        guard isSafeLanguageTag(language) else {
            logError("Rejected unsafe language tag: \(language)")
            return [:]
        }
        guard let resourcesDir, !resourcesDir.isEmpty else {
            return [:]
        }
        let fileURL = URL(fileURLWithPath: resourcesDir, isDirectory: true)
            .appendingPathComponent("i18n", isDirectory: true)
            .appendingPathComponent("\(language).json", isDirectory: false)
        do {
            let data = try Data(contentsOf: fileURL)
            return try JSONDecoder().decode([String: String].self, from: data)
        } catch {
            logError("Failed to load i18n dictionary \(fileURL.path): \(error)")
            return [:]
        }
    }

    private static func logError(_ message: String) {
        let line = "[HeelerLocalization] WARNING \(message)\n"
        FileHandle.standardError.write(Data(line.utf8))
    }

    private static func isASCIIDigit(_ scalar: Unicode.Scalar) -> Bool {
        scalar.value >= 0x30 && scalar.value <= 0x39
    }

    private static func isFlagScalar(_ scalar: Unicode.Scalar) -> Bool {
        switch scalar {
        case "-", "+", "0", "#", "'", " ":
            return true
        default:
            return false
        }
    }

    private static func isLengthModifier(_ scalar: Unicode.Scalar) -> Bool {
        switch scalar {
        case "h", "l", "q", "z", "t", "j":
            return true
        default:
            return false
        }
    }

    private static func isConversionSpecifier(_ scalar: Unicode.Scalar) -> Bool {
        switch scalar {
        case "@", "d", "D", "i", "u", "U", "x", "X", "o", "O",
             "f", "F", "e", "E", "g", "G", "a", "A", "c", "C", "s", "S", "p":
            return true
        default:
            return false
        }
    }
}

// `String(localized:)` for Foundation builds that lack it (Android, Linux).
#if !canImport(Darwin)
extension String {
    public struct LocalizationValue: ExpressibleByStringInterpolation, Sendable {
        public let key: String
        let arguments: [String]
        let english: String

        public init(stringLiteral value: String) {
            let built = LocalizationFormatBuilder(stringLiteral: value)
            key = built.key
            arguments = built.arguments
            english = built.english
        }

        public init(stringInterpolation: StringInterpolation) {
            key = stringInterpolation.builder.key
            arguments = stringInterpolation.builder.arguments
            english = stringInterpolation.builder.english
        }

        public struct StringInterpolation: StringInterpolationProtocol, Sendable {
            var builder: LocalizationFormatBuilder.StringInterpolation

            public init(literalCapacity: Int, interpolationCount: Int) {
                builder = LocalizationFormatBuilder.StringInterpolation(
                    literalCapacity: literalCapacity,
                    interpolationCount: interpolationCount
                )
            }

            public mutating func appendLiteral(_ literal: String) {
                builder.appendLiteral(literal)
            }

            public mutating func appendInterpolation(_ value: Int) {
                builder.appendInterpolation(value)
            }

            public mutating func appendInterpolation(_ value: Int32) {
                builder.appendInterpolation(value)
            }

            public mutating func appendInterpolation(_ value: Int16) {
                builder.appendInterpolation(value)
            }

            public mutating func appendInterpolation(_ value: Int8) {
                builder.appendInterpolation(value)
            }

            public mutating func appendInterpolation(_ value: some UnsignedInteger) {
                builder.appendInterpolation(value)
            }

            public mutating func appendInterpolation(_ value: some SignedInteger) {
                builder.appendInterpolation(value)
            }

            public mutating func appendInterpolation(_ value: some BinaryFloatingPoint) {
                builder.appendInterpolation(value)
            }

            public mutating func appendInterpolation(_ value: some Any) {
                builder.appendInterpolation(value)
            }
        }
    }

    public init(
        localized value: LocalizationValue,
        table: String? = nil,
        bundle: Bundle? = nil,
        locale: Locale = .current,
        comment: StaticString? = nil
    ) {
        self = HeelerLocalization.translate(
            key: value.key,
            arguments: value.arguments,
            fallback: value.english
        )
    }

    public init(
        localized key: StaticString,
        defaultValue: LocalizationValue,
        table: String? = nil,
        bundle: Bundle? = nil,
        locale: Locale = .current,
        comment: StaticString? = nil
    ) {
        self = HeelerLocalization.translate(
            key: "\(key)",
            arguments: defaultValue.arguments,
            fallback: defaultValue.english
        )
    }
}
#endif
