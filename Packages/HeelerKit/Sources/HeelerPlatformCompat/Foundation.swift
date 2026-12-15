// Foundation API that Apple platforms have and corelibs Foundation (Android,
// Linux) lacks, and the error a missing platform service throws. Empty on
// Apple platforms.
#if !canImport(Darwin)
import Foundation

extension URL {
    /// The directory `FileManager` names for `.cachesDirectory`, as on Apple
    /// platforms. Corelibs Foundation reads it from `XDG_CACHE_HOME`, which
    /// the Android host sets to `Context.getCacheDir()` before Swift runs.
    public static var cachesDirectory: URL {
        FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0]
    }

    /// Android and Linux have no security-scoped URLs: no scope starts, so
    /// there is none to stop.
    public func startAccessingSecurityScopedResource() -> Bool {
        false
    }

    public func stopAccessingSecurityScopedResource() {}
}

/// A platform service this build has no implementation of, or whose
/// implementation the host app has not installed.
public struct PlatformServiceUnavailable: LocalizedError, Equatable, Sendable {
    public let service: String

    public init(_ service: String) {
        self.service = service
    }

    public var errorDescription: String? {
        "\(service) is not available on this device."
    }
}
#endif
