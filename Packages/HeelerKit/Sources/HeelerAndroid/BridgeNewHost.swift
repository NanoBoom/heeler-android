import Foundation
import Observation
import HeelerCore
import HeelerDomain

/// Add Host as iOS's `NewHostWizardView` keeps it: the wizard and its draft,
/// the RSA Key line once it was asked for, and the record a save that left
/// Servers off still points at until its alert is dismissed.
@MainActor
@Observable
final class BridgeNewHost {
    let wizard: NewHostWizard
    @ObservationIgnored let dependencies: HostOnboardingDependencies
    /// Bumped whenever Swift changes a text field itself (a machine found on
    /// the local network, a peer chosen): Kotlin then reads its fields again.
    var fills = 0
    var rsaKey = BridgeAuthentication.RSAKey.notLoaded
    /// The Host was saved but a Server did not turn on: the sheet closes
    /// once the alert saying so is dismissed.
    var savedMember: Host.ID?
    var keyAlert: (title: String, message: String)?

    init(wizard: NewHostWizard, dependencies: HostOnboardingDependencies) {
        self.wizard = wizard
        self.dependencies = dependencies
    }

    /// The route More Options and the address field edit.
    var routeID: HostRouteDraft.ID? { wizard.draft.routes.first?.id }
}

/// Add Host (BRIDGE.md, "Add Host"): iOS's `NewHostWizardView` step by step,
/// in its words: Connect, Trust, Servers, and the More Options page.
extension HeelerBridge {
    func performNewHostCommand(_ command: String, _ data: Data, _ core: Core) async throws -> Data {
        if command == "onboarding.open" {
            let request = try BridgeWire.decode(OpenRequest.self, from: data)
            await openNewHost(prefill: try prefill(request, core), preferredServer: nil, core)
            return done()
        }
        guard let adding = onboarding else {
            throw BridgeError(code: "refused", message: "no Add Host is open")
        }
        let wizard = adding.wizard
        switch command {
        case "onboarding.close":
            await closeNewHost()
        case "onboarding.set":
            let edit = try BridgeWire.decode(FieldEdit.self, from: data)
            switch edit.field {
            case "address": wizard.draft.address = edit.value
            case "user": wizard.draft.username = edit.value
            case "password": wizard.draft.password = edit.value
            case "name": wizard.draft.name = edit.value
            case "auth":
                wizard.draft.authMethod = try authMethod(edit.value)
                if wizard.draft.authMethod == .rsaKey, adding.rsaKey == .notLoaded { adding.rsaKey = .load(core.credentials) }
            default: throw BridgeError.badArguments("no field \(edit.field)")
            }
        case "onboarding.setRoute":
            let edit = try BridgeWire.decode(FieldEdit.self, from: data)
            guard !wizard.draft.routes.isEmpty else { throw BridgeError.notFound("route") }
            try BridgeRouteFields.set(edit.field, edit.value, on: &wizard.draft.routes[0]) { try overlayNetwork($0, core).id }
        case "onboarding.findLocal":
            guard let routeID = adding.routeID else { throw BridgeError.notFound("route") }
            openLocalSearch { [weak adding] machine in
                guard let adding else { return }
                adding.wizard.draft.applyDiscoveredMachine(machine, toRoute: routeID)
                adding.fills += 1
            }
        case "onboarding.choosePeer":
            guard let route = wizard.draft.routes.first, let networkID = route.overlayNetworkID,
                let network = core.overlays.network(networkID)
            else {
                throw BridgeError(code: "refused", message: "the route goes through no overlay network")
            }
            openOverlayPeers(network: network, route: route, otherHosts: core.hostStore.hosts, core) { [weak adding] candidate, style in
                guard let adding else { return }
                adding.wizard.draft.applyOverlayPeer(candidate, style: style, toRoute: route.id)
                adding.fills += 1
            }
        case "onboarding.retryKey":
            adding.rsaKey = .load(core.credentials)
        case "onboarding.replaceKey":
            if let replaced = BridgeAuthentication.RSAKey.replaced(core.credentials) {
                adding.rsaKey = replaced
            } else {
                adding.keyAlert = BridgeAuthentication.replacementFailed
            }
        case "onboarding.connect":
            guard wizard.step == .connect, wizard.canConnect else {
                throw BridgeError(code: "refused", message: "the Host needs an address, a user and, for a password login, a password")
            }
            Task { await wizard.connect() }
        case "onboarding.trust":
            guard wizard.scanner.pendingFingerprint != nil else {
                throw BridgeError(code: "refused", message: "no host key is waiting for an answer")
            }
            wizard.trust()
        case "onboarding.decline":
            wizard.declineTrust()
            await closeNewHost()
        case "onboarding.back":
            wizard.backToConnect()
        case "onboarding.toggle":
            let server = try BridgeWire.decode(ServerChoice.self, from: data)
            guard let kind = ServerKind(rawValue: server.kind) else { throw BridgeError.badArguments("no server kind \(server.kind)") }
            guard kind == .herdrCore else {
                throw BridgeError(code: "refused", message: Self.unsupportedHostMessage)
            }
            let key = HostServerKey(kind: kind, name: server.name)
            guard wizard.scan?.servers.contains(where: { $0.key == key }) == true, !wizard.isAlreadyOn(key) else {
                throw BridgeError(code: "refused", message: "not a Server this look found off")
            }
            if wizard.checked.contains(key) { wizard.checked.remove(key) } else { wizard.checked.insert(key) }
        case "onboarding.scanAgain":
            Task { await wizard.scanAgain() }
        case "onboarding.finish":
            let switcher = HostServerSwitch(catalog: core.hostStore, dependencies: adding.dependencies)
            guard let member = await wizard.finish(switcher: switcher, discoveries: HostServerDiscoveryStore.shared) else {
                throw BridgeError(code: "failed", message: wizard.saveFailure ?? "the Host could not be saved")
            }
            if wizard.saveFailure == nil {
                await closeNewHost()
            } else {
                adding.savedMember = member
            }
            return BridgeWire.encode(Saved(hostId: member.uuidString))
        case "onboarding.dismissAlert":
            adding.keyAlert = nil
            wizard.dismissSaveFailure()
            if adding.savedMember != nil { await closeNewHost() }
        default:
            throw BridgeError.unknownCommand(command)
        }
        return done()
    }

