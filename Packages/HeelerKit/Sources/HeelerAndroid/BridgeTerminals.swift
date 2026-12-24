import Foundation
import HeelerCore
import HeelerDomain

/// One open terminal: an AttachTerminalStore, as AgentTerminalView and
/// ShellTerminalView hold one, with the Kotlin emulator in place of the
/// libghostty view as its byte sink.
@MainActor
final class BridgeTerminal: TerminalByteSink {
    let number: Int
    let hostID: Host.ID
    let paneID: String
    let store: AttachTerminalStore
    var watches: [any Resendable] = []
    private let output: @MainActor (Int, Data) -> Void

    init(number: Int, hostID: Host.ID, paneID: String, store: AttachTerminalStore, output: @escaping @MainActor (Int, Data) -> Void) {
        self.number = number
        self.hostID = hostID
        self.paneID = paneID
        self.store = store
        self.output = output
    }

    func receive(_ data: Data) {
        output(number, data)
    }
}

/// Terminals (BRIDGE.md, "Terminals").
extension HeelerBridge {
    func performTerminalCommand(_ command: String, _ data: Data, _ core: Core) async throws -> Data {
        switch command {
        case "terminal.open":
            let arguments = try BridgeWire.decode(TerminalOpen.self, from: data)
            let host = try record(arguments.hostId, core)
            guard Self.isSupportedHost(host) else {
                throw BridgeError(code: "refused", message: Self.unsupportedHostMessage)
            }
            guard
                let pane = core.console.terminals.first(where: { $0.hostID == host.id && $0.paneID == arguments.paneId })
            else {
                throw BridgeError.notFound("pane \(arguments.paneId) on host \(arguments.hostId)")
            }
            let target: TerminalAttachTarget = pane.isAgent ? .agentPane(pane.paneID) : .terminal(pane.terminalID)
            let number = openTerminal(
                target, hostID: host.id, paneID: pane.paneID, columns: arguments.columns, rows: arguments.rows, core)
            return BridgeWire.encode(Opened(terminal: number, paneId: pane.paneID))
        case "terminal.new":
            let arguments = try BridgeWire.decode(TerminalNew.self, from: data)
            let host = try record(arguments.hostId, core)
            guard Self.isSupportedHost(host) else {
                throw BridgeError(code: "refused", message: Self.unsupportedHostMessage)
            }
            let panes = core.console.terminals.filter { $0.hostID == host.id }
            guard
                let workspaceID = arguments.workspaceId ?? panes.first?.workspaceID,
                let cwd = arguments.cwd ?? panes.first(where: { $0.workspaceID == workspaceID })?.cwd
            else {
                throw BridgeError(code: "refused", message: String(localized: "the host has no workspace to open a terminal in"))
            }
            let identity: ShellTerminalIdentity
            do {
                identity = try await core.console.createShellTerminal(
                    ShellTerminalCreationRequest(workspaceID: workspaceID, cwd: cwd), on: host.id)
            } catch {
                throw BridgeError(code: "failed", message: AttachTerminalStore.message(for: error))
            }
            let number = openTerminal(
                .terminal(identity.terminalID), hostID: host.id, paneID: identity.paneID,
                columns: arguments.columns, rows: arguments.rows, core)
            return BridgeWire.encode(Opened(terminal: number, paneId: identity.paneID))
        case "terminal.closePane":
            // The shell screen's Close Terminal: the pane on the Host, ending what runs in it.
            let arguments = try BridgeWire.decode(PaneReference.self, from: data)
            let host = try record(arguments.hostId, core)
            guard core.console.capabilities(for: host.id).closeTab else {
                throw BridgeError(code: "refused", message: String(localized: "this Host cannot close terminals"))
            }
            do {
                try await core.console.closePane(arguments.paneId, on: host.id, keepingTo: core.console.corePin(on: host.id))
            } catch {
                throw BridgeError(code: "failed", message: AttachTerminalStore.message(for: error))
            }
        case "terminal.closeRow":
            // The Terminals list's close, after its confirmation: the tab, its
            // workspace or the pane, as the row's `close` says.
            let terminal = try consoleTerminal(try BridgeWire.decode(PaneReference.self, from: data), core)
            guard core.console.capabilities(for: terminal.hostID).closeTab else {
                throw BridgeError(code: "refused", message: String(localized: "this Host cannot close terminals"))
            }
            do {
                try await core.console.closeTerminal(terminal)
            } catch {
                throw BridgeError(code: "failed", message: ConsoleStore.tabCloseFailureMessage(for: error))
            }
        case "terminal.renameTab":
            let rename = try BridgeWire.decode(TabRename.self, from: data)
            let terminal = try consoleTerminal(PaneReference(hostId: rename.hostId, paneId: rename.paneId), core)
            let console = core.console, hostID = terminal.hostID
            guard console.capabilities(for: hostID).renamesExistingTabs else {
                throw BridgeError(code: "refused", message: String(localized: "this Host cannot rename the tab"))
            }
            let instance = console.hostCores[hostID]
            let store = RenameStore(subject: .tab, currentValue: terminal.tabLabel ?? "") { label in
                try await console.renameTab(terminal.tabID, label: label ?? "", on: hostID, keepingTo: instance)
            }
            store.input = rename.name
            guard store.canSubmit else {
                throw BridgeError(code: "refused", message: store.validationMessage ?? String(localized: "Enter a name."))
            }
            await store.submit()
            if case .failed(let message) = store.state { throw BridgeError(code: "failed", message: message) }
        case "terminal.retry":
            try terminal(try BridgeWire.decode(TerminalReference.self, from: data).terminal).store.retry()
        case "terminal.close":
            let terminal = try terminal(try BridgeWire.decode(TerminalReference.self, from: data).terminal)
            terminals[terminal.number] = nil
            for watch in terminal.watches { dropWatch(watch) }
            await terminal.store.stop()
            send(Event(type: "terminal", body: TerminalSnapshot(terminal: terminal.number, status: "closed")))
        default:
            throw BridgeError.unknownCommand(command)
        }
        return done()
    }

