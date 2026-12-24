import Foundation
import Testing
@testable import HeelerAndroid

/// The bridge against the real test host (android/scripts/test-host.sh), in
/// the order the Android app uses it: add a Host, see its agents, attach
/// terminals, read and answer Chat. One bridge per process, as on a phone, so
/// one test walks every step; each step needs the one before. The same walk
/// runs against each backend the host can run (`TestHost.Backend`).
@Suite(.serialized)
@MainActor
struct BridgeEndToEndTests {
    typealias JSON = [String: Any]

    @Test(.enabled(if: TestHost.current != nil, "needs the test host (android/scripts/test-bridge.sh)"))
    func hostsConsoleTerminalsAndChat() async throws {
        let host = try #require(TestHost.current)
        let directory = FileManager.default.temporaryDirectory.appendingPathComponent("bridge-e2e-\(UUID().uuidString)")
        let bridge = BridgeHarness(directory: directory)

        let ready = try await bridge.latest("ready")
        #expect(ready["protocol"] as? Int == 1)
        let devicePublicKey = try #require(ready["devicePublicKey"] as? String)
        #expect(devicePublicKey.hasPrefix("ssh-ed25519 "))
        #expect(try await bridge.call("device.publicKey")["publicKey"] as? String == devicePublicKey)
        try await malformedCommandsGetErrors(bridge)
        try await usageWithoutHosts(bridge)

        try await declinedKeySavesNothing(bridge, host)
        let hostID = try await addHost(bridge, host)
        try await theHostsListReadsTheHostsLoadAndAsksBeforeRemoving(bridge, hostID: hostID)
        try await hostDetailReadsTheHostAsIOSDoes(bridge, host, hostID: hostID)
        try await editHostCarriesTheWholeDraft(bridge, host, hostID: hostID)
        try await serverPageChecksTheServerAsIOSDoes(bridge, host, hostID: hostID)
        try await aNewListenerGetsTheState(bridge, hostID: hostID)
        try await usageReadsTheHost(bridge, host, hostID: hostID)
        let agentPane = try await consoleListsTheAgent(bridge, host, hostID: hostID)
        try await agentListModesFiltersAndSearch(bridge, hostID: hostID, agentPane: agentPane)
        try await newAgentStartsOnTheHost(bridge, hostID: hostID)
        try await agentDetailChromeAndMenu(bridge, host, hostID: hostID, agentPane: agentPane)
        let shellPane = try await consoleListsTheShell(bridge, host, hostID: hostID)
        try await terminalListModesAndSearch(bridge, hostID: hostID, shellPane: shellPane)
        try await newTerminalFormOpensAShellAndCloseEndsIt(bridge, hostID: hostID)
        try await shellTerminalRoundTrips(bridge, hostID: hostID, paneID: shellPane)
        try await deviceKeyLogsIn(bridge, host, hostID: hostID, shellPane: shellPane, key: devicePublicKey)
        try await agentTerminalShowsTheAgent(bridge, hostID: hostID, paneID: agentPane)
        try await newTerminalOpensAWindow(bridge, hostID: hostID)
        try await chatReadsSendsAndAnswers(bridge, hostID: hostID, paneID: agentPane)
        try await reconnectsAfterTheLinkDrops(bridge, host, hostID: hostID, shellPane: shellPane)
        try await backgroundSuspendsAndForegroundReconnects(bridge, hostID: hostID)
        try await editAndRemove(bridge, host, hostID: hostID)
        try await aStoppedServerLeavesItsHostConnected(bridge, host)
        try? FileManager.default.removeItem(at: directory)
    }