    /// Opens Add Host on `prefill`, closing one still open.
    func openNewHost(prefill: HostDraft?, preferredServer: HostServerKey?, _ core: Core) async {
        await closeNewHost()
        let dependencies = hostOnboardingDependencies(core)
        let wizard = NewHostWizard(
            catalog: core.hostStore, dependencies: dependencies, prefill: prefill, preferredServer: preferredServer)
        let adding = BridgeNewHost(wizard: wizard, dependencies: dependencies)
        if wizard.draft.authMethod == .rsaKey { adding.rsaKey = .load(core.credentials) }
        onboarding = adding
    }

    /// The sheet is going away: a key trusted for a Host never saved is forgotten.
    private func closeNewHost() async {
        guard let adding = onboarding else { return }
        onboarding = nil
        localSearch?.model.stop()
        localSearch = nil
        closeOverlayPeers()
        await adding.wizard.close()
    }

    /// A tailnet machine from an Overlay Network's Machines, as iOS's Add
    /// Host… on a peer fills the form: its address, its name, the network.
    private func prefill(_ request: OpenRequest, _ core: Core) throws -> HostDraft? {
        guard let networkID = request.network else { return nil }
        let network = try overlayNetwork(networkID, core)
        guard let peerID = request.peer,
            let peer = core.overlays.details[network.id]?.peers?.first(where: { $0.id == peerID })
        else {
            throw BridgeError.notFound("peer \(request.peer ?? "")")
        }
        var draft = HostDraft()
        draft.routes = [HostRouteDraft()]
        draft.overlayNetworkID = network.id
        draft.applyOverlayPeer(OverlayPeerCandidate(peer: peer), style: .ipAddress, toRoute: draft.routes[0].id)
        return draft
    }

