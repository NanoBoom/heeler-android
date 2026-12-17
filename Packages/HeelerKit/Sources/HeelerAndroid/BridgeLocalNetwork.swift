import Foundation
import Observation
import HeelerCore

/// "Find on Local Network" (iOS's LocalMachinePickerView): the
/// `LocalMachinePickerModel` of the open sheet, and what a pick fills.
@MainActor
final class BridgeLocalSearch {
    let model: LocalMachinePickerModel
    let onPick: @MainActor (ResolvedMachine) -> Void

    init(model: LocalMachinePickerModel, onPick: @escaping @MainActor (ResolvedMachine) -> Void) {
        self.model = model
        self.onPick = onPick
    }
}

/// `BonjourServiceBrowser.backend` on Android: Kotlin's NsdManager searches
/// for `_ssh._tcp` and resolves a pick, asked over `bonjour` and
/// `bonjourResolve` events and answered with `bonjour.*` commands
/// (BRIDGE.md, "Local network").
@MainActor
final class BridgeBonjour {
    private let send: @MainActor (Data) -> Void
    private var search: (token: Int, continuation: AsyncThrowingStream<LocalBrowseUpdate, Error>.Continuation)?
    private var resolves: [Int: CheckedContinuation<ResolvedMachine, Error>] = [:]
    private var next = 1

    init(send: @escaping @MainActor (Data) -> Void) {
        self.send = send
    }

    /// How long a pick waits for an address, as on Apple.
    static let resolveTimeout: Duration = .seconds(5)

    func startSearch(_ continuation: AsyncThrowingStream<LocalBrowseUpdate, Error>.Continuation) -> Int {
        search?.continuation.finish()
        let token = take()
        search = (token, continuation)
        send(BridgeWire.encode(Event(type: "bonjour", body: Search(searching: true))))
        return token
    }

    func stopSearch(_ token: Int) {
        guard search?.token == token else { return }
        search = nil
        send(BridgeWire.encode(Event(type: "bonjour", body: Search(searching: false))))
    }

    func found(_ machines: [DiscoveredMachine]) {
        search?.continuation.yield(.machines(machines.sorted { $0.name.localizedCaseInsensitiveCompare($1.name) == .orderedAscending }))
    }

    func waiting() {
        search?.continuation.yield(.waiting(permissionDenied: false))
    }

    func failed(_ message: String) {
        search?.continuation.finish(throwing: LocalDiscoveryError.failed(message))
    }

    func resolve(_ machine: DiscoveredMachine) async throws -> ResolvedMachine {
        let request = take()
        return try await withTaskCancellationHandler {
            try await withCheckedThrowingContinuation { continuation in
                resolves[request] = continuation
                send(BridgeWire.encode(Event(
                    type: "bonjourResolve",
                    body: ResolveRequest(request: request, name: machine.name, serviceType: machine.type, domain: machine.domain))))
                Task {
                    try? await Task.sleep(for: Self.resolveTimeout)
                    self.finish(request, .failure(LocalDiscoveryError.timedOut))
                }
            }
        } onCancel: {
            Task { @MainActor in self.finish(request, .failure(CancellationError())) }
        }
    }

    /// Kotlin's answer: the service's addresses, of which the first IPv4
    /// becomes the Route's, else a routable IPv6 without its scope.
    func resolved(_ request: Int, name: String, addresses: [String], port: Int) {
        let bare = addresses.map { $0.split(separator: "%", maxSplits: 1).first.map(String.init) ?? $0 }
        let ipv6 = bare.filter { $0.contains(":") }
        let result: Result<ResolvedMachine, Error> =
            if let address = bare.first(where: { !$0.contains(":") }) ?? ipv6.first(where: { !DiscoveredAddress.isLinkLocal($0) }) {
                .success(ResolvedMachine(name: name, address: address, port: port))
            } else {
                .failure(ipv6.isEmpty ? LocalDiscoveryError.noAddress : LocalDiscoveryError.linkLocalOnly)
            }
        finish(request, result)
    }

    func resolveFailed(_ request: Int, _ message: String) {
        finish(request, .failure(LocalDiscoveryError.failed(message)))
    }

    private func finish(_ request: Int, _ result: Result<ResolvedMachine, Error>) {
        resolves.removeValue(forKey: request)?.resume(with: result)
    }

    private func take() -> Int {
        defer { next += 1 }
        return next
    }

    private struct Search: Encodable {
        let searching: Bool
    }

    private struct ResolveRequest: Encodable {
        let request: Int
        let name: String
        let serviceType: String
        let domain: String
    }

    /// The `LocalServiceBrowsing` the picker model calls off the main actor.
    struct Browser: LocalServiceBrowsing {
        let hub: BridgeBonjour

        func updates() -> AsyncThrowingStream<LocalBrowseUpdate, Error> {
            AsyncThrowingStream { continuation in
                let started = Task { @MainActor in hub.startSearch(continuation) }
                continuation.onTermination = { _ in
                    Task { @MainActor in
                        let token = await started.value
                        hub.stopSearch(token)
                    }
                }
            }
        }

