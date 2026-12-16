import Foundation
import Observation
import HeelerCore
import HeelerDomain

/// What the lists' search fields hold. Not saved, as on iOS.
@MainActor @Observable final class BridgeListQueries {
    var agents = ""
    var terminals = ""
}

/// The Agents list as the iOS Agents tab lays it out (BRIDGE.md,
/// `agentList`): `ConsoleListPresentationStore` orders, filters, searches
/// and groups the agents; this sends its rows in order, flat, By Host or By
/// Workspace, and the filter's choices.
extension HeelerBridge {
    func agentListSnapshot(_ core: Core) -> Data {
        let console = core.console, list = core.agentList
        let hosts = core.hostStore.hosts.filter(\.serverKind.isConfirmed)
        let machines = HostMachine.grouped(hosts)
        let hostFilter = list.hostFilter
        let query = core.queries.agents.trimmingCharacters(in: .whitespacesAndNewlines)
        let listed = Set(console.agents.map(\.id))
        let slice = list.filteredAgentSlice(in: console, filteredHostIDs: hostFilter, searchQuery: query)
        var items: [AgentListItem] = []
        switch list.mode {
        case .flat:
            items = slice.filtered.filter { listed.contains($0.id) }.map { AgentListItem(agent: $0) }
        case .grouped:
            for section in list.sections(hosts: hosts, console: console, filteredHostIDs: hostFilter, searchQuery: query) {
                items.append(AgentListItem(header: ConsoleHostSectionHeaderPresentation(section: section), section: section))
                guard !section.isCollapsed else { continue }
                items += section.agents.filter { listed.contains($0.id) }.map { AgentListItem(agent: $0) }
            }
        case .byWorkspace:
            let cards = list.workspaceCardsWithVisibleIDs(
                hosts: hosts, console: console, filteredHostIDs: hostFilter, searchQuery: query
            ).cards
            for card in cards {
                items += card.rows.compactMap { placed in
                    if case .agent(let agent, _, _) = placed.row, !listed.contains(agent.id) { return nil }
                    return AgentListItem(placed, in: card, console)
                }
            }
        }
        let snapshot = AgentListSnapshot(
            mode: list.mode.rawValue,
            modes: ConsoleListPresentationMode.allCases.map { Mode(mode: $0.rawValue, title: $0.title) },
            filter: Filter(
                isFiltered: !hostFilter.isEmpty || !list.statusFilter.isEmpty,
                hosts: machines.count > 1
                    ? machines.compactMap { machine in
                        machine.servers.first.map {
                            Filter.HostChoice(hostId: $0.id.uuidString, name: machine.name, selected: machine.isSelected(by: hostFilter))
                        }
                    } : [],
                statuses: ConsoleAgentStatusFilter.allCases.map { status in
                    Filter.StatusChoice(
                        status: status.rawValue,
                        title: status.title(count: slice.searched.filter { ConsoleAgentStatusFilter($0.agent.status) == status }.count),
                        selected: list.statusFilter.contains(status))
                }),
            query: core.queries.agents,
            items: items,
            empty: items.isEmpty ? emptyState(slice, query: query, machines: machines, hostFilter: hostFilter, core) : nil,
            offersNew: hosts.offersNewItem(listsTerminals: false) { console.capabilities(for: $0) })
        return BridgeWire.encode(Event(type: "agentList", body: snapshot))
    }

    /// Why the list is empty, as ConsoleAgentsTabView says it.
    private func emptyState(
        _ slice: ConsoleListPresentationStore.FilteredAgentSlice, query: String, machines: [HostMachine],
        hostFilter: Set<Host.ID>, _ core: Core
    ) -> Empty {
        let statusFiltered = !core.agentList.statusFilter.isEmpty
        if !query.isEmpty {
            return statusFiltered
                ? Empty(
                    title: String(localized: "No Results for \u{201C}\(query)\u{201D}"),
                    message: String(localized: "The status filter is on."), action: "showAllStatuses",
                    actionTitle: String(localized: "Show All Statuses"))
                : Empty(
                    title: String(localized: "No Results for \u{201C}\(query)\u{201D}"),
                    message: String(localized: "Check the spelling or try a new search."))
        }
        if statusFiltered, !slice.hostFiltered.isEmpty {
            return Empty(
                title: String(localized: "No Matching Agents"), message: nil, action: "showAllStatuses",
                actionTitle: String(localized: "Show All"))
        }
        if !hostFilter.isEmpty {
            let selected = machines.filter { $0.isSelected(by: hostFilter) }
            let title = selected.count == 1
                ? String(localized: "No Agents on \(selected[0].name)") : String(localized: "No Agents on the Selected Hosts")
            return Empty(title: title, message: nil, action: "showAllHosts", actionTitle: String(localized: "Show All Hosts"))
        }
        return Empty(
            title: String(localized: "No Agents"), message: String(localized: "Agents detected on your Hosts appear here."),
            action: "newAgent", actionTitle: String(localized: "New Agent"))
    }

