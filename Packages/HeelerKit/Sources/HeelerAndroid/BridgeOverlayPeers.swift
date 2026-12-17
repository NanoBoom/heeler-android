import Foundation
import Observation
import HeelerCore

// "Choose from Tailnet…" (iOS's OverlayPeerPickerView and OverlayPeerChoice):
// a route's first hop picked from its network's peers instead of typed.
// Ported for Tailscale, Android's one overlay: every peer reports its
// addresses and machine name.

/// One peer offered as a Host (or Jump Host) address.
struct OverlayPeerCandidate: Identifiable, Equatable, Sendable {
    /// How a picked peer is addressed.
    enum AddressStyle: String, CaseIterable, Sendable {
        /// The peer's tailnet IPv4 (100.x).
        case ipAddress
        /// The machine name, resolved through MagicDNS.
        case machineName

        var title: String {
            switch self {
            case .ipAddress: String(localized: "IP Address")
            case .machineName: String(localized: "Machine Name")
            }
        }
    }

    let id: String
    /// The peer's name on the network, or its id when it reports none.
    let displayName: String
    let name: String?
    /// Tailnet addresses, IPv4 first, without any prefix length.
    let addresses: [String]
    let peer: OverlayPeer

    init(peer: OverlayPeer) {
        self.peer = peer
        id = peer.id
        let trimmed = peer.name?.trimmingCharacters(in: .whitespaces)
        name = trimmed.flatMap { $0.isEmpty ? nil : $0 }
        displayName = name ?? peer.id
        let bare = peer.addresses.compactMap { address -> String? in
            let host = address.trimmingCharacters(in: .whitespaces).split(separator: "/", maxSplits: 1).first.map(String.init) ?? ""
            return host.isEmpty ? nil : host
        }
        addresses = bare.filter { !$0.contains(":") } + bare.filter { $0.contains(":") }
    }

    var isOffline: Bool { peer.isOnline == false }

    func address(_ style: AddressStyle) -> String? {
        let ipv4 = addresses.first { !$0.contains(":") }
        switch style {
        case .machineName: return name ?? ipv4 ?? addresses.first
        case .ipAddress: return ipv4 ?? addresses.first
        }
    }
}

/// The picker's peers: which can be a Host, their order, and search.
enum OverlayPeerList {
    /// Peers with an address, online (or unknown) before offline, then by name.
    static func candidates(from peers: [OverlayPeer]) -> [OverlayPeerCandidate] {
        peers.map(OverlayPeerCandidate.init).filter { !$0.addresses.isEmpty }.sorted { lhs, rhs in
            if lhs.isOffline != rhs.isOffline { return !lhs.isOffline }
            let order = lhs.displayName.localizedStandardCompare(rhs.displayName)
            if order != .orderedSame { return order == .orderedAscending }
            return lhs.id < rhs.id
        }
    }

    /// The peer `address` already dials.
    static func chosen(among candidates: [OverlayPeerCandidate], address: String) -> OverlayPeerCandidate? {
        candidates.first { style(dialing: address, $0) != nil }
    }

    /// How `address` reaches `candidate`: one of its addresses, or its
    /// machine name, bare or as a MagicDNS name; nil when it is neither.
    static func style(dialing address: String, _ candidate: OverlayPeerCandidate) -> OverlayPeerCandidate.AddressStyle? {
        let firstHop = normalized(address)
        guard !firstHop.isEmpty else { return nil }
        if candidate.addresses.map(normalized).contains(firstHop) { return .ipAddress }
        guard let name = candidate.name.map(normalized), !name.isEmpty else { return nil }
        return firstHop == name || firstHop.hasPrefix(name + ".") ? .machineName : nil
    }

    /// The Host already reached at `candidate` over `networkID`.
    static func host(for candidate: OverlayPeerCandidate, networkID: UUID, among hosts: [Host]) -> Host? {
        hosts.first { host in
            host.routes.contains { $0.overlayNetworkID == networkID && style(dialing: $0.firstHopAddress, candidate) != nil }
        }
    }