    /// Each failure a command can have, by the code Kotlin branches on.
    private func malformedCommandsGetErrors(_ bridge: BridgeHarness) async throws {
        #expect(try await bridge.reply("no.such.command")[path: "error", "code"] as? String == "unknownCommand")
        #expect(try await bridge.reply("host.remove")[path: "error", "code"] as? String == "badArguments")
        #expect(try await bridge.reply("terminal.open", ["hostId": "x", "paneId": 3])[path: "error", "code"] as? String == "badArguments")
        bridge.sendRaw(#"{"id": 9000, "command": "typo"}"#)
        let typo = try await bridge.latest("reply") { $0["id"] as? Int == 9000 }
        #expect(typo[path: "error", "code"] as? String == "badJSON")
        // No id, no reply: the next reply is the next command's.
        bridge.sendRaw(#"{"cmd": "no.such.command"}"#)
        #expect(try await bridge.reply("state.resync")["ok"] as? Bool == true)
    }

    // MARK: a. Hosts

    /// Declining the host key ends Add Host with nothing saved or pinned.
    private func declinedKeySavesNothing(_ bridge: BridgeHarness, _ host: TestHost) async throws {
        try await bridge.fillAddHost(host)
        let connect = try await bridge.wizard { $0[path: "connect", "address", "footer"] as? String == "Port \(host.port). Add a Jump Host or an overlay network under More Options." }
        #expect(connect[path: "steps", "label"] as? String == "Step 1 of 3, Connect")
        #expect(connect[path: "leading", "command"] as? String == "close")
        #expect(connect[path: "primary", "title"] as? String == "Connect")
        #expect(connect[path: "primary", "enabled"] as? Bool == true)
        #expect(connect[path: "moreOptions", "fields", "address", "port", "value"] as? String == String(host.port))
        try await bridge.call("onboarding.connect")
        let trust = try await bridge.wizard { $0["step"] as? String == "trust" }
        #expect(trust[path: "trust", "fingerprint"] as? String == host.hostKey)
        #expect(trust[path: "leading", "title"] as? String == "Back")
        #expect(trust[path: "secondary", "title"] as? String == "Don't Trust")
        #expect(trust["dismissible"] as? Bool == false)
        try await bridge.call("onboarding.decline")
        _ = try await bridge.latest("onboarding") { ($0["wizard"] as? JSON) == nil }
        let finish = try await bridge.reply("onboarding.finish")
        #expect(finish["ok"] as? Bool == false)
        #expect(try await bridge.latest("hosts").objects("hosts").isEmpty)
    }

    /// Add Host as a user goes through it: a wrong password first, which the
    /// Connect step explains in Add Host's words, then the right one. The key
    /// is asked about once, the host's server found and checked, and the
    /// saved Host connects.
    private func addHost(_ bridge: BridgeHarness, _ host: TestHost) async throws -> String {
        try await bridge.fillAddHost(host, password: "wrong")
        try await bridge.call("onboarding.connect")
        _ = try await bridge.wizard { $0["step"] as? String == "trust" }
        try await bridge.call("onboarding.trust")
        let failed = try await bridge.wizard { $0[path: "connect", "failure"] != nil }
        #expect(failed[path: "connect", "failure", "brief"] as? String == "The Host rejected the username or password.")
        #expect(failed[path: "connect", "failure", "detail"] as? String == "Check the username and password, then tap Try Again.")
        #expect(failed[path: "connect", "failure", "switchToPassword"] == nil)
        #expect(failed[path: "primary", "title"] as? String == "Try Again")
        #expect(failed[path: "secondary", "title"] as? String == "Save Without Connecting")
        try await bridge.call("onboarding.set", ["field": "password", "value": host.password])
        try await bridge.call("onboarding.connect")
        let servers = try await bridge.wizard { $0["step"] as? String == "servers" }
        #expect(servers[path: "servers", "header"] as? String == "Servers on \(host.address)")
        let server = try #require(bridge.foundServers(servers).first { $0["kind"] as? String == host.backend.serverKind })
        #expect((server["subtitle"] as? String)?.hasPrefix("Running") == true)
        #expect(server["checked"] as? Bool == true)
        #expect(servers[path: "primary", "title"] as? String == "Add Host with 1 Server")
        let key: JSON = ["kind": server["kind"] ?? "", "name": server["name"] ?? ""]
        try await bridge.call("onboarding.toggle", key)
        _ = try await bridge.wizard { $0[path: "primary", "title"] as? String == "Add Host Without Servers" }
        try await bridge.call("onboarding.toggle", key)
        _ = try await bridge.wizard { $0[path: "primary", "title"] as? String == "Add Host with 1 Server" }
        let hostID = try #require(try await bridge.call("onboarding.finish")["hostId"] as? String)
        _ = try await bridge.latest("onboarding") { ($0["wizard"] as? JSON) == nil }

        let hosts = try await bridge.latest("hosts") { snapshot in
            snapshot.objects("hosts").contains { $0["hostId"] as? String == hostID && $0[path: "status", "state"] as? String == "connected" }
        }
        let record = try #require(hosts.objects("hosts").first { $0["hostId"] as? String == hostID })
        let machine = try #require(hosts.objects("machines").first { ($0["hostIds"] as? [String])?.contains(hostID) == true })
        #expect(machine["group"] as? String == "connected")
        #expect(machine["name"] as? String == "\(host.username)@\(host.address)")
        #expect(record["kind"] as? String == host.backend.serverKind)
        #expect(record["auth"] as? String == "password")
        #expect(record["address"] as? String == host.address)
        #expect(record["port"] as? Int == host.port)
        return hostID
    }

    /// While the Hosts list shows, the row carries the Host's CPU, memory and
    /// disk as iOS's does, under its chips; Remove asks first in iOS's words.
    private func theHostsListReadsTheHostsLoadAndAsksBeforeRemoving(_ bridge: BridgeHarness, hostID: String) async throws {
        func machine(_ snapshot: JSON) -> JSON? {
            snapshot.objects("machines").first { ($0["hostIds"] as? [String])?.contains(hostID) == true }
        }
        try await bridge.call("host.listVisible", ["visible": true])
        let hosts = try await bridge.latest("hosts", timeout: .seconds(60)) { machine($0)?.objects("metrics").count == 3 }
        let row = try #require(machine(hosts))
        #expect(row.objects("metrics").map { $0["symbol"] as? String } == ["cpu", "memorychip", "internaldrive"])
        #expect(row.objects("metrics").allSatisfy { ($0["text"] as? String)?.hasSuffix("%") == true })
        #expect(row.objects("metrics").first?["spoken"] as? String == "CPU \(row.objects("metrics").first?["text"] as? String ?? "")")
        #expect(row.objects("chips").first?["tone"] as? String == "connected")
        try await bridge.call("host.listVisible", ["visible": false])

        let removal = try await bridge.call("host.removal", ["hostId": hostID])
        #expect((removal[path: "confirmation", "title"] as? String)?.hasPrefix("Remove") == true)
        #expect((removal[path: "confirmation", "message"] as? String)?.isEmpty == false)
        #expect((removal[path: "confirmation", "button"] as? String)?.isEmpty == false)
        // Asking removed nothing.
        #expect(try await bridge.latest("hosts").objects("hosts").contains { $0["hostId"] as? String == hostID })
    }

    /// Host detail, section by section in iOS's words: the Server that is on
    /// with what the look read of it and the kinds it did not find, the
    /// route in use, the account; Add by Name's checks; the Setup Guide.
    private func hostDetailReadsTheHostAsIOSDoes(_ bridge: BridgeHarness, _ host: TestHost, hostID: String) async throws {
        try await bridge.call("hostDetail.open", ["hostId": hostID])
        let detail = try await bridge.latest("hostDetail") { snapshot in
            snapshot["hostId"] as? String == hostID
                && snapshot[path: "page", "servers", "looking"] as? Bool == false
                && snapshot[path: "page", "routes", "rows"].flatMap { ($0 as? [JSON])?.first?["tag"] } != nil
        }
        let page = try #require(detail["page"] as? JSON)
        #expect(page["title"] as? String == "\(host.username)@\(host.address)")
        #expect(page["edit"] as? String == "Edit")
        let servers = try #require(page["servers"] as? JSON)
        #expect(servers["header"] as? String == "Servers")
        #expect(servers[path: "action", "title"] as? String == "Scan Again")
        #expect(servers["addByName"] as? String == "Add by Name…")
        let server = try #require(servers.objects("rows").first { $0["kind"] as? String == host.backend.serverKind })
        #expect(server["on"] as? Bool == true)
        #expect(server["hostId"] as? String == hostID)
        #expect((server["line"] as? String)?.hasPrefix("Running") == true)
        #expect(servers.objects("missing").allSatisfy { $0[path: "guide", "title"] as? String == "Setup Guide" })
        #expect(servers.objects("missing").contains { ($0["title"] as? String)?.hasSuffix("not found") == true })
        let route = try #require(page[path: "routes"] as? JSON).objects("rows").first
        #expect(route?[path: "route", "endpoint"] as? String == (host.port == 22 ? host.address : "\(host.address):\(host.port)"))
        #expect(route?[path: "route", "kind"] as? String == "direct")
        #expect(route?["subtitle"] as? String == "Direct")
        #expect(route?[path: "tag", "text"] as? String == "In Use")
        #expect(page[path: "routes", "action", "title"] as? String == "Reconnect")
        let account = try #require(page["account"] as? JSON).objects("rows").map { "\($0["title"] ?? ""): \($0["value"] ?? "")" }
        #expect(account == ["User: heeler", "Authentication: Password"])
        #expect((page[path: "remove", "confirmation", "title"] as? String)?.hasPrefix("Remove") == true)

        func check(_ kind: String, _ name: String) async throws -> JSON {
            try await bridge.call("hostDetail.nameCheck", ["kind": kind, "name": name])
        }
        #expect(try await check(host.backend.serverKind, "")["footer"] as? String == "This server is already on.")
        #expect(try await check("herdrTUI", "no spaces")["refused"] as? Bool == true)
        #expect(try await check("tmux", "work")["refused"] as? Bool == true)
        #expect(try await check("rex", "")["refused"] as? Bool == true)
        let free = try await check("herdrCore", "work")
        #expect(free["refused"] as? Bool == false)
        #expect((free["footer"] as? String)?.contains("Scan Again") == true)

        // Scan Again answers once the look is over.
        try await bridge.call("hostDetail.scan")
        let scanned = try await bridge.latest("hostDetail")
        #expect(scanned[path: "page", "servers", "looking"] as? Bool == false)
        #expect(scanned[path: "page", "servers", "action", "title"] as? String == "Scan Again")

        let guide = try await bridge.call("host.setupGuide")
        #expect(guide.objects("pages").count == 3)
        let core = try #require(guide.objects("pages").first { $0["backend"] as? String == "herdrCore" && $0["platform"] as? String == "linux" })
        #expect(core["title"] as? String == "Set Up Herdr Core")
        #expect(core.objects("steps").map { $0["title"] as? String } == ["Install and Start Herdr Core", "Scan Again"])
        let windows = try #require(guide.objects("pages").first { $0["backend"] as? String == "herdrCore" && $0["platform"] as? String == "windows" })
        #expect(windows[path: "unsupported"] == nil)

        // The test hosts save no herdr machines: Add has nothing to read.
        let saved = try await bridge.reply("hostDetail.addSavedMachine", ["machine": "none"])
        #expect(saved[path: "error", "code"] as? String == "notFound")

        try await bridge.call("hostDetail.close")
        _ = try await bridge.latest("hostDetail") { $0["hostId"] == nil }
        #expect(try await bridge.reply("hostDetail.scan")[path: "error", "code"] as? String == "refused")
    }

    /// What Heeler installed on the Host (Plugin & Helper) and its Server's
    /// page, section by section in iOS's words: the plugin or the Host Helper,
    /// the checks with the version they read, Usage, herdr's sessions; Run
    /// Checks Again; nothing to start on a running server; Updates.
    private func serverPageChecksTheServerAsIOSDoes(_ bridge: BridgeHarness, _ host: TestHost, hostID: String) async throws {
        let usesHelper = host.backend != .herdr
        try await bridge.call("hostDetail.open", ["hostId": hostID])
        let detail = try await bridge.latest("hostDetail", timeout: .seconds(90)) { $0[path: "page", "updates"] != nil }
        let updates = try #require(detail[path: "page", "updates"] as? JSON)
        #expect(updates["header"] as? String == "Plugin & Helper")
        #expect(updates["footer"] as? String
            == "What Heeler installed on \(host.username)@\(host.address). Newer versions arrive with updates to the app.")
        let item = try #require(updates.objects("rows").first)
        #expect(item["title"] as? String == (usesHelper ? "Host Helper" : "Heeler Plugin"))
        #expect(item[path: "server", "hostId"] as? String == hostID)
        #expect(item[path: "server", "helper"] as? Bool == usesHelper)
        try await bridge.call("hostDetail.close")

        #expect(try await bridge.reply("server.open", ["hostId": UUID().uuidString])[path: "error", "code"] as? String == "notFound")
        try await bridge.call("server.open", ["hostId": hostID])
        let passed = try await bridge.latest("serverPage", timeout: .seconds(90)) { snapshot in
            snapshot["hostId"] as? String == hostID && snapshot[path: "page", "preflight", "running"] as? Bool == false
                && (snapshot[path: "page", "preflight"] as? JSON)?.objects("rows").allSatisfy { $0["status"] as? String == "passed" } == true
        }
        let page = try #require(passed["page"] as? JSON)
        let preflight = try #require(page["preflight"] as? JSON)
        #expect(preflight["header"] as? String == "Preflight")
        #expect(preflight[path: "action", "title"] as? String == "Run Checks Again")
        let checks = preflight.objects("rows").compactMap { $0["title"] as? String }
        switch host.backend {
        case .tmux:
            #expect(page["title"] as? String == "Tmux")
            #expect(checks == ["SSH connection", "remote environment", "Tmux installed", "Tmux server running"])
            #expect((preflight["footer"] as? String)?.hasPrefix("Tmux ") == true)
        case .herdr:
            #expect(page["title"] as? String == "Herdr TUI")
            #expect(checks == ["SSH connection", "remote environment", "Herdr installed", "Herdr server running", "protocol compatible"])
            #expect((preflight["footer"] as? String)?.hasPrefix("Herdr ") == true)
            #expect((preflight["footer"] as? String)?.contains(" · protocol ") == true)
            #expect(page[path: "integration", "plugin", "title"] as? String == "Heeler Plugin")
            let sessions = try #require(page["sessions"] as? JSON)
            #expect(sessions["header"] as? String == "Available Sessions")
            #expect(sessions.objects("rows").contains { $0["name"] as? String == "default" && $0["selected"] as? Bool == true })
        case .core:
            #expect(page["title"] as? String == "Herdr Core")
            #expect(checks == ["SSH connection", "remote environment", "Herdr Core installed", "Herdr Core running", "protocol compatible"])
            #expect((preflight["footer"] as? String)?.hasPrefix("Herdr Core ") == true)
        }
        #expect(page[path: "integration", "hostHelper"] as? Bool == usesHelper)
        #expect(page[path: "usage", "header"] as? String == "Usage")
        #expect(page[path: "usage", "open"] as? String == "Open in Usage")
        #expect((page["start"] as? [JSON])?.isEmpty == true)
        #expect(try await bridge.reply("server.start")[path: "error", "code"] as? String == "refused")

        // Run Checks Again answers once the checks are over, and they pass again.
        try await bridge.call("server.runChecks")
        let again = try await bridge.latest("serverPage")
        #expect((again[path: "page", "preflight"] as? JSON)?.objects("rows").allSatisfy { $0["status"] as? String == "passed" } == true)

        try await bridge.call("server.close")
        _ = try await bridge.latest("serverPage") { $0["hostId"] == nil }
        #expect(try await bridge.reply("server.runChecks")[path: "error", "code"] as? String == "refused")

        // Updates lists nothing to do on a Host that holds nothing older.
        let list = try await bridge.latest("hostUpdates")
        #expect(list["title"] as? String == "Updates")
        #expect((list["sections"] as? [JSON])?.isEmpty == true)
        #expect(list["bar"] == nil)
        try await bridge.call("updates.open")
        #expect(try await bridge.reply("updates.update", ["item": "helper.nothing"])[path: "error", "code"] as? String == "notFound")
        try await bridge.call("updates.close")
    }

    /// The device key replaces the password: its line goes into
    /// authorized_keys (typed through the bridge's own terminal), the Host
    /// switches to it, and reconnects with it.
    private func deviceKeyLogsIn(
        _ bridge: BridgeHarness, _ host: TestHost, hostID: String, shellPane: String, key: String
    ) async throws {
        let opened = try await bridge.call(
            "terminal.open", ["hostId": hostID, "paneId": shellPane, "columns": 120, "rows": 30])
        let terminal = try #require(opened["terminal"] as? Int)
        _ = try await bridge.latest("terminal") { $0["terminal"] as? Int == terminal && $0["status"] as? String == "live" }
        // Edit Host's RSA Key line, made off Apple with _CryptoExtras, beside the Device Key.
        try await bridge.call("hostForm.open", ["hostId": hostID])
        try await bridge.call("hostForm.set", ["field": "auth", "value": "rsaKey"])
        let rsa = try await bridge.latest("hostForm") { $0[path: "form", "auth", "key", "line"] != nil }
        let rsaLine = try #require(rsa[path: "form", "auth", "key", "line"] as? String)
        #expect(rsaLine.hasPrefix("ssh-rsa ") && rsaLine.hasSuffix(" heeler rsa"))
        #expect(rsa[path: "form", "auth", "key", "copy"] as? String == "Copy RSA Public Key")
        try await bridge.call("hostForm.close")
        bridge.input(terminal, "mkdir -p ~/.ssh && printf '%s\\n' '\(key)' '\(rsaLine)' > ~/.ssh/authorized_keys && echo key-$((40+2))\r")
        try await bridge.output(terminal, containing: "key-42")
        try await bridge.call("terminal.close", ["terminal": terminal])

        for method in ["rsaKey", "deviceKey"] {
            try await editHost(bridge, hostID, ["auth": method])
            _ = try await bridge.latest("hosts") { snapshot in
                snapshot.objects("hosts").contains { $0["hostId"] as? String == hostID && $0["auth"] as? String == method }
            }
            let start = bridge.eventCount
            try await bridge.call("host.retry", ["hostId": hostID])
            _ = try await bridge.any("hosts", since: start) { snapshot in
                snapshot.objects("hosts").contains { $0["hostId"] as? String == hostID && $0[path: "status", "state"] as? String == "connected" }
            }
            // Still connected a moment later: the key, not a stale session, logs in.
            try await Task.sleep(for: .seconds(2))
            let hosts = try await bridge.latest("hosts")
            #expect(hosts.objects("hosts").first { $0["hostId"] as? String == hostID }?[path: "status", "state"] as? String == "connected")
        }
    }

    /// Edit Host as Kotlin drives it: open, change `fields`, Save.
    private func editHost(_ bridge: BridgeHarness, _ hostID: String, _ fields: [String: String]) async throws {
        try await bridge.call("hostForm.open", ["hostId": hostID])
        for (field, value) in fields {
            try await bridge.call("hostForm.set", ["field": field, "value": value])
        }
        #expect(try await bridge.call("hostForm.save")["saved"] as? Bool == true)
    }

    /// Edit Host is iOS's HostFormView: the Host, Routes and Authentication
    /// sections in its words; Add Route's page that adds nothing until Save;
    /// a route moved first, given a Jump Host, and filled from a machine
    /// Kotlin's NsdManager found; Save carrying the whole draft, after which
    /// the Host connects over its routes in their new order.
    private func editHostCarriesTheWholeDraft(_ bridge: BridgeHarness, _ host: TestHost, hostID: String) async throws {
        func form(_ matches: @escaping (JSON) -> Bool = { _ in true }) async throws -> JSON {
            let snapshot = try await bridge.latest("hostForm") { ($0["form"] as? JSON).map(matches) ?? false }
            return try #require(snapshot["form"] as? JSON)
        }
        func rows(_ form: JSON) -> [JSON] { (form["routes"] as? JSON)?.objects("rows") ?? [] }
        let endpoint = host.port == 22 ? host.address : "\(host.address):\(host.port)"

        let missing = try await bridge.reply("hostForm.open", ["hostId": UUID().uuidString])
        #expect(missing[path: "error", "code"] as? String == "notFound")
        let opened = try await bridge.call("hostForm.open", ["hostId": hostID])
        #expect(opened["hostId"] as? String == hostID)
        var current = try await form()
        #expect(current["title"] as? String == "Edit Host")
        #expect(current["canSave"] as? Bool == true)
        #expect(current["unsaved"] as? Bool == false)
        #expect(current[path: "host", "name", "placeholder"] as? String == "Name (optional)")
        #expect(current[path: "host", "icon", "selected"] as? String == "server")
        #expect((current[path: "host", "icon", "choices"] as? [JSON])?.map { $0["title"] as? String ?? "" }
            == ["Server", "Desktop", "Laptop", "Mac mini", "Mac Studio", "Mac Pro", "PC", "Cloud", "Board", "NAS", "Container", "Home"])
        #expect(current[path: "host", "user", "value"] as? String == host.username)
        #expect(rows(current).map { $0["title"] as? String } == [endpoint])
        #expect(current[path: "routes", "toggle"] == nil)
        #expect(current[path: "routes", "addRoute"] as? String == "Add Route")
        #expect((current[path: "routes", "footer"] as? String)?.hasPrefix("Add another way to reach this Host") == true)
        #expect(current[path: "auth", "method"] as? String == "password")
        #expect(current[path: "auth", "password"] as? String == "Password (blank keeps current)")
        #expect(current[path: "auth", "footer"] == nil)
        let first = try #require(rows(current).first?["route"] as? String)

        // Add Route's page edits a copy: nothing joins the Host until its Save.
        let added = try #require(try await bridge.call("hostForm.newRoute")["route"] as? String)
        current = try await form { $0[path: "newRoute", "route"] as? String == added }
        #expect(current[path: "newRoute", "title"] as? String == "New Route")
        #expect(current[path: "newRoute", "canSave"] as? Bool == false)
        #expect(current[path: "newRoute", "fields", "address", "port", "value"] as? String == "22")
        #expect(current[path: "newRoute", "fields", "network", "footer"] as? String
            == "Direct uses this device's own network connection. Add a Tailscale network above to reach Hosts outside your local network.")
        try await bridge.call("hostForm.setRoute", ["route": added, "field": "address", "value": "192.0.2.10"])
        current = try await form { $0[path: "newRoute", "canSave"] as? Bool == true }
        #expect(rows(current).count == 1)
        try await bridge.call("hostForm.saveNewRoute")
        current = try await form { rows($0).count == 2 && $0["newRoute"] == nil }
        #expect(current[path: "routes", "toggle", "title"] as? String == "Edit")
        #expect((current[path: "routes", "footer"] as? String)?.hasPrefix("Heeler tries every route when it connects") == true)
        #expect(current["unsaved"] as? Bool == true)

