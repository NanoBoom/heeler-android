import Foundation
import HeelerChatCore
import HeelerCore
import HeelerCoreTestSupport
import HeelerDomain
import HeelerExtensionCore
import Testing
@testable import HeelerAndroid

@MainActor
struct BridgeStartTests {
    @Test func aConfigForAnotherProtocolIsFatalAndCommandsAreRefused() async throws {
        let directory = FileManager.default.temporaryDirectory.appendingPathComponent("bridge-start-\(UUID().uuidString)")
        let bridge = BridgeHarness(directory: directory, protocolVersion: 2)
        let fatal = try await bridge.latest("fatal")
        #expect(fatal["code"] as? String == "badConfig")
        #expect(bridge.eventCount == 1)
        #expect(try await bridge.reply("state.resync")[path: "error", "code"] as? String == "notReady")
    }
}

struct SealedSecretVaultTests {
    private func directory() -> URL {
        FileManager.default.temporaryDirectory.appendingPathComponent("vault-\(UUID().uuidString)")
    }

    @Test func secretsSurviveANewVaultWithTheSameKey() throws {
        let folder = directory()
        let key = Data(repeating: 1, count: 32)
        let store = try SealedSecretVault(directory: folder, key: key).store(service: "dev.bybee.heeler.ssh", accessGroup: nil)
        try store.write(Data("hunter2".utf8), account: "host-password-1")
        try store.write(Data("other".utf8), account: "host-password-2")
        try store.removeSecret(account: "host-password-2")
        try store.removeSecret(account: "never-written")

        let reopened = try SealedSecretVault(directory: folder, key: key).store(service: "dev.bybee.heeler.ssh", accessGroup: nil)
        #expect(try reopened.read(account: "host-password-1") == Data("hunter2".utf8))
        #expect(try reopened.readAll() == ["host-password-1": Data("hunter2".utf8)])
        let otherService = try SealedSecretVault(directory: folder, key: key).store(service: "another", accessGroup: nil)
        #expect(try otherService.read(account: "host-password-1") == nil)
    }

    @Test func theFilesHoldNoPlainTextAndAnotherKeyCannotOpenThem() throws {
        let folder = directory()
        let store = try SealedSecretVault(directory: folder, key: Data(repeating: 1, count: 32))
            .store(service: "dev.bybee.heeler.ssh", accessGroup: nil)
        try store.write(Data("hunter2".utf8), account: "host-password-1")
        for name in try FileManager.default.contentsOfDirectory(atPath: folder.path) {
            let bytes = try Data(contentsOf: folder.appendingPathComponent(name))
            #expect(bytes.range(of: Data("hunter2".utf8)) == nil)
            #expect(bytes.range(of: Data("host-password-1".utf8)) == nil)
        }
        let wrongKey = try SealedSecretVault(directory: folder, key: Data(repeating: 2, count: 32))
            .store(service: "dev.bybee.heeler.ssh", accessGroup: nil)
        #expect(throws: SealedSecretVault.VaultError.self) { try wrongKey.read(account: "host-password-1") }
        #expect(throws: SealedSecretVault.VaultError.badKey) { try SealedSecretVault(directory: folder, key: Data(count: 16)) }
    }
}

/// On Android UserDefaults lives only as long as the process; SettingsFile's
/// file is what the next process starts from.
@MainActor
struct SettingsFileTests {
    private func folder() -> URL {
        FileManager.default.temporaryDirectory.appendingPathComponent("settings-\(UUID().uuidString)")
    }

