import Foundation
import Observation
import HeelerCore
import HeelerChatCore
import HeelerTransport
import HeelerDomain

/// One Server's page as iOS's `HostOnboardingView` keeps it: the record it
/// opened on, its checks, and what follows them.
@MainActor
@Observable
final class BridgeServerPage {
    let hostID: Host.ID
    /// A new store for a record changed underneath, as the iOS page adopts it.
    var store: HostOnboardingStore
    var isOpen = true
    /// Why the last session choice could not be saved.
    var sessionSelectionError: String?
    /// A connected tmux Server's Claude Code hooks, made as the section shows.
    var hooks: ClaudeCodeHooksFlow?
    /// A passing check not yet acted on: it may dial the Console once
    /// (`HostOnboardingConsoleRecovery`).
    var isConsoleRecoveryArmed = false

    init(hostID: Host.ID, store: HostOnboardingStore) {
        self.hostID = hostID
        self.store = store
    }
}

/// The Server page (BRIDGE.md, "Server page"): iOS's `HostOnboardingView`
/// section by section, in its words, with the checks and actions it runs.
extension HeelerBridge {
    func performServerPageCommand(_ command: String, _ data: Data, _ core: Core) async throws -> Data {
        if command == "server.open" {
            let host = try record(try BridgeWire.decode(PageReference.self, from: data).hostId, core)
            guard host.serverKind.isConfirmed else {
                throw BridgeError(code: "refused", message: "no Server is on this record")
            }
            serverPage?.store.cancelChecks()
            let page = BridgeServerPage(hostID: host.id, store: onboardingStore(for: host, core))
            serverPage = page
            Task { await page.store.runChecks() }
            return done()
        }
        guard let page = serverPage, page.isOpen else {
            throw BridgeError(code: "refused", message: "no Server page is open")
        }
        let store = page.store
        switch command {
        case "server.close":
            page.isOpen = false
            store.cancelChecks()
        case "server.runChecks":
            await store.runChecks()
        case "server.cancelChecks":
            store.cancelChecks()
        case "server.trust":
            guard store.pendingFingerprint != nil else {
                throw BridgeError(code: "refused", message: "no host key is waiting for an answer")
            }
            store.confirmFingerprint(trusted: try BridgeWire.decode(TrustAnswer.self, from: data).accept)
        case "server.trustNewKey":
            guard store.pendingHostKeyReplacement != nil else {
                throw BridgeError(code: "refused", message: "the Host presented no new key")
            }
            let siblings = core.hostStore.machine(containing: store.host.id)?.members.map(\.id).filter { $0 != store.host.id } ?? []
            await store.trustPresentedHostKey(sharedWith: siblings)
        case "server.start":
            if store.coreStartOffer == .start {
                store.requestCoreStart()
                await store.confirmCoreStart()
            } else if store.tmuxStartOffer == .start {
                store.requestTmuxStart()
                await store.confirmTmuxStart()
            } else {
                throw BridgeError(code: "refused", message: "nothing to start")
            }
        case "server.selectSession":
            let name = try BridgeWire.decode(SessionName.self, from: data).name
            guard let session = store.availableSessions.first(where: { $0.name == name }) else {
                throw BridgeError.notFound("session \(name)")
            }
            do {
                try store.selectSession(session, in: core.hostStore)
            } catch {
                page.sessionSelectionError = String(localized: "The selected session could not be saved.")
            }
        case "server.pluginAction":
            guard let action = store.pluginPresentation.notice?.action else {
                throw BridgeError(code: "refused", message: "the plugin needs nothing Heeler can do")
            }
            await store.runPluginAction(action)
        case "server.dismissAlert":
            page.sessionSelectionError = nil
        case "server.hooks.load":
            await page.hooks?.load()
        case "server.hooks.review", "server.hooks.accept", "server.hooks.dismiss":
            let arguments = try BridgeWire.decode(HooksRoot.self, from: data)
            guard let hooks = page.hooks, let root = hooks.roots.first(where: { $0.id == arguments.root }) else {
                throw BridgeError.notFound("Claude Code root \(arguments.root)")
            }
            switch command {
            case "server.hooks.review": await hooks.review(root, adding: arguments.adding ?? true)
            case "server.hooks.accept": await hooks.accept(root)
            default: await hooks.dismiss(root)
            }
        default:
            throw BridgeError.unknownCommand(command)
        }
        return done()
    }

