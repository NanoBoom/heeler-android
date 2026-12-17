import Foundation
import Observation
import HeelerExtensionCore
import HeelerCore
import HeelerTransport
import HeelerDomain

/// Which Server page shows the Host Helper, and each Host's Helper store.
@MainActor
@Observable
final class BridgeHostHelpers {
    /// The record whose Server page Kotlin opened; nil while none shows.
    var openHostID: Host.ID?
    /// One store per Host, made when a Server page of it first opens and
    /// kept, so an action runs to its end and its outcome is still there when
    /// the page opens again.
    var stores: [HostMachine.ID: HostHelperStore] = [:]

    /// The Helper's files: `helper.zlib` in `directory`, where the app copies
    /// its asset, else where `HostHelperBundle.load()` looks by default (the
    /// repository's plugin/helper on Linux).
    nonisolated static func bundle(in directory: String?) -> @Sendable () throws -> HostHelperBundle {
        guard let directory else { return { try HostHelperBundle.load() } }
        return {
            guard let bundle = Bundle(path: directory) else { throw HostHelperBundle.LoadError.missing }
            return try HostHelperBundle.load(from: bundle)
        }
    }
}

/// The Host Helper (BRIDGE.md, "Host Helper"): iOS's HostHelperStore for the
/// Host whose Server page is open, read as that page reads it, with the row
/// and the install sheet (HostHelperSheet) written in iOS's words.
extension HeelerBridge {
    func performHostHelperCommand(_ command: String, _ data: Data, _ core: Core) async throws -> Data {
        let arguments = try BridgeWire.decode(HelperReference.self, from: data)
        if command == "helper.close" {
            if arguments.hostId == nil || arguments.hostId == hostHelpers.openHostID?.uuidString {
                hostHelpers.openHostID = nil
            }
            return done()
        }
        guard let id = arguments.hostId else { throw BridgeError.badArguments("missing hostId") }
        let host = try record(id, core)
        if command == "helper.open" {
            hostHelpers.openHostID = host.id
            // Even while an action runs: one that already read the Host back
            // may have read it before what changed since, and a read it
            // outlasts gives way to its own (HostHelperStore.answers).
            if let store = helperStore(for: host, core) {
                Task { await store.refresh() }
            }
            return done()
        }
        guard let store = helperStore(for: host, core) else {
            throw BridgeError(code: "refused", message: "no Server of this Host uses the Host Helper")
        }
        guard store.running == nil else {
            throw BridgeError(code: "refused", message: "the Host Helper is busy")
        }
        switch command {
        case "helper.install":
            guard store.installAction != nil else { throw BridgeError(code: "refused", message: "nothing to install") }
            await store.install()
        case "helper.linger":
            guard store.offersLinger else { throw BridgeError(code: "refused", message: "linger is not offered") }
            await store.turnOnLinger()
        case "helper.remove":
            guard store.offersRemoval else { throw BridgeError(code: "refused", message: "nothing to remove") }
            await store.remove()
        default:
            throw BridgeError.unknownCommand(command)
        }
        return done()
    }

    /// The Server a Host's Helper is read through: the one Kotlin named when
    /// the Helper serves it, else a reachable one, else the first.
    private func helperRecord(on machine: HostMachine.ID, preferring id: Host.ID?, _ core: Core) -> Host? {
        let records = core.hostStore.hosts.filter { HostMachine.Connection($0) == machine && $0.serverKind.usesHostHelper }
        return records.first { $0.id == id }
            ?? records.first { core.console.canReachNotificationFiles($0.id) }
            ?? records.first
    }