    func performListCommand(_ command: String, _ data: Data, _ core: Core) async throws -> Data {
        let list = core.agentList
        if try BridgeWire.decode(ListArgument.self, from: data).list == "terminals",
            ["list.mode", "list.search", "list.toggleSection"].contains(command)
        {
            return try performTerminalListCommand(command, data, core)
        }
        switch command {
        case "list.mode":
            let mode = try BridgeWire.decode(ModeArgument.self, from: data).mode
            guard let value = ConsoleListPresentationMode(rawValue: mode) else {
                throw BridgeError.badArguments("mode must be flat, grouped or byWorkspace")
            }
            list.select(value)
        case "list.search":
            core.queries.agents = try BridgeWire.decode(SearchArgument.self, from: data).query
        case "list.toggleHost":
            let hostID = try record(try BridgeWire.decode(HostArgument.self, from: data).hostId, core).id
            let machines = HostMachine.grouped(core.hostStore.hosts.filter(\.serverKind.isConfirmed))
            guard let machine = machines.first(where: { $0.contains(hostID) }) else { throw BridgeError.notFound("host \(hostID)") }
            list.toggleHostFilter(machine)
        case "list.clearHosts":
            list.clearHostFilter()
        case "list.toggleStatus":
            let status = try BridgeWire.decode(StatusArgument.self, from: data).status
            guard let value = ConsoleAgentStatusFilter(rawValue: status) else {
                throw BridgeError.badArguments("status must be blocked, working, done or idle")
            }
            list.toggleStatusFilter(value)
        case "list.clearStatuses":
            list.clearStatusFilter()
        case "list.toggleSection":
            // While a search runs every section stays open, as on iOS.
            guard core.queries.agents.trimmingCharacters(in: .whitespaces).isEmpty else { break }
            let arguments = try BridgeWire.decode(SectionArgument.self, from: data)
            let hostID = try record(arguments.hostId, core).id
            if let workspaceID = arguments.workspaceId {
                list.toggleWorkspace(ConsoleWorkspaceSection.ID(hostID: hostID, workspaceID: workspaceID))
            } else {
                let machine = HostMachine.grouped(core.hostStore.hosts.filter(\.serverKind.isConfirmed))
                    .first { $0.contains(hostID) }
                list.toggleCollapsed(machine?.servers.map(\.id) ?? [hostID])
            }
        default:
            throw BridgeError.unknownCommand(command)
        }
        return done()
    }

    // MARK: Wire types

    /// `agents` (the default) or `terminals`.
    private struct ListArgument: Decodable { let list: String? }
    private struct ModeArgument: Decodable { let mode: String }
    private struct SearchArgument: Decodable { let query: String }
    private struct HostArgument: Decodable { let hostId: String }
    private struct StatusArgument: Decodable { let status: String }
    private struct SectionArgument: Decodable {
        let hostId: String
        let workspaceId: String?
    }

    private struct AgentListSnapshot: Encodable {
        let mode: String
        let modes: [Mode]
        let filter: Filter
        let query: String
        let items: [AgentListItem]
        let empty: Empty?
        let offersNew: Bool
    }

    private struct Mode: Encodable {
        let mode: String
        let title: String
    }

    private struct Filter: Encodable {
        struct HostChoice: Encodable {
            let hostId: String
            let name: String
            let selected: Bool
        }

        struct StatusChoice: Encodable {
            let status: String
            let title: String
            let selected: Bool
        }

        let isFiltered: Bool
        let hosts: [HostChoice]
        let statuses: [StatusChoice]
    }

    private struct Empty: Encodable {
        let title: String
        let message: String?
        var action: String?
        var actionTitle: String?
    }
}

/// One row of the Agents list, in the order iOS draws them. `kind` says
/// which: `agent`, `host` (a By Host section's header), or a By Workspace
/// card's `header`, `summary` or `checkout`. Rows of one Workspace card
/// share `card`, the first and last carry `first` and `last`.
struct AgentListItem: Encodable {
    struct Pill: Encodable {
        let status: String
        let text: String
    }

    struct Heading: Encodable {
        let title: String
        let detail: String?
        let pending: Bool
        let symbol: String
        let prominent: Bool
    }

    struct CheckoutLine: Encodable {
        let symbol: String
        let title: String
        let detail: String?
        let statuses: [String]
    }

