import Foundation
import HeelerCore
import HeelerDomain

/// iOS's `HostAuthenticationSection`, which Edit Host and Add Host share:
/// the method, then the line to register on the Host or the password field.
/// Android has no SSH certificate profiles, so the SSH Certificate picker
/// never shows.
@MainActor
enum BridgeAuthentication {
    /// The RSA Key's public line, read once the RSA Key method is chosen.
    enum RSAKey: Equatable {
        case notLoaded
        case line(String)
        case unavailable
        case corrupt

        static func load(_ credentials: HostCredentialsProvider) -> RSAKey {
            do {
                return .line(try credentials.rsaKey().authorizedKeysLine(comment: "heeler rsa"))
            } catch RSAKeyStoreError.storedKeyCorrupt {
                return .corrupt
            } catch {
                return .unavailable
            }
        }

        /// A new RSA Key's line; nil when the Keychain would not keep it.
        static func replaced(_ credentials: HostCredentialsProvider) -> RSAKey? {
            (try? credentials.replaceRSAKey().authorizedKeysLine(comment: "heeler rsa")).map(RSAKey.line)
        }
    }

    /// The alert a refused RSA Key replacement shows.
    static var replacementFailed: (title: String, message: String) {
        (
            title: String(localized: "Could not replace the RSA Key"),
            message: String(localized: "The replacement could not be saved to the Keychain.")
        )
    }

    struct Snapshot: Encodable {
        let header: String
        let method: String
        let methods: [Method]
        var password: String?
        var key: Key?
        var keyProblem: KeyProblem?
        var footer: String?

        struct Method: Encodable {
            let method: String
            let title: String
        }

        struct Key: Encodable {
            let line: String
            let copy: String
            let copied: String
        }

        struct KeyProblem: Encodable {
            let label: String
            let action: String
            let confirmation: Confirmation?
        }

        struct Confirmation: Encodable {
            let title: String
            let message: String
            let button: String
            let cancel: String
        }
    }

    /// The section for `method`; `passwordPrompt` is the password field's placeholder.
    static func snapshot(
        _ method: Host.AuthMethod, rsaKey: RSAKey, passwordPrompt: String, _ core: HeelerBridge.Core
    ) -> Snapshot {
        var section = Snapshot(
            header: String(localized: "Authentication"), method: method.rawValue,
            methods: [
                .init(method: Host.AuthMethod.deviceKey.rawValue, title: String(localized: "Device Key")),
                .init(method: Host.AuthMethod.rsaKey.rawValue, title: String(localized: "RSA Key")),
                .init(method: Host.AuthMethod.password.rawValue, title: String(localized: "Password")),
            ])
        switch method {
        case .deviceKey:
            section.key = .init(
                line: core.devicePublicKey, copy: String(localized: "Copy authorized_keys Line"), copied: String(localized: "Copied"))
            section.footer = String(localized: "Add this line to ~/.ssh/authorized_keys on the Host. For an administrator account on Windows, add it to C:\\ProgramData\\ssh\\administrators_authorized_keys instead, which only Administrators and SYSTEM may access. The private key never leaves this device.")
        case .rsaKey:
            switch rsaKey {
            case .line(let line):
                section.key = .init(line: line, copy: String(localized: "Copy RSA Public Key"), copied: String(localized: "Copied"))
            case .corrupt:
                section.keyProblem = .init(
                    label: String(localized: "RSA Key is corrupted"), action: String(localized: "Replace RSA Key"),
                    confirmation: .init(
                        title: String(localized: "Replace the RSA Key?"),
                        message: String(localized: "Every Host using RSA Key authentication will reject the replacement until you register its new public key on that Host."),
                        button: String(localized: "Replace RSA Key"), cancel: String(localized: "Cancel")))
            case .unavailable, .notLoaded:
                section.keyProblem = .init(label: String(localized: "RSA Key unavailable"), action: String(localized: "Try Again"), confirmation: nil)
            }
            section.footer = String(localized: "Register this public key wherever the Host accepts SSH identities. The private key never leaves this device.")
        case .password:
            section.password = passwordPrompt
        }
        return section
    }
}
