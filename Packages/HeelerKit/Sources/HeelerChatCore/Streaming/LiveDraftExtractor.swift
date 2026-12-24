import Foundation
import HeelerCore

/// Pure normalization and overlap helpers shared by live draft extraction and
/// seamless handoff when a committed transcript entry lands.
package enum ChatStreamNormalizer {
    /// Strips common Markdown syntax markers and collapses whitespace so
    /// terminal-rendered plain text compares reliably against raw JSONL Markdown.
    package static func normalizeForHandoff(_ text: String) -> String {
        var result = text
        // Drop fenced code block markers (```swift -> newline) while keeping code body.
        result = result.replacingOccurrences(
            of: #"(?m)^[ \t]*`{3,}[^\n]*$"#, with: " ", options: .regularExpression)
        result = result.replacingOccurrences(
            of: #"(?m)^[ \t]*~{3,}[^\n]*$"#, with: " ", options: .regularExpression)
        // Unwrap Markdown links: [label](url) -> label.
        result = result.replacingOccurrences(
            of: #"\[([^\]]+)\]\([^)]+\)"#, with: "$1", options: .regularExpression)
        // Strip leading headings, blockquotes, and list bullets.
        result = result.replacingOccurrences(
            of: #"(?m)^[ \t]*(?:#{1,6}[ \t]+|>+[ \t]*|[-*+][ \t]+)"#, with: "", options: .regularExpression)
        // Strip inline formatting delimiters.
        for token in ["**", "__", "~~", "`"] {
            result = result.replacingOccurrences(of: token, with: "")
        }
        // Collapse all whitespace runs to single spaces.
        return result.split(whereSeparator: \.isWhitespace).joined(separator: " ")
    }

    /// Computes how strongly `draft` matches the prefix or body of `committedMarkdown`
    /// on normalized plain text (0.0 to 1.0).
    package static func handoffOverlapScore(draft: String, committedMarkdown: String) -> Double {
        let normDraft = normalizeForHandoff(draft)
        let normCommitted = normalizeForHandoff(committedMarkdown)
        guard !normDraft.isEmpty, !normCommitted.isEmpty else { return 0 }
        if normCommitted.hasPrefix(normDraft) || normDraft.hasPrefix(normCommitted) {
            return 1.0
        }
        if normCommitted.contains(normDraft) {
            return 0.95
        }
        let draftChars = Array(normDraft)
        let committedChars = Array(normCommitted)
        let limit = min(draftChars.count, committedChars.count)
        var commonPrefix = 0
        while commonPrefix < limit, draftChars[commonPrefix] == committedChars[commonPrefix] {
            commonPrefix += 1
        }
        let prefixRatio = Double(commonPrefix) / Double(min(draftChars.count, committedChars.count))
        if prefixRatio >= 0.75 {
            return prefixRatio
        }
        // Compare leading window tokens in case the terminal wrapped/dropped a marker.
        let draftTokens = normDraft.split(separator: " ").prefix(12)
        guard !draftTokens.isEmpty else { return prefixRatio }
        let committedSet = Set(normCommitted.split(separator: " "))
        let matched = draftTokens.filter { committedSet.contains($0) }.count
        return max(prefixRatio, Double(matched) / Double(draftTokens.count))
    }
}

/// Pure, style-aware extractor that reads the currently streaming assistant
/// prose from a `StyledTerminalBuffer` while reusing the exact ANSI style
/// rules from `ClaudeInputBox`, `CodexComposer`, and `AgyScreen`.
package enum LiveDraftExtractor {
    package struct Anchor: Equatable, Sendable {
        package var lastUserPrompt: String?
        package var lastCommittedAssistantTail: String?

        package init(lastUserPrompt: String? = nil, lastCommittedAssistantTail: String? = nil) {
            self.lastUserPrompt = lastUserPrompt
            self.lastCommittedAssistantTail = lastCommittedAssistantTail
        }
    }

    package struct LiveDraft: Equatable, Sendable {
        package let text: String
        /// Increments or changes when a tool-call boundary splits a single `.working` turn.
        package let segmentID: Int

        package init(text: String, segmentID: Int) {
            self.text = text
            self.segmentID = segmentID
        }
    }

    package enum ExtractionResult: Equatable, Sendable {
        case draft(LiveDraft)
        case empty
        case uncertain
    }

    package static func extract(
        program: ChatProgram,
        buffer: StyledTerminalBuffer,
        anchor: Anchor = Anchor()
    ) -> ExtractionResult {
        if buffer.isAlternateScreen { return .uncertain }
        switch program {
        case .claude:
            return extractClaude(buffer: buffer, anchor: anchor)
        case .codex:
            return extractCodex(buffer: buffer, anchor: anchor)
        case .agy:
            return extractAgy(buffer: buffer, anchor: anchor)
        default:
            return .empty
        }
    }

    // MARK: Claude Code

    private static func extractClaude(buffer: StyledTerminalBuffer, anchor: Anchor) -> ExtractionResult {
        guard let box = ClaudeInputBox.locate(in: buffer.screen) else {
            return .uncertain
        }
        let allRows = buffer.allRows
        let scrollbackCount = buffer.scrollback.count
        var cut = scrollbackCount + box.topRule
        guard cut > 0, cut <= allRows.count else { return .empty }

        // Trim blank lines and Claude's live spinner/status line right above the box.
        while cut > 0 {
            let row = allRows[cut - 1]
            if row.isBlank || isClaudeStatusRow(row) {
                cut -= 1
            } else {
                break
            }
        }
        guard cut > 0 else { return .empty }

        // Walk upward to the newest boundary: user prompt, tool call/result, or committed assistant tail.
        var start = 0
        var toolBoundaryIndex: Int?
        var foundAnchor = false
        for idx in stride(from: cut - 1, through: 0, by: -1) {
            let row = allRows[idx]
            if isClaudeToolBoundary(row) {
                start = idx + 1
                toolBoundaryIndex = idx
                foundAnchor = true
                break
            }
            if isClaudePastPrompt(row) {
                start = idx + 1
                foundAnchor = true
                break
            }
            if let prompt = anchor.lastUserPrompt, matchesNormalizedLine(row, anchorText: prompt) {
                start = idx + 1
                foundAnchor = true
                break
            }
            if let tail = anchor.lastCommittedAssistantTail, matchesNormalizedLine(row, anchorText: tail) {
                start = idx + 1
                foundAnchor = true
                break
            }
        }
        let segmentID = computeSegmentID(
            allRows: allRows,
            toolBoundaryIndex: toolBoundaryIndex,
            isPrompt: isClaudePastPrompt,
            isToolBoundary: isClaudeToolBoundary,
            anchor: anchor)
        // If we hit a leading `⏺ ` on the active assistant block, strip just the bullet marker.
        var slice = Array(allRows[start..<cut])
        while let first = slice.first, first.isBlank { slice.removeFirst() }
        guard !slice.isEmpty else { return .empty }

        // Avoid returning a pre-existing committed turn when the active region only holds chrome.
        if !foundAnchor, slice.count > 120 {
            return .uncertain
        }
        // Detect if the active block is just a tool call line with no prose below it.
        if slice.allSatisfy({ isClaudeToolBoundary($0) || $0.isBlank }) {
            return .empty
        }
        let lines = slice.enumerated().map { idx, row -> String in
            let text = row.text
            if idx == 0 {
                let stripped = stripLeadingMarker(text, markers: ["⏺ ", "● "])
                return stripped.replacingOccurrences(of: #"\s+$"#, with: "", options: .regularExpression)
            }
            // Subsequent wrapped prose lines in Claude Code are indented by 2 spaces.
            if text.hasPrefix("  ") {
                return String(text.dropFirst(2)).replacingOccurrences(of: #"\s+$"#, with: "", options: .regularExpression)
            }
            return text.replacingOccurrences(of: #"\s+$"#, with: "", options: .regularExpression)
        }
        let draft = lines.joined(separator: "\n").trimmingCharacters(in: .whitespacesAndNewlines)
        guard !draft.isEmpty else { return .empty }
        return .draft(LiveDraft(text: draft, segmentID: segmentID))
    }

    private static func isClaudePastPrompt(_ row: ScreenRow) -> Bool {
        let trimmed = row.trimmedText
        guard trimmed.hasPrefix("❯") || trimmed.hasPrefix("!") else { return false }
        return row.runs.first?.style.background != nil
    }

    private static func isClaudeToolBoundary(_ row: ScreenRow) -> Bool {
        let trimmed = row.trimmedText
        if trimmed.hasPrefix("⎿") { return true }
        if trimmed.hasPrefix("⏺ ") || trimmed.hasPrefix("● ") {
            let body = trimmed.dropFirst(2)
            // Tool invocations look like `Bash(...)`, `Read(...)`, `Edit(...)`, `Write(...)`, `Grep(...)`.
            return body.range(of: #"^[A-Z][A-Za-z0-9_]*\("#, options: .regularExpression) != nil
        }
        return false
    }

    private static func isClaudeStatusRow(_ row: ScreenRow) -> Bool {
        let trimmed = row.trimmedText
        if trimmed.isEmpty { return true }
        if trimmed.contains("esc to interrupt") || trimmed.contains("ctrl+c to interrupt") {
            return true
        }
        if let first = trimmed.unicodeScalars.first {
            // Claude's rotating working glyphs.
            if ["✶", "✻", "✽", "✢", "✳", "·", "*"].contains(String(first)) {
                if trimmed.contains("…") || trimmed.contains("...") || trimmed.contains("tokens") {
                    return true
                }
            }
        }
        return false
    }

    // MARK: Codex

    private static func extractCodex(buffer: StyledTerminalBuffer, anchor: Anchor) -> ExtractionResult {
        guard let composer = CodexComposer.locate(in: buffer.screen) else {
            return .uncertain
        }
        let allRows = buffer.allRows
        var cut = buffer.scrollback.count + composer.row
        while cut > 0 {
            let row = allRows[cut - 1]
            if row.isBlank || isCodexStatusRow(row) {
                cut -= 1
            } else {
                break
            }
        }
        guard cut > 0 else { return .empty }
        var start = 0
        var toolBoundaryIndex: Int?
        for idx in stride(from: cut - 1, through: 0, by: -1) {
            let row = allRows[idx]
            if isCodexToolBoundary(row) {
                start = idx + 1
                toolBoundaryIndex = idx
                break
            }
            if isCodexPastPrompt(row) {
                start = idx + 1
                break
            }
            if let prompt = anchor.lastUserPrompt, matchesNormalizedLine(row, anchorText: prompt) {
                start = idx + 1
                break
            }
            if let tail = anchor.lastCommittedAssistantTail, matchesNormalizedLine(row, anchorText: tail) {
                start = idx + 1
                break
            }
        }
        let segmentID = computeSegmentID(
            allRows: allRows,
            toolBoundaryIndex: toolBoundaryIndex,
            isPrompt: isCodexPastPrompt,
            isToolBoundary: isCodexToolBoundary,
            anchor: anchor)
        var slice = Array(allRows[start..<cut])
        while let first = slice.first, first.isBlank { slice.removeFirst() }
        guard !slice.isEmpty else { return .empty }
        let lines = slice.enumerated().map { idx, row -> String in
            let text = idx == 0 ? stripLeadingMarker(row.text, markers: ["• ", "● "]) : row.text
            let unindented = idx > 0 && text.hasPrefix("  ") ? String(text.dropFirst(2)) : text
            return unindented.replacingOccurrences(of: #"\s+$"#, with: "", options: .regularExpression)
        }
        let draft = lines.joined(separator: "\n").trimmingCharacters(in: .whitespacesAndNewlines)
        guard !draft.isEmpty else { return .empty }
        return .draft(LiveDraft(text: draft, segmentID: segmentID))
    }

    private static func isCodexPastPrompt(_ row: ScreenRow) -> Bool {
        guard let first = row.text.first, CodexComposer.glyphs.contains(first),
            let style = row.runs.first?.style
        else { return false }
        return style.isBold && style.isDim && !style.isReverse
    }

    private static func isCodexToolBoundary(_ row: ScreenRow) -> Bool {
        let trimmed = row.trimmedText
        return trimmed.hasPrefix("• Ran ") || trimmed.hasPrefix("• Edited ") || trimmed.hasPrefix("└ ")
            || trimmed.hasPrefix("Explored ") || trimmed.hasPrefix("Called ")
    }

    private static func isCodexStatusRow(_ row: ScreenRow) -> Bool {
        let trimmed = row.trimmedText
        if trimmed.contains("esc to interrupt") || trimmed.contains("Working (") { return true }
        return trimmed.range(of: #"^[◦•]\s+Working"#, options: .regularExpression) != nil
    }

    // MARK: Antigravity CLI (agy)

    private static func extractAgy(buffer: StyledTerminalBuffer, anchor: Anchor) -> ExtractionResult {
        let agy = AgyScreen(buffer.screen)
        guard let box = agy.composer else {
            return .uncertain
        }
        let allRows = buffer.allRows
        var cut = buffer.scrollback.count + box.topRule
        while cut > 0 {
            let row = allRows[cut - 1]
            if row.isBlank || isAgySpinnerRow(row) {
                cut -= 1
            } else {
                break
            }
        }
        guard cut > 0 else { return .empty }
        var start = 0
        var toolBoundaryIndex: Int?
        for idx in stride(from: cut - 1, through: 0, by: -1) {
            let row = allRows[idx]
            if isAgyToolBoundary(row) {
                start = idx + 1
                toolBoundaryIndex = idx
                break
            }
            if isAgyPastPrompt(row) {
                start = idx + 1
                break
            }
            if let prompt = anchor.lastUserPrompt, matchesNormalizedLine(row, anchorText: prompt) {
                start = idx + 1
                break
            }
            if let tail = anchor.lastCommittedAssistantTail, matchesNormalizedLine(row, anchorText: tail) {
                start = idx + 1
                break
            }
        }
        let segmentID = computeSegmentID(
            allRows: allRows,
            toolBoundaryIndex: toolBoundaryIndex,
            isPrompt: isAgyPastPrompt,
            isToolBoundary: isAgyToolBoundary,
            anchor: anchor)
        var slice = Array(allRows[start..<cut])
        while let first = slice.first, first.isBlank { slice.removeFirst() }
        guard !slice.isEmpty else { return .empty }
        let lines = slice.map { row -> String in
            let text = row.text
            let unindented = text.hasPrefix("  ") ? String(text.dropFirst(2)) : text
            return unindented.replacingOccurrences(of: #"\s+$"#, with: "", options: .regularExpression)
        }
        let draft = lines.joined(separator: "\n").trimmingCharacters(in: .whitespacesAndNewlines)
        guard !draft.isEmpty else { return .empty }
        return .draft(LiveDraft(text: draft, segmentID: segmentID))
    }

    private static func isAgyPastPrompt(_ row: ScreenRow) -> Bool {
        guard let first = row.runs.first, first.column == 0 else { return false }
        return first.style.isBold && (first.text.hasPrefix("> ") || first.text == ">")
    }

    private static func isAgyToolBoundary(_ row: ScreenRow) -> Bool {
        let trimmed = row.trimmedText
        return trimmed.hasPrefix("● Ran ") || trimmed.hasPrefix("● Edited ") || trimmed.hasPrefix("● Created ")
            || trimmed.hasPrefix("● Read ") || trimmed.hasPrefix("⎿")
    }

    private static func isAgySpinnerRow(_ row: ScreenRow) -> Bool {
        row.trimmedText.range(of: #"^[\x{2801}-\x{28FF}]+\s+\S"#, options: .regularExpression) != nil
    }

    // MARK: Helpers

    /// Computes a scroll-invariant segment ID: `0` when no tool boundary sits
    /// between the user prompt (or start of buffer) and the active prose, or a
    /// positive FNV-1a fingerprint of `(toolBoundaryCount, normalizedBoundaryRow)`.
    private static func computeSegmentID(
        allRows: [ScreenRow],
        toolBoundaryIndex: Int?,
        isPrompt: (ScreenRow) -> Bool,
        isToolBoundary: (ScreenRow) -> Bool,
        anchor: Anchor
    ) -> Int {
        guard let boundaryIdx = toolBoundaryIndex else { return 0 }
        var count = 0
        for idx in stride(from: boundaryIdx, through: 0, by: -1) {
            let row = allRows[idx]
            if isPrompt(row) { break }
            if let prompt = anchor.lastUserPrompt, matchesNormalizedLine(row, anchorText: prompt) { break }
            if let tail = anchor.lastCommittedAssistantTail, matchesNormalizedLine(row, anchorText: tail) { break }
            if isToolBoundary(row) { count += 1 }
        }
        let normalized = ChatStreamNormalizer.normalizeForHandoff(allRows[boundaryIdx].trimmedText)
        var hash: UInt64 = 14_695_981_039_346_656_037
        let prime: UInt64 = 1_099_511_628_211
        for byte in "\(count):\(normalized)".utf8 {
            hash ^= UInt64(byte)
            hash = hash &* prime
        }
        let masked = Int(hash & 0x7FFF_FFFF)
        return masked == 0 ? 1 : masked
    }

    private static func stripLeadingMarker(_ text: String, markers: [String]) -> String {
        for marker in markers {
            if text.hasPrefix(marker) {
                return String(text.dropFirst(marker.count))
            }
        }
        return text
    }

    private static func matchesNormalizedLine(_ row: ScreenRow, anchorText: String) -> Bool {
        let normAnchor = ChatStreamNormalizer.normalizeForHandoff(anchorText)
        guard normAnchor.count >= 8 else { return false }
        let normRow = ChatStreamNormalizer.normalizeForHandoff(row.trimmedText)
        guard normRow.count >= 8 else { return false }
        return normAnchor.hasSuffix(normRow) || normRow.hasPrefix(normAnchor.prefix(min(normAnchor.count, 32)))
    }
}
