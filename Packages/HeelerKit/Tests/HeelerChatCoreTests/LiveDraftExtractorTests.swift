import Foundation
import HeelerCore
import HeelerChatCore
import Testing

struct LiveDraftExtractorTests {
    private func makeScreen(columns: Int = 80, rows: Int = 24, ansi: String) -> StyledTerminalBuffer {
        var screen = MiniStyledScreen(columns: columns, rows: rows)
        screen.feed(Data(ansi.utf8))
        return screen.snapshot()
    }

    private func claudeBox(columns: Int = 80) -> String {
        let rule = String(repeating: "─", count: columns)
        return "\(rule)\r\n❯ \r\n\(rule)\r\n"
    }

    @Test func miniStyledScreenPreservesSgrStylesAndUtf8AcrossChunkBoundaries() {
        var screen = MiniStyledScreen(columns: 40, rows: 10)
        let chinese = "你好世界🚀"
        let bytes = Array("\u{1B}[1;32m\(chinese)\u{1B}[0m".utf8)
        // Feed one byte at a time to stress incremental UTF-8 & CSI decoding.
        for byte in bytes {
            screen.feed(Data([byte]))
        }
        let snap = screen.snapshot()
        let row = snap.screen.rows[0]
        #expect(row.text == chinese)
        #expect(row.runs.first?.style.isBold == true)
        #expect(row.runs.first?.style.foreground == .indexed(2))
    }

    @Test func extractsClaudeDraftAndSkipsChromeAndSpinner() {
        let ansi =
            "\u{1B}[48;5;236m❯ explain Swift concurrency\u{1B}[0m\r\n"
            + "\r\n"
            + "⏺ Swift concurrency uses actors\r\n"
            + "  and structured tasks.\r\n"
            + "\r\n"
            + "✶ Thinking… (esc to interrupt)\r\n"
            + claudeBox()
        let buffer = makeScreen(ansi: ansi)
        let result = LiveDraftExtractor.extract(program: .claude, buffer: buffer)
        guard case .draft(let draft) = result else {
            Issue.record("expected draft, got \(result)")
            return
        }
        #expect(draft.text == "Swift concurrency uses actors\nand structured tasks.")
    }

    @Test func longReplyScrollingOffViewportIsPreservedByRollingScrollAccumulator() {
        var screen = MiniStyledScreen(columns: 80, rows: 12)
        // Emit a prompt with background, then 60 lines (>5 screens) of prose.
        screen.feed(Data("\u{1B}[48;5;236m❯ write a long essay\u{1B}[0m\r\n".utf8))
        for i in 1...60 {
            let prefix = i == 1 ? "⏺ " : "  "
            screen.feed(Data("\(prefix)Line number \(i) of the streaming reply.\r\n".utf8))
        }
        screen.feed(Data(claudeBox().utf8))
        let buffer = screen.snapshot()
        #expect(!buffer.scrollback.isEmpty)
        let result = LiveDraftExtractor.extract(program: .claude, buffer: buffer)
        guard case .draft(let draft) = result else {
            Issue.record("expected draft, got \(result)")
            return
        }
        #expect(draft.text.contains("Line number 1 of the streaming reply."))
        #expect(draft.text.contains("Line number 60 of the streaming reply."))
    }

    @Test func toolCallBoundaryResetsClaudeDraftSegment() {
        let before =
            "\u{1B}[48;5;236m❯ fix the bug\u{1B}[0m\r\n"
            + "⏺ Let me inspect the file first.\r\n"
            + claudeBox()
        let after =
            "\u{1B}[48;5;236m❯ fix the bug\u{1B}[0m\r\n"
            + "⏺ Let me inspect the file first.\r\n"
            + "⏺ Read(Sources/App.swift)\r\n"
            + "  ⎿ Read 42 lines\r\n"
            + "⏺ Found the issue on line 10.\r\n"
            + claudeBox()

        guard case .draft(let first) = LiveDraftExtractor.extract(program: .claude, buffer: makeScreen(ansi: before)),
            case .draft(let second) = LiveDraftExtractor.extract(program: .claude, buffer: makeScreen(ansi: after))
        else {
            Issue.record("expected drafts before and after tool boundary")
            return
        }
        #expect(first.text == "Let me inspect the file first.")
        #expect(second.text == "Found the issue on line 10.")
        #expect(second.segmentID != first.segmentID)
    }

