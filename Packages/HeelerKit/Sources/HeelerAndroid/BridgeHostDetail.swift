import Foundation
import Observation
import HeelerCore
import HeelerTransport
import HeelerDomain

/// Host detail as iOS's `HostMachineDetailView` keeps it: the record it
/// opened on, the look at the Host for its Servers and what that look found,
/// and the switches being thrown. One page at a time; a page closed for a
/// pushed screen keeps what it found for when it shows again, as SwiftUI
/// keeps a page's state under a pushed one.
@MainActor
@Observable
final class BridgeHostDetail {
    /// The record Kotlin opened the page with; `hostDetail` snapshots carry it.
    var requested: Host.ID
    /// A record of the Host. Records come and go with its Servers, so the
    /// page moves to another before this one goes.
    var anchor: Host.ID
    /// How the Host was reached when last seen: finds it again once `anchor`
    /// is gone.
    var connection: HostMachine.Connection?
    var isOpen = true
    @ObservationIgnored let dependencies: HostOnboardingDependencies
    let scanner: HostServerScanner
    /// What this page's last look found.
    var scan: HostServerScan?
    /// Servers that were new when the page opened or turned up since.
    var newServers: Set<HostServerKey> = []
    /// Servers being turned on, their switches busy.
    var turningOn: Set<HostServerKey> = []
    /// Servers whose Reconnect press is still being served.
    var manualReconnects: Set<Host.ID> = []
    /// The herdr saved machine being read for Add Host (`addSavedMachine`).
    var resolvingSavedMachine: String?
    /// Why the last switch, removal or saved machine failed.
    var alert: Alert?

    struct Alert: Equatable {
        let title: String
        let message: String
    }

    init(requested: Host.ID, connection: HostMachine.Connection?, dependencies: HostOnboardingDependencies) {
        self.requested = requested
        anchor = requested
        self.connection = connection
        self.dependencies = dependencies
        scanner = HostServerScanner(dependencies: dependencies)
    }

    func machine(in catalog: HostStore) -> HostMachine? {
        if let machine = catalog.machine(containing: anchor) { return machine }
        guard let connection else { return nil }
        return catalog.machines.first { $0.id == connection }
    }

    /// Keeps hold of the Host through a change to its records; true when
    /// it is now reached another way, which makes it another Host to look at.
    func follow(_ catalog: HostStore) -> Bool {
        guard let machine = machine(in: catalog) else { return false }
        if !machine.contains(anchor) { anchor = machine.representative.id }
        guard connection != machine.id else { return false }
        connection = machine.id
        return true
    }
}

