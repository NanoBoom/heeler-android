import Foundation
import HeelerCore

/// The Setup Guide (iOS `HostSetupGuideView`), every backend and platform
/// at once, so its pickers switch without asking Swift again. `connected`:
/// opened from Host detail for a Server a look did not find, SSH working
/// already. Otherwise Add Host's guide, whose last step adds the Host.
enum BridgeSetupGuide {
    private static let backends: [(id: String, kind: ServerKind)] = [
        ("herdrTUI", .herdrTUI), ("herdrCore", .herdrCore), ("tmux", .tmux), ("rex", .rex),
    ]
    private static let platforms = ["macOS", "linux", "windows"]

    private static let herdrTUIURL = "https://herdr.dev/tui/"
    private static let herdrDownloadURL = "https://herdr.dev/download/"
    private static let rexURL = "https://superlogical.com/rex"

    /// The guide's backend for a Server kind a look did not find.
    static func backend(_ kind: ServerKind) -> String? {
        backends.first { $0.kind == kind }?.id
    }

    static func guide(connected: Bool) -> Guide {
        Guide(
            title: String(localized: "Setup Guide"),
            done: String(localized: "Done"),
            backends: backends.map { Choice(id: $0.id, title: title(of: $0.kind)) },
            platforms: platforms.map { Choice(id: $0, title: platformTitle($0)) },
            footer: String(localized: "Heeler connects over SSH to a machine running Herdr TUI, Herdr Core, Tmux, or Rex."),
            pages: backends.flatMap { backend in
                platforms.map { page(backend.kind, backend.id, $0, connected: connected) }
            },
            fullGuide: HostSetupGuide.url.map { Link(title: String(localized: "Full Guide on GitHub"), url: $0.absoluteString) },
            addManually: connected ? nil : String(localized: "Add Manually"))
    }

    private static func title(of kind: ServerKind) -> String {
        kind == .herdrTUI ? String(localized: "Herdr TUI") : kind.displayName
    }

    private static func platformTitle(_ platform: String) -> String {
        switch platform {
        case "linux": String(localized: "Linux")
        case "windows": String(localized: "Windows")
        default: String(localized: "macOS")
        }
    }

    private static func page(_ kind: ServerKind, _ backend: String, _ platform: String, connected: Bool) -> Page {
        let title = connected ? String(localized: "Set Up \(title(of: kind))") : String(localized: "Setup Guide")
        if kind == .tmux, platform == "windows" {
            return Page(
                backend: backend, platform: platform, title: title,
                unsupported: Notice(
                    title: String(localized: "Tmux is not supported on native Windows"),
                    detail: String(localized: "Use Tmux on macOS, Linux, or inside WSL over SSH. On native Windows, pick Herdr TUI, Herdr Core, or Rex instead.")),
                connected: nil, steps: [], addsManually: false)
        }
        if connected {
            return Page(
                backend: backend, platform: platform, title: title, unsupported: nil,
                connected: String(localized: "SSH is already connected."),
                steps: [
                    install(kind, platform, number: 1),
                    Step(
                        number: 2, title: String(localized: "Scan Again"),
                        detail: String(localized: "Return to Heeler and tap Scan Again to detect this server."), items: []),
                ],
                addsManually: false)
        }
        return Page(
            backend: backend, platform: platform, title: title, unsupported: nil, connected: nil,
            steps: [install(kind, platform, number: 1), ssh(platform, number: 2), connect(kind, platform, number: 3)],
            addsManually: true)
    }

