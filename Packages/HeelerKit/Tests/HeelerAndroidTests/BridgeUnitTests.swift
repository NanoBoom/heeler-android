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
        let host = Host(address: "10.0.2.2", port: 2222, username: "heeler", serverKind: .herdrCore)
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
    private let core = Host(address: "studio.local", port: 22, username: "me", serverKind: .herdrCore)
    private var secondCore: HeelerCore.Host { Host(address: "studio.local", port: 22, username: "me", serverKind: .herdrCore, sessionName: "s2") }

    private func row(_ statuses: [HeelerCore.Host.ID: EventsSessionStatus], _ hosts: [HeelerCore.Host]) throws -> BridgeHostRow {
        let machine = try #require(HostMachine.grouped(hosts).first)
        return BridgeHostRow(
            machine: machine, statuses: statuses, standingFailures: [:],
            latencies: [hosts[0].id: .milliseconds(12)], systemMetrics: [:], syncIssues: [:])
    }

    @Test func aConnectedServerMakesTheHostConnectedBesideOneThatIsDown() throws {
        let second = secondCore
        let down = EventsSessionStatus.reconnecting(
            attempt: 6, delay: .seconds(5), failure: .herdrCoreNotRunning(socketPath: "/tmp/hc.sock", socketFilePresent: false))
        let row = try row([core.id: .connected, second.id: down], [core, second])
        #expect(HostMachine.grouped([core, second]).count == 1)
        #expect(row.group == .connected)
        #expect(row.tone == .connected)
        #expect(row.detail == "me@studio.local")
        #expect(row.trailing == "12 ms")
        #expect(row.servers.count == 2)
        #expect(row.servers.map(\.tone) == [.connected, .reconnecting])
    }

    @Test func withNoServerConnectedTheOneThatMostNeedsTheUserFilesTheHost() throws {
        let second = secondCore
        let row = try row([core.id: .connecting, second.id: .failed(.herdrCoreNotRunning(socketPath: "/tmp/hc.sock", socketFilePresent: false))], [core, second])
        #expect(row.group == .cannotConnect)
        #expect(row.isProblem)
        #expect(row.servers.map(\.offersRetry) == [false, true])
    }

    @Test func aServerNotHeardFromYetIsTrying() throws {
        #expect(try row([:], [core]).group == .trying)
        #expect(try row([core.id: .suspended], [core]).group == .notConnected)
    }

    @Test func nonHerdrCoreRecordsAreMarkedUnsupportedAndNotRetried() throws {
        let tmux = Host(address: "studio.local", port: 22, username: "me", serverKind: .tmux)
        let row = try row([tmux.id: .connected], [tmux])
        #expect(row.group == .cannotConnect)
        #expect(row.tone == .unavailable)
        #expect(row.isProblem)
        #expect(row.detail == HeelerBridge.unsupportedHostMessage)
        #expect(row.servers.map(\.offersRetry) == [false])
    }

    /// iOS's chips: the four Servers that most need the user when there are
    /// more, kept in their order, then the count of the rest, then at most
    /// two found Servers, dashed, and the count of the others.
    @Test func chipsKeepTheServersThatNeedTheUserAndPointOutFoundOnes() throws {
        let sessions = (1...5).map { Host(address: "studio.local", port: 22, username: "me", serverKind: .herdrCore, sessionName: "s\($0)") }
        var statuses: [HeelerCore.Host.ID: EventsSessionStatus] = [:]
        for host in sessions { statuses[host.id] = .connected }
        statuses[sessions[4].id] = .failed(.herdrCoreNotRunning(socketPath: "/tmp/hc.sock", socketFilePresent: false))
        let chips = try row(statuses, sessions).chips(unseen: ["core-a", "core-b", "core-c"])
        // The fourth connected session gives way to the one that stopped.
        #expect(chips.prefix(3).allSatisfy { $0.tone == .connected })
        #expect(chips[3].tone != .connected && chips[3].tone != nil)
        #expect(chips[4].text == "+1 more" && chips[4].tone == nil)
        #expect(chips.suffix(3).map(\.text) == ["core-a", "core-b", "1 more"])
        #expect(chips.suffix(3).filter(\.isFound).count == 3)
    }

    /// The CPU, memory and disk line reads only the connected Server's, and
    /// turns orange from 80 % and red from 90 %, rounded as iOS rounds it.
    @Test func theMetricsLineComesFromTheConnectedServer() throws {
        let second = secondCore
        let machine = try #require(HostMachine.grouped([core, second]).first)
        let row = BridgeHostRow(
            machine: machine, statuses: [core.id: .connecting, second.id: .connected], standingFailures: [:],
            latencies: [:], systemMetrics: [core.id: HostSystemMetrics(cpu: 0.1), second.id: HostSystemMetrics(cpu: 0.344, memory: 0.799, disk: 0.904)],
            syncIssues: [:])
        let line = BridgeMetricFigure.line(try #require(row.systemMetrics))
        #expect(line.map(\.symbol) == ["cpu", "memorychip", "internaldrive"])
        #expect(line.map(\.text) == ["34%", "80%", "90%"])
        #expect(line.map(\.level) == ["normal", "high", "critical"])
        #expect(line[0].spoken == "CPU 34%")
        let down = BridgeHostRow(
            machine: machine, statuses: [core.id: .connecting, second.id: .connecting], standingFailures: [:],
            latencies: [:], systemMetrics: [second.id: HostSystemMetrics(cpu: 0.3)], syncIssues: [:])
        #expect(down.systemMetrics == nil)
    }
}

/// Android only accepts `herdr-core` servers at the bridge boundary.
@MainActor
struct BridgeHerdrCoreOnlyTests {
    @Test func supportedHostsFilterDropsNonHerdrCoreRecords() {
        let core = Host(address: "a.local", port: 22, username: "me", serverKind: .herdrCore)
        let tmux = Host(address: "b.local", port: 22, username: "me", serverKind: .tmux)
        let herdr = Host(address: "c.local", port: 22, username: "me", serverKind: .herdrTUI)
        let rex = Host(address: "d.local", port: 22, username: "me", serverKind: .rex)
        #expect(HeelerBridge.supportedHosts([core, tmux, herdr, rex]).map(\.id) == [core.id])
    }

    @Test func setupGuideOnlyListsHerdrCore() {
        let guide = BridgeSetupGuide.guide()
        #expect(guide.backends.map(\.id) == ["herdrCore"])
        #expect(guide.pages.count == 3)
        #expect(BridgeSetupGuide.backend(.herdrCore) == "herdrCore")
        #expect(BridgeSetupGuide.backend(.tmux) == nil)
        #expect(BridgeSetupGuide.backend(.herdrTUI) == nil)
        #expect(BridgeSetupGuide.backend(.rex) == nil)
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

/// Chat's Markdown reaches the app as raw `markdown` source (parsed on Android
/// in Kotlin via `StreamingMarkdownParser`); Swift no longer ships `blocks`.
struct BridgeMarkdownContractTests {
    @Test func chatLiveDeltaAndMarkdownContractAreRegistered() throws {
        let delta = ChatLiveDelta(op: "replace", rowId: "streaming:1:0", seq: 1, text: "**bold**", phase: "streaming")
        let data = BridgeWire.encode(delta)
        let object = try #require(try JSONSerialization.jsonObject(with: data) as? [String: Any])
        #expect(object["text"] as? String == "**bold**")
        #expect(object["op"] as? String == "replace")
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