/// Host detail (BRIDGE.md, "Host detail"): iOS's `HostMachineDetailView`
/// section by section, in its words, with the look, switches and Routes
/// actions it runs.
extension HeelerBridge {
    func performHostDetailCommand(_ command: String, _ data: Data, _ core: Core) async throws -> Data {
        if command == "hostDetail.open" {
            let reference = try BridgeWire.decode(DetailReference.self, from: data)
            let host = try record(reference.hostId, core)
            let machine = core.hostStore.machine(containing: host.id)
            if reference.returning == true, let page = hostDetail, page.connection == machine?.id {
                page.requested = host.id
                page.isOpen = true
            } else {
                hostDetail?.scanner.cancel()
                hostDetail = BridgeHostDetail(
                    requested: host.id, connection: machine?.id, dependencies: hostOnboardingDependencies(core))
            }
            if let page = hostDetail {
                Task { await look(page, core) }
            }
            return done()
        }
        guard let page = hostDetail, page.isOpen else {
            throw BridgeError(code: "refused", message: "no Host detail is open")
        }
        if command == "hostDetail.close" {
            page.isOpen = false
            page.scanner.cancel()
            return done()
        }
        guard let machine = page.machine(in: core.hostStore) else { throw BridgeError.notFound("open Host") }
        switch command {
        case "hostDetail.scan":
            await look(page, core)
        case "hostDetail.cancelScan":
            page.scanner.cancel()
        case "hostDetail.trust":
            guard page.scanner.pendingFingerprint != nil else {
                throw BridgeError(code: "refused", message: "no host key is waiting for an answer")
            }
            page.scanner.confirmFingerprint(trusted: try BridgeWire.decode(TrustAnswer.self, from: data).accept)
        case "hostDetail.trustNewKey":
            guard page.scanner.pendingHostKeyReplacement != nil else {
                throw BridgeError(code: "refused", message: "the Host presented no new key")
            }
            await page.scanner.trustPresentedHostKey(for: machine.members.map(\.id))
            await look(page, core)
        case "hostDetail.serverOn":
            let server = try BridgeWire.decode(ServerName.self, from: data)
            await turnOn(try serverKey(server.kind, server.name ?? ""), page, core)
        case "hostDetail.serverOff":
            let id = try record(try BridgeWire.decode(ServerReference.self, from: data).hostId, core).id
            guard machine.servers.contains(where: { $0.id == id }) else {
                throw BridgeError.badArguments("not a Server of the open Host")
            }
            await core.removals.turnOff(id, dependencies: core.removalDependencies)
            if let message = core.removals.errorMessage {
                core.removals.dismissError()
                page.alert = .init(title: String(localized: "Could Not Remove Host"), message: message)
            }
        case "hostDetail.nameCheck":
            let server = try BridgeWire.decode(ServerName.self, from: data)
            let kind = try serverKind(server.kind)
            return BridgeWire.encode(nameCheck(kind, server.name ?? "", page, machine))
        case "hostDetail.reconnect":
            let servers = Set(machine.servers.map(\.id))
            guard page.manualReconnects.isDisjoint(with: servers) else { return done() }
            page.manualReconnects.formUnion(servers)
            await core.console.reconnect(machine)
            try? await Task.sleep(for: .milliseconds(1_200))
            page.manualReconnects.subtract(servers)
        case "hostDetail.stopConnecting":
            await core.console.stopConnecting(machine)
        case "hostDetail.remove":
            core.removals.requestRemoval(machine.members.map(\.id), dependencies: core.removalDependencies)
            guard let request = core.removals.pendingRequest else {
                throw BridgeError(code: "refused", message: "the host is being removed already")
            }
            await core.removals.confirmRemoval(request, dependencies: core.removalDependencies)
            if let message = core.removals.errorMessage {
                core.removals.dismissError()
                page.alert = .init(title: String(localized: "Could Not Remove Host"), message: message)
            }
        case "hostDetail.addSavedMachine":
            try await addSavedMachine(try BridgeWire.decode(SavedMachineReference.self, from: data).machine, page, machine, core)
        case "hostDetail.dismissAlert":
            page.alert = nil
        default:
            throw BridgeError.unknownCommand(command)
        }
        return done()
    }

    /// A herdr saved machine as a new Host reached through this one, as iOS's
    /// Add on its row: Swift reads the machine's SSH config on the Host,
    /// then opens Add Host on the draft it makes.
    private func addSavedMachine(_ id: String, _ page: BridgeHostDetail, _ machine: HostMachine, _ core: Core) async throws {
        guard page.resolvingSavedMachine == nil else { return }
        let saved = page.scan?.savedMachines ?? HostServerDiscoveryStore.shared.savedMachines(on: machine.id)
        guard let savedMachine = saved.first(where: { $0.id == id }) else { throw BridgeError.notFound("saved machine \(id)") }
        page.resolvingSavedMachine = id
        let result = await HerdrSavedMachineImporter.resolve(savedMachine, on: machine, dependencies: page.dependencies)
        page.resolvingSavedMachine = nil
        // Leaving the page drops the answer, as iOS cancels it.
        guard page.isOpen, hostDetail === page else { return }
        switch result {
        case .success(let draft):
            await openNewHost(prefill: draft.draft, preferredServer: draft.preferredServer, core)
        case .failure(let error):
            page.alert = .init(title: String(localized: "Could Not Add Machine"), message: error.message(sourceHostName: machine.name))
        }
    }

    /// What iOS's Host detail and Server pages dial and report through, and
    /// the plugin and Helper readings they pass on to Updates.
    func hostOnboardingDependencies(_ core: Core) -> HostOnboardingDependencies {
        let hostStore = core.hostStore, console = core.console
        return HostOnboardingDependencies(
            knownHosts: core.knownHosts,
            credentials: core.credentials,
            hostHelperDidChange: { [weak self] machine, reading in
                self?.hostUpdates?.helperDidChange(on: machine, reading: reading)
            },
            harnessEdits: console.harnessEdits,
            noteWindowsCore: { [weak console] in console?.noteWindowsCore(on: $0) },
            retryFailedHost: { [weak console] id in
                guard let console, case .failed = console.hostStatuses[id] else { return }
                Task { await console.retryHost(id) }
            },
            coreKernel: { [weak console] in console?.hostCoreKernels[$0] },
            noteTmuxPaths: { [weak hostStore] id, paths in try? hostStore?.noteTmuxPaths(paths, for: id) },
            notePlugin: { [weak self, weak console] id, status in
                console?.invalidateHostIntegrationCaches(for: id)
                self?.hostUpdates?.notePlugin(status, for: id)
            },
            noteRexSocket: { [weak hostStore] id, socket in try? hostStore?.noteRexSocket(socket, for: id) },
            borrowHostHelperConnection: { [weak console] host in
                await console?.liveHostHelperConnection(for: HostMachine.Connection(host), preferring: host.id)
            },
            borrowDetectionConnection: { [weak console] host in
                await console?.liveDetectionConnection(for: HostMachine.Connection(host), preferring: host.id)
            })
    }

