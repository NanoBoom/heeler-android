// `AttributedString(markdown:)` and the Markdown attributes Apple's Foundation
// sets, for corelibs Foundation (Android, Linux), which has neither. Empty on
// Apple platforms.
//
// Apple's parser is built on cmark-gfm; this one runs the same parser
// (swift-cmark) with the extensions Apple enables (table, strikethrough,
// autolink; not tasklist or footnotes) and turns its tree into runs the way
// Apple's does:
// - Every block but an HTML block gets an identity, numbered from 1 in
//   document order. A run's `presentationIntent` lists its blocks innermost
//   first. An HTML block's runs carry `.blockHTML` and only the blocks around
//   it.
// - A soft break is " " (`.softBreak`), a hard break "\n" (`.lineBreak`), a
//   thematic break "⸻", and each carries no source position.
// - A link or image is one run of its content's plain text, without the
//   content's own inline styles. Its source position spans its content. An
//   image without alt text is U+FFFC; a link without text has no run.
// - Adjacent text nodes are merged first (`cmark_consolidate_text_nodes`),
//   and other runs carry their node's source position as cmark reports it.
#if !canImport(Darwin)
import Foundation
import cmark_gfm
import cmark_gfm_extensions

/// A run's enclosing blocks, as Apple's Foundation reports them.
public struct PresentationIntent: Hashable, Sendable {
    public enum Kind: Hashable, Sendable {
        case paragraph
        case header(level: Int)
        case orderedList
        case unorderedList
        case listItem(ordinal: Int)
        case codeBlock(languageHint: String?)
        case blockQuote
        case thematicBreak
        case table(columns: [TableColumn])
        case tableHeaderRow
        case tableRow(rowIndex: Int)
        case tableCell(columnIndex: Int)
    }

    public struct TableColumn: Hashable, Sendable {
        public enum Alignment: Hashable, Sendable {
            case left, center, right
        }

        public var alignment: Alignment

        public init(alignment: Alignment) {
            self.alignment = alignment
        }
    }

    public struct IntentType: Hashable, Sendable {
        public var kind: Kind
        public var identity: Int

        public init(kind: Kind, identity: Int) {
            self.kind = kind
            self.identity = identity
        }
    }

    /// Innermost first.
    public var components: [IntentType]

    public init(components: [IntentType]) {
        self.components = components
    }
}

/// A run's inline styles, with Apple's raw values.
public struct InlinePresentationIntent: OptionSet, Hashable, Sendable {
    public let rawValue: UInt

    public init(rawValue: UInt) {
        self.rawValue = rawValue
    }

    public static let emphasized = Self(rawValue: 1 << 0)
    public static let stronglyEmphasized = Self(rawValue: 1 << 1)
    public static let code = Self(rawValue: 1 << 2)
    public static let strikethrough = Self(rawValue: 1 << 5)
    public static let softBreak = Self(rawValue: 1 << 6)
    public static let lineBreak = Self(rawValue: 1 << 7)
    public static let inlineHTML = Self(rawValue: 1 << 8)
    public static let blockHTML = Self(rawValue: 1 << 9)
}

extension AttributeScopes {
    /// The Markdown attributes of Apple's `FoundationAttributes`.
    public struct MarkdownAttributes: AttributeScope {
        public let presentationIntent: PresentationIntentAttribute
        public let inlinePresentationIntent: InlinePresentationIntentAttribute
        public let markdownSourcePosition: MarkdownSourcePositionAttribute

        public enum PresentationIntentAttribute: AttributedStringKey {
            public typealias Value = PresentationIntent
            public static let name = "NSPresentationIntent"
        }

        public enum InlinePresentationIntentAttribute: AttributedStringKey {
            public typealias Value = InlinePresentationIntent
            public static let name = "NSInlinePresentationIntent"
        }

        public enum MarkdownSourcePositionAttribute: AttributedStringKey {
            public typealias Value = AttributedString.MarkdownSourcePosition
            public static let name = "NSMarkdownSourcePosition"
        }
    }
}

extension AttributeDynamicLookup {
    public subscript<T: AttributedStringKey>(
        dynamicMember keyPath: KeyPath<AttributeScopes.MarkdownAttributes, T>
    ) -> T {
        self[T.self]
    }
}

extension AttributedString {
    /// Lines and columns count from 1; columns count UTF-8 bytes.
    public struct MarkdownSourcePosition: Hashable, Sendable {
        public let startLine: Int
        public let startColumn: Int
        public let endLine: Int
        public let endColumn: Int

        public init(startLine: Int, startColumn: Int, endLine: Int, endColumn: Int) {
            self.startLine = startLine
            self.startColumn = startColumn
            self.endLine = endLine
            self.endColumn = endColumn
        }
    }

    /// Apple's options, less what this parser does not do: only the full
    /// syntax, and no extended attributes (`^[text](attribute: value)`).
    public struct MarkdownParsingOptions: Hashable, Sendable {
        public enum InterpretedSyntax: Hashable, Sendable {
            case full
        }

