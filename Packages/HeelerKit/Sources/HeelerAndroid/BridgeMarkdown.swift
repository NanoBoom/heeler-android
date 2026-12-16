import Foundation
import HeelerCore
import HeelerChatCore

/// One Markdown block as iOS's ChatMarkdownView draws it (BRIDGE.md,
/// "Markdown"): the block's kind and placement, and its text as runs with
/// their inline styles, so the app styles them as iOS does instead of
/// drawing plain text.
struct BridgeBlock: Encodable, Equatable {
    var kind: String
    let text: String
    var level: Int?
    var language: String?
    /// How many list items contain the block: a list item's marker sits at
    /// `depth - 1` indents, a block continuing an item at `depth`.
    var depth: Int?
    var quoteDepth: Int?
    /// A list item's bullet or number, or a task's box (`☐`, `☑`).
    var marker: String?
    /// Set when a blank line comes before the block, as Claude Code's
    /// terminal shows it; otherwise it starts on the next line.
    var blankLineBefore: Bool?
    /// Paragraphs, headings and list items.
    var runs: [BridgeRun]?
    var table: BridgeTable?

    init(_ block: ChatMarkdownBlock) {
        kind = "paragraph"
        text = block.text
        switch block.kind {
        case .paragraph:
            runs = BridgeRun.runs(block.content)
        case .heading(let level):
            kind = "heading"
            self.level = level
            runs = BridgeRun.runs(block.content)
        case .listItem(let marker):
            kind = "listItem"
            self.marker = marker
            runs = BridgeRun.runs(block.content)
        case .code(let language):
            kind = "code"
            self.language = language
        case .table:
            kind = "table"
            table = block.table.map(BridgeTable.init)
        case .thematicBreak:
            kind = "thematicBreak"
        case .html:
            kind = "html"
        }
        if block.listDepth > 0 { depth = block.listDepth }
        if block.quoteDepth > 0 { quoteDepth = block.quoteDepth }
        if block.blankLineBefore { blankLineBefore = true }
    }
}

/// A stretch of text with one set of inline styles.
struct BridgeRun: Encodable, Equatable {
    let text: String
    /// Any of `strong`, `emphasis`, `code`, `strikethrough`.
    var styles: [String]?
    /// A web link that passed `ChatLinkPolicy`; the parser drops every other.
    var link: String?
    /// A path to an image or video on the Host (`ChatImageLink`).
    var image: String?
    /// A path to another file on the Host (`ChatFileLink`).
    var file: String?

    private static let styleNames: [(InlinePresentationIntent, String)] = [
        (.stronglyEmphasized, "strong"), (.emphasized, "emphasis"), (.code, "code"),
        (.strikethrough, "strikethrough"),
    ]

    /// The content's runs, neighbours with the same styles joined.
    static func runs(_ content: AttributedString) -> [BridgeRun] {
        var runs: [BridgeRun] = []
        for run in content.runs {
            let intent = run.inlinePresentationIntent ?? []
            let styles = styleNames.filter { intent.contains($0.0) }.map(\.1)
            var piece = BridgeRun(text: String(content[run.range].characters))
            piece.styles = styles.isEmpty ? nil : styles
            piece.link = run.link?.absoluteString
            piece.image = run[ChatImageLink.PathAttribute.self]
            piece.file = run[ChatFileLink.self]
            if let last = runs.last, last.styles == piece.styles, last.link == piece.link,
                last.image == piece.image, last.file == piece.file
            {
                runs[runs.count - 1] = BridgeRun(
                    text: last.text + piece.text, styles: last.styles, link: last.link, image: last.image,
                    file: last.file)
            } else {
                runs.append(piece)
            }
        }
        return runs
    }
}

/// A GFM table: each column's alignment, then the header row and the body
/// rows, each cell as runs.
struct BridgeTable: Encodable, Equatable {
    /// `left`, `center` or `right`.
    let columns: [String]
    let rows: [[[BridgeRun]]]

    init(_ table: ChatMarkdownBlock.Table) {
        columns = table.columns.map { alignment in
            switch alignment {
            case .left: "left"
            case .center: "center"
            case .right: "right"
            }
        }
        rows = table.rows.map { $0.map(BridgeRun.runs) }
    }
}
