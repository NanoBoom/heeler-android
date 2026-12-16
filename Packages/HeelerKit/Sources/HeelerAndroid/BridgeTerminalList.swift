import Foundation
import HeelerCore
import HeelerDomain

/// The Terminals list as the iOS Terminals tab lays it out (BRIDGE.md,
/// `terminalList`): `TerminalListPresentationStore` groups the shells By
/// Workspace or By Host and folds them; this sends the rows in order.
extension HeelerBridge {
    func terminalListSnapshot(_ core: Core) -> Data {
        let console = core.console, store = core.terminalList
        let hosts = core.hostStore.hosts.filter(\.serverKind.isConfirmed)
        let machines = HostMachine.grouped(hosts)
        let hostFilter = core.agentList.hostFilter
        let query = core.queries.terminals.trimmingCharacters(in: .whitespacesAndNewlines)
        let projection = store.projection(hosts: core.hostStore.hosts, console: console)
        var items: [TerminalListItem] = []
        func add(_ workspace: TerminalWorkspaceGroup, showsHost: Bool, nested: Bool) {
            items.append(TerminalListItem(workspace: workspace, showsHost: showsHost, nested: nested, console))
        }
        switch store.mode {
        case .byWorkspace:
            for workspace in projection.workspaces(filteredHostIDs: hostFilter, searchQuery: query) {
                add(workspace, showsHost: true, nested: false)
            }
        case .byHost:
            for group in projection.hostGroups(filteredHostIDs: hostFilter, searchQuery: query) {
                items.append(TerminalListItem(host: group))
                guard !group.isCollapsed, !group.opensConnectionDetail else { continue }
                for workspace in group.workspaces { add(workspace, showsHost: false, nested: true) }
            }
        }
        let snapshot = TerminalListSnapshot(
            mode: store.mode.rawValue,
            modes: TerminalListPresentationMode.allCases.map { Mode(mode: $0.rawValue, title: $0.title) },
            isFiltered: !hostFilter.isEmpty,
            hosts: machines.count > 1
                ? machines.compactMap { machine in
                    machine.servers.first.map { Choice(hostId: $0.id.uuidString, name: machine.name, selected: machine.isSelected(by: hostFilter)) }
                } : [],
            query: core.queries.terminals,
            items: items,
            offersNew: hosts.offersNewItem(listsTerminals: true) { console.capabilities(for: $0) })
        return BridgeWire.encode(Event(type: "terminalList", body: snapshot))
    }

    /// The Terminals list's `list.*` commands (`"list": "terminals"`).
    func performTerminalListCommand(_ command: String, _ data: Data, _ core: Core) throws -> Data {
        let store = core.terminalList
        switch command {
        case "list.mode":
            let mode = try BridgeWire.decode(ModeArgument.self, from: data).mode
            guard let value = TerminalListPresentationMode(rawValue: mode) else {
                throw BridgeError.badArguments("mode must be byWorkspace or byHost")
            }
            store.select(value)
        case "list.search":
            core.queries.terminals = try BridgeWire.decode(SearchArgument.self, from: data).query
        case "list.toggleSection":
            guard core.queries.terminals.trimmingCharacters(in: .whitespaces).isEmpty else { break }
            let arguments = try BridgeWire.decode(SectionArgument.self, from: data)
            let hostID = try record(arguments.hostId, core).id
            if let workspaceID = arguments.workspaceId {
                store.toggleCollapsed(TerminalWorkspaceGroup.ID(hostID: hostID, workspaceID: workspaceID))
            } else {
                let machine = HostMachine.grouped(core.hostStore.hosts.filter(\.serverKind.isConfirmed)).first { $0.contains(hostID) }
                store.toggleCollapsed(machine?.servers.map(\.id) ?? [hostID])
            }
        default:
            throw BridgeError.unknownCommand(command)
        }
        return done()
    }

    // MARK: Wire types

    private struct ModeArgument: Decodable { let mode: String }
    private struct SearchArgument: Decodable { let query: String }
    private struct SectionArgument: Decodable {
        let hostId: String
        let workspaceId: String?
    }

    private struct Mode: Encodable {
        let mode: String
        let title: String
    }

    private struct Choice: Encodable {
        let hostId: String
        let name: String
        let selected: Bool
    }

    private struct TerminalListSnapshot: Encodable {
        let mode: String
        let modes: [Mode]
        let isFiltered: Bool
        let hosts: [Choice]
        let query: String
        let items: [TerminalListItem]
        let offersNew: Bool
    }
}

