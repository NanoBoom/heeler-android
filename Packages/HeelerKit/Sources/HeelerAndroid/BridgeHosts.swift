import Foundation
import HeelerCore
import HeelerTransport
import HeelerDomain

/// Hosts: the catalog and host keys (BRIDGE.md, "Hosts").
extension HeelerBridge {
    func performHostCommand(_ command: String, _ data: Data, _ core: Core) async throws -> Data {
        switch command {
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
        case "host.removal":
            // The Hosts list's Remove asks first, in HostRemovalStore's words.
            let host = try record(try BridgeWire.decode(HostReference.self, from: data).hostId, core)
            let members = core.hostStore.machine(containing: host.id)?.members.map(\.id) ?? [host.id]
            core.removals.requestRemoval(members, dependencies: core.removalDependencies)
            guard let request = core.removals.pendingRequest else {
                throw BridgeError(code: "refused", message: "the host is being removed already")
            }
            core.removals.cancelRemoval()
            return BridgeWire.encode(RemovalPrompt(
                confirmation: .init(title: request.title, message: request.message, button: request.actionTitle)))
        case "host.sort":
            let name = try BridgeWire.decode(SortChoice.self, from: data).order
            guard let order = HostSortOrder(rawValue: name) else { throw BridgeError.badArguments("no sort order \(name)") }
            core.hostStore.setSortOrder(order)
        case "host.listVisible":
            hostListVisible = try BridgeWire.decode(ListVisible.self, from: data).visible
            followHostList(core)
        case "host.seen":
            let host = try record(try BridgeWire.decode(HostReference.self, from: data).hostId, core)
            if let machine = core.hostStore.machine(containing: host.id) {
                HostServerDiscoveryStore.shared.markShown(on: machine.id)
            }
        case "host.setupGuide":
            let connected = try BridgeWire.decode(SetupGuideRequest.self, from: data).connected
            return BridgeWire.encode(BridgeSetupGuide.guide(connected: connected))
        default:
            throw BridgeError.unknownCommand(command)
        }
        return done()
    }

    func record(_ id: String, _ core: Core) throws -> Host {
        guard let uuid = UUID(uuidString: id), let host = core.hostStore.hosts.first(where: { $0.id == uuid }) else {
            throw BridgeError.notFound("host \(id)")
        }
        return host
    }

    // MARK: The Hosts list on screen

    /// While the Hosts list shows and the app is in front, as iOS's list
    /// does: read each connected Host's CPU, memory and disk every 10 s
    /// (`HostSystemMetricsStore`), and look once at each reached Host that is
    /// due for Servers that turned up since (`HostServerDiscoveryStore`).
    func followHostList(_ core: Core) {
        let shown = hostListVisible && isForeground
        core.metrics.setSampling(shown)
        serverLook?.cancel()
        serverLook = nil
        guard shown else { return }
        let hostStore = core.hostStore, statuses = core.console.hostStatuses
        let reached = hostStore.machines.filter { machine in
            machine.servers.contains { statuses[$0.id] == .connected }
        }
        serverLook = Task {
            let discoveries = HostServerDiscoveryStore.shared
            let scanner = HostServerScanner()
            for machine in reached where discoveries.isDue(machine.id) {
                guard !Task.isCancelled else { return }
                discoveries.noteAttempt(at: machine.id)
                if let scan = await scanner.look(at: machine.representative, asksToTrust: false) {
                    discoveries.note(scan, on: machine.id)
                }
            }
        }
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
        let readings = core.metrics.readings, discoveries = HostServerDiscoveryStore.shared
        let machines = core.hostStore.machines.map { machine in
            let row = BridgeHostRow(
                machine: machine, statuses: statuses, standingFailures: standingFailures,
                latencies: latencies, systemMetrics: readings, syncIssues: syncIssues)
            return MachineSnapshot(
                hostIds: machine.members.map(\.id.uuidString), name: row.name, icon: machine.icon.rawValue,
                group: row.group.wire, tone: row.tone.wire, subtitle: row.subtitle, isProblem: row.isProblem,
                trailing: row.trailing,
                servers: row.servers.map { server in
                    MachineSnapshot.Server(
                        hostId: server.id.uuidString, label: server.label, tone: server.tone.wire,
                        offersRetry: server.offersRetry, isDialing: server.isDialing)
                },
                chips: row.chips(unseen: discoveries.unseen(on: machine).map(\.key.badgeLabel)).map { chip in
                    MachineSnapshot.Chip(text: chip.text, tone: chip.tone?.wire, found: chip.isFound ? true : nil)
                },
                metrics: row.systemMetrics.map(BridgeMetricFigure.line).flatMap { $0.isEmpty ? nil : $0 }?.map { figure in
                    MachineSnapshot.Metric(symbol: figure.symbol, text: figure.text, level: figure.level, spoken: figure.spoken)
                })
        }
        // Sort Hosts, offered as iOS offers it: with more than one Host.
        let store = core.hostStore
        let sort = !store.isCatalogUnavailable && store.machines.count > 1
            ? SortSnapshot(
                order: store.sortOrder.rawValue,
                orders: HostSortOrder.allCases.map { SortSnapshot.Order(order: $0.rawValue, title: $0.title) })
            : nil
        return BridgeWire.encode(Event(type: "hosts", body: HostsSnapshot(hosts: hosts, machines: machines, sort: sort)))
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
    private func hostKeyIssue(_ host: Host, _ core: Core) -> (known: String?, presented: String)? {
        let failure: TransportError?
        switch core.console.hostStatuses[host.id] {
        case .failed(let error): failure = error
        case .reconnecting(_, _, let error): failure = error
        default: failure = core.console.hostStandingFailures[host.id]
        }
        guard let failure else { return nil }
        if case .hostKeyRejected(let presented) = failure {
            return (nil, presented.displayString)
        }
        guard let replacement = HostKeyReplacement.offered(by: failure, for: host), replacement.jumpHost == nil else {
            return nil
        }
        return (replacement.known.displayString, replacement.presented.displayString)
    }

    // MARK: Wire types

    private struct HostReference: Decodable {
        let hostId: String
    }

    private struct SetupGuideRequest: Decodable {
        let connected: Bool
    }

    private struct ListVisible: Decodable {
        let visible: Bool
    }

    private struct SortChoice: Decodable {
        let order: String
    }

    private struct RemovalPrompt: Encodable {
        struct Confirmation: Encodable {
            let title: String
            let message: String
            let button: String
        }

        let confirmation: Confirmation
    }

    private struct HostsSnapshot: Encodable {
        let hosts: [HostSnapshot]
        let machines: [MachineSnapshot]
        let sort: SortSnapshot?
    }

    private struct SortSnapshot: Encodable {
        struct Order: Encodable {
            let order: String
            let title: String
        }

        let order: String
        let orders: [Order]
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
        let chips: [Chip]
        let metrics: [Metric]?

        struct Chip: Encodable {
            let text: String
            let tone: String?
            let found: Bool?
        }

        struct Metric: Encodable {
            let symbol: String
            let text: String
            let level: String
            let spoken: String
        }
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
}
