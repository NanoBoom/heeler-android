import Foundation
import HeelerCore

/// iOS's `HostRouteFields`: the sections that edit one route (its address
/// and port, an optional Jump Host, the network it goes through), in their
/// words, and the route's row in a Host form's Routes list
/// (`HostRouteRow`). Edit Host's route pages and Add Host's More Options
/// share them. Android's only overlay is Tailscale, so tailcat's rows and
/// ZeroTier's footers never show.
@MainActor
enum BridgeRouteFields {
    /// A text field's value and its placeholder.
    struct Field: Encodable {
        let value: String
        let placeholder: String
    }

    struct Snapshot: Encodable {
        /// The Network section comes first, as on iOS once there is a network to choose.
        let networkLeads: Bool
        let address: Address
        let jump: Jump
        let network: Network

        struct Address: Encodable {
            let header: String
            let address: Field
            let port: Field
            let findLocal: String
        }

        struct Jump: Encodable {
            let header: String
            let address: Field
            let port: Field?
            let user: Field?
            let footer: String
        }

        struct Network: Encodable {
            let header: String
            let title: String
            /// `""` for Direct, else the network's ID.
            let selected: String
            let choices: [Choice]
            let peer: Peer?
            let addNetwork: String
            let footer: String
        }

        struct Choice: Encodable {
            let network: String
            let title: String
        }

        /// The row under the picker: "Choose from Tailnet…", or, once the
        /// first hop is a peer's, that peer by name like a picker's value.
        struct Peer: Encodable {
            let title: String?
            let label: String?
            let value: String?
        }
    }

    static func snapshot(_ route: HostRouteDraft, authMethod: Host.AuthMethod, _ core: HeelerBridge.Core) -> Snapshot {
        let networks = core.overlays.networks
        let selected = route.overlayNetworkID.flatMap { core.overlays.network($0) }
        let selectionIsMissing = route.overlayNetworkID != nil && selected == nil
        var choices = [Snapshot.Choice(network: "", title: String(localized: "Direct"))]
        choices += networks.map { .init(network: $0.id.uuidString, title: "\($0.displayName) (Tailscale)") }
        if selectionIsMissing, let id = route.overlayNetworkID {
            choices.append(.init(network: id.uuidString, title: String(localized: "Unavailable network")))
        }
        return Snapshot(
            networkLeads: !networks.isEmpty || route.overlayNetworkID != nil,
            address: .init(
                header: String(localized: "Address"),
                address: .init(value: route.address, placeholder: String(localized: "Address")),
                port: .init(value: route.port, placeholder: String(localized: "Port")),
                findLocal: String(localized: "Find on Local Network")),
            jump: .init(
                header: String(localized: "Jump Host"),
                address: .init(value: route.jumpAddress, placeholder: String(localized: "Jump Host address (optional)")),
                port: route.usesJumpHost ? .init(value: route.jumpPort, placeholder: String(localized: "Jump Host port")) : nil,
                user: route.usesJumpHost
                    ? .init(value: route.jumpUsername, placeholder: String(localized: "Jump Host user (blank = same as Host)")) : nil,
                footer: route.usesJumpHost
                    ? jumpHostFooter(authMethod) : String(localized: "Leave blank to connect to the Host directly.")),
            network: .init(
                header: String(localized: "Network"), title: String(localized: "Network"),
                selected: route.overlayNetworkID?.uuidString ?? "", choices: choices,
                peer: selected.map { peerRow(route, on: $0, core) },
                addNetwork: String(localized: "Add Overlay Network…"),
                footer: networkFooter(route, hasNetworks: !networks.isEmpty, selectionIsMissing: selectionIsMissing)))
    }

    /// Sets one of the route's fields, as its page's controls do.
    static func set(
        _ field: String, _ value: String, on route: inout HostRouteDraft, network: (String) throws -> UUID
    ) throws {
        switch field {
        case "address": route.address = value
        case "port": route.port = value
        case "jumpAddress": route.jumpAddress = value
        case "jumpPort": route.jumpPort = value
        case "jumpUser": route.jumpUsername = value
        case "network": route.overlayNetworkID = value.isEmpty ? nil : try network(value)
        default: throw BridgeError.badArguments("no route field \(field)")
        }
    }

    /// `direct`, `overlay` or `jumpHost`: the row's icon and tint (`HostRouteKind`).
    static func kind(_ route: HostRouteDraft) -> String {
        route.overlayNetworkID != nil ? "overlay" : route.usesJumpHost ? "jumpHost" : "direct"
    }

    static func title(_ route: HostRouteDraft) -> String {
        let address = route.address.trimmingCharacters(in: .whitespaces)
        guard !address.isEmpty else { return String(localized: "No address") }
        return route.port == "22" ? address : "\(address):\(route.port)"
    }

    static func subtitle(_ route: HostRouteDraft, _ core: HeelerBridge.Core) -> String {
        var parts: [String] = []
        if let networkID = route.overlayNetworkID {
            parts.append(core.overlays.network(networkID)?.displayName ?? String(localized: "Unavailable network"))
        }
        if route.usesJumpHost {
            parts.append(String(localized: "via \(route.jumpAddress.trimmingCharacters(in: .whitespaces))"))
        }
        return parts.isEmpty ? String(localized: "Direct") : parts.joined(separator: " · ")
    }

    private static func peerRow(_ route: HostRouteDraft, on network: TailscaleNetwork, _ core: HeelerBridge.Core) -> Snapshot.Peer {
        let candidates = OverlayPeerList.candidates(from: core.overlays.details[network.id]?.peers ?? [])
        guard let chosen = OverlayPeerList.chosen(among: candidates, address: route.overlayPeerAddress) else {
            return .init(title: String(localized: "Choose from Tailnet…"), label: nil, value: nil)
        }
        return .init(title: nil, label: String(localized: "Machine"), value: chosen.displayName)
    }

    private static func jumpHostFooter(_ authMethod: Host.AuthMethod) -> String {
        let credentialRequirement =
            switch authMethod {
            case .deviceKey:
                String(localized: "Both machines must authorize the Device Key.")
            case .rsaKey:
                String(localized: "Both machines must authorize the RSA Key.")
            case .password:
                String(localized: "Both machines must accept the same password; separate passwords are not supported.")
            }
        return String(localized: "The Host's Address and Port are resolved from the Jump Host, usually through a loopback-only reverse tunnel. \(credentialRequirement) You confirm each machine's host key fingerprint independently on first connect.")
    }

    private static func networkFooter(_ route: HostRouteDraft, hasNetworks: Bool, selectionIsMissing: Bool) -> String {
        if selectionIsMissing {
            return String(localized: "This route's overlay network was removed. Choose another network or Direct.")
        }
        guard route.overlayNetworkID != nil else {
            return hasNetworks
                ? String(localized: "Direct uses this device's own network connection.")
                // iOS lists ZeroTier, EasyTier and tailcat too, which Android does not have.
                : String(localized: "Direct uses this device's own network connection. Add a Tailscale network above to reach Hosts outside your local network.")
        }
        return route.usesJumpHost
            ? String(localized: "Heeler reaches the Jump Host through this network without turning on a VPN.")
            : String(localized: "Heeler reaches this Host through this network without turning on a VPN.")
    }
}
