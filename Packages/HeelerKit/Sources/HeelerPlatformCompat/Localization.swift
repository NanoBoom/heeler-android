// `String(localized:)` for Foundation builds that lack it (Android, Linux).
// It returns the English source text with its arguments filled in. `key` is
// the same format key Xcode writes to the String Catalog ("Hello %@"), so a
// translation lookup can be added here without touching any call site.
#if !canImport(Darwin)
import Foundation

extension String {
    public struct LocalizationValue: ExpressibleByStringInterpolation, Sendable {
        public let key: String
        let english: String

        public init(stringLiteral value: String) {
            key = value
            english = value
        }

        public init(stringInterpolation: StringInterpolation) {
            key = stringInterpolation.key
            english = stringInterpolation.english
        }

        public struct StringInterpolation: StringInterpolationProtocol, Sendable {
            var key = ""
            var english = ""

            public init(literalCapacity: Int, interpolationCount: Int) {}

            public mutating func appendLiteral(_ literal: String) {
                key += literal.replacingOccurrences(of: "%", with: "%%")
                english += literal
            }

            public mutating func appendInterpolation(_ value: some BinaryInteger) {
                key += "%lld"
                english += String(value)
            }

            public mutating func appendInterpolation(_ value: some BinaryFloatingPoint) {
                key += "%lf"
                english += "\(value)"
            }

            public mutating func appendInterpolation(_ value: some Any) {
                key += "%@"
                english += String(describing: value)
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
        self = value.english
    }

    public init(
        localized key: StaticString,
        defaultValue: LocalizationValue,
        table: String? = nil,
        bundle: Bundle? = nil,
        locale: Locale = .current,
        comment: StaticString? = nil
    ) {
        self = defaultValue.english
    }
}
#endif