        // Moved first, then through a Jump Host: its port, user and footer show up.
        try await bridge.call("hostForm.moveRoute", ["from": 1, "to": 0])
        current = try await form { rows($0).first?["route"] as? String == added }
        #expect((current["pages"] as? [JSON])?.map { $0["title"] as? String } == ["Route 1", "Route 2"])
        try await bridge.call("hostForm.setRoute", ["route": added, "field": "jumpAddress", "value": "jump.example.com"])
        current = try await form { rows($0).first?["kind"] as? String == "jumpHost" }
        #expect(rows(current).first?["subtitle"] as? String == "via jump.example.com")
        let page = try #require((current["pages"] as? [JSON])?.first)
        #expect(page[path: "fields", "jump", "port", "value"] as? String == "22")
        #expect(page[path: "fields", "jump", "user", "placeholder"] as? String == "Jump Host user (blank = same as Host)")
        #expect((page[path: "fields", "jump", "footer"] as? String)?.contains("Both machines must accept the same password") == true)
        #expect(page["delete"] as? String == "Delete Route")
        try await bridge.call("hostForm.setRoute", ["route": added, "field": "jumpAddress", "value": ""])

        // Find on Local Network: Swift asks Kotlin's NsdManager to search and
        // resolve, and the pick fills the route.
        let start = bridge.eventCount
        try await bridge.call("hostForm.findLocal", ["route": added])
        _ = try await bridge.any("bonjour", since: start) { $0["searching"] as? Bool == true }
        _ = try await bridge.latest("localNetwork") { $0[path: "sheet", "placeholder", "text"] as? String == "Looking for machines…" }
        try await bridge.call("bonjour.found", ["machines": [["name": "Build Box", "serviceType": "_ssh._tcp.", "domain": "local."]]])
        let sheet = try await bridge.latest("localNetwork") { ($0[path: "sheet", "machines"] as? [JSON])?.count == 1 }
        let machine = try #require((sheet[path: "sheet", "machines"] as? [JSON])?.first?["machine"] as? String)
        try await bridge.call("localNetwork.pick", ["machine": machine])
        let resolve = try await bridge.any("bonjourResolve", since: start) { $0["name"] as? String == "Build Box" }
        try await bridge.call("bonjour.resolved", [
            "request": resolve["request"] as? Int ?? 0, "name": "Build Box", "addresses": ["fe80::1%wlan0", "192.0.2.20"], "port": 2200,
        ])
        _ = try await bridge.latest("localNetwork") { $0["sheet"] == nil }
        _ = try await bridge.any("bonjour", since: start) { $0["searching"] as? Bool == false }
        current = try await form { rows($0).first?["title"] as? String == "192.0.2.20:2200" }
        #expect((current["fills"] as? Int ?? 0) > 0)
        // An unnamed Host takes the machine's name, as on iOS.
        #expect(current[path: "host", "name", "value"] as? String == "Build Box")