    /// The store iOS's page makes for `host` (`HostOnboardingView.makeStore`).
    private func onboardingStore(for host: Host, _ core: Core) -> HostOnboardingStore {
        let dependencies = hostOnboardingDependencies(core)
        return HostOnboardingStore(
            host: host,
            connector: dependencies.connector,
            knownHosts: dependencies.knownHosts,
            credentials: dependencies.credentials,
            hostHelperDidChange: dependencies.hostHelperDidChange,
            harnessEdits: dependencies.harnessEdits,
            noteTmuxPaths: dependencies.noteTmuxPaths,
            notePlugin: dependencies.notePlugin,
            noteRexSocket: dependencies.noteRexSocket,
            borrowHostHelperConnection: dependencies.borrowHostHelperConnection)
    }

    /// What the iOS page does as things change under it: it adopts its
    /// record once edited, dials the Console again after checks that pass,
    /// checks again when the Console reads the server stopped or back, reads
    /// Usage, and loads Claude Code hooks once a tmux Server connects.
    func observeServerPage(_ core: Core) {
        let hostStore = core.hostStore, console = core.console
        watch({ [weak self] in self?.serverPage.flatMap { page in hostStore.hosts.first { $0.id == page.hostID } } }) {
            [weak self] updated in
            guard let self, let page = serverPage, page.isOpen, let updated, updated != page.store.host else { return }
            page.store.cancelChecks()
            page.store = onboardingStore(for: updated, core)
            page.sessionSelectionError = nil
            page.isConsoleRecoveryArmed = false
            Task { await page.store.runChecks() }
        }
        watch({ [weak self] in self?.openServerPage?.store.report }) { [weak self] report in
            guard let self, let page = openServerPage else { return }
            page.isConsoleRecoveryArmed = report == .allPassed
            let action = HostOnboardingCoreFollow.action(
                afterTmuxChecks: report == .allPassed, isWaitingForServer: page.store.isWaitingForTmuxServer,
                serverKind: page.store.host.serverKind, status: console.hostStatuses[page.hostID])
            if action == .wakeConsole { redial(page, core) }
        }
        watch({ [weak self] () -> HostOnboardingConsoleRecovery.Input? in
            guard let self, let page = openServerPage else { return nil }
            return .init(
                isArmed: page.isConsoleRecoveryArmed, status: console.hostStatuses[page.hostID],
                isManualReconnectInFlight: manualReconnectInFlight(page))
        }) { [weak self] input in
            guard let self, let input, let page = openServerPage else { return }
            switch HostOnboardingConsoleRecovery.action(for: input) {
            case .wait: break
            case .disarm: page.isConsoleRecoveryArmed = false
            case .retry:
                page.isConsoleRecoveryArmed = false
                redial(page, core)
            }
        }
        watch({ [weak self] in self?.openServerPage?.store.coreStart }) { [weak self] coreStart in
            guard let self, let page = openServerPage, let coreStart else { return }
            let action = HostOnboardingCoreFollow.action(
                afterCoreStart: coreStart, reportPassed: page.store.report == .allPassed,
                status: console.hostStatuses[page.hostID])
            if action == .wakeConsole { redial(page, core) }
        }
        watch({ [weak self] () -> HostOnboardingCoreFollow.Reading? in
            guard let page = self?.openServerPage else { return nil }
            return HostOnboardingCoreFollow.reading(console.hostStatuses[page.hostID])
        }) { [weak self] reading in
            guard let page = self?.openServerPage, let reading else { return }
            let store = page.store
            let action = HostOnboardingCoreFollow.action(
                afterConsoleReads: reading, serverKind: store.host.serverKind, phase: store.phase,
                coreStart: store.tmuxStart == .running ? .running : store.coreStart,
                reportPassed: store.report == .allPassed,
                offersStart: store.coreStartOffer != nil || store.isWaitingForTmuxServer)
            if action == .runChecks { Task { await store.runChecks() } }
        }
        watch({ [weak self] () -> AgentUsageStore.RefreshKey? in
            guard let page = self?.openServerPage, page.store.host.serverKind.hasHostIntegrations else { return nil }
            return console.agentUsageStore(for: page.hostID).refreshKey
        }) { [weak self] key in
            guard key != nil, let page = self?.openServerPage else { return }
            let usage = console.agentUsageStore(for: page.hostID)
            Task { await usage.refresh(userInitiated: true) }
        }
        watch({ [weak self] () -> Bool in
            guard let page = self?.openServerPage else { return false }
            return page.store.host.serverKind == .tmux && console.hostStatuses[page.hostID] == .connected
        }) { [weak self] shows in
            guard let page = self?.openServerPage else { return }
            guard shows else {
                page.hooks = nil
                return
            }
            guard page.hooks == nil else { return }
            let hooks = console.claudeCodeHooksFlow(on: page.hostID)
            page.hooks = hooks
            Task { await hooks.loadIfNeeded() }
        }
    }

