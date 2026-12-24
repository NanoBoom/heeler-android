import Foundation
import HeelerCore
import HeelerDomain

/// New Terminal (BRIDGE.md, `newTerminal`): iOS's NewTerminalView form over
/// the same `NewTerminalStore`, built as NewTerminalView builds it. One form
/// at a time.
extension HeelerBridge {
    func performNewTerminalCommand(_ command: String, _ data: Data, _ core: Core) async throws -> Data {
        let console = core.console
        switch command {
        case "newTerminal.open":
            let arguments = try BridgeWire.decode(Open.self, from: data)
            let initialHostID: Host.ID? = try arguments.hostId.map {
                let host = try record($0, core)
                guard Self.isSupportedHost(host) else {
                    throw BridgeError(code: "refused", message: Self.unsupportedHostMessage)
                }
                return host.id
            }
            let hosts = HeelerBridge.supportedHosts(core.hostStore.hosts)
                .offeringNewItem(listsTerminals: true) { console.capabilities(for: $0) }
            let store = NewTerminalStore(
                hosts: hosts,
                initialHostID: initialHostID,
                initialWorkspaceID: arguments.workspaceId,
                workspaces: { console.workspaces(for: $0) },
                directory: { hostID, workspaceID in
                    TerminalListProjection(hosts: hosts, console: console)
                        .workspaces(filteredHostIDs: [hostID])
                        .first { $0.workspaceID == workspaceID }?
                        .directory
                },
                remoteHome: { try await console.remoteHomeDirectory(on: $0) },
                create: { destination, hostID in
                    switch destination {
                    case .existing(let request):
                        try await console.createShellTerminal(request, on: hostID)
                    case .newWorkspace(let workspace, let tabLabel):
                        try await console.createShellWorkspace(workspace, tabLabel: tabLabel, on: hostID)
                    }
                },
                awaitTerminal: { await console.waitForTerminal($0, on: $1) },
                offersTabNames: { console.capabilities(for: $0).tabNames },
                offersDesktopAppNames: { console.capabilities(for: $0).namesNewWorkspaces })
            newTerminalSlot.value = store
            return done()
        case "newTerminal.close":
            newTerminalSlot.value = nil
            return done()
        default:
            break
        }
        guard let store = newTerminalSlot.value else { throw BridgeError(code: "refused", message: "no New Terminal form is open") }
        switch command {
        case "newTerminal.set":
            let fields = try BridgeWire.decode(Fields.self, from: data)
            if let hostId = fields.host {
                let id = try record(hostId, core).id
                guard let choice = store.hostChoices.first(where: { $0.servers.contains { $0.id == id } }) else {
                    throw BridgeError.notFound("host \(hostId) among New Terminal's Hosts")
                }
                store.selectHost(choice.id)
            }
            if let hostId = fields.server { store.selectedHostID = try record(hostId, core).id }
            if let id = fields.workspaceId { store.selectExistingWorkspace(id) }
            if fields.newWorkspace == true { store.selectNewWorkspace() }
            if let directory = fields.directory { store.selectDirectory(directory) }
            if let label = fields.workspaceLabel { store.newWorkspaceLabel = label }
            if let tab = fields.tabLabel { store.tabLabel = tab }
            return done()
        case "newTerminal.create":
            guard store.canSubmit else { throw BridgeError(code: "refused", message: "the form is not complete") }
            await store.submit()
            switch store.state {
            case .created(let id):
                newTerminalSlot.value = nil
                return BridgeWire.encode(Created(hostId: id.hostID.uuidString, paneId: id.paneID))
            case .failed(let message):
                throw BridgeError(code: "failed", message: message)
            case .editing, .creating:
                throw BridgeError(code: "failed", message: "the terminal was not created")
            }
        default:
            throw BridgeError.unknownCommand(command)
        }
    }

    func newTerminalSnapshot() -> Data {
        guard let store = newTerminalSlot.value else {
            return BridgeWire.encode(Event(type: "newTerminal", body: Snapshot(open: false)))
        }
        var snapshot = Snapshot(open: true)
        snapshot.hosts = store.hostChoices.map { choice in
            Choice(id: choice.servers.first?.id.uuidString ?? "", title: choice.name, detail: nil, selected: choice.id == store.selectedHostConnection)
        }
        if store.offersServerChoice {
            snapshot.servers = store.serversForSelectedHost.map { server in
                Choice(id: server.id.uuidString, title: LaunchHostChoice.serverLabel(for: server), detail: nil, selected: server.id == store.selectedHostID)
            }
        }
        let newWorkspace = store.target == .newWorkspace
        snapshot.workspaces = store.workspaces.map { workspace in
            Choice(id: workspace.id, title: workspace.label, detail: workspace.launchDirectory,
                   selected: !newWorkspace && workspace.id == store.selectedWorkspaceID)
        }
        snapshot.newWorkspace = newWorkspace
        snapshot.directory = store.newWorkspaceDirectory
        snapshot.offersWorkspaceName = store.offersWorkspaceName
        snapshot.offersTabName = store.offersWorkspaceAndTabNames
        snapshot.canCreate = store.canSubmit
        switch store.state {
        case .editing: snapshot.state = "editing"
        case .creating: snapshot.state = "creating"
        case .created: snapshot.state = "created"
        case .failed(let message):
            snapshot.state = "failed"
            snapshot.failure = message
        }
        return BridgeWire.encode(Event(type: "newTerminal", body: snapshot))
    }

    // MARK: Wire types

    private struct Open: Decodable {
        let hostId: String?
        let workspaceId: String?
    }

    private struct Fields: Decodable {
        let host: String?
        let server: String?
        let workspaceId: String?
        let newWorkspace: Bool?
        let directory: String?
        let workspaceLabel: String?
        let tabLabel: String?
    }

    private struct Created: Encodable {
        let hostId: String
        let paneId: String
    }

    private struct Choice: Encodable {
        let id: String
        let title: String
        let detail: String?
        let selected: Bool
    }

    private struct Snapshot: Encodable {
        let open: Bool
        var hosts: [Choice] = []
        var servers: [Choice] = []
        var workspaces: [Choice] = []
        var newWorkspace = false
        var directory = ""
        var offersWorkspaceName = false
        var offersTabName = false
        var canCreate = false
        var state = "editing"
        var failure: String?
    }
}
