import Foundation
import Observation
import HeelerCore
import HeelerDomain

/// Edit Host as iOS's `HostFormView` keeps it: the draft of one record of
/// the Host, Add Route's page and its copy of the draft, the routes list's
/// edit mode, and the RSA Key line once it was asked for.
@MainActor
@Observable
final class BridgeHostForm {
    /// The record being edited, under the name and icon the Host goes by
    /// (`HostMachine.formRecord` on iOS).
    let editing: Host
    var draft: HostDraft
    var newRoute: NewRoute?
    var isEditingRoutes = false
    var alert: Alert?
    /// Bumped whenever Swift changes a text field itself (a machine found on
    /// the local network, a peer chosen): Kotlin then reads its fields again.
    var fills = 0
    var rsaKey = KeyLine.notLoaded

    /// Add Route's page: a copy of the draft with the new route appended,
    /// written back on Save, so going Back adds nothing.
    struct NewRoute {
        var draft: HostDraft
        let routeID: HostRouteDraft.ID
    }

    enum KeyLine: Equatable {
        case notLoaded
        case line(String)
        case unavailable
        case corrupt
    }

    struct Alert: Equatable {
        let title: String
        let message: String
    }

    init(editing: Host) {
        self.editing = editing
        draft = HostDraft(host: editing)
    }

    /// Changes the draft that holds `routeID`: Add Route's copy for its new
    /// route, else the form's own.
    func changeDraft(holding routeID: HostRouteDraft.ID, _ change: (inout HostDraft) throws -> Void) rethrows {
        if var adding = newRoute, adding.routeID == routeID {
            try change(&adding.draft)
            newRoute = adding
        } else {
            try change(&draft)
        }
    }

    func route(_ routeID: HostRouteDraft.ID) -> HostRouteDraft? {
        let holder = newRoute.flatMap { $0.routeID == routeID ? $0.draft : nil } ?? draft
        return holder.routes.first { $0.id == routeID }
    }

    func loadRSAKey(_ credentials: HostCredentialsProvider) {
        do {
            rsaKey = .line(try credentials.rsaKey().authorizedKeysLine(comment: "heeler rsa"))
        } catch RSAKeyStoreError.storedKeyCorrupt {
            rsaKey = .corrupt
        } catch {
            rsaKey = .unavailable
        }
    }
}

