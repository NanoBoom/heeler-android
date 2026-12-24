import Foundation
import Observation
import HeelerPlatformCompat
import HeelerExtensionCore
import HeelerCore
import HeelerDomain

/// The Usage tab's state that iOS keeps in its view (`ConsoleViewState` and
/// `AgentUsageDashboard`): which Hosts, which figure, which days, and whether
/// the tab was ever shown. Kotlin sets it with `usage.*` commands.
@MainActor
@Observable
final class BridgeUsageView {
    /// The tab was shown once: from then on its Hosts are read, as iOS reads
    /// them once the tab is mounted.
    var isOpen = false
    /// nil reads every Host.
    var scopeHostID: Host.ID?
    var metric = AgentUsageMetric.cost
    var range = AgentUsageRange.last30Days
    /// Counts minutes while the tab is open, so ages and reset countdowns
    /// move on as iOS's `TimelineView` moves them.
    var minute = 0
    @ObservationIgnored var refreshes: [Host.ID: (key: AgentUsageStore.RefreshKey, task: Task<Void, Never>)] = [:]
    @ObservationIgnored var clock: Task<Void, Never>?
}

/// Usage (BRIDGE.md, "Usage"): the iPhone's Usage tab as one snapshot, built
/// from the stores and presentations iOS's AgentUsageDashboard reads, with
/// every figure and label already written.
extension HeelerBridge {
    func performUsageCommand(_ command: String, _ data: Data, _ core: Core) async throws -> Data {
        let view = usageView
        switch command {
        case "usage.open":
            open(view)
        case "usage.scope":
            let id = try BridgeWire.decode(UsageScopeArguments.self, from: data).hostId
            guard let id else {
                view.scopeHostID = nil
                return done()
            }
            guard let uuid = UUID(uuidString: id), let entry = usageEntry(containing: uuid, core) else {
                throw BridgeError.notFound("Usage Host \(id)")
            }
            view.scopeHostID = entry.id
        case "usage.metric":
            let name = try BridgeWire.decode(UsageMetricArguments.self, from: data).metric
            guard let metric = AgentUsageMetric(rawValue: name) else { throw BridgeError.badArguments("metric \(name)") }
            view.metric = metric
        case "usage.range":
            let name = try BridgeWire.decode(UsageRangeArguments.self, from: data).range
            guard let range = AgentUsageRange(rawValue: name) else { throw BridgeError.badArguments("range \(name)") }
            view.range = range
        case "usage.refresh":
            await refreshUsage(core)
        case "usage.setChoice":
            let arguments = try BridgeWire.decode(UsageChoiceArguments.self, from: data)
            guard let uuid = UUID(uuidString: arguments.hostId),
                let host = core.console.usageHosts.first(where: { $0.records.contains { $0.id == uuid } })
            else { throw BridgeError.notFound("Usage Host \(arguments.hostId)") }
            var choice = core.console.usageChoice(for: host)
            if let value = arguments.readsUsage { choice.readsUsage = value }
            if let value = arguments.claude { choice.limits.claude = value }
            if let value = arguments.codex { choice.limits.codex = value }
            if let value = arguments.agy { choice.limits.agy = value }
            core.console.setUsageChoice(choice, for: host)
        default:
            throw BridgeError.unknownCommand(command)
        }
        return done()
    }

    /// The Hosts the Usage tab lists, as iOS's ConsoleSidebarView gives them,
    /// once the Console knows them. The Console hears of a new Host a turn
    /// after HostStore, and a read started in between finds no tmux or Herdr
    /// Core connection for it and waits on a Herdr TUI one that never comes.
    /// The Console's catalog is not observed, its Hosts' statuses are: a Host
    /// it takes on changes them, and brings the tab back here.
    private func usageEntries(_ core: Core) -> [AgentUsageHostEntry] {
        let console = core.console
        _ = console.hostStatuses
        let known = Set(console.usageHosts.flatMap(\.records).map(\.id))
        return console.agentUsageEntries(for: core.hostStore.integratedHosts.filter {
            HeelerBridge.isSupportedHost($0) && known.contains($0.id)
        })
    }

    /// The entry of the Host that `id` is a record of.
    private func usageEntry(containing id: Host.ID, _ core: Core) -> AgentUsageHostEntry? {
        let entries = usageEntries(core)
        guard let machine = core.hostStore.machine(containing: id) else { return entries.first { $0.id == id } }
        return entries.first { machine.contains($0.id) }
    }

    /// The scope as iOS's binding reads it: the chosen Host's entry, whichever
    /// of its records Usage reads through now.
    private func usageScope(_ core: Core, _ entries: [AgentUsageHostEntry]) -> Host.ID? {
        guard let id = usageView.scopeHostID, let machine = core.hostStore.machine(containing: id) else {
            return usageView.scopeHostID
        }
        return entries.first { machine.contains($0.id) }?.id
    }

    private func open(_ view: BridgeUsageView) {
        guard !view.isOpen else { return }
        view.isOpen = true
        view.clock = Task { [weak view] in
            while !Task.isCancelled {
                try? await Task.sleep(for: .seconds(60))
                view?.minute += 1
            }
        }
    }

    /// Starts each read iOS's dashboard starts in its background: one per
    /// Server it reads through, again whenever the store's refresh key
    /// changes (`.task(id:)`), Hosts outside the scope a moment later. A
    /// Server's first read waits until its first connection attempt ends:
    /// one started while a Host just added is still connecting never
    /// finishes (measured on the emulator with the tmux test host).
    func observeUsage(_ core: Core) {
        let view = usageView
        watch({ [weak self] () -> [UsageRefreshSlot] in
            guard let self, view.isOpen else { return [] }
            let entries = usageEntries(core)
            let scope = usageScope(core, entries)
            let statuses = core.console.hostStatuses
            return entries.flatMap { entry in
                entry.servers.compactMap { server -> UsageRefreshSlot? in
                    guard server.id == entry.recordID || !entry.isConnected || entry.store.refreshFailure != nil,
                        let status = statuses[server.id], status != .connecting
                    else { return nil }
                    return UsageRefreshSlot(
                        server: server.id, key: server.store.refreshKey, isScoped: scope == nil || scope == entry.id)
                }
            }
        }) { [weak self] slots in
            guard let self else { return }
            let current = Set(slots.map(\.server))
            for (id, refresh) in view.refreshes where !current.contains(id) {
                refresh.task.cancel()
                view.refreshes[id] = nil
            }
            for slot in slots where view.refreshes[slot.server]?.key != slot.key {
                view.refreshes[slot.server]?.task.cancel()
                guard let store = usageEntries(core).flatMap(\.servers).first(where: { $0.id == slot.server })?.store
                else { continue }
                let isScoped = slot.isScoped
                view.refreshes[slot.server] = (slot.key, Task {
                    if !isScoped {
                        try? await Task.sleep(for: .milliseconds(250))
                        guard !Task.isCancelled else { return }
                    }
                    await store.refresh(userInitiated: isScoped)
                })
            }
        }
        feed { [weak self] in self?.usageSnapshot(core) ?? Data() }
    }

    /// Pull to refresh, as iOS's dashboard does it: each connected Host
    /// through the Server it reads now, its other Servers only when that
    /// read fails; a Host not connected through every Server.
    private func refreshUsage(_ core: Core) async {
        let entries = usageEntries(core)
        let scope = usageScope(core, entries)
        let scoped = scope.map { id in entries.filter { $0.id == id } } ?? entries
        await withDiscardingTaskGroup { group in
            for entry in scoped {
                if entry.isConnected {
                    let active = entry.store
                    let siblings = entry.servers.filter { $0.id != entry.recordID }.map(\.store)
                    group.addTask {
                        await active.pullToRefresh()
                        let failed = await MainActor.run {
                            if case .failed = active.state { return true }
                            return active.refreshFailure != nil
                        }
                        guard failed else { return }
                        for sibling in siblings { await sibling.pullToRefresh() }
                    }
                } else {
                    for store in entry.servers.map(\.store) {
                        group.addTask { await store.pullToRefresh() }
                    }
                }
            }
        }
    }

