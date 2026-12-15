// The parts of Apple's `os` module (and QuartzCore's clock) that HeelerKit
// uses, for platforms that do not have them (Android, Linux). Empty where `os`
// exists, so Apple builds still use the real modules.
#if !canImport(os)
import Foundation

public enum OSLogPrivacy: Sendable {
    case auto
    case `public`
    case `private`
    case sensitive
}

/// Like `os_log`, an interpolated value is redacted unless it is marked
/// `privacy: .public`.
public struct OSLogMessage: ExpressibleByStringInterpolation, Sendable {
    let text: String

    public init(stringLiteral value: String) {
        text = value
    }

    public init(stringInterpolation: StringInterpolation) {
        text = stringInterpolation.text
    }

    public struct StringInterpolation: StringInterpolationProtocol, Sendable {
        var text = ""

        public init(literalCapacity: Int, interpolationCount: Int) {}

        public mutating func appendLiteral(_ literal: String) {
            text += literal
        }

        public mutating func appendInterpolation(_ value: some Any, privacy: OSLogPrivacy = .auto) {
            text += privacy == .public ? String(describing: value) : "<private>"
        }
    }
}

public struct Logger: Sendable {
    private let prefix: String

    public init(subsystem: String, category: String) {
        prefix = "[\(subsystem):\(category)]"
    }

    public func trace(_ message: OSLogMessage) { write("TRACE", message) }
    public func debug(_ message: OSLogMessage) { write("DEBUG", message) }
    public func info(_ message: OSLogMessage) { write("INFO", message) }
    public func notice(_ message: OSLogMessage) { write("NOTICE", message) }
    public func warning(_ message: OSLogMessage) { write("WARNING", message) }
    public func error(_ message: OSLogMessage) { write("ERROR", message) }
    public func fault(_ message: OSLogMessage) { write("FAULT", message) }

    private func write(_ level: String, _ message: OSLogMessage) {
        FileHandle.standardError.write(Data("\(prefix) \(level) \(message.text)\n".utf8))
    }
}

/// Signposts exist only for Instruments, so they record nothing here.
public struct OSSignpostIntervalState: Sendable {}

public struct OSSignposter: Sendable {
    public init(subsystem: String, category: String) {}

    public func beginInterval(_ name: StaticString) -> OSSignpostIntervalState {
        OSSignpostIntervalState()
    }

    public func endInterval(_ name: StaticString, _ state: OSSignpostIntervalState) {}
}

public typealias CFTimeInterval = Double

/// QuartzCore's monotonic clock, in seconds.
public func CACurrentMediaTime() -> CFTimeInterval {
    ProcessInfo.processInfo.systemUptime
}

/// `os.OSAllocatedUnfairLock` over `NSLock`.
public final class OSAllocatedUnfairLock<State>: @unchecked Sendable {
    private let lock = NSLock()
    private var state: State

    public init(initialState: State) {
        state = initialState
    }

    public func withLock<R>(_ body: (inout State) throws -> R) rethrows -> R {
        lock.lock()
        defer { lock.unlock() }
        return try body(&state)
    }

    public func withLockUnchecked<R>(_ body: (inout State) throws -> R) rethrows -> R {
        try withLock(body)
    }
}

extension OSAllocatedUnfairLock where State == Void {
    public convenience init() {
        self.init(initialState: ())
    }

    public func withLock<R>(_ body: () throws -> R) rethrows -> R {
        try withLock { (_: inout Void) in try body() }
    }
}
#endif
