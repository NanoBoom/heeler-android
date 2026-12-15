import Foundation
import Observation

/// Calls `changed` with what `read` returns, now and after each change, the
/// way a SwiftUI view re-renders: `withObservationTracking` re-armed after
/// each change, the value read on the next main-actor turn so a burst of
/// mutations coalesces, and no call when the value equals the last one.
/// A snapshot feed reads an encoded snapshot, so equal JSON is never sent
/// twice in a row.
@MainActor
final class Watch<Value: Equatable>: Resendable {
    private let read: @MainActor () -> Value
    private let changed: @MainActor (Value) -> Void
    private var last: Value?
    private var isScheduled = false
    private var isCancelled = false

    init(_ read: @escaping @MainActor () -> Value, changed: @escaping @MainActor (Value) -> Void) {
        self.read = read
        self.changed = changed
        track()
    }

    /// Calls `changed` with the current value even when it has not changed.
    func resend() {
        last = nil
        track()
    }

    func cancel() {
        isCancelled = true
    }

    private func track() {
        guard !isCancelled else { return }
        let value = withObservationTracking {
            read()
        } onChange: { [weak self] in
            Task { @MainActor in self?.schedule() }
        }
        guard value != last else { return }
        last = value
        changed(value)
    }

    private func schedule() {
        guard !isScheduled else { return }
        isScheduled = true
        Task { @MainActor in
            isScheduled = false
            track()
        }
    }
}

@MainActor
protocol Resendable: AnyObject {
    func resend()
    func cancel()
}