    let kind: String
    var hostId: String?
    var hostIds: [String]?
    var paneId: String?
    var workspaceId: String?
    /// The row's own card where it differs from the agent's `card` in
    /// `console` (By Workspace leaves the Workspace and the Host to the card).
    var row: BridgeAgentCard?
    var heading: Heading?
    var card: String?
    var first: Bool?
    var last: Bool?
    var rule: Bool?
    var title: String?
    var subtitle: String?
    var icon: String?
    var tone: String?
    var readiness: String?
    var collapsed: Bool?
    var count: Int?
    var pills: [Pill]?
    var statuses: [String]?
    var checkouts: [CheckoutLine]?

    @MainActor
    init(agent: ConsoleAgent) {
        kind = "agent"
        hostId = agent.hostID.uuidString
        paneId = agent.agent.paneID
    }

    /// A By Host section's header (ConsoleHostSectionHeaderView).
    @MainActor
    init(header: ConsoleHostSectionHeaderPresentation, section: ConsoleHostSection) {
        kind = "host"
        hostId = section.hostID.uuidString
        hostIds = section.hostIDs.map(\.uuidString)
        title = header.hostName
        icon = header.icon.rawValue
        tone = header.readiness.tone.wire
        readiness = header.readiness.tone == .connected ? nil : header.readiness.text
        collapsed = header.isCollapsed
        pills = header.showsStatusPills ? header.statusItems.map { Pill(status: $0.status.rawValue, text: $0.text) } : nil
    }

    /// A row of a By Workspace card (ConsoleAgentsTabView.workspaceCardRow).
    @MainActor
    init(_ placed: ConsoleWorkspaceCard.Placed, in card: ConsoleWorkspaceCard, _ console: ConsoleStore) {
        let primary = card.primary
        func checkoutTitle(_ section: ConsoleWorkspaceSection) -> ConsoleCheckoutTitle {
            let path = section.checkout?.checkoutPath
            return ConsoleCheckoutTitle(
                label: section.title, isMainCheckout: section.checkout?.isLinkedWorktree != true,
                branch: console.rowChanges.branch(at: path, for: section.agents)
                    ?? console.savedBranch(on: section.id.hostID, atCheckoutPath: path))
        }
        func symbol(_ section: ConsoleWorkspaceSection) -> String {
            section.checkout?.isLinkedWorktree == true ? "arrow.triangle.branch" : "book.closed"
        }
        switch placed.row {
        case .header:
            kind = "header"
            title = card.isRepository ? primary.checkout?.repoName ?? primary.title : primary.title
            subtitle = [primary.hostName, primary.pathText].compactMap { $0 }.joined(separator: " · ")
            count = card.agents.count
            collapsed = card.isCollapsed
        case .summary:
            kind = "summary"
            pills = ConsoleHostAgentStatusCounts(agents: card.agents).items.map { Pill(status: $0.status.rawValue, text: $0.text) }
            checkouts = card.isRepository
                ? card.checkouts.map { section in
                    let title = checkoutTitle(section)
                    return CheckoutLine(
                        symbol: symbol(section), title: title.title, detail: title.detail,
                        statuses: section.agents.map(\.agent.status.rawValue))
                } : []
        case .checkout(let section):
            kind = "checkout"
            let title = checkoutTitle(section)
            heading = Heading(title: title.title, detail: title.detail, pending: title.isPending, symbol: symbol(section), prominent: false)
            workspaceId = section.id.workspaceID
            count = section.agents.count
            collapsed = section.isCollapsed
            statuses = section.agents.map(\.agent.status.rawValue)
        case .agent(let agent, let section, let standsAlone):
            kind = "agent"
            paneId = agent.agent.paneID
            let showsHost = standsAlone && !card.isRepository
            let hidden = ConsoleWorkspaceCard.hiddenTokens(for: agent, checkoutPath: section.checkout?.checkoutPath, showsHost: showsHost)
            let presentation = AgentCardPresentation(agent: agent, layout: console.rowLayout(for: agent.hostID), hiding: hidden, leadsWithMark: true)
            if standsAlone {
                let title = card.isRepository ? checkoutTitle(section) : ConsoleCheckoutTitle(title: section.title)
                heading = Heading(
                    title: title.title, detail: title.detail, pending: title.isPending,
                    symbol: symbol(section),
                    prominent: !card.isRepository)
            }
            row = BridgeAgentCard(
                presentation: presentation, qualifier: nil, hostName: agent.hostName, status: agent.agent.status,
                changes: BridgeChangesBadge.parts(console.rowChanges.store(for: agent)),
                headingTakesTitle: standsAlone, showsHost: showsHost)
        }
        hostId = primary.id.hostID.uuidString
        if workspaceId == nil { workspaceId = primary.id.workspaceID }
        self.card = "\(primary.id.hostID.uuidString)/\(primary.id.workspaceID)"
        first = placed.isFirst
        last = placed.isLast
        rule = placed.rule == .full
    }
}