    /// Looks at the Host once, as iOS's `look()`: what it finds is kept and
    /// counts as seen, and the Servers waiting on the Host's connection dial
    /// again at once when it reached the Host.
    private func look(_ page: BridgeHostDetail, _ core: Core) async {
        let discoveries = HostServerDiscoveryStore.shared
        guard let machine = page.machine(in: core.hostStore) else { return }
        let record = machine.representative
        page.newServers.formUnion(discoveries.unseen(on: machine).map(\.key))
        discoveries.markShown(on: machine.id)
        guard let found = await page.scanner.look(at: record) else { return }
        page.scan = found
        await HostServerSwitch(catalog: core.hostStore, dependencies: page.dependencies).shareTrust(of: record.id)
        guard let current = page.machine(in: core.hostStore) else { return }
        discoveries.note(found, on: current.id)
        page.newServers.formUnion(discoveries.unseen(on: current).map(\.key))
        discoveries.markShown(on: current.id)
        let statuses = core.console.hostStatuses
        let waiting = HostLookFollowUp(servers: current.servers.map { (id: $0.id, status: statuses[$0.id]) }).redials
        for id in waiting { await core.console.retryHost(id) }
    }

    private func turnOn(_ server: HostServerKey, _ page: BridgeHostDetail, _ core: Core) async {
        guard !page.turningOn.contains(server) else { return }
        page.turningOn.insert(server)
        defer { page.turningOn.remove(server) }
        let switcher = HostServerSwitch(catalog: core.hostStore, dependencies: page.dependencies)
        do {
            try await switcher.turnOn(server, onHostOf: page.anchor, scan: page.scan)
        } catch {
            page.alert = .init(
                title: String(localized: "Could Not Turn On"), message: switcher.refusal(error, turningOn: server))
        }
    }

    /// Add by Name's footer for what is typed (`HostServerNameSheet`).
    private func nameCheck(
        _ kind: ServerKind, _ name: String, _ page: BridgeHostDetail, _ machine: HostMachine
    ) -> NameCheck {
        guard kind == .herdrCore else {
            return NameCheck(footer: Self.unsupportedHostMessage, refused: true)
        }
        let server = HostServerKey(kind: kind, name: name)
        let refusal: String? =
            if let refusal = kind.sessionNameRefusal(name) { refusal }
            else if page.scan?.isNativeWindows == true,
                let refusal = HerdrCoreSessionName.windowsRefusal(name) { refusal }
            else if machine.record(of: server) != nil { String(localized: "This server is already on.") }
            else { nil }
        if let refusal { return NameCheck(footer: refusal, refused: true) }
        let footer = String(
            localized:
                "For a session that Scan Again does not list. Heeler connects to it by this name once it runs on \(machine.name).")
        return NameCheck(footer: footer, refused: false)
    }

    private func serverKey(_ kind: String, _ name: String) throws -> HostServerKey {
        let kind = try serverKind(kind)
        return HostServerKey(kind: kind, name: name)
    }

    private func serverKind(_ name: String) throws -> ServerKind {
        guard let kind = ServerKind(rawValue: name), kind == .herdrCore else {
            throw BridgeError(code: "refused", message: Self.unsupportedHostMessage)
        }
        return kind
    }

    /// The open page follows its Host through a change to its records, looks
    /// again when the Host is reached another way, and answers with a look a
    /// dial the Console stopped at an unconfirmed key, as iOS's page does.
    func observeHostDetail(_ core: Core) {
        let hostStore = core.hostStore, console = core.console
        watch({ hostStore.hosts }) { [weak self] _ in
            guard let self, let page = hostDetail, page.follow(hostStore), page.isOpen else { return }
            Task { await self.look(page, core) }
        }
        watch({ [weak self] () -> Bool in
            guard let page = self?.hostDetail, page.isOpen, let machine = page.machine(in: hostStore) else { return false }
            return HostLookFollowUp(servers: machine.servers.map { (id: $0.id, status: console.hostStatuses[$0.id]) }).asksForKey
        }) { [weak self] asks in
            guard let self, asks, let page = hostDetail, !page.scanner.isLooking else { return }
            if case .failed(let failure) = page.scanner.phase, failure.isDeclinedTrust { return }
            Task { await self.look(page, core) }
        }
    }