    // MARK: Snapshot

    func onboardingSnapshot(_ core: Core) -> Data {
        BridgeWire.encode(Event(type: "onboarding", body: NewHostSnapshot(wizard: onboarding.map { wizardSnapshot($0, core) })))
    }

    private func wizardSnapshot(_ adding: BridgeNewHost, _ core: Core) -> NewHostSnapshot.Wizard {
        let wizard = adding.wizard
        let step = wizard.step
        let (primary, secondary) = actions(wizard)
        let keyboard: NewHostSnapshot.Button? =
            switch step {
            case .connect:
                .init(
                    title: wizard.failure != nil ? String(localized: "Try Again") : String(localized: "Connect"),
                    command: "connect", enabled: wizard.canConnect && !wizard.isConnecting)
            case .servers:
                .init(title: String(localized: "Save"), command: "finish", enabled: !wizard.isSaving && !wizard.isScanningAgain)
            case .trust:
                nil
            }
        let alert: NewHostSnapshot.Alert? =
            if let key = adding.keyAlert {
                .init(title: key.title, message: key.message, button: String(localized: "OK"))
            } else if let failure = wizard.saveFailure {
                .init(title: String(localized: "Could Not Finish"), message: failure, button: String(localized: "OK"))
            } else {
                nil
            }
        let steps = NewHostWizard.Step.allCases
        return .init(
            id: wizard.recordID.uuidString, title: String(localized: "New Host"), step: Self.stepName(step),
            steps: .init(
                current: step.rawValue, titles: steps.map(Self.stepTitle),
                label: String(localized: "Step \(step.rawValue + 1) of \(steps.count), \(Self.stepTitle(step))")),
            leading: step == .trust
                ? .init(title: String(localized: "Back"), command: "back")
                : .init(title: String(localized: "Cancel"), command: "close"),
            // Past the first step a swipe would throw away a trusted key or a finished look without a word.
            dismissible: step == .connect && !wizard.isConnecting,
            keyboard: keyboard, primary: primary, secondary: secondary, fills: adding.fills,
            connect: step == .connect ? connectSection(adding, core) : nil,
            trust: step == .trust ? trustSection(wizard) : nil,
            servers: step == .servers ? serversSection(wizard) : nil,
            moreOptions: wizard.draft.routes.first.map { route in
                .init(
                    title: String(localized: "Route 1"),
                    fields: BridgeRouteFields.snapshot(route, authMethod: wizard.draft.authMethod, core))
            },
            alert: alert)
    }

    private static func stepName(_ step: NewHostWizard.Step) -> String {
        switch step {
        case .connect: "connect"
        case .trust: "trust"
        case .servers: "servers"
        }
    }

    private static func stepTitle(_ step: NewHostWizard.Step) -> String {
        switch step {
        case .connect: String(localized: "Connect")
        case .trust: String(localized: "Trust")
        case .servers: String(localized: "Servers")
        }
    }