        /// cmark accepts any input, so neither policy ever applies.
        public enum FailurePolicy: Hashable, Sendable {
            case throwError
            case returnPartiallyParsedIfPossible
        }

        public var allowsExtendedAttributes: Bool
        public var interpretedSyntax: InterpretedSyntax
        public var failurePolicy: FailurePolicy
        /// Apple uses it only for extended attributes.
        public var languageCode: String?
        public var appliesSourcePositionAttributes: Bool

        public init(
            allowsExtendedAttributes: Bool = false,
            interpretedSyntax: InterpretedSyntax = .full,
            failurePolicy: FailurePolicy = .throwError,
            languageCode: String? = nil,
            appliesSourcePositionAttributes: Bool = false
        ) {
            self.allowsExtendedAttributes = allowsExtendedAttributes
            self.interpretedSyntax = interpretedSyntax
            self.failurePolicy = failurePolicy
            self.languageCode = languageCode
            self.appliesSourcePositionAttributes = appliesSourcePositionAttributes
        }
    }

    /// Throws `PlatformServiceUnavailable` for extended attributes.
    public init(markdown: String, options: MarkdownParsingOptions = .init(), baseURL: URL? = nil) throws {
        guard !options.allowsExtendedAttributes else {
            throw PlatformServiceUnavailable("Markdown extended attributes")
        }
        var converter = MarkdownConverter(
            positions: options.appliesSourcePositionAttributes, baseURL: baseURL)
        self = converter.convert(markdown)
    }
}

private typealias Node = UnsafeMutablePointer<cmark_node>

/// Walks the tree with cmark's iterator rather than recursion, so a message
/// nested thousands deep (`>>>>…`, within ChatMarkdown's 48 KB) cannot
/// overflow the stack.
private struct MarkdownConverter {
    /// A block the walk is inside, and how many blocks it has had so far.
    private struct OpenBlock {
        let node: Node
        let intent: PresentationIntent.IntentType
        var children = 0
    }

    let positions: Bool
    let baseURL: URL?
    private var identity = 0
    private var result = AttributedString()
    /// Outermost first.
    private var open: [OpenBlock] = []
    /// `open` innermost first, made once per change.
    private var intent: PresentationIntent?
    /// The inline styles around the walk, innermost last.
    private var styles: [InlinePresentationIntent] = []

    init(positions: Bool, baseURL: URL?) {
        self.positions = positions
        self.baseURL = baseURL
    }

    mutating func convert(_ source: String) -> AttributedString {
        cmark_gfm_core_extensions_ensure_registered()
        guard let parser = cmark_parser_new(CMARK_OPT_DEFAULT) else { return result }
        defer { cmark_parser_free(parser) }
        for name in ["table", "strikethrough", "autolink"] {
            if let extensionPointer = cmark_find_syntax_extension(name) {
                cmark_parser_attach_syntax_extension(parser, extensionPointer)
            }
        }
        source.utf8CString.withUnsafeBufferPointer { bytes in
            cmark_parser_feed(parser, bytes.baseAddress, bytes.count - 1)
        }
        guard let document = cmark_parser_finish(parser) else { return result }
        defer { cmark_node_free(document) }
        cmark_consolidate_text_nodes(document)
        guard let iterator = cmark_iter_new(document) else { return result }
        defer { cmark_iter_free(iterator) }
        while case let event = cmark_iter_next(iterator), event != CMARK_EVENT_DONE {
            guard let node = cmark_iter_get_node(iterator), node != document else { continue }
            if visit(node, entering: event == CMARK_EVENT_ENTER) {
                // A link or image is one run: skip to its exit.
                cmark_iter_reset(iterator, node, CMARK_EVENT_EXIT)
            }
        }
        return result
    }

    /// Returns whether to skip the node's children.
    private mutating func visit(_ node: Node, entering: Bool) -> Bool {
        let style = styles.last ?? []
        switch Self.type(of: node) {
        case "html_block":
            append(Self.literal(node), inline: .blockHTML, position: Self.position(of: node))
        case "text":
            append(Self.literal(node), inline: style, position: Self.position(of: node))
        case "softbreak":
            append(" ", inline: style.union(.softBreak), position: nil)
        case "linebreak":
            append("\n", inline: style.union(.lineBreak), position: nil)
        case "code":
            append(Self.literal(node), inline: style.union(.code), position: Self.position(of: node))
        case "html_inline":
            append(Self.literal(node), inline: style.union(.inlineHTML), position: Self.position(of: node))
        case let type where type == "emph" || type == "strong" || type == "strikethrough":
            if entering {
                styles.append(
                    style.union(type == "emph" ? .emphasized : type == "strong" ? .stronglyEmphasized : .strikethrough))
            } else {
                styles.removeLast()
            }
        case let type where type == "link" || type == "image":
            let isImage = type == "image"
            var text = Self.plainText(of: node)
            if text.isEmpty, isImage { text = "\u{FFFC}" }
            let url = cmark_node_get_url(node).flatMap { URL(string: String(cString: $0), relativeTo: baseURL) }
            append(
                text, inline: style, position: Self.contentPosition(of: node),
                link: isImage ? nil : url, image: isImage ? url : nil)
            return true
        case let type:
            guard entering else {
                if open.last?.node == node { close() }
                return false
            }
            guard let kind = kind(of: node, type: type) else { return false }
            identity += 1
            if !open.isEmpty { open[open.count - 1].children += 1 }
            open.append(OpenBlock(node: node, intent: .init(kind: kind, identity: identity)))
            intent = nil
            switch type {
            case "code_block":
                append(Self.literal(node), position: Self.position(of: node))
                close()
            case "thematic_break":
                append("\u{2E3B}", position: nil)
                close()
            default:
                break
            }
        }
        return false
    }

