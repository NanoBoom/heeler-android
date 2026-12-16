import Foundation
import Testing
import HeelerExtensionCore
import HeelerCore
import HeelerDomain
import HeelerCoreTestSupport
@testable import HeelerAndroid

/// The Usage page as the bridge writes it, from the plugin's own report
/// vector (`plugin/test-vectors/usage-v1.json`): one Host whose Claude Code,
/// Codex, Antigravity, Oh My Pi and Pi spent $0.96 on its last day.
@MainActor
struct BridgeUsagePageTests {
    private static let english = Locale(identifier: "en_US")

    private func page(_ metric: AgentUsageMetric = .cost, _ range: AgentUsageRange = .last30Days) throws -> UsagePage {
        let url = try #require(HeelerCoreTestResources.testVectorURL(named: "usage-v1"))
        let report = try AgentUsageReport.decode(Data(contentsOf: url))
        let scope = AgentUsageScope(readings: [.init(id: UUID(), name: "Studio Mac", state: .available(report))])
        var calendar = Calendar(identifier: .gregorian)
        calendar.locale = Self.english
        return UsagePage(
            scope: scope, scopedEntries: [], metric: metric, range: range, locale: Self.english, calendar: calendar,
            now: Date(timeIntervalSince1970: 1_792_758_896))
    }

    @Test func theHeroLeadsWithTheMetricAndNamesTheOtherFigure() throws {
        let cost = try page().hero
        #expect(cost.label == "Estimated API cost · Last 30 days")
        #expect(cost.value == "$0.96")
        #expect(cost.unit == nil)
        #expect(cost.lines == ["901K tokens on this Host"])
        #expect(cost.unpriced == nil)

        let tokens = try page(.tokens, .today).hero
        #expect(tokens.label == "Token Usage · Today")
        #expect(tokens.value == "901K")
        #expect(tokens.unit == "tokens")
        #expect(tokens.lines == ["Estimated API cost $0.96 on this Host"])
    }

    @Test func theChartStacksTheProgramsLastAtTheBottom() throws {
        let chart = try page().chart
        #expect(chart.dates.count == 30)
        #expect(chart.dates.last == "2026-10-23")
        #expect(chart.legend.map(\.name) == ["Claude Code", "Codex", "Antigravity", "Oh My Pi", "Pi"])
        #expect(chart.bands.map(\.program) == ["pi", "omp", "agy", "codex", "claude"])
        #expect(chart.bands.first?.lower.allSatisfy { $0 == 0 } == true)
        for (below, above) in zip(chart.bands, chart.bands.dropFirst()) {
            #expect(above.lower == below.upper)
        }
        let highest = try #require(chart.bands.last?.upper.max())
        #expect(abs(highest - 0.956352) < 0.000001)
        // Cents only between whole dollars, as iOS's axis writes them.
        #expect(chart.ticks.map(\.text) == ["$0", "$0.50", "$1"])
        #expect(chart.labels.count == 4)
        #expect(chart.labels.first?.anchor == "leading")
        #expect(chart.labels.last?.text == "Oct 23")
        #expect(chart.labels.last?.anchor == "trailing")
        // Today keeps a week for context.
        #expect(try page(.cost, .today).chart.dates.count == 7)
    }

    @Test func theCalendarHatchesTheDaysBeforeCoverage() throws {
        let calendar = try page().calendarCard
        #expect(calendar.title == "Sep 24 – Oct 23")
        #expect(calendar.caption == "Estimated API cost per day")
        #expect(calendar.weekdays == ["S", "M", "T", "W", "T", "F", "S"])
        #expect(calendar.cells.count % 7 == 0)
        #expect(calendar.cells.filter(\.today).map(\.day) == ["2026-10-23"])
        // The report covers only its last day: the rest are not recorded.
        #expect(calendar.cells.filter(\.selectable).map(\.day) == ["2026-10-23"])
        #expect(calendar.showsUncovered)
        #expect(calendar.note == "Days shown in Asia/Shanghai.")
        #expect(calendar.cells.first { $0.day == "2026-10-23" }?.level == 4)
    }

    @Test func eachDayCarriesItsReadoutAndHero() throws {
        let page = try page()
        let days = Dictionary(uniqueKeysWithValues: page.days.map { ($0.date, $0) })
        #expect(days.count == 30)
        let last = try #require(days["2026-10-23"])
        #expect(last.title == "Fri, Oct 23")
        #expect(last.hero.value == "$0.96")
        #expect(last.cost == "$0.96")
        #expect(last.line == "Estimated API cost · 901K tokens")
        #expect(last.programs.first?.name == "Claude Code")
        #expect(last.programs.first?.cost == "$0.92")
        #expect(last.programs.first?.tokens == "882K")
        #expect(last.hosts.isEmpty)
    }

    @Test func programsShareTheMetric() throws {
        let programs = try page().programs
        #expect(programs.detail == "Last 30 days")
        let claude = try #require(programs.rows.first)
        #expect(claude.value == "$0.92")
        #expect(claude.detail == "96% of est. cost · 882K tokens")
        #expect(abs(programs.bar.reduce(0) { $0 + $1.share } - 1) < 0.000001)
    }

    @Test func limitChipsLeadWithTheFullestWindow() throws {
        let limits = try page().limits
        #expect(limits.detail == nil)
        #expect(limits.off == nil)
        let first = try #require(limits.chips.first)
        #expect(first.program == "claude")
        #expect(first.top == "Claude Code · Default")
        #expect(first.bottom == "Weekly · Sonnet")
        #expect(first.percentText == "34%")
        #expect(first.ring == "program")
        let percents = limits.chips.compactMap(\.percent)
        #expect(!percents.isEmpty)
    }

    @Test func theFooterSaysWhatTheReportCovers() throws {
        let footer = try page().footer
        #expect(footer.first == "Estimated API cost is based on recorded Token Usage, not your subscription bill.")
        #expect(footer.contains("Recorded on this Host since Oct 23, 2026. Price table: 2026-12-13."))
    }

    @Test func theAxisRoundsUpToAFewEvenValues() {
        #expect(UsagePage.ticks(maximum: 3_800) == [0, 2_000, 4_000])
        #expect(UsagePage.ticks(maximum: 2_100) == [0, 1_000, 2_000, 3_000])
        #expect(UsagePage.ticks(maximum: 0) == [0, 0.5, 1])
    }

    @Test func programColorsAreIOSs() {
        #expect(BridgeColor.program("claude") == BridgeColor((0.851, 0.467, 0.341), (0.878, 0.541, 0.427)))
        #expect(BridgeColor.program("claude").light == "#D97757")
        #expect(BridgeColor.program("codex").dark == "#F2F2F7")
    }
}
