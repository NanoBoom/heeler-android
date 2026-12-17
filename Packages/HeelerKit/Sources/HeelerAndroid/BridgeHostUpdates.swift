import Foundation
import HeelerCore
import HeelerDomain

/// Every Host's Plugin and Helper (BRIDGE.md, "Updates"): iOS's
/// `HostUpdatesStore`, read as each Host connects and wired as
/// `HeelerAppModel` wires it, with Host detail's Plugin & Helper rows and the
/// Updates sheet (`HostUpdatesView`, `HostUpdateDetailView`) in its words.
extension HeelerBridge {
    func performHostUpdatesCommand(_ command: String, _ data: Data, _ core: Core) async throws -> Data {
        guard let updates = hostUpdates else { throw BridgeError(code: "refused", message: "Updates did not start") }
        switch command {
        case "updates.open":
            updates.pageDidOpen()
        case "updates.close":
            updates.pageDidClose()
        case "updates.update":
            let id = try BridgeWire.decode(ItemReference.self, from: data).item
            guard let item = updates.snapshot.items.first(where: { updateID($0.id, core) == id }) else {
                throw BridgeError.notFound("update \(id)")
            }
            updates.update(item.id)
        case "updates.updateAll":
            if let id = try BridgeWire.decode(HostReference.self, from: data).hostId {
                guard let machine = core.hostStore.machine(containing: try record(id, core).id) else {
                    throw BridgeError.notFound("host \(id)")
                }
                updates.updateAll(on: machine.id)
            } else {
                updates.updateAll()
            }
        default:
            throw BridgeError.unknownCommand(command)
        }
        return done()
    }

    /// The store and what feeds it: the catalog, each Host as it connects,
    /// and every reading of a plugin or Helper made elsewhere. A Helper
    /// update runs in the Host's own Helper store, which reads the Helper's
    /// files from `resourcesDir`, so its sheet shows the update too.
    func observeHostUpdates(_ core: Core) {
        let hostStore = core.hostStore, console = core.console
        var work = HostUpdatesStore.Work.app(console: console, dialing: hostOnboardingDependencies(core))
        let updatePlugin = work.updatePlugin
        work.updatePlugin = { [weak console] host in
            let outcome = await updatePlugin(host)
            await MainActor.run { console?.invalidateHostIntegrationCaches(for: host.id) }
            return outcome
        }
        let updateHelper: @MainActor @Sendable (Host, Bool, HostHelperReading?) async -> HostUpdatesStore.HelperOutcome = {
            [weak self] host, repairing, current in
            guard let store = self?.helperStore(for: host, core) else { return HostUpdatesStore.HelperOutcome() }
            _ = await store.updateInstalled(repairing: repairing, over: current)
            switch store.reading {
            case .read(let reading): return .init(readBack: reading, failure: store.failure)
            case .checking: return .init(failure: store.failure)
            case .unavailable(let message): return .init(failure: store.failure ?? message, isUncertain: true)
            }
        }
        work.updateHelper = { host, repairing in await updateHelper(host, repairing, nil) }
        work.updateHelperWithReading = updateHelper
        let updates = HostUpdatesStore(
            hosts: { [weak hostStore] in hostStore?.hosts ?? [] },
            isReachable: { [weak console] in console?.canReachNotificationFiles($0) == true },
            work: work)
        hostUpdates = updates
        watch({ hostStore.hosts }) { _ in updates.catalogDidChange() }
        // What the Host Helper sheet reads, as iOS's notification settings
        // pass on theirs: Android has no such settings to read the Helper.
        let helpers = hostHelpers
        watch({
            helpers.stores.compactMapValues { store -> HostHelperReading? in
                if case .read(let reading) = store.reading { reading } else { nil }
            }
        }) { readings in
            for (machine, reading) in readings { updates.helperDidChange(on: machine, reading: reading) }
        }
        var reachable: Set<Host.ID> = []
        watch({ Set(hostStore.hosts.map(\.id).filter(console.canReachNotificationFiles)) }) { now in
            let arrived = now.subtracting(reachable)
            reachable = now
            guard !arrived.isEmpty else {
                updates.reachabilityDidChange()
                return
            }
            Task {
                try? await Task.sleep(for: .milliseconds(600))
                updates.reachabilityDidChange()
                let ready = arrived.filter { console.canReachNotificationFiles($0) }
                guard !ready.isEmpty else { return }
                await updates.hostsDidConnect(Array(ready))
            }
        }
    }

