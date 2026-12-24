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

        /// Lower ranks stay visible first when a Host has more Servers than
        /// the row shows.
        fileprivate var attentionRank: Int {
            switch tone {
            case .unavailable: 0
            case .warning, .reconnecting: 1
            case .pending: 2
            case .connected, .paused: 3
            }
        }
    }

    let name: String
    let group: Group
    let tone: HostConnectionTone
    let detail: String
    let isProblem: Bool
    let trailing: String?
    /// The CPU, memory and disk a connected Server last read.
    let systemMetrics: HostSystemMetrics?
    let servers: [Server]

    /// `detail`, omitted when it would only repeat an unnamed Host's `name`.
    var subtitle: String? { detail == name ? nil : detail }

    init(
        machine: HostMachine,
        statuses: [Host.ID: EventsSessionStatus],
        standingFailures: [Host.ID: TransportError],
        latencies: [Host.ID: Duration],
        systemMetrics: [Host.ID: HostSystemMetrics] = [:],
        syncIssues: [Host.ID: String]
    ) {
        name = machine.name
        let rows = machine.servers.map { record in
            let status = statuses[record.id]
            let standingFailure = standingFailures[record.id]
            if !HeelerBridge.isSupportedHost(record) {
                return (
                    record: record,
                    row: ServerRow(
                        group: .cannotConnect, tone: .unavailable,
                        detail: HeelerBridge.unsupportedHostMessage, isProblem: true,
                        trailing: nil, offersRetry: false, isDialing: false),
                    isServerFailure: true
                )
            }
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
            self.systemMetrics = nil
            return
        }
        group = lead.group
        tone = lead.tone
        isProblem = lead.isProblem
        if lead.group == .connected {
            detail = lead.tone == .connected ? machine.connectionSummary : lead.detail
            let measured = connectedRows.compactMap { latencies[$0.record.id] }
            trailing = measured.min().map(HostLatencyFormatting.formatted) ?? lead.trailing
            self.systemMetrics = connectedRows.lazy.compactMap { systemMetrics[$0.record.id] }.first
        } else {
            detail = lead.detail
            trailing = nil
            self.systemMetrics = nil
        }
    }

    /// The row's chips (iOS `HostServerChips`): a chip for each Server that
    /// is on, the ones that most need the user first when there are more than
    /// four, a muted one when none is on, and dashed ones for Servers found
    /// running since the user last looked (`unseen`, their labels).
    func chips(unseen: [String]) -> [Chip] {
        let serverLimit = 4, unseenLimit = 2
        var chips: [Chip] = []
        if servers.isEmpty {
            chips.append(Chip(text: String(localized: "No servers on"), tone: nil))
        }
        var visible = servers
        if servers.count > serverLimit {
            let indexed = Array(servers.enumerated())
            let kept = Set(
                indexed.sorted { ($0.element.attentionRank, $0.offset) < ($1.element.attentionRank, $1.offset) }
                    .prefix(serverLimit).map(\.offset))
            visible = indexed.filter { kept.contains($0.offset) }.map(\.element)
        }
        chips += visible.map { Chip(text: $0.label, tone: $0.tone) }
        if servers.count > serverLimit {
            chips.append(Chip(text: String(localized: "+\(servers.count - serverLimit) more"), tone: nil))
        }
        chips += unseen.prefix(unseenLimit).map { Chip(text: $0, tone: nil, isFound: true) }
        if unseen.count > unseenLimit {
            chips.append(Chip(text: String(localized: "\(unseen.count - unseenLimit) more"), tone: nil, isFound: true))
        }
        return chips
    }

    struct Chip: Equatable {
        let text: String
        /// Nil for a muted chip.
        let tone: HostConnectionTone?
        /// A Server found and off: dashed, with a plus.
        var isFound = false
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
            group: Group, tone: HostConnectionTone, detail: String, isProblem: Bool,
            trailing: String?, offersRetry: Bool, isDialing: Bool
        ) {
            self.group = group
            self.tone = tone
            self.detail = detail
            self.isProblem = isProblem
            self.trailing = trailing
            self.offersRetry = offersRetry
            self.isDialing = isDialing
        }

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

/// One figure of a Host's CPU, memory and disk line (iOS
/// `HostSystemMetricsLine`): the SF Symbol, the percentage, how loud it reads
/// (`high` from 80 %, `critical` from 90 %) and its spoken form.
struct BridgeMetricFigure: Equatable {
    let symbol: String
    let text: String
    let level: String
    let spoken: String

    static func line(_ metrics: HostSystemMetrics) -> [BridgeMetricFigure] {
        [
            metrics.cpu.map { figure("cpu", $0) { String(localized: "CPU \($0)") } },
            metrics.memory.map { figure("memorychip", $0) { String(localized: "Memory \($0)") } },
            metrics.disk.map { figure("internaldrive", $0) { String(localized: "Disk \($0)") } },
        ].compactMap(\.self)
    }

    private static func figure(_ symbol: String, _ usage: Double, phrase: (String) -> String) -> BridgeMetricFigure {
        let fraction = (min(max(usage, 0), 1) * 100).rounded() / 100
        let percent = fraction.formatted(.percent.precision(.fractionLength(0)))
        let level = fraction >= 0.9 ? "critical" : fraction >= 0.8 ? "high" : "normal"
        return BridgeMetricFigure(symbol: symbol, text: percent, level: level, spoken: phrase(percent))
    }
}
