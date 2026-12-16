import Foundation
import HeelerCore
import HeelerDomain

/// One Host on the Hosts list, as the iOS app reads it from its Servers:
/// `HostRowPresentation` (Sources/Heeler/Hosts/HostListView.swift) and
/// `HostMachineRowPresentation` (Sources/Heeler/Hosts/HostMachineRow.swift),
/// which live beside the iOS views and are ported here as they are. Any
/// connected Server proves the Host connected (ADR 0058); otherwise the
/// Server that most needs the user files the row.
struct BridgeHostRow: Equatable {
    enum Group: Int, CaseIterable {
        case cannotConnect, trying, connected, notConnected

        var wire: String {
            switch self {
            case .cannotConnect: "cannotConnect"
            case .trying: "trying"
            case .connected: "connected"
            case .notConnected: "notConnected"
            }
        }
    }

    struct Server: Equatable {
        let id: Host.ID
        let label: String
        let tone: HostConnectionTone
        let offersRetry: Bool
        let isDialing: Bool
    }

    let name: String
    let group: Group
    let tone: HostConnectionTone
    let detail: String
    let isProblem: Bool
    let trailing: String?
    let servers: [Server]

    /// `detail`, omitted when it would only repeat an unnamed Host's `name`.
    var subtitle: String? { detail == name ? nil : detail }

    init(
        machine: HostMachine,
        statuses: [Host.ID: EventsSessionStatus],
        standingFailures: [Host.ID: TransportError],
        latencies: [Host.ID: Duration],
        syncIssues: [Host.ID: String]
    ) {
        name = machine.name
        let rows = machine.servers.map { record in
            let status = statuses[record.id]
            let standingFailure = standingFailures[record.id]
            return (
                record: record,
                row: ServerRow(
                    host: record, status: status, standingFailure: standingFailure,
                    latency: latencies[record.id], syncIssue: syncIssues[record.id]),
                isServerFailure: (status?.failure ?? standingFailure)?.isServerFailure == true
            )
        }
        servers = rows.map { record, row, _ in
            Server(
                id: record.id, label: record.serverKey?.badgeLabel ?? record.serverKind.displayName,
                tone: row.tone, offersRetry: row.offersRetry, isDialing: row.isDialing)
        }
        let connectedRows = rows.filter { $0.row.group == .connected }
        let lead = (connectedRows.isEmpty ? rows : connectedRows).min { lhs, rhs in
            (lhs.row.group.rawValue, lhs.isServerFailure ? 1 : 0, lhs.row.tone == .connected ? 1 : 0)
                < (rhs.row.group.rawValue, rhs.isServerFailure ? 1 : 0, rhs.row.tone == .connected ? 1 : 0)
        }?.row
        guard let lead else {
            group = .notConnected
            tone = .paused
            detail = machine.connectionSummary
            isProblem = false
            trailing = nil
            return
        }
        group = lead.group
        tone = lead.tone
        isProblem = lead.isProblem
        if lead.group == .connected {
            detail = lead.tone == .connected ? machine.connectionSummary : lead.detail
            let measured = connectedRows.compactMap { latencies[$0.record.id] }
            trailing = measured.min().map(HostLatencyFormatting.formatted) ?? lead.trailing
        } else {
            detail = lead.detail
            trailing = nil
        }
    }

    /// How one Server that is on reads (iOS `HostRowPresentation`).
    private struct ServerRow {
        let group: Group
        let tone: HostConnectionTone
        let detail: String
        let isProblem: Bool
        let trailing: String?
        let offersRetry: Bool
        let isDialing: Bool

        init(
            host: Host, status: EventsSessionStatus?, standingFailure: TransportError?,
            latency: Duration?, syncIssue: String?
        ) {
            let problem = HostConnectionDetailPresentation(host: host, status: status, standingFailure: standingFailure)
            let chip = HostConnectionPresentation(status: status, standingFailure: standingFailure, latency: latency)
            let isOutOfSync = if case .connected = status { syncIssue != nil } else { false }
            tone = isOutOfSync ? .warning : problem?.tone ?? chip.tone
            isDialing = problem?.isDialing ?? false
            trailing = if case .connected = status { chip.title } else { nil }
            switch status {
            case .failed:
                group = .cannotConnect
                detail = problem?.summary ?? chip.title
                isProblem = true
                offersRetry = true
            case .connecting where problem != nil:
                group = .cannotConnect
                detail = problem?.summary ?? chip.title
                isProblem = false
                offersRetry = true
            case .reconnecting:
                group = .trying
                detail = [problem?.summary, problem?.attempt].compactMap { $0 }.joined(separator: " · ")
                isProblem = false
                offersRetry = false
            case .connecting, nil:
                group = .trying
                detail = chip.title
                isProblem = false
                offersRetry = false
            case .connected:
                group = .connected
                var address = host.connectionSummary
                if let endpoint = host.herdrEndpoint {
                    if !endpoint.session.isEmpty {
                        address += " · " + String(localized: "session \(endpoint.session)")
                    }
                } else if host.serverKind == .tmux {
                    if host.tmuxSocketName != TmuxSocketName.defaultName {
                        address += " · " + String(localized: "socket \(host.tmuxSocketName)")
                    }
                } else if case .namedSession(let session) = host.socketLocation {
                    address += " · " + String(localized: "session \(session)")
                }
                detail = isOutOfSync ? String(localized: "Sync issue") : address
                isProblem = false
                offersRetry = false
            case .suspended, .ended:
                group = .notConnected
                detail = chip.title
                isProblem = false
                offersRetry = false
            }
        }
    }
}

extension HostConnectionTone {
    var wire: String {
        switch self {
        case .connected: "connected"
        case .pending: "pending"
        case .paused: "paused"
        case .reconnecting: "reconnecting"
        case .warning: "warning"
        case .unavailable: "unavailable"
        }
    }
}
