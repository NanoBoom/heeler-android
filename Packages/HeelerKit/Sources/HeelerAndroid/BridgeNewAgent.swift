import Foundation
import HeelerCore
import HeelerDomain

/// New Agent (BRIDGE.md, `newAgent`): iOS's StartAgentView form over the
/// same `StartAgentStore`, built as StartAgentView builds it, and started
/// through its `submit`. One form at a time.
extension HeelerBridge {
    func performNewAgentCommand(_ command: String, _ data: Data, _ core: Core) async throws -> Data {
        let console = core.console
        switch command {
        case "newAgent.open":
            let arguments = try BridgeWire.decode(Open.self, from: data)
            var origin: StartAgentStore.LaunchOrigin?
            if let hostId = arguments.besideHostId, let paneId = arguments.besidePaneId {
                origin = StartAgentStore.LaunchOrigin(beside: try consoleAgent(.init(hostId: hostId, paneId: paneId), core), in: console)
            }
            let hosts = HeelerBridge.supportedHosts(core.hostStore.hosts)
                .newAgentDestinations { console.capabilities(for: $0) }
            let store = Self.startAgentStore(hosts: hosts, console: console, origin: origin)
            if let hostId = arguments.hostId, origin == nil {
                let host = try record(hostId, core)
                guard Self.isSupportedHost(host) else {
                    throw BridgeError(code: "refused", message: Self.unsupportedHostMessage)
                }
                let id = host.id
                if let choice = store.hostChoices.first(where: { $0.servers.contains { $0.id == id } }) {
                    store.selectHost(choice.id)
                }
            }
            openNewAgent(store, console)
            return done()
        case "newAgent.close":
            closeNewAgent()
            return done()
        default:
            break
        }
        guard let store = newAgentSlot.value else { throw BridgeError(code: "refused", message: "no New Agent form is open") }
        switch command {
        case "newAgent.set":
            let fields = try BridgeWire.decode(Fields.self, from: data)
            if let hostId = fields.host {
                let id = try record(hostId, core).id
                guard let choice = store.hostChoices.first(where: { $0.servers.contains { $0.id == id } }) else {
                    throw BridgeError.notFound("host \(hostId) among New Agent's Hosts")
                }
                store.selectHost(choice.id)
            }
            if let hostId = fields.server { store.selectedHostID = try record(hostId, core).id }
            if let id = fields.workspaceId { store.selectExistingWorkspace(id) }
            if fields.newWorkspace == true { store.selectNewWorkspace() }
            if let directory = fields.directory {
                store.newWorkspaceDirectory = directory
                store.selectNewWorkspace()
            }
            if let label = fields.workspaceLabel { store.newWorkspaceLabel = label }
            if let kind = fields.kind {
                guard let value = store.availableAgentKinds.first(where: { $0.rawValue == kind }) else {
                    throw BridgeError.badArguments("\(kind) is not among the Host's Agents")
                }
                store.selectedAgent = .kind(value)
            }
            if let name = fields.name { store.name = name }
            if let tab = fields.tabLabel { store.tabLabel = tab }
            if let prompt = fields.prompt { store.prompt = prompt }
            if let arguments = fields.arguments { store.arguments = arguments }
            if let worktree = fields.worktree { store.startsInNewWorktree = worktree }
            if let branch = fields.branch { store.worktreeBranch = branch }
            if let base = fields.base { store.worktreeBase = base }
            return done()
        case "newAgent.detect":
            await store.detectAgentsAgain()
            return done()
        case "newAgent.start":
            guard store.canSubmit else { throw BridgeError(code: "refused", message: "the form is not complete") }
            await store.submit()
            switch store.state {
            case .started(let id):
                closeNewAgent()
                return BridgeWire.encode(Started(hostId: id.hostID.uuidString, paneId: id.paneID))
            case .startedAsTerminal:
                closeNewAgent()
                return BridgeWire.encode(Started(hostId: nil, paneId: nil))
            case .failed(let message):
                throw BridgeError(code: "failed", message: message)
            case .editing, .starting:
                throw BridgeError(code: "failed", message: "the start did not finish")
            }
        default:
            throw BridgeError.unknownCommand(command)
        }
    }