    @Test func theHostCatalogAndPinnedKeysSurviveTheProcess() async throws {
        let folder = folder()
        nonisolated(unsafe) let defaults = InMemoryUserDefaults()
        let secrets = VolatileSecretStore()
        let host = Host(address: "10.0.2.2", port: 2222, username: "heeler", serverKind: .tmux)
        let pin = HostKeyFingerprint(digest: Data(repeating: 9, count: 32), algorithm: "ssh-ed25519")

        try HostStore(defaults: defaults, secrets: secrets).add(host)
        await UserDefaultsKnownHostsStore(defaults: defaults).setFingerprint(pin, host: "10.0.2.2", port: 2222)
        try SettingsFile(directory: folder, defaults: defaults).save()

        // The process ends: what it held in memory is gone.
        for key in defaults.dictionaryRepresentation().keys {
            defaults.removeObject(forKey: key)
        }
        #expect(HostStore(defaults: defaults, secrets: secrets).hosts.isEmpty)
        #expect(await UserDefaultsKnownHostsStore(defaults: defaults).fingerprints(host: "10.0.2.2", port: 2222).isEmpty)

        try SettingsFile(directory: folder, defaults: defaults).restore()
        #expect(HostStore(defaults: defaults, secrets: secrets).hosts.map(\.id) == [host.id])
        #expect(await UserDefaultsKnownHostsStore(defaults: defaults).fingerprints(host: "10.0.2.2", port: 2222) == [pin])
    }

    @Test func theCheckFailsWhenNothingCanBeWritten() throws {
        let defaults = InMemoryUserDefaults()
        // A file where the settings folder belongs.
        let blocked = folder()
        try Data().write(to: blocked)

        #expect(throws: (any Error).self) { try SettingsFile(directory: blocked, defaults: defaults).check() }
        try SettingsFile(directory: folder(), defaults: defaults).check()
    }
}

/// The Hosts list files a Host as iOS does (ADR 0058): one connected Server
/// makes the Host connected, whatever its other Servers are doing.
struct BridgeHostRowTests {
    private let herdr = Host(address: "studio.local", port: 22, username: "me", serverKind: .herdrTUI)
    private var tmux: HeelerCore.Host { Host(address: "studio.local", port: 22, username: "me", serverKind: .tmux) }

    private func row(_ statuses: [HeelerCore.Host.ID: EventsSessionStatus], _ hosts: [HeelerCore.Host]) throws -> BridgeHostRow {
        let machine = try #require(HostMachine.grouped(hosts).first)
        return BridgeHostRow(
            machine: machine, statuses: statuses, standingFailures: [:],
            latencies: [hosts[0].id: .milliseconds(12)], syncIssues: [:])
    }

    @Test func aConnectedServerMakesTheHostConnectedBesideOneThatIsDown() throws {
        let tmux = tmux
        let down = EventsSessionStatus.reconnecting(
            attempt: 6, delay: .seconds(5), failure: .tmuxServerNotRunning(socketName: "default"))
        let row = try row([herdr.id: .connected, tmux.id: down], [herdr, tmux])
        #expect(HostMachine.grouped([herdr, tmux]).count == 1)
        #expect(row.group == .connected)
        #expect(row.tone == .connected)
        #expect(row.detail == "me@studio.local")
        #expect(row.trailing == "12 ms")
        #expect(row.servers.map(\.label) == ["Herdr TUI", "Tmux"])
        #expect(row.servers.map(\.tone) == [.connected, .reconnecting])
    }

    @Test func withNoServerConnectedTheOneThatMostNeedsTheUserFilesTheHost() throws {
        let tmux = tmux
        let row = try row([herdr.id: .connecting, tmux.id: .failed(.tmuxServerNotRunning(socketName: "default"))], [herdr, tmux])
        #expect(row.group == .cannotConnect)
        #expect(row.isProblem)
        #expect(row.servers.map(\.offersRetry) == [false, true])
    }

    @Test func aServerNotHeardFromYetIsTrying() throws {
        #expect(try row([:], [herdr]).group == .trying)
        #expect(try row([herdr.id: .suspended], [herdr]).group == .notConnected)
    }

    /// iOS's chips: the four Servers that most need the user when there are
    /// more, kept in their order, then the count of the rest, then at most
    /// two found Servers, dashed, and the count of the others.
    @Test func chipsKeepTheServersThatNeedTheUserAndPointOutFoundOnes() throws {
        let sockets = (1...5).map { Host(address: "studio.local", port: 22, username: "me", serverKind: .tmux, sessionName: "s\($0)") }
        var statuses: [HeelerCore.Host.ID: EventsSessionStatus] = [:]
        for host in sockets { statuses[host.id] = .connected }
        statuses[sockets[4].id] = .failed(.tmuxServerNotRunning(socketName: "s5"))
        let chips = try row(statuses, sockets).chips(unseen: ["Herdr TUI", "Rex", "Herdr Core"])
        // The fourth connected socket gives way to the one that stopped.
        #expect(chips.prefix(3).allSatisfy { $0.tone == .connected })
        #expect(chips[3].tone != .connected && chips[3].tone != nil)
        #expect(chips[4].text == "+1 more" && chips[4].tone == nil)
        #expect(chips.suffix(3).map(\.text) == ["Herdr TUI", "Rex", "1 more"])
        #expect(chips.suffix(3).filter(\.isFound).count == 3)
    }