    private func openTerminal(
        _ target: TerminalAttachTarget, hostID: Host.ID, paneID: String, columns: Int, rows: Int, _ core: Core
    ) -> Int {
        let number = takeNumber()
        let console = core.console
        let store = AttachTerminalStore(
            target: target, takeover: true,
            transportGeneration: console.hostConnectionGenerations[hostID],
            runTerminal: console.terminalRunner(for: hostID))
        let terminal = BridgeTerminal(number: number, hostID: hostID, paneID: paneID, store: store) { [weak self] number, data in
            self?.emit(.terminalOutput(number, data))
        }
        store.feed.attach(terminal)
        terminals[number] = terminal
        terminal.watches.append(
            feed { BridgeWire.encode(Event(type: "terminal", body: Self.terminalSnapshot(number, store.status))) })
        // A terminal that gave up while its Host was away tries again once
        // the Host is back, as AgentAttachStore does on a new transport.
        terminal.watches.append(
            watch({ console.hostConnectionGenerations[hostID] }) { _ in
                if case .ended = store.status { store.retry() }
            })
        store.viewDidResize(cols: columns, rows: rows)
        return number
    }

    private func terminal(_ number: Int) throws -> BridgeTerminal {
        guard let terminal = terminals[number] else { throw BridgeError.notFound("terminal \(number)") }
        return terminal
    }

    private static func terminalSnapshot(_ number: Int, _ status: AttachTerminalStore.Status) -> TerminalSnapshot {
        switch status {
        case .waitingForSize: TerminalSnapshot(terminal: number, status: "waitingForSize")
        case .connecting: TerminalSnapshot(terminal: number, status: "connecting")
        case .live: TerminalSnapshot(terminal: number, status: "live")
        case .reconnecting: TerminalSnapshot(terminal: number, status: "reconnecting")
        case .ended(let message): TerminalSnapshot(terminal: number, status: "ended", message: message)
        case .restarting: TerminalSnapshot(terminal: number, status: "restarting")
        case .finished: TerminalSnapshot(terminal: number, status: "finished")
        case .stopped: TerminalSnapshot(terminal: number, status: "stopped")
        }
    }

    // MARK: Wire types

    private struct TerminalOpen: Decodable {
        let hostId: String
        let paneId: String
        let columns: Int
        let rows: Int
    }

    private struct TerminalNew: Decodable {
        let hostId: String
        let workspaceId: String?
        let cwd: String?
        let columns: Int
        let rows: Int
    }

    private struct PaneReference: Decodable {
        let hostId: String
        let paneId: String
    }

    private struct TabRename: Decodable {
        let hostId: String
        let paneId: String
        let name: String
    }

    private func consoleTerminal(_ reference: PaneReference, _ core: Core) throws -> ConsoleTerminal {
        let host = try record(reference.hostId, core)
        guard let terminal = core.console.terminals.first(where: { $0.hostID == host.id && $0.paneID == reference.paneId })
        else { throw BridgeError.notFound("terminal \(reference.paneId) on host \(reference.hostId)") }
        return terminal
    }

    private struct TerminalReference: Decodable {
        let terminal: Int
    }

    private struct Opened: Encodable {
        let terminal: Int
        let paneId: String
    }

    private struct TerminalSnapshot: Encodable {
        let terminal: Int
        let status: String
        var message: String?
    }
}
