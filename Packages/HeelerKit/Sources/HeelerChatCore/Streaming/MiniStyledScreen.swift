import Foundation
import HeelerCore

/// A lightweight snapshot of the live terminal: rows that scrolled off the top
/// plus the current visible styled screen grid.
package struct StyledTerminalBuffer: Sendable {
    package let scrollback: [ScreenRow]
    package let screen: ANSIScreen
    package let isAlternateScreen: Bool

    package init(scrollback: [ScreenRow], screen: ANSIScreen, isAlternateScreen: Bool) {
        self.scrollback = scrollback
        self.screen = screen
        self.isAlternateScreen = isAlternateScreen
    }

    /// Unified rows in top-to-bottom order (scrollback followed by visible rows).
    package var allRows: [ScreenRow] {
        guard !scrollback.isEmpty else { return screen.rows }
        var combined: [ScreenRow] = []
        combined.reserveCapacity(scrollback.count + screen.rows.count)
        for row in scrollback {
            combined.append(ScreenRow(index: combined.count, runs: row.runs))
        }
        for row in screen.rows {
            combined.append(ScreenRow(index: combined.count, runs: row.runs))
        }
        return combined
    }
}

/// Bounded accumulator for rows evicted from the top of the scrolling region.
/// Deduplicates overlapping boundaries when a CLI redraws slightly shifted content.
package struct RollingScrollAccumulator: Sendable {
    package let capacity: Int
    package private(set) var rows: [ScreenRow] = []

    package init(capacity: Int = 1000) {
        self.capacity = max(1, capacity)
    }

    package mutating func append(_ row: ScreenRow) {
        rows.append(ScreenRow(index: rows.count, runs: row.runs))
        trimToCapacity()
    }

    /// Appends a batch of scrolled rows, skipping any suffix-prefix overlap.
    package mutating func appendBatch(_ batch: [ScreenRow]) {
        guard !batch.isEmpty else { return }
        let maxOverlap = min(rows.count, batch.count, 16)
        var overlap = 0
        if maxOverlap > 0 {
            for candidate in stride(from: maxOverlap, through: 1, by: -1) {
                let tail = rows[(rows.count - candidate)...].map(\.text)
                let head = batch[..<candidate].map(\.text)
                if tail == head {
                    overlap = candidate
                    break
                }
            }
        }
        for row in batch.dropFirst(overlap) {
            append(row)
        }
    }

    package mutating func reset() {
        rows.removeAll(keepingCapacity: true)
    }

    private mutating func trimToCapacity() {
        guard rows.count > capacity else { return }
        let overflow = rows.count - capacity
        rows.removeFirst(overflow)
        rows = rows.enumerated().map { ScreenRow(index: $0.offset, runs: $0.element.runs) }
    }
}