    /// The Host's store, made as iOS's Server page makes it
    /// (`HostOnboardingStore.makeHostHelper`): over the Console's connection
    /// while there is one, else a connection of its own that trusts only
    /// pinned keys. Nil when no Server of the Host uses the Helper.
    func helperStore(for host: Host, _ core: Core) -> HostHelperStore? {
        let machine = HostMachine.Connection(host)
        guard helperRecord(on: machine, preferring: host.id, core) != nil else { return nil }
        if let store = hostHelpers.stores[machine] { return store }
        let hostStore = core.hostStore, console = core.console, usageView = usageView
        let knownHosts = core.knownHosts, credentials = core.credentials
        let overlays = OverlayRouteDefaults.current()
        let current: @MainActor @Sendable () -> Host? = { [weak self] in
            self?.helperRecord(on: machine, preferring: self?.hostHelpers.openHostID, core)
        }
        let store = HostHelperStore(
            connect: {
                guard let host = await current() else { throw TransportError.cancelled }
                let policy = HostKeyPolicy(knownHosts: knownHosts) { _ in false }
                    .answeringKeyboardInteractive(hostName: host.displayName)
                let resolved: SSHCredentials
                do {
                    resolved = try credentials.credentials(for: host)
                } catch {
                    throw TransportError(credentialStoreError: error) ?? error
                }
                let settings = SSHTransportSettings(
                    host: host, credentials: resolved, hostKeyPolicy: policy, overlays: overlays)
                if host.serverKind == .tmux {
                    return try await SSHTransportConnector().connectTmux(settings: settings)
                }
                return try await SSHTransportConnector().connectCore(settings: settings)
            },
            borrowConnection: { [weak console] in
                await console?.liveHostHelperConnection(for: machine, preferring: await current()?.id)
            },
            tmuxPaths: { current()?.storedTmuxPaths },
            rexSocket: { current()?.rexSocket },
            bundle: core.helperBundle,
            undoEdits: { [weak console] services in
                guard let id = current()?.id else { return nil }
                return try await console?.harnessEdits.undoEditsGoingWithTheHelper(on: id, over: services)
            })
        // What follows an action, as HeelerAppModel's `refreshHelperMachine`:
        // Updates and the Console's reads go by the new reading, and the Usage
        // tab reads the Host again through it.
        store.onReadingChanged = { [weak self, weak console, weak hostStore] reading in
            self?.hostUpdates?.helperDidChange(on: machine, reading: reading)
            Task { @MainActor in
                guard let console else { return }
                if let reading {
                    await console.noteHostHelperReading(reading, for: machine)
                } else {
                    await console.invalidateHostIntegrationCachesNow(for: machine)
                }
                guard usageView.isOpen else { return }
                let records = (hostStore?.hosts ?? []).filter {
                    HostMachine.Connection($0) == machine && $0.serverKind.usesHostHelper
                }
                for record in records { await console.agentUsageStore(for: record.id).pullToRefresh() }
            }
        }
        hostHelpers.stores[machine] = store
        return store
    }

    // MARK: Snapshot

    func hostHelperSnapshot(_ core: Core) -> Data {
        var snapshot = HostHelperSnapshot()
        if let id = hostHelpers.openHostID, let host = core.hostStore.hosts.first(where: { $0.id == id }) {
            snapshot.hostId = id.uuidString
            let machine = HostMachine.Connection(host)
            if helperRecord(on: machine, preferring: id, core) != nil, let store = hostHelpers.stores[machine] {
                snapshot.row = Self.row(store)
                snapshot.sheet = Self.sheet(store)
            }
        }
        return BridgeWire.encode(Event(type: "hostHelper", body: snapshot))
    }

    /// The Server page's Host Helper row (`HostOnboardingView.hostHelperRow`).
    private static func row(_ store: HostHelperStore) -> HostHelperSnapshot.Row {
        let mark: String? =
            if store.running != nil { "progress" }
            else if store.installAction == .update { "update" }
            else if store.needsAttention { "warning" }
            else { nil }
        return HostHelperSnapshot.Row(title: String(localized: "Host Helper"), value: store.rowValue, mark: mark)
    }