    private var openServerPage: BridgeServerPage? {
        serverPage.flatMap { $0.isOpen ? $0 : nil }
    }

    private func manualReconnectInFlight(_ page: BridgeServerPage) -> Bool {
        hostDetail?.manualReconnects.contains(page.hostID) == true
    }

    /// Dials the Server again, unless a Reconnect press is being served.
    private func redial(_ page: BridgeServerPage, _ core: Core) {
        guard !manualReconnectInFlight(page) else { return }
        Task { await core.console.retryHost(page.hostID) }
    }

    // MARK: Snapshot

    func serverPageSnapshot(_ core: Core) -> Data {
        guard let page = openServerPage else {
            return BridgeWire.encode(Event(type: "serverPage", body: ServerPageSnapshot()))
        }
        var snapshot = ServerPageSnapshot(hostId: page.hostID.uuidString)
        if core.hostStore.hosts.contains(where: { $0.id == page.hostID }) {
            snapshot.page = self.page(page, core)
        }
        snapshot.trust = page.store.pendingFingerprint.map(BridgeTrustPrompt.init)
        snapshot.alert = page.sessionSelectionError.map {
            .init(title: String(localized: "Could Not Select Session"), message: $0, button: String(localized: "OK"))
        }
        return BridgeWire.encode(Event(type: "serverPage", body: snapshot))
    }

    private func page(_ page: BridgeServerPage, _ core: Core) -> ServerPageSnapshot.Page {
        let store = page.store, console = core.console, host = store.host
        let status = console.hostStatuses[host.id]
        var syncIssue: String?
        if case .connected = status { syncIssue = console.hostSyncErrors[host.id] }
        return ServerPageSnapshot.Page(
            title: host.serverKey?.label ?? host.displayName,
            syncIssue: syncIssue,
            keyReplacement: store.pendingHostKeyReplacement.map(BridgeKeyReplacement.init),
            integration: integration(store),
            preflight: preflight(store),
            rex: host.serverKind == .rex ? rex(host, console) : nil,
            start: start(store),
            environment: console.hostCoreEnvironmentNotices[host.id].map { notice in
                .init(
                    header: host.serverKind == .tmux
                        ? String(localized: "Tmux Environment") : String(localized: "Core Environment"),
                    rows: notice.variables.map { .init(name: $0.name, breaks: $0.breaks) },
                    footer: HerdrCoreEnvironmentNotice.fix(for: host.serverKind))
            },
            hooks: page.hooks.map(Self.hooks),
            usage: host.serverKind.hasHostIntegrations
                ? serverUsage(host.id, name: host.displayName, store: console.agentUsageStore(for: host.id)) : nil,
            sessions: sessions(store, core),
            signIn: store.overlayLoginURL.map { url in
                .init(
                    title: String(localized: "Open Sign-In Link"), url: url.absoluteString,
                    footer: String(localized: "Sign in to the overlay network in the browser, then run the checks again."))
            })
    }

