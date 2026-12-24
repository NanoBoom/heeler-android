import Foundation
import Observation
import HeelerPlatformCompat
import HeelerExtensionCore
import HeelerCore
import HeelerChatCore
import HeelerTransport
import HeelerDomain

/// The Android app's composition root (android/BRIDGE.md): what
/// `HeelerAppModel` is on iOS, driven by JSON commands instead of SwiftUI. It
/// owns the stores, turns commands into store calls, and sends a snapshot of
/// each screen's state whenever it changes. Platform-neutral: the JNI layer
/// (`JNIBridge.swift`) and the Linux tests drive it the same way.
@MainActor
package final class HeelerBridge {
    package enum Output: Sendable, Equatable {
        /// One JSON object for `onEvent`.
        case event(String)
        /// Raw bytes for `onTerminalOutput`.
        case terminalOutput(Int, Data)
        /// Compact UTF-8 JSON bytes for Direct JNI `onChatDelta`.
        case chatDelta(Int, Data)
    }

    let emit: @MainActor (Output) -> Void
    private(set) var core: Core?
    /// Observable, so a screen's snapshot follows the object it reads.
    @MainActor @Observable final class Slot<Value: AnyObject> {
        var value: Value?
    }

    /// The open Add Host (`onboarding.open`).
    let onboardingSlot = Slot<BridgeNewHost>()
    var onboarding: BridgeNewHost? {
        get { onboardingSlot.value }
        set { onboardingSlot.value = newValue }
    }
    /// The open New Agent form, and the tasks that follow its Host.
    let newAgentSlot = Slot<StartAgentStore>()
    var newAgentWatches: [any Resendable] = []
    /// The open New Terminal form.
    let newTerminalSlot = Slot<NewTerminalStore>()
    var terminals: [Int: BridgeTerminal] = [:]
    var chats: [Int: BridgeChat] = [:]
    let usageView = BridgeUsageView()
    let hostHelpers = BridgeHostHelpers()
    /// The Host detail page Kotlin opened last (`hostDetail.open`).
    let hostDetailSlot = Slot<BridgeHostDetail>()
    var hostDetail: BridgeHostDetail? {
        get { hostDetailSlot.value }
        set { hostDetailSlot.value = newValue }
    }
    /// The Server page Kotlin opened last (`server.open`).
    let serverPageSlot = Slot<BridgeServerPage>()
    var serverPage: BridgeServerPage? {
        get { serverPageSlot.value }
        set { serverPageSlot.value = newValue }
    }
    /// The open Edit Host (`hostForm.open`).
    let hostFormSlot = Slot<BridgeHostForm>()
    var hostForm: BridgeHostForm? {
        get { hostFormSlot.value }
        set { hostFormSlot.value = newValue }
    }
    /// The open Local Network sheet.
    let localSearchSlot = Slot<BridgeLocalSearch>()
    var localSearch: BridgeLocalSearch? {
        get { localSearchSlot.value }
        set { localSearchSlot.value = newValue }
    }
    /// Kotlin's NsdManager, which the Local Network sheet searches with.
    lazy var bonjour = BridgeBonjour { [weak self] data in self?.emit(.event(String(decoding: data, as: UTF8.self))) }
    /// The open "Choose from Tailnet…" sheet.
    let overlayPeersSlot = Slot<BridgeOverlayPeerPicker>()
    var overlayPeers: BridgeOverlayPeerPicker? {
        get { overlayPeersSlot.value }
        set { overlayPeersSlot.value = newValue }
    }
    /// Every Host's Plugin and Helper, once the stores started.
    var hostUpdates: HostUpdatesStore?
    private var watches: [any Resendable] = []
    private var nextNumber = 1
    /// Where UserDefaults is kept; nil when the saved file could not be read,
    /// so this run leaves it as it is.
    private var settings: SettingsFile?
    /// A `settingsNotPersisted` warning went out and no save has worked since.
    private var settingsWarned = false
    /// The agents whose rows read their Checkout's changes.
    private var listedAgents: Set<ConsoleAgent.ID> = []
    /// The Hosts list is on screen (`host.listVisible`), and the app is in
    /// front (`app.foreground`, `app.background`).
    var hostListVisible = false
    var isForeground = true
    /// The look for new Servers the Hosts list runs.
    var serverLook: Task<Void, Never>?

    /// The stores, once the configuration was accepted.
    struct Core {
        let hostStore: HostStore
        let console: ConsoleStore
        let activity: AppActivityCoordinator
        let knownHosts: UserDefaultsKnownHostsStore
        let credentials: HostCredentialsProvider
        let removals: HostRemovalStore
        let removalDependencies: HostRemovalDependencies
        let devicePublicKey: String
        /// The Agents and Terminals lists' modes, filters and folds, kept as iOS keeps them.
        let agentList: ConsoleListPresentationStore
        let terminalList: TerminalListPresentationStore
        let queries: BridgeListQueries
        let overlays: TailscaleNetworks
        /// The Host Helper's files, from the app's `resourcesDir`.
        let helperBundle: @Sendable () throws -> HostHelperBundle
        /// Each connected Host's CPU, memory and disk, read while the Hosts list shows.
        let metrics: HostSystemMetricsStore
    }

    package init(configurationJSON: String, emit: @escaping @MainActor (Output) -> Void) {
        self.emit = emit
        do {
            let configuration = try BridgeWire.decode(Configuration.self, from: Data(configurationJSON.utf8))
            guard configuration.protocolVersion == BridgeWire.protocolVersion else {
                throw BridgeError(
                    code: "badConfig",
                    message: "protocol \(configuration.protocolVersion), this library speaks \(BridgeWire.protocolVersion)")
            }
            // Configure localization before makeCore and any store construction.
            HeelerLocalization.configure(
                resourcesDir: configuration.resourcesDir,
                language: configuration.locale ?? "en"
            )
            // Before any store reads UserDefaults.
            let settings = SettingsFile(
                directory: URL(fileURLWithPath: configuration.filesDir).appendingPathComponent("config", isDirectory: true))
            let restored = Result { try settings.restore() }
            let core = try Self.makeCore(configuration)
            self.core = core
            start(core)
            send(Event(type: "ready", body: Ready(protocolVersion: BridgeWire.protocolVersion, devicePublicKey: core.devicePublicKey)))
            switch restored {
            case .success:
                self.settings = settings
                do {
                    try settings.check()
                } catch {
                    warnSettingsNotPersisted(String(localized: "settings are not saved to \(settings.url.path): \(error)"))
                }
            case .failure(let error):
                warnSettingsNotPersisted(String(localized: "\(settings.url.path) could not be read, so this run saves nothing: \(error)"))
            }
            observe(core)
        } catch {
            let failure = BridgeError.failed(error)
            send(Event(type: "fatal", body: Reply<Done>.ErrorBody(code: failure.code == "failed" ? "badConfig" : failure.code, message: failure.message)))
        }
    }

    /// Sends `ready` and every current snapshot again, for a new listener.
    package func announce() {
        guard let core else { return }
        send(Event(type: "ready", body: Ready(protocolVersion: BridgeWire.protocolVersion, devicePublicKey: core.devicePublicKey)))
        for watch in watches { watch.resend() }
    }

    // MARK: Inputs

    /// One command from Kotlin.
    package func receive(_ json: String) {
        let data = Data(json.utf8)
        guard let envelope = try? JSONDecoder().decode(BridgeWire.Envelope.self, from: data) else {
            let id = (try? JSONSerialization.jsonObject(with: data) as? [String: Any])?["id"] as? Int
            if let id { reply(id, .failure(BridgeError(code: "badJSON", message: "not a command object"))) }
            return
        }
        guard let core else {
            reply(envelope.id, .failure(BridgeError(code: "notReady", message: "the bridge did not start")))
            return
        }
        Task {
            let result: Result<Data, BridgeError>
            do {
                result = .success(try await perform(envelope.cmd, data, core))
            } catch {
                result = .failure(BridgeError.failed(error))
            }
            // Whatever the command changed is on disk before Kotlin hears back.
            saveSettings()
            reply(envelope.id, result)
        }
    }

    package func terminalInput(_ terminal: Int, _ bytes: Data) {
        terminals[terminal]?.store.send(bytes)
    }

    package func terminalResize(_ terminal: Int, columns: Int, rows: Int) {
        terminals[terminal]?.store.viewDidResize(cols: columns, rows: rows)
    }

    // MARK: Commands

    private func perform(_ command: String, _ data: Data, _ core: Core) async throws -> Data {
        switch command {
        case "app.foreground":
            core.console.prepareForForegroundActivation()
            core.activity.didBecomeActive()
            for terminal in terminals.values { terminal.store.didBecomeActive() }
            isForeground = true
            followHostList(core)
            return done()
        case "app.background":
            core.console.saveUnsentText()
            core.console.flushCoreHostMemory()
            core.console.cancelForegroundActivationPreparation()
            core.activity.didEnterBackground()
            isForeground = false
            followHostList(core)
            return done()
        case "app.locale":
            let arguments = try BridgeWire.decode(LocaleArguments.self, from: data)
            HeelerLocalization.setLanguage(arguments.locale)
            Task { for watch in watches { watch.resend() } }
            return done()
        case "network.path":
            try reportNetworkPath(try BridgeWire.decode(NetworkPath.self, from: data))
            return done()
        case "state.resync":
            Task { for watch in watches { watch.resend() } }
            return done()
        case "device.publicKey":
            return BridgeWire.encode(PublicKey(publicKey: core.devicePublicKey))
        default:
            break
        }
        if command.hasPrefix("onboarding.") {
            return try await performNewHostCommand(command, data, core)
        }
        if command.hasPrefix("host.") {
            return try await performHostCommand(command, data, core)
        }
        if command.hasPrefix("terminal.") {
            return try await performTerminalCommand(command, data, core)
        }
        if command.hasPrefix("chat.") {
            return try await performChatCommand(command, data, core)
        }
        if command.hasPrefix("agent.") {
            return try await performAgentCommand(command, data, core)
        }
        if command.hasPrefix("list.") {
            return try await performListCommand(command, data, core)
        }
        if command.hasPrefix("newAgent.") {
            return try await performNewAgentCommand(command, data, core)
        }
        if command.hasPrefix("newTerminal.") {
            return try await performNewTerminalCommand(command, data, core)
        }
        if command.hasPrefix("overlay.") {
            return try await performOverlayCommand(command, data, core)
        }
        if command.hasPrefix("usage.") {
            return try await performUsageCommand(command, data, core)
        }
        if command.hasPrefix("helper.") {
            return try await performHostHelperCommand(command, data, core)
        }
        if command.hasPrefix("hostDetail.") {
            return try await performHostDetailCommand(command, data, core)
        }
        if command.hasPrefix("server.") {
            return try await performServerPageCommand(command, data, core)
        }
        if command.hasPrefix("updates.") {
            return try await performHostUpdatesCommand(command, data, core)
        }
        if command.hasPrefix("hostForm.") {
            return try await performHostFormCommand(command, data, core)
        }
        if command.hasPrefix("localNetwork.") || command.hasPrefix("bonjour.") {
            return try await performLocalNetworkCommand(command, data, core)
        }
        if command.hasPrefix("overlayPeers.") {
            return try await performOverlayPeersCommand(command, data, core)
        }
        throw BridgeError.unknownCommand(command)
    }

    func done() -> Data {
        BridgeWire.encode(Done())
    }

    /// A number for a new terminal or chat, never reused in this process.
    func takeNumber() -> Int {
        defer { nextNumber += 1 }
        return nextNumber
    }

    private func reportNetworkPath(_ path: NetworkPath) throws {
        #if canImport(Network)
        throw BridgeError(code: "refused", message: "this platform watches its own network path")
        #else
        NetworkPathChanges.report(
            NetworkPathChanges.Signature(
                isSatisfied: path.satisfied, interfaces: path.interfaces ?? [], gateways: path.gateways ?? [],
                defaultInterface: path.defaultInterface))
        #endif
    }

    // MARK: Outputs

    func send(_ value: some Encodable) {
        emit(.event(String(decoding: BridgeWire.encode(value), as: UTF8.self)))
    }

    /// Writes UserDefaults to its file if it changed (SettingsFile).
    private func saveSettings() {
        guard let settings else { return }
        do {
            try settings.save()
            settingsWarned = false
        } catch {
            warnSettingsNotPersisted(String(localized: "settings are not saved to \(settings.url.path): \(error)"))
        }
    }

    /// One `warning` per run of failures, so a lost write never goes unseen.
    private func warnSettingsNotPersisted(_ message: String) {
        guard !settingsWarned else { return }
        settingsWarned = true
        send(Event(type: "warning", body: Reply<Done>.ErrorBody(code: "settingsNotPersisted", message: message)))
    }

    private func reply(_ id: Int?, _ result: Result<Data, BridgeError>) {
        guard let id else { return }
        let text: String
        switch result {
        case .success(let body):
            text = #"{"id":\#(id),"ok":true,"result":\#(String(decoding: body, as: UTF8.self)),"type":"reply"}"#
        case .failure(let error):
            let body = Reply<Done>.ErrorBody(code: error.code, message: error.message)
            text = #"{"error":\#(String(decoding: BridgeWire.encode(body), as: UTF8.self)),"id":\#(id),"ok":false,"type":"reply"}"#
        }
        emit(.event(text))
    }

    /// Sends the snapshot `build` encodes now and after every change, for as
    /// long as the bridge lives or until `dropWatch`.
    @discardableResult
    func feed(_ build: @escaping @MainActor () -> Data) -> any Resendable {
        watch(build) { [weak self] data in
            self?.emit(.event(String(decoding: data, as: UTF8.self)))
        }
    }

    @discardableResult
    func watch<Value: Equatable>(
        _ read: @escaping @MainActor () -> Value, changed: @escaping @MainActor (Value) -> Void
    ) -> any Resendable {
        let watch = Watch(read, changed: changed)
        watches.append(watch)
        return watch
    }

    func dropWatch(_ watch: any Resendable) {
        watch.cancel()
        watches.removeAll { $0 === watch }
    }

    // MARK: Composition

    private static func makeCore(_ configuration: Configuration) throws -> Core {
        guard let key = Data(base64Encoded: configuration.secretKey), key.count == 32 else {
            throw BridgeError(code: "badConfig", message: "secretKey must be 32 bytes, base64")
        }
        let files = URL(fileURLWithPath: configuration.filesDir, isDirectory: true)
        let cache = URL(fileURLWithPath: configuration.cacheDir, isDirectory: true)
        let environment = [
            "XDG_CONFIG_HOME": files.appendingPathComponent("config").path,
            "XDG_DATA_HOME": files.appendingPathComponent("data").path,
            "XDG_CACHE_HOME": cache.path,
            "TMPDIR": cache.appendingPathComponent("tmp").path,
        ]
        for (name, path) in environment.sorted(by: { $0.key < $1.key }) {
            try FileManager.default.createDirectory(atPath: path, withIntermediateDirectories: true)
            setenv(name, path, 1)
        }
        let vault = try SealedSecretVault(directory: files.appendingPathComponent("secrets"), key: key)
        #if !canImport(Security)
        KeychainSecretStore.backend = { service, accessGroup in vault.store(service: service, accessGroup: accessGroup) }
        SharedAppGroupContainer.sharedURL = files
        let overlaySecrets: any SecretStore = KeychainSecretStore(service: TailscaleNetwork.secretService)
        let credentials = HostCredentialsProvider()
        #else
        let overlaySecrets: any SecretStore = vault.store(service: TailscaleNetwork.secretService, accessGroup: nil)
        let sshSecrets = vault.store(service: "dev.bybee.heeler.ssh", accessGroup: nil)
        let credentials = HostCredentialsProvider(
            deviceKeys: DeviceKeyStore(secrets: sshSecrets),
            deviceCertificates: DeviceKeyCertificateStore(secrets: sshSecrets),
            rsaKeys: RSAKeyStore(secrets: sshSecrets),
            secrets: sshSecrets)
        #endif

        // Before any store that dials: they take the route resolver when made.
        #if os(Android)
        let tailscale: any TailscaleNative = LiveTailscaleNative()
        #else
        let tailscale: any TailscaleNative = UnavailableTailscaleNative()
        #endif
        let overlays = TailscaleNetworks(
            defaults: .standard, secrets: overlaySecrets,
            runtime: TailscaleRuntime(
                stateRoot: files.appendingPathComponent("overlay/tailscale", isDirectory: true), native: tailscale))
        OverlayRouteDefaults.register(overlays.runtime)

        let helperBundle = BridgeHostHelpers.bundle(in: configuration.resourcesDir)
        let devicePublicKey = try credentials.deviceKey().authorizedKeysLine(comment: "heeler")
        let knownHosts = UserDefaultsKnownHostsStore.shared
        let hostStore = HostStore()
        let console = ConsoleStore(
            followRecords: ChatFollowRecordStore(defaults: .standard),
            chatCache: FileChatTranscriptCache(),
            hostFileCache: HostFileCache(root: cache.appendingPathComponent("HostFiles", isDirectory: true)),
            coreHostMemory: HerdrCoreHostMemory(
                defaults: .standard, saveDebounce: HerdrCoreHostMemory.defaultSaveDebounce),
            harnessEdits: HarnessConfigEditStore(defaults: .standard),
            pendingTitleRenames: PendingAgentTitleRenameStore(defaults: .standard),
            hostHelperBundle: helperBundle)
        // Usage is on, as iOS has it by default; earlier builds turned it off.
        console.setUsageEnabled(true)
        console.setGitHubEnabled(false)
        // Android parses Markdown in Kotlin (StreamingMarkdownParser) off the main thread.
        console.parsesTimelineMarkdownBlocks = false
        let removalDependencies = HostRemovalDependencies(
            forgetHostRecords: { [weak console] id in
                await knownHosts.forgetHost(id)
                await console?.forgetRemovedHost(id)
            },
            copyHostKeyTrust: { source, record in await knownHosts.copyTrust(from: source, to: record) })
        return Core(
            hostStore: hostStore, console: console,
            activity: AppActivityCoordinator(granter: GraceGranter()),
            knownHosts: knownHosts, credentials: credentials,
            removals: HostRemovalStore(store: hostStore), removalDependencies: removalDependencies,
            devicePublicKey: devicePublicKey,
            agentList: ConsoleListPresentationStore(defaults: .standard),
            terminalList: TerminalListPresentationStore(defaults: .standard), queries: BridgeListQueries(),
            overlays: overlays, helperBundle: helperBundle,
            metrics: HostSystemMetricsStore(console: console))
    }

    /// Only `herdr-core` servers are supported on Android; other server kinds
    /// stay untouched in shared `HeelerDomain` / `HeelerTransport` for iOS.
    nonisolated static func isSupportedHost(_ host: Host) -> Bool {
        host.serverKind == .herdrCore
    }

    nonisolated static func supportedHosts(_ hosts: [Host]) -> [Host] {
        hosts.filter(isSupportedHost)
    }

    nonisolated static var unsupportedHostMessage: String {
        String(localized: "Android supports Herdr Core servers only.")
    }

    /// What `HeelerAppModel.start()` does that applies here: hand the catalog
    /// to the Console, connect, and follow app activity, the network and
    /// declined 2FA prompts.
    private func start(_ core: Core) {
        let hostStore = core.hostStore, console = core.console, overlays = core.overlays
        console.setHosts(Self.supportedHosts(hostStore.hosts), hostsOutOfSight: hostStore.hostsOutOfSight)
        Task { await console.resume() }
        Task {
            await ConsoleActivityDriver(
                activity: core.activity, console: console,
                afterSuspend: { await overlays.suspend() }, afterResume: { await overlays.resume() },
                checkRoutes: {}
            ).run()
        }
        Task {
            var lastPath: NetworkPathChanges.Signature?
            for await signature in NetworkPathChanges.stream() {
                await console.networkPathDidChange(isSatisfied: signature.isSatisfied)
                // Tailscale nodes rebind when the way out changed, not on every report.
                if let lastPath, lastPath.defaultInterface != signature.defaultInterface
                    || lastPath.isSatisfied != signature.isSatisfied {
                    await overlays.networkPathChanged(defaultInterface: signature.defaultInterface)
                }
                lastPath = signature
            }
        }
    }

    private func observe(_ core: Core) {
        let hostStore = core.hostStore, console = core.console
        // The catalog drives the Console, as HeelerAppModel.observeStores does.
        watch({ hostStore.hosts }) { [weak self] (hosts: [Host]) in
            let supported = Self.supportedHosts(hosts)
            console.setHosts(supported, hostsOutOfSight: hostStore.hostsOutOfSight)
            core.agentList.pruneHostFilter(keeping: supported)
            // What looks found on a Host goes with it, as HostListView drops it.
            HostServerDiscoveryStore.shared.retain(hostStore.machines.map(\.id))
            self?.saveSettings()
        }
        // Keyboard-interactive (2FA) prompts are declined (BRIDGE.md, Decisions).
        let prompts = KeyboardInteractivePrompts.shared
        watch({ prompts.requests.map(\.id) }) { ids in
            for id in ids { prompts.answer(id, with: nil) }
        }
        // A listed agent's row reads its Checkout's changes, as an iOS row
        // does while it is on screen; the console snapshot shows the totals.
        watch({ console.agents.map(\.id) }) { [weak self] ids in
            guard let self else { return }
            let listed = Set(ids)
            for agent in console.agents where !listedAgents.contains(agent.id) {
                console.rowChanges.rowAppeared(agent)
            }
            for id in listedAgents.subtracting(listed) { console.rowChanges.rowDisappeared(id) }
            listedAgents = listed
        }
        // The Hosts list reads the Hosts it reaches (HostListView's
        // HostSystemMetricsSampling and lookForServers).
        watch({ HostSystemMetricsStore.targets(in: hostStore.machines, statuses: console.hostStatuses) }) { targets in
            core.metrics.setTargets(targets)
        }
        watch({
            Set(hostStore.machines.filter { machine in
                machine.servers.contains { console.hostStatuses[$0.id] == .connected }
            }.map(\.id))
        }) { [weak self] _ in self?.followHostList(core) }
        feed { [weak self] in self?.hostsSnapshot(core) ?? Data() }
        feed { [weak self] in self?.consoleSnapshot(core) ?? Data() }
        feed { [weak self] in self?.agentListSnapshot(core) ?? Data() }
        feed { [weak self] in self?.terminalListSnapshot(core) ?? Data() }
        feed { [weak self] in self?.newAgentSnapshot() ?? Data() }
        feed { [weak self] in self?.newTerminalSnapshot() ?? Data() }
        feed { [weak self] in self?.onboardingSnapshot(core) ?? Data() }
        feed { [weak self] in self?.overlaysSnapshot(core) ?? Data() }
        feed { [weak self] in self?.hostHelperSnapshot(core) ?? Data() }
        observeHostUpdates(core)
        feed { [weak self] in self?.hostDetailSnapshot(core) ?? Data() }
        feed { [weak self] in self?.serverPageSnapshot(core) ?? Data() }
        feed { [weak self] in self?.hostUpdatesSnapshot(core) ?? Data() }
        feed { [weak self] in self?.hostFormSnapshot(core) ?? Data() }
        feed { [weak self] in self?.localNetworkSnapshot() ?? Data() }
        feed { [weak self] in self?.overlayPeersSnapshot(core) ?? Data() }
        observeHostDetail(core)
        observeServerPage(core)
        observeUsage(core)
    }

    // MARK: Wire types

    private struct Configuration: Decodable {
        let protocolVersion: Int
        let filesDir: String
        let cacheDir: String
        let secretKey: String
        /// Where the app put `helper.zlib` and `i18n/<lang>.json` (BRIDGE.md).
        let resourcesDir: String?
        /// Initial BCP-47 language tag (defaults to `"en"`).
        let locale: String?

        private enum CodingKeys: String, CodingKey {
            case protocolVersion = "protocol", filesDir, cacheDir, secretKey, resourcesDir, locale
        }
    }

    private struct LocaleArguments: Decodable {
        let locale: String
    }

    private struct Ready: Encodable {
        let protocolVersion: Int
        let devicePublicKey: String

        private enum CodingKeys: String, CodingKey {
            case protocolVersion = "protocol", devicePublicKey
        }
    }

    private struct NetworkPath: Decodable {
        let satisfied: Bool
        let interfaces: [String]?
        let gateways: [String]?
        let defaultInterface: String?
    }

    private struct PublicKey: Encodable {
        let publicKey: String
    }
}

/// Android gives a backgrounded app time before it freezes it, unasked, so
/// the Console keeps its connections for the coordinator's grace period
/// (15 s) instead of closing them at once.
@MainActor
private final class GraceGranter: BackgroundExecutionGranting {
    private var next = 0

    func begin(onExpiration: @escaping @MainActor @Sendable () -> Void) -> BackgroundExecutionToken? {
        next += 1
        return BackgroundExecutionToken(rawValue: next)
    }

    func end(_ token: BackgroundExecutionToken) {}
}