    /// StartAgentView's store, over the Console's own launch paths.
    private static func startAgentStore(
        hosts: [Host], console: ConsoleStore, origin: StartAgentStore.LaunchOrigin?
    ) -> StartAgentStore {
        StartAgentStore(
            hosts: hosts,
            workspaces: { console.workspaces(for: $0) },
            existingAgentNames: { console.takenAgentNames(on: $0) },
            discoverAgentKinds: { try await console.availableAgentKinds(on: $0) },
            discoverTemplates: { try await console.availableTemplates(on: $0) },
            knownAgents: { console.detectedAgents(on: $0) },
            startTemplate: { try await console.startTemplate($0, on: $1) },
            remoteHome: { try await console.remoteHomeDirectory(on: $0) },
            start: { params, destination, hostID in
                switch destination {
                case .existingWorkspace:
                    try await console.startAgent(params, on: hostID)
                case .newWorktree(let worktree):
                    try await console.startAgentInNewWorktree(params, worktree: worktree, on: hostID)
                case .newWorkspace(let workspace):
                    try await console.startAgentInNewWorkspace(params, workspace: workspace, on: hostID)
                }
            },
            awaitAgentVisible: { await console.waitForAgent($0) },
            isAgentListed: { id in console.agents.contains { $0.id == id } },
            programExit: { console.programExit(of: $0) },
            origin: origin,
            offersDesktopAppNames: { console.capabilities(for: $0).namesNewWorkspaces },
            offersConnectedWorktrees: { console.capabilities(for: $0).createsWorktrees },
            capabilities: { console.capabilities(for: $0) },
            serverAvailability: { console.launchAvailability(of: $0) },
            redialServer: { await console.redialForLaunch($0) },
            presets: { console.launchPresets.presets },
            accountVariable: { hostID, kind in try await console.accountVariable(for: kind, on: hostID) },
            stagePrompt: { try await console.stagePrompt($0, on: $1) })
    }

    /// Shows `store` and asks the chosen Host what it can start, again
    /// whenever another Host is chosen, as the sheet's tasks do.
    private func openNewAgent(_ store: StartAgentStore, _ console: ConsoleStore) {
        closeNewAgent()
        newAgentSlot.value = store
        var discovery: Task<Void, Never>?
        newAgentWatches = [
            watch({ store.discoveryHostID }) { _ in
                discovery?.cancel()
                discovery = Task { await store.discoverAgents() }
            },
            watch({ store.selectedHostID }) { hostID in
                guard let hostID else { return }
                Task { await console.checkNewAgentOffers(on: hostID) }
            },
        ]
    }

    private func closeNewAgent() {
        for watch in newAgentWatches { dropWatch(watch) }
        newAgentWatches = []
        newAgentSlot.value = nil
    }