    // MARK: Snapshot

    func usageSnapshot(_ core: Core) -> Data {
        let view = usageView
        _ = view.minute
        let console = core.console
        let entries = usageEntries(core)
        let scopeID = usageScope(core, entries)
        let scopedEntries = scopeID.map { id in entries.filter { $0.id == id } } ?? entries
        let scope = AgentUsageScope.cached(for: scopedEntries.map(\.reading))
        let locale = UsageDays.deviceLocale
        let page = UsagePage(
            scope: scope, scopedEntries: scopedEntries, metric: view.metric, range: view.range,
            locale: locale, calendar: UsageDays.calendar(locale), now: .now)
        let everyHostIsOff = console.everyUsageHostIsOff
        let content: String
        if entries.isEmpty, !everyHostIsOff {
            content = "noHosts"
        } else if entries.isEmpty || scope.isEmpty && !scope.isInitialLoading {
            content = "message"
        } else if scope.isInitialLoading {
            content = "loading"
        } else {
            content = "report"
        }
        let isReport = content == "report"
        let isLoading = content == "loading"
        let snapshot = UsageSnapshot(
            open: view.isOpen,
            scope: scopeID?.uuidString,
            metric: view.metric.rawValue,
            range: view.range.rawValue,
            metrics: AgentUsageMetric.allCases.map { .init(id: $0.rawValue, title: $0.title) },
            ranges: AgentUsageRange.allCases.map { .init(id: $0.rawValue, title: $0.title) },
            title: scopeID.flatMap { id in entries.first { $0.id == id }?.name } ?? String(localized: "All Hosts"),
            subtitle: content == "noHosts" ? nil : page.subtitle,
            canRefresh: !(scope.isInitialLoading || scope.isRefreshing),
            menu: entries.isEmpty ? [] : UsagePage.menu(entries: entries, chosen: scopeID, locale: locale),
            content: content,
            message: content == "message"
                ? page.message(entries: entries, everyHostIsOff: everyHostIsOff) : nil,
            failures: isReport ? page.failures : [],
            hero: isReport || isLoading ? page.hero : nil,
            limits: isReport || isLoading && scope.hasReadyLimits ? page.limits
                : isLoading ? page.loadingLimits : nil,
            chart: isReport ? page.chart : nil,
            days: isReport ? page.days : [],
            calendar: isReport ? page.calendarCard : isLoading ? page.loadingCalendar : nil,
            hosts: isReport && scopeID == nil && entries.count > 1 ? page.hosts : nil,
            loadingHosts: isLoading && scopeID == nil && entries.count > 1
                ? entries.map(\.name) : nil,
            programs: isReport ? page.programs : nil,
            footer: isReport ? page.footer : isLoading ? [UsagePage.costNote] : [],
            details: page.details,
            settings: UsagePage.settings(console))
        return BridgeWire.encode(Event(type: "usage", body: snapshot))
    }
}

private struct UsageRefreshSlot: Equatable {
    let server: Host.ID
    let key: AgentUsageStore.RefreshKey
    let isScoped: Bool
}

private struct UsageScopeArguments: Decodable { let hostId: String? }
private struct UsageMetricArguments: Decodable { let metric: String }
private struct UsageRangeArguments: Decodable { let range: String }
private struct UsageChoiceArguments: Decodable {
    let hostId: String
    let readsUsage: Bool?
    let claude: Bool?
    let codex: Bool?
    let agy: Bool?
}

// MARK: - Wire types

struct UsageSnapshot: Encodable {
    struct Choice: Encodable {
        let id: String
        let title: String
    }

    let open: Bool
    let scope: String?
    let metric: String
    let range: String
    let metrics: [Choice]
    let ranges: [Choice]
    let title: String
    let subtitle: String?
    let canRefresh: Bool
    let menu: [UsageMenuItem]
    let content: String
    let message: UsageMessage?
    let failures: [UsageFailure]
    let hero: UsageHero?
    let limits: UsageLimitsSection?
    let chart: UsageChart?
    let days: [UsageDay]
    let calendar: UsageCalendar?
    let hosts: UsageHostsSection?
    let loadingHosts: [String]?
    let programs: UsageProgramsSection?
    let footer: [String]
    let details: UsageDetails
    let settings: [UsageHostSettings]
}

/// A light and a dark color, `#RRGGBB`.
struct BridgeColor: Encodable, Equatable {
    let light: String
    let dark: String

    init(_ light: (Double, Double, Double), _ dark: (Double, Double, Double)) {
        self.light = Self.hex(light)
        self.dark = Self.hex(dark)
    }

    init(white light: Double, _ dark: Double) {
        self.init((light, light, light), (dark, dark, dark))
    }

    private static func hex(_ rgb: (Double, Double, Double)) -> String {
        func byte(_ value: Double) -> Int { Int((min(max(value, 0), 1) * 255).rounded()) }
        return String(format: "#%02X%02X%02X", byte(rgb.0), byte(rgb.1), byte(rgb.2))
    }

    /// Each program's color, as iOS's `AgentUsageStyle.color(for:)` has it.
    static func program(_ program: String) -> Self {
        switch program {
        case "claude": return Self((0.851, 0.467, 0.341), (0.878, 0.541, 0.427))
        case "codex": return Self((0.110, 0.110, 0.118), (0.949, 0.949, 0.969))
        case "agy": return Self((0.192, 0.525, 1.000), (0.302, 0.592, 1.000))
        case "omp": return Self((0.118, 0.596, 0.431), (0.220, 0.761, 0.573))
        case "pi": return Self((0.459, 0.314, 0.878), (0.620, 0.494, 0.969))
        default:
            let fallbacks = [
                Self((0.824, 0.310, 0.522), (0.949, 0.443, 0.651)),
                Self((0.086, 0.569, 0.655), (0.239, 0.745, 0.831)),
                Self((0.765, 0.514, 0.055), (0.945, 0.710, 0.224)),
                Self((0.369, 0.561, 0.165), (0.541, 0.761, 0.298)),
                Self((0.678, 0.333, 0.769), (0.816, 0.506, 0.902)),
            ]
            var hash: UInt64 = 14_695_981_039_346_656_037
            for byte in program.utf8 {
                hash ^= UInt64(byte)
                hash &*= 1_099_511_628_211
            }
            return fallbacks[Int(hash % UInt64(fallbacks.count))]
        }
    }
}

struct UsageMenuItem: Encodable {
    /// nil for All Hosts.
    let hostId: String?
    let title: String
    let detail: String?
    let enabled: Bool
    let chosen: Bool
    /// `all`, `host`, or `offline` (a Host not connected).
    let icon: String
}

struct UsageMessage: Encodable {
    /// `noHosts`, `usageOff` (offer Usage Settings), or `note`.
    let kind: String
    let lines: [String]
    /// The Host whose detail's Host Helper sheet the message leads to.
    var hostHelper: String? = nil
}

struct UsageFailure: Encodable {
    let message: String
    let note: String
}

struct UsageHero: Encodable {
    let label: String
    /// What follows a held day's name in the label: " · Estimated API cost".
    let dayLabel: String
    let value: String
    /// "tokens" after the figure, for Tokens.
    let unit: String?
    let lines: [String]
    let unpriced: String?
    let notIncluded: String?
}