    /// Candidates whose name or any address contains `query`, ignoring case
    /// and diacritics; all of them for a blank query.
    static func filter(_ candidates: [OverlayPeerCandidate], query: String) -> [OverlayPeerCandidate] {
        let needle = query.trimmingCharacters(in: .whitespaces)
        guard !needle.isEmpty else { return candidates }
        return candidates.filter { candidate in
            ([candidate.displayName] + candidate.addresses).contains {
                $0.range(of: needle, options: [.caseInsensitive, .diacriticInsensitive]) != nil
            }
        }
    }

    /// Lowercased, without brackets, a prefix length, or a trailing dot.
    private static func normalized(_ address: String) -> String {
        var trimmed = address.trimmingCharacters(in: .whitespaces).lowercased()
        if trimmed.hasPrefix("["), trimmed.hasSuffix("]") { trimmed = String(trimmed.dropFirst().dropLast()) }
        trimmed = trimmed.split(separator: "/", maxSplits: 1).first.map(String.init) ?? ""
        return trimmed.hasSuffix(".") ? String(trimmed.dropLast()) : trimmed
    }
}

extension HostRouteDraft {
    /// The address a chosen peer fills: the network carries the first hop,
    /// which is the Jump Host when one is set (ADR 0021).
    var overlayPeerAddress: String {
        usesJumpHost ? jumpAddress : address
    }
}

extension HostDraft {
    /// Fills route `routeID`'s first hop from `candidate`, and a blank Host
    /// name with the peer's name when the peer is the Host itself.
    mutating func applyOverlayPeer(
        _ candidate: OverlayPeerCandidate, style: OverlayPeerCandidate.AddressStyle, toRoute routeID: HostRouteDraft.ID
    ) {
        guard let index = routes.firstIndex(where: { $0.id == routeID }), let address = candidate.address(style) else { return }
        if routes[index].usesJumpHost {
            routes[index].jumpAddress = address
        } else {
            routes[index].address = address
            if name.trimmingCharacters(in: .whitespaces).isEmpty, let peerName = candidate.name {
                name = peerName
            }
        }
    }
}

/// The open "Choose from Tailnet…" sheet: its network's peers, loaded once
/// the node is online, and what the user chose to fill in.
@MainActor
@Observable
final class BridgeOverlayPeerPicker {
    enum Phase: Equatable {
        case loading
        case loaded([OverlayPeerCandidate])
        case failed
        /// The user stopped waiting for the network to connect.
        case cancelled
    }

    let network: TailscaleNetwork
    let fillsJumpHost: Bool
    /// The address the form already holds; its peer is checked.
    let chosenAddress: String
    /// Hosts that may already reach a peer, which is then tagged Host.
    let otherHosts: [Host]
    @ObservationIgnored let onPick: @MainActor (OverlayPeerCandidate, OverlayPeerCandidate.AddressStyle) -> Void
    var phase = Phase.loading
    var style = OverlayPeerCandidate.AddressStyle.ipAddress
    var query = ""
    @ObservationIgnored var loading: Task<Void, Never>?

    init(
        network: TailscaleNetwork, route: HostRouteDraft, otherHosts: [Host],
        onPick: @escaping @MainActor (OverlayPeerCandidate, OverlayPeerCandidate.AddressStyle) -> Void
    ) {
        self.network = network
        fillsJumpHost = route.usesJumpHost
        chosenAddress = route.overlayPeerAddress
        self.otherHosts = otherHosts
        self.onPick = onPick
    }
}