    /// The bottom bar's buttons, as `NewHostWizardView.actionBar` picks them.
    private func actions(_ wizard: NewHostWizard) -> (NewHostSnapshot.Button, NewHostSnapshot.Button?) {
        switch wizard.step {
        case .connect:
            if wizard.failure != nil, !wizard.isConnecting {
                // A Host that is in the catalog is saved already.
                return (
                    .init(title: String(localized: "Try Again"), command: "connect", enabled: wizard.canConnect),
                    wizard.existing == nil
                        ? .init(title: String(localized: "Save Without Connecting"), command: "finish", enabled: wizard.canConnect) : nil)
            }
            return (
                .init(
                    title: wizard.isConnecting ? String(localized: "Connecting…") : String(localized: "Connect"),
                    command: "connect", enabled: wizard.canConnect, busy: wizard.isConnecting),
                nil)
        case .trust:
            if wizard.isLookingAfterTrust {
                return (.init(title: String(localized: "Looking for servers…"), command: "trust", enabled: false, busy: true), nil)
            }
            return (
                .init(title: String(localized: "Trust and Continue"), command: "trust"),
                .init(title: String(localized: "Don't Trust"), command: "decline"))
        case .servers:
            let idle = !wizard.isScanningAgain && !wizard.isSaving
            guard wizard.scan?.servers.isEmpty == true else {
                return (.init(title: finishTitle(wizard), command: "finish", enabled: !wizard.isSaving, busy: wizard.isSaving), nil)
            }
            return (
                .init(
                    title: wizard.isScanningAgain ? String(localized: "Looking for servers…") : String(localized: "Scan Again"),
                    command: "scanAgain", enabled: idle, busy: wizard.isScanningAgain),
                .init(title: finishTitle(wizard), command: "finish", enabled: idle))
        }
    }

    /// Nothing is added to a Host that is in the catalog: its Servers turn on.
    /// iOS's catalog gives the plural forms; off Apple there is none, so the
    /// one-Server titles are their own strings.
    private func finishTitle(_ wizard: NewHostWizard) -> String {
        let count = wizard.checkedCount
        if wizard.existing != nil {
            switch count {
            case 0: return String(localized: "Done")
            case 1: return String(localized: "Turn On 1 Server")
            default: return String(localized: "Turn On \(count) Servers")
            }
        }
        switch count {
        case 0: return String(localized: "Add Host Without Servers")
        case 1: return String(localized: "Add Host with 1 Server")
        default: return String(localized: "Add Host with \(count) Servers")
        }
    }

    private func connectSection(_ adding: BridgeNewHost, _ core: Core) -> NewHostSnapshot.Connect {
        let wizard = adding.wizard
        let draft = wizard.draft
        let failure = wizard.failure.map { failure in
            let copy = BridgeFailureCopy(failure, authMethod: draft.authMethod, inWizard: true)
            let rejected = BridgeFailureCopy.isAuthenticationFailure(failure)
            return NewHostSnapshot.Failure(
                summary: failure.summary, brief: copy.brief, detail: copy.detail,
                details: String(localized: "Details"), hideDetails: String(localized: "Hide Details"),
                copyDeviceKey: rejected && draft.authMethod == .deviceKey
                    ? .init(title: String(localized: "Copy Device Key"), copied: String(localized: "Copied"), text: core.devicePublicKey)
                    : nil,
                switchToPassword: rejected && draft.authMethod != .password ? String(localized: "Switch to Password") : nil,
                signIn: failure.overlayLoginURL.map { .init(title: String(localized: "Open Sign-In Link"), url: $0.absoluteString) })
        }
        return .init(
            failure: failure,
            address: .init(
                header: String(localized: "Address"),
                address: .init(value: draft.address, placeholder: String(localized: "Address")),
                findLocal: String(localized: "Find on Local Network"),
                user: .init(value: draft.username, placeholder: String(localized: "User")),
                moreOptions: String(localized: "More Options"),
                footer: moreOptionsHint(draft, core)),
            auth: BridgeAuthentication.snapshot(
                draft.authMethod, rsaKey: adding.rsaKey, passwordPrompt: String(localized: "Password"), core),
            enabled: !wizard.isConnecting)
    }

    /// What More Options holds, naming the port the route uses now and the
    /// Overlay Network or Jump Host it already goes through.
    private func moreOptionsHint(_ draft: HostDraft, _ core: Core) -> String {
        let route = draft.primaryRoute
        var parts = [String(localized: "Port \(route.port).")]
        if let networkID = route.overlayNetworkID {
            if let network = core.overlays.network(networkID) {
                parts.append(String(localized: "Over overlay network “\(network.displayName)”."))
            } else {
                parts.append(String(localized: "Over an overlay network that no longer exists."))
            }
        }
        if route.usesJumpHost {
            parts.append(String(localized: "Through the Jump Host \(route.jumpAddress)."))
        }
        if parts.count == 1 {
            parts.append(String(localized: "Add a Jump Host or an overlay network under More Options."))
        }
        return parts.joinedAsSentences()
    }