    private mutating func close() {
        open.removeLast()
        intent = nil
    }

    private mutating func append(
        _ text: String, inline: InlinePresentationIntent = [], position: AttributedString.MarkdownSourcePosition?,
        link: URL? = nil, image: URL? = nil
    ) {
        guard !text.isEmpty else { return }
        if intent == nil, !open.isEmpty {
            intent = PresentationIntent(components: open.reversed().map(\.intent))
        }
        var piece = AttributedString(text)
        piece.presentationIntent = intent
        if !inline.isEmpty { piece.inlinePresentationIntent = inline }
        piece.link = link
        piece.imageURL = image
        if positions { piece.markdownSourcePosition = position }
        result.append(piece)
    }

    /// The block's kind; nil for a block Apple's parser has no intent for.
    private func kind(of node: Node, type: String) -> PresentationIntent.Kind? {
        // The node's place among its parent's blocks.
        let index = open.last?.children ?? 0
        switch type {
        case "paragraph":
            return .paragraph
        case "heading":
            return .header(level: Int(cmark_node_get_heading_level(node)))
        case "block_quote":
            return .blockQuote
        case "list":
            return cmark_node_get_list_type(node) == CMARK_ORDERED_LIST ? .orderedList : .unorderedList
        case "item":
            guard let list = open.last?.node, cmark_node_get_list_type(list) == CMARK_ORDERED_LIST else {
                return .listItem(ordinal: index + 1)
            }
            return .listItem(ordinal: Int(cmark_node_get_list_start(list)) + index)
        case "code_block":
            let info = cmark_node_get_fence_info(node).map { String(cString: $0) } ?? ""
            return .codeBlock(languageHint: info.isEmpty ? nil : info)
        case "thematic_break":
            return .thematicBreak
        case "table":
            let count = Int(cmark_gfm_extensions_get_table_columns(node))
            let alignments = cmark_gfm_extensions_get_table_alignments(node)
            return .table(
                columns: (0..<count).map { column in
                    switch alignments?[column] {
                    case UInt8(ascii: "c"): .init(alignment: .center)
                    case UInt8(ascii: "r"): .init(alignment: .right)
                    default: .init(alignment: .left)
                    }
                })
        case "table_header":
            return .tableHeaderRow
        case "table_row":
            return .tableRow(rowIndex: index)
        case "table_cell":
            return .tableCell(columnIndex: index)
        default:
            return nil
        }
    }

    /// A link's or image's text: its content's literals, without breaks.
    private static func plainText(of node: Node) -> String {
        guard let iterator = cmark_iter_new(node) else { return "" }
        defer { cmark_iter_free(iterator) }
        var text = ""
        while case let event = cmark_iter_next(iterator), event != CMARK_EVENT_DONE {
            guard event == CMARK_EVENT_ENTER, let child = cmark_iter_get_node(iterator) else { continue }
            switch type(of: child) {
            case "text", "code", "html_inline": text += literal(child)
            default: break
            }
        }
        return text
    }

    /// From the start of a link's or image's first child to the end of its
    /// last; none when the first has no position (the autolink extension
    /// leaves some at line or column 0).
    private static func contentPosition(of node: Node) -> AttributedString.MarkdownSourcePosition? {
        guard let first = cmark_node_first_child(node), let last = cmark_node_last_child(node),
            cmark_node_get_start_line(first) > 0, cmark_node_get_start_column(first) > 0
        else { return nil }
        return .init(
            startLine: Int(cmark_node_get_start_line(first)), startColumn: Int(cmark_node_get_start_column(first)),
            endLine: Int(cmark_node_get_end_line(last)), endColumn: Int(cmark_node_get_end_column(last)))
    }

    private static func position(of node: Node) -> AttributedString.MarkdownSourcePosition {
        .init(
            startLine: Int(cmark_node_get_start_line(node)), startColumn: Int(cmark_node_get_start_column(node)),
            endLine: Int(cmark_node_get_end_line(node)), endColumn: Int(cmark_node_get_end_column(node)))
    }

    private static func type(of node: Node) -> String {
        String(cString: cmark_node_get_type_string(node))
    }

    private static func literal(_ node: Node) -> String {
        cmark_node_get_literal(node).map { String(cString: $0) } ?? ""
    }
}
#endif