struct UsageLimitChip: Encodable {
    let id: String
    let program: String
    let color: BridgeColor
    let top: String
    let bottom: String
    /// 0 to 100; nil while there is no live reading.
    let percent: Double?
    let percentText: String?
    /// `red` from 90%, `orange` from 70%, else the program's color.
    let ring: String?
    let loading: Bool
}

struct UsageLimitsSection: Encodable {
    let detail: String?
    /// "Usage Limits are off." when there is no chip.
    let off: String?
    let chips: [UsageLimitChip]
    /// Placeholders while the first read runs.
    let loading: Bool
}

struct UsageChart: Encodable {
    struct Legend: Encodable {
        let program: String
        let name: String
        let color: BridgeColor
    }

    struct Band: Encodable {
        let program: String
        let name: String
        let color: BridgeColor
        /// The area's opacity under the line.
        let fill: Fill
        let lower: [Double]
        let upper: [Double]
    }

    struct Fill: Encodable {
        let light: Double
        let dark: Double
    }

    struct Label: Encodable {
        let index: Int
        let text: String
        /// `leading`, `center` or `trailing` of the day.
        let anchor: String
    }

    struct Tick: Encodable {
        let value: Double
        let text: String
    }

    let legend: [Legend]
    let accessibility: String
    let dates: [String]
    /// Bottom band first, drawn in this order.
    let bands: [Band]
    let labels: [Label]
    let ticks: [Tick]
    let top: Double
}

struct UsageDay: Encodable {
    struct Row: Encodable {
        let name: String
        let program: String?
        let color: BridgeColor?
        let cost: String
        let tokens: String
        /// "12M tokens".
        let tokensLine: String?
        let detail: String?
        let split: [Split]?
    }

    struct Split: Encodable {
        let id: String
        let title: String
        let value: Int64
        let color: BridgeColor
    }

    let date: String
    /// "Sat, Nov 29".
    let title: String
    let hero: Hero
    let cost: String
    /// "Estimated API cost · 1.2B tokens".
    let line: String
    let place: String
    let programs: [Row]
    let hosts: [Row]

    struct Hero: Encodable {
        let value: String
        let unit: String?
        let lines: [String]
        let unpriced: String?
    }
}

struct UsageCalendar: Encodable {
    struct Cell: Encodable {
        let day: String
        let number: String
        /// 0 to 4, the shade of the day's figure.
        let level: Int
        let today: Bool
        let future: Bool
        let uncovered: Bool
        /// Not ahead of today, inside the 30 days and recorded: tapping opens the day.
        let selectable: Bool
    }

    let title: String
    let caption: String
    let shortCaption: String
    let weekdays: [String]
    let cells: [Cell]
    let showsUncovered: Bool
    let note: String?
}

struct UsageHostsSection: Encodable {
    struct Row: Encodable {
        let hostId: String
        let name: String
        let subtitle: String
        let value: String?
        let excluded: Bool
        let offline: Bool
        /// The Host whose detail's Host Helper sheet the row leads to.
        var hostHelper: String? = nil
    }

    let detail: String
    let rows: [Row]
}

struct UsageProgramsSection: Encodable {
    struct Share: Encodable {
        let program: String
        let color: BridgeColor
        let share: Double
    }

    struct Row: Encodable {
        let program: String
        let name: String
        let color: BridgeColor
        let value: String
        let detail: String
        let unpriced: String?
    }

    let detail: String
    let bar: [Share]
    let rows: [Row]
}

struct UsageDetails: Encodable {
    struct Host: Encodable {
        let hostId: String
        let name: String
        /// A line in place of the cards: loading, not connected, why not.
        let state: String?
        let stateLoading: Bool
        let off: String?
        let cards: [Card]
    }

    struct Card: Encodable {
        let id: String
        let program: String
        let color: BridgeColor
        let title: String
        let plan: String?
        /// A reason the Account adds nothing (shown with a warning sign).
        let warning: String?
        let loading: String?
        let notes: [String]
        let message: String?
        let groups: [Group]
    }

    struct Group: Encodable {
        let name: String?
        let windows: [Window]
    }

    struct Window: Encodable {
        let name: String
        let percent: Double?
        let percentText: String?
        /// "Expired · current usage unknown" or "Current usage unknown".
        let note: String?
        let reset: String?
        let countdown: String?
    }

    let hosts: [Host]
    let footer: [String]
}

struct UsageHostSettings: Encodable {
    struct Toggle: Encodable {
        let id: String
        let title: String
        let on: Bool
    }

    let hostId: String
    let name: String
    let readsUsage: Bool
    let summary: String
    let readsFooter: String
    let limits: [Toggle]
    let notes: [String]
}

// MARK: - A Server's page

/// The Server page's Usage section (`AgentUsageSection`): the Host's 30 days
/// at a glance, its tightest Usage Limits window, and the way into Usage.
struct ServerUsage: Encodable {
    let header: String
    /// The figures; without `cost` they are redacted while the first read runs.
    let summary: Summary?
    /// What stands in for the figures.
    let message: Message?
    let limit: Limit?
    let open: String

    struct Summary: Encodable {
        let caption: String
        let cost: String?
        let tokens: String?
        /// Each of the last 30 days' cost on iOS's ramp, 0 to 4, oldest first.
        let days: [Int]
        /// The first day's date under the strip.
        let first: String?
        let today: String
        let refreshing: String?
        let failure: UsageRefreshFailure?
    }

    struct Message: Encodable {
        let text: String
        /// A spinner leads it.
        let loading: Bool
    }

    struct Limit: Encodable {
        let title: String
        let subtitle: String
        let percent: Double?
        let percentText: String?
        let color: BridgeColor
        let loading: Bool
    }
}

/// A failed refresh over the report it kept (`AgentUsageRefreshFailureNote`).
struct UsageRefreshFailure: Encodable {
    let title: String
    let message: String
    let note: String
}

extension HeelerBridge {
    func serverUsage(_ id: Host.ID, name: String, store: AgentUsageStore) -> ServerUsage {
        _ = usageView.minute
        let locale = UsageDays.deviceLocale
        let now = Date.now
        let scope = AgentUsageScope.cached(for: [AgentUsageHostEntry(id: id, name: name, store: store, isConnected: true).reading])
        let caption = String(localized: "Estimated API cost · Last 30 days")
        let today = String(localized: "Today")
        var summary: ServerUsage.Summary?
        var message: ServerUsage.Message?
        var chip: UsageLimitChips?
        if store.isInitialLoading {
            summary = .init(
                caption: caption, cost: nil, tokens: nil, days: [], first: nil, today: today, refreshing: nil, failure: nil)
            if case .available(let report) = store.state, report.hasReadyLimits {
                chip = UsageLimitChips.closest(in: scope, now: now)
            }
        } else if case .available(let report) = store.state {
            let total = scope.total(.last30Days)
            let dates = Array(scope.dates.suffix(30))
            let values = dates.map { scope.day($0).estimatedCostUSD ?? 0 }
            let maximum = values.max() ?? 0
            summary = .init(
                caption: caption,
                cost: AgentUsageStyle.cost(total.estimatedCostUSD, locale: locale),
                tokens: String(localized: "\(AgentUsageStyle.tokens(total.tokens.total, locale: locale)) tokens on this Host"),
                days: values.map { maximum > 0 ? Int(($0 / maximum * 4).rounded(.up)) : 0 },
                first: dates.first.map {
                    AgentUsageCalendarDay.text($0, locale: locale, calendar: UsageDays.calendar(locale), includesYear: false)
                },
                today: today,
                refreshing: report.refreshing == true ? String(localized: "Refreshing") : nil,
                failure: store.refreshFailure.map { failure in
                    .init(
                        title: String(localized: "Last refresh failed"), message: failure,
                        note: store.isRetryingRefresh
                            ? String(localized: "Showing the last report while Heeler retries.")
                            : String(localized: "Showing the last report. Pull to try again."))
                })
            chip = UsageLimitChips.closest(in: scope, now: now)
        } else {
            let loading = store.state == .idle || store.state == .loading
            message = .init(text: UsagePage.stateLines(store.state).joined(separator: "\n"), loading: loading)
        }
        return ServerUsage(
            header: String(localized: "Usage"), summary: summary, message: message,
            limit: chip.map { chip in
                let program = AgentUsageReport.Program.displayName(for: chip.program)
                return .init(
                    title: chip.account.map { "\($0) · \(chip.title)" } ?? chip.title,
                    subtitle: chip.resetsAt.flatMap { reset in
                        reset > now
                            ? String(localized: "\(program) · resets in \(AgentUsageStyle.countdown(to: reset, now: now, locale: locale))")
                            : nil
                    } ?? program,
                    percent: chip.percent,
                    percentText: chip.percent.map { ($0 / 100).formatted(.percent.precision(.fractionLength(0)).locale(locale)) },
                    color: .program(chip.program), loading: chip.isLoading)
            },
            open: String(localized: "Open in Usage"))
    }
}

