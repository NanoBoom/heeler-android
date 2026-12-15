import Foundation
import HeelerCore
import HeelerDomain

/// The Console: each Host's agents and plain terminals (BRIDGE.md, `console`).
extension HeelerBridge {
    func consoleSnapshot(_ core: Core) -> Data {
        let console = core.console
        let agentsByHost = Dictionary(grouping: console.agents, by: \.hostID)
        let terminalsByHost = Dictionary(grouping: console.terminals.filter { !$0.isAgent }, by: \.hostID)
        let hosts = core.hostStore.hosts.filter { $0.serverKind.isConfirmed }.map { host in
            ConsoleHost(
                hostId: host.id.uuidString,
                agents: (agentsByHost[host.id] ?? []).map { agent in
                    ConsoleAgentSnapshot(
                        paneId: agent.agent.paneID, kind: agent.agent.kind, title: agent.agent.title,
                        name: agent.agent.name, status: agent.agent.status.rawValue,
                        workspace: agent.workspaceLabel, workspaceId: agent.agent.workspaceID,
                        tab: agent.tabLabel, cwd: agent.agent.cwd,
                        chat: console.chatProgram(for: agent) != nil)
                },
                terminals: (terminalsByHost[host.id] ?? []).map { terminal in
                    ConsoleTerminalSnapshot(
                        paneId: terminal.paneID, title: terminal.displayTitle,
                        workspace: terminal.workspaceLabel, workspaceId: terminal.workspaceID,
                        tab: terminal.tabLabel, cwd: terminal.cwd,
                        command: terminal.foregroundCommand ?? terminal.runningCommand)
                })
        }
        return BridgeWire.encode(Event(type: "console", body: ConsoleSnapshot(hosts: hosts)))
    }

    private struct ConsoleSnapshot: Encodable {
        let hosts: [ConsoleHost]
    }

    private struct ConsoleHost: Encodable {
        let hostId: String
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
}
