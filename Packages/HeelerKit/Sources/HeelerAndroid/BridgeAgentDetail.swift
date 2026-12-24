import Foundation
import HeelerCore
import HeelerDomain
import HeelerExtensionCore

/// An agent's detail chrome as the iOS app draws it (BRIDGE.md, `console`):
/// the status line's Git item, the agent switcher's chips, the "…" menu's
/// items, and the commands those menus send (`agent.*`).
extension HeelerBridge {
    func performAgentCommand(_ command: String, _ data: Data, _ core: Core) async throws -> Data {
        let reference = try BridgeWire.decode(AgentReference.self, from: data)
        let agent = try consoleAgent(reference, core)
        let console = core.console
        switch command {
        case "agent.pin":
            console.togglePin(hostID: agent.hostID, paneID: agent.agent.paneID)
            return done()
        case "agent.close":
            guard BridgeAgentMenu.offers(agent, console).close else {
                throw BridgeError(code: "refused", message: String(localized: "this Host cannot close the agent"))
            }
            let request = console.closeRequest(for: agent)
            let confirmed = try BridgeWire.decode(AgentClose.self, from: data).confirmed ?? false
            if !confirmed, request.asksFirst {
                return BridgeWire.encode(CloseResult(confirmation: CloseConfirmation(agent, request)))
            }
            if request == .removeSavedChat {
                guard console.removeSavedChat(agent) else {
                    throw BridgeError(code: "refused", message: String(localized: "the chat is no longer saved"))
                }
                return BridgeWire.encode(CloseResult(closed: true))
            }
            // AgentAttachStore's close: the pane, kept to the core the detail opened on.
            let pin = console.corePin(on: agent.hostID)
            let close = ClosePaneStore(paneTitle: AgentTerminalDisplayTitle.title(for: agent)) {
                try await console.closePane(agent.agent.paneID, on: agent.hostID, keepingTo: pin)
            }
            await close.confirmClose()
            if case .failed(let message) = close.state { throw BridgeError(code: "failed", message: message) }
            return BridgeWire.encode(CloseResult(closed: true))
        case "agent.rename":
            let rename = try BridgeWire.decode(AgentRename.self, from: data)
            let store = try renameStore(rename.subject, agent, console)
            store.input = rename.name
            guard store.canSubmit else {
                throw BridgeError(code: "refused", message: store.validationMessage ?? String(localized: "Enter a name."))
            }
            await store.submit()
            if case .failed(let message) = store.state { throw BridgeError(code: "failed", message: message) }
            return done()
        default:
            throw BridgeError.unknownCommand(command)
        }
    }

    func consoleAgent(_ reference: AgentReference, _ core: Core) throws -> ConsoleAgent {
        let host = try record(reference.hostId, core)
        guard let agent = core.console.agents.first(where: { $0.hostID == host.id && $0.agent.paneID == reference.paneId })
        else { throw BridgeError.notFound("agent \(reference.paneId) on host \(reference.hostId)") }
        return agent
    }

    /// The rename sheets of the agent's "…" menu, each with the store iOS gives it.
    private func renameStore(_ subject: String, _ agent: ConsoleAgent, _ console: ConsoleStore) throws -> RenameStore {
        let offers = BridgeAgentMenu.offers(agent, console)
        let hostID = agent.hostID
        switch subject {
        case "agent" where offers.renameAgent:
            return console.agentNameStore(for: agent, keepingTo: console.corePin(on: hostID))
        case "workspace" where offers.renameWorkspace:
            let pin = console.corePin(on: hostID)
            return RenameStore.workspace(currentLabel: agent.workspaceLabel ?? "") { label in
                try await console.renameWorkspace(agent.agent.workspaceID, label: label, on: hostID, keepingTo: pin)
            }
        case "tab" where BridgeAgentMenu.renamesTab(agent, console):
            let core = console.hostCores[hostID]
            return RenameStore(subject: .tab, currentValue: agent.tabLabel ?? "") { label in
                try await console.renameTab(agent.agent.tabID, label: label ?? "", on: hostID, keepingTo: core)
            }
        case "agent":
            throw BridgeError(code: "refused", message: String(localized: "this Host cannot rename the agent"))
        case "workspace":
            throw BridgeError(code: "refused", message: String(localized: "this Host cannot rename the workspace"))
        case "tab":
            throw BridgeError(code: "refused", message: String(localized: "this Host cannot rename the tab"))
        default:
            throw BridgeError.badArguments("subject must be agent, workspace or tab")
        }
    }