// MARK: - The page

/// What iOS's AgentUsageDashboard draws for one scope on an iPhone, as text
/// and numbers.
@MainActor
struct UsagePage {
    let scope: AgentUsageScope
    let scopedEntries: [AgentUsageHostEntry]
    let metric: AgentUsageMetric
    let range: AgentUsageRange
    let locale: Locale
    let calendar: Calendar
    let now: Date

    static var costNote: String {
        String(localized: "Estimated API cost is based on recorded Token Usage, not your subscription bill.")
    }

    var subtitle: String? {
        if scope.isInitialLoading { return String(localized: "Loading Usage…") }
        if scope.isRefreshing { return String(localized: "Refreshing") }
        let oldest = scope.included.compactMap { AgentUsageLimitsCopy.date($0.report.generatedAt) }.min()
        return oldest.map {
            String(localized: "Updated \($0.formatted(Date.FormatStyle(date: .omitted, time: .shortened, locale: locale, calendar: calendar)))")
        }
    }

    private var metricName: String {
        metric == .cost ? String(localized: "Estimated API cost") : String(localized: "Token Usage")
    }

    private func dayText(_ day: String, includesYear: Bool = false, includesWeekday: Bool = false) -> String {
        AgentUsageCalendarDay.text(
            day, locale: locale, calendar: calendar, includesYear: includesYear, includesWeekday: includesWeekday)
    }

    private func value(_ summary: AgentUsageReport.Summary) -> String {
        metric == .cost
            ? AgentUsageStyle.cost(summary.estimatedCostUSD, locale: locale)
            : AgentUsageStyle.tokens(summary.tokens.total, locale: locale)
    }

    // MARK: Scope menu

    static func menu(entries: [AgentUsageHostEntry], chosen: Host.ID?, locale: Locale) -> [UsageMenuItem] {
        let scope = AgentUsageScope.cached(for: entries.map(\.reading))
        var items = [UsageMenuItem(
            hostId: nil, title: String(localized: "All Hosts"), detail: nil, enabled: true, chosen: chosen == nil,
            icon: "all")]
        for host in scope.included {
            let detail = host.isConnected && host.report.isAwaitingInitialScan && host.refreshFailure == nil
                ? String(localized: "Loading…")
                : String(localized: "\(AgentUsageStyle.cost(host.last30Days.estimatedCostUSD, locale: locale)) est. · 30 days")
            items.append(.init(
                hostId: host.id.uuidString, title: host.name, detail: detail, enabled: true,
                chosen: chosen == host.id, icon: "host"))
        }
        for host in scope.loading {
            items.append(.init(
                hostId: host.id.uuidString, title: host.name, detail: String(localized: "Loading…"), enabled: true,
                chosen: chosen == host.id, icon: "host"))
        }
        for host in scope.excluded {
            items.append(.init(
                hostId: host.id.uuidString, title: host.name, detail: host.reason, enabled: false,
                chosen: chosen == host.id, icon: host.exclusion == .notConnected ? "offline" : "host"))
        }
        return items
    }

    // MARK: Messages

    func message(entries: [AgentUsageHostEntry], everyHostIsOff: Bool) -> UsageMessage {
        if entries.isEmpty, everyHostIsOff {
            return UsageMessage(kind: "usageOff", lines: [String(localized: "Usage is off for every Host.")])
        }
        if let entry = scopedEntries.first, scopedEntries.count == 1, entry.isConnected {
            return UsageMessage(
                kind: "note", lines: Self.stateLines(entry.store.state),
                hostHelper: entry.store.state.leadsToHostHelper ? entry.recordID.uuidString : nil)
        }
        return UsageMessage(
            kind: "note",
            lines: [String(localized: "No Host in this scope can report Usage right now.")]
                + scope.excluded.map { "\($0.name) · \($0.reason)" })
    }

    /// iOS's AgentUsageContent for a Host that reports nothing to add up.
    static func stateLines(_ state: AgentUsageStore.State) -> [String] {
        switch state {
        case .idle, .loading: [String(localized: "Loading Usage…")]
        case .requirement(let message): [message]
        case .hostHelper(let need): [need.message]
        case .unsupportedPlatform: [String(localized: "Not supported on Windows")]
        case .runtimeMissing:
            [String(localized: "Use any Agent on this computer once, or restart Herdr, then refresh Usage.")]
        case .updateRequired: [String(localized: "Update Heeler to read this Host's Usage format.")]
        case .failed(let message): [message]
        case .available: [String(localized: "No Token Usage recorded on this Host yet.")]
        }
    }

    var failures: [UsageFailure] {
        scope.included.filter { $0.refreshFailure != nil }.map { host in
            let failure = host.refreshFailure ?? ""
            return UsageFailure(
                message: scope.included.count == 1 ? failure : "\(host.name): \(failure)",
                note: host.isRetryingRefresh
                    ? String(localized: "Showing the last report while Heeler retries.")
                    : String(localized: "Showing the last report. Pull to try again."))
        }
    }

    // MARK: Hero

    private var notIncluded: String? {
        guard !scope.excluded.isEmpty else { return nil }
        let names = scope.excluded.map(\.name).formatted(.list(type: .and).locale(locale))
        return String(localized: "Not included: \(names)")
    }

    /// "211M tokens on these 2 Hosts": the figure the hero does not lead with.
    private func otherFigure(_ summary: AgentUsageReport.Summary) -> String {
        let hostCount = scope.included.count
        switch metric {
        case .cost:
            let tokens = AgentUsageStyle.tokens(summary.tokens.total, locale: locale)
            return hostCount == 1
                ? String(localized: "\(tokens) tokens on this Host")
                : String(localized: "\(tokens) tokens on these \(hostCount.formatted()) Hosts")
        case .tokens:
            let cost = AgentUsageStyle.cost(summary.estimatedCostUSD, locale: locale)
            return hostCount == 1
                ? String(localized: "Estimated API cost \(cost) on this Host")
                : String(localized: "Estimated API cost \(cost) on these \(hostCount.formatted()) Hosts")
        }
    }

    private func unpriced(_ summary: AgentUsageReport.Summary) -> String? {
        guard metric == .cost, let unpriced = summary.unpricedTokens, unpriced > 0 else { return nil }
        return String(localized: "Includes unpriced tokens (\(AgentUsageStyle.tokens(unpriced, locale: locale)))")
    }

    var hero: UsageHero {
        let summary = scope.total(range)
        return UsageHero(
            label: "\(metricName) · \(range.name)",
            dayLabel: " · \(metricName)",
            value: value(summary),
            unit: metric == .tokens ? String(localized: "tokens") : nil,
            lines: [otherFigure(summary)],
            unpriced: unpriced(summary),
            notIncluded: notIncluded)
    }