    // MARK: Snapshot

    func hostDetailSnapshot(_ core: Core) -> Data {
        guard let page = hostDetail, page.isOpen else {
            return BridgeWire.encode(Event(type: "hostDetail", body: HostDetailSnapshot()))
        }
        var snapshot = HostDetailSnapshot(hostId: page.requested.uuidString)
        if let machine = page.machine(in: core.hostStore) {
            snapshot.page = self.page(page, machine, core)
        }
        snapshot.trust = page.scanner.pendingFingerprint.map(BridgeTrustPrompt.init)
        if let alert = page.alert {
            snapshot.alert = .init(title: alert.title, message: alert.message, button: String(localized: "OK"))
        }
        return BridgeWire.encode(Event(type: "hostDetail", body: snapshot))
    }

    private func page(_ page: BridgeHostDetail, _ machine: HostMachine, _ core: Core) -> HostDetailSnapshot.Page {
        let removal = HostRemovalRequest(hosts: machine.members)
        return HostDetailSnapshot.Page(
            title: machine.name,
            recordId: page.anchor.uuidString,
            edit: String(localized: "Edit"),
            servers: servers(page, machine, core),
            savedMachines: savedMachines(page, machine, core),
            routes: routes(page, machine, core),
            keyReplacement: page.scanner.pendingHostKeyReplacement.map(BridgeKeyReplacement.init),
            updates: updates(machine, core),
            account: account(machine, core),
            remove: .init(
                title: String(localized: "Remove Host"),
                confirmation: .init(
                    title: removal.title, message: removal.message, button: removal.actionTitle,
                    cancel: String(localized: "Cancel"))),
            addByName: .init(
                title: String(localized: "Add by Name"), cancel: String(localized: "Cancel"),
                turnOn: String(localized: "Turn On"), kind: String(localized: "Kind"),
                kinds: [ServerKind.herdrCore].map { kind in
                    .init(kind: kind.rawValue, title: kind.displayName, placeholder: Self.namePlaceholder(kind))
                }))
    }

    private static func namePlaceholder(_ kind: ServerKind) -> String? {
        switch kind {
        case .rex: nil
        case .tmux: String(localized: "Socket (blank for default)")
        default: String(localized: "Session (blank for default)")
        }
    }

