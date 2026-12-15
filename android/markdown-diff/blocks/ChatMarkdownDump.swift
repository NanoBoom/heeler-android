// Dumps `ChatMarkdown.blocks(from:)` and `ChatMarkdown.plainText` for every
// case of a corpus (cases start with a line `=== name`). Built inside a copy
// of HeelerKit by blocks.sh, for macOS and for Linux.
import Foundation
import HeelerCore
import HeelerChatCore

func quoted(_ text: String) -> String {
    var out = "\""
    for scalar in text.unicodeScalars {
        switch scalar {
        case "\"": out += "\\\""
        case "\\": out += "\\\\"
        case "\n": out += "\\n"
        case "\t": out += "\\t"
        default:
            if scalar.value < 0x20 || scalar.value == 0xFFFC {
                out += "\\u{\(String(scalar.value, radix: 16))}"
            } else {
                out.unicodeScalars.append(scalar)
            }
        }
    }
    return out + "\""
}

func runs(_ content: AttributedString) -> [String] {
    content.runs.map { run in
        var line = quoted(String(content[run.range].characters))
        if let inline = run.inlinePresentationIntent { line += " IPI(\(inline.rawValue))" }
        if let link = run.link { line += " link=\(link.absoluteString)" }
        if let path = run[ChatImageLink.PathAttribute.self] { line += " image=\(path)" }
        if let title = run[ChatImageLink.TitleAttribute.self] { line += " title=\(title)" }
        if let file = run[ChatFileLink.self] { line += " file=\(file)" }
        return line
    }
}

func describe(_ block: ChatMarkdownBlock) -> String {
    var lines = ["\(block.kind) list=\(block.listDepth) quote=\(block.quoteDepth) blank=\(block.blankLineBefore) images=\(block.hasImageLinks) files=\(block.hasFileLinks)"]
    lines.append("  text \(quoted(block.text))")
    lines += runs(block.content).map { "  | " + $0 }
    if let table = block.table {
        lines.append("  table \(table.columns) \(table.hasImageLinks) \(table.hasFileLinks)")
        for row in table.rows {
            lines.append("  row")
            for cell in row { lines += runs(cell).map { "    | " + $0 } + ["    ."] }
        }
    }
    return lines.joined(separator: "\n")
}

func cases(_ text: String) -> [(String, String)] {
    var result: [(String, String)] = []
    for chunk in text.components(separatedBy: "\n=== ").enumerated() {
        var body = chunk.element
        if chunk.offset == 0 {
            guard body.hasPrefix("=== ") else { continue }
            body.removeFirst(4)
        }
        let newline = body.firstIndex(of: "\n") ?? body.endIndex
        let name = String(body[..<newline])
        let source = newline < body.endIndex ? String(body[body.index(after: newline)...]) : ""
        result.append((name, source.replacingOccurrences(of: "<CR>", with: "\r")))
    }
    return result
}

let corpus = try String(contentsOfFile: CommandLine.arguments[1], encoding: .utf8)
var output = ""
for (name, source) in cases(corpus) {
    output += "=== \(name)\n"
    output += ChatMarkdown.blocks(from: source).map(describe).joined(separator: "\n") + "\n"
    output += "-- plain \(quoted(ChatMarkdown.plainText(source)))\n"
}
FileHandle.standardOutput.write(output.data(using: .utf8)!)