    /// What Heeler installed for the Server and where a paired herdr lives;
    /// the Host Helper row itself comes with the `hostHelper` snapshot.
    private func integration(_ store: HostOnboardingStore) -> ServerPageSnapshot.Integration? {
        let host = store.host
        let showsPlugin = host.serverKind == .herdrTUI
        guard showsPlugin || store.hostHelper != nil || host.herdrEndpoint != nil else { return nil }
        let endpoint: [ServerPageSnapshot.Value] = host.herdrEndpoint.map { endpoint in
            [
                .init(title: String(localized: "Herdr Socket"), value: endpoint.socketPath),
                .init(title: String(localized: "Herdr Launcher"), value: endpoint.executablePath),
            ]
        } ?? []
        return .init(rows: endpoint, plugin: showsPlugin ? plugin(store) : nil, hostHelper: store.hostHelper != nil)
    }

    private func plugin(_ store: HostOnboardingStore) -> ServerPageSnapshot.Plugin {
        let presentation = store.pluginPresentation
        let title = String(localized: "Heeler Plugin")
        guard let notice = presentation.notice else {
            return .init(title: title, value: presentation.value, mark: nil, notice: nil)
        }
        let running = store.pluginAction == .running
        let mark =
            if running { "progress" }
            else if HeelerPluginPresentation.unattendedUpdate(for: store.pluginStatus, on: store.host) != nil { "update" }
            else { notice.tone == .warning ? "warning" : "info" }
        var failure: ServerPageSnapshot.Failure?
        if case .failed(let failed) = store.pluginAction { failure = .init(message: failed.message, detail: failed.detail) }
        return .init(
            title: title, value: presentation.value, mark: mark,
            notice: .init(
                title: title, done: String(localized: "Done"), message: notice.message,
                tone: notice.tone == .warning ? "warning" : "info", commands: notice.commands, notes: notice.notes,
                action: notice.action.map { action in
                    .init(
                        title: action.title,
                        icon: action.steps.contains(.install) ? "install"
                            : action.steps.allSatisfy({ if case .enable = $0 { true } else { false } }) ? "enable" : "remove",
                        running: running, runningTitle: String(localized: "Running on Host…"), failure: failure)
                },
                runChecks: notice.commands.isEmpty
                    ? nil
                    : .init(
                        title: String(localized: "Run Checks Again"),
                        footer: String(localized: "After running the commands on the Host."), enabled: !running)))
    }

    /// The checklist, with Run Checks Again or Cancel Checks in its header
    /// and the version the Server reported under it. Android has no SSH
    /// certificate profiles, so no certificate row.
    private func preflight(_ store: HostOnboardingStore) -> ServerPageSnapshot.Preflight {
        let host = store.host
        let running = store.phase == .running
        let action: ServerPageSnapshot.Preflight.Action =
            running
            ? .init(title: String(localized: "Cancel Checks"), cancels: true, enabled: true)
            : .init(
                title: String(localized: "Run Checks Again"), cancels: false,
                enabled: store.pluginAction != .running && store.coreStart != .running && store.tmuxStart != .running)
        let footer: String? =
            if let info = store.serverInfo, host.serverKind == .herdrTUI {
                info.exceedsGeneratedProtocol
                    ? String(localized: "Herdr \(info.version) · protocol \(info.protocolVersion) — newer than this app was built against, so features added after protocol \(HeelerSSHTransport.generatedProtocolVersion) may be unavailable.")
                    : String(localized: "Herdr \(info.version) · protocol \(info.protocolVersion)")
            } else if store.serverKindSummary != host.serverKind.displayName {
                store.serverKindSummary
            } else {
                nil
            }
        return .init(
            header: String(localized: "Preflight"), running: running, action: action,
            rows: PreflightCheck.cases(for: host.serverKind).map { check in
                let status: PreflightCheckStatus? =
                    store.report?.isCertificateFailure == true ? .blocked : store.report?[check]
                return switch status {
                case .passed: .init(title: check.title(for: host.serverKind), status: "passed", hint: nil)
                case .failed(let hint): .init(title: check.title(for: host.serverKind), status: "failed", hint: hint)
                case .blocked: .init(title: check.title(for: host.serverKind), status: "blocked", hint: nil)
                case nil: .init(title: check.title(for: host.serverKind), status: "pending", hint: nil)
                }
            },
            footer: footer)
    }