    /// Every Server known on the Host, in an order a switch does not
    /// disturb: by kind, a kind's default first, then by name.
    private func servers(_ page: BridgeHostDetail, _ machine: HostMachine, _ core: Core) -> HostDetailSnapshot.Servers {
        let found = HostServerDiscoveryStore.shared.found(on: machine.id).filter { $0.key.kind == .herdrCore }
        var listed: Set<HostServerKey> = []
        typealias Row = (id: String, key: HostServerKey, record: Host?, found: FoundServer?)
        var rows = machine.servers.compactMap { record -> Row? in
            guard let key = record.serverKey else { return nil }
            let id = listed.insert(key).inserted ? "\(key.kind.rawValue).\(key.name)" : record.id.uuidString
            return (id: id, key: key, record: record, found: found.first { $0.key == key })
        }
        rows += found.filter { !listed.contains($0.key) }.map { server -> Row in
            (id: "\(server.key.kind.rawValue).\(server.key.name)", key: server.key, record: nil, found: server)
        }
        rows.sort { lhs, rhs in
            let lhsSupported = lhs.key.kind == .herdrCore ? 0 : 1
            let rhsSupported = rhs.key.kind == .herdrCore ? 0 : 1
            return (lhsSupported, lhs.key.distinguishingName ?? "", lhs.record?.id.uuidString ?? "")
                < (rhsSupported, rhs.key.distinguishingName ?? "", rhs.record?.id.uuidString ?? "")
        }
        let console = core.console, scanner = page.scanner
        var failure: HostDetailSnapshot.Failure?
        if case .failed(let failed) = scanner.phase, !failed.isDeclinedTrust {
            let copy = BridgeFailureCopy(failed, authMethod: machine.representative.authMethod)
            failure = .init(
                summary: failed.summary, brief: copy.brief, detail: copy.detail,
                details: String(localized: "Details"), hideDetails: String(localized: "Hide Details"),
                signIn: failed.overlayLoginURL.map { .init(title: String(localized: "Open Sign-In Link"), url: $0.absoluteString) })
        }
        let placeholder: String? =
            if rows.isEmpty, scanner.isLooking { String(localized: "Looking for servers…") }
            else if rows.isEmpty, page.scan != nil { String(localized: "No servers found") }
            else { nil }
        let platform = page.scan?.isNativeWindows == true ? "windows" : "macOS"
        return HostDetailSnapshot.Servers(
            header: String(localized: "Servers"),
            looking: scanner.isLooking,
            action: scanner.isLooking
                ? .init(title: String(localized: "Cancel"), cancels: true)
                : .init(title: String(localized: "Scan Again"), cancels: false),
            failure: failure,
            placeholder: placeholder,
            rows: rows.map { row in
                let unsupported = row.key.kind != .herdrCore
                let state = unsupported ? nil : row.record.map { record in
                    HostServerStateLine(
                        found: row.found, status: console.hostStatuses[record.id],
                        standingFailure: console.hostStandingFailures[record.id],
                        syncIssue: console.hostSyncErrors[record.id], usesHerdrEndpoint: record.herdrEndpoint != nil)
                }
                let line = if unsupported { Self.unsupportedHostMessage }
                    else if let state { state.text }
                    else { row.found?.stateLine ?? String(localized: "Off") }
                let busy = page.turningOn.contains(row.key)
                    || row.record.map { core.removalDependencies.inFlight.contains($0.id) } == true
                return .init(
                    id: row.id, kind: row.key.kind.rawValue, name: row.key.name, title: row.key.label,
                    line: line, problem: unsupported || state?.isProblem == true,
                    newTag: row.record == nil && page.newServers.contains(row.key) ? String(localized: "New") : nil,
                    hostId: unsupported ? nil : row.record?.id.uuidString, on: row.record != nil, busy: busy)
            },
            missing: (page.scan?.missing ?? []).filter { $0.kind == .herdrCore }.map { missing in
                let guide = BridgeSetupGuide.backend(missing.kind)
                return .init(
                    title: guide != nil ? String(localized: "\(missing.kind.displayName) not found") : missing.kind.displayName,
                    note: missing.note,
                    guide: guide.map { .init(title: String(localized: "Setup Guide"), backend: $0, platform: platform) })
            },
            addByName: String(localized: "Add by Name…"),
            footer: String(
                localized:
                    "Heeler shows the Agents, Terminals and notifications of every server that is on. Switching one off changes nothing on \(machine.name). Servers it finds later arrive switched off."))
    }

    /// The machines saved in herdr on the Host, as iOS lists them.
    private func savedMachines(
        _ page: BridgeHostDetail, _ machine: HostMachine, _ core: Core
    ) -> HostDetailSnapshot.SavedMachines? {
        let saved = page.scan?.savedMachines ?? HostServerDiscoveryStore.shared.savedMachines(on: machine.id)
        guard !saved.isEmpty else { return nil }
        let block = HerdrSavedMachineImporter.sourceBlock(for: machine)
        let representative = machine.representative
        let footer: String =
            if let block { block.message(sourceHostName: machine.name) }
            else if representative.authMethod == .password {
                String(localized: "Machines saved in herdr on \(machine.name). Adding one creates a Host reached through \(machine.name) as a Jump Host using the same password.")
            } else if representative.authMethod == .deviceKey, representative.certificateProfileID != nil {
                String(localized: "Machines saved in herdr on \(machine.name). Adding one creates a Host reached through \(machine.name) as a Jump Host using the same SSH certificate.")
            } else {
                String(localized: "Machines saved in herdr on \(machine.name). Adding one creates a Host reached through \(machine.name) as a Jump Host.")
            }
        return .init(
            header: String(localized: "Saved Machines"),
            rows: saved.map { savedMachine in
                var parts = [savedMachine.target]
                if let session = savedMachine.session { parts.append(session) }
                if !savedMachine.enabled { parts.append(String(localized: "Disabled")) }
                let existing = HerdrSavedMachineImporter.matchingMachine(
                    for: savedMachine, on: machine, in: core.hostStore.machines)
                let state =
                    if existing != nil { "added" }
                    else if block != nil { "blocked" }
                    else if page.resolvingSavedMachine == savedMachine.id { "resolving" }
                    else { "add" }
                return .init(
                    id: savedMachine.id, title: savedMachine.displayName, subtitle: parts.joined(separator: " · "),
                    state: state,
                    trailing: existing != nil ? String(localized: "Added") : state == "add" ? String(localized: "Add") : nil,
                    hostId: existing?.representative.id.uuidString)
            },
            footer: footer)
    }