/// The peer picker (BRIDGE.md, "Edit Host"): a sheet any route's page opens.
extension HeelerBridge {
    func openOverlayPeers(
        network: TailscaleNetwork, route: HostRouteDraft, otherHosts: [Host], _ core: Core,
        onPick: @escaping @MainActor (OverlayPeerCandidate, OverlayPeerCandidate.AddressStyle) -> Void
    ) {
        closeOverlayPeers()
        let picker = BridgeOverlayPeerPicker(network: network, route: route, otherHosts: otherHosts, onPick: onPick)
        overlayPeers = picker
        loadOverlayPeers(picker, core, opening: true)
    }

    func closeOverlayPeers() {
        overlayPeers?.loading?.cancel()
        overlayPeers = nil
    }

    /// Starts the node when it is not online, then reads its peers, as
    /// iOS's picker model does.
    private func loadOverlayPeers(_ picker: BridgeOverlayPeerPicker, _ core: Core, opening: Bool = false) {
        picker.loading?.cancel()
        if case .loaded = picker.phase {} else { picker.phase = .loading }
        let overlays = core.overlays, networkID = picker.network.id
        picker.loading = Task { [weak picker] in
            let online = await overlays.connect(networkID)
            guard let picker, !Task.isCancelled else { return }
            guard online else {
                picker.phase = overlays.connectFailures[networkID] == nil ? .cancelled : .failed
                return
            }
            let candidates = OverlayPeerList.candidates(from: overlays.details[networkID]?.peers ?? [])
            picker.phase = .loaded(candidates)
            // Open on the style the form's address already uses.
            if opening, let chosen = OverlayPeerList.chosen(among: candidates, address: picker.chosenAddress),
                let style = OverlayPeerList.style(dialing: picker.chosenAddress, chosen) {
                picker.style = style
            }
        }
    }

    func performOverlayPeersCommand(_ command: String, _ data: Data, _ core: Core) async throws -> Data {
        guard let picker = overlayPeers else {
            throw BridgeError(code: "refused", message: "no peer picker is open")
        }
        switch command {
        case "overlayPeers.query":
            picker.query = try BridgeWire.decode(PeerQuery.self, from: data).query
        case "overlayPeers.style":
            let name = try BridgeWire.decode(PeerStyle.self, from: data).style
            guard let style = OverlayPeerCandidate.AddressStyle(rawValue: name) else { throw BridgeError.badArguments("no style \(name)") }
            picker.style = style
        case "overlayPeers.pick":
            let peer = try BridgeWire.decode(PeerChoice.self, from: data).peer
            guard case .loaded(let candidates) = picker.phase, let candidate = candidates.first(where: { $0.id == peer }) else {
                throw BridgeError.notFound("peer \(peer)")
            }
            picker.onPick(candidate, picker.style)
            closeOverlayPeers()
        case "overlayPeers.retry":
            loadOverlayPeers(picker, core)
        case "overlayPeers.stop":
            picker.loading?.cancel()
            core.overlays.cancelConnect(picker.network.id)
            if picker.phase == .loading { picker.phase = .cancelled }
        case "overlayPeers.close":
            core.overlays.cancelConnect(picker.network.id)
            closeOverlayPeers()
        default:
            throw BridgeError.unknownCommand(command)
        }
        return done()
    }

    func overlayPeersSnapshot(_ core: Core) -> Data {
        BridgeWire.encode(Event(type: "overlayPeers", body: PeersSnapshot(sheet: overlayPeers.map { peerSheet($0, core) })))
    }