    /// `HerdrCoreStartSection`: a core's or tmux's Start, or what to run
    /// instead, and what came of the last Start.
    private func start(_ store: HostOnboardingStore) -> [ServerPageSnapshot.Start] {
        var sections: [ServerPageSnapshot.Start] = []
        let host = store.host
        if store.coreStartOffer != nil || store.coreStart.note != nil {
            let running = store.coreStart == .running
            var section = ServerPageSnapshot.Start(id: "core", note: store.coreStart.note)
            switch store.coreStartOffer {
            case .start:
                section.button = .init(
                    title: running ? String(localized: "Starting Herdr Core…") : String(localized: "Start Herdr Core"),
                    running: running,
                    confirmation: .init(
                        title: String(localized: "Start Herdr Core?"),
                        message: CoreStartConfirmation(session: HerdrCoreSessionName.normalized(host.sessionName)).message,
                        button: String(localized: "Start"), cancel: String(localized: "Cancel")))
            case .instructions(let command), .windowsInstructions(let command):
                section.explanation = store.coreStartOffer?.explanation
                section.command = command
            case nil:
                break
            }
            sections.append(section)
        }
        if store.tmuxStartOffer != nil || store.tmuxStart.note != nil {
            let running = store.tmuxStart == .running
            var section = ServerPageSnapshot.Start(id: "tmux", note: store.tmuxStart.note)
            switch store.tmuxStartOffer {
            case .start:
                section.button = .init(
                    title: running ? String(localized: "Starting Tmux…") : String(localized: "Start Tmux"),
                    running: running,
                    confirmation: .init(
                        title: String(localized: "Start Tmux?"),
                        message: TmuxStartConfirmation(socket: host.tmuxSocketName).message,
                        button: String(localized: "Start"), cancel: String(localized: "Cancel")))
            case .instructions(let command):
                section.explanation = store.tmuxStartOffer?.explanation
                section.command = command
            case nil:
                break
            }
            sections.append(section)
        }
        return sections
    }

    /// What a Rex Server offers this device. The banner line points at
    /// notification settings Android does not have, so it is left out.
    private func rex(_ host: Host, _ console: ConsoleStore) -> ServerPageSnapshot.Rex {
        let capabilities = console.capabilities(for: host)
        var rows: [ServerPageSnapshot.Rex.Row] = []
        if let kernel = console.hostCoreKernels[host.id] {
            rows.append(.init(text: String(localized: "Host System"), value: kernel == HerdrCoreLocator.macOSKernel ? "macOS" : kernel))
            if let revision = capabilities.rexAPIRevision {
                rows.append(.init(text: String(localized: "Negotiated API Revision"), value: String(revision)))
            }
            if capabilities.startsAgents {
                rows.append(.init(text: String(localized: "New Agent can use a Workspace, a launch preset or a new Git worktree.")))
            }
            if capabilities.readsProjects {
                rows.append(.init(text: String(localized: "Open Files and Changes from an Agent. Open Skills from its keyboard.")))
            }
            func names(_ programs: [ChatProgram]) -> String? {
                let names = programs.compactMap { SupportedAgentKind(rawValue: $0.rawValue)?.displayName }
                return names.isEmpty ? nil : names.formatted(.list(type: .and))
            }
            if let chat = names(ChatProgram.allCases.filter {
                capabilities.offersChat(for: $0) && !capabilities.readOnlyChatPrograms.contains($0)
            }) {
                rows.append(.init(text: String(localized: "Native Chat"), value: chat))
            }
            if let readOnly = names(ChatProgram.allCases.filter(capabilities.readOnlyChatPrograms.contains)) {
                rows.append(.init(text: String(localized: "Read-Only Chat"), value: readOnly))
            }
            rows.append(.init(
                text: String(localized: "Use the terminal for other programs and unverified prompts. Manage splits and move blocks in Rex on the Host."),
                secondary: true))
        } else {
            rows.append(.init(text: String(localized: "Connect to see the actions and Chat programs available on this Host.")))
        }
        return .init(header: String(localized: "Available on This Rex Server"), rows: rows)
    }

