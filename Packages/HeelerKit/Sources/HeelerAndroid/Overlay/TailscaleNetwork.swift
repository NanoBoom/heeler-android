import Foundation

/// A Tailscale network this device joins in-process (the iOS app's
/// `OverlayNetwork` with `.tailscale` settings). The auth key is a secret and
/// lives in the sealed secret store under `authKeyAccount`.
struct TailscaleNetwork: Identifiable, Equatable, Sendable {
    let id: UUID
    var name: String
    /// This device's machine name on the tailnet.
    var hostname: String
    /// nil signs in to Tailscale's own coordination server.
    var controlURL: URL?

    /// Blank names fall back to "Tailscale", as on iOS.
    var displayName: String {
        let trimmed = name.trimmingCharacters(in: .whitespaces)
        return trimmed.isEmpty ? "Tailscale" : trimmed
    }

    /// The secret store account of the network's auth key (iOS's
    /// `OverlaySecretAccount`).
    var authKeyAccount: String { "overlay-tailscale-authkey-\(id.uuidString)" }

    static let secretService = "dev.bybee.heeler.overlay"

    /// Whether `url` may be opened as this network's sign-in link: https, or
    /// http from the http coordination server the network names (a
    /// Headscale without TLS), as on iOS.
    func acceptsLoginURL(_ url: URL) -> Bool {
        guard let scheme = url.scheme?.lowercased(), let host = url.host, !host.isEmpty else { return false }
        if scheme == "https" { return true }
        guard scheme == "http", let controlURL, controlURL.scheme?.lowercased() == "http" else { return false }
        return controlURL.host?.lowercased() == host.lowercased()
    }

    /// The coordination server as typed: blank for Tailscale's own, else an
    /// https URL with a host (iOS's `OverlayNetworkDraft`, trimmed and not
    /// otherwise normalized). http is accepted too, for a Headscale without
    /// TLS; iOS takes https only. nil when the text is neither.
    static func controlURL(from text: String) -> URL?? {
        let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
        if trimmed.isEmpty { return .some(nil) }
        guard let url = URL(string: trimmed), let scheme = url.scheme?.lowercased(),
            scheme == "https" || scheme == "http", let host = url.host, !host.isEmpty
        else { return nil }
        return .some(url)
    }
}

/// The catalog as iOS saves it under UserDefaults' `overlayNetworks`:
/// `{"version": 1, "networks": [{"id", "name", "kind", "hostname", "controlURL"}]}`.
/// Entries of other kinds (written by no Android build) are skipped.
struct TailscaleCatalog: Codable, Equatable {
    static let defaultsKey = "overlayNetworks"
    static let version = 1

    var networks: [TailscaleNetwork]

    private struct Entry: Codable {
        let id: UUID
        let name: String
        let kind: String
        let hostname: String?
        let controlURL: URL?
    }

    private enum CodingKeys: String, CodingKey { case version, networks }

    init(networks: [TailscaleNetwork]) {
        self.networks = networks
    }

    init(from decoder: any Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        let entries = try container.decode([Entry].self, forKey: .networks)
        networks = entries.compactMap { entry in
            guard entry.kind == "tailscale", let hostname = entry.hostname else { return nil }
            return TailscaleNetwork(id: entry.id, name: entry.name, hostname: hostname, controlURL: entry.controlURL)
        }
    }

    func encode(to encoder: any Encoder) throws {
        var container = encoder.container(keyedBy: CodingKeys.self)
        try container.encode(Self.version, forKey: .version)
        try container.encode(
            networks.map { Entry(id: $0.id, name: $0.name, kind: "tailscale", hostname: $0.hostname, controlURL: $0.controlURL) },
            forKey: .networks)
    }
}