        // Save: the whole draft reaches the Host, which connects over its second route.
        try await bridge.call("hostForm.set", ["field": "icon", "value": "macMini"])
        #expect(try await bridge.call("hostForm.save")["saved"] as? Bool == true)
        _ = try await bridge.latest("hostForm") { $0["form"] == nil }
        let saved = try await bridge.latest("hosts") { snapshot in
            snapshot.objects("hosts").contains { $0["hostId"] as? String == hostID && $0["address"] as? String == "192.0.2.20" }
        }
        #expect(saved.objects("machines").first { ($0["hostIds"] as? [String])?.contains(hostID) == true }?["icon"] as? String == "macMini")
        let reconnect = bridge.eventCount
        try await bridge.call("host.retry", ["hostId": hostID])
        _ = try await bridge.any("hosts", since: reconnect, timeout: .seconds(90)) { snapshot in
            snapshot.objects("hosts").contains { $0["hostId"] as? String == hostID && $0[path: "status", "state"] as? String == "connected" }
        }

        // Back as it was, for the steps after.
        try await bridge.call("hostForm.open", ["hostId": hostID])
        try await bridge.call("hostForm.deleteRoute", ["route": added])
        try await bridge.call("hostForm.set", ["field": "icon", "value": "server"])
        try await bridge.call("hostForm.set", ["field": "name", "value": ""])
        _ = try await form { rows($0).map { $0["route"] as? String } == [first] }
        #expect(try await bridge.call("hostForm.save")["saved"] as? Bool == true)
    }

    /// An activity created again calls `start` again: it gets `ready` and
    /// every snapshot from the bridge already running.
    private func aNewListenerGetsTheState(_ bridge: BridgeHarness, hostID: String) async throws {
        let start = bridge.eventCount
        bridge.announce()
        _ = try await bridge.any("ready", since: start) { $0["protocol"] as? Int == 1 }
        _ = try await bridge.any("hosts", since: start) { snapshot in
            snapshot.objects("hosts").contains { $0["hostId"] as? String == hostID }
        }
        _ = try await bridge.any("onboarding", since: start) { ($0["wizard"] as? JSON) == nil }
    }

    /// Rename the Host, then remove it: the catalog empties and its key is
    /// forgotten, so adding it again asks about the key again.
    private func editAndRemove(_ bridge: BridgeHarness, _ host: TestHost, hostID: String) async throws {
        try await editHost(bridge, hostID, ["name": "Test box"])
        _ = try await bridge.latest("hosts") { snapshot in
            snapshot.objects("hosts").contains { $0["hostId"] as? String == hostID && $0["displayName"] as? String == "Test box" }
        }

        try await bridge.call("host.remove", ["hostId": hostID])
        _ = try await bridge.latest("hosts") { $0.objects("hosts").isEmpty }
        _ = try await bridge.latest("console") { $0.objects("hosts").isEmpty }

        try await bridge.fillAddHost(host)
        try await bridge.call("onboarding.connect")
        _ = try await bridge.wizard { $0["step"] as? String == "trust" }
        try await bridge.call("onboarding.close")
    }

    /// A Host with every server found turned on, one of them not running
    /// (tmux beside Herdr TUI or Herdr Core): the server that connected makes
    /// the Host connected, as on iOS (ADR 0058), and the other keeps its own
    /// state.
    private func aStoppedServerLeavesItsHostConnected(_ bridge: BridgeHarness, _ host: TestHost) async throws {
        try await bridge.fillAddHost(host)
        try await bridge.call("onboarding.connect")
        _ = try await bridge.wizard { $0["step"] as? String == "trust" }
        try await bridge.call("onboarding.trust")
        let found = bridge.foundServers(try await bridge.wizard { $0["step"] as? String == "servers" })
        // A Server that is not running starts unchecked.
        let stopped = found.filter { $0["checked"] as? Bool == false }
        #expect(stopped.allSatisfy { ($0["subtitle"] as? String)?.hasPrefix("Not running") == true })
        for server in stopped {
            try await bridge.call("onboarding.toggle", ["kind": server["kind"] ?? "", "name": server["name"] ?? ""])
        }
        _ = try await bridge.wizard { $0[path: "primary", "title"] as? String == (found.count == 1 ? "Add Host with 1 Server" : "Add Host with \(found.count) Servers") }
        try await bridge.call("onboarding.finish")
        let hosts = try await bridge.latest("hosts") { snapshot in
            snapshot.objects("machines").contains { machine in
                machine["group"] as? String == "connected"
                    && machine.objects("servers").count == found.count
                    && machine.objects("servers").filter { $0["tone"] as? String == "connected" }.count == found.count - stopped.count
            }
        }
        #expect(hosts.objects("machines").count == 1)
        #expect(hosts.objects("hosts").count == found.count)
        let anyRecord = try #require(hosts.objects("hosts").first?["hostId"] as? String)
        if let server = stopped.first {
            try await hostDetailTurnsAServerOffAndOn(bridge, hostID: anyRecord, kind: server["kind"] as? String ?? "")
        }
        try await bridge.call("host.remove", ["hostId": anyRecord])
        _ = try await bridge.latest("hosts") { $0.objects("hosts").isEmpty && $0.objects("machines").isEmpty }
    }

    /// Host detail's switch: a Server turned off stays listed, off, with what
    /// the look read of it, and turned on it has a record again.
    private func hostDetailTurnsAServerOffAndOn(_ bridge: BridgeHarness, hostID: String, kind: String) async throws {
        func row(_ snapshot: JSON) -> JSON? {
            (snapshot["page"] as? JSON)?[path: "servers"].flatMap { ($0 as? JSON)?.objects("rows").first { $0["kind"] as? String == kind } }
        }
        try await bridge.call("hostDetail.open", ["hostId": hostID])
        let on = try #require(row(try await bridge.latest("hostDetail") { row($0)?["on"] as? Bool == true }))
        try await bridge.call("hostDetail.serverOff", ["hostId": try #require(on["hostId"] as? String)])
        let off = try #require(row(try await bridge.latest("hostDetail") { row($0)?["on"] as? Bool == false }))
        #expect(off["hostId"] == nil)
        #expect((off["line"] as? String)?.hasPrefix("Not running") == true)
        try await bridge.call("hostDetail.serverOn", ["kind": kind, "name": off["name"] ?? ""])
        _ = try await bridge.latest("hostDetail") { row($0)?["on"] as? Bool == true && row($0)?["hostId"] != nil }
        try await bridge.call("hostDetail.close")
    }

    // MARK: b. Console

    /// The fake Claude Code shows as a claude agent with Chat and a status:
    /// on tmux from `@heeler-status`, on Herdr TUI from what herdr reads off
    /// its screen, on Herdr Core from the Program Status it reports.
    private func consoleListsTheAgent(_ bridge: BridgeHarness, _ host: TestHost, hostID: String) async throws -> String {
        let console = try await bridge.latest("console") { snapshot in
            agents(snapshot, hostID).contains { ["idle", "done"].contains($0["status"] as? String) }
        }
        let agent = try #require(agents(console, hostID).first { $0["cwd"] as? String == Self.probeFolder })
        #expect(agent["kind"] as? String == "claude")
        #expect(agent["chat"] as? Bool == true)
        #expect(agent["cwd"] as? String == Self.probeFolder)
        #expect(agent["workspace"] as? String == host.backend.workspace(startedIn: "/private/tmp/heeler-tmp-chat/probe-claude"))
        // Named as the iOS Agents list names it. Without a sidebar plugin Row
        // 1 is the terminal title with the Host on the right, Row 2 the
        // workspace. The Herdr TUI host runs the Heeler plugin, which hands
        // over Herdr's own sidebar rows: the workspace and tab, then the agent.
        let hostName = "\(host.username)@\(host.address)"
        #expect(agent["hostName"] as? String == hostName)
        #expect((agent[path: "card", "title"] as? String)?.isEmpty == false)
        #expect((agent[path: "card", "trailing"] as? [JSON])?.first?["text"] as? String == hostName)
        #expect((agent["detailTitle"] as? String)?.isEmpty == false)
        let line = (agent[path: "card", "lines"] as? [JSON])?.first
        if host.backend == .herdr {
            #expect((agent[path: "card", "title"] as? String)?.hasPrefix("\(agent["workspace"] ?? "") · ") == true)
            #expect(line?["text"] as? String == "claude")
        } else {
            #expect(line?["text"] as? String == agent["workspace"] as? String)
        }
        #expect(agent["folder"] as? String == "probe-claude")
        #expect(agent[path: "mark", "asset"] as? String == "claude")
        return try #require(agent["paneId"] as? String)
    }

    /// The Terminals list as iOS lays it out: By Workspace cards ending in
    /// New Terminal, By Host under a header that folds, and search.
    private func terminalListModesAndSearch(_ bridge: BridgeHarness, hostID: String, shellPane: String) async throws {
        func workspaces(_ list: JSON) -> [JSON] {
            list.objects("items").filter { $0["kind"] as? String == "workspace" && $0["hostId"] as? String == hostID }
        }
        func lists(_ list: JSON, _ pane: String) -> Bool {
            workspaces(list).contains { $0.objects("terminals").contains { $0["paneId"] as? String == pane } }
        }
        let byWorkspace = try await bridge.latest("terminalList") { $0["mode"] as? String == "byWorkspace" && lists($0, shellPane) }
        let card = try #require(workspaces(byWorkspace).first { $0.objects("terminals").contains { $0["paneId"] as? String == shellPane } })
        #expect(card["newTerminal"] as? Bool == true)
        #expect((card["detail"] as? String)?.isEmpty == false)
        #expect(byWorkspace["offersNew"] as? Bool == true)

        try await bridge.call("list.mode", ["list": "terminals", "mode": "byHost"])
        let byHost = try await bridge.latest("terminalList") { $0["mode"] as? String == "byHost" && lists($0, shellPane) }
        #expect(byHost.objects("items").first?["kind"] as? String == "host")
        try await bridge.call("list.toggleSection", ["list": "terminals", "hostId": hostID])
        let folded = try await bridge.latest("terminalList") { !lists($0, shellPane) }
        #expect(folded.objects("items").first?["collapsed"] as? Bool == true)
        #expect((folded.objects("items").first?["count"] as? String)?.contains("terminal") == true)
        try await bridge.call("list.toggleSection", ["list": "terminals", "hostId": hostID])
        try await bridge.call("list.mode", ["list": "terminals", "mode": "byWorkspace"])

        try await bridge.call("list.search", ["list": "terminals", "query": "no such shell"])
        _ = try await bridge.latest("terminalList") { workspaces($0).isEmpty }
        try await bridge.call("list.search", ["list": "terminals", "query": ""])
        _ = try await bridge.latest("terminalList") { $0["mode"] as? String == "byWorkspace" && lists($0, shellPane) }
    }

    /// New Terminal's form (NewTerminalStore) opens a shell in the chosen
    /// workspace; the shell screen's Close Terminal closes its pane.
    private func newTerminalFormOpensAShellAndCloseEndsIt(_ bridge: BridgeHarness, hostID: String) async throws {
        try await bridge.call("newTerminal.open", ["hostId": hostID])
        let form = try await bridge.latest("newTerminal") { $0["open"] as? Bool == true && $0["canCreate"] as? Bool == true }
        #expect(form.objects("hosts").contains { $0["selected"] as? Bool == true })
        let created = try await bridge.call("newTerminal.create", timeout: .seconds(90))
        let pane = try #require(created["paneId"] as? String)
        #expect(created["hostId"] as? String == hostID)
        _ = try await bridge.latest("newTerminal") { $0["open"] as? Bool == false }
        _ = try await bridge.latest("console") { snapshot in terminals(snapshot, hostID).contains { $0["paneId"] as? String == pane } }
        try await bridge.call("terminal.closePane", ["hostId": hostID, "paneId": pane])
        _ = try await bridge.latest("console") { snapshot in !terminals(snapshot, hostID).contains { $0["paneId"] as? String == pane } }

        // The Terminals list's row: its menu as iOS's, and its close.
        let second = try await bridge.call("terminal.new", ["hostId": hostID, "columns": 80, "rows": 24], timeout: .seconds(90))
        let secondPane = try #require(second["paneId"] as? String)
        try await bridge.call("terminal.close", ["terminal": second["terminal"] ?? 0])
        let list = try await bridge.latest("terminalList") { list in
            list.objects("items").contains { $0.objects("terminals").contains { $0["paneId"] as? String == secondPane } }
        }
        let row = try #require(list.objects("items").flatMap { $0.objects("terminals") }.first { $0["paneId"] as? String == secondPane })
        #expect((row["menuTitle"] as? String)?.contains(" · ") == true)
        #expect((row["cwd"] as? String)?.hasPrefix("/") == true)
        #expect(row["newHere"] as? Bool == true)
        let close = try #require(row["close"] as? JSON)
        #expect(["Close Tab", "Close Pane", "Close Workspace"].contains(close["title"] as? String ?? ""))
        #expect((close["question"] as? String)?.hasSuffix("?") == true)
        try await bridge.call("terminal.closeRow", ["hostId": hostID, "paneId": secondPane])
        _ = try await bridge.latest("console") { snapshot in !terminals(snapshot, hostID).contains { $0["paneId"] as? String == secondPane } }
    }

    static let probeFolder = "/private/tmp/heeler-tmp-chat/probe-claude"
    static let webFolder = "/home/heeler/web-app"

    /// The Agents list as iOS lays it out: flat, By Host with a header that
    /// folds, By Workspace with a card per workspace, the status filter and
    /// search.
    private func agentListModesFiltersAndSearch(_ bridge: BridgeHarness, hostID: String, agentPane: String) async throws {
        func agentRows(_ list: JSON) -> [JSON] {
            list.objects("items").filter { $0["kind"] as? String == "agent" && $0["hostId"] as? String == hostID }
        }
        let flat = try await bridge.latest("agentList") { agentRows($0).count == 2 && $0["mode"] as? String == "flat" }
        #expect((flat["modes"] as? [JSON])?.compactMap { $0["title"] as? String } == ["All Agents", "By Host", "By Workspace"])
        #expect(flat.objects("items").allSatisfy { $0["kind"] as? String == "agent" })
        #expect((flat[path: "filter", "statuses"] as? [JSON])?.count == 4)

        try await bridge.call("list.mode", ["mode": "grouped"])
        let grouped = try await bridge.latest("agentList") { $0["mode"] as? String == "grouped" && agentRows($0).count == 2 }
        let header = try #require(grouped.objects("items").first)
        #expect(header["kind"] as? String == "host")
        #expect(header["collapsed"] as? Bool == false)
        try await bridge.call("list.toggleSection", ["hostId": hostID])
        _ = try await bridge.latest("agentList") { list in
            list.objects("items").first?["collapsed"] as? Bool == true && agentRows(list).isEmpty
        }
        try await bridge.call("list.toggleSection", ["hostId": hostID])

        // Each workspace holds one agent: its row stands alone, titled by its checkout.
        try await bridge.call("list.mode", ["mode": "byWorkspace"])
        let cards = try await bridge.latest("agentList") { $0["mode"] as? String == "byWorkspace" && agentRows($0).count == 2 }
        #expect(agentRows(cards).allSatisfy { $0["heading"] != nil && $0["row"] != nil && $0["first"] as? Bool == true })

        try await bridge.call("list.search", ["query": "web-app"])
        _ = try await bridge.latest("agentList") { list in
            agentRows(list).count == 1 && agentRows(list).first?["paneId"] as? String != agentPane
        }
        try await bridge.call("list.search", ["query": "no such agent"])
        let none = try await bridge.latest("agentList") { agentRows($0).isEmpty && $0["empty"] != nil }
        #expect((none[path: "empty", "title"] as? String)?.hasPrefix("No Results for") == true)
        try await bridge.call("list.search", ["query": ""])

        try await bridge.call("list.mode", ["mode": "flat"])
        try await bridge.call("list.toggleStatus", ["status": "blocked"])
        let filtered = try await bridge.latest("agentList") { $0[path: "filter", "isFiltered"] as? Bool == true }
        #expect(agentRows(filtered).isEmpty)
        #expect(filtered[path: "empty", "action"] as? String == "showAllStatuses")
        try await bridge.call("list.clearStatuses")
        _ = try await bridge.latest("agentList") { $0[path: "filter", "isFiltered"] as? Bool == false && agentRows($0).count == 2 }
    }

    /// New Agent finds the Host's `claude` (android/testhost/setup-user.sh)
    /// and starts it through the Console's own launch, then closes it again.
    private func newAgentStartsOnTheHost(_ bridge: BridgeHarness, hostID: String) async throws {
        try await bridge.call("newAgent.open", ["hostId": hostID])
        let form = try await bridge.latest("newAgent", timeout: .seconds(90)) { snapshot in
            snapshot["open"] as? Bool == true && snapshot[path: "agents", "state"] as? String == "loaded"
                && snapshot.objects("kinds").contains { $0["id"] as? String == "claude" }
        }
        #expect(form.objects("hosts").contains { $0["selected"] as? Bool == true })
        #expect(form.objects("workspaces").contains { $0["selected"] as? Bool == true })
        try await bridge.call("newAgent.set", ["kind": "claude", "name": "e2e"])
        _ = try await bridge.latest("newAgent") { $0["canStart"] as? Bool == true }
        let started = try await bridge.call("newAgent.start", timeout: .seconds(90))
        let pane = try #require(started["paneId"] as? String)
        #expect(started["hostId"] as? String == hostID)
        _ = try await bridge.latest("newAgent") { $0["open"] as? Bool == false }
        _ = try await bridge.latest("console", timeout: .seconds(60)) { snapshot in
            agents(snapshot, hostID).contains { $0["paneId"] as? String == pane && $0["kind"] as? String == "claude" }
        }
        let reference: JSON = ["hostId": hostID, "paneId": pane, "confirmed": true]
        #expect(try await bridge.call("agent.close", reference)["closed"] as? Bool == true)
        _ = try await bridge.latest("console") { !agents($0, hostID).contains { $0["paneId"] as? String == pane } }
    }

    /// The agent screen's chrome as iOS draws it: the status line's branch,
    /// diff totals and latency read from the agent's Checkout and Host, the
    /// switcher's chips, and the "…" menu's pin, rename and close.
    private func agentDetailChromeAndMenu(
        _ bridge: BridgeHarness, _ host: TestHost, hostID: String, agentPane: String
    ) async throws {
        // Both test folders are Checkouts with 3 lines added, 1 removed and
        // a file not yet tracked (android/testhost/setup-user.sh).
        let console = try await bridge.latest("console") { snapshot in
            let probe = agents(snapshot, hostID).first { $0["paneId"] as? String == agentPane }
            let web = agents(snapshot, hostID).first { $0["cwd"] as? String == Self.webFolder }
            return probe?[path: "git", "branch"] as? String == "main"
                && web?[path: "git", "branch"] as? String == "feature/login"
                && snapshot.objects("hosts").first { $0["hostId"] as? String == hostID }?["latency"] as? String != nil
        }
        let probe = try #require(agents(console, hostID).first { $0["paneId"] as? String == agentPane })
        #expect(probe[path: "git", "counts"] as? [String] == ["!1", "?1"])
        #expect((probe["changes"] as? [JSON])?.compactMap { $0["text"] as? String } == ["+3", "\u{2212}1"])
        #expect((console.objects("hosts").first { $0["hostId"] as? String == hostID }?["latency"] as? String)?.hasSuffix(" ms") == true)
        #expect(probe[path: "menu", "close"] as? String == "Close Agent")
        #expect(probe[path: "menu", "swipeClose"] as? String == "Close")
        #expect(probe[path: "menu", "renameAgent", "hint"] as? String == "Leave empty to fall back to the detected kind (claude).")
        #expect((probe[path: "menu", "copyPaneId"] as? String)?.isEmpty == false)
        #expect((probe[path: "menu", "renameTab"] != nil) == (host.backend == .tmux))

        // Every agent has a chip, in the Console's order, titled as its row.
        let chips = console.objects("switcher").filter { $0["hostId"] as? String == hostID }
        #expect(chips.count == 2)
        #expect(chips.allSatisfy { ($0["title"] as? String)?.isEmpty == false && $0["pinned"] as? Bool == false })

        let web = try #require(agents(console, hostID).first { $0["cwd"] as? String == Self.webFolder })
        let webPane = try #require(web["paneId"] as? String)
        let webRef: JSON = ["hostId": hostID, "paneId": webPane]
        try await bridge.call("agent.pin", webRef)
        _ = try await bridge.latest("console") { snapshot in
            snapshot.objects("switcher").first { $0["paneId"] as? String == webPane && $0["hostId"] as? String == hostID }?["pinned"] as? Bool == true
        }
        try await bridge.call("agent.pin", webRef)

        // Rename Agent checks the name as herdr does before sending it.
        let invalid = try await bridge.reply("agent.rename", webRef.merging(["subject": "agent", "name": "Bad Name"]) { $1 })
        #expect(invalid[path: "error", "code"] as? String == "refused")
        try await bridge.call("agent.rename", webRef.merging(["subject": "agent", "name": "reviewer"]) { $1 })
        _ = try await bridge.latest("console") { snapshot in
            agents(snapshot, hostID).first { $0["paneId"] as? String == webPane }?["name"] as? String == "reviewer"
        }

        // Closing the web agent takes its workspace's last tab: iOS asks first.
        let ask = try await bridge.call("agent.close", webRef)
        let confirmation = try #require(ask["confirmation"] as? JSON)
        #expect((confirmation["title"] as? String)?.hasPrefix("Close ") == true)
        #expect(confirmation["button"] as? String == "Close Agent")
        #expect((confirmation["message"] as? String)?.isEmpty == false)
        #expect(try await bridge.call("agent.close", webRef.merging(["confirmed": true]) { $1 })["closed"] as? Bool == true)
        _ = try await bridge.latest("console") { snapshot in
            !agents(snapshot, hostID).contains { $0["paneId"] as? String == webPane }
                && agents(snapshot, hostID).contains { $0["paneId"] as? String == agentPane }
        }
    }

    /// The plain shell, started in the home directory. Its title is the
    /// server's: tmux names it after the program, herdr shows the one bash
    /// sets, herdr-core the terminal's name.
    private func consoleListsTheShell(_ bridge: BridgeHarness, _ host: TestHost, hostID: String) async throws -> String {
        let console = try await bridge.latest("console") { snapshot in
            terminals(snapshot, hostID).contains { $0["cwd"] as? String == "/home/heeler" }
        }
        let shell = try #require(terminals(console, hostID).first { $0["cwd"] as? String == "/home/heeler" })
        #expect(shell["workspace"] as? String == host.backend.workspace(startedIn: "/home/heeler"))
        // The Terminals list's card for its workspace, titled and with the
        // Host beside it as on iOS; the row's path is shortened to ~.
        let card = try #require(console.objects("terminalWorkspaces").first { group in
            group["hostId"] as? String == hostID && group.objects("terminals").contains { $0["paneId"] as? String == shell["paneId"] as? String }
        })
        #expect(card["hostName"] as? String == "\(host.username)@\(host.address)")
        #expect((card["title"] as? String)?.isEmpty == false)
        let row = try #require(card.objects("terminals").first { $0["paneId"] as? String == shell["paneId"] as? String })
        #expect((row["subtitle"] as? String)?.hasSuffix("~") == true)
        return try #require(shell["paneId"] as? String)
    }

    /// Kill the host's SSH sessions from inside: an open terminal comes back
    /// live on its own, and the Console follows the server again (a window
    /// made after the drop shows up).
    private func reconnectsAfterTheLinkDrops(
        _ bridge: BridgeHarness, _ host: TestHost, hostID: String, shellPane: String
    ) async throws {
        let opened = try await bridge.call(
            "terminal.open", ["hostId": hostID, "paneId": shellPane, "columns": 100, "rows": 30])
        let terminal = try #require(opened["terminal"] as? Int)
        _ = try await bridge.latest("terminal") { $0["terminal"] as? Int == terminal && $0["status"] as? String == "live" }
        let start = bridge.eventCount
        bridge.input(terminal, "pkill -u heeler -f sshd-session\r")
        _ = try await bridge.any("terminal", since: start) {
            $0["terminal"] as? Int == terminal && $0["status"] as? String == "reconnecting"
        }
        _ = try await bridge.any("terminal", since: start, timeout: .seconds(90)) {
            $0["terminal"] as? Int == terminal && $0["status"] as? String == "live"
        }
        bridge.clearOutput(terminal)
        bridge.input(terminal, "\(host.backend.newTab("after-drop")) && echo back-$((50+5))\r")
        try await bridge.output(terminal, containing: "back-55")
        _ = try await bridge.latest("console") { snapshot in
            terminals(snapshot, hostID).contains { [$0["tab"] as? String, $0["title"] as? String].contains("after-drop") }
        }
        let hosts = try await bridge.latest("hosts")
        #expect(hosts.objects("hosts").first { $0["hostId"] as? String == hostID }?[path: "status", "state"] as? String == "connected")
        try await bridge.call("terminal.close", ["terminal": terminal])
    }

    /// The app's onStop and onStart: connections close after the 15 s grace
    /// period and come back on return.
    private func backgroundSuspendsAndForegroundReconnects(_ bridge: BridgeHarness, hostID: String) async throws {
        func state(_ snapshot: JSON) -> String? {
            snapshot.objects("hosts").first { $0["hostId"] as? String == hostID }?[path: "status", "state"] as? String
        }
        let start = bridge.eventCount
        try await bridge.call("app.background")
        _ = try await bridge.any("hosts", since: start) { state($0) == "suspended" }
        try await bridge.call("app.foreground")
        _ = try await bridge.latest("hosts") { state($0) == "connected" }
    }

    // MARK: c. Terminals

    /// A plain shell: the attach repaints the pane, typed bytes reach the
    /// shell, and a resize reaches the pane.
    private func shellTerminalRoundTrips(_ bridge: BridgeHarness, hostID: String, paneID: String) async throws {
        let opened = try await bridge.call("terminal.open", ["hostId": hostID, "paneId": paneID, "columns": 100, "rows": 30])
        let terminal = try #require(opened["terminal"] as? Int)
        _ = try await bridge.latest("terminal") { $0["terminal"] as? Int == terminal && $0["status"] as? String == "live" }
        bridge.input(terminal, "echo bridge-$((6*7))\r")
        try await bridge.output(terminal, containing: "bridge-42")

        bridge.resize(terminal, columns: 83, rows: 21)
        try await Task.sleep(for: .milliseconds(600))
        bridge.clearOutput(terminal)
        // No space in what the check looks for: herdr's renderer moves the
        // cursor over a blank cell instead of printing it.
        bridge.input(terminal, "stty size | tr ' ' x\r")
        try await bridge.output(terminal, containing: "21x83")

        // Bytes for a terminal that is not open are dropped.
        bridge.input(9999, "ignored")
        try await bridge.call("terminal.close", ["terminal": terminal])
        _ = try await bridge.latest("terminal") { $0["terminal"] as? Int == terminal && $0["status"] as? String == "closed" }
        let closed = try await bridge.reply("terminal.retry", ["terminal": terminal])
        #expect(closed[path: "error", "code"] as? String == "notFound")
    }

    /// The agent's pane: its first bytes paint Claude Code's screen.
    private func agentTerminalShowsTheAgent(_ bridge: BridgeHarness, hostID: String, paneID: String) async throws {
        let opened = try await bridge.call("terminal.open", ["hostId": hostID, "paneId": paneID, "columns": 120, "rows": 40])
        let terminal = try #require(opened["terminal"] as? Int)
        try await bridge.output(terminal, containing: "Claude Code")
        try await bridge.call("terminal.close", ["terminal": terminal])
    }

    /// A new shell in a new tmux window, attached at once.
    private func newTerminalOpensAWindow(_ bridge: BridgeHarness, hostID: String) async throws {
        let opened = try await bridge.call("terminal.new", ["hostId": hostID, "columns": 90, "rows": 25])
        let terminal = try #require(opened["terminal"] as? Int)
        let paneID = try #require(opened["paneId"] as? String)
        _ = try await bridge.latest("terminal") { $0["terminal"] as? Int == terminal && $0["status"] as? String == "live" }
        bridge.input(terminal, "echo fresh-$((3*3))\r")
        try await bridge.output(terminal, containing: "fresh-9")
        _ = try await bridge.latest("console") { snapshot in
            terminals(snapshot, hostID).contains { $0["paneId"] as? String == paneID }
        }
        bridge.input(terminal, "exit\r")
        _ = try await bridge.latest("terminal") { snapshot in
            snapshot["terminal"] as? Int == terminal && ["finished", "ended"].contains(snapshot["status"] as? String)
        }
        try await bridge.call("terminal.close", ["terminal": terminal])
    }

    // MARK: d. Chat

    /// The captured transcript shows, a sent message gets its reply, and a
    /// permission dialog shows as `blocked` and is answered from Chat.
    private func chatReadsSendsAndAnswers(_ bridge: BridgeHarness, hostID: String, paneID: String) async throws {
        let opened = try await bridge.call("chat.open", ["hostId": hostID, "paneId": paneID])
        let chat = try #require(opened["chat"] as? Int)
        let first = try await bridge.latest("chat") { $0["chat"] as? Int == chat && $0["phase"] as? String == "following" }
        let messages = first.objects("messages")
        #expect(messages.contains { $0["role"] as? String == "user" && $0["text"] as? String == "Use the Bash tool to run: echo heeler-probe" })
        let tool = try #require(messages.first { $0["role"] as? String == "tool" })
        #expect(tool[path: "tool", "name"] as? String == "Bash")
        #expect(messages.contains { $0["role"] as? String == "assistant" && !($0["markdown"] as? String ?? "").isEmpty && $0["blocks"] == nil })
        #expect(first["isFromCache"] is Bool)
        // Each row with text carries what Copy and Select Text take; the
        // prompt selects in place, a call offers Copy and Select Text.
        let rows = first.objects("rows")
        let prompt = try #require(rows.first { $0["copyText"] as? String == "Use the Bash tool to run: echo heeler-probe" })
        #expect(prompt["selectsInPlace"] as? Bool == true)
        let call = try #require(rows.first { $0["message"] as? String == tool["id"] as? String })
        #expect((call["copyText"] as? String)?.contains("echo heeler-probe") == true)
        #expect(call["selectsInPlace"] == nil)

        let sent = try await bridge.call("chat.send", ["chat": chat, "text": "hello from android"])
        #expect(sent["outcome"] as? String == "delivered")
        let replied = try await bridge.latest("chat") { snapshot in
            snapshot.objects("messages").contains {
                $0["role"] as? String == "assistant" && ($0["text"] as? String)?.contains("Echo from the test host: hello from android") == true
            }
        }
        // The reply continues the conversation: what came before still shows.
        #expect(replied.objects("messages").contains { $0["text"] as? String == "Use the Bash tool to run: echo heeler-probe" })

        try await bridge.call("chat.send", ["chat": chat, "text": "run touch blocked-ok"])
        _ = try await bridge.latest("console") { snapshot in
            agents(snapshot, hostID).first { $0["paneId"] as? String == paneID }?["status"] as? String == "blocked"
        }
        let blocked = try await bridge.latest("chat") { $0["chat"] as? Int == chat && $0["blocked"] is JSON }
        let yes = try #require((blocked[path: "blocked"] as? JSON)?.objects("options").first { $0["label"] as? String == "Yes" })
        try await bridge.call("chat.choose", ["chat": chat, "ordinal": try #require(yes["ordinal"] as? Int)])
        _ = try await bridge.latest("chat") { snapshot in
            snapshot.objects("messages").contains {
                $0["role"] as? String == "assistant" && ($0["text"] as? String)?.contains("touch blocked-ok") == true
            }
        }
        _ = try await bridge.latest("console") { snapshot in
            ["done", "idle"].contains(agents(snapshot, hostID).first { $0["paneId"] as? String == paneID }?["status"] as? String)
        }
        try await chatShowsMarkdownToolsAndEarlierMessages(bridge, chat: chat)
        try await chatAnswersQuestionsAndPlans(bridge, chat: chat, hostID: hostID, paneID: paneID)
        try await bridge.call("chat.close", ["chat": chat])
    }

    /// Claude Code's AskUserQuestion and plan dialogs (the stand-in's `ask`,
    /// `askmulti`, `askform` and `plan`), laid out and answered as iOS's
    /// Blocked card does.
    private func chatAnswersQuestionsAndPlans(
        _ bridge: BridgeHarness, chat: Int, hostID: String, paneID: String
    ) async throws {
        func card(after text: String, _ matches: @escaping (JSON) -> Bool) async throws -> JSON {
            try await bridge.call("chat.send", ["chat": chat, "text": text])
            let snapshot = try await bridge.latest("chat") { ($0["blocked"] as? JSON).map(matches) == true }
            return try #require(snapshot["blocked"] as? JSON)
        }
        // The turn ends with the answer: the transcript records the call's
        // result, and the agent is no longer blocked.
        func answered() async throws {
            _ = try await bridge.latest("chat", timeout: .seconds(90)) { snapshot in
                !snapshot.objects("messages").contains {
                    let status = ($0[path: "tool", "status"] ?? $0[path: "plan", "status"]) as? String
                    return ["running", "awaitingApproval"].contains(status)
                }
            }
            _ = try await bridge.latest("console", timeout: .seconds(90)) { snapshot in
                ["done", "idle"].contains(
                    agents(snapshot, hostID).first { $0["paneId"] as? String == paneID }?["status"] as? String)
            }
        }

        // One question: its answers as rows, and a field for one's own.
        let single = try await card(after: "ask") { $0["kind"] as? String == "claudeQuestion" && $0["choices"] is JSON }
        #expect(single[path: "choices", "style"] as? String == "list")
        #expect(single[path: "entry", "kind"] as? String == "answer")
        let first = try #require((single[path: "choices", "rest"] as? [Int])?.first)
        try await bridge.call("chat.act", ["chat": chat, "action": "choose", "ordinal": first])
        try await answered()

        // Any number of answers: check boxes and the page's button.
        let multi = try await card(after: "askmulti") { $0[path: "choices", "style"] as? String == "check" }
        let boxes = try #require(multi[path: "choices", "rest"] as? [Int])
        #expect(multi["selectionTitle"] is String)
        try await bridge.call("chat.act", ["chat": chat, "action": "submitSelection", "ordinals": [boxes[0], boxes[2]]])
        // Claude Code then asks to review the answers, and Submit leads.
        // Herdr TUI reads that page as idle rather than blocked, so there
        // the card gives way and Esc leaves the page.
        if let review = try? await bridge.latest("chat", timeout: .seconds(20), where: {
            ($0["blocked"] as? JSON)?["kind"] as? String == "claudeQuestionReview"
        }) {
            let submit = try #require(review[path: "blocked", "choices", "lead"] as? Int)
            #expect((review[path: "blocked"] as? JSON)?.objects("content").first?["kind"] as? String == "review")
            try await bridge.call("chat.act", ["chat": chat, "action": "choose", "ordinal": submit])
        } else {
            try await bridge.call("chat.dismiss", ["chat": chat])
        }
        try await answered()

        // Several questions: answered on the card, sent together.
        let form = try await card(after: "askform") { $0["form"] is JSON }
        #expect((form[path: "form"] as? JSON)?.objects("questions").count == 2)
        try await bridge.call("chat.submitForm", ["chat": chat, "answers": [["options": [0, 2]], ["option": 1]]])
        try await answered()

        // A plan: its Markdown, approved by the decision's lead.
        let plan = try await card(after: "plan") { $0["kind"] as? String == "claudePlan" }
        #expect(plan.objects("content").contains { $0["kind"] as? String == "plan" && !($0["markdown"] as? String ?? "").isEmpty && $0["blocks"] == nil })
        #expect(plan[path: "entry", "kind"] as? String == "planFeedback")
        let lead = try #require(plan[path: "choices", "lead"] as? Int)
        try await bridge.call("chat.act", ["chat": chat, "action": "choose", "ordinal": lead])
        try await answered()
    }

    /// The stand-in's `markdown`, `tools` and `long N` replies, as the app
    /// draws them: styled runs, folded tool calls, and a window that Load
    /// Earlier Messages widens.
    private func chatShowsMarkdownToolsAndEarlierMessages(_ bridge: BridgeHarness, chat: Int) async throws {
        try await bridge.call("chat.send", ["chat": chat, "text": "markdown"])
        let markdown = try await bridge.latest("chat") { snapshot in
            snapshot.objects("messages").contains { ($0["text"] as? String)?.contains("That is all.") == true }
        }
        let notes = try #require(markdown.objects("messages").last { ($0["text"] as? String)?.contains("That is all.") == true })
        let md = try #require(notes["markdown"] as? String)
        #expect(md.contains("**bold claim**"))
        #expect(md.contains("|"))
        #expect(notes["blocks"] == nil)

        try await bridge.call("chat.send", ["chat": chat, "text": "tools"])
        let tools = try await bridge.latest("chat") { snapshot in
            snapshot.objects("rows").contains { ($0[path: "group", "summary"] as? String)?.hasPrefix("Ran 2 commands") == true }
                && snapshot.objects("messages").contains { ($0["text"] as? String)?.contains("now returns 2") == true }
        }
        let rows = tools.objects("rows")
        let group = try #require(rows.last { $0["kind"] as? String == "group" })
        let calls = rows.filter { $0["parent"] as? String == group["id"] as? String }
        #expect(calls.count == 5)
        #expect(calls.allSatisfy { $0["nested"] as? Bool == true })

        try await bridge.call("chat.send", ["chat": chat, "text": "long 150"])
        let long = try await bridge.latest("chat") { snapshot in
            snapshot.objects("messages").contains { $0["text"] as? String == "Long transcript written." }
        }
        #expect(long["hasOlder"] as? Bool == true)
        #expect(long.objects("rows").first?["kind"] as? String == "older")
        #expect(!long.objects("messages").contains { $0["text"] as? String == "long question 1" })
        try await bridge.call("chat.loadOlder", ["chat": chat])
        _ = try await bridge.latest("chat") { snapshot in
            snapshot.objects("messages").contains { $0["text"] as? String == "long question 1" }
        }
    }

    private func agents(_ console: JSON, _ hostID: String) -> [JSON] {
        console.objects("hosts").first { $0["hostId"] as? String == hostID }?.objects("agents") ?? []
    }

    private func terminals(_ console: JSON, _ hostID: String) -> [JSON] {
        console.objects("hosts").first { $0["hostId"] as? String == hostID }?.objects("terminals") ?? []
    }
}