    /// Host detail's Routes (`HostRoutesSection`).
    private func routes(_ page: BridgeHostDetail, _ machine: HostMachine, _ core: Core) -> HostDetailSnapshot.Routes {
        let console = core.console
        let routes = machine.representative.routes
        let presentation = HostRoutesPresentation(
            hostName: machine.name, routeCount: routes.count,
            servers: machine.servers.map { record in
                HostRoutesPresentation.Server(
                    routes: record.routes, status: console.hostStatuses[record.id],
                    routeID: console.hostRouteIDs[record.id], standingFailure: console.hostStandingFailures[record.id])
            },
            isManualReconnectInFlight: machine.servers.contains { page.manualReconnects.contains($0.id) },
            usesCertificate: machine.representative.certificateProfileID != nil)
        let action: HostDetailSnapshot.Routes.Action? =
            if presentation.isDialing { .init(title: String(localized: "Stop"), stops: true) }
            else if presentation.offersReconnect { .init(title: String(localized: "Reconnect"), stops: false) }
            else { nil }
        let footer: HostDetailSnapshot.Footer? =
            switch presentation.footer {
            case .none: nil
            case .note(let text): .init(text: text, problem: false)
            case .problem(let text): .init(text: text, problem: true)
            }
        return .init(
            header: String(localized: "Routes"),
            dialing: presentation.isDialing,
            action: action,
            rows: routes.enumerated().map { index, route in
                let failure = presentation.failures[index]
                let tag: HostDetailSnapshot.Tag? =
                    if index == presentation.inUse { .init(text: String(localized: "In Use"), tint: "green") }
                    else if failure != nil { .init(text: String(localized: "Failed"), tint: "red") }
                    else { nil }
                return .init(
                    route: BridgeHostRoute(route), subtitle: failure ?? BridgeHostRoute.description(route, core),
                    problem: failure != nil, tag: tag)
            },
            footer: footer)
    }

    /// What Heeler installed on the Host (`HostUpdatesSection`): each Herdr
    /// TUI Server's plugin, and the Helper once.
    private func updates(_ machine: HostMachine, _ core: Core) -> HostDetailSnapshot.Updates? {
        guard let group = hostUpdates?.snapshot.group(machine.id) else { return nil }
        return .init(
            header: String(localized: "Plugin & Helper"),
            updateAll: group.items.filter(\.state.isReady).count > 1 ? String(localized: "Update All") : nil,
            rows: group.items.map { updateRow($0, linked: true, core) },
            footer: String(localized: "What Heeler installed on \(machine.name). Newer versions arrive with updates to the app."))
    }

    /// Account: who signs in and how. The SSH certificate rows and the saved
    /// sign-in answer are iOS's only: Android has no certificate profiles and
    /// declines keyboard-interactive prompts.
    private func account(_ machine: HostMachine, _ core: Core) -> HostDetailSnapshot.Account {
        let host = machine.representative
        let authentication: String =
            switch host.authMethod {
            case .deviceKey: String(localized: "Device Key")
            case .rsaKey: String(localized: "RSA Key")
            case .password: String(localized: "Password")
            }
        return .init(
            header: String(localized: "Account"),
            rows: [
                .init(title: String(localized: "User"), value: host.username),
                .init(title: String(localized: "Authentication"), value: authentication),
            ],
            copyDeviceKey: host.authMethod == .deviceKey
                ? .init(title: String(localized: "Copy Device Key"), copied: String(localized: "Copied"), key: core.devicePublicKey)
                : nil)
    }

    // MARK: Wire types

    private struct DetailReference: Decodable {
        let hostId: String
        /// The page shows again after a screen pushed over it closed.
        let returning: Bool?
    }

    private struct ServerReference: Decodable {
        let hostId: String
    }

    private struct TrustAnswer: Decodable {
        let accept: Bool
    }

    private struct SavedMachineReference: Decodable {
        let machine: String
    }

    private struct ServerName: Decodable {
        let kind: String
        let name: String?
    }

    private struct NameCheck: Encodable {
        let footer: String
        let refused: Bool
    }

    private struct HostDetailSnapshot: Encodable {
        var hostId: String?
        var page: Page?
        var trust: BridgeTrustPrompt?
        var alert: Alert?

