import Foundation
import Observation
import HeelerCore
import HeelerTransport
import HeelerDomain

/// Hosts: the catalog, Add Host and host keys (BRIDGE.md, "Hosts").
extension HeelerBridge {
    /// One Add Host in progress: NewHostWizard as NewHostWizardView drives it.
    @MainActor
    @Observable
    final class Onboarding {
        @ObservationIgnored let wizard: NewHostWizard
        @ObservationIgnored let dependencies: HostOnboardingDependencies
        var savedHostID: Host.ID?
        var isClosed = false

        init(wizard: NewHostWizard, dependencies: HostOnboardingDependencies) {
            self.wizard = wizard
            self.dependencies = dependencies
        }
    }

    func performHostCommand(_ command: String, _ data: Data, _ core: Core) async throws -> Data {
        switch command {
        case "onboarding.start":
            try await startOnboarding(try BridgeWire.decode(OnboardingStart.self, from: data), core)
        case "onboarding.trust":
            let answer = try BridgeWire.decode(TrustAnswer.self, from: data)
            guard let onboarding, !onboarding.isClosed, onboarding.wizard.scanner.pendingFingerprint != nil else {
                throw BridgeError(code: "refused", message: "no host key is waiting for an answer")
            }
            if answer.accept { onboarding.wizard.trust() } else { onboarding.wizard.declineTrust() }
        case "onboarding.finish":
            return try await finishOnboarding(try BridgeWire.decode(OnboardingFinish.self, from: data), core)
        case "onboarding.cancel":
            if let onboarding, !onboarding.isClosed {
                onboarding.isClosed = true
                await onboarding.wizard.close()
            }
        case "host.update":
            try updateHost(try BridgeWire.decode(HostUpdate.self, from: data), core)
        case "host.remove":
            let host = try record(try BridgeWire.decode(HostReference.self, from: data).hostId, core)
            let members = core.hostStore.machine(containing: host.id)?.members.map(\.id) ?? [host.id]
            core.removals.requestRemoval(members, dependencies: core.removalDependencies)
            guard let request = core.removals.pendingRequest else {
                throw BridgeError(code: "refused", message: "the host is being removed already")
            }
            await core.removals.confirmRemoval(request, dependencies: core.removalDependencies)
            if let message = core.removals.errorMessage {
                core.removals.dismissError()
                throw BridgeError(code: "failed", message: message)
            }
        case "host.retry":
            let host = try record(try BridgeWire.decode(HostReference.self, from: data).hostId, core)
            await core.console.retryHost(host.id)
        case "host.trustNewKey":
            let host = try record(try BridgeWire.decode(HostReference.self, from: data).hostId, core)
            guard let issue = hostKeyIssue(host, core), let presented = issue.presentedKey else {
                throw BridgeError(code: "refused", message: "the host presented no new key")
            }
            let members = core.hostStore.machine(containing: host.id)?.members.map(\.id) ?? [host.id]
            for member in members {
                await core.knownHosts.replaceTrust(ofHost: member, with: [presented])
            }
            for member in members { await core.console.retryHost(member) }
        default:
            throw BridgeError.unknownCommand(command)
        }
        return done()
    }

    private func startOnboarding(_ arguments: OnboardingStart, _ core: Core) async throws {
        if let previous = onboarding, !previous.isClosed {
            previous.isClosed = true
            await previous.wizard.close()
        }
        let hostStore = core.hostStore
        let dependencies = HostOnboardingDependencies(
            noteTmuxPaths: { [weak hostStore] id, paths in try? hostStore?.noteTmuxPaths(paths, for: id) },
            noteRexSocket: { [weak hostStore] id, socket in try? hostStore?.noteRexSocket(socket, for: id) })
        let wizard = NewHostWizard(catalog: hostStore, dependencies: dependencies)
        wizard.draft.name = arguments.name ?? ""
        wizard.draft.address = arguments.address
        wizard.draft.port = String(arguments.port ?? 22)
        wizard.draft.username = arguments.username
        wizard.draft.authMethod = try authMethod(arguments.auth)
        wizard.draft.password = arguments.password ?? ""
        if let network = arguments.overlayNetworkId {
            wizard.draft.overlayNetworkID = try overlayRoute(network, core)
        }
        guard wizard.canConnect else {
            throw BridgeError.badArguments("an address, a username and, for password logins, a password")
        }
        let started = Onboarding(wizard: wizard, dependencies: dependencies)
        onboarding = started
        Task { await wizard.connect() }
    }

