// Checks that NSData's `.zlib` compression interoperates between Apple's
// Foundation and HeelerPlatformCompat's (run.sh builds this on both).
// usage: zlib-interop compress DIR TAG     compress each sample into DIR/NAME.TAG
//        zlib-interop check DIR TAG        decompress DIR/NAME.TAG, compare with the samples
import Foundation

func samples() -> [(String, Data)] {
    var state: UInt64 = 0x9E37_79B9_7F4A_7C15
    func next() -> UInt8 {
        state ^= state << 13; state ^= state >> 7; state ^= state << 17
        return UInt8(truncatingIfNeeded: state)
    }
    let text = String(repeating: "heeler host helper manifest line\n", count: 4_000)
    return [
        ("empty", Data()),
        ("one", Data([0x41])),
        ("text", Data(text.utf8)),
        ("random", Data((0..<100_000).map { _ in next() })),
        ("big", Data((0..<3_000_000).map { i in i % 97 == 0 ? next() : UInt8(i % 251) })),
    ]
}

let arguments = CommandLine.arguments
let directory = URL(fileURLWithPath: arguments[2])
let tag = arguments[3]
var failures = 0
switch arguments[1] {
case "compress":
    try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
    for (name, data) in samples() {
        let packed = try (data as NSData).compressed(using: .zlib) as Data
        try packed.write(to: directory.appendingPathComponent("\(name).\(tag)"))
        print("compressed \(name): \(data.count) -> \(packed.count) bytes")
    }
case "check":
    for (name, data) in samples() {
        let packed = try Data(contentsOf: directory.appendingPathComponent("\(name).\(tag)"))
        let unpacked = try (packed as NSData).decompressed(using: .zlib) as Data
        let ok = unpacked == data
        if !ok { failures += 1 }
        print("\(ok ? "ok" : "MISMATCH") \(name) from \(tag)")
    }
    // Corrupt input must throw, not return garbage.
    let corrupt = Data([0xFF, 0xFF, 0xFF, 0x00, 0x12])
    if (try? (corrupt as NSData).decompressed(using: .zlib)) != nil { failures += 1; print("MISMATCH corrupt input accepted") }
    else { print("ok corrupt input throws") }
default:
    fatalError("unknown mode")
}
exit(failures == 0 ? 0 : 1)
