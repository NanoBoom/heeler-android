import Foundation
import Testing

@testable import HeelerCore

@Suite("Packed resource archive")
struct PackedResourceArchiveTests {
    /// Packed on macOS by `NSData`'s `.zlib` compression. Android and Linux
    /// read it with the system zlib.
    @Test func readsAnArchiveApplePacked() throws {
        let packed = try #require(
            Data(base64Encoded: "Y2BgEMlIzSlILdLPTczLTEstLtHLKs7PY2Bg4K1WKkstKs7Mz1OyMqwFCnDm5ZekFuuVVJQwMDBKZKSm5qQWKYxSaBQA"))
        #expect(
            PackedResourceArchive.unpackZlib(packed) == [
                "helper/manifest.json": Data(#"{"version":1}"#.utf8),
                "notes.txt": Data(String(repeating: "heeler ", count: 40).utf8),
            ])
    }

    @Test func unpacksWhatItPacks() throws {
        let files = ["a": Data("one".utf8), "b/c": Data(repeating: 7, count: 200_000), "empty": Data()]
        let packed = try #require(PackedResourceArchive.packZlib(files))
        #expect(PackedResourceArchive.unpackZlib(packed) == files)
    }

    @Test func aTruncatedArchiveDoesNotUnpack() throws {
        let packed = try #require(PackedResourceArchive.packZlib(["a": Data((0..<4_096).map { UInt8($0 % 251) })]))
        #expect(PackedResourceArchive.unpackZlib(packed.prefix(packed.count / 2)) == nil)
    }
}