    // MARK: Wire types

    struct AgentReference: Decodable {
        let hostId: String
        let paneId: String
    }

    private struct AgentClose: Decodable {
        let confirmed: Bool?
    }

    private struct AgentRename: Decodable {
        let subject: String
        let name: String
    }

    private struct CloseResult: Encodable {
        var closed: Bool?
        var confirmation: CloseConfirmation?
    }

    /// iOS's close dialog (`AgentCloseConfirmation`, which is SwiftUI's).
    private struct CloseConfirmation: Encodable {
        let title: String
        let message: String
        let button: String

        init(_ agent: ConsoleAgent, _ request: AgentCloseRequest) {
            switch request {
            case .closeAgent(let loss):
                title = String(localized: "Close \(AgentTerminalDisplayTitle.title(for: agent))?")
                message = loss.message(workspace: agent.workspaceLabel)
                button = String(localized: "Close Agent")
            case .removeSavedChat:
                title = SavedChatRemovalCopy.question
                message = SavedChatRemovalCopy.message(naming: AgentTerminalDisplayTitle.title(for: agent))
                button = SavedChatRemovalCopy.confirm
            }
        }
    }
}

/// What the agent's "…" menu offers (`AgentDetailMenuOffers` and the items
/// `AgentTerminalView.backHeaderActions` adds), with what each item's sheet
/// starts from. A missing key is an item not offered.
struct BridgeAgentMenu: Encodable, Equatable {
    struct Rename: Encodable, Equatable {
        let value: String
        var hint: String?
    }

    /// The pane ID Copy Pane ID copies.
    var copyPaneId: String?
    var renameTab: Rename?
    var renameAgent: Rename?
    var renameWorkspace: Rename?
    var newAgent: Bool?
    /// Close Agent's title: "Close Agent", or "Remove Saved Chat".
    var close: String?
    /// The list row's swipe button for the same: "Close", or "Remove".
    var swipeClose: String?

    @MainActor
    init(_ agent: ConsoleAgent, _ console: ConsoleStore) {
        let offers = Self.offers(agent, console)
        let savedChat = console.isSavedChat(agent.id)
        if offers.copyPaneID {
            copyPaneId = console.capabilities(for: agent.hostID).copyablePaneID(agent.agent.paneID)
        }
        if Self.renamesTab(agent, console) { renameTab = Rename(value: agent.tabLabel ?? "") }
        if offers.renameAgent {
            let store = RenameStore(subject: .agent(detectedKind: agent.agent.kind), currentValue: agent.agent.name ?? "") { _ in }
            renameAgent = Rename(value: store.input, hint: store.clearHint)
        }
        if offers.renameWorkspace { renameWorkspace = Rename(value: agent.workspaceLabel ?? "") }
        if offers.newAgent { newAgent = true }
        if offers.close {
            close = savedChat ? SavedChatRemovalCopy.action : String(localized: "Close Agent")
            swipeClose = savedChat ? SavedChatRemovalCopy.confirm : String(localized: "Close")
        }
    }

    @MainActor
    static func offers(_ agent: ConsoleAgent, _ console: ConsoleStore) -> AgentDetailMenuOffers {
        AgentDetailMenuOffers(
            capabilities: console.capabilities(for: agent.hostID), workspaceID: agent.agent.workspaceID,
            removesSavedChat: console.isSavedChat(agent.id))
    }

