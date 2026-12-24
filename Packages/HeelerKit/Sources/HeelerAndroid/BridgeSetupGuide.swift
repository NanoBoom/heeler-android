import Foundation
import HeelerCore

/// The Setup Guide (iOS `HostSetupGuideView`), every backend and platform
/// at once, so its pickers switch without asking Swift again. Both Android
/// callers open it as iOS's `alreadyConnected` guide: Host detail for a
/// Server a look did not find, and Add Host's Set One Up.
enum BridgeSetupGuide {
    private static let backends: [(id: String, kind: ServerKind)] = [
        ("herdrCore", .herdrCore),
    ]
    private static let platforms = ["macOS", "linux", "windows"]

    private static let herdrDownloadURL = "https://herdr.dev/download/"

    /// The guide's backend for a Server kind a look did not find.
    static func backend(_ kind: ServerKind) -> String? {
        backends.first { $0.kind == kind }?.id
    }

    static func guide() -> Guide {
        Guide(
            title: String(localized: "Setup Guide"),
            done: String(localized: "Done"),
            backends: backends.map { Choice(id: $0.id, title: title(of: $0.kind)) },
            platforms: platforms.map { Choice(id: $0, title: platformTitle($0)) },
            footer: String(localized: "Heeler for Android connects over SSH to a machine running Herdr Core."),
            pages: backends.flatMap { backend in
                platforms.map { page(backend.kind, backend.id, $0) }
            },
            fullGuide: HostSetupGuide.url.map { Link(title: String(localized: "Full Guide on GitHub"), url: $0.absoluteString) })
    }

    private static func title(of kind: ServerKind) -> String {
        kind.displayName
    }

    private static func platformTitle(_ platform: String) -> String {
        switch platform {
        case "linux": String(localized: "Linux")
        case "windows": String(localized: "Windows")
        default: String(localized: "macOS")
        }
    }

    private static func page(_ kind: ServerKind, _ backend: String, _ platform: String) -> Page {
        let title = String(localized: "Set Up \(title(of: kind))")
        return Page(
            backend: backend, platform: platform, title: title, unsupported: nil,
            connected: String(localized: "SSH is already connected."),
            steps: [
                install(platform, number: 1),
                Step(
                    number: 2, title: String(localized: "Scan Again"),
                    detail: String(localized: "Return to Heeler and tap Scan Again to detect this server."), items: []),
            ])
    }

    private static func install(_ platform: String, number: Int) -> Step {
        if platform == "windows" {
            return Step(
                number: number, title: String(localized: "Install and Start Herdr Desktop"),
                detail: String(localized: "Download Herdr Desktop and open it in your Windows desktop session."),
                items: [.link(String(localized: "Download Herdr Desktop"), herdrDownloadURL)] + windowsGuide())
        }
        return Step(
            number: number, title: String(localized: "Install and Start Herdr Core"),
            detail: String(localized: "Install Herdr Desktop, or install headless Herdr Core with curl and start the server."),
            items: [
                .link(String(localized: "Download Herdr Desktop"), herdrDownloadURL),
                .command("curl -fsSL https://releases.herdr.dev/core/install.sh | sh"),
                .command("herdr-core server start"),
            ])
    }

    private static func windowsGuide() -> [Item] {
        HostSetupGuide.windowsGuideURL.map { [.link(String(localized: "Windows Setup Guide"), $0.absoluteString)] } ?? []
    }

    // MARK: Wire types

    struct Guide: Encodable {
        let title: String
        let done: String
        let backends: [Choice]
        let platforms: [Choice]
        let footer: String
        /// One per backend and platform.
        let pages: [Page]
        let fullGuide: Link?
    }

    struct Choice: Encodable {
        let id: String
        let title: String
    }

    struct Link: Encodable {
        let title: String
        let url: String
    }

    struct Page: Encodable {
        let backend: String
        let platform: String
        /// The sheet's title for this backend.
        let title: String
        let unsupported: Notice?
        /// The green line over the steps when SSH works already.
        let connected: String?
        let steps: [Step]
    }

    struct Notice: Encodable {
        let title: String
        let detail: String
    }

    struct Step: Encodable {
        let number: Int
        let title: String
        let detail: String
        let items: [Item]
    }

    /// A link or a command block under a step, in order.
    struct Item: Encodable {
        var link: Link?
        var command: String?

        static func link(_ title: String, _ url: String) -> Item { Item(link: Link(title: title, url: url)) }
        static func command(_ command: String) -> Item { Item(command: command) }
    }
}