        func resolve(_ machine: DiscoveredMachine) async throws -> ResolvedMachine {
            try await hub.resolve(machine)
        }
    }
}

/// The Local Network sheet and the NsdManager seam (BRIDGE.md, "Local network").
extension HeelerBridge {
    func openLocalSearch(onPick: @escaping @MainActor (ResolvedMachine) -> Void) {
        localSearch?.model.stop()
        let search = BridgeLocalSearch(model: LocalMachinePickerModel(browser: BridgeBonjour.Browser(hub: bonjour)), onPick: onPick)
        localSearch = search
        search.model.start()
    }

    func performLocalNetworkCommand(_ command: String, _ data: Data, _ core: Core) async throws -> Data {
        if command.hasPrefix("bonjour.") {
            try answerBonjour(command, data)
            return done()
        }
        guard let search = localSearch else {
            throw BridgeError(code: "refused", message: "no Local Network sheet is open")
        }
        switch command {
        case "localNetwork.pick":
            let machineID = try BridgeWire.decode(MachineChoice.self, from: data).machine
            guard let machine = search.model.machines.first(where: { $0.id == machineID }) else {
                throw BridgeError.notFound("machine \(machineID)")
            }
            search.model.pick(machine) { [weak self, weak search] resolved in
                guard let self, let search, self.localSearch === search else { return }
                search.onPick(resolved)
                search.model.stop()
                self.localSearch = nil
            }
        case "localNetwork.retry":
            search.model.retry()
        case "localNetwork.close":
            search.model.stop()
            localSearch = nil
        default:
            throw BridgeError.unknownCommand(command)
        }
        return done()
    }

    private func answerBonjour(_ command: String, _ data: Data) throws {
        switch command {
        case "bonjour.found":
            let found = try BridgeWire.decode(Found.self, from: data).machines
            bonjour.found(found.map { DiscoveredMachine(name: $0.name, type: $0.serviceType, domain: $0.domain) })
        case "bonjour.waiting":
            bonjour.waiting()
        case "bonjour.failed":
            bonjour.failed(try BridgeWire.decode(Failure.self, from: data).message)
        case "bonjour.resolved":
            let answer = try BridgeWire.decode(Resolved.self, from: data)
            if let message = answer.failure {
                bonjour.resolveFailed(answer.request, message)
            } else {
                bonjour.resolved(answer.request, name: answer.name, addresses: answer.addresses ?? [], port: answer.port ?? 22)
            }
        default:
            throw BridgeError.unknownCommand(command)
        }
    }

    func localNetworkSnapshot() -> Data {
        guard let search = localSearch else {
            return BridgeWire.encode(Event(type: "localNetwork", body: LocalNetworkSnapshot(sheet: nil)))
        }
        let model = search.model
        var sheet = LocalNetworkSnapshot.Sheet(title: String(localized: "Local Network"), cancel: String(localized: "Cancel"))
        if let error = model.searchError {
            sheet.searchError = .init(message: error.message, retry: String(localized: "Try Again"))
        } else {
            sheet.machines = model.machines.map { .init(machine: $0.id, name: $0.name) }
            if model.machines.isEmpty {
                sheet.placeholder = model.isSearching
                    ? .init(text: String(localized: "Looking for machines…"), searching: true)
                    : .init(text: String(localized: "No machines found"), searching: false)
            }
            sheet.resolving = model.resolvingID
            sheet.footer = (model.waitingHint.map { hint in
                [hint == .permissionDenied
                    ? String(localized: "Waiting for Local Network access. Allow it when asked, or turn it on for Heeler in Settings.")
                    : String(localized: "Waiting for the network…")]
            } ?? []) + [String(localized: "Machines that offer SSH on this network. Heeler saves the IP address, so the Route still works away from this network's name service.")]
        }
        sheet.resolveError = model.resolveError?.message
        return BridgeWire.encode(Event(type: "localNetwork", body: LocalNetworkSnapshot(sheet: sheet)))
    }

    // MARK: Wire types

    private struct MachineChoice: Decodable {
        let machine: String
    }

    private struct Found: Decodable {
        struct Machine: Decodable {
            let name: String
            let serviceType: String
            let domain: String
        }

        let machines: [Machine]
    }

    private struct Failure: Decodable {
        let message: String
    }

    private struct Resolved: Decodable {
        let request: Int
        let name: String
        let addresses: [String]?
        let port: Int?
        let failure: String?
    }

    private struct LocalNetworkSnapshot: Encodable {
        let sheet: Sheet?

        struct Sheet: Encodable {
            let title: String
            let cancel: String
            var searchError: SearchError?
            var machines: [Machine]?
            var placeholder: Placeholder?
            var resolving: String?
            var footer: [String]?
            var resolveError: String?
        }

        struct SearchError: Encodable {
            let message: String
            let retry: String
        }

        struct Machine: Encodable {
            let machine: String
            let name: String
        }

        struct Placeholder: Encodable {
            let text: String
            let searching: Bool
        }
    }
}