/// Edit Host (BRIDGE.md, "Edit Host"): iOS's `HostFormView`, its route pages
/// and Add Route's page, section by section in their words.
extension HeelerBridge {
    func performHostFormCommand(_ command: String, _ data: Data, _ core: Core) async throws -> Data {
        if command == "hostForm.open" {
            let host = try record(try BridgeWire.decode(FormReference.self, from: data).hostId, core)
            var editing = host
            if let machine = core.hostStore.machine(containing: host.id) {
                editing = machine.representative
                editing.name = machine.givenName
                editing.icon = machine.icon
            }
            let form = BridgeHostForm(editing: editing)
            if editing.authMethod == .rsaKey { form.loadRSAKey(core.credentials) }
            hostForm = form
            return BridgeWire.encode(FormReference(hostId: editing.id.uuidString))
        }
        guard let form = hostForm else {
            throw BridgeError(code: "refused", message: "no Edit Host is open")
        }
        switch command {
        case "hostForm.close":
            hostForm = nil
            localSearch?.model.stop()
            localSearch = nil
            closeOverlayPeers()
        case "hostForm.set":
            let edit = try BridgeWire.decode(FieldEdit.self, from: data)
            try setField(edit.field, edit.value, form, core)
        case "hostForm.setRoute":
            let edit = try BridgeWire.decode(RouteFieldEdit.self, from: data)
            let routeID = try formRoute(edit.route, form)
            try form.changeDraft(holding: routeID) { draft in
                guard let index = draft.routes.firstIndex(where: { $0.id == routeID }) else { return }
                try BridgeRouteFields.set(edit.field, edit.value, on: &draft.routes[index]) { try overlayNetwork($0, core).id }
            }
        case "hostForm.editRoutes":
            form.isEditingRoutes = try BridgeWire.decode(RoutesEditing.self, from: data).editing && form.draft.routes.count > 1
        case "hostForm.moveRoute":
            let move = try BridgeWire.decode(RouteMove.self, from: data)
            guard form.draft.routes.indices.contains(move.from), form.draft.routes.indices.contains(move.to) else {
                throw BridgeError.badArguments("from and to must be places in the routes")
            }
            // SwiftUI's onMove names the gap the route goes into.
            form.draft.moveRoutes(fromOffsets: IndexSet(integer: move.from), toOffset: move.to > move.from ? move.to + 1 : move.to)
        case "hostForm.deleteRoute":
            let routeID = try formRoute(try BridgeWire.decode(RouteReference.self, from: data).route, form)
            guard let index = form.draft.routes.firstIndex(where: { $0.id == routeID }) else {
                throw BridgeError.notFound("route \(routeID)")
            }
            form.draft.removeRoutes(atOffsets: IndexSet(integer: index))
            if form.draft.routes.count < 2 { form.isEditingRoutes = false }
        case "hostForm.newRoute":
            let route = HostRouteDraft()
            var pending = form.draft
            pending.routes.append(route)
            form.newRoute = .init(draft: pending, routeID: route.id)
            return BridgeWire.encode(NewRouteReply(route: route.id.uuidString))
        case "hostForm.saveNewRoute":
            guard let page = form.newRoute, page.draft.routes.last?.isValid == true else {
                throw BridgeError(code: "refused", message: "the new route needs an address and a port")
            }
            form.draft = page.draft
            form.newRoute = nil
        case "hostForm.discardNewRoute":
            form.newRoute = nil
        case "hostForm.save":
            return BridgeWire.encode(SaveReply(saved: saveHost(form, core)))
        case "hostForm.dismissAlert":
            form.alert = nil
        case "hostForm.retryKey":
            form.loadRSAKey(core.credentials)
        case "hostForm.replaceKey":
            do {
                form.rsaKey = .line(try core.credentials.replaceRSAKey().authorizedKeysLine(comment: "heeler rsa"))
            } catch {
                form.alert = .init(
                    title: String(localized: "Could not replace the RSA Key"),
                    message: String(localized: "The replacement could not be saved to the Keychain."))
            }
        case "hostForm.findLocal":
            let routeID = try formRoute(try BridgeWire.decode(RouteReference.self, from: data).route, form)
            openLocalSearch { [weak form] machine in
                guard let form else { return }
                form.changeDraft(holding: routeID) { $0.applyDiscoveredMachine(machine, toRoute: routeID) }
                form.fills += 1
            }
        case "hostForm.choosePeer":
            let routeID = try formRoute(try BridgeWire.decode(RouteReference.self, from: data).route, form)
            guard let route = form.route(routeID), let networkID = route.overlayNetworkID,
                let network = core.overlays.network(networkID)
            else {
                throw BridgeError(code: "refused", message: "the route goes through no overlay network")
            }
            let machine = core.hostStore.machine(containing: form.editing.id)
            let otherHosts = core.hostStore.hosts.filter { !(machine?.contains($0.id) ?? ($0.id == form.editing.id)) }
            openOverlayPeers(network: network, route: route, otherHosts: otherHosts, core) { [weak form] candidate, style in
                guard let form else { return }
                form.changeDraft(holding: routeID) { $0.applyOverlayPeer(candidate, style: style, toRoute: routeID) }
                form.fills += 1
            }
        default:
            throw BridgeError.unknownCommand(command)
        }
        return done()
    }

    private func setField(_ field: String, _ value: String, _ form: BridgeHostForm, _ core: Core) throws {
        switch field {
        case "name": form.draft.name = value
        case "user": form.draft.username = value
        case "password": form.draft.password = value
        case "icon":
            guard let icon = HostIcon(rawValue: value) else { throw BridgeError.badArguments("no icon \(value)") }
            form.draft.icon = icon
        case "auth":
            form.draft.authMethod = try authMethod(value)
            if form.draft.authMethod == .rsaKey, form.rsaKey == .notLoaded { form.loadRSAKey(core.credentials) }
        default:
            throw BridgeError.badArguments("no field \(field)")
        }
    }

    private func formRoute(_ id: String, _ form: BridgeHostForm) throws -> HostRouteDraft.ID {
        guard let routeID = UUID(uuidString: id), form.route(routeID) != nil else { throw BridgeError.notFound("route \(id)") }
        return routeID
    }

    /// HostFormView's save: the whole draft onto every record of the Host,
    /// or iOS's alert saying why not.
    private func saveHost(_ form: BridgeHostForm, _ core: Core) -> Bool {
        guard form.draft.canSave(editing: form.editing), let host = form.draft.makeHost(id: form.editing.id) else {
            return false
        }
        do {
            try core.hostStore.updateHost(with: host, password: form.draft.passwordUpdate)
        } catch {
            form.alert = .init(title: String(localized: "Could not save the Host"), message: Self.saveFailureMessage(error))
            return false
        }
        hostForm = nil
        return true
    }