    // MARK: Usage Limits

    private var anyLimitsEnabled: Bool {
        scopedEntries.contains { $0.store.limits.claude || $0.store.limits.codex || $0.store.limits.agy }
    }

    var limits: UsageLimitsSection {
        let chips = UsageLimitChips.chips(in: scope, now: now)
        let showsHost = scope.included.count > 1
        return UsageLimitsSection(
            detail: showsHost && !chips.isEmpty ? String(localized: "per Host") : nil,
            off: chips.isEmpty ? String(localized: "Usage Limits are off.") : nil,
            chips: chips.map { chip in
                let lines = chip.lines(showsHost: showsHost)
                let ring: String? = chip.percent.map { $0 >= 90 ? "red" : $0 >= 70 ? "orange" : "program" }
                return UsageLimitChip(
                    id: chip.id, program: chip.program, color: .program(chip.program),
                    top: lines.top, bottom: lines.bottom, percent: chip.percent,
                    percentText: chip.percent.map {
                        ($0 / 100).formatted(.percent.precision(.fractionLength(0)).locale(locale))
                    },
                    ring: ring, loading: chip.isLoading)
            },
            loading: false)
    }

    var loadingLimits: UsageLimitsSection {
        let activeCount = max(scopedEntries.count - scope.excluded.count, 0)
        return UsageLimitsSection(
            detail: activeCount > 1 && anyLimitsEnabled ? String(localized: "per Host") : nil,
            off: anyLimitsEnabled ? nil : String(localized: "Usage Limits are off."),
            chips: [], loading: anyLimitsEnabled)
    }

    // MARK: Chart

    /// The newest days shown; Today keeps a week for context.
    private var chartDates: [String] { Array(scope.dates.suffix(max(range.dayCount, 7))) }

    var chart: UsageChart {
        let dates = chartDates
        var base = [Double](repeating: 0, count: dates.count)
        let bands = scope.programs.reversed().map { program in
            let values = dates.map { day in program.dailyEntry(for: day).map { metric.value(of: $0.summary) } ?? 0 }
            let lower = base
            for index in values.indices { base[index] += values[index] }
            return UsageChart.Band(
                program: program.program, name: program.displayName, color: .program(program.program),
                // Codex's near-black needs a lighter wash than Claude Code's orange.
                fill: program.program == "codex" ? .init(light: 0.07, dark: 0.10) : .init(light: 0.15, dark: 0.20),
                lower: lower, upper: base)
        }
        let ticks = Self.ticks(maximum: base.max() ?? 0)
        return UsageChart(
            legend: scope.programs.map { .init(program: $0.program, name: $0.displayName, color: .program($0.program)) },
            accessibility: metric == .cost
                ? String(localized: "Daily estimated API cost") : String(localized: "Daily tokens"),
            dates: dates, bands: bands,
            labels: axisLabels(dates),
            ticks: ticks.map { .init(value: $0, text: axisValue($0)) },
            top: ticks.last ?? 1)
    }

    /// Four labels, the newest always named; the first starts at its day,
    /// the last ends at its day.
    private func axisLabels(_ dates: [String]) -> [UsageChart.Label] {
        let indices: [Int]
        if dates.count > 4 {
            let step = max((dates.count - 1) / 3, 1)
            indices = stride(from: dates.count - 1, through: 0, by: -step).reversed()
        } else {
            indices = Array(dates.indices)
        }
        return indices.enumerated().map { position, index in
            UsageChart.Label(
                index: index, text: dayText(dates[index]),
                anchor: position == 0 ? "leading" : position == indices.count - 1 ? "trailing" : "center")
        }
    }

    /// About three round values from zero past the highest day, as Swift
    /// Charts' automatic axis picks them.
    static func ticks(maximum: Double) -> [Double] {
        guard maximum > 0 else { return [0, 0.5, 1] }
        let power = pow(10, (log10(maximum / 2)).rounded(.down))
        for factor in [1, 2, 2.5, 5, 10] as [Double] {
            let step = factor * power
            let count = Int((maximum / step).rounded(.up))
            if count <= 3 { return (0...max(count, 1)).map { Double($0) * step } }
        }
        return [0, maximum]
    }

    private func axisValue(_ value: Double) -> String {
        switch metric {
        case .cost:
            // Cents only for ticks between whole dollars, so $0.50 is not shown as $0.
            value.formatted(AgentUsageStyle.usd(locale: locale)
                .precision(.fractionLength(value.rounded() == value ? 0 : 2)))
        case .tokens:
            value.formatted(.number.notation(.compactName).locale(locale))
        }
    }

    // MARK: Days

    private static var tokenTypes: [(id: String, title: String, keyPath: KeyPath<AgentUsageReport.Tokens, Int64>,
        color: BridgeColor)] {
        [
            ("input", String(localized: "Input"), \.input, BridgeColor(white: 0.42, 0.63)),
            ("cacheRead", String(localized: "Cache read"), \.cacheRead, BridgeColor(white: 0.71, 0.36)),
            ("cacheWrite", String(localized: "Cache write"), \.cacheWrite, BridgeColor(white: 0.28, 0.79)),
            ("output", String(localized: "Output"), \.output, BridgeColor(white: 0.12, 0.95)),
        ]
    }

    /// The calendar's 30 days and the chart's, each as the chart's readout,
    /// the held hero and the calendar's day sheet show it.
    var days: [UsageDay] {
        let hostCount = scope.included.count
        let place = hostCount == 1
            ? String(localized: "Token Usage on this Host")
            : String(localized: "Token Usage on these \(hostCount.formatted()) Hosts")
        let today = scope.dates.last ?? UsageDays.today(calendar: calendar, now: now)
        let calendarDays = AgentUsageCalendarDay.date(today).map { end in
            (0..<30).compactMap { UsageDays.gmt.date(byAdding: .day, value: $0 - 29, to: end).map(UsageDays.day(of:)) }
        } ?? []
        return Set(calendarDays + chartDates).sorted().map { day in
            let summary = scope.day(day)
            let tokens = AgentUsageStyle.tokens(summary.tokens.total, locale: locale)
            return UsageDay(
                date: day,
                title: dayText(day, includesWeekday: true),
                hero: .init(
                    value: value(summary), unit: metric == .tokens ? String(localized: "tokens") : nil,
                    lines: [otherFigure(summary)], unpriced: unpriced(summary)),
                cost: AgentUsageStyle.cost(summary.estimatedCostUSD, locale: locale),
                line: String(localized: "Estimated API cost · \(tokens) tokens"),
                place: place,
                programs: scope.programs.map { program in
                    let summary = program.dailyEntry(for: day)?.summary
                    return UsageDay.Row(
                        name: program.displayName, program: program.program, color: .program(program.program),
                        cost: summary.map { AgentUsageStyle.cost($0.estimatedCostUSD, locale: locale) } ?? "–",
                        tokens: summary.map { AgentUsageStyle.tokens($0.tokens.total, locale: locale) } ?? "–",
                        tokensLine: summary.map {
                            String(localized: "\(AgentUsageStyle.tokens($0.tokens.total, locale: locale)) tokens")
                        },
                        detail: nil,
                        split: Self.tokenTypes.map { type in
                            .init(id: type.id, title: type.title,
                                value: summary?.tokens[keyPath: type.keyPath] ?? 0, color: type.color)
                        })
                },
                hosts: hostCount > 1 ? scope.included.map { host in
                    let summary = AgentUsageScope.sum(host.programs.compactMap { program in
                        program.okTotals == nil ? nil : program.tokenUsage.daily?.first { $0.date == day }?.summary
                    })
                    return UsageDay.Row(
                        name: host.name, program: nil, color: nil,
                        cost: AgentUsageStyle.cost(summary.estimatedCostUSD, locale: locale),
                        tokens: AgentUsageStyle.tokens(summary.tokens.total, locale: locale),
                        tokensLine: String(localized: "\(AgentUsageStyle.tokens(summary.tokens.total, locale: locale)) tokens"),
                        detail: [dayText(day), host.report.timeZone].compactMap { $0 }.joined(separator: " · "),
                        split: nil)
                } : [])
        }
    }