    /// The CPU, memory and disk line reads only the connected Server's, and
    /// turns orange from 80 % and red from 90 %, rounded as iOS rounds it.
    @Test func theMetricsLineComesFromTheConnectedServer() throws {
        let tmux = tmux
        let machine = try #require(HostMachine.grouped([herdr, tmux]).first)
        let row = BridgeHostRow(
            machine: machine, statuses: [herdr.id: .connecting, tmux.id: .connected], standingFailures: [:],
            latencies: [:], systemMetrics: [herdr.id: HostSystemMetrics(cpu: 0.1), tmux.id: HostSystemMetrics(cpu: 0.344, memory: 0.799, disk: 0.904)],
            syncIssues: [:])
        let line = BridgeMetricFigure.line(try #require(row.systemMetrics))
        #expect(line.map(\.symbol) == ["cpu", "memorychip", "internaldrive"])
        #expect(line.map(\.text) == ["34%", "80%", "90%"])
        #expect(line.map(\.level) == ["normal", "high", "critical"])
        #expect(line[0].spoken == "CPU 34%")
        let down = BridgeHostRow(
            machine: machine, statuses: [herdr.id: .connecting, tmux.id: .connecting], standingFailures: [:],
            latencies: [:], systemMetrics: [tmux.id: HostSystemMetrics(cpu: 0.3)], syncIssues: [:])
        #expect(down.systemMetrics == nil)
    }
}

/// Agent rows read as the iOS Agents list's: Row 1's text with the Host on
/// the right, then Row 2 with the Checkout's totals on the right.
struct BridgeAgentCardTests {
    private func agent(title: String = "Storefront", kind: String = "claude") -> ConsoleAgent {
        ConsoleAgent(
            hostID: UUID(), hostName: "Studio Mac",
            agent: Agent(.fixture(paneID: "%1", kind: kind, title: title)),
            workspaceLabel: "checkout-retry", repositoryCheckout: nil)
    }

    private func card(_ agent: ConsoleAgent, changes: [BridgeChangesBadge.Part]? = nil) -> BridgeAgentCard {
        BridgeAgentCard(
            presentation: AgentCardPresentation(agent: agent, layout: .hostWithoutPluginDefault, leadsWithMark: true),
            qualifier: nil, hostName: agent.hostName, status: agent.agent.status, changes: changes)
    }

    @Test func theTitleAndWorkspaceRowsCarryTheHostAndTheTotals() {
        let totals = [BridgeChangesBadge.Part(text: "+82", tone: "added"), .init(text: "\u{2212}2", tone: "removed")]
        let card = card(agent(), changes: totals)
        #expect(card.title == "Storefront")
        #expect(card.trailing == [.init(kind: "host", text: "Studio Mac")])
        #expect(card.lines == [.init(text: "checkout-retry", trailing: [.init(kind: "changes", parts: totals)])])
    }

    @Test func withoutTotalsTheWorkspaceLineEndsBare() {
        #expect(card(agent()).lines == [.init(text: "checkout-retry", trailing: [])])
    }

    @Test func theMarkNamesTheTintedTemplateOrAMonogram() {
        let claude = BridgeAgentMark(kind: "claude")
        #expect(claude.asset == "claude")
        #expect(claude.tint == "#D97757")
        let droid = BridgeAgentMark(kind: "droid")
        #expect(droid.asset == nil)
        #expect(droid.monogram == "D")
    }
}

/// Chat's Markdown reaches the app as iOS's renderer reads it: blocks with
/// their placement, and runs with their inline styles.
struct BridgeMarkdownTests {
    private func blocks(_ source: String) throws -> [[String: Any]] {
        let data = BridgeWire.encode(ChatMarkdown.blocks(from: source).map(BridgeBlock.init))
        return try #require(try JSONSerialization.jsonObject(with: data) as? [[String: Any]])
    }