    /// `ClaudeCodeHooksSection`: each configuration root and the change that
    /// adds or removes Heeler's hooks, shown before it is written.
    private static func hooks(_ flow: ClaudeCodeHooksFlow) -> ServerPageSnapshot.Hooks {
        var failure: String?
        if case .failed(let message) = flow.phase { failure = message }
        return .init(
            header: String(localized: "Claude Code Hooks"),
            footer: String(localized: "Claude Code Agents Heeler starts report their status already. Adding the hooks does the same for ones you start yourself."),
            loading: flow.phase == .loading,
            failure: failure, tryAgain: String(localized: "Try Again"),
            roots: flow.phase == .loaded ? flow.roots.map { root in hooksRoot(root, flow) } : [],
            accountsUnreadable: flow.phase == .loaded && flow.accountsUnreadable
                ? String(localized: "Heeler couldn't read this Host's Accounts.") : nil)
    }

    private static func hooksRoot(_ root: ClaudeCodeHooksFlow.Root, _ flow: ClaudeCodeHooksFlow) -> ServerPageSnapshot.Hooks.Root {
        var row = ServerPageSnapshot.Hooks.Root(
            id: root.id, title: root.accountName ?? String(localized: "Default"), path: root.path, state: "busy")
        switch flow.states[root.id] ?? .reading {
        case .reading, .writing:
            break
        case .read(let presence):
            row.state = "read"
            row.status =
                switch presence {
                case .on: String(localized: "On")
                case .partly: String(localized: "Incomplete")
                case .off: String(localized: "Off")
                case nil: String(localized: "Unknown")
                }
            if presence != .on { row.add = String(localized: "Add Hooks") }
            if presence != .off { row.remove = String(localized: "Remove Hooks") }
        case .review(let change, let adding):
            row.state = "review"
            row.change = .init(
                path: change.path,
                lines: change.shownLines.map { line in
                    .init(
                        added: line.kind == .added, text: line.text,
                        noNewline: line.endsWithoutNewline ? String(localized: " (no newline)") : nil)
                })
            if adding, let folder = flow.scriptFolder {
                row.folder = .init(
                    path: folder,
                    files: [ClaudeCodeHooks.scriptName, ClaudeCodeHooks.launchSettingsName].map {
                        (RemoteFilePath.join(folder, $0) as NSString).lastPathComponent
                    })
            }
            row.apply = String(localized: "Apply This Change")
            row.cancel = String(localized: "Cancel")
        case .refused(let message), .failed(let message):
            row.state = "message"
            row.message = message
            row.ok = String(localized: "OK")
        }
        return row
    }

    /// Herdr's sessions on a Herdr TUI Server, the selected one checked.
    private func sessions(_ store: HostOnboardingStore, _ core: Core) -> ServerPageSnapshot.Sessions? {
        guard !store.availableSessions.isEmpty || store.sessionDiscoveryError != nil else { return nil }
        let host = store.host
        let machine = core.hostStore.machine(containing: host.id)
        return .init(
            header: String(localized: "Available Sessions"),
            rows: store.availableSessions.map { session in
                let selected = session.isDefault ? host.sessionName.isEmpty : host.sessionName == session.name
                var moved = host
                moved.sessionName = session.isDefault ? "" : session.name
                let elsewhere = moved.serverKey.map { server in
                    machine?.members.contains { $0.id != host.id && $0.serverKey == server } == true
                } ?? false
                return .init(
                    name: session.name,
                    line: elsewhere ? String(localized: "Already on")
                        : session.isRunning ? String(localized: "Running") : String(localized: "Stopped"),
                    selected: selected,
                    enabled: !(selected || elsewhere || (!session.isDefault && !session.isRunning)))
            },
            error: store.sessionDiscoveryError,
            footer: String(localized: "Stopped named sessions must be started on the Host before selection."))
    }

    // MARK: Wire types

    private struct PageReference: Decodable {
        let hostId: String
    }

    private struct TrustAnswer: Decodable {
        let accept: Bool
    }

    private struct SessionName: Decodable {
        let name: String
    }

