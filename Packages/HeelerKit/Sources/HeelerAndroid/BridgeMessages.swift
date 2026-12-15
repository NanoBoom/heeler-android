import Foundation

/// The wire format of android/BRIDGE.md. Commands arrive as one JSON object
/// each, `{"id": 7, "cmd": "host.remove", ...arguments}`; everything Swift
/// sends is a JSON object with a `type`.
enum BridgeWire {
    static let protocolVersion = 1

    struct Envelope: Decodable {
        let id: Int?
        let cmd: String
    }

    static func decode<T: Decodable>(_ type: T.Type, from data: Data) throws -> T {
        do {
            return try JSONDecoder().decode(type, from: data)
        } catch let DecodingError.keyNotFound(key, _) {
            throw BridgeError.badArguments("missing \(key.stringValue)")
        } catch let DecodingError.typeMismatch(_, context), let DecodingError.valueNotFound(_, context) {
            let path = context.codingPath.map(\.stringValue).joined(separator: ".")
            throw BridgeError.badArguments("wrong type at \(path)")
        } catch {
            throw BridgeError.badArguments("not a JSON object")
        }
    }

    static func encode(_ value: some Encodable) -> Data {
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.sortedKeys, .withoutEscapingSlashes]
        // Every value sent is built from plain fields; encoding cannot fail.
        return (try? encoder.encode(value)) ?? Data("{}".utf8)
    }
}

/// What a failed command replies with: `code` is stable and meant for code,
/// `message` is English for a person.
struct BridgeError: Error, Equatable {
    let code: String
    let message: String

    static func badArguments(_ detail: String) -> BridgeError {
        BridgeError(code: "badArguments", message: detail)
    }

    static func unknownCommand(_ name: String) -> BridgeError {
        BridgeError(code: "unknownCommand", message: "no command \(name)")
    }

    static func notFound(_ what: String) -> BridgeError {
        BridgeError(code: "notFound", message: "no \(what)")
    }

    static func failed(_ error: any Error) -> BridgeError {
        if let bridge = error as? BridgeError { return bridge }
        return BridgeError(code: "failed", message: String(describing: error))
    }
}

/// A reply to the command with the same `id`.
struct Reply<Result: Encodable>: Encodable {
    let type = "reply"
    let id: Int
    let ok: Bool
    let result: Result?
    let error: ErrorBody?

    struct ErrorBody: Encodable {
        let code: String
        let message: String
    }
}

/// An empty result.
struct Done: Encodable {}

/// One snapshot or event: `{"type": type, ...body}`.
struct Event<Body: Encodable>: Encodable {
    let type: String
    let body: Body

    func encode(to encoder: any Encoder) throws {
        try body.encode(to: encoder)
        var container = encoder.container(keyedBy: Key.self)
        try container.encode(type, forKey: .type)
    }

    private enum Key: String, CodingKey { case type }
}