    // MARK: Calendar

    private func calendarCaption() -> (String, String) {
        (metric == .cost ? String(localized: "Estimated API cost per day") : String(localized: "Tokens per day"),
            String(localized: "Per day"))
    }

    var calendarCard: UsageCalendar {
        let dates = scope.dates
        let today = dates.last ?? UsageDays.today(calendar: calendar, now: now)
        let first = dates.suffix(30).first ?? UsageDays.firstDay(endingOn: today)
        let values = Dictionary(dates.map { ($0, metric.value(of: scope.day($0))) }, uniquingKeysWith: { a, _ in a })
        let coveredFrom = scope.included.compactMap { $0.report.scan?.coveredFrom }.min()
        let cells = cells(values: values, today: today, coveredFrom: coveredFrom)
        let caption = calendarCaption()
        return UsageCalendar(
            title: "\(dayText(first)) – \(dayText(today))", caption: caption.0, shortCaption: caption.1,
            weekdays: weekdaySymbols, cells: cells, showsUncovered: cells.contains(where: \.uncovered),
            note: scope.dayNote)
    }

    var loadingCalendar: UsageCalendar {
        let today = UsageDays.today(calendar: calendar, now: now)
        let caption = calendarCaption()
        return UsageCalendar(
            title: "\(dayText(UsageDays.firstDay(endingOn: today))) – \(dayText(today))",
            caption: caption.0, shortCaption: caption.1, weekdays: weekdaySymbols,
            cells: cells(values: [:], today: today, coveredFrom: nil), showsUncovered: false, note: nil)
    }

    private var weekdaySymbols: [String] {
        var calendar = calendar
        calendar.locale = locale
        let symbols = calendar.veryShortStandaloneWeekdaySymbols
        let first = calendar.firstWeekday - 1
        return Array(symbols[first...] + symbols[..<first])
    }

    /// The last 30 days as a month grid from the locale's first weekday.
    private func cells(values: [String: Double], today: String, coveredFrom: String?) -> [UsageCalendar.Cell] {
        guard let end = AgentUsageCalendarDay.date(today),
            let start = UsageDays.gmt.date(byAdding: .day, value: -29, to: end)
        else { return [] }
        let firstWeekday = calendar.firstWeekday
        let leading = (UsageDays.gmt.component(.weekday, from: start) - firstWeekday + 7) % 7
        let trailing = 6 - (UsageDays.gmt.component(.weekday, from: end) - firstWeekday + 7) % 7
        let first = UsageDays.gmt.date(byAdding: .day, value: -leading, to: start) ?? start
        let maximum = values.values.max() ?? 0
        let covered = coveredFrom.flatMap(AgentUsageCalendarDay.date)
        return (0..<(leading + 30 + trailing)).compactMap { offset in
            guard let date = UsageDays.gmt.date(byAdding: .day, value: offset, to: first) else { return nil }
            let day = UsageDays.day(of: date)
            let dayOfMonth = UsageDays.gmt.component(.day, from: date)
            let number = dayOfMonth == 1 || offset == leading ? dayText(day) : dayOfMonth.formatted()
            let value = values[day] ?? 0
            let isFuture = date > end
            let isUncovered = date < start || covered.map { date < $0 } == true
            return UsageCalendar.Cell(
                day: day, number: number,
                level: maximum > 0 ? Int((value / maximum * 4).rounded(.up)) : 0,
                today: day == today, future: isFuture, uncovered: isUncovered,
                selectable: !isFuture && !isUncovered)
        }
    }

    // MARK: Hosts and programs

    var hosts: UsageHostsSection {
        let total = scope.included.reduce(0) { $0 + metric.value(of: $1.last30Days) }
        return UsageHostsSection(
            detail: String(localized: "Last 30 days"),
            rows: scope.included.map { host in
                let share = AgentUsageStyle.share(metric.value(of: host.last30Days), of: total, locale: locale)
                let tokens = AgentUsageStyle.tokens(host.last30Days.tokens.total, locale: locale)
                return .init(
                    hostId: host.id.uuidString, name: host.name, subtitle: String(localized: "\(share) · \(tokens) tokens"),
                    value: AgentUsageStyle.value(host.last30Days, metric: metric, locale: locale),
                    excluded: false, offline: false)
            } + scope.excluded.map { host in
                .init(
                    hostId: host.id.uuidString, name: host.name, subtitle: host.reason, value: nil, excluded: true,
                    offline: host.exclusion == .notConnected,
                    hostHelper: host.exclusion.leadsToHostHelper ? host.id.uuidString : nil)
            })
    }

    var programs: UsageProgramsSection {
        let summaries = scope.programs.map { (program: $0, summary: range.summary(in: $0.totals)) }
        let total = summaries.reduce(0) { $0 + metric.value(of: $1.summary) }
        return UsageProgramsSection(
            detail: range.name,
            bar: summaries.map { entry in
                .init(program: entry.program.program, color: .program(entry.program.program),
                    share: total > 0 ? metric.value(of: entry.summary) / total : 0)
            },
            rows: summaries.map { entry in
                let share = AgentUsageStyle.share(metric.value(of: entry.summary), of: total, locale: locale)
                let tokens = AgentUsageStyle.tokens(entry.summary.tokens.total, locale: locale)
                return .init(
                    program: entry.program.program, name: entry.program.displayName,
                    color: .program(entry.program.program),
                    value: AgentUsageStyle.value(entry.summary, metric: metric, locale: locale),
                    detail: metric == .cost
                        ? String(localized: "\(share) of est. cost · \(tokens) tokens")
                        : String(localized: "\(share) of tokens · \(tokens) tokens"),
                    unpriced: (entry.summary.unpricedTokens ?? 0) > 0
                        ? String(localized: "Includes unpriced tokens (\(AgentUsageStyle.tokens(entry.summary.unpricedTokens ?? 0, locale: locale)))")
                        : nil)
            })
    }

    // MARK: Notes

    var footer: [String] {
        var lines = [Self.costNote, coverage]
        let missing = scope.uncountedChatPrograms
        if !missing.isEmpty {
            let names = missing.map(\.chatName).formatted(.list(type: .and).locale(locale))
            lines.append(String(localized: "Not counted in Token Usage: \(names)."))
        }
        lines += scope.loading.map { String(localized: "\($0.name): Loading Usage…") }
        return lines
    }

    /// What the scope's reports cover: since when, what each Host skipped,
    /// and the price table.
    private var coverage: String {
        let hosts = scope.included.map { (name: $0.name, report: $0.report) }
        let count = hosts.count
        var parts: [String] = []
        if let from = hosts.compactMap(\.report.scan?.coveredFrom).min() {
            let day = dayText(from, includesYear: true)
            parts.append(count == 1
                ? String(localized: "Recorded on this Host since \(day).")
                : String(localized: "Recorded on these \(count.formatted()) Hosts since \(day)."))
        } else {
            parts.append(count == 1
                ? String(localized: "No Transcript coverage recorded on this Host yet.")
                : String(localized: "No Transcript coverage recorded on these \(count.formatted()) Hosts yet."))
        }
        for host in hosts {
            func note(_ text: String) -> String { count == 1 ? text : "\(host.name): \(text)" }
            let scan = host.report.scan
            if scan?.state == "partial" { parts.append(note(String(localized: "Token Usage is still being summarized."))) }
            if let skipped = scan?.skippedArchives, skipped > 0 {
                parts.append(note(skipped == 1
                    ? String(localized: "\(skipped.formatted()) compressed archive skipped.")
                    : String(localized: "\(skipped.formatted()) compressed archives skipped.")))
            }
            if let unreadable = scan?.unreadableFiles, unreadable > 0 {
                parts.append(note(unreadable == 1
                    ? String(localized: "\(unreadable.formatted()) Transcript or folder could not be read. It is retried on the next refresh.")
                    : String(localized: "\(unreadable.formatted()) Transcripts or folders could not be read. They are retried on the next refresh.")))
            }
        }
        let versions = Set(hosts.compactMap(\.report.pricingVersion))
        if !versions.isEmpty {
            parts.append(String(localized: "Price table: \(versions.sorted().joined(separator: ", "))."))
        }
        return parts.joinedAsSentences()
    }