    @Test func extractsCodexAndAgyDraftsUsingStyledPromptRules() {
        // Codex: past prompt is bold+dim, live composer is bold and not dim.
        let codexAnsi =
            "\u{1B}[1;2m› hello codex\u{1B}[0m\r\n"
            + "• Streaming answer from Codex.\r\n"
            + "◦ Working (2s • esc to interrupt)\r\n"
            + "\u{1B}[1m› \u{1B}[0m\r\n"
        guard case .draft(let codexDraft) = LiveDraftExtractor.extract(program: .codex, buffer: makeScreen(ansi: codexAnsi)) else {
            Issue.record("expected codex draft")
            return
        }
        #expect(codexDraft.text == "Streaming answer from Codex.")

        // Agy: past prompt is bold `> `, live box has colored rules and non-bold `> `.
        let rule = String(repeating: "─", count: 80)
        let agyAnsi =
            "\u{1B}[1m> hello agy\u{1B}[0m\r\n"
            + "Streaming answer from agy.\r\n"
            + "⡿ Generating...\r\n"
            + "\u{1B}[38;5;8m\(rule)\u{1B}[0m\r\n"
            + "\u{1B}[38;5;12m>\u{1B}[0m \r\n"
            + "\u{1B}[38;5;8m\(rule)\u{1B}[0m\r\n"
        guard case .draft(let agyDraft) = LiveDraftExtractor.extract(program: .agy, buffer: makeScreen(ansi: agyAnsi)) else {
            Issue.record("expected agy draft")
            return
        }
        #expect(agyDraft.text == "Streaming answer from agy.")
    }

    @Test func alternateScreenAndUnrecognizedChromeYieldUncertain() {
        var alt = MiniStyledScreen(columns: 80, rows: 24)
        alt.feed(Data("\u{1B}[?1049hvim editor open\r\n".utf8))
        #expect(LiveDraftExtractor.extract(program: .claude, buffer: alt.snapshot()) == .uncertain)

        let plain = makeScreen(ansi: "random shell output without any box\r\n")
        #expect(LiveDraftExtractor.extract(program: .claude, buffer: plain) == .uncertain)
    }

    @Test func normalizerMatchesRenderedPlainTextWithMarkdown() {
        let draft = "Heading Here\nUse FooBar and see docs for details.\nlet x = 1"
        let markdown = """
            ## Heading Here
            Use **`FooBar`** and see [docs](https://example.com) for details.
            ```swift
            let x = 1
            ```
            """
        let score = ChatStreamNormalizer.handoffOverlapScore(draft: draft, committedMarkdown: markdown)
        #expect(score >= 0.9)
    }

    @Test func miniStyledScreenHandlesFirstPaintSyncUpdateRepAndIch() {
        var screen = MiniStyledScreen(columns: 40, rows: 10)
        // CAN + DECSTR soft reset, cursor home, paint lines, REP, ICH, exact cursor CUP, win32 marker.
        let firstPaint = "\u{18}\u{1B}[!p\u{1B}[1;1Hline1\r\n-\u{1B}[4b\r\nABCD\u{1B}[1;2H\u{1B}[2@\u{1B}[3;1H\u{1B}[?9001h"
        screen.feed(Data(firstPaint.utf8))
        #expect(screen.didFinishFirstPaint == true)
        let snap1 = screen.snapshot()
        #expect(snap1.screen.rows[0].text == "l  ine1")
        #expect(snap1.screen.rows[1].text == "-----")

        // Overwrite at exact preserved cursor (row 3, col 1) inside synchronized update block.
        screen.feed(Data("\u{1B}[?2026hX".utf8))
        #expect(screen.inSynchronizedUpdate == true)
        screen.feed(Data("YZ\u{1B}[?2026l".utf8))
        #expect(screen.inSynchronizedUpdate == false)
        #expect(screen.snapshot().screen.rows[2].text == "XYZD")
    }

    @Test func scrollingLongCodexReplyKeepsSegmentIdStable() {
        var screen = MiniStyledScreen(columns: 80, rows: 12)
        screen.feed(Data("\u{1B}[1;2m› write a report\u{1B}[0m\r\n".utf8))
        var seenIDs: Set<Int> = []
        for i in 1...55 {
            let prefix = i == 1 ? "• " : "  "
            screen.feed(Data("\(prefix)Paragraph line \(i) from Codex.\r\n".utf8))
            var frame = screen
            frame.feed(Data("\u{1B}[1m› \u{1B}[0m\r\n".utf8))
            if case .draft(let draft) = LiveDraftExtractor.extract(program: .codex, buffer: frame.snapshot()) {
                seenIDs.insert(draft.segmentID)
            }
        }
        #expect(seenIDs.count == 1)
        #expect(seenIDs.first == 0)
    }
}
