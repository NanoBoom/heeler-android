import Foundation
import HeelerCore
import HeelerExtensionCore
import HeelerDomain

/// An agent's row on the Agents list in the iOS app's flat mode: the Host's
/// row layout (`ConsoleStore.rowLayout(for:)`, which follows the herdr
/// sidebar plugin where the Host has one) rendered by `AgentCardPresentation`,
/// then split into lines as `AgentCardLines` (Sources/Heeler/Console/
/// AgentCardView.swift) does, which lives beside the iOS view and is ported
/// here.
struct BridgeAgentCard: Encodable, Equatable {
    /// Row 1: the text the title line starts with.
    let title: String
    /// The program, when another row shares the title (`AgentTitleQualifier`).
    let qualifier: String?
    /// What ends the title line, on the right.
    let trailing: [Trailing]
    /// The lines under the title, each with its own right side.
    let lines: [Line]

    struct Line: Encodable, Equatable {
        let text: String
        let trailing: [Trailing]
    }

    /// A right-side entry. `text` and `host` read as text (consecutive ones
    /// joined by " · "); `changes` are the Checkout's totals; `status` the
    /// status capsule.
    struct Trailing: Encodable, Equatable {
        let kind: String
        var text: String?
        var parts: [BridgeChangesBadge.Part]?
    }

    /// `headingTakesTitle` where a By Workspace card's heading stands in the
    /// first line's place, so every row is a line under it (`title` stays
    /// the first row's text); `showsHost` false leaves the Host to the card.
    init(
        presentation: AgentCardPresentation, qualifier: String?, hostName: String,
        status: AgentStatus, changes: [BridgeChangesBadge.Part]?,
        headingTakesTitle: Bool = false, showsHost: Bool = true
    ) {
        let statusTitle = status.displayTitle
        func shown(_ entries: [AgentCardTrailing]) -> [AgentCardTrailing] {
            entries.filter { entry in
                switch entry {
                case .fields: true
                case .statusBadge: statusTitle != nil
                case .host: showsHost
                case .changes: changes != nil
                }
            }
        }
        func wire(_ entries: [AgentCardTrailing]) -> [Trailing] {
            entries.map { entry in
                switch entry {
                case .fields(let tokens): Trailing(kind: "text", text: tokens.map(\.text).joined())
                case .host: Trailing(kind: "host", text: hostName)
                case .changes: Trailing(kind: "changes", parts: changes)
                case .statusBadge: Trailing(kind: "status", text: statusTitle)
                }
            }
        }
        func leading(for slot: Int) -> [RenderedToken] {
            guard let index = presentation.slots.firstIndex(of: slot), presentation.rows.indices.contains(index)
            else { return [] }
            return presentation.rows[index]
        }
        var trailing = presentation.trailing
        let titleSlot = headingTakesTitle ? -1 : presentation.slots.first ?? 0
        let slotCount = max(trailing.count, (presentation.slots.last ?? 0) + 1)
        var title: [AgentCardTrailing] = []
        // Under a heading, Row 1's status badge ends the heading's line.
        if headingTakesTitle, let row = trailing.first, row.contains(.statusBadge) {
            title = shown([.statusBadge])
            trailing[0] = row.filter { $0 != .statusBadge }
        }
        title += trailing.prefix(titleSlot + 1).flatMap(shown)
        var details: [(leading: [RenderedToken], trailing: [AgentCardTrailing])] = []
        for slot in titleSlot + 1..<max(titleSlot + 1, slotCount) {
            let line = (leading: leading(for: slot), trailing: trailing.indices.contains(slot) ? shown(trailing[slot]) : [])
            if line.leading.isEmpty, line.trailing.isEmpty { continue }
            guard line.leading.isEmpty, presentation.emptiedSlots.contains(slot) else {
                details.append(line)
                continue
            }
            if details.isEmpty {
                title += line.trailing
            } else {
                details[details.count - 1].trailing += line.trailing
            }
        }
        self.title = presentation.rows.first.map { $0.map(\.text).joined() } ?? presentation.headline
        self.qualifier = qualifier
        self.trailing = wire(title)
        lines = details.map { Line(text: $0.leading.map(\.text).joined(), trailing: wire($0.trailing)) }
    }
}

/// A Checkout's totals as the iOS Changes badge writes them
/// (Sources/Heeler/Changes/ChangesBadge.swift and `TideGitItem.fileCounts`):
/// "+82 −2", or Tide's file counts "~1 +3 !4 ?2" when no line changed.
enum BridgeChangesBadge {
    struct Part: Encodable, Equatable {
        let text: String
        /// `added`, `removed`, or `files`.
        let tone: String
    }

    @MainActor
    static func parts(_ store: ChangesStore?) -> [Part]? {
        guard let store, case .loaded(let changes) = store.phase, !store.timedOutKeepingContent,
            !changes.isClean, changes.totals.linesAreAvailable
        else { return nil }
        let totals = changes.totals
        if totals.added > 0 || totals.removed > 0 {
            var parts: [Part] = []
            if totals.added > 0 { parts.append(Part(text: "+" + totals.added.formatted(), tone: "added")) }
            if totals.removed > 0 { parts.append(Part(text: "\u{2212}" + totals.removed.formatted(), tone: "removed")) }
            return parts
        }
        var conflicted = 0, staged = 0, dirty = 0
        for file in changes.files {
            if file.kind == .conflicted {
                conflicted += 1
                continue
            }
            switch file.staging {
            case .staged: staged += 1
            case .unstaged: dirty += 1
            case .both:
                staged += 1
                dirty += 1
            case nil: break
            }
        }
        let counts = [("~", conflicted), ("+", staged), ("!", dirty), ("?", totals.untrackedItems)]
            .filter { $0.1 > 0 }
            .map { Part(text: $0.0 + $0.1.formatted(), tone: "files") }
        return counts.isEmpty ? nil : counts
    }
}

/// The program's mark as iOS draws it in an agent's status ring
/// (`AgentKindMark`): the one-color template asset tinted, or the monogram.
struct BridgeAgentMark: Encodable, Equatable {
    let label: String
    let monogram: String
    /// The template asset's name (`AgentMark/<asset>` on iOS), nil for a
    /// program with none.
    let asset: String?
    let tint: String?
    let tintDark: String?

    init(kind: String) {
        let mark = AgentKindMark(kind: kind)
        label = mark.label
        monogram = mark.monogram
        asset = mark.artwork.map { String($0.template.split(separator: "/").last ?? "") }
        tint = mark.artwork?.tint.map { Self.hex($0.light) }
        tintDark = mark.artwork?.tint.map { Self.hex($0.dark) }
    }

    private static func hex(_ value: UInt32) -> String {
        let digits = String(value, radix: 16, uppercase: true)
        return "#" + String(repeating: "0", count: max(0, 6 - digits.count)) + digits
    }
}