    private func finishOnboarding(_ arguments: OnboardingFinish, _ core: Core) async throws -> Data {
        guard let onboarding, !onboarding.isClosed, onboarding.wizard.scan != nil else {
            throw BridgeError(code: "refused", message: "Add Host has not found the servers yet")
        }
        let wizard = onboarding.wizard
        if let servers = arguments.servers {
            wizard.checked = Set(try servers.map { HostServerKey(kind: try serverKind($0.kind), name: $0.name ?? "") })
        }
        guard
            let id = await wizard.finish(
                switcher: HostServerSwitch(catalog: core.hostStore, dependencies: onboarding.dependencies),
                discoveries: HostServerDiscoveryStore.shared)
        else {
            throw BridgeError(code: "failed", message: wizard.saveFailure ?? "the Host could not be saved")
        }
        onboarding.savedHostID = id
        onboarding.isClosed = true
        await wizard.close()
        return BridgeWire.encode(SavedHost(hostId: id.uuidString))
    }

    private func updateHost(_ update: HostUpdate, _ core: Core) throws {
        let host = try record(update.hostId, core)
        // The record the iOS Host form edits (HostMachine.formRecord there).
        var record = host
        if let machine = core.hostStore.machine(containing: host.id) {
            record = machine.representative
            record.name = machine.givenName
            record.icon = machine.icon
        }
        var draft = HostDraft(host: record)
        if let name = update.name { draft.name = name }
        if let address = update.address { draft.address = address }
        if let port = update.port { draft.port = String(port) }
        if let username = update.username { draft.username = username }
        if let auth = update.auth { draft.authMethod = try authMethod(auth) }
        if let password = update.password { draft.password = password }
        if let network = update.overlayNetworkId { draft.overlayNetworkID = try overlayRoute(network, core) }
        guard draft.canSave(editing: record), let edited = draft.makeHost(id: record.id) else {
            throw BridgeError.badArguments("an address, a username and, for password logins, a password")
        }
        do {
            try core.hostStore.updateHost(with: edited, password: draft.passwordUpdate)
        } catch {
            throw BridgeError(code: "failed", message: "the Host could not be saved: \(error)")
        }
    }

    /// A route's network: `""` for this device's own network (Direct), else
    /// an Overlay Network's ID.
    private func overlayRoute(_ id: String, _ core: Core) throws -> UUID? {
        id.isEmpty ? nil : try overlayNetwork(id, core).id
    }

    func record(_ id: String, _ core: Core) throws -> Host {
        guard let uuid = UUID(uuidString: id), let host = core.hostStore.hosts.first(where: { $0.id == uuid }) else {
            throw BridgeError.notFound("host \(id)")
        }
        return host
    }

    private func authMethod(_ name: String) throws -> Host.AuthMethod {
        switch name {
        case "password": .password
        case "deviceKey": .deviceKey
        default: throw BridgeError.badArguments("auth must be password or deviceKey")
        }
    }

    private func serverKind(_ name: String) throws -> ServerKind {
        guard let kind = ServerKind(rawValue: name) else {
            throw BridgeError.badArguments("no server kind \(name)")
        }
        return kind
    }

    // MARK: Snapshots

