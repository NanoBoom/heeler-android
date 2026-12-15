import Foundation
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif
import HeelerSSH

// usage: heeler-ssh-smoke HOST PORT USER PASSWORD [UNIX_SOCKET [HTTP_URL]]
let arguments = CommandLine.arguments
let (host, port, user, password) = (arguments[1], UInt16(arguments[2])!, arguments[3], arguments[4])

let connection = try await SSHConnection.connect(to: SSHEndpoint(host: host, port: port), timeout: .seconds(15))
print("handshake ok, server:", connection.serverIdentification ?? "?", "host key:", connection.hostKey.algorithm)
try await connection.authenticate(username: user, password: password, timeout: .seconds(15))
print("password auth ok")
let result = try await connection.execute("uname -sm; echo hello-from-heeler-ssh", timeout: .seconds(15))
print("exec exit status:", result.exitStatus)
print(String(decoding: result.stdout, as: UTF8.self), terminator: "")
if arguments.count > 5 {
    // Herdr's path: one request line over direct-streamlocal to a Unix socket.
    let response = try await connection.exchangeStreamLocal(
        socketPath: arguments[5],
        request: Data(#"{"id":1,"method":"ping"}"#.utf8 + [0x0A]),
        timeout: .seconds(15))
    print("streamlocal response:", String(decoding: response, as: UTF8.self), terminator: "")
}
try await connection.close(timeout: .seconds(5))
print("closed")
if arguments.count > 6, let url = URL(string: arguments[6]) {
    // URLSession (curl and its TLS library) in the same binary as libssh2.
    let (body, response) = try await URLSession.shared.data(from: url)
    let status = (response as? HTTPURLResponse)?.statusCode ?? -1
    print("urlsession \(status): \(String(decoding: body, as: UTF8.self).trimmingCharacters(in: .whitespacesAndNewlines))")
}
