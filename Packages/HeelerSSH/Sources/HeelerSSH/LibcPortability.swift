// What Darwin's libc spells differently from Android's and Linux's.
#if canImport(Darwin)
import Darwin
#elseif canImport(Android)
import Android
#elseif canImport(Glibc)
import Glibc
#elseif canImport(Musl)
import Musl
#endif

/// Keeps a write to a closed peer from killing the process with SIGPIPE.
func suppressSIGPIPE(_ descriptor: Int32) -> Bool {
    #if canImport(Darwin)
    var enabled: Int32 = 1
    return setsockopt(
        descriptor, SOL_SOCKET, SO_NOSIGPIPE, &enabled, socklen_t(MemoryLayout<Int32>.size)) == 0
    #else
    // There is no per-socket switch here, so SIGPIPE is ignored process-wide.
    _ = ignoreSIGPIPE
    return true
    #endif
}

#if !canImport(Darwin)
private let ignoreSIGPIPE: Void = { _ = signal(SIGPIPE, SIG_IGN) }()

/// Darwin's TCP_KEEPALIVE (idle seconds before the first keepalive probe).
let TCP_KEEPALIVE = Int32(TCP_KEEPIDLE)

#if canImport(Glibc)
// glibc declares these as enums, which Swift imports as other integer types;
// Darwin, bionic and musl as `Int32`.
let SOCK_STREAM = Int32(Glibc.SOCK_STREAM.rawValue)
let MSG_PEEK = Int32(Glibc.MSG_PEEK)
let MSG_DONTWAIT = Int32(Glibc.MSG_DONTWAIT)
#endif

/// Types here have their own `close()`, `read()` and `write()`, so the
/// sources call libc as `Darwin.close(...)`. Off Apple platforms this enum
/// answers to that spelling.
enum Darwin {
    static func close(_ descriptor: Int32) -> Int32 { libcClose(descriptor) }
    static func shutdown(_ descriptor: Int32, _ how: Int32) -> Int32 { libcShutdown(descriptor, how) }
    static func read(_ descriptor: Int32, _ buffer: UnsafeMutableRawPointer?, _ count: Int) -> Int {
        libcRead(descriptor, buffer, count)
    }
    static func write(_ descriptor: Int32, _ buffer: UnsafeRawPointer?, _ count: Int) -> Int {
        libcWrite(descriptor, buffer, count)
    }
    static func recv(_ socket: Int32, _ buffer: UnsafeMutableRawPointer?, _ length: Int, _ flags: Int32) -> Int {
        libcRecv(socket, buffer, length, flags)
    }
    static func send(_ socket: Int32, _ buffer: UnsafeRawPointer?, _ length: Int, _ flags: Int32) -> Int {
        libcSend(socket, buffer, length, flags)
    }
    static func connect(_ socket: Int32, _ address: UnsafePointer<sockaddr>?, _ length: socklen_t) -> Int32 {
        libcConnect(socket, address, length)
    }
}

// At file scope these names are libc's own.
private func libcClose(_ d: Int32) -> Int32 { close(d) }
private func libcShutdown(_ d: Int32, _ how: Int32) -> Int32 { shutdown(d, how) }
private func libcRead(_ d: Int32, _ b: UnsafeMutableRawPointer?, _ n: Int) -> Int { read(d, b, n) }
private func libcWrite(_ d: Int32, _ b: UnsafeRawPointer?, _ n: Int) -> Int { write(d, b, n) }
private func libcRecv(_ s: Int32, _ b: UnsafeMutableRawPointer?, _ n: Int, _ f: Int32) -> Int { recv(s, b, n, f) }
private func libcSend(_ s: Int32, _ b: UnsafeRawPointer?, _ n: Int, _ f: Int32) -> Int {
    guard let b else { errno = EFAULT; return -1 }
    return send(s, b, n, f)
}
private func libcConnect(_ s: Int32, _ a: UnsafePointer<sockaddr>?, _ l: socklen_t) -> Int32 {
    guard let a else { errno = EFAULT; return -1 }
    return connect(s, a, l)
}
#endif