        struct Page: Encodable {
            let title: String
            let recordId: String
            let edit: String
            let servers: Servers
            let savedMachines: SavedMachines?
            let routes: Routes
            let keyReplacement: BridgeKeyReplacement?
            let updates: Updates?
            let account: Account
            let remove: Remove
            let addByName: AddByName
        }

        struct Servers: Encodable {
            let header: String
            let looking: Bool
            let action: Action
            let failure: Failure?
            let placeholder: String?
            let rows: [Row]
            let missing: [Missing]
            let addByName: String
            let footer: String

            struct Action: Encodable {
                let title: String
                let cancels: Bool
            }

            struct Row: Encodable {
                let id: String
                let kind: String
                let name: String
                let title: String
                let line: String?
                let problem: Bool
                let newTag: String?
                /// The Server's record when it is on: the row opens its page.
                let hostId: String?
                let on: Bool
                let busy: Bool
            }

            struct Missing: Encodable {
                let title: String
                let note: String?
                let guide: Guide?
            }

            struct Guide: Encodable {
                let title: String
                let backend: String
                let platform: String
            }
        }

        struct Failure: Encodable {
            let summary: String
            let brief: String
            let detail: String?
            let details: String
            let hideDetails: String
            let signIn: Link?
        }

        struct Link: Encodable {
            let title: String
            let url: String
        }

        struct SavedMachines: Encodable {
            let header: String
            let rows: [Row]
            let footer: String

            struct Row: Encodable {
                let id: String
                let title: String
                let subtitle: String
                /// `added`, `blocked`, `add`, or `resolving` while Add reads it.
                let state: String
                let trailing: String?
                let hostId: String?
            }
        }

        struct Routes: Encodable {
            let header: String
            let dialing: Bool
            let action: Action?
            let rows: [Row]
            let footer: Footer?

            struct Action: Encodable {
                let title: String
                let stops: Bool
            }

            struct Row: Encodable {
                let route: BridgeHostRoute
                let subtitle: String
                let problem: Bool
                let tag: Tag?
            }
        }

        struct Tag: Encodable {
            let text: String
            /// `green` or `red`.
            let tint: String
        }

        struct Footer: Encodable {
            let text: String
            let problem: Bool
        }

        struct Updates: Encodable {
            let header: String
            let updateAll: String?
            let rows: [BridgeUpdateRow]
            let footer: String
        }

        struct Account: Encodable {
            let header: String
            let rows: [Value]
            let copyDeviceKey: CopyKey?

            struct Value: Encodable {
                let title: String
                let value: String
            }

            struct CopyKey: Encodable {
                let title: String
                let copied: String
                let key: String
            }
        }

        struct Remove: Encodable {
            let title: String
            let confirmation: BridgeConfirmation
        }

        struct AddByName: Encodable {
            let title: String
            let cancel: String
            let turnOn: String
            let kind: String
            let kinds: [Kind]

            struct Kind: Encodable {
                let kind: String
                let title: String
                /// The name field's placeholder; none for Rex, which names no Server.
                let placeholder: String?
            }
        }

        struct Alert: Encodable {
            let title: String
            let message: String
            let button: String
        }
    }
}

/// A key never trusted before, met by a look or the checks: iOS's
/// "Trust this Host?" alert.
struct BridgeTrustPrompt: Encodable {
    let title: String
    let message: String
    let trust: String
    let decline: String

    init(_ candidate: HostKeyCandidate) {
        title = String(localized: "Trust this Host?")
        message = String(
            localized:
                "First connection to \(candidate.host):\(String(candidate.port)).\n\nKey fingerprint:\n\(candidate.fingerprint.displayString)\n\nVerify it matches the Host's key before trusting.")
        trust = String(localized: "Trust")
        decline = String(localized: "Don't Trust")
    }
}

/// An alert's question before an action: its title and message, the button
/// that acts and Cancel.
struct BridgeConfirmation: Encodable {
    let title: String
    let message: String
    let button: String
    let cancel: String
}

/// A changed host key to check and trust (`HostKeyReplacementSection`), as
/// Host detail and the Server page show it.
struct BridgeKeyReplacement: Encodable {
    let newKey: String
    let key: String
    let checkPrompt: String
    let command: String
    let copy: String
    let copied: String
    let trust: String
    let footer: String
    let confirmation: BridgeConfirmation

    init(_ replacement: HostKeyReplacement) {
        newKey = String(localized: "New key")
        key = replacement.presented.displayString
        checkPrompt = replacement.checkPrompt
        command = replacement.fingerprintCommand
        copy = String(localized: "Copy Command")
        copied = String(localized: "Copied")
        trust = replacement.trustActionTitle
        footer = replacement.verificationNote
        confirmation = BridgeConfirmation(
            title: replacement.confirmationTitle, message: replacement.confirmationMessage,
            button: String(localized: "Trust New Key"), cancel: String(localized: "Cancel"))
    }
}

