import Foundation
import HeelerCore
import HeelerTransport

/// Settings › Overlay Networks: Tailscale networks the app joins itself
/// (BRIDGE.md, "Overlay networks").
extension HeelerBridge {
    func performOverlayCommand(_ command: String, _ data: Data, _ core: Core) async throws -> Data {
        let overlays = core.overlays
        switch command {
        case "overlay.add":
            let arguments = try BridgeWire.decode(OverlayForm.self, from: data)
            let network = TailscaleNetwork(
                id: UUID(), name: arguments.name ?? "", hostname: try Self.deviceName(arguments.hostname ?? ""),
                controlURL: try Self.controlURL(arguments.controlURL ?? ""))
            try overlays.add(network, authKey: arguments.authKey)
            return BridgeWire.encode(AddedNetwork(networkId: network.id.uuidString))
        case "overlay.update":
            let arguments = try BridgeWire.decode(OverlayForm.self, from: data)
            var network = try overlayNetwork(arguments.networkId, core)
            if let name = arguments.name { network.name = name }
            if let hostname = arguments.hostname { network.hostname = try Self.deviceName(hostname) }
            if let controlURL = arguments.controlURL { network.controlURL = try Self.controlURL(controlURL) }
            try overlays.update(network, authKey: arguments.authKey)
        case "overlay.remove":
            try await overlays.remove(try overlayNetwork(try reference(data), core).id)
        case "overlay.connect":
            let id = try overlayNetwork(try reference(data), core).id
            return BridgeWire.encode(Connected(online: await overlays.connect(id)))
        case "overlay.signIn":
            let id = try overlayNetwork(try reference(data), core).id
            return BridgeWire.encode(SignIn(url: await overlays.signIn(id)?.absoluteString))
        case "overlay.cancelConnect":
            overlays.cancelConnect(try overlayNetwork(try reference(data), core).id)
        case "overlay.disconnect":
            await overlays.disconnect(try overlayNetwork(try reference(data), core).id)
        case "overlay.signOut":
            await overlays.signOut(try overlayNetwork(try reference(data), core).id)
        case "overlay.refresh":
            let id = try BridgeWire.decode(OptionalReference.self, from: data).networkId
            await overlays.refresh(try id.map { try overlayNetwork($0, core).id })
        default:
            throw BridgeError.unknownCommand(command)
        }
        return done()
    }

    private func reference(_ data: Data) throws -> String {
        try BridgeWire.decode(Reference.self, from: data).networkId
    }

    func overlayNetwork(_ id: String, _ core: Core) throws -> TailscaleNetwork {
        guard let uuid = UUID(uuidString: id), let network = core.overlays.network(uuid) else {
            throw BridgeError.notFound("network \(id)")
        }
        return network
    }

    private static func deviceName(_ text: String) throws -> String {
        let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { throw BridgeError.badArguments("a device name") }
        return trimmed
    }

    private static func controlURL(_ text: String) throws -> URL? {
        guard let url = TailscaleNetwork.controlURL(from: text) else {
            throw BridgeError.badArguments("Enter an https URL, such as https://headscale.example.com.")
        }
        return url
    }

    // MARK: Snapshot

    func overlaysSnapshot(_ core: Core) -> Data {
        let overlays = core.overlays
        let hosts = core.hostStore.hosts
        let networks = overlays.networks.map { network in
            BridgeOverlayRow(network: network, overlays: overlays, hosts: hosts).snapshot
        }
        return BridgeWire.encode(Event(type: "overlays", body: OverlaysSnapshot(networks: networks)))
    }

    // MARK: Wire types

    private struct OverlayForm: Decodable {
        let networkId: String
        let name: String?
        let hostname: String?
        let controlURL: String?
        let authKey: String?

        private enum CodingKeys: String, CodingKey { case networkId, name, hostname, controlURL, authKey }