    /// An item's wire ID: a plugin by its Server's record, a Helper by a
    /// record of its Host.
    func updateID(_ id: HostUpdateItem.ID, _ core: Core) -> String {
        switch id {
        case .plugin(let record): "plugin.\(record.uuidString)"
        case .helper(let machine):
            "helper.\(core.hostStore.machines.first { $0.id == machine }?.representative.id.uuidString ?? "")"
        }
    }

    /// One row as `HostUpdateRow` draws it. With `linked`, a row with nothing
    /// to do opens its Server's page, the Helper's with its sheet up, as Host
    /// detail's `HostUpdatesSection` does.
    func updateRow(_ item: HostUpdateItem, linked: Bool, _ core: Core) -> BridgeUpdateRow {
        let subtitle: String =
            switch item.state {
            case .updateAvailable, .waiting, .updating: "\(item.scope) · \(item.installed) → \(item.bundled)"
            case .readingBack:
                String(localized: "The Host did not finish in time. Heeler is reading what is installed there now.")
            case .failed(let failure), .damaged(let failure): failure.message
            case .current, .other, .updated: item.scope
            }
        let trailing: BridgeUpdateRow.Trailing =
            switch item.state {
            case .updateAvailable: .init(kind: "pill", text: String(localized: "Update"))
            case .failed: .init(kind: "pill", text: String(localized: "Retry"))
            case .damaged: .init(kind: "pill", text: String(localized: "Repair"))
            case .waiting: .init(kind: "waiting", text: String(localized: "Waiting"))
            case .updating, .readingBack: .init(kind: "progress", text: nil)
            case .updated: .init(kind: "updated", text: "\(item.bundled)")
            case .current, .other: .init(kind: "value", text: item.installed, attention: item.needsAttention)
            }
        var server: BridgeUpdateRow.Server?
        if linked, item.state == .current || item.state == .other {
            server = .init(hostId: item.record.uuidString, helper: item.component == .helper)
        }
        return BridgeUpdateRow(
            id: updateID(item.id, core), component: item.component == .plugin ? "plugin" : "helper",
            title: item.component.name, subtitle: subtitle, warning: item.state.failure != nil,
            wraps: item.state.failure != nil || item.state == .readingBack, trailing: trailing,
            opens: item.state.failure != nil, server: server)
    }

    // MARK: Snapshot

    func hostUpdatesSnapshot(_ core: Core) -> Data {
        guard let updates = hostUpdates else { return BridgeWire.encode(Event(type: "hostUpdates", body: HostUpdatesSnapshotBody())) }
        let snapshot = updates.snapshot
        let upToDate = snapshot.groups.flatMap { group in
            group.items.filter { $0.state == .current }.map { item in
                HostUpdatesSnapshotBody.UpToDate.Row(
                    title: group.name, subtitle: "\(item.component.name) · \(item.scope)", value: item.installed)
            }
        }
        var bar: HostUpdatesSnapshotBody.Bar?
        if let progress = snapshot.progress {
            bar = .init(progress: String(localized: "Updating \(progress.position) of \(progress.total)…"), action: nil)
        } else if let action = snapshot.primaryAction {
            bar = .init(progress: nil, action: action.title)
        }
        let body = HostUpdatesSnapshotBody(
            title: String(localized: "Updates"), done: String(localized: "Done"),
            removed: String(localized: "Host removed"),
            sections: snapshot.behind.map { group in
                let failed = group.items.filter { $0.state.failure != nil }
                return .init(
                    header: group.name,
                    rows: group.items.map { updateRow($0, linked: false, core) },
                    notes: group.items.filter(\.state.isOutstanding).flatMap(\.notes),
                    guide: failed.first.flatMap { first in
                        Self.guide(failed.count == 1 ? first.component : nil)
                    })
            },
            upToDate: upToDate.isEmpty ? nil : .init(header: String(localized: "Up to Date"), rows: upToDate),
            bar: bar,
            details: snapshot.groups.flatMap { group in group.items.map { detail($0, on: group, core) } })
        return BridgeWire.encode(Event(type: "hostUpdates", body: body))
    }

    private static func guide(_ component: HostUpdateItem.Component?) -> BridgeLink? {
        HostUpdateGuide.url(for: component).map { .init(title: String(localized: "How to Update Manually"), url: $0.absoluteString) }
    }