    private struct HooksRoot: Decodable {
        let root: String
        let adding: Bool?
    }

    private struct ServerPageSnapshot: Encodable {
        var hostId: String?
        var page: Page?
        var trust: BridgeTrustPrompt?
        var alert: Alert?

        struct Page: Encodable {
            let title: String
            let syncIssue: String?
            let keyReplacement: BridgeKeyReplacement?
            let integration: Integration?
            let preflight: Preflight
            let rex: Rex?
            let start: [Start]
            let environment: Environment?
            let hooks: Hooks?
            let usage: ServerUsage?
            let sessions: Sessions?
            let signIn: SignIn?
        }

        struct Value: Encodable {
            let title: String
            let value: String
        }

        struct Integration: Encodable {
            let rows: [Value]
            let plugin: Plugin?
            /// The Host Helper row shows, from the `hostHelper` snapshot.
            let hostHelper: Bool
        }

        struct Plugin: Encodable {
            let title: String
            let value: String
            /// `progress`, `update`, `warning` or `info`; nil for a row with nothing to do.
            let mark: String?
            let notice: Notice?
        }

        struct Notice: Encodable {
            let title: String
            let done: String
            let message: String
            /// `warning` or `info`.
            let tone: String
            let commands: [String]
            let notes: [String]
            let action: Action?
            let runChecks: RunChecks?

            struct Action: Encodable {
                let title: String
                /// `install`, `enable` or `remove`.
                let icon: String
                let running: Bool
                let runningTitle: String
                let failure: Failure?
            }

            struct RunChecks: Encodable {
                let title: String
                let footer: String
                let enabled: Bool
            }
        }

        struct Failure: Encodable {
            let message: String
            let detail: String?
        }

        struct Preflight: Encodable {
            let header: String
            let running: Bool
            let action: Action
            let rows: [Row]
            let footer: String?

            struct Action: Encodable {
                let title: String
                let cancels: Bool
                let enabled: Bool
            }

            struct Row: Encodable {
                let title: String
                /// `passed`, `failed`, `blocked` or `pending`.
                let status: String
                let hint: String?
            }
        }

        struct Rex: Encodable {
            let header: String
            let rows: [Row]

            /// A value row when `value` is set, else a line of text.
            struct Row: Encodable {
                let text: String
                var value: String? = nil
                var secondary = false
            }
        }

        struct Start: Encodable {
            /// `core` or `tmux`.
            let id: String
            var button: Button? = nil
            var explanation: String? = nil
            var command: String? = nil
            let note: String?

            init(id: String, note: String?) {
                self.id = id
                self.note = note
            }

            struct Button: Encodable {
                let title: String
                let running: Bool
                let confirmation: BridgeConfirmation
            }
        }

        struct Environment: Encodable {
            let header: String
            let rows: [Variable]
            let footer: String

            struct Variable: Encodable {
                let name: String
                let breaks: String
            }
        }

        struct Hooks: Encodable {
            let header: String
            let footer: String
            let loading: Bool
            let failure: String?
            let tryAgain: String
            let roots: [Root]
            let accountsUnreadable: String?

            struct Root: Encodable {
                let id: String
                let title: String
                let path: String
                /// `busy`, `read`, `review` or `message`.
                var state: String
                var status: String? = nil
                var add: String? = nil
                var remove: String? = nil
                var change: Change? = nil
                var folder: Folder? = nil
                var apply: String? = nil
                var cancel: String? = nil
                var message: String? = nil
                var ok: String? = nil
            }

            struct Change: Encodable {
                let path: String
                let lines: [Line]
            }

            struct Line: Encodable {
                let added: Bool
                let text: String
                let noNewline: String?
            }

            struct Folder: Encodable {
                let path: String
                let files: [String]
            }
        }

        struct Sessions: Encodable {
            let header: String
            let rows: [Row]
            let error: String?
            let footer: String

            struct Row: Encodable {
                let name: String
                let line: String
                let selected: Bool
                let enabled: Bool
            }
        }

        struct SignIn: Encodable {
            let title: String
            let url: String
            let footer: String
        }

        struct Alert: Encodable {
            let title: String
            let message: String
            let button: String
        }
    }
}