    func hostsSnapshot(_ core: Core) -> Data {
        let console = core.console
        let hosts = core.hostStore.hosts.map { host in
            HostSnapshot(
                hostId: host.id.uuidString,
                machine: "\(host.username)@\(host.address):\(host.port)",
                name: host.name, displayName: host.displayName,
                address: host.address, port: host.port, username: host.username,
                auth: host.authMethod.rawValue, kind: host.serverKind.rawValue, sessionName: host.sessionName,
                overlayNetworkId: host.primaryRoute.overlayNetworkID?.uuidString,
                networkName: host.primaryRoute.overlayNetworkID.map { core.overlays.network($0)?.displayName ?? String(localized: "Unavailable network") },
                status: status(of: host, console.hostStatuses[host.id], console.hostStandingFailures[host.id], core))
        }
        let statuses = console.hostStatuses, standingFailures = console.hostStandingFailures
        let latencies = console.hostLatencies, syncIssues = console.hostSyncErrors
        let machines = core.hostStore.machines.map { machine in
            let row = BridgeHostRow(
                machine: machine, statuses: statuses, standingFailures: standingFailures,
                latencies: latencies, syncIssues: syncIssues)
            return MachineSnapshot(
                hostIds: machine.members.map(\.id.uuidString), name: row.name, icon: machine.icon.rawValue,
                group: row.group.wire, tone: row.tone.wire, subtitle: row.subtitle, isProblem: row.isProblem,
                trailing: row.trailing,
                servers: row.servers.map { server in
                    MachineSnapshot.Server(
                        hostId: server.id.uuidString, label: server.label, tone: server.tone.wire,
                        offersRetry: server.offersRetry, isDialing: server.isDialing)
                })
        }
        return BridgeWire.encode(Event(type: "hosts", body: HostsSnapshot(hosts: hosts, machines: machines)))
    }

    private func status(
        of host: Host, _ status: EventsSessionStatus?, _ standing: TransportError?, _ core: Core
    ) -> HostStatus {
        let detail = HostConnectionDetailPresentation(host: host, status: status, standingFailure: standing)
        let message = detail.map { [$0.summary, $0.detail].compactMap(\.self).joined(separator: " ") }
        let hostKey = hostKeyIssue(host, core).map { HostKeyIssue(known: $0.known, presented: $0.presented) }
        switch status {
        case nil:
            return HostStatus(state: "idle")
        case .connecting:
            return HostStatus(state: "connecting")
        case .connected:
            return HostStatus(state: "connected")
        case .reconnecting(let attempt, _, _):
            return HostStatus(state: "reconnecting", attempt: attempt, message: message, hostKey: hostKey)
        case .failed:
            return HostStatus(state: "failed", message: message, hostKey: hostKey)
        case .suspended:
            return HostStatus(state: "suspended")
        case .ended:
            return HostStatus(state: "ended")
        }
    }

    /// The key a Host's connection stopped at: changed since it was pinned,
    /// or never pinned (its pin was lost).
    private func hostKeyIssue(_ host: Host, _ core: Core) -> (known: String?, presented: String, presentedKey: HostKeyFingerprint?)? {
        let failure: TransportError?
        switch core.console.hostStatuses[host.id] {
        case .failed(let error): failure = error
        case .reconnecting(_, _, let error): failure = error
        default: failure = core.console.hostStandingFailures[host.id]
        }
        guard let failure else { return nil }
        if case .hostKeyRejected(let presented) = failure {
            return (nil, presented.displayString, presented)
        }
        guard let replacement = HostKeyReplacement.offered(by: failure, for: host), replacement.jumpHost == nil else {
            return nil
        }
        return (replacement.known.displayString, replacement.presented.displayString, replacement.presented)
    }

