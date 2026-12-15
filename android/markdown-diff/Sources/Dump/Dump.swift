// Dumps every run of `AttributedString(markdown:)` with the attributes
// ChatMarkdown and AmpTranscriptReducer read. The same source compiles
// against Apple's Foundation (macOS) and against HeelerPlatformCompat's
// Markdown (Linux, Android), so the two dumps diff line for line.
import Foundation

func describe(_ kind: PresentationIntent.Kind) -> String {
    switch kind {
    case .paragraph: "paragraph"
    case .header(let level): "header(\(level))"
    case .orderedList: "orderedList"
    case .unorderedList: "unorderedList"
    case .listItem(let ordinal): "listItem(\(ordinal))"
    case .codeBlock(let hint): "codeBlock(\(hint.map { "\"\($0)\"" } ?? "nil"))"
    case .blockQuote: "blockQuote"
    case .thematicBreak: "thematicBreak"
    case .table(let columns):
        "table(" + columns.map { column -> String in
            switch column.alignment {
            case .left: "l"
            case .center: "c"
            case .right: "r"
            @unknown default: "?"
            }
        }.joined() + ")"
    case .tableHeaderRow: "tableHeaderRow"
    case .tableRow(let index): "tableRow(\(index))"
    case .tableCell(let index): "tableCell(\(index))"
    @unknown default: "unknown"
    }
}

func quoted(_ text: String) -> String {
    var out = "\""
    for scalar in text.unicodeScalars {
        switch scalar {
        case "\"": out += "\\\""
        case "\\": out += "\\\\"
        case "\n": out += "\\n"
        case "\t": out += "\\t"
        case "\r": out += "\\r"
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

func dump(_ parsed: AttributedString) -> String {
    var lines: [String] = []
    for run in parsed.runs {
        var line = quoted(String(parsed[run.range].characters))
        if let intent = run.presentationIntent {
            line += " PI[" + intent.components.map { "\(describe($0.kind))#\($0.identity)" }.joined(separator: " ") + "]"
        }
        if let inline = run.inlinePresentationIntent {
            line += " IPI(\(inline.rawValue))"
        }
        if let link = run.link { line += " link=\(link.absoluteString)" }
        if let image = run.imageURL { line += " image=\(image.absoluteString)" }
        if let position = run.markdownSourcePosition {
            line += " @\(position.startLine):\(position.startColumn)-\(position.endLine):\(position.endColumn)"
        }
        lines.append(line)
    }
    return lines.joined(separator: "\n")
}

/// Cases in one file, each starting with a line `=== name`.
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
        var source = newline < body.endIndex ? String(body[body.index(after: newline)...]) : ""
        // A case ends with the newline before the next marker; `\r` is spelled `<CR>`.
        source = source.replacingOccurrences(of: "<CR>", with: "\r")
        result.append((name, source))
    }
    return result
}

let chatOptions = AttributedString.MarkdownParsingOptions(
    allowsExtendedAttributes: false, interpretedSyntax: .full,
    failurePolicy: .returnPartiallyParsedIfPossible, languageCode: nil,
    appliesSourcePositionAttributes: true)

let corpus = try String(contentsOfFile: CommandLine.arguments[1], encoding: .utf8)
var output = ""
for (name, source) in cases(corpus) {
    output += "=== \(name)\n-- chat\n"
    do {
        output += dump(try AttributedString(markdown: source, options: chatOptions)) + "\n"
    } catch {
        output += "throws\n"
    }
    output += "-- default\n"
    do {
        output += dump(try AttributedString(markdown: source)) + "\n"
    } catch {
        output += "throws\n"
    }
}
FileHandle.standardOutput.write(output.data(using: .utf8)!)
