import Foundation
import Testing

/// Terminal captures and remote output end lines with "\r\n". Apple's
/// Foundation splits them at the "\n"; parsers and fixtures rely on that.
@Suite("Splitting at line feeds")
struct LineFeedSplitTests {
    @Test func aLineFeedSeparatorSplitsCRLFLines() {
        #expect("a\r\nb\r\n".components(separatedBy: "\n") == ["a\r", "b\r", ""])
        #expect("a\r\nb"[...].components(separatedBy: "\n") == ["a\r", "b"])
    }

    @Test func otherSeparatorsCompareWholeCharacters() {
        #expect("a\r\nb".components(separatedBy: "\r\n") == ["a", "b"])
        #expect("a\r\nb".components(separatedBy: "\r") == ["a\r\nb"])
    }
}