    func onboardingSnapshot() -> Data {
        guard let onboarding else { return BridgeWire.encode(Event(type: "onboarding", body: OnboardingSnapshot(step: "idle"))) }
        let wizard = onboarding.wizard
        var snapshot = OnboardingSnapshot(step: "connecting", address: wizard.address)
        if let saved = onboarding.savedHostID {
            snapshot.step = "saved"
            snapshot.hostId = saved.uuidString
        } else if onboarding.isClosed {
            snapshot.step = "closed"
        } else if let scan = wizard.scan {
            snapshot.step = "servers"
            snapshot.servers = scan.servers.map { server in
                FoundServerSnapshot(
                    kind: server.key.kind.rawValue, name: server.key.name, running: server.isRunning,
                    version: server.version, checked: wizard.checked.contains(server.key),
                    alreadyOn: wizard.isAlreadyOn(server.key))
            }
            snapshot.missing = scan.missing.map { MissingServerSnapshot(kind: $0.kind.rawValue, note: $0.note) }
        } else if let candidate = wizard.scanner.pendingFingerprint {
            snapshot.step = "trust"
            snapshot.fingerprint = FingerprintSnapshot(
                host: candidate.host, port: candidate.port, display: candidate.fingerprint.displayString,
                printCommand: candidate.fingerprint.printCommand)
        } else if let failure = wizard.failure {
            snapshot.step = "failed"
            snapshot.failure = FailureSnapshot(
                summary: failure.summary, message: failure.message, signInURL: failure.overlayLoginURL?.absoluteString)
        } else if case .failed(let failure) = wizard.scanner.phase, failure.isDeclinedTrust {
            snapshot.step = "declined"
        }
        return BridgeWire.encode(Event(type: "onboarding", body: snapshot))
    }

    // MARK: Wire types

    private struct OnboardingStart: Decodable {
        let address: String
        let username: String
        let port: Int?
        let auth: String
        let password: String?
        let name: String?
        let overlayNetworkId: String?
    }

    private struct TrustAnswer: Decodable {
        let accept: Bool
    }

    private struct OnboardingFinish: Decodable {
        struct Server: Decodable {
            let kind: String
            let name: String?
        }

        let servers: [Server]?
    }

    private struct HostReference: Decodable {
        let hostId: String
    }

    private struct HostUpdate: Decodable {
        let hostId: String
        let name: String?
        let address: String?
        let port: Int?
        let username: String?
        let auth: String?
        let password: String?
        let overlayNetworkId: String?
    }

    private struct SavedHost: Encodable {
        let hostId: String
    }

    private struct HostsSnapshot: Encodable {
        let hosts: [HostSnapshot]
        let machines: [MachineSnapshot]
    }

    /// A Host as the Hosts list shows it (BridgeHostRow).
    private struct MachineSnapshot: Encodable {
        struct Server: Encodable {
            let hostId: String
            let label: String
            let tone: String
            let offersRetry: Bool
            let isDialing: Bool
        }

        let hostIds: [String]
        let name: String
        let icon: String
        let group: String
        let tone: String
        let subtitle: String?
        let isProblem: Bool
        let trailing: String?
        let servers: [Server]
    }

    private struct HostSnapshot: Encodable {
        let hostId: String
        let machine: String
        let name: String
        let displayName: String
        let address: String
        let port: Int
        let username: String
        let auth: String
        let kind: String
        let sessionName: String
        let overlayNetworkId: String?
        let networkName: String?
        let status: HostStatus
    }

    private struct HostStatus: Encodable {
        var state: String
        var attempt: Int?
        var message: String?
        var hostKey: HostKeyIssue?
    }

    private struct HostKeyIssue: Encodable {
        let known: String?
        let presented: String
    }

    private struct OnboardingSnapshot: Encodable {
        var step: String
        var address: String?
        var hostId: String?
        var fingerprint: FingerprintSnapshot?
        var servers: [FoundServerSnapshot]?
        var missing: [MissingServerSnapshot]?
        var failure: FailureSnapshot?
    }

    private struct FingerprintSnapshot: Encodable {
        let host: String
        let port: Int
        let display: String
        let printCommand: String
    }

    private struct FoundServerSnapshot: Encodable {
        let kind: String
        let name: String
        let running: Bool
        let version: String?
        let checked: Bool
        let alreadyOn: Bool
    }

    private struct MissingServerSnapshot: Encodable {
        let kind: String
        let note: String?
    }

    private struct FailureSnapshot: Encodable {
        let summary: String
        let message: String
        let signInURL: String?
    }
}