    private func runs(_ block: [String: Any]) -> [(String, [String], String?)] {
        block.objects("runs").map { run in
            (run["text"] as? String ?? "", run["styles"] as? [String] ?? [], run["link"] as? String)
        }
    }

    @Test func inlineStylesAndLinksArriveAsRuns() throws {
        let paragraph = try #require(try blocks(
            "Plain **bold** *italic* ~~gone~~ `code` [site](https://example.com) [local](heeler://x)").first)
        let runs = runs(paragraph)
        #expect(runs.map(\.0).joined() == "Plain bold italic gone code site local")
        #expect(runs.first { $0.0 == "bold" }?.1 == ["strong"])
        #expect(runs.first { $0.0 == "italic" }?.1 == ["emphasis"])
        #expect(runs.first { $0.0 == "gone" }?.1 == ["strikethrough"])
        #expect(runs.first { $0.0 == "code" }?.1 == ["code"])
        #expect(runs.first { $0.0 == "site" }?.2 == "https://example.com")
        // A link Chat's policy refuses keeps its text and loses its link.
        #expect(runs.contains { $0.0.contains("local") && $0.2 == nil })
    }

    @Test func blocksKeepTheirKindsMarkersAndPlacement() throws {
        let source = """
            # Title

            - one
              - nested

            > quoted

            ```swift
            let x = 1
            ```

            | Name | Size |
            | :--- | ---: |
            | a | **1** |
            """
        let blocks = try blocks(source)
        #expect(blocks.map { $0["kind"] as? String } == ["heading", "listItem", "listItem", "paragraph", "code", "table"])
        #expect(blocks[0]["level"] as? Int == 1)
        #expect(blocks[1]["marker"] as? String == "•")
        #expect(blocks[2]["marker"] as? String == "◦")
        #expect(blocks[2]["depth"] as? Int == 2)
        #expect(blocks[1]["blankLineBefore"] as? Bool == true)
        #expect(blocks[3]["quoteDepth"] as? Int == 1)
        #expect(blocks[4]["language"] as? String == "swift")
        #expect(blocks[4]["text"] as? String == "let x = 1")
        let table = try #require(blocks[5]["table"] as? [String: Any])
        #expect(table["columns"] as? [String] == ["left", "right"])
        let rows = try #require(table["rows"] as? [[[[String: Any]]]])
        #expect(rows.count == 2)
        #expect(rows[1][1].first?["styles"] as? [String] == ["strong"])
    }
}

/// The timeline reaches the app folded as iOS folds it, every header open,
/// each row naming the header that hides it when closed.
@MainActor
struct BridgeTimelineTests {
    private func row(_ id: String, _ content: ChatRow.Content) -> ChatRow {
        ChatRow(id: .entry(ChatEntryID(id)), content: content, revision: 1, topSpacing: 0)
    }

    private func tool(_ id: String, _ kind: ChatToolActivity.Kind = .command) -> ChatRow {
        row(id, .tool(ChatToolActivity(kind: kind, name: "Bash", title: id, status: .succeeded)))
    }

    @Test func aFinishedTurnFoldsItsStepsAndItsCallsGroup() throws {
        let rows = [
            row("u1", .user(ChatUserMessage(text: "go"))),
            row("r1", .reasoning(ChatReasoning(text: "thinking"))),
            tool("t1"), tool("t2"), tool("t3", .fileRead),
            row("a1", .assistant(source: "done", blocks: [])),
        ]
        let start = Date(timeIntervalSince1970: 1_791_266_142)
        let turns = [ChatTurn(firstEntryID: ChatEntryID("u1"), startedAt: start, endedAt: start + 35, ending: .completed)]
        let projected = HeelerBridge.projectedRows(
            rows, turns: turns, precedingTurnEnd: nil, signals: ChatTurnSignals(activity: .idle))

        let ids: [String] = projected.map { HeelerBridge.wireID($0.row.id) }
        let parents: [String?] = projected.map { $0.parent.map(HeelerBridge.wireID) }
        #expect(ids == ["u1", "turn:a1", "r1", "group:t3", "t1", "t2", "t3", "a1"])
        #expect(parents == [nil, nil, "turn:a1", "turn:a1", "group:t3", "group:t3", "group:t3", nil])
        guard case .toolGroup(let group) = projected[3].row.content else {
            Issue.record("no group")
            return
        }
        #expect(group.summary == "Ran 2 commands, Read 1 file")
    }
}