    private static func saveFailureMessage(_ error: any Error) -> String {
        switch error {
        case HostStoreError.unknownHost:
            return String(localized: "This Host is no longer in the catalog.")
        case HostStoreError.catalogUnreadable:
            return String(localized: "The Host catalog could not be read, so changes were not saved.")
        case HostStoreError.sessionNameRefused(let reason):
            return reason
        default:
            let description = error.localizedDescription.trimmingCharacters(in: .whitespacesAndNewlines)
            return description.isEmpty ? String(localized: "The changes could not be saved.") : description
        }
    }

    func authMethod(_ name: String) throws -> Host.AuthMethod {
        guard let method = Host.AuthMethod(rawValue: name) else {
            throw BridgeError.badArguments("auth must be deviceKey, rsaKey or password")
        }
        return method
    }

    // MARK: Snapshot

    func hostFormSnapshot(_ core: Core) -> Data {
        guard let form = hostForm else {
            return BridgeWire.encode(Event(type: "hostForm", body: HostFormSnapshot(hostId: nil, form: nil)))
        }
        let draft = form.draft
        let pages = draft.routes.enumerated().map { index, route in
            HostFormSnapshot.Page(
                route: route.id.uuidString, title: String(localized: "Route \(index + 1)"),
                fields: BridgeRouteFields.snapshot(route, authMethod: draft.authMethod, core),
                delete: draft.routes.count > 1 ? String(localized: "Delete Route") : nil, save: nil, canSave: nil)
        }
        let newRoute = form.newRoute.flatMap { page in
            page.draft.routes.last.map { route in
                HostFormSnapshot.Page(
                    route: route.id.uuidString, title: String(localized: "New Route"),
                    fields: BridgeRouteFields.snapshot(route, authMethod: page.draft.authMethod, core),
                    delete: nil, save: String(localized: "Save"), canSave: route.isValid)
            }
        }
        let body = HostFormSnapshot.Form(
            title: String(localized: "Edit Host"), cancel: String(localized: "Cancel"), save: String(localized: "Save"),
            canSave: draft.canSave(editing: form.editing), unsaved: draft != HostDraft(host: form.editing), fills: form.fills,
            host: hostSection(draft), routes: routesSection(form, core), auth: authSection(form, core),
            pages: pages, newRoute: newRoute,
            alert: form.alert.map { .init(title: $0.title, message: $0.message, button: String(localized: "OK")) })
        return BridgeWire.encode(Event(type: "hostForm", body: HostFormSnapshot(hostId: form.editing.id.uuidString, form: body)))
    }

    private func hostSection(_ draft: HostDraft) -> HostFormSnapshot.HostSection {
        .init(
            header: String(localized: "Host"),
            name: .init(value: draft.name, placeholder: String(localized: "Name (optional)")),
            icon: .init(
                title: String(localized: "Icon"), selected: draft.icon.rawValue,
                choices: HostIcon.allCases.map { .init(icon: $0.rawValue, title: $0.title, symbol: $0.symbolName) }),
            user: .init(value: draft.username, placeholder: String(localized: "User")))
    }

    private func routesSection(_ form: BridgeHostForm, _ core: Core) -> HostFormSnapshot.Routes {
        let routes = form.draft.routes
        let footer: String =
            if routes.isEmpty {
                String(localized: "Add the address Heeler connects to: directly, over an overlay network, or through a Jump Host.")
            } else if routes.count > 1 {
                String(localized: "Heeler tries every route when it connects, and every server on the Host uses the first that reaches it. Routes over this device's own network start first, and Heeler moves to one of them when it comes into reach.")
            } else {
                String(localized: "Add another way to reach this Host, such as its LAN address at home and an overlay network or Jump Host elsewhere.")
            }
        return .init(
            header: String(localized: "Routes"),
            toggle: routes.count > 1
                ? form.isEditingRoutes
                    ? .init(title: String(localized: "Done"), label: String(localized: "Done Editing Routes"))
                    : .init(title: String(localized: "Edit"), label: String(localized: "Edit Routes"))
                : nil,
            editing: form.isEditingRoutes,
            rows: routes.map { route in
                .init(
                    route: route.id.uuidString, kind: BridgeRouteFields.kind(route), title: BridgeRouteFields.title(route),
                    subtitle: BridgeRouteFields.subtitle(route, core), valid: route.isValid)
            },
            delete: routes.count > 1 ? String(localized: "Delete") : nil,
            addRoute: form.isEditingRoutes ? nil : String(localized: "Add Route"),
            footer: footer)
    }