        init(from decoder: any Decoder) throws {
            let container = try decoder.container(keyedBy: CodingKeys.self)
            networkId = try container.decodeIfPresent(String.self, forKey: .networkId) ?? ""
            name = try container.decodeIfPresent(String.self, forKey: .name)
            hostname = try container.decodeIfPresent(String.self, forKey: .hostname)
            controlURL = try container.decodeIfPresent(String.self, forKey: .controlURL)
            authKey = try container.decodeIfPresent(String.self, forKey: .authKey)
        }
    }

    private struct Reference: Decodable {
        let networkId: String
    }

    private struct OptionalReference: Decodable {
        let networkId: String?
    }

    private struct AddedNetwork: Encodable {
        let networkId: String
    }

    private struct Connected: Encodable {
        let online: Bool
    }

    private struct SignIn: Encodable {
        let url: String?
    }

    private struct OverlaysSnapshot: Encodable {
        let networks: [BridgeOverlayRow.Snapshot]
    }
}

/// One Tailscale network as Settings › Overlay Networks shows it: the iOS
/// list row and detail card (Sources/Heeler/Settings/OverlayNetworksSettingsView.swift
/// and OverlayNetworkDetailView.swift), whose wording is ported here so the
/// Android screens only draw it.
@MainActor
struct BridgeOverlayRow {
    let network: TailscaleNetwork
    let status: OverlayNodeStatus
    let failure: TransportError?
    let details: OverlayNodeDetails
    let signedOut: Bool
    let needsSignIn: Bool
    let connecting: Bool
    let signingOut: Bool
    let signOutFailure: TransportError?
    let hasAuthKey: Bool
    let hosts: [Host]

    init(network: TailscaleNetwork, overlays: TailscaleNetworks, hosts: [Host]) {
        let id = network.id
        self.network = network
        status = overlays.statuses[id] ?? .stopped
        failure = overlays.connectFailures[id]
        details = overlays.details[id] ?? OverlayNodeDetails()
        signedOut = overlays.signedOut.contains(id)
        needsSignIn = overlays.needsSignIn(network)
        connecting = overlays.connecting.contains(id)
        signingOut = overlays.signingOut.contains(id)
        signOutFailure = overlays.signOutFailures[id]
        hasAuthKey = overlays.savedAuthKeys.contains(id)
        self.hosts = hosts
    }

    enum Tone: String { case ok, attention, failed, idle, busy }

    var isOnline: Bool {
        if case .online = status { true } else { false }
    }

    var isAwaitingApproval: Bool {
        if case .waiting = status { true } else { false }
    }

    /// The trailing control: iOS's `OverlayNetworkStore.control(for:)`.
    var control: String {
        if signingOut { return "signingOut" }
        if connecting { return "connecting" }
        if needsSignIn { return "signIn" }
        return "toggle"
    }

    /// The switch reads on while the node runs in any state.
    var isOn: Bool {
        switch status {
        case .starting, .needsLogin, .waiting, .online: true
        case .stopped, .failed: false
        }
    }

    var headline: (title: String, subtitle: String?, row: String) {
        if signingOut {
            let title = String(localized: "Signing out…")
            return (title, String(localized: "Leaving the tailnet"), title)
        }
        if connecting || status == .starting {
            let title = String(localized: "Connecting…")
            return (title, String(localized: "Joining as \(network.hostname)"), title)
        }
        if isAwaitingApproval {
            let title = String(localized: "Waiting for approval")
            return (title, String(localized: "An admin must approve \(network.hostname) before it joins."), title)
        }
        if needsSignIn, signedOut {
            return (
                String(localized: "Signed out"),
                String(localized: "Hosts on \(network.displayName) stay disconnected until you sign in again."),
                summary)
        }
        if needsSignIn {
            let server = network.controlURL?.host ?? "Tailscale"
            return (
                String(localized: "Sign in to \(server)"),
                String(localized: "Use the account your Host is signed in with."),
                summary)
        }
        var subtitle = explanation ?? peerCount
        if subtitle == nil, status == .stopped, failure == nil {
            subtitle = String(localized: "Connects when a Host needs it.")
        }
        return (summary, subtitle, shortPeerCount.map { "\(summary) · \($0)" } ?? summary)
    }

