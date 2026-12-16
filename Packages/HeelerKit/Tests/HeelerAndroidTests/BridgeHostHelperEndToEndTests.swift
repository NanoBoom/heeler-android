import Foundation
import Testing
@testable import HeelerAndroid

/// The Host Helper against the systemd test host (test-host.sh start systemd:
/// tmux on a host whose PID 1 is systemd, with Node.js), as the app walks it:
/// Host detail reads it as not installed and Usage leads there, the sheet
/// lists what it writes, installs it, turns linger on, Usage reads its
/// figures through it, and Remove takes it away again.
@Suite(.serialized)
@MainActor
struct BridgeHostHelperEndToEndTests {
    typealias JSON = [String: Any]

    @Test(.enabled(if: TestHost.current?.runsHostHelper == true, "needs the systemd test host (BACKENDS=systemd test-bridge.sh)"))
    func installsLingersReadsUsageAndRemoves() async throws {
        let host = try #require(TestHost.current)
        let directory = FileManager.default.temporaryDirectory.appendingPathComponent("bridge-helper-\(UUID().uuidString)")
        defer { try? FileManager.default.removeItem(at: directory) }
        let bridge = BridgeHarness(directory: directory)
        _ = try await bridge.latest("ready")
        let hostID = try await addHost(bridge, host)

        #expect(try await bridge.reply("helper.open", ["hostId": UUID().uuidString])[path: "error", "code"] as? String == "notFound")
        try await bridge.call("helper.open", ["hostId": hostID])
        var helper = try await snapshot(bridge) { Self.value($0) == "Not Installed" }
        #expect(helper["hostId"] as? String == hostID)
        #expect(helper[path: "row", "title"] as? String == "Host Helper")
        #expect(helper[path: "row", "mark"] == nil)
        #expect(helper[path: "sheet", "detail"] as? String
            == "A background service for Agent Notifications, Live Activity, Usage, and Pi and Oh My Pi Chat.")
        #expect(helper[path: "sheet", "install", "title"] as? String == "Install")
        #expect(helper[path: "sheet", "remove"] == nil)
        let locations = (helper[path: "sheet", "files"] as? JSON)?.objects("locations") ?? []
        #expect(locations.prefix(2).compactMap { $0["title"] as? String } == ["Helper", "systemd Unit"])
        let files = try #require(locations.first)
        #expect(files["summary"] as? String == "~/.local/share/heeler/host-helper")
        #expect((files["count"] as? String)?.hasSuffix(" files") == true)
        #expect(files[path: "folder", "folders"] as? [JSON] != nil)
        // Linger is off, and the sheet offers it before an install too, as on iOS.
        #expect(helper[path: "sheet", "linger", "button"] as? String == "Turn On Linger")
        #expect(try await bridge.reply("helper.remove", ["hostId": hostID])[path: "error", "code"] as? String == "refused")

        // Usage waits on the Helper, and says where to get it.
        try await bridge.call("usage.open")
        let waiting = try await bridge.latest("usage", timeout: .seconds(120)) { $0["content"] as? String == "message" }
        #expect(waiting[path: "message", "lines"] as? [String] == ["Usage needs the Host Helper. See this Host's details."])
        #expect(waiting[path: "message", "hostHelper"] as? String == hostID)

        // Install: the Host has linger off, so the Helper says so and offers it.
        try await bridge.call("helper.install", ["hostId": hostID], timeout: .seconds(180))
        helper = try await snapshot(bridge) { Self.settled($0, "Linger Off") }
        #expect(helper[path: "sheet", "failure"] == nil, "\(helper[path: "sheet", "failure"] ?? "")")
        #expect(helper[path: "row", "mark"] as? String == "warning")
        #expect(helper[path: "sheet", "linger", "button"] as? String == "Turn On Linger")
        #expect(helper[path: "sheet", "remove", "title"] as? String == "Remove the Host Helper?")

        try await bridge.call("helper.linger", ["hostId": hostID], timeout: .seconds(120))
        helper = try await snapshot(bridge) { Self.settled($0, "0.5.25") }
        #expect(helper[path: "sheet", "detail"] as? String == "The Host Helper is running.")
        #expect(helper[path: "sheet", "linger"] == nil)
        #expect(helper[path: "row", "mark"] == nil)

        // Usage reads the Host through the Helper now.
        let usage = try await bridge.latest("usage", timeout: .seconds(240)) { $0["content"] as? String == "report" }
        #expect((usage[path: "hero", "value"] as? String)?.hasPrefix("$") == true)
        let names = (usage[path: "programs", "rows"] as? [JSON] ?? []).compactMap { $0["name"] as? String }
        #expect(Set(names) == ["Claude Code", "Codex", "Antigravity"])

        try await bridge.call("helper.remove", ["hostId": hostID], timeout: .seconds(120))
        helper = try await snapshot(bridge) { Self.settled($0, "Not Installed") }
        #expect(helper[path: "sheet", "failure"] == nil, "\(helper[path: "sheet", "failure"] ?? "")")
        #expect(helper[path: "sheet", "remove"] == nil)
        let removed = try await bridge.latest("usage", timeout: .seconds(120)) { $0["content"] as? String == "message" }
        #expect(removed[path: "message", "hostHelper"] as? String == hostID)

        try await bridge.call("helper.close", ["hostId": hostID])
        _ = try await snapshot(bridge) { $0["hostId"] == nil }
    }

    /// The newest `hostHelper` snapshot once `matches` holds; on a timeout, the
    /// failure shows the last one, which the generic wait leaves out.
    private func snapshot(
        _ bridge: BridgeHarness, timeout: Duration = .seconds(90), where matches: @escaping (JSON) -> Bool
    ) async throws -> JSON {
        do {
            return try await bridge.latest("hostHelper", timeout: timeout, where: matches)
        } catch {
            let last = bridge.events.last { $0["type"] as? String == "hostHelper" }
            let text = last.flatMap { try? JSONSerialization.data(withJSONObject: $0) }.map { String(decoding: $0, as: UTF8.self) }
            Issue.record("the last hostHelper snapshot: \(text?.prefix(1500) ?? "none")")
            throw error
        }
    }

    private static func value(_ helper: JSON) -> String? {
        helper[path: "row", "value"] as? String
    }

    /// No action runs, and the row reads `value`.
    private static func settled(_ helper: JSON, _ value: String) -> Bool {
        helper[path: "sheet", "busy"] as? Bool == false && Self.value(helper) == value
    }

    private func addHost(_ bridge: BridgeHarness, _ host: TestHost) async throws -> String {
        try await bridge.call("onboarding.start", [
            "address": host.address, "port": host.port, "username": host.username, "auth": "password",
            "password": host.password,
        ])
        _ = try await bridge.latest("onboarding") { $0["step"] as? String == "trust" }
        try await bridge.call("onboarding.trust", ["accept": true])
        _ = try await bridge.latest("onboarding") { $0["step"] as? String == "servers" }
        let hostID = try #require(try await bridge.call("onboarding.finish")["hostId"] as? String)
        _ = try await bridge.latest("hosts") { snapshot in
            snapshot.objects("hosts").contains { $0["hostId"] as? String == hostID && $0[path: "status", "state"] as? String == "connected" }
        }
        return hostID
    }
}
