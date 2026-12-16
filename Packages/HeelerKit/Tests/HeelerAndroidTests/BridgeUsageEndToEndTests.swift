import Foundation
import Testing
@testable import HeelerAndroid

/// Usage against the test host, a step of BridgeEndToEndTests' walk. The
/// Herdr TUI host reads it through the repository's Heeler plugin over 30
/// days of generated transcripts (android/testhost/usage-fixture.py), with
/// the programs' Usage Limits from the stand-ins in android/testhost/cli.
/// Tmux and Herdr Core read Usage through the Host Helper, which the test
/// hosts do not run, so the tab says what that Host needs.
extension BridgeEndToEndTests {
    /// Before any Host: the tab offers Add Host, and the commands refuse
    /// what they do not know.
    func usageWithoutHosts(_ bridge: BridgeHarness) async throws {
        try await bridge.call("usage.open")
        let usage = try await bridge.latest("usage") { $0["open"] as? Bool == true }
        #expect(usage["content"] as? String == "noHosts")
        #expect(usage["title"] as? String == "All Hosts")
        #expect(usage.objects("metrics").compactMap { $0["title"] as? String } == ["Est. Cost", "Tokens"])
        #expect(usage.objects("ranges").compactMap { $0["title"] as? String } == ["Today", "7 Days", "30 Days"])
        #expect(try await bridge.reply("usage.metric", ["metric": "dollars"])[path: "error", "code"] as? String == "badArguments")
        #expect(try await bridge.reply("usage.scope", ["hostId": UUID().uuidString])[path: "error", "code"] as? String == "notFound")
        #expect(try await bridge.reply("usage.setChoice", ["hostId": UUID().uuidString, "claude": true])[path: "error", "code"] as? String == "notFound")
        #expect(try await bridge.reply("usage.refresh")["ok"] as? Bool == true)
    }

    func usageReadsTheHost(_ bridge: BridgeHarness, _ host: TestHost, hostID: String) async throws {
        try await bridge.call("usage.open")
        guard host.backend == .herdr else {
            let usage = try await bridge.latest("usage", timeout: .seconds(120)) { $0["content"] as? String == "message" }
            let lines = usage[path: "message", "lines"] as? [String] ?? []
            #expect(lines.first?.contains("Host Helper") == true, "\(lines)")
            let item = try #require(usage.objects("menu").first { $0["hostId"] as? String != nil })
            #expect(item["enabled"] as? Bool == false)
            #expect(item["detail"] as? String == "Needs the Host Helper")
            return
        }
        // The first read waits for the plugin's scan of the transcripts.
        var usage = try await bridge.latest("usage", timeout: .seconds(180)) { $0["content"] as? String == "report" }
        #expect(usage["title"] as? String == "All Hosts")
        #expect(try #require(usage[path: "hero", "value"] as? String).hasPrefix("$9,90"))
        #expect(usage[path: "hero", "lines"] as? [String] == ["12.1B tokens on this Host"])
        #expect((usage[path: "hero", "unpriced"] as? String)?.hasPrefix("Includes unpriced tokens (281M") == true)
        #expect(usage.objects("days").count == 30)
        let names = (usage[path: "programs", "rows"] as? [JSON] ?? []).compactMap { $0["name"] as? String }
        #expect(Set(names) == ["Claude Code", "Codex", "Antigravity"])
        let cells = (usage[path: "calendar", "cells"] as? [JSON] ?? []).filter { $0["selectable"] as? Bool == true }
        #expect(cells.count == 30)
        // Claude Code limits start off, as on iOS: Codex and Antigravity, fullest first.
        usage = try await bridge.latest("usage", timeout: .seconds(120)) { chips($0).count == 2 }
        #expect(chips(usage).map { "\($0["top"] ?? "") \($0["bottom"] ?? "") \($0["percentText"] ?? "")" }
            == ["Codex Weekly 57%", "Antigravity Gemini · Weekly 36%"])

        try await bridge.call("usage.setChoice", ["hostId": hostID, "claude": true])
        usage = try await bridge.latest("usage", timeout: .seconds(120)) { snapshot in
            chips(snapshot).contains { $0["program"] as? String == "claude" && $0["percent"] != nil }
        }
        #expect(chips(usage).map { "\($0["top"] ?? "") \($0["bottom"] ?? "") \($0["percentText"] ?? "")" }
            == ["Codex Weekly 57%", "Antigravity Gemini · Weekly 36%", "Claude Code Weekly 30%"])
        // Details: every window with its reset, per Host.
        let details = try #require(usage.objects("settings").first)
        #expect(details["readsUsage"] as? Bool == true)
        let cards = (usage[path: "details", "hosts"] as? [JSON])?.first?.objects("cards") ?? []
        let codex = try #require(cards.first { $0["program"] as? String == "codex" })
        #expect(codex["plan"] as? String == "Plus")
        let windows = codex.objects("groups").flatMap { $0.objects("windows") }
        #expect(windows.map { "\($0["name"] ?? "") \($0["percentText"] ?? "")" } == ["5-hour 22%", "Weekly 57%"])
        #expect(windows.allSatisfy { ($0["reset"] as? String)?.hasPrefix("Resets ") == true })
        #expect(windows.allSatisfy { ($0["countdown"] as? String)?.hasPrefix("in ") == true })

        // The figure follows the metric and the range, the scope its Host.
        try await bridge.call("usage.metric", ["metric": "tokens"])
        usage = try await bridge.latest("usage") { $0["metric"] as? String == "tokens" }
        #expect(usage[path: "hero", "value"] as? String == "12.1B")
        #expect(usage[path: "hero", "unit"] as? String == "tokens")
        try await bridge.call("usage.range", ["range": "today"])
        usage = try await bridge.latest("usage") { $0["range"] as? String == "today" }
        #expect(usage[path: "hero", "label"] as? String == "Token Usage · Today")
        #expect((usage[path: "chart", "dates"] as? [String])?.count == 7)
        try await bridge.call("usage.scope", ["hostId": hostID])
        usage = try await bridge.latest("usage") { $0["scope"] as? String == hostID }
        #expect(usage["title"] as? String == "\(host.username)@\(host.address)")
        #expect(try await bridge.reply("usage.refresh", timeout: .seconds(120))["ok"] as? Bool == true)

        try await bridge.call("usage.scope", ["hostId": NSNull()])
        try await bridge.call("usage.metric", ["metric": "cost"])
        try await bridge.call("usage.range", ["range": "last30Days"])
        _ = try await bridge.latest("usage") { ($0["scope"] as? String) == nil && $0["range"] as? String == "last30Days" }
    }

    private func chips(_ usage: JSON) -> [JSON] {
        (usage["limits"] as? JSON)?.objects("chips") ?? []
    }
}