    private func peerSheet(_ picker: BridgeOverlayPeerPicker, _ core: Core) -> PeersSnapshot.Sheet {
        let network = picker.network
        var sheet = PeersSnapshot.Sheet(title: network.displayName, cancel: String(localized: "Cancel"), phase: "loading")
        switch picker.phase {
        case .loading:
            sheet.loading = .init(
                text: String(localized: "Connecting to \(network.displayName)…"), stop: String(localized: "Stop Connecting"))
        case .cancelled:
            sheet.phase = "cancelled"
            sheet.status = .init(
                title: String(localized: "Status"), value: String(localized: "Cancelled"), explanation: nil, signIn: nil,
                retry: String(localized: "Try Again"),
                footer: String(localized: "Heeler stopped waiting for \(network.displayName). Choose again to connect it, or type the address yourself."))
        case .failed:
            sheet.phase = "failed"
            let row = BridgeOverlayRow(network: network, overlays: core.overlays, hosts: core.hostStore.hosts)
            let loginURL = core.overlays.connectFailures[network.id]?.overlayLoginURL.flatMap {
                network.acceptsLoginURL($0) ? $0.absoluteString : nil
            } ?? row.signInURL
            sheet.status = .init(
                title: String(localized: "Status"), value: row.summary, explanation: row.explanation,
                signIn: loginURL.map { .init(title: String(localized: "Sign In"), url: $0) },
                retry: String(localized: "Try Again"),
                footer: String(localized: "Connect or fix \(network.displayName) in Settings › Overlay Networks, or type the address yourself."))
        case .loaded(let all):
            sheet.phase = "loaded"
            let chosen = OverlayPeerList.chosen(among: all, address: picker.chosenAddress)
            let shown = OverlayPeerList.filter(all, query: picker.query)
            sheet.styles = .init(
                title: String(localized: "Fill In"), selected: picker.style.rawValue,
                choices: OverlayPeerCandidate.AddressStyle.allCases.map { .init(style: $0.rawValue, title: $0.title) },
                footer: picker.style == .ipAddress
                    ? String(localized: "The IP address stays the same while the machine is in the tailnet.")
                    : String(localized: "The machine name is resolved through MagicDNS and follows the machine if its address changes."))
            sheet.header = picker.fillsJumpHost ? String(localized: "Choose the Jump Host") : String(localized: "Choose the Host")
            sheet.search = String(localized: "Name or address")
            sheet.empty = shown.isEmpty
                ? picker.query.isEmpty ? String(localized: "No peers with an address") : String(localized: "No matching peers")
                : nil
            sheet.peers = shown.map { candidate in
                let peer = candidate.peer
                let reachability =
                    peer.isOnline == false
                    ? String(localized: "Offline")
                    : peer.isDirect.map { $0 ? String(localized: "Direct") : String(localized: "Relayed") } ?? ""
                return .init(
                    peer: candidate.id, name: candidate.displayName, address: candidate.address(picker.style) ?? "",
                    reachability: reachability.isEmpty ? nil : reachability, online: peer.isOnline,
                    host: OverlayPeerList.host(for: candidate, networkID: network.id, among: picker.otherHosts) != nil
                        ? String(localized: "Host") : nil,
                    chosen: candidate.id == chosen?.id)
            }
        }
        return sheet
    }

    // MARK: Wire types

    private struct PeerQuery: Decodable {
        let query: String
    }

    private struct PeerStyle: Decodable {
        let style: String
    }

    private struct PeerChoice: Decodable {
        let peer: String
    }

    private struct PeersSnapshot: Encodable {
        let sheet: Sheet?

        struct Sheet: Encodable {
            let title: String
            let cancel: String
            /// `loading`, `loaded`, `failed` or `cancelled`.
            var phase: String
            var loading: Loading?
            var status: Status?
            var styles: Styles?
            var header: String?
            var search: String?
            var empty: String?
            var peers: [Peer]?
        }

        struct Loading: Encodable {
            let text: String
            let stop: String
        }

        struct Status: Encodable {
            let title: String
            let value: String
            let explanation: String?
            let signIn: SignIn?
            let retry: String
            let footer: String
        }

        struct SignIn: Encodable {
            let title: String
            let url: String
        }

        struct Styles: Encodable {
            let title: String
            let selected: String
            let choices: [Choice]
            let footer: String
        }

        struct Choice: Encodable {
            let style: String
            let title: String
        }

        struct Peer: Encodable {
            let peer: String
            let name: String
            let address: String
            let reachability: String?
            let online: Bool?
            let host: String?
            let chosen: Bool
        }
    }
}