    /// `HostUpdateDetailView`: one item's versions and where it stands.
    private func detail(
        _ item: HostUpdateItem, on group: HostUpdatesSnapshot.Group, _ core: Core
    ) -> HostUpdatesSnapshotBody.Detail {
        let failure = item.state.failure
        let damaged = if case .damaged = item.state { true } else { false }
        let standing: HostUpdatesSnapshotBody.Standing? =
            switch item.state {
            case .failed(let failure), .damaged(let failure):
                .init(
                    kind: "failure", title: damaged ? String(localized: "Damaged") : String(localized: "Update Failed"),
                    message: failure.message, detail: failure.detail, guide: Self.guide(item.component))
            case .waiting, .updating, .readingBack: .init(kind: "updating", title: String(localized: "Updating…"))
            case .updated, .current: .init(kind: "upToDate", title: String(localized: "Up to Date"))
            case .updateAvailable: .init(kind: "update", title: String(localized: "Update"))
            case .other: nil
            }
        var footer: String?
        if case .failed = item.state {
            footer = String(localized: "\(item.component.name) \(item.installed) keeps working on \(group.name).")
        }
        return .init(
            id: updateID(item.id, core), title: item.component.name, header: "\(group.name) · \(item.scope)",
            rows: [
                .init(title: String(localized: "Installed"), value: item.installed),
                .init(title: String(localized: "In This App"), value: "\(item.bundled)"),
            ],
            footer: footer, standing: standing,
            retry: failure == nil ? nil : damaged ? String(localized: "Repair") : String(localized: "Try Again"),
            copy: failure == nil ? nil : String(localized: "Copy Details"),
            copied: failure == nil ? nil : String(localized: "Copied"),
            details: failure.map { failure in
                ([
                    "\(group.name) · \(item.scope)",
                    "\(item.component.name): \(item.installed) → \(item.bundled)",
                    failure.message,
                ] + [failure.detail].compactMap { $0 }).joined(separator: "\n")
            })
    }

    // MARK: Wire types

    /// Not `id`, which names the command itself (BRIDGE.md, "Wire format").
    private struct ItemReference: Decodable {
        let item: String
    }

    private struct HostReference: Decodable {
        let hostId: String?
    }

    private struct HostUpdatesSnapshotBody: Encodable {
        var title = ""
        var done = ""
        var removed = ""
        var sections: [Section] = []
        var upToDate: UpToDate?
        var bar: Bar?
        var details: [Detail] = []

        struct Section: Encodable {
            let header: String
            let rows: [BridgeUpdateRow]
            let notes: [String]
            let guide: BridgeLink?
        }

        struct UpToDate: Encodable {
            let header: String
            let rows: [Row]

            struct Row: Encodable {
                let title: String
                let subtitle: String
                let value: String
            }
        }

        /// The page's one button: a run's progress, or what starts the rest.
        struct Bar: Encodable {
            let progress: String?
            let action: String?
        }

        struct Detail: Encodable {
            let id: String
            let title: String
            let header: String
            let rows: [Row]
            let footer: String?
            let standing: Standing?
            let retry: String?
            let copy: String?
            let copied: String?
            /// What Copy Details copies.
            let details: String?

            struct Row: Encodable {
                let title: String
                let value: String
            }
        }

        struct Standing: Encodable {
            /// `failure`, `updating`, `upToDate` or `update`.
            let kind: String
            let title: String
            var message: String? = nil
            var detail: String? = nil
            var guide: BridgeLink? = nil
        }
    }
}

/// A Plugin or Helper as a row (`HostUpdateRow`), on Host detail and in Updates.
struct BridgeUpdateRow: Encodable {
    let id: String
    /// `plugin` or `helper`.
    let component: String
    let title: String
    let subtitle: String
    /// The subtitle in the orange of a failed update.
    let warning: Bool
    let wraps: Bool
    let trailing: Trailing
    /// The label opens the item's page in Updates: why it failed.
    let opens: Bool
    /// The Server page the row opens, with the Host Helper sheet up for a Helper.
    let server: Server?

    struct Trailing: Encodable {
        /// `pill`, `waiting`, `progress`, `updated` or `value`.
        let kind: String
        let text: String?
        /// The warning glyph after `value`.
        var attention = false
    }

    struct Server: Encodable {
        let hostId: String
        let helper: Bool
    }
}

struct BridgeLink: Encodable {
    let title: String
    let url: String
}