    private func trustSection(_ wizard: NewHostWizard) -> NewHostSnapshot.Trust? {
        wizard.candidate.map { candidate in
            .init(
                title: String(localized: "Trust this Host?"),
                message: String(localized: "First connection to \(candidate.host):\(String(candidate.port)). Verify the fingerprint matches the Host's key before trusting."),
                header: String(localized: "Key Fingerprint"), fingerprint: candidate.fingerprint.displayString,
                copy: String(localized: "Copy the Command That Prints It"), copied: String(localized: "Copied"),
                command: candidate.fingerprint.printCommand,
                footer: String(localized: "Run the command on the Host and compare what it prints with this fingerprint."))
        }
    }

    private func serversSection(_ wizard: NewHostWizard) -> NewHostSnapshot.Servers? {
        guard let scan = wizard.scan else { return nil }
        let platform = scan.isNativeWindows ? "windows" : "macOS"
        let coreServers = scan.servers.filter { $0.key.kind == .herdrCore }
        let coreMissing = scan.missing.filter { $0.kind == .herdrCore }
        let footer: String? =
            if coreServers.isEmpty { nil }
            else if let existing = wizard.existing, wizard.replacesTrustedKey {
                String(localized: "\(existing.name) is already in Heeler. Checked servers are turned on there. Its host key changed, and the key from the Pairing Code replaces the one trusted before.")
            } else if let existing = wizard.existing {
                String(localized: "\(existing.name) is already in Heeler. Checked servers are turned on there.")
            } else {
                String(localized: "Android connects to Herdr Core instances on this machine. Checked servers bring their Agents into Heeler; the rest stay switched off.")
            }
        return .init(
            header: String(localized: "Servers on \(wizard.address)"),
            rows: coreServers.map { server in
                let isOn = wizard.isAlreadyOn(server.key)
                return .init(
                    kind: server.key.kind.rawValue, name: server.key.name, title: server.key.label,
                    subtitle: isOn ? String(localized: "Already on") : server.stateLine,
                    checked: isOn || wizard.checked.contains(server.key), alreadyOn: isOn)
            },
            empty: coreServers.isEmpty
                ? .init(title: String(localized: "No servers found yet"), detail: lookedFor(scan)) : nil,
            footer: footer,
            setUp: coreServers.isEmpty
                ? .init(
                    header: String(localized: "Set One Up"),
                    rows: coreMissing.map { missing in
                        .init(
                            title: missing.kind.displayName, note: missing.note,
                            guide: BridgeSetupGuide.backend(missing.kind).map {
                                .init(title: String(localized: "Setup Guide"), backend: $0, platform: platform)
                            })
                    },
                    footer: String(localized: "Install or start Herdr Core on the Host, then scan again."))
                : nil,
            // A Host that is in the catalog keeps the name it has.
            name: wizard.existing == nil
                ? .init(header: String(localized: "Name"), field: .init(value: wizard.draft.name, placeholder: String(localized: "Name (optional)")))
                : nil,
            savedMachines: scan.savedMachines.isEmpty
                ? nil
                : .init(
                    header: String(localized: "Saved Machines"),
                    rows: scan.savedMachines.map { saved in
                        var parts = [saved.target]
                        if let session = saved.session { parts.append(session) }
                        if !saved.enabled { parts.append(String(localized: "Disabled")) }
                        return .init(title: saved.displayName, subtitle: parts.joined(separator: " · "))
                    },
                    footer: wizard.draft.routes.allSatisfy(\.usesJumpHost)
                        ? String(localized: "This Host connects through a Jump Host, so its herdr saved machines cannot be added through it.")
                        : String(localized: "After saving this Host, open it to add these herdr saved machines through it as a Jump Host.")))
    }

