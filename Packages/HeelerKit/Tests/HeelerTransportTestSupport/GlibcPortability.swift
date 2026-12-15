#if canImport(Glibc)
import Glibc

// glibc declares these as enums, which Swift imports as other integer types;
// Darwin and bionic as `Int32`.
let SOCK_STREAM = Int32(Glibc.SOCK_STREAM.rawValue)
let IPPROTO_TCP = Int32(Glibc.IPPROTO_TCP)
let RLIMIT_NOFILE = __rlimit_resource_t(Glibc.RLIMIT_NOFILE.rawValue)
#endif