    var summary: String {
        if let failure {
            guard case .overlayFailed(_, let reason) = failure else { return String(localized: "Failed") }
            switch reason {
            case .notConfigured: return String(localized: "Removed")
            case .catalogUnreadable: return String(localized: "Unreadable")
            case .misconfigured: return String(localized: "Misconfigured")
            case .loginRequired: return String(localized: "Needs sign-in")
            case .signedOut: return String(localized: "Signed out")
            case .notReady: return String(localized: "Not ready")
            case .startFailed: return String(localized: "Failed")
            case .unreachable, .invalidDestination: return String(localized: "Unreachable")
            case .timedOut: return String(localized: "Timed out")
            }
        }
        switch status {
        case .stopped:
            if signedOut { return String(localized: "Signed out") }
            return needsSignIn ? String(localized: "Not signed in") : String(localized: "Not connected")
        case .starting: return String(localized: "Connecting…")
        case .needsLogin: return String(localized: "Needs sign-in")
        case .waiting: return String(localized: "Waiting to join")
        case .online: return String(localized: "Connected")
        case .failed: return String(localized: "Failed")
        }
    }

    var explanation: String? {
        if case .overlayFailed(_, let reason)? = failure {
            switch reason {
            case .loginRequired: return String(localized: "Sign in to add this device to the tailnet.")
            case .signedOut: return String(localized: "Sign in to add this device to the tailnet again.")
            case .notReady(let detail):
                return String(localized: "\(detail.asSentence) If an admin must approve this device, authorize it in the network's admin console.")
            case .misconfigured(let detail): return String(localized: "\(detail.asSentence) Edit the network to fix it.")
            case .startFailed(let detail): return String(localized: "\(detail.asSentence) Check the network's settings.")
            case .unreachable(let detail), .invalidDestination(let detail): return detail
            case .timedOut: return String(localized: "The network did not answer in time.")
            case .notConfigured, .catalogUnreadable: return nil
            }
        }
        switch status {
        case .failed(let detail), .waiting(let detail): return detail.asSentence
        default: return nil
        }
    }

    var peers: [OverlayPeer] { details.peers ?? [] }

    var peerCount: String? {
        guard isOnline else { return nil }
        let total = peers.count
        guard total > 0 else { return String(localized: "No other machines yet") }
        guard peers.contains(where: { $0.isOnline != nil }) else {
            return total == 1 ? String(localized: "1 machine") : String(localized: "\(total) machines")
        }
        let online = peers.filter { $0.isOnline == true }.count
        return total == 1
            ? String(localized: "\(online) of 1 machine online")
            : String(localized: "\(online) of \(total) machines online")
    }

    var shortPeerCount: String? {
        guard isOnline, !peers.isEmpty else { return nil }
        return String(localized: "\(peers.filter { $0.isOnline == true }.count) of \(peers.count) online")
    }

    var badge: (symbol: String, tone: Tone) {
        if isAwaitingApproval { return ("hourglass", .attention) }
        if let failure {
            switch failure {
            case .overlayFailed(_, .loginRequired), .overlayFailed(_, .signedOut): return ("person.fill", .attention)
            case .overlayFailed(_, .notReady): return ("hourglass", .attention)
            default: return ("exclamationmark", .failed)
            }
        }
        switch status {
        case .stopped, .starting:
            let symbol = needsSignIn || signedOut ? "person.fill" : "pause.fill"
            if status == .starting { return (symbol, .busy) }
            return (symbol, needsSignIn || signedOut ? .attention : .idle)
        case .needsLogin: return ("person.fill", .attention)
        case .waiting: return ("hourglass", .attention)
        case .online: return ("checkmark", .ok)
        case .failed: return ("exclamationmark", .failed)
        }
    }

