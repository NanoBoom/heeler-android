import CJNI
import Dispatch
import Foundation
import FoundationNetworking
import HeelerChatCore
import HeelerDomain
import HeelerSSH

// Java: static native String runSmoke(String host, int port, String user, String password, String socket)
@_cdecl("Java_dev_heeler_spike_MainActivity_runSmoke")
public func runSmoke(
    _ env: UnsafeMutablePointer<JNIEnv?>, _ type: jclass?,
    _ host: jstring?, _ port: jint, _ user: jstring?, _ password: jstring?, _ socket: jstring?,
    _ httpURL: jstring?
) -> jstring? {
    let host = string(env, host), user = string(env, user)
    let password = string(env, password), socket = string(env, socket)
    let httpURL = string(env, httpURL)
    let report = blocking {
        var lines: [String] = []
        // Chat's Markdown, which runs on swift-cmark off Apple platforms.
        let blocks = ChatMarkdown.blocks(from: "# Heeler\n\n- one\n- **two**\n\n```swift\nlet x = 1\n```\n\n| a | b |\n|---|---|\n| 1 | 2 |\n")
        lines.append("markdown: " + blocks.map { "\($0.kind)" }.joined(separator: ", "))
        let connection = try await SSHConnection.connect(
            to: SSHEndpoint(host: host, port: UInt16(port)), timeout: .seconds(15))
        lines.append("handshake ok: \(connection.serverIdentification ?? "?"), \(connection.hostKey.algorithm)")
        try await connection.authenticate(username: user, password: password, timeout: .seconds(15))
        lines.append("password auth ok")
        let result = try await connection.execute("uname -sm; echo hello-from-heeler-ssh", timeout: .seconds(15))
        lines.append("exec exit \(result.exitStatus): \(String(decoding: result.stdout, as: UTF8.self))")
        let response = try await connection.exchangeStreamLocal(
            socketPath: socket, request: Data(#"{"id":1,"method":"ping"}"#.utf8 + [0x0A]), timeout: .seconds(15))
        lines.append("streamlocal: \(String(decoding: response, as: UTF8.self))")
        try await connection.close(timeout: .seconds(5))
        lines.append("closed")
        // FoundationNetworking (curl + the SDK's BoringSSL) in the same binary as libssh2.
        if let url = URL(string: httpURL), !httpURL.isEmpty {
            let (body, response) = try await URLSession.shared.data(from: url)
            let status = (response as? HTTPURLResponse)?.statusCode ?? -1
            lines.append("urlsession \(status): \(String(decoding: body, as: UTF8.self).trimmingCharacters(in: .whitespacesAndNewlines))")
        }
        return lines.joined(separator: "\n")
    }
    let text: String
    switch report {
    case .success(let value): text = "PASS\n" + value
    case .failure(let error): text = "FAIL: \(error)"
    }
    return env.pointee!.pointee.NewStringUTF(env, text)
}

private func string(_ env: UnsafeMutablePointer<JNIEnv?>, _ value: jstring?) -> String {
    guard let value, let chars = env.pointee!.pointee.GetStringUTFChars(env, value, nil) else { return "" }
    defer { env.pointee!.pointee.ReleaseStringUTFChars(env, value, chars) }
    return String(cString: chars)
}

/// JNI calls arrive on a Java thread; wait there for the async SSH work.
private func blocking(_ work: @escaping @Sendable () async throws -> String) -> Result<String, Error> {
    final class Box: @unchecked Sendable { var result: Result<String, Error> = .failure(CancellationError()) }
    let box = Box()
    let done = DispatchSemaphore(value: 0)
    Task.detached {
        do { box.result = .success(try await work()) } catch { box.result = .failure(error) }
        done.signal()
    }
    done.wait()
    return box.result
}