/// The header's model line reads as iOS's: each program's model by its
/// catalog title, and an effort only where that program offers it.
@MainActor
struct BridgeHeaderTests {
    private func line(_ program: ChatProgram, _ model: String?, _ effort: String?) -> String? {
        var transcript = ChatTranscript()
        transcript.model = model
        transcript.effort = effort
        return HeelerBridge.headerSettings(program: program, transcript: transcript, codex: .fallback).modelLine
    }

    @Test func eachProgramNamesItsModelAndKeepsOnlyEffortsItOffers() {
        #expect(line(.claude, "claude-opus-5-5", "xhigh") == "Opus 5.5 · xhigh")
        #expect(line(.codex, "gpt-6-luna", "high") == "GPT-6-Luna · high")
        #expect(line(.codex, "gpt-6-luna", "ultra") == "GPT-6-Luna")
        #expect(line(.agy, "gemini-4-hydrogen", "xhigh") == "Gemini 4 Hydrogen · xhigh")
        #expect(line(.agy, "gemini-pro-orchestrator", nil) == "Orchestrator (Carbon)")
        #expect(line(.pi, "some-model", "high") == "some-model")
        #expect(line(.claude, nil, "high") == nil)
    }
}

/// Host detail's look failure, split as iOS's `HostFailureCopy` splits it.
struct BridgeFailureCopyTests {
    @Test func theFirstSentenceLeadsAndTheRestWaitsBehindDetails() {
        let copy = BridgeFailureCopy(splitting: "The Host did not answer. Check that it is awake.")
        #expect(copy == BridgeFailureCopy(brief: "The Host did not answer.", detail: "Check that it is awake."))
        #expect(BridgeFailureCopy(splitting: "Timed out") == BridgeFailureCopy(brief: "Timed out", detail: nil))
        #expect(BridgeFailureCopy(splitting: "First line\nSecond line").detail == "Second line")
    }

    @Test func aRejectedLoginSaysWhichCredentialTheHostRejected() {
        let summary = TransportError.authenticationFailed.presentation.summary
        let failure = HostServerScanner.Failure(summary: summary, message: "Rejected. Add the key on the Host.")
        #expect(BridgeFailureCopy(failure, authMethod: .password).brief == "The Host rejected the username or password.")
        #expect(BridgeFailureCopy(failure, authMethod: .deviceKey).brief == "This Host rejected your Device Key.")
        #expect(BridgeFailureCopy(failure, authMethod: .deviceKey).detail == "Add the key on the Host.")
    }

    @Test func addHostSaysWhatToDoAboutARejectedLoginInItsOwnWords() {
        let summary = TransportError.authenticationFailed.presentation.summary
        let failure = HostServerScanner.Failure(summary: summary, message: "Rejected. Add the key on the Host.")
        let password = BridgeFailureCopy(failure, authMethod: .password, inWizard: true)
        #expect(password == BridgeFailureCopy(
            brief: "The Host rejected the username or password.", detail: "Check the username and password, then tap Try Again."))
        let deviceKey = BridgeFailureCopy(failure, authMethod: .deviceKey, inWizard: true)
        #expect(deviceKey.brief == "This Host rejected your Device Key.")
        #expect(deviceKey.detail?.hasSuffix("or switch to Password, then tap Try Again.") == true)
        let unreachable = HostServerScanner.Failure(
            summary: "SSH unavailable", message: "Could not reach the Host over SSH. Check the address and port.")
        #expect(BridgeFailureCopy(unreachable, authMethod: .password, inWizard: true) == BridgeFailureCopy(
            brief: "Could not reach the Host over SSH.", detail: "Check the address and port."))
    }
}