    func newAgentSnapshot() -> Data {
        guard let store = newAgentSlot.value else {
            return BridgeWire.encode(Event(type: "newAgent", body: NewAgentSnapshot(open: false)))
        }
        var snapshot = NewAgentSnapshot(open: true)
        snapshot.besideOrigin = store.origin.map { $0.cwd }
        snapshot.hosts = store.hostChoices.map { choice in
            Choice(id: choice.servers.first?.id.uuidString ?? "", title: choice.name, detail: nil, selected: choice.id == store.selectedHostConnection)
        }
        if store.offersServerChoice {
            snapshot.servers = store.serversForSelectedHost.map { server in
                Choice(id: server.id.uuidString, title: LaunchHostChoice.serverLabel(for: server), detail: nil, selected: server.id == store.selectedHostID)
            }
        }
        snapshot.notice = store.selectedServerNotice.map { Notice(title: $0.title, message: $0.suggestion ?? $0.detail) }
        let newWorkspace = store.launchTarget == .newWorkspace
        snapshot.workspaces = store.workspaces.map { workspace in
            Choice(id: workspace.id, title: workspace.label, detail: workspace.launchDirectory,
                   selected: !newWorkspace && workspace.id == store.selectedWorkspaceID)
        }
        snapshot.offersNewWorkspace = store.offersNewWorkspace
        snapshot.newWorkspace = newWorkspace
        snapshot.directory = store.newWorkspaceDirectory
        snapshot.offersWorkspaceName = store.offersWorkspaceName && !store.startsInNewWorktree
        snapshot.offersWorktree = store.offersWorktree
        snapshot.worktree = store.startsInNewWorktree
        snapshot.branch = store.worktreeBranch
        snapshot.branchError = store.worktreeBranchErrorMessage
        if let message = store.launchUnavailableMessage {
            snapshot.agents = AgentsState(state: "unavailable", message: message)
        } else {
            switch store.agentDiscoveryState {
            case .idle: snapshot.agents = AgentsState(state: "idle", message: String(localized: "Select a Host to detect installed Agents."))
            case .loading: snapshot.agents = AgentsState(state: "loading", message: String(localized: "Detecting installed Agents…"))
            case .loaded where store.availableAgentKinds.isEmpty:
                snapshot.agents = AgentsState(
                    state: "none", message: String(localized: "Install a supported Agent CLI on this Host, then try again."))
            case .loaded: snapshot.agents = AgentsState(state: "loaded")
            case .failed(let message): snapshot.agents = AgentsState(state: "failed", message: message)
            }
        }
        snapshot.kinds = store.availableAgentKinds.map {
            Choice(id: $0.rawValue, title: $0.displayName, detail: nil, selected: store.selectedAgentKind == $0)
        }
        snapshot.agentsFooter = store.discoversThroughUserShell
            ? String(localized: "Agents your own shell on this Host can run. Launch Presets live in Settings › Agents & Accounts.")
            : String(localized: "Agents installed and launchable from this Host's PATH. Launch Presets live in Settings › Agents & Accounts.")
        snapshot.offersPrompt = store.offersPrompt
        snapshot.promptError = store.promptErrorMessage
        snapshot.defaultName = store.defaultAgentName
        snapshot.nameError = store.nameErrorMessage
        snapshot.offersTabName = store.offersWorkspaceAndTabNames
        snapshot.offersArguments = store.offersArguments
        snapshot.argumentsError = store.argumentErrorMessage
        snapshot.canStart = store.canSubmit
        switch store.state {
        case .editing: snapshot.state = "editing"
        case .starting: snapshot.state = "starting"
        case .failed(let message):
            snapshot.state = "failed"
            snapshot.failure = message
        case .started, .startedAsTerminal: snapshot.state = "started"
        }
        return BridgeWire.encode(Event(type: "newAgent", body: snapshot))
    }

    // MARK: Wire types

    private struct Open: Decodable {
        let hostId: String?
        let besideHostId: String?
        let besidePaneId: String?
    }

    private struct Fields: Decodable {
        let host: String?
        let server: String?
        let workspaceId: String?
        let newWorkspace: Bool?
        let directory: String?
        let workspaceLabel: String?
        let kind: String?
        let name: String?
        let tabLabel: String?
        let prompt: String?
        let arguments: String?
        let worktree: Bool?
        let branch: String?
        let base: String?
    }

    private struct Started: Encodable {
        let hostId: String?
        let paneId: String?
    }

    private struct Choice: Encodable {
        let id: String
        let title: String
        let detail: String?
        let selected: Bool
    }

    private struct Notice: Encodable {
        let title: String
        let message: String?
    }

    private struct AgentsState: Encodable {
        let state: String
        var message: String?
    }

    private struct NewAgentSnapshot: Encodable {
        let open: Bool
        var besideOrigin: String?
        var hosts: [Choice] = []
        var servers: [Choice] = []
        var notice: Notice?
        var workspaces: [Choice] = []
        var offersNewWorkspace = false
        var newWorkspace = false
        var directory = ""
        var offersWorkspaceName = false
        var offersWorktree = false
        var worktree = false
        var branch = ""
        var branchError: String?
        var agents: AgentsState?
        var kinds: [Choice] = []
        var agentsFooter: String?
        var offersPrompt = false
        var promptError: String?
        var defaultName: String?
        var nameError: String?
        var offersTabName = false
        var offersArguments = false
        var argumentsError: String?
        var canStart = false
        var state = "editing"
        var failure: String?
    }
}
