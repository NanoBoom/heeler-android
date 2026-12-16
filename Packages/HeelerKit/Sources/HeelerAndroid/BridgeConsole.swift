import Foundation
import HeelerCore
import HeelerDomain

/// The Console: each Host's agents and plain terminals (BRIDGE.md, `console`),
/// named as the iOS Agents and Terminals tabs name them.
extension HeelerBridge {
    func consoleSnapshot(_ core: Core) -> Data {
        let console = core.console
        let agentsByHost = Dictionary(grouping: console.agents, by: \.hostID)
        let terminalsByHost = Dictionary(grouping: console.terminals.filter { !$0.isAgent }, by: \.hostID)
        let order = Dictionary(console.agents.enumerated().map { ($1.id, $0) }, uniquingKeysWith: { first, _ in first })
        var layouts: [Host.ID: AgentRowLayout] = [:]
        func layout(_ hostID: Host.ID) -> AgentRowLayout {
            if let layout = layouts[hostID] { return layout }
            let layout = console.rowLayout(for: hostID)
            layouts[hostID] = layout
            return layout
        }
        let presentations = Dictionary(
            console.agents.map { ($0.id, AgentCardPresentation(agent: $0, layout: layout($0.hostID), leadsWithMark: true)) },
            uniquingKeysWith: { first, _ in first })
        let qualifiers = AgentTitleQualifier.qualifiers(for: console.agents) { agent in
            let card = presentations[agent.id]
            return .init(title: card?.headline ?? "", namesAgent: card?.cardNamesAgent ?? false)
        }
        let hosts = core.hostStore.hosts.filter { $0.serverKind.isConfirmed }.map { host in
            ConsoleHost(
                hostId: host.id.uuidString,
                latency: HostTelemetryPresentation(
                    status: console.hostStatuses[host.id], latency: console.hostLatencies[host.id])?.title,
                agents: (agentsByHost[host.id] ?? []).map { agent in
                    let presentation = presentations[agent.id]
                        ?? AgentCardPresentation(agent: agent, layout: layout(agent.hostID), leadsWithMark: true)
                    let changes = console.rowChanges.store(for: agent)
                    let totals = BridgeChangesBadge.parts(changes)
                    return ConsoleAgentSnapshot(
                        paneId: agent.agent.paneID, kind: agent.agent.kind, title: agent.agent.title,
                        name: agent.agent.name, status: agent.agent.status.rawValue,
                        workspace: agent.workspaceLabel, workspaceId: agent.agent.workspaceID,
                        tab: agent.tabLabel, cwd: agent.agent.cwd,
                        chat: console.chatProgram(for: agent) != nil,
                        order: order[agent.id] ?? 0,
                        hostName: agent.hostName,
                        card: BridgeAgentCard(
                            presentation: presentation, qualifier: qualifiers[agent.id], hostName: agent.hostName,
                            status: agent.agent.status,
                            changes: totals),
                        detailTitle: AgentTerminalDisplayTitle.title(for: agent),
                        folder: agent.agent.cwd.isEmpty ? nil : RemoteHostPath.lastComponent(of: agent.agent.cwd),
                        mark: BridgeAgentMark(kind: agent.agent.kind),
                        git: BridgeGitItem(changes),
                        changes: totals,
                        menu: BridgeAgentMenu(agent, console))
                },
                terminals: (terminalsByHost[host.id] ?? []).map { terminal in
                    ConsoleTerminalSnapshot(
                        paneId: terminal.paneID, title: terminal.displayTitle,
                        workspace: terminal.workspaceLabel, workspaceId: terminal.workspaceID,
                        tab: terminal.tabLabel, cwd: terminal.cwd,
                        command: terminal.foregroundCommand ?? terminal.runningCommand)
                })
        }
        let workspaces = TerminalListPresentationStore(defaults: .standard)
            .projection(hosts: core.hostStore.hosts, console: console)
            .workspaces()
            .map { group in
                TerminalWorkspaceSnapshot(
                    hostId: group.hostID.uuidString, workspaceId: group.workspaceID, title: group.title,
                    hostName: group.hostName,
                    terminals: group.terminals.map { terminal in
                        let row = TerminalRowPresentation(
                            terminal: terminal, showsWorkspace: false, showsTab: group.terminals.count > 1)
                        return TerminalRowSnapshot(
                            paneId: terminal.paneID, title: row.title, subtitle: row.subtitle,
                            command: terminal.runningCommand)
                    })
            }
        let switcher = BridgeSwitcherChip.chips(console.agents, hostFilter: core.agentList.hostFilter, pins: console.pins, layout: layout)
        return BridgeWire.encode(Event(
            type: "console", body: ConsoleSnapshot(hosts: hosts, terminalWorkspaces: workspaces, switcher: switcher)))
    }

    private struct ConsoleSnapshot: Encodable {
        let hosts: [ConsoleHost]
        let terminalWorkspaces: [TerminalWorkspaceSnapshot]
        let switcher: [BridgeSwitcherChip]
    }

    private struct ConsoleHost: Encodable {
        let hostId: String
        /// The status line's latency, as "6 ms": the Host is connected and measured.
        let latency: String?
        let agents: [ConsoleAgentSnapshot]
        let terminals: [ConsoleTerminalSnapshot]
    }

    private struct ConsoleAgentSnapshot: Encodable {
        let paneId: String
        let kind: String
        let title: String
        let name: String?
        let status: String
        let workspace: String?
        let workspaceId: String
        let tab: String?
        let cwd: String
        let chat: Bool
        let order: Int
        let hostName: String
        let card: BridgeAgentCard
        let detailTitle: String
        let folder: String?
        let mark: BridgeAgentMark
        let git: BridgeGitItem?
        let changes: [BridgeChangesBadge.Part]?
        let menu: BridgeAgentMenu
    }

    private struct ConsoleTerminalSnapshot: Encodable {
        let paneId: String
        let title: String
        let workspace: String?
        let workspaceId: String
        let tab: String?
        let cwd: String
        let command: String?
    }

    private struct TerminalWorkspaceSnapshot: Encodable {
        let hostId: String
        let workspaceId: String
        let title: String
        let hostName: String
        let terminals: [TerminalRowSnapshot]
    }

    private struct TerminalRowSnapshot: Encodable {
        let paneId: String
        let title: String
        let subtitle: String
        let command: String?
    }
}