    /// HostAuthenticationSection: the method, then the line to register on
    /// the Host or the password. Android has no SSH certificate profiles, so
    /// the SSH Certificate picker never shows.
    private func authSection(_ form: BridgeHostForm, _ core: Core) -> HostFormSnapshot.Auth {
        let method = form.draft.authMethod
        var section = HostFormSnapshot.Auth(
            header: String(localized: "Authentication"), method: method.rawValue,
            methods: [
                .init(method: Host.AuthMethod.deviceKey.rawValue, title: String(localized: "Device Key")),
                .init(method: Host.AuthMethod.rsaKey.rawValue, title: String(localized: "RSA Key")),
                .init(method: Host.AuthMethod.password.rawValue, title: String(localized: "Password")),
            ])
        switch method {
        case .deviceKey:
            section.key = .init(
                line: core.devicePublicKey, copy: String(localized: "Copy authorized_keys Line"), copied: String(localized: "Copied"))
            section.footer = String(localized: "Add this line to ~/.ssh/authorized_keys on the Host. For an administrator account on Windows, add it to C:\\ProgramData\\ssh\\administrators_authorized_keys instead, which only Administrators and SYSTEM may access. The private key never leaves this device.")
        case .rsaKey:
            switch form.rsaKey {
            case .line(let line):
                section.key = .init(line: line, copy: String(localized: "Copy RSA Public Key"), copied: String(localized: "Copied"))
            case .corrupt:
                section.keyProblem = .init(
                    label: String(localized: "RSA Key is corrupted"), action: String(localized: "Replace RSA Key"),
                    confirmation: .init(
                        title: String(localized: "Replace the RSA Key?"),
                        message: String(localized: "Every Host using RSA Key authentication will reject the replacement until you register its new public key on that Host."),
                        button: String(localized: "Replace RSA Key"), cancel: String(localized: "Cancel")))
            case .unavailable, .notLoaded:
                section.keyProblem = .init(label: String(localized: "RSA Key unavailable"), action: String(localized: "Try Again"), confirmation: nil)
            }
            section.footer = String(localized: "Register this public key wherever the Host accepts SSH identities. The private key never leaves this device.")
        case .password:
            section.password = String(localized: "Password (blank keeps current)")
        }
        return section
    }

    // MARK: Wire types

    private struct FormReference: Codable {
        let hostId: String
    }

    private struct FieldEdit: Decodable {
        let field: String
        let value: String
    }

    private struct RouteFieldEdit: Decodable {
        let route: String
        let field: String
        let value: String
    }

    private struct RouteReference: Decodable {
        let route: String
    }

    private struct RoutesEditing: Decodable {
        let editing: Bool
    }

    private struct RouteMove: Decodable {
        let from: Int
        let to: Int
    }

    private struct NewRouteReply: Encodable {
        let route: String
    }

    private struct SaveReply: Encodable {
        let saved: Bool
    }

    private struct HostFormSnapshot: Encodable {
        let hostId: String?
        let form: Form?

        struct Form: Encodable {
            let title: String
            let cancel: String
            let save: String
            let canSave: Bool
            let unsaved: Bool
            let fills: Int
            let host: HostSection
            let routes: Routes
            let auth: Auth
            let pages: [Page]
            let newRoute: Page?
            let alert: Alert?
        }

        struct HostSection: Encodable {
            let header: String
            let name: BridgeRouteFields.Field
            let icon: Icon
            let user: BridgeRouteFields.Field

            struct Icon: Encodable {
                let title: String
                let selected: String
                let choices: [Choice]

                struct Choice: Encodable {
                    let icon: String
                    let title: String
                    let symbol: String
                }
            }
        }

        struct Routes: Encodable {
            let header: String
            let toggle: Toggle?
            let editing: Bool
            let rows: [Row]
            let delete: String?
            let addRoute: String?
            let footer: String

            struct Toggle: Encodable {
                let title: String
                let label: String
            }

            struct Row: Encodable {
                let route: String
                let kind: String
                let title: String
                let subtitle: String
                let valid: Bool
            }
        }

        struct Auth: Encodable {
            let header: String
            let method: String
            let methods: [Method]
            var password: String?
            var key: Key?
            var keyProblem: KeyProblem?
            var footer: String?

            struct Method: Encodable {
                let method: String
                let title: String
            }

            struct Key: Encodable {
                let line: String
                let copy: String
                let copied: String
            }

            struct KeyProblem: Encodable {
                let label: String
                let action: String
                let confirmation: Confirmation?
            }

            struct Confirmation: Encodable {
                let title: String
                let message: String
                let button: String
                let cancel: String
            }
        }

        struct Page: Encodable {
            let route: String
            let title: String
            let fields: BridgeRouteFields.Snapshot
            let delete: String?
            let save: String?
            let canSave: Bool?
        }

        struct Alert: Encodable {
            let title: String
            let message: String
            let button: String
        }
    }
}
