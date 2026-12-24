import Foundation
import Testing
@testable import HeelerAndroid

/// The test host from android/scripts/test-host.sh, as test-bridge.sh hands
/// it in. Nil without it: the end-to-end tests then do not run.
struct TestHost {
    /// The server the host runs its agent and shell in (`test-host.sh start <backend>`).
    enum Backend: String {
        case tmux, herdr, core

        /// The server's `kind` in `onboarding` and `hosts`.
        var serverKind: String {
            switch self {
            case .tmux: "tmux"
            case .herdr: "herdrTUI"
            case .core: "herdrCore"
            }
        }

        /// The Console's workspace for a pane started in `directory`: the
        /// tmux session or herdr workspace `main`; on Herdr Core, with no
        /// desktop app, the launch folder.
        func workspace(startedIn directory: String) -> String {
            switch self {
            case .tmux, .herdr: "main"
            case .core: URL(fileURLWithPath: directory).lastPathComponent
            }
        }

        /// A shell command, run from a pane of that server, that opens
        /// another shell named `name`: a tmux window or herdr tab in `main`,
        /// or a herdr-core terminal.
        func newTab(_ name: String) -> String {
            switch self {
            // -t main: inside an attached pane tmux would pick Heeler's
            // attach session, which the Console hides.
            case .tmux: "tmux new-window -d -t main: -n \(name)"
            case .herdr: "herdr tab create --workspace w1 --label \(name) --no-focus >/dev/null"
            case .core: "~/.local/bin/herdr-core run --bg --name \(name) bash >/dev/null"
            }
        }
    }

    let address: String
    let port: Int
    let hostKey: String
    let backend: Backend
    /// The host runs systemd and Node.js, so the Host Helper installs there.
    var runsHostHelper = false
    let username = "heeler"
    let password = "heeler-pass"

    static let current: TestHost? = {
        let environment = ProcessInfo.processInfo.environment
        guard let address = environment["HEELER_ANDROID_TEST_HOST"], let key = environment["HEELER_ANDROID_TEST_HOST_KEY"],
            let backend = Backend(rawValue: environment["HEELER_ANDROID_TEST_BACKEND"] ?? "core")
        else { return nil }
        return TestHost(
            address: address, port: Int(environment["HEELER_ANDROID_TEST_PORT"] ?? "") ?? 22, hostKey: key, backend: backend,
            runsHostHelper: environment["HEELER_ANDROID_TEST_HELPER"] == "1")
    }()
}

/// Drives a HeelerBridge exactly as the Kotlin app does: JSON commands in,
/// JSON events and terminal bytes out, all on the main actor.
@MainActor
final class BridgeHarness {
    typealias JSON = [String: Any]

    private(set) var events: [JSON] = []
    private(set) var printed: [Int: Data] = [:]
    private(set) var deltas: [Int: [JSON]] = [:]
    private var bridge: HeelerBridge?
    private var nextID = 1

    /// A bridge over `directory` (files and cache under it) and a fixed key.
    init(
        directory: URL,
        protocolVersion: Int = 1,
        resourcesDir: String? = nil,
        locale: String? = nil,
        secretKey: String? = nil
    ) {
        var configuration: JSON = [
            "protocol": protocolVersion,
            "filesDir": directory.appendingPathComponent("files").path,
            "cacheDir": directory.appendingPathComponent("cache").path,
            "secretKey": secretKey ?? Data(repeating: 7, count: 32).base64EncodedString(),
        ]
        // helper.zlib, as the app copies it (test-bridge.sh packs it).
        if let resourcesDir {
            configuration["resourcesDir"] = resourcesDir
        } else if let resources = ProcessInfo.processInfo.environment["HEELER_ANDROID_TEST_RESOURCES"] {
            configuration["resourcesDir"] = resources
        }
        if let locale {
            configuration["locale"] = locale
        }
        let text = String(decoding: try! JSONSerialization.data(withJSONObject: configuration), as: UTF8.self)
        bridge = HeelerBridge(configurationJSON: text) { [weak self] output in self?.record(output) }
    }

    private func record(_ output: HeelerBridge.Output) {
        switch output {
        case .event(let text):
            guard let object = try? JSONSerialization.jsonObject(with: Data(text.utf8)) as? JSON else {
                Issue.record("Swift sent something that is not a JSON object: \(text)")
                return
            }
            events.append(object)
        case .terminalOutput(let terminal, let data):
            printed[terminal, default: Data()].append(data)
        case .chatDelta(let chat, let data):
            if let object = try? JSONSerialization.jsonObject(with: data) as? JSON {
                deltas[chat, default: []].append(object)
            }
        }
    }

    // MARK: Commands

    /// Sends raw text, as Kotlin's `send` would.
    func sendRaw(_ text: String) {
        bridge?.receive(text)
    }

    /// Sends a command and waits for its reply.
    func reply(_ command: String, _ arguments: JSON = [:], timeout: Duration = .seconds(60)) async throws -> JSON {
        let id = nextID
        nextID += 1
        var object = arguments
        object["cmd"] = command
        object["id"] = id
        sendRaw(String(decoding: try JSONSerialization.data(withJSONObject: object), as: UTF8.self))
        return try await wait("reply to \(command)", timeout: timeout) { events in
            events.last { $0["type"] as? String == "reply" && $0["id"] as? Int == id }
        }
    }