    /// The install sheet (`HostHelperSheet`), section by section.
    private static func sheet(_ store: HostHelperStore) -> HostHelperSnapshot.Sheet {
        let busy = store.running != nil
        return HostHelperSnapshot.Sheet(
            title: String(localized: "Host Helper"),
            done: String(localized: "Done"),
            checking: store.reading == .checking,
            status: store.rowValue,
            needsAttention: store.needsAttention,
            detail: store.detail,
            install: store.installAction.map { .init(title: $0.title, running: store.running == .install) },
            busy: busy,
            running: store.running.map(Self.name),
            linger: store.offersLinger
                ? .init(
                    header: String(localized: "Systemd Linger"), button: String(localized: "Turn On Linger"),
                    footer: String(localized: "Linger keeps the Host Helper running while nobody is logged in to this Host."))
                : nil,
            failure: store.failure,
            files: store.plan.map { plan in
                .init(header: String(localized: "Files This Writes"), locations: plan.locations.map(location))
            },
            remove: store.offersRemoval
                ? .init(
                    button: String(localized: "Remove"), title: String(localized: "Remove the Host Helper?"),
                    message: store.removalMessage, confirm: String(localized: "Remove"),
                    cancel: String(localized: "Cancel"))
                : nil)
    }

    private static func name(_ action: HostHelperStore.Action) -> String {
        switch action {
        case .install: "install"
        case .remove: "remove"
        case .turnOnLinger: "linger"
        }
    }

    private static func location(_ location: HostHelperFileLocation) -> HostHelperSnapshot.Location {
        let kind =
            switch location.kind {
            case .helper: "helper"
            case .service: "service"
            case .extensions: "extensions"
            }
        let folder = location.folder
        return .init(
            title: location.title, summary: location.summary, kind: kind,
            count: String(localized: "\(folder.fileCount) files", comment: "Files in a Host Helper folder"),
            folder: Self.folder(folder))
    }

    private static func folder(_ folder: HostHelperFileFolder) -> HostHelperSnapshot.Folder {
        .init(
            name: folder.name, displayPath: folder.displayPath, count: "\(folder.fileCount)",
            folders: folder.folders.map(Self.folder), files: folder.files)
    }

    // MARK: Wire types

    private struct HelperReference: Decodable {
        let hostId: String?
    }

    private struct HostHelperSnapshot: Encodable {
        struct Row: Encodable {
            let title: String
            let value: String
            /// `progress`, `update` or `warning`.
            let mark: String?
        }

        struct Sheet: Encodable {
            struct Install: Encodable {
                let title: String
                let running: Bool
            }

            struct Linger: Encodable {
                let header: String
                let button: String
                let footer: String
            }

            struct Files: Encodable {
                let header: String
                let locations: [Location]
            }

            struct Removal: Encodable {
                let button: String
                let title: String
                let message: String
                let confirm: String
                let cancel: String
            }

            let title: String
            let done: String
            let checking: Bool
            let status: String
            let needsAttention: Bool
            let detail: String?
            let install: Install?
            let busy: Bool
            let running: String?
            let linger: Linger?
            let failure: String?
            let files: Files?
            let remove: Removal?
        }

        struct Location: Encodable {
            let title: String
            let summary: String
            /// `helper`, `service` or `extensions`.
            let kind: String
            let count: String
            let folder: Folder
        }

        struct Folder: Encodable {
            let name: String
            let displayPath: String
            let count: String
            let folders: [Folder]
            let files: [String]
        }

        var hostId: String?
        var row: Row?
        var sheet: Sheet?
    }
}

extension AgentUsageStore.State {
    /// Usage waits on what the Server page's Host Helper sheet does: install,
    /// update or repair it, or look at why it could not report.
    var leadsToHostHelper: Bool {
        switch self {
        case .hostHelper(.notInstalled), .hostHelper(.outdated), .hostHelper(.nodeGone): true
        case .failed(let message): message == AgentUsageStore.helperFailureMessage
        default: false
        }
    }
}

extension AgentUsageExclusion {
    /// The Hosts card's row says what the Server page's Host Helper sheet fixes.
    var leadsToHostHelper: Bool {
        switch self {
        case .needsHostHelper, .updateHostHelper, .repairHostHelper: true
        default: false
        }
    }
}