    private static func install(_ kind: ServerKind, _ platform: String, number: Int) -> Step {
        let windows = platform == "windows"
        switch kind {
        case .herdrTUI where windows:
            return Step(
                number: number, title: String(localized: "Set Up Herdr on Windows"),
                detail: String(localized: "Native Windows needs Herdr 0.9.3 or newer and OpenSSH Server."),
                items: windowsGuide())
        case .herdrTUI:
            return Step(
                number: number, title: String(localized: "Install and Start Herdr TUI"),
                detail: String(localized: "Needs Herdr 0.7.5 or newer with Node 20 or newer. Open Herdr on the machine before pairing."),
                items: [.link(String(localized: "Herdr TUI Install Guide"), herdrTUIURL), .command("herdr")])
        case .herdrCore where windows:
            return Step(
                number: number, title: String(localized: "Install and Start Herdr Desktop"),
                detail: String(localized: "Download Herdr Desktop and open it in your Windows desktop session."),
                items: [.link(String(localized: "Download Herdr Desktop"), herdrDownloadURL)] + windowsGuide())
        case .herdrCore:
            return Step(
                number: number, title: String(localized: "Install and Start Herdr Core"),
                detail: String(localized: "Install Herdr Desktop, or install headless Herdr Core with curl and start the server."),
                items: [
                    .link(String(localized: "Download Herdr Desktop"), herdrDownloadURL),
                    .command("curl -fsSL https://releases.herdr.dev/core/install.sh | sh"),
                    .command("herdr-core server start"),
                ])
        case .tmux where platform == "linux":
            return Step(
                number: number, title: String(localized: "Install and Start Tmux"),
                detail: String(localized: "Heeler needs Tmux 3.3 or newer on your login shell PATH. Start a session or let Heeler start one on Linux."),
                items: [.command("tmux new -s main")])
        case .tmux:
            return Step(
                number: number, title: String(localized: "Install and Start Tmux"),
                detail: String(localized: "Heeler needs Tmux 3.3 or newer. Start a Tmux session in a terminal on your Mac."),
                items: [.command("brew install tmux"), .command("tmux new -s main")])
        case .rex where windows:
            return Step(
                number: number, title: String(localized: "Install and Start Rex"),
                detail: String(localized: "Install Rex on Windows and start its server in your desktop session."),
                items: [.link(String(localized: "Get Rex"), rexURL), .command("rex server start")])
        case .rex, .unconfirmed:
            return Step(
                number: number, title: String(localized: "Install and Start Rex"),
                detail: String(localized: "Install Rex on the machine and start its server so Heeler can detect it."),
                items: [.link(String(localized: "Get Rex"), rexURL), .command("rex server install"), .command("rex server start")])
        }
    }

    private static func ssh(_ platform: String, number: Int) -> Step {
        switch platform {
        case "linux":
            Step(
                number: number, title: String(localized: "Turn on SSH"),
                detail: String(localized: "Make sure OpenSSH Server is installed and running."),
                items: [.command("sudo systemctl enable --now ssh")])
        case "windows":
            Step(
                number: number, title: String(localized: "Turn on OpenSSH Server"),
                detail: String(localized: "Enable OpenSSH Server on Windows. For an Administrator account, put your Device Key in C:\\ProgramData\\ssh\\administrators_authorized_keys instead of ~/.ssh/authorized_keys."),
                items: windowsGuide())
        default:
            Step(
                number: number, title: String(localized: "Turn on SSH"),
                detail: String(localized: "Turn on Remote Login in System Settings › General › Sharing."), items: [])
        }
    }

    private static func connect(_ kind: ServerKind, _ platform: String, number: Int) -> Step {
        if platform == "windows" {
            return Step(
                number: number, title: String(localized: "Add the Host"),
                detail: String(localized: "Windows Hosts are added manually with their address and login."), items: [])
        }
        if kind == .herdrTUI {
            return Step(
                number: number, title: String(localized: "Pair or Add Manually"),
                detail: String(localized: "Install the Heeler plugin and show a QR code while Herdr is open, or add the Host manually over SSH."),
                items: [.command(HostSetupGuide.pluginInstallCommand), .command(HostSetupGuide.pairCommand)])
        }
        return Step(
            number: number, title: String(localized: "Pair or Add Manually"),
            detail: String(localized: "Show a QR code with Node 20 or newer, or add the Host manually with its SSH address and login."),
            items: [.command(HostSetupGuide.machinePairCommand)])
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
        /// The bar under Add Host's guide; none from Host detail.
        let addManually: String?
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
        /// Add Manually shows under this page.
        let addsManually: Bool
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