    @MainActor
    static func renamesTab(_ agent: ConsoleAgent, _ console: ConsoleStore) -> Bool {
        console.capabilities(for: agent.hostID).renamesExistingTabs && !console.isSavedChat(agent.id)
    }
}

/// The Git item of the agent's status line, as iOS's `TideGitItem`
/// (Sources/Heeler/Changes/TideGitPrompt.swift) reads a Changes read: the
/// branch (or `@` and the short commit), then Tide's nonzero counts in
/// order, "⇣1 ⇡2 ~1 +3 !4 ?2". Nil until the Checkout was read.
struct BridgeGitItem: Encodable, Equatable {
    static let truncationLength = 24

    let branch: String
    let detached: Bool
    let counts: [String]

    @MainActor
    init?(_ store: ChangesStore?) {
        guard let store, case .loaded(let changes) = store.phase, !store.timedOutKeepingContent else { return nil }
        switch changes.head.branch {
        case .named(let name):
            branch = name.count > Self.truncationLength ? String(name.prefix(Self.truncationLength - 1)) + "…" : name
            detached = false
        case .detached:
            branch = changes.head.commit.map { String($0.prefix(7)) } ?? "HEAD"
            detached = true
        }
        var ahead = 0, behind = 0
        if case .tracking(let a, let b) = changes.head.upstream?.state {
            ahead = a
            behind = b
        }
        var conflicted = 0, staged = 0, dirty = 0
        for file in changes.files {
            if file.kind == .conflicted {
                conflicted += 1
                continue
            }
            switch file.staging {
            case .staged: staged += 1
            case .unstaged: dirty += 1
            case .both:
                staged += 1
                dirty += 1
            case nil: break
            }
        }
        counts = [("⇣", behind), ("⇡", ahead), ("~", conflicted), ("+", staged), ("!", dirty), ("?", changes.totals.untrackedItems)]
            .filter { $0.1 > 0 }
            .map { $0.0 + $0.1.formatted() }
    }
}

/// One chip of the agent switcher (iOS's `TerminalAgentSwitcher.items`):
/// every agent in the Console's order, its list row's first line as one
/// line, and the program beside it when another chip of another program
/// reads the same. `hidden` agents are on Hosts the lists' Host filter
/// leaves out; the agent on screen keeps its chip anyway.
struct BridgeSwitcherChip: Encodable, Equatable {
    let hostId: String
    let paneId: String
    let title: String
    let qualifier: String?
    let status: String
    let pinned: Bool
    let hidden: Bool

    @MainActor
    static func chips(
        _ agents: [ConsoleAgent], hostFilter: Set<Host.ID>, pins: PinnedAgentsStore,
        layout: (Host.ID) -> AgentRowLayout
    ) -> [BridgeSwitcherChip] {
        let resolved = agents.map { agent in
            let card = AgentCardPresentation(agent: agent, layout: layout(agent.hostID))
            return (
                title: card.switcherTitle, namesAgent: card.namesAgent(inFirst: 1),
                program: AgentNotificationIdentity.kindLabel(agent.agent.kind))
        }
        let programsByTitle = Dictionary(grouping: resolved, by: \.title).mapValues { Set($0.map(\.program)) }
        return zip(agents, resolved).map { agent, entry in
            let shared = !entry.namesAgent && (programsByTitle[entry.title]?.count ?? 0) > 1
            return BridgeSwitcherChip(
                hostId: agent.hostID.uuidString, paneId: agent.agent.paneID, title: entry.title,
                qualifier: shared ? entry.program : nil, status: agent.agent.status.rawValue,
                pinned: pins.isPinned(hostID: agent.hostID, paneID: agent.agent.paneID),
                hidden: !hostFilter.isEmpty && !hostFilter.contains(agent.hostID))
        }
    }
}
