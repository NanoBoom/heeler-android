import Foundation
import Observation
import HeelerExtensionCore
import HeelerCore
import HeelerTransport

/// Settings › Overlay Networks on Android: the Tailscale networks and what
/// each is doing. The counterpart of the iOS app's `OverlayNetworkStore`,
/// Tailscale only. The catalog lives in UserDefaults under iOS's key and
/// format, the auth keys in the secret store under iOS's accounts; both are
/// published to the runtime, which runs the nodes.
@MainActor
@Observable
final class TailscaleNetworks {
    private static let knownLoginsKey = "overlayKnownTailscaleLogins"
    private static let signedOutKey = "overlaySignedOutTailscaleNetworks"

    private(set) var networks: [TailscaleNetwork] = []
    private(set) var statuses: [UUID: OverlayNodeStatus] = [:]
    private(set) var details: [UUID: OverlayNodeDetails] = [:]
    /// The last Connect's failure, shown until the next Connect.
    private(set) var connectFailures: [UUID: TransportError] = [:]
    private(set) var connecting: Set<UUID> = []
    private(set) var signingOut: Set<UUID> = []
    /// Sign Out could not reach the coordination server; the login is gone anyway.
    private(set) var signOutFailures: [UUID: TransportError] = [:]
    /// Signed out in Settings: Hosts leave these alone until the next Connect.
    private(set) var signedOut: Set<UUID> = []
    private(set) var savedAuthKeys: Set<UUID> = []
    /// Browser sign-ins in progress: connected again when the app returns.
    private(set) var pendingBrowserSignIns: Set<UUID> = []
    /// Networks that have been online on this device, so they hold a login.
    private(set) var knownLogins: Set<UUID> = []

    @ObservationIgnored let runtime: TailscaleRuntime
    @ObservationIgnored private let defaults: UserDefaults
    @ObservationIgnored private let secrets: any SecretStore
    @ObservationIgnored private var revisions: [UUID: Int] = [:]
    @ObservationIgnored private var connectAttempts: [UUID: Task<(any Error)?, Never>] = [:]

    init(defaults: UserDefaults, secrets: any SecretStore, runtime: TailscaleRuntime) {
        self.defaults = defaults
        self.secrets = secrets
        self.runtime = runtime
        if let data = defaults.data(forKey: TailscaleCatalog.defaultsKey),
            let catalog = try? JSONDecoder().decode(TailscaleCatalog.self, from: data) {
            networks = catalog.networks
        }
        knownLogins = Self.ids(defaults.stringArray(forKey: Self.knownLoginsKey))
        signedOut = Self.ids(defaults.stringArray(forKey: Self.signedOutKey))
        savedAuthKeys = Set(networks.filter { authKey(for: $0) != nil }.map(\.id))
        publish()
    }

    func network(_ id: UUID) -> TailscaleNetwork? {
        networks.first { $0.id == id }
    }

    // MARK: Catalog

    func add(_ network: TailscaleNetwork, authKey: String?) throws {
        try writeAuthKey(authKey, for: network)
        networks.append(network)
        saveCatalog()
        publish()
    }

    /// Saves edited settings; a nil or blank `authKey` keeps the saved one.
    /// A new coordination server or auth key is a new login, so the known
    /// login and the status go, and the running node is replaced.
    func update(_ network: TailscaleNetwork, authKey: String?) throws {
        guard let index = networks.firstIndex(where: { $0.id == network.id }) else {
            throw BridgeError.notFound("network \(network.id.uuidString)")
        }
        let previous = networks[index]
        let previousKey = self.authKey(for: previous)
        try writeAuthKey(authKey, for: network)
        let keyChanged = self.authKey(for: network) != previousKey
        let loginChanged = keyChanged || previous.controlURL != network.controlURL
        networks[index] = network
        if loginChanged {
            knownLogins.remove(network.id)
            statuses[network.id] = nil
            details[network.id] = nil
            connectFailures[network.id] = nil
        }
        if loginChanged || previous.hostname != network.hostname {
            revisions[network.id, default: 0] += 1
            cancelConnect(network.id)
        }
        saveCatalog()
        publish()
        Task { await runtime.reconcile() }
    }

    /// Removes the network, its auth key and its node's state. Hosts that
    /// route through it fail with "no longer exists" until edited.
    func remove(_ id: UUID) async throws {
        guard let network = network(id) else { throw BridgeError.notFound("network \(id.uuidString)") }
        cancelConnect(id)
        try secrets.removeSecret(account: network.authKeyAccount)
        networks.removeAll { $0.id == id }
        for set in [\TailscaleNetworks.knownLogins, \.signedOut, \.savedAuthKeys] {
            self[keyPath: set].remove(id)
        }
        statuses[id] = nil
        details[id] = nil
        connectFailures[id] = nil
        signOutFailures[id] = nil
        saveCatalog()
        publish()
        await runtime.forget(networkID: id)
    }

    // MARK: Connecting

    /// Brings the network up (Settings' switch and Sign In). Returns whether
    /// it came online; a failure is kept in `connectFailures`, a cancel is not.
    @discardableResult
    func connect(_ id: UUID, timeout: Duration = .seconds(30)) async -> Bool {
        guard let network = network(id) else { return false }
        connectAttempts.removeValue(forKey: id)?.cancel()
        if signedOut.remove(id) != nil {
            saveStates()
            publish()
        }
        connectFailures[id] = nil
        signOutFailures[id] = nil
        connecting.insert(id)
        let runtime = runtime
        let attempt = Task { () -> (any Error)? in
            do {
                try await runtime.start(networkID: id, timeout: timeout)
                return nil
            } catch {
                return error
            }
        }
        connectAttempts[id] = attempt
        let failure = await attempt.value
        // A newer Connect, a Cancel or an edit took over.
        guard connectAttempts[id] == attempt else { return false }
        connectAttempts[id] = nil
        connecting.remove(id)
        switch failure {
        case nil:
            await refresh(id)
            return true
        case TransportError.cancelled?, is CancellationError:
            return false
        case let error as TransportError:
            connectFailures[id] = error
        case let error?:
            connectFailures[id] = .overlayFailed(network: network.displayName, reason: .startFailed("\(error)"))
        }
        await refresh(id)
        return false
    }