    // MARK: Usage Limits details

    /// iOS's Usage Limits sheet: each scoped Host's cards, never merged.
    var details: UsageDetails {
        var footer = [String(localized: "Usage Limits are shown per Host. Two Hosts signed in to the same account show the same windows.")]
        if scopedEntries.contains(where: \.store.limits.codex) {
            footer.append(String(localized: "Codex shows only its default limit group."))
        }
        return UsageDetails(hosts: scopedEntries.map(hostLimits), footer: footer)
    }

    private func hostLimits(_ entry: AgentUsageHostEntry) -> UsageDetails.Host {
        let store = entry.store
        if case .available(let report) = store.state, entry.isConnected,
            !store.isInitialLoading || report.hasReadyLimits
        {
            let cards = AgentUsageLimitsCard.activeReadings(for: report)
            return .init(
                hostId: entry.id.uuidString, name: entry.name, state: nil, stateLoading: false,
                off: cards.isEmpty ? String(localized: "Usage Limits are off.") : nil,
                cards: cards.map { card($0, refreshing: entry.reading.isRefreshingLimits(for: $0.program)) })
        }
        let state: AgentUsageStore.State = !entry.isConnected
            ? .failed(String(localized: "Not connected"))
            : store.isInitialLoading ? .loading : store.state
        let loading = state == .loading || state == .idle
        return .init(
            hostId: entry.id.uuidString, name: entry.name,
            state: loading ? String(localized: "Loading Usage…") : Self.stateLines(state).first,
            stateLoading: loading, off: nil, cards: [])
    }

    private func card(_ card: AgentUsageLimitsCard, refreshing: Bool) -> UsageDetails.Card {
        let title = UsageLimitChips.programTitle(program: card.program, account: card.account)
        switch card {
        case .unread(_, let program, _, let reason):
            return .init(
                id: card.id, program: program, color: .program(program), title: title, plan: nil, warning: reason,
                loading: nil, notes: [], message: nil, groups: [])
        case .limits(_, let program, _, let limits):
            let windows = limits.windows ?? []
            let hasLive = windows.contains { window in
                !window.expired && window.usedPercent != nil
                    && AgentUsageLimitsCopy.date(window.resetsAt).map { $0 > now } != false
            }
            let isLive = limits.state == "ok" || limits.state == "throttled"
            let showsLoading = (limits.state == "unavailable" && limits.reason == "notReadYet")
                || (refreshing && limits.state != "disabled" && !limits.isKnownUnavailable && !(isLive && hasLive))
            var notes: [String] = []
            var groups: [UsageDetails.Group] = []
            var message: String?
            if !showsLoading {
                if isLive {
                    if limits.state == "throttled" {
                        notes.append(String(localized: "Last reading · \(retrySummary(limits))"))
                    }
                    if let source = sourceSummary(limits) { notes.append(source) }
                    if windows.isEmpty { message = String(localized: "No Usage Limits windows reported.") }
                    for window in windows {
                        let name = AgentUsageLimitsCopy.group(of: window)
                        let row = self.window(window, program: program)
                        if let last = groups.indices.last, groups[last].name == name {
                            groups[last] = .init(name: name, windows: groups[last].windows + [row])
                        } else {
                            groups.append(.init(name: name, windows: [row]))
                        }
                    }
                } else {
                    message = AgentUsageLimitsCopy.unavailableMessage(limits, program: program)
                }
            }
            return .init(
                id: card.id, program: program, color: .program(program), title: title,
                plan: limits.plan.map(AgentUsageLimitsCopy.planName), warning: nil,
                loading: showsLoading ? String(localized: "Reading Usage Limits…") : nil,
                notes: notes, message: message, groups: groups)
        }
    }

    private func window(_ window: AgentUsageReport.Program.UsageLimits.Window, program: String) -> UsageDetails.Window {
        let reset = AgentUsageLimitsCopy.date(window.resetsAt)
        // The plugin decides expiry when it answers; a reset that passes
        // while the page is open expires the reading here.
        let expired = window.expired || reset.map { $0 <= now } == true
        let note: String? = expired
            ? String(localized: "Expired · current usage unknown")
            : window.usedPercent == nil ? String(localized: "Current usage unknown") : nil
        return .init(
            name: AgentUsageLimitsCopy.nameInGroup(window, program: program),
            percent: expired ? nil : window.usedPercent.map { min(max($0, 0), 100) },
            percentText: expired ? nil : window.usedPercent.map {
                ($0 / 100).formatted(.percent.precision(.fractionLength(0...1)).locale(locale))
            },
            note: note,
            reset: reset.map {
                expired ? String(localized: "Reset \(timestamp($0))") : String(localized: "Resets \(timestamp($0))")
            },
            countdown: expired ? nil : reset.map {
                String(localized: "in \(AgentUsageStyle.countdown(to: $0, now: now, locale: locale))")
            })
    }

    private func retrySummary(_ limits: AgentUsageReport.Program.UsageLimits) -> String {
        guard let retry = AgentUsageLimitsCopy.date(limits.retryAt), retry > now else {
            return String(localized: "Waiting to retry")
        }
        return String(localized: "Retry after \(timestamp(retry))")
    }

    private func sourceSummary(_ limits: AgentUsageReport.Program.UsageLimits) -> String? {
        guard let observed = AgentUsageLimitsCopy.date(limits.observedAt) else { return nil }
        guard limits.source == "lastSession" else {
            let seconds = max(0, Int(now.timeIntervalSince(observed)))
            let unit = seconds < 60 ? 1 : seconds < 3_600 ? 60 : seconds < 86_400 ? 3_600 : 86_400
            let elapsed = Duration.seconds(seconds / unit * unit).formatted(
                .units(allowed: [.days, .hours, .minutes, .seconds], width: .wide, maximumUnitCount: 1)
                    .locale(locale))
            return String(localized: "Updated \(elapsed) ago")
        }
        let age = observed.formatted(
            Date.RelativeFormatStyle(presentation: .numeric, unitsStyle: .wide, locale: locale, calendar: calendar))
        return String(localized: "Last session · as of \(timestamp(observed)) (\(age))")
    }

    private func timestamp(_ value: Date) -> String {
        value.formatted(.dateTime.month(.abbreviated).day().hour().minute().locale(locale))
    }

    // MARK: Settings