/// A row of the Terminals list: a By Host section's `host` header, or a
/// `workspace` with its header and card.
struct TerminalListItem: Encodable {
    struct Row: Encodable {
        let paneId: String
        let title: String
        let subtitle: String
        let command: String?
        /// Copy Pane ID's ID, where the Host offers it.
        let copyPaneId: String?
        /// The shell screen offers Close Terminal.
        let closes: Bool
        /// The row's context menu (TerminalListView's `terminalRow`): its
        /// section title, the folder New Terminal Here starts in and Copy
        /// Path copies (where a Terminal can start there), Rename Tab's
        /// starting name, and the list's close with its confirmation, whose
        /// reach (workspace, tab or pane) names it.
        let menuTitle: String
        var cwd: String?
        var newHere: Bool?
        var renameTab: BridgeAgentMenu.Rename?
        var close: Close?

        struct Close: Encodable {
            let title: String
            let question: String
            let message: String
        }

        @MainActor
        init(_ terminal: ConsoleTerminal, showsTab: Bool, _ console: ConsoleStore) {
            let capabilities = console.capabilities(for: terminal.hostID)
            let row = TerminalRowPresentation(terminal: terminal, showsWorkspace: false, showsTab: showsTab)
            paneId = terminal.paneID
            title = row.title
            subtitle = row.subtitle
            command = terminal.runningCommand
            copyPaneId = capabilities.copiesPaneID ? capabilities.copyablePaneID(terminal.paneID) : nil
            closes = capabilities.closeTab
            menuTitle = "\(terminal.displayTabTitle) · \(terminal.workspaceLabel ?? String(localized: "Workspace")) · \(terminal.hostName)"
            if capabilities.startsIn(terminal.cwd) {
                cwd = terminal.cwd
                newHere = capabilities.startsTerminals ? true : nil
            }
            if capabilities.renamesExistingTabs { renameTab = BridgeAgentMenu.Rename(value: terminal.tabLabel ?? "") }
            if capabilities.closeTab {
                let scope = Self.closeScope(terminal, console)
                close = Close(title: scope.actionTitle, question: scope.confirmationTitle, message: scope.message(for: terminal))
            }
        }

        /// How far the list's close reaches (TerminalListView's `closeScope`).
        @MainActor
        static func closeScope(_ terminal: ConsoleTerminal, _ console: ConsoleStore) -> TerminalCloseScope {
            if console.closesWorkspaceWithTab(of: terminal) { return .workspace }
            return console.closesTab(of: terminal) ? .tab : .pane
        }
    }

    let kind: String
    let hostId: String
    var hostIds: [String]?
    var workspaceId: String?
    var title: String
    var detail: String?
    var icon: String?
    var tone: String?
    var readiness: String?
    var collapsed: Bool
    var count: String?
    var running: String?
    var nested: Bool?
    var directory: String?
    var newTerminal: Bool?
    var terminals: [Row]?

    @MainActor
    init(workspace: TerminalWorkspaceGroup, showsHost: Bool, nested: Bool, _ console: ConsoleStore) {
        kind = "workspace"
        hostId = workspace.hostID.uuidString
        workspaceId = workspace.workspaceID
        title = workspace.title
        var parts: [String] = []
        if showsHost { parts.append(workspace.hostName) }
        if workspace.isCollapsed { parts.append(String(workspace.terminals.count)) }
        detail = parts.isEmpty ? nil : parts.joined(separator: " · ")
        collapsed = workspace.isCollapsed
        running = workspace.isCollapsed && workspace.runningCount > 0 ? TerminalRunningCount.text(workspace.runningCount) : nil
        self.nested = nested
        directory = workspace.directory
        let capabilities = console.capabilities(for: workspace.hostID)
        newTerminal = capabilities.startsTerminals
        terminals = workspace.terminals.map { Row($0, showsTab: workspace.terminals.count > 1, console) }
    }

    /// A By Host section's header (TerminalListView's Host header).
    init(host group: TerminalHostGroup) {
        kind = "host"
        hostId = group.hostID.uuidString
        hostIds = group.hostIDs.map(\.uuidString)
        title = group.hostName
        icon = group.icon.rawValue
        tone = group.readiness.tone.wire
        readiness = group.readiness.tone == .connected ? nil : group.readiness.text
        collapsed = group.isCollapsed || group.opensConnectionDetail
        count = group.isCollapsed ? TerminalCount.text(group.terminalCount) : nil
        running = group.isCollapsed && group.runningCount > 0 ? TerminalRunningCount.text(group.runningCount) : nil
    }
}