/// One route of a Host as the bridge sends it, for Host detail's Routes and
/// the Host form: its own fields, and its kind (`direct`, `overlay`,
/// `jumpHost`), which picks iOS's icon and tint (`HostRouteKind`).
struct BridgeHostRoute: Encodable {
    let id: String
    let kind: String
    let address: String
    let port: Int
    /// `address`, with the port when it is not 22.
    let endpoint: String
    let overlayNetworkId: String?
    let jump: Jump?

    struct Jump: Encodable {
        let address: String
        let port: Int
        let username: String
    }

    init(_ route: HostRoute) {
        id = route.id.uuidString
        kind = route.overlayNetworkID != nil ? "overlay" : route.usesJumpHost ? "jumpHost" : "direct"
        address = route.address
        port = route.port
        endpoint = route.endpointDescription
        overlayNetworkId = route.overlayNetworkID?.uuidString
        jump = route.jumpHost.map { Jump(address: $0.address, port: $0.port, username: $0.username) }
    }

    /// How a route reaches the Host, under its address: `Direct`, its
    /// Overlay Network, or `via` its Jump Host.
    @MainActor
    static func description(_ route: HostRoute, _ core: HeelerBridge.Core) -> String {
        var parts: [String] = []
        if let networkID = route.overlayNetworkID {
            parts.append(core.overlays.network(networkID)?.displayName ?? String(localized: "Unavailable overlay network"))
        }
        if route.usesJumpHost {
            let jump = route.jumpAddress.trimmingCharacters(in: .whitespaces)
            let jumpEndpoint = route.jumpPort == 22 ? jump : "\(jump):\(route.jumpPort)"
            parts.append(String(localized: "via \(jumpEndpoint)"))
        }
        return parts.isEmpty ? String(localized: "Direct") : parts.joined(separator: " · ")
    }
}

/// Why a look failed, split as Host detail and Add Host show it (iOS
/// `HostFailureCopy`): a brief line, and the rest behind Details. Add Host
/// says what to do about a rejected login in its own words.
struct BridgeFailureCopy: Equatable {
    let brief: String
    let detail: String?

    init(_ failure: HostServerScanner.Failure, authMethod: Host.AuthMethod, inWizard: Bool = false) {
        let split = Self(splitting: failure.message)
        guard Self.isAuthenticationFailure(failure) else {
            self = split
            return
        }
        switch authMethod {
        case .deviceKey:
            self.init(
                brief: String(localized: "This Host rejected your Device Key."),
                detail: inWizard
                    ? String(localized: "Add this device's key to ~/.ssh/authorized_keys on the Host (or C:\\ProgramData\\ssh\\administrators_authorized_keys for an Administrator account on Windows), or switch to Password, then tap Try Again.")
                    : split.detail)
        case .password:
            self.init(
                brief: String(localized: "The Host rejected the username or password."),
                detail: inWizard ? String(localized: "Check the username and password, then tap Try Again.") : split.detail)
        case .rsaKey:
            self = split
        }
    }

    static func isAuthenticationFailure(_ failure: HostServerScanner.Failure) -> Bool {
        failure.summary == TransportError.authenticationFailed.presentation.summary
    }

    init(brief: String, detail: String?) {
        self.brief = brief
        self.detail = detail
    }

    /// The first sentence or line, then the rest.
    init(splitting message: String) {
        let trimmed = message.trimmingCharacters(in: .whitespacesAndNewlines)
        for separator in [". ", "。"] {
            if let range = trimmed.range(of: separator) {
                let rest = String(trimmed[range.upperBound...]).trimmingCharacters(in: .whitespacesAndNewlines)
                if !rest.isEmpty {
                    self.init(brief: String(trimmed[..<range.upperBound]).trimmingCharacters(in: .whitespaces), detail: rest)
                    return
                }
            }
        }
        if let newline = trimmed.firstIndex(of: "\n") {
            let first = String(trimmed[..<newline]).trimmingCharacters(in: .whitespaces)
            let rest = String(trimmed[trimmed.index(after: newline)...]).trimmingCharacters(in: .whitespacesAndNewlines)
            if !first.isEmpty, !rest.isEmpty {
                self.init(brief: first, detail: rest)
                return
            }
        }
        self.init(brief: trimmed, detail: nil)
    }
}