    /// Settings › Usage, one Host at a time, as iOS's AgentUsageHostSettingsView.
    static func settings(_ console: ConsoleStore) -> [UsageHostSettings] {
        console.usageHosts.map { host in
            let choice = console.usageChoice(for: host)
            let helper = console.readsUsageOverHostHelper(host)
            return UsageHostSettings(
                hostId: host.id.uuidString, name: host.name, readsUsage: choice.readsUsage,
                summary: choice.readsUsage ? limitsSummary(choice.limits) : String(localized: "Off"),
                readsFooter: String(localized: "Turn off to stop reading Token Usage and Usage Limits from \(host.name) on this device. It leaves the Usage tab and the widgets."),
                limits: [
                    .init(id: "claude", title: String(localized: "Claude Code limits"), on: choice.limits.claude),
                    .init(id: "codex", title: String(localized: "Codex limits"), on: choice.limits.codex),
                    .init(id: "agy", title: String(localized: "Antigravity limits"), on: choice.limits.agy),
                ] ,
                notes: [
                    helper
                        ? String(localized: "The Host Helper asks Claude Code on this computer for your plan limits. Neither the Helper nor Heeler handles your sign-in. This automated use is not officially supported.")
                        : String(localized: "The plugin asks Claude Code on this computer for your plan limits. Neither the plugin nor Heeler handles your sign-in. This automated use is not officially supported."),
                    helper
                        ? String(localized: "The Host Helper asks Antigravity on this computer for your plan limits. Neither the Helper nor Heeler handles your sign-in.")
                        : String(localized: "The plugin asks Antigravity on this computer for your plan limits. Neither the plugin nor Heeler handles your sign-in."),
                    String(localized: "Codex shows only its default limit group."),
                ])
        }
    }

    private static func limitsSummary(_ limits: AgentUsageLimitsChoice) -> String {
        let names = [("claude", limits.claude), ("codex", limits.codex), ("agy", limits.agy)]
            .filter(\.1)
            .map { AgentUsageReport.Program.displayName(for: $0.0) }
        switch names.count {
        case 0: return String(localized: "Usage Limits are off.")
        case 3: return String(localized: "All limits")
        default:
            let list = names.formatted(.list(type: .and, width: .narrow))
            return String(localized: "\(list) limits")
        }
    }
}

/// iOS's AgentUsageLimitChip: one Host's tightest window for one program, or
/// for one of its Accounts.
struct UsageLimitChips {
    let hostID: Host.ID
    let hostName: String
    let program: String
    let account: String?
    let percent: Double?
    let title: String
    /// When the live window resets.
    var resetsAt: Date? = nil
    let cardID: String
    let isLoading: Bool
    var id: String { "\(hostID)\(cardID)" }

    /// "Claude Code", or "Claude Code · claude-2" for one of several Accounts.
    static func programTitle(program: String, account: String?) -> String {
        let name = AgentUsageReport.Program.displayName(for: program)
        return account.map { "\(name) · \($0)" } ?? name
    }

    /// The program over the window, or, when the scope has several Hosts,
    /// the Host over the program or Account and the window.
    func lines(showsHost: Bool) -> (top: String, bottom: String) {
        showsHost
            ? (hostName, "\(account ?? AgentUsageReport.Program.displayName(for: program)) · \(title)")
            : (Self.programTitle(program: program, account: account), title)
    }

    /// Live readings first, fullest first; a Host with several Accounts
    /// keeps its chips together.
    static func chips(in scope: AgentUsageScope, now: Date) -> [Self] {
        let groups = scope.included.flatMap { host -> [[Self]] in
            let chips = AgentUsageLimitsCard.readings(for: host.report).compactMap { card in
                chip(card, hostID: host.id, hostName: host.name,
                    isRefreshing: host.isRefreshingLimits(for: card.program), now: now)
            }
            return chips.contains { $0.account != nil } ? [chips] : chips.map { [$0] }
        }
        return fullestFirst(groups) { $0.compactMap(\.percent).max() }.flatMap { $0 }
    }

    /// The chip closest to a limit; the first while none has a live reading.
    static func closest(in scope: AgentUsageScope, now: Date) -> Self? {
        fullestFirst(chips(in: scope, now: now), by: \.percent).first
    }

    private static func fullestFirst<Item>(_ items: [Item], by percent: (Item) -> Double?) -> [Item] {
        items.enumerated().sorted { lhs, rhs in
            switch (percent(lhs.element), percent(rhs.element)) {
            case (let left?, let right?): left == right ? lhs.offset < rhs.offset : left > right
            case (.some, nil): true
            case (nil, .some): false
            case (nil, nil): lhs.offset < rhs.offset
            }
        }
        .map(\.element)
    }

    /// A card's chip; turned-off limits read nothing.
    private static func chip(
        _ card: AgentUsageLimitsCard, hostID: Host.ID, hostName: String, isRefreshing: Bool, now: Date
    ) -> Self? {
        switch card {
        case .unread(_, let program, let account, let reason):
            return Self(hostID: hostID, hostName: hostName, program: program, account: account, percent: nil,
                title: reason, cardID: card.id, isLoading: false)
        case .limits(_, let program, let account, let limits):
            guard limits.state != "disabled" else { return nil }
            let live = (limits.windows ?? []).filter { window in
                !window.expired && window.usedPercent != nil
                    && AgentUsageLimitsCopy.date(window.resetsAt).map { $0 > now } != false
            }
            let tightest = live.max { ($0.usedPercent ?? 0) < ($1.usedPercent ?? 0) }
            let isLive = limits.state == "ok" || limits.state == "throttled"
            if let tightest, isLive {
                return Self(hostID: hostID, hostName: hostName, program: program, account: account,
                    percent: tightest.usedPercent, title: AgentUsageLimitsCopy.windowName(tightest, program: program),
                    resetsAt: AgentUsageLimitsCopy.date(tightest.resetsAt), cardID: card.id, isLoading: false)
            }
            let reading = (limits.state == "unavailable" && limits.reason == "notReadYet")
                || (isRefreshing && !limits.isKnownUnavailable)
            let title = reading ? String(localized: "Reading…")
                : isLive && !(limits.windows ?? []).isEmpty ? String(localized: "Expired")
                : String(localized: "Unavailable")
            return Self(hostID: hostID, hostName: hostName, program: program, account: account, percent: nil,
                title: title, cardID: card.id, isLoading: reading)
        }
    }
}

/// Days as the plugin writes them, `yyyy-MM-dd`, and the language they are
/// written in.
enum UsageDays {
    /// The device's language and region. Off Apple, Foundation's
    /// `Locale.current` is always `en_001` (Android's settings never reach it),
    /// so the page reads the `LANG` the app sets from them (BRIDGE.md, "Start").
    static var deviceLocale: Locale {
        if HeelerLocalization.isConfigured {
            return HeelerLocalization.currentLocale
        }
        #if canImport(Darwin)
        return .current
        #else
        guard let value = ProcessInfo.processInfo.environment["LANG"],
            let code = value.split(separator: ".").first, !code.isEmpty, code != "C", code != "POSIX"
        else { return .current }
        return Locale(identifier: String(code))
        #endif
    }

    /// The Gregorian calendar in `locale`, so weeks start on its first weekday.
    static func calendar(_ locale: Locale) -> Calendar {
        var calendar = Calendar(identifier: .gregorian)
        calendar.locale = locale
        calendar.timeZone = .current
        return calendar
    }

    /// The calendar the plugin's days are counted in: each day a UTC midnight.
    static let gmt: Calendar = {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = .gmt
        return calendar
    }()

    static func day(of date: Date) -> String {
        let parts = UsageDays.gmt.dateComponents([.year, .month, .day], from: date)
        return String(format: "%04d-%02d-%02d", parts.year ?? 0, parts.month ?? 0, parts.day ?? 0)
    }

    static func today(calendar: Calendar, now: Date) -> String {
        let parts = calendar.dateComponents([.year, .month, .day], from: now)
        return String(format: "%04d-%02d-%02d", parts.year ?? 2026, parts.month ?? 1, parts.day ?? 1)
    }

    static func firstDay(endingOn today: String) -> String {
        guard let end = AgentUsageCalendarDay.date(today),
            let start = UsageDays.gmt.date(byAdding: .day, value: -29, to: end)
        else { return today }
        return day(of: start)
    }
}
