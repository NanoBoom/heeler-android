// `NSData.compressed(using:)` and `decompressed(using:)` for Foundation builds
// that lack them (Android, Linux). Only `.zlib` exists, and it is raw DEFLATE
// (RFC 1951, no zlib header or checksum) at level 5, the format and level of
// Apple's `.zlib`, so archives move between platforms. Other algorithms throw.
#if !canImport(Darwin)
import CZlib
import Foundation

extension NSData {
    public enum CompressionAlgorithm: Int, Sendable {
        case lzfse
        case lz4
        case lzma
        case zlib
    }

    public func compressed(using algorithm: CompressionAlgorithm) throws -> NSData {
        guard algorithm == .zlib else { throw CocoaError(.featureUnsupported) }
        return NSData(data: try RawDeflate.compress(Data(referencing: self)))
    }

    public func decompressed(using algorithm: CompressionAlgorithm) throws -> NSData {
        guard algorithm == .zlib else { throw CocoaError(.featureUnsupported) }
        return NSData(data: try RawDeflate.decompress(Data(referencing: self)))
    }
}

private enum RawDeflate {
    private static let windowBits: Int32 = -15  // negative: raw DEFLATE
    private static let chunkSize = 64 * 1024

    static func compress(_ input: Data) throws -> Data {
        var stream = z_stream()
        guard deflateInit2_(&stream, 5, Z_DEFLATED, windowBits, 8, Z_DEFAULT_STRATEGY,
                            ZLIB_VERSION, Int32(MemoryLayout<z_stream>.size)) == Z_OK
        else { throw CocoaError(.fileWriteUnknown) }
        defer { deflateEnd(&stream) }
        return try run(&stream, input: input, flush: Z_FINISH) { CZlib.deflate(&$0, $1) }
    }

    static func decompress(_ input: Data) throws -> Data {
        var stream = z_stream()
        guard inflateInit2_(&stream, windowBits, ZLIB_VERSION, Int32(MemoryLayout<z_stream>.size)) == Z_OK
        else { throw CocoaError(.fileReadCorruptFile) }
        defer { inflateEnd(&stream) }
        return try run(&stream, input: input, flush: Z_NO_FLUSH) { CZlib.inflate(&$0, $1) }
    }

    /// Feeds all of `input` and collects output until the stream ends. Any
    /// other outcome (corrupt or truncated data) throws.
    private static func run(
        _ stream: inout z_stream, input: Data, flush: Int32,
        step: (inout z_stream, Int32) -> Int32
    ) throws -> Data {
        var output = Data()
        var chunk = [UInt8](repeating: 0, count: chunkSize)
        var input = input
        let status: Int32 = input.withUnsafeMutableBytes { source in
            stream.next_in = source.bindMemory(to: Bytef.self).baseAddress
            stream.avail_in = uInt(source.count)
            while true {
                let (result, produced) = chunk.withUnsafeMutableBufferPointer { buffer -> (Int32, Int) in
                    stream.next_out = buffer.baseAddress
                    stream.avail_out = uInt(buffer.count)
                    let result = step(&stream, flush)
                    return (result, buffer.count - Int(stream.avail_out))
                }
                output.append(contentsOf: chunk[0..<produced])
                if result != Z_OK || (produced == 0 && stream.avail_in == 0 && flush == Z_NO_FLUSH) {
                    return result
                }
            }
        }
        guard status == Z_STREAM_END else { throw CocoaError(.fileReadCorruptFile) }
        return output
    }
}
#endif
