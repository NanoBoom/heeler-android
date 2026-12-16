import Foundation
import Synchronization
import HeelerCore
import HeelerTransport

/// The app's running Tailscale nodes: at most one per network, created by the
/// first dial or Connect and shared by every Host that routes through the
/// network. The Android counterpart of the iOS app's `OverlayNetworkRuntime`,
/// for Tailscale only.
///
/// `TailscaleNetworks` publishes the catalog synchronously, so a Host can
/// dial before any actor hop. Each published network carries a revision; a
/// node built from an older one is stopped and replaced on its next use, and
/// its successor waits for that stop, so two tsnet servers never share a
/// state directory.
actor TailscaleRuntime: OverlayRouteResolver {
    /// One catalog entry as the store last saved it.
    struct Published: Sendable, Equatable {
        let network: TailscaleNetwork
        let authKey: String?
        /// Bumped when the settings or the auth key change, not on a rename.
        let revision: Int
        /// Signed out in Settings: Host dials leave the network alone until
        /// the next Connect, so a saved auth key never signs it back in unasked.
        var signedOut = false
    }

    private struct Entry {
        let node: TailscaleNode
        let published: Published
    }

    private let catalog = Mutex<[UUID: Published]>([:])
    private var nodes: [UUID: Entry] = [:]
    /// Stops in progress; the next node of the network waits for its own.
    private var stopping: [UUID: Task<Void, Never>] = [:]
    /// The app is in the background: nodes are suspended until a dial or
    /// the next foreground.
    private var isSuspended = false
    /// The network changed while suspended; nodes rebind when the app returns.
    private var networkChangedWhileSuspended = false
    private let stateRoot: URL
    private let native: any TailscaleNative

    /// `stateRoot` holds a directory per network (tsnet's keys and login).
    init(stateRoot: URL, native: any TailscaleNative) {
        self.stateRoot = stateRoot
        self.native = native
    }

    nonisolated func publish(_ networks: [Published]) {
        catalog.withLock { catalog in
            catalog = Dictionary(networks.map { ($0.network.id, $0) }, uniquingKeysWith: { _, latest in latest })
        }
    }

    /// The route a Host's first hop takes through `networkID`. It resolves the
    /// network when it dials, so a route to a removed network fails with
    /// `.notConfigured` instead of reaching a stale node.
    nonisolated func route(for networkID: UUID) -> OverlayRoute {
        let name = catalog.withLock { $0[networkID]?.network.displayName }
        return OverlayRoute(networkName: name ?? String(localized: "Overlay network")) { host, port, timeout in
            let stream = try await self.dial(networkID: networkID, host: host, port: port, timeout: timeout)
            return OverlayStream(descriptor: stream.descriptor, release: stream.release)
        }
    }

    // MARK: Operations

    /// One TCP stream to `host:port` on the network, bringing its node up
    /// first. Throws `TransportError`.
    func dial(networkID: UUID, host: String, port: UInt16, timeout: Duration) async throws -> OverlayDialedStream {
        let (entry, published) = try await node(for: networkID, connecting: false)
        do {
            return try await entry.dial(host: host, port: port, timeout: timeout)
        } catch {
            throw Self.transportError(error, published.network)
        }
    }

    /// Brings the network's node up without dialling anything: Settings'
    /// Connect, which also starts a signed-out network. Throws
    /// `TransportError`; `.overlayFailed(_, .loginRequired(url))` carries the
    /// sign-in link.
    func start(networkID: UUID, timeout: Duration) async throws {
        let (node, published) = try await node(for: networkID, connecting: true)
        do {
            try await node.start(timeout: timeout)
        } catch {
            throw Self.transportError(error, published.network)
        }
    }

    /// Stops the node; the next dial or Connect starts it again.
    func stop(networkID: UUID) async {
        guard let entry = nodes.removeValue(forKey: networkID) else { return }
        await retire(networkID, entry.node)
    }

    /// Signs this device out of the tailnet and forgets its node key. The
    /// store then publishes the network as signed out.
    func signOut(networkID: UUID, timeout: Duration) async throws {
        guard let published = catalog.withLock({ $0[networkID] }) else {
            throw TransportError.overlayFailed(network: String(localized: "Overlay network"), reason: .notConfigured)
        }
        let node = nodes.removeValue(forKey: networkID)?.node
            ?? TailscaleNode(configuration: configuration(published), native: native)
        await stopping[networkID]?.value
        do {
            try await node.logout(timeout: timeout)
        } catch {
            throw Self.transportError(error, published.network)
        }
    }

    /// Stops the network's node and deletes its state, for a removed network.
    func forget(networkID: UUID) async {
        await stop(networkID: networkID)
        await stopping[networkID]?.value
        try? FileManager.default.removeItem(at: stateDirectory(networkID))
    }

    func status(networkID: UUID) async -> OverlayNodeStatus {
        guard let entry = nodes[networkID] else { return .stopped }
        return await entry.node.status()
    }

    func details(networkID: UUID) async -> OverlayNodeDetails {
        guard let entry = nodes[networkID] else { return OverlayNodeDetails() }
        return await entry.node.details()
    }

    /// The app left the foreground: nodes stop sending keepalives until a dial
    /// wakes them, and a node that never came online stops. Nodes of
    /// `keeping` (a sign-in open in the browser) keep running: a new node
    /// would ask for a new login, and the one in the browser would be lost.
    func suspend(keeping: Set<UUID>) async {
        isSuspended = true
        for (id, entry) in nodes where !keeping.contains(id) { await entry.node.suspend() }
    }

    /// The app is back. Nodes wake on their next dial, or now when the
    /// network changed meanwhile, so they rebind to the new path.
    func resume() async {
        isSuspended = false
        guard networkChangedWhileSuspended else { return }
        networkChangedWhileSuspended = false
        await networkChanged(defaultInterface: NetworkPathChanges.currentDefaultInterface)
    }

    /// The device's network changed: running nodes rebind to the new path.
    func networkChanged(defaultInterface: String?) async {
        guard !isSuspended else {
            networkChangedWhileSuspended = true
            return
        }
        for entry in nodes.values {
            _ = await entry.node.wake(defaultInterface: defaultInterface, networkChanged: true)
        }
    }

    /// Stops the nodes of removed networks and of networks whose settings
    /// changed, at once instead of on their next use.
    func reconcile() async {
        let current = catalog.withLock { $0 }
        for (id, entry) in nodes where current[id]?.revision != entry.published.revision {
            nodes[id] = nil
            await retire(id, entry.node)
            if let published = current[id], Self.isNewLogin(from: entry.published, to: published) {
                try? FileManager.default.removeItem(at: stateDirectory(id))
            }
        }
    }

    // MARK: Nodes

    private func node(for networkID: UUID, connecting: Bool) async throws -> (TailscaleNode, Published) {
        guard let published = catalog.withLock({ $0[networkID] }) else {
            throw TransportError.overlayFailed(network: String(localized: "Overlay network"), reason: .notConfigured)
        }
        if !connecting, published.signedOut {
            throw TransportError.overlayFailed(network: published.network.displayName, reason: .signedOut)
        }
        if let entry = nodes[networkID] {
            if entry.published.revision == published.revision { return (entry.node, published) }
            nodes[networkID] = nil
            await retire(networkID, entry.node)
            if Self.isNewLogin(from: entry.published, to: published) {
                try? FileManager.default.removeItem(at: stateDirectory(networkID))
            }
        }
        await stopping[networkID]?.value
        if let entry = nodes[networkID] { return (entry.node, entry.published) }
        let node = TailscaleNode(configuration: configuration(published), native: native)
        nodes[networkID] = Entry(node: node, published: published)
        return (node, published)
    }

    private func retire(_ networkID: UUID, _ node: TailscaleNode) async {
        let previous = stopping[networkID]
        let task = Task {
            await previous?.value
            await node.stop()
        }
        stopping[networkID] = task
        await task.value
        if stopping[networkID] == task { stopping[networkID] = nil }
    }

    /// A login belongs to one coordination server and one auth key.
    private static func isNewLogin(from old: Published, to new: Published) -> Bool {
        old.network.controlURL != new.network.controlURL || old.authKey != new.authKey
    }

    private func configuration(_ published: Published) -> TailscaleConfiguration {
        TailscaleConfiguration(
            stateDirectory: stateDirectory(published.network.id),
            hostname: published.network.hostname,
            authKey: published.authKey,
            controlURL: published.network.controlURL)
    }

    private func stateDirectory(_ id: UUID) -> URL {
        stateRoot.appendingPathComponent(id.uuidString, isDirectory: true)
    }

    /// The iOS app's mapping (`TransportError(overlay:network:)` and
    /// `OverlayNetworkRuntime.transportError`).
    static func transportError(_ error: any Error, _ network: TailscaleNetwork) -> any Error {
        let name = network.displayName
        switch error {
        case let error as TransportError:
            return error
        case OverlayError.loginRequired(let url) where !network.acceptsLoginURL(url):
            return TransportError.overlayFailed(
                network: name,
                reason: .misconfigured(String(localized: "The coordination server sent a sign-in link that is not https")))
        case OverlayError.startFailed(let detail):
            return TransportError.overlayFailed(network: name, reason: .notReady(detail))
        case OverlayError.loginRequired(let url):
            return TransportError.overlayFailed(network: name, reason: .loginRequired(url))
        case OverlayError.dialFailed(let detail):
            return TransportError.overlayFailed(network: name, reason: .unreachable(detail))
        case OverlayError.timedOut:
            return TransportError.overlayFailed(network: name, reason: .timedOut)
        case OverlayError.cancelled, is CancellationError:
            return TransportError.cancelled
        case OverlayError.invalidConfiguration(let detail):
            return TransportError.overlayFailed(network: name, reason: .misconfigured(detail))
        case OverlayError.invalidDestination(let detail):
            return TransportError.overlayFailed(network: name, reason: .invalidDestination(detail))
        default:
            return error
        }
    }
}

/// libtailscale exists only in the Android build; elsewhere (macOS, the
/// Linux bridge tests) a node refuses to start.
struct UnavailableTailscaleNative: TailscaleNative {
    func createAndStart(_ configuration: TailscaleConfiguration) -> Result<Int32, OverlayError> {
        .failure(.startFailed("Tailscale is built into the Android app only."))
    }

    func close(_ handle: Int32) {}
    func status(_ handle: Int32) -> TailscaleStatus? { nil }
    func dial(_ handle: Int32, address: String) -> Result<Int32, OverlayError> {
        .failure(.dialFailed("Tailscale is built into the Android app only."))
    }

    func logout(_ configuration: TailscaleConfiguration, timeoutMilliseconds: Int32) -> Result<Void, OverlayError> {
        .success(())
    }
}