    /// Connects, then returns the sign-in link to open in the browser, or nil
    /// when the network came online (an auth key) or failed otherwise.
    func signIn(_ id: UUID) async -> URL? {
        guard let network = network(id) else { return nil }
        pendingBrowserSignIns.remove(id)
        if await connect(id) { return nil }
        let candidate: URL?
        if case .needsLogin(let url) = statuses[id] {
            candidate = url
        } else {
            candidate = connectFailures[id]?.overlayLoginURL
        }
        guard let url = candidate, network.acceptsLoginURL(url) else { return nil }
        pendingBrowserSignIns.insert(id)
        return url
    }

    func cancelConnect(_ id: UUID) {
        connectAttempts.removeValue(forKey: id)?.cancel()
        connecting.remove(id)
        pendingBrowserSignIns.remove(id)
    }

    func disconnect(_ id: UUID) async {
        cancelConnect(id)
        connectFailures[id] = nil
        await runtime.stop(networkID: id)
        statuses[id] = .stopped
        details[id] = nil
    }

    /// Logs this device out of the tailnet and deletes its login. When the
    /// coordination server cannot be told, the login is deleted all the same
    /// and the failure kept for the detail screen.
    func signOut(_ id: UUID) async {
        guard network(id) != nil else { return }
        cancelConnect(id)
        knownLogins.remove(id)
        signingOut.insert(id)
        signOutFailures[id] = nil
        do {
            try await runtime.signOut(networkID: id, timeout: .seconds(15))
        } catch {
            signOutFailures[id] = error as? TransportError ?? .overlayFailed(
                network: network(id)?.displayName ?? "Tailscale", reason: .startFailed("\(error)"))
            await runtime.forget(networkID: id)
        }
        signingOut.remove(id)
        signedOut.insert(id)
        statuses[id] = .stopped
        details[id] = nil
        connectFailures[id] = nil
        saveStates()
        publish()
    }

    /// Reads what the nodes report now; Settings asks every 2 s while it shows.
    func refresh(_ only: UUID? = nil) async {
        for network in networks where only == nil || only == network.id {
            let id = network.id
            let status = await runtime.status(networkID: id)
            let details = await runtime.details(networkID: id)
            // A Connect in progress shows as connecting, not as its node's
            // first reading.
            guard self.network(id) != nil else { continue }
            if case .online = status {
                connectFailures[id] = nil
                pendingBrowserSignIns.remove(id)
                if knownLogins.insert(id).inserted { saveStates() }
            }
            if statuses[id] != status { statuses[id] = status }
            if self.details[id] != details { self.details[id] = details }
        }
    }

    // MARK: App life

    /// The app left the foreground. A network waiting for a sign-in in the
    /// browser keeps its node, so the login the browser completes reaches it.
    func suspend() async {
        await runtime.suspend(keeping: pendingBrowserSignIns)
    }

    /// The app is back: a browser sign-in whose node stopped meanwhile
    /// connects again, without opening the link a second time.
    func resume() async {
        await runtime.resume()
        for id in pendingBrowserSignIns where network(id) != nil && !signedOut.contains(id) {
            await refresh(id)
            if statuses[id] == .stopped { await connect(id) }
        }
    }

    func networkPathChanged(defaultInterface: String?) async {
        await runtime.networkChanged(defaultInterface: defaultInterface)
    }

    // MARK: Presentation inputs

    /// Whether the network needs the user to sign in (iOS's `needsSignIn`).
    func needsSignIn(_ network: TailscaleNetwork) -> Bool {
        let id = network.id
        if case .online = statuses[id] { return false }
        if case .needsLogin = statuses[id] { return true }
        if connectFailures[id]?.overlayLoginURL != nil { return true }
        if signedOut.contains(id) { return true }
        return !knownLogins.contains(id) && !savedAuthKeys.contains(id)
    }

    // MARK: Storage

    private func authKey(for network: TailscaleNetwork) -> String? {
        guard let data = try? secrets.read(account: network.authKeyAccount), !data.isEmpty else { return nil }
        return String(decoding: data, as: UTF8.self)
    }

    private func writeAuthKey(_ text: String?, for network: TailscaleNetwork) throws {
        guard let key = text?.trimmingCharacters(in: .whitespacesAndNewlines), !key.isEmpty else { return }
        try secrets.write(Data(key.utf8), account: network.authKeyAccount)
        savedAuthKeys.insert(network.id)
    }

    private func publish() {
        runtime.publish(networks.map { network in
            TailscaleRuntime.Published(
                network: network, authKey: authKey(for: network), revision: revisions[network.id] ?? 0,
                signedOut: signedOut.contains(network.id))
        })
    }

    private func saveCatalog() {
        if let data = try? JSONEncoder().encode(TailscaleCatalog(networks: networks)) {
            defaults.set(data, forKey: TailscaleCatalog.defaultsKey)
        }
        saveStates()
    }

    private func saveStates() {
        defaults.set(knownLogins.map(\.uuidString).sorted(), forKey: Self.knownLoginsKey)
        defaults.set(signedOut.map(\.uuidString).sorted(), forKey: Self.signedOutKey)
    }

    private static func ids(_ strings: [String]?) -> Set<UUID> {
        Set((strings ?? []).compactMap(UUID.init(uuidString:)))
    }
}