    /// Sends a command and returns its result, failing the test on an error reply.
    @discardableResult
    func call(_ command: String, _ arguments: JSON = [:], timeout: Duration = .seconds(60)) async throws -> JSON {
        let answer = try await reply(command, arguments, timeout: timeout)
        guard answer["ok"] as? Bool == true, let result = answer["result"] as? JSON else {
            throw HarnessError.refused(command, answer["error"] as? JSON ?? [:])
        }
        return result
    }

    /// What a second `start` does: the running bridge sends its state again.
    func announce() {
        bridge?.announce()
    }

    func input(_ terminal: Int, _ text: String) {
        bridge?.terminalInput(terminal, Data(text.utf8))
    }

    func resize(_ terminal: Int, columns: Int, rows: Int) {
        bridge?.terminalResize(terminal, columns: columns, rows: rows)
    }

    // MARK: Waiting

    /// The newest event of `type`, once one satisfies `matches`.
    func latest(
        _ type: String, timeout: Duration = .seconds(60), where matches: @escaping (JSON) -> Bool = { _ in true }
    ) async throws -> JSON {
        try await wait("a \(type) event", timeout: timeout) { events in
            guard let newest = events.last(where: { $0["type"] as? String == type }), matches(newest) else { return nil }
            return newest
        }
    }

    /// Any event of `type` since `start` that satisfies `matches`.
    func any(
        _ type: String, since start: Int = 0, timeout: Duration = .seconds(60), where matches: @escaping (JSON) -> Bool
    ) async throws -> JSON {
        try await wait("a \(type) event", timeout: timeout) { events in
            events[min(start, events.count)...].first { $0["type"] as? String == type && matches($0) }
        }
    }

    /// Terminal output so far, once it contains `text`.
    @discardableResult
    func output(_ terminal: Int, containing needle: String, timeout: Duration = .seconds(30)) async throws -> String {
        do {
            return try await wait("terminal \(terminal) to print \(needle)", timeout: timeout) { _ in
                let text = String(decoding: self.printed[terminal] ?? Data(), as: UTF8.self)
                return text.contains(needle) ? text : nil
            }
        } catch HarnessError.timedOut(let what, let recent) {
            let tail = String(decoding: (printed[terminal] ?? Data()).suffix(600), as: UTF8.self)
            throw HarnessError.timedOut(what, "\(recent)\nthe terminal's last output: \(tail.debugDescription)")
        }
    }

    func clearOutput(_ terminal: Int) {
        printed[terminal] = Data()
    }

    var eventCount: Int { events.count }

    private func wait<T>(_ what: String, timeout: Duration, _ found: ([JSON]) -> T?) async throws -> T {
        let deadline = ContinuousClock.now + timeout
        while ContinuousClock.now < deadline {
            if let value = found(events) { return value }
            try await Task.sleep(for: .milliseconds(50))
        }
        if let value = found(events) { return value }
        let recent = events.suffix(6).map { object in
            String(decoding: (try? JSONSerialization.data(withJSONObject: object)) ?? Data(), as: UTF8.self).prefix(600)
        }
        throw HarnessError.timedOut(what, recent.joined(separator: "\n"))
    }

    enum HarnessError: Error, CustomStringConvertible {
        case refused(String, JSON)
        case timedOut(String, String)

        var description: String {
            switch self {
            case .refused(let command, let error): "\(command) failed: \(error)"
            case .timedOut(let what, let recent): "timed out waiting for \(what); last events:\n\(recent)"
            }
        }
    }
}

// MARK: Add Host

extension BridgeHarness {
    /// Opens Add Host and fills its Connect step as a user does: the
    /// address, the port under More Options, the user, the password.
    func fillAddHost(_ host: TestHost, password: String? = nil) async throws {
        try await call("onboarding.open")
        try await call("onboarding.set", ["field": "address", "value": host.address])
        try await call("onboarding.setRoute", ["field": "port", "value": String(host.port)])
        try await call("onboarding.set", ["field": "user", "value": host.username])
        try await call("onboarding.set", ["field": "auth", "value": "password"])
        try await call("onboarding.set", ["field": "password", "value": password ?? host.password])
    }

    /// The open Add Host, once it satisfies `matches`.
    func wizard(_ matches: @escaping (JSON) -> Bool = { _ in true }) async throws -> JSON {
        let snapshot = try await latest("onboarding") { ($0["wizard"] as? JSON).map(matches) ?? false }
        return snapshot["wizard"] as? JSON ?? [:]
    }

    /// The Servers step's rows.
    func foundServers(_ wizard: JSON) -> [JSON] {
        (wizard["servers"] as? JSON)?.objects("rows") ?? []
    }

    /// Adds the test host with the Servers a look found running, trusting its key.
    func addHost(_ host: TestHost) async throws -> String {
        try await fillAddHost(host)
        try await call("onboarding.connect")
        _ = try await wizard { $0["step"] as? String == "trust" }
        try await call("onboarding.trust")
        _ = try await wizard { $0["step"] as? String == "servers" }
        return try #require(try await call("onboarding.finish")["hostId"] as? String)
    }
}

extension Dictionary where Key == String, Value == Any {
    subscript(path path: String...) -> Any? {
        var value: Any? = self
        for key in path {
            value = (value as? [String: Any])?[key]
        }
        return value
    }

    func objects(_ key: String) -> [[String: Any]] {
        self[key] as? [[String: Any]] ?? []
    }
}