    /// `Heeler looked for Herdr TUI, herdr-core and tmux.` Corelibs
    /// Foundation has no list formatting: an English list.
    private func lookedFor(_ scan: HostServerScan) -> String {
        return String(localized: "Heeler looked for \(ServerKind.herdrCore.displayName).")
    }

    // MARK: Wire types

    private struct OpenRequest: Decodable {
        let network: String?
        let peer: String?
    }

    private struct FieldEdit: Decodable {
        let field: String
        let value: String
    }

    private struct ServerChoice: Decodable {
        let kind: String
        let name: String
    }

    private struct Saved: Encodable {
        let hostId: String
    }

    private struct NewHostSnapshot: Encodable {
        let wizard: Wizard?

        struct Wizard: Encodable {
            let id: String
            let title: String
            let step: String
            let steps: Steps
            /// Cancel, or Back on the Trust step.
            let leading: Button
            /// A swipe may close the sheet.
            let dismissible: Bool
            /// The toolbar's capsule while the keyboard is up, in place of the bottom bar.
            let keyboard: Button?
            let primary: Button
            let secondary: Button?
            let fills: Int
            let connect: Connect?
            let trust: Trust?
            let servers: Servers?
            /// More Options: the first route's page.
            let moreOptions: RoutePage?
            let alert: Alert?
        }

        struct Steps: Encodable {
            let current: Int
            let titles: [String]
            /// What TalkBack reads for the indicator.
            let label: String
        }

        /// A button and the `onboarding.<command>` it sends.
        struct Button: Encodable {
            let title: String
            let command: String
            var enabled = true
            var busy = false
        }

        struct Connect: Encodable {
            let failure: Failure?
            let address: Address
            let auth: BridgeAuthentication.Snapshot
            /// False while connecting.
            let enabled: Bool
        }

        struct Failure: Encodable {
            let summary: String
            let brief: String
            let detail: String?
            let details: String
            let hideDetails: String
            let copyDeviceKey: Copy?
            let switchToPassword: String?
            let signIn: Link?
        }

        struct Copy: Encodable {
            let title: String
            let copied: String
            let text: String
        }

        struct Link: Encodable {
            let title: String
            let url: String
        }

        struct Address: Encodable {
            let header: String
            let address: BridgeRouteFields.Field
            let findLocal: String
            let user: BridgeRouteFields.Field
            let moreOptions: String
            let footer: String
        }

        struct Trust: Encodable {
            let title: String
            let message: String
            let header: String
            let fingerprint: String
            let copy: String
            let copied: String
            let command: String
            let footer: String
        }

        struct Servers: Encodable {
            let header: String
            let rows: [Row]
            /// No Server found: what was looked for.
            let empty: Empty?
            let footer: String?
            let setUp: SetUp?
            let name: Name?
            let savedMachines: SavedMachines?

            struct Row: Encodable {
                let kind: String
                let name: String
                let title: String
                let subtitle: String
                let checked: Bool
                /// On already, on the Host in the catalog: it cannot be unchecked.
                let alreadyOn: Bool
            }

            struct Empty: Encodable {
                let title: String
                let detail: String
            }

            struct SetUp: Encodable {
                let header: String
                let rows: [Missing]
                let footer: String
            }

            struct Missing: Encodable {
                let title: String
                let note: String?
                let guide: Guide?
            }

            struct Guide: Encodable {
                let title: String
                let backend: String
                let platform: String
            }

            struct Name: Encodable {
                let header: String
                let field: BridgeRouteFields.Field
            }

            struct SavedMachines: Encodable {
                let header: String
                let rows: [SavedMachine]
                let footer: String
            }

            struct SavedMachine: Encodable {
                let title: String
                let subtitle: String
            }
        }

        struct RoutePage: Encodable {
            let title: String
            let fields: BridgeRouteFields.Snapshot
        }

        struct Alert: Encodable {
            let title: String
            let message: String
            let button: String
        }
    }
}
