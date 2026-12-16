import Foundation

// The Tailscale part of Packages/HeelerOverlay's node contract
// (OverlayNode.swift there), ported for the Android app, which embeds
// Tailscale only. TailscaleNode, TailscaleStatus and BlockingCall beside it
// are that package's, ported as they are.

/// A TCP stream to a tailnet peer, as one connected descriptor (libtailscale's
/// socketpair end). The receiver owns `descriptor` and calls `release` once
/// after closing it.
struct OverlayDialedStream: Sendable {
    let descriptor: Int32
    let release: @Sendable () -> Void
}

enum OverlayNodeStatus: Sendable, Equatable {
    case stopped
    case starting
    /// Interactive login: the user must open this URL.
    case needsLogin(URL)
    /// Running but not yet usable for a reason the user can act on outside
    /// the app: a tailnet admin has not approved this device.
    case waiting(String)
    /// Joined, with this node's own tailnet addresses.
    case online(addresses: [String])
    case failed(String)
}

enum OverlayError: Error, Sendable, Equatable {
    /// The node could not start or join (bad key, unreachable controller…).
    case startFailed(String)
    /// The node needs an interactive login before it can come online.
    case loginRequired(URL)
    /// The node is up, but the peer did not accept the connection.
    case dialFailed(String)
    case timedOut
    case cancelled
    /// The configuration is incomplete or malformed.
    case invalidConfiguration(String)
    /// The dial names a host or port this network never reaches.
    case invalidDestination(String)
}

/// A point-in-time view of a node for display; empty while it is stopped.
struct OverlayNodeDetails: Sendable, Equatable {
    /// Tailscale's stable node ID.
    var nodeID: String?
    /// This device's MagicDNS name, once the network map names it.
    var hostname: String?
    var addresses: [String]
    var peers: [OverlayPeer]?

    init(nodeID: String? = nil, hostname: String? = nil, addresses: [String] = [], peers: [OverlayPeer]? = nil) {
        self.nodeID = nodeID
        self.hostname = hostname
        self.addresses = addresses
        self.peers = peers
    }
}

struct OverlayPeer: Sendable, Equatable, Identifiable {
    var id: String
    var name: String?
    var addresses: [String]
    var isOnline: Bool?
    /// Whether traffic reaches this peer directly rather than via a relay.
    var isDirect: Bool?
    var latency: Duration?

    init(
        id: String, name: String? = nil, addresses: [String] = [], isOnline: Bool? = nil, isDirect: Bool? = nil,
        latency: Duration? = nil
    ) {
        self.id = id
        self.name = name
        self.addresses = addresses
        self.isOnline = isOnline
        self.isDirect = isDirect
        self.latency = latency
    }
}

struct TailscaleConfiguration: Sendable, Equatable {
    /// Private, persistent per-network directory for tsnet state.
    var stateDirectory: URL
    /// This device's machine name on the tailnet.
    var hostname: String
    /// Optional auth key; without one the node reports `.needsLogin`.
    var authKey: String?
    /// Custom coordination server (Headscale); nil uses Tailscale's.
    var controlURL: URL?
}