    /// The detail card's footer, first match wins.
    var footer: String? {
        if let signOutFailure {
            return String(localized: "Heeler signed this device out and forgot its login, but could not reach the coordination server (\(signOutFailure.presentation.summary)). Remove the device in the tailnet's admin console if it is still listed.")
        }
        if control == "signIn" {
            return String(localized: "\(network.hostname) joins the tailnet as its own device. Its address and the tailnet's machines appear here afterwards.")
        }
        if connecting { return String(localized: "Hosts on this network wait for it.") }
        if isAwaitingApproval {
            guard let host = network.controlURL?.host else { return String(localized: "Heeler joins on its own once approved.") }
            return String(localized: "Heeler joins on its own once the device is approved on \(host).")
        }
        if badge.tone == .failed {
            return String(localized: "Turn the switch on to try again. If it keeps failing, check the internet connection, or the network's settings in Edit.")
        }
        return nil
    }

    var signInURL: String? {
        if case .needsLogin(let url) = status, network.acceptsLoginURL(url) { return url.absoluteString }
        return nil
    }

    /// The tailnet's machines, online first, then by name; each says which
    /// Host already reaches it through this network.
    var machines: [Snapshot.Machine] {
        guard isOnline else { return [] }
        let routed = hosts.flatMap { host in
            host.routes.filter { $0.overlayNetworkID == network.id }.map { (host.id, $0.address.lowercased()) }
        }
        let sorted = peers.sorted { lhs, rhs in
            let lhsUp = lhs.isOnline != false, rhsUp = rhs.isOnline != false
            if lhsUp != rhsUp { return lhsUp }
            return (lhs.name ?? lhs.id).lowercased() < (rhs.name ?? rhs.id).lowercased()
        }
        return sorted.map { peer in
            let names = Set((peer.addresses + [peer.name].compactMap(\.self)).map { $0.lowercased() })
            return Snapshot.Machine(
                id: peer.id, name: peer.name ?? peer.addresses.first ?? peer.id, addresses: peer.addresses,
                online: peer.isOnline,
                reachability: peer.isOnline == false
                    ? String(localized: "Offline")
                    : peer.isDirect.map { $0 ? String(localized: "Direct") : String(localized: "Relayed") },
                hostId: routed.first { names.contains($0.1) }?.0.uuidString)
        }
    }

    var snapshot: Snapshot {
        let headline = headline, badge = badge
        return Snapshot(
            networkId: network.id.uuidString, name: network.name, displayName: network.displayName,
            hostname: network.hostname, controlURL: network.controlURL?.absoluteString,
            hasAuthKey: hasAuthKey, state: state, signInURL: signInURL,
            addresses: isOnline ? details.addresses : [], deviceName: details.hostname, nodeId: details.nodeID,
            control: control, isOn: isOn, title: headline.title, subtitle: headline.subtitle,
            rowSummary: headline.row, symbol: badge.symbol, tone: badge.tone.rawValue, footer: footer,
            awaitingApproval: isAwaitingApproval, signedOut: signedOut, machines: machines)
    }

    private var state: String {
        switch status {
        case .stopped: "stopped"
        case .starting: "starting"
        case .needsLogin: "needsLogin"
        case .waiting: "waiting"
        case .online: "online"
        case .failed: "failed"
        }
    }

    struct Snapshot: Encodable, Equatable {
        struct Machine: Encodable, Equatable {
            let id: String
            let name: String
            let addresses: [String]
            let online: Bool?
            let reachability: String?
            let hostId: String?
        }

        let networkId: String
        let name: String
        let displayName: String
        let hostname: String
        let controlURL: String?
        let hasAuthKey: Bool
        let state: String
        let signInURL: String?
        let addresses: [String]
        let deviceName: String?
        let nodeId: String?
        let control: String
        let isOn: Bool
        let title: String
        let subtitle: String?
        let rowSummary: String
        let symbol: String
        let tone: String
        let footer: String?
        let awaitingApproval: Bool
        let signedOut: Bool
        let machines: [Machine]
    }
}