/// Lightweight ANSI/VT100 styled terminal screen that consumes the initial
/// `ANSIScreen` paint and subsequent raw PTY chunks from `herdr-core` `.observe`.
///
/// Preserves SGR `ScreenStyle` attributes (colors, bold, dim, italic, reverse)
/// so `LiveDraftExtractor` can reuse exact dialog-parser chrome rules without
/// guessing from plain text. Detects alternate-screen mode (`?1049h`/`?47h`) so
/// full-screen TUIs (vim, less, pagers) yield `.uncertain`.
package struct MiniStyledScreen: Sendable {
    private struct Cell: Equatable, Sendable {
        var character: Character
        var style: ScreenStyle
        /// 1 for normal, 2 for wide CJK/emoji lead cell, 0 for continuation cell.
        var width: UInt8

        static let blank = Cell(character: " ", style: .plain, width: 1)
    }

    private enum EscapeState: Sendable {
        case ground
        case escape
        case csi(params: String)
        case stringSequence(sawEsc: Bool)
        case skipIntermediate
    }

    package private(set) var columns: Int
    package private(set) var rows: Int
    package private(set) var isAlternateScreen = false
    /// True while inside a DEC synchronized output block (`CSI ?2026h` .. `CSI ?2026l`).
    package private(set) var inSynchronizedUpdate = false
    /// True once `herdr-core`'s first-paint win32 marker (`CSI ?9001h` / `?9001l`) has arrived.
    package private(set) var didFinishFirstPaint = false

    private var grid: [[Cell]]
    private var cursorRow = 0
    private var cursorCol = 0
    private var savedRow = 0
    private var savedCol = 0
    private var savedStyle = ScreenStyle.plain
    private var style = ScreenStyle.plain
    private var scrollTop = 0
    private var scrollBottom: Int
    private var pendingWrap = false
    private var scrollback: RollingScrollAccumulator
    private var escapeState: EscapeState = .ground
    private var utf8Buffer = Data()
    private var lastPrintedScalar: Unicode.Scalar?

    package init(columns: Int, rows: Int, scrollbackCapacity: Int = 1000) {
        self.columns = max(1, columns)
        self.rows = max(1, rows)
        self.scrollBottom = max(0, self.rows - 1)
        self.grid = Array(
            repeating: Array(repeating: Cell.blank, count: self.columns),
            count: self.rows)
        self.scrollback = RollingScrollAccumulator(capacity: scrollbackCapacity)
    }

    /// Seeds the visible grid from a decoded first-paint `ANSIScreen`.
    package mutating func seed(from screen: ANSIScreen) {
        let newCols = max(columns, screen.reportedColumns ?? screen.columns)
        let newRows = max(rows, screen.rows.count)
        if newCols != columns || newRows != rows {
            resize(columns: newCols, rows: newRows)
        }
        clearAll(clearScrollback: false)
        for (rowIdx, row) in screen.rows.prefix(rows).enumerated() {
            var col = 0
            for run in row.runs {
                for character in run.text {
                    let w = TerminalCellWidth.width(of: character)
                    if w == 0 {
                        if col > 0, col - 1 < columns {
                            let targetCol = grid[rowIdx][col - 1].width == 0 && col >= 2 ? col - 2 : col - 1
                            var combined = String(grid[rowIdx][targetCol].character)
                            combined.append(character)
                            if let merged = combined.first {
                                grid[rowIdx][targetCol].character = merged
                            }
                        }
                        continue
                    }
                    guard col + w <= columns else { break }
                    grid[rowIdx][col] = Cell(character: character, style: run.style, width: UInt8(clamping: w))
                    if w == 2, col + 1 < columns {
                        grid[rowIdx][col + 1] = Cell(character: " ", style: run.style, width: 0)
                    }
                    col += w
                }
            }
        }
        cursorRow = min(max(0, screen.rows.count - 1), rows - 1)
        cursorCol = 0
        pendingWrap = false
    }

    /// Resizes the grid, keeping existing rows anchored at the top.
    package mutating func resize(columns newColumns: Int, rows newRows: Int) {
        let targetCols = max(1, newColumns)
        let targetRows = max(1, newRows)
        var nextGrid = Array(
            repeating: Array(repeating: Cell.blank, count: targetCols),
            count: targetRows)
        let copyRows = min(rows, targetRows)
        let copyCols = min(columns, targetCols)
        for r in 0..<copyRows {
            for c in 0..<copyCols {
                nextGrid[r][c] = grid[r][c]
            }
        }
        columns = targetCols
        rows = targetRows
        grid = nextGrid
        scrollTop = min(scrollTop, rows - 1)
        scrollBottom = rows - 1
        cursorRow = min(cursorRow, rows - 1)
        cursorCol = min(cursorCol, columns - 1)
        pendingWrap = false
    }

    /// Feeds raw PTY output bytes (handles UTF-8 scalars split across chunks).
    package mutating func feed(_ data: Data) {
        guard !data.isEmpty else { return }
        utf8Buffer.append(data)
        let scalars = drainCompleteScalars()
        for scalar in scalars {
            consume(scalar)
        }
    }

    /// Produces a styled snapshot of scrollback + current visible screen.
    package func snapshot() -> StyledTerminalBuffer {
        let screenRows = grid.enumerated().map { rowIdx, cells in
            Self.makeScreenRow(index: rowIdx, cells: cells)
        }
        let screen = ANSIScreen(rows: screenRows, reportedColumns: columns)
        return StyledTerminalBuffer(
            scrollback: scrollback.rows,
            screen: screen,
            isAlternateScreen: isAlternateScreen)
    }

    package mutating func resetScrollback() {
        scrollback.reset()
    }

    // MARK: UTF-8 Streaming Decoder

    private mutating func drainCompleteScalars() -> [Unicode.Scalar] {
        var result: [Unicode.Scalar] = []
        result.reserveCapacity(utf8Buffer.count)
        let bytes = Array(utf8Buffer)
        var idx = 0
        while idx < bytes.count {
            let lead = bytes[idx]
            if lead < 0x80 {
                result.append(Unicode.Scalar(lead))
                idx += 1
                continue
            }
            let expectedLength: Int
            if lead & 0xE0 == 0xC0 {
                expectedLength = 2
            } else if lead & 0xF0 == 0xE0 {
                expectedLength = 3
            } else if lead & 0xF8 == 0xF0 {
                expectedLength = 4
            } else {
                // Invalid continuation byte: skip.
                idx += 1
                continue
            }
            guard idx + expectedLength <= bytes.count else {
                // Incomplete multi-byte sequence at end of chunk: wait for next chunk.
                break
            }
            let slice = bytes[idx..<(idx + expectedLength)]
            if let decoded = String(bytes: slice, encoding: .utf8) {
                result.append(contentsOf: decoded.unicodeScalars)
                idx += expectedLength
            } else {
                idx += 1
            }
        }
        if idx > 0 {
            utf8Buffer.removeFirst(idx)
        }
        return result
    }

    // MARK: VT State Machine

    private mutating func consume(_ scalar: Unicode.Scalar) {
        if scalar.value == 0x18 || scalar.value == 0x1A { // CAN / SUB abort any active escape sequence.
            escapeState = .ground
            return
        }
        switch escapeState {
        case .ground:
            consumeGround(scalar)
        case .escape:
            consumeEscapeStart(scalar)
        case .csi(var params):
            let v = scalar.value
            if (0x40...0x7E).contains(v) {
                escapeState = .ground
                executeCSI(params, final: scalar)
            } else if (0x30...0x3F).contains(v) || (0x20...0x2F).contains(v) {
                if params.count < 128 {
                    params.unicodeScalars.append(scalar)
                }
                escapeState = .csi(params: params)
            } else {
                escapeState = .ground
                consumeGround(scalar)
            }
        case .stringSequence(let sawEsc):
            if sawEsc {
                if scalar == "\\" {
                    escapeState = .ground
                } else if scalar.value == 0x1B {
                    escapeState = .stringSequence(sawEsc: true)
                } else {
                    escapeState = .stringSequence(sawEsc: false)
                }
            } else if scalar.value == 0x07 {
                escapeState = .ground
            } else if scalar.value == 0x1B {
                escapeState = .stringSequence(sawEsc: true)
            }
        case .skipIntermediate:
            if !(0x20...0x2F).contains(scalar.value) {
                escapeState = .ground
            }
        }
    }

    private mutating func consumeGround(_ scalar: Unicode.Scalar) {
        switch scalar.value {
        case 0x1B:
            escapeState = .escape
        case 0x0D: // CR
            cursorCol = 0
            pendingWrap = false
        case 0x0A, 0x0B, 0x0C: // LF / VT / FF
            lineFeed()
        case 0x08: // BS
            pendingWrap = false
            if cursorCol > 0 { cursorCol -= 1 }
        case 0x09: // HT
            pendingWrap = false
            let stop = ((cursorCol / 8) + 1) * 8
            cursorCol = min(stop, columns - 1)
        case 0x00..<0x20, 0x7F, 0x80..<0xA0:
            break
        default:
            putScalar(scalar)
        }
    }

    private mutating func consumeEscapeStart(_ scalar: Unicode.Scalar) {
        switch scalar {
        case "[":
            escapeState = .csi(params: "")
        case "]", "P", "_", "^", "X":
            escapeState = .stringSequence(sawEsc: false)
        case "7": // DECSC
            savedRow = cursorRow
            savedCol = cursorCol
            savedStyle = style
            escapeState = .ground
        case "8": // DECRC
            cursorRow = min(max(0, savedRow), rows - 1)
            cursorCol = min(max(0, savedCol), columns - 1)
            style = savedStyle
            pendingWrap = false
            escapeState = .ground
        case "M": // RI (Reverse Index)
            if cursorRow == scrollTop {
                scrollDown(lines: 1)
            } else if cursorRow > 0 {
                cursorRow -= 1
            }
            pendingWrap = false
            escapeState = .ground
        case "c": // RIS
            clearAll(clearScrollback: true)
            style = .plain
            cursorRow = 0
            cursorCol = 0
            pendingWrap = false
            isAlternateScreen = false
            escapeState = .ground
        default:
            if (0x20...0x2F).contains(scalar.value) {
                escapeState = .skipIntermediate
            } else {
                escapeState = .ground
            }
        }
    }

    private mutating func putScalar(_ scalar: Unicode.Scalar) {
        let ch = Character(scalar)
        let w = TerminalCellWidth.width(of: ch)
        if w == 0 {
            // Attach combining mark to preceding base cell if present.
            let targetCol: Int
            if pendingWrap {
                targetCol = columns - 1
            } else if cursorCol > 0 {
                targetCol = cursorCol - 1
            } else {
                return
            }
            let baseCol = grid[cursorRow][targetCol].width == 0 && targetCol > 0 ? targetCol - 1 : targetCol
            var merged = String(grid[cursorRow][baseCol].character)
            merged.append(ch)
            if let combined = merged.first {
                grid[cursorRow][baseCol].character = combined
            }
            return
        }
        if pendingWrap {
            cursorCol = 0
            lineFeed()
            pendingWrap = false
        }
        if w == 2 && cursorCol == columns - 1 {
            grid[cursorRow][cursorCol] = Cell(character: " ", style: style, width: 1)
            cursorCol = 0
            lineFeed()
        }
        grid[cursorRow][cursorCol] = Cell(character: ch, style: style, width: UInt8(clamping: w))
        lastPrintedScalar = scalar
        if w == 2, cursorCol + 1 < columns {
            grid[cursorRow][cursorCol + 1] = Cell(character: " ", style: style, width: 0)
        }
        if cursorCol + w >= columns {
            cursorCol = columns - 1
            pendingWrap = true
        } else {
            cursorCol += w
        }
    }

    private mutating func lineFeed() {
        pendingWrap = false
        if cursorRow == scrollBottom {
            scrollUp(lines: 1, recordScrollback: !isAlternateScreen && scrollTop == 0)
        } else if cursorRow < rows - 1 {
            cursorRow += 1
        }
    }

    private mutating func scrollUp(lines count: Int, recordScrollback: Bool) {
        let regionHeight = scrollBottom - scrollTop + 1
        let clamped = min(max(1, count), regionHeight)
        if recordScrollback {
            for i in 0..<clamped {
                let evicted = Self.makeScreenRow(index: i, cells: grid[scrollTop + i])
                scrollback.append(evicted)
            }
        }
        if clamped < regionHeight {
            for r in scrollTop...(scrollBottom - clamped) {
                grid[r] = grid[r + clamped]
            }
        }
        let blankRow = Array(repeating: Cell(character: " ", style: style, width: 1), count: columns)
        for r in (scrollBottom - clamped + 1)...scrollBottom {
            grid[r] = blankRow
        }
    }

    private mutating func scrollDown(lines count: Int) {
        let regionHeight = scrollBottom - scrollTop + 1
        let clamped = min(max(1, count), regionHeight)
        if clamped < regionHeight {
            for r in stride(from: scrollBottom, through: scrollTop + clamped, by: -1) {
                grid[r] = grid[r - clamped]
            }
        }
        let blankRow = Array(repeating: Cell(character: " ", style: style, width: 1), count: columns)
        for r in scrollTop..<(scrollTop + clamped) {
            grid[r] = blankRow
        }
    }

    private mutating func clearAll(clearScrollback: Bool) {
        let blankRow = Array(repeating: Cell.blank, count: columns)
        for r in 0..<rows {
            grid[r] = blankRow
        }
        if clearScrollback {
            scrollback.reset()
        }
    }

    // MARK: CSI Execution

    private mutating func executeCSI(_ rawParams: String, final: Unicode.Scalar) {
        if rawParams == "!", final == "p" { // DECSTR soft terminal reset (start of herdr-core first_paint).
            style = .plain
            scrollTop = 0
            scrollBottom = rows - 1
            cursorRow = 0
            cursorCol = 0
            pendingWrap = false
            isAlternateScreen = false
            inSynchronizedUpdate = false
            lastPrintedScalar = nil
            clearAll(clearScrollback: false)
            return
        }
        let isPrivate = rawParams.hasPrefix("?")
        let stripped = isPrivate ? String(rawParams.dropFirst()) : rawParams
        // Remove intermediate bytes (0x20...0x2F) when parsing numeric parameters.
        let paramText = String(stripped.unicodeScalars.filter { (0x30...0x3F).contains($0.value) })
        let values = paramText.isEmpty ? [] : paramText.split(separator: ";", omittingEmptySubsequences: false).map { Int($0) }
        func arg(_ index: Int, default fallback: Int) -> Int {
            guard index < values.count, let v = values[index], v > 0 else { return fallback }
            return v
        }
        func rawArg(_ index: Int, default fallback: Int) -> Int {
            guard index < values.count, let v = values[index] else { return fallback }
            return v
        }

        if isPrivate {
            switch final {
            case "h":
                for v in values.compactMap({ $0 }) {
                    if v == 1049 || v == 47 || v == 1047 {
                        isAlternateScreen = true
                        clearAll(clearScrollback: false)
                    } else if v == 2026 {
                        inSynchronizedUpdate = true
                    } else if v == 9001 {
                        didFinishFirstPaint = true
                    }
                }
            case "l":
                for v in values.compactMap({ $0 }) {
                    if v == 1049 || v == 47 || v == 1047 {
                        isAlternateScreen = false
                    } else if v == 2026 {
                        inSynchronizedUpdate = false
                    } else if v == 9001 {
                        didFinishFirstPaint = true
                    }
                }
            default:
                break
            }
            return
        }

        switch final {
        case "H", "f": // CUP / HVP
            cursorRow = min(max(0, arg(0, default: 1) - 1), rows - 1)
            cursorCol = min(max(0, arg(1, default: 1) - 1), columns - 1)
            pendingWrap = false
        case "A": // CUU
            cursorRow = max(0, cursorRow - arg(0, default: 1))
            pendingWrap = false
        case "B": // CUD
            cursorRow = min(rows - 1, cursorRow + arg(0, default: 1))
            pendingWrap = false
        case "C": // CUF
            cursorCol = min(columns - 1, cursorCol + arg(0, default: 1))
            pendingWrap = false
        case "D": // CUB
            cursorCol = max(0, cursorCol - arg(0, default: 1))
            pendingWrap = false
        case "E": // CNL
            cursorRow = min(rows - 1, cursorRow + arg(0, default: 1))
            cursorCol = 0
            pendingWrap = false
        case "F": // CPL
            cursorRow = max(0, cursorRow - arg(0, default: 1))
            cursorCol = 0
            pendingWrap = false
        case "G": // CHA
            cursorCol = min(max(0, arg(0, default: 1) - 1), columns - 1)
            pendingWrap = false
        case "d": // VPA
            cursorRow = min(max(0, arg(0, default: 1) - 1), rows - 1)
            pendingWrap = false
        case "J": // ED
            let mode = rawArg(0, default: 0)
            switch mode {
            case 0:
                clearRow(cursorRow, from: cursorCol, to: columns)
                for r in (cursorRow + 1)..<rows { clearRow(r, from: 0, to: columns) }
            case 1:
                for r in 0..<cursorRow { clearRow(r, from: 0, to: columns) }
                clearRow(cursorRow, from: 0, to: min(cursorCol + 1, columns))
            case 2:
                clearAll(clearScrollback: false)
            case 3:
                clearAll(clearScrollback: true)
            default:
                break
            }
        case "K": // EL
            let mode = rawArg(0, default: 0)
            switch mode {
            case 0: clearRow(cursorRow, from: cursorCol, to: columns)
            case 1: clearRow(cursorRow, from: 0, to: min(cursorCol + 1, columns))
            case 2: clearRow(cursorRow, from: 0, to: columns)
            default: break
            }
        case "L": // IL
            if cursorRow >= scrollTop, cursorRow <= scrollBottom {
                let savedTop = scrollTop
                scrollTop = cursorRow
                scrollDown(lines: arg(0, default: 1))
                scrollTop = savedTop
            }
        case "M": // DL
            if cursorRow >= scrollTop, cursorRow <= scrollBottom {
                let savedTop = scrollTop
                scrollTop = cursorRow
                scrollUp(lines: arg(0, default: 1), recordScrollback: false)
                scrollTop = savedTop
            }
        case "S": // SU
            scrollUp(lines: arg(0, default: 1), recordScrollback: !isAlternateScreen && scrollTop == 0)
        case "T": // SD
            scrollDown(lines: arg(0, default: 1))
        case "P": // DCH
            let count = min(arg(0, default: 1), columns - cursorCol)
            if count > 0 {
                grid[cursorRow].removeSubrange(cursorCol..<(cursorCol + count))
                grid[cursorRow].append(contentsOf: Array(repeating: Cell.blank, count: count))
            }
        case "@": // ICH
            let count = min(arg(0, default: 1), columns - cursorCol)
            if count > 0 {
                let blanks = Array(repeating: Cell(character: " ", style: style, width: 1), count: count)
                grid[cursorRow].insert(contentsOf: blanks, at: cursorCol)
                if grid[cursorRow].count > columns {
                    grid[cursorRow].removeSubrange(columns..<grid[cursorRow].count)
                }
            }
        case "b": // REP
            if let scalar = lastPrintedScalar {
                let count = min(arg(0, default: 1), columns * rows)
                for _ in 0..<count {
                    putScalar(scalar)
                }
            }
        case "X": // ECH
            clearRow(cursorRow, from: cursorCol, to: min(cursorCol + arg(0, default: 1), columns))
        case "r": // DECSTBM
            let top = arg(0, default: 1) - 1
            let bottom = arg(1, default: rows) - 1
            if top < bottom, bottom < rows {
                scrollTop = top
                scrollBottom = bottom
                cursorRow = 0
                cursorCol = 0
                pendingWrap = false
            }
        case "s":
            savedRow = cursorRow
            savedCol = cursorCol
            savedStyle = style
        case "u":
            cursorRow = min(max(0, savedRow), rows - 1)
            cursorCol = min(max(0, savedCol), columns - 1)
            style = savedStyle
            pendingWrap = false
        case "m":
            applySGR(paramText)
        default:
            break
        }
    }

    private mutating func clearRow(_ row: Int, from start: Int, to end: Int) {
        guard row >= 0, row < rows else { return }
        let lo = max(0, start)
        let hi = min(columns, end)
        guard lo < hi else { return }
        let blank = Cell(character: " ", style: style, width: 1)
        for c in lo..<hi {
            grid[row][c] = blank
        }
    }

    private mutating func applySGR(_ parameters: String) {
        let fields = parameters.isEmpty ? [""] : parameters.split(separator: ";", omittingEmptySubsequences: false)
        var position = 0
        while position < fields.count {
            let field = fields[position]
            if field.contains(":") {
                applyColonForm(field)
                position += 1
                continue
            }
            let code = Int(field) ?? 0
            switch code {
            case 0: style = .plain
            case 1: style.isBold = true
            case 2: style.isDim = true
            case 3: style.isItalic = true
            case 7: style.isReverse = true
            case 22:
                style.isBold = false
                style.isDim = false
            case 23: style.isItalic = false
            case 27: style.isReverse = false
            case 30...37: style.foreground = .indexed(UInt8(code - 30))
            case 39: style.foreground = nil
            case 40...47: style.background = .indexed(UInt8(code - 40))
            case 49: style.background = nil
            case 90...97: style.foreground = .indexed(UInt8(code - 90 + 8))
            case 100...107: style.background = .indexed(UInt8(code - 100 + 8))
            case 38, 48, 58:
                let (color, used) = Self.extendedColor(fields[(position + 1)...].map { Int($0) })
                if code == 38 { style.foreground = color }
                if code == 48 { style.background = color }
                position += used
            default:
                break
            }
            position += 1
        }
    }

    private mutating func applyColonForm(_ field: Substring) {
        let parts = field.split(separator: ":", omittingEmptySubsequences: false)
        guard let code = parts.first.flatMap({ Int($0) }), code == 38 || code == 48 else { return }
        var values = parts.dropFirst().map { Int($0) }
        if values.first == 2, values.count == 5 {
            values.remove(at: 1)
        }
        let (color, _) = Self.extendedColor(values)
        if code == 38 { style.foreground = color } else { style.background = color }
    }

    private static func extendedColor(_ values: [Int?]) -> (ScreenColor?, Int) {
        switch values.first {
        case 5:
            guard values.count >= 2, let index = values[1] else { return (nil, values.count) }
            return (.indexed(UInt8(clamping: index)), 2)
        case 2:
            guard values.count >= 4, let red = values[1], let green = values[2], let blue = values[3]
            else { return (nil, values.count) }
            return (.rgb(UInt8(clamping: red), UInt8(clamping: green), UInt8(clamping: blue)), 4)
        default:
            return (nil, values.count)
        }
    }

    private static func makeScreenRow(index: Int, cells: [Cell]) -> ScreenRow {
        var lastNonBlank = cells.count - 1
        while lastNonBlank >= 0 {
            let cell = cells[lastNonBlank]
            if cell.width == 0 || cell.character != " " || cell.style.background != nil {
                break
            }
            lastNonBlank -= 1
        }
        guard lastNonBlank >= 0 else {
            return ScreenRow(index: index, runs: [])
        }
        // Preserve trailing space immediately after a prompt glyph so dialog
        // input box checks (`❯ ` / `> `) match exact PTY-written whitespace.
        if lastNonBlank == 0, cells.count > 1,
            ["❯", "!", ">", "›", "»"].contains(String(cells[0].character)),
            cells[1].character == " "
        {
            lastNonBlank = 1
        }
        var runs: [ScreenRun] = []
        var col = 0
        var runStart = 0
        var runStyle = cells[0].style
        var runText = ""
        var runWidth = 0
        while col <= lastNonBlank {
            let cell = cells[col]
            if cell.width == 0 {
                col += 1
                continue
            }
            if cell.style != runStyle {
                if !runText.isEmpty {
                    runs.append(ScreenRun(text: runText, style: runStyle, column: runStart, width: runWidth))
                }
                runStart = col
                runStyle = cell.style
                runText = ""
                runWidth = 0
            }
            runText.append(cell.character)
            runWidth += Int(cell.width)
            col += 1
        }
        if !runText.isEmpty {
            runs.append(ScreenRun(text: runText, style: runStyle, column: runStart, width: runWidth))
        }
        return ScreenRow(index: index, runs: runs)
    }
}
